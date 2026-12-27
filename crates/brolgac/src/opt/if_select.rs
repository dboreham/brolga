//! Turns a small `if` whose sides only compute integers into `jrt.select`: both sides run, and a
//! conditional move picks the values, so the processor guesses nothing. It runs on the lowered
//! `jrt` program, after every pass that learns from a branch.
//!
//! In a loop, a value that leads back to the condition that picks it, as a running maximum does,
//! stays behind its jump: such a guess is nearly always right, and lets the processor run ahead.

use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{BranchOpInterface, OneRegionInterface},
        ops::FuncOp,
        types::IntegerType,
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::{Op, op_cast},
    operation::Operation,
    r#type::{TypeHandle, Typed},
    value::Value,
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::{
    jrt_dialect::{
        JrtBinOp, JrtBrOp, JrtCondBrOp, JrtConstF32Op, JrtConstF64Op, JrtConstI32Op, JrtConstI64Op,
        JrtICmpOp, JrtLocalLoadOp, JrtLocalStoreOp, JrtPtrCmpOp, JrtSelectOp, JrtUnaryOp,
    },
    opt::domtree::DomTree,
};
use brolga_frontend::java_dialect::JavaBinOpKind;

/// The most operations one side may run for the other side's sake. Constants and reads and
/// writes of locals are not counted.
const MAX_SIDE_OPS: usize = 2;
/// The most values one `if` may pick.
const MAX_SELECTS: usize = 2;
/// The most blocks one side is made of.
const MAX_SIDE_BLOCKS: usize = 4;
/// The most values and blocks followed from the picked ones of one branch, and the most
/// operations read while following. Past either the jump stays.
const MAX_FOLLOWED: usize = 128;
const MAX_READ: usize = 2048;

/// The blocks reachable from the entry, each after its successors but for back edges, so an
/// inner `if` comes before the one around it.
fn post_order(ctx: &Context, func: FuncOp) -> Vec<Ptr<BasicBlock>> {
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
    order
}

/// Replaces what it can in `func`. Returns how many branches went, and whether anything in the
/// function changed. Each block is taken as a head once, a side holds a bounded number of
/// operations, and a bounded number of values is followed from each branch.
pub(super) fn select_in(ctx: &mut Context, func: FuncOp) -> (usize, bool) {
    let branches = func.get_region(ctx).deref(ctx).iter(ctx).any(|bb| {
        bb.deref(ctx)
            .get_tail()
            .is_some_and(|op| Operation::is_op::<JrtCondBrOp>(op, ctx))
    });
    if !branches {
        return (0, false);
    }
    // Found at the first branch that could go, before any has: most functions have none.
    let mut loops = None;
    let mut made = 0;
    let mut changed = false;
    for head in post_order(ctx, func) {
        changed |= pass_directly(ctx, head);
        if let Some(shape) = shape_of(ctx, head)
            && !loops
                .get_or_insert_with(|| Loops::of(ctx, func))
                .around(head)
                .is_some_and(|around| {
                    let cond = shape.cond(ctx, head);
                    waited_for(ctx, around, &shape, cond)
                })
        {
            replace(ctx, head, shape);
            made += 1;
        }
    }
    (made, changed || made > 0)
}

/// The loops of a function, and the smallest one each block is in. A block that goes takes its
/// place in a loop with it.
struct Loops {
    bodies: Vec<FxHashSet<Ptr<BasicBlock>>>,
    innermost: FxHashMap<Ptr<BasicBlock>, usize>,
}

impl Loops {
    fn of(ctx: &Context, func: FuncOp) -> Self {
        let mut bodies: Vec<_> = DomTree::build(ctx, func)
            .loops_by_header()
            .into_iter()
            .map(|(_, body)| body)
            .collect();
        bodies.sort_by_key(|body| std::cmp::Reverse(body.len()));
        let mut innermost = FxHashMap::default();
        for (index, body) in bodies.iter().enumerate() {
            for &block in body {
                innermost.insert(block, index);
            }
        }
        Self { bodies, innermost }
    }

