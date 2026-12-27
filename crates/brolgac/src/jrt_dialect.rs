//! Mid-level runtime-layout `jrt` dialect in `pliron`.

use std::{ops::Range, sync::Arc};

use brolga_frontend::java_dialect::{
    ByteOrder, CSignature, DispatchCall, DispatchCallAttr, ElemKind, JavaBinOpKind, JavaCmpPred,
    JavaStringAttr, JavaUnaryOpKind, NativeKind, ReceiverRule,
};
use brolga_frontend::{mangle_class_meta_symbol, mangle_field_symbol};
use pliron::{
    basic_block::BasicBlock,
    builtin::{
        attributes::{BoolAttr, IntegerAttr, StringAttr, TypeAttr, VecAttr},
        op_interfaces::{
            BranchOpInterface, IsTerminatorInterface, NOpdsInterface, NResultsInterface,
            NSuccsInterface, OneResultInterface, OneSuccInterface,
        },
        types::{FP32Type, FP64Type, IntegerType, Signedness},
    },
    common_traits::Verify,
    context::{Context, Ptr},
    derive::{op_interface_impl, pliron_attr, pliron_op, pliron_type},
    irfmt::{parsers::quoted_string_parser, printers::quoted},
    location::Location,
    op::Op,
    operation::Operation,
    parsable::{Parsable, ParseResult, StateStream},
    printable::{self, Printable},
    result::Result as PlironResult,
    r#type::{TypeHandle, Typed},
    utils::apint::{APInt, bw},
    value::Value,
    verify_err,
};

/// Opaque runtime pointer type representing heap references at the `jrt` level.
#[pliron_type(name = "jrt.ptr", format, generate_get = true, verifier = "succ")]
#[derive(Hash, PartialEq, Eq, Debug, Clone)]
pub struct JrtPtrType;

/// Module-level mutable global slot backing a JVM static field.
#[pliron_op(
    name = "jrt.global",
    format = "$jrt_global_symbol `:` $jrt_global_type",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (
        jrt_global_symbol: StringAttr,
        jrt_global_type: TypeAttr,
        jrt_global_init_bits: IntegerAttr,
        jrt_global_init_string: JavaStringAttr,
    ),
    verifier = "succ",
)]
pub struct JrtGlobalOp;

impl JrtGlobalOp {
    pub fn new(
        ctx: &mut Context,
        symbol: impl Into<String>,
        ty: TypeHandle,
        init_bits: Option<u64>,
    ) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_global_symbol(ctx, StringAttr::new(symbol.into()));
        op.set_attr_jrt_global_type(ctx, TypeAttr::new(ty));
        if let Some(bits) = init_bits {
            let u64_ty = IntegerType::get(ctx, 64, Signedness::Unsigned);
            op.set_attr_jrt_global_init_bits(
                ctx,
                IntegerAttr::new(u64_ty, APInt::from_u64(bits, bw(64))),
            );
        }
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_global_symbol(ctx)
            .expect("jrt.global must carry jrt_global_symbol")
            .as_str()
            .to_owned()
    }

    pub fn global_type(&self, ctx: &Context) -> TypeHandle {
        self.get_attr_jrt_global_type(ctx)
            .expect("jrt.global must carry jrt_global_type")
            .get_type(ctx)
    }

    pub fn init_bits(&self, ctx: &Context) -> Option<u64> {
        self.get_attr_jrt_global_init_bits(ctx)
            .map(|a| Into::<APInt>::into(a.clone()).to_u64())
    }

    /// Makes the global start as the interned literal with UTF-16 code units `units`; the
    /// program's startup stores it before any static initializer runs.
    pub fn set_init_string(&self, ctx: &mut Context, units: Vec<u16>) {
        self.set_attr_jrt_global_init_string(ctx, JavaStringAttr::new(units));
    }

    pub fn init_string(&self, ctx: &Context) -> Option<Vec<u16>> {
        self.get_attr_jrt_global_init_string(ctx)
            .map(|a| a.units().to_vec())
    }
}

/// Materializes a 32-bit signed integer constant.
#[pliron_op(
    name = "jrt.const_i32",
    format = "$jrt_const_i32_value",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_const_i32_value: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtConstI32Op;

impl JrtConstI32Op {
    pub fn new(ctx: &mut Context, value: i32) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let attr = IntegerAttr::new(i32_ty, APInt::from_u32(value as u32, bw(32)));
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i32_ty.into()],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_const_i32_value(ctx, attr);
        op
    }

    pub fn value(&self, ctx: &Context) -> i32 {
        let attr = self
            .get_attr_jrt_const_i32_value(ctx)
            .expect("jrt.const_i32 must carry jrt_const_i32_value");
        Into::<APInt>::into(attr.clone()).to_u32() as i32
    }
}

/// Materializes a 64-bit signed integer constant.
#[pliron_op(
    name = "jrt.const_i64",
    format = "$jrt_const_i64_value",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_const_i64_value: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtConstI64Op;

impl JrtConstI64Op {
    pub fn new(ctx: &mut Context, value: i64) -> Self {
        let i64_ty = IntegerType::get(ctx, 64, Signedness::Signed);
        let attr = IntegerAttr::new(i64_ty, APInt::from_u64(value as u64, bw(64)));
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i64_ty.into()],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_const_i64_value(ctx, attr);
        op
    }

    pub fn value(&self, ctx: &Context) -> i64 {
        let attr = self
            .get_attr_jrt_const_i64_value(ctx)
            .expect("jrt.const_i64 must carry jrt_const_i64_value");
        Into::<APInt>::into(attr.clone()).to_u64() as i64
    }
}

/// Materializes a 32-bit IEEE-754 float constant by exact bit pattern.
#[pliron_op(
    name = "jrt.const_f32",
    format = "$jrt_const_f32_bits",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_const_f32_bits: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtConstF32Op;

impl JrtConstF32Op {
    pub fn new(ctx: &mut Context, bits: u32) -> Self {
        let f32_ty = FP32Type::get(ctx);
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let attr = IntegerAttr::new(u32_ty, APInt::from_u32(bits, bw(32)));
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![f32_ty.into()],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_const_f32_bits(ctx, attr);
        op
    }

    pub fn bits(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_const_f32_bits(ctx)
            .expect("jrt.const_f32 must carry jrt_const_f32_bits");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Materializes a 64-bit IEEE-754 double constant by exact bit pattern.
#[pliron_op(
    name = "jrt.const_f64",
    format = "$jrt_const_f64_bits",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_const_f64_bits: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtConstF64Op;

impl JrtConstF64Op {
    pub fn new(ctx: &mut Context, bits: u64) -> Self {
        let f64_ty = FP64Type::get(ctx);
        let u64_ty = IntegerType::get(ctx, 64, Signedness::Unsigned);
        let attr = IntegerAttr::new(u64_ty, APInt::from_u64(bits, bw(64)));
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![f64_ty.into()],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_const_f64_bits(ctx, attr);
        op
    }

    pub fn bits(&self, ctx: &Context) -> u64 {
        let attr = self
            .get_attr_jrt_const_f64_bits(ctx)
            .expect("jrt.const_f64 must carry jrt_const_f64_bits");
        Into::<APInt>::into(attr.clone()).to_u64()
    }
}

/// Materializes a null `jrt.ptr`.
#[pliron_op(
    name = "jrt.const_null",
    format = "",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    verifier = "succ",
)]
pub struct JrtConstNullOp;

impl JrtConstNullOp {
    pub fn new(ctx: &mut Context) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Loads the running task's `Thread`, null before the thread first asks for one. A call may
/// switch tasks, so the load is never carried over one (see `emit_current_thread`).
#[pliron_op(
    name = "jrt.current_thread",
    format = "`:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    verifier = "succ",
)]
pub struct JrtCurrentThreadOp;

impl JrtCurrentThreadOp {
    pub fn new(ctx: &mut Context) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Loads from a function-local variable slot.
#[pliron_op(
    name = "jrt.local_load",
    format = "$jrt_local_load_slot `:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_local_load_slot: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtLocalLoadOp;

impl JrtLocalLoadOp {
    pub fn new(ctx: &mut Context, slot: u16, ty: TypeHandle) -> Self {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_local_load_slot(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(slot), bw(32))),
        );
        op
    }

    pub fn slot(&self, ctx: &Context) -> u16 {
        let attr = self
            .get_attr_jrt_local_load_slot(ctx)
            .expect("jrt.local_load must carry jrt_local_load_slot");
        u16::try_from(Into::<APInt>::into(attr.clone()).to_u32())
            .expect("local slot index fits in u16")
    }
}

/// Stores to a function-local variable slot.
#[pliron_op(
    name = "jrt.local_store",
    format = "$jrt_local_store_slot `,` $0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_local_store_slot: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtLocalStoreOp;

impl JrtLocalStoreOp {
    pub fn new(ctx: &mut Context, slot: u16, value: Value) -> Self {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_local_store_slot(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(slot), bw(32))),
        );
        op
    }

    pub fn slot(&self, ctx: &Context) -> u16 {
        let attr = self
            .get_attr_jrt_local_store_slot(ctx)
            .expect("jrt.local_store must carry jrt_local_store_slot");
        u16::try_from(Into::<APInt>::into(attr.clone()).to_u32())
            .expect("local slot index fits in u16")
    }
}

/// Binary arithmetic, bitwise, shift, or three-way comparison op.
#[pliron_op(
    name = "jrt.binop",
    format = "$jrt_binop_kind $0 `,` $1 `:` type($0)",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (jrt_binop_kind: StringAttr),
    verifier = "succ",
)]
pub struct JrtBinOp;

impl JrtBinOp {
    pub fn new(
        ctx: &mut Context,
        kind: JavaBinOpKind,
        lhs: Value,
        rhs: Value,
        result_ty: TypeHandle,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![lhs, rhs],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_binop_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> JavaBinOpKind {
        let s = self
            .get_attr_jrt_binop_kind(ctx)
            .expect("jrt.binop must carry jrt_binop_kind");
        JavaBinOpKind::parse(s.as_str())
    }
}

/// Unary negation or primitive conversion op.
#[pliron_op(
    name = "jrt.unaryop",
    format = "$jrt_unary_kind $0 `:` type($0)",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (jrt_unary_kind: StringAttr),
    verifier = "succ",
)]
pub struct JrtUnaryOp;

impl JrtUnaryOp {
    pub fn new(
        ctx: &mut Context,
        kind: JavaUnaryOpKind,
        input: Value,
        result_ty: TypeHandle,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![input],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_unary_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> JavaUnaryOpKind {
        let s = self
            .get_attr_jrt_unary_kind(ctx)
            .expect("jrt.unaryop must carry jrt_unary_kind");
        JavaUnaryOpKind::parse(s.as_str())
    }
}

/// `java.view_load`: a number from the bytes of an array, unchecked and unaligned.
#[pliron_op(
    name = "jrt.view_load",
    format = "$jrt_view_load_kind $jrt_view_load_order $0 `[` $1 `]` `:` type($0)",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (jrt_view_load_kind: StringAttr, jrt_view_load_order: StringAttr),
    verifier = "succ",
)]
pub struct JrtViewLoadOp;

impl JrtViewLoadOp {
    pub fn new(
        ctx: &mut Context,
        kind: ElemKind,
        order: ByteOrder,
        array: Value,
        index: Value,
        result_ty: TypeHandle,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![array, index],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_view_load_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op.set_attr_jrt_view_load_order(ctx, StringAttr::new(order.as_str().to_owned()));
        op
    }

    pub fn elem_kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_jrt_view_load_kind(ctx)
            .expect("jrt.view_load must carry jrt_view_load_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn order(&self, ctx: &Context) -> ByteOrder {
        let s = self
            .get_attr_jrt_view_load_order(ctx)
            .expect("jrt.view_load must carry jrt_view_load_order");
        ByteOrder::parse(s.as_str())
    }
}

/// `java.view_store`: a number over the bytes of an array, unchecked and unaligned.
#[pliron_op(
    name = "jrt.view_store",
    format = "$jrt_view_store_kind $jrt_view_store_order $0 `[` $1 `]` `,` $2",
    interfaces = [NOpdsInterface<3>, NResultsInterface<0>],
    attributes = (jrt_view_store_kind: StringAttr, jrt_view_store_order: StringAttr),
    verifier = "succ",
)]
pub struct JrtViewStoreOp;

