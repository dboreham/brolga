//! Cranelift AOT object emitter and in-process `cranelift-jit` runner lowering `jrt` dialect
//! modules, `ClassMeta` tables (with Euler-tour subtype intervals and itables placed by slot),
//! Cranelift GC stack-map safepoint tables, and GC-safe exception unwinding.

mod class_relations;
mod compilers;
mod emit;
mod float_ops;
mod frame_table;
mod itable_slots;
mod jit_module;
mod pending_check;
mod removed_entries;

use rustc_hash::{FxHashMap, FxHashSet};
use std::{
    any::Any,
    cell::Cell,
    collections::{BTreeMap, BTreeSet, VecDeque},
    ffi::{CString, OsString, c_char},
    fs,
    mem::{offset_of, size_of},
    num::NonZeroUsize,
    os::unix::ffi::OsStringExt,
    path::Path,
    sync::{Arc, Mutex, atomic::AtomicPtr},
};

use brolga_frontend::{
    CLASS_NAMES_HELPER, ChainId, ClassOrigin, DeclaredNames, ProgramMetadata,
    java_dialect::{DispatchCall, ElemKind, JavaBinOpKind, JavaCmpPred, JavaUnaryOpKind},
    mangle_class_meta_symbol, mangle_method_symbol,
};
use brolga_rt::upcalls::CSite;
use cranelift_codegen::{
    CodegenError, CompiledCode, Context as ClifContext,
    control::ControlPlane,
    entity::EntityRef,
    ir::{
        AbiParam, Block as ClifBlock, BlockArg, Function, InstBuilder, InstructionData,
        MemFlagsData, Opcode, Signature, SourceLoc, Type as ClifType, Value as ClifValue,
        condcodes::{FloatCC, IntCC},
        types,
    },
    isa::TargetIsa,
    settings::{self, Configurable},
    timing::{self, DefaultProfiler, Pass, Profiler},
    verifier::VerifierErrors,
};
use cranelift_frontend::{FunctionBuilder, FunctionBuilderContext, Variable};
use cranelift_jit::{ArenaMemoryProvider, JITBuilder, JITModule};
use cranelift_module::{
    DataDescription, DataId, FuncId, Linkage, Module, ModuleError, ModuleReloc,
};
use cranelift_object::{ObjectBuilder, ObjectModule};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{
            OneRegionInterface, OneResultInterface, SingleBlockRegionInterface, SymbolOpInterface,
        },
        ops::{FuncOp, ModuleOp},
        type_interfaces::FunctionTypeInterface,
        types::{FP32Type, FP64Type, FunctionType, IntegerType},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::op_cast,
    operation::Operation,
    printable::Printable,
    r#type::{TypeHandle, Typed},
    value::Value,
};

use self::emit::{CodegenCx, DispatchTrap, EmitCranelift, Host, ModuleCodegenState, ModuleEmitter};
pub use self::jit_module::JitModule;
use crate::lowering::ARRAY_RECORDS_SYMBOL;
use crate::signatures::{self, SignatureTable};
use crate::{
    CompilerError,
    jrt_dialect::{
        JrtCheckExceptionOp, JrtClassInitRecordOp, JrtDispatchCheckOp, JrtEnumLabelOp, JrtGlobalOp,
        JrtLocalLoadOp, JrtLocalStoreOp, JrtPollSignalOp, JrtPtrType, JrtRemovedMethodOp,
        JrtUncalledMethodOp, JrtUnwindReturnOp,
    },
    layout::{
        ArrayMetaLayout, ClassLayout, ITableLayout, ProgramLayout, RUNTIME_CLASSES, STRING_CLASS,
        offset_i32, offset_u32,
    },
    lowering::{JrtFrames, calls::dispatch_slot},
    opt::{ProofChecks, VerifyCodegen},
    platform::{self, MacOs, Platform},
    resources::EmbeddedResource,
    stack_check::{MAX_UNCHECKED_FRAME, StackChecks},
};

use brolga_rt::{
    RuntimeAbiType,
    gc::{
        ARRAY_PAYLOAD_OFFSET, CLASS_FLAG_ARRAY, CLASS_FLAG_BOOLEAN_ARRAY,
        CLASS_FLAG_DECLARED_NAMES, CLASS_FLAG_INTERFACE, CLASS_FLAG_REF_ARRAY, CLASS_FLAG_STRING,
        CLASS_FLAG_UNCOUNTED, CLASS_MODIFIERS_SHIFT, ClassMeta, EMPTY_EULER_INTERVAL, FreeSlot,
        GC_ALIGN, GC_ALLOC_SYMBOL, GC_HEADER_SIZE, GcFastAllocState, GcHeader,
        INLINE_ARRAY_MAX_TOTAL_SIZE, ITABLE_HOLE, ITableEntry, JrtArrayHeader, JrtObjectHeader,
        RuntimeClassMetas, STRING_HASH_OFFSET, SafepointEntry, SafepointFunction, SafepointTable,
    },
};

/// Log2 of the minimum function entry alignment in bytes (`1 << 6 = 64`).
/// Aligning every generated function to a 64-byte cache-line boundary prevents hot loop heads
/// from drifting across cache-line and uOP-cache boundaries when unrelated code size changes.
const LOG2_MIN_FUNCTION_ALIGNMENT: u32 = 6;

const CLASS_META_SIZE: usize = size_of::<ClassMeta>();
const CLASS_META_VTABLE_OFFSET: i32 = offset_i32(offset_of!(ClassMeta, vtable));
const CLASS_META_ITABLE_OFFSET: i32 = offset_i32(offset_of!(ClassMeta, itable));
const CLASS_META_ITABLE_LEN_OFFSET: i32 = offset_i32(offset_of!(ClassMeta, itable_len));
const ITABLE_ENTRY_ID_OFFSET: usize = offset_of!(ITableEntry, interface_id);
const ITABLE_ENTRY_FIRST_METHOD_OFFSET: usize = offset_of!(ITableEntry, first_method);
const ITABLE_ENTRY_METHODS_OFFSET: usize = offset_of!(ITableEntry, methods);
const CLASS_META_FLAGS_OFFSET: i32 = offset_i32(offset_of!(ClassMeta, flags));
const CLASS_META_EULER_IN_OFFSET: i32 = offset_i32(offset_of!(ClassMeta, euler_in));
const CLASS_META_ELEM_EULER_IN_OFFSET: i32 = offset_i32(offset_of!(ClassMeta, elem_euler_in));
const CLASS_META_ELEM_EULER_OUT_OFFSET: i32 = offset_i32(offset_of!(ClassMeta, elem_euler_out));
const OBJECT_CLASS_META_OFFSET: i32 = offset_i32(offset_of!(JrtObjectHeader, class_meta));
const OBJECT_HEADER_SIZE: usize = size_of::<JrtObjectHeader>();
const ITABLE_ENTRY_SIZE: usize = size_of::<ITableEntry>();
const ARRAY_CLASS_META_OFFSET: i32 = offset_i32(offset_of!(JrtArrayHeader, class_meta));
const ARRAY_LENGTH_OFFSET: i32 = offset_i32(offset_of!(JrtArrayHeader, length));
const ARRAY_DATA_OFFSET: i64 = ARRAY_PAYLOAD_OFFSET as i64;
const STRING_HASH_FIELD_OFFSET: i32 = offset_i32(STRING_HASH_OFFSET);
const SAFEPOINT_ENTRY_SIZE: usize = size_of::<SafepointEntry>();

const GC_FREE_SLOT_HEADER_OFFSET: i32 = offset_i32(offset_of!(FreeSlot, header));
const GC_FREE_SLOT_NEXT_OFFSET: i32 = offset_i32(offset_of!(FreeSlot, next));
const _: () = assert!(size_of::<GcHeader>() == size_of::<u64>());
const GC_HEADER_BYTES: i64 = GC_HEADER_SIZE as i64;

const GC_ALLOC_FREE_LISTS_OFFSET: usize = offset_of!(GcFastAllocState, free_lists);
const GC_ALLOC_FREE_LIST_STRIDE: usize = size_of::<AtomicPtr<GcHeader>>();
const GC_ALLOC_BYTES_LIVE_OFFSET: i32 = offset_i32(offset_of!(GcFastAllocState, bytes_live));
const GC_ALLOC_FAST_THRESHOLD_OFFSET: i32 =
    offset_i32(offset_of!(GcFastAllocState, fast_threshold));

/// Maximum non-negative array length for `elem_size` whose total allocation size fits inside
/// `INLINE_ARRAY_MAX_TOTAL_SIZE`.
fn inline_array_max_len(elem_size: usize) -> u32 {
    assert!(
        matches!(elem_size, 1 | 2 | 4 | 8),
        "unexpected array element byte size {elem_size}"
    );
    u32::try_from((INLINE_ARRAY_MAX_TOTAL_SIZE - GC_HEADER_SIZE - ARRAY_PAYLOAD_OFFSET) / elem_size)
        .expect("inline array max length fits in u32")
}

/// Serializes in-process JIT execution because `JRT_PENDING_EXCEPTION` and `JRT_GC_ALLOC` are
/// process-wide statics.
static JIT_EXEC_LOCK: Mutex<()> = Mutex::new(());

/// Address space reserved for one in-process JIT run on aarch64.
const JIT_ARENA_BYTES: usize = 1 << 30;

thread_local! {
    static VERIFIER_RAN: Cell<bool> = const { Cell::new(false) };
}

/// Passes every backend pass to the default profiler and notes the verifier's.
struct VerifierWatch;

impl Profiler for VerifierWatch {
    fn start_pass(&self, pass: Pass) -> Box<dyn Any> {
        if pass == Pass::verifier {
            VERIFIER_RAN.set(true);
        }
        DefaultProfiler.start_pass(pass)
    }
}

/// Starts watching the code generation this thread does or asks for from now on, for
/// [`codegen_was_verified`].
pub fn watch_codegen_verification() {
    VERIFIER_RAN.set(false);
    compilers::WATCHING.set(true);
    timing::set_thread_profiler(Box::new(VerifierWatch));
}

/// Whether the verifier ran for this thread since [`watch_codegen_verification`].
pub fn codegen_was_verified() -> bool {
    VERIFIER_RAN.get()
}

fn build_base_flag_builder(
    verify_codegen: VerifyCodegen,
) -> Result<settings::Builder, CompilerError> {
    let mut flag_builder = settings::builder();
    // Cranelift's own default is on, so both values are set.
    let enable_verifier = match verify_codegen {
        VerifyCodegen::Off => "false",
        VerifyCodegen::On => "true",
    };
    flag_builder
        .set("enable_verifier", enable_verifier)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    flag_builder
        .set("opt_level", "speed")
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    flag_builder
        .set("preserve_frame_pointers", "true")
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    flag_builder
        .set(
            "log2_min_function_alignment",
            &LOG2_MIN_FUNCTION_ALIGNMENT.to_string(),
        )
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    Ok(flag_builder)
}

/// The CPU features a built binary may use. It changes speed and which CPUs run the binary,
/// never what the binary prints, so it is a build setting.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Hash)]
pub enum TargetCpu {
    /// A fixed level that does not depend on the build machine: `x86-64-v2` on x86-64, and
    /// `armv8.0-a` on aarch64, which every aarch64 CPU has.
    #[default]
    Baseline,
    /// Every feature the build machine reports. The binary stops with an illegal instruction on
    /// a CPU that lacks one.
    Native,
}

impl TargetCpu {
    /// The level the settings record names.
    pub fn name(self) -> &'static str {
        match self {
            TargetCpu::Baseline if cfg!(target_arch = "x86_64") => "x86-64-v2",
            TargetCpu::Baseline if cfg!(target_arch = "aarch64") => "armv8.0-a",
            TargetCpu::Baseline | TargetCpu::Native => "native",
        }
    }

    fn isa_builder(self) -> Result<cranelift_codegen::isa::Builder, CompilerError> {
        let codegen_error = |e: &str| CompilerError::Codegen(e.to_string());
        let level = self.name();
        if level == "native" {
            return cranelift_native::builder().map_err(codegen_error);
        }
        let mut builder = cranelift_native::builder_with_options(false).map_err(codegen_error)?;
        // ARMv8.0 is what Cranelift assumes of an aarch64 CPU, so it has no preset for that.
        if level != "armv8.0-a" {
            builder
                .enable(level)
                .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        }
        Ok(builder)
    }
}

/// The machine and system an object file is built for.
pub(crate) struct ObjectTarget {
    isa: Arc<dyn TargetIsa>,
    platform: &'static dyn Platform,
}

impl ObjectTarget {
    /// The machine and system the compiler runs on.
    pub(crate) fn host(
        target_cpu: TargetCpu,
        verify_codegen: VerifyCodegen,
    ) -> Result<Self, CompilerError> {
        Ok(Self {
            isa: build_object_isa(target_cpu, verify_codegen)?,
            platform: platform::host(),
        })
    }

    /// The machine and system the build is for.
    pub(crate) fn selected(
        target_cpu: TargetCpu,
        verify_codegen: VerifyCodegen,
    ) -> Result<Self, CompilerError> {
        if platform::targets_windows() {
            Self::windows_x64(verify_codegen)
        } else {
            Self::host(target_cpu, verify_codegen)
        }
    }

    /// Windows on x86-64, at the baseline level whatever the machine the compiler runs on has.
    fn windows_x64(verify_codegen: VerifyCodegen) -> Result<Self, CompilerError> {
        let codegen_error = |e| CompilerError::Codegen(format!("{e}"));
        let mut builder =
            cranelift_codegen::isa::lookup_by_name(&platform::Target::WindowsX64.name())
                .map_err(codegen_error)?;
        builder
            .enable(TargetCpu::Baseline.name())
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        Ok(Self {
            isa: builder
                .finish(windows_flags(verify_codegen)?)
                .map_err(|e| CompilerError::Codegen(e.to_string()))?,
            platform: &platform::Windows,
        })
    }

    /// macOS on Apple silicon, at the architecture's baseline features whatever `_target_cpu`
    /// says. Off an arm64 machine only the tests' build has the code generator for it.
    pub(crate) fn apple_silicon(
        _target_cpu: TargetCpu,
        verify_codegen: VerifyCodegen,
    ) -> Result<Self, CompilerError> {
        Ok(Self {
            isa: cranelift_codegen::isa::lookup_by_name("aarch64-apple-darwin")
                .map_err(|e| CompilerError::Codegen(e.to_string()))?
                .finish(object_flags(verify_codegen)?)
                .map_err(|e| CompilerError::Codegen(e.to_string()))?,
            platform: &MacOs,
        })
    }
}

fn build_object_isa(
    target_cpu: TargetCpu,
    verify_codegen: VerifyCodegen,
) -> Result<Arc<dyn TargetIsa>, CompilerError> {
    target_cpu
        .isa_builder()?
        .finish(object_flags(verify_codegen)?)
        .map_err(|e| CompilerError::Codegen(e.to_string()))
}

/// The flags of an object for Windows, where a stack gets its memory one page at a time, as
/// each page is touched below the last. A frame larger than a page therefore touches each of
/// its pages in order before it uses them.
fn windows_flags(verify_codegen: VerifyCodegen) -> Result<settings::Flags, CompilerError> {
    let mut flag_builder = build_base_flag_builder(verify_codegen)?;
    for (name, value) in [
        ("is_pic", "true"),
        ("enable_probestack", "true"),
        ("probestack_strategy", "inline"),
    ] {
        flag_builder
            .set(name, value)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    }
    Ok(settings::Flags::new(flag_builder))
}

fn object_flags(verify_codegen: VerifyCodegen) -> Result<settings::Flags, CompilerError> {
    let mut flag_builder = build_base_flag_builder(verify_codegen)?;
    flag_builder
        .set("is_pic", "true")
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    Ok(settings::Flags::new(flag_builder))
}

fn build_jit_isa(verify_codegen: VerifyCodegen) -> Result<Arc<dyn TargetIsa>, CompilerError> {
    let mut flag_builder = build_base_flag_builder(verify_codegen)?;
    flag_builder
        .set("use_colocated_libcalls", "false")
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    // `JITModule` takes position-independent code on x86-64 alone.
    let is_pic = if cfg!(target_arch = "x86_64") {
        "true"
    } else {
        "false"
    };
    flag_builder
        .set("is_pic", is_pic)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let isa_builder =
        cranelift_native::builder().map_err(|e| CompilerError::Codegen(e.to_string()))?;
    isa_builder
        .finish(settings::Flags::new(flag_builder))
        .map_err(|e| CompilerError::Codegen(e.to_string()))
}

fn runtime_abi_to_clif(ty: RuntimeAbiType, ptr_ty: ClifType) -> ClifType {
    match ty {
        RuntimeAbiType::Ptr => ptr_ty,
        RuntimeAbiType::I32 => types::I32,
        RuntimeAbiType::I64 => types::I64,
        RuntimeAbiType::F32 => types::F32,
        RuntimeAbiType::F64 => types::F64,
    }
}

fn write_le_u32(buf: &mut [u8], offset: usize, value: u32) {
    buf[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
}

fn write_le_u64(buf: &mut [u8], offset: usize, value: u64) {
    buf[offset..offset + 8].copy_from_slice(&value.to_le_bytes());
}

/// Checks, before any function is emitted, that every `jrt.enum_label` names an enum that has a
/// `jrt.class_init_record` and a global of type `jrt.ptr`: its fast path reads the record's state
/// and its slow path passes both addresses to `jrt_enum_label`. The op's own verifier cannot
/// check this, since check mode lowers labels without records.
fn verify_enum_labels(ctx: &Context, top_ops: &[Ptr<Operation>]) -> Result<(), CompilerError> {
    let mut records = FxHashSet::default();
    let mut pointer_globals = FxHashSet::default();
    let mut labels = Vec::new();
    for &op in top_ops {
        if let Some(record) = Operation::get_op::<JrtClassInitRecordOp>(op, ctx) {
            records.insert(record.class_name(ctx));
        } else if let Some(global) = Operation::get_op::<JrtGlobalOp>(op, ctx) {
            if global.global_type(ctx).deref(ctx).is::<JrtPtrType>() {
                pointer_globals.insert(global.symbol(ctx));
            }
        } else if let Some(func) = Operation::get_op::<FuncOp>(op, ctx) {
            for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
                labels.extend(
                    bb.deref(ctx)
                        .iter(ctx)
                        .filter_map(|op| Operation::get_op::<JrtEnumLabelOp>(op, ctx)),
                );
            }
        }
    }
    for label in labels {
        let (class, symbol) = (label.class_name(ctx), label.symbol(ctx));
        if !records.contains(&class) {
            return Err(CompilerError::Verification(format!(
                "jrt.enum_label on {class} has no jrt.class_init_record for {class}"
            )));
        }
        if !pointer_globals.contains(&symbol) {
            return Err(CompilerError::Verification(format!(
                "jrt.enum_label on {class} reads {symbol}, which is no jrt.ptr global"
            )));
        }
    }
    Ok(())
}

/// Compiles a verified `jrt` dialect module and its `ProgramLayout` into a native object file.
#[allow(
    clippy::too_many_arguments,
    reason = "Each argument is a separate product of the compile that goes into the object file."
)]
pub(crate) fn emit_object_file(
    ctx: &Context,
    jrt_module: ModuleOp,
    layout: &ProgramLayout,
    continuations: FxHashSet<Ptr<Operation>>,
    stack_checks: &StackChecks,
    frames: JrtFrames,
    resources: &[EmbeddedResource],
    settings_record: &[u8],
    proof_checks: ProofChecks,
    target: ObjectTarget,
    threads: Option<NonZeroUsize>,
    metadata: &ProgramMetadata,
    output_path: &Path,
    code_sizes: Option<&mut BTreeMap<String, u64>>,
) -> Result<(), CompilerError> {
    let ObjectTarget { isa, platform } = target;
    let ptr_ty = isa.pointer_type();
    assert_eq!(
        ptr_ty,
        types::I64,
        "brolgac currently requires a 64-bit target"
    );

    let mod_name = jrt_module.get_symbol_name(ctx).to_string();
    let mut obj_builder = ObjectBuilder::new(
        isa.clone(),
        mod_name,
        cranelift_module::default_libcall_names(),
    )
    .map_err(|e| CompilerError::Codegen(e.to_string()))?;

    // One section per function and data object, so the linker drops what nothing references.
    // Mach-O has one section of code, which the linker divides at each symbol instead. Every
    // table that points at code (safepoints, vtables, itables) does so through relocations,
    // which keep their targets. A COFF symbol names its section in 16 signed bits, so an object
    // for Windows has room for 32,767 sections, which a program's constants alone can exceed:
    // there the data objects share sections, and the linker keeps the ones nothing references.
    let coff = crate::platform::target().binary_format() == object::BinaryFormat::Coff;
    obj_builder
        .per_function_section(true)
        .per_data_object_section(!coff);

    let mut module = ObjectModule::new(obj_builder);
    emit_to_module(
        ctx,
        jrt_module,
        layout,
        continuations,
        stack_checks,
        frames,
        resources,
        proof_checks,
        metadata,
        Host::Executable,
        &mut module,
        &*isa,
        threads,
        code_sizes,
    )?;
    if !settings_record.is_empty() {
        emit_settings_record(&mut module, settings_record, platform)?;
    }

    let mut product = module.finish();
    platform.finish_object(&mut product.object);
    let bytes = product
        .emit()
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    fs::write(output_path, bytes)?;
    Ok(())
}

/// Places the project settings record in its own section, which `brolgac --settings` reads.
/// Nothing references it, so the platform says how the link keeps it.
fn emit_settings_record(
    module: &mut ObjectModule,
    record: &[u8],
    platform: &dyn Platform,
) -> Result<(), CompilerError> {
    let id = Module::declare_data(
        module,
        crate::project::RECORD_SYMBOL,
        Linkage::Export,
        false,
        false,
    )
    .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let mut desc = DataDescription::new();
    platform.place_settings_record(&mut desc);
    desc.define(record.to_vec().into_boxed_slice());
    Module::define_data(module, id, &desc).map_err(|e| CompilerError::Codegen(e.to_string()))
}

/// A verified `jrt` dialect module and what its emission reads.
pub struct JitEmission<'a> {
    pub ctx: &'a Context,
    pub jrt_module: ModuleOp,
    pub layout: &'a ProgramLayout,
    pub continuations: FxHashSet<Ptr<Operation>>,
    pub stack_checks: &'a StackChecks,
    pub frames: JrtFrames,
    pub resources: &'a [EmbeddedResource],
    pub proof_checks: ProofChecks,
    pub verify_codegen: VerifyCodegen,
    /// The most jobs to run at once, or `None` for the default.
    pub jobs: Option<NonZeroUsize>,
    pub metadata: &'a ProgramMetadata,
}

impl JitEmission<'_> {
    /// Defines every function and data object in `module` and returns the id of `main`.
    pub fn emit_into<M: Module>(self, module: &mut M) -> Result<FuncId, CompilerError> {
        let isa = build_jit_isa(self.verify_codegen)?;
        emit_to_module(
            self.ctx,
            self.jrt_module,
            self.layout,
            self.continuations,
            self.stack_checks,
            self.frames,
            self.resources,
            self.proof_checks,
            self.metadata,
            Host::Compiler,
            module,
            &*isa,
            self.jobs,
            None,
        )
    }
}