    fn around(&self, block: Ptr<BasicBlock>) -> Option<&FxHashSet<Ptr<BasicBlock>>> {
        self.innermost.get(&block).map(|&index| &self.bodies[index])
    }
}

/// Uses the arguments a branch in `head` passes to a block that only it enters in place of that
/// block's parameters, as javac's stack at a `?:` makes. So too for the jumps that follow.
/// Returns whether it changed anything.
fn pass_directly(ctx: &mut Context, head: Ptr<BasicBlock>) -> bool {
    let Some(tail) = head.deref(ctx).get_tail() else {
        return false;
    };
    let Some(branch) = Operation::get_op::<JrtCondBrOp>(tail, ctx) else {
        return false;
    };
    let cond = tail.deref(ctx).get_operand(0);
    let targets = [0, 1].map(|index| tail.deref(ctx).get_successor(index));
    let mut args = [0, 1].map(|index| branch.successor_operands(ctx, index));
    let mut changed = false;
    for (&target, args) in targets.iter().zip(&mut args) {
        if target != head && target.num_preds(ctx) == 1 && !args.is_empty() {
            replace_params(ctx, target, args);
            args.clear();
            changed = true;
        }
    }
    if changed {
        let [yes, no] = args;
        let new = JrtCondBrOp::new(ctx, cond, targets[0], yes, targets[1], no).get_operation();
        new.insert_before(ctx, tail);
        Operation::erase(tail, ctx);
    }
    for target in targets {
        let mut block = target;
        for _ in 0..MAX_SIDE_BLOCKS {
            if block == head || block.num_preds(ctx) != 1 {
                break;
            }
            let Some(tail) = block.deref(ctx).get_tail() else {
                break;
            };
            if !Operation::is_op::<JrtBrOp>(tail, ctx) {
                break;
            }
            let next = tail.deref(ctx).get_successor(0);
            let passed: Vec<Value> = tail.deref(ctx).operands().collect();
            if next != head && next.num_preds(ctx) == 1 && !passed.is_empty() {
                replace_params(ctx, next, &passed);
                let jump = JrtBrOp::new(ctx, next, vec![]).get_operation();
                jump.insert_before(ctx, tail);
                Operation::erase(tail, ctx);
                changed = true;
            }
            block = next;
        }
    }
    changed
}

/// Replaces the parameters of `block` by `values` and removes them.
fn replace_params(ctx: &mut Context, block: Ptr<BasicBlock>, values: &[Value]) {
    for (index, value) in values.iter().enumerate().rev() {
        let param = block.deref(ctx).get_argument(index);
        param.replace_all_uses_with(ctx, value);
        BasicBlock::remove_argument(block, ctx, index);
    }
}

/// Whether running `op` when the program would not have changes nothing and costs about a cycle:
/// it cannot trap, throw, call or touch memory. A multiplication stays out, as a value that runs
/// around a loop would wait for it every time.
fn harmless(ctx: &Context, op: Ptr<Operation>) -> bool {
    if let Some(binary) = Operation::get_op::<JrtBinOp>(op, ctx) {
        return matches!(
            binary.kind(ctx),
            JavaBinOpKind::Add
                | JavaBinOpKind::Sub
                | JavaBinOpKind::And
                | JavaBinOpKind::Or
                | JavaBinOpKind::Xor
                | JavaBinOpKind::Shl
                | JavaBinOpKind::Shr
                | JavaBinOpKind::Ushr
                | JavaBinOpKind::Lcmp
                | JavaBinOpKind::Fcmpl
                | JavaBinOpKind::Fcmpg
                | JavaBinOpKind::Dcmpl
                | JavaBinOpKind::Dcmpg
        ) && is_integer(ctx, op.deref(ctx).get_result(0));
    }
    if Operation::is_op::<JrtUnaryOp>(op, ctx) {
        // Every conversion costs a few cycles at most, and none traps.
        return is_integer(ctx, op.deref(ctx).get_result(0));
    }
    is_constant(ctx, op)
        || Operation::is_op::<JrtICmpOp>(op, ctx)
        || Operation::is_op::<JrtPtrCmpOp>(op, ctx)
        || Operation::is_op::<JrtSelectOp>(op, ctx)
}

