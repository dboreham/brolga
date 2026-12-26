//! Loop and guarded array bounds-check elimination on the `java` dialect.
//!
//! A length test `i < a.length` proves a fact about the SSA values `i` and `a`, and only those.
//! The fact holds at every access its taken edge dominates, back edges included. Each value is
//! defined before the test, so a path that runs a definition again before the access would also
//! reach the access without passing the edge, which dominance rules out. Two loads of one local
//! slot are different values, since a store between them on any path can change the slot. Load
//! elimination merges loads of an unmodified slot into one value, so counted loops still match.
//!
//! Slots carry one fact of their own. A slot is non-negative when each of its stores writes a
//! non-negative constant, `c + 1` for such a constant below the largest `int` (what a peeled
//! first iteration leaves once load elimination knows the counter's first value), or `v + 1`,
//! where `v` is a load of that slot and a dominating test proves `v < a.length`, so the addition
//! cannot overflow. A load reads the last store on its
//! path, or zero where no store came first (Cranelift defines an unwritten variable as zero), so
//! by induction every load of the slot is non-negative.
//!
//! The lower bound has three more sources. A comparison with a constant `c` proves `i >= 0` on
//! the edge where it holds: `c < i` and `i > c` for `c >= -1`, `i >= c` and `c <= i` for `c >= 0`,
//! and the false edge holds the negated predicate. A mask `x & c` with a constant `c >= 0` is
//! non-negative whatever `x` holds, because its sign bit is the sign bit of `c`. A non-negative
//! constant index needs no proof.
//!
//! An access that completes has passed `0 <= index < array.length`, so a later access with the
//! same two values needs no test. The fact holds in the blocks the access dominates, except that
//! an access covered by a `java.check_exception` gives it to the normal successor only.
//!
//! An access proven in bounds is also marked non-null. Its array is either the result of a
//! `new` with a constant length, which is never null, or the value whose `length` the dominating
//! test read, which would have thrown before the edge if the array were null.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::java_dialect::{
    JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBinOp, JavaBinOpKind,
    JavaCheckExceptionOp, JavaCmpPred, JavaCondBrOp, JavaConstIntOp, JavaICmpOp, JavaLocalLoadOp,
    JavaLocalStoreOp, JavaNewArrayOp,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::SingleBlockRegionInterface,
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    operation::Operation,
    value::Value,
};

use crate::opt::{
    decisions::{BoundsBlocker, DecisionLog},
    domtree::DomTree,
    func_has_op, unwrap_upcast,
};

/// Marks `java.array_get` and `java.array_set` operations as `inbounds` when dominating loop
/// guards or constant allocation sizes statically prove `0 <= index < array.length`.
/// Returns the number of array bounds checks eliminated. Each access left checked is recorded in
/// `log` with the part of the proof that is missing.
pub fn run_bounds_check_elim(ctx: &mut Context, module: ModuleOp, log: &mut DecisionLog) -> usize {
    let top_ops: Vec<Ptr<Operation>> = module.get_body(ctx, 0).deref(ctx).iter(ctx).collect();
    let mut eliminated = 0;

    for op_ptr in top_ops {
        let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) else {
            continue;
        };
        eliminated += run_in_func(ctx, func, log);
    }

    eliminated
}

#[derive(Debug, Clone)]
enum GuardFact {
    /// Proves `idx_val < arr_val.length`.
    LtArrayLen { idx_val: Value, arr_val: Value },
    /// Proves `idx_val >= 0`.
    NonNeg { idx_val: Value },
}

