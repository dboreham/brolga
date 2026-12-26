//! Promotes single-definition and intra-block JVM locals (`java.local_store` / `java.local_load`)
//! directly into SSA values, exposing true dataflow for downstream `java` dialect passes.

use rustc_hash::{FxHashMap, FxHashSet};

use brolga_frontend::{
    ProgramMetadata,
    java_dialect::{
        JavaBrOp, JavaCondBrOp, JavaConstNullOp, JavaLocalLoadOp, JavaLocalStoreOp, JavaRefType,
        JavaSwitchOp, JavaUpcastOp,
    },
};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        op_interfaces::{OneRegionInterface, OneResultInterface},
        ops::FuncOp,
    },
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    r#type::Typed,
    value::Value,
};

use crate::opt::domtree::DomTree;

type SlotStoreLocations = Vec<(Ptr<BasicBlock>, Ptr<Operation>)>;

/// Runs single-definition dominator promotion, intra-block store-to-load forwarding, and dead
/// local store elimination on `func`. Returns the number of eliminated local loads/stores.
pub fn promote_locals_in_func(
    ctx: &mut Context,
    func: FuncOp,
    metadata: &ProgramMetadata,
) -> usize {
    // The local loads and stores of each block that has any, in order. Every step below reads
    // these lists, so the function's other ops are walked once.
    let mut local_ops: FxHashMap<Ptr<BasicBlock>, Vec<Ptr<Operation>>> = FxHashMap::default();
    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        let ops: Vec<Ptr<Operation>> = bb
            .deref(ctx)
            .iter(ctx)
            .filter(|&op| {
                Operation::is_op::<JavaLocalLoadOp>(op, ctx)
                    || Operation::is_op::<JavaLocalStoreOp>(op, ctx)
            })
            .collect();
        if !ops.is_empty() {
            local_ops.insert(bb, ops);
        }
    }
    if local_ops.is_empty() {
        return 0;
    }
    let mut changed_total = 0;

    let dom = DomTree::build(ctx, func);

    // Step 1: count stores per local slot across all reachable blocks.
    let mut stores_by_slot: FxHashMap<u16, SlotStoreLocations> = FxHashMap::default();
    for &bb in &dom.rpo {
        for &op_ptr in local_ops.get(&bb).into_iter().flatten() {
            if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op_ptr, ctx) {
                let slot = store.slot(ctx);
                stores_by_slot.entry(slot).or_default().push((bb, op_ptr));
            }
        }
    }

    // Step 2: promote every single-definition local whose unique store dominates each load.
    let mut to_erase: Vec<Ptr<Operation>> = Vec::new();
    for &bb in &dom.rpo {
        let Some(ops) = local_ops.get_mut(&bb) else {
            continue;
        };
        let mut seen_in_block: FxHashSet<Ptr<Operation>> = FxHashSet::default();
        // A load that is promoted leaves the list, as it leaves the block.
        ops.retain(|&op_ptr| {
            if let Some(load) = Operation::get_op::<JavaLocalLoadOp>(op_ptr, ctx) {
                let slot = load.slot(ctx);
                if let Some(stores) = stores_by_slot.get(&slot)
                    && stores.len() == 1
                {
                    let (store_bb, store_op) = stores[0];
                    let dominates = if store_bb == bb {
                        seen_in_block.contains(&store_op)
                    } else {
                        dom.strictly_dominates(store_bb, bb)
                    };
                    let stored_val = store_op.deref(ctx).get_operand(0);
                    if dominates
                        && types_compatible(ctx, metadata, stored_val, load.get_result(ctx))
                    {
                        replace_load_with_value(ctx, op_ptr, load.get_result(ctx), stored_val);
                        to_erase.push(op_ptr);
                        changed_total += 1;
                        return false;
                    }
                }
            } else {
                seen_in_block.insert(op_ptr);
            }
            true
        });
    }
    for op_ptr in to_erase {
        Operation::erase(op_ptr, ctx);
    }

    // Step 3: intra-block store-to-load forwarding (and redundant store tracking).
    let mut intra_erase: Vec<Ptr<Operation>> = Vec::new();
    for &bb in &dom.rpo {
        let mut slot_val: FxHashMap<u16, Value> = FxHashMap::default();
        let Some(ops) = local_ops.get_mut(&bb) else {
            continue;
        };
        ops.retain(|&op_ptr| {
            if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op_ptr, ctx) {
                let slot = store.slot(ctx);
                let val = op_ptr.deref(ctx).get_operand(0);
                slot_val.insert(slot, val);
            } else if let Some(load) = Operation::get_op::<JavaLocalLoadOp>(op_ptr, ctx) {
                let slot = load.slot(ctx);
                let res = load.get_result(ctx);
                if let Some(&val) = slot_val.get(&slot)
                    && types_compatible(ctx, metadata, val, res)
                {
                    replace_load_with_value(ctx, op_ptr, res, val);
                    intra_erase.push(op_ptr);
                    changed_total += 1;
                    return false;
                }
                // After a load, subsequent loads in the same block observe the same value.
                slot_val.insert(slot, res);
            }
            true
        });
    }
    for op_ptr in intra_erase {
        Operation::erase(op_ptr, ctx);
    }

    // Step 4: dead local store elimination (erase stores to slots with zero remaining loads).
    let mut live_slots: FxHashSet<u16> = FxHashSet::default();
    for &op_ptr in local_ops.values().flatten() {
        if let Some(load) = Operation::get_op::<JavaLocalLoadOp>(op_ptr, ctx) {
            live_slots.insert(load.slot(ctx));
        }
    }

    // In layout order, since erasing reorders the use lists of the stored values.
    let mut dead_stores: Vec<Ptr<Operation>> = Vec::new();
    for bb in func.get_region(ctx).deref(ctx).iter(ctx) {
        for &op_ptr in local_ops.get(&bb).into_iter().flatten() {
            if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op_ptr, ctx)
                && !live_slots.contains(&store.slot(ctx))
            {
                dead_stores.push(op_ptr);
            }
        }
    }
    for op_ptr in dead_stores {
        Operation::erase(op_ptr, ctx);
        changed_total += 1;
    }

    changed_total
}