fn is_constant(ctx: &Context, op: Ptr<Operation>) -> bool {
    Operation::is_op::<JrtConstI32Op>(op, ctx)
        || Operation::is_op::<JrtConstI64Op>(op, ctx)
        || Operation::is_op::<JrtConstF32Op>(op, ctx)
        || Operation::is_op::<JrtConstF64Op>(op, ctx)
}

/// Whether `value` goes in a general register. A reference stays out, for the stack maps, and a
/// floating-point number, whose `select` x86-64 emits as a jump.
fn is_integer(ctx: &Context, value: Value) -> bool {
    value.get_type(ctx).deref(ctx).is::<IntegerType>()
}

/// A local of the method as codegen keeps it: a slot holds one variable for each width of
/// integer, whatever its sign. A reference and a floating-point number have width 0 here, and no
/// side writes one.
type Local = (u16, u32);

fn local_of(ctx: &Context, slot: u16, value: Value) -> Local {
    let ty = value.get_type(ctx);
    let width = ty
        .deref(ctx)
        .downcast_ref::<IntegerType>()
        .map(IntegerType::width);
    (slot, width.unwrap_or(0))
}

fn local_load(ctx: &Context, op: Ptr<Operation>) -> Option<Local> {
    let load = Operation::get_op::<JrtLocalLoadOp>(op, ctx)?;
    Some(local_of(ctx, load.slot(ctx), op.deref(ctx).get_result(0)))
}

fn local_store(ctx: &Context, op: Ptr<Operation>) -> Option<(Local, Value)> {
    let store = Operation::get_op::<JrtLocalStoreOp>(op, ctx)?;
    let value = op.deref(ctx).get_operand(0);
    Some((local_of(ctx, store.slot(ctx), value), value))
}

/// One way of a branch, up to where the two ways may meet.
struct Way {
    /// The blocks that run only this way.
    blocks: Vec<Ptr<BasicBlock>>,
    /// Where it arrives and what it passes there.
    to: Ptr<BasicBlock>,
    args: Vec<Value>,
}

/// Whether `block` is one side of a branch in `head`, entered only from `from`: it holds only
/// what may run without the branch, within `work` more operations, and ends in a jump.
fn side(
    ctx: &Context,
    block: Ptr<BasicBlock>,
    head: Ptr<BasicBlock>,
    work: &mut usize,
) -> Option<JrtBrOp> {
    if block == head || block.num_preds(ctx) != 1 || block.deref(ctx).get_num_arguments() != 0 {
        return None;
    }
    let tail = block.deref(ctx).get_tail()?;
    let jump = Operation::get_op::<JrtBrOp>(tail, ctx)?;
    for op in block.deref(ctx).iter(ctx).filter(|&op| op != tail) {
        if local_load(ctx, op).is_some() {
            continue;
        }
        if let Some((_, value)) = local_store(ctx, op) {
            if !is_integer(ctx, value) {
                return None;
            }
            continue;
        }
        if !harmless(ctx, op) {
            return None;
        }
        if !is_constant(ctx, op) {
            *work = work.checked_sub(1)?;
        }
    }
    Some(jump)
}

/// The way that successor `index` of `branch` takes.
fn way(ctx: &Context, head: Ptr<BasicBlock>, branch: JrtCondBrOp, index: usize) -> Way {
    let mut way = Way {
        blocks: Vec::new(),
        to: branch.get_operation().deref(ctx).get_successor(index),
        args: branch.successor_operands(ctx, index),
    };
    let mut work = MAX_SIDE_OPS;
    while way.blocks.len() < MAX_SIDE_BLOCKS && way.args.is_empty() {
        let Some(jump) = side(ctx, way.to, head, &mut work) else {
            break;
        };
        let jump = jump.get_operation().deref(ctx);
        way.blocks.push(way.to);
        way.to = jump.get_successor(0);
        way.args = jump.operands().collect();
    }
    way
}