impl JrtViewStoreOp {
    pub fn new(
        ctx: &mut Context,
        kind: ElemKind,
        order: ByteOrder,
        array: Value,
        index: Value,
        value: Value,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![array, index, value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_view_store_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op.set_attr_jrt_view_store_order(ctx, StringAttr::new(order.as_str().to_owned()));
        op
    }

    pub fn elem_kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_jrt_view_store_kind(ctx)
            .expect("jrt.view_store must carry jrt_view_store_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn order(&self, ctx: &Context) -> ByteOrder {
        let s = self
            .get_attr_jrt_view_store_order(ctx)
            .expect("jrt.view_store must carry jrt_view_store_order");
        ByteOrder::parse(s.as_str())
    }
}

/// Loads from an address outside the heap, which need not be aligned.
#[pliron_op(
    name = "jrt.native_load",
    format = "$jrt_native_load_kind $0 `:` type($0)",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (jrt_native_load_kind: StringAttr),
    verifier = "succ",
)]
pub struct JrtNativeLoadOp;

impl JrtNativeLoadOp {
    pub fn new(ctx: &mut Context, kind: NativeKind, address: Value, result_ty: TypeHandle) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![address],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_native_load_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> NativeKind {
        let s = self
            .get_attr_jrt_native_load_kind(ctx)
            .expect("jrt.native_load must carry jrt_native_load_kind");
        NativeKind::parse(s.as_str())
    }
}

/// Stores to an address outside the heap, which need not be aligned.
#[pliron_op(
    name = "jrt.native_store",
    format = "$jrt_native_store_kind $0 `,` $1",
    interfaces = [NOpdsInterface<2>, NResultsInterface<0>],
    attributes = (jrt_native_store_kind: StringAttr),
    verifier = "succ",
)]
pub struct JrtNativeStoreOp;

impl JrtNativeStoreOp {
    pub fn new(ctx: &mut Context, kind: NativeKind, address: Value, value: Value) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![address, value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_native_store_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> NativeKind {
        let s = self
            .get_attr_jrt_native_store_kind(ctx)
            .expect("jrt.native_store must carry jrt_native_store_kind");
        NativeKind::parse(s.as_str())
    }
}

/// Calls the C function at the address in operand 0 with the other operands, under the
/// platform's C calling convention. It may read and write any memory outside the heap and has
/// effects. It can call Java back and is a safepoint of the collector's: see `java.c_call`.
#[pliron_op(
    name = "jrt.c_call",
    format = "$jrt_c_call_signature `(` operands(CharSpace(`,`)) `)`",
    attributes = (jrt_c_call_signature: StringAttr),
)]
pub struct JrtCCallOp;

impl Verify for JrtCCallOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let signature = self.get_attr_jrt_c_call_signature(ctx);
        let signature = signature.and_then(|s| CSignature::parse(s.as_str()));
        if !signature.is_some_and(|s| s.describes(ctx, self.get_operation())) {
            return verify_err!(
                self.loc(ctx),
                "jrt.c_call takes an address and arguments, and gives a result, as its signature says"
            );
        }
        Ok(())
    }
}

impl JrtCCallOp {
    pub fn new(
        ctx: &mut Context,
        signature: &CSignature,
        operands: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let results = result_ty.into_iter().collect();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            results,
            operands,
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_c_call_signature(ctx, StringAttr::new(signature.text()));
        op
    }

    pub fn signature(&self, ctx: &Context) -> CSignature {
        let text = self
            .get_attr_jrt_c_call_signature(ctx)
            .expect("jrt.c_call must carry jrt_c_call_signature");
        CSignature::parse(text.as_str()).expect("jrt.c_call verifies its signature")
    }
}

/// The second operand when the first is not zero, else the third. All run before the choice.
#[pliron_op(
    name = "jrt.select",
    format = "$0 `,` $1 `,` $2 `:` type($0)",
    interfaces = [NOpdsInterface<3>, OneResultInterface],
)]
pub struct JrtSelectOp;

/// Codegen emits one conditional move, which takes an `i32` to test and picks between two
/// integers of the result's type.
impl Verify for JrtSelectOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let op = self.get_operation().deref(ctx);
        let cond = op.get_operand(0).get_type(ctx);
        let cond = cond.deref(ctx);
        let cond = cond.downcast_ref::<IntegerType>();
        if cond.is_none_or(|int| int.width() != 32) {
            return verify_err!(self.loc(ctx), "jrt.select tests a value that is not an i32");
        }
        let result = op.get_result(0).get_type(ctx);
        if !result.deref(ctx).is::<IntegerType>()
            || [1, 2]
                .iter()
                .any(|&i| op.get_operand(i).get_type(ctx) != result)
        {
            return verify_err!(
                self.loc(ctx),
                "jrt.select picks between two integers of its result's type"
            );
        }
        Ok(())
    }
}

impl JrtSelectOp {
    pub fn new(ctx: &mut Context, cond: Value, if_true: Value, if_false: Value) -> Self {
        let result_ty = if_true.get_type(ctx);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![cond, if_true, if_false],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Signed integer comparison producing a 32-bit 0/1 value.
#[pliron_op(
    name = "jrt.icmp",
    format = "$jrt_cmp_pred $0 `,` $1",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (jrt_cmp_pred: StringAttr),
)]
pub struct JrtICmpOp;

impl Verify for JrtICmpOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let is_ref = |i| {
            let operand = self.get_operation().deref(ctx).get_operand(i);
            operand.get_type(ctx).deref(ctx).is::<JrtPtrType>()
        };
        if is_ref(0) || is_ref(1) {
            return verify_err!(self.loc(ctx), "jrt.icmp compares a jrt.ptr");
        }
        Ok(())
    }
}

impl JrtICmpOp {
    pub fn new(ctx: &mut Context, pred: JavaCmpPred, lhs: Value, rhs: Value) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i32_ty.into()],
            vec![lhs, rhs],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_cmp_pred(ctx, StringAttr::new(pred.as_str().to_owned()));
        op
    }

    pub fn pred(&self, ctx: &Context) -> JavaCmpPred {
        let s = self
            .get_attr_jrt_cmp_pred(ctx)
            .expect("jrt.icmp must carry jrt_cmp_pred");
        JavaCmpPred::parse(s.as_str())
    }
}

/// Loads from a module-level `jrt.global`.
#[pliron_op(
    name = "jrt.load_global",
    format = "$jrt_load_global_symbol `:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_load_global_symbol: StringAttr),
    verifier = "succ",
)]
pub struct JrtLoadGlobalOp;

impl JrtLoadGlobalOp {
    pub fn new(ctx: &mut Context, symbol: impl Into<String>, ty: TypeHandle) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_load_global_symbol(ctx, StringAttr::new(symbol.into()));
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_load_global_symbol(ctx)
            .expect("jrt.load_global must carry jrt_load_global_symbol")
            .as_str()
            .to_owned()
    }
}

/// Stores to a module-level `jrt.global`.
#[pliron_op(
    name = "jrt.store_global",
    format = "$jrt_store_global_symbol `,` $0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_store_global_symbol: StringAttr),
    verifier = "succ",
)]
pub struct JrtStoreGlobalOp;

impl JrtStoreGlobalOp {
    pub fn new(ctx: &mut Context, symbol: impl Into<String>, value: Value) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_store_global_symbol(ctx, StringAttr::new(symbol.into()));
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_store_global_symbol(ctx)
            .expect("jrt.store_global must carry jrt_store_global_symbol")
            .as_str()
            .to_owned()
    }
}

/// Direct call to an internal compiled function in the same module.
#[pliron_op(
    name = "jrt.call",
    format = "$jrt_call_symbol `(` operands(CharSpace(`,`)) `)`",
    attributes = (
        jrt_call_symbol: StringAttr,
        jrt_call_check_null: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JrtCallOp;

impl JrtCallOp {
    pub fn new(
        ctx: &mut Context,
        symbol: impl Into<String>,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let results = result_ty.into_iter().collect();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), results, args, vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_call_symbol(ctx, StringAttr::new(symbol.into()));
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_call_symbol(ctx)
            .expect("jrt.call must carry jrt_call_symbol")
            .as_str()
            .to_owned()
    }

    pub fn checks_receiver_null(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_call_check_null(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_check_receiver_null(&self, ctx: &mut Context, check: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_jrt_call_check_null(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(check), bw(32))),
        );
    }
}

/// Allocates a multidimensional array through `jrt_multianewarray`. `meta` is the outermost
/// array type; the runtime finds each inner level's type through its component.
#[pliron_op(
    name = "jrt.multi_new_array",
    format = "$jrt_multi_meta `[` operands(CharSpace(`,`)) `]`",
    interfaces = [OneResultInterface],
    attributes = (jrt_multi_meta: StringAttr),
    verifier = "succ",
)]
pub struct JrtMultiNewArrayOp;

impl JrtMultiNewArrayOp {
    pub fn new(ctx: &mut Context, meta: impl Into<String>, counts: Vec<Value>) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            counts,
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_multi_meta(ctx, StringAttr::new(meta.into()));
        op
    }

    pub fn meta(&self, ctx: &Context) -> String {
        self.get_attr_jrt_multi_meta(ctx)
            .expect("jrt.multi_new_array must carry jrt_multi_meta")
            .as_str()
            .to_owned()
    }
}

/// Whether `meta` is the `ClassMeta` symbol of an array of a primitive type. No other class is
/// assignable to such a type, so comparing the header's class pointer with it decides a type test.
pub fn is_primitive_array_meta(meta: &str) -> bool {
    ["[Z", "[B", "[C", "[S", "[I", "[J", "[F", "[D"]
        .iter()
        .any(|descriptor| mangle_class_meta_symbol(descriptor) == meta)
}

/// Fails unless `meta` is the `ClassMeta` symbol of an array type.
fn verify_array_meta(loc: Location, meta: &str) -> PlironResult<()> {
    if !meta.starts_with(&mangle_class_meta_symbol("[")) {
        return verify_err!(loc, "an array type test names a class that is not an array");
    }
    Ok(())
}

/// `instanceof` against an array type, named by its `ClassMeta` symbol.
#[pliron_op(
    name = "jrt.instanceof_array",
    format = "$0 `is` $jrt_ioa_meta",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (jrt_ioa_meta: StringAttr),
)]
pub struct JrtInstanceOfArrayOp;

impl Verify for JrtInstanceOfArrayOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        verify_array_meta(self.loc(ctx), &self.meta(ctx))
    }
}

impl JrtInstanceOfArrayOp {
    pub fn new(ctx: &mut Context, object: Value, meta: impl Into<String>) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i32_ty.into()],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_ioa_meta(ctx, StringAttr::new(meta.into()));
        op
    }

    pub fn meta(&self, ctx: &Context) -> String {
        self.get_attr_jrt_ioa_meta(ctx)
            .expect("jrt.instanceof_array must carry jrt_ioa_meta")
            .as_str()
            .to_owned()
    }
}

/// `checkcast` to an array type, named by its `ClassMeta` symbol.
#[pliron_op(
    name = "jrt.checkcast_array",
    format = "$0 `to` $jrt_cca_meta",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (jrt_cca_meta: StringAttr),
)]
pub struct JrtCheckCastArrayOp;

impl Verify for JrtCheckCastArrayOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        verify_array_meta(self.loc(ctx), &self.meta(ctx))
    }
}

impl JrtCheckCastArrayOp {
    pub fn new(ctx: &mut Context, object: Value, meta: impl Into<String>) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_cca_meta(ctx, StringAttr::new(meta.into()));
        op
    }

    pub fn meta(&self, ctx: &Context) -> String {
        self.get_attr_jrt_cca_meta(ctx)
            .expect("jrt.checkcast_array must carry jrt_cca_meta")
            .as_str()
            .to_owned()
    }
}

/// Throws `NullPointerException` when the operand is null. One whose operand the optimizer
/// proved non-null is checked only where removed checks trap.
#[pliron_op(
    name = "jrt.null_check",
    format = "$0 $jrt_null_check_check",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_null_check_check: StringAttr),
    verifier = "succ",
)]
pub struct JrtNullCheckOp;

impl JrtNullCheckOp {
    pub fn new(ctx: &mut Context, object: Value) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_null_check_check(ctx, StringAttr::new("checked".to_owned()));
        op
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_null_check_check(ctx)
            .is_some_and(|s| s.as_str() == "nonnull")
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        self.set_attr_jrt_null_check_check(
            ctx,
            StringAttr::new(if nonnull { "nonnull" } else { "checked" }.to_owned()),
        );
    }
}

