//! Turns a run of class `instanceof` tests on one object, as a pattern `switch` or an
//! `if`/`else if` chain makes, into one `jrt.class_switch`, which loads the object's class id
//! once. It runs on the lowered `jrt` program, where each test carries its class's id interval.
//! The tests keep their order, so cases whose classes share objects need no analysis.

use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{BranchOpInterface, OneRegionInterface, SingleBlockRegionInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::Op,
    operation::{Operation, verify_operation},
    value::Value,
};
use rustc_hash::FxHashSet;

use crate::{
    CompilerError,
    jrt_dialect::{
        CLASS_SWITCH_MAX_CASES, JrtBrOp, JrtClassSwitchOp, JrtCondBrOp, JrtConstI32Op, JrtICmpOp,
        JrtInstanceOfClassOp, JrtSwitchOp,
    },
    opt::check_exception::erase_unreachable_blocks,
};
use brolga_frontend::java_dialect::JavaCmpPred;

/// A single test has no load to share.
const MIN_CASES: usize = 2;

/// Replaces each run of class tests in `module` by a `jrt.class_switch`. Returns how many it
/// made. A block is skipped by one run at most, and a run holds at most
/// `CLASS_SWITCH_MAX_CASES` tests, so the pass is linear in the program.
pub(crate) fn run_class_switch(
    ctx: &mut Context,
    module: ModuleOp,
) -> Result<usize, CompilerError> {
    let funcs: Vec<FuncOp> = module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect();
    let mut made = 0;
    for func in funcs {
        let in_func = switch_func(ctx, func);
        if in_func > 0 {
            erase_unreachable_blocks(ctx, func);
            verify_operation(func.get_operation(), ctx)
                .map_err(|e| CompilerError::Verification(format!("after class switches: {e}")))?;
            made += in_func;
        }
    }
    Ok(made)
}

/// An edge of a `jrt.cond_br`.
#[derive(Clone)]
struct Edge {
    to: Ptr<BasicBlock>,
    args: Vec<Value>,
}

/// A block that ends by branching on a class test made in it.
struct Test {
    /// The op the branch reads: the test, or a comparison of its result with zero.
    condition: Ptr<Operation>,
    test: Ptr<Operation>,
    branch: Ptr<Operation>,
    object: Value,
    low: u32,
    high: u32,
    matched: Edge,
    failed: Edge,
}

fn edge(ctx: &Context, branch: JrtCondBrOp, index: usize) -> Edge {
    Edge {
        to: branch.get_operation().deref(ctx).get_successor(index),
        args: branch.successor_operands(ctx, index),
    }
}

fn cond_br(ctx: &Context, block: Ptr<BasicBlock>) -> Option<(JrtCondBrOp, Ptr<Operation>)> {
    let terminator = block.deref(ctx).get_terminator(ctx)?;
    let branch = Operation::get_op::<JrtCondBrOp>(terminator, ctx)?;
    let condition = terminator.deref(ctx).get_operand(0).defining_op()?;
    Some((branch, condition))
}

/// The `instanceof` a branch on `condition` asks, and whether the branch is taken when it fails,
/// as in javac's `instanceof; ifeq`.
fn asked(ctx: &Context, condition: Ptr<Operation>) -> Option<(Ptr<Operation>, bool)> {
    if Operation::is_op::<JrtInstanceOfClassOp>(condition, ctx) {
        return Some((condition, false));
    }
    let compare = Operation::get_op::<JrtICmpOp>(condition, ctx)?;
    let negated = match compare.pred(ctx) {
        JavaCmpPred::Eq => true,
        JavaCmpPred::Ne => false,
        _ => return None,
    };
    let [result, zero] = [0, 1].map(|i| condition.deref(ctx).get_operand(i));
    (const_i32(ctx, zero) == Some(0)).then_some((result.defining_op()?, negated))
}

fn class_test(ctx: &Context, block: Ptr<BasicBlock>) -> Option<Test> {
    let (branch, condition) = cond_br(ctx, block)?;
    let (made_by, negated) = asked(ctx, condition)?;
    let test = Operation::get_op::<JrtInstanceOfClassOp>(made_by, ctx)?;
    let (low, high) = (test.euler_in(ctx), test.euler_out(ctx));
    if made_by.deref(ctx).get_parent_block() != Some(block) {
        return None;
    }
    let [matched, failed] = if negated { [1, 0] } else { [0, 1] };
    Some(Test {
        condition,
        test: made_by,
        branch: branch.get_operation(),
        object: made_by.deref(ctx).get_operand(0),
        low,
        high,
        matched: edge(ctx, branch, matched),
        failed: edge(ctx, branch, failed),
    })
}

