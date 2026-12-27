//! `java.view_load` and `java.view_store` check nothing, so the bounds check has to stand before
//! them: every path to an access of `size` bytes at `index` of `array` takes a branch edge that
//! says `index >= 0` and one that says `index <= array.length - c`, for a constant `c >= size`.
//! The `array.length` there also throws for a null array.
//!
//! An access bounded by a buffer is of the buffer's offset plus an index, and the buffer's limit
//! stands for the length: its upper edge says `index <= x - c` for any `x`. It holds for the
//! index itself or for one of the two terms it adds.
//!
//! An edge says these when the branch is on a `java.icmp` that reads, on that edge and with
//! `index` on the left, as `index >= 0`, `index > -1`, `index <= array.length - c` or
//! `index < array.length - (c - 1)`. Any other spelling is refused.

use brolga_frontend::java_dialect::{
    ElemKind, JavaArrayLengthOp, JavaBinOp, JavaBinOpKind, JavaCmpPred, JavaCondBrOp,
    JavaConstIntOp, JavaICmpOp, JavaLocalLoadOp, JavaLocalStoreOp, JavaViewLoadOp, JavaViewStoreOp,
    ViewBound,
};
use pliron::{
    basic_block::BasicBlock,
    builtin::op_interfaces::{OneRegionInterface, SymbolOpInterface},
    builtin::ops::FuncOp,
    context::{Context, Ptr},
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    value::Value,
};
use rustc_hash::FxHashMap;
use std::rc::Rc;

use crate::{
    opt::{bounds_check::negate_pred, domtree::DomTree, unwrap_upcast},
    shutdown::mirror,
};

/// The bytes an access of `op` touches and what bounds it, when it is an access of a view.
fn access_size(ctx: &Context, op: Ptr<Operation>) -> Option<(i32, ViewBound)> {
    let (kind, bound) = if let Some(load) = Operation::get_op::<JavaViewLoadOp>(op, ctx) {
        (load.elem_kind(ctx), load.bound(ctx))
    } else {
        let store = Operation::get_op::<JavaViewStoreOp>(op, ctx)?;
        (store.elem_kind(ctx), store.bound(ctx))
    };
    let size = match kind {
        ElemKind::Short | ElemKind::Char => 2,
        ElemKind::Int | ElemKind::Float => 4,
        ElemKind::Long | ElemKind::Double => 8,
        other => panic!("no view of {other:?}"),
    };
    Some((size, bound))
}

/// The local slots, which hold the parameters wherever locals are not promoted. A load of a slot
/// stands for the stored value when the function has one store of it and that store dominates the
/// load, so every run of the load reads what the store last wrote.
struct Slots {
    /// The store of each slot, or `None` for a slot with several.
    stores: FxHashMap<u16, Option<Ptr<Operation>>>,
    /// The place of each op in `ops`, which orders the ops of one block.
    order: FxHashMap<Ptr<Operation>, usize>,
    dom: Rc<DomTree>,
}

impl Slots {
    fn of(ctx: &Context, ops: &[Ptr<Operation>], dom: Rc<DomTree>) -> Self {
        let mut stores = FxHashMap::default();
        for &op in ops {
            if let Some(store) = Operation::get_op::<JavaLocalStoreOp>(op, ctx) {
                stores
                    .entry(store.slot(ctx))
                    .and_modify(|only| *only = None)
                    .or_insert(Some(op));
            }
        }
        let order = ops.iter().enumerate().map(|(at, &op)| (op, at)).collect();
        Self { stores, order, dom }
    }

    fn dominates(&self, ctx: &Context, first: Ptr<Operation>, then: Ptr<Operation>) -> bool {
        let block = |op: Ptr<Operation>| op.deref(ctx).get_parent_block().expect("in a block");
        if block(first) == block(then) {
            self.order[&first] < self.order[&then]
        } else {
            self.dom.strictly_dominates(block(first), block(then))
        }
    }

    /// The value behind `value`'s upcasts and, when it is a load of a slot, the store of it.
    fn origin(&self, ctx: &Context, value: Value) -> Value {
        let value = unwrap_upcast(ctx, value);
        let stored = value.defining_op().and_then(|op| {
            let slot = Operation::get_op::<JavaLocalLoadOp>(op, ctx)?.slot(ctx);
            let store = (*self.stores.get(&slot)?)?;
            self.dominates(ctx, store, op)
                .then(|| store.deref(ctx).get_operand(0))
        });
        stored.map_or(value, |stored| unwrap_upcast(ctx, stored))
    }
}

