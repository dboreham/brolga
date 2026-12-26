//! Where compiled code polls for a pending signal.
//!
//! A block that an edge enters backward in reverse postorder polls as it begins, and every cycle
//! has such a block. A handler's dispatch block polls after the op that reads the pending
//! exception, which every path into it must reach first. The exception to polling at the start is
//! a short loop proven to end, which polls once on the way in.
//! A signal therefore waits for at most one such loop, the straight-line code around it, and its
//! runtime calls. [`PASS_BUDGET`] says how long such a loop can take.
//!
//! A loop goes without a poll inside when all of these hold. Any other loop keeps its poll.
//!
//! - Every cycle in it goes through its header, so it holds no other loop.
//! - One pass through all of it fits [`PASS_BUDGET`], and nothing in it calls or allocates
//!   ([`cost`]).
//! - Every iteration passes a test that leaves the loop unless an `int` local `i` is on the near
//!   side of a bound.
//! - The loop has one store to `i`, which every iteration passes, of `i + c` or `i - c` for a
//!   constant `c`, where this iteration loaded `i`.
//! - The bound does not change inside the loop.
//! - `c` moves `i` toward the bound, and `i` reaches it before it can wrap around.

use brolga_frontend::java_dialect::{
    JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBinOp, JavaBinOpKind, JavaBrOp,
    JavaCatchExceptionOp, JavaCheckExceptionOp, JavaCmpPred, JavaCondBrOp, JavaConstDoubleOp,
    JavaConstFloatOp, JavaConstIntOp, JavaConstLongOp, JavaConstNullOp, JavaFieldFactCheckOp,
    JavaFieldValueFactCheckOp, JavaGetFieldOp, JavaGetStaticOp, JavaICmpOp, JavaInitClassCheckOp,
    JavaLoadCheckOp, JavaLocalLoadOp, JavaLocalStoreOp, JavaNonnullFoldCheckOp, JavaPutFieldOp,
    JavaPutStaticOp, JavaRefCmpOp, JavaRefType, JavaSwitchOp, JavaUnaryOp, JavaUnaryOpKind,
    JavaUpcastOp, JavaViewLoadOp, JavaViewStoreOp,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::types::IntegerType,
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    operation::Operation,
    r#type::Typed,
    value::Value,
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::opt::{
    bounds_check::{const_i32, negate_pred},
    domtree::DomTree,
};

type Blocks = FxHashSet<Ptr<BasicBlock>>;

/// The most the instructions of a loop may cost, added up over every branch, for the loop to go
/// without a poll inside. A quick instruction costs 1. A multiplication, a load from the heap,
/// floating-point arithmetic and a division by a constant cost [`SLOW`].
///
/// A division takes about three times that, and is priced low so that a loop with one, such as a
/// filter on `i % 3`, stays free of polls. A loop with a second one polls.
///
/// Such a loop runs at most 2^32 times. On an i9-13900HX the slowest bodies within the budget
/// finish in 9 to 12 seconds without a division and in up to 24 with one, while their data is in
/// the cache. A body whose loads miss the cache can take minutes.
const PASS_BUDGET: u32 = 13;

/// The cost of an instruction whose result takes about four cycles.
const SLOW: u32 = 4;

/// The blocks of one function that poll.
pub(crate) struct PollSites {
    /// Blocks that poll as they begin.
    at_start: Blocks,
    /// Blocks that poll as they end, on the way into a loop proven to end.
    at_end: Blocks,
}

impl PollSites {
    pub(crate) fn of(ctx: &Context, dom: &DomTree) -> Self {
        let proven: FxHashMap<_, _> = dom
            .loops_by_header()
            .into_iter()
            .filter(|(header, body)| Loop::new(ctx, dom, *header, body).ends())
            .collect();
        let in_proven: Blocks = proven.values().flatten().copied().collect();
        let mut sites = Self {
            at_start: Blocks::default(),
            at_end: Blocks::default(),
        };
        for &bb in dom.rpo.iter().filter(|&&bb| dom.closes_cycle(bb)) {
            let entries = proven.get(&bb).map(|body| {
                dom.preds(bb)
                    .iter()
                    .copied()
                    .filter(|p| !body.contains(p))
                    .collect::<Vec<_>>()
            });
            match entries {
                // A poll at the end of a block inside another such loop would run on each of
                // that loop's iterations, so a loop entered from one polls like any other.
                Some(entries) if entries.iter().all(|e| !in_proven.contains(e)) => {
                    sites.at_end.extend(entries);
                }
                _ => {
                    sites.at_start.insert(bb);
                }
            }
        }
        sites
    }

    /// Whether `bb` polls as it begins, because an edge enters it backward.
    pub(crate) fn starts(&self, bb: Ptr<BasicBlock>) -> bool {
        self.at_start.contains(&bb)
    }

    /// Whether `bb` polls as it ends, on the way into a loop proven to end.
    pub(crate) fn ends(&self, bb: Ptr<BasicBlock>) -> bool {
        self.at_end.contains(&bb)
    }

    /// The op of `bb` to poll before, if the block polls.
    pub(crate) fn before(&self, ctx: &Context, bb: Ptr<BasicBlock>) -> Option<Ptr<Operation>> {
        let block = bb.deref(ctx);
        if self.at_start.contains(&bb) {
            let head = block.get_head().expect("a block holds a terminator");
            // A handler's dispatch block begins by reading the pending exception, which every
            // path in must reach before anything else runs. The poll comes after that read.
            if Operation::is_op::<JavaCatchExceptionOp>(head, ctx) {
                return Some(
                    block
                        .iter(ctx)
                        .nth(1)
                        .expect("a dispatch block continues after reading the exception"),
                );
            }
            return Some(head);
        }
        if !self.at_end.contains(&bb) {
            return None;
        }
        let end = block.get_tail().expect("a block ends in a terminator");
        // An exception check stays right after the op it covers.
        if Operation::is_op::<JavaCheckExceptionOp>(end, ctx) {
            let ops: Vec<_> = block.iter(ctx).collect();
            return Some(ops[ops.len() - 2]);
        }
        Some(end)
    }
}

/// One natural loop under proof.
struct Loop<'a> {
    ctx: &'a Context,
    dom: &'a DomTree,
    header: Ptr<BasicBlock>,
    body: &'a Blocks,
    latches: Vec<Ptr<BasicBlock>>,
}

