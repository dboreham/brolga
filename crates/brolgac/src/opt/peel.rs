//! Peels the first iteration of a small innermost loop.
//!
//! The loop's blocks are copied, the copy is entered in the loop's place, and the copy's back
//! edges go to the loop. The program runs the same operations in the same order, so the pass
//! rests on no fact about it. What it gives the later passes is an iteration that dominates the
//! loop: a class it initialized is ready in every later one, an object it dereferenced is not
//! null, and the checks and loads that follow from those move out or go.
//!
//! A loop is peeled when it holds a class initialization guard or a call to C. A guard is what an
//! iteration that dominates the loop takes away, and with it the writes that running an
//! initializer may make, which otherwise keep every load in the loop. A call to C comes with
//! checks of its handle and segments, whose loads that iteration leaves to the loop.
//!
//! A way out of the loop that only throws may read values of the iteration that took it, such as
//! the index a bounds failure reports. Its blocks are copied with the loop. The loop is left
//! alone when a value computed in it is read anywhere else outside it, when what would be copied
//! is larger than [`MAX_PEELED_OPS`], or when its header is an exception handler.
//!
//! Bounds: the loops of a function are found once, before any is peeled. Innermost loops share no
//! block. A way out that is copied holds no loop and belongs to the one loop it is reached from.
//! So each operation is copied at most once and a function at most doubles. Past one dominator
//! tree for each function, the work grows with the size of its innermost loops, and each way out
//! of one is walked no further than the size limit.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::java_dialect::{
    JavaBrOp, JavaCCallOp, JavaCheckExceptionOp, JavaInitClassOp, JavaReturnOp,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    irbuild::{
        cloning::{IrMapping, clone_blocks_into},
        listener::DummyListener,
        rewriter::IRRewriter,
    },
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    r#type::Typed,
    value::{DefiningEntity, Value},
};

use crate::opt::{OpProvenance, decisions::DecisionLog, domtree::DomTree, inline::counts_as_work};

/// The most operations that peeling one loop may copy, counted as the inliner counts them, so
/// that proof checks do not change which loops are peeled.
pub const MAX_PEELED_OPS: usize = 600;

/// Peels every loop of `module` that qualifies (see the module documentation), and notes the
/// copies in `log`. Returns how many.
pub fn run_peel(
    ctx: &mut Context,
    module: ModuleOp,
    provenance: &mut OpProvenance<'_>,
    log: &mut DecisionLog,
) -> usize {
    let funcs: Vec<FuncOp> = module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect();
    let mut peeled = 0;
    for func in funcs {
        // Most functions hold neither, so none of their loops can be peeled.
        if !holds_guard_or_c_call(ctx, func) {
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
        for (header, body) in &loops {
            let innermost = body.iter().all(|bb| bb == header || !headers.contains(bb));
            if !innermost || *header == dom.entry {
                continue;
            }
            // Reverse postorder, so the copy's blocks come in an order that does not depend on
            // hashing.
            let mut blocks: Vec<Ptr<BasicBlock>> = body.iter().copied().collect();
            blocks.sort_unstable_by_key(|bb| position[bb]);
            let shape = Loop {
                header: *header,
                blocks: &blocks,
                body,
            };
            if shape.has_something_to_gain(ctx)
                && let Some(copied) = shape.blocks_to_copy(ctx, &dom, &headers, &position)
            {
                shape.peel(ctx, func, &copied, provenance, log);
                peeled += 1;
            }
        }
    }
    peeled
}

fn holds_guard_or_c_call(ctx: &Context, func: FuncOp) -> bool {
    func.get_region(ctx)
        .deref(ctx)
        .iter(ctx)
        .any(|bb| block_holds_guard_or_c_call(ctx, bb))
}

fn block_holds_guard_or_c_call(ctx: &Context, bb: Ptr<BasicBlock>) -> bool {
    bb.deref(ctx).iter(ctx).any(|op| {
        Operation::is_op::<JavaInitClassOp>(op, ctx) || Operation::is_op::<JavaCCallOp>(op, ctx)
    })
}

/// One natural loop.
struct Loop<'a> {
    header: Ptr<BasicBlock>,
    /// The loop's blocks, header first.
    blocks: &'a [Ptr<BasicBlock>],
    body: &'a FxHashSet<Ptr<BasicBlock>>,
}