fn run_in_func(ctx: &mut Context, func: FuncOp, log: &mut DecisionLog) -> usize {
    let unproven = func_has_op(ctx, func, |op| {
        Operation::get_op::<JavaArrayGetOp>(op, ctx).is_some_and(|get| !get.is_inbounds(ctx))
            || Operation::get_op::<JavaArraySetOp>(op, ctx).is_some_and(|set| !set.is_inbounds(ctx))
    });
    if !unproven {
        return 0;
    }
    let dom = DomTree::build(ctx, func);

    // Slots every store of which writes a non-negative value; see the module documentation.
    let stores_by_slot = collect_stores_by_slot(ctx, &dom);
    let mut nonneg_slots: FxHashSet<u16> = FxHashSet::default();

    let mut block_guards: FxHashMap<Ptr<BasicBlock>, Vec<GuardFact>> = FxHashMap::default();
    // An explicit stack, so a dominator tree of any depth fits.
    let mut stack = vec![(dom.entry, Vec::new())];
    while let Some((bb, incoming)) = stack.pop() {
        stack.extend(collect_dom_guards(
            ctx,
            &dom,
            bb,
            incoming,
            &mut block_guards,
        ));
    }

    for (&slot, stores) in &stores_by_slot {
        if stores.is_empty() {
            continue;
        }
        let all_safe = stores.iter().all(|&(bb, _op_ptr, rhs)| {
            if let Some(c) = const_i32(ctx, rhs) {
                return c >= 0;
            }
            if let Some(loaded) = slot_inc_by_one(ctx, slot, rhs) {
                // `loaded + 1` cannot overflow when a dominating test proves `loaded < length`.
                return block_guards.get(&bb).is_some_and(|guards| {
                    guards.iter().any(
                        |g| matches!(g, GuardFact::LtArrayLen { idx_val, .. } if *idx_val == loaded),
                    )
                });
            }
            is_constant_inc_by_one(ctx, rhs)
        });
        if all_safe {
            nonneg_slots.insert(slot);
        }
    }

    let checked_before = accesses_already_checked(ctx, &dom);
    let mut eliminated = 0;

    for &bb in &dom.rpo {
        let active_guards = block_guards.get(&bb).cloned().unwrap_or_default();
        let ops: Vec<Ptr<Operation>> = bb.deref(ctx).iter(ctx).collect();

        for op_ptr in ops {
            if let Some(get) = Operation::get_op::<JavaArrayGetOp>(op_ptr, ctx) {
                if get.is_inbounds(ctx) {
                    continue;
                }
                let arr = op_ptr.deref(ctx).get_operand(0);
                let idx = op_ptr.deref(ctx).get_operand(1);
                let proof = if checked_before.contains(&op_ptr) {
                    Ok(())
                } else {
                    inbounds_proof(ctx, arr, idx, &active_guards, &nonneg_slots)
                };
                match proof {
                    Ok(()) => {
                        get.set_inbounds(ctx, true);
                        get.set_nonnull(ctx, true);
                        eliminated += 1;
                    }
                    Err(missing) if log.is_on() => {
                        log.bounds(op_ptr, blocker(ctx, missing, idx, &stores_by_slot));
                    }
                    Err(_) => {}
                }
            } else if let Some(set) = Operation::get_op::<JavaArraySetOp>(op_ptr, ctx) {
                if set.is_inbounds(ctx) {
                    continue;
                }
                let arr = op_ptr.deref(ctx).get_operand(0);
                let idx = op_ptr.deref(ctx).get_operand(1);
                let proof = if checked_before.contains(&op_ptr) {
                    Ok(())
                } else {
                    inbounds_proof(ctx, arr, idx, &active_guards, &nonneg_slots)
                };
                match proof {
                    Ok(()) => {
                        set.set_inbounds(ctx, true);
                        set.set_nonnull(ctx, true);
                        eliminated += 1;
                    }
                    Err(missing) if log.is_on() => {
                        log.bounds(op_ptr, blocker(ctx, missing, idx, &stores_by_slot));
                    }
                    Err(_) => {}
                }
            }
        }
    }

    eliminated
}

/// The array and the index of `op`, when it is an array access.
pub(crate) fn array_access(ctx: &Context, op: Ptr<Operation>) -> Option<(Value, Value)> {
    if !Operation::is_op::<JavaArrayGetOp>(op, ctx) && !Operation::is_op::<JavaArraySetOp>(op, ctx)
    {
        return None;
    }
    let data = op.deref(ctx);
    Some((unwrap_upcast(ctx, data.get_operand(0)), data.get_operand(1)))
}

