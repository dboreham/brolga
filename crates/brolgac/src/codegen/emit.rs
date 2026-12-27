//! `EmitCranelift` op interface and per-op Cranelift emission implementations for the `jrt` dialect.

use rustc_hash::{FxHashMap, FxHashSet};
use std::{collections::BTreeMap, sync::Arc};

use brolga_frontend::java_dialect::CType;
use brolga_frontend::{
    ChainId,
    java_dialect::{
        ByteOrder, DispatchCall, ElemKind, JavaBinOpKind, JavaCmpPred, JavaUnaryOpKind, NativeKind,
        ReceiverRule,
    },
    mangle_method_symbol,
};
use brolga_rt::RemovedCheck;
use brolga_rt::gc::{
    ARRAY_PAYLOAD_OFFSET, CLASS_FLAG_ARRAY, CLASS_FLAG_BOOLEAN_ARRAY, FRAME_HEADER_WORD, GC_ALIGN,
    GC_HEADER_SIZE, GC_HEADER_SIZE_SHIFT, GC_HEADER_WORD_OFFSET, INLINE_ARRAY_MAX_TOTAL_SIZE,
    align_gc_payload, size_class_for, slab_header_word,
};
use brolga_rt::proof_checks::DISPATCH_VTABLE;
use brolga_rt::tasks::{THIN_COUNT_SHIFT, THIN_MAX};
use cranelift_codegen::ir::{
    AbiParam, Block as ClifBlock, BlockArg, GlobalValue, Inst, InstBuilder, InstructionData,
    MemFlagsData, Opcode, Signature, StackSlot, StackSlotData, StackSlotKind, Type as ClifType,
    Value as ClifValue, ValueDef,
    condcodes::{FloatCC, IntCC},
    types,
};
use cranelift_frontend::{FunctionBuilder, Switch, Variable};
use cranelift_module::{DataDescription, DataId, FuncId, Linkage, Module};
use pliron::{
    basic_block::BasicBlock,
    builtin::op_interfaces::{BranchOpInterface, OneResultInterface},
    context::{Context, Ptr},
    derive::{op_interface, op_interface_impl},
    op::Op,
    operation::Operation,
    r#type::Typed,
    value::Value,
};

use super::{
    ARRAY_CLASS_META_OFFSET, ARRAY_DATA_OFFSET, ARRAY_LENGTH_OFFSET,
    CLASS_META_ELEM_EULER_IN_OFFSET, CLASS_META_ELEM_EULER_OUT_OFFSET, CLASS_META_EULER_IN_OFFSET,
    CLASS_META_FLAGS_OFFSET, CLASS_META_ITABLE_LEN_OFFSET, CLASS_META_ITABLE_OFFSET,
    CLASS_META_VTABLE_OFFSET, GC_ALLOC_BYTES_LIVE_OFFSET, GC_ALLOC_FAST_THRESHOLD_OFFSET,
    GC_ALLOC_FREE_LIST_STRIDE, GC_ALLOC_FREE_LISTS_OFFSET, GC_FREE_SLOT_HEADER_OFFSET,
    GC_FREE_SLOT_NEXT_OFFSET, GC_HEADER_BYTES, ITABLE_ENTRY_FIRST_METHOD_OFFSET,
    ITABLE_ENTRY_ID_OFFSET, ITABLE_ENTRY_METHODS_OFFSET, ITABLE_ENTRY_SIZE, IndexError,
    OBJECT_CLASS_META_OFFSET, OBJECT_HEADER_SIZE, RUNTIME_CLASS_METAS_SYMBOL,
    STRING_HASH_FIELD_OFFSET, SafepointTables, StringLiteralSlot, StringLiteralTable,
    cmp_pred_to_intcc, compute_array_elem_addr, declare_runtime_import, emit_binop, emit_class_id,
    emit_euler_interval_check, emit_id_in_interval, emit_inline_bounds_check,
    emit_inline_null_check, emit_int_div, emit_typed_load, emit_typed_store, emit_unary,
    emit_zero_array, emit_zero_payload_tail, get_or_declare_local, get_or_define_string_data,
    inline_array_max_len, is_jrt_ptr, pliron_to_clif_type, record_ssa_value,
};
use super::{NullLocations, float_ops, frame_table};
use crate::{
    CompilerError,
    jrt_dialect::{
        DispatchSlot, JrtAllocArrayOp, JrtAllocObjectOp, JrtArrayLengthOp, JrtArrayLoadOp,
        JrtArrayStoreOp, JrtBinOp, JrtBrOp, JrtCCallOp, JrtCallOp, JrtCallRuntimeOp,
        JrtCastProofCheckOp, JrtCatchExceptionOp, JrtCheckCastArrayOp, JrtCheckCastClassOp,
        JrtCheckCastInterfaceOp, JrtCheckExceptionOp, JrtCheckReceiverOp, JrtClassSwitchOp,
        JrtClassWordOp, JrtClearExceptionOp, JrtCondBrOp, JrtConstClassOp, JrtConstF32Op,
        JrtConstF64Op, JrtConstI32Op, JrtConstI64Op, JrtConstNullOp, JrtConstPrimitiveClassOp,
        JrtConstStringOp, JrtCurrentThreadOp, JrtDispatchCheckOp, JrtEnumLabelOp,
        JrtFieldFactCheckOp, JrtGlobalAddrOp, JrtICmpOp, JrtITableCallOp, JrtInitClassCheckOp,
        JrtInitClassOp, JrtInstanceOfArrayOp, JrtInstanceOfClassOp, JrtInstanceOfFoldCheckOp,
        JrtInstanceOfInterfaceOp, JrtLoadCheckOp, JrtLoadFieldOp, JrtLoadGlobalOp, JrtLocalLoadOp,
        JrtLocalStoreOp, JrtMainArgsOp, JrtMonitorEnterOp, JrtMonitorExitOp, JrtMultiNewArrayOp,
        JrtNativeLoadOp, JrtNativeStoreOp, JrtNonnullFieldCheckOp, JrtNonnullFoldCheckOp,
        JrtNonnullParamCheckOp, JrtNonnullResultCheckOp, JrtNullCheckOp, JrtPollSignalOp,
        JrtPtrCmpOp, JrtRegisterGlobalRootOp, JrtReturnOp, JrtSelectOp, JrtStoreFieldOp,
        JrtStoreGlobalOp, JrtStringHashCodeOp, JrtSwitchOp, JrtThrowOp, JrtUnaryOp,
        JrtUnwindReturnOp, JrtVTableCallOp, JrtViewLoadOp, JrtViewStoreOp, TypeTestTarget,
        is_primitive_array_meta,
    },
    layout::{ProgramLayout, offset_i32},
    lowering::JrtFrames,
    opt::ProofChecks,
};

/// Object-safe subset of `cranelift_module::Module` required during function-body emission.
pub(super) trait ModuleEmitter {
    fn pointer_type(&self) -> ClifType;
    fn make_signature(&self) -> Signature;
    fn declare_function(
        &mut self,
        name: &str,
        linkage: Linkage,
        sig: &Signature,
    ) -> Result<FuncId, CompilerError>;
    fn declare_data(
        &mut self,
        name: &str,
        linkage: Linkage,
        writable: bool,
        tls: bool,
    ) -> Result<DataId, CompilerError>;
    fn declare_local_data(&mut self) -> Result<DataId, CompilerError>;
    fn define_data(&mut self, id: DataId, desc: &DataDescription) -> Result<(), CompilerError>;
    fn declare_func_in_func(
        &mut self,
        func: FuncId,
        ir_func: &mut cranelift_codegen::ir::Function,
    ) -> cranelift_codegen::ir::FuncRef;
    /// What `ir_func` calls `data`, declared on the first use and kept in `refs`.
    fn data_in_func(
        &mut self,
        refs: &mut DataRefs,
        data: DataId,
        ir_func: &mut cranelift_codegen::ir::Function,
    ) -> GlobalValue;
}

/// The data items one function refers to. Cranelift takes two global values for two addresses,
/// even when both name one item, and keeps a copy of each outside a loop.
#[derive(Default)]
pub(super) struct DataRefs(FxHashMap<DataId, GlobalValue>);

/// The runtime's socket calls and name lookups that can wait.
const SOCKET_WAITS: [&str; 8] = [
    "jrt_names_lookup",
    "jrt_names_reverse",
    "jrt_net_urgent",
    "jrt_net_accept",
    "jrt_net_connect",
    "jrt_net_read",
    "jrt_net_write",
    "jrt_net_close",
];

impl<M: Module> ModuleEmitter for M {
    fn pointer_type(&self) -> ClifType {
        self.target_config().pointer_type()
    }

    fn make_signature(&self) -> Signature {
        Module::make_signature(self)
    }

    fn declare_function(
        &mut self,
        name: &str,
        linkage: Linkage,
        sig: &Signature,
    ) -> Result<FuncId, CompilerError> {
        Module::declare_function(self, name, linkage, sig)
            .map_err(|e| CompilerError::Codegen(e.to_string()))
    }

    fn declare_data(
        &mut self,
        name: &str,
        linkage: Linkage,
        writable: bool,
        tls: bool,
    ) -> Result<DataId, CompilerError> {
        Module::declare_data(self, name, linkage, writable, tls)
            .map_err(|e| CompilerError::Codegen(e.to_string()))
    }

    fn declare_local_data(&mut self) -> Result<DataId, CompilerError> {
        Module::declare_anonymous_data(self, false, false)
            .map_err(|e| CompilerError::Codegen(e.to_string()))
    }

    fn define_data(&mut self, id: DataId, desc: &DataDescription) -> Result<(), CompilerError> {
        Module::define_data(self, id, desc).map_err(|e| CompilerError::Codegen(e.to_string()))
    }

    fn declare_func_in_func(
        &mut self,
        func: FuncId,
        ir_func: &mut cranelift_codegen::ir::Function,
    ) -> cranelift_codegen::ir::FuncRef {
        Module::declare_func_in_func(self, func, ir_func)
    }

    #[expect(
        clippy::disallowed_methods,
        reason = "`refs` limits this to one declaration for each item in a function"
    )]
    fn data_in_func(
        &mut self,
        refs: &mut DataRefs,
        data: DataId,
        ir_func: &mut cranelift_codegen::ir::Function,
    ) -> GlobalValue {
        *refs
            .0
            .entry(data)
            .or_insert_with(|| Module::declare_data_in_func(self, data, ir_func))
    }
}

/// Shared module-level state threaded across function codegen calls.
/// Where dispatch finds the method of a devirtualized call, the symbol of its direct target,
/// and the call as an abort names it.
pub(super) struct DispatchTrap {
    pub slot: DispatchSlot,
    pub target_symbol: String,
    pub text: String,
}

/// The process the emitted code runs in.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Host {
    /// An executable of its own.
    Executable,
    /// The compiler's process, under the JIT, whose process-wide state `main` leaves alone.
    Compiler,
}

/// An object's lock word, and the address of the running task's thin word for a lock held once.
#[derive(Clone, Copy)]
struct MonitorWord {
    obj: ClifValue,
    word: ClifValue,
    tag_addr: ClifValue,
}

/// What the inline path does to a thin word its task already holds.
struct NestedPath {
    /// The levels above one that the word must be below.
    limit: u32,
    /// What is added to the word.
    step: i64,
}

/// What compiled code reads of the running task: its thin word and thin-lock count, which the
/// inline monitor paths read, and its `Thread`.
#[derive(Clone, Copy)]
pub(super) struct TaskData {
    pub current_thread: DataId,
    pub tag: DataId,
    pub thin_locks: DataId,
}

pub(super) struct ModuleCodegenState {
    pub ptr_ty: ClifType,
    pub host: Host,
    pub pending_exc_data: DataId,
    pub stack_limit_data: DataId,
    /// `JRT_POLL_REQUESTED`, in a program that polls it.
    pub poll_requested_data: Option<DataId>,
    /// The program calls C, or loads a library, whose code runs as it loads.
    pub calls_c: bool,
    /// The program calls C and can register a hook, so a stop signal watches for a call that
    /// does not return.
    pub watches_c_calls: bool,
    /// `JRT_CURRENT_THREAD`, `JRT_MONITOR_TAG` and `JRT_THIN_LOCKS`, in a program that can start a
    /// task.
    pub task_data: Option<TaskData>,
    /// C calls Java, so each call to C records where it is made from.
    pub upcalls: bool,
    /// The calls to C of the function being compiled, by number: the frame chain, and in a
    /// program with callbacks the data object that describes the call.
    pub c_sites: Vec<(ChainId, Option<DataId>)>,
    pub c_site_count: usize,
    pub gc_alloc_data: DataId,
    pub size_class_table_data: DataId,
    pub globals: FxHashMap<String, DataId>,
    pub meta_datas: FxHashMap<String, DataId>,
    pub string_datas: StringLiteralTable,
    /// The slot of each primitive class literal the code loads, by descriptor letter.
    pub primitive_classes: BTreeMap<char, DataId>,
    pub proof_checks: ProofChecks,
    /// The `ClassMeta` symbols of the classes reachability counted as never instantiated, when
    /// proof checks trap; empty otherwise.
    pub uncounted_metas: FxHashSet<String>,
    /// What each devirtualized call's check needs, when proof checks trap; empty otherwise.
    pub dispatch_traps: FxHashMap<Arc<DispatchCall>, DispatchTrap>,
    /// Count of devirtualized call sites named for `jrt_dispatch_check`, for unique symbols.
    pub dispatch_sites: usize,
    /// The interface id and itable slot of each interface some emitted itable holds, by the
    /// symbol of the interface's `ClassMeta`.
    pub itable_slots: FxHashMap<String, (u32, usize)>,
    /// The itable `main` installs in the runtime's `Class` record, and its length, in a program
    /// that needs one.
    pub class_itable: Option<(DataId, usize)>,
    /// The name each function's removed-check traps print, defined once per function even when
    /// the function is lowered again.
    pub check_names: FxHashMap<String, DataId>,
    /// `JRT_NO_SWITCH`, in a program with threads whose proof checks trap.
    pub no_switch_data: Option<DataId>,
    /// The name each checked method leaves in the marker, defined once per method even when
    /// the method is lowered again.
    pub no_switch_names: FxHashMap<String, DataId>,
    pub internal_funcs: FxHashMap<String, (FuncId, Signature)>,
    /// The entry of each method reachability analysis removed but a table or an enum `values()`
    /// registration still names, by the method's symbol.
    pub removed_entries: FxHashMap<String, FuncId>,
    pub runtime_funcs: FxHashMap<String, FuncId>,
    /// The methods a `jrt.uncalled_method` marks, which have no function.
    pub uncalled: FxHashSet<String>,
    /// Ops that continue the lowering of the `java` op before them; see `LoweredProgram`.
    pub continuations: FxHashSet<Ptr<Operation>>,
    /// The frame chain of every `jrt` op, for the frame table.
    pub frames: JrtFrames,
    /// The embedded resource table, when the program has resources.
    pub resource_table: Option<DataId>,
    pub signature_table: Option<DataId>,
    /// Static fields that start as a string literal, with the literal's slot.
    pub string_globals: Vec<(DataId, StringLiteralSlot)>,
    /// The `ClassInitRecord` of each class initialized at first use.
    pub init_records: BTreeMap<String, DataId>,
}

impl ModuleCodegenState {
    /// The function of the method `symbol`, for a reference to it, or `None` when the program
    /// defines none. Panics for a method left out as uncalled, since something refers to it.
    pub fn java_func(&self, symbol: &str) -> Option<FuncId> {
        assert!(
            !self.uncalled.contains(symbol),
            "`{symbol}` is referred to, but it was left out as uncalled"
        );
        self.internal_funcs.get(symbol).map(|&(id, _)| id)
    }

    /// Whether the program runs the method `symbol`: from its own function, or only from copies
    /// inlined into its callers.
    pub fn runs(&self, symbol: &str) -> bool {
        self.internal_funcs.contains_key(symbol) || self.uncalled.contains(symbol)
    }
}

/// Per-function Cranelift emission context passed to every `EmitCranelift` implementation.
pub(super) struct CodegenCx<'a, 'b> {
    pub ctx: &'a Context,
    pub builder: FunctionBuilder<'b>,
    pub module: &'a mut dyn ModuleEmitter,
    pub state: &'a mut ModuleCodegenState,
    pub is_c_main: bool,
    /// The function's symbol, which a trapped removed check prints.
    func_name: String,
    /// Lives here so that no reference outlasts the function that declares it.
    data_refs: DataRefs,
    pub block_map: FxHashMap<Ptr<BasicBlock>, ClifBlock>,
    pub value_map: FxHashMap<Value, ClifValue>,
    pub locals: FxHashMap<(u16, ClifType, bool), Variable>,
    pub unwind_exit_bb: ClifBlock,
    pub unwind_exit_used: bool,
    /// In a method checked for switching, what [`CodegenCx::emit_no_switch_enter`] replaced.
    no_switch_caller: Option<ClifValue>,
    /// Where an exception from the current op goes, when an exception check covers it.
    handler_bb: Option<ClifBlock>,
    /// Whether that check comes right after the current op, so the op needs none of its own.
    checked_next: bool,
    may_have_thrown: bool,
    /// The indirect calls that go to C. No other indirect call of a function leaves its pending
    /// exception as it was.
    pub c_calls: FxHashSet<Inst>,
    /// The current op's frame chain.
    pub chain: Option<ChainId>,
    /// The chain of its report of a null reference, when the exception has a message.
    pub null_chain: Option<ChainId>,
    /// The pieces of every concatenation of the function, one at a time.
    concat_slot: Option<StackSlot>,
}

