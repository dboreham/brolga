//! Intraprocedural Escape Analysis and Scalar Replacement of Aggregates (EA/SRA)
//! on the `java` dialect. Eliminates non-escaping `java.new` allocations by replacing
//! their instance fields with virtual local slots (later promoted to SSA registers).

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::{
    ClassOrigin, ProgramMetadata,
    descriptor::JvmType,
    java_dialect::{
        JavaArraySetOp, JavaBinOp, JavaBinOpKind, JavaBrOp, JavaCheckCastOp, JavaCheckReceiverOp,
        JavaCmpPred, JavaCondBrOp, JavaConstDoubleOp, JavaConstFloatOp, JavaConstIntOp,
        JavaConstLongOp, JavaConstNullOp, JavaDispatchCheckOp, JavaFieldFactCheckOp,
        JavaFieldValueFactCheckOp, JavaGetFieldOp, JavaInstanceOfOp, JavaInvokeInterfaceOp,
        JavaInvokeSpecialOp, JavaInvokeStaticOp, JavaInvokeVirtualOp, JavaLocalLoadOp,
        JavaLocalStoreOp, JavaNewOp, JavaNonnullFoldCheckOp, JavaNonnullReturnCheckOp,
        JavaParamFactCheckOp, JavaPutFieldOp, JavaPutStaticOp, JavaRefCmpOp, JavaReturnOp,
        JavaSwitchOp, JavaThrowOp, JavaUnaryOp, JavaUnaryOpKind, JavaUpcastOp, jvm_type_to_pliron,
    },
    shown,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{
            BranchOpInterface, OneRegionInterface, OneResultInterface, SingleBlockRegionInterface,
        },
        ops::{FuncOp, ModuleOp},
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    region::Region,
    r#type::Typed,
    value::Value,
};

use crate::opt::{
    OpProvenance,
    check_exception::{drop_covering_check, erase_unreachable_blocks},
    decisions::{DecisionLog, EscapeRecord, EscapeUse},
    field_facts::FieldKey,
};

/// What scalar replacement removed: the number of heap allocations, and the functions they were
/// in, which are the only ones with new locals to promote.
pub struct ScalarReplaced {
    pub eliminated: usize,
    pub funcs: Vec<FuncOp>,
}

/// Runs Escape Analysis + Scalar Replacement across all functions in `module`. Each eligible
/// allocation that escapes is recorded in `log` with its escaping use.
pub fn run_escape_sra(
    ctx: &mut Context,
    module: ModuleOp,
    metadata: &ProgramMetadata,
    provenance: &mut OpProvenance<'_>,
    log: &mut DecisionLog,
) -> ScalarReplaced {
    let top_ops: Vec<Ptr<Operation>> = module.get_body(ctx, 0).deref(ctx).iter(ctx).collect();
    let mut replaced = ScalarReplaced {
        eliminated: 0,
        funcs: Vec::new(),
    };

    for op_ptr in top_ops {
        let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) else {
            continue;
        };
        let eliminated = run_escape_sra_in_func(ctx, func, metadata, provenance, log);
        if eliminated > 0 {
            replaced.eliminated += eliminated;
            replaced.funcs.push(func);
        }
    }

    replaced
}

fn run_escape_sra_in_func(
    ctx: &mut Context,
    func: FuncOp,
    metadata: &ProgramMetadata,
    provenance: &mut OpProvenance<'_>,
    log: &mut DecisionLog,
) -> usize {
    let mut next_slot = u16::try_from(super::locals_end(ctx, func))
        .expect("a method's locals fit JVM slot numbers");
    let mut new_ops: Vec<Ptr<Operation>> = Vec::new();
    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for op_ptr in bb.deref(ctx).iter(ctx) {
            if Operation::is_op::<JavaNewOp>(op_ptr, ctx) {
                new_ops.push(op_ptr);
            }
        }
    }

    if new_ops.is_empty() {
        return 0;
    }

    let mut eliminated = 0;
    let mut dropped_any = false;
    let mut order = log
        .is_on()
        .then(|| program_order(ctx, func.get_region(ctx)));
    for new_op_ptr in new_ops {
        match try_scalar_replace(
            ctx,
            new_op_ptr,
            metadata,
            provenance,
            order.as_ref(),
            &mut next_slot,
        ) {
            Outcome::Replaced {
                dropped_check,
                dispatch_checks,
            } => {
                if order.is_some() {
                    order = Some(program_order(ctx, func.get_region(ctx)));
                }
                eliminated += 1;
                dropped_any |= dropped_check;
                for (check, class) in dispatch_checks {
                    log.dispatch_check_dropped(check, class);
                }
            }
            Outcome::NotEligible => {}
            Outcome::OutOfSlots => log.out_of_slots(new_op_ptr),
            Outcome::Escapes(use_kind, at) => {
                let (use_kind, at) = match thrown_at(ctx, new_op_ptr) {
                    Some(throw) => (EscapeUse::Thrown, throw),
                    None => (use_kind, at),
                };
                log.escape(new_op_ptr, || EscapeRecord { use_kind, at });
            }
        }
    }
    if dropped_any {
        erase_unreachable_blocks(ctx, func);
    }
    eliminated
}

