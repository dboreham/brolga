//! Verifies that compiled code tests the pending exception after every call that can set it.
//!
//! A call can set it when it calls Java, directly or through a vtable or itable, or calls a
//! runtime function whose spec says `MayThrow::Yes`. Every Java function can, because its
//! prologue may throw `StackOverflowError` and it may allocate. From such a call, the code
//! that follows must reach one of these before any other call, heap store, branch, trap or
//! return:
//! - a `brif` on `JRT_PENDING_EXCEPTION != 0`, whose load comes after the call and whose taken
//!   edge reaches one of the next two;
//! - a jump to the function's unwind exit, which returns with the exception still pending;
//! - a call to `jrt_get_pending_exception`, which starts every handler, so the path is a throw
//!   site jumping to its handler.
//!
//! Unconditional jumps are followed, because a throw site jumps to its handler. The check reads
//! the finished Cranelift function, not the flags codegen kept while emitting it, so an op that
//! forgets its test fails here.
//!
//! The C-ABI `main` is exempt. It tests after each startup step by calling
//! `jrt_check_startup_exception` or `jrt_check_uncaught_exception`, which end the process.

use cranelift_codegen::ir::{
    Block, ExternalName, FuncRef, Function, GlobalValueData, Inst, InstructionData, Opcode, Value,
    condcodes::IntCC, instructions::CallInfo,
};
use cranelift_module::{DataId, FuncId, ModuleRelocTarget};
use rustc_hash::FxHashSet;

/// The runtime function every handler starts with.
const GET_PENDING_EXCEPTION: &str = "jrt_get_pending_exception";

/// What the check needs to know about the functions a body calls.
pub(super) struct Callees<'a> {
    /// The symbol a module function is declared with.
    pub name_of: &'a dyn Fn(FuncId) -> String,
    /// Whether a symbol names a compiled Java function.
    pub is_java: &'a dyn Fn(&str) -> bool,
    /// The indirect calls to C. They set no pending exception: a callback that throws ends the
    /// program.
    pub c_calls: &'a FxHashSet<Inst>,
}

/// Panics, naming the call, when a call that can set the pending exception reaches another
/// call, a heap store or a return before the test.
pub(super) fn verify(
    symbol: &str,
    func: &Function,
    callees: &Callees<'_>,
    pending: DataId,
    unwind_exit: Block,
) {
    for block in func.layout.blocks() {
        for inst in func.layout.block_insts(block) {
            let callee = match func.dfg.insts[inst]
                .analyze_call(&func.dfg.value_lists, &func.dfg.exception_tables)
            {
                CallInfo::NotACall => continue,
                CallInfo::Indirect(..) if callees.c_calls.contains(&inst) => continue,
                CallInfo::Indirect(..) => "an indirect call".to_owned(),
                CallInfo::Direct(func_ref, _) => {
                    let callee = callee_name(func, callees, func_ref);
                    if !sets_pending(&callee, callees) {
                        continue;
                    }
                    callee
                }
                CallInfo::DirectWithSig(..) => {
                    panic!("{symbol}: a call with an overridden signature")
                }
            };
            if let Err(at) = tested_after(func, callees, inst, pending, unwind_exit) {
                panic!(
                    "{symbol}: {callee} can leave an exception pending, but `{}` comes before \
                     the test",
                    func.dfg.display_inst(at)
                );
            }
        }
    }
}

fn callee_name(func: &Function, callees: &Callees<'_>, func_ref: FuncRef) -> String {
    let ExternalName::User(name) = func.dfg.ext_funcs[func_ref].name else {
        panic!("a call to a function without a module name");
    };
    let user = &func.params.user_named_funcs()[name];
    let id = FuncId::from_name(&ModuleRelocTarget::User {
        namespace: user.namespace,
        index: user.index,
    });
    (callees.name_of)(id)
}

fn sets_pending(symbol: &str, callees: &Callees<'_>) -> bool {
    if (callees.is_java)(symbol) {
        return true;
    }
    let spec = brolga_rt::lookup_runtime_fn(symbol)
        .unwrap_or_else(|| panic!("a call to {symbol}, which is neither Java nor runtime"));
    spec.may_throw == brolga_rt::MayThrow::Yes
}