impl<'a, 'b> CodegenCx<'a, 'b> {
    #[allow(
        clippy::too_many_arguments,
        reason = "One argument for each field the caller chooses."
    )]
    pub fn new(
        ctx: &'a Context,
        mut builder: FunctionBuilder<'b>,
        module: &'a mut dyn ModuleEmitter,
        state: &'a mut ModuleCodegenState,
        is_c_main: bool,
        func_name: String,
        block_map: FxHashMap<Ptr<BasicBlock>, ClifBlock>,
        value_map: FxHashMap<Value, ClifValue>,
    ) -> Self {
        // Shared abnormal-exit block that returns a dummy zero value while keeping the pending
        // exception active for the caller.
        let unwind_exit_bb = builder.create_block();
        builder.set_cold_block(unwind_exit_bb);
        Self {
            ctx,
            builder,
            module,
            state,
            is_c_main,
            func_name,
            data_refs: DataRefs::default(),
            block_map,
            value_map,
            locals: FxHashMap::default(),
            unwind_exit_bb,
            unwind_exit_used: false,
            no_switch_caller: None,
            handler_bb: None,
            checked_next: false,
            may_have_thrown: false,
            c_calls: FxHashSet::default(),
            chain: None,
            null_chain: None,
            concat_slot: None,
        }
    }

    /// The stack array for a concatenation's pieces, at least `size` bytes. Nothing runs between
    /// its first write and the call that reads it, so a function has one.
    fn concat_slot(&mut self, size: u32) -> StackSlot {
        let align = align_of::<brolga_rt::ConcatPiece>().trailing_zeros();
        let func = &mut *self.builder.func;
        let slot = *self.concat_slot.get_or_insert_with(|| {
            func.create_sized_stack_slot(StackSlotData::new(
                StackSlotKind::ExplicitSlot,
                size,
                u8::try_from(align).expect("small alignment"),
            ))
        });
        let data = &mut func.sized_stack_slots[slot];
        data.size = data.size.max(size);
        slot
    }

    pub fn ptr_ty(&self) -> ClifType {
        self.state.ptr_ty
    }

    /// The address of `data`.
    pub fn data_address(&mut self, data: DataId) -> ClifValue {
        let value = self
            .module
            .data_in_func(&mut self.data_refs, data, self.builder.func);
        self.builder.ins().symbol_value(self.state.ptr_ty, value)
    }

    /// A 1-bit flag for an exception being pending.
    pub fn has_pending_exception(&mut self) -> ClifValue {
        let address = self.data_address(self.state.pending_exc_data);
        let exception =
            self.builder
                .ins()
                .load(self.state.ptr_ty, MemFlagsData::trusted(), address, 0);
        self.builder.ins().icmp_imm_s(IntCC::NotEqual, exception, 0)
    }

    /// The address of `JRT_NO_SWITCH`.
    fn no_switch_address(&mut self) -> ClifValue {
        let data = self
            .state
            .no_switch_data
            .expect("a checked method is compiled with the marker imported");
        self.data_address(data)
    }

    /// Records that the function being entered cannot switch tasks, so the scheduler aborts if
    /// it is asked to. Goes in the entry block, which dominates every way out.
    pub(super) fn emit_no_switch_enter(&mut self) -> Result<(), CompilerError> {
        let symbol = self.func_name.clone();
        let data = match self.state.no_switch_names.get(&symbol) {
            Some(&data) => data,
            None => {
                let mut name = symbol.clone().into_bytes();
                name.push(0);
                let sym = format!("jnoswitch_{symbol}");
                let data = super::define_readonly_bytes(self.module, &sym, &name, 1)?;
                self.state.no_switch_names.insert(symbol, data);
                data
            }
        };
        let ptr_ty = self.ptr_ty();
        let name = self.data_address(data);
        let address = self.no_switch_address();
        let caller = self
            .builder
            .ins()
            .load(ptr_ty, MemFlagsData::trusted(), address, 0);
        self.builder
            .ins()
            .store(MemFlagsData::trusted(), name, address, 0);
        self.no_switch_caller = Some(caller);
        Ok(())
    }

    /// Restores the caller's marker, before a return.
    pub(super) fn emit_no_switch_exit(&mut self) {
        let Some(caller) = self.no_switch_caller else {
            return;
        };
        let address = self.no_switch_address();
        self.builder
            .ins()
            .store(MemFlagsData::trusted(), caller, address, 0);
    }

    pub fn begin_op(&mut self, handler_bb: Option<ClifBlock>, checked_next: bool) {
        self.handler_bb = handler_bb;
        self.checked_next = checked_next;
        self.may_have_thrown = false;
    }

    /// After an op that may leave an exception pending, branches to the handler, or out of the
    /// function, unless the next op is the check that does so.
    pub fn finish_op(&mut self) {
        if self.may_have_thrown && !self.checked_next && !self.is_c_main {
            self.test_pending();
        }
    }

    /// Branches to the handler, or out of the function, when an exception is pending.
    pub fn test_pending(&mut self) {
        let target = self.throw_target();
        let has_exc = self.has_pending_exception();
        let cont_bb = self.builder.create_block();
        self.builder.ins().brif(has_exc, target, &[], cont_bb, &[]);
        self.builder.switch_to_block(cont_bb);
    }

    /// Throws `StackOverflowError` and leaves through the unwind exit when the stack pointer is
    /// below `JRT_STACK_LIMIT`. The caller tests the pending exception after the call, as after
    /// any call.
    pub fn emit_stack_check(&mut self) -> Result<(), CompilerError> {
        let ptr_ty = self.state.ptr_ty;
        let addr = self.data_address(self.state.stack_limit_data);
        let limit = self
            .builder
            .ins()
            .load(ptr_ty, MemFlagsData::trusted(), addr, 0);
        let sp = self.builder.ins().get_stack_pointer(ptr_ty);
        let over = self.builder.ins().icmp(IntCC::UnsignedLessThan, sp, limit);
        let overflow_bb = self.builder.create_block();
        self.builder.set_cold_block(overflow_bb);
        let cont_bb = self.builder.create_block();
        self.builder
            .ins()
            .brif(over, overflow_bb, &[], cont_bb, &[]);
        self.builder.switch_to_block(overflow_bb);
        self.call_runtime_void("jrt_throw_stack_overflow", &[])?;
        self.unwind_exit_used = true;
        self.builder.ins().jump(self.unwind_exit_bb, &[]);
        self.builder.switch_to_block(cont_bb);
        Ok(())
    }

    /// Calls the runtime when [`JRT_POLL_REQUESTED`](brolga_rt::shutdown::JRT_POLL_REQUESTED)
    /// is set. The task may switch inside the call and returns from it, so the references live
    /// across it are in its stack map.
    pub fn emit_signal_poll(&mut self) -> Result<(), CompilerError> {
        let data = self
            .state
            .poll_requested_data
            .expect("a program that polls declares the poll request");
        let addr = self.data_address(data);
        let requested = self
            .builder
            .ins()
            .load(types::I8, MemFlagsData::trusted(), addr, 0);
        let poll_bb = self.builder.create_block();
        self.builder.set_cold_block(poll_bb);
        let cont_bb = self.builder.create_block();
        self.builder
            .ins()
            .brif(requested, poll_bb, &[], cont_bb, &[]);
        self.builder.switch_to_block(poll_bb);
        let poll = if self.state.watches_c_calls {
            "jrt_signal_poll_c_calls"
        } else {
            "jrt_signal_poll"
        };
        self.call_runtime_void(poll, &[])?;
        self.builder.ins().jump(cont_bb, &[]);
        self.builder.switch_to_block(cont_bb);
        Ok(())
    }

    /// Loads `JRT_CURRENT_THREAD`. The load is neither `readonly` nor `can_move`, so Cranelift
    /// takes every call as a write to it and loads it again after one.
    fn emit_current_thread(&mut self) -> ClifValue {
        let data = self
            .state
            .task_data
            .expect("only a program that can start a task keeps a thread for each task");
        let address = self.data_address(data.current_thread);
        self.builder
            .ins()
            .load(self.state.ptr_ty, MemFlagsData::trusted(), address, 0)
    }

    /// Loads the lock word of `obj`, and gives the address of `JRT_THIN_LOCKS`.
    fn load_monitor_word(&mut self, obj: ClifValue) -> (MonitorWord, ClifValue) {
        let data = self
            .state
            .task_data
            .expect("only a program that can start a task lowers a monitor to calls");
        let tag_addr = self.data_address(data.tag);
        let count_addr = self.data_address(data.thin_locks);
        let flags = MemFlagsData::trusted();
        let word = self
            .builder
            .ins()
            .load(types::I32, flags, obj, GC_HEADER_WORD_OFFSET);
        (
            MonitorWord {
                obj,
                word,
                tag_addr,
            },
            count_addr,
        )
    }

    /// Branches to a fast block when `first` is nonzero, which `first_path` fills. Otherwise a
    /// thin word of the running task at fewer than `nested.limit` levels above one has
    /// `nested.step` added to it, and any other word goes to the cold call of `slow`. All paths
    /// continue after the op.
    fn emit_monitor_paths(
        &mut self,
        held: MonitorWord,
        first: ClifValue,
        nested: NestedPath,
        slow: &str,
        first_path: impl FnOnce(&mut FunctionBuilder),
    ) -> Result<(), CompilerError> {
        let first_bb = self.builder.create_block();
        let nested_bb = self.builder.create_block();
        let step_bb = self.builder.create_block();
        let slow_bb = self.builder.create_block();
        // Out of line, so a first entry and a last exit fall through.
        for cold in [nested_bb, step_bb, slow_bb] {
            self.builder.set_cold_block(cold);
        }
        let done_bb = self.builder.create_block();
        self.builder
            .ins()
            .brif(first, first_bb, &[], nested_bb, &[]);
        self.builder.switch_to_block(first_bb);
        first_path(&mut self.builder);
        self.builder.ins().jump(done_bb, &[]);

        // The word minus the tag is `(count - 1) << THIN_COUNT_SHIFT` for this task's thin
        // word. Rotating it right leaves every other word at `THIN_MAX` or above.
        self.builder.switch_to_block(nested_bb);
        let flags = MemFlagsData::trusted();
        let tag = self.builder.ins().load(types::I32, flags, held.tag_addr, 0);
        let distance = self.builder.ins().isub(held.word, tag);
        let levels = self
            .builder
            .ins()
            .rotr_imm_u(distance, i64::from(THIN_COUNT_SHIFT));
        let fits =
            self.builder
                .ins()
                .icmp_imm_u(IntCC::UnsignedLessThan, levels, i64::from(nested.limit));
        self.builder.ins().brif(fits, step_bb, &[], slow_bb, &[]);
        self.builder.switch_to_block(step_bb);
        let word = self.builder.ins().iadd_imm_s(held.word, nested.step);
        self.builder
            .ins()
            .store(flags, word, held.obj, GC_HEADER_WORD_OFFSET);
        self.builder.ins().jump(done_bb, &[]);

        self.builder.switch_to_block(slow_bb);
        self.call_runtime_void(slow, &[held.obj])?;
        self.builder.ins().jump(done_bb, &[]);
        self.builder.switch_to_block(done_bb);
        Ok(())
    }

    pub fn mark_may_have_thrown(&mut self) {
        self.may_have_thrown = true;
    }

    /// In a slow path whose call may leave an exception pending, branches to the handler, or out
    /// of the function, unless the next op is the check that does so. The fast path pays nothing.
    pub fn check_thrown_in_slow_path(&mut self) {
        self.may_have_thrown = true;
        self.finish_op();
        self.may_have_thrown = false;
    }

    /// The address of `class`'s `ClassInitRecord`.
    pub fn init_record_addr(&mut self, class: &str) -> ClifValue {
        let data_id = *self
            .state
            .init_records
            .get(class)
            .unwrap_or_else(|| panic!("a guard for {class}, which has no init record"));
        self.data_address(data_id)
    }

    pub fn throw_target(&mut self) -> ClifBlock {
        self.handler_bb.unwrap_or_else(|| {
            self.unwind_exit_used = true;
            self.unwind_exit_bb
        })
    }

    pub fn operand<O: Op>(&self, op: &O, idx: usize) -> ClifValue {
        let val = op.get_operation().deref(self.ctx).get_operand(idx);
        self.value_map[&val]
    }

    pub fn operands<O: Op>(&self, op: &O) -> Vec<ClifValue> {
        op.get_operation()
            .deref(self.ctx)
            .operands()
            .map(|v| self.value_map[&v])
            .collect()
    }

    pub fn bind(&mut self, pliron_val: Value, clif_val: ClifValue) {
        record_ssa_value(
            self.ctx,
            &mut self.builder,
            &mut self.value_map,
            pliron_val,
            clif_val,
        );
    }

    pub fn meta_addr(&mut self, sym: &str, kind_label: &str) -> Result<ClifValue, CompilerError> {
        let data_id = *self
            .state
            .meta_datas
            .get(sym)
            .ok_or_else(|| CompilerError::Codegen(format!("missing {kind_label}: {sym}")))?;
        Ok(self.data_address(data_id))
    }

    pub fn global_addr(&mut self, sym: &str) -> Result<ClifValue, CompilerError> {
        let data_id = *self
            .state
            .globals
            .get(sym)
            .ok_or_else(|| CompilerError::Codegen(format!("undeclared global: {sym}")))?;
        Ok(self.data_address(data_id))
    }

    pub fn call_runtime_void(
        &mut self,
        symbol: &str,
        args: &[ClifValue],
    ) -> Result<(), CompilerError> {
        super::call_runtime_void(
            &mut self.builder,
            self.module,
            &mut self.state.runtime_funcs,
            symbol,
            args,
        )
    }

    pub fn call_runtime_helper(
        &mut self,
        symbol: &str,
        args: &[ClifValue],
        ret_ty: ClifType,
    ) -> Result<ClifValue, CompilerError> {
        super::call_runtime_helper(
            &mut self.builder,
            self.module,
            &mut self.state.runtime_funcs,
            symbol,
            args,
            ret_ty,
        )
    }

    fn null_locations(&self) -> NullLocations {
        NullLocations::new(self.chain, self.null_chain)
    }

    /// Branches around a `System.arraycopy` of no elements that the runtime would return from
    /// without doing anything: both arrays are of one array class and both positions lie within
    /// theirs. Leaves the builder in the block for the call, which is to jump to the returned
    /// block. `None`, and no code, for a constant length other than 0.
    fn skip_empty_arraycopy(&mut self, args: &[ClifValue]) -> Option<ClifBlock> {
        let &[src, src_pos, dst, dst_pos, length] = args else {
            unreachable!("arraycopy takes five arguments");
        };
        let dfg = &self.builder.func.dfg;
        if let ValueDef::Result(inst, _) = dfg.value_def(length)
            && let InstructionData::UnaryImm {
                opcode: Opcode::Iconst,
                imm,
            } = dfg.insts[inst]
            && imm.bits() != 0
        {
            return None;
        }
        let ptr_ty = self.ptr_ty();
        let trusted = MemFlagsData::trusted();
        let checks = self.builder.create_block();
        let classes = self.builder.create_block();
        let ranges = self.builder.create_block();
        let call = self.builder.create_block();
        let done = self.builder.create_block();
        self.builder.ins().brif(length, call, &[], checks, &[]);

        self.builder.switch_to_block(checks);
        let has_src = self.builder.ins().icmp_imm_u(IntCC::NotEqual, src, 0);
        let has_dst = self.builder.ins().icmp_imm_u(IntCC::NotEqual, dst, 0);
        let both = self.builder.ins().band(has_src, has_dst);
        self.builder.ins().brif(both, classes, &[], call, &[]);

        self.builder.switch_to_block(classes);
        let meta = self
            .builder
            .ins()
            .load(ptr_ty, trusted, src, OBJECT_CLASS_META_OFFSET);
        let dst_meta = self
            .builder
            .ins()
            .load(ptr_ty, trusted, dst, OBJECT_CLASS_META_OFFSET);
        let flags = self
            .builder
            .ins()
            .load(types::I32, trusted, meta, CLASS_META_FLAGS_OFFSET);
        let array = self
            .builder
            .ins()
            .band_imm_u(flags, i64::from(CLASS_FLAG_ARRAY));
        let same = self.builder.ins().icmp(IntCC::Equal, meta, dst_meta);
        let none = self.builder.ins().iconst(types::I32, 0);
        let kind = self.builder.ins().select(same, array, none);
        self.builder.ins().brif(kind, ranges, &[], call, &[]);

        // Unsigned, so that a negative position is out of range too.
        self.builder.switch_to_block(ranges);
        let src_length = self
            .builder
            .ins()
            .load(types::I32, trusted, src, ARRAY_LENGTH_OFFSET);
        let dst_length = self
            .builder
            .ins()
            .load(types::I32, trusted, dst, ARRAY_LENGTH_OFFSET);
        let in_src = self
            .builder
            .ins()
            .icmp(IntCC::UnsignedLessThanOrEqual, src_pos, src_length);
        let in_dst = self
            .builder
            .ins()
            .icmp(IntCC::UnsignedLessThanOrEqual, dst_pos, dst_length);
        let within = self.builder.ins().band(in_src, in_dst);
        self.builder.ins().brif(within, done, &[], call, &[]);

        self.builder.switch_to_block(call);
        Some(done)
    }

    /// Calls `symbol`, which raises `NullPointerException` for a null reference, with the
    /// exception's message on the call.
    fn call_reporting_null<T>(&mut self, call: impl FnOnce(&mut Self) -> T) -> T {
        self.builder
            .set_srcloc(frame_table::chain_srcloc(self.null_chain.or(self.chain)));
        let result = call(self);
        self.builder
            .set_srcloc(frame_table::chain_srcloc(self.chain));
        result
    }

    pub fn emit_null_check(&mut self, obj: ClifValue) -> Result<(), CompilerError> {
        let throw_bb = self.throw_target();
        let locations = self.null_locations();
        emit_inline_null_check(
            &mut self.builder,
            self.module,
            &mut self.state.runtime_funcs,
            obj,
            locations,
            throw_bb,
        )
    }

    pub fn emit_bounds_check(
        &mut self,
        arr: ClifValue,
        idx: ClifValue,
        skip_null: bool,
        error: IndexError,
    ) -> Result<(), CompilerError> {
        let throw_bb = self.throw_target();
        let locations = self.null_locations();
        emit_inline_bounds_check(
            &mut self.builder,
            self.module,
            &mut self.state.runtime_funcs,
            arr,
            idx,
            skip_null,
            error,
            locations,
            throw_bb,
        )
    }

    /// Checks `obj` for null, or traps the check when the optimizer proved `obj` non-null.
    pub fn null_check_unless_proven(
        &mut self,
        obj: ClifValue,
        proven: bool,
    ) -> Result<(), CompilerError> {
        if proven {
            self.trap_removed_null_check(obj)
        } else {
            self.emit_null_check(obj)
        }
    }

    /// Checks `obj` for null where the optimizer proved it non-null, when removed checks trap.
    pub fn trap_removed_null_check(&mut self, obj: ClifValue) -> Result<(), CompilerError> {
        if self.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let is_null = self.builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
        self.abort_if(is_null, RemovedCheck::Null)
    }

    /// Checks `idx` against the length of the non-null `arr` where the optimizer proved it in
    /// bounds, when removed checks trap.
    pub fn trap_removed_bounds_check(
        &mut self,
        arr: ClifValue,
        idx: ClifValue,
    ) -> Result<(), CompilerError> {
        if self.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let len = self.builder.ins().load(
            types::I32,
            MemFlagsData::trusted(),
            arr,
            ARRAY_LENGTH_OFFSET,
        );
        let oob = self
            .builder
            .ins()
            .icmp(IntCC::UnsignedGreaterThanOrEqual, idx, len);
        self.abort_if(oob, RemovedCheck::Bounds)
    }

    /// Branches to a cold block that reports `check` in this function and aborts when `failed`
    /// is set, and continues in a new block otherwise.
    fn abort_if(&mut self, failed: ClifValue, check: RemovedCheck) -> Result<(), CompilerError> {
        let name = self.func_name.clone();
        self.abort_naming(failed, check, &name)
    }

    /// Aborts when `failed` is set, reporting `check` against the function or method `name`.
    fn abort_naming(
        &mut self,
        failed: ClifValue,
        check: RemovedCheck,
        name: &str,
    ) -> Result<(), CompilerError> {
        let fail_bb = self.builder.create_block();
        let ok_bb = self.builder.create_block();
        self.builder.set_cold_block(fail_bb);
        self.builder.ins().brif(failed, fail_bb, &[], ok_bb, &[]);

        self.builder.switch_to_block(fail_bb);
        let ptr_ty = self.ptr_ty();
        let data_id = match self.state.check_names.get(name) {
            Some(&id) => id,
            None => {
                let sym = format!("jcheckname_{name}");
                let id = super::define_readonly_bytes(self.module, &sym, name.as_bytes(), 1)?;
                self.state.check_names.insert(name.to_owned(), id);
                id
            }
        };
        let name_ptr = self.data_address(data_id);
        let len = i64::try_from(name.len()).expect("function name length fits");
        let len = self.builder.ins().iconst(ptr_ty, len);
        let kind = self
            .builder
            .ins()
            .iconst(types::I32, i64::from(check as u32));
        self.call_runtime_void("jrt_removed_check_failed", &[kind, name_ptr, len])?;
        self.builder
            .ins()
            .trap(cranelift_codegen::ir::TrapCode::unwrap_user(1));

        self.builder.switch_to_block(ok_bb);
        Ok(())
    }

    /// Numbers a call to C with frame chain `chain` among those of the function, and in a
    /// program with callbacks gives the data object that will describe it.
    fn number_c_call(&mut self, chain: ChainId) -> Result<(usize, Option<DataId>), CompilerError> {
        let number = self.state.c_site_count;
        self.state.c_site_count += 1;
        if let Some(&(_, data)) = self.state.c_sites.get(number) {
            self.state.c_sites[number] = (chain, data);
            return Ok((number, data));
        }
        let data = if self.state.upcalls {
            Some(self.module.declare_local_data()?)
        } else {
            None
        };
        self.state.c_sites.push((chain, data));
        Ok((number, data))
    }

    /// Writes down the call to C that follows: the site first, then the frame pointer, which
    /// makes the record valid. Returns the record's address.
    fn record_c_call(&mut self, site: DataId) -> Result<ClifValue, CompilerError> {
        let boundary = self
            .module
            .declare_data("JRT_C_BOUNDARY", Linkage::Import, true, false)?;
        let boundary = self.data_address(boundary);
        let site = self.data_address(site);
        let frame = self.builder.ins().get_frame_pointer(self.state.ptr_ty);
        let volatile = MemFlagsData::trusted().with_volatile(true);
        self.builder.ins().store(volatile, site, boundary, 0);
        self.builder.ins().store(volatile, frame, boundary, 8);
        Ok(boundary)
    }

    /// Ends the program unless the call to C came back to the frame that made it, and clears
    /// the record.
    fn end_c_call(&mut self, boundary: ClifValue) -> Result<(), CompilerError> {
        let volatile = MemFlagsData::trusted().with_volatile(true);
        let recorded = self
            .builder
            .ins()
            .load(self.state.ptr_ty, volatile, boundary, 8);
        let frame = self.builder.ins().get_frame_pointer(self.state.ptr_ty);
        let same = self.builder.ins().icmp(IntCC::Equal, recorded, frame);
        let ok = self.builder.create_block();
        let bad = self.builder.create_block();
        self.builder.set_cold_block(bad);
        self.builder.ins().brif(same, ok, &[], bad, &[]);
        self.builder.switch_to_block(bad);
        self.call_runtime_void("jrt_c_call_unbalanced", &[])?;
        self.builder
            .ins()
            .trap(cranelift_codegen::ir::TrapCode::unwrap_user(1));
        self.builder.switch_to_block(ok);
        let zero = self.builder.ins().iconst(self.state.ptr_ty, 0);
        self.builder.ins().store(volatile, zero, boundary, 8);
        Ok(())
    }

    pub fn emit_c_main_prologue(
        &mut self,
        layout: &ProgramLayout,
        tables: &SafepointTables,
    ) -> Result<(), CompilerError> {
        let ptr_ty = self.state.ptr_ty;
        // The hook goes first, so no runtime code can panic under Rust's default hook, which
        // reads `RUST_BACKTRACE` and prints instruction pointers.
        if self.state.host == Host::Executable {
            self.call_runtime_void("jrt_install_panic_hook", &[])?;
        }
        self.call_runtime_void("jrt_install_signal_handlers", &[])?;
        if self.state.proof_checks == ProofChecks::Trap {
            // A stress collection looks for references into stacks, task stacks included.
            let tasks = self.state.java_func(crate::tasks::RUNNER_SYMBOL.as_str());
            let check = if tasks.is_some() {
                "JRT_TASK_STACK_CHECK"
            } else {
                "JRT_STACK_CHECK"
            };
            let check = self
                .module
                .declare_data(check, Linkage::Import, false, false)?;
            let check = self.data_address(check);
            self.call_runtime_void("jrt_arm_stack_check", &[check])?;
        }
        let runner = self
            .state
            .java_func(crate::shutdown::RUNNER_SYMBOL.as_str());
        if let Some(func_id) = runner {
            let fref = self.module.declare_func_in_func(func_id, self.builder.func);
            let address = self.builder.ins().func_addr(ptr_ty, fref);
            self.call_runtime_void("jrt_set_shutdown_runner", &[address])?;
            // After the hooks' handler, which this one stands in front of.
            if let Some(sites) = tables.c_call_sites {
                let sites = self.data_address(sites);
                self.call_runtime_void("jrt_watch_c_calls", &[sites])?;
            }
        }
        if let Some(func_id) = self.state.java_func(crate::upcalls::RUN_SYMBOL.as_str()) {
            let fref = self.module.declare_func_in_func(func_id, self.builder.func);
            let address = self.builder.ins().func_addr(ptr_ty, fref);
            self.call_runtime_void("jrt_upcalls_init", &[address])?;
        }
        let task_runner = self.state.java_func(crate::tasks::RUNNER_SYMBOL.as_str());
        if let Some(func_id) = task_runner {
            let fref = self.module.declare_func_in_func(func_id, self.builder.func);
            let address = self.builder.ins().func_addr(ptr_ty, fref);
            // A task's stack keeps room for C the same way it keeps room below a check.
            let c_stack = if tables.calls_c {
                brolga_rt::limits::C_STACK
            } else {
                0
            };
            let below_check = i64::try_from(tables.below_check + c_stack)
                .expect("the stack below a check fits in i64");
            let below_check = self.builder.ins().iconst(ptr_ty, below_check);
            // A program that can register a hook waits so that its hooks can run.
            let paths = if runner.is_some() {
                "JRT_HOOK_TASK_PATHS"
            } else {
                "JRT_TASK_PATHS"
            };
            let paths = self
                .module
                .declare_data(paths, Linkage::Import, false, false)?;
            let paths = self.data_address(paths);
            // The deadlock report reads each thread's name and id without running Java.
            let thread = layout
                .laid_out_class("java/lang/Thread")
                .expect("a program that reaches the task runner lays out Thread");
            let field = |name: &str, descriptor: &str| {
                let key = (
                    "java/lang/Thread".to_owned(),
                    name.to_owned(),
                    descriptor.to_owned(),
                );
                let offset = thread
                    .fields
                    .get(&key)
                    .unwrap_or_else(|| panic!("Thread has the field {name} {descriptor}"))
                    .offset;
                i64::from(offset)
            };
            let name = self
                .builder
                .ins()
                .iconst(ptr_ty, field("name", "Ljava/lang/String;"));
            let tid = self.builder.ins().iconst(ptr_ty, field("tid", "J"));
            self.call_runtime_void(
                "jrt_set_task_runner",
                &[address, below_check, paths, name, tid],
            )?;
            // With threads, a socket call that would block parks its thread instead. Every
            // method is lowered before `main`, so the imports say which calls the program has.
            if SOCKET_WAITS
                .iter()
                .any(|symbol| self.state.runtime_funcs.contains_key(*symbol))
            {
                let paths =
                    self.module
                        .declare_data("JRT_IO_PATHS", Linkage::Import, false, false)?;
                let paths = self.data_address(paths);
                self.call_runtime_void("jrt_set_io_paths", &[paths])?;
            }
            if tables.calls_c {
                self.call_runtime_void("jrt_native_task_guard", &[])?;
            }
        }
        let entries_ptr = match tables.entries_data {
            Some(id) => self.data_address(id),
            None => self.builder.ins().iconst(ptr_ty, 0),
        };
        let entries_len = self.builder.ins().iconst(ptr_ty, tables.entries_len as i64);
        let offsets_ptr = match tables.offsets_data {
            Some(id) => self.data_address(id),
            None => self.builder.ins().iconst(ptr_ty, 0),
        };
        let offsets_len = self.builder.ins().iconst(ptr_ty, tables.offsets_len as i64);
        self.call_runtime_void(
            "jrt_gc_init_stack_maps",
            &[entries_ptr, entries_len, offsets_ptr, offsets_len],
        )?;
        let frame_table = tables
            .frame_table
            .expect("the frame table is emitted before the C-ABI `main`");
        let frame_table = self.data_address(frame_table);
        self.call_runtime_void("jrt_init_frame_table", &[frame_table])?;
        for (data, init) in [
            (tables.frame_classes, "jrt_init_frame_classes"),
            (tables.frame_descriptors, "jrt_init_frame_descriptors"),
        ] {
            if let Some(data) = data {
                let data = self.data_address(data);
                self.call_runtime_void(init, &[data])?;
            }
        }

        // The runtime's class table comes first, because interning the literals below
        // allocates strings, which carry String's record.
        let table = self.meta_addr(RUNTIME_CLASS_METAS_SYMBOL, "runtime class table")?;
        self.call_runtime_void("jrt_init_runtime_class_metas", &[table])?;
        if let Some((data, len)) = self.state.class_itable {
            let itable = self.data_address(data);
            let len = i64::try_from(len).expect("an itable's length fits in i64");
            let len = self.builder.ins().iconst(types::I32, len);
            self.call_runtime_void("jrt_set_class_itable", &[itable, len])?;
        }

        let class_count = self
            .builder
            .ins()
            .iconst(ptr_ty, self.state.meta_datas.len() as i64);
        self.call_runtime_void("jrt_reserve_class_objects", &[class_count])?;

        let ordered_strings = self.state.string_datas.ordered.clone();
        if !ordered_strings.is_empty() {
            let count = self
                .builder
                .ins()
                .iconst(ptr_ty, ordered_strings.len() as i64);
            self.call_runtime_void("jrt_reserve_interned_strings", &[count])?;
        }
        for slot in ordered_strings {
            let str_ptr = self.data_address(slot.bytes_id);
            let len_val = self.builder.ins().iconst(ptr_ty, slot.unit_len as i64);
            let obj =
                self.call_runtime_helper("jrt_string_literal", &[str_ptr, len_val], ptr_ty)?;
            let slot_addr = self.data_address(slot.slot_id);
            self.builder
                .ins()
                .store(MemFlagsData::trusted(), obj, slot_addr, 0);
        }

        // The runtime keeps every `Class` object alive, so the slots are not roots.
        let primitive_classes: Vec<(char, DataId)> = self
            .state
            .primitive_classes
            .iter()
            .map(|(&descriptor, &slot_id)| (descriptor, slot_id))
            .collect();
        for (descriptor, slot_id) in primitive_classes {
            let letter = self
                .builder
                .ins()
                .iconst(types::I32, i64::from(u32::from(descriptor)));
            let obj = self.call_runtime_helper("jrt_primitive_class", &[letter], ptr_ty)?;
            let slot_addr = self.data_address(slot_id);
            self.builder
                .ins()
                .store(MemFlagsData::trusted(), obj, slot_addr, 0);
        }

        // Fields with a `String` `ConstantValue` hold their literal before any `<clinit>` runs.
        let string_globals = self.state.string_globals.clone();
        for (global_id, slot) in string_globals {
            let slot_addr = self.data_address(slot.slot_id);
            let obj = self
                .builder
                .ins()
                .load(ptr_ty, MemFlagsData::trusted(), slot_addr, 0);
            let global_addr = self.data_address(global_id);
            self.builder
                .ins()
                .store(MemFlagsData::trusted(), obj, global_addr, 0);
        }

        if let Some(table_id) = self.state.resource_table {
            let table = self.data_address(table_id);
            self.call_runtime_void("jrt_register_resources", &[table])?;
        }
        if let Some(table_id) = self.state.signature_table {
            let table = self.data_address(table_id);
            self.call_runtime_void("jrt_register_signatures", &[table])?;
        }

        // Every record's `error` slot is a root before any initializer can fail.
        let records: Vec<DataId> = self.state.init_records.values().copied().collect();
        for &record_id in &records {
            let record = self.data_address(record_id);
            let error_at = std::mem::offset_of!(brolga_rt::class_init::ClassInitRecord, error);
            let slot = self.builder.ins().iadd_imm_s(record, error_at as i64);
            self.call_runtime_void("jrt_gc_register_global_root", &[slot])?;
        }
        if !records.is_empty() {
            let helpers: Vec<ClifValue> = crate::class_init::HELPERS
                .iter()
                .map(|(name, descriptor)| {
                    let sym =
                        mangle_method_symbol(crate::class_init::HELPER_CLASS, name, descriptor);
                    let func_id = self
                        .state
                        .java_func(&sym)
                        .expect("a program with class records compiles the helpers");
                    let fref = self.module.declare_func_in_func(func_id, self.builder.func);
                    self.builder.ins().func_addr(ptr_ty, fref)
                })
                .collect();
            self.call_runtime_void("jrt_set_class_init_helpers", &helpers)?;
        }

        let enum_registrations: Vec<(DataId, FuncId, Option<DataId>)> = layout
            .laid_out()
            .filter(|cls| cls.is_enum)
            .filter_map(|cls| {
                let values_desc = format!("()[L{};", cls.class_name);
                let values_sym = mangle_method_symbol(&cls.class_name, "values", &values_desc);
                let func_id = match self.state.java_func(&values_sym) {
                    Some(id) => id,
                    None => *self.state.removed_entries.get(&values_sym)?,
                };
                let &meta_id = self.state.meta_datas.get(&cls.meta_symbol)?;
                let record = self.state.init_records.get(&cls.class_name).copied();
                Some((meta_id, func_id, record))
            })
            .collect();
        for (meta_id, func_id, record_id) in enum_registrations {
            let meta_ptr = self.data_address(meta_id);
            let fref = self.module.declare_func_in_func(func_id, self.builder.func);
            let fn_ptr = self.builder.ins().func_addr(ptr_ty, fref);
            let record = match record_id {
                Some(id) => self.data_address(id),
                None => self.builder.ins().iconst(ptr_ty, 0),
            };
            self.call_runtime_void("jrt_register_enum_values", &[meta_ptr, fn_ptr, record])?;
        }
        Ok(())
    }
}