/// Enters the monitor of a non-null object in a cooperative program: inline when the word is
/// unlocked or the task's thin word with room for one more level, else `jrt_monitor_enter`,
/// which can switch tasks.
#[pliron_op(
    name = "jrt.monitor_enter",
    format = "$0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JrtMonitorEnterOp;

impl JrtMonitorEnterOp {
    pub fn new(ctx: &mut Context, object: Value) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Exits the monitor of a non-null object the running task holds, in a cooperative program:
/// inline when the word is the task's thin word, else `jrt_monitor_exit`.
#[pliron_op(
    name = "jrt.monitor_exit",
    format = "$0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JrtMonitorExitOp;

impl JrtMonitorExitOp {
    pub fn new(ctx: &mut Context, object: Value) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Where dispatch finds the method a devirtualized call replaced.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DispatchSlot {
    VTable { slot: u32 },
    ITable { interface_id: u32, slot: u32 },
}

/// A `java.dispatch_check`, carrying the same [`DispatchCall`]. When proof checks trap, codegen
/// resolves where dispatch finds the method and aborts unless the non-null operand selects the
/// call's target; otherwise it emits nothing, so nothing is resolved.
#[pliron_op(
    name = "jrt.dispatch_check",
    format = "$jrt_dispatch_call `(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_dispatch_call: DispatchCallAttr),
    verifier = "succ",
)]
pub struct JrtDispatchCheckOp;

impl JrtDispatchCheckOp {
    pub fn new(ctx: &mut Context, receiver: Value, call: Arc<DispatchCall>) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![receiver],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_dispatch_call(ctx, DispatchCallAttr::new(call));
        op
    }

    pub fn call(&self, ctx: &Context) -> Arc<DispatchCall> {
        self.get_attr_jrt_dispatch_call(ctx)
            .expect("jrt.dispatch_check carries its call")
            .call()
            .clone()
    }
}

/// Checks the value a folded comparison with null knew to be non-null
/// (`java.nonnull_fold_check`). When proof checks trap, codegen aborts if the value is null;
/// otherwise it emits nothing.
#[pliron_op(
    name = "jrt.nonnull_fold_check",
    format = "`(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_nonnull_fold_receiver: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtNonnullFoldCheckOp;

impl JrtNonnullFoldCheckOp {
    pub fn new(ctx: &mut Context, value: Value) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![value],
            vec![],
            0,
        );
        Self { op }
    }

    /// A check of the receiver of a call whose own null check a fact removed.
    pub fn for_receiver(ctx: &mut Context, value: Value) -> Self {
        let op = Self::new(ctx, value);
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        op.set_attr_jrt_nonnull_fold_receiver(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(1, bw(32))),
        );
        op
    }

    pub fn checks_receiver(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_nonnull_fold_receiver(ctx).is_some()
    }
}

/// Lowered target of a cast or `instanceof` proof check.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub enum TypeTestTarget {
    Class { euler_in: u32, euler_out: u32 },
    Interface { interface_id: u32 },
    Array { meta: String },
}

/// Attribute carrying a [`TypeTestTarget`] on `jrt.cast_proof_check` and
/// `jrt.instanceof_fold_check`.
#[pliron_attr(name = "jrt.type_test_target", verifier = "succ")]
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct TypeTestTargetAttr(TypeTestTarget);

impl TypeTestTargetAttr {
    pub fn new(target: TypeTestTarget) -> Self {
        Self(target)
    }

    pub fn target(&self) -> &TypeTestTarget {
        &self.0
    }
}

impl Printable for TypeTestTargetAttr {
    fn fmt(
        &self,
        ctx: &Context,
        state: &printable::State,
        f: &mut core::fmt::Formatter<'_>,
    ) -> core::fmt::Result {
        match &self.0 {
            TypeTestTarget::Class {
                euler_in,
                euler_out,
            } => write!(f, "class {euler_in} {euler_out}"),
            TypeTestTarget::Interface { interface_id } => write!(f, "interface {interface_id}"),
            TypeTestTarget::Array { meta } => {
                write!(f, "array ")?;
                quoted(meta).fmt(ctx, state, f)
            }
        }
    }
}

impl Parsable for TypeTestTargetAttr {
    type Arg = ();
    type Parsed = Self;

    fn parse<'a>(
        state_stream: &mut StateStream<'a>,
        _arg: Self::Arg,
    ) -> ParseResult<'a, Self::Parsed> {
        use pliron::combine::{
            Parser,
            error::UnexpectedParse,
            parser::char::{digit, letter, spaces},
        };
        let u32_parser = || {
            pliron::combine::many1::<String, _, _>(digit())
                .and_then(|s| s.parse::<u32>())
                .skip(spaces())
        };
        let (kind, _) = pliron::combine::many1::<String, _, _>(letter())
            .skip(spaces())
            .parse_stream(state_stream)
            .into_result()?;
        match kind.as_str() {
            "class" => (u32_parser(), u32_parser())
                .map(|(euler_in, euler_out)| {
                    Self(TypeTestTarget::Class {
                        euler_in,
                        euler_out,
                    })
                })
                .parse_stream(state_stream)
                .into(),
            "interface" => u32_parser()
                .map(|interface_id| Self(TypeTestTarget::Interface { interface_id }))
                .parse_stream(state_stream)
                .into(),
            "array" => quoted_string_parser()
                .map(|meta| Self(TypeTestTarget::Array { meta }))
                .parse_stream(state_stream)
                .into(),
            _ => pliron::combine::parser::choice::optional(pliron::combine::value(()))
                .and_then(|_| Err::<Self, _>(UnexpectedParse::Unexpected))
                .parse_stream(state_stream)
                .into(),
        }
    }
}

/// Checks an operand of a removed `java.checkcast`. When proof checks trap, codegen aborts if
/// the non-null value fails the type test; otherwise it emits nothing.
#[pliron_op(
    name = "jrt.cast_proof_check",
    format = "$0 `as` $jrt_cast_proof_target",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_cast_proof_target: TypeTestTargetAttr),
    verifier = "succ",
)]
pub struct JrtCastProofCheckOp;

impl JrtCastProofCheckOp {
    pub fn new(ctx: &mut Context, object: Value, target: TypeTestTarget) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_cast_proof_target(ctx, TypeTestTargetAttr::new(target));
        op
    }

    pub fn target(&self, ctx: &Context) -> TypeTestTarget {
        self.get_attr_jrt_cast_proof_target(ctx)
            .expect("jrt.cast_proof_check must carry jrt_cast_proof_target")
            .target()
            .clone()
    }
}

/// Checks an operand of a folded `java.instanceof`. When proof checks trap, codegen aborts if
/// the runtime test disagrees with `expected`; otherwise it emits nothing.
#[pliron_op(
    name = "jrt.instanceof_fold_check",
    format = "$0 `is` $jrt_io_fold_target `==` $jrt_io_fold_expected",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (
        jrt_io_fold_target: TypeTestTargetAttr,
        jrt_io_fold_expected: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JrtInstanceOfFoldCheckOp;

impl JrtInstanceOfFoldCheckOp {
    pub fn new(ctx: &mut Context, object: Value, target: TypeTestTarget, expected: i32) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_io_fold_target(ctx, TypeTestTargetAttr::new(target));
        op.set_attr_jrt_io_fold_expected(
            ctx,
            IntegerAttr::new(i32_ty, APInt::from_i32(expected, bw(32))),
        );
        op
    }

    pub fn target(&self, ctx: &Context) -> TypeTestTarget {
        self.get_attr_jrt_io_fold_target(ctx)
            .expect("jrt.instanceof_fold_check must carry jrt_io_fold_target")
            .target()
            .clone()
    }

    pub fn expected(&self, ctx: &Context) -> i32 {
        let attr = self
            .get_attr_jrt_io_fold_expected(ctx)
            .expect("jrt.instanceof_fold_check must carry jrt_io_fold_expected");
        Into::<APInt>::into(attr.clone()).to_i32()
    }
}

/// Checks a value that a method proven never to return null produced, naming the method. It
/// follows each call to a native method that `nullness.native_nonnull_returns` lists, and stands
/// at each inlined return of a proven method (`java.nonnull_return_check`). When proof checks
/// trap, codegen aborts if the value is null with no exception pending; otherwise it emits
/// nothing. A native that throws returns null with its exception pending.
#[pliron_op(
    name = "jrt.nonnull_result_check",
    format = "$jrt_method `(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_method: StringAttr),
    verifier = "succ",
)]
pub struct JrtNonnullResultCheckOp;

impl JrtNonnullResultCheckOp {
    pub fn new(ctx: &mut Context, result: Value, method: String) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![result],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_method(ctx, StringAttr::new(method));
        op
    }

    pub fn method(&self, ctx: &Context) -> String {
        self.get_attr_jrt_method(ctx)
            .expect("jrt.nonnull_result_check names its method")
            .as_str()
            .to_owned()
    }
}

/// Compares a value just loaded with the one the optimizer used in the load's place
/// (`java.load_check`). Codegen aborts if their bits differ.
#[pliron_op(
    name = "jrt.load_check",
    format = "$jrt_loaded `(` operands(CharSpace(`,`)) `)`",
    interfaces = [NOpdsInterface<2>, NResultsInterface<0>],
    attributes = (jrt_loaded: StringAttr),
    verifier = "succ",
)]
pub struct JrtLoadCheckOp;

impl JrtLoadCheckOp {
    pub fn new(ctx: &mut Context, loaded: Value, used: Value, what: String) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![loaded, used],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_loaded(ctx, StringAttr::new(what));
        op
    }

    /// What was loaded, as the trap names it.
    pub fn what(&self, ctx: &Context) -> String {
        self.get_attr_jrt_loaded(ctx)
            .expect("jrt.load_check names what it reads")
            .as_str()
            .to_owned()
    }
}

/// Checks a value read from a singleton field, which the optimizer proved is never null, naming
/// the field's global. When proof checks trap, codegen aborts if the value is null; otherwise
/// it emits nothing.
#[pliron_op(
    name = "jrt.nonnull_field_check",
    format = "$jrt_field `(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_field: StringAttr),
    verifier = "succ",
)]
pub struct JrtNonnullFieldCheckOp;

impl JrtNonnullFieldCheckOp {
    pub fn new(ctx: &mut Context, value: Value, field: String) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_field(ctx, StringAttr::new(field));
        op
    }

    pub fn field(&self, ctx: &Context) -> String {
        self.get_attr_jrt_field(ctx)
            .expect("jrt.nonnull_field_check names its field")
            .as_str()
            .to_owned()
    }
}

/// Checks that a reference field of an object holds a value, naming the field. It is lowered
/// from a constructor's exit check and exists only when proof checks trap; codegen loads the
/// field and aborts if it is null.
#[pliron_op(
    name = "jrt.field_fact_check",
    format = "$jrt_fact_field `(` $0 `+` $jrt_fact_offset `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_fact_field: StringAttr, jrt_fact_offset: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtFieldFactCheckOp;

impl JrtFieldFactCheckOp {
    pub fn new(ctx: &mut Context, object: Value, offset: u32, field: String) -> Self {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_fact_field(ctx, StringAttr::new(field));
        op.set_attr_jrt_fact_offset(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(offset, bw(32))),
        );
        op
    }

    pub fn field(&self, ctx: &Context) -> String {
        self.get_attr_jrt_fact_field(ctx)
            .expect("jrt.field_fact_check names its field")
            .as_str()
            .to_owned()
    }

    pub fn offset(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_fact_offset(ctx)
            .expect("jrt.field_fact_check carries its offset");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Checks a parameter the optimizer proved every call passes non-null, naming it. When proof
/// checks trap, codegen aborts if the value is null; otherwise it emits nothing.
#[pliron_op(
    name = "jrt.nonnull_param_check",
    format = "$jrt_param `(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (jrt_param: StringAttr),
    verifier = "succ",
)]
pub struct JrtNonnullParamCheckOp;

impl JrtNonnullParamCheckOp {
    pub fn new(ctx: &mut Context, value: Value, param: String) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_param(ctx, StringAttr::new(param));
        op
    }

    pub fn param(&self, ctx: &Context) -> String {
        self.get_attr_jrt_param(ctx)
            .expect("jrt.nonnull_param_check names its parameter")
            .as_str()
            .to_owned()
    }
}