/// Compiles `emission` in memory with `cranelift-jit` and executes `main()`. `emit` puts the
/// definitions into the JIT module; every production run passes [`JitEmission::emit_into`].
/// `program_args` is what `main` receives as its `String[]`.
///
/// The program runs in this process, and its start raises the whole process's soft limit for open
/// files, which stays raised.
pub fn jit_execute_module(
    emission: JitEmission<'_>,
    program_args: &[OsString],
    emit: impl FnOnce(JitEmission<'_>, &mut JitModule) -> Result<FuncId, CompilerError>,
) -> Result<i32, CompilerError> {
    let mut module = new_jit_module(emission.verify_codegen)?;
    let main_id = emit(emission, &mut module)?;
    run_jit_main(module, main_id, program_args)
}

/// An empty JIT module for the host CPU whose imports resolve to this process's runtime.
pub(crate) fn new_jit_module(verify_codegen: VerifyCodegen) -> Result<JitModule, CompilerError> {
    let isa = build_jit_isa(verify_codegen)?;
    let ptr_ty = isa.pointer_type();
    assert_eq!(
        ptr_ty,
        types::I64,
        "brolgac currently requires a 64-bit target"
    );

    let mut jit_builder = JITBuilder::with_isa(isa, cranelift_module::default_libcall_names());

    // On aarch64 one reserved region keeps the code and data of a run within the ±2 GB reach of
    // page-relative addressing. x86-64 needs no region, as `jit_module` explains.
    if cfg!(target_arch = "aarch64") {
        let arena = ArenaMemoryProvider::new_with_size(JIT_ARENA_BYTES)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        jit_builder.memory_provider(Box::new(arena));
    }
    brolga_rt::for_each_runtime_symbol(|name, ptr| {
        jit_builder.symbol(name, ptr);
    });

    Ok(JitModule::new(JITModule::new(jit_builder)))
}

/// The host ISA's identity as `--run` compiles for it: name, triple and every flag.
#[cfg(feature = "test-jit-cache")]
pub(crate) fn jit_isa_description(verify_codegen: VerifyCodegen) -> Result<String, CompilerError> {
    let isa = build_jit_isa(verify_codegen)?;
    let isa_flags: Vec<String> = isa.isa_flags().iter().map(|v| v.to_string()).collect();
    Ok(format!(
        "{} {} {} {}",
        isa.name(),
        isa.triple(),
        isa.flags(),
        isa_flags.join(" ")
    ))
}

/// Finalizes `module` and executes `main_id`, which is `main`, on this process's runtime, with
/// `program_args` as the program's arguments.
///
/// # Panics
/// When an argument holds a NUL byte, which no operating system passes in an argument.
pub(crate) fn run_jit_main(
    mut module: JitModule,
    main_id: FuncId,
    program_args: &[OsString],
) -> Result<i32, CompilerError> {
    // C `main` receives the program name first, and the entry code skips it.
    let argv: Vec<CString> = std::iter::once(OsString::from("brolgac"))
        .chain(program_args.iter().cloned())
        .map(|arg| CString::new(arg.into_vec()).expect("an argument holds no NUL byte"))
        .collect();
    let argv_ptrs: Vec<*const c_char> = argv.iter().map(|arg| arg.as_ptr()).collect();
    let argc = i32::try_from(argv.len()).expect("the argument count fits in an i32");
    module
        .finalize_definitions()
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;

    let _jit_guard = JIT_EXEC_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    // Reset process-wide fast-alloc and pending-exception state before entering JIT code so no
    // stale pointers from an earlier thread survive into the new run.
    brolga_rt::shutdown::stop_ticks();
    brolga_rt::reset_runtime();
    let code_ptr = module.get_finalized_function(main_id);
    // SAFETY: `main_id` is `main`, whose code (compiled here or replayed from the recording of
    // such a compile) has C-ABI signature `(i32, ptr) -> i32`. It is finalized with all
    // relocations resolved, and `module` remains alive for the duration of the call.
    let main_fn: unsafe extern "C" fn(i32, *const *const c_char) -> i32 =
        unsafe { std::mem::transmute(code_ptr) };
    // SAFETY: All runtime symbols and safepoint tables are initialized inside `main_fn`.
    // `argv_ptrs` holds `argc` pointers to NUL-terminated strings that `argv` keeps alive past
    // the call.
    let exit_code = unsafe { main_fn(argc, argv_ptrs.as_ptr()) };
    // Clear heap objects and pointers into JIT memory before freeing it. Dropping the module
    // keeps the memory mapped, which on aarch64 is all of its reserved region.
    brolga_rt::shutdown::stop_ticks();
    brolga_rt::reset_runtime();
    // SAFETY: `main` has returned, the runtime starts no thread that could still run the code,
    // and the reset forgot every pointer the runtime held into the module.
    unsafe { module.free_memory() };
    Ok(exit_code)
}

#[allow(
    clippy::too_many_arguments,
    reason = "The parts of the program to emit, which the object writer and the JIT pass alike."
)]
fn emit_to_module<M: Module>(
    ctx: &Context,
    jrt_module: ModuleOp,
    layout: &ProgramLayout,
    continuations: FxHashSet<Ptr<Operation>>,
    stack_checks: &StackChecks,
    frames: JrtFrames,
    resources: &[EmbeddedResource],
    proof_checks: ProofChecks,
    metadata: &ProgramMetadata,
    host: Host,
    module: &mut M,
    isa: &dyn TargetIsa,
    threads: Option<NonZeroUsize>,
    mut code_sizes: Option<&mut BTreeMap<String, u64>>,
) -> Result<FuncId, CompilerError> {
    let ptr_ty = module.isa().pointer_type();
    // Programs with no resources carry no table and register none.
    let resource_table = if resources.is_empty() {
        None
    } else {
        let id = module
            .declare_data("jrt_resource_table", Linkage::Local, false, false)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        let mut desc = DataDescription::new();
        desc.set_align(8);
        desc.define(crate::resources::table_blob(resources).into_boxed_slice());
        module
            .define_data(id, &desc)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        Some(id)
    };
    let pending_exc_data = module
        .declare_data("JRT_PENDING_EXCEPTION", Linkage::Import, true, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let gc_alloc_data = module
        .declare_data(GC_ALLOC_SYMBOL, Linkage::Import, true, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let stack_limit_data = module
        .declare_data("JRT_STACK_LIMIT", Linkage::Import, true, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let size_class_table_data = module
        .declare_data("JRT_SIZE_CLASS_TABLE", Linkage::Import, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let mut state = ModuleCodegenState {
        ptr_ty,
        host,
        pending_exc_data,
        stack_limit_data,
        poll_requested_data: None,
        calls_c: false,
        watches_c_calls: false,
        task_data: None,
        upcalls: false,
        c_sites: Vec::new(),
        c_site_count: 0,
        no_switch_data: None,
        no_switch_names: FxHashMap::default(),
        gc_alloc_data,
        size_class_table_data,
        globals: FxHashMap::default(),
        meta_datas: FxHashMap::default(),
        string_datas: StringLiteralTable::default(),
        primitive_classes: BTreeMap::new(),
        proof_checks,
        uncounted_metas: match proof_checks {
            ProofChecks::Trust => FxHashSet::default(),
            ProofChecks::Trap => layout
                .laid_out()
                .filter(|c| !c.counted)
                .map(|c| c.meta_symbol.clone())
                .collect(),
        },
        dispatch_traps: match proof_checks {
            ProofChecks::Trust => FxHashMap::default(),
            ProofChecks::Trap => resolve_dispatch_checks(ctx, jrt_module, metadata, layout),
        },
        dispatch_sites: 0,
        itable_slots: FxHashMap::default(),
        class_itable: None,
        check_names: FxHashMap::default(),
        internal_funcs: FxHashMap::default(),
        removed_entries: FxHashMap::default(),
        runtime_funcs: FxHashMap::default(),
        uncalled: FxHashSet::default(),
        continuations,
        frames,
        resource_table,
        signature_table: None,
        string_globals: Vec::new(),
        init_records: BTreeMap::new(),
    };
    let mut records: Vec<JrtClassInitRecordOp> = Vec::new();
    let mut removed: Vec<(String, String)> = Vec::new();

    let top_ops: Vec<_> = jrt_module.get_body(ctx, 0).deref(ctx).iter(ctx).collect();

    // Pass 1: declare static globals and internal functions.
    for &op_ptr in &top_ops {
        if let Some(global) = Operation::get_op::<JrtGlobalOp>(op_ptr, ctx) {
            let sym = global.symbol(ctx);
            let clif_ty = pliron_to_clif_type(ctx, global.global_type(ctx), ptr_ty)?;
            let byte_size = usize::try_from(clif_ty.bytes()).expect("type size fits in usize");
            let data_id = module
                .declare_data(&sym, Linkage::Local, true, false)
                .map_err(|e| CompilerError::Codegen(e.to_string()))?;

            let mut desc = DataDescription::new();
            desc.set_align(u64::from(clif_ty.bytes()));
            if let Some(bits) = global.init_bits(ctx) {
                let raw = bits.to_le_bytes();
                desc.define(raw[..byte_size].to_vec().into_boxed_slice());
            } else {
                desc.define_zeroinit(byte_size);
            }
            module
                .define_data(data_id, &desc)
                .map_err(|e| CompilerError::Codegen(e.to_string()))?;
            if let Some(units) = global.init_string(ctx) {
                // The lifter admits a String ConstantValue only on a String field.
                assert!(
                    global.global_type(ctx).deref(ctx).is::<JrtPtrType>(),
                    "string initializer on non-reference global {sym}"
                );
                let slot = get_or_define_string_data(module, &mut state.string_datas, units)?;
                state.string_globals.push((data_id, slot));
            }
            state.globals.insert(sym, data_id);
        } else if let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) {
            let sym = func.get_symbol_name(ctx).to_string();
            let sig = build_func_signature(ctx, module, func, ptr_ty)?;
            let linkage = if sym == "main" {
                Linkage::Export
            } else {
                Linkage::Local
            };
            let func_id = module
                .declare_function(&sym, linkage, &sig)
                .map_err(|e| CompilerError::Codegen(e.to_string()))?;
            state.internal_funcs.insert(sym, (func_id, sig));
        } else if let Some(record) = Operation::get_op::<JrtClassInitRecordOp>(op_ptr, ctx) {
            let class = record.class_name(ctx);
            let sym = mangle_class_meta_symbol(&class).replacen("jmeta_", "jinit_", 1);
            let data_id = module
                .declare_data(&sym, Linkage::Local, true, false)
                .map_err(|e| CompilerError::Codegen(e.to_string()))?;
            state.init_records.insert(class, data_id);
            records.push(record);
        } else if let Some(removed_method) = Operation::get_op::<JrtRemovedMethodOp>(op_ptr, ctx) {
            removed.push((removed_method.symbol(ctx), removed_method.method_name(ctx)));
        } else if let Some(uncalled) = Operation::get_op::<JrtUncalledMethodOp>(op_ptr, ctx) {
            state.uncalled.insert(uncalled.symbol(ctx));
        } else {
            let opid = Operation::get_opid(op_ptr, ctx).to_string();
            return Err(CompilerError::Codegen(format!(
                "unexpected module-level jrt op: {opid}"
            )));
        }
    }

    verify_enum_labels(ctx, &top_ops)?;

    state.calls_c = top_ops.iter().any(|&op| {
        Operation::get_op::<FuncOp>(op, ctx).is_some_and(|func| {
            func.get_symbol_name(ctx).to_string() == "main" && keeps_c_stack(ctx, func)
        })
    });

    state.upcalls = state
        .internal_funcs
        .contains_key(crate::upcalls::RUN_SYMBOL.as_str());

    // A program with the hooks' runner polls for signals.
    if state
        .internal_funcs
        .contains_key(crate::shutdown::RUNNER_SYMBOL.as_str())
    {
        let data = module
            .declare_data("JRT_POLL_REQUESTED", Linkage::Import, true, false)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        state.poll_requested_data = Some(data);
        import_hook_entries(module, &mut state.runtime_funcs)?;
        state.watches_c_calls = state.calls_c;
    }

    // A program that can start a task keeps its locks in the header word, and a thread for each
    // task.
    if state
        .internal_funcs
        .contains_key(crate::tasks::RUNNER_SYMBOL.as_str())
    {
        let mut import = |name: &str| {
            module
                .declare_data(name, Linkage::Import, true, false)
                .map_err(|e| CompilerError::Codegen(e.to_string()))
        };
        state.task_data = Some(emit::TaskData {
            current_thread: import("JRT_CURRENT_THREAD")?,
            tag: import("JRT_MONITOR_TAG")?,
            thin_locks: import("JRT_THIN_LOCKS")?,
        });
        if state.proof_checks == ProofChecks::Trap {
            state.no_switch_data = Some(import("JRT_NO_SWITCH")?);
        }
    }

    // Pass 2: emit read-only `ClassMeta` tables, ref-offset arrays, vtables, and itables. A table
    // slot names a compiled function or a removed method's entry.
    let entry_ids = removed_entries::declare(module, removed.len())?;
    state.removed_entries = removed
        .iter()
        .map(|(sym, _)| sym.clone())
        .zip(entry_ids.iter().copied())
        .collect();
    let table_funcs: FxHashMap<&str, FuncId> = state
        .internal_funcs
        .iter()
        .map(|(sym, (id, _))| (sym.as_str(), *id))
        .chain(
            state
                .removed_entries
                .iter()
                .map(|(sym, id)| (sym.as_str(), *id)),
        )
        .collect();
    // Declared names are emitted only for a program that compiles a method that reports them,
    // and a program that only names an object's class in a message gets the lengths alone.
    let runs_helper = |method, parameter: &str| {
        let descriptor = format!("(L{parameter};)Ljava/lang/String;");
        state.runs(&mangle_method_symbol(
            CLASS_NAMES_HELPER,
            method,
            &descriptor,
        ))
    };
    let class_names = if runs_helper("getSimpleName", "java/lang/Class")
        || runs_helper("getCanonicalName", "java/lang/Class")
    {
        ClassNames::Declared(metadata)
    } else if runs_helper("simpleNameOf", "java/lang/Object") {
        ClassNames::SimpleTails(metadata)
    } else {
        ClassNames::Binary
    };
    // What a class declares is emitted only for a program that compiles a method that reports
    // it, and each half only for its own readers. This lays out the classes it names, so it
    // comes before the interface slots are assigned.
    let class_relations = |method, result: &str| {
        let descriptor = format!("(Ljava/lang/Class;){result}");
        state.runs(&mangle_method_symbol(
            CLASS_NAMES_HELPER,
            method,
            &descriptor,
        ))
    };
    let wanted = class_relations::Wanted {
        interfaces: class_relations("getInterfaces", "[Ljava/lang/Class;"),
        nesting: class_relations("getEnclosingClass", "Ljava/lang/Class;")
            || class_relations("getDeclaringClass", "Ljava/lang/Class;")
            || class_relations("isMemberClass", "Z")
            || class_relations("isLocalClass", "Z")
            || class_relations("isAnonymousClass", "Z"),
        names: matches!(class_names, ClassNames::Declared(_)),
    };
    let relations = class_relations::collect(metadata, layout, wanted);
    let slots = itable_slots::ItableSlots::assign(layout);
    state.itable_slots = layout
        .interfaces
        .iter()
        .filter_map(|(name, il)| {
            let slot = slots.slot(il.interface_id)?;
            Some((mangle_class_meta_symbol(name), (il.interface_id, slot)))
        })
        .collect();
    state.class_itable = emit_all_class_metadata(
        module,
        layout,
        &slots,
        ptr_ty,
        &table_funcs,
        &mut state.runtime_funcs,
        &mut state.meta_datas,
        proof_checks,
        class_names,
        &relations,
    )?;
    // The array records are listed only for a program that makes arrays of a class it is
    // handed at run time.
    if state.runs(&mangle_method_symbol(
        "java/lang/reflect/Array",
        "allocate",
        "(Ljava/lang/Class;I)Ljava/lang/Object;",
    )) {
        emit_array_records(module, layout, &state.meta_datas)?;
    }
    if let Some(table) = &layout.signature_table {
        state.signature_table = Some(emit_signature_table(
            module,
            layout,
            table,
            &state.meta_datas,
        )?);
    }
    let entries: Vec<(FuncId, String)> = entry_ids
        .into_iter()
        .zip(removed.into_iter().map(|(_, name)| name))
        .collect();
    removed_entries::define(module, &mut state.runtime_funcs, &entries)?;
    define_class_init_records(ctx, module, layout, &records, &state)?;

    // Pass 3: lower every Java function first and collect Cranelift safepoint stack maps, then
    // emit the read-only safepoint tables and lower C-ABI `main` last so it registers them.
    let mut c_main_func: Option<FuncOp> = None;
    let mut java_funcs = Vec::new();
    for op_ptr in top_ops {
        let Some(jrt_func) = Operation::get_op::<FuncOp>(op_ptr, ctx) else {
            continue;
        };
        if &*jrt_func.get_symbol_name(ctx).to_string() == "main" {
            c_main_func = Some(jrt_func);
        } else {
            java_funcs.push(jrt_func);
        }
    }

    let mut fn_builder_ctx = FunctionBuilderContext::new();
    let mut emitted = EmittedFunctions::default();
    compilers::with_compilers(
        isa,
        compilers::thread_count(threads),
        java_funcs.len(),
        |compilers| {
            let mut clif_ctx = module.make_context();
            let mut pending: VecDeque<PendingFunction> = VecDeque::new();
            let mut remaining = java_funcs.into_iter();
            // A translation error, held until every earlier function is defined, whose own
            // error comes first.
            let mut failed = None;
            loop {
                let next = if pending.len() < compilers::IN_FLIGHT {
                    remaining.next()
                } else {
                    None
                };
                let translated = next.map(|jrt_func| {
                    let symbol = jrt_func.get_symbol_name(ctx).to_string();
                    let (func_id, sig) = state.internal_funcs[&symbol].clone();
                    // Functions lowering synthesized are outside the plan and check when they
                    // call Java.
                    let check = if stack_checks.plans(&symbol) {
                        stack_checks.checks(&symbol)
                    } else {
                        calls_java(ctx, jrt_func)
                    };
                    clif_ctx.func.signature = sig;
                    let lowered = lower_function_body(
                        ctx,
                        jrt_func,
                        None,
                        StackCheck::from(check),
                        module,
                        &mut state,
                        &mut clif_ctx,
                        &mut fn_builder_ctx,
                    );
                    let function = PendingFunction {
                        jrt_func,
                        symbol,
                        func_id,
                        check,
                        c_sites: std::mem::take(&mut state.c_sites),
                    };
                    let func = std::mem::replace(&mut clif_ctx.func, Function::new());
                    (lowered, function, func)
                });
                match translated {
                    Some((Ok(()), function, func)) => {
                        compilers.submit(function.symbol.clone(), func);
                        pending.push_back(function);
                        continue;
                    }
                    Some((Err(error), ..)) => {
                        failed = Some(error);
                        remaining = Vec::new().into_iter();
                        continue;
                    }
                    None => {}
                }

                let Some(function) = pending.pop_front() else {
                    return failed.map_or(Ok(()), Err);
                };
                let mut code = compilers.take().finish()?;
                let PendingFunction {
                    jrt_func,
                    symbol,
                    func_id,
                    mut check,
                    mut c_sites,
                } = function;
                // Only a function that checks may have a frame this large.
                if !check && code.frame > MAX_UNCHECKED_FRAME {
                    check = true;
                    clif_ctx.func.signature = code.func.signature.clone();
                    // The calls to C keep the data objects declared for them.
                    state.c_sites = c_sites;
                    lower_function_body(
                        ctx,
                        jrt_func,
                        None,
                        StackCheck::Prologue,
                        module,
                        &mut state,
                        &mut clif_ctx,
                        &mut fn_builder_ctx,
                    )?;
                    let func = std::mem::replace(&mut clif_ctx.func, Function::new());
                    c_sites = std::mem::take(&mut state.c_sites);
                    code = compilers.compile_here(symbol.clone(), func).finish()?;
                }
                if check {
                    emitted.largest_checked_frame = emitted.largest_checked_frame.max(code.frame);
                }

                if let Some(sizes) = code_sizes.as_deref_mut() {
                    let bytes = u64::try_from(code.compiled.buffer.data().len())
                        .expect("a size fits in u64");
                    sizes.insert(symbol.clone(), bytes);
                }
                let frame_table::CallSites { sites, to_c, .. } = define_and_collect_safepoints(
                    module,
                    func_id,
                    &symbol,
                    &state.frames,
                    &c_sites,
                    &code,
                    &mut emitted.safepoints,
                    &mut emitted.safepoint_offsets,
                )?;
                emitted.frame_sites.push(frame_table::FunctionSites {
                    func_id,
                    sites,
                    to_c,
                });
            }
        },
    )?;
    let EmittedFunctions {
        safepoints,
        safepoint_offsets,
        frame_sites,
        largest_checked_frame,
    } = emitted;

    let mut safepoint_tables = emit_safepoint_tables(module, &safepoints, &safepoint_offsets)?;
    safepoint_tables.below_check = crate::stack_check::below_check(largest_checked_frame);
    let walker_runs = |class: &str, name: &str, descriptor: &str| {
        state.runs(&mangle_method_symbol(class, name, descriptor))
    };
    safepoint_tables.calls_c = c_main_func.is_some_and(|main| keeps_c_stack(ctx, main));
    let (table, methods) = frame_table::emit_frame_table(module, &frame_sites, &state.frames)?;
    safepoint_tables.frame_table = Some(table);
    if state.watches_c_calls {
        safepoint_tables.c_call_sites = Some(frame_table::emit_c_call_sites(
            module,
            &frame_sites,
            &state.frames,
        )?);
    }
    // Each side table is emitted only for a program that compiles the method that reads it.
    if walker_runs("java/lang/StackWalker", "classOf", "(J)Ljava/lang/Class;") {
        safepoint_tables.frame_classes = Some(frame_table::emit_method_classes(
            module,
            &methods,
            &state.meta_datas,
        )?);
    }
    if walker_runs(
        "java/lang/StackWalker$Frame",
        "getDescriptor",
        "()Ljava/lang/String;",
    ) {
        safepoint_tables.frame_descriptors =
            Some(frame_table::emit_method_descriptors(module, &methods)?);
    }

    let jrt_main = c_main_func
        .ok_or_else(|| CompilerError::Codegen("missing synthesized `main` entry".to_owned()))?;
    let (main_id, sig) = state.internal_funcs["main"].clone();
    let mut clif_ctx = module.make_context();
    clif_ctx.func.signature = sig;

    lower_function_body(
        ctx,
        jrt_main,
        Some((layout, &safepoint_tables)),
        StackCheck::None,
        module,
        &mut state,
        &mut clif_ctx,
        &mut fn_builder_ctx,
    )?;

    define_and_clear(module, main_id, "main", &mut clif_ctx)?;
    Ok(main_id)
}

/// Defines each declared `ClassInitRecord`: uninitialized, with no error, pointing at its class's
/// `ClassMeta`, its `<clinit>` and an array of its predecessors' records.
fn define_class_init_records<M: Module>(
    ctx: &Context,
    module: &mut M,
    layout: &ProgramLayout,
    records: &[JrtClassInitRecordOp],
    state: &ModuleCodegenState,
) -> Result<(), CompilerError> {
    use brolga_rt::class_init::{
        CLASS_INIT_CLINIT_FIRST, CLASS_INIT_UNINITIALIZED, ClassInitRecord,
    };
    let codegen_err = |e: cranelift_module::ModuleError| CompilerError::Codegen(e.to_string());
    let offset = |o: usize| u32::try_from(o).expect("record offset fits in u32");
    for record in records {
        let class = record.class_name(ctx);
        let predecessors = record.predecessors(ctx);
        let mut bytes = vec![0u8; size_of::<ClassInitRecord>()];
        bytes[offset_of!(ClassInitRecord, state)] = CLASS_INIT_UNINITIALIZED;
        if record.clinit_first(ctx) {
            bytes[offset_of!(ClassInitRecord, flags)] = CLASS_INIT_CLINIT_FIRST;
        }
        let count_at = offset_of!(ClassInitRecord, predecessor_count);
        bytes[count_at..count_at + 8].copy_from_slice(&(predecessors.len() as u64).to_le_bytes());
        let mut desc = DataDescription::new();
        desc.set_align(8);
        desc.define(bytes.into_boxed_slice());

        let meta_sym = &layout
            .laid_out_class(&class)
            .unwrap_or_else(|| panic!("record for {class}, which has no layout"))
            .meta_symbol;
        let meta = module.declare_data_in_data(state.meta_datas[meta_sym], &mut desc);
        desc.write_data_addr(offset(offset_of!(ClassInitRecord, meta)), meta, 0);
        if let Some(clinit) = record.clinit(ctx) {
            let func_id = state
                .java_func(&clinit)
                .expect("a record's initializer is compiled");
            let func = module.declare_func_in_data(func_id, &mut desc);
            desc.write_function_addr(offset(offset_of!(ClassInitRecord, clinit)), func);
        }
        if !predecessors.is_empty() {
            let sym = mangle_class_meta_symbol(&class).replacen("jmeta_", "jinitp_", 1);
            let array_id = module
                .declare_data(&sym, Linkage::Local, false, false)
                .map_err(codegen_err)?;
            let mut array = DataDescription::new();
            array.set_align(8);
            array.define(vec![0u8; predecessors.len() * size_of::<usize>()].into_boxed_slice());
            for (i, predecessor) in predecessors.iter().enumerate() {
                let gv = module.declare_data_in_data(state.init_records[predecessor], &mut array);
                array.write_data_addr(offset(i * size_of::<usize>()), gv, 0);
            }
            module.define_data(array_id, &array).map_err(codegen_err)?;
            let gv = module.declare_data_in_data(array_id, &mut desc);
            desc.write_data_addr(offset(offset_of!(ClassInitRecord, predecessors)), gv, 0);
        }
        module
            .define_data(state.init_records[&class], &desc)
            .map_err(codegen_err)?;
    }
    Ok(())
}

/// Where dispatch finds the method of each call a `jrt.dispatch_check` covers, the symbol of its
/// direct target and the text an abort prints, resolved once per distinct call. Only a build
/// whose proof checks trap needs it.
fn resolve_dispatch_checks(
    ctx: &Context,
    jrt_module: ModuleOp,
    metadata: &ProgramMetadata,
    layout: &ProgramLayout,
) -> FxHashMap<Arc<DispatchCall>, DispatchTrap> {
    let mut traps = FxHashMap::default();
    for op in jrt_module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        let Some(func) = Operation::get_op::<FuncOp>(op, ctx) else {
            continue;
        };
        for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in bb.deref(ctx).iter(ctx) {
                let Some(check) = Operation::get_op::<JrtDispatchCheckOp>(op, ctx) else {
                    continue;
                };
                let call = check.call(ctx);
                if traps.contains_key(&call) {
                    continue;
                }
                let DispatchCall {
                    kind,
                    owner,
                    name,
                    descriptor,
                    target,
                } = &*call;
                let slot = dispatch_slot(
                    metadata,
                    layout.view(metadata),
                    *kind,
                    owner,
                    name,
                    descriptor,
                );
                let target_symbol = metadata
                    .special_call_target(target, name, descriptor)
                    .unwrap_or_else(|| {
                        panic!(
                            "devirtualized to {target}.{name}{descriptor}, which does not resolve"
                        )
                    })
                    .method
                    .symbol
                    .clone();
                let text = format!("{owner}.{name}{descriptor}, devirtualized to {target}.{name}");
                traps.insert(
                    call.clone(),
                    DispatchTrap {
                        slot,
                        target_symbol,
                        text,
                    },
                );
            }
        }
    }
    traps
}

/// What class records carry besides their binary names.
#[derive(Clone, Copy)]
enum ClassNames<'a> {
    Binary,
    /// For each nested class, how much of its binary name's end is its simple name.
    SimpleTails(&'a ProgramMetadata),
    Declared(&'a ProgramMetadata),
}

impl<'a> ClassNames<'a> {
    /// The declared names to store after the binary name of `class`, and the flag bits to set.
    fn of(self, class: &str) -> (Option<&'a DeclaredNames>, u32) {
        let declared = |metadata: &'a ProgramMetadata| {
            let info = metadata.get(class).expect("a laid-out class has metadata");
            &info.declared_names
        };
        match self {
            Self::Binary => (None, 0),
            Self::Declared(metadata) => (Some(declared(metadata)), 0),
            Self::SimpleTails(metadata) => {
                let names = declared(metadata);
                if names.simple == DeclaredNames::top_level(class).simple {
                    return (None, 0);
                }
                match brolga_rt::class_names::tail_flags(class, &names.simple) {
                    Some(flags) => (None, flags),
                    None => (Some(names), 0),
                }
            }
        }
    }
}

#[allow(
    clippy::too_many_arguments,
    reason = "The module tables the records point into, and where the declared names come from."
)]
fn emit_all_class_metadata<M: Module>(
    module: &mut M,
    layout: &ProgramLayout,
    slots: &itable_slots::ItableSlots,
    ptr_ty: ClifType,
    table_funcs: &FxHashMap<&str, FuncId>,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    meta_datas: &mut FxHashMap<String, DataId>,
    proof_checks: ProofChecks,
    class_names: ClassNames<'_>,
    relations: &FxHashMap<String, class_relations::Relations>,
) -> Result<Option<(DataId, usize)>, CompilerError> {
    for cls in layout.laid_out() {
        let linkage = if cls.origin == ClassOrigin::BuiltinCore {
            Linkage::Import
        } else {
            Linkage::Local
        };
        let id = module
            .declare_data(&cls.meta_symbol, linkage, false, false)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        meta_datas.insert(cls.meta_symbol.clone(), id);
    }

    for cls in layout.laid_out() {
        if cls.origin == ClassOrigin::BuiltinCore {
            continue;
        }
        let (names, simple_tail) = class_names.of(&cls.class_name);
        let own = relations
            .get(&cls.class_name)
            .map(|own| class_relations::define(module, &cls.meta_symbol, own, meta_datas))
            .transpose()?;
        let record = layout
            .signature_table
            .as_ref()
            .map_or(0, |table| signature_record(table, &cls.class_name));
        emit_class_meta(
            module,
            cls,
            slots,
            ptr_ty,
            table_funcs,
            runtime_funcs,
            meta_datas,
            proof_checks,
            names,
            simple_tail,
            own,
            record,
        )?;
    }

    for arr in &layout.array_metas {
        let id = module
            .declare_data(&arr.meta_symbol, Linkage::Local, false, false)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        meta_datas.insert(arr.meta_symbol.clone(), id);
    }
    let shared = emit_array_tables(module, layout, slots, ptr_ty, table_funcs, runtime_funcs)?;
    for arr in &layout.array_metas {
        emit_array_meta(module, arr, &shared, meta_datas)?;
    }
    emit_runtime_class_metas(module, meta_datas)?;

    let Some(tables) = layout.class_record_itables() else {
        return Ok(None);
    };
    let placed = slots.place(&tables);
    // The runtime holds the record, so a slot whose method was removed stays empty. No call
    // reaches it.
    let id = emit_itable(
        module,
        "jmeta_java_lang_Class",
        CLASS_CLASS,
        &placed,
        true,
        ptr_ty,
        table_funcs,
        runtime_funcs,
    )?;
    Ok(Some((id, placed.len())))
}