impl<'a> Loop<'a> {
    fn new(ctx: &'a Context, dom: &'a DomTree, header: Ptr<BasicBlock>, body: &'a Blocks) -> Self {
        let latches = dom
            .preds(header)
            .iter()
            .copied()
            .filter(|p| body.contains(p))
            .collect();
        Self {
            ctx,
            dom,
            header,
            body,
            latches,
        }
    }

    fn ends(&self) -> bool {
        self.has_one_cycle_point() && self.fits_the_budget() && self.has_counted_exit()
    }

    /// Whether the only backward edges within the loop, or into its header, are its own back
    /// edges.
    fn has_one_cycle_point(&self) -> bool {
        let enters_backward_from_outside = self
            .dom
            .preds(self.header)
            .iter()
            .any(|&p| !self.body.contains(&p) && self.dom.goes_backward(p, self.header));
        !enters_backward_from_outside
            && self.body.iter().all(|&bb| {
                bb.deref(self.ctx).succs(self.ctx).iter().all(|&to| {
                    to == self.header || !self.body.contains(&to) || !self.dom.goes_backward(bb, to)
                })
            })
    }

    fn fits_the_budget(&self) -> bool {
        let mut spent = 0;
        let mut divisions = 0;
        self.body.iter().all(|bb| {
            bb.deref(self.ctx).iter(self.ctx).all(|op| {
                divisions += u32::from(is_division(self.ctx, op));
                cost(self.ctx, op).is_some_and(|cost| {
                    spent += cost;
                    spent <= PASS_BUDGET && divisions <= 1
                })
            })
        })
    }

    fn every_iteration_passes(&self, bb: Ptr<BasicBlock>) -> bool {
        self.latches
            .iter()
            .all(|&latch| self.dom.dominates(bb, latch))
    }

    /// Whether some test that every iteration passes must fail in the end.
    fn has_counted_exit(&self) -> bool {
        self.body.iter().any(|&bb| {
            if !self.every_iteration_passes(bb) {
                return false;
            }
            let end = bb
                .deref(self.ctx)
                .get_tail()
                .expect("a block ends in a terminator");
            if !Operation::is_op::<JavaCondBrOp>(end, self.ctx) {
                return false;
            }
            let end = end.deref(self.ctx);
            let stays_if_true = self.body.contains(&end.get_successor(0));
            if stays_if_true == self.body.contains(&end.get_successor(1)) {
                return false;
            }
            let Some(compare) = end.get_operand(0).defining_op() else {
                return false;
            };
            let Some(icmp) = Operation::get_op::<JavaICmpOp>(compare, self.ctx) else {
                return false;
            };
            let pred = icmp.pred(self.ctx);
            let stays_while = if stays_if_true {
                pred
            } else {
                negate_pred(pred)
            };
            let lhs = compare.deref(self.ctx).get_operand(0);
            let rhs = compare.deref(self.ctx).get_operand(1);
            self.reaches(lhs, stays_while, rhs) || self.reaches(rhs, mirror(stays_while), lhs)
        })
    }

