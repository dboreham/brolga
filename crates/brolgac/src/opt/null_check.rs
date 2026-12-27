//! JVM-invariant and dominator-based null-check elimination.
//!
//! The pass marks a dereference (`get_field`, `put_field`, `array_length`, `array_get`,
//! `array_set`, an instance call) when its operand is known non-null, and codegen then skips the
//! check. It rests on these premises.
//!
//! - Codegen null-checks every dereference this pass leaves unmarked. Control that passes an
//!   unmarked dereference therefore proves its operand non-null, and that fact is the pass's
//!   largest source.
//! - A call's result is non-null when the method it runs returns a non-null reference on every
//!   path that returns. For a method with a Java body, the pass proves that itself: a function
//!   whose every `java.return` passes a value it knows is non-null gets the
//!   `java_nonnull_return` attribute. Each run visits callees before callers, so a caller sees
//!   its callees' facts; within a cycle, a call to a function not yet proven learns nothing. A
//!   native method has no body to prove, so it is trusted when `nullness.native_nonnull_returns`
//!   lists it. A static or `invokespecial` call runs the method it resolves to. A virtual call
//!   uses the fact only when its static owner and the resolved method's declarer are classes and
//!   no subtype of the owner overrides the method (`ProgramMetadata::is_overridden_below`), so
//!   the resolved body is the only one the call can run. An interface call uses none; once
//!   devirtualization turns it into an `invokespecial` of the one target, the fact applies.
//! - Facts flow from a block's immediate dominator, plus its predecessor when it has only one. A
//!   block argument is non-null only when every predecessor has already been analyzed and
//!   forwards a non-null value, which holds on acyclic joins only. A loop header's back edge has
//!   not been analyzed when the header is, so its arguments learn nothing.
//! - A local slot that `local_promote` left in place follows the same rule. A load gives a
//!   non-null value when the block's last store to the slot passed one, or, with no store in the
//!   block, when every predecessor leaves the slot non-null (`entry_slots`).
//!
//! - A read of a singleton field (`singleton_fields`) is non-null. The pass marks each such
//!   read, and a binary built with proof checks checks the marked reads.
//!
//! A comparison with null that a fact folds leaves a `java.nonnull_fold_check` of the value it
//! knew, so a binary built with proof checks aborts if the fact was wrong.
//!
//! A fact learned from a throwing op, about its operand or its result, holds only once the op has
//! completed normally. When a `java.check_exception` follows the op, the fact waits for that
//! check's normal edge and never reaches the handler.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::{
    ProgramMetadata,
    hierarchy::is_concatenation,
    java_dialect::{
        JavaArrayGetOp, JavaArrayLengthOp, JavaArraySetOp, JavaBrOp, JavaCatchExceptionOp,
        JavaCheckCastOp, JavaCheckExceptionOp, JavaCmpPred, JavaCondBrOp, JavaConstClassOp,
        JavaConstIntOp, JavaConstNullOp, JavaConstPrimitiveClassOp, JavaConstStringOp,
        JavaGetFieldOp, JavaGetStaticOp, JavaInvokeInterfaceOp, JavaInvokeSpecialOp,
        JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaLocalLoadOp, JavaLocalStoreOp, JavaNewArrayOp,
        JavaNewOp, JavaNonnullFoldCheckOp, JavaNullCheckOp, JavaPutFieldOp, JavaPutStaticOp,
        JavaRefCmpOp, JavaRefType, JavaReturnOp, JavaSwitchOp, JavaThrowOp, JavaUpcastOp,
    },
    mangle_method_symbol,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        attributes::UnitAttr,
        op_interfaces::{
            BranchOpInterface, OneRegionInterface, OneResultInterface, SingleBlockRegionInterface,
            SymbolOpInterface,
        },
        ops::{FuncOp, ModuleOp},
        type_interfaces::FunctionTypeInterface,
        types::FunctionType,
    },
    context::{Context, Ptr},
    identifier::Identifier,
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    r#type::Typed,
    value::Value,
};

use crate::opt::{
    OpProvenance,
    decisions::DecisionLog,
    domtree::DomTree,
    field_facts::{FieldFacts, FieldKey, mark_proven_params},
    singleton_fields::SingletonFields,
    unwrap_upcast,
};

/// The function attribute naming a function proven to return a non-null reference on every
/// path that returns. Lowering copies it to the `jrt` function, where a binary built with proof
/// checks checks each returned value.
const NONNULL_RETURN_ATTR: &str = "java_nonnull_return";

fn nonnull_return_key() -> Identifier {
    NONNULL_RETURN_ATTR
        .try_into()
        .expect("the attribute name is an identifier")
}

/// Whether `func` carries the `java_nonnull_return` attribute.
pub fn returns_nonnull(ctx: &Context, func: FuncOp) -> bool {
    func.get_operation()
        .deref(ctx)
        .attributes
        .get::<UnitAttr>(&nonnull_return_key())
        .is_some()
}

/// Gives `func` the `java_nonnull_return` attribute.
pub fn mark_returns_nonnull(ctx: &Context, func: FuncOp) {
    func.get_operation()
        .deref_mut(ctx)
        .attributes
        .set(nonnull_return_key(), UnitAttr::new());
}