impl Loop<'_> {
    /// The blocks a peeled iteration needs copies of, in reverse postorder: the loop's, and
    /// those of each way out that throws and reads a value of the loop. `None` when the loop
    /// cannot be peeled.
    fn blocks_to_copy(
        &self,
        ctx: &Context,
        dom: &DomTree,
        headers: &FxHashSet<Ptr<BasicBlock>>,
        position: &FxHashMap<Ptr<BasicBlock>, usize>,
    ) -> Option<Vec<Ptr<BasicBlock>>> {
        let handler = self.header.preds(ctx).into_iter().any(|pred| {
            let term = pred
                .deref(ctx)
                .get_terminator(ctx)
                .expect("a predecessor ends in a terminator");
            Operation::is_op::<JavaCheckExceptionOp>(term, ctx)
                && term.deref(ctx).get_successor(1) == self.header
        });
        let mut size: usize = self.blocks.iter().map(|&bb| work(ctx, bb)).sum();
        if handler || size > MAX_PEELED_OPS {
            return None;
        }

        let mut copied: Vec<Ptr<BasicBlock>> = self.blocks.to_vec();
        let mut ways_out = FxHashSet::default();
        for &bb in self.blocks {
            let successors: Vec<Ptr<BasicBlock>> = bb
                .deref(ctx)
                .get_terminator(ctx)
                .expect("a block ends in a terminator")
                .deref(ctx)
                .successors()
                .collect();
            for start in successors {
                if self.body.contains(&start)
                    || !ways_out.insert(start)
                    || !start.preds(ctx).iter().all(|p| self.body.contains(p))
                {
                    continue;
                }
                if let Some((blocks, weight)) =
                    self.throwing_way_out(ctx, dom, headers, start, MAX_PEELED_OPS - size)
                {
                    copied.extend(blocks);
                    size += weight;
                }
            }
        }
        // Reverse postorder, so that the copy's blocks come after those that define what they
        // read, and in an order that does not depend on hashing.
        copied.sort_unstable_by_key(|bb| position[bb]);

        let inside: FxHashSet<Ptr<BasicBlock>> = copied.iter().copied().collect();
        let read_outside = |value: Value| {
            value.uses(ctx).iter().any(|u| {
                u.user_op()
                    .deref(ctx)
                    .get_parent_block()
                    .is_some_and(|bb| !inside.contains(&bb))
            })
        };
        let escapes = copied.iter().any(|bb| {
            bb.deref(ctx).arguments().any(read_outside)
                || bb
                    .deref(ctx)
                    .iter(ctx)
                    .any(|op| op.deref(ctx).results().any(read_outside))
        });
        (!escapes).then_some(copied)
    }

    /// The blocks `start` dominates and their weight, when they read a value of the loop, hold no
    /// loop and no return, and weigh at most `room`.
    fn throwing_way_out(
        &self,
        ctx: &Context,
        dom: &DomTree,
        headers: &FxHashSet<Ptr<BasicBlock>>,
        start: Ptr<BasicBlock>,
        room: usize,
    ) -> Option<(Vec<Ptr<BasicBlock>>, usize)> {
        let mut blocks = vec![start];
        let mut seen: FxHashSet<Ptr<BasicBlock>> = blocks.iter().copied().collect();
        let (mut weight, mut reads, mut next) = (0, false, 0);
        while let Some(&bb) = blocks.get(next) {
            next += 1;
            weight += work(ctx, bb);
            if weight > room || headers.contains(&bb) {
                return None;
            }
            for op in bb.deref(ctx).iter(ctx) {
                if Operation::is_op::<JavaReturnOp>(op, ctx) {
                    return None;
                }
                let data = op.deref(ctx);
                reads |= data.operands().any(|value| self.defines(ctx, value));
                for successor in data.successors() {
                    if dom.dominates(start, successor) && seen.insert(successor) {
                        blocks.push(successor);
                    }
                }
            }
        }
        reads.then_some((blocks, weight))
    }

    /// Whether `value` is computed in the loop.
    fn defines(&self, ctx: &Context, value: Value) -> bool {
        let block = match value.defining_entity() {
            DefiningEntity::Block(bb) => Some(bb),
            DefiningEntity::Op(op) => op.deref(ctx).get_parent_block(),
        };
        block.is_some_and(|bb| self.body.contains(&bb))
    }

    /// Whether the loop holds a class initialization guard or a call to C.
    fn has_something_to_gain(&self, ctx: &Context) -> bool {
        self.blocks
            .iter()
            .any(|&bb| block_holds_guard_or_c_call(ctx, bb))
    }

    /// Copies `copied`, which holds the loop, and enters the copy in the loop's place.
    fn peel(
        &self,
        ctx: &mut Context,
        func: FuncOp,
        copied: &[Ptr<BasicBlock>],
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
        clone_blocks_into(copied, region, ctx, &mut rewriter, &mut mapping);
        for &bb in copied {
            let ops: Vec<Ptr<Operation>> = bb.deref(ctx).iter(ctx).collect();
            for op in ops {
                let copy = mapping
                    .lookup_op(op)
                    .expect("every op of the loop is copied");
                provenance.replace(op, copy);
                if log.is_on() {
                    log.peeled.insert(copy);
                }
            }
        }
        let copy_of = |bb| {
            mapping
                .lookup_block(bb)
                .expect("every block of the loop is copied")
        };
        let copy_header = copy_of(self.header);

        // The copy's back edges and the loop's one way in: a block that hands the header's
        // arguments on, so load hoisting has a preheader.
        let argument_types: Vec<_> = self
            .header
            .deref(ctx)
            .arguments()
            .map(|argument| argument.get_type(ctx))
            .collect();
        let preheader = BasicBlock::new(ctx, None, argument_types);
        preheader.insert_at_back(region, ctx);
        let arguments: Vec<Value> = preheader.deref(ctx).arguments().collect();
        JavaBrOp::new(ctx, self.header, arguments)
            .get_operation()
            .insert_at_back(preheader, ctx);

        for &bb in self.blocks {
            retarget(ctx, copy_of(bb), copy_header, preheader);
        }
        let mut seen = FxHashSet::default();
        for pred in entering {
            if seen.insert(pred) {
                retarget(ctx, pred, self.header, copy_header);
            }
        }
    }
}

