//! Shorter machine code for some floating-point operations, with the same results.

use brolga_frontend::java_dialect::{JavaBinOpKind, JavaUnaryOpKind};
use cranelift_codegen::ir::{InstBuilder, Value as ClifValue, immediates::Ieee32};
use pliron::{context::Ptr, operation::Operation, value::Value};

use super::emit::CodegenCx;
use crate::jrt_dialect::{JrtBinOp, JrtConstF64Op, JrtUnaryOp};

/// A `float` that a `double` operand is exactly.
enum Widened {
    Value(Value),
    Constant(f32),
}

fn widened(cx: &CodegenCx<'_, '_>, value: Value) -> Option<Widened> {
    let op = value.defining_op()?;
    if let Some(unary) = Operation::get_op::<JrtUnaryOp>(op, cx.ctx) {
        return (unary.kind(cx.ctx) == JavaUnaryOpKind::F2d)
            .then(|| Widened::Value(op.deref(cx.ctx).get_operand(0)));
    }
    // A `double` constant that a `float` holds, as the 0.5 of `(float) (x * 0.5)` is.
    let bits = Operation::get_op::<JrtConstF64Op>(op, cx.ctx)?.bits(cx.ctx);
    let narrow = f64::from_bits(bits) as f32;
    (!narrow.is_nan() && f64::from(narrow).to_bits() == bits).then_some(Widened::Constant(narrow))
}

fn single(cx: &mut CodegenCx<'_, '_>, operand: Widened) -> ClifValue {
    match operand {
        Widened::Value(value) => cx.value_map[&value],
        Widened::Constant(constant) => cx
            .builder
            .ins()
            .f32const(Ieee32::with_bits(constant.to_bits())),
    }
}

/// `value` narrowed to `float` by `narrowing`, taken in single precision where that gives the same
/// bits, NaNs included, and nothing else reads `value`. The unused `double` operation emits no code.
pub(super) fn narrowed(
    cx: &mut CodegenCx<'_, '_>,
    narrowing: Ptr<Operation>,
    value: Value,
) -> Option<ClifValue> {
    let op = value.defining_op()?;
    // An operation before a loop stays there, though its result is narrowed inside.
    let together =
        op.deref(cx.ctx).get_parent_block() == narrowing.deref(cx.ctx).get_parent_block();
    if !together || value.num_uses(cx.ctx) != 1 {
        return None;
    }
    // `abs` and negation are absent: in `double` they make a signaling NaN quiet.
    if let Some(unary) = Operation::get_op::<JrtUnaryOp>(op, cx.ctx) {
        let kind = unary.kind(cx.ctx);
        if !matches!(
            kind,
            JavaUnaryOpKind::Sqrt
                | JavaUnaryOpKind::Floor
                | JavaUnaryOpKind::Ceil
                | JavaUnaryOpKind::Rint
        ) {
            return None;
        }
        let input = widened(cx, op.deref(cx.ctx).get_operand(0))?;
        let input = single(cx, input);
        let ins = cx.builder.ins();
        return Some(match kind {
            JavaUnaryOpKind::Sqrt => ins.sqrt(input),
            JavaUnaryOpKind::Floor => ins.floor(input),
            JavaUnaryOpKind::Ceil => ins.ceil(input),
            _ => ins.nearest(input),
        });
    }
    // `double` has over twice `float`'s precision plus two bits, so rounding twice here is
    // rounding once, for subnormal results too (Roux, "Innocuous Double Rounding of Basic
    // Arithmetic Operations", 2014).
    let kind = Operation::get_op::<JrtBinOp>(op, cx.ctx)?.kind(cx.ctx);
    if !matches!(
        kind,
        JavaBinOpKind::Add | JavaBinOpKind::Sub | JavaBinOpKind::Mul | JavaBinOpKind::Div
    ) {
        return None;
    }
    let lhs = widened(cx, op.deref(cx.ctx).get_operand(0))?;
    let rhs = widened(cx, op.deref(cx.ctx).get_operand(1))?;
    // Of two NaNs, AArch64 gives back the signaling one, and widening makes both quiet.
    if let (Widened::Value(_), Widened::Value(_)) = (&lhs, &rhs) {
        return None;
    }
    let lhs = single(cx, lhs);
    let rhs = single(cx, rhs);
    let ins = cx.builder.ins();
    Some(match kind {
        JavaBinOpKind::Add => ins.fadd(lhs, rhs),
        JavaBinOpKind::Sub => ins.fsub(lhs, rhs),
        JavaBinOpKind::Mul => ins.fmul(lhs, rhs),
        _ => ins.fdiv(lhs, rhs),
    })
}