/// `pliron` op interface implemented by every executable `jrt` dialect op for Cranelift emission.
#[op_interface]
pub(super) trait EmitCranelift {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError>;

    fn verify(_op: &dyn Op, _ctx: &Context) -> pliron::result::Result<()>
    where
        Self: Sized,
    {
        Ok(())
    }
}

// --- Constants ---

#[op_interface_impl]
impl EmitCranelift for JrtConstI32Op {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let v = cx
            .builder
            .ins()
            .iconst(types::I32, i64::from(self.value(cx.ctx)));
        cx.value_map.insert(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtConstI64Op {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let v = cx.builder.ins().iconst(types::I64, self.value(cx.ctx));
        cx.value_map.insert(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtConstF32Op {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let v = cx.builder.ins().f32const(f32::from_bits(self.bits(cx.ctx)));
        cx.value_map.insert(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtConstF64Op {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let v = cx.builder.ins().f64const(f64::from_bits(self.bits(cx.ctx)));
        cx.value_map.insert(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtConstNullOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let v = cx.builder.ins().iconst(ptr_ty, 0);
        cx.value_map.insert(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtConstStringOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let units = self.units(cx.ctx);
        let slot = get_or_define_string_data(cx.module, &mut cx.state.string_datas, units)?;
        let obj = if cx.is_c_main {
            let str_ptr = cx.data_address(slot.bytes_id);
            let len_val = cx.builder.ins().iconst(ptr_ty, slot.unit_len as i64);
            cx.call_runtime_helper("jrt_string_literal", &[str_ptr, len_val], ptr_ty)?
        } else {
            let slot_addr = cx.data_address(slot.slot_id);
            cx.builder
                .ins()
                .load(ptr_ty, MemFlagsData::trusted(), slot_addr, 0)
        };
        cx.bind(self.get_result(cx.ctx), obj);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtClassWordOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let word = match self.meta_symbol(cx.ctx) {
            Some(sym) => cx.meta_addr(&sym, "ClassMeta")?,
            None => cx.builder.ins().iconst(types::I64, 0),
        };
        cx.bind(self.get_result(cx.ctx), word);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtConstPrimitiveClassOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        assert!(
            !cx.is_c_main,
            "C main fills the primitive class slots and loads none"
        );
        let ptr_ty = cx.ptr_ty();
        let descriptor = self.descriptor(cx.ctx);
        let slot_id = match cx.state.primitive_classes.get(&descriptor) {
            Some(&slot_id) => slot_id,
            None => {
                let name = format!("jprim_slot_{descriptor}");
                let slot_id = cx.module.declare_data(&name, Linkage::Local, true, false)?;
                let mut slot = DataDescription::new();
                slot.set_align(8);
                slot.define_zeroinit(8);
                cx.module.define_data(slot_id, &slot)?;
                cx.state.primitive_classes.insert(descriptor, slot_id);
                slot_id
            }
        };
        let slot_addr = cx.data_address(slot_id);
        let obj = cx
            .builder
            .ins()
            .load(ptr_ty, MemFlagsData::trusted(), slot_addr, 0);
        cx.bind(self.get_result(cx.ctx), obj);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtConstClassOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let sym = self.meta_symbol(cx.ctx);
        let meta_ptr = cx.meta_addr(&sym, "ClassMeta")?;
        let cls_obj = cx.call_runtime_helper("jrt_class_for_meta", &[meta_ptr], ptr_ty)?;
        cx.bind(self.get_result(cx.ctx), cls_obj);
        Ok(())
    }
}

// --- Locals & Globals ---

#[op_interface_impl]
impl EmitCranelift for JrtLocalLoadOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let res = self.get_result(cx.ctx);
        let res_pliron_ty = res.get_type(cx.ctx);
        let ty = pliron_to_clif_type(cx.ctx, res_pliron_ty, cx.ptr_ty())?;
        let is_ptr = is_jrt_ptr(cx.ctx, res_pliron_ty);
        let var = get_or_declare_local(
            &mut cx.builder,
            &mut cx.locals,
            self.slot(cx.ctx),
            ty,
            is_ptr,
        );
        let v = cx.builder.use_var(var);
        cx.bind(res, v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtLocalStoreOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let orig_opd = self.get_operation().deref(cx.ctx).get_operand(0);
        let val = cx.value_map[&orig_opd];
        let is_ptr = is_jrt_ptr(cx.ctx, orig_opd.get_type(cx.ctx));
        let ty = cx.builder.func.dfg.value_type(val);
        let var = get_or_declare_local(
            &mut cx.builder,
            &mut cx.locals,
            self.slot(cx.ctx),
            ty,
            is_ptr,
        );
        cx.builder.def_var(var, val);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtLoadGlobalOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let sym = self.symbol(cx.ctx);
        let addr = cx.global_addr(&sym)?;
        let res = self.get_result(cx.ctx);
        let ty = pliron_to_clif_type(cx.ctx, res.get_type(cx.ctx), cx.ptr_ty())?;
        let v = cx.builder.ins().load(ty, MemFlagsData::trusted(), addr, 0);
        cx.bind(res, v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtStoreGlobalOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let sym = self.symbol(cx.ctx);
        let addr = cx.global_addr(&sym)?;
        let val = cx.operand(self, 0);
        cx.builder
            .ins()
            .store(MemFlagsData::trusted(), val, addr, 0);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtRegisterGlobalRootOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let sym = self.symbol(cx.ctx);
        let addr = cx.global_addr(&sym)?;
        cx.call_runtime_void("jrt_gc_register_global_root", &[addr])
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtInitClassOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        use brolga_rt::class_init::{CLASS_INIT_DONE, ClassInitRecord};
        let record = cx.init_record_addr(&self.class_name(cx.ctx));
        let state_at = i32::try_from(std::mem::offset_of!(ClassInitRecord, state))
            .expect("record offset fits in i32");
        let state = cx
            .builder
            .ins()
            .uload8(types::I32, MemFlagsData::trusted(), record, state_at);
        let done = cx
            .builder
            .ins()
            .icmp_imm_s(IntCC::Equal, state, i64::from(CLASS_INIT_DONE));
        let slow_bb = cx.builder.create_block();
        let cont_bb = cx.builder.create_block();
        cx.builder.set_cold_block(slow_bb);
        cx.builder.ins().brif(done, cont_bb, &[], slow_bb, &[]);
        cx.builder.switch_to_block(slow_bb);
        cx.call_runtime_void("jrt_init_class", &[record])?;
        cx.check_thrown_in_slow_path();
        cx.builder.ins().jump(cont_bb, &[]);
        cx.builder.switch_to_block(cont_bb);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtInitClassCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        use brolga_rt::class_init::{CLASS_INIT_DONE, CLASS_INIT_IN_PROGRESS, ClassInitRecord};
        if cx.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let class = self.class_name(cx.ctx);
        let record = cx.init_record_addr(&class);
        let state_at = i32::try_from(std::mem::offset_of!(ClassInitRecord, state))
            .expect("record offset fits in i32");
        let state = cx
            .builder
            .ins()
            .uload8(types::I32, MemFlagsData::trusted(), record, state_at);
        let done = cx
            .builder
            .ins()
            .icmp_imm_s(IntCC::Equal, state, i64::from(CLASS_INIT_DONE));
        let started =
            cx.builder
                .ins()
                .icmp_imm_s(IntCC::Equal, state, i64::from(CLASS_INIT_IN_PROGRESS));
        let ready = cx.builder.ins().bor(done, started);
        let failed = cx.builder.ins().bxor_imm_u(ready, 1);
        let name = format!("{} (class {class})", cx.func_name);
        cx.abort_naming(failed, RemovedCheck::ClassInit, &name)
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtEnumLabelOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        use brolga_rt::class_init::{CLASS_INIT_DONE, ClassInitRecord};
        let record = cx.init_record_addr(&self.class_name(cx.ctx));
        let field = cx.global_addr(&self.symbol(cx.ctx))?;
        let res = self.get_result(cx.ctx);
        let ty = pliron_to_clif_type(cx.ctx, res.get_type(cx.ctx), cx.ptr_ty())?;
        let state_at = i32::try_from(std::mem::offset_of!(ClassInitRecord, state))
            .expect("record offset fits in i32");
        let state = cx
            .builder
            .ins()
            .uload8(types::I32, MemFlagsData::trusted(), record, state_at);
        let done = cx
            .builder
            .ins()
            .icmp_imm_s(IntCC::Equal, state, i64::from(CLASS_INIT_DONE));
        let done_bb = cx.builder.create_block();
        let slow_bb = cx.builder.create_block();
        let merge_bb = cx.builder.create_block();
        cx.builder.append_block_param(merge_bb, ty);
        cx.builder.set_cold_block(slow_bb);
        cx.builder.ins().brif(done, done_bb, &[], slow_bb, &[]);

        cx.builder.switch_to_block(done_bb);
        let loaded = cx.builder.ins().load(ty, MemFlagsData::trusted(), field, 0);
        cx.builder.ins().jump(merge_bb, &[BlockArg::Value(loaded)]);

        cx.builder.switch_to_block(slow_bb);
        let looked_up = cx.call_runtime_helper("jrt_enum_label", &[record, field], ty)?;
        cx.check_thrown_in_slow_path();
        cx.builder
            .ins()
            .jump(merge_bb, &[BlockArg::Value(looked_up)]);

        cx.builder.switch_to_block(merge_bb);
        let value = cx.builder.block_params(merge_bb)[0];
        cx.bind(res, value);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtGlobalAddrOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let sym = self.symbol(cx.ctx);
        let addr = cx.global_addr(&sym)?;
        let res = self.get_result(cx.ctx);
        cx.bind(res, addr);
        Ok(())
    }
}

// --- Allocations & Fields ---

/// Emits an inline slab free-list pop for a compile-time-known size class, invoking `emit_init`
/// on the fast path to populate header fields and `emit_slow` on the cold fallback block.
fn emit_const_size_slab_alloc(
    cx: &mut CodegenCx<'_, '_>,
    class_idx: usize,
    aligned_payload: usize,
    total_size: usize,
    emit_init: impl FnOnce(&mut FunctionBuilder, ClifValue),
    emit_slow: impl FnOnce(&mut CodegenCx<'_, '_>) -> Result<ClifValue, CompilerError>,
) -> Result<ClifValue, CompilerError> {
    let ptr_ty = cx.ptr_ty();
    let alloc_base = cx.data_address(cx.state.gc_alloc_data);

    let bytes_live = cx.builder.ins().load(
        ptr_ty,
        MemFlagsData::trusted(),
        alloc_base,
        GC_ALLOC_BYTES_LIVE_OFFSET,
    );
    let new_bytes = cx.builder.ins().iadd_imm_s(bytes_live, total_size as i64);
    let threshold = cx.builder.ins().load(
        ptr_ty,
        MemFlagsData::trusted(),
        alloc_base,
        GC_ALLOC_FAST_THRESHOLD_OFFSET,
    );
    let over_threshold = cx
        .builder
        .ins()
        .icmp(IntCC::UnsignedGreaterThan, new_bytes, threshold);

    let check_free_bb = cx.builder.create_block();
    let fast_bb = cx.builder.create_block();
    let slow_bb = cx.builder.create_block();
    let merge_bb = cx.builder.create_block();
    cx.builder.set_cold_block(slow_bb);
    cx.builder.append_block_param(merge_bb, ptr_ty);

    cx.builder
        .ins()
        .brif(over_threshold, slow_bb, &[], check_free_bb, &[]);

    cx.builder.switch_to_block(check_free_bb);
    let free_list_off =
        i32::try_from(GC_ALLOC_FREE_LISTS_OFFSET + class_idx * GC_ALLOC_FREE_LIST_STRIDE)
            .expect("free-list offset fits in i32");
    let hdr = cx
        .builder
        .ins()
        .load(ptr_ty, MemFlagsData::trusted(), alloc_base, free_list_off);
    let is_empty = cx.builder.ins().icmp_imm_s(IntCC::Equal, hdr, 0);
    cx.builder.ins().brif(is_empty, slow_bb, &[], fast_bb, &[]);

    cx.builder.switch_to_block(fast_bb);
    let next = cx.builder.ins().load(
        ptr_ty,
        MemFlagsData::trusted(),
        hdr,
        GC_FREE_SLOT_NEXT_OFFSET,
    );
    cx.builder
        .ins()
        .store(MemFlagsData::trusted(), next, alloc_base, free_list_off);
    cx.builder.ins().store(
        MemFlagsData::trusted(),
        new_bytes,
        alloc_base,
        GC_ALLOC_BYTES_LIVE_OFFSET,
    );
    assert_eq!(ptr_ty, types::I64, "the slab header is one 64-bit store");
    let header_word = cx
        .builder
        .ins()
        .iconst(types::I64, slab_header_word(total_size) as i64);
    cx.builder.ins().store(
        MemFlagsData::trusted(),
        header_word,
        hdr,
        GC_FREE_SLOT_HEADER_OFFSET,
    );

    let payload = cx.builder.ins().iadd_imm_s(hdr, GC_HEADER_BYTES);
    emit_zero_payload_tail(&mut cx.builder, payload, aligned_payload, ptr_ty);
    emit_init(&mut cx.builder, payload);
    cx.builder.ins().jump(merge_bb, &[BlockArg::Value(payload)]);

    cx.builder.switch_to_block(slow_bb);
    let slow_res = emit_slow(cx)?;
    // The runtime throws `OutOfMemoryError` when the allocation fails.
    cx.check_thrown_in_slow_path();
    cx.builder
        .ins()
        .jump(merge_bb, &[BlockArg::Value(slow_res)]);

    cx.builder.switch_to_block(merge_bb);
    Ok(cx.builder.block_params(merge_bb)[0])
}

/// An object in a stack slot of its own. Its header says it is marked, so the collector stops at
/// it: it has no reference fields, and it is in no slab for the sweep to see.
fn emit_frame_object(
    cx: &mut CodegenCx<'_, '_>,
    meta_ptr: ClifValue,
    aligned_payload: usize,
) -> ClifValue {
    let size = u32::try_from(GC_HEADER_SIZE + aligned_payload).expect("a small object");
    let slot = cx.builder.create_sized_stack_slot(StackSlotData::new(
        StackSlotKind::ExplicitSlot,
        size,
        3,
    ));
    let ptr_ty = cx.ptr_ty();
    let header = cx.builder.ins().stack_addr(ptr_ty, slot, 0);
    let obj = cx.builder.ins().iadd_imm_s(
        header,
        i64::try_from(GC_HEADER_SIZE).expect("a header size"),
    );
    let marked = cx
        .builder
        .ins()
        .iconst(types::I64, FRAME_HEADER_WORD.cast_signed());
    let flags = MemFlagsData::trusted();
    cx.builder.ins().store(flags, marked, header, 0);
    cx.builder
        .ins()
        .store(flags, meta_ptr, obj, OBJECT_CLASS_META_OFFSET);
    let zero = cx.builder.ins().iconst(types::I64, 0);
    for offset in (OBJECT_HEADER_SIZE..aligned_payload).step_by(8) {
        let offset = i32::try_from(offset).expect("a small object");
        cx.builder.ins().store(flags, zero, obj, offset);
    }
    obj
}

#[op_interface_impl]
impl EmitCranelift for JrtAllocObjectOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let sym = self.class_meta_symbol(cx.ctx);
        let meta_ptr = cx.meta_addr(&sym, "ClassMeta")?;
        if cx.state.uncounted_metas.contains(&sym) {
            // The runtime aborts, so the allocation below never runs.
            cx.call_runtime_void("jrt_uncounted_allocation", &[meta_ptr])?;
        }
        let payload_size = (self.instance_size(cx.ctx) as usize).max(OBJECT_HEADER_SIZE);
        let aligned_payload = align_gc_payload(payload_size);
        let total_size = GC_HEADER_SIZE + aligned_payload;

        let obj = if self.in_frame(cx.ctx) {
            emit_frame_object(cx, meta_ptr, aligned_payload)
        } else if let Some(class_idx) = size_class_for(total_size) {
            emit_const_size_slab_alloc(
                cx,
                class_idx,
                aligned_payload,
                total_size,
                |b, obj_fast| {
                    b.ins().store(
                        MemFlagsData::trusted(),
                        meta_ptr,
                        obj_fast,
                        OBJECT_CLASS_META_OFFSET,
                    );
                },
                |cx| cx.call_runtime_helper("jrt_alloc_object", &[meta_ptr], ptr_ty),
            )?
        } else {
            let obj = cx.call_runtime_helper("jrt_alloc_object", &[meta_ptr], ptr_ty)?;
            cx.mark_may_have_thrown();
            obj
        };

        cx.bind(self.get_result(cx.ctx), obj);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtAllocArrayOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let sym = self.array_meta_symbol(cx.ctx);
        let meta_ptr = cx.meta_addr(&sym, "array meta")?;
        let elem_size = self.elem_size(cx.ctx) as usize;
        let max_inline_len = inline_array_max_len(elem_size);
        let len_pliron = self.get_operation().deref(cx.ctx).get_operand(0);
        let const_len = len_pliron
            .defining_op()
            .and_then(|def| Operation::get_op::<JrtConstI32Op>(def, cx.ctx))
            .map(|k| k.value(cx.ctx));
        let len = cx.operand(self, 0);

        if let Some(n) = const_len {
            if n >= 0 && (n as u32) <= max_inline_len {
                let payload_size = ARRAY_PAYLOAD_OFFSET + (n as usize) * elem_size;
                let aligned_payload = align_gc_payload(payload_size);
                let total_size = GC_HEADER_SIZE + aligned_payload;
                assert!(total_size <= INLINE_ARRAY_MAX_TOTAL_SIZE);
                let class_idx = size_class_for(total_size).expect("within inline array bound");
                let arr = emit_const_size_slab_alloc(
                    cx,
                    class_idx,
                    aligned_payload,
                    total_size,
                    |b, arr_fast| {
                        b.ins().store(
                            MemFlagsData::trusted(),
                            meta_ptr,
                            arr_fast,
                            ARRAY_CLASS_META_OFFSET,
                        );
                        b.ins()
                            .store(MemFlagsData::trusted(), len, arr_fast, ARRAY_LENGTH_OFFSET);
                    },
                    |cx| cx.call_runtime_helper("jrt_alloc_array", &[meta_ptr, len], ptr_ty),
                )?;
                cx.bind(self.get_result(cx.ctx), arr);
                return Ok(());
            }

            let arr = cx.call_runtime_helper("jrt_alloc_array", &[meta_ptr, len], ptr_ty)?;
            cx.bind(self.get_result(cx.ctx), arr);
            cx.mark_may_have_thrown();
            return Ok(());
        }

        // Runtime-length inline fast path: one unsigned check rejects negative lengths,
        // `len * elem_size` overflow, and sizes above `INLINE_ARRAY_MAX_TOTAL_SIZE`.
        let max_len_val = cx
            .builder
            .ins()
            .iconst(types::I32, i64::from(max_inline_len));
        let too_large_or_neg = cx
            .builder
            .ins()
            .icmp(IntCC::UnsignedGreaterThan, len, max_len_val);

        let compute_bb = cx.builder.create_block();
        let check_free_bb = cx.builder.create_block();
        let fast_bb = cx.builder.create_block();
        let slow_bb = cx.builder.create_block();
        let merge_bb = cx.builder.create_block();
        cx.builder.set_cold_block(slow_bb);
        cx.builder.append_block_param(merge_bb, ptr_ty);

        cx.builder
            .ins()
            .brif(too_large_or_neg, slow_bb, &[], compute_bb, &[]);

        cx.builder.switch_to_block(compute_bb);
        let len_u64 = cx.builder.ins().uextend(ptr_ty, len);
        let elem_bytes = match elem_size {
            1 => len_u64,
            2 => cx.builder.ins().ishl_imm_u(len_u64, 1),
            4 => cx.builder.ins().ishl_imm_u(len_u64, 2),
            8 => cx.builder.ins().ishl_imm_u(len_u64, 3),
            other => unreachable!("validated array element byte size {other}"),
        };
        let aligned_payload = if elem_size == GC_ALIGN {
            cx.builder.ins().iadd_imm_s(elem_bytes, ARRAY_DATA_OFFSET)
        } else {
            let raw_payload = cx
                .builder
                .ins()
                .iadd_imm_s(elem_bytes, ARRAY_DATA_OFFSET + (GC_ALIGN as i64 - 1));
            cx.builder
                .ins()
                .band_imm_u(raw_payload, !(GC_ALIGN as i64 - 1))
        };
        let total_size = cx
            .builder
            .ins()
            .iadd_imm_s(aligned_payload, GC_HEADER_BYTES);

        let alloc_base = cx.data_address(cx.state.gc_alloc_data);
        let bytes_live = cx.builder.ins().load(
            ptr_ty,
            MemFlagsData::trusted(),
            alloc_base,
            GC_ALLOC_BYTES_LIVE_OFFSET,
        );
        let new_bytes = cx.builder.ins().iadd(bytes_live, total_size);
        let threshold = cx.builder.ins().load(
            ptr_ty,
            MemFlagsData::trusted(),
            alloc_base,
            GC_ALLOC_FAST_THRESHOLD_OFFSET,
        );
        let over_threshold =
            cx.builder
                .ins()
                .icmp(IntCC::UnsignedGreaterThan, new_bytes, threshold);
        cx.builder
            .ins()
            .brif(over_threshold, slow_bb, &[], check_free_bb, &[]);

        cx.builder.switch_to_block(check_free_bb);
        let table_base = cx.data_address(cx.state.size_class_table_data);
        let table_idx = cx
            .builder
            .ins()
            .ushr_imm_u(total_size, i64::from(GC_ALIGN.trailing_zeros()));
        let table_entry_addr = cx.builder.ins().iadd(table_base, table_idx);
        let class_idx =
            cx.builder
                .ins()
                .uload8(ptr_ty, MemFlagsData::trusted(), table_entry_addr, 0);

        let list_byte_off = cx.builder.ins().ishl_imm_u(
            class_idx,
            i64::from(GC_ALLOC_FREE_LIST_STRIDE.trailing_zeros()),
        );
        let free_lists_base = if GC_ALLOC_FREE_LISTS_OFFSET == 0 {
            alloc_base
        } else {
            cx.builder
                .ins()
                .iadd_imm_s(alloc_base, GC_ALLOC_FREE_LISTS_OFFSET as i64)
        };
        let free_list_slot_addr = cx.builder.ins().iadd(free_lists_base, list_byte_off);
        let hdr = cx
            .builder
            .ins()
            .load(ptr_ty, MemFlagsData::trusted(), free_list_slot_addr, 0);
        let is_empty = cx.builder.ins().icmp_imm_s(IntCC::Equal, hdr, 0);
        cx.builder.ins().brif(is_empty, slow_bb, &[], fast_bb, &[]);

        cx.builder.switch_to_block(fast_bb);
        let next = cx.builder.ins().load(
            ptr_ty,
            MemFlagsData::trusted(),
            hdr,
            GC_FREE_SLOT_NEXT_OFFSET,
        );
        cx.builder
            .ins()
            .store(MemFlagsData::trusted(), next, free_list_slot_addr, 0);
        cx.builder.ins().store(
            MemFlagsData::trusted(),
            new_bytes,
            alloc_base,
            GC_ALLOC_BYTES_LIVE_OFFSET,
        );
        // `slab_header_word(0) == 0`, so the header is `total_size` in the size field. The shift
        // and the store assume a 64-bit `total_size`.
        assert_eq!(ptr_ty, types::I64, "the slab header is one 64-bit store");
        let header_word = cx
            .builder
            .ins()
            .ishl_imm_u(total_size, i64::from(GC_HEADER_SIZE_SHIFT));
        cx.builder.ins().store(
            MemFlagsData::trusted(),
            header_word,
            hdr,
            GC_FREE_SLOT_HEADER_OFFSET,
        );

        let arr_fast = cx.builder.ins().iadd_imm_s(hdr, GC_HEADER_BYTES);
        emit_zero_array(&mut cx.builder, arr_fast, aligned_payload, ptr_ty);
        cx.builder.ins().store(
            MemFlagsData::trusted(),
            meta_ptr,
            arr_fast,
            ARRAY_CLASS_META_OFFSET,
        );
        cx.builder
            .ins()
            .store(MemFlagsData::trusted(), len, arr_fast, ARRAY_LENGTH_OFFSET);
        cx.builder
            .ins()
            .jump(merge_bb, &[BlockArg::Value(arr_fast)]);

        cx.builder.switch_to_block(slow_bb);
        let arr_slow = cx.call_runtime_helper("jrt_alloc_array", &[meta_ptr, len], ptr_ty)?;
        let throw_bb = cx.throw_target();
        let has_exc = cx.has_pending_exception();
        cx.builder.ins().brif(
            has_exc,
            throw_bb,
            &[],
            merge_bb,
            &[BlockArg::Value(arr_slow)],
        );

        cx.builder.switch_to_block(merge_bb);
        let arr = cx.builder.block_params(merge_bb)[0];
        cx.bind(self.get_result(cx.ctx), arr);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtMainArgsOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let meta = cx.meta_addr(&self.array_meta_symbol(cx.ctx), "array meta")?;
        let argc = cx.operand(self, 0);
        let argv = cx.operand(self, 1);
        let args = cx.call_runtime_helper("jrt_main_args", &[meta, argc, argv], ptr_ty)?;
        cx.bind(self.get_result(cx.ctx), args);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtMultiNewArrayOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let meta = cx.meta_addr(&self.meta(cx.ctx), "array meta")?;
        let counts = cx.operands(self);

        // The counts go to the runtime as a stack array of `i32`, outermost first.
        let count_size = std::mem::size_of::<i32>();
        let slot_size = u32::try_from(counts.len() * count_size).expect("dimension count fits");
        let align_shift = u8::try_from(count_size.trailing_zeros()).expect("small alignment");
        let slot = cx.builder.create_sized_stack_slot(StackSlotData::new(
            StackSlotKind::ExplicitSlot,
            slot_size,
            align_shift,
        ));
        for (i, &count) in counts.iter().enumerate() {
            let offset = i32::try_from(i * count_size).expect("dimension offset fits");
            cx.builder.ins().stack_store(ptr_ty, count, slot, offset);
        }
        let counts_ptr = cx.builder.ins().stack_addr(ptr_ty, slot, 0);
        let dims = i64::try_from(counts.len()).expect("dimension count fits");
        let dims = cx.builder.ins().iconst(types::I32, dims);

        let arr =
            cx.call_runtime_helper("jrt_multianewarray", &[meta, counts_ptr, dims], ptr_ty)?;
        let throw_bb = cx.throw_target();
        let has_exc = cx.has_pending_exception();
        let cont_bb = cx.builder.create_block();
        cx.builder.ins().brif(has_exc, throw_bb, &[], cont_bb, &[]);
        cx.builder.switch_to_block(cont_bb);
        cx.bind(self.get_result(cx.ctx), arr);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtNullCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        cx.null_check_unless_proven(obj, self.is_nonnull(cx.ctx))
    }
}

/// Adds `delta` to the 32-bit counter at `addr`.
fn bump_count(b: &mut FunctionBuilder, addr: ClifValue, delta: i64) {
    let flags = MemFlagsData::trusted();
    let count = b.ins().load(types::I32, flags, addr, 0);
    let count = b.ins().iadd_imm_s(count, delta);
    b.ins().store(flags, count, addr, 0);
}

#[op_interface_impl]
impl EmitCranelift for JrtMonitorEnterOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        let (held, count_addr) = cx.load_monitor_word(obj);
        let unlocked = cx.builder.ins().icmp_imm_u(IntCC::Equal, held.word, 0);
        // A word already at `THIN_MAX` goes to the runtime, which inflates it.
        let nested = NestedPath {
            limit: THIN_MAX - 1,
            step: 1 << THIN_COUNT_SHIFT,
        };
        cx.emit_monitor_paths(held, unlocked, nested, "jrt_monitor_enter", |b| {
            let flags = MemFlagsData::trusted();
            let tag = b.ins().load(types::I32, flags, held.tag_addr, 0);
            b.ins().store(flags, tag, obj, GC_HEADER_WORD_OFFSET);
            bump_count(b, count_addr, 1);
        })
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtMonitorExitOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        let (held, count_addr) = cx.load_monitor_word(obj);
        let flags = MemFlagsData::trusted();
        let tag = cx.builder.ins().load(types::I32, flags, held.tag_addr, 0);
        let once = cx.builder.ins().icmp(IntCC::Equal, held.word, tag);
        let nested = NestedPath {
            limit: THIN_MAX,
            step: -(1 << THIN_COUNT_SHIFT),
        };
        cx.emit_monitor_paths(held, once, nested, "jrt_monitor_exit", |b| {
            let flags = MemFlagsData::trusted();
            let zero = b.ins().iconst(types::I32, 0);
            b.ins().store(flags, zero, obj, GC_HEADER_WORD_OFFSET);
            bump_count(b, count_addr, -1);
        })
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtLoadFieldOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let obj = cx.operand(self, 0);
        let offset = self.offset(cx.ctx) as i32;
        let kind = self.kind(cx.ctx);
        cx.null_check_unless_proven(obj, self.is_nonnull(cx.ctx))?;
        let v = emit_typed_load(&mut cx.builder, obj, offset, kind, ptr_ty);
        cx.bind(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtStoreFieldOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        let val = cx.operand(self, 1);
        let offset = self.offset(cx.ctx) as i32;
        let kind = self.kind(cx.ctx);
        cx.null_check_unless_proven(obj, self.is_nonnull(cx.ctx))?;
        emit_typed_store(&mut cx.builder, obj, offset, kind, val);
        Ok(())
    }
}

// --- Strings ---

#[op_interface_impl]
impl EmitCranelift for JrtStringHashCodeOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let string = cx.operand(self, 0);
        let load_bb = cx.builder.create_block();
        let slow_bb = cx.builder.create_block();
        let merge_bb = cx.builder.create_block();
        cx.builder.append_block_param(merge_bb, types::I32);
        cx.builder.set_cold_block(slow_bb);
        if self.is_nonnull(cx.ctx) {
            cx.trap_removed_null_check(string)?;
            cx.builder.ins().jump(load_bb, &[]);
        } else {
            // The runtime throws for a null receiver.
            cx.builder.ins().brif(string, load_bb, &[], slow_bb, &[]);
        }

        cx.builder.switch_to_block(load_bb);
        let stored = cx.builder.ins().load(
            types::I32,
            MemFlagsData::trusted(),
            string,
            STRING_HASH_FIELD_OFFSET,
        );
        cx.builder
            .ins()
            .brif(stored, merge_bb, &[BlockArg::Value(stored)], slow_bb, &[]);

        cx.builder.switch_to_block(slow_bb);
        let computed = cx.call_reporting_null(|cx| {
            cx.call_runtime_helper("jrt_string_hash_code", &[string], types::I32)
        })?;
        cx.check_thrown_in_slow_path();
        cx.builder
            .ins()
            .jump(merge_bb, &[BlockArg::Value(computed)]);

        cx.builder.switch_to_block(merge_bb);
        let hash = cx.builder.block_params(merge_bb)[0];
        cx.bind(self.get_result(cx.ctx), hash);
        Ok(())
    }
}

// --- Arrays ---

#[op_interface_impl]
impl EmitCranelift for JrtArrayLengthOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let arr = cx.operand(self, 0);
        cx.null_check_unless_proven(arr, self.is_nonnull(cx.ctx))?;
        let len = cx.builder.ins().load(
            types::I32,
            MemFlagsData::trusted(),
            arr,
            ARRAY_LENGTH_OFFSET,
        );
        cx.value_map.insert(self.get_result(cx.ctx), len);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtArrayLoadOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let arr = cx.operand(self, 0);
        let idx = cx.operand(self, 1);
        let kind = self.kind(cx.ctx);
        let nonnull = self.is_nonnull(cx.ctx);
        if nonnull {
            cx.trap_removed_null_check(arr)?;
        }
        if self.is_inbounds(cx.ctx) {
            cx.trap_removed_bounds_check(arr, idx)?;
        } else {
            let error = if self.reads_string_units(cx.ctx) {
                IndexError::String
            } else {
                IndexError::Array
            };
            cx.emit_bounds_check(arr, idx, nonnull, error)?;
        }
        let elem_addr = compute_array_elem_addr(&mut cx.builder, arr, idx, kind, ptr_ty);
        let v = emit_typed_load(&mut cx.builder, elem_addr, 0, kind, ptr_ty);
        cx.bind(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtArrayStoreOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let arr = cx.operand(self, 0);
        let idx = cx.operand(self, 1);
        let val = cx.operand(self, 2);
        let kind = self.kind(cx.ctx);
        let nonnull = self.is_nonnull(cx.ctx);
        if nonnull {
            cx.trap_removed_null_check(arr)?;
        }
        if self.is_inbounds(cx.ctx) {
            cx.trap_removed_bounds_check(arr, idx)?;
        } else {
            cx.emit_bounds_check(arr, idx, nonnull, IndexError::Array)?;
        }
        if self.is_type_checked(cx.ctx) {
            emit_array_store_check(cx, arr, val, IllegalStore::Throw)?;
        } else if kind == ElemKind::Ref && cx.state.proof_checks == ProofChecks::Trap {
            emit_array_store_check(cx, arr, val, IllegalStore::Abort)?;
        }
        let val = if kind == ElemKind::ByteOrBoolean {
            narrow_for_byte_or_boolean_array(cx, arr, val)
        } else {
            val
        };
        let elem_addr = compute_array_elem_addr(&mut cx.builder, arr, idx, kind, ptr_ty);
        emit_typed_store(&mut cx.builder, elem_addr, 0, kind, val);
        Ok(())
    }
}

/// `val` as `bastore` stores it into `arr`: only the low bit for a `boolean[]`, unchanged for a
/// `byte[]` (whose store keeps the low eight bits). The array's class record says which it is.
fn narrow_for_byte_or_boolean_array(
    cx: &mut CodegenCx<'_, '_>,
    arr: ClifValue,
    val: ClifValue,
) -> ClifValue {
    let ptr_ty = cx.ptr_ty();
    let flags = MemFlagsData::trusted();
    let meta = cx
        .builder
        .ins()
        .load(ptr_ty, flags, arr, ARRAY_CLASS_META_OFFSET);
    let class_flags = cx
        .builder
        .ins()
        .load(types::I32, flags, meta, CLASS_META_FLAGS_OFFSET);
    let boolean_bit = cx
        .builder
        .ins()
        .band_imm_u(class_flags, i64::from(CLASS_FLAG_BOOLEAN_ARRAY));
    let is_boolean = cx.builder.ins().icmp_imm_s(IntCC::NotEqual, boolean_bit, 0);
    let low_bit = cx.builder.ins().iconst(types::I32, 1);
    let every_bit = cx.builder.ins().iconst(types::I32, -1);
    let mask = cx.builder.ins().select(is_boolean, low_bit, every_bit);
    cx.builder.ins().band(val, mask)
}

/// What an array store check does with an illegal store.
#[derive(Clone, Copy)]
enum IllegalStore {
    /// Throws the `ArrayStoreException` that `jrt_array_store_check` sets.
    Throw,
    /// Aborts when `jrt_array_store_allowed` refuses, for a check the optimizer removed that
    /// removed checks trap.
    Abort,
}

/// Checks that the element type of the non-null array `arr` admits the reference `val`. A
/// null `val` passes, and so does a value whose class lies in the array's element interval;
/// anything else, such as an interface element type, asks the runtime in a cold block, which
/// throws or aborts as `illegal` says.
fn emit_array_store_check(
    cx: &mut CodegenCx<'_, '_>,
    arr: ClifValue,
    val: ClifValue,
    illegal: IllegalStore,
) -> Result<(), CompilerError> {
    let ptr_ty = cx.ptr_ty();
    let check_bb = cx.builder.create_block();
    let slow_bb = cx.builder.create_block();
    let store_bb = cx.builder.create_block();
    cx.builder.set_cold_block(slow_bb);

    let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, val, 0);
    cx.builder.ins().brif(is_null, store_bb, &[], check_bb, &[]);