/// Walks forward from the call `call` to the test, the unwind exit or a handler. Returns the
/// instruction that comes first instead. A test counts only when its load comes after the call
/// and the edge taken on a pending exception reaches the unwind exit or a handler.
fn tested_after(
    func: &Function,
    callees: &Callees<'_>,
    call: Inst,
    pending: DataId,
    unwind_exit: Block,
) -> Result<(), Inst> {
    let mut visited = FxHashSet::default();
    let mut walked = FxHashSet::default();
    let mut next = func.layout.next_inst(call);
    while let Some(inst) = next {
        walked.insert(inst);
        let data = &func.dfg.insts[inst];
        match data {
            InstructionData::Jump { destination, .. } => {
                let target = destination.block(&func.dfg.value_lists);
                if target == unwind_exit {
                    return Ok(());
                }
                if !visited.insert(target) {
                    return Err(inst);
                }
                next = func.layout.first_inst(target);
                continue;
            }
            InstructionData::Brif { arg, blocks, .. }
                if pending_load(func, *arg, pending).is_some_and(|load| walked.contains(&load)) =>
            {
                let taken = blocks[0].block(&func.dfg.value_lists);
                return if reaches_handler(func, callees, taken, unwind_exit) {
                    Ok(())
                } else {
                    Err(inst)
                };
            }
            InstructionData::Call { func_ref, .. }
                if callee_name(func, callees, *func_ref) == GET_PENDING_EXCEPTION =>
            {
                return Ok(());
            }
            _ => {}
        }
        if stops_the_walk(func, data) {
            return Err(inst);
        }
        next = func.layout.next_inst(inst);
    }
    unreachable!("{}: a block without a terminator", func.name)
}

/// Whether `data` is a call, a branch, a trap, a return or a heap store: a point the walk may
/// not pass before the test.
fn stops_the_walk(func: &Function, data: &InstructionData) -> bool {
    let opcode = data.opcode();
    let heap_store = match *data {
        InstructionData::Store {
            args: [_, addr], ..
        } => !is_stack_addr(func, addr),
        _ => opcode.can_store(),
    };
    opcode.is_call()
        || opcode.is_branch()
        || opcode.is_return()
        || opcode.is_terminator()
        || heap_store
}

/// Whether the edge into `block`, taken when an exception is pending, leaves through the unwind
/// exit or calls `jrt_get_pending_exception` before any other call, branch, trap, return or
/// heap store. Unconditional jumps are followed.
fn reaches_handler(
    func: &Function,
    callees: &Callees<'_>,
    mut block: Block,
    unwind_exit: Block,
) -> bool {
    let mut visited = FxHashSet::default();
    'blocks: loop {
        if block == unwind_exit {
            return true;
        }
        if !visited.insert(block) {
            return false;
        }
        for inst in func.layout.block_insts(block) {
            let data = &func.dfg.insts[inst];
            match data {
                InstructionData::Jump { destination, .. } => {
                    block = destination.block(&func.dfg.value_lists);
                    continue 'blocks;
                }
                InstructionData::Call { func_ref, .. }
                    if callee_name(func, callees, *func_ref) == GET_PENDING_EXCEPTION =>
                {
                    return true;
                }
                _ => {}
            }
            if stops_the_walk(func, data) {
                return false;
            }
        }
        return false;
    }
}

fn defining(func: &Function, v: Value) -> Option<&InstructionData> {
    func.dfg.value_def(v).inst().map(|i| &func.dfg.insts[i])
}

/// Whether `addr` points into a stack slot, as the spills of values a stack map tracks do.
fn is_stack_addr(func: &Function, addr: Value) -> bool {
    matches!(
        defining(func, addr),
        Some(InstructionData::StackAddr {
            opcode: Opcode::StackAddr,
            ..
        })
    )
}

