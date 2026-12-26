//! Tests a loop's bounds once, before it, and runs a copy of the loop without the checks.
//!
//! It runs after [`bounds_check`](super::bounds_check) and looks only at the accesses that pass
//! left checked. An innermost loop qualifies when it holds no call and its header compares the
//! counter, a local slot the loop only steps one way by constants, with a value the loop does
//! not change. An access qualifies when its index is the very value the header compared and its
//! array is defined outside the loop.
//!
//! On the way in, a chain of tests picks the copy when no qualifying access can fail, and the
//! loop as it was otherwise. Both run the same operations on the same local slots, so an
//! exception, a poll and the state left behind are the loop's own.
//!
//! - Counting up, while `i < n` or `i <= n`: `i >= 0` at entry, and each array is non-null with
//!   `n <= length` or `n < length`. A step `d > 1` also bounds `n`, so that `i + d` cannot wrap.
//! - Counting down, while `i >= b` or `i > b`: `b` keeps `i` non-negative, and each array is
//!   non-null with `i < length` at entry.
//!
//! The copy's accesses are marked `inbounds`, so trapping proof checks test each one.
//!
//! Bounds: the loops of a function are found once, before any is copied. Innermost loops share
//! no block, so each operation is copied at most once, and only in a loop of at most
//! [`MAX_VERSIONED_OPS`]. Past one dominator tree for each function with a checked access, the
//! work grows with the size of its innermost loops.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::java_dialect::{
    JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBinOp, JavaBinOpKind, JavaBrOp,
    JavaCCallOp, JavaCheckExceptionOp, JavaCmpPred, JavaCondBrOp, JavaConstIntOp, JavaConstNullOp,
    JavaICmpOp, JavaInvokeInterfaceOp, JavaInvokeSpecialOp, JavaInvokeStaticOp,
    JavaInvokeVirtualOp, JavaLocalLoadOp, JavaLocalStoreOp, JavaRefCmpOp,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, OneResultInterface, SingleBlockRegionInterface},
        ops::{FuncOp, ModuleOp},
        types::{IntegerType, Signedness},
    },
    context::{Context, Ptr},
    irbuild::{
        cloning::{IrMapping, clone_blocks_into},
        listener::DummyListener,
        rewriter::IRRewriter,
    },
    linked_list::{ContainsLinkedList, LinkedList},
    op::Op,
    operation::Operation,
    region::Region,
    r#type::Typed,
    value::{DefiningEntity, Value},
};

use crate::opt::{
    OpProvenance,
    bounds_check::{array_access, const_i32, negate_pred},
    decisions::DecisionLog,
    domtree::DomTree,
    func_has_op, locals_end,
    peel::{retarget, work},
    unwrap_upcast,
};

/// The most operations of one loop that is copied, counted as the inliner counts them.
pub const MAX_VERSIONED_OPS: usize = 200;

/// Gives every qualifying loop of `module` its copy without checks. Returns how many.
///
/// In the functions `widened` names, a planted fault: the tests allow one element past each
/// array.
pub fn run_loop_bounds(
    ctx: &mut Context,
    module: ModuleOp,
    widened: &[&str],
    provenance: &mut OpProvenance<'_>,
    log: &mut DecisionLog,
) -> usize {
    use pliron::builtin::op_interfaces::SymbolOpInterface;

    let funcs: Vec<FuncOp> = module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect();
    let mut versioned = 0;
    for func in funcs {
        let checked = func_has_op(ctx, func, |op| is_checked_access(ctx, op));
        if !checked {
            continue;
        }
        let dom = DomTree::build(ctx, func);
        let loops = dom.loops_by_header();
        if loops.is_empty() {
            continue;
        }
        let headers: FxHashSet<Ptr<BasicBlock>> = loops.iter().map(|&(header, _)| header).collect();
        let position: FxHashMap<Ptr<BasicBlock>, usize> = dom
            .rpo
            .iter()
            .enumerate()
            .map(|(index, &bb)| (bb, index))
            .collect();
        let widen = widened.contains(&func.get_symbol_name(ctx).to_string().as_str());
        // The first slot no local uses, found when the first loop needs one.
        let mut free_slot = None;
        for (header, body) in &loops {
            let innermost = body.iter().all(|bb| bb == header || !headers.contains(bb));
            if !innermost || *header == dom.entry {
                continue;
            }
            // Reverse postorder, so the copy's blocks come after those that define what they
            // read, in an order that does not depend on hashing.
            let mut blocks: Vec<Ptr<BasicBlock>> = body.iter().copied().collect();
            blocks.sort_unstable_by_key(|bb| position[bb]);
            let shape = Loop {
                header: *header,
                blocks: &blocks,
                body,
            };
            let Some(plan) = shape.plan(ctx, &dom) else {
                continue;
            };
            if !shape.spill_escapes(ctx, func, &mut free_slot) {
                continue;
            }
            shape.version(ctx, func, &plan, widen, provenance, log);
            versioned += 1;
        }
    }
    versioned
}

