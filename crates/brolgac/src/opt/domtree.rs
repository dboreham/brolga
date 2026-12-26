//! Dominator tree and CFG utilities over `pliron` `FuncOp` basic blocks.
//!
//! Passes ask for a function's tree many times while most of them leave its CFG alone, so trees
//! are cached per thread. A tree is computed from a [`Cfg`] snapshot alone, and the snapshot is
//! the cache key, compared in full against the function's blocks. A tree can therefore only be
//! reused for exactly the reachable blocks and edges it was computed from. Builds with debug
//! assertions recompute every reused tree and panic on a difference.

use std::{cell::RefCell, rc::Rc};

use rustc_hash::{FxHashMap, FxHashSet};

use pliron::{
    basic_block::BasicBlock,
    builtin::{op_interfaces::OneRegionInterface, ops::FuncOp},
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
};

fn entry_block(ctx: &Context, func: FuncOp) -> Ptr<BasicBlock> {
    func.get_region(ctx)
        .deref(ctx)
        .get_head()
        .expect("FuncOp region must have an entry block")
}

/// The successors of `bb`'s last op. Only a terminator has successors, so these are the
/// block's, read without the trait lookup `BasicBlock::succs` makes.
fn successors(ctx: &Context, bb: Ptr<BasicBlock>) -> Vec<Ptr<BasicBlock>> {
    bb.deref(ctx)
        .get_tail()
        .map(|last| last.deref(ctx).successors().collect())
        .unwrap_or_default()
}

/// The reachable CFG of a function: its entry block, and every block reachable from it with its
/// successors in order, in depth-first postorder.
pub struct Cfg {
    entry: Ptr<BasicBlock>,
    blocks: Vec<(Ptr<BasicBlock>, Vec<Ptr<BasicBlock>>)>,
}

impl Cfg {
    /// Walks `func`'s blocks from its entry, successors visited in order. The walk keeps its own
    /// stack, so a CFG of any depth fits.
    pub fn of(ctx: &Context, func: FuncOp) -> Self {
        let entry = entry_block(ctx, func);
        let mut visited = FxHashSet::default();
        let mut blocks = Vec::new();
        // Each frame is a block, its successors, and the index of the next successor to visit.
        let mut stack = vec![(entry, successors(ctx, entry), 0usize)];
        visited.insert(entry);
        while let Some(frame) = stack.last_mut() {
            let (_, succs, next) = frame;
            match succs.get(*next) {
                Some(&succ) => {
                    *next += 1;
                    if visited.insert(succ) {
                        stack.push((succ, successors(ctx, succ), 0));
                    }
                }
                None => {
                    let (bb, succs, _) = stack.pop().expect("the loop saw a frame");
                    blocks.push((bb, succs));
                }
            }
        }
        Self { entry, blocks }
    }

    /// Whether the CFG reachable from `entry` is still this one. Reverse postorder reaches each
    /// block after one that names it, so no block is read unless it is still a successor.
    fn is_current(&self, ctx: &Context, entry: Ptr<BasicBlock>) -> bool {
        self.entry == entry
            && self
                .blocks
                .iter()
                .rev()
                .all(|(bb, succs)| match bb.deref(ctx).get_tail() {
                    Some(last) => last.deref(ctx).successors().eq(succs.iter().copied()),
                    None => succs.is_empty(),
                })
    }

    /// The reachable blocks in reverse postorder, which is the order lowering visits them in.
    pub fn rpo(&self) -> impl Iterator<Item = Ptr<BasicBlock>> + '_ {
        self.blocks.iter().rev().map(|&(bb, _)| bb)
    }
}

/// The last tree built for each function, by entry block, with the snapshot it came from.
type Cache = FxHashMap<Ptr<BasicBlock>, (Cfg, Rc<DomTree>)>;

thread_local! {
    static CACHE: RefCell<Cache> = RefCell::new(Cache::default());
}

/// Drops every cached tree. Reuse is exact without this; it bounds memory to one compilation.
pub fn clear_cache() {
    CACHE.with_borrow_mut(FxHashMap::clear);
}

/// Dominator tree computed over the reachable CFG of a single `FuncOp`.
#[derive(Debug, PartialEq)]
pub struct DomTree {
    pub entry: Ptr<BasicBlock>,
    pub rpo: Vec<Ptr<BasicBlock>>,
    rpo_num: FxHashMap<Ptr<BasicBlock>, usize>,
    idom: FxHashMap<Ptr<BasicBlock>, Ptr<BasicBlock>>,
    children: FxHashMap<Ptr<BasicBlock>, Vec<Ptr<BasicBlock>>>,
    preds: FxHashMap<Ptr<BasicBlock>, Vec<Ptr<BasicBlock>>>,
}