/// Emits the table of every array record, laid out by the runtime's `ArrayRecords`.
fn emit_array_records<M: Module>(
    module: &mut M,
    layout: &ProgramLayout,
    meta_datas: &FxHashMap<String, DataId>,
) -> Result<(), CompilerError> {
    let head = size_of::<brolga_rt::reflect_arrays::ArrayRecords>();
    let mut bytes = vec![0u8; head + layout.array_metas.len() * 8];
    write_le_u64(
        &mut bytes,
        offset_of!(brolga_rt::reflect_arrays::ArrayRecords, count),
        layout.array_metas.len() as u64,
    );
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(bytes.into_boxed_slice());
    for (index, array) in layout.array_metas.iter().enumerate() {
        let record = module.declare_data_in_data(meta_datas[&array.meta_symbol], &mut desc);
        desc.write_data_addr(offset_u32(head + index * 8), record, 0);
    }
    let id = module
        .declare_data(ARRAY_RECORDS_SYMBOL, Linkage::Local, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    module
        .define_data(id, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))
}

/// Symbol of the `RuntimeClassMetas` table that C `main` registers with the runtime.
pub(super) const RUNTIME_CLASS_METAS_SYMBOL: &str = "jrt_runtime_class_metas";

/// Emits the `RuntimeClassMetas` table, laid out by the runtime's definition. A class the
/// program does not contain gets a null entry.
fn emit_runtime_class_metas<M: Module>(
    module: &mut M,
    meta_datas: &mut FxHashMap<String, DataId>,
) -> Result<(), CompilerError> {
    let id = module
        .declare_data(RUNTIME_CLASS_METAS_SYMBOL, Linkage::Local, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(vec![0u8; size_of::<RuntimeClassMetas>()].into_boxed_slice());
    for &(class, offset) in RUNTIME_CLASSES {
        if let Some(&meta_id) = meta_datas.get(&mangle_class_meta_symbol(class)) {
            let gv = module.declare_data_in_data(meta_id, &mut desc);
            desc.write_data_addr(offset_u32(offset), gv, 0);
        }
    }
    module
        .define_data(id, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    meta_datas.insert(RUNTIME_CLASS_METAS_SYMBOL.to_owned(), id);
    Ok(())
}

/// The vtable and itable every array type shares.
struct ArrayTables {
    vtable: DataId,
    vtable_len: usize,
    itable: Option<DataId>,
    itable_len: usize,
}

/// Emits `Object`'s vtable for arrays, and an itable naming the interfaces every array
/// implements, none of which has methods.
fn emit_array_tables<M: Module>(
    module: &mut M,
    layout: &ProgramLayout,
    slots: &itable_slots::ItableSlots,
    ptr_ty: ClifType,
    table_funcs: &FxHashMap<&str, FuncId>,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
) -> Result<ArrayTables, CompilerError> {
    let object = layout
        .laid_out_class("java/lang/Object")
        .expect("every program has java/lang/Object");
    let vtable = module
        .declare_data("jmeta_array_vtable", Linkage::Local, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(vec![0u8; object.vtable.len() * 8].into_boxed_slice());
    for (slot_idx, entry) in object.vtable.iter().enumerate() {
        let impl_sym = entry
            .impl_symbol
            .as_ref()
            .expect("Object implements every vtable slot");
        let func_id = resolve_table_func_id(
            module,
            table_funcs,
            runtime_funcs,
            impl_sym,
            entry.is_runtime,
            ptr_ty,
        )?;
        let fref = module.declare_func_in_data(func_id, &mut desc);
        desc.write_function_addr(offset_u32(slot_idx * 8), fref);
    }
    module
        .define_data(vtable, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;

    let placed = slots.place_ids(layout.array_interface_ids.iter().copied());
    let itable = if placed.is_empty() {
        None
    } else {
        let id = module
            .declare_data("jmeta_array_itable", Linkage::Local, false, false)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        let mut raw = vec![0u8; placed.len() * ITABLE_ENTRY_SIZE];
        for (i, &interface_id) in placed.iter().enumerate() {
            write_le_u32(
                &mut raw,
                i * ITABLE_ENTRY_SIZE + offset_of!(ITableEntry, interface_id),
                interface_id,
            );
        }
        let mut desc = DataDescription::new();
        desc.set_align(8);
        desc.define(raw.into_boxed_slice());
        module
            .define_data(id, &desc)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        Some(id)
    };
    Ok(ArrayTables {
        vtable,
        vtable_len: object.vtable.len(),
        itable,
        itable_len: placed.len(),
    })
}

#[allow(
    clippy::too_many_arguments,
    reason = "One class, and the module tables its record points into."
)]
fn emit_class_meta<M: Module>(
    module: &mut M,
    cls: &ClassLayout,
    slots: &itable_slots::ItableSlots,
    ptr_ty: ClifType,
    table_funcs: &FxHashMap<&str, FuncId>,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    meta_datas: &FxHashMap<String, DataId>,
    proof_checks: ProofChecks,
    names: Option<&DeclaredNames>,
    simple_tail: u32,
    relations: Option<DataId>,
    signature_record: u32,
) -> Result<(), CompilerError> {
    let name_sym = format!("{}_name", cls.meta_symbol);
    let mut name_bytes = cls.class_name.as_bytes().to_vec();
    if let Some(names) = names {
        name_bytes.extend(brolga_rt::class_names::encode(
            &names.simple,
            names.canonical.as_deref(),
        ));
    }
    let name_id = define_readonly_bytes(module, &name_sym, &name_bytes, 1)?;

    let ref_offsets_id = if cls.ref_field_offsets.is_empty() {
        None
    } else {
        let mut raw = Vec::with_capacity(cls.ref_field_offsets.len() * 4);
        for &off in &cls.ref_field_offsets {
            raw.extend_from_slice(&off.to_le_bytes());
        }
        let sym = format!("{}_refs", cls.meta_symbol);
        Some(define_readonly_bytes(module, &sym, &raw, 4)?)
    };

    let vtable_id = if cls.vtable.is_empty() {
        None
    } else {
        let sym = format!("{}_vtable", cls.meta_symbol);
        let id = module
            .declare_data(&sym, Linkage::Local, false, false)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        let mut desc = DataDescription::new();
        desc.set_align(8);
        desc.define(vec![0u8; cls.vtable.len() * 8].into_boxed_slice());

        for (slot_idx, entry) in cls.vtable.iter().enumerate() {
            let Some(impl_sym) = &entry.impl_symbol else {
                assert!(
                    cls.is_abstract,
                    "vtable slot {slot_idx} ({}{}) of concrete class {} names no method or stub",
                    entry.name, entry.descriptor, cls.class_name
                );
                continue;
            };
            let func_id = resolve_table_func_id(
                module,
                table_funcs,
                runtime_funcs,
                impl_sym,
                entry.is_runtime,
                ptr_ty,
            )?;
            let fref = module.declare_func_in_data(func_id, &mut desc);
            desc.write_function_addr(offset_u32(slot_idx * 8), fref);
        }
        module
            .define_data(id, &desc)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        Some(id)
    };

    let placed = slots.place(&cls.itables);
    let itable_id = if placed.is_empty() {
        None
    } else {
        Some(emit_itable(
            module,
            &cls.meta_symbol,
            &cls.class_name,
            &placed,
            cls.is_abstract,
            ptr_ty,
            table_funcs,
            runtime_funcs,
        )?)
    };

    let mut flags = if cls.is_interface {
        CLASS_FLAG_INTERFACE
    } else if cls.class_name == STRING_CLASS {
        CLASS_FLAG_STRING
    } else {
        0
    };
    if proof_checks == ProofChecks::Trap && !cls.counted {
        flags |= CLASS_FLAG_UNCOUNTED;
    }
    flags |= u32::from(cls.modifiers) << CLASS_MODIFIERS_SHIFT;
    flags |= simple_tail;
    if names.is_some() {
        flags |= CLASS_FLAG_DECLARED_NAMES;
    }
    let mut bytes = [0u8; CLASS_META_SIZE];
    write_le_u64(
        &mut bytes,
        offset_of!(ClassMeta, name_len),
        cls.class_name.len() as u64,
    );
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, elem_size),
        signature_record,
    );
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, instance_size),
        cls.instance_size,
    );
    write_le_u32(&mut bytes, offset_of!(ClassMeta, flags), flags);
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, ref_field_count),
        u32::try_from(cls.ref_field_offsets.len())
            .expect("a class's reference field count fits in u32"),
    );
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, vtable_len),
        u32::try_from(cls.vtable.len()).expect("a vtable's length fits in u32"),
    );
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, itable_len),
        u32::try_from(placed.len()).expect("a class's itable length fits in u32"),
    );
    // No code tests for a class without ids. The empty interval matches no object if the
    // runtime reads it.
    let (euler_in, euler_out) = cls.interval.unwrap_or(EMPTY_EULER_INTERVAL);
    write_le_u32(&mut bytes, offset_of!(ClassMeta, euler_in), euler_in);
    write_le_u32(&mut bytes, offset_of!(ClassMeta, euler_out), euler_out);

    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(bytes.to_vec().into_boxed_slice());

    let name_gv = module.declare_data_in_data(name_id, &mut desc);
    desc.write_data_addr(offset_u32(offset_of!(ClassMeta, name_ptr)), name_gv, 0);

    if let Some(refs_id) = ref_offsets_id {
        let refs_gv = module.declare_data_in_data(refs_id, &mut desc);
        desc.write_data_addr(offset_u32(offset_of!(ClassMeta, ref_offsets)), refs_gv, 0);
    }

    if let Some(super_sym) = &cls.super_meta_symbol
        && let Some(&super_id) = meta_datas.get(super_sym)
    {
        let super_gv = module.declare_data_in_data(super_id, &mut desc);
        desc.write_data_addr(offset_u32(offset_of!(ClassMeta, super_meta)), super_gv, 0);
    }

    if let Some(vt_id) = vtable_id {
        let vt_gv = module.declare_data_in_data(vt_id, &mut desc);
        desc.write_data_addr(offset_u32(offset_of!(ClassMeta, vtable)), vt_gv, 0);
    }

    if let Some(it_id) = itable_id {
        let it_gv = module.declare_data_in_data(it_id, &mut desc);
        desc.write_data_addr(offset_u32(offset_of!(ClassMeta, itable)), it_gv, 0);
    }

    if let Some(relations) = relations {
        let relations_gv = module.declare_data_in_data(relations, &mut desc);
        desc.write_data_addr(
            offset_u32(offset_of!(ClassMeta, component_meta)),
            relations_gv,
            0,
        );
    }

    let meta_id = meta_datas[&cls.meta_symbol];
    module
        .define_data(meta_id, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    Ok(())
}

const CLASS_CLASS: &str = "java/lang/Class";

/// Emits the table `brolga_rt::signatures` reads, laid out as its module documentation says.
fn emit_signature_table<M: Module>(
    module: &mut M,
    layout: &ProgramLayout,
    table: &SignatureTable,
    meta_datas: &FxHashMap<String, DataId>,
) -> Result<DataId, CompilerError> {
    let codegen = |e: cranelift_module::ModuleError| CompilerError::Codegen(e.to_string());
    let id = module
        .declare_data("jrt_signature_table", Linkage::Local, false, false)
        .map_err(codegen)?;
    let header = signatures::HEADER;
    let mut raw = vec![0; header + 8 * table.references.len()];
    raw.extend_from_slice(&table.records);
    let message = signatures::MISSING_ENTRY;
    for (word, value) in [
        signature_record(table, CLASS_CLASS),
        u32::try_from(table.references.len()).expect("classes are counted in 32 bits"),
        u32::try_from(raw.len()).expect("the table's size was checked"),
        u32::try_from(message.len()).expect("the message is short"),
    ]
    .into_iter()
    .enumerate()
    {
        write_le_u32(&mut raw, 4 * word, value);
    }
    raw.extend_from_slice(message);
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(raw.into_boxed_slice());
    for (index, name) in table.references.iter().enumerate() {
        let symbol = if name.starts_with('[') {
            let array = layout.array(name);
            &array
                .expect("a referenced array type is laid out")
                .meta_symbol
        } else {
            let class = layout.laid_out_class(name);
            &class.expect("a referenced class is laid out").meta_symbol
        };
        let value = module.declare_data_in_data(meta_datas[symbol], &mut desc);
        desc.write_data_addr(offset_u32(header + 8 * index), value, 0);
    }
    module.define_data(id, &desc).map_err(codegen)?;
    Ok(id)
}

/// What the record of `class` holds in `ClassMeta::elem_size`, which only arrays otherwise use:
/// 0 for a class the table has no answer for, 1 for one with no record, and otherwise the
/// record's offset plus 2.
fn signature_record(table: &SignatureTable, class: &str) -> u32 {
    match table.classes.get(class) {
        None => 0,
        Some(None) => 1,
        Some(Some(at)) => at.checked_add(2).expect("the table's size was checked"),
    }
}

/// Emits the itable of the class `class_name`, whose entries `placed` holds by slot. In a class
/// that `may_be_empty`, a slot with no method, or with one that was removed, stays empty.
#[allow(
    clippy::too_many_arguments,
    reason = "One table, and the module tables it points into."
)]
fn emit_itable<M: Module>(
    module: &mut M,
    meta_symbol: &str,
    class_name: &str,
    placed: &[Option<&ITableLayout>],
    may_be_empty: bool,
    ptr_ty: ClifType,
    table_funcs: &FxHashMap<&str, FuncId>,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
) -> Result<DataId, CompilerError> {
    let mut method_tables = Vec::with_capacity(placed.len());
    for entry in placed {
        let Some(entry) = entry else {
            method_tables.push(None);
            continue;
        };
        if entry.methods.is_empty() {
            method_tables.push(None);
            continue;
        }
        let sym = format!("{}_imethods_{}", meta_symbol, entry.interface_id);
        let id = module
            .declare_data(&sym, Linkage::Local, false, false)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        let mut desc = DataDescription::new();
        desc.set_align(8);
        desc.define(vec![0u8; entry.methods.len() * 8].into_boxed_slice());
        let mut first_method = None;
        for (slot_idx, method_opt) in entry.methods.iter().enumerate() {
            let Some((impl_sym, is_runtime)) = method_opt else {
                assert!(
                    may_be_empty,
                    "itable slot {slot_idx} of interface {} in concrete class {} names no \
                     method or stub",
                    entry.interface_id, class_name
                );
                continue;
            };
            // Only the runtime's `Class` record has no entry for a removed method.
            if class_name == CLASS_CLASS
                && !is_runtime
                && !table_funcs.contains_key(impl_sym.as_str())
            {
                continue;
            }
            let func_id = resolve_table_func_id(
                module,
                table_funcs,
                runtime_funcs,
                impl_sym,
                *is_runtime,
                ptr_ty,
            )?;
            let fref = module.declare_func_in_data(func_id, &mut desc);
            desc.write_function_addr(offset_u32(slot_idx * 8), fref);
            if slot_idx == 0 {
                first_method = Some(func_id);
            }
        }
        module
            .define_data(id, &desc)
            .map_err(|e| CompilerError::Codegen(e.to_string()))?;
        method_tables.push(Some((id, first_method)));
    }

    let sym = format!("{}_itable", meta_symbol);
    let id = module
        .declare_data(&sym, Linkage::Local, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let mut raw = vec![0u8; placed.len() * ITABLE_ENTRY_SIZE];
    for (i, entry) in placed.iter().enumerate() {
        write_le_u32(
            &mut raw,
            i * ITABLE_ENTRY_SIZE + offset_of!(ITableEntry, interface_id),
            entry.map_or(ITABLE_HOLE, |e| e.interface_id),
        );
    }
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(raw.into_boxed_slice());
    for (i, table) in method_tables.into_iter().enumerate() {
        if let Some((mt_id, first_method)) = table {
            let gv = module.declare_data_in_data(mt_id, &mut desc);
            desc.write_data_addr(
                offset_u32(i * ITABLE_ENTRY_SIZE + offset_of!(ITableEntry, methods)),
                gv,
                0,
            );
            if let Some(func_id) = first_method {
                let fref = module.declare_func_in_data(func_id, &mut desc);
                desc.write_function_addr(
                    offset_u32(i * ITABLE_ENTRY_SIZE + ITABLE_ENTRY_FIRST_METHOD_OFFSET),
                    fref,
                );
            }
        }
    }
    module
        .define_data(id, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    Ok(id)
}

fn resolve_table_func_id<M: Module>(
    module: &mut M,
    table_funcs: &FxHashMap<&str, FuncId>,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    impl_sym: &str,
    is_runtime: bool,
    ptr_ty: ClifType,
) -> Result<FuncId, CompilerError> {
    if is_runtime {
        declare_builtin_vtable_runtime(module, runtime_funcs, impl_sym, ptr_ty)
    } else {
        table_funcs.get(impl_sym).copied().ok_or_else(|| {
            CompilerError::Codegen(format!("table entry {impl_sym} not declared in module"))
        })
    }
}

fn emit_array_meta<M: Module>(
    module: &mut M,
    arr: &ArrayMetaLayout,
    shared: &ArrayTables,
    meta_datas: &FxHashMap<String, DataId>,
) -> Result<(), CompilerError> {
    let name_sym = format!("{}_name", arr.meta_symbol);
    let name_id = define_readonly_bytes(module, &name_sym, arr.descriptor.as_bytes(), 1)?;

    let flags = CLASS_FLAG_ARRAY
        | if arr.component_meta_symbol.is_some() {
            CLASS_FLAG_REF_ARRAY
        } else {
            0
        }
        | if arr.descriptor == "[Z" {
            CLASS_FLAG_BOOLEAN_ARRAY
        } else {
            0
        };
    let mut bytes = [0u8; CLASS_META_SIZE];
    write_le_u64(
        &mut bytes,
        offset_of!(ClassMeta, name_len),
        arr.descriptor.len() as u64,
    );
    write_le_u32(&mut bytes, offset_of!(ClassMeta, flags), flags);
    write_le_u32(&mut bytes, offset_of!(ClassMeta, elem_size), arr.elem_size);
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, vtable_len),
        u32::try_from(shared.vtable_len).expect("a vtable's length fits in u32"),
    );
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, itable_len),
        u32::try_from(shared.itable_len).expect("a class's interface count fits in u32"),
    );
    write_le_u32(&mut bytes, offset_of!(ClassMeta, euler_in), arr.euler_in);
    write_le_u32(&mut bytes, offset_of!(ClassMeta, euler_out), arr.euler_out);
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, elem_euler_in),
        arr.elem_euler_in,
    );
    write_le_u32(
        &mut bytes,
        offset_of!(ClassMeta, elem_euler_out),
        arr.elem_euler_out,
    );

    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(bytes.to_vec().into_boxed_slice());

    let name_gv = module.declare_data_in_data(name_id, &mut desc);
    desc.write_data_addr(offset_u32(offset_of!(ClassMeta, name_ptr)), name_gv, 0);
    let vt_gv = module.declare_data_in_data(shared.vtable, &mut desc);
    desc.write_data_addr(offset_u32(offset_of!(ClassMeta, vtable)), vt_gv, 0);
    if let Some(itable) = shared.itable {
        let it_gv = module.declare_data_in_data(itable, &mut desc);
        desc.write_data_addr(offset_u32(offset_of!(ClassMeta, itable)), it_gv, 0);
    }
    if let Some(component) = &arr.component_meta_symbol {
        let component_gv = module.declare_data_in_data(meta_datas[component], &mut desc);
        desc.write_data_addr(
            offset_u32(offset_of!(ClassMeta, component_meta)),
            component_gv,
            0,
        );
    }

    module
        .define_data(meta_datas[&arr.meta_symbol], &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    Ok(())
}

fn declare_builtin_vtable_runtime<M: Module>(
    module: &mut M,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    symbol: &str,
    ptr_ty: ClifType,
) -> Result<FuncId, CompilerError> {
    let spec = brolga_rt::lookup_runtime_fn(symbol).ok_or_else(|| {
        CompilerError::Codegen(format!("unknown builtin vtable runtime symbol: {symbol}"))
    })?;
    let params: Vec<ClifType> = spec
        .params
        .iter()
        .map(|&ty| runtime_abi_to_clif(ty, ptr_ty))
        .collect();
    let ret = spec.ret.map(|ty| runtime_abi_to_clif(ty, ptr_ty));
    declare_runtime_import(module, runtime_funcs, symbol, &params, ret)
}

fn define_readonly_bytes<M: ModuleEmitter + ?Sized>(
    module: &mut M,
    symbol: &str,
    data: &[u8],
    align: u64,
) -> Result<DataId, CompilerError> {
    let id = module.declare_data(symbol, Linkage::Local, false, false)?;
    let mut desc = DataDescription::new();
    desc.set_align(align);
    desc.define(data.to_vec().into_boxed_slice());
    module.define_data(id, &desc)?;
    Ok(id)
}

struct EmittedSafepoint {
    func_id: FuncId,
    code_offset: u32,
    frame_span: u32,
    offsets_start: u32,
    offsets_len: u32,
}

struct SafepointTables {
    entries_data: Option<DataId>,
    /// The `FrameTable` stack traces read.
    frame_table: Option<DataId>,
    /// The side tables of the frame table that `StackWalker` reads.
    frame_classes: Option<DataId>,
    frame_descriptors: Option<DataId>,
    /// The deepest stack compiled code uses below a check that passed, which each task's stack
    /// holds between its limit and its guard page.
    below_check: usize,
    /// The program calls C, so every stack keeps room for it.
    calls_c: bool,
    /// The calls to C a stop signal looks for, in a program that also can register a hook.
    c_call_sites: Option<DataId>,
}