/// Whether skipping `block` changes nothing: it takes no arguments, holds only ops that neither
/// trap nor write, and nothing outside it uses what they make.
fn skippable(ctx: &Context, block: Ptr<BasicBlock>) -> bool {
    block.deref(ctx).get_num_arguments() == 0
        && block.deref(ctx).iter(ctx).all(|op| {
            let data = op.deref(ctx);
            if data.get_num_successors() > 0 {
                return true;
            }
            (Operation::is_op::<JrtConstI32Op>(op, ctx)
                || Operation::is_op::<JrtICmpOp>(op, ctx)
                || Operation::is_op::<JrtInstanceOfClassOp>(op, ctx))
                && data.results().all(|result| {
                    result
                        .uses(ctx)
                        .iter()
                        .all(|u| u.user_op().deref(ctx).get_parent_block() == Some(block))
                })
        })
}

/// Follows blocks that only jump on. `seen` bounds the walk and stops it at a cycle.
fn past_jumps(
    ctx: &Context,
    mut block: Ptr<BasicBlock>,
    seen: &mut FxHashSet<Ptr<BasicBlock>>,
) -> Option<Ptr<BasicBlock>> {
    loop {
        if !seen.insert(block) || block.deref(ctx).get_num_arguments() != 0 {
            return None;
        }
        let head = block.deref(ctx).get_head()?;
        let Some(jump) = Operation::get_op::<JrtBrOp>(head, ctx) else {
            return Some(block);
        };
        if head.deref(ctx).get_num_operands() != 0 {
            return Some(block);
        }
        block = jump.get_operation().deref(ctx).get_successor(0);
    }
}

/// `restart <= bound`, the test a pattern `switch` makes before each label.
struct Restart {
    restart: Value,
    bound: i32,
}

fn const_i32(ctx: &Context, value: Value) -> Option<i32> {
    let op = value.defining_op()?;
    Some(Operation::get_op::<JrtConstI32Op>(op, ctx)?.value(ctx))
}

fn restart_test(ctx: &Context, condition: Ptr<Operation>) -> Option<Restart> {
    let compare = Operation::get_op::<JrtICmpOp>(condition, ctx)?;
    if compare.pred(ctx) != JavaCmpPred::Le {
        return None;
    }
    let [restart, bound] = [0, 1].map(|i| condition.deref(ctx).get_operand(i));
    Some(Restart {
        restart,
        bound: const_i32(ctx, bound)?,
    })
}

/// The restart test that must have passed for control to be in `block`.
fn guarding_restart(ctx: &Context, block: Ptr<BasicBlock>) -> Option<Restart> {
    if block.num_preds(ctx) != 1 {
        return None;
    }
    let (branch, condition) = cond_br(ctx, block.get_pred(ctx, 0))?;
    let branch = branch.get_operation().deref(ctx);
    (branch.get_successor(0) == block && branch.get_successor(1) != block)
        .then(|| restart_test(ctx, condition))
        .flatten()
}

/// The run of tests starting at `head`, and the blocks it skips when switched. What the
/// head's only predecessor tested stays true of the restart index all along the run.
fn run_from(ctx: &Context, head: Ptr<BasicBlock>) -> Option<(Vec<Test>, Vec<Ptr<BasicBlock>>)> {
    let first = class_test(ctx, head)?;
    let known = guarding_restart(ctx, head);
    let object = first.object;
    let mut tests = vec![first];
    let mut skipped = Vec::new();
    let mut seen = FxHashSet::from_iter([head]);
    while tests.len() < CLASS_SWITCH_MAX_CASES {
        let last = tests.last().expect("a run holds its first test");
        if !last.failed.args.is_empty() {
            break;
        }
        let Some(mut block) = past_jumps(ctx, last.failed.to, &mut seen) else {
            break;
        };
        let mut restart_block = None;
        if let Some((branch, condition)) = cond_br(ctx, block)
            && let Some(test) = restart_test(ctx, condition)
        {
            // True by what is already known: the restart index is a constant at most the bound,
            // or at most a smaller bound.
            let holds = const_i32(ctx, test.restart).is_some_and(|r| r <= test.bound)
                || known
                    .as_ref()
                    .is_some_and(|k| k.restart == test.restart && k.bound <= test.bound);
            let passed = edge(ctx, branch, 0);
            if !holds || !skippable(ctx, block) || !passed.args.is_empty() {
                break;
            }
            restart_block = Some(block);
            let Some(next) = past_jumps(ctx, passed.to, &mut seen) else {
                break;
            };
            block = next;
        }
        let Some(next) = class_test(ctx, block) else {
            break;
        };
        if next.object != object || !skippable(ctx, block) {
            break;
        }
        skipped.extend(restart_block);
        skipped.push(block);
        tests.push(next);
    }
    // An edge out of the switch must not pass a value made in a block it skips.
    let skips = |value: &Value| {
        value
            .defining_op()
            .and_then(|op| op.deref(ctx).get_parent_block())
            .is_some_and(|block| skipped.contains(&block))
    };
    let leaks = tests
        .iter()
        .any(|t| t.matched.args.iter().any(skips) || t.failed.args.iter().any(skips));
    (tests.len() >= MIN_CASES && !leaks).then_some((tests, skipped))
}

