//! Which methods run often, for the inliner's larger limits on methods that call nothing.
//!
//! A method runs often when a loop in code outside the library calls it, or a method that runs
//! often does. Loops inside the library start nothing: they would mark much of what printing,
//! string building and collections reach. Only static and special calls, which include the
//! devirtualized ones, are followed. Each method is read at most twice.

use brolga_frontend::{ProgramMetadata, is_library_class};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    operation::Operation,
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::opt::{OpProvenance, domtree::DomTree, inline::call_target};

/// The methods that run often.
#[derive(Default)]
pub(super) struct Often {
    methods: FxHashSet<String>,
}

impl Often {
    pub(super) fn of(
        ctx: &Context,
        module: ModuleOp,
        metadata: &ProgramMetadata,
        provenance: &OpProvenance<'_>,
    ) -> Self {
        let mut funcs: FxHashMap<String, FuncOp> = FxHashMap::default();
        let mut methods = FxHashSet::default();
        let mut work = Vec::new();
        let mut in_loops = Vec::new();
        for op in module.get_body(ctx, 0).deref(ctx).iter(ctx) {
            let Some(func) = Operation::get_op::<FuncOp>(op, ctx) else {
                continue;
            };
            let sym = func.get_symbol_name(ctx).to_string();
            if is_user_code(provenance, &sym) && calls_in_loop_possible(ctx, func, metadata) {
                let depths = DomTree::build(ctx, func).loop_depths();
                in_loops.extend(
                    func.get_region(ctx)
                        .deref(ctx)
                        .iter(ctx)
                        .filter(|bb| depths.get(bb).is_some_and(|&depth| depth > 0)),
                );
            }
            funcs.insert(sym, func);
        }
        let mut add_calls = |bb: Ptr<BasicBlock>, work: &mut Vec<String>| {
            for op in bb.deref(ctx).iter(ctx) {
                if let Some(target) = call_target(ctx, op, metadata)
                    && methods.insert(target.clone())
                {
                    work.push(target);
                }
            }
        };
        for bb in in_loops {
            add_calls(bb, &mut work);
        }
        // A method enters the list once, when it is first marked.
        while let Some(sym) = work.pop() {
            if let Some(func) = funcs.get(&sym) {
                for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
                    add_calls(bb, &mut work);
                }
            }
        }
        Self { methods }
    }

    /// Which call sites of the function `sym` run often.
    pub(super) fn sites(&self, provenance: &OpProvenance<'_>, sym: &str) -> Sites {
        Sites {
            all: self.methods.contains(sym),
            in_loops: is_user_code(provenance, sym),
        }
    }
}

/// Which call sites of one function run often: all of them in a method that does, else those in
/// a loop of user code.
#[derive(Clone, Copy)]
pub(super) struct Sites {
    all: bool,
    in_loops: bool,
}

impl Sites {
    /// Whether a site at loop depth `depth` runs often.
    pub(super) fn runs_often(self, depth: u32) -> bool {
        self.all || (self.in_loops && depth > 0)
    }

    /// Whether the answer for a call in `func` can depend on its loop depth.
    pub(super) fn needs_depths(
        self,
        ctx: &Context,
        func: FuncOp,
        metadata: &ProgramMetadata,
    ) -> bool {
        !self.all && self.in_loops && calls_in_loop_possible(ctx, func, metadata)
    }
}

/// Whether the function `sym` comes from code outside the library.
fn is_user_code(provenance: &OpProvenance<'_>, sym: &str) -> bool {
    provenance
        .func_methods
        .get(sym)
        .is_some_and(|method| !is_library_class(&method.class))
}

/// Whether `func` can hold a call to a compiled method inside a loop. It spares the other
/// functions their dominator tree.
fn calls_in_loop_possible(ctx: &Context, func: FuncOp, metadata: &ProgramMetadata) -> bool {
    may_loop(ctx, func)
        && func.get_region(ctx).deref(ctx).iter(ctx).any(|bb| {
            bb.deref(ctx)
                .iter(ctx)
                .any(|op| call_target(ctx, op, metadata).is_some())
        })
}

/// Whether some branch goes to the same or an earlier block, as every cycle needs one to.
fn may_loop(ctx: &Context, func: FuncOp) -> bool {
    let mut seen: FxHashSet<Ptr<BasicBlock>> = FxHashSet::default();
    func.get_region(ctx).deref(ctx).iter(ctx).any(|bb| {
        seen.insert(bb);
        bb.deref(ctx)
            .iter(ctx)
            .last()
            .is_some_and(|last| last.deref(ctx).successors().any(|s| seen.contains(&s)))
    })
}