/// Whether a load of type `load_res` can be replaced by `val`. Equal types can. Two reference
/// types can when `val`'s type is a subtype of the load's, which the verifier guarantees for a
/// value stored into the slot; uses then see a value at least as precise as the load's.
fn types_compatible(
    ctx: &Context,
    metadata: &ProgramMetadata,
    val: Value,
    load_res: Value,
) -> bool {
    let v_ty = val.get_type(ctx);
    let l_ty = load_res.get_type(ctx);
    if v_ty == l_ty {
        return true;
    }
    let (Some(v_ref), Some(l_ref)) = (
        v_ty.deref(ctx)
            .downcast_ref::<JavaRefType>()
            .map(|r| r.descriptor().to_owned()),
        l_ty.deref(ctx)
            .downcast_ref::<JavaRefType>()
            .map(|r| r.descriptor().to_owned()),
    ) else {
        return false;
    };
    // A null constant is typed `Object` but is assignable to every reference type.
    let is_null = val
        .defining_op()
        .is_some_and(|op| Operation::is_op::<JavaConstNullOp>(op, ctx));
    assert!(
        is_null || metadata.is_subtype(&v_ref, &l_ref),
        "local promotion would replace a {l_ref} load with a {v_ref} value"
    );
    true
}

/// Replaces all uses of `load_res` with `val`, inserting a `java.upcast` only at branch-op uses
/// where `pliron` requires exact `TypeHandle` equality with the target block argument.
fn replace_load_with_value(
    ctx: &mut Context,
    _load_op: Ptr<Operation>,
    load_res: Value,
    val: Value,
) {
    let val_ty = val.get_type(ctx);
    let load_ty = load_res.get_type(ctx);
    if val_ty == load_ty {
        load_res.replace_all_uses_with(ctx, &val);
        return;
    }

    let uses = load_res.uses(ctx);
    for u in uses {
        let user = u.user_op();
        let is_branch = Operation::is_op::<JavaBrOp>(user, ctx)
            || Operation::is_op::<JavaCondBrOp>(user, ctx)
            || Operation::is_op::<JavaSwitchOp>(user, ctx);
        if is_branch {
            let upcast = JavaUpcastOp::new(ctx, val, load_ty);
            upcast.get_operation().insert_before(ctx, user);
            load_res.replace_use_with(ctx, u, &upcast.get_result(ctx));
        } else {
            load_res.replace_use_with(ctx, u, &val);
        }
    }
}