    cx.builder.switch_to_block(check_bb);
    let flags = MemFlagsData::trusted();
    let val_meta = cx
        .builder
        .ins()
        .load(ptr_ty, flags, val, OBJECT_CLASS_META_OFFSET);
    let val_in = cx
        .builder
        .ins()
        .load(types::I32, flags, val_meta, CLASS_META_EULER_IN_OFFSET);
    let arr_meta = cx
        .builder
        .ins()
        .load(ptr_ty, flags, arr, ARRAY_CLASS_META_OFFSET);
    let elem_in =
        cx.builder
            .ins()
            .load(types::I32, flags, arr_meta, CLASS_META_ELEM_EULER_IN_OFFSET);
    let elem_out = cx.builder.ins().load(
        types::I32,
        flags,
        arr_meta,
        CLASS_META_ELEM_EULER_OUT_OFFSET,
    );
    let diff = cx.builder.ins().isub(val_in, elem_in);
    let span = cx.builder.ins().isub(elem_out, elem_in);
    let fits = cx
        .builder
        .ins()
        .icmp(IntCC::UnsignedLessThanOrEqual, diff, span);
    cx.builder.ins().brif(fits, store_bb, &[], slow_bb, &[]);

    cx.builder.switch_to_block(slow_bb);
    match illegal {
        IllegalStore::Throw => {
            cx.call_runtime_void("jrt_array_store_check", &[arr, val])?;
            cx.test_pending();
        }
        IllegalStore::Abort => {
            let legal =
                cx.call_runtime_helper("jrt_array_store_allowed", &[arr, val], types::I32)?;
            let failed = cx.builder.ins().icmp_imm_s(IntCC::Equal, legal, 0);
            cx.abort_if(failed, RemovedCheck::ArrayStore)?;
        }
    }
    cx.builder.ins().jump(store_bb, &[]);