/// The load, when `cond` is `load(symbol_value(JRT_PENDING_EXCEPTION)) != 0`.
fn pending_load(func: &Function, cond: Value, pending: DataId) -> Option<Inst> {
    let defining_inst = |v: Value| func.dfg.value_def(v).inst();
    let &InstructionData::IntCompare {
        opcode: Opcode::Icmp,
        cond: IntCC::NotEqual,
        args: [arg, zero],
    } = defining(func, cond)?
    else {
        return None;
    };
    let &InstructionData::UnaryImm {
        opcode: Opcode::Iconst,
        imm,
    } = defining(func, zero)?
    else {
        return None;
    };
    if imm.bits() != 0 {
        return None;
    }
    let &InstructionData::Load {
        opcode: Opcode::Load,
        arg: addr,
        offset,
        ..
    } = defining(func, arg)?
    else {
        return None;
    };
    if i32::from(offset) != 0 {
        return None;
    }
    let &InstructionData::UnaryGlobalValue {
        opcode: Opcode::SymbolValue,
        global_value,
    } = defining(func, addr)?
    else {
        return None;
    };
    let GlobalValueData::Symbol {
        name: ExternalName::User(name),
        ..
    } = func.global_values[global_value]
    else {
        return None;
    };
    let user = &func.params.user_named_funcs()[name];
    (user.namespace == 1 && DataId::from_u32(user.index) == pending)
        .then(|| defining_inst(arg))
        .flatten()
}

#[cfg(test)]
mod tests {
    use super::*;
    use cranelift_codegen::ir::{
        ExtFuncData, InstBuilder, MemFlagsData, Signature, UserExternalName, UserFuncName,
        immediates::Imm64, types,
    };
    use cranelift_codegen::isa::{CallConv, TargetFrontendConfig};
    use cranelift_frontend::{FunctionBuilder, FunctionBuilderContext};
    use target_lexicon::PointerWidth;

    /// The module functions the test bodies call, by `FuncId`.
    const CALLEES: [&str; 3] = ["jm_callee", "jrt_nano_time", "jrt_get_pending_exception"];

    struct Refs {
        java: FuncRef,
        quiet: FuncRef,
        catch: FuncRef,
        unwind_exit: Block,
    }

    /// Builds a function whose entry block `body` fills, and runs the check on it.
    fn check(body: impl FnOnce(&mut FunctionBuilder, &Refs)) {
        let mut func = Function::with_name_signature(
            UserFuncName::default(),
            Signature::new(CallConv::SystemV),
        );
        let mut builder_ctx = FunctionBuilderContext::new();
        let mut b = FunctionBuilder::new(&mut func, &mut builder_ctx);
        let sig = b.import_signature(Signature::new(CallConv::SystemV));
        let mut import = |index: u32| {
            let name = b.func.declare_imported_user_function(UserExternalName {
                namespace: 0,
                index,
            });
            b.import_function(ExtFuncData {
                name: ExternalName::user(name),
                signature: sig,
                colocated: false,
                patchable: false,
            })
        };
        let (java, quiet, catch) = (import(0), import(1), import(2));
        let entry = b.create_block();
        let unwind_exit = b.create_block();
        b.switch_to_block(entry);
        body(
            &mut b,
            &Refs {
                java,
                quiet,
                catch,
                unwind_exit,
            },
        );
        b.switch_to_block(unwind_exit);
        b.ins().return_(&[]);
        b.seal_all_blocks();
        b.finalize(TargetFrontendConfig {
            default_call_conv: CallConv::SystemV,
            pointer_width: PointerWidth::U64,
            page_size_align_log2: 12,
        });

        let name_of = |id: FuncId| CALLEES[id.as_u32() as usize].to_owned();
        let is_java = |symbol: &str| symbol.starts_with("jm_");
        verify(
            "f",
            &func,
            &Callees {
                name_of: &name_of,
                is_java: &is_java,
                c_calls: &FxHashSet::default(),
            },
            DataId::from_u32(0),
            unwind_exit,
        );
    }

    /// `JRT_PENDING_EXCEPTION != 0`, loaded where the builder stands.
    fn pending_condition(b: &mut FunctionBuilder) -> Value {
        let name = b.func.declare_imported_user_function(UserExternalName {
            namespace: 1,
            index: 0,
        });
        let gv = b.create_global_value(GlobalValueData::Symbol {
            name: ExternalName::user(name),
            offset: Imm64::new(0),
            colocated: false,
            tls: false,
        });
        let addr = b.ins().symbol_value(types::I64, gv);
        let exc = b.ins().load(types::I64, MemFlagsData::trusted(), addr, 0);
        b.ins().icmp_imm_s(IntCC::NotEqual, exc, 0)
    }

    fn pending_test(b: &mut FunctionBuilder, unwind_exit: Block) {
        let pending = pending_condition(b);
        let cont = b.create_block();
        b.ins().brif(pending, unwind_exit, &[], cont, &[]);
        b.switch_to_block(cont);
    }