/// Whether a call of `owner.name descriptor` is a concatenation or runs a native method that
/// `nullness.native_nonnull_returns` lists. `dispatched` is whether the call is virtual or
/// interface.
fn native_nonnull_return(
    metadata: &ProgramMetadata,
    owner: &str,
    name: &str,
    descriptor: &str,
    dispatched: bool,
) -> bool {
    if is_concatenation(owner, name) {
        return true;
    }
    metadata
        .nullness
        .native_nonnull_returns
        .contains(&mangle_method_symbol(owner, name, descriptor))
        && (!dispatched || one_dispatch_body(metadata, owner, name, descriptor))
}

/// Whether every receiver of a virtual call of `owner.name descriptor` selects the method that
/// resolution from `owner` finds. That holds when `owner` and the declarer are classes and no
/// subtype of `owner` declares an overriding method: selection then walks the receiver's
/// superclasses, all of which below `owner` are subtypes of it, and meets no other declaration
/// before the resolved one. With an interface owner or an inherited default method, a class or
/// interface that is not a subtype of `owner` can supply the selected method.
fn one_dispatch_body(
    metadata: &ProgramMetadata,
    owner: &str,
    name: &str,
    descriptor: &str,
) -> bool {
    metadata.get(owner).is_some_and(|c| !c.is_interface)
        && metadata
            .resolve_method(owner, name, descriptor)
            .is_some_and(|r| !r.declarer.is_interface)
        && !metadata.is_overridden_below(owner, name, descriptor)
}

/// Eliminates provably redundant null checks across `module` using JVM/runtime invariants
/// (`this`, allocations, constants, proven and native non-null returns, field and parameter
/// facts) and dominator-tree branch refinement, and marks the functions it proves
/// non-null-returning. While `facts` gathers, the run also gathers the premises of the next
/// facts. Returns the number of null checks eliminated or folded.
#[allow(
    clippy::too_many_arguments,
    reason = "The module, the analyses the pass reads and the facts and logs it writes."
)]
pub fn run_null_check_elim<'m>(
    ctx: &mut Context,
    module: ModuleOp,
    metadata: &'m ProgramMetadata,
    targets: &mut CallTargets,
    singletons: &SingletonFields,
    facts: &mut FieldFacts<'m>,
    provenance: &mut OpProvenance<'_>,
    log: &mut DecisionLog,
) -> usize {
    facts.begin_run();
    let funcs: Vec<FuncOp> = module
        .get_body(ctx, 0)
        .deref(ctx)
        .iter(ctx)
        .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
        .collect();
    let mut returns = NonnullReturns {
        metadata,
        targets,
        singletons,
        facts,
        proven: funcs
            .iter()
            .filter(|&&f| returns_nonnull(ctx, f))
            .map(|f| f.get_symbol_name(ctx).to_string())
            .collect(),
    };

    let mut eliminated = 0;
    for idx in callees_first(&call_graph(ctx, &funcs, &mut returns)) {
        let func = funcs[idx];
        let unproven = run_in_func(ctx, func, &mut returns, provenance, &mut eliminated);
        if !returns_reference(ctx, func) {
            continue;
        }
        let sym = func.get_symbol_name(ctx).to_string();
        match unproven {
            None => {
                mark_returns_nonnull(ctx, func);
                log.proven_return(&sym);
                returns.proven.insert(sym);
            }
            Some(_) if returns.proven.contains(&sym) => {}
            Some(ret) => log.unproven_return(&sym, ret),
        }
    }
    returns.facts.end_run();

    eliminated
}

fn returns_reference(ctx: &Context, func: FuncOp) -> bool {
    let fn_ty = func.get_type(ctx);
    let fn_ty = fn_ty.deref(ctx);
    let fn_ty = fn_ty
        .downcast_ref::<FunctionType>()
        .expect("a function has a function type");
    fn_ty
        .res_types()
        .first()
        .is_some_and(|t| t.deref(ctx).is::<JavaRefType>())
}

/// For each of `funcs`, the indices of the functions its calls run, by the rules
/// `CallTargets::callee` applies.
fn call_graph(
    ctx: &Context,
    funcs: &[FuncOp],
    returns: &mut NonnullReturns<'_, '_>,
) -> Vec<Vec<usize>> {
    let index: FxHashMap<String, usize> = funcs
        .iter()
        .enumerate()
        .map(|(i, f)| (f.get_symbol_name(ctx).to_string(), i))
        .collect();
    funcs
        .iter()
        .map(|&func| {
            let mut callees = Vec::new();
            for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
                for op in bb.deref(ctx).iter(ctx) {
                    if op.deref(ctx).get_num_results() == 0 {
                        continue;
                    }
                    let callee = with_call(ctx, op, |owner, name, descriptor, kind| match returns
                        .targets
                        .callee(returns.metadata, owner, name, descriptor, kind)
                    {
                        Callee::Body(symbol) => index.get(symbol.as_str()).copied(),
                        Callee::NonnullNative | Callee::Unknown => None,
                    });
                    callees.extend(callee.flatten());
                }
            }
            callees
        })
        .collect()
}

/// How a call picks the method it runs.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub(crate) enum CallKind {
    Static,
    Special,
    /// Virtual or interface: selected from the receiver's class.
    Dispatched,
}

