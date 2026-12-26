//! Keeps every `java.check_exception` where the rule on `JavaCheckExceptionOp` allows it, and
//! verifies the module after each pass that may move or erase ops.
//!
//! A pass that erases a covered op calls [`drop_covering_check`] before erasing it, and
//! [`erase_unreachable_blocks`] on each function where a check was dropped, because the handler
//! may have lost its last predecessor.

use std::fmt;

use brolga_frontend::java_dialect::{JavaBrOp, JavaCheckExceptionOp};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::{ContainsLinkedList, LinkedList},
    op::{Op, verify_op},
    operation::Operation,
};
use rustc_hash::FxHashSet;

use crate::{
    CompilerError,
    opt::{receiver_check, referent_check, view_check},
};

/// The step after which the module is verified, named in a verification error.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Pass {
    /// The monitor wrapping of synchronized methods.
    SyncMethods,
    /// Lifting, removal of unreachable methods and class initialization guard erasure.
    ClassInit,
    LocalPromote,
    Devirtualize,
    NullCheck,
    Inline,
    Peel,
    ConstantFields,
    /// Class initialization guard erasure after inlining and peeling.
    InlinedGuards,
    ScalarReplace,
    TypeCheck,
    /// The placement of signal polls.
    Polls,
    LoadElim,
    BoundsCheck,
    /// Loops copied without bounds checks.
    LoopBounds,
    /// The whole optimizer, when it verifies only at the end.
    All,
}

impl fmt::Display for Pass {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Pass::SyncMethods => "synchronized-method wrapping",
            Pass::ClassInit => "class initialization guard erasure",
            Pass::LocalPromote => "local promotion",
            Pass::Devirtualize => "devirtualization",
            Pass::NullCheck => "null check elimination",
            Pass::Inline => "inlining",
            Pass::Peel => "loop peeling",
            Pass::ConstantFields => "constant field loads",
            Pass::InlinedGuards => "class initialization guard erasure after inlining and peeling",
            Pass::ScalarReplace => "scalar replacement",
            Pass::TypeCheck => "type check elimination",
            Pass::Polls => "signal poll placement",
            Pass::LoadElim => "load elimination",
            Pass::BoundsCheck => "bounds check elimination",
            Pass::LoopBounds => "loop bounds versioning",
            Pass::All => "the optimizer (`--verify-each-pass` names the pass)",
        })
    }
}

/// Replaces the `java.check_exception` that covers `op`, if one does, with a `java.br` to its
/// normal successor. The caller erases `op`, or has replaced it with ops that cannot throw.
/// Returns whether a check was dropped, so the caller knows to erase unreachable blocks.
pub fn drop_covering_check(ctx: &mut Context, op: Ptr<Operation>) -> bool {
    let Some(check) = op
        .deref(ctx)
        .get_next()
        .filter(|&n| Operation::is_op::<JavaCheckExceptionOp>(n, ctx))
    else {
        return false;
    };
    let normal = check.deref(ctx).get_successor(0);
    let br = JavaBrOp::new(ctx, normal, vec![]);
    br.get_operation().insert_before(ctx, check);
    Operation::erase(check, ctx);
    true
}

/// Erases the blocks of `func` that its entry block cannot reach. Returns how many.
pub fn erase_unreachable_blocks(ctx: &mut Context, func: FuncOp) -> usize {
    let reachable = reachable_blocks(ctx, func);
    let dead: Vec<Ptr<BasicBlock>> = func
        .get_region(ctx)
        .deref(ctx)
        .iter(ctx)
        .filter(|bb| !reachable.contains(bb))
        .collect();

    // A value an unreachable block defines is used only in unreachable blocks, since its
    // definition dominates every use. Dropping all their uses first lets each erase in any order.
    for &bb in &dead {
        BasicBlock::drop_all_uses(bb, ctx);
    }
    for &bb in &dead {
        BasicBlock::erase(bb, ctx);
    }
    dead.len()
}