    /// Whether `counter stays_while bound` must become false.
    fn reaches(&self, counter: Value, stays_while: JavaCmpPred, bound: Value) -> bool {
        let Some(slot) = self.loaded_here(counter) else {
            return false;
        };
        if !self.is_invariant(bound) {
            return false;
        }
        let Some(step) = self.step(slot) else {
            return false;
        };
        let bound = const_i32(self.ctx, bound).map(i64::from);
        let (min, max) = (i64::from(i32::MIN), i64::from(i32::MAX));
        match stays_while {
            // The last value that stays is `bound - 1`, and one more step must not pass `max`.
            // A step of one never does.
            JavaCmpPred::Lt => {
                step > 0 && (step == 1 || bound.is_some_and(|b| b - 1 + step <= max))
            }
            JavaCmpPred::Le => step > 0 && bound.is_some_and(|b| b + step <= max),
            JavaCmpPred::Gt => {
                step < 0 && (step == -1 || bound.is_some_and(|b| b + 1 + step >= min))
            }
            JavaCmpPred::Ge => step < 0 && bound.is_some_and(|b| b + step >= min),
            // A step of one visits every value, the bound among them.
            JavaCmpPred::Ne => step.abs() == 1,
            JavaCmpPred::Eq => false,
        }
    }

    /// The slot `value` is a load of, when the load is inside the loop, so that each iteration
    /// loads it afresh.
    fn loaded_here(&self, value: Value) -> Option<u16> {
        let op = value.defining_op()?;
        let load = Operation::get_op::<JavaLocalLoadOp>(op, self.ctx)?;
        let block = op.deref(self.ctx).get_parent_block()?;
        self.body.contains(&block).then(|| load.slot(self.ctx))
    }

    /// What each iteration adds to `slot`, when its one store in the loop adds a constant and
    /// every iteration passes it.
    fn step(&self, slot: u16) -> Option<i64> {
        let mut stores = self.body.iter().flat_map(|&bb| {
            bb.deref(self.ctx)
                .iter(self.ctx)
                .filter(|&op| {
                    Operation::get_op::<JavaLocalStoreOp>(op, self.ctx)
                        .is_some_and(|store| store.slot(self.ctx) == slot)
                })
                .map(move |op| (bb, op))
        });
        let (block, store) = stores.next()?;
        if stores.next().is_some() || !self.every_iteration_passes(block) {
            return None;
        }
        let sum = store.deref(self.ctx).get_operand(0).defining_op()?;
        let kind = Operation::get_op::<JavaBinOp>(sum, self.ctx)?.kind(self.ctx);
        let lhs = sum.deref(self.ctx).get_operand(0);
        let rhs = sum.deref(self.ctx).get_operand(1);
        let is_counter = |v| self.loaded_here(v) == Some(slot);
        let step = match kind {
            JavaBinOpKind::Add if is_counter(lhs) => i64::from(const_i32(self.ctx, rhs)?),
            JavaBinOpKind::Add if is_counter(rhs) => i64::from(const_i32(self.ctx, lhs)?),
            JavaBinOpKind::Sub if is_counter(lhs) => -i64::from(const_i32(self.ctx, rhs)?),
            _ => return None,
        };
        (step != 0).then_some(step)
    }

    /// Whether `value` is the same on every iteration: a constant, a value from before the loop,
    /// a local the loop never stores, or the length of an array that is one of these.
    fn is_invariant(&self, value: Value) -> bool {
        if const_i32(self.ctx, value).is_some() {
            return true;
        }
        let Some(op) = value.defining_op() else {
            // A block argument.
            return value
                .defining_block()
                .is_some_and(|bb| !self.body.contains(&bb));
        };
        let block = op
            .deref(self.ctx)
            .get_parent_block()
            .expect("an op in use is in a block");
        if !self.body.contains(&block) {
            return true;
        }
        if let Some(load) = Operation::get_op::<JavaLocalLoadOp>(op, self.ctx) {
            let slot = load.slot(self.ctx);
            return !self.body.iter().any(|bb| {
                bb.deref(self.ctx).iter(self.ctx).any(|op| {
                    Operation::get_op::<JavaLocalStoreOp>(op, self.ctx)
                        .is_some_and(|store| store.slot(self.ctx) == slot)
                })
            });
        }
        Operation::is_op::<JavaArrayLengthOp>(op, self.ctx)
            && self.is_invariant(op.deref(self.ctx).get_operand(0))
    }
}