/// Applies `f` to the owner, name and descriptor of the method `op` calls, and how it picks
/// it. `None` when `op` is not a call. The strings are borrowed from the op's attributes.
pub(crate) fn with_call<R>(
    ctx: &Context,
    op: Ptr<Operation>,
    f: impl FnOnce(&str, &str, &str, CallKind) -> R,
) -> Option<R> {
    macro_rules! apply {
        ($op:ty, $owner:ident, $name:ident, $descriptor:ident, $kind:expr) => {
            if let Some(c) = Operation::get_op::<$op>(op, ctx) {
                let owner = c.$owner(ctx).expect("a call names its owner");
                let name = c.$name(ctx).expect("a call names its method");
                let descriptor = c.$descriptor(ctx).expect("a call names its descriptor");
                return Some(f(owner.as_str(), name.as_str(), descriptor.as_str(), $kind));
            }
        };
    }
    apply!(
        JavaInvokeStaticOp,
        get_attr_java_invoke_static_owner,
        get_attr_java_invoke_static_name,
        get_attr_java_invoke_static_descriptor,
        CallKind::Static
    );
    apply!(
        JavaInvokeSpecialOp,
        get_attr_java_invoke_special_owner,
        get_attr_java_invoke_special_name,
        get_attr_java_invoke_special_descriptor,
        CallKind::Special
    );
    apply!(
        JavaInvokeVirtualOp,
        get_attr_java_invoke_virtual_owner,
        get_attr_java_invoke_virtual_name,
        get_attr_java_invoke_virtual_descriptor,
        CallKind::Dispatched
    );
    apply!(
        JavaInvokeInterfaceOp,
        get_attr_java_invoke_interface_owner,
        get_attr_java_invoke_interface_name,
        get_attr_java_invoke_interface_descriptor,
        CallKind::Dispatched
    );
    None
}

/// Orders the nodes of `succs` so that every node comes after the nodes it reaches, except
/// within a cycle: Tarjan's algorithm, which emits each strongly connected component after
/// every component it reaches. Linear in nodes and edges.
fn callees_first(succs: &[Vec<usize>]) -> Vec<usize> {
    const UNSEEN: usize = usize::MAX;
    let n = succs.len();
    let mut index = vec![UNSEEN; n];
    let mut low = vec![0; n];
    let mut on_stack = vec![false; n];
    let mut stack = Vec::new();
    let mut order = Vec::with_capacity(n);
    let mut next = 0;
    let mut work: Vec<(usize, usize)> = Vec::new();
    for root in 0..n {
        if index[root] != UNSEEN {
            continue;
        }
        index[root] = next;
        low[root] = next;
        next += 1;
        stack.push(root);
        on_stack[root] = true;
        work.push((root, 0));
        while let Some(&(v, i)) = work.last() {
            if let Some(&w) = succs[v].get(i) {
                work.last_mut().expect("the frame just read").1 += 1;
                if index[w] == UNSEEN {
                    index[w] = next;
                    low[w] = next;
                    next += 1;
                    stack.push(w);
                    on_stack[w] = true;
                    work.push((w, 0));
                } else if on_stack[w] {
                    low[v] = low[v].min(index[w]);
                }
                continue;
            }
            work.pop();
            if let Some(&(u, _)) = work.last() {
                low[u] = low[u].min(low[v]);
            }
            if low[v] == index[v] {
                loop {
                    let w = stack.pop().expect("a component's root is on the stack");
                    on_stack[w] = false;
                    order.push(w);
                    if w == v {
                        break;
                    }
                }
            }
        }
    }
    order
}

/// Runs the pass on `func`. Returns the first `java.return` whose value it could not show
/// non-null, or `None` when every return passes a non-null value.
fn run_in_func(
    ctx: &mut Context,
    func: FuncOp,
    returns: &mut NonnullReturns<'_, '_>,
    provenance: &mut OpProvenance<'_>,
    eliminated: &mut usize,
) -> Option<Ptr<Operation>> {
    let dom = DomTree::build(ctx, func);
    let func_sym = func.get_symbol_name(ctx).to_string();

    let mut initial_nonnull: FxHashSet<Value> = FxHashSet::default();
    let entry_args: Vec<Value> = dom.entry.deref(ctx).arguments().collect();
    if returns
        .metadata
        .nullness
        .instance_methods
        .contains(&func_sym)
        && let Some(&this_arg) = entry_args.first()
    {
        initial_nonnull.insert(this_arg);
    }
    let this = initial_nonnull.iter().next().copied();
    returns.facts.begin_func(ctx, &func_sym, this, &dom);
    let proven_params: Vec<usize> = returns
        .facts
        .nonnull_params(&func_sym)
        .iter()
        .copied()
        .filter(|&i| {
            !initial_nonnull.contains(&entry_args[i])
                && entry_args[i].get_type(ctx).deref(ctx).is::<JavaRefType>()
        })
        .collect();
    if !proven_params.is_empty() {
        initial_nonnull.extend(proven_params.iter().map(|&i| entry_args[i]));
        mark_proven_params(ctx, func, &proven_params);
    }

    let mut out_nonnull: FxHashMap<Ptr<BasicBlock>, FxHashSet<Value>> = FxHashMap::default();
    let mut deferred_by_bb: FxHashMap<Ptr<BasicBlock>, Vec<Value>> = FxHashMap::default();
    let mut slots_by_bb: FxHashMap<Ptr<BasicBlock>, Slots> = FxHashMap::default();
    let mut unproven = None;

    for &bb in &dom.rpo {
        let mut nonnull = if bb == dom.entry {
            initial_nonnull.clone()
        } else {
            let idom = dom
                .idom(bb)
                .expect("reachable non-entry block must have idom");
            let mut set = out_nonnull.get(&idom).cloned().unwrap_or_default();
            if dom.preds(bb).len() == 1 {
                let pred = dom.preds(bb)[0];
                if let Some(pred_out) = out_nonnull.get(&pred) {
                    set.extend(pred_out.iter().copied());
                }
                apply_edge_refinement(
                    ctx,
                    pred,
                    bb,
                    deferred_by_bb.get(&pred).map_or(&[], Vec::as_slice),
                    &mut set,
                );
            }
            propagate_block_arg_nonnull(ctx, &dom, bb, &out_nonnull, &deferred_by_bb, &mut set);
            set
        };

        let mut slots = Slots {
            entry: entry_slots(ctx, &dom, bb, &out_nonnull, &deferred_by_bb, &slots_by_bb),
            stores: FxHashMap::default(),
        };
        let deferred = process_block(
            ctx,
            bb,
            returns,
            &mut nonnull,
            &mut slots,
            provenance,
            eliminated,
        );
        if unproven.is_none()
            && let Some(term) = bb.deref(ctx).get_terminator(ctx)
            && Operation::is_op::<JavaReturnOp>(term, ctx)
            && term.deref(ctx).get_num_operands() > 0
            && !is_known_nonnull(ctx, &nonnull, term.deref(ctx).get_operand(0))
        {
            unproven = Some(term);
        }
        out_nonnull.insert(bb, nonnull);
        deferred_by_bb.insert(bb, deferred);
        slots_by_bb.insert(bb, slots);
    }

    unproven
}

