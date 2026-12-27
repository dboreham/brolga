//! What a program with shutdown hooks needs from the compiler. A program that can reach
//! `Runtime.addShutdownHook` gets the Java method that runs the hooks, a call to it as `main`
//! returns, and polls that let a signal reach it wherever it is (see `brolga_rt::shutdown`). The
//! closed world shows which programs those are; the others pay for none of it.
//!
//! A poll may switch tasks, so another task may have written any field by the time it returns.
//! [`place_polls`] puts the polls in as `java.poll_signal` ops before load elimination, so every
//! pass from there on sees them. The inliner records each place where library code enters
//! inlined program code as a `java.program_entry`, and each of those gets a poll.

mod poll_sites;
pub(crate) use poll_sites::mirror;

use std::sync::LazyLock;

use brolga_frontend::{
    ChainId, Frame, FrameChains, MethodIdx, is_library_class,
    java_dialect::{JavaBrOp, JavaPollSignalOp, JavaProgramEntryOp},
    mangle_method_symbol,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{SingleBlockRegionInterface, SymbolOpInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::{
    opt::{OpProvenance, Planted, domtree::DomTree},
    reach::Reachability,
};

use poll_sites::PollSites;

pub(crate) const HOOKS_CLASS: &str = "brolga/internal/ShutdownHooks";

/// The method every registration goes through.
pub(crate) static ADD_SYMBOL: LazyLock<String> =
    LazyLock::new(|| mangle_method_symbol(HOOKS_CLASS, "add", "(Ljava/lang/Thread;)V"));

/// The registration of logging's closing of its handlers, which the runner runs too.
pub(crate) static AT_END_SYMBOL: LazyLock<String> =
    LazyLock::new(|| mangle_method_symbol(HOOKS_CLASS, "atEnd", "(Ljava/lang/Runnable;)V"));

/// The method the runtime calls to run the hooks. A program that has it polls for signals.
pub(crate) static RUNNER_SYMBOL: LazyLock<String> =
    LazyLock::new(|| mangle_method_symbol(HOOKS_CLASS, "__jrtRun", "()V"));

pub(crate) static DELETE_ADD_SYMBOL: LazyLock<String> = LazyLock::new(|| {
    mangle_method_symbol(
        "brolga/internal/DeleteOnExit",
        "add",
        "(Ljava/lang/String;)V",
    )
});

/// Whether the program can register a hook, so it polls for signals.
pub(crate) fn polls_for_signals(reach: &Reachability) -> bool {
    reach.methods.contains(RUNNER_SYMBOL.as_str())
}

/// Puts a `java.poll_signal` before each op [`polls`] names in every function of `module`, when
/// the program can register a hook, and records each poll's frame chain. Returns how many it put
/// in. `planted` can leave out the polls at every `java.program_entry` or at the head of every
/// adapter.
pub(crate) fn place_polls(
    ctx: &mut Context,
    module: ModuleOp,
    reach: &Reachability,
    provenance: &mut OpProvenance<'_>,
    planted: Planted<'_>,
) -> usize {
    if !polls_for_signals(reach) {
        return 0;
    }
    let funcs: Vec<FuncOp> = module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect();
    let mut placed = 0;
    for func in funcs {
        let symbol = func.get_symbol_name(ctx).to_string();
        let dom = DomTree::build(ctx, func);
        let synthesized = provenance.frames.synthesized.contains(&symbol);
        let current = &provenance.func_methods[&symbol];
        let chains = &mut provenance.frames.chains;
        let method = chains.method_index(current);
        let op_chains = crate::lowering::chains_of_ops(
            ctx,
            &dom.rpo,
            method,
            provenance.locations,
            provenance.methods,
            &provenance.frames.callers,
            synthesized,
            chains,
        );
        let adapter = provenance.frames.adapters.get(&symbol).copied();
        let begins_with_poll = !is_library_class(&current.class)
            && if adapter.is_some() {
                !planted.unpolled_adapters
            } else {
                !synthesized
            };
        // A program function's poll as it begins stands in its own frame, at its first line. An
        // adapter has no frame of its own, so its poll stands in the method that created it, at
        // the line of the site.
        let own = begins_with_poll.then(|| {
            if let Some(site) = adapter {
                return chains.intern(Frame {
                    method,
                    line: site.line,
                    caller: None,
                    message: None,
                });
            }
            let ops: Vec<_> = dom
                .rpo
                .iter()
                .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
                .collect();
            ops.iter()
                .filter_map(|op| op_chains.get(op).copied())
                .find(|&chain| {
                    let frame = chains.get(chain);
                    frame.caller.is_none() && frame.method == method
                })
                .unwrap_or_else(|| {
                    chains.intern(Frame {
                        method,
                        line: None,
                        caller: None,
                        message: None,
                    })
                })
        });
        let mut at = polls(
            ctx,
            &dom,
            chains,
            &op_chains,
            own,
            !planted.unpolled_entries,
        );
        // In block order, so two builds create the ops in the same order.
        let ordered: Vec<_> = dom
            .rpo
            .iter()
            .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
            .filter_map(|op| at.remove(&op).map(|chain| (op, chain)))
            .collect();
        assert!(
            at.is_empty(),
            "every poll stands before an op of a reachable block"
        );
        for (op, chain) in ordered {
            let poll = JavaPollSignalOp::new(ctx).get_operation();
            poll.insert_before(ctx, op);
            provenance.frames.polls.insert(poll, chain);
            placed += 1;
        }
    }
    placed
}

/// The polls of one function: the op each goes before, and the frame chain it stands in.
///
/// A poll stands only in program code, so a signal never stops a task inside the library. The
/// task stops at the next poll in program code, or where it waits.
///
/// - A program function polls as it begins, in its own frame `own`.
/// - A cycle polls where [`PollSites`] places it when the frame that owns the cycle is program
///   code. The owner is the innermost frame every op of the cycle stands in or below
///   ([`owner_of`]), because inlined code stands in frames deeper than the code it was inlined
///   into.
/// - With `entries`, each `java.program_entry` polls, in the frame of the program code it enters.
///   The inliner puts one wherever library code, or a function with no frame of its own, enters
///   inlined program code, so every cycle that runs program code holds a poll, whatever the
///   optimizer left of that code.
pub(crate) fn polls(
    ctx: &Context,
    dom: &DomTree,
    chains: &FrameChains,
    op_chains: &FxHashMap<Ptr<Operation>, ChainId>,
    own: Option<ChainId>,
    entries: bool,
) -> FxHashMap<Ptr<Operation>, ChainId> {
    let sites = PollSites::of(ctx, dom);
    let program_method = |method: MethodIdx| !is_library_class(&chains.method(method).class);
    let in_program = |chain: ChainId| program_method(chains.get(chain).method);
    let ops = |bb: Ptr<BasicBlock>| bb.deref(ctx).iter(ctx).collect::<Vec<_>>();
    let mut succs: FxHashMap<Ptr<BasicBlock>, Vec<Ptr<BasicBlock>>> = FxHashMap::default();
    for &bb in &dom.rpo {
        for &pred in dom.preds(bb) {
            succs.entry(pred).or_default().push(bb);
        }
    }

    let mut polls = FxHashMap::default();
    let entry = dom.rpo[0];
    for &bb in &dom.rpo {
        if bb == entry
            && let Some(own) = own
        {
            let head = bb
                .deref(ctx)
                .get_head()
                .expect("a block holds a terminator");
            polls.insert(head, own);
            continue;
        }
        if sites.starts(bb) {
            let cycle = cycle_through(dom, &succs, bb);
            let chained: Vec<ChainId> = dom
                .rpo
                .iter()
                .filter(|bb| cycle.contains(bb))
                .flat_map(|&bb| ops(bb))
                .filter_map(|op| op_chains.get(&op).copied())
                .collect();
            if let Some(owner) = owner_of(chains, &chained).filter(|o| program_method(o.method)) {
                let at = sites.before(ctx, bb).expect("a cycle's block polls");
                // A task the poll stops is reported at the next op of the owner's frame it would
                // have run, so at the line it was on: an optimized loop's header can hold only a
                // jump. An inlined call counts as an op of the frame it was called from.
                let next = ops_from(ctx, bb, at)
                    .into_iter()
                    .filter_map(|op| op_chains.get(&op).copied())
                    .chain(chained.iter().copied())
                    .next()
                    .expect("a cycle with an owner holds an op with a chain");
                polls.insert(at, owner.ancestor_of(chains, next));
            }
            continue;
        }
        if sites.ends(bb) {
            let at = sites.before(ctx, bb).expect("a loop's entry polls");
            if let Some(&chain) = op_chains.get(&at).filter(|&&c| in_program(c)) {
                polls.insert(at, chain);
            }
        }
    }
    if entries {
        for op in dom.rpo.iter().flat_map(|&bb| ops(bb)) {
            if Operation::is_op::<JavaProgramEntryOp>(op, ctx) {
                let chain = *op_chains
                    .get(&op)
                    .expect("a program entry stands in the frame it enters");
                polls.insert(op, chain);
            }
        }
    }
    polls
}

/// The frame that owns a cycle: the innermost frame every op of the cycle stands in or below.
struct Owner {
    method: MethodIdx,
    /// How many frames, the owner's included, stand from the outermost in to the owner.
    depth: usize,
}

impl Owner {
    /// The owner's frame in `chain`, a chain of an op of the cycle, at the line it is on there.
    fn ancestor_of(&self, chains: &FrameChains, chain: ChainId) -> ChainId {
        let outward: Vec<_> =
            std::iter::successors(Some(chain), |&c| chains.get(c).caller).collect();
        outward[outward.len() - self.depth]
    }
}

/// The owner of a cycle whose ops stand in `cycle`, or `None` when no op of it has a chain.
///
/// Two ops stand in one frame when their frames from the outermost in have the same methods and
/// the same callers' chains; lines may differ. The owner is the last frame all ops share, so it
/// depends on neither the order of `cycle` nor which ops survive inside inlined calls.
///
/// Some op of the cycle stands in the owner's frame itself. The inliner moves the caller's ops
/// after a call, its jump included, to the block the inlined callee returns to, so a cycle that
/// runs through an inlined call still runs through an op of the caller. A cycle with no op of
/// its owner's frame would mean a pass dropped that op, and the owner would then be the deepest
/// frame the remaining ops share, which may be a callee entered afresh on every pass.
fn owner_of(chains: &FrameChains, cycle: &[ChainId]) -> Option<Owner> {
    let outermost_first = |chain: ChainId| {
        let mut frames: Vec<_> = chains.frames(chain).map(|f| (f.method, f.caller)).collect();
        frames.reverse();
        frames
    };
    let (&first, rest) = cycle.split_first()?;
    let mut shared = outermost_first(first);
    for &chain in rest {
        let frames = outermost_first(chain);
        let same = shared
            .iter()
            .zip(&frames)
            .take_while(|(a, b)| a == b)
            .count();
        shared.truncate(same);
    }
    let depth = shared.len();
    assert!(
        cycle
            .iter()
            .any(|&chain| chains.frames(chain).count() == depth),
        "a cycle holds an op of the frame that owns it"
    );
    let &(method, _) = shared.last().expect("an op stands in at least one frame");
    Some(Owner { method, depth })
}

/// The ops that run from `op` in `bb` on, in order, then on through each block an unconditional
/// jump enters, until a block ends in anything else or comes round again.
fn ops_from(ctx: &Context, bb: Ptr<BasicBlock>, op: Ptr<Operation>) -> Vec<Ptr<Operation>> {
    let mut ops: Vec<_> = bb.deref(ctx).iter(ctx).skip_while(|&o| o != op).collect();
    let mut seen = FxHashSet::from_iter([bb]);
    let mut tail = bb.deref(ctx).get_tail();
    while let Some(end) = tail.filter(|&end| Operation::is_op::<JavaBrOp>(end, ctx)) {
        let next = end.deref(ctx).get_successor(0);
        if !seen.insert(next) {
            break;
        }
        ops.extend(next.deref(ctx).iter(ctx));
        tail = next.deref(ctx).get_tail();
    }
    ops
}

/// The blocks on some path from `header` back to it through an edge that goes backward.
fn cycle_through(
    dom: &DomTree,
    succs: &FxHashMap<Ptr<BasicBlock>, Vec<Ptr<BasicBlock>>>,
    header: Ptr<BasicBlock>,
) -> FxHashSet<Ptr<BasicBlock>> {
    let mut ahead = FxHashSet::default();
    let mut work = vec![header];
    while let Some(bb) = work.pop() {
        if ahead.insert(bb) {
            work.extend(succs.get(&bb).into_iter().flatten().copied());
        }
    }
    let mut cycle = FxHashSet::from_iter([header]);
    let mut work: Vec<_> = dom
        .preds(header)
        .iter()
        .copied()
        .filter(|&pred| dom.goes_backward(pred, header))
        .collect();
    while let Some(bb) = work.pop() {
        if ahead.contains(&bb) && cycle.insert(bb) {
            work.extend_from_slice(dom.preds(bb));
        }
    }
    cycle
}

#[cfg(test)]
mod tests {
    use brolga_frontend::{
        Frame, MethodId,
        java_dialect::{JavaBrOp, JavaConstIntOp},
    };
    use pliron::{
        builtin::{op_interfaces::OneRegionInterface, ops::FuncOp, types::FunctionType},
        op::Op,
    };

    use super::*;

    /// The polls of a function of `class` that loops over an inlined call of a library method
    /// from line 10 and one of a program method from line 11, with its jump back at line 12, or
    /// with no frame when `jump_has_frame` is false. When `class` is library code, the inlined
    /// program method is entered from the library, so a program entry stands before it, as the
    /// inliner puts one. Returns each poll as the op it goes before and its chain, and the chain
    /// of the call from line 10.
    fn loop_polls(class: &str, jump_has_frame: bool) -> (Vec<(&'static str, ChainId)>, ChainId) {
        let ctx = &mut Context::new();
        let fn_ty = FunctionType::get(ctx, vec![], vec![]);
        let func = FuncOp::new(ctx, "spin".try_into().expect("a valid name"), fn_ty);
        let entry = func.get_entry_block(ctx);
        let header = BasicBlock::new(ctx, None, vec![]);
        header.insert_at_back(func.get_region(ctx), ctx);
        JavaBrOp::new(ctx, header, vec![])
            .get_operation()
            .insert_at_back(entry, ctx);
        let library_op = JavaConstIntOp::new(ctx, 1).get_operation();
        let entry_op = JavaProgramEntryOp::new(ctx).get_operation();
        let program_op = JavaConstIntOp::new(ctx, 2).get_operation();
        let jump = JavaBrOp::new(ctx, header, vec![]).get_operation();
        let from_library = is_library_class(class);
        let body = if from_library {
            vec![library_op, entry_op, program_op, jump]
        } else {
            vec![library_op, program_op, jump]
        };
        for op in body {
            op.insert_at_back(header, ctx);
        }

        let mut chains = FrameChains::default();
        let mut method = |class: &str, name: &str| {
            chains.method_index(&MethodId {
                class: class.to_owned(),
                name: name.to_owned(),
                descriptor: "()V".to_owned(),
            })
        };
        let spin = method(class, "spin");
        let set_length = method("java/lang/StringBuilder", "setLength");
        let bump = method("Loop", "bump");
        let mut frame = |method, line, caller| {
            chains.intern(Frame {
                method,
                line: Some(line),
                caller,
                message: None,
            })
        };
        let call_10 = frame(spin, 10, None);
        let call_11 = frame(spin, 11, None);
        let mut op_chains = FxHashMap::default();
        op_chains.insert(library_op, frame(set_length, 5, Some(call_10)));
        let in_bump = frame(bump, 7, Some(call_11));
        op_chains.insert(program_op, in_bump);
        if from_library {
            op_chains.insert(entry_op, in_bump);
        }
        if jump_has_frame {
            op_chains.insert(jump, frame(spin, 12, None));
        }

        let dom = DomTree::build(ctx, func);
        let named = polls(ctx, &dom, &chains, &op_chains, None, true)
            .into_iter()
            .map(|(op, chain)| {
                let name = match op {
                    op if op == library_op => "library call",
                    op if op == entry_op => "program entry",
                    op if op == program_op => "program call",
                    op if op == jump => "jump",
                    _ => "entry",
                };
                (name, chain)
            })
            .collect();
        (named, call_10)
    }

    /// A program loop whose body is two inlined calls, one into the library, polls before the
    /// first, reported at that call's line in the loop's own method.
    #[test]
    fn a_program_loop_of_inlined_calls_polls_at_the_line_of_its_next_call() {
        let (polls, call_10) = loop_polls("Loop", true);
        assert_eq!(polls, [("library call", call_10)]);
    }

    /// The same loop in a library method has no poll of its own. It polls where it enters the
    /// program code inlined into it, so the cycle still holds one.
    #[test]
    fn the_same_loop_in_library_code_polls_only_where_it_enters_program_code() {
        let (polls, _) = loop_polls("java/util/Loops", true);
        let names: Vec<_> = polls.iter().map(|&(name, _)| name).collect();
        assert_eq!(names, ["program entry"], "{polls:?}");
    }

    /// A cycle none of whose ops stands in the frame that owns it means a pass dropped the
    /// owner's ops, and the compiler stops.
    #[test]
    #[should_panic(expected = "a cycle holds an op of the frame that owns it")]
    fn a_cycle_with_no_op_of_its_owner_s_frame_is_refused() {
        loop_polls("Loop", false);
    }

    /// The owner does not depend on the order of the cycle's ops.
    #[test]
    fn a_cycle_s_owner_is_the_same_in_any_order() {
        let mut chains = FrameChains::default();
        let mut method = |name: &str| {
            chains.method_index(&MethodId {
                class: "Loop".to_owned(),
                name: name.to_owned(),
                descriptor: "()V".to_owned(),
            })
        };
        let (main, a, b) = (method("main"), method("a"), method("b"));
        let mut frame = |method, line, caller| {
            chains.intern(Frame {
                method,
                line: Some(line),
                caller,
                message: None,
            })
        };
        let outer = frame(main, 3, None);
        let call = frame(a, 7, Some(outer));
        let inner = [frame(a, 8, Some(outer)), frame(b, 2, Some(call)), call];
        for order in [[0, 1, 2], [1, 2, 0], [2, 0, 1], [1, 0, 2]] {
            let cycle = order.map(|i| inner[i]);
            let owner = owner_of(&chains, &cycle).expect("the cycle has ops with chains");
            assert_eq!((owner.method, owner.depth), (a, 2), "{order:?}");
        }
    }
}