/// Calls an external C-ABI symbol provided by `brolga-rt`.
#[pliron_op(
    name = "jrt.call_runtime",
    format = "$jrt_runtime_symbol `(` operands(CharSpace(`,`)) `)`",
    attributes = (jrt_runtime_symbol: StringAttr),
    verifier = "succ",
)]
pub struct JrtCallRuntimeOp;

impl JrtCallRuntimeOp {
    pub fn new(
        ctx: &mut Context,
        symbol: impl Into<String>,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let results = result_ty.into_iter().collect();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), results, args, vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_runtime_symbol(ctx, StringAttr::new(symbol.into()));
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_runtime_symbol(ctx)
            .expect("jrt.call_runtime must carry jrt_runtime_symbol")
            .as_str()
            .to_owned()
    }
}

/// Unconditional branch forwarding operands to target block arguments.
#[pliron_op(
    name = "jrt.br",
    format = "succ($0) `(` operands(CharSpace(`,`)) `)`",
    interfaces = [IsTerminatorInterface, OneSuccInterface],
    verifier = "succ",
)]
pub struct JrtBrOp;

impl JrtBrOp {
    pub fn new(ctx: &mut Context, target: Ptr<BasicBlock>, args: Vec<Value>) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            args,
            vec![target],
            0,
        );
        Self { op }
    }
}

#[op_interface_impl]
impl BranchOpInterface for JrtBrOp {
    fn verify_successor_operand_layout(&self, _ctx: &Context) -> PlironResult<()> {
        Ok(())
    }

    fn successor_operand_range(&self, ctx: &Context, succ_idx: usize) -> Range<usize> {
        assert_eq!(succ_idx, 0, "jrt.br has exactly 1 successor");
        0..self.get_operation().deref(ctx).get_num_operands()
    }

    fn add_successor_operand(&self, ctx: &mut Context, succ_idx: usize, operand: Value) -> usize {
        assert_eq!(succ_idx, 0, "jrt.br has exactly 1 successor");
        Operation::push_operand(self.get_operation(), ctx, operand)
    }

    fn remove_successor_operand(
        &self,
        ctx: &mut Context,
        succ_idx: usize,
        arg_idx: usize,
    ) -> Value {
        assert_eq!(succ_idx, 0, "jrt.br has exactly 1 successor");
        Operation::remove_operand(self.get_operation(), ctx, arg_idx)
    }
}

/// Conditional branch on a 32-bit non-zero condition.
/// Operands are laid out as `[cond, true_args..., false_args...]`.
#[pliron_op(
    name = "jrt.cond_br",
    format = "$0 `,` succ($0) `,` succ($1)",
    interfaces = [IsTerminatorInterface, NSuccsInterface<2>],
    attributes = (jrt_true_arg_count: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtCondBrOp;

impl JrtCondBrOp {
    pub fn new(
        ctx: &mut Context,
        cond: Value,
        true_target: Ptr<BasicBlock>,
        true_args: Vec<Value>,
        false_target: Ptr<BasicBlock>,
        false_args: Vec<Value>,
    ) -> Self {
        let true_count = true_args.len();
        let mut operands = Vec::with_capacity(1 + true_count + false_args.len());
        operands.push(cond);
        operands.extend(true_args);
        operands.extend(false_args);

        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            operands,
            vec![true_target, false_target],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_true_arg_count(
            ctx,
            IntegerAttr::new(
                u32_ty,
                APInt::from_u32(
                    u32::try_from(true_count).expect("a branch's argument count fits in u32"),
                    bw(32),
                ),
            ),
        );
        op
    }

    pub fn true_arg_count(&self, ctx: &Context) -> usize {
        let attr = self
            .get_attr_jrt_true_arg_count(ctx)
            .expect("jrt.cond_br must carry jrt_true_arg_count");
        Into::<APInt>::into(attr.clone()).to_u32() as usize
    }
}

#[op_interface_impl]
impl BranchOpInterface for JrtCondBrOp {
    fn verify_successor_operand_layout(&self, _ctx: &Context) -> PlironResult<()> {
        Ok(())
    }

    fn successor_operand_range(&self, ctx: &Context, succ_idx: usize) -> Range<usize> {
        let total = self.get_operation().deref(ctx).get_num_operands();
        let true_end = 1 + self.true_arg_count(ctx);
        match succ_idx {
            0 => 1..true_end,
            1 => true_end..total,
            _ => panic!("jrt.cond_br has exactly 2 successors"),
        }
    }

    fn add_successor_operand(&self, ctx: &mut Context, succ_idx: usize, operand: Value) -> usize {
        match succ_idx {
            0 => {
                let true_count = self.true_arg_count(ctx);
                let pos = 1 + true_count;
                Operation::insert_operand(self.get_operation(), ctx, pos, operand);
                let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
                self.set_attr_jrt_true_arg_count(
                    ctx,
                    IntegerAttr::new(
                        u32_ty,
                        APInt::from_u32(
                            u32::try_from(true_count + 1)
                                .expect("a branch's argument count fits in u32"),
                            bw(32),
                        ),
                    ),
                );
                true_count
            }
            1 => {
                let total_idx = Operation::push_operand(self.get_operation(), ctx, operand);
                total_idx - (1 + self.true_arg_count(ctx))
            }
            _ => panic!("jrt.cond_br has exactly 2 successors"),
        }
    }

    fn remove_successor_operand(
        &self,
        ctx: &mut Context,
        succ_idx: usize,
        arg_idx: usize,
    ) -> Value {
        match succ_idx {
            0 => {
                let true_count = self.true_arg_count(ctx);
                let val = Operation::remove_operand(self.get_operation(), ctx, 1 + arg_idx);
                let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
                self.set_attr_jrt_true_arg_count(
                    ctx,
                    IntegerAttr::new(
                        u32_ty,
                        APInt::from_u32(
                            u32::try_from(true_count - 1)
                                .expect("a branch's argument count fits in u32"),
                            bw(32),
                        ),
                    ),
                );
                val
            }
            1 => {
                let pos = 1 + self.true_arg_count(ctx) + arg_idx;
                Operation::remove_operand(self.get_operation(), ctx, pos)
            }
            _ => panic!("jrt.cond_br has exactly 2 successors"),
        }
    }
}

/// Multi-way integer switch. Successor 0 is the default; successors `1..=N` match `jrt_switch_keys`.
#[pliron_op(
    name = "jrt.switch",
    format = "$0 `cases` $jrt_switch_keys",
    interfaces = [IsTerminatorInterface],
    attributes = (jrt_switch_keys: StringAttr),
    verifier = "succ",
)]
pub struct JrtSwitchOp;

impl JrtSwitchOp {
    pub fn new(
        ctx: &mut Context,
        key: Value,
        default_target: Ptr<BasicBlock>,
        cases: Vec<(i32, Ptr<BasicBlock>)>,
        stack_args: Vec<Value>,
    ) -> Self {
        let mut operands = Vec::with_capacity(1 + stack_args.len());
        operands.push(key);
        operands.extend(stack_args);

        let mut successors = Vec::with_capacity(1 + cases.len());
        successors.push(default_target);
        let mut keys_csv = String::new();
        for (idx, (case_key, target)) in cases.into_iter().enumerate() {
            if idx > 0 {
                keys_csv.push(',');
            }
            keys_csv.push_str(&case_key.to_string());
            successors.push(target);
        }

        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            operands,
            successors,
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_switch_keys(ctx, StringAttr::new(keys_csv));
        op
    }

    pub fn case_keys(&self, ctx: &Context) -> Vec<i32> {
        let raw = self
            .get_attr_jrt_switch_keys(ctx)
            .expect("jrt.switch must carry jrt_switch_keys");
        let s = raw.as_str();
        if s.is_empty() {
            return Vec::new();
        }
        s.split(',')
            .map(|part| {
                part.parse::<i32>()
                    .expect("jrt_switch_keys must contain comma-separated i32 values")
            })
            .collect()
    }
}

#[op_interface_impl]
impl BranchOpInterface for JrtSwitchOp {
    fn verify_successor_operand_layout(&self, _ctx: &Context) -> PlironResult<()> {
        Ok(())
    }

    fn successor_operand_range(&self, ctx: &Context, succ_idx: usize) -> Range<usize> {
        let num_succs = self.get_operation().deref(ctx).get_num_successors();
        assert!(succ_idx < num_succs, "successor index out of bounds");
        1..self.get_operation().deref(ctx).get_num_operands()
    }

    fn add_successor_operand(&self, ctx: &mut Context, _succ_idx: usize, operand: Value) -> usize {
        Operation::push_operand(self.get_operation(), ctx, operand) - 1
    }

    fn remove_successor_operand(
        &self,
        ctx: &mut Context,
        _succ_idx: usize,
        arg_idx: usize,
    ) -> Value {
        Operation::remove_operand(self.get_operation(), ctx, 1 + arg_idx)
    }
}

/// The most cases a `jrt.class_switch` has.
pub const CLASS_SWITCH_MAX_CASES: usize = 256;

/// Branches to the first case whose class id interval holds the class of an object. Successor 0
/// is the default, taken for null and for a class no interval holds; successor `1 + i` belongs
/// to interval `i`. The intervals are in case order and may overlap.
///
/// Code generation loads the id once and compares it with each interval in turn, so the verifier
/// requires one non-empty interval for each case, and successors that take no arguments.
#[pliron_op(
    name = "jrt.class_switch",
    format = "$0 `classes` $jrt_class_switch_intervals",
    interfaces = [IsTerminatorInterface],
    attributes = (jrt_class_switch_intervals: StringAttr),
)]
pub struct JrtClassSwitchOp;

impl Verify for JrtClassSwitchOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let op = self.get_operation().deref(ctx);
        let cases = op.get_num_successors().saturating_sub(1);
        if op.get_num_operands() != 1
            || !op
                .get_operand(0)
                .get_type(ctx)
                .deref(ctx)
                .is::<JrtPtrType>()
            || !(1..=CLASS_SWITCH_MAX_CASES).contains(&cases)
        {
            return verify_err!(
                self.loc(ctx),
                "jrt.class_switch takes a jrt.ptr and has cases"
            );
        }
        if op
            .successors()
            .any(|bb| bb.deref(ctx).get_num_arguments() != 0)
        {
            return verify_err!(self.loc(ctx), "jrt.class_switch passes no block arguments");
        }
        let intervals = self.intervals(ctx);
        if intervals.len() != cases || intervals.iter().any(|(low, high)| low > high) {
            return verify_err!(
                self.loc(ctx),
                "jrt.class_switch needs one id interval for each case"
            );
        }
        Ok(())
    }
}

impl JrtClassSwitchOp {
    /// Each case is its `(low, high)` id interval and its target.
    pub fn new(
        ctx: &mut Context,
        object: Value,
        default_target: Ptr<BasicBlock>,
        cases: &[((u32, u32), Ptr<BasicBlock>)],
    ) -> Self {
        let mut successors = vec![default_target];
        successors.extend(cases.iter().map(|&(_, target)| target));
        let text: Vec<String> = cases
            .iter()
            .map(|((low, high), _)| format!("{low}-{high}"))
            .collect();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            successors,
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_class_switch_intervals(ctx, StringAttr::new(text.join(",")));
        op
    }

    pub fn intervals(&self, ctx: &Context) -> Vec<(u32, u32)> {
        let text = self
            .get_attr_jrt_class_switch_intervals(ctx)
            .expect("jrt.class_switch must carry its intervals");
        let number = |s: &str| s.parse::<u32>().expect("a class interval holds numbers");
        text.as_str()
            .split(',')
            .filter(|part| !part.is_empty())
            .map(|part| {
                let (low, high) = part.split_once('-').expect("a class interval has two ends");
                (number(low), number(high))
            })
            .collect()
    }
}

#[op_interface_impl]
impl BranchOpInterface for JrtClassSwitchOp {
    fn verify_successor_operand_layout(&self, _ctx: &Context) -> PlironResult<()> {
        Ok(())
    }

    fn successor_operand_range(&self, ctx: &Context, succ_idx: usize) -> Range<usize> {
        let num_succs = self.get_operation().deref(ctx).get_num_successors();
        assert!(succ_idx < num_succs, "successor index out of bounds");
        1..1
    }

    fn add_successor_operand(&self, _ctx: &mut Context, _succ_idx: usize, _: Value) -> usize {
        panic!("jrt.class_switch passes no block arguments")
    }

