//! Inlining a method into the only place that calls it, whatever its size.
//!
//! The method's own function then has no caller and is left out ([`crate::uncalled`]), so the
//! program doesn't grow. A call is taken when all of these hold:
//!
//! - The callee is a static or private method or a constructor of a program class, so no table
//!   names it, and the live program has one call of it.
//! - The site runs often ([`Often`]), and a return can be reached from it.
//! - The call passes an object the caller has just created, or returns one that the caller only
//!   reads fields of. That is what inlining gains: the allocation can go.
//! - The caller is a program method on no cycle of calls, so no recursion gets a larger frame,
//!   and it stays within [`MAX_SOLE_CALLER_OPS`].
//!
//! Only live functions count: a copy the earlier rounds left without a caller neither calls nor
//! takes. Each function is taken at most once, so there are at most as many steps as functions,
//! and each rereads one caller of bounded size. A callee's size is counted once. The program is
//! otherwise read a constant number of times, and not at all past the first look when no call
//! passes or returns a new object.

use brolga_frontend::{
    ProgramMetadata, is_library_class,
    java_dialect::{
        JavaCCallOp, JavaDispatchCheckOp, JavaFieldFactCheckOp, JavaGetFieldOp,
        JavaInvokeInterfaceOp, JavaInvokeSpecialOp, JavaInvokeVirtualOp, JavaNewOp,
        JavaNonnullFoldCheckOp, JavaNullCheckOp, JavaReturnOp, JavaUpcastOp,
    },
    mangle_method_symbol,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, SingleBlockRegionInterface, SymbolOpInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    value::Value,
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::opt::{
    OpProvenance,
    check_exception::{drop_covering_check, erase_unreachable_blocks},
    decisions::{DecisionLog, InlineBlocker},
    domtree::DomTree,
    escape,
    field_facts::FieldFacts,
    inline::{
        call_target, count_func_ops, inline_call_site, is_direct_call, is_in_try, summarize_callee,
    },
    often::Often,
};

/// The size a caller may reach by taking methods that have no other caller.
pub(super) const MAX_SOLE_CALLER_OPS: usize = 1000;

/// What the step needs from the program.
pub(super) struct Sole<'a, 'p, 'f> {
    pub(super) metadata: &'a ProgramMetadata,
    pub(super) provenance: &'a mut OpProvenance<'p>,
    pub(super) log: &'a mut DecisionLog,
    pub(super) param_facts: Option<&'a FieldFacts<'f>>,
    pub(super) marks_entries: bool,
    pub(super) often: &'a Often,
}

/// A call that can be taken.
struct Site {
    /// The loop depth of its block.
    depth: u32,
    block: Ptr<BasicBlock>,
    call: Ptr<Operation>,
    /// The callee's place among the module's functions.
    callee: usize,
    measured: Measured,
}

/// What a callee that can be copied adds to its caller.
#[derive(Clone, Copy)]
struct Measured {
    /// Its operations.
    size: usize,
    /// Its local slots.
    slots: usize,
}

/// The functions of a module in order, and by symbol.
struct Program {
    funcs: Vec<(String, FuncOp)>,
    index: FxHashMap<String, usize>,
}

impl Program {
    fn of(ctx: &Context, module: ModuleOp) -> Self {
        let funcs: Vec<(String, FuncOp)> = module
            .get_body(ctx, 0)
            .deref(ctx)
            .iter(ctx)
            .filter_map(|op| Operation::get_op::<FuncOp>(op, ctx))
            .map(|func| (func.get_symbol_name(ctx).to_string(), func))
            .collect();
        let index = funcs
            .iter()
            .enumerate()
            .map(|(i, (symbol, _))| (symbol.clone(), i))
            .collect();
        Self { funcs, index }
    }
}

/// What [`run`] did.
#[derive(Default)]
pub(super) struct Taken {
    /// The calls taken.
    pub(super) calls: usize,
    /// The callers changed, each once, in module order.
    pub(super) callers: Vec<FuncOp>,
}