/// A local that a side writes.
struct Written {
    local: Local,
    /// The type of every value written to it.
    ty: TypeHandle,
}

/// A branch whose two ways meet again at once.
struct Shape {
    ways: [Way; 2],
    join: Ptr<BasicBlock>,
    /// The parameters of `join` that the two ways pass different values.
    params: Vec<Value>,
    /// The locals a side writes.
    locals: Vec<Written>,
}

/// The branch that ends `head`, when its two ways only compute.
fn shape_of(ctx: &Context, head: Ptr<BasicBlock>) -> Option<Shape> {
    let tail = head.deref(ctx).get_tail()?;
    let branch = Operation::get_op::<JrtCondBrOp>(tail, ctx)?;
    let mut ways = [0, 1].map(|index| way(ctx, head, branch, index));
    // They meet at the first block both arrive at. A way may have run on past it.
    let [yes, no] = &ways;
    let (length_yes, length_no) = (0..=yes.blocks.len())
        .flat_map(|i| (0..=no.blocks.len()).map(move |j| (i, j)))
        .filter(|&(i, j)| at(yes, i) == at(no, j))
        .min_by_key(|&(i, j)| i + j)?;
    for (way, length) in ways.iter_mut().zip([length_yes, length_no]) {
        if length < way.blocks.len() {
            way.to = way.blocks[length];
            way.args = Vec::new();
            way.blocks.truncate(length);
        }
    }
    let join = ways[0].to;
    if join == head || ways.iter().any(|w| w.blocks.contains(&join)) {
        return None;
    }
    let mut locals: Vec<Written> = Vec::new();
    for way in &ways {
        for &block in &way.blocks {
            for op in block.deref(ctx).iter(ctx) {
                let Some((local, value)) = local_store(ctx, op) else {
                    continue;
                };
                let ty = value.get_type(ctx);
                match locals.iter().find(|written| written.local == local) {
                    // A select picks between values of one type.
                    Some(written) if written.ty != ty => return None,
                    Some(_) => {}
                    None if locals.len() == MAX_SELECTS => return None,
                    None => locals.push(Written { local, ty }),
                }
            }
        }
    }
    let mut params = Vec::new();
    for (index, (&a, &b)) in ways[0].args.iter().zip(&ways[1].args).enumerate() {
        if a == b {
            continue;
        }
        if !is_integer(ctx, a) || a.get_type(ctx) != b.get_type(ctx) {
            return None;
        }
        params.push(join.deref(ctx).get_argument(index));
    }
    if params.len() + locals.len() > MAX_SELECTS {
        return None;
    }
    Some(Shape {
        ways,
        join,
        params,
        locals,
    })
}

impl Shape {
    fn cond(&self, ctx: &Context, head: Ptr<BasicBlock>) -> Value {
        let tail = head
            .deref(ctx)
            .get_tail()
            .expect("the head ends with the branch");
        tail.deref(ctx).get_operand(0)
    }
}

/// Where a way is after `length` of its blocks.
fn at(way: &Way, length: usize) -> Ptr<BasicBlock> {
    way.blocks.get(length).copied().unwrap_or(way.to)
}

/// Something that holds a picked value, or one computed from it.
enum Held {
    Value(Value),
    /// A local, from the start of a block on.
    Local(Ptr<BasicBlock>, Local),
}