impl DomTree {
    /// The tree of `func`'s current CFG, reused when the function's last tree came from the same
    /// snapshot.
    pub fn build(ctx: &Context, func: FuncOp) -> Rc<Self> {
        let entry = entry_block(ctx, func);
        let cached = CACHE.with_borrow(|cache| {
            cache
                .get(&entry)
                .filter(|(key, _)| key.is_current(ctx, entry))
                .map(|(_, tree)| Rc::clone(tree))
        });
        if let Some(tree) = cached {
            if cfg!(debug_assertions) {
                assert!(
                    *tree == Self::from_cfg(&Cfg::of(ctx, func)),
                    "a cached dominator tree differs from one built afresh"
                );
            }
            return tree;
        }
        let cfg = Cfg::of(ctx, func);
        let tree = Rc::new(Self::from_cfg(&cfg));
        CACHE.with_borrow_mut(|cache| cache.insert(entry, (cfg, Rc::clone(&tree))));
        tree
    }

    /// Whether an edge into `bb` goes backward in reverse postorder. Every cycle has one.
    pub fn closes_cycle(&self, bb: Ptr<BasicBlock>) -> bool {
        self.preds[&bb].iter().any(|&p| self.goes_backward(p, bb))
    }

    /// Whether the edge from `from` to `to` goes backward in reverse postorder.
    pub fn goes_backward(&self, from: Ptr<BasicBlock>, to: Ptr<BasicBlock>) -> bool {
        self.rpo_num[&from] >= self.rpo_num[&to]
    }

    /// The tree of `cfg`. It reads nothing else, which is what makes the cache exact.
    fn from_cfg(cfg: &Cfg) -> Self {
        let entry = cfg.entry;
        let rpo: Vec<Ptr<BasicBlock>> = cfg.rpo().collect();

        let mut rpo_num = FxHashMap::with_capacity_and_hasher(rpo.len(), Default::default());
        for (idx, &bb) in rpo.iter().enumerate() {
            rpo_num.insert(bb, idx);
        }

        // Every successor of a reachable block is reachable.
        let mut preds: FxHashMap<Ptr<BasicBlock>, Vec<Ptr<BasicBlock>>> =
            FxHashMap::with_capacity_and_hasher(rpo.len(), Default::default());
        for &bb in &rpo {
            preds.entry(bb).or_default();
        }
        for (bb, succs) in cfg.blocks.iter().rev() {
            for succ in succs {
                preds
                    .get_mut(succ)
                    .expect("a successor of a reachable block is reachable")
                    .push(*bb);
            }
        }

        // Cooper-Harvey-Kennedy iterative dominator algorithm.
        let mut idom: FxHashMap<Ptr<BasicBlock>, Ptr<BasicBlock>> =
            FxHashMap::with_capacity_and_hasher(rpo.len(), Default::default());
        idom.insert(entry, entry);

        // A block's idom only moves to an earlier block in reverse postorder, so each block
        // changes at most `rpo.len()` times and the loop ends within `rpo.len()` squared passes.
        let mut changed = true;
        while changed {
            changed = false;
            for &bb in rpo.iter().skip(1) {
                let bb_preds = &preds[&bb];
                let mut new_idom: Option<Ptr<BasicBlock>> = None;
                for &p in bb_preds {
                    if !idom.contains_key(&p) {
                        continue;
                    }
                    new_idom = Some(match new_idom {
                        None => p,
                        Some(cur) => intersect(&rpo_num, &idom, p, cur),
                    });
                }
                if let Some(d) = new_idom
                    && idom.get(&bb).copied() != Some(d)
                {
                    idom.insert(bb, d);
                    changed = true;
                }
            }
        }

        let mut children: FxHashMap<Ptr<BasicBlock>, Vec<Ptr<BasicBlock>>> =
            FxHashMap::with_capacity_and_hasher(rpo.len(), Default::default());
        for &bb in &rpo {
            children.entry(bb).or_default();
        }
        for &bb in rpo.iter().skip(1) {
            if let Some(&d) = idom.get(&bb) {
                children.entry(d).or_default().push(bb);
            }
        }

        Self {
            entry,
            rpo,
            rpo_num,
            idom,
            children,
            preds,
        }
    }