fn switch_func(ctx: &mut Context, func: FuncOp) -> usize {
    let has_tests = |ctx: &Context| {
        func.get_region(ctx)
            .deref(ctx)
            .iter(ctx)
            .filter(|&bb| class_test(ctx, bb).is_some())
            .nth(MIN_CASES - 1)
            .is_some()
    };
    if !has_tests(ctx) {
        return 0;
    }
    // In reverse postorder a run's first test comes before its others.
    let mut order = Vec::new();
    let entry = func.get_entry_block(ctx);
    let mut visited = FxHashSet::from_iter([entry]);
    let mut stack = vec![(entry, entry.deref(ctx).succs(ctx), 0)];
    while let Some((block, succs, next)) = stack.last_mut() {
        if let Some(&succ) = succs.get(*next) {
            *next += 1;
            if visited.insert(succ) {
                stack.push((succ, succ.deref(ctx).succs(ctx), 0));
            }
        } else {
            order.push(*block);
            stack.pop();
        }
    }
    let mut taken = FxHashSet::default();
    let mut made = 0;
    for &head in order.iter().rev() {
        if taken.contains(&head) {
            continue;
        }
        let Some((tests, skipped)) = run_from(ctx, head) else {
            continue;
        };
        taken.extend(skipped);
        replace(ctx, head, &tests);
        made += 1;
    }
    made
}

/// Where control goes from `block` when all it does is hand a constant to a `switch` that only
/// switches on it, as a pattern `switch` hands javac's `tableswitch` the case's index. Going
/// straight there leaves one indirect jump where there would be two.
fn past_case_switch(ctx: &Context, block: Ptr<BasicBlock>) -> Option<Ptr<BasicBlock>> {
    let mut ops = block.deref(ctx).iter(ctx);
    let [constant, jump] = [ops.next()?, ops.next()?];
    let index = Operation::get_op::<JrtConstI32Op>(constant, ctx)?.value(ctx);
    Operation::get_op::<JrtBrOp>(jump, ctx)?;
    let passed = constant.deref(ctx).get_result(0);
    let jump = jump.deref(ctx);
    if jump.get_num_operands() != 1 || jump.get_operand(0) != passed {
        return None;
    }
    let join = jump.get_successor(0);
    let terminator = join.deref(ctx).get_head()?;
    let switch = Operation::get_op::<JrtSwitchOp>(terminator, ctx)?;
    if join.deref(ctx).get_num_arguments() != 1 {
        return None;
    }
    let key = join.deref(ctx).get_argument(0);
    let data = terminator.deref(ctx);
    // No case body may read the index or the constant, which the jump past both does not set.
    if data.get_num_operands() != 1
        || data.get_operand(0) != key
        || key.uses(ctx).len() != 1
        || passed.uses(ctx).len() != 1
    {
        return None;
    }
    let case = switch.case_keys(ctx).iter().position(|&k| k == index);
    Some(data.get_successor(case.map_or(0, |i| i + 1)))
}

/// The block an edge of the switch goes to: its target, or a jump that passes the arguments.
fn landing(ctx: &mut Context, after: Ptr<BasicBlock>, edge: Edge) -> Ptr<BasicBlock> {
    if edge.args.is_empty() {
        return edge.to;
    }
    let block = BasicBlock::new(ctx, None, vec![]);
    block.insert_after(ctx, after);
    let jump = JrtBrOp::new(ctx, edge.to, edge.args);
    jump.get_operation().insert_at_back(block, ctx);
    block
}