/// What a block knows about the local slots that `local_promote` left in place: the slots
/// holding a non-null value on entry, and the last value the block stores to each slot.
#[derive(Debug, Default)]
struct Slots {
    entry: FxHashSet<u16>,
    stores: FxHashMap<u16, Value>,
}

impl Slots {
    /// Whether `slot` holds a non-null value at this point of the block, given the block's
    /// facts so far.
    fn nonnull(&self, ctx: &Context, facts: &FxHashSet<Value>, slot: u16) -> bool {
        match self.stores.get(&slot) {
            Some(&value) => is_known_nonnull(ctx, facts, value),
            None => self.entry.contains(&slot),
        }
    }
}

/// The slots holding a non-null value on entry to `bb`: those every predecessor leaves non-null
/// on its edge to `bb`, either by storing a value known non-null on that edge or by not storing
/// the slot and having it non-null on its own entry.
///
/// - A predecessor not yet analyzed, as a loop's back edge is, empties the set, so no slot fact
///   crosses a loop and none is assumed.
/// - An exception edge carries the same slot state as a normal one. The throwing op ends its
///   block, so every store in the block happened before it threw. Only a throwing call's result
///   waits for the normal edge, through edge refinement.
///
/// The set is used only for membership, so the order its predecessors' sets are read in cannot
/// reach output.
fn entry_slots(
    ctx: &Context,
    dom: &DomTree,
    bb: Ptr<BasicBlock>,
    out_nonnull: &FxHashMap<Ptr<BasicBlock>, FxHashSet<Value>>,
    deferred_by_bb: &FxHashMap<Ptr<BasicBlock>, Vec<Value>>,
    slots_by_bb: &FxHashMap<Ptr<BasicBlock>, Slots>,
) -> FxHashSet<u16> {
    let mut entry: Option<FxHashSet<u16>> = None;
    for &pred in dom.preds(bb) {
        let (Some(pred_facts), Some(pred_slots)) = (out_nonnull.get(&pred), slots_by_bb.get(&pred))
        else {
            return FxHashSet::default();
        };
        let mut refined = FxHashSet::default();
        apply_edge_refinement(
            ctx,
            pred,
            bb,
            deferred_by_bb.get(&pred).map_or(&[], Vec::as_slice),
            &mut refined,
        );
        let on_edge = |slot: &u16| match pred_slots.stores.get(slot) {
            Some(&value) => {
                is_known_nonnull(ctx, pred_facts, value) || is_known_nonnull(ctx, &refined, value)
            }
            None => pred_slots.entry.contains(slot),
        };
        let mut next: FxHashSet<u16> = match entry {
            None => pred_slots
                .entry
                .iter()
                .chain(pred_slots.stores.keys())
                .copied()
                .collect(),
            Some(prev) => prev,
        };
        next.retain(on_edge);
        if next.is_empty() {
            return next;
        }
        entry = Some(next);
    }
    entry.unwrap_or_default()
}

/// Answers whether a call's result is non-null: the method it runs is proven non-null-returning
/// or a listed native.
struct NonnullReturns<'r, 'm> {
    metadata: &'m ProgramMetadata,
    targets: &'r mut CallTargets,
    singletons: &'r SingletonFields,
    facts: &'r mut FieldFacts<'m>,
    /// Functions proven non-null-returning, in this run or an earlier one.
    proven: FxHashSet<String>,
}