    pub fn is_reachable(&self, bb: Ptr<BasicBlock>) -> bool {
        self.rpo_num.contains_key(&bb)
    }

    pub fn idom(&self, bb: Ptr<BasicBlock>) -> Option<Ptr<BasicBlock>> {
        if bb == self.entry {
            None
        } else {
            self.idom.get(&bb).copied()
        }
    }

    pub fn dominates(&self, a: Ptr<BasicBlock>, mut b: Ptr<BasicBlock>) -> bool {
        if !self.is_reachable(a) || !self.is_reachable(b) {
            return false;
        }
        let a_num = self.rpo_num[&a];
        while b != a {
            let b_num = self.rpo_num[&b];
            if b_num < a_num || b == self.entry {
                return false;
            }
            let Some(&d) = self.idom.get(&b) else {
                return false;
            };
            b = d;
        }
        true
    }

    pub fn strictly_dominates(&self, a: Ptr<BasicBlock>, b: Ptr<BasicBlock>) -> bool {
        a != b && self.dominates(a, b)
    }

    pub fn children(&self, bb: Ptr<BasicBlock>) -> &[Ptr<BasicBlock>] {
        self.children.get(&bb).map_or(&[], Vec::as_slice)
    }

    pub fn preds(&self, bb: Ptr<BasicBlock>) -> &[Ptr<BasicBlock>] {
        self.preds.get(&bb).map_or(&[], Vec::as_slice)
    }

    /// The body of each natural loop: its header and every block that reaches one of its
    /// latches without passing through the header. Latches that share a header make one loop. A
    /// cycle that no block of it dominates (irreducible flow) makes no loop.
    pub fn natural_loops(&self) -> Vec<FxHashSet<Ptr<BasicBlock>>> {
        self.loops_by_header()
            .into_iter()
            .map(|(_, body)| body)
            .collect()
    }

    /// [`Self::natural_loops`], each with its header.
    pub fn loops_by_header(&self) -> Vec<(Ptr<BasicBlock>, FxHashSet<Ptr<BasicBlock>>)> {
        let mut loops = Vec::new();
        for &header in &self.rpo {
            let mut body: FxHashSet<Ptr<BasicBlock>> = FxHashSet::default();
            for &latch in self.preds(header) {
                if !self.dominates(header, latch) {
                    continue;
                }
                body.insert(header);
                let mut work = vec![latch];
                while let Some(bb) = work.pop() {
                    if body.insert(bb) {
                        work.extend_from_slice(self.preds(bb));
                    }
                }
            }
            if !body.is_empty() {
                loops.push((header, body));
            }
        }
        loops
    }

    /// The number of natural loops that hold each reachable block.
    pub fn loop_depths(&self) -> FxHashMap<Ptr<BasicBlock>, u32> {
        let mut depths: FxHashMap<Ptr<BasicBlock>, u32> =
            self.rpo.iter().map(|&bb| (bb, 0)).collect();
        for body in self.natural_loops() {
            for bb in body {
                *depths
                    .get_mut(&bb)
                    .expect("a loop holds only reachable blocks") += 1;
            }
        }
        depths
    }
}

fn intersect(
    rpo_num: &FxHashMap<Ptr<BasicBlock>, usize>,
    idom: &FxHashMap<Ptr<BasicBlock>, Ptr<BasicBlock>>,
    mut b1: Ptr<BasicBlock>,
    mut b2: Ptr<BasicBlock>,
) -> Ptr<BasicBlock> {
    while b1 != b2 {
        while rpo_num[&b1] > rpo_num[&b2] {
            b1 = idom[&b1];
        }
        while rpo_num[&b2] > rpo_num[&b1] {
            b2 = idom[&b2];
        }
    }
    b1
}

#[cfg(test)]
mod tests {
    use brolga_frontend::java_dialect::{JavaBrOp, JavaReturnOp};
    use pliron::{
        basic_block::BasicBlock,
        builtin::{op_interfaces::SingleBlockRegionInterface, types::FunctionType},
        op::Op,
        operation::Operation,
    };

    use super::*;