/// The accesses whose array and index an access on every path to them already used.
///
/// One walk of the dominator tree, with the pairs seen on the way down, so the work is linear in
/// the function.
fn accesses_already_checked(ctx: &Context, dom: &DomTree) -> FxHashSet<Ptr<Operation>> {
    enum Step {
        /// Visit a block, holding also the pair its dominator's covered access passed.
        Enter(Ptr<BasicBlock>, Option<(Value, Value)>),
        /// Forget the pairs added since `seen` held this many.
        Leave(usize),
    }
    let mut checked = FxHashSet::default();
    let mut passed: FxHashSet<(Value, Value)> = FxHashSet::default();
    let mut seen: Vec<(Value, Value)> = Vec::new();
    let mut stack = vec![Step::Enter(dom.entry, None)];
    while let Some(step) = stack.pop() {
        let (bb, incoming) = match step {
            Step::Enter(bb, incoming) => (bb, incoming),
            Step::Leave(len) => {
                for pair in seen.drain(len..) {
                    passed.remove(&pair);
                }
                continue;
            }
        };
        stack.push(Step::Leave(seen.len()));
        let mut add = |pair, passed: &mut FxHashSet<(Value, Value)>| {
            if passed.insert(pair) {
                seen.push(pair);
            }
        };
        if let Some(pair) = incoming {
            add(pair, &mut passed);
        }
        // The pair of an access whose failure goes to a handler this function has.
        let mut covered = None;
        let mut ops = bb.deref(ctx).iter(ctx).peekable();
        while let Some(op) = ops.next() {
            let Some((arr, idx)) = array_access(ctx, op) else {
                continue;
            };
            let pair = (arr, idx);
            if passed.contains(&pair) {
                checked.insert(op);
            } else if ops
                .peek()
                .is_some_and(|&n| Operation::is_op::<JavaCheckExceptionOp>(n, ctx))
            {
                covered = Some(pair);
            } else {
                add(pair, &mut passed);
            }
        }
        let normal = covered.map(|_| {
            let term = bb
                .deref(ctx)
                .get_terminator(ctx)
                .expect("a block ends in a terminator");
            (
                term.deref(ctx).get_successor(0),
                term.deref(ctx).get_successor(1),
            )
        });
        for &child in dom.children(bb) {
            // The normal successor holds the pair only when no other edge enters it.
            let pair = covered.filter(|_| {
                normal.is_some_and(|(next, handler)| {
                    child == next && next != handler && dom.preds(child).len() == 1
                })
            });
            stack.push(Step::Enter(child, pair));
        }
    }
    checked
}

/// Records the facts of the conditional branches that dominate `bb`, and returns each
/// dominator-tree child with the facts that hold on entry to it. A fact is about SSA values, so
/// nothing later invalidates it.
fn collect_dom_guards(
    ctx: &Context,
    dom: &DomTree,
    bb: Ptr<BasicBlock>,
    incoming: Vec<GuardFact>,
    out: &mut FxHashMap<Ptr<BasicBlock>, Vec<GuardFact>>,
) -> Vec<(Ptr<BasicBlock>, Vec<GuardFact>)> {
    out.insert(bb, incoming.clone());

    let term = bb.deref(ctx).get_terminator(ctx);
    let mut next = Vec::with_capacity(dom.children(bb).len());
    for &child in dom.children(bb) {
        let mut child_guards = incoming.clone();
        if dom.preds(child).len() == 1
            && dom.preds(child)[0] == bb
            && let Some(term_op) = term
            && Operation::is_op::<JavaCondBrOp>(term_op, ctx)
        {
            let true_bb = term_op.deref(ctx).get_successor(0);
            let false_bb = term_op.deref(ctx).get_successor(1);
            if true_bb != false_bb {
                let cond = term_op.deref(ctx).get_operand(0);
                let taken_true = child == true_bb;
                if let Some(fact) = extract_cmp_guard(ctx, cond, taken_true) {
                    child_guards.push(fact);
                }
            }
        }
        next.push((child, child_guards));
    }
    next
}