    fn remove_successor_operand(&self, _ctx: &mut Context, _: usize, _: usize) -> Value {
        panic!("jrt.class_switch passes no block arguments")
    }
}

/// Allocates a heap object initialized with the given `ClassMeta` symbol and byte size.
#[pliron_op(
    name = "jrt.alloc_object",
    format = "$jrt_alloc_class_meta ` size ` $jrt_alloc_size opt_attr($jrt_alloc_in_frame, $BoolAttr, label($in_frame), delimiters(` [`, `]`))",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (
        jrt_alloc_class_meta: StringAttr,
        jrt_alloc_size: IntegerAttr,
        jrt_alloc_in_frame: BoolAttr,
    ),
    verifier = "succ",
)]
pub struct JrtAllocObjectOp;

impl JrtAllocObjectOp {
    pub fn new(ctx: &mut Context, class_meta_sym: impl Into<String>, instance_size: u32) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_alloc_class_meta(ctx, StringAttr::new(class_meta_sym.into()));
        op.set_attr_jrt_alloc_size(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(instance_size, bw(32))),
        );
        op
    }

    /// Puts the object in the frame instead of the heap.
    pub fn set_in_frame(&self, ctx: &mut Context) {
        self.set_attr_jrt_alloc_in_frame(ctx, BoolAttr::new(true));
    }

    pub fn in_frame(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_alloc_in_frame(ctx).is_some()
    }

    pub fn class_meta_symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_alloc_class_meta(ctx)
            .expect("jrt.alloc_object must carry jrt_alloc_class_meta")
            .as_str()
            .to_owned()
    }

    pub fn instance_size(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_alloc_size(ctx)
            .expect("jrt.alloc_object must carry jrt_alloc_size");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Allocates a heap array initialized with the given array `ClassMeta` symbol, length, and
/// element byte size.
#[pliron_op(
    name = "jrt.alloc_array",
    format = "$jrt_alloc_array_meta `[` $0 `]` ` elem_size ` $jrt_alloc_array_elem_size",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (
        jrt_alloc_array_meta: StringAttr,
        jrt_alloc_array_elem_size: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JrtAllocArrayOp;

impl JrtAllocArrayOp {
    pub fn new(
        ctx: &mut Context,
        array_meta_sym: impl Into<String>,
        length: Value,
        elem_size: u32,
    ) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![length],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_alloc_array_meta(ctx, StringAttr::new(array_meta_sym.into()));
        op.set_attr_jrt_alloc_array_elem_size(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(elem_size, bw(32))),
        );
        op
    }

    pub fn array_meta_symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_alloc_array_meta(ctx)
            .expect("jrt.alloc_array must carry jrt_alloc_array_meta")
            .as_str()
            .to_owned()
    }

    pub fn elem_size(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_alloc_array_elem_size(ctx)
            .expect("jrt.alloc_array must carry jrt_alloc_array_elem_size");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Builds the entry method's `String[]` from C `main`'s `argc` and `argv`, using the given
/// reference-array `ClassMeta` symbol.
#[pliron_op(
    name = "jrt.main_args",
    format = "$jrt_main_args_meta `(` $0 `, ` $1 `)`",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (jrt_main_args_meta: StringAttr),
    verifier = "succ",
)]
pub struct JrtMainArgsOp;

impl JrtMainArgsOp {
    pub fn new(
        ctx: &mut Context,
        array_meta_sym: impl Into<String>,
        argc: Value,
        argv: Value,
    ) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![argc, argv],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_main_args_meta(ctx, StringAttr::new(array_meta_sym.into()));
        op
    }

    pub fn array_meta_symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_main_args_meta(ctx)
            .expect("jrt.main_args must carry jrt_main_args_meta")
            .as_str()
            .to_owned()
    }
}

/// Loads the `Class` object of a primitive type or `void`, which C `main` fetches once before
/// any Java code runs.
#[pliron_op(
    name = "jrt.const_primitive_class",
    format = "$jrt_primitive_class_descriptor",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_primitive_class_descriptor: StringAttr),
)]
pub struct JrtConstPrimitiveClassOp;

impl Verify for JrtConstPrimitiveClassOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let letter = self
            .get_attr_jrt_primitive_class_descriptor(ctx)
            .expect("jrt.const_primitive_class must carry jrt_primitive_class_descriptor");
        let mut chars = letter.as_str().chars();
        if !matches!(
            (chars.next(), chars.next()),
            (
                Some('Z' | 'B' | 'C' | 'S' | 'I' | 'J' | 'F' | 'D' | 'V'),
                None
            )
        ) {
            return verify_err!(
                self.loc(ctx),
                "jrt.const_primitive_class names no primitive type"
            );
        }
        Ok(())
    }
}

impl JrtConstPrimitiveClassOp {
    pub fn new(ctx: &mut Context, descriptor: char) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_primitive_class_descriptor(ctx, StringAttr::new(descriptor.to_string()));
        op
    }

    pub fn descriptor(&self, ctx: &Context) -> char {
        self.get_attr_jrt_primitive_class_descriptor(ctx)
            .expect("jrt.const_primitive_class must carry jrt_primitive_class_descriptor")
            .as_str()
            .chars()
            .next()
            .expect("a verified descriptor is one letter")
    }
}

/// Materializes a class word: the address of a static `ClassMeta` symbol, as an object's header
/// holds it. With no symbol it is zero, which no header holds. The result is an integer, so the
/// collector does not treat it as a heap root.
#[pliron_op(
    name = "jrt.class_word",
    format = "$jrt_class_word_meta `:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_class_word_meta: StringAttr),
)]
pub struct JrtClassWordOp;

impl Verify for JrtClassWordOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        if self
            .get_result(ctx)
            .get_type(ctx)
            .deref(ctx)
            .is::<JrtPtrType>()
        {
            return verify_err!(self.loc(ctx), "jrt.class_word yields a jrt.ptr");
        }
        Ok(())
    }
}

impl JrtClassWordOp {
    pub fn new(ctx: &mut Context, meta_symbol: Option<String>) -> Self {
        let word_ty = IntegerType::get(ctx, 64, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![word_ty.into()],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        // The empty string is no symbol.
        op.set_attr_jrt_class_word_meta(ctx, StringAttr::new(meta_symbol.unwrap_or_default()));
        op
    }

    pub fn meta_symbol(&self, ctx: &Context) -> Option<String> {
        let symbol = self
            .get_attr_jrt_class_word_meta(ctx)
            .expect("jrt.class_word must carry jrt_class_word_meta")
            .as_str()
            .to_owned();
        (!symbol.is_empty()).then_some(symbol)
    }
}

/// Materializes the canonical `java.lang.Class` pointer for a static `ClassMeta` symbol.
#[pliron_op(
    name = "jrt.const_class",
    format = "$jrt_const_class_meta",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_const_class_meta: StringAttr),
    verifier = "succ",
)]
pub struct JrtConstClassOp;

impl JrtConstClassOp {
    pub fn new(ctx: &mut Context, meta_symbol: impl Into<String>) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_const_class_meta(ctx, StringAttr::new(meta_symbol.into()));
        op
    }

    pub fn meta_symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_const_class_meta(ctx)
            .expect("jrt.const_class must carry jrt_const_class_meta")
            .as_str()
            .to_owned()
    }
}

/// Materializes an interned `java.lang.String` pointer from its UTF-16 code units.
#[pliron_op(
    name = "jrt.const_string",
    format = "$jrt_string_literal",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_string_literal: JavaStringAttr),
    verifier = "succ",
)]
pub struct JrtConstStringOp;

impl JrtConstStringOp {
    pub fn new(ctx: &mut Context, units: Vec<u16>) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_string_literal(ctx, JavaStringAttr::new(units));
        op
    }

    pub fn units(&self, ctx: &Context) -> Vec<u16> {
        self.get_attr_jrt_string_literal(ctx)
            .expect("jrt.const_string must carry jrt_string_literal")
            .units()
            .to_vec()
    }
}

/// Loads an instance field at a fixed byte offset from a heap object pointer.
#[pliron_op(
    name = "jrt.load_field",
    format = "$0 `+` $jrt_load_field_offset `(` $jrt_load_field_kind `)` $jrt_load_field_check `:` type($0)",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (
        jrt_load_field_offset: IntegerAttr,
        jrt_load_field_kind: StringAttr,
        jrt_load_field_check: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JrtLoadFieldOp;

impl JrtLoadFieldOp {
    pub fn new(
        ctx: &mut Context,
        object: Value,
        offset: u32,
        kind: ElemKind,
        result_ty: TypeHandle,
    ) -> Self {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_load_field_offset(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(offset, bw(32))),
        );
        op.set_attr_jrt_load_field_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op.set_attr_jrt_load_field_check(ctx, StringAttr::new("checked".to_owned()));
        op
    }

    pub fn offset(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_load_field_offset(ctx)
            .expect("jrt.load_field must carry jrt_load_field_offset");
        Into::<APInt>::into(attr.clone()).to_u32()
    }

    pub fn kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_jrt_load_field_kind(ctx)
            .expect("jrt.load_field must carry jrt_load_field_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_load_field_check(ctx)
            .is_some_and(|s| s.as_str() == "nonnull")
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        self.set_attr_jrt_load_field_check(
            ctx,
            StringAttr::new(if nonnull { "nonnull" } else { "checked" }.to_owned()),
        );
    }
}

/// Stores a value into an instance field at a fixed byte offset from a heap object pointer.
#[pliron_op(
    name = "jrt.store_field",
    format = "$0 `+` $jrt_store_field_offset `(` $jrt_store_field_kind `)` $jrt_store_field_check `,` $1",
    interfaces = [NOpdsInterface<2>, NResultsInterface<0>],
    attributes = (
        jrt_store_field_offset: IntegerAttr,
        jrt_store_field_kind: StringAttr,
        jrt_store_field_check: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JrtStoreFieldOp;

impl JrtStoreFieldOp {
    pub fn new(
        ctx: &mut Context,
        object: Value,
        value: Value,
        offset: u32,
        kind: ElemKind,
    ) -> Self {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object, value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_store_field_offset(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(offset, bw(32))),
        );
        op.set_attr_jrt_store_field_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op.set_attr_jrt_store_field_check(ctx, StringAttr::new("checked".to_owned()));
        op
    }

    pub fn offset(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_store_field_offset(ctx)
            .expect("jrt.store_field must carry jrt_store_field_offset");
        Into::<APInt>::into(attr.clone()).to_u32()
    }

    pub fn kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_jrt_store_field_kind(ctx)
            .expect("jrt.store_field must carry jrt_store_field_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_store_field_check(ctx)
            .is_some_and(|s| s.as_str() == "nonnull")
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        self.set_attr_jrt_store_field_check(
            ctx,
            StringAttr::new(if nonnull { "nonnull" } else { "checked" }.to_owned()),
        );
    }
}

/// Reads the 32-bit length header of a heap array.
#[pliron_op(
    name = "jrt.array_length",
    format = "$0 $jrt_array_length_check",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (jrt_array_length_check: StringAttr),
    verifier = "succ",
)]
pub struct JrtArrayLengthOp;

impl JrtArrayLengthOp {
    pub fn new(ctx: &mut Context, array: Value) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i32_ty.into()],
            vec![array],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_array_length_check(ctx, StringAttr::new("checked".to_owned()));
        op
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_array_length_check(ctx)
            .is_some_and(|s| s.as_str() == "nonnull")
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        self.set_attr_jrt_array_length_check(
            ctx,
            StringAttr::new(if nonnull { "nonnull" } else { "checked" }.to_owned()),
        );
    }
}

/// `String.hashCode()` (`checked` or `nonnull`): loads the string's stored hash, and calls
/// `jrt_string_hash_code` when it is 0 or the receiver is null. May throw.
#[pliron_op(
    name = "jrt.string_hash_code",
    format = "$0 $jrt_string_hash_code_check",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (jrt_string_hash_code_check: StringAttr),
    verifier = "succ",
)]
pub struct JrtStringHashCodeOp;

impl JrtStringHashCodeOp {
    pub fn new(ctx: &mut Context, string: Value) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i32_ty.into()],
            vec![string],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_string_hash_code_check(ctx, StringAttr::new("checked".to_owned()));
        op
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_string_hash_code_check(ctx)
            .is_some_and(|s| s.as_str() == "nonnull")
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        self.set_attr_jrt_string_hash_code_check(
            ctx,
            StringAttr::new(if nonnull { "nonnull" } else { "checked" }.to_owned()),
        );
    }
}