/// Each op of `region`, numbered in block layout order. Use lists keep no stable order: proof
/// checks add uses and erasing an op reorders them. When the decision log is on, uses are visited
/// in this order, so the escaping use it records is stable. Whether an allocation is replaced
/// does not depend on the order: comparisons are judged after the walk has found all aliases, and
/// the field-store check made during the walk is repeated then. Builds without the log visit
/// uses as they come.
fn program_order(ctx: &Context, region: Ptr<Region>) -> FxHashMap<Ptr<Operation>, usize> {
    region
        .deref(ctx)
        .iter(ctx)
        .flat_map(|bb| bb.deref(ctx).iter(ctx).collect::<Vec<_>>())
        .enumerate()
        .map(|(i, op)| (op, i))
        .collect()
}

/// The `throw` that throws the allocation of `new_op`, through upcasts and casts. A thrown object
/// is recorded as thrown even when another use, such as its superclass constructor, comes first.
fn thrown_at(ctx: &Context, new_op: Ptr<Operation>) -> Option<Ptr<Operation>> {
    let mut seen = FxHashSet::default();
    let mut worklist = vec![new_op.deref(ctx).get_result(0)];
    while let Some(val) = worklist.pop() {
        if !seen.insert(val) {
            continue;
        }
        for u in val.uses(ctx) {
            let user = u.user_op();
            if Operation::is_op::<JavaThrowOp>(user, ctx) {
                return Some(user);
            }
            if Operation::is_op::<JavaUpcastOp>(user, ctx)
                || Operation::is_op::<JavaCheckCastOp>(user, ctx)
            {
                worklist.push(user.deref(ctx).get_result(0));
            }
        }
    }
    None
}

/// Whether `user` only checks that a reference is not null. An allocation never is, so scalar
/// replacement erases such a check with it.
pub(super) fn goes_with_allocation(ctx: &Context, user: Ptr<Operation>) -> bool {
    Operation::is_op::<JavaNonnullReturnCheckOp>(user, ctx)
        || Operation::is_op::<JavaNonnullFoldCheckOp>(user, ctx)
        || Operation::is_op::<JavaParamFactCheckOp>(user, ctx)
        || Operation::is_op::<JavaFieldValueFactCheckOp>(user, ctx)
}

enum Outcome {
    /// Replaced, and whether the allocation, a field access or a cast it erased had a
    /// `java.check_exception`. `dispatch_checks` are the `java.dispatch_check`s on the allocation
    /// that went with it, each with the allocation's class.
    Replaced {
        dropped_check: bool,
        dispatch_checks: Vec<(Ptr<Operation>, String)>,
    },
    /// The allocation's class is not one scalar replacement handles.
    NotEligible,
    /// The allocation escapes through this use at this op.
    Escapes(EscapeUse, Ptr<Operation>),
    /// The fields would need local slot numbers past `u16::MAX`.
    OutOfSlots,
}