/// Whether what an `if` picks leads to `cond` inside the loop `around` it. Outside a loop a
/// value is waited for once, so no loop is followed there.
fn waited_for(
    ctx: &Context,
    around: &FxHashSet<Ptr<BasicBlock>>,
    shape: &Shape,
    cond: Value,
) -> bool {
    let join = shape.join;
    let mut seen_values: FxHashSet<Value> = shape.params.iter().copied().collect();
    let mut seen_locals = FxHashSet::default();
    let mut work: Vec<Held> = shape.params.iter().copied().map(Held::Value).collect();
    for &Written { local, .. } in &shape.locals {
        seen_locals.insert((join, local));
        work.push(Held::Local(join, local));
    }
    let mut read = 0;
    let mut next = Vec::new();
    while let Some(held) = work.pop() {
        match held {
            Held::Value(value) => {
                if value == cond {
                    return true;
                }
                // Counted before they are listed, as one value may have very many.
                read += value.num_uses(ctx);
                if read > MAX_READ {
                    return true;
                }
                for used in value.uses(ctx) {
                    let op = used.user_op();
                    let data = op.deref(ctx);
                    // An op of a join that was merged into its head is in the head's loop.
                    if !data.get_parent_block().is_some_and(|b| around.contains(&b)) {
                        continue;
                    }
                    if data.get_num_successors() > 0 {
                        let object = Operation::get_op_dyn(op, ctx);
                        if let Some(branch) = op_cast::<dyn BranchOpInterface>(&*object) {
                            for index in 0..data.get_num_successors() {
                                let block = data.get_successor(index);
                                let passed = branch.successor_operands(ctx, index);
                                for (at, _) in
                                    passed.iter().enumerate().filter(|&(_, &v)| v == value)
                                {
                                    next.push(Held::Value(block.deref(ctx).get_argument(at)));
                                }
                            }
                        }
                    } else if let Some((local, _)) = local_store(ctx, op) {
                        let block = data.get_parent_block().expect("a use is in a block");
                        let rest = block.deref(ctx).iter(ctx).skip_while(|&o| o != op).skip(1);
                        follow_local(ctx, block, rest, local, &mut read, &mut next);
                    } else if harmless(ctx, op) {
                        next.push(Held::Value(data.get_result(0)));
                    }
                }
            }
            Held::Local(block, local) if around.contains(&block) => {
                let ops = block.deref(ctx).iter(ctx);
                follow_local(ctx, block, ops, local, &mut read, &mut next);
            }
            Held::Local(..) => {}
        }
        if read > MAX_READ {
            return true;
        }
        for held in next.drain(..) {
            let new = match held {
                Held::Value(value) => seen_values.insert(value),
                Held::Local(block, local) => seen_locals.insert((block, local)),
            };
            if new {
                if seen_values.len() + seen_locals.len() > MAX_FOLLOWED {
                    return true;
                }
                work.push(held);
            }
        }
    }
    false
}

/// What reads `local` in `ops`, the rest of `block`, and where else its value is still there.
fn follow_local(
    ctx: &Context,
    block: Ptr<BasicBlock>,
    ops: impl Iterator<Item = Ptr<Operation>>,
    local: Local,
    read: &mut usize,
    next: &mut Vec<Held>,
) {
    for op in ops {
        *read += 1;
        if *read > MAX_READ {
            return;
        }
        if local_load(ctx, op) == Some(local) {
            next.push(Held::Value(op.deref(ctx).get_result(0)));
        } else if local_store(ctx, op).is_some_and(|(l, _)| l == local) {
            return;
        }
    }
    next.extend(
        block
            .deref(ctx)
            .succs(ctx)
            .into_iter()
            .map(|succ| Held::Local(succ, local)),
    );
}