/// Element load from a heap array (`checked`, `nonnull`, or `inbounds`). A load from a
/// `String`'s code units reports a bad index as `StringIndexOutOfBoundsException`.
#[pliron_op(
    name = "jrt.array_load",
    format = "$jrt_array_load_kind $0 `[` $1 `]` $jrt_array_load_check `:` type($0)",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (
        jrt_array_load_kind: StringAttr,
        jrt_array_load_check: StringAttr,
        jrt_array_load_string_units: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JrtArrayLoadOp;

impl JrtArrayLoadOp {
    pub fn new(
        ctx: &mut Context,
        kind: ElemKind,
        array: Value,
        index: Value,
        result_ty: TypeHandle,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![array, index],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_array_load_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op.set_attr_jrt_array_load_check(ctx, StringAttr::new("checked".to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_jrt_array_load_kind(ctx)
            .expect("jrt.array_load must carry jrt_array_load_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn is_inbounds(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_array_load_check(ctx)
            .is_some_and(|s| s.as_str() == "inbounds")
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_array_load_check(ctx)
            .is_some_and(|s| matches!(s.as_str(), "inbounds" | "nonnull"))
    }

    pub fn set_check_mode(&self, ctx: &mut Context, nonnull: bool, inbounds: bool) {
        let mode = if inbounds {
            "inbounds"
        } else if nonnull {
            "nonnull"
        } else {
            "checked"
        };
        self.set_attr_jrt_array_load_check(ctx, StringAttr::new(mode.to_owned()));
    }

    /// Whether the load reads a `String`'s code units rather than an array's elements.
    pub fn reads_string_units(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_array_load_string_units(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_reads_string_units(&self, ctx: &mut Context) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_jrt_array_load_string_units(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(1, bw(32))),
        );
    }
}

/// Element store into a heap array (`checked`, `nonnull`, or `inbounds`). A reference store
/// also checks that the array's element type admits the value, unless `type_checked` is
/// cleared.
#[pliron_op(
    name = "jrt.array_store",
    format = "$jrt_array_store_kind $0 `[` $1 `]` $jrt_array_store_check $jrt_array_store_type `,` $2",
    interfaces = [NOpdsInterface<3>, NResultsInterface<0>],
    attributes = (
        jrt_array_store_kind: StringAttr,
        jrt_array_store_check: StringAttr,
        jrt_array_store_type: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JrtArrayStoreOp;

impl JrtArrayStoreOp {
    pub fn new(
        ctx: &mut Context,
        kind: ElemKind,
        array: Value,
        index: Value,
        value: Value,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![array, index, value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_array_store_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op.set_attr_jrt_array_store_check(ctx, StringAttr::new("checked".to_owned()));
        let type_check = if kind == ElemKind::Ref {
            "typechecked"
        } else {
            "untyped"
        };
        op.set_attr_jrt_array_store_type(ctx, StringAttr::new(type_check.to_owned()));
        op
    }

    /// Whether the store checks the value against the array's element type.
    pub fn is_type_checked(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_array_store_type(ctx)
            .expect("jrt.array_store must carry jrt_array_store_type")
            .as_str()
            == "typechecked"
    }

    /// Drops the element type check, for a store that cannot fail it.
    pub fn clear_type_check(&self, ctx: &mut Context) {
        self.set_attr_jrt_array_store_type(ctx, StringAttr::new("untyped".to_owned()));
    }

    pub fn kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_jrt_array_store_kind(ctx)
            .expect("jrt.array_store must carry jrt_array_store_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn is_inbounds(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_array_store_check(ctx)
            .is_some_and(|s| s.as_str() == "inbounds")
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_array_store_check(ctx)
            .is_some_and(|s| matches!(s.as_str(), "inbounds" | "nonnull"))
    }

    pub fn set_check_mode(&self, ctx: &mut Context, nonnull: bool, inbounds: bool) {
        let mode = if inbounds {
            "inbounds"
        } else if nonnull {
            "nonnull"
        } else {
            "checked"
        };
        self.set_attr_jrt_array_store_check(ctx, StringAttr::new(mode.to_owned()));
    }
}

/// Indirect virtual dispatch through `receiver->class_meta->vtable[slot]`.
#[pliron_op(
    name = "jrt.vtable_call",
    format = "`slot` $jrt_vtable_slot $jrt_vtable_check `(` operands(CharSpace(`,`)) `)`",
    attributes = (
        jrt_vtable_slot: IntegerAttr,
        jrt_vtable_check: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JrtVTableCallOp;

impl JrtVTableCallOp {
    pub fn new(
        ctx: &mut Context,
        slot: usize,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let results = result_ty.into_iter().collect();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), results, args, vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_vtable_slot(
            ctx,
            IntegerAttr::new(
                u32_ty,
                APInt::from_u32(
                    u32::try_from(slot).expect("vtable slot fits in u32"),
                    bw(32),
                ),
            ),
        );
        op.set_attr_jrt_vtable_check(ctx, StringAttr::new("checked".to_owned()));
        op
    }

    pub fn slot(&self, ctx: &Context) -> usize {
        let attr = self
            .get_attr_jrt_vtable_slot(ctx)
            .expect("jrt.vtable_call must carry jrt_vtable_slot");
        Into::<APInt>::into(attr.clone()).to_u32() as usize
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_vtable_check(ctx)
            .is_some_and(|s| s.as_str() == "nonnull")
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        self.set_attr_jrt_vtable_check(
            ctx,
            StringAttr::new(if nonnull { "nonnull" } else { "checked" }.to_owned()),
        );
    }
}

/// Compares two `jrt.ptr` values (`eq` or `ne`) producing a 32-bit 0/1 result.
#[pliron_op(
    name = "jrt.ptr_cmp",
    format = "$jrt_ptr_cmp_pred $0 `,` $1",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (jrt_ptr_cmp_pred: StringAttr),
)]
pub struct JrtPtrCmpOp;

impl Verify for JrtPtrCmpOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let is_ref = |i| {
            let operand = self.get_operation().deref(ctx).get_operand(i);
            operand.get_type(ctx).deref(ctx).is::<JrtPtrType>()
        };
        if !is_ref(0) || !is_ref(1) {
            return verify_err!(
                self.loc(ctx),
                "jrt.ptr_cmp compares a value that is no jrt.ptr"
            );
        }
        Ok(())
    }
}

impl JrtPtrCmpOp {
    pub fn new(ctx: &mut Context, pred: JavaCmpPred, lhs: Value, rhs: Value) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i32_ty.into()],
            vec![lhs, rhs],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_ptr_cmp_pred(ctx, StringAttr::new(pred.as_str().to_owned()));
        op
    }

    pub fn pred(&self, ctx: &Context) -> JavaCmpPred {
        let s = self
            .get_attr_jrt_ptr_cmp_pred(ctx)
            .expect("jrt.ptr_cmp must carry jrt_ptr_cmp_pred");
        JavaCmpPred::parse(s.as_str())
    }
}

/// Registers the address of a `jrt.ptr` static global as a GC root during startup.
#[pliron_op(
    name = "jrt.register_global_root",
    format = "$jrt_global_root_symbol",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (jrt_global_root_symbol: StringAttr),
    verifier = "succ",
)]
pub struct JrtRegisterGlobalRootOp;

impl JrtRegisterGlobalRootOp {
    pub fn new(ctx: &mut Context, symbol: impl Into<String>) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_global_root_symbol(ctx, StringAttr::new(symbol.into()));
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_global_root_symbol(ctx)
            .expect("jrt.register_global_root must carry jrt_global_root_symbol")
            .as_str()
            .to_owned()
    }
}

/// The address of a module-level `jrt.global`, for registering it with the runtime.
#[pliron_op(
    name = "jrt.global_addr",
    format = "$jrt_global_addr_symbol `:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (jrt_global_addr_symbol: StringAttr),
    verifier = "succ",
)]
pub struct JrtGlobalAddrOp;

impl JrtGlobalAddrOp {
    pub fn new(ctx: &mut Context, symbol: impl Into<String>) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_global_addr_symbol(ctx, StringAttr::new(symbol.into()));
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_global_addr_symbol(ctx)
            .expect("jrt.global_addr must carry jrt_global_addr_symbol")
            .as_str()
            .to_owned()
    }
}

/// Interface dispatch through `jrt_itable_lookup(receiver, iface_meta, slot)` + `call_indirect`.
/// The lookup throws for a receiver that does not implement the interface.
#[pliron_op(
    name = "jrt.itable_call",
    format = "`iface` $jrt_itable_meta `slot` $jrt_itable_slot $jrt_itable_check `(` operands(CharSpace(`,`)) `)`",
    attributes = (
        jrt_itable_meta: StringAttr,
        jrt_itable_slot: IntegerAttr,
        jrt_itable_check: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JrtITableCallOp;

impl JrtITableCallOp {
    pub fn new(
        ctx: &mut Context,
        interface_meta: impl Into<String>,
        slot: usize,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let results = result_ty.into_iter().collect();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), results, args, vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_itable_meta(ctx, StringAttr::new(interface_meta.into()));
        op.set_attr_jrt_itable_slot(
            ctx,
            IntegerAttr::new(
                u32_ty,
                APInt::from_u32(
                    u32::try_from(slot).expect("itable slot fits in u32"),
                    bw(32),
                ),
            ),
        );
        op.set_attr_jrt_itable_check(ctx, StringAttr::new("checked".to_owned()));
        op
    }

    /// The symbol of the interface's `ClassMeta`.
    pub fn interface_meta(&self, ctx: &Context) -> String {
        self.get_attr_jrt_itable_meta(ctx)
            .expect("jrt.itable_call must carry jrt_itable_meta")
            .as_str()
            .to_owned()
    }

    pub fn slot(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_itable_slot(ctx)
            .expect("jrt.itable_call must carry jrt_itable_slot");
        Into::<APInt>::into(attr.clone()).to_u32()
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_jrt_itable_check(ctx)
            .is_some_and(|s| s.as_str() == "nonnull")
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        self.set_attr_jrt_itable_check(
            ctx,
            StringAttr::new(if nonnull { "nonnull" } else { "checked" }.to_owned()),
        );
    }
}

/// O(1) Euler-tour subtype check for classes and arrays.
#[pliron_op(
    name = "jrt.instanceof_class",
    format = "$0 `in` `[` $jrt_io_euler_in `,` $jrt_io_euler_out `]`",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (
        jrt_io_euler_in: IntegerAttr,
        jrt_io_euler_out: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JrtInstanceOfClassOp;

impl JrtInstanceOfClassOp {
    pub fn new(ctx: &mut Context, object: Value, euler_in: u32, euler_out: u32) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i32_ty.into()],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_io_euler_in(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(euler_in, bw(32))),
        );
        op.set_attr_jrt_io_euler_out(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(euler_out, bw(32))),
        );
        op
    }

    pub fn euler_in(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_io_euler_in(ctx)
            .expect("jrt.instanceof_class must carry jrt_io_euler_in");
        Into::<APInt>::into(attr.clone()).to_u32()
    }

    pub fn euler_out(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_io_euler_out(ctx)
            .expect("jrt.instanceof_class must carry jrt_io_euler_out");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Checked class/array cast via Euler-tour intervals; throws `ClassCastException` on mismatch.
/// The target's `ClassMeta` symbol names the class in the exception message.
#[pliron_op(
    name = "jrt.checkcast_class",
    format = "$0 `in` `[` $jrt_cc_euler_in `,` $jrt_cc_euler_out `]` `to` $jrt_cc_meta",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (
        jrt_cc_euler_in: IntegerAttr,
        jrt_cc_euler_out: IntegerAttr,
        jrt_cc_meta: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JrtCheckCastClassOp;

impl JrtCheckCastClassOp {
    pub fn new(
        ctx: &mut Context,
        object: Value,
        euler_in: u32,
        euler_out: u32,
        meta: impl Into<String>,
    ) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_cc_euler_in(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(euler_in, bw(32))),
        );
        op.set_attr_jrt_cc_euler_out(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(euler_out, bw(32))),
        );
        op.set_attr_jrt_cc_meta(ctx, StringAttr::new(meta.into()));
        op
    }

    pub fn meta(&self, ctx: &Context) -> String {
        self.get_attr_jrt_cc_meta(ctx)
            .expect("jrt.checkcast_class must carry jrt_cc_meta")
            .as_str()
            .to_owned()
    }

    pub fn euler_in(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_cc_euler_in(ctx)
            .expect("jrt.checkcast_class must carry jrt_cc_euler_in");
        Into::<APInt>::into(attr.clone()).to_u32()
    }

    pub fn euler_out(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_cc_euler_out(ctx)
            .expect("jrt.checkcast_class must carry jrt_cc_euler_out");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Interface membership check via compressed itable.
#[pliron_op(
    name = "jrt.instanceof_iface",
    format = "$0 `implements` $jrt_io_iface_id",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (jrt_io_iface_id: IntegerAttr),
    verifier = "succ",
)]
pub struct JrtInstanceOfInterfaceOp;