/// What `bb` weighs against [`MAX_PEELED_OPS`].
pub(crate) fn work(ctx: &Context, bb: Ptr<BasicBlock>) -> usize {
    bb.deref(ctx)
        .iter(ctx)
        .filter(|&op| counts_as_work(ctx, op, true))
        .count()
}

/// Makes every edge of `bb`'s terminator that goes to `from` go to `to`.
pub(crate) fn retarget(
    ctx: &mut Context,
    bb: Ptr<BasicBlock>,
    from: Ptr<BasicBlock>,
    to: Ptr<BasicBlock>,
) {
    let term = bb
        .deref(ctx)
        .get_terminator(ctx)
        .expect("a block ends in a terminator");
    let successors: Vec<Ptr<BasicBlock>> = term.deref(ctx).successors().collect();
    for (index, successor) in successors.into_iter().enumerate() {
        if successor == from {
            Operation::replace_successor(term, ctx, index, to);
        }
    }
}

#[cfg(test)]
mod tests {
    use brolga_frontend::java_dialect::{
        JavaCheckExceptionOp, JavaCondBrOp, JavaConstIntOp, JavaConstNullOp, JavaInitClassOp,
        JavaNullCheckOp, JavaReturnOp,
    };
    use pliron::builtin::{op_interfaces::OneResultInterface, types::FunctionType};

    use super::*;

    /// A function of `blocks` empty blocks after its entry, in a module of its own, with a
    /// condition to branch on.
    fn function(ctx: &mut Context, blocks: usize) -> (ModuleOp, Vec<Ptr<BasicBlock>>, Value) {
        let fn_ty = FunctionType::get(ctx, vec![], vec![]);
        let func = FuncOp::new(ctx, "f".try_into().expect("a valid name"), fn_ty);
        let module = ModuleOp::new(ctx, "m".try_into().expect("a valid name"));
        module.append_operation(ctx, func.get_operation(), 0);
        let region = func.get_region(ctx);
        let entry = func.get_entry_block(ctx);
        let mut all = vec![entry];
        for _ in 0..blocks {
            let bb = BasicBlock::new(ctx, None, vec![]);
            bb.insert_at_back(region, ctx);
            all.push(bb);
        }
        let condition = JavaConstIntOp::new(ctx, 0);
        condition.get_operation().insert_at_back(entry, ctx);
        let condition = condition.get_result(ctx);
        (module, all, condition)
    }

    fn branch(ctx: &mut Context, from: Ptr<BasicBlock>, to: Ptr<BasicBlock>) {
        JavaBrOp::new(ctx, to, vec![])
            .get_operation()
            .insert_at_back(from, ctx);
    }