/// Takes the calls described in the module documentation.
pub(super) fn run(ctx: &mut Context, module: ModuleOp, sole: Sole<'_, '_, '_>) -> Taken {
    let program = Program::of(ctx, module);
    let user: Vec<bool> = program
        .funcs
        .iter()
        .map(|(symbol, _)| {
            sole.provenance
                .func_methods
                .get(symbol)
                .is_some_and(|method| !is_library_class(&method.class))
        })
        .collect();
    // Whether the function at `i` is one that only a call can name.
    let called_only: Vec<bool> = (0..program.funcs.len())
        .map(|i| user[i] && sole.is_called_only(&program.funcs[i].0))
        .collect();
    let callee_of = |ctx: &Context, op: Ptr<Operation>, metadata: &ProgramMetadata| {
        if !is_direct_call(ctx, op) {
            return None;
        }
        let target = *program.index.get(&call_target(ctx, op, metadata)?)?;
        called_only[target].then_some(target)
    };

    let mut returns_new = ReturnsNew::default();
    // Most programs end here.
    let wanted = program.funcs.iter().enumerate().any(|(i, &(_, func))| {
        user[i]
            && ops_of(ctx, func).any(|op| {
                callee_of(ctx, op, sole.metadata)
                    .is_some_and(|target| returns_new.handled(ctx, op, &program, target))
            })
    });
    if !wanted {
        return Taken::default();
    }

    let (live, calls) = count_calls(ctx, &program, &called_only, sole.metadata);
    let traps = sole.param_facts.is_some();
    // Each callee is read when first asked about. `None` is one that can't be copied.
    let mut measured: FxHashMap<usize, Option<Measured>> = FxHashMap::default();
    let mut cyclic: Option<Vec<bool>> = None;
    let mut taken = vec![false; program.funcs.len()];
    let mut changed = Taken::default();

    for (caller, &(ref caller_symbol, caller_func)) in program.funcs.iter().enumerate() {
        if !user[caller] || !live[caller] || taken[caller] {
            continue;
        }
        let sites = sole.often.sites(sole.provenance, caller_symbol);
        let mut caller_ops = None;
        let mut slots = super::locals_end(ctx, caller_func);
        loop {
            let candidates: Vec<(Ptr<Operation>, usize)> = ops_of(ctx, caller_func)
                .filter_map(|op| {
                    let target = callee_of(ctx, op, sole.metadata)?;
                    (target != caller
                        && calls[target] == 1
                        && !is_in_try(ctx, op)
                        && returns_new.handled(ctx, op, &program, target))
                    .then_some((op, target))
                })
                .collect();
            if candidates.is_empty() {
                break;
            }
            let ops = *caller_ops.get_or_insert_with(|| count_func_ops(ctx, caller_func, traps));
            let dom = DomTree::build(ctx, caller_func);
            let depths = dom.loop_depths();
            let returning = reaching_a_return(ctx, caller_func, &dom);
            // The deepest site, and among those the first in block order.
            let mut best: Option<Site> = None;
            for &(op, target) in &candidates {
                let bb = op
                    .deref(ctx)
                    .get_parent_block()
                    .expect("a call is in a block");
                let depth = depths.get(&bb).copied().unwrap_or(0);
                if best.as_ref().is_some_and(|found| found.depth >= depth)
                    || !sites.runs_often(depth)
                    || !returning.contains(&bb)
                {
                    continue;
                }
                let (symbol, callee) = &program.funcs[target];
                let Some(callee) = *measured.entry(target).or_insert_with(|| {
                    sole.can_be_copied(ctx, symbol, *callee, traps)
                        .then(|| Measured {
                            size: count_func_ops(ctx, *callee, traps),
                            slots: super::locals_end(ctx, *callee),
                        })
                }) else {
                    continue;
                };
                if slots + callee.slots <= usize::from(u16::MAX)
                    && ops + callee.size <= MAX_SOLE_CALLER_OPS
                {
                    best = Some(Site {
                        depth,
                        block: bb,
                        call: op,
                        callee: target,
                        measured: callee,
                    });
                }
            }
            let Some(Site {
                block: bb,
                call: op,
                callee: target,
                measured: added,
                ..
            }) = best
            else {
                break;
            };
            // Asked last: it reads the whole program.
            if cyclic.get_or_insert_with(|| on_cycles(ctx, &program, &sole))[caller] {
                break;
            }
            let (symbol, callee) = &program.funcs[target];
            let offset = u16::try_from(slots).expect("checked against `u16::MAX` above");
            slots += added.slots;
            sole.log.forget_inline(op);
            inline_call_site(
                ctx,
                caller_func,
                bb,
                op,
                *callee,
                symbol,
                offset,
                sole.provenance,
                sole.param_facts,
                sole.marks_entries,
                Some(&mut *sole.log),
            );
            caller_ops = Some(ops + added.size);
            taken[target] = true;
            // What was read of the caller no longer holds.
            returns_new.0.remove(&caller);
            measured.remove(&caller);
            changed.calls += 1;
            if changed.callers.last() != Some(&caller_func) {
                changed.callers.push(caller_func);
            }
        }
    }

    for &func in &changed.callers {
        fold_checks_of_new_objects(ctx, func, sole.provenance);
    }
    if changed.calls > 0 {
        // The functions taken, and the copies without a caller, no longer say what runs.
        sole.log.gone.extend(
            (0..program.funcs.len())
                .filter(|&i| taken[i] || (called_only[i] && !live[i]))
                .map(|i| program.funcs[i].0.clone()),
        );
    }
    changed
}