fn is_checked_access(ctx: &Context, op: Ptr<Operation>) -> bool {
    Operation::get_op::<JavaArrayGetOp>(op, ctx).is_some_and(|get| !get.is_inbounds(ctx))
        || Operation::get_op::<JavaArraySetOp>(op, ctx).is_some_and(|set| !set.is_inbounds(ctx))
}

fn is_call(ctx: &Context, op: Ptr<Operation>) -> bool {
    Operation::is_op::<JavaInvokeStaticOp>(op, ctx)
        || Operation::is_op::<JavaInvokeVirtualOp>(op, ctx)
        || Operation::is_op::<JavaInvokeSpecialOp>(op, ctx)
        || Operation::is_op::<JavaInvokeInterfaceOp>(op, ctx)
        || Operation::is_op::<JavaCCallOp>(op, ctx)
}

/// What the counter is compared with.
#[derive(Clone, Copy)]
enum Bound {
    /// A value defined outside the loop.
    Value(Value),
    Const(i32),
    /// The length of an array defined outside the loop.
    Length(Value),
}

/// What the tests before a loop have to establish.
struct Plan {
    /// The counter's slot.
    slot: u16,
    /// The counter as the header loads it.
    index: Value,
    /// The predicate that holds of the counter and the bound inside the loop.
    pred: JavaCmpPred,
    bound: Bound,
    /// The largest step, up or down.
    step: i32,
    /// The arrays of the qualifying accesses, each once, in the order the loop reaches them.
    arrays: Vec<Value>,
    accesses: Vec<Ptr<Operation>>,
}

/// One natural loop.
struct Loop<'a> {
    header: Ptr<BasicBlock>,
    /// The loop's blocks, header first.
    blocks: &'a [Ptr<BasicBlock>],
    body: &'a FxHashSet<Ptr<BasicBlock>>,
}