impl JrtInstanceOfInterfaceOp {
    pub fn new(ctx: &mut Context, object: Value, interface_id: u32) -> Self {
        let i32_ty = IntegerType::get(ctx, 32, Signedness::Signed);
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![i32_ty.into()],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_io_iface_id(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(interface_id, bw(32))),
        );
        op
    }

    pub fn interface_id(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_io_iface_id(ctx)
            .expect("jrt.instanceof_iface must carry jrt_io_iface_id");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Checked interface cast via compressed itable; throws `ClassCastException` on mismatch.
/// The interface's `ClassMeta` symbol names it in the exception message.
#[pliron_op(
    name = "jrt.checkcast_iface",
    format = "$0 `implements` $jrt_cc_iface_id `to` $jrt_cci_meta",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (jrt_cc_iface_id: IntegerAttr, jrt_cci_meta: StringAttr),
    verifier = "succ",
)]
pub struct JrtCheckCastInterfaceOp;

impl JrtCheckCastInterfaceOp {
    pub fn new(
        ctx: &mut Context,
        object: Value,
        interface_id: u32,
        meta: impl Into<String>,
    ) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_cc_iface_id(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(interface_id, bw(32))),
        );
        op.set_attr_jrt_cci_meta(ctx, StringAttr::new(meta.into()));
        op
    }

    pub fn meta(&self, ctx: &Context) -> String {
        self.get_attr_jrt_cci_meta(ctx)
            .expect("jrt.checkcast_iface must carry jrt_cci_meta")
            .as_str()
            .to_owned()
    }

    pub fn interface_id(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_jrt_cc_iface_id(ctx)
            .expect("jrt.checkcast_iface must carry jrt_cc_iface_id");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Throws unless the operand is null or implements the interface of `jrt_cr_meta`, under the
/// rule `jrt_cr_special` names. An object whose subtype id is in one of the `jrt_cr_ranges`
/// passes inline, and every other object is left to the runtime.
#[pliron_op(
    name = "jrt.check_receiver",
    format = "$0 `implements` $jrt_cr_meta $jrt_cr_ranges",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (
        jrt_cr_meta: StringAttr,
        jrt_cr_special: BoolAttr,
        jrt_cr_ranges: VecAttr,
    ),
    verifier = "succ",
)]
pub struct JrtCheckReceiverOp;

impl JrtCheckReceiverOp {
    /// Each of `ranges` holds the subtype ids of classes that implement the interface, and of
    /// no other class that has an instance.
    pub fn new(
        ctx: &mut Context,
        object: Value,
        interface_meta: impl Into<String>,
        rule: ReceiverRule,
        ranges: &[(u32, u32)],
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_cr_meta(ctx, StringAttr::new(interface_meta.into()));
        op.set_attr_jrt_cr_special(ctx, BoolAttr::new(rule == ReceiverRule::InterfaceSpecial));
        let ranges = ranges
            .iter()
            .map(|&(euler_in, euler_out)| {
                TypeTestTargetAttr::new(TypeTestTarget::Class {
                    euler_in,
                    euler_out,
                })
                .into()
            })
            .collect();
        op.set_attr_jrt_cr_ranges(ctx, VecAttr(ranges));
        op
    }

    pub fn meta(&self, ctx: &Context) -> String {
        self.get_attr_jrt_cr_meta(ctx)
            .expect("jrt.check_receiver must carry jrt_cr_meta")
            .as_str()
            .to_owned()
    }

    pub fn rule(&self, ctx: &Context) -> ReceiverRule {
        let special = self
            .get_attr_jrt_cr_special(ctx)
            .expect("jrt.check_receiver must carry jrt_cr_special");
        if bool::from(special.clone()) {
            ReceiverRule::InterfaceSpecial
        } else {
            ReceiverRule::InterfaceCall
        }
    }

    pub fn ranges(&self, ctx: &Context) -> Vec<TypeTestTarget> {
        self.get_attr_jrt_cr_ranges(ctx)
            .expect("jrt.check_receiver must carry jrt_cr_ranges")
            .0
            .iter()
            .map(|attr| {
                attr.downcast_ref::<TypeTestTargetAttr>()
                    .expect("jrt_cr_ranges holds type test targets")
                    .target()
                    .clone()
            })
            .collect()
    }
}

/// Sets the pending runtime exception (`jrt_throw`).
#[pliron_op(
    name = "jrt.throw",
    format = "$0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JrtThrowOp;

impl JrtThrowOp {
    pub fn new(ctx: &mut Context, exception: Value) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![exception],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Reads the currently pending exception pointer without clearing it.
#[pliron_op(
    name = "jrt.catch_exception",
    format = "",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    verifier = "succ",
)]
pub struct JrtCatchExceptionOp;

impl JrtCatchExceptionOp {
    pub fn new(ctx: &mut Context) -> Self {
        let ptr_ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ptr_ty],
            vec![],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Clears the currently pending exception pointer.
#[pliron_op(
    name = "jrt.clear_exception",
    format = "",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JrtClearExceptionOp;

impl JrtClearExceptionOp {
    pub fn new(ctx: &mut Context) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        Self { op }
    }
}

/// Stops the program, through its shutdown hooks, when a signal is pending.
#[pliron_op(
    name = "jrt.poll_signal",
    format = "",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JrtPollSignalOp;

impl JrtPollSignalOp {
    pub fn new(ctx: &mut Context) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        Self { op }
    }
}

/// Branches to `succ($0)` when no exception is pending or `succ($1)` when an exception is pending.
#[pliron_op(
    name = "jrt.check_exception",
    format = "`normal` succ($0) `unwind` succ($1)",
    interfaces = [IsTerminatorInterface, NSuccsInterface<2>, NOpdsInterface<0>],
    verifier = "succ",
)]
pub struct JrtCheckExceptionOp;

impl JrtCheckExceptionOp {
    pub fn new(
        ctx: &mut Context,
        normal_target: Ptr<BasicBlock>,
        unwind_target: Ptr<BasicBlock>,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![],
            vec![normal_target, unwind_target],
            0,
        );
        Self { op }
    }
}

#[op_interface_impl]
impl BranchOpInterface for JrtCheckExceptionOp {
    fn verify_successor_operand_layout(&self, _ctx: &Context) -> PlironResult<()> {
        Ok(())
    }

    fn successor_operand_range(&self, _ctx: &Context, succ_idx: usize) -> Range<usize> {
        assert!(succ_idx < 2, "jrt.check_exception has exactly 2 successors");
        0..0
    }

    fn add_successor_operand(
        &self,
        _ctx: &mut Context,
        _succ_idx: usize,
        _operand: Value,
    ) -> usize {
        panic!("jrt.check_exception does not forward operands");
    }

    fn remove_successor_operand(
        &self,
        _ctx: &mut Context,
        _succ_idx: usize,
        _arg_idx: usize,
    ) -> Value {
        panic!("jrt.check_exception does not forward operands");
    }
}

/// Pops the current GC shadow-stack frame and returns a default zero value while keeping the
/// pending exception active for the caller.
#[pliron_op(
    name = "jrt.unwind_return",
    format = "",
    interfaces = [IsTerminatorInterface, NOpdsInterface<0>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JrtUnwindReturnOp;

impl JrtUnwindReturnOp {
    pub fn new(ctx: &mut Context) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        Self { op }
    }
}

/// A method that reachability analysis removed but a dispatch table or an enum `values()`
/// registration still names. Module-level: codegen gives `symbol` an entry that reports the
/// method by name and aborts, and the tables point there.
#[pliron_op(
    name = "jrt.removed_method",
    format = "$jrt_removed_method_symbol $jrt_removed_method_name",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (jrt_removed_method_symbol: StringAttr, jrt_removed_method_name: StringAttr),
    verifier = "succ",
)]
pub struct JrtRemovedMethodOp;

impl JrtRemovedMethodOp {
    pub fn new(
        ctx: &mut Context,
        symbol: impl Into<String>,
        method_name: impl Into<String>,
    ) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_removed_method_symbol(ctx, StringAttr::new(symbol.into()));
        op.set_attr_jrt_removed_method_name(ctx, StringAttr::new(method_name.into()));
        op
    }

    /// The removed method's symbol, which the tables name.
    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_removed_method_symbol(ctx)
            .expect("jrt.removed_method must carry jrt_removed_method_symbol")
            .as_str()
            .to_owned()
    }

    /// The name the abort message prints: `Class.methodDescriptor`.
    pub fn method_name(&self, ctx: &Context) -> String {
        self.get_attr_jrt_removed_method_name(ctx)
            .expect("jrt.removed_method must carry jrt_removed_method_name")
            .as_str()
            .to_owned()
    }
}

/// A method whose function is not compiled, because nothing refers to it once its calls are
/// inlined or removed. Module-level. Codegen emits nothing for it, and panics if anything asks
/// for its function.
#[pliron_op(
    name = "jrt.uncalled_method",
    format = "$jrt_uncalled_method_symbol",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (jrt_uncalled_method_symbol: StringAttr),
    verifier = "succ",
)]
pub struct JrtUncalledMethodOp;

impl JrtUncalledMethodOp {
    pub fn new(ctx: &mut Context, symbol: impl Into<String>) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_uncalled_method_symbol(ctx, StringAttr::new(symbol.into()));
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_uncalled_method_symbol(ctx)
            .expect("jrt.uncalled_method must carry jrt_uncalled_method_symbol")
            .as_str()
            .to_owned()
    }
}

/// Initializes `class` unless it has started (JLS 12.4.2): reads the state in its
/// `jrt.class_init_record`, and calls `jrt_init_class` unless it is done. May throw.
#[pliron_op(
    name = "jrt.init_class",
    format = "$jrt_init_class",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (jrt_init_class: StringAttr),
    verifier = "succ",
)]
pub struct JrtInitClassOp;

impl JrtInitClassOp {
    pub fn new(ctx: &mut Context, class_name: impl Into<String>) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_init_class(ctx, StringAttr::new(class_name.into()));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_jrt_init_class(ctx)
            .expect("jrt.init_class must carry jrt_init_class")
            .as_str()
            .to_owned()
    }
}

/// Stands where a lazy class's initialization guard was erased. When proof checks trap, codegen
/// aborts if the class's `jrt.class_init_record` is neither done nor in progress; otherwise it
/// emits nothing.
#[pliron_op(
    name = "jrt.init_class_check",
    format = "$jrt_init_class_check",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (jrt_init_class_check: StringAttr),
    verifier = "succ",
)]
pub struct JrtInitClassCheckOp;

impl JrtInitClassCheckOp {
    pub fn new(ctx: &mut Context, class_name: impl Into<String>) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_init_class_check(ctx, StringAttr::new(class_name.into()));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_jrt_init_class_check(ctx)
            .expect("jrt.init_class_check must carry jrt_init_class_check")
            .as_str()
            .to_owned()
    }
}

/// Reads the enum constant `jrt_enum_label_name`, in global `jrt_enum_label_symbol`, for a
/// pattern switch label on the enum `jrt_enum_label_class`. When the enum's
/// `jrt.class_init_record` is done, it loads the field; otherwise it calls `jrt_enum_label`,
/// which returns the constant once the enum's constant table exists and null before. May throw.
///
/// The verifier checks the result type and that the global is the constant's own field. The
/// record and the global are module-level ops that check mode does not emit, so codegen checks
/// that both exist before it emits any function (`codegen::verify_enum_labels`).
#[pliron_op(
    name = "jrt.enum_label",
    format = "$jrt_enum_label_class `.` $jrt_enum_label_name `,` $jrt_enum_label_symbol `:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (
        jrt_enum_label_class: StringAttr,
        jrt_enum_label_name: StringAttr,
        jrt_enum_label_symbol: StringAttr,
    )
)]
pub struct JrtEnumLabelOp;