fn extract_cmp_guard(ctx: &Context, cond: Value, taken_true: bool) -> Option<GuardFact> {
    let cond_op = cond.defining_op()?;
    let cmp = Operation::get_op::<JavaICmpOp>(cond_op, ctx)?;
    let lhs = cond_op.deref(ctx).get_operand(0);
    let rhs = cond_op.deref(ctx).get_operand(1);
    let eff_pred = if taken_true {
        cmp.pred(ctx)
    } else {
        negate_pred(cmp.pred(ctx))
    };

    match eff_pred {
        JavaCmpPred::Lt => {
            if let Some(arr) = array_of_length_val(ctx, rhs) {
                return Some(GuardFact::LtArrayLen {
                    idx_val: lhs,
                    arr_val: unwrap_upcast(ctx, arr),
                });
            }
            if const_i32(ctx, lhs).is_some_and(|c| c >= -1) {
                return Some(GuardFact::NonNeg { idx_val: rhs });
            }
        }
        JavaCmpPred::Gt => {
            if let Some(arr) = array_of_length_val(ctx, lhs) {
                return Some(GuardFact::LtArrayLen {
                    idx_val: rhs,
                    arr_val: unwrap_upcast(ctx, arr),
                });
            }
            if const_i32(ctx, rhs).is_some_and(|c| c >= -1) {
                return Some(GuardFact::NonNeg { idx_val: lhs });
            }
        }
        JavaCmpPred::Ge => {
            if const_i32(ctx, rhs).is_some_and(|c| c >= 0) {
                return Some(GuardFact::NonNeg { idx_val: lhs });
            }
        }
        JavaCmpPred::Le if const_i32(ctx, lhs).is_some_and(|c| c >= 0) => {
            return Some(GuardFact::NonNeg { idx_val: rhs });
        }
        _ => {}
    }
    None
}

/// The half of `0 <= index < length` that `inbounds_proof` could not establish.
enum MissingBound {
    Upper,
    Lower,
}

/// The reason recorded for a missing bound. An index held in a local slot that some store
/// increments by one is a loop counter.
fn blocker(
    ctx: &Context,
    missing: MissingBound,
    idx: Value,
    stores_by_slot: &FxHashMap<u16, SlotStoreList>,
) -> BoundsBlocker {
    match missing {
        MissingBound::Lower => BoundsBlocker::NotProvenNonNegative,
        MissingBound::Upper => {
            let counter = local_slot_of(ctx, idx).is_some_and(|slot| {
                stores_by_slot.get(&slot).is_some_and(|stores| {
                    stores
                        .iter()
                        .any(|&(_, _, rhs)| slot_inc_by_one(ctx, slot, rhs).is_some())
                })
            });
            if counter {
                BoundsBlocker::CounterNotComparedWithLength
            } else {
                BoundsBlocker::NoLengthTest
            }
        }
    }
}

fn inbounds_proof(
    ctx: &Context,
    arr: Value,
    idx: Value,
    guards: &[GuardFact],
    nonneg_slots: &FxHashSet<u16>,
) -> Result<(), MissingBound> {
    let arr_u = unwrap_upcast(ctx, arr);

    // Case 1: constant index into a statically sized `newarray` / `anewarray`.
    if let Some(k) = const_i32(ctx, idx)
        && k >= 0
        && let Some(def_op) = arr_u.defining_op()
        && Operation::is_op::<JavaNewArrayOp>(def_op, ctx)
    {
        let len_val = def_op.deref(ctx).get_operand(0);
        if let Some(n) = const_i32(ctx, len_val)
            && k < n
        {
            return Ok(());
        }
    }

    // Case 2: a dominating `idx < arr.length` test on these values, and `idx >= 0`.
    let has_upper = guards.iter().any(|g| {
        matches!(g, GuardFact::LtArrayLen { idx_val, arr_val } if *idx_val == idx && *arr_val == arr_u)
    });

    if !has_upper {
        return Err(MissingBound::Upper);
    }

    let lower = const_i32(ctx, idx).is_some_and(|c| c >= 0)
        || local_slot_of(ctx, idx).is_some_and(|s| nonneg_slots.contains(&s))
        || is_nonneg_bitwise(ctx, idx)
        || guards
            .iter()
            .any(|g| matches!(g, GuardFact::NonNeg { idx_val } if *idx_val == idx));
    if lower {
        Ok(())
    } else {
        Err(MissingBound::Lower)
    }
}

type SlotStoreList = Vec<(Ptr<BasicBlock>, Ptr<Operation>, Value)>;