impl<'m> NonnullReturns<'_, 'm> {
    /// Gathers, for the parameter rule, which arguments the call `op` passes non-null and what
    /// it runs. Does nothing when `op` is not a call.
    fn record_call(&mut self, ctx: &Context, op: Ptr<Operation>, known: &FxHashSet<Value>) {
        if !self.facts.gathering() {
            return;
        }
        let Self {
            metadata,
            targets,
            facts,
            ..
        } = self;
        with_call(ctx, op, |owner, name, descriptor, kind| {
            let callee = match targets.callee(metadata, owner, name, descriptor, kind) {
                Callee::Body(symbol) => Some(symbol.as_str()),
                Callee::NonnullNative | Callee::Unknown => None,
            };
            let operands: Vec<Value> = op.deref(ctx).operands().collect();
            let arguments = operands.iter().map(|&v| is_known_nonnull(ctx, known, v));
            facts.call(name, descriptor, kind, callee, arguments);
        });
    }

    fn field(
        &self,
        owner: &str,
        name: &str,
        descriptor: &str,
        is_static: bool,
    ) -> Option<FieldKey<'m>> {
        FieldKey::resolve(self.metadata, owner, name, descriptor, is_static)
    }

    /// Whether the call `op` returns a non-null value.
    fn call(&mut self, ctx: &Context, op: Ptr<Operation>) -> bool {
        let Self {
            metadata,
            targets,
            proven,
            ..
        } = self;
        with_call(ctx, op, |owner, name, descriptor, kind| {
            match targets.callee(metadata, owner, name, descriptor, kind) {
                Callee::NonnullNative => true,
                Callee::Body(symbol) => proven.contains(symbol),
                Callee::Unknown => false,
            }
        })
        .expect("the op is a call")
    }
}

/// What a call runs, as far as the null-check pass can tell.
pub(crate) enum Callee {
    /// A native method `nullness.native_nonnull_returns` lists, and the only one the call can run.
    NonnullNative,
    /// The one compiled body the call can run, by symbol.
    Body(String),
    Unknown,
}

/// The callee of each call signature, resolved as lowering resolves the call. Resolution reads
/// only the program metadata, so one cache serves every lookup against the same metadata: every
/// run of the pass, or all of lowering.
#[derive(Default)]
pub struct CallTargets {
    /// Keyed by the encoding `callee` writes of the call kind and signature.
    callees: FxHashMap<String, Callee>,
    /// Holds the key of the current lookup, so a hit allocates nothing.
    key: String,
}

impl CallTargets {
    /// What a call of `owner.name descriptor` runs. Every lookup on one cache must pass the same
    /// `metadata`.
    pub(crate) fn callee(
        &mut self,
        metadata: &ProgramMetadata,
        owner: &str,
        name: &str,
        descriptor: &str,
        kind: CallKind,
    ) -> &Callee {
        use std::fmt::Write;

        // Length prefixes keep the encoding unambiguous, since an array owner contains `;`.
        self.key.clear();
        let kind_tag = match kind {
            CallKind::Static => 's',
            CallKind::Special => 'p',
            CallKind::Dispatched => 'd',
        };
        write!(
            self.key,
            "{kind_tag}{}:{owner}{}:{name}{descriptor}",
            owner.len(),
            name.len()
        )
        .expect("writing to a String cannot fail");
        if !self.callees.contains_key(self.key.as_str()) {
            let callee = resolve_callee(metadata, owner, name, descriptor, kind);
            self.callees.insert(self.key.clone(), callee);
        }
        &self.callees[self.key.as_str()]
    }
}

fn resolve_callee(
    metadata: &ProgramMetadata,
    owner: &str,
    name: &str,
    descriptor: &str,
    kind: CallKind,
) -> Callee {
    if native_nonnull_return(
        metadata,
        owner,
        name,
        descriptor,
        kind == CallKind::Dispatched,
    ) {
        return Callee::NonnullNative;
    }
    let resolved = match kind {
        CallKind::Static => metadata.static_call_target(owner, name, descriptor),
        CallKind::Special => metadata.special_call_target(owner, name, descriptor),
        CallKind::Dispatched => one_dispatch_body(metadata, owner, name, descriptor)
            .then(|| metadata.resolve_method(owner, name, descriptor))
            .flatten()
            .filter(|r| !r.method.is_static),
    };
    match resolved {
        Some(r) if !r.method.is_abstract && !r.method.is_runtime => {
            Callee::Body(r.method.symbol.clone())
        }
        _ => Callee::Unknown,
    }
}

fn is_known_nonnull(ctx: &Context, nonnull: &FxHashSet<Value>, val: Value) -> bool {
    nonnull.contains(&val) || nonnull.contains(&unwrap_upcast(ctx, val))
}

fn record_nonnull(ctx: &Context, nonnull: &mut FxHashSet<Value>, val: Value) {
    nonnull.insert(val);
    nonnull.insert(unwrap_upcast(ctx, val));
}

/// Where the facts learned from one op go: straight into the block's set, or, when a
/// `java.check_exception` follows the op, into the facts that wait for its normal edge.
struct AfterOp<'a> {
    nonnull: &'a mut FxHashSet<Value>,
    deferred: &'a mut Vec<Value>,
    throws_next: bool,
}

impl AfterOp<'_> {
    fn record(&mut self, ctx: &Context, val: Value) {
        if self.throws_next {
            self.deferred.push(val);
        } else {
            record_nonnull(ctx, self.nonnull, val);
        }
    }

    /// A dereference of `obj`. Returns whether `obj` is already known non-null, so the caller
    /// can drop the check; otherwise `obj` is non-null once the op has passed.
    fn dereference(&mut self, ctx: &Context, obj: Value) -> bool {
        if is_known_nonnull(ctx, self.nonnull, obj) {
            return true;
        }
        self.record(ctx, obj);
        false
    }
}