impl Verify for JrtEnumLabelOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let (Some(class), Some(name), Some(symbol)) = (
            self.get_attr_jrt_enum_label_class(ctx),
            self.get_attr_jrt_enum_label_name(ctx),
            self.get_attr_jrt_enum_label_symbol(ctx),
        ) else {
            return verify_err!(
                self.loc(ctx),
                "jrt.enum_label lacks its class, constant or global"
            );
        };
        let (class, name) = (class.as_str(), name.as_str());
        let field = mangle_field_symbol(class, name, &format!("L{class};"));
        if symbol.as_str() != field {
            return verify_err!(
                self.loc(ctx),
                "jrt.enum_label on {class}.{name} reads global {}, not {field}",
                symbol.as_str()
            );
        }
        if !self
            .get_result(ctx)
            .get_type(ctx)
            .deref(ctx)
            .is::<JrtPtrType>()
        {
            return verify_err!(
                self.loc(ctx),
                "jrt.enum_label on {class}.{name} yields no jrt.ptr"
            );
        }
        Ok(())
    }
}

impl JrtEnumLabelOp {
    pub fn new(
        ctx: &mut Context,
        class_name: impl Into<String>,
        name: impl Into<String>,
        symbol: impl Into<String>,
        ty: TypeHandle,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_jrt_enum_label_class(ctx, StringAttr::new(class_name.into()));
        op.set_attr_jrt_enum_label_name(ctx, StringAttr::new(name.into()));
        op.set_attr_jrt_enum_label_symbol(ctx, StringAttr::new(symbol.into()));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_jrt_enum_label_class(ctx)
            .expect("jrt.enum_label must carry jrt_enum_label_class")
            .as_str()
            .to_owned()
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_jrt_enum_label_symbol(ctx)
            .expect("jrt.enum_label must carry jrt_enum_label_symbol")
            .as_str()
            .to_owned()
    }
}

/// Module-level initialization state of one class initialized at first use: its class, its
/// `<clinit>` if it has one, and the classes initialized before it, in order, that have records
/// too. When `clinit_first` is set, the `<clinit>` runs before those classes are initialized.
#[pliron_op(
    name = "jrt.class_init_record",
    format = "$jrt_record_class `clinit` $jrt_record_clinit `after` $jrt_record_predecessors `first` $jrt_record_clinit_first",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (
        jrt_record_class: StringAttr,
        jrt_record_clinit: StringAttr,
        jrt_record_predecessors: VecAttr,
        jrt_record_clinit_first: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JrtClassInitRecordOp;

impl JrtClassInitRecordOp {
    pub fn new(
        ctx: &mut Context,
        class_name: impl Into<String>,
        clinit: Option<String>,
        predecessors: Vec<String>,
        clinit_first: bool,
    ) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        let flag_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        op.set_attr_jrt_record_clinit_first(
            ctx,
            IntegerAttr::new(flag_ty, APInt::from_u32(u32::from(clinit_first), bw(32))),
        );
        op.set_attr_jrt_record_class(ctx, StringAttr::new(class_name.into()));
        op.set_attr_jrt_record_clinit(ctx, StringAttr::new(clinit.unwrap_or_default()));
        let predecessors = predecessors
            .into_iter()
            .map(|p| StringAttr::new(p).into())
            .collect();
        op.set_attr_jrt_record_predecessors(ctx, VecAttr::new(predecessors));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_jrt_record_class(ctx)
            .expect("jrt.class_init_record must carry jrt_record_class")
            .as_str()
            .to_owned()
    }

    /// The `<clinit>` symbol, or `None` when the class has none of its own.
    pub fn clinit(&self, ctx: &Context) -> Option<String> {
        let clinit = self
            .get_attr_jrt_record_clinit(ctx)
            .expect("jrt.class_init_record must carry jrt_record_clinit")
            .as_str()
            .to_owned();
        (!clinit.is_empty()).then_some(clinit)
    }

    /// Whether the `<clinit>` runs before the predecessors are initialized.
    pub fn clinit_first(&self, ctx: &Context) -> bool {
        let attr = self
            .get_attr_jrt_record_clinit_first(ctx)
            .expect("jrt.class_init_record must carry jrt_record_clinit_first");
        Into::<APInt>::into(attr.clone()).to_u32() != 0
    }

    pub fn predecessors(&self, ctx: &Context) -> Vec<String> {
        self.get_attr_jrt_record_predecessors(ctx)
            .expect("jrt.class_init_record must carry jrt_record_predecessors")
            .0
            .iter()
            .map(|a| {
                a.downcast_ref::<StringAttr>()
                    .expect("a predecessor is a class name")
                    .as_str()
                    .to_owned()
            })
            .collect()
    }
}

/// Returns from a lowered runtime function.
#[pliron_op(
    name = "jrt.return",
    format = "operands(CharSpace(`,`))",
    interfaces = [IsTerminatorInterface],
    verifier = "succ",
)]
pub struct JrtReturnOp;

impl JrtReturnOp {
    pub fn new(ctx: &mut Context, value: Option<Value>) -> Self {
        let operands = value.into_iter().collect();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            operands,
            vec![],
            0,
        );
        Self { op }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_arrays_of_primitives_are_decided_by_their_class_record() {
        let meta = mangle_class_meta_symbol;
        for descriptor in ["[Z", "[B", "[C", "[S", "[I", "[J", "[F", "[D"] {
            assert!(is_primitive_array_meta(&meta(descriptor)), "{descriptor}");
        }
        for descriptor in ["[[I", "[Ljava/lang/Object;", "[LZ;", "Z", "I"] {
            assert!(!is_primitive_array_meta(&meta(descriptor)), "{descriptor}");
        }
    }

    #[test]
    fn type_tests_and_primitive_classes_verify_what_they_name() {
        let ctx = &mut Context::new();
        let null = JrtConstNullOp::new(ctx);
        let value = null.get_result(ctx);
        for (name, valid) in [("[I", true), ("java/lang/Object", false)] {
            let meta = mangle_class_meta_symbol(name);
            let test = JrtInstanceOfArrayOp::new(ctx, value, meta.clone());
            let cast = JrtCheckCastArrayOp::new(ctx, value, meta);
            assert_eq!(test.verify(ctx).is_ok(), valid, "{name}");
            assert_eq!(cast.verify(ctx).is_ok(), valid, "{name}");
        }
        for (descriptor, valid) in [('F', true), ('V', true), ('L', false), ('[', false)] {
            let literal = JrtConstPrimitiveClassOp::new(ctx, descriptor);
            assert_eq!(literal.verify(ctx).is_ok(), valid, "{descriptor}");
        }
    }
}

#[cfg(test)]
mod select_tests {
    use pliron::{
        builtin::types::{IntegerType, Signedness},
        context::Context,
        op::Op,
        operation::{Operation, verify_operation},
        r#type::TypeHandle,
    };

    use super::*;

    /// Whether a select verifies with a condition, two values and a result of these types.
    fn verifies(ctx: &mut Context, [cond, a, b, result]: [TypeHandle; 4]) -> bool {
        let block = BasicBlock::new(ctx, None, vec![cond, a, b]);
        let operands = block.deref(ctx).arguments().collect();
        let info = JrtSelectOp::get_concrete_op_info();
        let op = Operation::new(ctx, info, vec![result], operands, vec![], 0);
        verify_operation(op, ctx).is_ok()
    }

    #[test]
    fn a_select_takes_an_i32_and_two_integers_of_its_result_type() {
        let ctx = &mut Context::new();
        let int: TypeHandle = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let long: TypeHandle = IntegerType::get(ctx, 64, Signedness::Signed).into();
        let unsigned: TypeHandle = IntegerType::get(ctx, 32, Signedness::Unsigned).into();
        let reference: TypeHandle = JrtPtrType::get(ctx).into();
        let float: TypeHandle = FP32Type::get(ctx).into();

        assert!(verifies(ctx, [int, int, int, int]));
        assert!(verifies(ctx, [int, long, long, long]));
        for wrong in [
            [long, int, int, int],
            [reference, int, int, int],
            [int, int, long, int],
            [int, long, int, int],
            [int, int, int, long],
            [int, int, unsigned, int],
            [int, float, float, float],
            [int, reference, reference, reference],
        ] {
            assert!(!verifies(ctx, wrong), "{wrong:?}");
        }
    }
}

const _: () = assert!(brolga_frontend::lifter::MAX_CONCAT_PIECES == brolga_rt::MAX_CONCAT_PIECES);

/// Concatenates already converted pieces within the runtime's stack budget.
#[pliron_op(
    name = "jrt.concat",
    format = "$jrt_concat_descriptor `(` operands(CharSpace(`,`)) `)`",
    interfaces = [OneResultInterface],
    attributes = (jrt_concat_descriptor: StringAttr),
)]
pub struct JrtConcatOp;

impl JrtConcatOp {
    pub fn new(ctx: &mut Context, descriptor: String, args: Vec<Value>) -> Self {
        let ty = JrtPtrType::get(ctx).into();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![ty], args, vec![], 0);
        let op = Self { op };
        op.set_attr_jrt_concat_descriptor(ctx, StringAttr::new(descriptor));
        op
    }
    pub fn signature(&self, ctx: &Context) -> brolga_frontend::descriptor::MethodSignature {
        brolga_frontend::descriptor::parse_method_descriptor(
            self.get_attr_jrt_concat_descriptor(ctx)
                .expect("concat descriptor")
                .as_str(),
        )
        .expect("a concat descriptor parses")
    }
}

impl Verify for JrtConcatOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let signature = self.signature(ctx);
        let operands: Vec<_> = self.get_operation().deref(ctx).operands().collect();
        if operands.len() != signature.params.len()
            || operands.is_empty()
            || operands.len() > brolga_rt::MAX_CONCAT_PIECES
        {
            return verify_err!(
                self.loc(ctx),
                "concat pieces exceed their stack budget or disagree with descriptor"
            );
        }
        for (value, kind) in operands.iter().zip(&signature.params) {
            let ty = value.get_type(ctx);
            let matches = match kind {
                brolga_frontend::descriptor::JvmType::Reference(name) => {
                    name == "java/lang/String" && ty.deref(ctx).is::<JrtPtrType>()
                }
                brolga_frontend::descriptor::JvmType::Float => ty.deref(ctx).is::<FP32Type>(),
                brolga_frontend::descriptor::JvmType::Double => ty.deref(ctx).is::<FP64Type>(),
                kind => ty
                    .deref(ctx)
                    .downcast_ref::<IntegerType>()
                    .is_some_and(|int| {
                        int.is_signed()
                            && int.width()
                                == if matches!(kind, brolga_frontend::descriptor::JvmType::Long) {
                                    64
                                } else {
                                    32
                                }
                    }),
            };
            if !matches {
                return verify_err!(self.loc(ctx), "concat piece type disagrees with its kind");
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod concat_tests {
    use super::*;
    use pliron::operation::verify_operation;

    #[test]
    fn concat_verification_rejects_wrong_piece_types_and_stack_overflow() {
        let ctx = &mut Context::new();
        let int = IntegerType::get(ctx, 32, Signedness::Signed).into();
        let long = IntegerType::get(ctx, 64, Signedness::Signed).into();
        let ptr = JrtPtrType::get(ctx).into();
        let block = BasicBlock::new(ctx, None, vec![int, long, ptr]);
        let values: Vec<_> = block.deref(ctx).arguments().collect();
        for (descriptor, args, valid) in [
            ("(I)Ljava/lang/String;".to_owned(), vec![values[0]], true),
            ("(J)Ljava/lang/String;".to_owned(), vec![values[1]], true),
            (
                "(Ljava/lang/String;)Ljava/lang/String;".to_owned(),
                vec![values[2]],
                true,
            ),
            ("(I)Ljava/lang/String;".to_owned(), vec![values[1]], false),
            ("(J)Ljava/lang/String;".to_owned(), vec![values[0]], false),
            ("(I)Ljava/lang/String;".to_owned(), vec![values[2]], false),
            (
                format!(
                    "({})Ljava/lang/String;",
                    "I".repeat(brolga_rt::MAX_CONCAT_PIECES + 1)
                ),
                vec![values[0]; brolga_rt::MAX_CONCAT_PIECES + 1],
                false,
            ),
        ] {
            let op = JrtConcatOp::new(ctx, descriptor, args);
            assert_eq!(verify_operation(op.get_operation(), ctx).is_ok(), valid);
        }
    }
}