    #[test]
    fn a_test_after_the_call_passes() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            pending_test(b, r.unwind_exit);
            b.ins().call(r.quiet, &[]);
            b.ins().return_(&[]);
        });
    }

    #[test]
    fn a_test_whose_taken_edge_runs_a_handler_passes() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            let pending = pending_condition(b);
            let (handler, cont) = (b.create_block(), b.create_block());
            b.ins().brif(pending, handler, &[], cont, &[]);
            b.switch_to_block(handler);
            b.ins().call(r.catch, &[]);
            b.ins().return_(&[]);
            b.switch_to_block(cont);
            b.ins().return_(&[]);
        });
    }

    #[test]
    fn a_jump_to_the_unwind_exit_or_a_handler_passes() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            b.ins().jump(r.unwind_exit, &[]);
        });
        check(|b, r| {
            let handler = b.create_block();
            b.ins().call(r.java, &[]);
            b.ins().jump(handler, &[]);
            b.switch_to_block(handler);
            b.ins().call(r.catch, &[]);
            b.ins().return_(&[]);
        });
    }

    #[test]
    fn a_call_that_cannot_throw_needs_no_test() {
        check(|b, r| {
            b.ins().call(r.quiet, &[]);
            b.ins().return_(&[]);
        });
    }

    #[test]
    #[should_panic(expected = "jm_callee can leave an exception pending, but `call fn1()`")]
    fn another_call_before_the_test_fails() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            b.ins().call(r.quiet, &[]);
            pending_test(b, r.unwind_exit);
            b.ins().return_(&[]);
        });
    }

    #[test]
    #[should_panic(expected = "jm_callee can leave an exception pending, but `store")]
    fn a_heap_store_before_the_test_fails() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            let zero = b.ins().iconst(types::I64, 0);
            b.ins().store(MemFlagsData::trusted(), zero, zero, 0);
            pending_test(b, r.unwind_exit);
            b.ins().return_(&[]);
        });
    }

    #[test]
    #[should_panic(expected = "jm_callee can leave an exception pending, but `return`")]
    fn a_return_before_the_test_fails() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            b.ins().return_(&[]);
        });
    }

    #[test]
    #[should_panic(expected = "jm_callee can leave an exception pending, but `brif")]
    fn a_branch_on_something_else_fails() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            let flag = b.ins().iconst(types::I32, 1);
            let cont = b.create_block();
            b.ins().brif(flag, r.unwind_exit, &[], cont, &[]);
            b.switch_to_block(cont);
            b.ins().return_(&[]);
        });
    }

    #[test]
    #[should_panic(expected = "jm_callee can leave an exception pending, but `brif")]
    fn a_test_loaded_before_the_call_fails() {
        check(|b, r| {
            let pending = pending_condition(b);
            b.ins().call(r.java, &[]);
            let cont = b.create_block();
            b.ins().brif(pending, r.unwind_exit, &[], cont, &[]);
            b.switch_to_block(cont);
            b.ins().return_(&[]);
        });
    }

    #[test]
    #[should_panic(expected = "jm_callee can leave an exception pending, but `brif")]
    fn a_test_whose_taken_edge_continues_fails() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            let pending = pending_condition(b);
            let cont = b.create_block();
            // The exception is pending on the first edge, which carries on.
            b.ins().brif(pending, cont, &[], r.unwind_exit, &[]);
            b.switch_to_block(cont);
            b.ins().return_(&[]);
        });
    }

    #[test]
    #[should_panic(expected = "jm_callee can leave an exception pending, but `brif")]
    fn a_test_whose_taken_edge_calls_before_the_handler_fails() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            let pending = pending_condition(b);
            let (taken, cont) = (b.create_block(), b.create_block());
            b.ins().brif(pending, taken, &[], cont, &[]);
            b.switch_to_block(taken);
            b.ins().call(r.quiet, &[]);
            b.ins().call(r.catch, &[]);
            b.ins().return_(&[]);
            b.switch_to_block(cont);
            b.ins().return_(&[]);
        });
    }

    #[test]
    #[should_panic(expected = "jm_callee can leave an exception pending, but `trap")]
    fn a_trap_before_the_test_fails() {
        check(|b, r| {
            b.ins().call(r.java, &[]);
            b.ins()
                .trap(cranelift_codegen::ir::TrapCode::unwrap_user(1));
        });
    }
}