fn reachable_blocks(ctx: &Context, func: FuncOp) -> FxHashSet<Ptr<BasicBlock>> {
    let entry = func.get_entry_block(ctx);
    let mut seen = FxHashSet::from_iter([entry]);
    let mut work = vec![entry];
    while let Some(bb) = work.pop() {
        for succ in bb.deref(ctx).succs(ctx) {
            if seen.insert(succ) {
                work.push(succ);
            }
        }
    }
    seen
}

/// Verifies `module` after `pass`: pliron's checks, the `java.check_exception` rule, that every
/// block is reachable from its function's entry, that every interface call's receiver was
/// checked (see [`receiver_check`]), that every access of a `byte[]` view follows its bounds
/// check (see [`view_check`]), and that no branch on a program fact is left.
pub fn verify_after(ctx: &Context, module: ModuleOp, pass: Pass) -> Result<(), CompilerError> {
    let fail = |msg: String| CompilerError::Verification(format!("after {pass}: {msg}"));
    verify_op(&module, ctx).map_err(|e| fail(e.to_string()))?;
    for op in module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        let Some(func) = Operation::get_op::<FuncOp>(op, ctx) else {
            continue;
        };
        all_blocks_reachable(ctx, func).map_err(fail)?;
        receiver_check::verify(ctx, func).map_err(fail)?;
        referent_check::verify(ctx, func).map_err(fail)?;
        view_check::verify(ctx, func).map_err(fail)?;
        crate::program_facts::verify_folded(ctx, func).map_err(fail)?;
    }
    Ok(())
}

/// The view rule of [`verify_after`] alone (see [`view_check`]), for a build that runs no other
/// check of its end.
pub(crate) fn verify_views(
    ctx: &Context,
    module: ModuleOp,
    pass: Pass,
) -> Result<(), CompilerError> {
    for op in module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        if let Some(func) = Operation::get_op::<FuncOp>(op, ctx) {
            view_check::verify(ctx, func)
                .map_err(|msg| CompilerError::Verification(format!("after {pass}: {msg}")))?;
        }
    }
    Ok(())
}

/// Verifies `funcs`, the functions `pass` changed, as [`verify_after`] verifies a module.
pub fn verify_funcs_after(
    ctx: &Context,
    funcs: &[FuncOp],
    pass: Pass,
) -> Result<(), CompilerError> {
    let fail = |msg: String| CompilerError::Verification(format!("after {pass}: {msg}"));
    for &func in funcs {
        // Unreachable blocks first: pliron's dominance check would report them less directly.
        all_blocks_reachable(ctx, func).map_err(fail)?;
        verify_op(&func, ctx).map_err(|e| fail(e.to_string()))?;
        receiver_check::verify(ctx, func).map_err(fail)?;
        referent_check::verify(ctx, func).map_err(fail)?;
        view_check::verify(ctx, func).map_err(fail)?;
        crate::program_facts::verify_folded(ctx, func).map_err(fail)?;
    }
    Ok(())
}

fn all_blocks_reachable(ctx: &Context, func: FuncOp) -> Result<(), String> {
    let reachable = reachable_blocks(ctx, func);
    let blocks = func.get_region(ctx).deref(ctx).iter(ctx).count();
    if reachable.len() == blocks {
        Ok(())
    } else {
        Err(format!(
            "`{}` has blocks its entry cannot reach ({})",
            func.get_symbol_name(ctx),
            blocks - reachable.len()
        ))
    }
}

#[cfg(test)]
mod tests {
    use brolga_frontend::java_dialect::{
        JavaArrayLengthOp, JavaConstIntOp, JavaRefType, JavaReturnOp, JavaUnwindReturnOp,
    };
    use pliron::{
        builtin::{
            op_interfaces::OneResultInterface,
            types::{FunctionType, IntegerType, Signedness},
        },
        r#type::TypeHandle,
        value::Value,
    };

    use super::*;