impl Loop<'_> {
    /// Whether `value` is computed in the loop.
    fn defines(&self, ctx: &Context, value: Value) -> bool {
        let block = match value.defining_entity() {
            DefiningEntity::Block(bb) => Some(bb),
            DefiningEntity::Op(op) => op.deref(ctx).get_parent_block(),
        };
        block.is_some_and(|bb| self.body.contains(&bb))
    }

    /// The tests and accesses of this loop, or `None` when it does not qualify.
    fn plan(&self, ctx: &Context, dom: &DomTree) -> Option<Plan> {
        if self.header.deref(ctx).arguments().next().is_some() || self.is_handler(ctx) {
            return None;
        }
        let term = self.header.deref(ctx).get_terminator(ctx)?;
        if !Operation::is_op::<JavaCondBrOp>(term, ctx) {
            return None;
        }
        let condition = term.deref(ctx).get_operand(0).defining_op()?;
        let cmp = Operation::get_op::<JavaICmpOp>(condition, ctx)?;
        let (on_true, on_false) = {
            let term = term.deref(ctx);
            (term.get_successor(0), term.get_successor(1))
        };
        let (inside, pred) = match (self.body.contains(&on_true), self.body.contains(&on_false)) {
            (true, false) => (on_true, cmp.pred(ctx)),
            (false, true) => (on_false, negate_pred(cmp.pred(ctx))),
            _ => return None,
        };
        if dom.preds(inside) != [self.header] {
            return None;
        }
        let lhs = condition.deref(ctx).get_operand(0);
        let rhs = condition.deref(ctx).get_operand(1);

        let size: usize = self.blocks.iter().map(|&bb| work(ctx, bb)).sum();
        if size > MAX_VERSIONED_OPS {
            return None;
        }
        let mut stored: FxHashMap<u16, Vec<(Ptr<BasicBlock>, Value)>> = FxHashMap::default();
        for &bb in self.blocks {
            for op in bb.deref(ctx).iter(ctx) {
                if is_call(ctx, op) {
                    return None;
                }
                if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op, ctx) {
                    stored
                        .entry(store.slot(ctx))
                        .or_default()
                        .push((bb, op.deref(ctx).get_operand(0)));
                }
            }
        }

        // The counter is the side the header loads from a slot that the loop writes.
        let counter = |value: Value| {
            let load = value.defining_op()?;
            if load.deref(ctx).get_parent_block() != Some(self.header) {
                return None;
            }
            let slot = Operation::get_op::<JavaLocalLoadOp>(load, ctx)?.slot(ctx);
            stored.contains_key(&slot).then_some(slot)
        };
        let (index, slot, other, pred) = match (counter(lhs), counter(rhs)) {
            (Some(slot), None) => (lhs, slot, rhs, pred),
            (None, Some(slot)) => (rhs, slot, lhs, mirror(pred)),
            _ => return None,
        };
        let up = match pred {
            JavaCmpPred::Lt | JavaCmpPred::Le => true,
            JavaCmpPred::Gt | JavaCmpPred::Ge => false,
            JavaCmpPred::Eq | JavaCmpPred::Ne => return None,
        };
        // Each store steps the value the header compared, so the slot moves one way from where it
        // was at entry, and a step from a value inside the bound does not wrap.
        let mut step = 0;
        for &(bb, value) in &stored[&slot] {
            let delta = step_from(ctx, value, index)?;
            if !dom.dominates(inside, bb) || delta == 0 || (delta > 0) != up {
                return None;
            }
            step = step.max(delta.checked_abs()?);
        }
        let bound = self.bound(ctx, other)?;

        let mut arrays: Vec<Value> = Vec::new();
        let mut accesses = Vec::new();
        for &bb in self.blocks {
            if !dom.dominates(inside, bb) {
                continue;
            }
            for op in bb.deref(ctx).iter(ctx) {
                let Some((arr, idx)) = array_access(ctx, op) else {
                    continue;
                };
                if idx != index || !is_checked_access(ctx, op) || self.defines(ctx, arr) {
                    continue;
                }
                if !arrays.contains(&arr) {
                    arrays.push(arr);
                }
                accesses.push(op);
            }
        }
        (!accesses.is_empty()).then_some(Plan {
            slot,
            index,
            pred,
            bound,
            step,
            arrays,
            accesses,
        })
    }

    fn bound(&self, ctx: &Context, value: Value) -> Option<Bound> {
        if let Some(c) = const_i32(ctx, value) {
            return Some(Bound::Const(c));
        }
        if !self.defines(ctx, value) {
            return Some(Bound::Value(value));
        }
        let length = value.defining_op()?;
        if !Operation::is_op::<JavaArrayLengthOp>(length, ctx) {
            return None;
        }
        let arr = unwrap_upcast(ctx, length.deref(ctx).get_operand(0));
        (!self.defines(ctx, arr)).then_some(Bound::Length(arr))
    }

    fn is_handler(&self, ctx: &Context) -> bool {
        self.header.preds(ctx).into_iter().any(|pred| {
            let term = pred
                .deref(ctx)
                .get_terminator(ctx)
                .expect("a predecessor ends in a terminator");
            Operation::is_op::<JavaCheckExceptionOp>(term, ctx)
                && term.deref(ctx).get_successor(1) == self.header
        })
    }

    /// A value of the loop that code outside it reads would have two definitions once the loop
    /// is copied. Stores each to a slot of its own where it is defined, and has every reader
    /// outside load it. Returns `false`, changing nothing, when one cannot be stored there.
    fn spill_escapes(&self, ctx: &mut Context, func: FuncOp, free: &mut Option<usize>) -> bool {
        let outside = |ctx: &Context, value: Value| {
            let mut users: Vec<Ptr<Operation>> = Vec::new();
            for used in value.uses(ctx) {
                let user = used.user_op();
                let inside = user
                    .deref(ctx)
                    .get_parent_block()
                    .is_some_and(|bb| self.body.contains(&bb));
                if !inside && !users.contains(&user) {
                    users.push(user);
                }
            }
            users
        };
        // Each escaping value, with the block whose front takes its store or the op it follows.
        let mut escapes = Vec::new();
        for &bb in self.blocks {
            let arguments: Vec<Value> = bb.deref(ctx).arguments().collect();
            for value in arguments {
                let users = outside(ctx, value);
                if !users.is_empty() {
                    escapes.push((value, None, bb, users));
                }
            }
            for op in bb.deref(ctx).iter(ctx) {
                for value in op.deref(ctx).results() {
                    let users = outside(ctx, value);
                    if users.is_empty() {
                        continue;
                    }
                    let covered = op
                        .deref(ctx)
                        .get_next()
                        .is_some_and(|n| Operation::is_op::<JavaCheckExceptionOp>(n, ctx));
                    if covered {
                        return false;
                    }
                    escapes.push((value, Some(op), bb, users));
                }
            }
        }
        if escapes.is_empty() {
            return true;
        }
        let mut slot = *free.get_or_insert_with(|| locals_end(ctx, func));
        // Two slots each, so a `long` or a `double` fits.
        if u16::try_from(slot + 2 * escapes.len()).is_err() {
            return false;
        }
        for (value, def, bb, users) in escapes {
            let here = u16::try_from(slot).expect("checked above");
            slot += 2;
            let store = JavaLocalStoreOp::new(ctx, here, value).get_operation();
            match def {
                Some(def) => store.insert_after(ctx, def),
                None => store.insert_at_front(bb, ctx),
            }
            let ty = value.get_type(ctx);
            for user in users {
                let operands: Vec<Value> = user.deref(ctx).operands().collect();
                for (index, operand) in operands.into_iter().enumerate() {
                    if operand == value {
                        let load = JavaLocalLoadOp::new(ctx, here, ty);
                        load.get_operation().insert_before(ctx, user);
                        let loaded = load.get_result(ctx);
                        Operation::replace_operand(user, ctx, index, loaded);
                    }
                }
            }
        }
        *free = Some(slot);
        true
    }

    /// Copies the loop, marks the plan's accesses in the copy, and puts the tests on the way in.
    fn version(
        &self,
        ctx: &mut Context,
        func: FuncOp,
        plan: &Plan,
        widen: bool,
        provenance: &mut OpProvenance<'_>,
        log: &mut DecisionLog,
    ) {
        let entering: Vec<Ptr<BasicBlock>> = self
            .header
            .preds(ctx)
            .into_iter()
            .filter(|pred| !self.body.contains(pred))
            .collect();
        let region = func.get_region(ctx);
        let mut mapping = IrMapping::new();
        let mut rewriter = IRRewriter::<DummyListener>::default();
        clone_blocks_into(self.blocks, region, ctx, &mut rewriter, &mut mapping);
        let copy_of = |op| {
            mapping
                .lookup_op(op)
                .expect("every op of the loop is copied")
        };
        for &bb in self.blocks {
            let ops: Vec<Ptr<Operation>> = bb.deref(ctx).iter(ctx).collect();
            for op in ops {
                let copy = copy_of(op);
                provenance.replace(op, copy);
                // The loop as it was is where findings stand; its copy is no place of its own.
                if log.is_on() {
                    log.peeled.insert(copy);
                }
            }
        }
        for &access in &plan.accesses {
            let copy = copy_of(access);
            if let Some(get) = Operation::get_op::<JavaArrayGetOp>(copy, ctx) {
                get.set_inbounds(ctx, true);
                get.set_nonnull(ctx, true);
            } else if let Some(set) = Operation::get_op::<JavaArraySetOp>(copy, ctx) {
                set.set_inbounds(ctx, true);
                set.set_nonnull(ctx, true);
            }
            // The check is tested once on the way to the copy, not on every iteration.
            log.bounds.remove(&access);
        }
        let copy_header = mapping
            .lookup_block(self.header)
            .expect("every block of the loop is copied");

        let slow = BasicBlock::new(ctx, None, vec![]);
        slow.insert_at_back(region, ctx);
        JavaBrOp::new(ctx, self.header, vec![])
            .get_operation()
            .insert_at_back(slow, ctx);
        let tests = self.tests(ctx, region, plan, widen, copy_header, slow);
        // A removed check that traps makes a call, which needs a place in a stack trace: the
        // first access the tests stand for.
        for op in &tests {
            provenance.replace(plan.accesses[0], *op);
        }
        let first = tests[0]
            .deref(ctx)
            .get_parent_block()
            .expect("a test stands in a block");
        let mut seen = FxHashSet::default();
        for pred in entering {
            if seen.insert(pred) {
                retarget(ctx, pred, self.header, first);
            }
        }
    }

    /// The chain of tests that goes to `fast` when all of them hold and to `slow` otherwise.
    /// Returns its operations, in order.
    fn tests(
        &self,
        ctx: &mut Context,
        region: Ptr<Region>,
        plan: &Plan,
        widen: bool,
        fast: Ptr<BasicBlock>,
        slow: Ptr<BasicBlock>,
    ) -> Vec<Ptr<Operation>> {
        let first = BasicBlock::new(ctx, None, vec![]);
        first.insert_at_back(region, ctx);
        let mut chain = Chain {
            at: first,
            region,
            slow,
            ops: Vec::new(),
        };
        let int = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let entry = JavaLocalLoadOp::new(ctx, plan.slot, plan.index.get_type(ctx));
        chain.push(ctx, entry.get_operation());
        let entry = entry.get_result(ctx);
        let up = matches!(plan.pred, JavaCmpPred::Lt | JavaCmpPred::Le);

        let bound = match plan.bound {
            Bound::Value(value) => value,
            Bound::Const(c) => chain.constant(ctx, c),
            Bound::Length(arr) => {
                chain.require_array(ctx, arr);
                chain.length(ctx, arr)
            }
        };
        if up {
            let zero = chain.constant(ctx, 0);
            chain.require(ctx, JavaCmpPred::Ge, entry, zero);
            if plan.step > 1 {
                let strict = i32::from(plan.pred == JavaCmpPred::Lt);
                let limit = chain.constant(ctx, i32::MAX - (plan.step - strict));
                chain.require(ctx, JavaCmpPred::Le, bound, limit);
            }
        } else {
            // `i >= b` needs `b >= 0`, and `i > b` needs `b >= -1`.
            let least = chain.constant(ctx, -i32::from(plan.pred == JavaCmpPred::Gt));
            chain.require(ctx, JavaCmpPred::Ge, bound, least);
        }
        // Up, the bound is held against each length; down, the counter's first value.
        let (mut reached, pred) = match plan.pred {
            JavaCmpPred::Lt => (bound, JavaCmpPred::Le),
            JavaCmpPred::Le => (bound, JavaCmpPred::Lt),
            _ => (entry, JavaCmpPred::Lt),
        };
        if widen {
            let one = chain.constant(ctx, 1);
            let less = JavaBinOp::new(ctx, JavaBinOpKind::Sub, reached, one, int);
            chain.push(ctx, less.get_operation());
            reached = less.get_result(ctx);
        }
        for &arr in &plan.arrays {
            chain.require_array(ctx, arr);
            let length = chain.length(ctx, arr);
            chain.require(ctx, pred, reached, length);
        }
        JavaBrOp::new(ctx, fast, vec![])
            .get_operation()
            .insert_at_back(chain.at, ctx);
        chain.ops
    }
}