    cx.builder.switch_to_block(store_bb);
    Ok(())
}

// --- Calls & Dispatch ---

#[op_interface_impl]
impl EmitCranelift for JrtVTableCallOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let src_op = self.get_operation();
        let args = cx.operands(self);
        let receiver = args[0];

        let mut sig = cx.module.make_signature();
        for &arg in &args {
            sig.params
                .push(AbiParam::new(cx.builder.func.dfg.value_type(arg)));
        }
        let ret_ty = if src_op.deref(cx.ctx).get_num_results() > 0 {
            let ty = pliron_to_clif_type(
                cx.ctx,
                src_op.deref(cx.ctx).get_result(0).get_type(cx.ctx),
                ptr_ty,
            )?;
            sig.returns.push(AbiParam::new(ty));
            Some(ty)
        } else {
            None
        };
        let sig_ref = cx.builder.import_signature(sig);
        let slot_off = offset_i32(self.slot(cx.ctx) * 8);

        cx.null_check_unless_proven(receiver, self.is_nonnull(cx.ctx))?;
        let meta_ptr = cx.builder.ins().load(
            ptr_ty,
            MemFlagsData::trusted(),
            receiver,
            OBJECT_CLASS_META_OFFSET,
        );
        let vtable_ptr = cx.builder.ins().load(
            ptr_ty,
            MemFlagsData::trusted(),
            meta_ptr,
            CLASS_META_VTABLE_OFFSET,
        );
        let fn_ptr = cx
            .builder
            .ins()
            .load(ptr_ty, MemFlagsData::trusted(), vtable_ptr, slot_off);
        let inst = cx.builder.ins().call_indirect(sig_ref, fn_ptr, &args);
        if ret_ty.is_some() {
            let res = cx.builder.inst_results(inst)[0];
            let pliron_res = src_op.deref(cx.ctx).get_result(0);
            cx.bind(pliron_res, res);
        }
        cx.mark_may_have_thrown();
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtDispatchCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        if cx.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let ptr_ty = cx.ptr_ty();
        let receiver = cx.operand(self, 0);
        let trap = &cx.state.dispatch_traps[&self.call(cx.ctx)];
        let target_func = cx.state.java_func(&trap.target_symbol);
        let site = format!("{}: {}", cx.func_name, trap.text);
        let (interface_id, slot) = match trap.slot {
            DispatchSlot::VTable { slot } => (DISPATCH_VTABLE, slot),
            DispatchSlot::ITable { interface_id, slot } => {
                assert_ne!(
                    interface_id, DISPATCH_VTABLE,
                    "an interface id marks the vtable"
                );
                (interface_id, slot)
            }
        };
        let interface_id = cx.builder.ins().iconst(types::I32, i64::from(interface_id));
        let slot = cx.builder.ins().iconst(types::I32, i64::from(slot));
        // A target with no compiled function is selected by no counted class's table.
        let expected = match target_func {
            Some(func_id) => {
                let fref = cx.module.declare_func_in_func(func_id, cx.builder.func);
                cx.builder.ins().func_addr(ptr_ty, fref)
            }
            None => cx.builder.ins().iconst(ptr_ty, 0),
        };
        let data_sym = format!("jdispatch_{}", cx.state.dispatch_sites);
        cx.state.dispatch_sites += 1;
        let data_id = super::define_readonly_bytes(cx.module, &data_sym, site.as_bytes(), 1)?;
        let site_ptr = cx.data_address(data_id);
        let site_len = i64::try_from(site.len()).expect("site length fits");
        let site_len = cx.builder.ins().iconst(ptr_ty, site_len);
        cx.call_runtime_void(
            "jrt_dispatch_check",
            &[receiver, interface_id, slot, expected, site_ptr, site_len],
        )
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtITableCallOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let src_op = self.get_operation();
        let args = cx.operands(self);
        let receiver = args[0];
        let interface_meta = self.interface_meta(cx.ctx);
        let slot = self.slot(cx.ctx);
        let fn_ptr = match cx.state.itable_slots.get(&interface_meta).copied() {
            Some((interface_id, itable_slot)) => emit_itable_entry_load(
                cx,
                receiver,
                &interface_meta,
                interface_id,
                itable_slot,
                slot,
            )?,
            None => emit_itable_lookup(cx, receiver, &interface_meta, slot)?,
        };

        let mut sig = cx.module.make_signature();
        for &arg in &args {
            sig.params
                .push(AbiParam::new(cx.builder.func.dfg.value_type(arg)));
        }
        let ret_ty = if src_op.deref(cx.ctx).get_num_results() > 0 {
            let ty = pliron_to_clif_type(
                cx.ctx,
                src_op.deref(cx.ctx).get_result(0).get_type(cx.ctx),
                ptr_ty,
            )?;
            sig.returns.push(AbiParam::new(ty));
            Some(ty)
        } else {
            None
        };
        let sig_ref = cx.builder.import_signature(sig);

        let inst = cx.builder.ins().call_indirect(sig_ref, fn_ptr, &args);
        if ret_ty.is_some() {
            let res = cx.builder.inst_results(inst)[0];
            let pliron_res = src_op.deref(cx.ctx).get_result(0);
            cx.bind(pliron_res, res);
        }
        cx.mark_may_have_thrown();
        Ok(())
    }
}