/// How a use of the allocation that scalar replacement cannot rewrite lets it escape.
fn escaping_use(ctx: &Context, user: Ptr<Operation>) -> EscapeUse {
    let call = |owner: String, name: String, descriptor: String| {
        let shown = shown(&owner, &name, &descriptor);
        EscapeUse::PassedToCall {
            owner: shown.owner.to_owned(),
            name: shown.name.to_owned(),
        }
    };
    if let Some(op) = Operation::get_op::<JavaInvokeStaticOp>(user, ctx) {
        call(op.owner(ctx), op.name(ctx), op.descriptor(ctx))
    } else if let Some(op) = Operation::get_op::<JavaInvokeSpecialOp>(user, ctx) {
        call(op.owner(ctx), op.name(ctx), op.descriptor(ctx))
    } else if let Some(op) = Operation::get_op::<JavaInvokeVirtualOp>(user, ctx) {
        call(op.owner(ctx), op.name(ctx), op.descriptor(ctx))
    } else if let Some(op) = Operation::get_op::<JavaInvokeInterfaceOp>(user, ctx) {
        call(op.owner(ctx), op.name(ctx), op.descriptor(ctx))
    } else if Operation::is_op::<JavaReturnOp>(user, ctx) {
        EscapeUse::Returned
    } else if Operation::is_op::<JavaThrowOp>(user, ctx) {
        EscapeUse::Thrown
    } else if let Some(op) = Operation::get_op::<JavaPutStaticOp>(user, ctx) {
        EscapeUse::StoredInStaticField {
            owner: op.owner(ctx),
            name: op.name(ctx),
        }
    } else if Operation::is_op::<JavaArraySetOp>(user, ctx) {
        EscapeUse::StoredInArray
    } else if Operation::is_op::<JavaBrOp>(user, ctx)
        || Operation::is_op::<JavaCondBrOp>(user, ctx)
        || Operation::is_op::<JavaSwitchOp>(user, ctx)
    {
        EscapeUse::MergedAtBranch
    } else if Operation::is_op::<JavaLocalStoreOp>(user, ctx) {
        EscapeUse::StoredInLocal
    } else {
        EscapeUse::Other {
            op: Operation::get_opid(user, ctx).to_string(),
        }
    }
}

/// An edge that passes an alias of the allocation to argument `arg` of `block`, through operand
/// `arg` of successor `succ` of `branch`.
struct PassThrough {
    branch: Ptr<Operation>,
    succ: usize,
    block: Ptr<BasicBlock>,
    arg: usize,
}

impl PassThrough {
    fn remove_operand(&self, ctx: &mut Context) {
        if let Some(br) = Operation::get_op::<JavaBrOp>(self.branch, ctx) {
            br.remove_successor_operand(ctx, self.succ, self.arg);
        } else {
            Operation::get_op::<JavaCondBrOp>(self.branch, ctx)
                .expect("a pass-through edge is a br or a cond_br")
                .remove_successor_operand(ctx, self.succ, self.arg);
        }
    }
}

/// The edge that operand `opd_idx` of `user` passes along, when `user` is a `java.br` or
/// `java.cond_br` and the target block has no other incoming edge. A `java.switch` passes the
/// same operands to every target, so it is not followed.
fn pass_through(ctx: &Context, user: Ptr<Operation>, opd_idx: usize) -> Option<PassThrough> {
    let ranges = if let Some(br) = Operation::get_op::<JavaBrOp>(user, ctx) {
        vec![br.successor_operand_range(ctx, 0)]
    } else {
        let cond = Operation::get_op::<JavaCondBrOp>(user, ctx)?;
        vec![
            cond.successor_operand_range(ctx, 0),
            cond.successor_operand_range(ctx, 1),
        ]
    };
    let (succ, range) = ranges
        .into_iter()
        .enumerate()
        .find(|(_, range)| range.contains(&opd_idx))?;
    let block = user.deref(ctx).get_successor(succ);
    (block.uses(ctx).len() == 1).then(|| PassThrough {
        branch: user,
        succ,
        block,
        arg: opd_idx - range.start,
    })
}

fn field_store(ctx: &Context, put: Ptr<Operation>) -> EscapeUse {
    let pf = Operation::get_op::<JavaPutFieldOp>(put, ctx).expect("expected JavaPutFieldOp");
    EscapeUse::StoredInField {
        owner: pf.owner(ctx),
        name: pf.name(ctx),
    }
}