fn defined_by<T: Op>(ctx: &Context, value: Value) -> Option<T> {
    Operation::get_op::<T>(value.defining_op()?, ctx)
}

/// What the edge of `branch` into its successor `successor` says about `index` and `array`.
#[derive(Default)]
struct Proven {
    lower: bool,
    upper: bool,
}

impl Proven {
    #[allow(
        clippy::too_many_arguments,
        reason = "One edge and the access it is asked about."
    )]
    fn add(
        &mut self,
        ctx: &Context,
        slots: &Slots,
        branch: Ptr<Operation>,
        successor: usize,
        array: Value,
        index: Value,
        (size, limit): (i32, ViewBound),
    ) {
        let condition = slots.origin(ctx, branch.deref(ctx).get_operand(0));
        let Some(compare) = defined_by::<JavaICmpOp>(ctx, condition) else {
            return;
        };
        let compare_op = compare.get_operation();
        let operand = |i| slots.origin(ctx, compare_op.deref(ctx).get_operand(i));
        // What holds on this edge, read as `index pred bound`.
        let pred = if successor == 0 {
            compare.pred(ctx)
        } else {
            negate_pred(compare.pred(ctx))
        };
        let (left, right) = (operand(0), operand(1));
        let (pred, bound) = if left == index {
            (pred, right)
        } else if right == index {
            (mirror(pred), left)
        } else {
            return;
        };
        let constant = |value| defined_by::<JavaConstIntOp>(ctx, value).map(|c| c.value(ctx));
        // `c`, when the bound is `array.length - c`, or `x - c` for a buffer.
        let short_of_length = || {
            let sub = defined_by::<JavaBinOp>(ctx, bound)
                .filter(|b| b.kind(ctx) == JavaBinOpKind::Sub)?
                .get_operation();
            let part = |i| slots.origin(ctx, sub.deref(ctx).get_operand(i));
            let measures = limit == ViewBound::Buffer
                || defined_by::<JavaArrayLengthOp>(ctx, part(0)).is_some_and(|length| {
                    let measured = length.get_operation().deref(ctx).get_operand(0);
                    slots.origin(ctx, measured) == array
                });
            constant(part(1)).filter(|_| measures)
        };
        match pred {
            JavaCmpPred::Ge => self.lower |= constant(bound) == Some(0),
            JavaCmpPred::Gt => self.lower |= constant(bound) == Some(-1),
            JavaCmpPred::Le => self.upper |= short_of_length().is_some_and(|c| c >= size),
            JavaCmpPred::Lt => self.upper |= short_of_length().is_some_and(|c| c >= size - 1),
            JavaCmpPred::Eq | JavaCmpPred::Ne => {}
        }
    }
}