/// Calls `jrt_itable_lookup`, which scans the receiver's itable and leaves an exception pending
/// for a receiver that is null or does not implement the interface.
fn emit_itable_lookup(
    cx: &mut CodegenCx<'_, '_>,
    receiver: ClifValue,
    interface_meta: &str,
    slot: u32,
) -> Result<ClifValue, CompilerError> {
    let meta = cx.meta_addr(interface_meta, "interface meta")?;
    let slot_val = cx.builder.ins().iconst(types::I32, i64::from(slot));
    let ptr_ty = cx.ptr_ty();
    let fn_ptr = cx.call_reporting_null(|cx| {
        cx.call_runtime_helper("jrt_itable_lookup", &[receiver, meta, slot_val], ptr_ty)
    })?;
    cx.test_pending();
    Ok(fn_ptr)
}

/// Reads the method from the receiver's itable entry at the interface's slot. A null receiver,
/// a table too short to hold the slot, or an entry for another interface or none, takes the
/// lookup, which throws as the JVM does.
fn emit_itable_entry_load(
    cx: &mut CodegenCx<'_, '_>,
    receiver: ClifValue,
    interface_meta: &str,
    interface_id: u32,
    itable_slot: usize,
    slot: u32,
) -> Result<ClifValue, CompilerError> {
    let ptr_ty = cx.ptr_ty();
    let trusted = MemFlagsData::trusted();
    let entry_off = itable_slot * ITABLE_ENTRY_SIZE;
    let id_off = offset_i32(entry_off + ITABLE_ENTRY_ID_OFFSET);
    let methods_off = offset_i32(entry_off + ITABLE_ENTRY_METHODS_OFFSET);
    let method_off = offset_i32(usize::try_from(slot).expect("a slot fits in usize") * 8);

    let meta_bb = cx.builder.create_block();
    let entry_bb = cx.builder.create_block();
    let found_bb = cx.builder.create_block();
    let lookup_bb = cx.builder.create_block();
    let merge_bb = cx.builder.create_block();
    cx.builder.set_cold_block(lookup_bb);
    cx.builder.append_block_param(merge_bb, ptr_ty);

    cx.builder
        .ins()
        .brif(receiver, meta_bb, &[], lookup_bb, &[]);

    cx.builder.switch_to_block(meta_bb);
    let class_meta = cx
        .builder
        .ins()
        .load(ptr_ty, trusted, receiver, OBJECT_CLASS_META_OFFSET);
    let len = cx.builder.ins().load(
        types::I32,
        trusted,
        class_meta,
        CLASS_META_ITABLE_LEN_OFFSET,
    );
    let in_table = emit_slot_in_table(&mut cx.builder, len, itable_slot);
    cx.builder
        .ins()
        .brif(in_table, entry_bb, &[], lookup_bb, &[]);

    cx.builder.switch_to_block(entry_bb);
    let table = cx
        .builder
        .ins()
        .load(ptr_ty, trusted, class_meta, CLASS_META_ITABLE_OFFSET);
    let id = cx.builder.ins().load(types::I32, trusted, table, id_off);
    let hit = cx
        .builder
        .ins()
        .icmp_imm_u(IntCC::Equal, id, i64::from(interface_id));
    cx.builder.ins().brif(hit, found_bb, &[], lookup_bb, &[]);

    cx.builder.switch_to_block(found_bb);
    let found = if slot == 0 {
        cx.builder.ins().load(
            ptr_ty,
            trusted,
            table,
            offset_i32(entry_off + ITABLE_ENTRY_FIRST_METHOD_OFFSET),
        )
    } else {
        let methods = cx.builder.ins().load(ptr_ty, trusted, table, methods_off);
        cx.builder.ins().load(ptr_ty, trusted, methods, method_off)
    };
    cx.builder.ins().jump(merge_bb, &[BlockArg::Value(found)]);

    cx.builder.switch_to_block(lookup_bb);
    let looked_up = emit_itable_lookup(cx, receiver, interface_meta, slot)?;
    cx.builder
        .ins()
        .jump(merge_bb, &[BlockArg::Value(looked_up)]);

    cx.builder.switch_to_block(merge_bb);
    Ok(cx.builder.block_params(merge_bb)[0])
}

/// Whether an itable of `len` entries, an unsigned 32-bit count, has an entry at `slot`.
fn emit_slot_in_table(builder: &mut FunctionBuilder<'_>, len: ClifValue, slot: usize) -> ClifValue {
    builder.ins().icmp_imm_u(
        IntCC::UnsignedGreaterThan,
        len,
        i64::try_from(slot).expect("an itable slot fits in i64"),
    )
}

#[op_interface_impl]
impl EmitCranelift for JrtCheckReceiverOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let obj = cx.operand(self, 0);
        let meta = self.meta(cx.ctx);
        let runtime_check = match self.rule(cx.ctx) {
            ReceiverRule::InterfaceCall => "jrt_check_receiver",
            ReceiverRule::InterfaceSpecial => "jrt_check_special_receiver",
        };
        let test_bb = cx.builder.create_block();
        let done_bb = cx.builder.create_block();
        // A null receiver passes, and the call after the check reports it.
        cx.builder.ins().brif(obj, test_bb, &[], done_bb, &[]);
        cx.builder.switch_to_block(test_bb);
        for range in self.ranges(cx.ctx) {
            let TypeTestTarget::Class {
                euler_in,
                euler_out,
            } = range
            else {
                unreachable!("a receiver check tests only class id ranges inline");
            };
            let is_instance =
                emit_euler_interval_check(&mut cx.builder, obj, euler_in, euler_out, ptr_ty);
            let next_bb = cx.builder.create_block();
            cx.builder
                .ins()
                .brif(is_instance, done_bb, &[], next_bb, &[]);
            cx.builder.switch_to_block(next_bb);
        }
        let slow_bb = cx.builder.create_block();
        cx.builder.set_cold_block(slow_bb);
        cx.builder.ins().jump(slow_bb, &[]);
        cx.builder.switch_to_block(slow_bb);
        let meta = cx.meta_addr(&meta, "interface meta")?;
        cx.call_runtime_void(runtime_check, &[obj, meta])?;
        cx.check_thrown_in_slow_path();
        cx.builder.ins().jump(done_bb, &[]);
        cx.builder.switch_to_block(done_bb);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCallOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let src_op = self.get_operation();
        let sym = self.symbol(cx.ctx);
        let callee_id = cx
            .state
            .java_func(&sym)
            .ok_or_else(|| CompilerError::Codegen(format!("undeclared function: {sym}")))?;
        let args = cx.operands(self);
        let callee_ref = cx.module.declare_func_in_func(callee_id, cx.builder.func);
        let has_res = src_op.deref(cx.ctx).get_num_results() > 0;

        if self.checks_receiver_null(cx.ctx) && !args.is_empty() {
            cx.emit_null_check(args[0])?;
        }
        let call_inst = cx.builder.ins().call(callee_ref, &args);
        if has_res {
            let res = cx.builder.inst_results(call_inst)[0];
            let pliron_res = src_op.deref(cx.ctx).get_result(0);
            cx.bind(pliron_res, res);
        }
        cx.mark_may_have_thrown();
        Ok(())
    }
}

/// The entry a program that calls C names in place of `symbol`, for one whose result would be
/// wrong under a rounding mode that C can set.
fn entry_for_c_calls(symbol: &str) -> Option<&'static str> {
    match symbol {
        "jrt_math_sin" => Some("jrt_math_sin_c_calls"),
        "jrt_math_cos" => Some("jrt_math_cos_c_calls"),
        "jrt_math_tan" => Some("jrt_math_tan_c_calls"),
        _ => None,
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCallRuntimeOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let src_op = self.get_operation();
        let mut sym = self.symbol(cx.ctx);
        if cx.state.calls_c
            && let Some(entry) = entry_for_c_calls(&sym)
        {
            sym = entry.into();
        }
        let mut args = cx.operands(self);
        if let Some(&(_, table)) = crate::lowering::RUNTIME_TABLE_ARGUMENTS
            .iter()
            .find(|&&(function, _)| function == sym)
        {
            let table = cx
                .module
                .declare_data(table, Linkage::Import, false, false)?;
            args.push(cx.data_address(table));
        }
        let arg_tys: Vec<ClifType> = args
            .iter()
            .map(|&v| cx.builder.func.dfg.value_type(v))
            .collect();
        let ret_ty = if src_op.deref(cx.ctx).get_num_results() > 0 {
            Some(pliron_to_clif_type(
                cx.ctx,
                src_op.deref(cx.ctx).get_result(0).get_type(cx.ctx),
                cx.ptr_ty(),
            )?)
        } else {
            None
        };
        let callee_id = declare_runtime_import(
            cx.module,
            &mut cx.state.runtime_funcs,
            &sym,
            &arg_tys,
            ret_ty,
        )?;
        let callee_ref = cx.module.declare_func_in_func(callee_id, cx.builder.func);
        let skip = (sym == "jrt_system_arraycopy").then(|| cx.skip_empty_arraycopy(&args));
        // An instance method the runtime implements checks its own receiver.
        let call_inst = cx.call_reporting_null(|cx| cx.builder.ins().call(callee_ref, &args));
        if let Some(Some(done)) = skip {
            cx.builder.ins().jump(done, &[]);
            cx.builder.switch_to_block(done);
        }
        if ret_ty.is_some() {
            let res = cx.builder.inst_results(call_inst)[0];
            let pliron_res = src_op.deref(cx.ctx).get_result(0);
            cx.bind(pliron_res, res);
        }
        let may_throw = brolga_rt::lookup_runtime_fn(&sym)
            .expect("declare_runtime_import checked the symbol")
            .may_throw;
        if !cx.is_c_main && may_throw == brolga_rt::MayThrow::Yes {
            cx.mark_may_have_thrown();
        }
        Ok(())
    }
}

// --- Type Checks ---

#[op_interface_impl]
impl EmitCranelift for JrtInstanceOfClassOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        let target_in = self.euler_in(cx.ctx);
        let target_out = self.euler_out(cx.ctx);
        assert!(
            target_in <= target_out,
            "invalid Euler interval [{target_in}, {target_out}] in jrt.instanceof_class"
        );

        let res = if target_in == 0 && target_out == u32::MAX {
            let non_null = cx.builder.ins().icmp_imm_s(IntCC::NotEqual, obj, 0);
            cx.builder.ins().uextend(types::I32, non_null)
        } else {
            let ptr_ty = cx.ptr_ty();
            let null_bb = cx.builder.create_block();
            let check_bb = cx.builder.create_block();
            let merge_bb = cx.builder.create_block();
            cx.builder.append_block_param(merge_bb, types::I32);

            let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
            cx.builder.ins().brif(is_null, null_bb, &[], check_bb, &[]);

            cx.builder.switch_to_block(null_bb);
            let zero = cx.builder.ins().iconst(types::I32, 0);
            cx.builder.ins().jump(merge_bb, &[BlockArg::Value(zero)]);

            cx.builder.switch_to_block(check_bb);
            let matches =
                emit_euler_interval_check(&mut cx.builder, obj, target_in, target_out, ptr_ty);
            let matches_i32 = cx.builder.ins().uextend(types::I32, matches);
            cx.builder
                .ins()
                .jump(merge_bb, &[BlockArg::Value(matches_i32)]);

            cx.builder.switch_to_block(merge_bb);
            cx.builder.block_params(merge_bb)[0]
        };

        cx.value_map.insert(self.get_result(cx.ctx), res);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCheckCastClassOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        let target_in = self.euler_in(cx.ctx);
        let target_out = self.euler_out(cx.ctx);
        assert!(
            target_in <= target_out,
            "invalid Euler interval [{target_in}, {target_out}] in jrt.checkcast_class"
        );

        if target_in == 0 && target_out == u32::MAX {
            cx.bind(self.get_result(cx.ctx), obj);
            return Ok(());
        }

        let ptr_ty = cx.ptr_ty();
        let check_bb = cx.builder.create_block();
        let fail_bb = cx.builder.create_block();
        let ok_bb = cx.builder.create_block();
        cx.builder.set_cold_block(fail_bb);

        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
        cx.builder.ins().brif(is_null, ok_bb, &[], check_bb, &[]);

        cx.builder.switch_to_block(check_bb);
        let matches =
            emit_euler_interval_check(&mut cx.builder, obj, target_in, target_out, ptr_ty);
        cx.builder.ins().brif(matches, ok_bb, &[], fail_bb, &[]);

        cx.builder.switch_to_block(fail_bb);
        let ein = cx.builder.ins().iconst(types::I32, i64::from(target_in));
        let eout = cx.builder.ins().iconst(types::I32, i64::from(target_out));
        let meta = cx.meta_addr(&self.meta(cx.ctx), "class meta")?;
        let _ = cx.call_runtime_helper("jrt_checkcast_class", &[obj, ein, eout, meta], ptr_ty)?;
        let throw_bb = cx.throw_target();
        cx.builder.ins().jump(throw_bb, &[]);

        cx.builder.switch_to_block(ok_bb);
        cx.bind(self.get_result(cx.ctx), obj);
        Ok(())
    }
}

/// Whether the non-null `obj` has exactly the class record `meta`.
fn emit_has_meta(cx: &mut CodegenCx<'_, '_>, obj: ClifValue, meta: ClifValue) -> ClifValue {
    let ptr_ty = cx.ptr_ty();
    let obj_meta = cx.builder.ins().load(
        ptr_ty,
        MemFlagsData::trusted(),
        obj,
        OBJECT_CLASS_META_OFFSET,
    );
    cx.builder.ins().icmp(IntCC::Equal, obj_meta, meta)
}

/// Branches to `yes_bb` when the non-null `obj` has exactly the class record `meta`, and to
/// `no_bb` otherwise.
fn emit_exact_meta_test(
    cx: &mut CodegenCx<'_, '_>,
    obj: ClifValue,
    meta: ClifValue,
    yes_bb: ClifBlock,
    no_bb: ClifBlock,
) {
    let same = emit_has_meta(cx, obj, meta);
    cx.builder.ins().brif(same, yes_bb, &[], no_bb, &[]);
}