fn is_division(ctx: &Context, op: Ptr<Operation>) -> bool {
    Operation::get_op::<JavaBinOp>(op, ctx)
        .is_some_and(|binary| matches!(binary.kind(ctx), JavaBinOpKind::Div | JavaBinOpKind::Rem))
}

/// What `op` costs toward [`PASS_BUDGET`], or `None` if it keeps its loop's poll whatever else
/// the loop holds: it calls, allocates, or takes tens of cycles. An op that throws leaves the loop,
/// since catching the exception takes an op that is not listed. The list names what is allowed, so
/// a new op keeps its loop's poll.
fn cost(ctx: &Context, op: Ptr<Operation>) -> Option<u32> {
    macro_rules! is_one_of {
        ($($kind:ty),*) => {
            $(Operation::is_op::<$kind>(op, ctx))||*
        };
    }
    if let Some(binary) = Operation::get_op::<JavaBinOp>(op, ctx) {
        let divisor = op.deref(ctx).get_operand(1);
        return match binary.kind(ctx) {
            // By a constant `int` a division compiles to a multiplication. Any other takes tens
            // of cycles, or is a runtime call.
            JavaBinOpKind::Div | JavaBinOpKind::Rem => const_i32(ctx, divisor).map(|_| SLOW),
            JavaBinOpKind::Mul | JavaBinOpKind::MulHigh | JavaBinOpKind::UnsignedMulHigh => {
                Some(SLOW)
            }
            _ if divisor.get_type(ctx).deref(ctx).is::<IntegerType>() => Some(1),
            // Floating-point arithmetic and comparisons.
            _ => Some(SLOW),
        };
    }
    if let Some(unary) = Operation::get_op::<JavaUnaryOp>(op, ctx) {
        use JavaUnaryOpKind::*;
        return match unary.kind(ctx) {
            Neg | Abs | I2l | L2i | I2b | I2c | I2s | F2Bits | Bits2f | D2Bits | Bits2d => Some(1),
            I2f | I2d | L2f | L2d | F2d | D2f => Some(SLOW),
            // A square root is slow. A conversion to an integer is a runtime call, and a rounding
            // is one on a CPU without SSE4.1.
            Sqrt | F2i | F2l | D2i | D2l | Floor | Ceil | Rint => None,
        };
    }
    if Operation::is_op::<JavaArraySetOp>(op, ctx) {
        // Storing a reference can call the runtime to check the element type.
        let stored = op.deref(ctx).get_operand(2);
        return (!stored.get_type(ctx).deref(ctx).is::<JavaRefType>()).then_some(1);
    }
    if Operation::is_op::<JavaViewStoreOp>(op, ctx) {
        return Some(1);
    }
    if is_one_of!(
        JavaViewLoadOp,
        JavaGetFieldOp,
        JavaGetStaticOp,
        JavaArrayLengthOp,
        JavaArrayGetOp
    ) {
        return Some(SLOW);
    }
    if is_one_of!(
        JavaICmpOp,
        JavaRefCmpOp,
        JavaSwitchOp,
        JavaPutFieldOp,
        JavaPutStaticOp
    ) {
        return Some(1);
    }
    // Constants and locals live in registers. Branches and checks are predicted, and a check
    // costs nothing so that a build that trusts the proofs places polls the same way.
    is_one_of!(
        JavaConstIntOp,
        JavaConstLongOp,
        JavaConstFloatOp,
        JavaConstDoubleOp,
        JavaConstNullOp,
        JavaLocalLoadOp,
        JavaLocalStoreOp,
        JavaBrOp,
        JavaCondBrOp,
        JavaUpcastOp,
        JavaCheckExceptionOp,
        JavaNonnullFoldCheckOp,
        JavaInitClassCheckOp,
        JavaFieldFactCheckOp,
        JavaFieldValueFactCheckOp,
        JavaLoadCheckOp
    )
    .then_some(0)
}

/// The predicate that holds with the operands exchanged.
pub(crate) fn mirror(pred: JavaCmpPred) -> JavaCmpPred {
    match pred {
        JavaCmpPred::Eq => JavaCmpPred::Eq,
        JavaCmpPred::Ne => JavaCmpPred::Ne,
        JavaCmpPred::Lt => JavaCmpPred::Gt,
        JavaCmpPred::Gt => JavaCmpPred::Lt,
        JavaCmpPred::Le => JavaCmpPred::Ge,
        JavaCmpPred::Ge => JavaCmpPred::Le,
    }
}