/// Analyzes `bb`, marking the checks its facts make redundant. Returns the facts that hold only
/// on the normal edge of the block's `java.check_exception`.
fn process_block(
    ctx: &mut Context,
    bb: Ptr<BasicBlock>,
    returns: &mut NonnullReturns<'_, '_>,
    nonnull: &mut FxHashSet<Value>,
    slots: &mut Slots,
    provenance: &mut OpProvenance<'_>,
    eliminated: &mut usize,
) -> Vec<Value> {
    let ops: Vec<Ptr<Operation>> = bb.deref(ctx).iter(ctx).collect();
    let mut deferred: Vec<Value> = Vec::new();

    for (idx, &op_ptr) in ops.iter().enumerate() {
        let throws_next = ops
            .get(idx + 1)
            .is_some_and(|&next| Operation::is_op::<JavaCheckExceptionOp>(next, ctx));
        let mut after = AfterOp {
            nonnull: &mut *nonnull,
            deferred: &mut deferred,
            throws_next,
        };
        returns.record_call(ctx, op_ptr, after.nonnull);

        if let Some(op) = Operation::get_op::<JavaLocalStoreOp>(op_ptr, ctx) {
            slots
                .stores
                .insert(op.slot(ctx), op_ptr.deref(ctx).get_operand(0));
        } else if let Some(op) = Operation::get_op::<JavaLocalLoadOp>(op_ptr, ctx) {
            if slots.nonnull(ctx, after.nonnull, op.slot(ctx)) {
                after.record(ctx, op.get_result(ctx));
            }
        } else if let Some(op) = Operation::get_op::<JavaNewOp>(op_ptr, ctx) {
            record_nonnull(ctx, after.nonnull, op.get_result(ctx));
        } else if let Some(op) = Operation::get_op::<JavaGetStaticOp>(op_ptr, ctx) {
            if returns
                .singletons
                .class_of(ctx, returns.metadata, op)
                .is_some()
            {
                record_nonnull(ctx, after.nonnull, op.get_result(ctx));
                op.set_nonnull(ctx, true);
            } else if returns
                .field(&op.owner(ctx), &op.name(ctx), &op.descriptor(ctx), true)
                .is_some_and(|key| returns.facts.static_nonnull(&key))
            {
                after.record(ctx, op.get_result(ctx));
                op.set_nonnull(ctx, true);
            }
        } else if let Some(op) = Operation::get_op::<JavaPutStaticOp>(op_ptr, ctx) {
            if returns.facts.gathering()
                && let Some(key) =
                    returns.field(&op.owner(ctx), &op.name(ctx), &op.descriptor(ctx), true)
            {
                let value = op_ptr.deref(ctx).get_operand(0);
                let nonnull = is_known_nonnull(ctx, after.nonnull, value);
                returns.facts.write_static(key, nonnull);
            }
        } else if let Some(op) = Operation::get_op::<JavaNewArrayOp>(op_ptr, ctx) {
            after.record(ctx, op.get_result(ctx));
        } else if let Some(op) = Operation::get_op::<JavaConstStringOp>(op_ptr, ctx) {
            record_nonnull(ctx, after.nonnull, op.get_result(ctx));
        } else if let Some(op) = Operation::get_op::<JavaConstClassOp>(op_ptr, ctx) {
            record_nonnull(ctx, after.nonnull, op.get_result(ctx));
        } else if let Some(op) = Operation::get_op::<JavaConstPrimitiveClassOp>(op_ptr, ctx) {
            record_nonnull(ctx, after.nonnull, op.get_result(ctx));
        } else if let Some(op) = Operation::get_op::<JavaCatchExceptionOp>(op_ptr, ctx) {
            record_nonnull(ctx, after.nonnull, op.get_result(ctx));
        } else if let Some(op) = Operation::get_op::<JavaUpcastOp>(op_ptr, ctx) {
            let src = op_ptr.deref(ctx).get_operand(0);
            if is_known_nonnull(ctx, after.nonnull, src) {
                record_nonnull(ctx, after.nonnull, op.get_result(ctx));
            }
        } else if let Some(op) = Operation::get_op::<JavaCheckCastOp>(op_ptr, ctx) {
            let src = op_ptr.deref(ctx).get_operand(0);
            if is_known_nonnull(ctx, after.nonnull, src) {
                after.record(ctx, op.get_result(ctx));
            }
        } else if let Some(op) = Operation::get_op::<JavaGetFieldOp>(op_ptr, ctx) {
            let obj = op_ptr.deref(ctx).get_operand(0);
            if after.dereference(ctx, obj) && !op.is_nonnull(ctx) {
                op.set_nonnull(ctx, true);
                *eliminated += 1;
            }
            if returns
                .field(&op.owner(ctx), &op.name(ctx), &op.descriptor(ctx), false)
                .is_some_and(|key| returns.facts.field_nonnull(&key))
            {
                after.record(ctx, op.get_result(ctx));
                op.set_value_nonnull(ctx);
            }
        } else if let Some(op) = Operation::get_op::<JavaPutFieldOp>(op_ptr, ctx) {
            let obj = op_ptr.deref(ctx).get_operand(0);
            if returns.facts.gathering()
                && let Some(key) =
                    returns.field(&op.owner(ctx), &op.name(ctx), &op.descriptor(ctx), false)
            {
                let value = op_ptr.deref(ctx).get_operand(1);
                let nonnull = is_known_nonnull(ctx, after.nonnull, value);
                returns.facts.write_field(key, nonnull);
            }
            if after.dereference(ctx, obj) && !op.is_nonnull(ctx) {
                op.set_nonnull(ctx, true);
                *eliminated += 1;
            }
        } else if let Some(op) = Operation::get_op::<JavaNullCheckOp>(op_ptr, ctx) {
            let obj = op_ptr.deref(ctx).get_operand(0);
            if after.dereference(ctx, obj) && !op.is_nonnull(ctx) {
                op.set_nonnull(ctx, true);
                *eliminated += 1;
            }
        } else if let Some(op) = Operation::get_op::<JavaArrayLengthOp>(op_ptr, ctx) {
            let arr = op_ptr.deref(ctx).get_operand(0);
            if after.dereference(ctx, arr) && !op.is_nonnull(ctx) {
                op.set_nonnull(ctx, true);
                *eliminated += 1;
            }
        } else if let Some(op) = Operation::get_op::<JavaArrayGetOp>(op_ptr, ctx) {
            let arr = op_ptr.deref(ctx).get_operand(0);
            if after.dereference(ctx, arr) && !op.is_nonnull(ctx) {
                op.set_nonnull(ctx, true);
                *eliminated += 1;
            }
        } else if let Some(op) = Operation::get_op::<JavaThrowOp>(op_ptr, ctx) {
            let exception = op_ptr.deref(ctx).get_operand(0);
            if is_known_nonnull(ctx, after.nonnull, exception) {
                op.set_nonnull(ctx);
            }
        } else if let Some(op) = Operation::get_op::<JavaArraySetOp>(op_ptr, ctx) {
            let arr = op_ptr.deref(ctx).get_operand(0);
            if after.dereference(ctx, arr) && !op.is_nonnull(ctx) {
                op.set_nonnull(ctx, true);
                *eliminated += 1;
            }
        } else if let Some(op) = Operation::get_op::<JavaInvokeVirtualOp>(op_ptr, ctx) {
            if op_ptr.deref(ctx).get_num_operands() > 0 {
                let recv = op_ptr.deref(ctx).get_operand(0);
                if after.dereference(ctx, recv) && !op.is_nonnull(ctx) {
                    op.set_nonnull(ctx, true);
                    *eliminated += 1;
                }
            }
            if op_ptr.deref(ctx).get_num_results() > 0 && returns.call(ctx, op_ptr) {
                after.record(ctx, op_ptr.deref(ctx).get_result(0));
            }
        } else if let Some(op) = Operation::get_op::<JavaInvokeInterfaceOp>(op_ptr, ctx) {
            if op_ptr.deref(ctx).get_num_operands() > 0 {
                let recv = op_ptr.deref(ctx).get_operand(0);
                if after.dereference(ctx, recv) && !op.is_nonnull(ctx) {
                    op.set_nonnull(ctx, true);
                    *eliminated += 1;
                }
            }
            if op_ptr.deref(ctx).get_num_results() > 0 && returns.call(ctx, op_ptr) {
                after.record(ctx, op_ptr.deref(ctx).get_result(0));
            }
        } else if let Some(op) = Operation::get_op::<JavaInvokeSpecialOp>(op_ptr, ctx) {
            if op_ptr.deref(ctx).get_num_operands() > 0 && op.checks_receiver_null(ctx) {
                let recv = op_ptr.deref(ctx).get_operand(0);
                if after.dereference(ctx, recv) {
                    op.set_receiver_proven_nonnull(ctx);
                    *eliminated += 1;
                }
            }
            if op_ptr.deref(ctx).get_num_results() > 0 && returns.call(ctx, op_ptr) {
                after.record(ctx, op_ptr.deref(ctx).get_result(0));
            }
        } else if Operation::get_op::<JavaInvokeStaticOp>(op_ptr, ctx).is_some() {
            if op_ptr.deref(ctx).get_num_results() > 0 && returns.call(ctx, op_ptr) {
                after.record(ctx, op_ptr.deref(ctx).get_result(0));
            }
        } else if let Some(op) = Operation::get_op::<JavaRefCmpOp>(op_ptr, ctx) {
            let lhs = op_ptr.deref(ctx).get_operand(0);
            let rhs = op_ptr.deref(ctx).get_operand(1);
            let lhs_null = lhs
                .defining_op()
                .is_some_and(|d| Operation::is_op::<JavaConstNullOp>(d, ctx));
            let rhs_null = rhs
                .defining_op()
                .is_some_and(|d| Operation::is_op::<JavaConstNullOp>(d, ctx));
            let known = if rhs_null && !lhs_null && is_known_nonnull(ctx, after.nonnull, lhs) {
                Some(lhs)
            } else if lhs_null && !rhs_null && is_known_nonnull(ctx, after.nonnull, rhs) {
                Some(rhs)
            } else {
                None
            };
            if let Some(known) = known {
                let folded = match op.pred(ctx) {
                    JavaCmpPred::Eq => Some(0),
                    JavaCmpPred::Ne => Some(1),
                    _ => None,
                };
                if let Some(val) = folded {
                    let check = JavaNonnullFoldCheckOp::new(ctx, known);
                    check.get_operation().insert_before(ctx, op_ptr);
                    provenance.replace(op_ptr, check.get_operation());
                    let k = JavaConstIntOp::new(ctx, val);
                    k.get_operation().insert_before(ctx, op_ptr);
                    op.get_result(ctx)
                        .replace_all_uses_with(ctx, &k.get_result(ctx));
                    Operation::erase(op_ptr, ctx);
                    *eliminated += 1;
                }
            }
        }
    }

    deferred
}