impl Sole<'_, '_, '_> {
    /// Whether `symbol` is a method that no table, registration or initialization names.
    fn is_called_only(&self, symbol: &str) -> bool {
        let Some(id) = self.provenance.func_methods.get(symbol) else {
            return false;
        };
        // A generated function shares the method of the code that made it.
        if mangle_method_symbol(&id.class, &id.name, &id.descriptor) != symbol
            || symbol == self.metadata.entry_symbol
            || self.metadata.clinit_symbols.iter().any(|c| c == symbol)
        {
            return false;
        }
        self.metadata.get(&id.class).is_some_and(|class| {
            // The runtime calls an enum's `values()` to read a switch label.
            !(id.name == "values" && class.super_name.as_deref() == Some("java/lang/Enum"))
                && class.methods.iter().any(|method| {
                    method.name == id.name
                        && method.descriptor == id.descriptor
                        && !method.is_virtual()
                })
        })
    }

    /// Whether a copy of `func` can stand for a call to it, whatever its size.
    fn can_be_copied(&self, ctx: &Context, symbol: &str, func: FuncOp, traps: bool) -> bool {
        let summary = summarize_callee(
            ctx,
            symbol,
            func,
            self.metadata,
            traps,
            super::inline::Round::Checked,
        );
        matches!(
            summary.blocker,
            None | Some(
                InlineBlocker::CalleeTooLarge { .. } | InlineBlocker::CalleeTooManyBlocks { .. }
            )
        )
    }
}

/// A callee checks its parameter for null, and the argument is now an object made right there.
/// Scalar replacement takes a fold check with the allocation, and not a null check.
fn fold_checks_of_new_objects(ctx: &mut Context, func: FuncOp, provenance: &mut OpProvenance<'_>) {
    let checks: Vec<Ptr<Operation>> = ops_of(ctx, func)
        .filter(|&op| {
            Operation::is_op::<JavaNullCheckOp>(op, ctx)
                && is_new(ctx, op.deref(ctx).get_operand(0))
        })
        .collect();
    let mut dropped_check = false;
    for check in checks {
        let value = check.deref(ctx).get_operand(0);
        let fold = JavaNonnullFoldCheckOp::for_receiver(ctx, value);
        fold.get_operation().insert_before(ctx, check);
        provenance.replace(check, fold.get_operation());
        // A fold check cannot throw.
        dropped_check |= drop_covering_check(ctx, check);
        Operation::erase(check, ctx);
    }
    if dropped_check {
        erase_unreachable_blocks(ctx, func);
    }
}

fn ops_of(ctx: &Context, func: FuncOp) -> impl Iterator<Item = Ptr<Operation>> {
    func.get_region(ctx)
        .deref(ctx)
        .iter(ctx)
        .flat_map(move |bb| bb.deref(ctx).iter(ctx))
}

/// Whether `value` is an object created in this function.
fn is_new(ctx: &Context, mut value: Value) -> bool {
    while let Some(op) = value.defining_op() {
        if !Operation::is_op::<JavaUpcastOp>(op, ctx) {
            return Operation::is_op::<JavaNewOp>(op, ctx);
        }
        value = op.deref(ctx).get_operand(0);
    }
    false
}

/// Whether each function asked about has one return, of an object it creates. A body is read once,
/// however many calls it has.
#[derive(Default)]
struct ReturnsNew(FxHashMap<usize, bool>);