/// Verifies that the bounds check of every view access of `func` dominates it.
pub(crate) fn verify(ctx: &Context, func: FuncOp) -> Result<(), String> {
    let blocks: Vec<Ptr<BasicBlock>> = func.get_region(ctx).deref(ctx).iter(ctx).collect();
    let ops = || blocks.iter().flat_map(|bb| bb.deref(ctx).iter(ctx));
    let accesses: Vec<(Ptr<Operation>, (i32, ViewBound))> = ops()
        .filter_map(|op| Some((op, access_size(ctx, op)?)))
        .collect();
    if accesses.is_empty() {
        return Ok(());
    }
    let dom = DomTree::build(ctx, func);
    let slots = Slots::of(ctx, &ops().collect::<Vec<_>>(), Rc::clone(&dom));
    for (access, shape) in accesses {
        let array = slots.origin(ctx, access.deref(ctx).get_operand(0));
        let index = slots.origin(ctx, access.deref(ctx).get_operand(1));
        let proven = |index| {
            let mut proven = Proven::default();
            let mut block = access.deref(ctx).get_parent_block();
            while let Some(bb) = block {
                // A block with one edge into it is reached by that edge alone.
                if let &[pred] = dom.preds(bb)
                    && let Some(branch) = pred.deref(ctx).get_terminator(ctx)
                    && Operation::is_op::<JavaCondBrOp>(branch, ctx)
                {
                    let branch_ref = branch.deref(ctx);
                    let (taken, other) = (branch_ref.get_successor(0), branch_ref.get_successor(1));
                    if taken != other {
                        let successor = usize::from(taken != bb);
                        proven.add(ctx, &slots, branch, successor, array, index, shape);
                    }
                }
                block = dom.idom(bb).filter(|&up| up != bb);
            }
            proven.lower && proven.upper
        };
        let term = || {
            let sum = defined_by::<JavaBinOp>(ctx, index)
                .filter(|b| shape.1 == ViewBound::Buffer && b.kind(ctx) == JavaBinOpKind::Add)?
                .get_operation();
            let mut terms = (0..2).map(|i| slots.origin(ctx, sum.deref(ctx).get_operand(i)));
            terms.find(|&term| proven(term))
        };
        if !proven(index) && term().is_none() {
            return Err(format!(
                "`{}` has an access of {} bytes of a `byte[]` without its bounds check",
                func.get_symbol_name(ctx),
                shape.0
            ));
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use brolga_frontend::{
        OpFrames,
        java_dialect::{ByteOrder, JavaBrOp, JavaRefType, JavaReturnOp},
    };
    use pliron::{
        builtin::{
            op_interfaces::{OneResultInterface, SingleBlockRegionInterface},
            ops::ModuleOp,
            types::{FunctionType, IntegerType, Signedness},
        },
        r#type::TypeHandle,
    };
    use rustc_hash::FxHashMap;

    use super::*;
    use crate::{
        opt::{
            OpProvenance, OptConfig, Planted, VerifyIr,
            check_exception::{Pass, verify_after},
            decisions::DecisionLog,
            optimize_java_module,
        },
        reach::Reachability,
    };

    /// What is wrong with the check of a test function.
    #[derive(Debug, Clone, Copy, PartialEq, Eq)]
    enum Fault {
        None,
        /// The function branches to the access without a check.
        Removed,
        /// The block that throws goes on to the access.
        Bypassed,
        /// Only the upper bound is checked.
        NoLower,
        /// The check leaves room for two bytes and the access takes four.
        Narrow,
        /// The length is another array's.
        OtherArray,
    }

    /// Where the function stores a parameter that it then reads back from its local slot, as an
    /// unoptimized build does.
    #[derive(Debug, Clone, Copy, PartialEq, Eq)]
    enum Stored {
        /// In the entry block, before every load.
        First,
        /// In the block of the first check, before its load.
        BeforeTheFirstCheck,
        /// In the block of the first check, after its load.
        AfterTheFirstLoad,
        /// In the block of the access, after the checks.
        AfterTheChecks,
        /// In the block of the access, which goes round to the checks again: they read what the
        /// round before stored.
        InTheRoundBefore,
        /// On the way that throws only.
        OnTheOtherWay,
        /// In the entry block, and there again with another value.
        Twice,
    }

    /// Which of the access's operands goes through a slot.
    #[derive(Debug, Clone, Copy, PartialEq, Eq)]
    enum Operand {
        Array,
        Index,
    }

    /// How one test of the check is written: `index pred bound`, or `bound pred index`, going on
    /// to the access on one of its edges.
    #[derive(Debug, Clone, Copy)]
    struct Spelling {
        pred: JavaCmpPred,
        bound_first: bool,
        /// The bound itself for the lower test, and `c` of `length - c` for the upper one.
        constant: i32,
        goes_on_when: bool,
    }

    const LOWER: Spelling = Spelling {
        pred: JavaCmpPred::Lt,
        bound_first: false,
        constant: 0,
        goes_on_when: false,
    };

    const UPPER: Spelling = Spelling {
        pred: JavaCmpPred::Le,
        bound_first: false,
        constant: 4,
        goes_on_when: true,
    };

    #[derive(Debug, Clone, Copy)]
    struct Program {
        fault: Fault,
        bound: ViewBound,
        slot: Option<(Operand, Stored)>,
        lower: Spelling,
        upper: Spelling,
    }

    const RIGHT: Program = Program {
        fault: Fault::None,
        bound: ViewBound::Length,
        slot: None,
        lower: LOWER,
        upper: UPPER,
    };

    fn push(ctx: &Context, bb: Ptr<BasicBlock>, op: &dyn Op) {
        op.get_operation().insert_at_back(bb, ctx);
    }

    /// A branch on `spelling` that goes on to `on` and otherwise to `off`.
    #[allow(clippy::too_many_arguments, reason = "One branch of the test program.")]
    fn test(
        ctx: &mut Context,
        bb: Ptr<BasicBlock>,
        spelling: Spelling,
        index: Value,
        bound: Value,
        on: Ptr<BasicBlock>,
        off: Ptr<BasicBlock>,
    ) {
        let (left, right) = if spelling.bound_first {
            (bound, index)
        } else {
            (index, bound)
        };
        let compare = JavaICmpOp::new(ctx, spelling.pred, left, right);
        push(ctx, bb, &compare);
        let (taken, other) = if spelling.goes_on_when {
            (on, off)
        } else {
            (off, on)
        };
        let condition = compare.get_result(ctx);
        let branch = JavaCondBrOp::new(ctx, condition, taken, vec![], other, vec![]);
        push(ctx, bb, &branch);
    }

    /// Builds a function `f(byte[], byte[], int) -> int` that reads an `int` view of its first
    /// array, with the check `program` describes.
    fn build(ctx: &mut Context, program: Program) -> ModuleOp {
        let module = ModuleOp::new(ctx, "m".try_into().unwrap());
        let i32_ty: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let bytes_ty: TypeHandle = JavaRefType::get(ctx, "[B".to_owned()).into();
        let fty = FunctionType::get(ctx, vec![bytes_ty, bytes_ty, i32_ty], vec![i32_ty]);
        let func = FuncOp::new(ctx, "f".try_into().unwrap(), fty);
        module.append_operation(ctx, func.get_operation(), 0);
        let entry = func.get_entry_block(ctx);
        let [array, other, index] = [0, 1, 2].map(|i| entry.deref(ctx).get_argument(i));
        let region = func.get_region(ctx);
        let [check, upper, refused, access] = [(); 4].map(|()| {
            let bb = BasicBlock::new(ctx, None, vec![]);
            bb.insert_at_back(region, ctx);
            bb
        });
        let stored = program.slot.map(|(_, stored)| stored);
        let store = |ctx: &mut Context, bb, value| {
            let op = JavaLocalStoreOp::new(ctx, 7, value);
            push(ctx, bb, &op);
        };
        // The array and the index as `bb` reads them.
        let read = |ctx: &mut Context, bb, operand| {
            let (param, ty) = match operand {
                Operand::Array => (array, bytes_ty),
                Operand::Index => (index, i32_ty),
            };
            if program.slot.is_none_or(|(through, _)| through != operand) {
                return param;
            }
            let load = JavaLocalLoadOp::new(ctx, 7, ty);
            push(ctx, bb, &load);
            load.get_operation().deref(ctx).get_result(0)
        };
        let param = program.slot.map(|(operand, _)| match operand {
            Operand::Array => array,
            Operand::Index => index,
        });

        let zero = JavaConstIntOp::new(ctx, 0);
        push(ctx, entry, &zero);
        let zero = zero.get_result(ctx);
        if let (Some(param), Some(Stored::First | Stored::Twice)) = (param, stored) {
            store(ctx, entry, param);
        }
        if stored == Some(Stored::Twice) {
            store(ctx, entry, zero);
        }
        let on = JavaBrOp::new(ctx, check, vec![]);
        push(ctx, entry, &on);

        if let (Some(param), Some(Stored::BeforeTheFirstCheck)) = (param, stored) {
            store(ctx, check, param);
        }
        let checked = read(ctx, check, Operand::Index);
        if let (Some(param), Some(Stored::AfterTheFirstLoad)) = (param, stored) {
            store(ctx, check, param);
        }
        let bound = JavaConstIntOp::new(ctx, program.lower.constant);
        push(ctx, check, &bound);
        let bound = bound.get_result(ctx);
        let refuse = if program.fault == Fault::NoLower {
            upper
        } else {
            refused
        };
        test(ctx, check, program.lower, checked, bound, upper, refuse);

        let measured = if program.fault == Fault::OtherArray {
            other
        } else {
            read(ctx, upper, Operand::Array)
        };
        let length = JavaArrayLengthOp::new(ctx, measured);
        push(ctx, upper, &length);
        let length = length.get_operation().deref(ctx).get_result(0);
        let size = if program.fault == Fault::Narrow {
            2
        } else {
            program.upper.constant
        };
        let size = JavaConstIntOp::new(ctx, size);
        push(ctx, upper, &size);
        let size = size.get_result(ctx);
        let last = JavaBinOp::new(ctx, JavaBinOpKind::Sub, length, size, i32_ty);
        push(ctx, upper, &last);
        let last = last.get_operation().deref(ctx).get_result(0);
        let checked = read(ctx, upper, Operand::Index);
        let refuse = if program.fault == Fault::Removed {
            access
        } else {
            refused
        };
        test(ctx, upper, program.upper, checked, last, access, refuse);

        if let (Some(param), Some(Stored::OnTheOtherWay)) = (param, stored) {
            store(ctx, refused, param);
        }
        if program.fault == Fault::Bypassed {
            let on = JavaBrOp::new(ctx, access, vec![]);
            push(ctx, refused, &on);
        } else {
            let back = JavaReturnOp::new(ctx, Some(zero));
            push(ctx, refused, &back);
        }

        let late = matches!(
            stored,
            Some(Stored::AfterTheChecks | Stored::InTheRoundBefore)
        );
        if let (Some(param), true) = (param, late) {
            store(ctx, access, param);
        }
        // Where the store comes late, the access is of the parameter itself.
        let [array, index] =
            [(Operand::Array, array), (Operand::Index, index)].map(|(operand, param)| {
                if late || stored == Some(Stored::OnTheOtherWay) {
                    param
                } else {
                    read(ctx, access, operand)
                }
            });
        let load = JavaViewLoadOp::new(
            ctx,
            ElemKind::Int,
            ByteOrder::Big,
            program.bound,
            array,
            index,
            i32_ty,
        );
        push(ctx, access, &load);
        if stored == Some(Stored::InTheRoundBefore) {
            let round = JavaBrOp::new(ctx, check, vec![]);
            push(ctx, access, &round);
        } else {
            let value = load.get_result(ctx);
            let back = JavaReturnOp::new(ctx, Some(value));
            push(ctx, access, &back);
        }
        module
    }

    fn verified(program: Program) -> Result<(), String> {
        let ctx = &mut Context::new();
        let module = build(ctx, program);
        verify_after(ctx, module, Pass::All).map_err(|e| e.to_string())
    }

    fn assert_refused(result: Result<(), String>, case: impl std::fmt::Debug) {
        let error = result.expect_err(&format!("{case:?} verifies"));
        assert!(
            error.contains("without its bounds check"),
            "{case:?}: {error}"
        );
    }

    #[test]
    fn a_view_access_after_its_bounds_check_verifies() {
        assert_eq!(verified(RIGHT), Ok(()));
    }

    #[test]
    fn a_view_access_without_its_bounds_check_fails_verification() {
        for fault in [
            Fault::Removed,
            Fault::Bypassed,
            Fault::NoLower,
            Fault::Narrow,
            Fault::OtherArray,
        ] {
            assert_refused(verified(Program { fault, ..RIGHT }), fault);
        }
    }

    /// What bounds an access of a buffer is the buffer's to say, but both edges still have to
    /// stand before it.
    #[test]
    fn a_buffer_access_needs_both_edges_and_takes_any_bound() {
        let program = |fault| Program {
            fault,
            bound: ViewBound::Buffer,
            ..RIGHT
        };
        for fault in [Fault::None, Fault::OtherArray] {
            assert_eq!(verified(program(fault)), Ok(()), "{fault:?}");
        }
        for fault in [
            Fault::Removed,
            Fault::Bypassed,
            Fault::NoLower,
            Fault::Narrow,
        ] {
            assert_refused(verified(program(fault)), fault);
        }
    }

    #[test]
    fn a_slot_stands_for_its_only_store_where_that_store_dominates_the_load() {
        for operand in [Operand::Array, Operand::Index] {
            for stored in [Stored::First, Stored::BeforeTheFirstCheck] {
                let slot = Some((operand, stored));
                assert_eq!(verified(Program { slot, ..RIGHT }), Ok(()), "{slot:?}");
            }
        }
    }

    #[test]
    fn a_slot_whose_store_may_not_have_run_stands_for_nothing() {
        // The first check reads the index, so a store after that read concerns the index alone.
        let after_the_load = (Operand::Index, Stored::AfterTheFirstLoad);
        let others = [Operand::Array, Operand::Index]
            .into_iter()
            .flat_map(|operand| {
                [
                    Stored::AfterTheChecks,
                    Stored::InTheRoundBefore,
                    Stored::OnTheOtherWay,
                    Stored::Twice,
                ]
                .map(|stored| (operand, stored))
            });
        for case in others.chain([after_the_load]) {
            let slot = Some(case);
            assert_refused(verified(Program { slot, ..RIGHT }), case);
        }
    }

    const PREDS: [JavaCmpPred; 6] = [
        JavaCmpPred::Eq,
        JavaCmpPred::Ne,
        JavaCmpPred::Lt,
        JavaCmpPred::Ge,
        JavaCmpPred::Gt,
        JavaCmpPred::Le,
    ];

    /// Every way to write one test with a constant of `constants`.
    fn spellings(constants: std::ops::RangeInclusive<i32>) -> impl Iterator<Item = Spelling> {
        PREDS.into_iter().flat_map(move |pred| {
            constants.clone().flat_map(move |constant| {
                [false, true].into_iter().flat_map(move |bound_first| {
                    [false, true].map(|goes_on_when| Spelling {
                        pred,
                        bound_first,
                        constant,
                        goes_on_when,
                    })
                })
            })
        })
    }

    /// Whether the test goes on to the access for `index`, by evaluating it.
    fn goes_on(spelling: Spelling, index: i32, bound: i32) -> bool {
        let (left, right) = if spelling.bound_first {
            (bound, index)
        } else {
            (index, bound)
        };
        let holds = match spelling.pred {
            JavaCmpPred::Eq => left == right,
            JavaCmpPred::Ne => left != right,
            JavaCmpPred::Lt => left < right,
            JavaCmpPred::Ge => left >= right,
            JavaCmpPred::Gt => left > right,
            JavaCmpPred::Le => left <= right,
        };
        holds == spelling.goes_on_when
    }

    const INDICES: [std::ops::RangeInclusive<i32>; 3] =
        [i32::MIN..=i32::MIN + 1, -200..=200, i32::MAX - 1..=i32::MAX];

    #[test]
    fn a_lower_test_verifies_when_it_lets_through_exactly_the_indices_from_zero() {
        let mut accepted = 0;
        for lower in spellings(-2..=1) {
            let right = INDICES
                .into_iter()
                .flatten()
                .all(|i| goes_on(lower, i, lower.constant) == (i >= 0));
            let result = verified(Program { lower, ..RIGHT });
            if right {
                accepted += 1;
                assert_eq!(result, Ok(()), "{lower:?}");
            } else {
                assert_refused(result, lower);
            }
        }
        // `>= 0` and `> -1`, each with either operand first and on either edge.
        assert_eq!(accepted, 8);
    }

    #[test]
    fn an_upper_test_verifies_when_it_lets_through_no_index_past_the_last() {
        const LENGTH: i32 = 100;
        let mut accepted = 0;
        for upper in spellings(1..=6) {
            let bound = LENGTH - upper.constant;
            // Every index below the bound, and none past the last whole `int`.
            let right = goes_on(upper, i32::MIN, bound)
                && INDICES
                    .into_iter()
                    .flatten()
                    .all(|i| !goes_on(upper, i, bound) || i <= LENGTH - 4);
            let result = verified(Program { upper, ..RIGHT });
            if right {
                accepted += 1;
                assert_eq!(result, Ok(()), "{upper:?}");
            } else {
                assert_refused(result, upper);
            }
        }
        // `<= length - c` for `c` of 4 to 6 and `< length - c` for 3 to 6, each in four forms.
        assert_eq!(accepted, 28);
    }

    /// What the optimizer's pipeline says of `program`, verifying once at its end.
    fn built(program: Program, mut config: OptConfig) -> Result<(), String> {
        let ctx = &mut Context::new();
        let module = build(ctx, program);
        config.verify_ir = VerifyIr::AtEnd;
        let metadata =
            brolga_frontend::hierarchy::build_program_metadata(Vec::new(), &[], Some("TestMain"))
                .unwrap();
        let (mut locations, mut methods) = (FxHashMap::default(), FxHashMap::default());
        let mut frames = OpFrames::default();
        let mut provenance = OpProvenance {
            locations: &mut locations,
            methods: &mut methods,
            func_methods: &FxHashMap::default(),
            frames: &mut frames,
        };
        optimize_java_module(
            ctx,
            module,
            &metadata,
            &Reachability::default(),
            &mut provenance,
            &config,
            &mut DecisionLog::off(),
            Planted::default(),
        )
        .map(drop)
        .map_err(|e| e.to_string())
    }

    /// The program has no hooks, so no build of it places a poll.
    #[test]
    fn every_build_verifies_its_view_accesses() {
        let removed = Program {
            fault: Fault::Removed,
            ..RIGHT
        };
        for config in [OptConfig::disabled(), OptConfig::all_enabled()] {
            let optimized = config.opt_java;
            assert_eq!(built(RIGHT, config.clone()), Ok(()), "{optimized}");
            assert_refused(built(removed, config), optimized);
        }
    }
}