fn emit_safepoint_tables<M: Module>(
    module: &mut M,
    safepoints: &[EmittedSafepoint],
    offsets: &[u32],
) -> Result<SafepointTables, CompilerError> {
    if safepoints.is_empty() {
        return Ok(SafepointTables {
            entries_data: None,
            frame_table: None,
            frame_classes: None,
            frame_descriptors: None,
            below_check: 0,
            calls_c: false,
            c_call_sites: None,
        });
    }

    let offsets_data = if offsets.is_empty() {
        None
    } else {
        let mut raw = Vec::with_capacity(offsets.len() * 4);
        for &off in offsets {
            raw.extend_from_slice(&off.to_le_bytes());
        }
        Some(define_readonly_bytes(
            module,
            "jrt_safepoint_offsets",
            &raw,
            4,
        )?)
    };

    let mut calls = vec![0u8; safepoints.len() * SAFEPOINT_ENTRY_SIZE];
    let mut functions: Vec<(FuncId, usize, usize)> = Vec::new();
    for (index, sp) in safepoints.iter().enumerate() {
        match functions.last_mut() {
            Some((id, _, len)) if *id == sp.func_id => *len += 1,
            _ => functions.push((sp.func_id, index, 1)),
        }
        let base = index * SAFEPOINT_ENTRY_SIZE;
        for (field, value) in [
            (offset_of!(SafepointEntry, code_offset), sp.code_offset),
            (offset_of!(SafepointEntry, frame_span), sp.frame_span),
            (offset_of!(SafepointEntry, offsets_start), sp.offsets_start),
            (offset_of!(SafepointEntry, offsets_len), sp.offsets_len),
        ] {
            write_le_u32(&mut calls, base + field, value);
        }
    }
    let calls_id = define_readonly_bytes(
        module,
        "jrt_safepoint_calls",
        &calls,
        std::mem::align_of::<SafepointEntry>() as u64,
    )?;
    let functions_id = module
        .declare_data("jrt_safepoint_functions", Linkage::Local, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let mut raw = vec![0u8; functions.len() * size_of::<SafepointFunction>()];
    for (index, &(_, start, len)) in functions.iter().enumerate() {
        let base = index * size_of::<SafepointFunction>();
        write_le_u32(
            &mut raw,
            base + offset_of!(SafepointFunction, calls_start),
            u32::try_from(start).expect("call index fits in u32"),
        );
        write_le_u32(
            &mut raw,
            base + offset_of!(SafepointFunction, calls_len),
            u32::try_from(len).expect("function call count fits in u32"),
        );
    }
    let mut desc = DataDescription::new();
    desc.set_align(std::mem::align_of::<SafepointFunction>() as u64);
    desc.define(raw.into_boxed_slice());
    for (index, &(id, _, _)) in functions.iter().enumerate() {
        let function = module.declare_func_in_data(id, &mut desc);
        desc.write_function_addr(
            u32::try_from(
                index * size_of::<SafepointFunction>() + offset_of!(SafepointFunction, func_addr),
            )
            .expect("function directory fits in u32"),
            function,
        );
    }
    module
        .define_data(functions_id, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let entries_id = module
        .declare_data("jrt_safepoint_table", Linkage::Local, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let mut raw = vec![0u8; size_of::<SafepointTable>()];
    for (field, len) in [
        (offset_of!(SafepointTable, functions_len), functions.len()),
        (offset_of!(SafepointTable, calls_len), safepoints.len()),
        (offset_of!(SafepointTable, offsets_len), offsets.len()),
    ] {
        raw[field..field + size_of::<usize>()].copy_from_slice(&len.to_le_bytes());
    }
    let mut desc = DataDescription::new();
    desc.set_align(std::mem::align_of::<SafepointTable>() as u64);
    desc.define(raw.into_boxed_slice());
    for (field, id) in [
        (offset_of!(SafepointTable, functions), functions_id),
        (offset_of!(SafepointTable, calls), calls_id),
        (
            offset_of!(SafepointTable, offsets),
            offsets_data.expect("every call has roots"),
        ),
    ] {
        let data = module.declare_data_in_data(id, &mut desc);
        desc.write_data_addr(
            u32::try_from(field).expect("descriptor field fits in u32"),
            data,
            0,
        );
    }
    module
        .define_data(entries_id, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;

    Ok(SafepointTables {
        entries_data: Some(entries_id),
        frame_table: None,
        frame_classes: None,
        frame_descriptors: None,
        below_check: 0,
        calls_c: false,
        c_call_sites: None,
    })
}

/// Whether `main` keeps stack for C, which lowering has it do in a program that calls C.
fn keeps_c_stack(ctx: &Context, main: FuncOp) -> bool {
    let region = main.get_region(ctx);
    let blocks: Vec<Ptr<BasicBlock>> = region.deref(ctx).iter(ctx).collect();
    blocks.iter().any(|bb| {
        bb.deref(ctx).iter(ctx).any(|op| {
            Operation::get_op::<crate::jrt_dialect::JrtCallRuntimeOp>(op, ctx)
                .is_some_and(|call| call.symbol(ctx) == crate::lowering::ARM_C_STACK)
        })
    })
}

/// Whether the function calls compiled Java directly.
fn calls_java(ctx: &Context, jrt_func: FuncOp) -> bool {
    let region = jrt_func.get_region(ctx);
    let blocks: Vec<Ptr<BasicBlock>> = region.deref(ctx).iter(ctx).collect();
    blocks.iter().any(|bb| {
        bb.deref(ctx).iter(ctx).any(|op| {
            Operation::is_op::<crate::jrt_dialect::JrtCallOp>(op, ctx)
                || Operation::is_op::<crate::jrt_dialect::JrtVTableCallOp>(op, ctx)
                || Operation::is_op::<crate::jrt_dialect::JrtITableCallOp>(op, ctx)
        })
    })
}

fn collect_ptr_local_slots(ctx: &Context, src_blocks: &[Ptr<BasicBlock>]) -> BTreeSet<u16> {
    let mut slots = BTreeSet::new();
    for &bb in src_blocks {
        for op in bb.deref(ctx).iter(ctx) {
            if let Some(load) = Operation::get_op::<JrtLocalLoadOp>(op, ctx) {
                if is_jrt_ptr(ctx, load.get_result(ctx).get_type(ctx)) {
                    slots.insert(load.slot(ctx));
                }
            } else if let Some(store) = Operation::get_op::<JrtLocalStoreOp>(op, ctx) {
                let val_ty = op.deref(ctx).get_operand(0).get_type(ctx);
                if is_jrt_ptr(ctx, val_ty) {
                    slots.insert(store.slot(ctx));
                }
            }
        }
    }
    slots
}

/// Whether a function's prologue compares the stack pointer with the stack limit.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum StackCheck {
    None,
    Prologue,
}

impl From<bool> for StackCheck {
    fn from(check: bool) -> Self {
        if check { Self::Prologue } else { Self::None }
    }
}

/// A translated function waiting for its compile.
struct PendingFunction {
    jrt_func: FuncOp,
    symbol: String,
    func_id: FuncId,
    check: bool,
    /// Its calls to C, as [`ModuleCodegenState::c_sites`] has them.
    c_sites: Vec<(ChainId, Option<DataId>)>,
}

/// What the Java functions' code gives the tables that follow them.
#[derive(Default)]
struct EmittedFunctions {
    safepoints: Vec<EmittedSafepoint>,
    safepoint_offsets: Vec<u32>,
    frame_sites: Vec<frame_table::FunctionSites>,
    largest_checked_frame: u32,
}

/// Compiles the function in `clif_ctx` and returns its frame size below the frame pointer.
fn compile_function(
    isa: &dyn TargetIsa,
    symbol: &str,
    clif_ctx: &mut ClifContext,
) -> Result<u32, CompilerError> {
    jit_module::assert_symbols_unoffset(&clif_ctx.func);
    clif_ctx
        .compile(isa, &mut ControlPlane::default())
        .map_err(|e| match e.inner {
            CodegenError::Verifier(errors) => verifier_rejection(symbol, &errors),
            other => CompilerError::Codegen(format!("{other:?}")),
        })?;
    let compiled = clif_ctx
        .compiled_code()
        .expect("the function was just compiled");
    Ok(compiled
        .buffer
        .frame_layout()
        .expect("compiled code records its frame layout")
        .frame_to_fp_offset)
}

#[allow(
    clippy::too_many_arguments,
    reason = "One function, and the module state and reused buffers it is lowered with."
)]
fn lower_function_body<M: Module>(
    ctx: &Context,
    jrt_func: FuncOp,
    c_main_init: Option<(&ProgramLayout, &SafepointTables)>,
    stack_check: StackCheck,
    module: &mut M,
    state: &mut ModuleCodegenState,
    clif_ctx: &mut ClifContext,
    fn_builder_ctx: &mut FunctionBuilderContext,
) -> Result<(), CompilerError> {
    let func_ret_ty = clif_ctx
        .func
        .signature
        .returns
        .first()
        .map(|p| p.value_type);
    let ptr_ty = state.ptr_ty;
    let frontend_config = module.target_config();
    // A function compiled again numbers its calls to C as before.
    state.c_site_count = 0;
    frame_table::pin_srcloc_base(&mut clif_ctx.func);
    let mut builder = FunctionBuilder::new(&mut clif_ctx.func, fn_builder_ctx);

    let region = jrt_func.get_region(ctx);
    let src_blocks: Vec<Ptr<BasicBlock>> = region.deref(ctx).iter(ctx).collect();
    assert!(
        !src_blocks.is_empty(),
        "jrt FuncOp must have an entry block"
    );

    let ptr_local_slots = collect_ptr_local_slots(ctx, &src_blocks);

    let mut block_map: FxHashMap<Ptr<BasicBlock>, ClifBlock> = FxHashMap::default();
    let mut value_map: FxHashMap<Value, ClifValue> = FxHashMap::default();

    for (idx, &src_bb) in src_blocks.iter().enumerate() {
        let clif_bb = builder.create_block();
        if idx == 0 {
            builder.append_block_params_for_function_params(clif_bb);
        } else {
            for arg in src_bb.deref(ctx).arguments() {
                let ty = pliron_to_clif_type(ctx, arg.get_type(ctx), ptr_ty)?;
                builder.append_block_param(clif_bb, ty);
            }
        }
        let clif_params = builder.block_params(clif_bb).to_vec();
        let src_args: Vec<Value> = src_bb.deref(ctx).arguments().collect();
        assert_eq!(src_args.len(), clif_params.len());
        for (s, c) in src_args.into_iter().zip(clif_params) {
            if is_jrt_ptr(ctx, s.get_type(ctx)) {
                builder.declare_value_needs_stack_map(c);
            }
            value_map.insert(s, c);
        }
        block_map.insert(src_bb, clif_bb);
    }

    let mut cx = CodegenCx::new(
        ctx,
        builder,
        module,
        state,
        c_main_init.is_some(),
        jrt_func.get_symbol_name(ctx).to_string(),
        block_map,
        value_map,
    );

    let throwing = throwing_blocks(ctx, &src_blocks);
    for (bb_idx, &src_bb) in src_blocks.iter().enumerate() {
        let clif_bb = cx.block_map[&src_bb];
        cx.builder.switch_to_block(clif_bb);
        let first_inner = cx.builder.func.dfg.num_blocks();

        if bb_idx == 0 {
            if cx.state.no_switch_data.is_some() && crate::no_switch::cannot_switch(ctx, jrt_func) {
                cx.emit_no_switch_enter()?;
            }
            if let Some((layout, tables)) = c_main_init {
                cx.emit_c_main_prologue(layout, tables)?;
            } else if stack_check == StackCheck::Prologue {
                // The JVM reports an overflow at the method being entered, at its first
                // instruction, so the check's call takes the chain of the function's first op.
                // A dispatch check and a poll stand for no instruction, so they are passed over.
                let first_chain = src_blocks
                    .iter()
                    .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
                    .filter(|&op| {
                        !Operation::is_op::<JrtDispatchCheckOp>(op, ctx)
                            && !Operation::is_op::<JrtPollSignalOp>(op, ctx)
                    })
                    .find_map(|op| cx.state.frames.op_chains.get(&op).copied());
                cx.builder
                    .set_srcloc(frame_table::chain_srcloc(first_chain));
                cx.emit_stack_check()?;
            }

            if !ptr_local_slots.is_empty() {
                let zero_ptr = cx.builder.ins().iconst(ptr_ty, 0);
                for &slot in &ptr_local_slots {
                    let var =
                        get_or_declare_local(&mut cx.builder, &mut cx.locals, slot, ptr_ty, true);
                    cx.builder.def_var(var, zero_ptr);
                }
            }
        }

        let ops: Vec<Ptr<Operation>> = src_bb.deref(ctx).iter(ctx).collect();
        for (op_idx, &src_op) in ops.iter().enumerate() {
            // The check that covers this op comes after the rest of its `java` op's lowering.
            let check_idx = (op_idx + 1..ops.len())
                .find(|&i| !cx.state.continuations.contains(&ops[i]))
                .filter(|&i| Operation::get_op::<JrtCheckExceptionOp>(ops[i], ctx).is_some());
            let handler = check_idx.map(|i| cx.block_map[&ops[i].deref(ctx).get_successor(1)]);
            cx.begin_op(handler, check_idx == Some(op_idx + 1));
            let chain = cx.state.frames.op_chains.get(&src_op).copied();
            cx.builder.set_srcloc(frame_table::chain_srcloc(chain));
            cx.chain = chain;
            cx.null_chain = cx.state.frames.null_chains.get(&src_op).copied();

            let op_obj = Operation::get_op_dyn(src_op, ctx);
            let Some(emitter) = op_cast::<dyn EmitCranelift>(&*op_obj) else {
                let opid = Operation::get_opid(src_op, ctx).to_string();
                return Err(CompilerError::Codegen(format!(
                    "unsupported jrt dialect op: {opid}"
                )));
            };
            emitter.emit(&mut cx)?;
            cx.finish_op();
        }

        // Out of line, so that the way past a throw falls through. The blocks the ops made go
        // with theirs. The entry stays first.
        if bb_idx > 0 && throwing.contains(&src_bb) {
            cx.builder.set_cold_block(clif_bb);
            for inner in first_inner..cx.builder.func.dfg.num_blocks() {
                cx.builder.set_cold_block(ClifBlock::new(inner));
            }
        }
    }

    // Populate the shared abnormal unwind exit block.
    cx.builder.switch_to_block(cx.unwind_exit_bb);
    if cx.unwind_exit_used {
        cx.emit_no_switch_exit();
        if let Some(rty) = func_ret_ty {
            let zero = emit_zero_value(&mut cx.builder, rty);
            cx.builder.ins().return_(&[zero]);
        } else {
            cx.builder.ins().return_(&[]);
        }
    } else {
        cx.builder
            .ins()
            .trap(cranelift_codegen::ir::TrapCode::unwrap_user(1));
    }

    let unwind_exit = cx.unwind_exit_bb;
    let c_calls = std::mem::take(&mut cx.c_calls);
    cx.builder.seal_all_blocks();
    cx.builder.finalize(frontend_config);
    if c_main_init.is_none() {
        let name_of = |id| {
            let decl = module.declarations().get_function_decl(id);
            let name = decl.name.clone().expect("called functions are named");
            // A hook entry is checked as the entry it stands in for.
            brolga_rt::hook_entries()
                .iter()
                .find(|entry| entry.spec.name == name)
                .map_or(name, |entry| entry.base.to_owned())
        };
        let is_java = |symbol: &str| state.internal_funcs.contains_key(symbol);
        pending_check::verify(
            jrt_func.get_symbol_name(ctx).as_ref(),
            &clif_ctx.func,
            &pending_check::Callees {
                name_of: &name_of,
                is_java: &is_java,
                c_calls: &c_calls,
            },
            state.pending_exc_data,
            unwind_exit,
        );
    }
    Ok(())
}

/// The blocks that can only end in a throw: those that leave by unwinding, and those whose
/// successors all can only end in a throw.
///
/// It is the least such set, so a cycle stays warm, and so does whatever leads into one: a loop
/// that ends only by throwing is not cold. A throw that a handler catches is cold only when the
/// handler can only throw too. Each block joins once and each edge is counted once.
fn throwing_blocks(ctx: &Context, blocks: &[Ptr<BasicBlock>]) -> FxHashSet<Ptr<BasicBlock>> {
    let mut preds: FxHashMap<Ptr<BasicBlock>, Vec<Ptr<BasicBlock>>> = FxHashMap::default();
    // The successor edges of each block that lead to a block not yet in the set.
    let mut open: FxHashMap<Ptr<BasicBlock>, usize> = FxHashMap::default();
    let mut work = Vec::new();
    for &bb in blocks {
        let unwinds = bb
            .deref(ctx)
            .get_tail()
            .is_some_and(|op| Operation::is_op::<JrtUnwindReturnOp>(op, ctx));
        if unwinds {
            work.push(bb);
        }
        let succs = bb.deref(ctx).succs(ctx);
        open.insert(bb, succs.len());
        for succ in succs {
            preds.entry(succ).or_default().push(bb);
        }
    }
    let mut throwing = FxHashSet::default();
    while let Some(bb) = work.pop() {
        throwing.insert(bb);
        for &pred in preds.get(&bb).into_iter().flatten() {
            let left = open
                .get_mut(&pred)
                .expect("a predecessor is a block of the function");
            *left -= 1;
            if *left == 0 {
                work.push(pred);
            }
        }
    }
    throwing
}

fn emit_zero_value(builder: &mut FunctionBuilder, ty: ClifType) -> ClifValue {
    match ty {
        types::F32 => builder.ins().f32const(0.0),
        types::F64 => builder.ins().f64const(0.0),
        other => builder.ins().iconst(other, 0),
    }
}

fn record_ssa_value(
    ctx: &Context,
    builder: &mut FunctionBuilder,
    value_map: &mut FxHashMap<Value, ClifValue>,
    pliron_val: Value,
    clif_val: ClifValue,
) {
    value_map.insert(pliron_val, clif_val);
    if is_jrt_ptr(ctx, pliron_val.get_type(ctx)) {
        builder.declare_value_needs_stack_map(clif_val);
    }
}

/// The source locations of one null check: the op's own, and that of the call reporting a null,
/// which also carries the exception's message.
#[derive(Clone, Copy)]
pub(crate) struct NullLocations {
    op: SourceLoc,
    report: SourceLoc,
}

impl NullLocations {
    fn new(op: Option<ChainId>, report: Option<ChainId>) -> Self {
        Self {
            op: frame_table::chain_srcloc(op),
            report: frame_table::chain_srcloc(report.or(op)),
        }
    }
}

fn emit_inline_null_check<M: ModuleEmitter + ?Sized>(
    builder: &mut FunctionBuilder,
    module: &mut M,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    obj: ClifValue,
    locations: NullLocations,
    throw_bb: ClifBlock,
) -> Result<(), CompilerError> {
    let is_null = builder.ins().icmp_imm_s(IntCC::Equal, obj, 0);
    let fail_bb = builder.create_block();
    let ok_bb = builder.create_block();
    builder.set_cold_block(fail_bb);
    builder.ins().brif(is_null, fail_bb, &[], ok_bb, &[]);

    builder.switch_to_block(fail_bb);
    builder.set_srcloc(locations.report);
    call_runtime_void(builder, module, runtime_funcs, "jrt_throw_npe", &[])?;
    builder.ins().jump(throw_bb, &[]);
    builder.set_srcloc(locations.op);

    builder.switch_to_block(ok_bb);
    Ok(())
}

/// The exception an inline index check throws.
#[derive(Clone, Copy)]
pub(crate) enum IndexError {
    Array,
    String,
}

#[allow(
    clippy::too_many_arguments,
    reason = "The operands of one check, and what emitting its failure call needs."
)]
fn emit_inline_bounds_check<M: ModuleEmitter + ?Sized>(
    builder: &mut FunctionBuilder,
    module: &mut M,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    arr: ClifValue,
    idx: ClifValue,
    skip_null: bool,
    error: IndexError,
    locations: NullLocations,
    throw_bb: ClifBlock,
) -> Result<(), CompilerError> {
    if !skip_null {
        emit_inline_null_check(builder, module, runtime_funcs, arr, locations, throw_bb)?;
    }
    let len = builder.ins().load(
        types::I32,
        MemFlagsData::trusted(),
        arr,
        ARRAY_LENGTH_OFFSET,
    );
    let oob = builder
        .ins()
        .icmp(IntCC::UnsignedGreaterThanOrEqual, idx, len);
    let fail_bb = builder.create_block();
    let ok_bb = builder.create_block();
    builder.set_cold_block(fail_bb);
    builder.ins().brif(oob, fail_bb, &[], ok_bb, &[]);

    builder.switch_to_block(fail_bb);
    call_runtime_void(
        builder,
        module,
        runtime_funcs,
        match error {
            IndexError::Array => "jrt_throw_aioobe",
            IndexError::String => "jrt_throw_sioobe",
        },
        &[idx, len],
    )?;
    builder.ins().jump(throw_bb, &[]);

    builder.switch_to_block(ok_bb);
    Ok(())
}

/// Integer `/` or `%` with Java's semantics and no call on the path that returns.
///
/// A zero divisor branches to a cold block that sets `ArithmeticException: / by zero` and jumps
/// to `throw_bb`. Cranelift's `sdiv` traps on `MIN / -1`, so a divisor that may be -1 divides by
/// 1 instead and the quotient is the wrapping negation, which is `MIN` for `MIN`. Its `srem`
/// returns 0 for `MIN % -1` and traps only on zero. A non-zero constant divisor needs no zero
/// check, and one other than -1 needs no overflow case.
fn emit_int_div<M: ModuleEmitter + ?Sized>(
    builder: &mut FunctionBuilder,
    module: &mut M,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    kind: JavaBinOpKind,
    lhs: ClifValue,
    rhs: ClifValue,
    throw_bb: ClifBlock,
) -> Result<ClifValue, CompilerError> {
    let ty = builder.func.dfg.value_type(lhs);
    let divisor = const_int(builder, rhs);
    if divisor.is_none_or(|d| d == 0) {
        let is_zero = builder.ins().icmp_imm_s(IntCC::Equal, rhs, 0);
        let fail_bb = builder.create_block();
        let ok_bb = builder.create_block();
        builder.set_cold_block(fail_bb);
        builder.ins().brif(is_zero, fail_bb, &[], ok_bb, &[]);

        builder.switch_to_block(fail_bb);
        call_runtime_void(builder, module, runtime_funcs, "jrt_throw_div_by_zero", &[])?;
        builder.ins().jump(throw_bb, &[]);

        builder.switch_to_block(ok_bb);
    }
    Ok(match (kind, divisor) {
        (JavaBinOpKind::Rem, _) => builder.ins().srem(lhs, rhs),
        (JavaBinOpKind::Div, Some(-1)) => builder.ins().ineg(lhs),
        (JavaBinOpKind::Div, Some(d)) if d != 0 => builder.ins().sdiv(lhs, rhs),
        (JavaBinOpKind::Div, _) => {
            let is_minus_one = builder.ins().icmp_imm_s(IntCC::Equal, rhs, -1);
            let one = builder.ins().iconst(ty, 1);
            let safe = builder.ins().select(is_minus_one, one, rhs);
            let quotient = builder.ins().sdiv(lhs, safe);
            let negated = builder.ins().ineg(lhs);
            builder.ins().select(is_minus_one, negated, quotient)
        }
        _ => unreachable!("emit_int_div called for {kind:?}"),
    })
}

/// The signed value of `v` when an `iconst` defines it. An `i32` immediate may be stored
/// zero-extended, so it is read back through its own width.
fn const_int(builder: &FunctionBuilder, v: ClifValue) -> Option<i64> {
    let inst = builder.func.dfg.value_def(v).inst()?;
    match builder.func.dfg.insts[inst] {
        InstructionData::UnaryImm {
            opcode: Opcode::Iconst,
            imm,
        } => Some(match builder.func.dfg.value_type(v) {
            types::I32 => i64::from(imm.bits() as i32),
            types::I64 => imm.bits(),
            ty => unreachable!("integer division on {ty}"),
        }),
        _ => None,
    }
}

/// The class id of the non-null `obj`, which type tests compare with class intervals.
fn emit_class_id(builder: &mut FunctionBuilder, obj: ClifValue, ptr_ty: ClifType) -> ClifValue {
    let meta = builder.ins().load(
        ptr_ty,
        MemFlagsData::trusted(),
        obj,
        OBJECT_CLASS_META_OFFSET,
    );
    builder.ins().load(
        types::I32,
        MemFlagsData::trusted(),
        meta,
        CLASS_META_EULER_IN_OFFSET,
    )
}

/// Loads `obj->class_meta->euler_in` and returns a 1-bit flag for `target_in <= euler_in <= target_out`.
fn emit_euler_interval_check(
    builder: &mut FunctionBuilder,
    obj: ClifValue,
    target_in: u32,
    target_out: u32,
    ptr_ty: ClifType,
) -> ClifValue {
    let id = emit_class_id(builder, obj, ptr_ty);
    emit_id_in_interval(builder, id, target_in, target_out)
}

/// Whether the class id `id` lies in `target_in..=target_out`.
fn emit_id_in_interval(
    builder: &mut FunctionBuilder,
    id: ClifValue,
    target_in: u32,
    target_out: u32,
) -> ClifValue {
    if target_in == target_out {
        let expected = builder.ins().iconst(types::I32, i64::from(target_in));
        builder.ins().icmp(IntCC::Equal, id, expected)
    } else {
        let base = builder.ins().iconst(types::I32, i64::from(target_in));
        let span = builder
            .ins()
            .iconst(types::I32, i64::from(target_out - target_in));
        let diff = builder.ins().isub(id, base);
        builder
            .ins()
            .icmp(IntCC::UnsignedLessThanOrEqual, diff, span)
    }
}

/// Zeroes bytes `[OBJECT_HEADER_SIZE, aligned_payload)` of a freshly popped slab slot without
/// calling into the runtime.
fn emit_zero_payload_tail(
    builder: &mut FunctionBuilder,
    obj: ClifValue,
    aligned_payload: usize,
    ptr_ty: ClifType,
) {
    assert!(
        aligned_payload >= OBJECT_HEADER_SIZE && aligned_payload.is_multiple_of(GC_ALIGN),
        "aligned object payload size {aligned_payload} must be at least {OBJECT_HEADER_SIZE} and {GC_ALIGN}-byte aligned"
    );
    if aligned_payload == OBJECT_HEADER_SIZE {
        return;
    }
    let zero = builder.ins().iconst(types::I64, 0);
    const UNROLL_LIMIT_BYTES: usize = 128;
    if aligned_payload <= UNROLL_LIMIT_BYTES {
        let mut off = OBJECT_HEADER_SIZE;
        while off < aligned_payload {
            builder
                .ins()
                .store(MemFlagsData::trusted(), zero, obj, offset_i32(off));
            off += GC_ALIGN;
        }
    } else {
        let loop_bb = builder.create_block();
        let done_bb = builder.create_block();
        builder.append_block_param(loop_bb, ptr_ty);

        let start = builder.ins().iadd_imm_s(obj, OBJECT_HEADER_SIZE as i64);
        let end = builder.ins().iadd_imm_s(obj, aligned_payload as i64);
        builder.ins().jump(loop_bb, &[BlockArg::Value(start)]);

        builder.switch_to_block(loop_bb);
        let cur = builder.block_params(loop_bb)[0];
        builder.ins().store(MemFlagsData::trusted(), zero, cur, 0);
        let next = builder.ins().iadd_imm_s(cur, GC_ALIGN as i64);
        let more = builder.ins().icmp(IntCC::UnsignedLessThan, next, end);
        builder
            .ins()
            .brif(more, loop_bb, &[BlockArg::Value(next)], done_bb, &[]);

        builder.switch_to_block(done_bb);
    }
}

/// Clears the whole aligned array payload before the caller installs the array header.
/// Each iteration clears a vector at each end. The header alone holds one vector, so
/// both stores fit even for an empty array. When the gap shrinks below a vector the
/// stores can overlap previously cleared bytes, always inside the original payload.
fn emit_zero_array(
    builder: &mut FunctionBuilder,
    arr: ClifValue,
    aligned_payload: ClifValue,
    ptr_ty: ClifType,
) {
    let width = i64::from(types::I64X2.bytes());
    assert!(ARRAY_DATA_OFFSET >= width);
    let loop_bb = builder.create_block();
    let done_bb = builder.create_block();
    builder.append_block_param(loop_bb, ptr_ty);
    builder.append_block_param(loop_bb, ptr_ty);

    let zero = builder.ins().iconst(types::I64, 0);
    let zeros = builder.ins().splat(types::I64X2, zero);
    let end = builder.ins().iadd(arr, aligned_payload);
    builder
        .ins()
        .jump(loop_bb, &[BlockArg::Value(arr), BlockArg::Value(end)]);

    builder.switch_to_block(loop_bb);
    let left = builder.block_params(loop_bb)[0];
    let right = builder.block_params(loop_bb)[1];
    let prev = builder.ins().iadd_imm_s(right, -width);
    // Slots have GC_ALIGN alignment, which can be less than a vector.
    let flags = MemFlagsData::new().with_notrap();
    builder.ins().store(flags, zeros, left, 0);
    builder.ins().store(flags, zeros, prev, 0);
    let next = builder.ins().iadd_imm_s(left, width);
    let more = builder.ins().icmp(IntCC::UnsignedLessThan, next, prev);
    builder.ins().brif(
        more,
        loop_bb,
        &[BlockArg::Value(next), BlockArg::Value(prev)],
        done_bb,
        &[],
    );

    builder.switch_to_block(done_bb);
}