/// A chain of blocks, each of which goes on only when its test holds.
struct Chain {
    at: Ptr<BasicBlock>,
    region: Ptr<Region>,
    slow: Ptr<BasicBlock>,
    /// The operations of the tests, without the branches.
    ops: Vec<Ptr<Operation>>,
}

impl Chain {
    fn push(&mut self, ctx: &Context, op: Ptr<Operation>) {
        op.insert_at_back(self.at, ctx);
        self.ops.push(op);
    }

    fn constant(&mut self, ctx: &mut Context, value: i32) -> Value {
        let op = JavaConstIntOp::new(ctx, value);
        self.push(ctx, op.get_operation());
        op.get_result(ctx)
    }

    /// The length of `arr`, which an earlier test showed non-null.
    fn length(&mut self, ctx: &mut Context, arr: Value) -> Value {
        let op = JavaArrayLengthOp::new(ctx, arr);
        op.set_nonnull(ctx, true);
        self.push(ctx, op.get_operation());
        op.get_result(ctx)
    }

    fn require(&mut self, ctx: &mut Context, pred: JavaCmpPred, lhs: Value, rhs: Value) {
        let cmp = JavaICmpOp::new(ctx, pred, lhs, rhs);
        self.push(ctx, cmp.get_operation());
        let holds = cmp.get_result(ctx);
        self.fork(ctx, holds);
    }