#[op_interface_impl]
impl EmitCranelift for JrtInstanceOfArrayOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        let meta = cx.meta_addr(&self.meta(cx.ctx), "array meta")?;
        let exact = is_primitive_array_meta(&self.meta(cx.ctx));
        let test_bb = cx.builder.create_block();
        let merge_bb = cx.builder.create_block();
        cx.builder.append_block_param(merge_bb, types::I32);

        let zero = cx.builder.ins().iconst(types::I32, 0);
        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
        cx.builder
            .ins()
            .brif(is_null, merge_bb, &[BlockArg::Value(zero)], test_bb, &[]);

        cx.builder.switch_to_block(test_bb);
        if exact {
            let same = emit_has_meta(cx, obj, meta);
            let res = cx.builder.ins().uextend(types::I32, same);
            cx.builder.ins().jump(merge_bb, &[BlockArg::Value(res)]);
        } else {
            let slow_bb = cx.builder.create_block();
            let yes_bb = cx.builder.create_block();
            emit_exact_meta_test(cx, obj, meta, yes_bb, slow_bb);

            cx.builder.switch_to_block(yes_bb);
            let one = cx.builder.ins().iconst(types::I32, 1);
            cx.builder.ins().jump(merge_bb, &[BlockArg::Value(one)]);

            cx.builder.switch_to_block(slow_bb);
            let res = cx.call_runtime_helper("jrt_instanceof_array", &[obj, meta], types::I32)?;
            cx.builder.ins().jump(merge_bb, &[BlockArg::Value(res)]);
        }

        cx.builder.switch_to_block(merge_bb);
        let res = cx.builder.block_params(merge_bb)[0];
        cx.value_map.insert(self.get_result(cx.ctx), res);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCheckCastArrayOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let obj = cx.operand(self, 0);
        let meta = cx.meta_addr(&self.meta(cx.ctx), "array meta")?;
        let exact = is_primitive_array_meta(&self.meta(cx.ctx));
        let test_bb = cx.builder.create_block();
        let fail_bb = cx.builder.create_block();
        let ok_bb = cx.builder.create_block();
        cx.builder.set_cold_block(fail_bb);

        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
        cx.builder.ins().brif(is_null, ok_bb, &[], test_bb, &[]);

        cx.builder.switch_to_block(test_bb);
        if exact {
            emit_exact_meta_test(cx, obj, meta, ok_bb, fail_bb);
        } else {
            let slow_bb = cx.builder.create_block();
            emit_exact_meta_test(cx, obj, meta, ok_bb, slow_bb);

            cx.builder.switch_to_block(slow_bb);
            let fits = cx.call_runtime_helper("jrt_instanceof_array", &[obj, meta], types::I32)?;
            cx.builder.ins().brif(fits, ok_bb, &[], fail_bb, &[]);
        }

        cx.builder.switch_to_block(fail_bb);
        let _ = cx.call_runtime_helper("jrt_checkcast_array", &[obj, meta], ptr_ty)?;
        let throw_bb = cx.throw_target();
        cx.builder.ins().jump(throw_bb, &[]);

        cx.builder.switch_to_block(ok_bb);
        cx.bind(self.get_result(cx.ctx), obj);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtInstanceOfInterfaceOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        let id_val = cx
            .builder
            .ins()
            .iconst(types::I32, i64::from(self.interface_id(cx.ctx)));
        let res = cx.call_runtime_helper("jrt_instanceof_interface", &[obj, id_val], types::I32)?;
        cx.value_map.insert(self.get_result(cx.ctx), res);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCheckCastInterfaceOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let obj = cx.operand(self, 0);
        let id_val = cx
            .builder
            .ins()
            .iconst(types::I32, i64::from(self.interface_id(cx.ctx)));
        let meta = cx.meta_addr(&self.meta(cx.ctx), "interface meta")?;
        let res =
            cx.call_runtime_helper("jrt_checkcast_interface", &[obj, id_val, meta], ptr_ty)?;
        cx.bind(self.get_result(cx.ctx), res);
        cx.mark_may_have_thrown();
        Ok(())
    }
}

// --- Exceptions ---

#[op_interface_impl]
impl EmitCranelift for JrtThrowOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let exc = cx.operand(self, 0);
        cx.call_reporting_null(|cx| cx.call_runtime_void("jrt_throw", &[exc]))
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCatchExceptionOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let exc = cx.call_runtime_helper("jrt_get_pending_exception", &[], ptr_ty)?;
        cx.bind(self.get_result(cx.ctx), exc);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtClearExceptionOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        cx.call_runtime_void("jrt_clear_exception", &[])
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtPollSignalOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        // A task never switches at a poll inside library code, where a library object can be
        // half-updated. The runtime checks the same at the poll.
        let frames = &cx.state.frames;
        let chain = frames
            .op_chains
            .get(&self.get_operation())
            .expect("a poll stands in a frame");
        let class = &frames.chains.method(frames.chains.get(*chain).method).class;
        assert!(
            !brolga_frontend::is_library_class(class),
            "a poll stands in library code, in `{class}`"
        );
        cx.emit_signal_poll()
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCurrentThreadOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let thread = cx.emit_current_thread();
        cx.bind(self.get_result(cx.ctx), thread);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCheckExceptionOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let op = self.get_operation().deref(cx.ctx);
        let normal_bb = cx.block_map[&op.get_successor(0)];
        let unwind_bb = cx.block_map[&op.get_successor(1)];
        let has_exc = cx.has_pending_exception();
        cx.builder
            .ins()
            .brif(has_exc, unwind_bb, &[], normal_bb, &[]);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtUnwindReturnOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        cx.unwind_exit_used = true;
        cx.builder.ins().jump(cx.unwind_exit_bb, &[]);
        Ok(())
    }
}

// --- Arithmetic & Comparisons ---

#[op_interface_impl]
impl EmitCranelift for JrtBinOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let lhs = cx.operand(self, 0);
        let rhs = cx.operand(self, 1);
        let kind = self.kind(cx.ctx);
        let ty = cx.builder.func.dfg.value_type(lhs);
        let v = if matches!(kind, JavaBinOpKind::Div | JavaBinOpKind::Rem) && !ty.is_float() {
            let throw_bb = cx.throw_target();
            emit_int_div(
                &mut cx.builder,
                cx.module,
                &mut cx.state.runtime_funcs,
                kind,
                lhs,
                rhs,
                throw_bb,
            )?
        } else {
            emit_binop(
                &mut cx.builder,
                cx.module,
                &mut cx.state.runtime_funcs,
                kind,
                lhs,
                rhs,
            )?
        };
        cx.value_map.insert(self.get_result(cx.ctx), v);
        Ok(())
    }
}

/// Flags for a load or store outside the heap. The address need not be aligned. The checks
/// before it branch around it, so it must stay where it is: these flags do not let it move.
fn native_flags() -> MemFlagsData {
    MemFlagsData::new()
}

/// The flags of an access to an array's bytes at any index: inside the object, as the checks
/// before it prove, and unaligned.
fn view_flags() -> MemFlagsData {
    MemFlagsData::new().with_notrap()
}

#[op_interface_impl]
impl EmitCranelift for JrtViewLoadOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let array = cx.operand(self, 0);
        let index = cx.operand(self, 1);
        let (kind, swap) = (self.elem_kind(cx.ctx), self.order(cx.ctx) == ByteOrder::Big);
        let address =
            compute_array_elem_addr(&mut cx.builder, array, index, ElemKind::Byte, ptr_ty);
        let bits = match kind {
            ElemKind::Short | ElemKind::Char => types::I16,
            ElemKind::Int | ElemKind::Float => types::I32,
            ElemKind::Long | ElemKind::Double => types::I64,
            other => panic!("no view of {other:?}"),
        };
        let mut v = cx.builder.ins().load(bits, view_flags(), address, 0);
        if swap {
            v = cx.builder.ins().bswap(v);
        }
        v = match kind {
            ElemKind::Short => cx.builder.ins().sextend(types::I32, v),
            ElemKind::Char => cx.builder.ins().uextend(types::I32, v),
            ElemKind::Float => cx.builder.ins().bitcast(types::F32, MemFlagsData::new(), v),
            ElemKind::Double => cx.builder.ins().bitcast(types::F64, MemFlagsData::new(), v),
            _ => v,
        };
        cx.bind(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtViewStoreOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ptr_ty = cx.ptr_ty();
        let array = cx.operand(self, 0);
        let index = cx.operand(self, 1);
        let mut v = cx.operand(self, 2);
        let (kind, swap) = (self.elem_kind(cx.ctx), self.order(cx.ctx) == ByteOrder::Big);
        let address =
            compute_array_elem_addr(&mut cx.builder, array, index, ElemKind::Byte, ptr_ty);
        v = match kind {
            ElemKind::Short | ElemKind::Char => cx.builder.ins().ireduce(types::I16, v),
            ElemKind::Float => cx.builder.ins().bitcast(types::I32, MemFlagsData::new(), v),
            ElemKind::Double => cx.builder.ins().bitcast(types::I64, MemFlagsData::new(), v),
            _ => v,
        };
        if swap {
            v = cx.builder.ins().bswap(v);
        }
        cx.builder.ins().store(view_flags(), v, address, 0);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtNativeLoadOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let address = cx.operand(self, 0);
        let flags = native_flags();
        let ins = cx.builder.ins();
        let v = match self.kind(cx.ctx) {
            NativeKind::Byte => ins.sload8(types::I32, flags, address, 0),
            NativeKind::Short => ins.sload16(types::I32, flags, address, 0),
            NativeKind::Int => ins.load(types::I32, flags, address, 0),
            NativeKind::Long => ins.load(types::I64, flags, address, 0),
            NativeKind::Float => ins.load(types::F32, flags, address, 0),
            NativeKind::Double => ins.load(types::F64, flags, address, 0),
        };
        cx.bind(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtNativeStoreOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let address = cx.operand(self, 0);
        let value = cx.operand(self, 1);
        let flags = native_flags();
        let ins = cx.builder.ins();
        match self.kind(cx.ctx) {
            NativeKind::Byte => ins.istore8(flags, value, address, 0),
            NativeKind::Short => ins.istore16(flags, value, address, 0),
            NativeKind::Int | NativeKind::Long | NativeKind::Float | NativeKind::Double => {
                ins.store(flags, value, address, 0)
            }
        };
        Ok(())
    }
}

/// The type a C type has in a signature of the platform's C convention. A narrow one names how it
/// is extended, which a convention that passes it in a register or a stack slot of its own size
/// needs.
fn c_param(ty: CType) -> AbiParam {
    match ty {
        CType::Bool => AbiParam::new(types::I8).uext(),
        CType::I8 => AbiParam::new(types::I8).sext(),
        CType::U16 => AbiParam::new(types::I16).uext(),
        CType::I16 => AbiParam::new(types::I16).sext(),
        CType::I32 => AbiParam::new(types::I32),
        CType::I64 => AbiParam::new(types::I64),
        CType::F32 => AbiParam::new(types::F32),
        CType::F64 => AbiParam::new(types::F64),
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCCallOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let signature = self.signature(cx.ctx);
        let operands = cx.operands(self);
        let (&address, values) = operands
            .split_first()
            .expect("jrt.c_call verifies that it has an address");

        // The signature takes the module's default convention, which is the platform's C one.
        let mut sig = cx.module.make_signature();
        sig.params = signature.params.iter().map(|&ty| c_param(ty)).collect();
        // C leaves the upper bits of a narrow result undefined, so none is promised here.
        sig.returns = signature
            .result
            .map(|ty| AbiParam::new(c_param(ty).value_type))
            .into_iter()
            .collect();
        let sig_ref = cx.builder.import_signature(sig);

        let mut args = Vec::with_capacity(values.len());
        for (&ty, &value) in signature.params.iter().zip(values) {
            args.push(match ty {
                // A `boolean` is its lowest bit, as in an array or a field.
                CType::Bool => {
                    let bit = cx.builder.ins().band_imm_u(value, 1);
                    cx.builder.ins().ireduce(types::I8, bit)
                }
                CType::I8 => cx.builder.ins().ireduce(types::I8, value),
                CType::U16 | CType::I16 => cx.builder.ins().ireduce(types::I16, value),
                CType::I32 | CType::I64 | CType::F32 | CType::F64 => value,
            });
        }
        let chain = *cx
            .state
            .frames
            .op_chains
            .get(&self.get_operation())
            .expect("a call to C comes from a line of Java");
        let (number, site) = cx.number_c_call(chain)?;
        let boundary = site.map(|site| cx.record_c_call(site)).transpose()?;
        cx.builder
            .set_srcloc(crate::codegen::frame_table::c_call_srcloc(number));
        let inst = cx.builder.ins().call_indirect(sig_ref, address, &args);
        cx.builder
            .set_srcloc(crate::codegen::frame_table::chain_srcloc(Some(chain)));
        cx.c_calls.insert(inst);
        if let Some(boundary) = boundary {
            cx.end_c_call(boundary)?;
        }
        if let Some(ty) = signature.result {
            let raw = cx.builder.inst_results(inst)[0];
            let result = match ty {
                // True when the low byte is not zero, as a JVM reads one.
                CType::Bool => {
                    let set = cx.builder.ins().icmp_imm_u(IntCC::NotEqual, raw, 0);
                    cx.builder.ins().uextend(types::I32, set)
                }
                CType::I8 | CType::I16 => cx.builder.ins().sextend(types::I32, raw),
                CType::U16 => cx.builder.ins().uextend(types::I32, raw),
                CType::I32 | CType::I64 | CType::F32 | CType::F64 => raw,
            };
            cx.bind(self.get_operation().deref(cx.ctx).get_result(0), result);
        }
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtUnaryOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let kind = self.kind(cx.ctx);
        let source = self.get_operation().deref(cx.ctx).get_operand(0);
        let narrow = (kind == JavaUnaryOpKind::D2f)
            .then(|| float_ops::narrowed(cx, self.get_operation(), source))
            .flatten();
        let v = narrow.unwrap_or_else(|| {
            let input = cx.operand(self, 0);
            emit_unary(&mut cx.builder, kind, input)
        });
        cx.value_map.insert(self.get_result(cx.ctx), v);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtICmpOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let pred = self.pred(cx.ctx);
        let flag = match three_way_source(cx.ctx, self) {
            Some(source) => emit_fused_compare(cx, source, pred),
            _ => {
                let lhs = cx.operand(self, 0);
                let rhs = cx.operand(self, 1);
                cx.builder.ins().icmp(cmp_pred_to_intcc(pred), lhs, rhs)
            }
        };
        let ext = cx.builder.ins().uextend(types::I32, flag);
        cx.value_map.insert(self.get_result(cx.ctx), ext);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtSelectOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let [cond, if_true, if_false] = [0, 1, 2].map(|i| cx.operand(self, i));
        let chosen = cx.builder.ins().select(cond, if_true, if_false);
        cx.value_map.insert(self.get_result(cx.ctx), chosen);
        Ok(())
    }
}

/// The `lcmp`, `fcmp` or `dcmp` that `compare` tests against zero, with its kind.
fn three_way_source(ctx: &Context, compare: &JrtICmpOp) -> Option<(Ptr<Operation>, JavaBinOpKind)> {
    let op = compare.get_operation().deref(ctx);
    let zero = Operation::get_op::<JrtConstI32Op>(op.get_operand(1).defining_op()?, ctx)?;
    let source = op.get_operand(0).defining_op()?;
    let kind = Operation::get_op::<JrtBinOp>(source, ctx)?.kind(ctx);
    let three_way = matches!(
        kind,
        JavaBinOpKind::Lcmp
            | JavaBinOpKind::Fcmpl
            | JavaBinOpKind::Fcmpg
            | JavaBinOpKind::Dcmpl
            | JavaBinOpKind::Dcmpg
    );
    (zero.value(ctx) == 0 && three_way).then_some((source, kind))
}

/// One comparison of the two values, for `compare(a, b) <pred> 0`. An unordered pair counts as
/// less for `fcmpl` and `dcmpl`, and as greater for `fcmpg` and `dcmpg`.
fn emit_fused_compare(
    cx: &mut CodegenCx<'_, '_>,
    (source, kind): (Ptr<Operation>, JavaBinOpKind),
    pred: JavaCmpPred,
) -> ClifValue {
    let source = source.deref(cx.ctx);
    let lhs = cx.value_map[&source.get_operand(0)];
    let rhs = cx.value_map[&source.get_operand(1)];
    if kind == JavaBinOpKind::Lcmp {
        return cx.builder.ins().icmp(cmp_pred_to_intcc(pred), lhs, rhs);
    }
    let unordered_is_less = matches!(kind, JavaBinOpKind::Fcmpl | JavaBinOpKind::Dcmpl);
    let cc = fused_float_cc(pred, unordered_is_less);
    cx.builder.ins().fcmp(cc, lhs, rhs)
}

/// The condition on two floats that holds when `fcmp(a, b) <pred> 0` does.
fn fused_float_cc(pred: JavaCmpPred, unordered_is_less: bool) -> FloatCC {
    match (pred, unordered_is_less) {
        (JavaCmpPred::Eq, _) => FloatCC::Equal,
        (JavaCmpPred::Ne, _) => FloatCC::NotEqual,
        (JavaCmpPred::Lt, true) => FloatCC::UnorderedOrLessThan,
        (JavaCmpPred::Lt, false) => FloatCC::LessThan,
        (JavaCmpPred::Le, true) => FloatCC::UnorderedOrLessThanOrEqual,
        (JavaCmpPred::Le, false) => FloatCC::LessThanOrEqual,
        (JavaCmpPred::Gt, true) => FloatCC::GreaterThan,
        (JavaCmpPred::Gt, false) => FloatCC::UnorderedOrGreaterThan,
        (JavaCmpPred::Ge, true) => FloatCC::GreaterThanOrEqual,
        (JavaCmpPred::Ge, false) => FloatCC::UnorderedOrGreaterThanOrEqual,
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtPtrCmpOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let lhs = cx.operand(self, 0);
        let rhs = cx.operand(self, 1);
        let cc = cmp_pred_to_intcc(self.pred(cx.ctx));
        let flag = cx.builder.ins().icmp(cc, lhs, rhs);
        let ext = cx.builder.ins().uextend(types::I32, flag);
        cx.value_map.insert(self.get_result(cx.ctx), ext);
        Ok(())
    }
}

// --- Control Flow ---