#[derive(Clone, Copy)]
struct StringLiteralSlot {
    /// UTF-16LE code units of the literal.
    bytes_id: DataId,
    unit_len: usize,
    slot_id: DataId,
}

#[derive(Default)]
struct StringLiteralTable {
    by_units: FxHashMap<Vec<u16>, StringLiteralSlot>,
    ordered: Vec<StringLiteralSlot>,
}

fn get_or_define_string_data<M: ModuleEmitter + ?Sized>(
    module: &mut M,
    cache: &mut StringLiteralTable,
    units: Vec<u16>,
) -> Result<StringLiteralSlot, CompilerError> {
    if let Some(&entry) = cache.by_units.get(&units) {
        return Ok(entry);
    }
    let idx = cache.ordered.len();
    let bytes_sym = format!("jstr_{idx}");
    let bytes: Vec<u8> = units.iter().flat_map(|u| u.to_le_bytes()).collect();
    let bytes_id = define_readonly_bytes(module, &bytes_sym, &bytes, 2)?;

    let slot_sym = format!("jstr_slot_{idx}");
    let slot_id = module.declare_data(&slot_sym, Linkage::Local, true, false)?;
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define_zeroinit(8);
    module.define_data(slot_id, &desc)?;

    let slot = StringLiteralSlot {
        bytes_id,
        unit_len: units.len(),
        slot_id,
    };
    cache.by_units.insert(units, slot);
    cache.ordered.push(slot);
    Ok(slot)
}

fn compute_array_elem_addr(
    builder: &mut FunctionBuilder,
    arr: ClifValue,
    idx: ClifValue,
    kind: ElemKind,
    ptr_ty: ClifType,
) -> ClifValue {
    let idx_ext = builder.ins().uextend(ptr_ty, idx);
    let scaled = match kind.byte_size() {
        1 => idx_ext,
        2 => builder.ins().ishl_imm_u(idx_ext, 1),
        4 => builder.ins().ishl_imm_u(idx_ext, 2),
        8 => builder.ins().ishl_imm_u(idx_ext, 3),
        other => unreachable!("unexpected element byte size {other}"),
    };
    let with_hdr = builder.ins().iadd_imm_s(scaled, ARRAY_DATA_OFFSET);
    builder.ins().iadd(arr, with_hdr)
}

fn emit_typed_load(
    builder: &mut FunctionBuilder,
    base: ClifValue,
    offset: i32,
    kind: ElemKind,
    ptr_ty: ClifType,
) -> ClifValue {
    let flags = MemFlagsData::trusted();
    match kind {
        ElemKind::Boolean => builder.ins().uload8(types::I32, flags, base, offset),
        ElemKind::Byte | ElemKind::ByteOrBoolean => {
            builder.ins().sload8(types::I32, flags, base, offset)
        }
        ElemKind::Char => builder.ins().uload16(types::I32, flags, base, offset),
        ElemKind::Short => builder.ins().sload16(types::I32, flags, base, offset),
        ElemKind::Int => builder.ins().load(types::I32, flags, base, offset),
        ElemKind::Long => builder.ins().load(types::I64, flags, base, offset),
        ElemKind::Float => builder.ins().load(types::F32, flags, base, offset),
        ElemKind::Double => builder.ins().load(types::F64, flags, base, offset),
        ElemKind::Ref => builder.ins().load(ptr_ty, flags, base, offset),
    }
}

fn emit_typed_store(
    builder: &mut FunctionBuilder,
    base: ClifValue,
    offset: i32,
    kind: ElemKind,
    val: ClifValue,
) {
    let flags = MemFlagsData::trusted();
    match kind {
        ElemKind::Boolean => {
            let masked = builder.ins().band_imm_u(val, 1);
            builder.ins().istore8(flags, masked, base, offset);
        }
        ElemKind::Byte | ElemKind::ByteOrBoolean => {
            builder.ins().istore8(flags, val, base, offset);
        }
        ElemKind::Char | ElemKind::Short => {
            builder.ins().istore16(flags, val, base, offset);
        }
        ElemKind::Int | ElemKind::Long | ElemKind::Float | ElemKind::Double | ElemKind::Ref => {
            builder.ins().store(flags, val, base, offset);
        }
    }
}

fn is_jrt_ptr(ctx: &Context, ty: TypeHandle) -> bool {
    ty.deref(ctx).is::<JrtPtrType>()
}

fn emit_binop<M: ModuleEmitter + ?Sized>(
    builder: &mut FunctionBuilder,
    module: &mut M,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    kind: JavaBinOpKind,
    lhs: ClifValue,
    rhs: ClifValue,
) -> Result<ClifValue, CompilerError> {
    let ty = builder.func.dfg.value_type(lhs);
    let is_float = ty.is_float();

    let result = match kind {
        JavaBinOpKind::Add => {
            if is_float {
                builder.ins().fadd(lhs, rhs)
            } else {
                builder.ins().iadd(lhs, rhs)
            }
        }
        JavaBinOpKind::Sub => {
            if is_float {
                builder.ins().fsub(lhs, rhs)
            } else {
                builder.ins().isub(lhs, rhs)
            }
        }
        JavaBinOpKind::Mul => {
            if is_float {
                builder.ins().fmul(lhs, rhs)
            } else {
                builder.ins().imul(lhs, rhs)
            }
        }
        JavaBinOpKind::Div => match ty {
            types::F32 | types::F64 => builder.ins().fdiv(lhs, rhs),
            _ => unreachable!("integer division is emitted by emit_int_div, not as {ty}"),
        },
        JavaBinOpKind::Rem => match ty {
            types::F32 => call_runtime_helper(
                builder,
                module,
                runtime_funcs,
                "jrt_frem",
                &[lhs, rhs],
                types::F32,
            )?,
            types::F64 => call_runtime_helper(
                builder,
                module,
                runtime_funcs,
                "jrt_drem",
                &[lhs, rhs],
                types::F64,
            )?,
            _ => unreachable!("integer remainder is emitted by emit_int_div, not as {ty}"),
        },
        JavaBinOpKind::And => builder.ins().band(lhs, rhs),
        JavaBinOpKind::Or => builder.ins().bor(lhs, rhs),
        JavaBinOpKind::Xor => builder.ins().bxor(lhs, rhs),
        JavaBinOpKind::Shl => builder.ins().ishl(lhs, rhs),
        JavaBinOpKind::Shr => builder.ins().sshr(lhs, rhs),
        JavaBinOpKind::Ushr => builder.ins().ushr(lhs, rhs),
        JavaBinOpKind::Lcmp => {
            let gt = builder.ins().icmp(IntCC::SignedGreaterThan, lhs, rhs);
            let lt = builder.ins().icmp(IntCC::SignedLessThan, lhs, rhs);
            let gt32 = builder.ins().uextend(types::I32, gt);
            let lt32 = builder.ins().uextend(types::I32, lt);
            builder.ins().isub(gt32, lt32)
        }
        JavaBinOpKind::Fcmpl | JavaBinOpKind::Dcmpl => {
            let gt = builder.ins().fcmp(FloatCC::GreaterThan, lhs, rhs);
            let eq = builder.ins().fcmp(FloatCC::Equal, lhs, rhs);
            let pos1 = builder.ins().iconst(types::I32, 1);
            let zero = builder.ins().iconst(types::I32, 0);
            let neg1 = builder.ins().iconst(types::I32, -1);
            let eq_or_neg = builder.ins().select(eq, zero, neg1);
            builder.ins().select(gt, pos1, eq_or_neg)
        }
        JavaBinOpKind::Min => builder.ins().fmin(lhs, rhs),
        JavaBinOpKind::Max => builder.ins().fmax(lhs, rhs),
        JavaBinOpKind::MulHigh => builder.ins().smulhi(lhs, rhs),
        JavaBinOpKind::UnsignedMulHigh => builder.ins().umulhi(lhs, rhs),
        JavaBinOpKind::Fcmpg | JavaBinOpKind::Dcmpg => {
            let lt = builder.ins().fcmp(FloatCC::LessThan, lhs, rhs);
            let eq = builder.ins().fcmp(FloatCC::Equal, lhs, rhs);
            let pos1 = builder.ins().iconst(types::I32, 1);
            let zero = builder.ins().iconst(types::I32, 0);
            let neg1 = builder.ins().iconst(types::I32, -1);
            let eq_or_pos = builder.ins().select(eq, zero, pos1);
            builder.ins().select(lt, neg1, eq_or_pos)
        }
    };

    Ok(result)
}

fn emit_unary(builder: &mut FunctionBuilder, kind: JavaUnaryOpKind, input: ClifValue) -> ClifValue {
    let ty = builder.func.dfg.value_type(input);
    match kind {
        JavaUnaryOpKind::Neg => {
            if ty.is_float() {
                builder.ins().fneg(input)
            } else {
                builder.ins().ineg(input)
            }
        }
        JavaUnaryOpKind::Sqrt => builder.ins().sqrt(input),
        JavaUnaryOpKind::Abs => builder.ins().fabs(input),
        JavaUnaryOpKind::Floor => builder.ins().floor(input),
        JavaUnaryOpKind::Ceil => builder.ins().ceil(input),
        JavaUnaryOpKind::Rint => builder.ins().nearest(input),
        JavaUnaryOpKind::F2Bits => builder
            .ins()
            .bitcast(types::I32, MemFlagsData::new(), input),
        JavaUnaryOpKind::Bits2f => builder
            .ins()
            .bitcast(types::F32, MemFlagsData::new(), input),
        JavaUnaryOpKind::D2Bits => builder
            .ins()
            .bitcast(types::I64, MemFlagsData::new(), input),
        JavaUnaryOpKind::Bits2d => builder
            .ins()
            .bitcast(types::F64, MemFlagsData::new(), input),
        JavaUnaryOpKind::I2l => builder.ins().sextend(types::I64, input),
        JavaUnaryOpKind::I2f => builder.ins().fcvt_from_sint(types::F32, input),
        JavaUnaryOpKind::I2d => builder.ins().fcvt_from_sint(types::F64, input),
        JavaUnaryOpKind::L2i => builder.ins().ireduce(types::I32, input),
        JavaUnaryOpKind::L2f => builder.ins().fcvt_from_sint(types::F32, input),
        JavaUnaryOpKind::L2d => builder.ins().fcvt_from_sint(types::F64, input),
        JavaUnaryOpKind::F2d => builder.ins().fpromote(types::F64, input),
        JavaUnaryOpKind::D2f => builder.ins().fdemote(types::F32, input),
        // Saturating, with NaN as 0, which is what the JVM specifies.
        JavaUnaryOpKind::F2i | JavaUnaryOpKind::D2i => {
            builder.ins().fcvt_to_sint_sat(types::I32, input)
        }
        JavaUnaryOpKind::F2l | JavaUnaryOpKind::D2l => {
            builder.ins().fcvt_to_sint_sat(types::I64, input)
        }
        JavaUnaryOpKind::I2b => {
            let b = builder.ins().ireduce(types::I8, input);
            builder.ins().sextend(types::I32, b)
        }
        JavaUnaryOpKind::I2c => builder.ins().band_imm_u(input, 0xffff),
        JavaUnaryOpKind::I2s => {
            let s = builder.ins().ireduce(types::I16, input);
            builder.ins().sextend(types::I32, s)
        }
    }
}

fn call_runtime_helper<M: ModuleEmitter + ?Sized>(
    builder: &mut FunctionBuilder,
    module: &mut M,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    symbol: &str,
    args: &[ClifValue],
    ret_ty: ClifType,
) -> Result<ClifValue, CompilerError> {
    let arg_tys: Vec<ClifType> = args
        .iter()
        .map(|&v| builder.func.dfg.value_type(v))
        .collect();
    let func_id = declare_runtime_import(module, runtime_funcs, symbol, &arg_tys, Some(ret_ty))?;
    let func_ref = module.declare_func_in_func(func_id, builder.func);
    let inst = builder.ins().call(func_ref, args);
    Ok(builder.inst_results(inst)[0])
}

fn call_runtime_void<M: ModuleEmitter + ?Sized>(
    builder: &mut FunctionBuilder,
    module: &mut M,
    runtime_funcs: &mut FxHashMap<String, FuncId>,
    symbol: &str,
    args: &[ClifValue],
) -> Result<(), CompilerError> {
    let arg_tys: Vec<ClifType> = args
        .iter()
        .map(|&v| builder.func.dfg.value_type(v))
        .collect();
    let func_id = declare_runtime_import(module, runtime_funcs, symbol, &arg_tys, None)?;
    let func_ref = module.declare_func_in_func(func_id, builder.func);
    builder.ins().call(func_ref, args);
    Ok(())
}

fn cmp_pred_to_intcc(pred: JavaCmpPred) -> IntCC {
    match pred {
        JavaCmpPred::Eq => IntCC::Equal,
        JavaCmpPred::Ne => IntCC::NotEqual,
        JavaCmpPred::Lt => IntCC::SignedLessThan,
        JavaCmpPred::Ge => IntCC::SignedGreaterThanOrEqual,
        JavaCmpPred::Gt => IntCC::SignedGreaterThan,
        JavaCmpPred::Le => IntCC::SignedLessThanOrEqual,
    }
}

fn get_or_declare_local(
    builder: &mut FunctionBuilder,
    locals: &mut FxHashMap<(u16, ClifType, bool), Variable>,
    slot: u16,
    ty: ClifType,
    is_ptr: bool,
) -> Variable {
    *locals.entry((slot, ty, is_ptr)).or_insert_with(|| {
        let var = builder.declare_var(ty);
        if is_ptr {
            builder.declare_var_needs_stack_map(var);
        }
        var
    })
}

fn build_func_signature<M: Module>(
    ctx: &Context,
    module: &M,
    func: FuncOp,
    ptr_ty: ClifType,
) -> Result<Signature, CompilerError> {
    let mut sig = module.make_signature();
    let fn_ty_handle = func.get_type(ctx);
    let fn_ty_ref = fn_ty_handle.deref(ctx);
    let fn_ty = fn_ty_ref
        .downcast_ref::<FunctionType>()
        .expect("FuncOp type must be FunctionType");

    for arg_ty in fn_ty.arg_types() {
        sig.params
            .push(AbiParam::new(pliron_to_clif_type(ctx, arg_ty, ptr_ty)?));
    }
    for res_ty in fn_ty.res_types() {
        sig.returns
            .push(AbiParam::new(pliron_to_clif_type(ctx, res_ty, ptr_ty)?));
    }
    Ok(sig)
}

fn pliron_to_clif_type(
    ctx: &Context,
    ty: TypeHandle,
    ptr_ty: ClifType,
) -> Result<ClifType, CompilerError> {
    let ty_ref = ty.deref(ctx);
    if let Some(int_ty) = ty_ref.downcast_ref::<IntegerType>() {
        match int_ty.width() {
            32 => Ok(types::I32),
            64 => Ok(types::I64),
            w => Err(CompilerError::Codegen(format!(
                "unsupported integer bitwidth in jrt: {w}"
            ))),
        }
    } else if ty_ref.is::<FP32Type>() {
        Ok(types::F32)
    } else if ty_ref.is::<FP64Type>() {
        Ok(types::F64)
    } else if ty_ref.is::<JrtPtrType>() {
        Ok(ptr_ty)
    } else {
        Err(CompilerError::Codegen(format!(
            "unsupported jrt type: {}",
            ty.disp(ctx)
        )))
    }
}

/// Imports each [`brolga_rt::HookEntry`] under its base name, so that every later call of the
/// base reaches it. A program that can register a hook does this before its first runtime call.
fn import_hook_entries<M: ModuleEmitter + ?Sized>(
    module: &mut M,
    cache: &mut FxHashMap<String, FuncId>,
) -> Result<(), CompilerError> {
    let ptr_ty = module.pointer_type();
    for entry in brolga_rt::hook_entries() {
        let mut sig = module.make_signature();
        for &ty in entry.spec.params {
            sig.params
                .push(AbiParam::new(runtime_abi_to_clif(ty, ptr_ty)));
        }
        if let Some(ty) = entry.spec.ret {
            sig.returns
                .push(AbiParam::new(runtime_abi_to_clif(ty, ptr_ty)));
        }
        let id = module.declare_function(entry.spec.name, Linkage::Import, &sig)?;
        assert!(
            cache.insert(entry.base.to_owned(), id).is_none(),
            "no runtime call is declared before the program's own functions"
        );
    }
    Ok(())
}

fn declare_runtime_import<M: ModuleEmitter + ?Sized>(
    module: &mut M,
    cache: &mut FxHashMap<String, FuncId>,
    symbol: &str,
    arg_tys: &[ClifType],
    ret_ty: Option<ClifType>,
) -> Result<FuncId, CompilerError> {
    let ptr_ty = module.pointer_type();
    let spec = brolga_rt::lookup_runtime_fn(symbol).ok_or_else(|| {
        CompilerError::Codegen(format!(
            "runtime call targets unknown brolga-rt symbol: {symbol}"
        ))
    })?;
    let expected_params: Vec<ClifType> = spec
        .params
        .iter()
        .map(|&ty| runtime_abi_to_clif(ty, ptr_ty))
        .collect();
    let expected_ret = spec.ret.map(|ty| runtime_abi_to_clif(ty, ptr_ty));
    if arg_tys != expected_params.as_slice() || ret_ty != expected_ret {
        return Err(CompilerError::Codegen(format!(
            "runtime ABI mismatch for {symbol}: caller passed ({arg_tys:?}) -> {ret_ty:?}, \
             brolga-rt defines ({expected_params:?}) -> {expected_ret:?}"
        )));
    }
    if let Some(&id) = cache.get(symbol) {
        return Ok(id);
    }
    let mut sig = module.make_signature();
    for &ty in arg_tys {
        sig.params.push(AbiParam::new(ty));
    }
    if let Some(ty) = ret_ty {
        sig.returns.push(AbiParam::new(ty));
    }
    let id = module.declare_function(symbol, Linkage::Import, &sig)?;
    cache.insert(symbol.to_owned(), id);
    Ok(id)
}

/// Defines the [`CSite`] `data` of the call to C of `func_id` that returns to `return_offset`,
/// or of one that the compiled code does not have, which then matches no address.
fn define_c_site<M: Module>(
    module: &mut M,
    data: DataId,
    func_id: FuncId,
    compiled: &CompiledCode,
    return_offset: Option<u32>,
) -> Result<(), CompilerError> {
    let frame_span = compiled
        .buffer
        .frame_layout()
        .expect("compiled code knows its frame")
        .frame_to_fp_offset;
    let map = return_offset.and_then(|at| {
        compiled
            .buffer
            .user_stack_maps()
            .iter()
            .find(|&&(offset, _, _)| offset == at)
    });
    let has_map = map.is_some_and(|(_, span, map)| {
        assert_eq!(*span, frame_span, "a function has one frame");
        map.entries().next().is_some()
    });
    let mut raw = vec![0u8; size_of::<CSite>()];
    for (offset, value) in [
        (
            offset_of!(CSite, return_offset),
            return_offset.unwrap_or(u32::MAX),
        ),
        (offset_of!(CSite, frame_span), frame_span),
        (offset_of!(CSite, has_map), u32::from(has_map)),
    ] {
        raw[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
    }
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(raw.into_boxed_slice());
    let function = module.declare_func_in_data(func_id, &mut desc);
    desc.write_function_addr(offset_u32(offset_of!(CSite, function)), function);
    module
        .define_data(data, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))
}

/// Defines a compiled function, collects its stack maps, and returns its call sites with
/// their frame chains.
#[allow(
    clippy::too_many_arguments,
    reason = "One function to define, and the program-wide safepoint lists it appends to."
)]
fn define_and_collect_safepoints<M: Module>(
    module: &mut M,
    func_id: FuncId,
    symbol: &str,
    frames: &JrtFrames,
    c_sites: &[(ChainId, Option<DataId>)],
    code: &compilers::Code,
    safepoints: &mut Vec<EmittedSafepoint>,
    safepoint_offsets: &mut Vec<u32>,
) -> Result<frame_table::CallSites, CompilerError> {
    let compiled = &code.compiled;
    let relocs: Vec<ModuleReloc> = compiled
        .buffer
        .relocs()
        .iter()
        .map(|reloc| ModuleReloc::from_mach_reloc(reloc, &code.func, func_id))
        .collect();
    module
        .define_function_bytes(
            func_id,
            u64::from(compiled.buffer.min_alignment),
            compiled.buffer.data(),
            &relocs,
        )
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;

    let c_chains: Vec<_> = c_sites.iter().map(|&(chain, _)| chain).collect();
    let sites = frame_table::call_sites(compiled, symbol, frames, &c_chains);
    for (&(_, data), &return_offset) in c_sites.iter().zip(&sites.numbered) {
        if let Some(data) = data {
            define_c_site(module, data, func_id, compiled, return_offset)?;
        }
    }
    {
        let mut previous = None;
        for (code_offset, frame_span, stack_map) in compiled.buffer.user_stack_maps() {
            assert!(
                (*code_offset as usize) <= compiled.buffer.data().len(),
                "a safepoint belongs to its compiled function"
            );

            // The collector searches a function's calls by halves.
            assert!(
                previous < Some(*code_offset),
                "the safepoints of a function are in the order of its code"
            );
            previous = Some(*code_offset);

            let start = u32::try_from(safepoint_offsets.len())
                .expect("safepoint offset pool index fits in u32");
            let mut count = 0u32;
            for (_ty, sp_off) in stack_map.entries() {
                safepoint_offsets.push(sp_off);
                count += 1;
            }
            if count > 0 {
                safepoints.push(EmittedSafepoint {
                    func_id,
                    code_offset: *code_offset,
                    frame_span: *frame_span,
                    offsets_start: start,
                    offsets_len: count,
                });
            }
        }
    }

    Ok(sites)
}

fn define_and_clear<M: Module>(
    module: &mut M,
    func_id: FuncId,
    symbol: &str,
    clif_ctx: &mut ClifContext,
) -> Result<(), CompilerError> {
    module
        .define_function(func_id, clif_ctx)
        .map_err(|e| match e {
            ModuleError::Compilation(CodegenError::Verifier(errors)) => {
                verifier_rejection(symbol, &errors)
            }
            other => CompilerError::Codegen(other.to_string()),
        })?;
    module.clear_context(clif_ctx);
    Ok(())
}

/// Names the function and lists what the verifier found, which Cranelift's own `Display` of
/// the error leaves out.
fn verifier_rejection(symbol: &str, errors: &VerifierErrors) -> CompilerError {
    CompilerError::Codegen(format!("verifier rejects {symbol}:\n{errors}"))
}