    fn fork(
        ctx: &mut Context,
        from: Ptr<BasicBlock>,
        condition: Value,
        first: Ptr<BasicBlock>,
        second: Ptr<BasicBlock>,
    ) {
        JavaCondBrOp::new(ctx, condition, first, vec![], second, vec![])
            .get_operation()
            .insert_at_back(from, ctx);
    }

    fn guard(ctx: &mut Context, at: Ptr<BasicBlock>) {
        JavaInitClassOp::new(ctx, "C")
            .get_operation()
            .insert_at_back(at, ctx);
    }

    fn end(ctx: &mut Context, at: Ptr<BasicBlock>) {
        JavaReturnOp::new(ctx, None)
            .get_operation()
            .insert_at_back(at, ctx);
    }

    fn peel(ctx: &mut Context, module: ModuleOp) -> usize {
        let mut locations = FxHashMap::default();
        let mut methods = FxHashMap::default();
        let func_methods = FxHashMap::default();
        let mut frames = brolga_frontend::OpFrames::default();
        let mut provenance = OpProvenance {
            locations: &mut locations,
            methods: &mut methods,
            func_methods: &func_methods,
            frames: &mut frames,
        };
        run_peel(ctx, module, &mut provenance, &mut DecisionLog::off())
    }

    /// The loop of `header` and `latch` is peeled once: the copy is entered, its back edge goes
    /// to a preheader, and the preheader to the loop.
    #[test]
    fn a_loop_with_a_guard_is_peeled() {
        let ctx = &mut Context::new();
        let (module, blocks, condition) = function(ctx, 3);
        let [entry, header, latch, exit] = blocks[..] else {
            panic!("three blocks after the entry");
        };
        branch(ctx, entry, header);
        guard(ctx, header);
        fork(ctx, header, condition, latch, exit);
        branch(ctx, latch, header);
        end(ctx, exit);

        assert_eq!(peel(ctx, module), 1);
        let copy = entry.deref(ctx).succs(ctx)[0];
        assert_ne!(copy, header);
        let [copy_latch, to_exit] = copy.deref(ctx).succs(ctx)[..] else {
            panic!("the copy of the header forks");
        };
        assert_eq!(to_exit, exit);
        let preheader = copy_latch.deref(ctx).succs(ctx)[0];
        assert_ne!(preheader, header);
        assert_eq!(preheader.deref(ctx).succs(ctx), [header]);
    }

    /// A dereference alone is not what peeling is for.
    #[test]
    fn a_loop_without_a_guard_is_left_alone() {
        let ctx = &mut Context::new();
        let (module, blocks, condition) = function(ctx, 3);
        let [entry, header, latch, exit] = blocks[..] else {
            panic!("three blocks after the entry");
        };
        let object = JavaConstNullOp::new(ctx);
        object.get_operation().insert_at_back(entry, ctx);
        let object = object.get_result(ctx);
        branch(ctx, entry, header);
        JavaNullCheckOp::new(ctx, object)
            .get_operation()
            .insert_at_back(header, ctx);
        fork(ctx, header, condition, latch, exit);
        branch(ctx, latch, header);
        end(ctx, exit);

        assert_eq!(peel(ctx, module), 0);
    }

    /// A handler is entered by an exceptional edge, and its loop is left as it is.
    #[test]
    fn a_loop_whose_header_is_a_handler_is_left_alone() {
        let ctx = &mut Context::new();
        let (module, blocks, condition) = function(ctx, 3);
        let [entry, handler, latch, exit] = blocks[..] else {
            panic!("three blocks after the entry");
        };
        JavaCheckExceptionOp::new(ctx, exit, handler)
            .get_operation()
            .insert_at_back(entry, ctx);
        guard(ctx, handler);
        fork(ctx, handler, condition, latch, exit);
        branch(ctx, latch, handler);
        end(ctx, exit);

        assert_eq!(peel(ctx, module), 0);
    }

    /// A cycle entered at two blocks has no header that dominates it, so it is no natural loop.
    #[test]
    fn an_irreducible_cycle_is_left_alone() {
        let ctx = &mut Context::new();
        let (module, blocks, condition) = function(ctx, 3);
        let [entry, first, second, exit] = blocks[..] else {
            panic!("three blocks after the entry");
        };
        fork(ctx, entry, condition, first, second);
        guard(ctx, first);
        branch(ctx, first, second);
        guard(ctx, second);
        fork(ctx, second, condition, first, exit);
        end(ctx, exit);

        assert_eq!(peel(ctx, module), 0);
    }
}