    fn require_array(&mut self, ctx: &mut Context, arr: Value) {
        let null = JavaConstNullOp::new(ctx);
        self.push(ctx, null.get_operation());
        let null = null.get_result(ctx);
        let cmp = JavaRefCmpOp::new(ctx, JavaCmpPred::Ne, arr, null);
        self.push(ctx, cmp.get_operation());
        let holds = cmp.get_result(ctx);
        self.fork(ctx, holds);
    }

    fn fork(&mut self, ctx: &mut Context, holds: Value) {
        let next = BasicBlock::new(ctx, None, vec![]);
        next.insert_at_back(self.region, ctx);
        JavaCondBrOp::new(ctx, holds, next, vec![], self.slow, vec![])
            .get_operation()
            .insert_at_back(self.at, ctx);
        self.at = next;
    }
}

/// The amount `value` adds to `from`, when it is `from + c`, `c + from` or `from - c`.
fn step_from(ctx: &Context, value: Value, from: Value) -> Option<i32> {
    let op = value.defining_op()?;
    let kind = Operation::get_op::<JavaBinOp>(op, ctx)?.kind(ctx);
    let lhs = op.deref(ctx).get_operand(0);
    let rhs = op.deref(ctx).get_operand(1);
    match kind {
        JavaBinOpKind::Add if lhs == from => const_i32(ctx, rhs),
        JavaBinOpKind::Add if rhs == from => const_i32(ctx, lhs),
        JavaBinOpKind::Sub if lhs == from => const_i32(ctx, rhs)?.checked_neg(),
        _ => None,
    }
}

/// The predicate that holds of `(b, a)` when `pred` holds of `(a, b)`.
fn mirror(pred: JavaCmpPred) -> JavaCmpPred {
    match pred {
        JavaCmpPred::Eq => JavaCmpPred::Eq,
        JavaCmpPred::Ne => JavaCmpPred::Ne,
        JavaCmpPred::Lt => JavaCmpPred::Gt,
        JavaCmpPred::Gt => JavaCmpPred::Lt,
        JavaCmpPred::Le => JavaCmpPred::Ge,
        JavaCmpPred::Ge => JavaCmpPred::Le,
    }
}