fn apply_edge_refinement(
    ctx: &Context,
    pred: Ptr<BasicBlock>,
    succ: Ptr<BasicBlock>,
    deferred: &[Value],
    out_set: &mut FxHashSet<Value>,
) {
    let Some(term_op) = pred.deref(ctx).get_terminator(ctx) else {
        return;
    };
    if Operation::is_op::<JavaCheckExceptionOp>(term_op, ctx) {
        let normal_bb = term_op.deref(ctx).get_successor(0);
        if succ == normal_bb {
            for &v in deferred {
                record_nonnull(ctx, out_set, v);
            }
        }
    } else if Operation::is_op::<JavaCondBrOp>(term_op, ctx) {
        let true_bb = term_op.deref(ctx).get_successor(0);
        let false_bb = term_op.deref(ctx).get_successor(1);
        if true_bb != false_bb {
            let cond = term_op.deref(ctx).get_operand(0);
            if let Some(cond_op) = cond.defining_op() {
                if let Some(rc) = Operation::get_op::<JavaRefCmpOp>(cond_op, ctx) {
                    let lhs = cond_op.deref(ctx).get_operand(0);
                    let rhs = cond_op.deref(ctx).get_operand(1);
                    let lhs_null = lhs
                        .defining_op()
                        .is_some_and(|d| Operation::is_op::<JavaConstNullOp>(d, ctx));
                    let rhs_null = rhs
                        .defining_op()
                        .is_some_and(|d| Operation::is_op::<JavaConstNullOp>(d, ctx));
                    let target_val = if rhs_null && !lhs_null {
                        Some(lhs)
                    } else if lhs_null && !rhs_null {
                        Some(rhs)
                    } else {
                        None
                    };
                    if let Some(v) = target_val {
                        let is_nonnull_edge = match rc.pred(ctx) {
                            JavaCmpPred::Ne => succ == true_bb,
                            JavaCmpPred::Eq => succ == false_bb,
                            _ => false,
                        };
                        if is_nonnull_edge {
                            record_nonnull(ctx, out_set, v);
                        }
                    }
                } else if let Some((obj, _)) =
                    crate::opt::type_check::extract_instanceof_branch_fact(
                        ctx,
                        cond,
                        succ == true_bb,
                    )
                {
                    record_nonnull(ctx, out_set, obj);
                }
            }
        }
    }
}