#[op_interface_impl]
impl EmitCranelift for JrtBrOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let src_op = self.get_operation();
        let target = cx.block_map[&src_op.deref(cx.ctx).get_successor(0)];
        let args: Vec<BlockArg> = src_op
            .deref(cx.ctx)
            .operands()
            .map(|v| BlockArg::Value(cx.value_map[&v]))
            .collect();
        cx.builder.ins().jump(target, &args);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCondBrOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let src_op = self.get_operation();
        let cond = cx.operand(self, 0);
        let true_bb = cx.block_map[&src_op.deref(cx.ctx).get_successor(0)];
        let false_bb = cx.block_map[&src_op.deref(cx.ctx).get_successor(1)];
        let true_args: Vec<BlockArg> = self
            .successor_operands(cx.ctx, 0)
            .into_iter()
            .map(|v| BlockArg::Value(cx.value_map[&v]))
            .collect();
        let false_args: Vec<BlockArg> = self
            .successor_operands(cx.ctx, 1)
            .into_iter()
            .map(|v| BlockArg::Value(cx.value_map[&v]))
            .collect();
        cx.builder
            .ins()
            .brif(cond, true_bb, &true_args, false_bb, &false_args);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtSwitchOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let src_op = self.get_operation();
        let key = cx.operand(self, 0);
        let case_keys = self.case_keys(cx.ctx);
        let succs: Vec<ClifBlock> = src_op
            .deref(cx.ctx)
            .successors()
            .map(|b| cx.block_map[&b])
            .collect();
        let stack_args: Vec<BlockArg> = self
            .successor_operands(cx.ctx, 0)
            .into_iter()
            .map(|v| BlockArg::Value(cx.value_map[&v]))
            .collect();

        if stack_args.is_empty() {
            let mut sw = Switch::new();
            for (case_key, &target) in case_keys.iter().zip(succs.iter().skip(1)) {
                sw.set_entry(u128::from(*case_key as u32), target);
            }
            sw.emit(&mut cx.builder, key, succs[0]);
        } else {
            // One trampoline per distinct target, filled in creation order so the block layout
            // does not depend on hashing.
            let mut trampolines: Vec<(ClifBlock, ClifBlock)> = Vec::new();
            let mut index: FxHashMap<ClifBlock, usize> = FxHashMap::default();
            let mut trampoline_for = |builder: &mut FunctionBuilder, dst: ClifBlock| {
                let i = *index.entry(dst).or_insert_with(|| {
                    trampolines.push((dst, builder.create_block()));
                    trampolines.len() - 1
                });
                trampolines[i].1
            };
            let def_tramp = trampoline_for(&mut cx.builder, succs[0]);
            let mut sw = Switch::new();
            for (case_key, &target) in case_keys.iter().zip(succs.iter().skip(1)) {
                let tramp = trampoline_for(&mut cx.builder, target);
                sw.set_entry(u128::from(*case_key as u32), tramp);
            }
            sw.emit(&mut cx.builder, key, def_tramp);

            for (dst, tramp) in trampolines {
                cx.builder.switch_to_block(tramp);
                cx.builder.ins().jump(dst, &stack_args);
            }
        }
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtClassSwitchOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let obj = cx.operand(self, 0);
        let succs: Vec<ClifBlock> = self
            .get_operation()
            .deref(cx.ctx)
            .successors()
            .map(|b| cx.block_map[&b])
            .collect();
        let ptr_ty = cx.ptr_ty();
        let test_bb = cx.builder.create_block();
        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
        cx.builder.ins().brif(is_null, succs[0], &[], test_bb, &[]);

        cx.builder.switch_to_block(test_bb);
        let id = emit_class_id(&mut cx.builder, obj, ptr_ty);
        for ((low, high), &target) in self.intervals(cx.ctx).into_iter().zip(&succs[1..]) {
            let next_bb = cx.builder.create_block();
            let holds = emit_id_in_interval(&mut cx.builder, id, low, high);
            cx.builder.ins().brif(holds, target, &[], next_bb, &[]);
            cx.builder.switch_to_block(next_bb);
        }
        cx.builder.ins().jump(succs[0], &[]);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtReturnOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        let ret_vals = cx.operands(self);
        if cx.state.proof_checks == ProofChecks::Trap {
            let func = self
                .get_operation()
                .deref(cx.ctx)
                .get_parent_op(cx.ctx)
                .and_then(|f| Operation::get_op::<pliron::builtin::ops::FuncOp>(f, cx.ctx))
                .expect("a return is inside a function");
            if crate::opt::null_check::returns_nonnull(cx.ctx, func) {
                let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, ret_vals[0], 0);
                cx.abort_if(is_null, RemovedCheck::NonnullReturn)?;
            }
        }
        cx.emit_no_switch_exit();
        cx.builder.ins().return_(&ret_vals);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtNonnullResultCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        if cx.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        // A native that throws returns null with the exception pending, and the exception check
        // after the call takes that path. Only a null with nothing pending breaks the proof.
        let result = cx.operand(self, 0);
        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, result, 0);
        let pending = cx.has_pending_exception();
        let nothing_pending = cx.builder.ins().bxor_imm_u(pending, 1);
        let failed = cx.builder.ins().band(is_null, nothing_pending);
        cx.abort_naming(failed, RemovedCheck::NonnullReturn, &self.method(cx.ctx))
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtNonnullFieldCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        if cx.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let value = cx.operand(self, 0);
        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, value, 0);
        cx.abort_naming(is_null, RemovedCheck::NonnullField, &self.field(cx.ctx))
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtFieldFactCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        assert_eq!(
            cx.state.proof_checks,
            ProofChecks::Trap,
            "field fact checks exist only when proof checks trap"
        );
        let ptr_ty = cx.ptr_ty();
        let obj = cx.operand(self, 0);
        let offset = i32::try_from(self.offset(cx.ctx)).expect("a field offset fits i32");
        let value = emit_typed_load(&mut cx.builder, obj, offset, ElemKind::Ref, ptr_ty);
        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, value, 0);
        cx.abort_naming(is_null, RemovedCheck::NonnullField, &self.field(cx.ctx))
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtLoadCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        assert_eq!(
            cx.state.proof_checks,
            ProofChecks::Trap,
            "load checks exist only when proof checks trap"
        );
        let mut values = [cx.operand(self, 0), cx.operand(self, 1)];
        for value in &mut values {
            // A NaN is compared by its bits, as every other value is.
            let ty = cx.builder.func.dfg.value_type(*value);
            let bits = match ty {
                types::F32 => types::I32,
                types::F64 => types::I64,
                _ => continue,
            };
            *value = cx.builder.ins().bitcast(bits, MemFlagsData::new(), *value);
        }
        let differ = cx.builder.ins().icmp(IntCC::NotEqual, values[0], values[1]);
        let what = self.what(cx.ctx);
        let name = format!("{}, reading {what}", cx.func_name);
        cx.abort_naming(differ, RemovedCheck::Load, &name)
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtNonnullParamCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        if cx.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let value = cx.operand(self, 0);
        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, value, 0);
        cx.abort_naming(is_null, RemovedCheck::NonnullParam, &self.param(cx.ctx))
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtNonnullFoldCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        if cx.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let value = cx.operand(self, 0);
        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, value, 0);
        let check = if self.checks_receiver(cx.ctx) {
            RemovedCheck::Null
        } else {
            RemovedCheck::NullFold
        };
        cx.abort_if(is_null, check)
    }
}

/// Evaluates whether the non-null reference `obj` is an instance of `target`, returning an `i32`
/// (`0` or `1`).
fn emit_nonnull_type_test(
    cx: &mut CodegenCx<'_, '_>,
    obj: ClifValue,
    target: &TypeTestTarget,
) -> Result<ClifValue, CompilerError> {
    match target {
        TypeTestTarget::Class {
            euler_in,
            euler_out,
        } => {
            if *euler_in == 0 && *euler_out == u32::MAX {
                Ok(cx.builder.ins().iconst(types::I32, 1))
            } else {
                let ptr_ty = cx.ptr_ty();
                let matches =
                    emit_euler_interval_check(&mut cx.builder, obj, *euler_in, *euler_out, ptr_ty);
                Ok(cx.builder.ins().uextend(types::I32, matches))
            }
        }
        TypeTestTarget::Interface { interface_id } => {
            let id_val = cx
                .builder
                .ins()
                .iconst(types::I32, i64::from(*interface_id));
            cx.call_runtime_helper("jrt_instanceof_interface", &[obj, id_val], types::I32)
        }
        TypeTestTarget::Array { meta } => {
            let meta_val = cx.meta_addr(meta, "array meta")?;
            if is_primitive_array_meta(meta) {
                let same = emit_has_meta(cx, obj, meta_val);
                return Ok(cx.builder.ins().uextend(types::I32, same));
            }
            cx.call_runtime_helper("jrt_instanceof_array", &[obj, meta_val], types::I32)
        }
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtCastProofCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        if cx.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let target = self.target(cx.ctx);
        if matches!(
            target,
            TypeTestTarget::Class {
                euler_in: 0,
                euler_out: u32::MAX,
            }
        ) {
            return Ok(());
        }
        let obj = cx.operand(self, 0);
        let check_bb = cx.builder.create_block();
        let ok_bb = cx.builder.create_block();

        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
        cx.builder.ins().brif(is_null, ok_bb, &[], check_bb, &[]);

        cx.builder.switch_to_block(check_bb);
        let fits = emit_nonnull_type_test(cx, obj, &target)?;
        let failed = cx.builder.ins().icmp_imm_s(IntCC::Equal, fits, 0);
        cx.abort_if(failed, RemovedCheck::CheckCast)?;
        cx.builder.ins().jump(ok_bb, &[]);

        cx.builder.switch_to_block(ok_bb);
        Ok(())
    }
}

#[op_interface_impl]
impl EmitCranelift for JrtInstanceOfFoldCheckOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        if cx.state.proof_checks == ProofChecks::Trust {
            return Ok(());
        }
        let obj = cx.operand(self, 0);
        let target = self.target(cx.ctx);
        let expected = self.expected(cx.ctx);

        let check_bb = cx.builder.create_block();
        let merge_bb = cx.builder.create_block();
        cx.builder.append_block_param(merge_bb, types::I32);

        let zero = cx.builder.ins().iconst(types::I32, 0);
        let is_null = cx.builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
        cx.builder
            .ins()
            .brif(is_null, merge_bb, &[BlockArg::Value(zero)], check_bb, &[]);

        cx.builder.switch_to_block(check_bb);
        let fits = emit_nonnull_type_test(cx, obj, &target)?;
        cx.builder.ins().jump(merge_bb, &[BlockArg::Value(fits)]);

        cx.builder.switch_to_block(merge_bb);
        let actual = cx.builder.block_params(merge_bb)[0];
        let failed = cx
            .builder
            .ins()
            .icmp_imm_s(IntCC::NotEqual, actual, i64::from(expected));
        cx.abort_if(failed, RemovedCheck::InstanceOfFold)
    }
}

#[op_interface_impl]
impl EmitCranelift for crate::jrt_dialect::JrtConcatOp {
    fn emit(&self, cx: &mut CodegenCx<'_, '_>) -> Result<(), CompilerError> {
        use brolga_frontend::descriptor::JvmType;
        use brolga_rt::{ConcatKind, ConcatPiece};
        use std::mem::{offset_of, size_of};
        let values = cx.operands(self);
        let size = size_of::<ConcatPiece>();
        let slot = cx.concat_slot(u32::try_from(size * values.len()).expect("a bounded array"));
        let ptr_ty = cx.ptr_ty();
        for (i, (&value, kind)) in values
            .iter()
            .zip(&self.signature(cx.ctx).params)
            .enumerate()
        {
            let tag = match kind {
                JvmType::Reference(_) => ConcatKind::String,
                JvmType::Boolean => ConcatKind::Boolean,
                JvmType::Char => ConcatKind::Char,
                JvmType::Float => ConcatKind::Float,
                JvmType::Double => ConcatKind::Double,
                JvmType::Long => ConcatKind::Long,
                _ => ConcatKind::Int,
            };
            let bits = match tag {
                ConcatKind::Int | ConcatKind::Boolean | ConcatKind::Char => {
                    cx.builder.ins().sextend(types::I64, value)
                }
                ConcatKind::Float => {
                    let bits = cx
                        .builder
                        .ins()
                        .bitcast(types::I32, MemFlagsData::new(), value);
                    cx.builder.ins().uextend(types::I64, bits)
                }
                ConcatKind::Double => {
                    cx.builder
                        .ins()
                        .bitcast(types::I64, MemFlagsData::new(), value)
                }
                _ => value,
            };
            let tag = cx.builder.ins().iconst(types::I64, tag as i64);
            cx.builder.ins().stack_store(
                ptr_ty,
                tag,
                slot,
                i32::try_from(i * size + offset_of!(ConcatPiece, kind)).expect("bounded offset"),
            );
            cx.builder.ins().stack_store(
                ptr_ty,
                bits,
                slot,
                i32::try_from(i * size + offset_of!(ConcatPiece, value)).expect("bounded offset"),
            );
        }
        let pieces = cx.builder.ins().stack_addr(ptr_ty, slot, 0);
        let count = cx.builder.ins().iconst(
            types::I32,
            i64::try_from(values.len()).expect("bounded count"),
        );
        let floats = self
            .signature(cx.ctx)
            .params
            .iter()
            .any(|kind| matches!(kind, JvmType::Float | JvmType::Double));
        let symbol = if floats {
            "jrt_concat_fp"
        } else {
            "jrt_concat"
        };
        let result = cx.call_runtime_helper(symbol, &[pieces, count], ptr_ty)?;
        cx.mark_may_have_thrown();
        cx.bind(self.get_result(cx.ctx), result);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // Bytecode from `javac` uses only some pairs of compare and branch; other class files may use
    // any of them.
    #[test]
    fn a_fused_float_compare_holds_exactly_when_the_three_way_result_does() {
        use JavaCmpPred::{Eq, Ge, Gt, Le, Lt, Ne};
        for pred in [Eq, Ne, Lt, Ge, Gt, Le] {
            for unordered_is_less in [false, true] {
                let cc = fused_float_cc(pred, unordered_is_less);
                let unordered = if unordered_is_less { -1_i32 } else { 1 };
                for (a, b, result) in [
                    (1.0_f64, 2.0_f64, -1),
                    (2.0, 2.0, 0),
                    (2.0, 1.0, 1),
                    (f64::NAN, 1.0, unordered),
                    (1.0, f64::NAN, unordered),
                    (f64::NAN, f64::NAN, unordered),
                ] {
                    let holds = match pred {
                        Eq => result == 0,
                        Ne => result != 0,
                        Lt => result < 0,
                        Ge => result >= 0,
                        Gt => result > 0,
                        Le => result <= 0,
                    };
                    use std::cmp::Ordering::{Equal, Greater, Less};
                    let order = a.partial_cmp(&b);
                    let fused = match cc {
                        FloatCC::Equal => matches!(order, Some(Equal)),
                        FloatCC::NotEqual => !matches!(order, Some(Equal)),
                        FloatCC::LessThan => matches!(order, Some(Less)),
                        FloatCC::LessThanOrEqual => matches!(order, Some(Less | Equal)),
                        FloatCC::GreaterThan => matches!(order, Some(Greater)),
                        FloatCC::GreaterThanOrEqual => matches!(order, Some(Greater | Equal)),
                        FloatCC::UnorderedOrLessThan => matches!(order, None | Some(Less)),
                        FloatCC::UnorderedOrLessThanOrEqual => {
                            matches!(order, None | Some(Less | Equal))
                        }
                        FloatCC::UnorderedOrGreaterThan => matches!(order, None | Some(Greater)),
                        FloatCC::UnorderedOrGreaterThanOrEqual => {
                            matches!(order, None | Some(Greater | Equal))
                        }
                        other => panic!("{other:?} is not a condition a fused compare uses"),
                    };
                    assert_eq!(fused, holds, "{cc:?} on {a} and {b}");
                }
            }
        }
    }
    use crate::jrt_dialect::JrtGlobalOp;
    use cranelift_frontend::FunctionBuilderContext;
    use pliron::op::op_impls_static;

    /// Compiles the length guard of an inline itable read and runs it on both sides of the slot.
    /// A table of exactly `slot` entries ends before the slot.
    #[test]
    fn an_itable_that_ends_at_the_slot_does_not_hold_it() {
        let mut module = crate::codegen::new_jit_module(crate::VerifyCodegen::On).unwrap();
        let mut ctx = module.make_context();
        ctx.func.signature.params.push(AbiParam::new(types::I32));
        ctx.func.signature.returns.push(AbiParam::new(types::I8));
        let id =
            Module::declare_function(&mut module, "guard", Linkage::Local, &ctx.func.signature)
                .unwrap();
        let mut fn_builder_ctx = FunctionBuilderContext::new();
        let mut builder = FunctionBuilder::new(&mut ctx.func, &mut fn_builder_ctx);
        let block = builder.create_block();
        builder.append_block_params_for_function_params(block);
        builder.switch_to_block(block);
        builder.seal_block(block);
        let len = builder.block_params(block)[0];
        let in_table = emit_slot_in_table(&mut builder, len, 3);
        builder.ins().return_(&[in_table]);
        builder.finalize(module.isa().frontend_config());
        module.define_function(id, &mut ctx).unwrap();
        module.finalize_definitions().unwrap();
        // SAFETY: the function was compiled with this signature and the host's calling
        // convention, and `module` keeps its code mapped while the test calls it.
        let guard: extern "C" fn(u32) -> u8 =
            unsafe { std::mem::transmute(module.get_finalized_function(id)) };

        for (len, held) in [(0, 0), (2, 0), (3, 0), (4, 1), (u32::MAX, 1)] {
            assert_eq!(guard(len), held, "a table of {len} entries, slot 3");
        }
    }

    #[test]
    fn all_executable_jrt_ops_implement_emit_cranelift() {
        assert!(op_impls_static::<JrtConstI32Op, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtConstI64Op, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtConstF32Op, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtConstF64Op, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtConstNullOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCurrentThreadOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtConstStringOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtClassWordOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtConstClassOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtConstPrimitiveClassOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtLocalLoadOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtLocalStoreOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtLoadGlobalOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtStoreGlobalOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtRegisterGlobalRootOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtGlobalAddrOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtInitClassOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtEnumLabelOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtAllocObjectOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtAllocArrayOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtMainArgsOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtLoadFieldOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtStoreFieldOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtArrayLengthOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtStringHashCodeOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtArrayLoadOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtArrayStoreOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtVTableCallOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtITableCallOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtDispatchCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtNonnullResultCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtNonnullFieldCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtFieldFactCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtLoadCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtNonnullParamCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtNonnullFoldCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCastProofCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtInstanceOfFoldCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtInitClassCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCallOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCallRuntimeOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtMultiNewArrayOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtNullCheckOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtMonitorEnterOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtMonitorExitOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtInstanceOfClassOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCheckCastClassOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtInstanceOfInterfaceOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCheckCastInterfaceOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtInstanceOfArrayOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCheckCastArrayOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtThrowOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCatchExceptionOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtClearExceptionOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtPollSignalOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCheckExceptionOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtUnwindReturnOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtBinOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtUnaryOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtNativeLoadOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtNativeStoreOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtViewLoadOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtViewStoreOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCCallOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtICmpOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtPtrCmpOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtBrOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtCondBrOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtSwitchOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtClassSwitchOp, dyn EmitCranelift>());
        assert!(op_impls_static::<JrtReturnOp, dyn EmitCranelift>());

        assert!(!op_impls_static::<JrtGlobalOp, dyn EmitCranelift>());
    }
}