impl ReturnsNew {
    /// Whether the call `op` of the function at `target` passes a new object, or returns one that
    /// the caller only reads fields of. A constructor's receiver is new at every call and does not
    /// count.
    fn handled(
        &mut self,
        ctx: &Context,
        op: Ptr<Operation>,
        program: &Program,
        target: usize,
    ) -> bool {
        let constructs = Operation::get_op::<JavaInvokeSpecialOp>(op, ctx)
            .is_some_and(|call| call.name(ctx) == "<init>");
        let passes = op
            .deref(ctx)
            .operands()
            .skip(usize::from(constructs))
            .any(|argument| is_new(ctx, argument));
        if passes || op.deref(ctx).get_num_results() == 0 {
            return passes;
        }
        let result = op.deref(ctx).get_result(0);
        let only_read = result.uses(ctx).iter().all(|used| {
            let user = used.user_op();
            Operation::is_op::<JavaGetFieldOp>(user, ctx)
                || Operation::is_op::<JavaNullCheckOp>(user, ctx)
                || Operation::is_op::<JavaDispatchCheckOp>(user, ctx)
                // Proof checks add these two and the ones below, and must not change what
                // is taken.
                || Operation::is_op::<JavaFieldFactCheckOp>(user, ctx)
                || escape::goes_with_allocation(ctx, user)
        });
        only_read
            && *self
                .0
                .entry(target)
                .or_insert_with(|| returns_one_new_object(ctx, program.funcs[target].1))
    }
}

fn returns_one_new_object(ctx: &Context, func: FuncOp) -> bool {
    let mut returns = ops_of(ctx, func).filter(|&op| Operation::is_op::<JavaReturnOp>(op, ctx));
    let (Some(only), None) = (returns.next(), returns.next()) else {
        return false;
    };
    only.deref(ctx).get_num_operands() == 1 && is_new(ctx, only.deref(ctx).get_operand(0))
}

/// The functions that run, and how many calls of each the live ones make. A function that only
/// a call can name is live when a live function calls it, and every other one is.
fn count_calls(
    ctx: &Context,
    program: &Program,
    called_only: &[bool],
    metadata: &ProgramMetadata,
) -> (Vec<bool>, Vec<usize>) {
    let mut live: Vec<bool> = called_only.iter().map(|&only| !only).collect();
    let mut calls = vec![0usize; live.len()];
    let mut work: Vec<usize> = (0..live.len()).filter(|&i| live[i]).collect();
    while let Some(i) = work.pop() {
        for op in ops_of(ctx, program.funcs[i].1) {
            // A virtual call of a private method may stay one, so it counts as more than one.
            let (target, weight) = if let Some(target) = call_target(ctx, op, metadata) {
                (target, 1)
            } else if let Some(call) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
                let (owner, name) = (call.owner(ctx), call.name(ctx));
                match metadata.special_call_target(&owner, &name, &call.descriptor(ctx)) {
                    Some(target) => (target.method.symbol.clone(), 2),
                    None => continue,
                }
            } else if let Some(call) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
                let (owner, name) = (call.owner(ctx), call.name(ctx));
                match metadata.special_call_target(&owner, &name, &call.descriptor(ctx)) {
                    Some(target) => (target.method.symbol.clone(), 2),
                    None => continue,
                }
            } else {
                continue;
            };
            let Some(&target) = program.index.get(&target) else {
                continue;
            };
            calls[target] += weight;
            if !live[target] {
                live[target] = true;
                work.push(target);
            }
        }
    }
    (live, calls)
}

/// The functions on a cycle of calls. A virtual or interface call is taken to reach every method
/// with its name and descriptor, through one node for each, so the graph stays linear. A call to
/// C is taken to reach every callback, through the method that runs them.
fn on_cycles(ctx: &Context, program: &Program, sole: &Sole<'_, '_, '_>) -> Vec<bool> {
    let count = program.funcs.len();
    let mut edges: Vec<Vec<Option<usize>>> = vec![Vec::new(); count];
    let mut dispatch: FxHashMap<(String, String), usize> = FxHashMap::default();
    let callbacks = program
        .index
        .get(crate::upcalls::RUN_SYMBOL.as_str())
        .copied();
    for (i, &(_, func)) in program.funcs.iter().enumerate() {
        for op in ops_of(ctx, func) {
            let signature = if let Some(call) = Operation::get_op::<JavaInvokeVirtualOp>(op, ctx) {
                (call.name(ctx), call.descriptor(ctx))
            } else if let Some(call) = Operation::get_op::<JavaInvokeInterfaceOp>(op, ctx) {
                (call.name(ctx), call.descriptor(ctx))
            } else {
                if Operation::is_op::<JavaCCallOp>(op, ctx) {
                    edges[i].push(callbacks);
                } else if let Some(target) = call_target(ctx, op, sole.metadata) {
                    edges[i].push(program.index.get(&target).copied());
                }
                continue;
            };
            let next = edges.len();
            let node = *dispatch.entry(signature).or_insert(next);
            if node == next {
                edges.push(Vec::new());
            }
            edges[i].push(Some(node));
        }
    }
    // The class that a lambda becomes lists its method here too, under the name a call uses.
    for method in sole.metadata.classes.iter().flat_map(|c| &c.methods) {
        if let Some(&i) = program.index.get(&method.symbol)
            && let Some(&node) = dispatch.get(&(method.name.clone(), method.descriptor.clone()))
        {
            edges[node].push(Some(i));
        }
    }
    let mut cyclic = vec![false; count];
    for component in crate::stack_check::strongly_connected(&edges) {
        if component.len() > 1 || edges[component[0]].contains(&Some(component[0])) {
            for node in component.into_iter().filter(|&node| node < count) {
                cyclic[node] = true;
            }
        }
    }
    cyclic
}