fn propagate_block_arg_nonnull(
    ctx: &Context,
    dom: &DomTree,
    bb: Ptr<BasicBlock>,
    out_nonnull: &FxHashMap<Ptr<BasicBlock>, FxHashSet<Value>>,
    deferred_by_bb: &FxHashMap<Ptr<BasicBlock>, Vec<Value>>,
    target_set: &mut FxHashSet<Value>,
) {
    let bb_args: Vec<Value> = bb.deref(ctx).arguments().collect();
    if bb_args.is_empty() {
        return;
    }
    let preds = dom.preds(bb);
    if preds.is_empty() {
        return;
    }

    // Require every predecessor to have already been analyzed (acyclic join) before proving
    // block arguments non-null from incoming branch operands.
    let mut edge_facts: Vec<(FxHashSet<Value>, Vec<Value>)> = Vec::new();
    for &pred in preds {
        let Some(pred_out) = out_nonnull.get(&pred) else {
            return;
        };
        let Some(term_op) = pred.deref(ctx).get_terminator(ctx) else {
            return;
        };
        let mut pred_edge_set = pred_out.clone();
        apply_edge_refinement(
            ctx,
            pred,
            bb,
            deferred_by_bb.get(&pred).map_or(&[], Vec::as_slice),
            &mut pred_edge_set,
        );

        let succ_count = term_op.deref(ctx).get_num_successors();
        let mut matched_any = false;
        for succ_idx in 0..succ_count {
            if term_op.deref(ctx).get_successor(succ_idx) != bb {
                continue;
            }
            let forwarded = if let Some(br) = Operation::get_op::<JavaBrOp>(term_op, ctx) {
                br.successor_operands(ctx, succ_idx)
            } else if let Some(cbr) = Operation::get_op::<JavaCondBrOp>(term_op, ctx) {
                cbr.successor_operands(ctx, succ_idx)
            } else if let Some(sw) = Operation::get_op::<JavaSwitchOp>(term_op, ctx) {
                sw.successor_operands(ctx, succ_idx)
            } else {
                return;
            };
            if forwarded.len() != bb_args.len() {
                return;
            }
            edge_facts.push((pred_edge_set.clone(), forwarded));
            matched_any = true;
        }
        if !matched_any {
            return;
        }
    }

    if edge_facts.is_empty() {
        return;
    }
    for (arg_idx, &bb_arg) in bb_args.iter().enumerate() {
        let all_nonnull = edge_facts
            .iter()
            .all(|(facts, forwarded)| is_known_nonnull(ctx, facts, forwarded[arg_idx]));
        if all_nonnull {
            record_nonnull(ctx, target_set, bb_arg);
        }
    }
}