    /// A module with one function `f(int[]) -> int` whose entry block holds the ops `body` makes,
    /// then a `java.check_exception` to a block returning the value `body` returns and to a
    /// handler block. Returns the module, the function and the handler.
    fn checked_function(
        ctx: &mut Context,
        body: impl FnOnce(&mut Context, Value) -> Vec<Ptr<Operation>>,
    ) -> (ModuleOp, FuncOp, Ptr<BasicBlock>) {
        let module = ModuleOp::new(ctx, "m".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let arr_ty: TypeHandle = JavaRefType::get(ctx, "[I".to_owned()).into();
        let fty = FunctionType::get(ctx, vec![arr_ty], vec![i32_ty]);
        let func = FuncOp::new(ctx, "f".try_into().unwrap(), fty);
        let entry = func.get_entry_block(ctx);
        let arr = entry.deref(ctx).get_argument(0);
        let region = func.get_region(ctx);

        let normal = BasicBlock::new(ctx, None, vec![]);
        normal.insert_at_back(region, ctx);
        let zero = JavaConstIntOp::new(ctx, 0);
        zero.get_operation().insert_at_back(normal, ctx);
        let ret = JavaReturnOp::new(ctx, Some(zero.get_result(ctx)));
        ret.get_operation().insert_at_back(normal, ctx);

        let handler = BasicBlock::new(ctx, None, vec![]);
        handler.insert_at_back(region, ctx);
        JavaUnwindReturnOp::new(ctx)
            .get_operation()
            .insert_at_back(handler, ctx);

        for op in body(ctx, arr) {
            op.insert_at_back(entry, ctx);
        }
        let check = JavaCheckExceptionOp::new(ctx, normal, handler);
        check.get_operation().insert_at_back(entry, ctx);
        module.append_operation(ctx, func.get_operation(), 0);
        (module, func, handler)
    }

    fn array_length(ctx: &mut Context, arr: Value) -> Vec<Ptr<Operation>> {
        vec![JavaArrayLengthOp::new(ctx, arr).get_operation()]
    }

    #[test]
    fn a_check_after_an_op_that_may_throw_verifies() {
        let ctx = &mut Context::new();
        let (module, _, _) = checked_function(ctx, array_length);
        verify_after(ctx, module, Pass::TypeCheck).unwrap();
    }

    #[test]
    fn a_check_after_an_op_that_cannot_throw_fails_and_names_the_pass() {
        let ctx = &mut Context::new();
        let (module, _, _) = checked_function(ctx, |ctx, _| {
            vec![JavaConstIntOp::new(ctx, 1).get_operation()]
        });
        let err = verify_after(ctx, module, Pass::TypeCheck)
            .unwrap_err()
            .to_string();
        assert!(err.contains("after type check elimination"), "{err}");
        assert!(err.contains("cannot throw"), "{err}");
    }

    #[test]
    fn a_check_that_starts_its_block_fails() {
        let ctx = &mut Context::new();
        let (module, _, _) = checked_function(ctx, |_, _| Vec::new());
        let err = verify_after(ctx, module, Pass::LoadElim)
            .unwrap_err()
            .to_string();
        assert!(err.contains("after load elimination"), "{err}");
        assert!(err.contains("first op of its block"), "{err}");
    }

    #[test]
    fn an_unreachable_handler_fails_until_erased() {
        let ctx = &mut Context::new();
        let (module, func, handler) = checked_function(ctx, array_length);
        let len = func
            .get_entry_block(ctx)
            .deref(ctx)
            .iter(ctx)
            .next()
            .unwrap();
        assert!(drop_covering_check(ctx, len));
        Operation::erase(len, ctx);
        assert!(!handler.has_pred(ctx));
        let err = verify_after(ctx, module, Pass::ScalarReplace)
            .unwrap_err()
            .to_string();
        assert!(err.contains("after scalar replacement"), "{err}");
        assert!(
            err.contains("`f` has blocks its entry cannot reach (1)"),
            "{err}"
        );

        assert_eq!(erase_unreachable_blocks(ctx, func), 1);
        verify_after(ctx, module, Pass::ScalarReplace).unwrap();
    }
}