    /// A straight chain of `blocks` blocks, each branching to the next.
    fn chain(ctx: &mut Context, blocks: usize) -> FuncOp {
        let fn_ty = FunctionType::get(ctx, vec![], vec![]);
        let func = FuncOp::new(ctx, "chain".try_into().unwrap(), fn_ty);
        let region = func.get_region(ctx);
        let mut prev = func.get_entry_block(ctx);
        for _ in 0..blocks {
            let bb = BasicBlock::new(ctx, None, vec![]);
            bb.insert_at_back(region, ctx);
            JavaBrOp::new(ctx, bb, vec![])
                .get_operation()
                .insert_at_back(prev, ctx);
            prev = bb;
        }
        JavaReturnOp::new(ctx, None)
            .get_operation()
            .insert_at_back(prev, ctx);
        func
    }

    /// A tree is reused while the function's reachable blocks and edges stay the same, and built
    /// afresh once an edge changes.
    #[test]
    fn a_tree_is_reused_until_an_edge_changes() {
        let ctx = &mut Context::new();
        let func = chain(ctx, 2);
        let first = DomTree::build(ctx, func);
        assert!(Rc::ptr_eq(&first, &DomTree::build(ctx, func)));

        // The entry branches straight to the last block, so the middle one becomes unreachable.
        let [entry, middle, last] = first.rpo[..] else {
            panic!("a chain of two adds two blocks to the entry");
        };
        let branch = entry.deref(ctx).get_tail().unwrap();
        Operation::erase(branch, ctx);
        JavaBrOp::new(ctx, last, vec![])
            .get_operation()
            .insert_at_back(entry, ctx);
        // Gone altogether, so checking the old snapshot must stop before it reads the block.
        BasicBlock::erase(middle, ctx);
        let after = DomTree::build(ctx, func);
        assert!(!Rc::ptr_eq(&first, &after));
        assert!(!after.is_reachable(middle));
        assert_eq!(after.idom(last), Some(entry));
    }

    /// A reused tree that does not match its snapshot fails the recheck that builds with debug
    /// assertions run on every reuse. The stale tree here is planted, because the cache cannot
    /// produce one: it keys a tree by the whole snapshot the tree was computed from.
    #[test]
    #[should_panic(expected = "a cached dominator tree differs from one built afresh")]
    fn a_stale_tree_fails_the_recheck() {
        let ctx = &mut Context::new();
        let func = chain(ctx, 2);
        let other = chain(ctx, 3);
        let stale = Rc::new(DomTree::from_cfg(&Cfg::of(ctx, other)));
        let cfg = Cfg::of(ctx, func);
        CACHE.with_borrow_mut(|cache| cache.insert(cfg.entry, (cfg, stale)));
        DomTree::build(ctx, func);
    }

    /// A CFG deeper than one 64 KiB method produces, which inlining can reach, on a thread with
    /// the 8 MiB stack the compiler's main thread usually has. The dominator tree and the passes
    /// that walk it must not recurse per block.
    #[test]
    fn a_very_deep_cfg_builds_and_walks_its_dominator_tree() {
        const BLOCKS: usize = 200_000;
        std::thread::Builder::new()
            .stack_size(8 << 20)
            .spawn(|| {
                let ctx = &mut Context::new();
                let func = chain(ctx, BLOCKS);
                let dom = DomTree::build(ctx, func);
                assert_eq!(dom.rpo.len(), BLOCKS + 1);
                let last = *dom.rpo.last().unwrap();
                assert!(dom.dominates(dom.entry, last));

                let module = pliron::builtin::ops::ModuleOp::new(ctx, "deep".try_into().unwrap());
                module.append_operation(ctx, func.get_operation(), 0);
                let metadata =
                    brolga_frontend::hierarchy::build_program_metadata(Vec::new(), &[], None)
                        .unwrap();
                let log = &mut crate::opt::decisions::DecisionLog::off();
                let mut locations = rustc_hash::FxHashMap::default();
                let mut methods = rustc_hash::FxHashMap::default();
                let func_methods = rustc_hash::FxHashMap::default();
                let mut frames = brolga_frontend::OpFrames::default();
                let mut provenance = crate::opt::OpProvenance {
                    locations: &mut locations,
                    methods: &mut methods,
                    func_methods: &func_methods,
                    frames: &mut frames,
                };
                crate::opt::bounds_check::run_bounds_check_elim(ctx, module, log);
                let exact_fields =
                    crate::opt::exact_fields::ExactFields::of(ctx, module, &metadata);
                crate::opt::type_check::run_type_check_elim(
                    ctx,
                    module,
                    &metadata,
                    &exact_fields,
                    &mut provenance,
                    log,
                );
            })
            .unwrap()
            .join()
            .unwrap();
    }
}