/// The blocks of `func` from which some path returns. A call anywhere else is on the way to a
/// throw.
fn reaching_a_return(ctx: &Context, func: FuncOp, dom: &DomTree) -> FxHashSet<Ptr<BasicBlock>> {
    let mut reaching = FxHashSet::default();
    let mut work: Vec<Ptr<BasicBlock>> = func
        .get_region(ctx)
        .deref(ctx)
        .iter(ctx)
        .filter(|bb| {
            bb.deref(ctx)
                .iter(ctx)
                .last()
                .is_some_and(|last| Operation::is_op::<JavaReturnOp>(last, ctx))
        })
        .collect();
    reaching.extend(work.iter().copied());
    while let Some(bb) = work.pop() {
        for &pred in dom.preds(bb) {
            if reaching.insert(pred) {
                work.push(pred);
            }
        }
    }
    reaching
}

#[cfg(test)]
mod tests {
    use brolga_frontend::java_dialect::{JavaCheckExceptionOp, JavaRefType, JavaUnwindReturnOp};
    use pliron::{builtin::types::FunctionType, r#type::TypeHandle};

    use super::*;
    use crate::opt::{
        OpFrames,
        check_exception::{Pass, verify_after},
    };

    /// No program reaches this: an object a `try` checks for null came out of an inlined call, so
    /// it is a block argument and not the `java.new` itself.
    #[test]
    fn a_covered_null_check_of_a_new_object_drops_its_exception_check() {
        for upcast in [false, true] {
            let ctx = &mut Context::new();
            let module = ModuleOp::new(ctx, "m".try_into().unwrap());
            let fty = FunctionType::get(ctx, vec![], vec![]);
            let func = FuncOp::new(ctx, "f".try_into().unwrap(), fty);
            module.append_operation(ctx, func.get_operation(), 0);
            let entry = func.get_entry_block(ctx);
            let region = func.get_region(ctx);
            let [normal, handler] = std::array::from_fn(|_| {
                let block = BasicBlock::new(ctx, None, vec![]);
                block.insert_at_back(region, ctx);
                block
            });
            JavaReturnOp::new(ctx, None)
                .get_operation()
                .insert_at_back(normal, ctx);
            JavaUnwindReturnOp::new(ctx)
                .get_operation()
                .insert_at_back(handler, ctx);

            let new = JavaNewOp::new(ctx, "A".to_owned()).get_operation();
            new.insert_at_back(entry, ctx);
            let mut value = new.deref(ctx).get_result(0);
            if upcast {
                let ty: TypeHandle = JavaRefType::get(ctx, "B".to_owned()).into();
                let up = JavaUpcastOp::new(ctx, value, ty).get_operation();
                up.insert_at_back(entry, ctx);
                value = up.deref(ctx).get_result(0);
            }
            JavaNullCheckOp::new(ctx, value)
                .get_operation()
                .insert_at_back(entry, ctx);
            JavaCheckExceptionOp::new(ctx, normal, handler)
                .get_operation()
                .insert_at_back(entry, ctx);
            verify_after(ctx, module, Pass::Inline).unwrap();

            let mut provenance = OpProvenance {
                locations: &mut FxHashMap::default(),
                methods: &mut FxHashMap::default(),
                func_methods: &FxHashMap::default(),
                frames: &mut OpFrames::default(),
            };
            fold_checks_of_new_objects(ctx, func, &mut provenance);

            verify_after(ctx, module, Pass::Inline).unwrap();
            assert!(!ops_of(ctx, func).any(|op| Operation::is_op::<JavaNullCheckOp>(op, ctx)));
            assert!(!ops_of(ctx, func).any(|op| Operation::is_op::<JavaCheckExceptionOp>(op, ctx)));
        }
    }
}