fn collect_stores_by_slot(ctx: &Context, dom: &DomTree) -> FxHashMap<u16, SlotStoreList> {
    let mut map: FxHashMap<u16, SlotStoreList> = FxHashMap::default();
    for &bb in &dom.rpo {
        for op_ptr in bb.deref(ctx).iter(ctx) {
            if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op_ptr, ctx) {
                let slot = store.slot(ctx);
                let rhs = op_ptr.deref(ctx).get_operand(0);
                map.entry(slot).or_default().push((bb, op_ptr, rhs));
            }
        }
    }
    map
}

/// The load of `slot` that `val` adds one to, when `val` is `load(slot) + 1`.
fn slot_inc_by_one(ctx: &Context, slot: u16, val: Value) -> Option<Value> {
    let op_ptr = val.defining_op()?;
    let bin = Operation::get_op::<JavaBinOp>(op_ptr, ctx)?;
    if bin.kind(ctx) != JavaBinOpKind::Add {
        return None;
    }
    let lhs = op_ptr.deref(ctx).get_operand(0);
    let rhs = op_ptr.deref(ctx).get_operand(1);
    if local_slot_of(ctx, lhs) == Some(slot) && const_i32(ctx, rhs) == Some(1) {
        Some(lhs)
    } else if local_slot_of(ctx, rhs) == Some(slot) && const_i32(ctx, lhs) == Some(1) {
        Some(rhs)
    } else {
        None
    }
}

/// Whether `val` is `c + 1` for a constant `c >= 0` that the addition does not overflow.
fn is_constant_inc_by_one(ctx: &Context, val: Value) -> bool {
    let Some(op_ptr) = val.defining_op() else {
        return false;
    };
    let Some(bin) = Operation::get_op::<JavaBinOp>(op_ptr, ctx) else {
        return false;
    };
    if bin.kind(ctx) != JavaBinOpKind::Add {
        return false;
    }
    let lhs = const_i32(ctx, op_ptr.deref(ctx).get_operand(0));
    let rhs = const_i32(ctx, op_ptr.deref(ctx).get_operand(1));
    matches!(
        (lhs, rhs),
        (Some(c), Some(1)) | (Some(1), Some(c)) if (0..i32::MAX).contains(&c)
    )
}

fn is_nonneg_bitwise(ctx: &Context, val: Value) -> bool {
    let Some(op_ptr) = val.defining_op() else {
        return false;
    };
    let Some(bin) = Operation::get_op::<JavaBinOp>(op_ptr, ctx) else {
        return false;
    };
    if bin.kind(ctx) != JavaBinOpKind::And {
        return false;
    }
    let lhs = op_ptr.deref(ctx).get_operand(0);
    let rhs = op_ptr.deref(ctx).get_operand(1);
    const_i32(ctx, lhs).is_some_and(|c| c >= 0) || const_i32(ctx, rhs).is_some_and(|c| c >= 0)
}

fn array_of_length_val(ctx: &Context, val: Value) -> Option<Value> {
    let op_ptr = val.defining_op()?;
    if Operation::is_op::<JavaArrayLengthOp>(op_ptr, ctx) {
        Some(op_ptr.deref(ctx).get_operand(0))
    } else {
        None
    }
}

fn local_slot_of(ctx: &Context, val: Value) -> Option<u16> {
    let op_ptr = val.defining_op()?;
    Operation::get_op::<JavaLocalLoadOp>(op_ptr, ctx).map(|l| l.slot(ctx))
}

pub(crate) fn const_i32(ctx: &Context, val: Value) -> Option<i32> {
    let op_ptr = val.defining_op()?;
    Operation::get_op::<JavaConstIntOp>(op_ptr, ctx).map(|c| c.value(ctx))
}

/// The predicate that holds when `pred` does not.
pub(crate) fn negate_pred(pred: JavaCmpPred) -> JavaCmpPred {
    match pred {
        JavaCmpPred::Eq => JavaCmpPred::Ne,
        JavaCmpPred::Ne => JavaCmpPred::Eq,
        JavaCmpPred::Lt => JavaCmpPred::Ge,
        JavaCmpPred::Ge => JavaCmpPred::Lt,
        JavaCmpPred::Gt => JavaCmpPred::Le,
        JavaCmpPred::Le => JavaCmpPred::Gt,
    }
}