/// Moves what a side computes to before `to`, leaving its writes of locals. A read of a local the
/// side wrote takes the value written.
fn hoist(ctx: &mut Context, blocks: &[Ptr<BasicBlock>], to: Ptr<Operation>) {
    let mut written: Vec<(Local, Value)> = Vec::new();
    for &block in blocks {
        let ops: Vec<_> = block.deref(ctx).iter(ctx).collect();
        let (_, body) = ops.split_last().expect("a block ends with a terminator");
        for &op in body {
            if let Some((local, _)) = local_store(ctx, op) {
                // Read here, as a read forwarded above may have replaced the operand.
                let value = op.deref(ctx).get_operand(0);
                written.retain(|&(l, _)| l != local);
                written.push((local, value));
                continue;
            }
            if let Some(local) = local_load(ctx, op)
                && let Some(&(_, value)) = written.iter().find(|&&(l, _)| l == local)
            {
                op.deref(ctx)
                    .get_result(0)
                    .replace_all_uses_with(ctx, &value);
                continue;
            }
            op.unlink(ctx);
            op.insert_before(ctx, to);
        }
    }
}

fn replace(ctx: &mut Context, head: Ptr<BasicBlock>, shape: Shape) {
    let branch = head
        .deref(ctx)
        .get_tail()
        .expect("the head ends with the branch");
    let cond = branch.deref(ctx).get_operand(0);
    for way in &shape.ways {
        hoist(ctx, &way.blocks, branch);
    }
    // What each way leaves in a local is read now, as a forwarded read may have replaced it.
    let stored: Vec<[Option<Value>; 2]> = shape
        .locals
        .iter()
        .map(|written| {
            [0, 1].map(|way| {
                shape.ways[way]
                    .blocks
                    .iter()
                    .flat_map(|b| b.deref(ctx).iter(ctx).collect::<Vec<_>>())
                    .filter_map(|op| local_store(ctx, op))
                    .filter(|&(local, _)| local == written.local)
                    .last()
                    .map(|(_, value)| value)
            })
        })
        .collect();
    let select = |ctx: &mut Context, a: Value, b: Value| {
        if a == b {
            return a;
        }
        let select = JrtSelectOp::new(ctx, cond, a, b).get_operation();
        select.insert_before(ctx, branch);
        select.deref(ctx).get_result(0)
    };
    for (
        &Written {
            local: (slot, _),
            ty,
        },
        values,
    ) in shape.locals.iter().zip(stored)
    {
        let [a, b] = values.map(|value| {
            value.unwrap_or_else(|| {
                let load = JrtLocalLoadOp::new(ctx, slot, ty).get_operation();
                load.insert_before(ctx, branch);
                load.deref(ctx).get_result(0)
            })
        });
        let chosen = select(ctx, a, b);
        JrtLocalStoreOp::new(ctx, slot, chosen)
            .get_operation()
            .insert_before(ctx, branch);
    }
    // A side's jump is read now, as a read it passed on may have been replaced.
    let [yes, no] = [0, 1].map(|way| {
        let way = &shape.ways[way];
        match way
            .blocks
            .last()
            .and_then(|block| block.deref(ctx).get_tail())
        {
            Some(jump) => jump.deref(ctx).operands().collect(),
            None => way.args.clone(),
        }
    });
    let args: Vec<Value> = yes
        .into_iter()
        .zip(no)
        .map(|(a, b)| select(ctx, a, b))
        .collect();
    Operation::erase(branch, ctx);
    for way in shape.ways {
        // In the order they are entered, so that each has no predecessor left when erased.
        for block in way.blocks {
            let ops: Vec<_> = block.deref(ctx).iter(ctx).collect();
            for op in ops.into_iter().rev() {
                Operation::erase(op, ctx);
            }
            BasicBlock::erase(block, ctx);
        }
    }
    let join = shape.join;
    let jump = JrtBrOp::new(ctx, join, args.clone()).get_operation();
    jump.insert_at_back(head, ctx);
    // A join that only this block reaches becomes part of it, so that an `if` around this one
    // finds its side in one block.
    if join.num_preds(ctx) == 1 {
        Operation::erase(jump, ctx);
        replace_params(ctx, join, &args);
        let ops: Vec<_> = join.deref(ctx).iter(ctx).collect();
        for op in ops {
            op.unlink(ctx);
            op.insert_at_back(head, ctx);
        }
        BasicBlock::erase(join, ctx);
    }
}