fn try_scalar_replace(
    ctx: &mut Context,
    new_op_ptr: Ptr<Operation>,
    metadata: &ProgramMetadata,
    provenance: &mut OpProvenance<'_>,
    order: Option<&FxHashMap<Ptr<Operation>, usize>>,
    next_slot: &mut u16,
) -> Outcome {
    let new_op = Operation::get_op::<JavaNewOp>(new_op_ptr, ctx).expect("expected JavaNewOp");
    let class_name = new_op.class_name(ctx);
    let Some(cls_info) = metadata.get(&class_name) else {
        return Outcome::NotEligible;
    };
    if cls_info.origin != ClassOrigin::User || cls_info.is_interface || cls_info.is_abstract {
        return Outcome::NotEligible;
    }

    // Collect all instance fields along the inheritance chain.
    let mut all_fields: Vec<(String, String, String, JvmType)> = Vec::new();
    let mut cur = Some(class_name.as_str());
    while let Some(cname) = cur {
        let Some(info) = metadata.get(cname) else {
            return Outcome::NotEligible;
        };
        for f in &info.instance_fields {
            all_fields.push((
                info.name.clone(),
                f.name.clone(),
                f.descriptor.clone(),
                f.jvm_type.clone(),
            ));
        }
        cur = info.super_name.as_deref();
    }

    // Trace all transitive uses of the allocated reference (and upcast/checkcast aliases).
    let alloc_val = new_op.get_result(ctx);
    let mut alias_set: FxHashSet<Value> = FxHashSet::default();
    let mut alias_ops: Vec<Ptr<Operation>> = Vec::new();
    let mut worklist: Vec<Value> = vec![alloc_val];
    alias_set.insert(alloc_val);

    let mut field_gets: Vec<(Ptr<Operation>, (String, String, String))> = Vec::new();
    let mut fact_checks: Vec<(Ptr<Operation>, (String, String, String))> = Vec::new();
    let mut field_puts: Vec<(Ptr<Operation>, (String, String, String))> = Vec::new();
    let mut instanceofs: Vec<(Ptr<Operation>, bool)> = Vec::new();
    let mut ref_cmps: Vec<(Ptr<Operation>, i32)> = Vec::new();
    let mut alias_cmps: Vec<(Ptr<Operation>, i32)> = Vec::new();
    let mut dispatch_checks: Vec<Ptr<Operation>> = Vec::new();
    let mut nonnull_checks: Vec<Ptr<Operation>> = Vec::new();
    let mut receiver_checks: Vec<Ptr<Operation>> = Vec::new();
    let mut seen_users: FxHashSet<Ptr<Operation>> = FxHashSet::default();
    let mut edges: Vec<PassThrough> = Vec::new();

    while let Some(val) = worklist.pop() {
        let mut uses = val.uses(ctx);
        if let Some(order) = order {
            uses.sort_by_cached_key(|u| (order[&u.user_op()], u.find_index(ctx)));
        }
        for u in uses {
            let user = u.user_op();
            let opd_idx = u.find_index(ctx);

            if let Some(up) = Operation::get_op::<JavaUpcastOp>(user, ctx) {
                let res = up.get_result(ctx);
                if alias_set.insert(res) {
                    alias_ops.push(user);
                    worklist.push(res);
                }
                continue;
            }
            if let Some(cc) = Operation::get_op::<JavaCheckCastOp>(user, ctx) {
                let target = cc.target(ctx);
                if !metadata.is_subtype(&class_name, &target) {
                    return Outcome::Escapes(EscapeUse::CastToOtherType { target }, user);
                }
                let res = cc.get_result(ctx);
                if alias_set.insert(res) {
                    alias_ops.push(user);
                    worklist.push(res);
                }
                continue;
            }
            // The check passes for this exact class or throws, and in the second case the
            // allocation stays.
            if let Some(check) = Operation::get_op::<JavaCheckReceiverOp>(user, ctx) {
                let target = check.interface(ctx);
                if !metadata.is_subtype(&class_name, &target) {
                    return Outcome::Escapes(EscapeUse::CastToOtherType { target }, user);
                }
                if seen_users.insert(user) {
                    receiver_checks.push(user);
                }
                continue;
            }
            if let Some(gf) = Operation::get_op::<JavaGetFieldOp>(user, ctx) {
                if opd_idx != 0 {
                    return Outcome::Escapes(escaping_use(ctx, user), user);
                }
                let owner = gf.owner(ctx);
                let name = gf.name(ctx);
                let desc = gf.descriptor(ctx);
                let Some(declarer) = metadata
                    .resolve_field(&owner, &name, &desc)
                    .filter(|r| !r.is_static)
                    .map(|r| r.declarer.name.as_str())
                else {
                    return Outcome::Escapes(escaping_use(ctx, user), user);
                };
                if seen_users.insert(user) {
                    field_gets.push((user, (declarer.to_owned(), name, desc)));
                }
                continue;
            }
            // A constructor's field check reads the field, so it becomes a check of the slot.
            if let Some(check) = Operation::get_op::<JavaFieldFactCheckOp>(user, ctx) {
                let name = check.name(ctx);
                let desc = check.descriptor(ctx);
                let declarer = metadata
                    .resolve_field(&check.owner(ctx), &name, &desc)
                    .filter(|r| !r.is_static)
                    .expect("a field with a fact resolves")
                    .declarer
                    .name
                    .clone();
                if seen_users.insert(user) {
                    fact_checks.push((user, (declarer, name, desc)));
                }
                continue;
            }
            if let Some(pf) = Operation::get_op::<JavaPutFieldOp>(user, ctx) {
                // Storing the allocated object as the *value* operand (index 1) escapes it.
                if opd_idx != 0 {
                    return Outcome::Escapes(field_store(ctx, user), user);
                }
                let stored_val = user.deref(ctx).get_operand(1);
                if alias_set.contains(&stored_val) {
                    return Outcome::Escapes(field_store(ctx, user), user);
                }
                let owner = pf.owner(ctx);
                let name = pf.name(ctx);
                let desc = pf.descriptor(ctx);
                let Some(declarer) = metadata
                    .resolve_field(&owner, &name, &desc)
                    .filter(|r| !r.is_static)
                    .map(|r| r.declarer.name.as_str())
                else {
                    return Outcome::Escapes(escaping_use(ctx, user), user);
                };
                if seen_users.insert(user) {
                    field_puts.push((user, (declarer.to_owned(), name, desc)));
                }
                continue;
            }
            // The check marks a call devirtualized on this exact class, and it goes with the
            // allocation.
            if Operation::is_op::<JavaDispatchCheckOp>(user, ctx) {
                if seen_users.insert(user) {
                    dispatch_checks.push(user);
                }
                continue;
            }
            // An allocation is never null, so its return, fold and value checks go with it and
            // lose nothing.
            if goes_with_allocation(ctx, user) {
                if seen_users.insert(user) {
                    nonnull_checks.push(user);
                }
                continue;
            }
            if let Some(io) = Operation::get_op::<JavaInstanceOfOp>(user, ctx) {
                let target = io.target(ctx);
                let result = metadata.is_subtype(&class_name, &target);
                if seen_users.insert(user) {
                    instanceofs.push((user, result));
                }
                continue;
            }
            if let Some(rc) = Operation::get_op::<JavaRefCmpOp>(user, ctx) {
                let lhs = user.deref(ctx).get_operand(0);
                let rhs = user.deref(ctx).get_operand(1);
                let pred = rc.pred(ctx);
                let other = if opd_idx == 0 { rhs } else { lhs };
                let other_is_null = other
                    .defining_op()
                    .is_some_and(|d| Operation::is_op::<JavaConstNullOp>(d, ctx));
                if other_is_null {
                    let folded = match pred {
                        JavaCmpPred::Eq => 0,
                        JavaCmpPred::Ne => 1,
                        _ => return Outcome::Escapes(EscapeUse::ComparedWithOther, user),
                    };
                    if seen_users.insert(user) {
                        ref_cmps.push((user, folded));
                    }
                    continue;
                }
                // Whether the other operand is an alias is known only once the walk has found
                // every alias, so the comparison is decided after it.
                let folded = match pred {
                    JavaCmpPred::Eq => 1,
                    JavaCmpPred::Ne => 0,
                    _ => return Outcome::Escapes(EscapeUse::ComparedWithOther, user),
                };
                if seen_users.insert(user) {
                    alias_cmps.push((user, folded));
                }
                continue;
            }

            // An edge into a block with one incoming edge passes the value on without a merge, so
            // the block argument is one more alias.
            if let Some(edge) = pass_through(ctx, user, opd_idx) {
                let arg = edge.block.deref(ctx).get_argument(edge.arg);
                if alias_set.insert(arg) {
                    worklist.push(arg);
                    edges.push(edge);
                }
                continue;
            }

            // Any other operation (calls, returns, throws, arrays, stores, branches) escapes.
            return Outcome::Escapes(escaping_use(ctx, user), user);
        }
    }

    // The alias set is complete now. A field store of any alias escapes, and a comparison folds
    // only when both operands are aliases.
    for &(put_op, _) in &field_puts {
        let stored_val = put_op.deref(ctx).get_operand(1);
        if alias_set.contains(&stored_val) {
            return Outcome::Escapes(field_store(ctx, put_op), put_op);
        }
    }
    for (cmp, folded) in alias_cmps {
        let operands = cmp.deref(ctx).operands().collect::<Vec<_>>();
        if !operands.iter().all(|v| alias_set.contains(v)) {
            return Outcome::Escapes(EscapeUse::ComparedWithOther, cmp);
        }
        ref_cmps.push((cmp, folded));
    }

    // Slot numbers are `u16`, and the slot after the last field must fit too.
    let Some(end) = usize::from(*next_slot)
        .checked_add(all_fields.len())
        .and_then(|end| u16::try_from(end).ok())
    else {
        return Outcome::OutOfSlots;
    };

    // Allocate one virtual local slot per instance field and default-initialize it at `new_op`.
    let mut field_slots: FxHashMap<(String, String, String), (u16, &JvmType)> =
        FxHashMap::default();
    for ((declarer, name, desc, jvm_ty), slot) in all_fields.iter().zip(*next_slot..end) {
        field_slots.insert(
            (declarer.clone(), name.clone(), desc.clone()),
            (slot, jvm_ty),
        );

        let zero_val = emit_default_zero_before(ctx, new_op_ptr, jvm_ty);
        let init_store = JavaLocalStoreOp::new(ctx, slot, zero_val);
        init_store.get_operation().insert_before(ctx, new_op_ptr);
    }
    *next_slot = end;

    let mut dropped_check = false;
    for (put_op, key) in field_puts {
        let (slot, jvm_ty) = field_slots[&key];
        let val = put_op.deref(ctx).get_operand(1);
        let val = narrow_for_field(ctx, put_op, val, jvm_ty);
        let store = JavaLocalStoreOp::new(ctx, slot, val);
        store.get_operation().insert_before(ctx, put_op);
        dropped_check |= drop_covering_check(ctx, put_op);
        Operation::erase(put_op, ctx);
    }

    for (get_op, key) in field_gets {
        let (slot, _) = field_slots[&key];
        let res = get_op.deref(ctx).get_result(0);
        let ty = res.get_type(ctx);
        let load = JavaLocalLoadOp::new(ctx, slot, ty);
        load.get_operation().insert_before(ctx, get_op);
        res.replace_all_uses_with(ctx, &load.get_result(ctx));
        dropped_check |= drop_covering_check(ctx, get_op);
        Operation::erase(get_op, ctx);
    }

    for (check_op, key) in fact_checks {
        let (slot, jvm_ty) = field_slots[&key];
        let ty = jvm_type_to_pliron(ctx, jvm_ty);
        let load = JavaLocalLoadOp::new(ctx, slot, ty);
        load.get_operation().insert_before(ctx, check_op);
        let (declarer, name, desc) = key;
        let field = FieldKey::resolve(metadata, &declarer, &name, &desc, false)
            .expect("a field with a fact resolves")
            .display_name();
        let check = JavaFieldValueFactCheckOp::new(ctx, load.get_result(ctx), field);
        check.get_operation().insert_before(ctx, check_op);
        provenance.replace(check_op, check.get_operation());
        Operation::erase(check_op, ctx);
    }

    for (io_op, is_match) in instanceofs {
        let k = JavaConstIntOp::new(ctx, i32::from(is_match));
        k.get_operation().insert_before(ctx, io_op);
        let res = io_op.deref(ctx).get_result(0);
        res.replace_all_uses_with(ctx, &k.get_result(ctx));
        Operation::erase(io_op, ctx);
    }

    for (rc_op, folded) in ref_cmps {
        let k = JavaConstIntOp::new(ctx, folded);
        k.get_operation().insert_before(ctx, rc_op);
        let res = rc_op.deref(ctx).get_result(0);
        res.replace_all_uses_with(ctx, &k.get_result(ctx));
        Operation::erase(rc_op, ctx);
    }

    for &check in dispatch_checks.iter().chain(&nonnull_checks) {
        Operation::erase(check, ctx);
    }
    for check in receiver_checks {
        dropped_check |= drop_covering_check(ctx, check);
        Operation::erase(check, ctx);
    }

    // Drop the operands that pass an alias along an edge, then the alias ops (in reverse discovery
    // order), then the block arguments those edges fed, and finally the dead `java.new`. Arguments
    // go from the highest index down, so earlier indices stay valid.
    edges.sort_by_key(|edge| std::cmp::Reverse(edge.arg));
    for edge in &edges {
        edge.remove_operand(ctx);
    }
    for alias_op in alias_ops.into_iter().rev() {
        dropped_check |= drop_covering_check(ctx, alias_op);
        Operation::erase(alias_op, ctx);
    }
    for edge in &edges {
        BasicBlock::remove_argument(edge.block, ctx, edge.arg);
    }
    dropped_check |= drop_covering_check(ctx, new_op_ptr);
    Operation::erase(new_op_ptr, ctx);
    Outcome::Replaced {
        dropped_check,
        dispatch_checks: dispatch_checks
            .into_iter()
            .map(|check| (check, class_name.clone()))
            .collect(),
    }
}