fn replace(ctx: &mut Context, head: Ptr<BasicBlock>, tests: &[Test]) {
    let first = &tests[0];
    let last = tests.last().expect("a run holds its first test");
    let default = landing(ctx, head, last.failed.clone());
    let cases: Vec<_> = tests
        .iter()
        .map(|t| {
            let target = landing(ctx, head, t.matched.clone());
            let target = past_case_switch(ctx, target).unwrap_or(target);
            ((t.low, t.high), target)
        })
        .collect();
    let switch = JrtClassSwitchOp::new(ctx, first.object, default, &cases);
    Operation::erase(first.branch, ctx);
    switch.get_operation().insert_at_back(head, ctx);
    for op in [first.condition, first.test] {
        let unused = |ctx: &Context| op.deref(ctx).results().all(|r| r.uses(ctx).is_empty());
        if unused(ctx) {
            Operation::erase(op, ctx);
            if op == first.test {
                break;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use pliron::{
        basic_block::BasicBlock,
        builtin::types::{FunctionType, IntegerType, Signedness},
        context::Context,
        op::Op,
        operation::verify_operation,
    };

    use super::*;
    use crate::jrt_dialect::{JrtConstNullOp, JrtPtrType, JrtReturnOp};

    /// Whether a switch over `intervals` verifies.
    fn verifies(intervals: &[(u32, u32)]) -> bool {
        let ctx = &mut Context::new();
        let block = BasicBlock::new(ctx, None, vec![]);
        let target = BasicBlock::new(ctx, None, vec![]);
        let ret = JrtReturnOp::new(ctx, None);
        ret.get_operation().insert_at_back(target, ctx);
        let null = JrtConstNullOp::new(ctx);
        null.get_operation().insert_at_back(block, ctx);
        let object = null.get_operation().deref(ctx).get_result(0);
        let cases: Vec<_> = intervals.iter().map(|&i| (i, target)).collect();
        let switch = JrtClassSwitchOp::new(ctx, object, target, &cases);
        switch.get_operation().insert_at_back(block, ctx);
        verify_operation(switch.get_operation(), ctx).is_ok()
    }

    #[test]
    fn the_verifier_requires_a_non_empty_interval_for_each_case() {
        assert!(verifies(&[(5, 5), (4, 7)]));
        assert!(!verifies(&[(5, 5), (7, 4)]));
        assert!(!verifies(&[]));
        assert!(!verifies(&vec![(3, 3); CLASS_SWITCH_MAX_CASES + 1]));
    }

    /// A function with a run of two class tests. The first case hands 7 to a `switch` that goes to an
    /// arm, and the arm returns that 7 when `arm_reads`, else 0. Returns whether the function still
    /// verifies with its run switched, and whether the case jumps past the `switch`.
    fn switched(arm_reads: bool) -> (bool, bool) {
        let ctx = &mut Context::new();
        let int = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let object = JrtPtrType::get(ctx).into();
        let signature = FunctionType::get(ctx, vec![object], vec![int]);
        let func = FuncOp::new(ctx, "f".try_into().expect("a name"), signature);
        let entry = func.get_entry_block(ctx);
        let object = entry.deref(ctx).get_argument(0);
        let region = func.get_region(ctx);
        let case = BasicBlock::new(ctx, None, vec![]);
        let join = BasicBlock::new(ctx, None, vec![int]);
        let arm = BasicBlock::new(ctx, None, vec![]);
        let second = BasicBlock::new(ctx, None, vec![]);
        let fallback = BasicBlock::new(ctx, None, vec![]);
        for block in [case, join, arm, second, fallback] {
            block.insert_at_back(region, ctx);
        }
        for (block, id, matched, failed) in
            [(entry, 3, case, second), (second, 4, fallback, fallback)]
        {
            let test = JrtInstanceOfClassOp::new(ctx, object, id, id).get_operation();
            test.insert_at_back(block, ctx);
            let holds = test.deref(ctx).get_result(0);
            JrtCondBrOp::new(ctx, holds, matched, vec![], failed, vec![])
                .get_operation()
                .insert_at_back(block, ctx);
        }
        let constant = |ctx: &mut Context, block, value| {
            let op = JrtConstI32Op::new(ctx, value).get_operation();
            op.insert_at_back(block, ctx);
            op.deref(ctx).get_result(0)
        };
        let seven = constant(ctx, case, 7);
        JrtBrOp::new(ctx, join, vec![seven])
            .get_operation()
            .insert_at_back(case, ctx);
        let key = join.deref(ctx).get_argument(0);
        JrtSwitchOp::new(ctx, key, arm, vec![], vec![])
            .get_operation()
            .insert_at_back(join, ctx);
        let returned = if arm_reads {
            seven
        } else {
            constant(ctx, arm, 0)
        };
        JrtReturnOp::new(ctx, Some(returned))
            .get_operation()
            .insert_at_back(arm, ctx);
        let zero = constant(ctx, fallback, 0);
        JrtReturnOp::new(ctx, Some(zero))
            .get_operation()
            .insert_at_back(fallback, ctx);
        verify_operation(func.get_operation(), ctx).expect("the function verifies as built");
        let past = past_case_switch(ctx, case).is_some();
        assert_eq!(switch_func(ctx, func), 1);
        erase_unreachable_blocks(ctx, func);
        (verify_operation(func.get_operation(), ctx).is_ok(), past)
    }

    #[test]
    fn a_case_jumps_past_its_switch_unless_the_arm_reads_the_index() {
        assert_eq!(switched(false), (true, true));
        assert_eq!(switched(true), (true, false));
    }
}