#[cfg(test)]
mod tests {
    use std::sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    };

    use cranelift_jit::{BranchProtection, JITMemoryKind, JITMemoryProvider};
    use cranelift_module::ModuleResult;

    use super::*;

    /// Declares `name` and returns it with a body that returns an `i64` where its signature
    /// says `i32`.
    fn ill_typed_function<M: Module>(module: &mut M, name: &str) -> (FuncId, ClifContext) {
        let mut clif_ctx = module.make_context();
        clif_ctx
            .func
            .signature
            .returns
            .push(AbiParam::new(types::I32));
        let id = module
            .declare_function(name, Linkage::Local, &clif_ctx.func.signature)
            .unwrap();
        let mut fn_builder_ctx = FunctionBuilderContext::new();
        let mut builder = FunctionBuilder::new(&mut clif_ctx.func, &mut fn_builder_ctx);
        let block = builder.create_block();
        builder.switch_to_block(block);
        builder.seal_block(block);
        let wide = builder.ins().iconst(types::I64, 1);
        builder.ins().return_(&[wide]);
        builder.finalize(module.isa().frontend_config());
        (id, clif_ctx)
    }

    /// Checks that both ways codegen compiles a function refuse an ill-typed one, naming it
    /// and the instruction.
    fn assert_refuses_invalid_clif<M: Module>(mut module: M) {
        let (_, mut clif_ctx) = ill_typed_function(&mut module, "compiled");
        let compiled = compile_function(module.isa(), "compiled", &mut clif_ctx).map(|_| ());
        module.clear_context(&mut clif_ctx);
        let (id, mut clif_ctx) = ill_typed_function(&mut module, "defined");
        let defined = define_and_clear(&mut module, id, "defined", &mut clif_ctx);

        for (name, result) in [("compiled", compiled), ("defined", defined)] {
            let error = result.expect_err("the verifier is on").to_string();
            assert!(
                error.contains(&format!("verifier rejects {name}")) && error.contains("return"),
                "{error}"
            );
        }
    }

    #[test]
    fn invalid_clif_fails_every_test_build_and_no_release_build_verifies() {
        assert_eq!(VerifyCodegen::for_build(), VerifyCodegen::On);
        let isa = build_object_isa(TargetCpu::Baseline, VerifyCodegen::for_build()).unwrap();
        let obj_builder =
            ObjectBuilder::new(isa, "planted", cranelift_module::default_libcall_names()).unwrap();
        assert_refuses_invalid_clif(ObjectModule::new(obj_builder));
        assert_refuses_invalid_clif(new_jit_module(VerifyCodegen::for_build()).unwrap());

        for isa in [
            build_object_isa(TargetCpu::Baseline, VerifyCodegen::Off),
            build_jit_isa(VerifyCodegen::Off),
        ] {
            assert!(!isa.unwrap().flags().enable_verifier());
        }
    }

    /// `--run` can run one program after another, so it takes back what an open may have left
    /// both before a program and, with no install to hide an omission, after it.
    #[test]
    #[cfg_attr(
        not(target_os = "linux"),
        ignore = "Linux only: macOS has no per-signal timer"
    )]
    fn a_jit_run_takes_back_open_ticks_on_both_sides() {
        use brolga_rt::shutdown::{leave_an_open_armed, open_tick_state};
        use std::sync::atomic::{AtomicBool, Ordering};

        static LEFT_AT_ENTRY: AtomicBool = AtomicBool::new(true);
        extern "C" fn probe() {
            LEFT_AT_ENTRY.store(open_tick_state().1, Ordering::SeqCst);
            leave_an_open_armed();
        }

        let mut jit_builder = JITBuilder::with_isa(
            build_jit_isa(VerifyCodegen::On).unwrap(),
            cranelift_module::default_libcall_names(),
        );
        jit_builder.symbol("probe", probe as *const u8);
        let mut module = JitModule::new(JITModule::new(jit_builder));
        let ptr_ty = module.isa().pointer_type();
        let probe_sig = Module::make_signature(&module);
        let probe_id =
            Module::declare_function(&mut module, "probe", Linkage::Import, &probe_sig).unwrap();
        let mut signature = Module::make_signature(&module);
        signature.params.push(AbiParam::new(types::I32));
        signature.params.push(AbiParam::new(ptr_ty));
        signature.returns.push(AbiParam::new(types::I32));
        let main =
            Module::declare_function(&mut module, "main", Linkage::Export, &signature).unwrap();
        let mut context = Module::make_context(&module);
        context.func.signature = signature;
        let mut frontend = cranelift_frontend::FunctionBuilderContext::new();
        let mut builder =
            cranelift_frontend::FunctionBuilder::new(&mut context.func, &mut frontend);
        let block = builder.create_block();
        builder.append_block_params_for_function_params(block);
        builder.switch_to_block(block);
        let callee = Module::declare_func_in_func(&mut module, probe_id, builder.func);
        builder.ins().call(callee, &[]);
        let status = builder.ins().iconst(types::I32, 0);
        builder.ins().return_(&[status]);
        builder.seal_all_blocks();
        builder.finalize(Module::target_config(&module));
        Module::define_function(&mut module, main, &mut context).unwrap();

        leave_an_open_armed();
        assert_eq!(run_jit_main(module, main, &[]).unwrap(), 0);
        assert!(!LEFT_AT_ENTRY.load(Ordering::SeqCst), "before the program");
        assert!(!open_tick_state().1, "after the program");
    }

    #[test]
    fn declare_runtime_import_rejects_unknown_symbols_and_abi_mismatches() {
        let mut flag_builder = settings::builder();
        flag_builder.set("is_pic", "true").unwrap();
        let isa = cranelift_native::builder()
            .unwrap()
            .finish(settings::Flags::new(flag_builder))
            .unwrap();
        let ptr_ty = isa.pointer_type();
        let obj_builder =
            ObjectBuilder::new(isa, "abi_test", cranelift_module::default_libcall_names()).unwrap();
        let mut module = ObjectModule::new(obj_builder);
        let mut cache = FxHashMap::default();

        // Matching signature succeeds.
        declare_runtime_import(
            &mut module,
            &mut cache,
            "jrt_string_char_at",
            &[ptr_ty, types::I32],
            Some(types::I32),
        )
        .expect("matching runtime signature must succeed");

        // Unknown symbol fails loudly.
        let err = declare_runtime_import(&mut module, &mut cache, "jrt_does_not_exist", &[], None)
            .unwrap_err();
        assert!(err.to_string().contains("unknown brolga-rt symbol"));

        // Mismatched arity/type fails loudly even after the symbol is cached.
        let err = declare_runtime_import(
            &mut module,
            &mut cache,
            "jrt_string_char_at",
            &[ptr_ty, types::I64],
            Some(types::I32),
        )
        .unwrap_err();
        assert!(err.to_string().contains("runtime ABI mismatch"));
    }

    #[test]
    fn fast_alloc_codegen_assumptions_match_runtime_layout() {
        use brolga_rt::gc::align_gc_payload;

        assert_eq!(GC_ALIGN, types::I64.bytes() as usize);
        assert!(GC_ALIGN.is_power_of_two());
        assert_eq!(OBJECT_HEADER_SIZE, GC_ALIGN);
        const {
            assert!(size_of::<JrtArrayHeader>() == ARRAY_PAYLOAD_OFFSET);
            assert!(size_of::<JrtArrayHeader>() > OBJECT_HEADER_SIZE);
        }
        assert!(ARRAY_PAYLOAD_OFFSET.is_multiple_of(GC_ALIGN));
        assert_eq!(GC_ALLOC_FREE_LIST_STRIDE, size_of::<*mut GcHeader>());
        assert!(GC_ALLOC_FREE_LIST_STRIDE.is_power_of_two());
        assert!(
            (INLINE_ARRAY_MAX_TOTAL_SIZE - GC_HEADER_SIZE - ARRAY_PAYLOAD_OFFSET)
                .is_multiple_of(GC_ALIGN)
        );

        for elem_size in [1usize, 2, 4, 8] {
            let max_len = inline_array_max_len(elem_size) as usize;
            let at_max =
                GC_HEADER_SIZE + align_gc_payload(ARRAY_PAYLOAD_OFFSET + max_len * elem_size);
            let over_max =
                GC_HEADER_SIZE + align_gc_payload(ARRAY_PAYLOAD_OFFSET + (max_len + 1) * elem_size);
            assert_eq!(at_max, INLINE_ARRAY_MAX_TOTAL_SIZE);
            assert!(over_max > INLINE_ARRAY_MAX_TOTAL_SIZE);
        }
    }

    fn make_test_object_module() -> (ObjectModule, ModuleCodegenState) {
        let isa = build_object_isa(TargetCpu::Baseline, VerifyCodegen::On).unwrap();
        let obj_builder = ObjectBuilder::new(
            isa,
            "codegen_unit_test",
            cranelift_module::default_libcall_names(),
        )
        .unwrap();
        let mut module = ObjectModule::new(obj_builder);
        let state = make_test_state(&mut module);
        (module, state)
    }

    /// Codegen state importing the runtime's data symbols and the test metas `jmeta_TestObj`,
    /// `jmeta_arr_int` and `jmeta_arr_byte`.
    fn make_test_state<M: Module>(module: &mut M) -> ModuleCodegenState {
        let ptr_ty = module.isa().pointer_type();
        let pending_exc_data = Module::declare_data(
            module,
            "JRT_PENDING_EXCEPTION",
            Linkage::Import,
            true,
            false,
        )
        .unwrap();
        let gc_alloc_data =
            Module::declare_data(module, GC_ALLOC_SYMBOL, Linkage::Import, true, false).unwrap();
        let stack_limit_data =
            Module::declare_data(module, "JRT_STACK_LIMIT", Linkage::Import, true, false).unwrap();
        let size_class_table_data = Module::declare_data(
            module,
            "JRT_SIZE_CLASS_TABLE",
            Linkage::Import,
            false,
            false,
        )
        .unwrap();
        let mut meta_datas = FxHashMap::default();
        for sym in ["jmeta_TestObj", "jmeta_arr_int", "jmeta_arr_byte"] {
            let data_id = Module::declare_data(module, sym, Linkage::Import, false, false).unwrap();
            meta_datas.insert(sym.to_owned(), data_id);
        }
        ModuleCodegenState {
            ptr_ty,
            host: Host::Executable,
            pending_exc_data,
            stack_limit_data,
            poll_requested_data: None,
            calls_c: false,
            watches_c_calls: false,
            task_data: None,
            upcalls: false,
            c_sites: Vec::new(),
            c_site_count: 0,
            no_switch_data: None,
            no_switch_names: FxHashMap::default(),
            gc_alloc_data,
            size_class_table_data,
            globals: FxHashMap::default(),
            meta_datas,
            string_datas: StringLiteralTable::default(),
            primitive_classes: BTreeMap::new(),
            proof_checks: ProofChecks::Trust,
            uncounted_metas: FxHashSet::default(),
            dispatch_traps: FxHashMap::default(),
            dispatch_sites: 0,
            itable_slots: FxHashMap::default(),
            class_itable: None,
            check_names: FxHashMap::default(),
            internal_funcs: FxHashMap::default(),
            removed_entries: FxHashMap::default(),
            runtime_funcs: FxHashMap::default(),
            uncalled: FxHashSet::default(),
            continuations: FxHashSet::default(),
            frames: JrtFrames::default(),
            resource_table: None,
            signature_table: None,
            string_globals: Vec::new(),
            init_records: BTreeMap::new(),
        }
    }

    fn compile_jrt_func<M: Module>(
        ctx: &Context,
        func: FuncOp,
        module: &mut M,
        state: &mut ModuleCodegenState,
    ) -> (String, Vec<EmittedSafepoint>, Vec<u32>) {
        let sym = func.get_symbol_name(ctx).to_string();
        let sig = build_func_signature(ctx, module, func, state.ptr_ty).unwrap();
        let func_id = Module::declare_function(module, &sym, Linkage::Local, &sig).unwrap();
        let mut clif_ctx = module.make_context();
        clif_ctx.func.signature = sig;
        let mut fn_builder_ctx = FunctionBuilderContext::new();
        lower_function_body(
            ctx,
            func,
            None,
            StackCheck::None,
            module,
            state,
            &mut clif_ctx,
            &mut fn_builder_ctx,
        )
        .unwrap();
        let clif_ir = format!("{}", clif_ctx.func);
        let frame = compile_function(module.isa(), "f", &mut clif_ctx).unwrap();
        let code = compilers::Code {
            func: clif_ctx.func.clone(),
            compiled: clif_ctx.take_compiled_code().expect("just compiled"),
            frame,
        };
        let mut safepoints = Vec::new();
        let mut offsets = Vec::new();
        define_and_collect_safepoints(
            module,
            func_id,
            &sym,
            &JrtFrames::default(),
            &[],
            &code,
            &mut safepoints,
            &mut offsets,
        )
        .unwrap();
        (clif_ir, safepoints, offsets)
    }

    /// Lowers a function that allocates twice, so that it reads the allocator and the class
    /// record more than once. It is lowered again in the same context with a stack check, as a
    /// function with a large frame is.
    fn assert_declares_each_data_item_once<M: Module>(mut module: M) {
        use crate::jrt_dialect::{JrtAllocObjectOp, JrtReturnOp};
        use cranelift_codegen::ir::GlobalValueData;
        use pliron::{identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let mut state = make_test_state(&mut module);
        let ptr_ty: TypeHandle = JrtPtrType::get(ctx).into();
        let fn_ty = FunctionType::get(ctx, vec![], vec![ptr_ty]);
        let name = Identifier::try_from("allocates_twice").unwrap();
        let func = FuncOp::new(ctx, name, fn_ty);
        let bb = func.get_entry_block(ctx);
        let first = JrtAllocObjectOp::new(ctx, "jmeta_TestObj", 24);
        first.get_operation().insert_at_back(bb, ctx);
        let second = JrtAllocObjectOp::new(ctx, "jmeta_TestObj", 24);
        second.get_operation().insert_at_back(bb, ctx);
        let ret = JrtReturnOp::new(ctx, Some(second.get_result(ctx)));
        ret.get_operation().insert_at_back(bb, ctx);

        let sig = build_func_signature(ctx, &module, func, state.ptr_ty).unwrap();
        let mut clif_ctx = module.make_context();
        let mut fn_builder_ctx = FunctionBuilderContext::new();
        for check in [StackCheck::None, StackCheck::Prologue] {
            clif_ctx.func.signature = sig.clone();
            lower_function_body(
                ctx,
                func,
                None,
                check,
                &mut module,
                &mut state,
                &mut clif_ctx,
                &mut fn_builder_ctx,
            )
            .unwrap();
            let mut names = FxHashSet::default();
            for data in clif_ctx.func.global_values.values() {
                let GlobalValueData::Symbol { name, .. } = data else {
                    panic!("lowering declares only symbols:\n{}", clif_ctx.func);
                };
                assert!(
                    names.insert(name.clone()),
                    "{name:?} is declared twice:\n{}",
                    clif_ctx.func
                );
            }
            let uses = clif_ctx.func.to_string().matches("symbol_value").count();
            assert!(
                uses > names.len(),
                "no item is used twice:\n{}",
                clif_ctx.func
            );
            compile_function(module.isa(), "allocates_twice", &mut clif_ctx).unwrap();
            module.clear_context(&mut clif_ctx);
        }
    }

    #[test]
    fn a_function_declares_each_data_item_once_in_object_and_jit() {
        let isa = build_object_isa(TargetCpu::Baseline, VerifyCodegen::On).unwrap();
        let builder =
            ObjectBuilder::new(isa, "data_refs", cranelift_module::default_libcall_names())
                .unwrap();
        assert_declares_each_data_item_once(ObjectModule::new(builder));
        assert_declares_each_data_item_once(new_jit_module(VerifyCodegen::On).unwrap());
    }

    #[test]
    fn blocks_that_can_only_end_in_a_throw_are_cold() {
        use crate::jrt_dialect::{JrtBinOp, JrtBrOp, JrtCondBrOp, JrtReturnOp};
        use pliron::{builtin::types::Signedness, identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let (mut module, mut state) = make_test_object_module();
        let fn_ty = FunctionType::get(ctx, vec![i32_ty, i32_ty], vec![i32_ty]);
        let func = FuncOp::new(ctx, Identifier::try_from("shapes").unwrap(), fn_ty);
        let entry = func.get_entry_block(ctx);
        let (a, b) = (
            entry.deref(ctx).get_argument(0),
            entry.deref(ctx).get_argument(1),
        );
        // In this order, so that a jrt block's number is its CLIF block's.
        let names = [
            "raises", "rethrows", "warm", "both", "left", "right", "caught", "handler", "ret",
            "spin", "again", "out",
        ];
        let mut blocks = FxHashMap::default();
        let region = func.get_region(ctx);
        for name in names {
            let bb = BasicBlock::new(ctx, None, vec![]);
            bb.insert_at_back(region, ctx);
            blocks.insert(name, bb);
        }
        let at = |name: &str| blocks[name];
        let br = |ctx: &mut Context, from: Ptr<BasicBlock>, to| {
            JrtBrOp::new(ctx, to, vec![])
                .get_operation()
                .insert_at_back(from, ctx);
        };
        let fork = |ctx: &mut Context, from: Ptr<BasicBlock>, cond, yes, no| {
            JrtCondBrOp::new(ctx, cond, yes, vec![], no, vec![])
                .get_operation()
                .insert_at_back(from, ctx);
        };
        let unwind = |ctx: &mut Context, from: Ptr<BasicBlock>| {
            JrtUnwindReturnOp::new(ctx)
                .get_operation()
                .insert_at_back(from, ctx);
        };

        fork(ctx, entry, a, at("raises"), at("warm"));
        // A division by a value that may be zero makes blocks of its own.
        JrtBinOp::new(ctx, JavaBinOpKind::Div, a, b, i32_ty)
            .get_operation()
            .insert_at_back(at("raises"), ctx);
        br(ctx, at("raises"), at("rethrows"));
        unwind(ctx, at("rethrows"));
        fork(ctx, at("warm"), b, at("both"), at("caught"));
        fork(ctx, at("both"), a, at("left"), at("right"));
        unwind(ctx, at("left"));
        unwind(ctx, at("right"));
        // A throw whose handler returns.
        fork(ctx, at("caught"), a, at("handler"), at("spin"));
        br(ctx, at("handler"), at("ret"));
        JrtReturnOp::new(ctx, Some(a))
            .get_operation()
            .insert_at_back(at("ret"), ctx);
        // A loop whose only way out throws.
        br(ctx, at("spin"), at("again"));
        fork(ctx, at("again"), b, at("spin"), at("out"));
        unwind(ctx, at("out"));

        let ir = compile_jrt_func(ctx, func, &mut module, &mut state).0;
        let is_cold = |number: usize| {
            ir.lines().any(|line| {
                line.ends_with(" cold:")
                    && (line.starts_with(&format!("block{number} "))
                        || line.starts_with(&format!("block{number}(")))
            })
        };
        let cold: Vec<&str> = names
            .iter()
            .enumerate()
            .filter(|&(index, _)| is_cold(index + 1))
            .map(|(_, &name)| name)
            .collect();
        assert_eq!(
            cold,
            ["raises", "rethrows", "both", "left", "right", "out"],
            "{ir}"
        );
        assert!(!is_cold(0), "the entry stays first:\n{ir}");
        // Past the jrt blocks and the unwind exit come the two the division made, both cold.
        let after_unwind_exit = names.len() + 2;
        assert!(
            is_cold(after_unwind_exit) && is_cold(after_unwind_exit + 1),
            "{ir}"
        );
    }

    #[test]
    fn an_lcmp_compared_with_zero_is_one_comparison_of_the_longs() {
        use crate::jrt_dialect::{JrtBinOp, JrtConstI32Op, JrtICmpOp, JrtReturnOp};
        use brolga_frontend::java_dialect::JavaCmpPred;
        use pliron::{builtin::types::Signedness, identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let i64_ty: TypeHandle = IntegerType::get(ctx, 64, Signedness::Signed).into();
        let (mut module, mut state) = make_test_object_module();
        // The CLIF of `lcmp(a, b) <pred> with`, and the operands of each of its comparisons.
        let mut compile = |name: &str, pred: JavaCmpPred, with: i32| {
            let fn_ty = FunctionType::get(ctx, vec![i64_ty, i64_ty], vec![i32_ty]);
            let func = FuncOp::new(ctx, Identifier::try_from(name).unwrap(), fn_ty);
            let bb = func.get_entry_block(ctx);
            let (a, b) = (bb.deref(ctx).get_argument(0), bb.deref(ctx).get_argument(1));
            let lcmp = JrtBinOp::new(ctx, JavaBinOpKind::Lcmp, a, b, i32_ty);
            lcmp.get_operation().insert_at_back(bb, ctx);
            let constant = JrtConstI32Op::new(ctx, with);
            constant.get_operation().insert_at_back(bb, ctx);
            let icmp = JrtICmpOp::new(ctx, pred, lcmp.get_result(ctx), constant.get_result(ctx));
            icmp.get_operation().insert_at_back(bb, ctx);
            JrtReturnOp::new(ctx, Some(icmp.get_result(ctx)))
                .get_operation()
                .insert_at_back(bb, ctx);
            let ir = compile_jrt_func(ctx, func, &mut module, &mut state).0;
            let compared: Vec<(String, String)> = ir
                .lines()
                .filter_map(|line| line.split_once("= icmp "))
                .map(|(_, rest)| {
                    let (cc, operands) = rest.split_once(' ').expect("a condition and operands");
                    (cc.to_owned(), operands.trim().to_owned())
                })
                .collect();
            (ir, compared)
        };

        for (pred, cc) in [
            (JavaCmpPred::Eq, "eq"),
            (JavaCmpPred::Ne, "ne"),
            (JavaCmpPred::Lt, "slt"),
            (JavaCmpPred::Ge, "sge"),
            (JavaCmpPred::Gt, "sgt"),
            (JavaCmpPred::Le, "sle"),
        ] {
            let (ir, compared) = compile(&format!("zero_{cc}"), pred, 0);
            // The two of the `lcmp`, unused, and the one that is returned.
            assert_eq!(compared.len(), 3, "{ir}");
            assert_eq!(compared[2], (cc.to_owned(), "v0, v1".to_owned()), "{ir}");
        }
        // With another constant the comparison is of the `lcmp`'s result.
        let (ir, compared) = compile("one", JavaCmpPred::Eq, 1);
        assert_ne!(compared[2].1, "v0, v1", "{ir}");
    }

    #[test]
    fn integer_division_calls_only_on_a_zero_divisor() {
        use crate::jrt_dialect::{JrtBinOp, JrtConstI32Op, JrtReturnOp};
        use pliron::{builtin::types::Signedness, identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let (mut module, mut state) = make_test_object_module();
        let mut compile = |name: &str, kind: JavaBinOpKind, divisor: Option<i32>| {
            let params = if divisor.is_some() {
                vec![i32_ty]
            } else {
                vec![i32_ty, i32_ty]
            };
            let fn_ty = FunctionType::get(ctx, params, vec![i32_ty]);
            let func = FuncOp::new(ctx, Identifier::try_from(name).unwrap(), fn_ty);
            let bb = func.get_entry_block(ctx);
            let lhs = bb.deref(ctx).get_argument(0);
            let rhs = match divisor {
                Some(d) => {
                    let c = JrtConstI32Op::new(ctx, d);
                    c.get_operation().insert_at_back(bb, ctx);
                    c.get_result(ctx)
                }
                None => bb.deref(ctx).get_argument(1),
            };
            let op = JrtBinOp::new(ctx, kind, lhs, rhs, i32_ty);
            op.get_operation().insert_at_back(bb, ctx);
            let ret = JrtReturnOp::new(ctx, Some(op.get_result(ctx)));
            ret.get_operation().insert_at_back(bb, ctx);
            compile_jrt_func(ctx, func, &mut module, &mut state).0
        };

        // A divisor that may be zero gets one call, to the throw helper on a cold block, and no
        // poll of the pending exception afterwards.
        for (name, kind, op) in [
            ("div_var", JavaBinOpKind::Div, "sdiv"),
            ("rem_var", JavaBinOpKind::Rem, "srem"),
        ] {
            let ir = compile(name, kind, None);
            assert_eq!(ir.matches("call ").count(), 1, "{name}:\n{ir}");
            assert!(ir.contains("cold") && ir.contains(op), "{name}:\n{ir}");
            assert!(
                !ir.contains("gv1"),
                "{name} must not poll the pending exception:\n{ir}"
            );
        }

        // A non-zero constant divisor needs no check and no call; -1 is a negation.
        for (name, kind, divisor, op) in [
            ("div_7", JavaBinOpKind::Div, 7, "sdiv"),
            ("rem_7", JavaBinOpKind::Rem, 7, "srem"),
            ("div_m1", JavaBinOpKind::Div, -1, "ineg"),
        ] {
            let ir = compile(name, kind, Some(divisor));
            assert!(!ir.contains("call ") && ir.contains(op), "{name}:\n{ir}");
        }
        assert!(state.runtime_funcs.contains_key("jrt_throw_div_by_zero"));
    }

    #[test]
    fn inline_class_type_checks_emit_euler_interval_without_hot_calls() {
        use crate::jrt_dialect::{JrtCheckCastClassOp, JrtInstanceOfClassOp, JrtReturnOp};
        use pliron::{builtin::types::Signedness, identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let ptr_ty: TypeHandle = JrtPtrType::get(ctx).into();
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let (mut module, mut state) = make_test_object_module();

        // 1. `jrt.instanceof_class` for leaf, range, and `Object` emits zero runtime calls.
        for (name, ein, eout) in [
            ("io_leaf", 5u32, 5u32),
            ("io_range", 3u32, 7u32),
            ("io_obj", 0u32, u32::MAX),
        ] {
            let fn_ty = FunctionType::get(ctx, vec![ptr_ty], vec![i32_ty]);
            let func = FuncOp::new(ctx, Identifier::try_from(name).unwrap(), fn_ty);
            let bb = func.get_entry_block(ctx);
            let arg = bb.deref(ctx).get_argument(0);
            let io = JrtInstanceOfClassOp::new(ctx, arg, ein, eout);
            io.get_operation().insert_at_back(bb, ctx);
            let ret = JrtReturnOp::new(ctx, Some(io.get_result(ctx)));
            ret.get_operation().insert_at_back(bb, ctx);

            let (ir, safepoints, _) = compile_jrt_func(ctx, func, &mut module, &mut state);
            assert!(
                !state.runtime_funcs.contains_key("jrt_instanceof_class"),
                "inline instanceof must not call jrt_instanceof_class:\n{ir}"
            );
            assert!(safepoints.is_empty(), "inline instanceof has no safepoints");
            if !(ein == 0 && eout == u32::MAX) {
                assert!(
                    ir.contains(&format!("+{CLASS_META_EULER_IN_OFFSET}")),
                    "expected euler_in load in:\n{ir}"
                );
            }
        }

        // 2. `jrt.checkcast_class` calls `jrt_checkcast_class` only on the cold failure block and
        //    jumps straight to the unwind target without polling `JRT_PENDING_EXCEPTION`.
        let fn_ty = FunctionType::get(ctx, vec![ptr_ty], vec![ptr_ty]);
        let func = FuncOp::new(ctx, Identifier::try_from("cc_range").unwrap(), fn_ty);
        let bb = func.get_entry_block(ctx);
        let arg = bb.deref(ctx).get_argument(0);
        let cc = JrtCheckCastClassOp::new(ctx, arg, 3, 7, "jmeta_TestObj");
        cc.get_operation().insert_at_back(bb, ctx);
        let ret = JrtReturnOp::new(ctx, Some(cc.get_result(ctx)));
        ret.get_operation().insert_at_back(bb, ctx);

        let (ir, safepoints, _) = compile_jrt_func(ctx, func, &mut module, &mut state);
        assert!(state.runtime_funcs.contains_key("jrt_checkcast_class"));
        assert_eq!(
            ir.matches("call ").count(),
            1,
            "checkcast must emit only the cold slow-path call:\n{ir}"
        );
        assert!(
            safepoints.is_empty(),
            "unconditional unwind leaves no live refs after the cold call:\n{ir}"
        );
        // The cold call's target record is the only global; a second would be the
        // `JRT_PENDING_EXCEPTION` poll.
        assert!(
            ir.contains("gv0 = symbol") && !ir.contains("gv1"),
            "inline checkcast must not load JRT_PENDING_EXCEPTION:\n{ir}"
        );
        assert!(
            ir.contains(&format!("+{CLASS_META_EULER_IN_OFFSET}")),
            "expected inline euler_in load in:\n{ir}"
        );
    }

    #[test]
    fn primitive_array_type_tests_call_the_runtime_only_to_throw() {
        use crate::jrt_dialect::{JrtCheckCastArrayOp, JrtInstanceOfArrayOp, JrtReturnOp};
        use brolga_frontend::mangle_class_meta_symbol;
        use pliron::{builtin::types::Signedness, identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let ptr_ty: TypeHandle = JrtPtrType::get(ctx).into();
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let (mut module, mut state) = make_test_object_module();
        let meta = mangle_class_meta_symbol("[I");
        let data = Module::declare_data(&mut module, &meta, Linkage::Import, false, false).unwrap();
        state.meta_datas.insert(meta.clone(), data);

        let fn_ty = FunctionType::get(ctx, vec![ptr_ty], vec![i32_ty]);
        let func = FuncOp::new(ctx, Identifier::try_from("is_ints").unwrap(), fn_ty);
        let bb = func.get_entry_block(ctx);
        let arg = bb.deref(ctx).get_argument(0);
        let test = JrtInstanceOfArrayOp::new(ctx, arg, meta.clone());
        test.get_operation().insert_at_back(bb, ctx);
        let ret = JrtReturnOp::new(ctx, Some(test.get_result(ctx)));
        ret.get_operation().insert_at_back(bb, ctx);
        let (ir, safepoints, _) = compile_jrt_func(ctx, func, &mut module, &mut state);
        assert!(!ir.contains("call "), "{ir}");
        assert!(safepoints.is_empty(), "{ir}");

        let fn_ty = FunctionType::get(ctx, vec![ptr_ty], vec![ptr_ty]);
        let func = FuncOp::new(ctx, Identifier::try_from("to_ints").unwrap(), fn_ty);
        let bb = func.get_entry_block(ctx);
        let arg = bb.deref(ctx).get_argument(0);
        let cast = JrtCheckCastArrayOp::new(ctx, arg, meta);
        cast.get_operation().insert_at_back(bb, ctx);
        let ret = JrtReturnOp::new(ctx, Some(cast.get_result(ctx)));
        ret.get_operation().insert_at_back(bb, ctx);
        let (ir, _, _) = compile_jrt_func(ctx, func, &mut module, &mut state);
        assert_eq!(ir.matches("call ").count(), 1, "{ir}");
        assert!(state.runtime_funcs.contains_key("jrt_checkcast_array"));
        assert!(!state.runtime_funcs.contains_key("jrt_instanceof_array"));
    }

    #[test]
    fn inline_object_alloc_emits_fast_path_zeroing_and_slow_path_safepoint() {
        use crate::jrt_dialect::{JrtAllocObjectOp, JrtReturnOp, JrtStoreFieldOp};
        use pliron::{identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let ptr_ty: TypeHandle = JrtPtrType::get(ctx).into();
        let (mut module, mut state) = make_test_object_module();

        // 1. Small slab object (`instance_size = 24`) with a live `jrt.ptr` argument stored into
        //    the allocated object after the allocation so `arg` is live across the slow path.
        let fn_ty = FunctionType::get(ctx, vec![ptr_ty], vec![ptr_ty]);
        let func = FuncOp::new(ctx, Identifier::try_from("alloc_small").unwrap(), fn_ty);
        let bb = func.get_entry_block(ctx);
        let live_arg = bb.deref(ctx).get_argument(0);
        let alloc = JrtAllocObjectOp::new(ctx, "jmeta_TestObj", 24);
        alloc.get_operation().insert_at_back(bb, ctx);
        let store = JrtStoreFieldOp::new(ctx, alloc.get_result(ctx), live_arg, 8, ElemKind::Ref);
        store.set_nonnull(ctx, true);
        store.get_operation().insert_at_back(bb, ctx);
        let ret = JrtReturnOp::new(ctx, Some(alloc.get_result(ctx)));
        ret.get_operation().insert_at_back(bb, ctx);

        let (ir, safepoints, offsets) = compile_jrt_func(ctx, func, &mut module, &mut state);
        assert!(state.runtime_funcs.contains_key("jrt_alloc_object"));
        assert_eq!(
            ir.matches("call ").count(),
            1,
            "inline alloc must emit only the cold slow-path call:\n{ir}"
        );
        assert_eq!(
            safepoints.len(),
            1,
            "slow-path jrt_alloc_object call must emit a safepoint:\n{ir}"
        );
        assert!(
            !offsets.is_empty(),
            "live reference across slow-path alloc must appear in the stack map"
        );
        assert!(
            ir.contains(&format!("+{GC_ALLOC_BYTES_LIVE_OFFSET}"))
                && ir.contains(&format!("+{GC_ALLOC_FAST_THRESHOLD_OFFSET}")),
            "inline alloc must read JRT_GC_ALLOC accounting fields:\n{ir}"
        );

        // 2. Wide slab object (`instance_size = 256` > 128 B unroll limit) emits the zeroing loop
        //    with only the single slow-path call.
        let fn_ty2 = FunctionType::get(ctx, vec![], vec![ptr_ty]);
        let func2 = FuncOp::new(ctx, Identifier::try_from("alloc_wide").unwrap(), fn_ty2);
        let bb2 = func2.get_entry_block(ctx);
        let alloc2 = JrtAllocObjectOp::new(ctx, "jmeta_TestObj", 256);
        alloc2.get_operation().insert_at_back(bb2, ctx);
        let ret2 = JrtReturnOp::new(ctx, Some(alloc2.get_result(ctx)));
        ret2.get_operation().insert_at_back(bb2, ctx);

        let (ir2, _, _) = compile_jrt_func(ctx, func2, &mut module, &mut state);
        assert_eq!(
            ir2.matches("call ").count(),
            1,
            "wide slab alloc must still inline zeroing without extra calls:\n{ir2}"
        );

        // 3. An object one alignment step past the largest slab class calls the runtime directly
        //    without reading `JRT_GC_ALLOC`.
        let largest = *brolga_rt::gc::SIZE_CLASSES.last().unwrap();
        let oversized = u32::try_from(largest - GC_HEADER_SIZE + GC_ALIGN).unwrap();
        let fn_ty3 = FunctionType::get(ctx, vec![], vec![ptr_ty]);
        let func3 = FuncOp::new(ctx, Identifier::try_from("alloc_large").unwrap(), fn_ty3);
        let bb3 = func3.get_entry_block(ctx);
        let alloc3 = JrtAllocObjectOp::new(ctx, "jmeta_TestObj", oversized);
        alloc3.get_operation().insert_at_back(bb3, ctx);
        let ret3 = JrtReturnOp::new(ctx, Some(alloc3.get_result(ctx)));
        ret3.get_operation().insert_at_back(bb3, ctx);

        let (ir3, _, _) = compile_jrt_func(ctx, func3, &mut module, &mut state);
        assert_eq!(ir3.matches("call ").count(), 1);
        assert!(
            !ir3.contains(&format!("+{GC_ALLOC_FAST_THRESHOLD_OFFSET}")),
            "large object must bypass slab fast path:\n{ir3}"
        );
    }

    #[test]
    fn generated_functions_are_aligned_in_object_and_jit() {
        use crate::jrt_dialect::{JrtBinOp, JrtCallOp, JrtConstI32Op, JrtReturnOp};
        use brolga_frontend::hierarchy::build_program_metadata;
        use cranelift_object::object::{self, Object, ObjectSection, ObjectSymbol};
        use pliron::{builtin::types::Signedness, identifier::Identifier, op::Op};

        let min_align = 1u64 << LOG2_MIN_FUNCTION_ALIGNMENT;
        let ctx = &mut Context::new();
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let jrt_mod = ModuleOp::new(ctx, Identifier::try_from("align_mod").unwrap());

        let make_const_fn = |ctx: &mut Context, name: &str, val: i32| {
            let fn_ty = FunctionType::get(ctx, vec![], vec![i32_ty]);
            let f = FuncOp::new(ctx, Identifier::try_from(name).unwrap(), fn_ty);
            let bb = f.get_entry_block(ctx);
            let k = JrtConstI32Op::new(ctx, val);
            k.get_operation().insert_at_back(bb, ctx);
            let ret = JrtReturnOp::new(ctx, Some(k.get_result(ctx)));
            ret.get_operation().insert_at_back(bb, ctx);
            f
        };

        let f1 = make_const_fn(ctx, "aligned_f1", 11);
        let f2 = make_const_fn(ctx, "aligned_f2", 22);
        let f3 = {
            let fn_ty = FunctionType::get(ctx, vec![i32_ty, i32_ty], vec![i32_ty]);
            let f = FuncOp::new(ctx, Identifier::try_from("aligned_f3").unwrap(), fn_ty);
            let bb = f.get_entry_block(ctx);
            let a = bb.deref(ctx).get_argument(0);
            let b = bb.deref(ctx).get_argument(1);
            let sum = JrtBinOp::new(ctx, JavaBinOpKind::Add, a, b, i32_ty);
            sum.get_operation().insert_at_back(bb, ctx);
            let ret = JrtReturnOp::new(ctx, Some(sum.get_result(ctx)));
            ret.get_operation().insert_at_back(bb, ctx);
            f
        };
        let main_fn = {
            let fn_ty = FunctionType::get(ctx, vec![], vec![i32_ty]);
            let f = FuncOp::new(ctx, Identifier::try_from("main").unwrap(), fn_ty);
            let bb = f.get_entry_block(ctx);
            let c1 = JrtCallOp::new(ctx, "aligned_f1", vec![], Some(i32_ty));
            c1.get_operation().insert_at_back(bb, ctx);
            let c2 = JrtCallOp::new(ctx, "aligned_f2", vec![], Some(i32_ty));
            c2.get_operation().insert_at_back(bb, ctx);
            let r1 = c1.get_operation().deref(ctx).get_result(0);
            let r2 = c2.get_operation().deref(ctx).get_result(0);
            let c3 = JrtCallOp::new(ctx, "aligned_f3", vec![r1, r2], Some(i32_ty));
            c3.get_operation().insert_at_back(bb, ctx);
            let r3 = c3.get_operation().deref(ctx).get_result(0);
            let ret = JrtReturnOp::new(ctx, Some(r3));
            ret.get_operation().insert_at_back(bb, ctx);
            f
        };
        for f in [f1, f2, f3, main_fn] {
            jrt_mod.append_operation(ctx, f.get_operation(), 0);
        }

        let meta = build_program_metadata(Vec::new(), &[], Some("AlignMain")).unwrap();
        let layout = ProgramLayout::build(&meta, &Default::default());
        // The built-in classes' tables name Java bodies this module lacks, as lowering would
        // find after reachability removed them.
        let defined: FxHashSet<String> = ["aligned_f1", "aligned_f2", "aligned_f3", "main"]
            .map(String::from)
            .into_iter()
            .collect();
        for entry in crate::lowering::removed_method_entries(ctx, &meta, &layout, &defined) {
            jrt_mod.append_operation(ctx, entry.get_operation(), 0);
        }

        // 1. Object path: every function starts on a `min_align` boundary of a section that
        // is aligned as much, so the linker places each one on such a boundary.
        let dir = tempfile::TempDir::new().unwrap();
        let obj_path = dir.path().join("align.o");
        emit_object_file(
            ctx,
            jrt_mod,
            &layout,
            FxHashSet::default(),
            &StackChecks::default(),
            JrtFrames::default(),
            &[],
            &[],
            ProofChecks::Trust,
            ObjectTarget::host(TargetCpu::Baseline, VerifyCodegen::On).unwrap(),
            None,
            &meta,
            &obj_path,
            None,
        )
        .unwrap();
        let bytes = fs::read(&obj_path).unwrap();
        let object = object::File::parse(bytes.as_slice()).unwrap();
        let mut sections = FxHashSet::default();
        let mut found = 0;
        // Mach-O puts `_` before every name.
        let prefix = match object.format() {
            object::BinaryFormat::MachO => "_",
            _ => "",
        };
        for sym in object.symbols() {
            let Ok(name) = sym.name() else { continue };
            let Some(name) = name.strip_prefix(prefix) else {
                continue;
            };
            if matches!(name, "aligned_f1" | "aligned_f2" | "aligned_f3" | "main") {
                let index = sym.section_index().expect("function symbol has a section");
                let section = object.section_by_index(index).unwrap();
                assert!(
                    section.align() >= min_align,
                    "section of {name} has alignment {} < {min_align}",
                    section.align()
                );
                assert_eq!(
                    sym.address() % min_align,
                    0,
                    "function {name} is not {min_align}-byte aligned in its section"
                );
                sections.insert(index);
                found += 1;
            }
        }
        assert_eq!(found, 4);
        // An ELF linker drops and places whole sections. Mach-O has one section of code.
        if cfg!(target_os = "linux") {
            assert_eq!(
                sections.len(),
                4,
                "each of the four functions has its own section"
            );
        }

        // 2. JIT path: verify finalized function addresses satisfy the same alignment.
        let jit_isa = build_jit_isa(VerifyCodegen::On).unwrap();
        let mut jit_builder =
            JITBuilder::with_isa(jit_isa, cranelift_module::default_libcall_names());
        brolga_rt::for_each_runtime_symbol(|name, ptr| {
            jit_builder.symbol(name, ptr);
        });
        let mut jit_mod = JITModule::new(jit_builder);
        emit_to_module(
            ctx,
            jrt_mod,
            &layout,
            FxHashSet::default(),
            &StackChecks::default(),
            JrtFrames::default(),
            &[],
            ProofChecks::Trust,
            &meta,
            Host::Compiler,
            &mut jit_mod,
            &*build_jit_isa(VerifyCodegen::On).unwrap(),
            None,
            None,
        )
        .unwrap();
        jit_mod.finalize_definitions().unwrap();
        for name in ["aligned_f1", "aligned_f2", "aligned_f3", "main"] {
            let Some(cranelift_module::FuncOrDataId::Func(fid)) = jit_mod.get_name(name) else {
                panic!("missing JIT function {name}");
            };
            let addr = jit_mod.get_finalized_function(fid) as usize;
            assert_eq!(
                addr % (min_align as usize),
                0,
                "JIT function {name} at {addr:#x} is not {min_align}-byte aligned"
            );
        }
    }

    /// An arena that records that it was freed.
    struct WatchedArena {
        arena: ArenaMemoryProvider,
        freed: Arc<AtomicBool>,
    }

    impl JITMemoryProvider for WatchedArena {
        fn allocate(
            &mut self,
            size: usize,
            align: u64,
            kind: JITMemoryKind,
        ) -> std::io::Result<*mut u8> {
            self.arena.allocate(size, align, kind)
        }

        unsafe fn free_memory(&mut self) {
            self.freed.store(true, Ordering::Relaxed);
            // SAFETY: The caller's promise is the one the arena asks for.
            unsafe { self.arena.free_memory() };
        }

        fn finalize(&mut self, branch_protection: BranchProtection) -> ModuleResult<()> {
            JITMemoryProvider::finalize(&mut self.arena, branch_protection)
        }
    }

    #[test]
    fn a_jit_run_frees_its_code_and_data() {
        let freed = Arc::new(AtomicBool::new(false));
        let isa = build_jit_isa(VerifyCodegen::On).unwrap();
        let mut jit_builder = JITBuilder::with_isa(isa, cranelift_module::default_libcall_names());
        jit_builder.memory_provider(Box::new(WatchedArena {
            arena: ArenaMemoryProvider::new_with_size(1 << 20).unwrap(),
            freed: Arc::clone(&freed),
        }));
        let mut module = JitModule::new(JITModule::new(jit_builder));

        // A `main` that returns 7.
        let mut context = module.make_context();
        let params = &mut context.func.signature.params;
        params.extend([types::I32, types::I64].map(AbiParam::new));
        context
            .func
            .signature
            .returns
            .push(AbiParam::new(types::I32));
        let mut builder_context = FunctionBuilderContext::new();
        let mut builder = FunctionBuilder::new(&mut context.func, &mut builder_context);
        let block = builder.create_block();
        builder.append_block_params_for_function_params(block);
        builder.switch_to_block(block);
        builder.seal_block(block);
        let status = builder.ins().iconst(types::I32, 7);
        builder.ins().return_(&[status]);
        builder.finalize(module.isa().frontend_config());
        let signature = &context.func.signature;
        let main =
            Module::declare_function(&mut module, "main", Linkage::Local, signature).unwrap();
        Module::define_function(&mut module, main, &mut context).unwrap();

        assert_eq!(run_jit_main(module, main, &[]).unwrap(), 7);
        assert!(freed.load(Ordering::Relaxed), "the run kept its memory");
    }

    /// Runs generated inline allocations for objects, constant-length arrays and run-time-length
    /// arrays, and replays every one the inline path served through the runtime from the same
    /// heap state. Both must hand out the same slot and leave the same `JRT_GC_ALLOC` state, slot
    /// header and payload. Under `JRT_GC_STRESS` every inline allocation must reach the runtime.
    #[test]
    fn inline_slab_allocation_leaves_the_heap_as_the_runtime_does() {
        use crate::jrt_dialect::{JrtAllocArrayOp, JrtAllocObjectOp, JrtConstI32Op, JrtReturnOp};
        use brolga_rt::gc::{
            CLASS_FLAG_ARRAY, JRT_GC_ALLOC, SIZE_CLASSES, align_gc_payload, jrt_alloc_array,
            jrt_alloc_object, jrt_gc_collect, size_class_for, with_gc_roots,
        };
        use pliron::{builtin::types::Signedness, identifier::Identifier, op::Op};
        use std::ptr;
        use std::sync::atomic::{AtomicUsize, Ordering};

        static SLOW_CALLS: AtomicUsize = AtomicUsize::new(0);
        unsafe extern "C" fn counted_alloc_object(meta: *const ClassMeta) -> *mut JrtObjectHeader {
            SLOW_CALLS.fetch_add(1, Ordering::Relaxed);
            // SAFETY: Generated code passes a valid `ClassMeta`.
            unsafe { jrt_alloc_object(meta) }
        }
        unsafe extern "C" fn counted_alloc_array(
            meta: *const ClassMeta,
            len: i32,
        ) -> *mut JrtObjectHeader {
            SLOW_CALLS.fetch_add(1, Ordering::Relaxed);
            // SAFETY: Generated code passes a valid array `ClassMeta`.
            unsafe { jrt_alloc_array(meta, len) }
        }
        const fn test_meta(instance_size: u32, flags: u32, elem_size: u32) -> ClassMeta {
            ClassMeta {
                name_ptr: b"T".as_ptr(),
                name_len: 1,
                instance_size,
                flags,
                elem_size,
                ref_field_count: 0,
                ref_offsets: ptr::null(),
                super_meta: ptr::null(),
                vtable_len: 0,
                itable_len: 0,
                vtable: ptr::null(),
                itable: ptr::null(),
                euler_in: 7,
                euler_out: 7,
                component_meta: ptr::null(),
                elem_euler_in: 0,
                elem_euler_out: 0,
            }
        }
        static OBJ_META: ClassMeta = test_meta(24, 0, 0);
        static INT_ARRAY_META: ClassMeta = test_meta(0, CLASS_FLAG_ARRAY, 4);
        static BYTE_ARRAY_META: ClassMeta = test_meta(0, CLASS_FLAG_ARRAY, 1);
        const CONST_LEN: i32 = 8;

        let ctx = &mut Context::new();
        let ptr_ty: TypeHandle = JrtPtrType::get(ctx).into();
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let mut jit_builder = JITBuilder::with_isa(
            build_jit_isa(VerifyCodegen::On).unwrap(),
            cranelift_module::default_libcall_names(),
        );
        brolga_rt::for_each_runtime_symbol(|name, ptr| {
            jit_builder.symbol(name, ptr);
        });
        jit_builder.symbol("jrt_alloc_object", counted_alloc_object as *const u8);
        jit_builder.symbol("jrt_alloc_array", counted_alloc_array as *const u8);
        jit_builder.symbol("jmeta_TestObj", (&raw const OBJ_META).cast());
        jit_builder.symbol("jmeta_arr_int", (&raw const INT_ARRAY_META).cast());
        jit_builder.symbol("jmeta_arr_byte", (&raw const BYTE_ARRAY_META).cast());
        let mut module = JITModule::new(jit_builder);
        let mut state = make_test_state(&mut module);

        let new_obj = {
            let fn_ty = FunctionType::get(ctx, vec![], vec![ptr_ty]);
            let f = FuncOp::new(ctx, Identifier::try_from("new_obj").unwrap(), fn_ty);
            let bb = f.get_entry_block(ctx);
            let alloc = JrtAllocObjectOp::new(ctx, "jmeta_TestObj", OBJ_META.instance_size);
            alloc.get_operation().insert_at_back(bb, ctx);
            let ret = JrtReturnOp::new(ctx, Some(alloc.get_result(ctx)));
            ret.get_operation().insert_at_back(bb, ctx);
            f
        };
        let new_const_array = {
            let fn_ty = FunctionType::get(ctx, vec![], vec![ptr_ty]);
            let f = FuncOp::new(ctx, Identifier::try_from("new_const_array").unwrap(), fn_ty);
            let bb = f.get_entry_block(ctx);
            let len = JrtConstI32Op::new(ctx, CONST_LEN);
            len.get_operation().insert_at_back(bb, ctx);
            let alloc = JrtAllocArrayOp::new(ctx, "jmeta_arr_int", len.get_result(ctx), 4);
            alloc.get_operation().insert_at_back(bb, ctx);
            let ret = JrtReturnOp::new(ctx, Some(alloc.get_result(ctx)));
            ret.get_operation().insert_at_back(bb, ctx);
            f
        };
        let new_array = {
            let fn_ty = FunctionType::get(ctx, vec![i32_ty], vec![ptr_ty]);
            let f = FuncOp::new(ctx, Identifier::try_from("new_array").unwrap(), fn_ty);
            let bb = f.get_entry_block(ctx);
            let len = bb.deref(ctx).get_argument(0);
            let alloc = JrtAllocArrayOp::new(ctx, "jmeta_arr_int", len, 4);
            alloc.get_operation().insert_at_back(bb, ctx);
            let ret = JrtReturnOp::new(ctx, Some(alloc.get_result(ctx)));
            ret.get_operation().insert_at_back(bb, ctx);
            f
        };
        for f in [new_obj, new_const_array, new_array] {
            compile_jrt_func(ctx, f, &mut module, &mut state);
        }
        module.finalize_definitions().unwrap();
        let func_ptr = |name: &str| {
            let Some(cranelift_module::FuncOrDataId::Func(id)) = module.get_name(name) else {
                panic!("missing JIT function {name}");
            };
            module.get_finalized_function(id)
        };
        // SAFETY: Each function was compiled with the C signature it is cast to here.
        let (new_obj, new_const_array, new_array) = unsafe {
            (
                std::mem::transmute::<*const u8, unsafe extern "C" fn() -> *mut JrtObjectHeader>(
                    func_ptr("new_obj"),
                ),
                std::mem::transmute::<*const u8, unsafe extern "C" fn() -> *mut JrtObjectHeader>(
                    func_ptr("new_const_array"),
                ),
                std::mem::transmute::<*const u8, unsafe extern "C" fn(i32) -> *mut JrtObjectHeader>(
                    func_ptr("new_array"),
                ),
            )
        };

        #[derive(Clone, Copy)]
        enum Alloc {
            Obj,
            ConstArray,
            Array(i32),
        }
        impl Alloc {
            fn total_size(self) -> usize {
                let payload = match self {
                    Alloc::Obj => OBJ_META.instance_size as usize,
                    Alloc::ConstArray => ARRAY_PAYLOAD_OFFSET + 4 * CONST_LEN as usize,
                    Alloc::Array(len) => ARRAY_PAYLOAD_OFFSET + 4 * len as usize,
                };
                GC_HEADER_SIZE + align_gc_payload(payload)
            }
        }
        let run_inline = |a: Alloc| match a {
            // SAFETY: The functions allocate and return; the runtime was reset above.
            Alloc::Obj => unsafe { new_obj() },
            // SAFETY: As above.
            Alloc::ConstArray => unsafe { new_const_array() },
            // SAFETY: As above.
            Alloc::Array(len) => unsafe { new_array(len) },
        };
        let run_runtime = |a: Alloc| match a {
            // SAFETY: `OBJ_META` is a valid static `ClassMeta`.
            Alloc::Obj => unsafe { jrt_alloc_object(&OBJ_META) },
            // SAFETY: `INT_ARRAY_META` is a valid static array `ClassMeta`.
            Alloc::ConstArray => unsafe { jrt_alloc_array(&INT_ARRAY_META, CONST_LEN) },
            // SAFETY: As above.
            Alloc::Array(len) => unsafe { jrt_alloc_array(&INT_ARRAY_META, len) },
        };
        type Snapshot = (*mut FreeSlot, usize);
        let snapshot = |class: usize| -> Snapshot {
            (
                JRT_GC_ALLOC.free_lists[class].load(Ordering::Relaxed),
                JRT_GC_ALLOC.bytes_live.load(Ordering::Relaxed),
            )
        };
        let restore = |class: usize, (head, live): Snapshot| {
            JRT_GC_ALLOC.free_lists[class].store(head, Ordering::Relaxed);
            JRT_GC_ALLOC.bytes_live.store(live, Ordering::Relaxed);
        };
        // SAFETY (for callers): `obj` is a live slab object of `total` bytes with its header.
        let slot_bytes = |obj: *mut JrtObjectHeader, total: usize| -> Vec<u8> {
            // SAFETY: See above; the slot spans `total` bytes from its header.
            unsafe {
                std::slice::from_raw_parts((obj as *const u8).sub(GC_HEADER_SIZE), total).to_vec()
            }
        };

        let _jit_guard = JIT_EXEC_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        brolga_rt::reset_runtime();
        SLOW_CALLS.store(0, Ordering::Relaxed);
        // The first allocation reads `JRT_GC_STRESS` and publishes `fast_threshold`.
        let first = run_inline(Alloc::Obj);
        assert!(!first.is_null());
        let stressed = JRT_GC_ALLOC.fast_threshold.load(Ordering::Relaxed) == 0;

        // Inline allocations replayed, per kind.
        let mut served = [0usize; 3];
        let mut step = |a: Alloc| -> *mut JrtObjectHeader {
            let total = a.total_size();
            let class = size_class_for(total).expect("test sizes fit a slab class");
            let before = snapshot(class);
            // The free-list link sits in the payload, which the allocation zeroes, so the replay
            // puts it back before popping the same slot.
            let head = before.0;
            // SAFETY: A non-null head is an unallocated slot whose `next` links the rest.
            let link = (!head.is_null()).then(|| unsafe { (*head).next });
            let slot_size = SIZE_CLASSES[class];
            if !head.is_null() && !stressed {
                // Include the slack beyond the payload to catch over-wide stores.
                // SAFETY: The free slot spans this class's slot size. Its prefix up
                // through the free-list link stays intact if the runtime collects.
                unsafe {
                    let tail = head.add(1).cast::<u8>();
                    ptr::write_bytes(tail, 0xA5, slot_size - size_of::<FreeSlot>());
                }
            }
            let slow_before = SLOW_CALLS.load(Ordering::Relaxed);
            let obj = run_inline(a);
            assert!(!obj.is_null());
            let reached_runtime = SLOW_CALLS.load(Ordering::Relaxed) != slow_before;
            if stressed {
                assert!(
                    reached_runtime,
                    "stress mode must route every allocation to the runtime"
                );
                return obj;
            }
            if reached_runtime {
                return obj;
            }
            let after = snapshot(class);
            let inline_slot = slot_bytes(obj, slot_size);
            assert!(inline_slot[total..].iter().all(|&b| b == 0xA5));
            served[match a {
                Alloc::Obj => 0,
                Alloc::ConstArray => 1,
                Alloc::Array(_) => 2,
            }] += 1;

            restore(class, before);
            // Overwrite everything the allocation writes, header and payload, then restore the
            // link the replay pops.
            // SAFETY: The slot spans at least `total` bytes and `size_of::<FreeSlot>()`, and is
            // unallocated again after `restore`.
            unsafe {
                let start = (obj as *mut u8).sub(GC_HEADER_SIZE);
                assert_eq!(start.cast::<FreeSlot>(), head);
                ptr::write_bytes(start, 0xA5, total);
                (*head).next = link.expect("the inline path popped this slot");
            }
            let replayed = run_runtime(a);
            assert_eq!(
                replayed, obj,
                "runtime must hand out the slot the inline path did"
            );
            assert_eq!(
                snapshot(class),
                after,
                "JRT_GC_ALLOC state differs after replay"
            );
            assert_eq!(
                slot_bytes(obj, slot_size),
                inline_slot,
                "slot bytes differ after replay"
            );
            obj
        };

        const ROOTS: usize = 512;
        with_gc_roots([ptr::null_mut(); ROOTS], |roots| {
            // Fill more than one slab of each class used, keeping every eighth object of the
            // first 2048 and every eighth array so their slabs end the collection partly free.
            let mut kept = 0;
            let mut keep = |obj| {
                roots.set(kept, obj);
                kept += 1;
            };
            for i in 0..3000 {
                let obj = step(Alloc::Obj);
                if i % 8 == 0 && i < 2048 {
                    keep(obj);
                }
            }
            // Each object is rooted before the next allocation, which collects under stress.
            for i in 0..600 {
                for a in [Alloc::ConstArray, Alloc::Array(i % 100)] {
                    let obj = step(a);
                    if i % 8 == 0 {
                        keep(obj);
                    }
                }
            }

            jrt_gc_collect();

            // Exercise every aligned payload and its padding, including the empty
            // array. A first allocation can have to refill the free list.
            for len in 0..=i32::try_from(inline_array_max_len(4)).unwrap() {
                step(Alloc::Array(len));
                step(Alloc::Array(len));
            }

            // Pop from the swept free lists, then from new slabs.
            for i in 0..3000 {
                step(Alloc::Obj);
                if i % 4 == 0 {
                    step(Alloc::ConstArray);
                    step(Alloc::Array(i % 100));
                    step(Alloc::Array(140 + i % 80));
                }
            }
        });

        if !stressed {
            for (kind, &count) in served.iter().enumerate() {
                assert!(
                    count > 1000,
                    "kind {kind} was served inline only {count} times"
                );
            }

            // With `fast_threshold` 0, as stress mode keeps it, an allocation the free list could
            // serve still reaches the runtime.
            jrt_gc_collect();
            let class = size_class_for(Alloc::Obj.total_size()).unwrap();
            assert!(!snapshot(class).0.is_null());
            let threshold = JRT_GC_ALLOC.fast_threshold.swap(0, Ordering::Relaxed);
            let slow_before = SLOW_CALLS.load(Ordering::Relaxed);
            run_inline(Alloc::Obj);
            assert_eq!(SLOW_CALLS.load(Ordering::Relaxed), slow_before + 1);
            JRT_GC_ALLOC
                .fast_threshold
                .store(threshold, Ordering::Relaxed);
        }
        brolga_rt::reset_runtime();
        drop(module);
    }

    #[test]
    fn inline_array_alloc_emits_const_runtime_and_fallback_shapes() {
        use crate::jrt_dialect::{JrtAllocArrayOp, JrtArrayStoreOp, JrtConstI32Op, JrtReturnOp};
        use pliron::{builtin::types::Signedness, identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let ptr_ty: TypeHandle = JrtPtrType::get(ctx).into();
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let (mut module, mut state) = make_test_object_module();

        // 1. Constant small length (`new int[8]`): compile-time size class, no size-class table
        //    lookup, no pending-exception load, single cold `jrt_alloc_array` with safepoint.
        let fn_ty1 = FunctionType::get(ctx, vec![ptr_ty], vec![ptr_ty]);
        let func1 = FuncOp::new(
            ctx,
            Identifier::try_from("alloc_arr_const_small").unwrap(),
            fn_ty1,
        );
        let bb1 = func1.get_entry_block(ctx);
        let live_arg1 = bb1.deref(ctx).get_argument(0);
        let k8 = JrtConstI32Op::new(ctx, 8);
        k8.get_operation().insert_at_back(bb1, ctx);
        let alloc1 = JrtAllocArrayOp::new(ctx, "jmeta_arr_int", k8.get_result(ctx), 4);
        alloc1.get_operation().insert_at_back(bb1, ctx);
        let printed = format!("{}", alloc1.get_operation().disp(ctx));
        assert!(
            printed.contains("builtin.string \"jmeta_arr_int\"[")
                && printed.contains("] elem_size builtin.integer <4: ui32>"),
            "unexpected jrt.alloc_array format: {printed}"
        );
        let k0 = JrtConstI32Op::new(ctx, 0);
        k0.get_operation().insert_at_back(bb1, ctx);
        let store1 = JrtArrayStoreOp::new(
            ctx,
            ElemKind::Ref,
            alloc1.get_result(ctx),
            k0.get_result(ctx),
            live_arg1,
        );
        store1.set_check_mode(ctx, true, true);
        store1.clear_type_check(ctx);
        store1.get_operation().insert_at_back(bb1, ctx);
        let ret1 = JrtReturnOp::new(ctx, Some(alloc1.get_result(ctx)));
        ret1.get_operation().insert_at_back(bb1, ctx);

        let (ir1, sp1, offs1) = compile_jrt_func(ctx, func1, &mut module, &mut state);
        assert!(state.runtime_funcs.contains_key("jrt_alloc_array"));
        assert_eq!(ir1.matches("call ").count(), 1, "{ir1}");
        assert_eq!(sp1.len(), 1, "slow-path call must emit a safepoint:\n{ir1}");
        assert!(!offs1.is_empty(), "live ref must be in slow-path stack map");
        assert!(
            ir1.contains(&format!("+{GC_ALLOC_BYTES_LIVE_OFFSET}"))
                && ir1.contains(&format!("+{GC_ALLOC_FAST_THRESHOLD_OFFSET}"))
                && ir1.contains(&format!("+{ARRAY_LENGTH_OFFSET}")),
            "constant-length array alloc must inline slab pop and header init:\n{ir1}"
        );
        assert!(
            !ir1.contains("uload8"),
            "constant-length array alloc must not index JRT_SIZE_CLASS_TABLE:\n{ir1}"
        );

        // 2. Constant negative length (`new int[-1]`): direct runtime call, no `JRT_GC_ALLOC`.
        let fn_ty2 = FunctionType::get(ctx, vec![], vec![ptr_ty]);
        let func2 = FuncOp::new(
            ctx,
            Identifier::try_from("alloc_arr_const_neg").unwrap(),
            fn_ty2,
        );
        let bb2 = func2.get_entry_block(ctx);
        let k_neg = JrtConstI32Op::new(ctx, -1);
        k_neg.get_operation().insert_at_back(bb2, ctx);
        let alloc2 = JrtAllocArrayOp::new(ctx, "jmeta_arr_int", k_neg.get_result(ctx), 4);
        alloc2.get_operation().insert_at_back(bb2, ctx);
        let ret2 = JrtReturnOp::new(ctx, Some(alloc2.get_result(ctx)));
        ret2.get_operation().insert_at_back(bb2, ctx);

        let (ir2, _, _) = compile_jrt_func(ctx, func2, &mut module, &mut state);
        assert_eq!(ir2.matches("call ").count(), 1, "{ir2}");
        assert!(
            !ir2.contains(&format!("+{GC_ALLOC_FAST_THRESHOLD_OFFSET}")),
            "negative constant length must bypass inline path:\n{ir2}"
        );

        // 3. Constant length above `INLINE_ARRAY_MAX_TOTAL_SIZE` (`new int[300]`): direct runtime call.
        let fn_ty3 = FunctionType::get(ctx, vec![], vec![ptr_ty]);
        let func3 = FuncOp::new(
            ctx,
            Identifier::try_from("alloc_arr_const_large").unwrap(),
            fn_ty3,
        );
        let bb3 = func3.get_entry_block(ctx);
        let k300 = JrtConstI32Op::new(ctx, 300);
        k300.get_operation().insert_at_back(bb3, ctx);
        let alloc3 = JrtAllocArrayOp::new(ctx, "jmeta_arr_int", k300.get_result(ctx), 4);
        alloc3.get_operation().insert_at_back(bb3, ctx);
        let ret3 = JrtReturnOp::new(ctx, Some(alloc3.get_result(ctx)));
        ret3.get_operation().insert_at_back(bb3, ctx);

        let (ir3, _, _) = compile_jrt_func(ctx, func3, &mut module, &mut state);
        assert_eq!(ir3.matches("call ").count(), 1, "{ir3}");
        assert!(
            !ir3.contains(&format!("+{GC_ALLOC_FAST_THRESHOLD_OFFSET}")),
            "constant length above inline bound must bypass inline path:\n{ir3}"
        );

        // 4. Runtime length (`new byte[n]`): single unsigned bound check, `JRT_SIZE_CLASS_TABLE`
        //    lookup (`uload8`), inline zeroing loop, cold `jrt_alloc_array` with safepoint +
        //    cold-only pending-exception check.
        let fn_ty4 = FunctionType::get(ctx, vec![i32_ty, ptr_ty], vec![ptr_ty]);
        let func4 = FuncOp::new(
            ctx,
            Identifier::try_from("alloc_arr_runtime").unwrap(),
            fn_ty4,
        );
        let bb4 = func4.get_entry_block(ctx);
        let len_arg = bb4.deref(ctx).get_argument(0);
        let live_arg4 = bb4.deref(ctx).get_argument(1);
        let alloc4 = JrtAllocArrayOp::new(ctx, "jmeta_arr_byte", len_arg, 1);
        alloc4.get_operation().insert_at_back(bb4, ctx);
        let k0_4 = JrtConstI32Op::new(ctx, 0);
        k0_4.get_operation().insert_at_back(bb4, ctx);
        let store4 = JrtArrayStoreOp::new(
            ctx,
            ElemKind::Ref,
            alloc4.get_result(ctx),
            k0_4.get_result(ctx),
            live_arg4,
        );
        store4.set_check_mode(ctx, true, true);
        store4.clear_type_check(ctx);
        store4.get_operation().insert_at_back(bb4, ctx);
        let ret4 = JrtReturnOp::new(ctx, Some(alloc4.get_result(ctx)));
        ret4.get_operation().insert_at_back(bb4, ctx);

        let (ir4, sp4, offs4) = compile_jrt_func(ctx, func4, &mut module, &mut state);
        assert_eq!(ir4.matches("call ").count(), 1, "{ir4}");
        assert_eq!(
            sp4.len(),
            1,
            "runtime slow-path call must emit a safepoint:\n{ir4}"
        );
        assert!(
            !offs4.is_empty(),
            "live ref must be in runtime slow-path stack map"
        );
        assert!(
            ir4.contains("uload8"),
            "runtime-length array alloc must look up JRT_SIZE_CLASS_TABLE:\n{ir4}"
        );
        assert!(
            ir4.contains(&format!("iconst.i32 {}", inline_array_max_len(1))),
            "runtime-length array alloc must bound-check against inline_array_max_len(1):\n{ir4}"
        );
        assert!(
            ir4.contains(&format!("+{GC_ALLOC_BYTES_LIVE_OFFSET}"))
                && ir4.contains(&format!("+{GC_ALLOC_FAST_THRESHOLD_OFFSET}"))
                && ir4.contains(&format!("+{ARRAY_LENGTH_OFFSET}")),
            "runtime-length array alloc must inline slab pop and header init:\n{ir4}"
        );
    }

    type MonitorFn = unsafe extern "C" fn(*mut JrtObjectHeader);

    /// JIT-compiles one `monitorenter` and one `monitorexit` as functions of an object, with
    /// `enter_slow` and `exit_slow` in place of the runtime's entry points.
    fn jit_monitor_ops(
        enter_slow: MonitorFn,
        exit_slow: MonitorFn,
    ) -> (JITModule, MonitorFn, MonitorFn) {
        use crate::jrt_dialect::{JrtMonitorEnterOp, JrtMonitorExitOp, JrtReturnOp};
        use pliron::{identifier::Identifier, op::Op};

        let ctx = &mut Context::new();
        let ptr_ty: TypeHandle = JrtPtrType::get(ctx).into();
        let mut jit_builder = JITBuilder::with_isa(
            build_jit_isa(VerifyCodegen::On).unwrap(),
            cranelift_module::default_libcall_names(),
        );
        brolga_rt::for_each_runtime_symbol(|name, ptr| {
            jit_builder.symbol(name, ptr);
        });
        jit_builder.symbol("jrt_monitor_enter", enter_slow as *const u8);
        jit_builder.symbol("jrt_monitor_exit", exit_slow as *const u8);
        let mut module = JITModule::new(jit_builder);
        let mut state = make_test_state(&mut module);
        let mut import = |name: &str| {
            Module::declare_data(&mut module, name, Linkage::Import, true, false).unwrap()
        };
        state.task_data = Some(emit::TaskData {
            current_thread: import("JRT_CURRENT_THREAD"),
            tag: import("JRT_MONITOR_TAG"),
            thin_locks: import("JRT_THIN_LOCKS"),
        });

        for (name, enter) in [("enter", true), ("exit", false)] {
            let fn_ty = FunctionType::get(ctx, vec![ptr_ty], vec![]);
            let f = FuncOp::new(ctx, Identifier::try_from(name).unwrap(), fn_ty);
            let bb = f.get_entry_block(ctx);
            let obj = bb.deref(ctx).get_argument(0);
            let op = if enter {
                JrtMonitorEnterOp::new(ctx, obj).get_operation()
            } else {
                JrtMonitorExitOp::new(ctx, obj).get_operation()
            };
            op.insert_at_back(bb, ctx);
            JrtReturnOp::new(ctx, None)
                .get_operation()
                .insert_at_back(bb, ctx);
            compile_jrt_func(ctx, f, &mut module, &mut state);
        }
        module.finalize_definitions().unwrap();
        let func = |name: &str| {
            let Some(cranelift_module::FuncOrDataId::Func(id)) = module.get_name(name) else {
                panic!("missing JIT function {name}");
            };
            // SAFETY: Both functions were compiled with `MonitorFn`'s C signature.
            unsafe {
                std::mem::transmute::<*const u8, MonitorFn>(module.get_finalized_function(id))
            }
        };
        let (enter, exit) = (func("enter"), func("exit"));
        (module, enter, exit)
    }

    /// The lock word in the header of `obj`.
    fn lock_word(obj: *mut JrtObjectHeader) -> *mut u32 {
        use brolga_rt::gc::GC_HEADER_WORD_OFFSET;

        obj.cast::<u8>()
            .wrapping_offset(GC_HEADER_WORD_OFFSET as isize)
            .cast()
    }

    /// Enters and exits one object at every depth up to one past `THIN_MAX`, first through the
    /// runtime alone and then through the compiled paths, and compares the header word and the
    /// thin-lock count after every step, with a collection between the steps. The compiled paths
    /// reach the runtime only to inflate and for the inflated lock.
    #[test]
    fn inline_monitor_paths_leave_the_word_as_the_runtime_does() {
        use brolga_rt::gc::{
            jrt_alloc_object, jrt_gc_collect, jrt_gc_init_stack_maps_v2, with_gc_roots,
        };
        use brolga_rt::tasks::{
            JRT_TASK_PATHS, JRT_THIN_LOCKS, THIN_MAX, jrt_monitor_enter, jrt_monitor_exit,
            jrt_set_task_runner,
        };
        use std::ptr;
        use std::sync::atomic::{AtomicUsize, Ordering};

        static ENTERS: AtomicUsize = AtomicUsize::new(0);
        static EXITS: AtomicUsize = AtomicUsize::new(0);
        unsafe extern "C" fn counted_enter(obj: *mut JrtObjectHeader) {
            ENTERS.fetch_add(1, Ordering::Relaxed);
            // SAFETY: Generated code passes the live object it was given.
            unsafe { jrt_monitor_enter(obj) }
        }
        unsafe extern "C" fn counted_exit(obj: *mut JrtObjectHeader) {
            EXITS.fetch_add(1, Ordering::Relaxed);
            // SAFETY: As above.
            unsafe { jrt_monitor_exit(obj) }
        }
        unsafe extern "C" fn no_runner(_: *mut JrtObjectHeader) {
            panic!("the test starts no task");
        }
        static META: ClassMeta = ClassMeta {
            name_ptr: b"T".as_ptr(),
            name_len: 1,
            instance_size: 16,
            flags: 0,
            elem_size: 0,
            ref_field_count: 0,
            ref_offsets: ptr::null(),
            super_meta: ptr::null(),
            vtable_len: 0,
            itable_len: 0,
            vtable: ptr::null(),
            itable: ptr::null(),
            euler_in: 1,
            euler_out: 1,
            component_meta: ptr::null(),
            elem_euler_in: 0,
            elem_euler_out: 0,
        };

        let (_module, enter, exit) = jit_monitor_ops(counted_enter, counted_exit);
        let _jit_guard = JIT_EXEC_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let run = |enter: MonitorFn, exit: MonitorFn| -> Vec<(u32, u32)> {
            brolga_rt::reset_runtime();
            // SAFETY: A null descriptor registers no tables.
            unsafe { jrt_gc_init_stack_maps_v2(ptr::null()) };
            // SAFETY: The test starts no task, so the runner is never called.
            unsafe { jrt_set_task_runner(no_runner as *const (), 0, &JRT_TASK_PATHS, 0, 0) };
            // SAFETY: `META` is a valid static `ClassMeta`.
            let obj = unsafe { jrt_alloc_object(&META) };
            let mut seen = Vec::new();
            with_gc_roots([obj], |_| {
                let mut step = |op: MonitorFn| {
                    // SAFETY: `obj` is rooted, and every exit follows an entry.
                    unsafe { op(obj) };
                    jrt_gc_collect();
                    // SAFETY: `obj` is a live object with a header.
                    let word = unsafe { lock_word(obj).read() };
                    seen.push((word, JRT_THIN_LOCKS.load(Ordering::Relaxed)));
                };
                for depth in 1..=THIN_MAX + 1 {
                    for op in [enter, exit] {
                        for _ in 0..depth {
                            step(op);
                        }
                    }
                }
            });
            seen
        };

        let runtime = run(jrt_monitor_enter, jrt_monitor_exit);
        let compiled = run(enter, exit);
        assert_eq!(compiled, runtime);
        assert_eq!(compiled.last(), Some(&(0, 0)));
        assert_eq!(
            ENTERS.load(Ordering::Relaxed),
            1,
            "only the inflating entry"
        );
        assert_eq!(
            EXITS.load(Ordering::Relaxed),
            THIN_MAX as usize + 1,
            "only the exits of the inflated lock"
        );
        brolga_rt::reset_runtime();
    }

    /// The compiled paths change a word only when it is unlocked or the running task's own thin
    /// word, over that task's words, other tasks' words, and every value around its tag, hashed
    /// and inflated words among them.
    #[test]
    fn inline_monitor_paths_take_only_the_task_s_own_thin_word() {
        use brolga_rt::tasks::{JRT_MONITOR_TAG, JRT_THIN_LOCKS, THIN_COUNT_SHIFT, THIN_MAX};
        use std::collections::BTreeSet;
        use std::sync::atomic::{AtomicUsize, Ordering};

        static SLOW: AtomicUsize = AtomicUsize::new(0);
        unsafe extern "C" fn slow(_: *mut JrtObjectHeader) {
            SLOW.fetch_add(1, Ordering::Relaxed);
        }

        let (_module, enter, exit) = jit_monitor_ops(slow, slow);
        let _jit_guard = JIT_EXEC_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        brolga_rt::reset_runtime();
        // A header and some payload, which the compiled paths read and write the word of.
        let mut slot = [0u64; 2];
        let obj = slot
            .as_mut_ptr()
            .cast::<u8>()
            .wrapping_add(GC_HEADER_SIZE)
            .cast::<JrtObjectHeader>();
        let last_id = (1 << 24) - 1;
        let one = 1 << THIN_COUNT_SHIFT;
        for me in [0, 1, 7, last_id] {
            let tag: u32 = me << 8 | one;
            let mut words = BTreeSet::from([0]);
            for owner in [0, me, me ^ 1, (me + 1) & last_id, last_id] {
                words.extend((1..=THIN_MAX).map(|count| owner << 8 | count << THIN_COUNT_SHIFT));
            }
            words.extend((0..=264u32).map(|k| tag.wrapping_add(k).wrapping_sub(4)));
            // Hashed words, and inflated words.
            words.extend([1, 2, tag >> 1, tag].map(|hash| 1 << 31 | hash << 1 | 1));
            words.extend([0, tag >> 1, (tag >> 1) + 1].map(|index| index << 1 | 1));
            for word in words {
                let own = word & 1 == 0 && word >> 8 == me && word & 0xff != 0;
                let count = (word & 0xff) >> THIN_COUNT_SHIFT;
                let entered = if word == 0 {
                    (tag, 6, 0)
                } else if own && count < THIN_MAX {
                    (word + one, 5, 0)
                } else {
                    (word, 5, 1)
                };
                let exited = if word == tag {
                    (0, 4, 0)
                } else if own {
                    (word - one, 5, 0)
                } else {
                    (word, 5, 1)
                };
                for (name, op, expected) in [("enter", enter, entered), ("exit", exit, exited)] {
                    JRT_MONITOR_TAG.store(tag, Ordering::Relaxed);
                    JRT_THIN_LOCKS.store(5, Ordering::Relaxed);
                    SLOW.store(0, Ordering::Relaxed);
                    // SAFETY: `slot` holds a header's word, and the slow path only counts.
                    unsafe {
                        lock_word(obj).write(word);
                        op(obj);
                    }
                    // SAFETY: As above.
                    let after = unsafe { lock_word(obj).read() };
                    assert_eq!(
                        (
                            after,
                            JRT_THIN_LOCKS.load(Ordering::Relaxed),
                            SLOW.load(Ordering::Relaxed)
                        ),
                        expected,
                        "{name} of {word:#x} by task {me}"
                    );
                }
            }
        }
        brolga_rt::reset_runtime();
    }

    /// `Thread.currentThread` is one load, and Cranelift must take a call between two of them as a
    /// write to the slot, or code would go on with the thread from before the call.
    #[test]
    fn the_current_thread_is_loaded_again_after_a_call() {
        use crate::jrt_dialect::{JrtCallRuntimeOp, JrtCurrentThreadOp, JrtReturnOp};
        use brolga_rt::tasks::JRT_CURRENT_THREAD;
        use pliron::{identifier::Identifier, op::Op};
        use std::ptr;
        use std::sync::atomic::{AtomicPtr, Ordering};

        static SEEN: AtomicPtr<JrtObjectHeader> = AtomicPtr::new(ptr::null_mut());
        /// Changes the slot, as a call that switches tasks does.
        unsafe extern "C" fn change(first: *mut JrtObjectHeader) {
            SEEN.store(first, Ordering::Relaxed);
            JRT_CURRENT_THREAD.store(ptr::without_provenance_mut(16), Ordering::Relaxed);
        }

        let _jit_guard = JIT_EXEC_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let ctx = &mut Context::new();
        let ptr_ty: TypeHandle = JrtPtrType::get(ctx).into();
        let mut jit_builder = JITBuilder::with_isa(
            build_jit_isa(VerifyCodegen::On).unwrap(),
            cranelift_module::default_libcall_names(),
        );
        brolga_rt::for_each_runtime_symbol(|name, ptr| {
            jit_builder.symbol(name, ptr);
        });
        jit_builder.symbol("jrt_set_current_thread", change as *const u8);
        let mut module = JITModule::new(jit_builder);
        let mut state = make_test_state(&mut module);
        let mut import = |name: &str| {
            Module::declare_data(&mut module, name, Linkage::Import, true, false).unwrap()
        };
        state.task_data = Some(emit::TaskData {
            current_thread: import("JRT_CURRENT_THREAD"),
            tag: import("JRT_MONITOR_TAG"),
            thin_locks: import("JRT_THIN_LOCKS"),
        });

        let fn_ty = FunctionType::get(ctx, vec![], vec![ptr_ty]);
        let f = FuncOp::new(ctx, Identifier::try_from("across").unwrap(), fn_ty);
        let bb = f.get_entry_block(ctx);
        let before = JrtCurrentThreadOp::new(ctx);
        before.get_operation().insert_at_back(bb, ctx);
        let first = before.get_result(ctx);
        JrtCallRuntimeOp::new(ctx, "jrt_set_current_thread", vec![first], None)
            .get_operation()
            .insert_at_back(bb, ctx);
        let after = JrtCurrentThreadOp::new(ctx);
        after.get_operation().insert_at_back(bb, ctx);
        let second = after.get_result(ctx);
        JrtReturnOp::new(ctx, Some(second))
            .get_operation()
            .insert_at_back(bb, ctx);
        compile_jrt_func(ctx, f, &mut module, &mut state);
        module.finalize_definitions().unwrap();
        let Some(cranelift_module::FuncOrDataId::Func(id)) = module.get_name("across") else {
            panic!("missing JIT function");
        };
        // SAFETY: The function takes nothing and returns a pointer, with C's convention.
        let across = unsafe {
            std::mem::transmute::<*const u8, extern "C" fn() -> *mut JrtObjectHeader>(
                module.get_finalized_function(id),
            )
        };

        JRT_CURRENT_THREAD.store(ptr::without_provenance_mut(8), Ordering::Relaxed);
        let got = across();
        assert_eq!(SEEN.load(Ordering::Relaxed).addr(), 8);
        assert_eq!(got.addr(), 16);
        brolga_rt::reset_runtime();
    }
}