/// The value a field of type `jvm_ty` holds after a `put_field` of `val`, built before `mark`.
/// It matches what the backend's store and load of the field do: `byte` and `short` keep the
/// low bits sign-extended, `char` zero-extended, and `boolean` the lowest bit. Other types keep
/// the value.
fn narrow_for_field(
    ctx: &mut Context,
    mark: Ptr<Operation>,
    val: Value,
    jvm_ty: &JvmType,
) -> Value {
    let ty = val.get_type(ctx);
    let narrowed = match jvm_ty {
        JvmType::Byte => JavaUnaryOp::new(ctx, JavaUnaryOpKind::I2b, val, ty).get_operation(),
        JvmType::Short => JavaUnaryOp::new(ctx, JavaUnaryOpKind::I2s, val, ty).get_operation(),
        JvmType::Char => JavaUnaryOp::new(ctx, JavaUnaryOpKind::I2c, val, ty).get_operation(),
        JvmType::Boolean => {
            let one = JavaConstIntOp::new(ctx, 1);
            one.get_operation().insert_before(ctx, mark);
            JavaBinOp::new(ctx, JavaBinOpKind::And, val, one.get_result(ctx), ty).get_operation()
        }
        JvmType::Int | JvmType::Long | JvmType::Float | JvmType::Double | JvmType::Reference(_) => {
            return val;
        }
    };
    narrowed.insert_before(ctx, mark);
    narrowed.deref(ctx).get_result(0)
}

fn emit_default_zero_before(ctx: &mut Context, mark: Ptr<Operation>, jvm_ty: &JvmType) -> Value {
    match jvm_ty {
        JvmType::Boolean | JvmType::Byte | JvmType::Char | JvmType::Short | JvmType::Int => {
            let op = JavaConstIntOp::new(ctx, 0);
            op.get_operation().insert_before(ctx, mark);
            op.get_result(ctx)
        }
        JvmType::Long => {
            let op = JavaConstLongOp::new(ctx, 0);
            op.get_operation().insert_before(ctx, mark);
            op.get_result(ctx)
        }
        JvmType::Float => {
            let op = JavaConstFloatOp::new(ctx, 0.0);
            op.get_operation().insert_before(ctx, mark);
            op.get_result(ctx)
        }
        JvmType::Double => {
            let op = JavaConstDoubleOp::new(ctx, 0.0);
            op.get_operation().insert_before(ctx, mark);
            op.get_result(ctx)
        }
        JvmType::Reference(_) => {
            let op = JavaConstNullOp::new(ctx);
            op.get_operation().insert_before(ctx, mark);
            op.get_result(ctx)
        }
    }
}
