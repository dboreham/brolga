//! High-level semantic `java` dialect in `pliron`.

use std::{ops::Range, sync::Arc};

use pliron::{
    basic_block::BasicBlock,
    builtin::{
        attributes::{BoolAttr, IntegerAttr, StringAttr, TypeAttr},
        op_interfaces::{
            BranchOpInterface, IsTerminatorInterface, NOpdsInterface, NResultsInterface,
            NSuccsInterface, OneResultInterface, OneSuccInterface,
        },
        ops::FuncOp,
        types::{FP32Type, FP64Type, IntegerType, Signedness},
    },
    common_traits::Verify,
    context::{Context, Ptr},
    derive::{op_interface_impl, pliron_attr, pliron_op, pliron_type},
    identifier::Identifier,
    irfmt::parsers::quoted_string_parser,
    irfmt::printers::quoted,
    linked_list::LinkedList,
    op::Op,
    operation::Operation,
    parsable::{Parsable, ParseResult, StateStream},
    printable::{self, Printable},
    result::Result as PlironResult,
    r#type::{TypeHandle, Typed, TypedHandle},
    utils::apint::{APInt, bw},
    value::Value,
    verify_err,
};

use crate::descriptor::JvmType;

/// JVM reference type (`java.ref "java/lang/String"`, `java.ref "[I"`, etc.).
#[pliron_type(name = "java.ref", generate_get = true, verifier = "succ")]
#[derive(Hash, PartialEq, Eq, Debug, Clone)]
pub struct JavaRefType {
    descriptor: String,
}

impl JavaRefType {
    pub fn descriptor(&self) -> &str {
        &self.descriptor
    }
}

impl Printable for JavaRefType {
    fn fmt(
        &self,
        ctx: &Context,
        state: &printable::State,
        f: &mut core::fmt::Formatter<'_>,
    ) -> core::fmt::Result {
        quoted(&self.descriptor).fmt(ctx, state, f)
    }
}

impl Parsable for JavaRefType {
    type Arg = ();
    type Parsed = TypedHandle<Self>;

    fn parse<'a>(
        state_stream: &mut StateStream<'a>,
        _arg: Self::Arg,
    ) -> ParseResult<'a, Self::Parsed> {
        use pliron::combine::Parser;
        quoted_string_parser()
            .parse_stream(state_stream)
            .map(|descriptor| JavaRefType::get(state_stream.state.ctx, descriptor))
            .into()
    }
}

/// UTF-16 code units of a Java string literal, which may hold lone surrogates.
///
/// Prints as a quoted string. A backslash is written `\\` and a lone surrogate `\uXXXX` before
/// quoting, so the text round-trips exactly.
#[pliron_attr(name = "java.utf16", verifier = "succ")]
#[derive(PartialEq, Eq, Clone, Debug, Hash)]
pub struct JavaStringAttr(Vec<u16>);

impl JavaStringAttr {
    pub fn new(units: Vec<u16>) -> Self {
        Self(units)
    }

    pub fn units(&self) -> &[u16] {
        &self.0
    }

    fn escaped(&self) -> String {
        let mut out = String::with_capacity(self.0.len());
        for decoded in char::decode_utf16(self.0.iter().copied()) {
            match decoded {
                Ok('\\') => out.push_str("\\\\"),
                Ok(c) => out.push(c),
                Err(e) => out.push_str(&format!("\\u{:04x}", e.unpaired_surrogate())),
            }
        }
        out
    }

    fn unescaped(text: &str) -> Vec<u16> {
        let mut units = Vec::with_capacity(text.len());
        let mut chars = text.chars();
        while let Some(c) = chars.next() {
            if c != '\\' {
                let mut buf = [0u16; 2];
                units.extend_from_slice(c.encode_utf16(&mut buf));
                continue;
            }
            match chars.next() {
                Some('\\') => units.push(u16::from(b'\\')),
                Some('u') => {
                    let hex: String = chars.by_ref().take(4).collect();
                    units.push(u16::from_str_radix(&hex, 16).expect("surrogate escape"));
                }
                other => panic!("java.utf16 has no escape {other:?}"),
            }
        }
        units
    }
}

impl Printable for JavaStringAttr {
    fn fmt(
        &self,
        ctx: &Context,
        state: &printable::State,
        f: &mut core::fmt::Formatter<'_>,
    ) -> core::fmt::Result {
        quoted(&self.escaped()).fmt(ctx, state, f)
    }
}

impl Parsable for JavaStringAttr {
    type Arg = ();
    type Parsed = Self;

    fn parse<'a>(
        state_stream: &mut StateStream<'a>,
        _arg: Self::Arg,
    ) -> ParseResult<'a, Self::Parsed> {
        use pliron::combine::Parser;
        quoted_string_parser()
            .map(|text| JavaStringAttr(JavaStringAttr::unescaped(&text)))
            .parse_stream(state_stream)
            .into()
    }
}

/// Converts a parsed `JvmType` to its `pliron` SSA type in the `java` dialect.
/// Sub-int primitives (`boolean`, `byte`, `char`, `short`) widen to `si32` per JVMS §2.11.1.
pub fn jvm_type_to_pliron(ctx: &Context, ty: &JvmType) -> TypeHandle {
    match ty {
        JvmType::Boolean | JvmType::Byte | JvmType::Char | JvmType::Short | JvmType::Int => {
            IntegerType::get(ctx, 32, Signedness::Signed).into()
        }
        JvmType::Long => IntegerType::get(ctx, 64, Signedness::Signed).into(),
        JvmType::Float => FP32Type::get(ctx).into(),
        JvmType::Double => FP64Type::get(ctx).into(),
        JvmType::Reference(name) => JavaRefType::get(ctx, name.clone()).into(),
    }
}

/// Structured binary operations in the `java` dialect.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum JavaBinOpKind {
    Add,
    Sub,
    Mul,
    Div,
    Rem,
    And,
    Or,
    Xor,
    Shl,
    Shr,
    Ushr,
    Lcmp,
    Fcmpl,
    Fcmpg,
    Dcmpl,
    Dcmpg,
    /// Floating-point minimum: NaN if either operand is NaN, and -0.0 below +0.0.
    Min,
    /// Floating-point maximum: NaN if either operand is NaN, and +0.0 above -0.0.
    Max,
    /// The upper 64 bits of the signed 128-bit product of two `long`s.
    MulHigh,
    /// The upper 64 bits of the unsigned 128-bit product of two `long`s.
    UnsignedMulHigh,
}

impl JavaBinOpKind {
    /// The kind that computes the static call `owner.name descriptor` exactly (`Math.min` and
    /// `Math.max` on `float` and `double`, and the two high products of `Math`).
    pub fn for_math_call(owner: &str, name: &str, descriptor: &str) -> Option<Self> {
        if owner != "java/lang/Math" {
            return None;
        }
        match (name, descriptor) {
            ("min", "(DD)D" | "(FF)F") => Some(Self::Min),
            ("max", "(DD)D" | "(FF)F") => Some(Self::Max),
            ("multiplyHigh", "(JJ)J") => Some(Self::MulHigh),
            ("unsignedMultiplyHigh", "(JJ)J") => Some(Self::UnsignedMulHigh),
            _ => None,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Add => "add",
            Self::Sub => "sub",
            Self::Mul => "mul",
            Self::Div => "div",
            Self::Rem => "rem",
            Self::And => "and",
            Self::Or => "or",
            Self::Xor => "xor",
            Self::Shl => "shl",
            Self::Shr => "shr",
            Self::Ushr => "ushr",
            Self::Lcmp => "lcmp",
            Self::Fcmpl => "fcmpl",
            Self::Fcmpg => "fcmpg",
            Self::Dcmpl => "dcmpl",
            Self::Dcmpg => "dcmpg",
            Self::Min => "min",
            Self::Max => "max",
            Self::MulHigh => "mulhi",
            Self::UnsignedMulHigh => "umulhi",
        }
    }

    pub fn parse(s: &str) -> Self {
        match s {
            "add" => Self::Add,
            "sub" => Self::Sub,
            "mul" => Self::Mul,
            "div" => Self::Div,
            "rem" => Self::Rem,
            "and" => Self::And,
            "or" => Self::Or,
            "xor" => Self::Xor,
            "shl" => Self::Shl,
            "shr" => Self::Shr,
            "ushr" => Self::Ushr,
            "lcmp" => Self::Lcmp,
            "fcmpl" => Self::Fcmpl,
            "fcmpg" => Self::Fcmpg,
            "dcmpl" => Self::Dcmpl,
            "dcmpg" => Self::Dcmpg,
            "min" => Self::Min,
            "max" => Self::Max,
            "mulhi" => Self::MulHigh,
            "umulhi" => Self::UnsignedMulHigh,
            other => panic!("invalid JavaBinOpKind attribute: {other}"),
        }
    }
}

/// Structured unary and primitive conversion operations in the `java` dialect.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum JavaUnaryOpKind {
    Neg,
    I2l,
    I2f,
    I2d,
    L2i,
    L2f,
    L2d,
    F2i,
    F2l,
    F2d,
    D2i,
    D2l,
    D2f,
    I2b,
    I2c,
    I2s,
    Sqrt,
    Abs,
    Floor,
    Ceil,
    /// Rounds to the nearest integral value, ties to even (`Math.rint`).
    Rint,
    /// The bits of a `float` as an `int`, a NaN's included (`Float.floatToRawIntBits`).
    F2Bits,
    /// The `float` with the bits of an `int` (`Float.intBitsToFloat`).
    Bits2f,
    /// The bits of a `double` as a `long` (`Double.doubleToRawLongBits`).
    D2Bits,
    /// The `double` with the bits of a `long` (`Double.longBitsToDouble`).
    Bits2d,
}

impl JavaUnaryOpKind {
    /// The kind that computes the static call `owner.name descriptor` exactly, for the methods a
    /// single instruction implements bit for bit, NaNs included: some of `Math`, and the raw bit
    /// casts of `Float` and `Double`.
    pub fn for_static_call(owner: &str, name: &str, descriptor: &str) -> Option<Self> {
        match (owner, name, descriptor) {
            ("java/lang/Math", "sqrt", "(D)D") => Some(Self::Sqrt),
            ("java/lang/Math", "abs", "(D)D" | "(F)F") => Some(Self::Abs),
            ("java/lang/Math", "floor", "(D)D") => Some(Self::Floor),
            ("java/lang/Math", "ceil", "(D)D") => Some(Self::Ceil),
            ("java/lang/Math", "rint", "(D)D") => Some(Self::Rint),
            ("java/lang/Float", "floatToRawIntBits", "(F)I") => Some(Self::F2Bits),
            ("java/lang/Float", "intBitsToFloat", "(I)F") => Some(Self::Bits2f),
            ("java/lang/Double", "doubleToRawLongBits", "(D)J") => Some(Self::D2Bits),
            ("java/lang/Double", "longBitsToDouble", "(J)D") => Some(Self::Bits2d),
            _ => None,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Neg => "neg",
            Self::I2l => "i2l",
            Self::I2f => "i2f",
            Self::I2d => "i2d",
            Self::L2i => "l2i",
            Self::L2f => "l2f",
            Self::L2d => "l2d",
            Self::F2i => "f2i",
            Self::F2l => "f2l",
            Self::F2d => "f2d",
            Self::D2i => "d2i",
            Self::D2l => "d2l",
            Self::D2f => "d2f",
            Self::I2b => "i2b",
            Self::I2c => "i2c",
            Self::I2s => "i2s",
            Self::Sqrt => "sqrt",
            Self::Abs => "abs",
            Self::Floor => "floor",
            Self::Ceil => "ceil",
            Self::Rint => "rint",
            Self::F2Bits => "f2bits",
            Self::Bits2f => "bits2f",
            Self::D2Bits => "d2bits",
            Self::Bits2d => "bits2d",
        }
    }

    pub fn parse(s: &str) -> Self {
        match s {
            "neg" => Self::Neg,
            "i2l" => Self::I2l,
            "i2f" => Self::I2f,
            "i2d" => Self::I2d,
            "l2i" => Self::L2i,
            "l2f" => Self::L2f,
            "l2d" => Self::L2d,
            "f2i" => Self::F2i,
            "f2l" => Self::F2l,
            "f2d" => Self::F2d,
            "d2i" => Self::D2i,
            "d2l" => Self::D2l,
            "d2f" => Self::D2f,
            "i2b" => Self::I2b,
            "i2c" => Self::I2c,
            "i2s" => Self::I2s,
            "sqrt" => Self::Sqrt,
            "abs" => Self::Abs,
            "floor" => Self::Floor,
            "ceil" => Self::Ceil,
            "rint" => Self::Rint,
            "f2bits" => Self::F2Bits,
            "bits2f" => Self::Bits2f,
            "d2bits" => Self::D2Bits,
            "bits2d" => Self::Bits2d,
            other => panic!("invalid JavaUnaryOpKind attribute: {other}"),
        }
    }
}

/// The value a native load or store moves. A `byte` or a `short` load widens with its sign.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum NativeKind {
    Byte,
    Short,
    Int,
    Long,
    Float,
    Double,
}

impl NativeKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Byte => "byte",
            Self::Short => "short",
            Self::Int => "int",
            Self::Long => "long",
            Self::Float => "float",
            Self::Double => "double",
        }
    }

    pub fn parse(s: &str) -> Self {
        match s {
            "byte" => Self::Byte,
            "short" => Self::Short,
            "int" => Self::Int,
            "long" => Self::Long,
            "float" => Self::Float,
            "double" => Self::Double,
            other => panic!("invalid NativeKind attribute: {other}"),
        }
    }
}

/// The class whose `native` methods are loads and stores at an address. Only the library names it.
pub const NATIVE_MEMORY: &str = "brolga/internal/NativeMemory";

/// A method of [`NATIVE_MEMORY`] that the lifter turns into an op. The method checks nothing, so
/// each caller has already checked the address.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum NativeAccess {
    Load(NativeKind),
    Store(NativeKind),
}

impl NativeAccess {
    pub fn for_call(owner: &str, name: &str, descriptor: &str) -> Option<Self> {
        if owner != NATIVE_MEMORY {
            return None;
        }
        Some(match (name, descriptor) {
            ("getByte", "(J)B") => Self::Load(NativeKind::Byte),
            ("getShort", "(J)S") => Self::Load(NativeKind::Short),
            ("getInt", "(J)I") => Self::Load(NativeKind::Int),
            ("getLong", "(J)J") => Self::Load(NativeKind::Long),
            ("getFloat", "(J)F") => Self::Load(NativeKind::Float),
            ("getDouble", "(J)D") => Self::Load(NativeKind::Double),
            ("putByte", "(JB)V") => Self::Store(NativeKind::Byte),
            ("putShort", "(JS)V") => Self::Store(NativeKind::Short),
            ("putInt", "(JI)V") => Self::Store(NativeKind::Int),
            ("putLong", "(JJ)V") => Self::Store(NativeKind::Long),
            ("putFloat", "(JF)V") => Self::Store(NativeKind::Float),
            ("putDouble", "(JD)V") => Self::Store(NativeKind::Double),
            _ => return None,
        })
    }
}

/// Integer comparison predicates matching JVM `if*` and `if_icmp*` instructions.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum JavaCmpPred {
    Eq,
    Ne,
    Lt,
    Ge,
    Gt,
    Le,
}

impl JavaCmpPred {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Eq => "eq",
            Self::Ne => "ne",
            Self::Lt => "lt",
            Self::Ge => "ge",
            Self::Gt => "gt",
            Self::Le => "le",
        }
    }

    pub fn parse(s: &str) -> Self {
        match s {
            "eq" => Self::Eq,
            "ne" => Self::Ne,
            "lt" => Self::Lt,
            "ge" => Self::Ge,
            "gt" => Self::Gt,
            "le" => Self::Le,
            other => panic!("invalid JavaCmpPred attribute: {other}"),
        }
    }
}

/// Module-level declaration of a JVM static field.
#[pliron_op(
    name = "java.static_field",
    format = "$java_field_symbol `:` $java_field_type",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (
        java_field_symbol: StringAttr,
        java_field_type: TypeAttr,
        java_field_init: IntegerAttr,
        java_field_init_string: JavaStringAttr,
    ),
    verifier = "succ",
)]
pub struct JavaStaticFieldOp;

impl JavaStaticFieldOp {
    pub fn new(
        ctx: &mut Context,
        symbol: impl Into<String>,
        ty: TypeHandle,
        init_bits: Option<u64>,
    ) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_java_field_symbol(ctx, StringAttr::new(symbol.into()));
        op.set_attr_java_field_type(ctx, TypeAttr::new(ty));
        if let Some(bits) = init_bits {
            let u64_ty = IntegerType::get(ctx, 64, Signedness::Unsigned);
            op.set_attr_java_field_init(
                ctx,
                IntegerAttr::new(u64_ty, APInt::from_u64(bits, bw(64))),
            );
        }
        op
    }

    pub fn symbol(&self, ctx: &Context) -> String {
        self.get_attr_java_field_symbol(ctx)
            .expect("java.static_field must carry java_field_symbol")
            .as_str()
            .to_owned()
    }

    pub fn field_type(&self, ctx: &Context) -> TypeHandle {
        self.get_attr_java_field_type(ctx)
            .expect("java.static_field must carry java_field_type")
            .get_type(ctx)
    }

    pub fn init_bits(&self, ctx: &Context) -> Option<u64> {
        self.get_attr_java_field_init(ctx)
            .map(|a| Into::<APInt>::into(a.clone()).to_u64())
    }

    /// Makes the field start as the interned literal with UTF-16 code units `units`, as a
    /// `String` `ConstantValue` attribute asks.
    pub fn set_init_string(&self, ctx: &mut Context, units: Vec<u16>) {
        self.set_attr_java_field_init_string(ctx, JavaStringAttr::new(units));
    }

    pub fn init_string(&self, ctx: &Context) -> Option<Vec<u16>> {
        self.get_attr_java_field_init_string(ctx)
            .map(|a| a.units().to_vec())
    }
}

/// Materializes a 32-bit signed JVM `int` constant.
#[pliron_op(
    name = "java.const_int",
    format = "$java_const_int_value",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_const_int_value: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaConstIntOp;

impl JavaConstIntOp {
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
        op.set_attr_java_const_int_value(ctx, attr);
        op
    }

    pub fn value(&self, ctx: &Context) -> i32 {
        let attr = self
            .get_attr_java_const_int_value(ctx)
            .expect("java.const_int must carry java_const_int_value");
        Into::<APInt>::into(attr.clone()).to_u32() as i32
    }
}

/// Materializes a 64-bit signed JVM `long` constant.
#[pliron_op(
    name = "java.const_long",
    format = "$java_const_long_value",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_const_long_value: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaConstLongOp;

impl JavaConstLongOp {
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
        op.set_attr_java_const_long_value(ctx, attr);
        op
    }

    pub fn value(&self, ctx: &Context) -> i64 {
        let attr = self
            .get_attr_java_const_long_value(ctx)
            .expect("java.const_long must carry java_const_long_value");
        Into::<APInt>::into(attr.clone()).to_u64() as i64
    }
}

/// Materializes an IEEE-754 32-bit JVM `float` constant (stored by exact bit pattern).
#[pliron_op(
    name = "java.const_float",
    format = "$java_const_float_bits",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_const_float_bits: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaConstFloatOp;

impl JavaConstFloatOp {
    pub fn new(ctx: &mut Context, value: f32) -> Self {
        let f32_ty = FP32Type::get(ctx);
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        let attr = IntegerAttr::new(u32_ty, APInt::from_u32(value.to_bits(), bw(32)));
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![f32_ty.into()],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_const_float_bits(ctx, attr);
        op
    }

    pub fn bits(&self, ctx: &Context) -> u32 {
        let attr = self
            .get_attr_java_const_float_bits(ctx)
            .expect("java.const_float must carry java_const_float_bits");
        Into::<APInt>::into(attr.clone()).to_u32()
    }
}

/// Materializes an IEEE-754 64-bit JVM `double` constant (stored by exact bit pattern).
#[pliron_op(
    name = "java.const_double",
    format = "$java_const_double_bits",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_const_double_bits: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaConstDoubleOp;

impl JavaConstDoubleOp {
    pub fn new(ctx: &mut Context, value: f64) -> Self {
        let f64_ty = FP64Type::get(ctx);
        let u64_ty = IntegerType::get(ctx, 64, Signedness::Unsigned);
        let attr = IntegerAttr::new(u64_ty, APInt::from_u64(value.to_bits(), bw(64)));
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![f64_ty.into()],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_const_double_bits(ctx, attr);
        op
    }

    pub fn bits(&self, ctx: &Context) -> u64 {
        let attr = self
            .get_attr_java_const_double_bits(ctx)
            .expect("java.const_double must carry java_const_double_bits");
        Into::<APInt>::into(attr.clone()).to_u64()
    }
}

/// Materializes a JVM `null` reference (`aconst_null`).
#[pliron_op(
    name = "java.const_null",
    format = "`:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    verifier = "succ",
)]
pub struct JavaConstNullOp;

impl JavaConstNullOp {
    pub fn new(ctx: &mut Context) -> Self {
        let ty = JavaRefType::get(ctx, "java/lang/Object".to_owned()).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Loads a value from a JVM local variable slot.
#[pliron_op(
    name = "java.local_load",
    format = "$java_local_load_slot `:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_local_load_slot: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaLocalLoadOp;

impl JavaLocalLoadOp {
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
        op.set_attr_java_local_load_slot(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(slot), bw(32))),
        );
        op
    }

    pub fn slot(&self, ctx: &Context) -> u16 {
        let attr = self
            .get_attr_java_local_load_slot(ctx)
            .expect("java.local_load must carry java_local_load_slot");
        u16::try_from(Into::<APInt>::into(attr.clone()).to_u32())
            .expect("local slot index fits in u16")
    }
}

/// Stores a value into a JVM local variable slot.
#[pliron_op(
    name = "java.local_store",
    format = "$java_local_store_slot `,` $0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_local_store_slot: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaLocalStoreOp;

impl JavaLocalStoreOp {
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
        op.set_attr_java_local_store_slot(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(slot), bw(32))),
        );
        op
    }

    pub fn slot(&self, ctx: &Context) -> u16 {
        let attr = self
            .get_attr_java_local_store_slot(ctx)
            .expect("java.local_store must carry java_local_store_slot");
        u16::try_from(Into::<APInt>::into(attr.clone()).to_u32())
            .expect("local slot index fits in u16")
    }
}

/// Binary arithmetic, bitwise, shift, or three-way comparison operation.
#[pliron_op(
    name = "java.binop",
    format = "$java_binop_kind $0 `,` $1 `:` type($0)",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (java_binop_kind: StringAttr),
)]
pub struct JavaBinOp;

impl Verify for JavaBinOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let kind = self.kind(ctx);
        if !matches!(
            kind,
            JavaBinOpKind::MulHigh | JavaBinOpKind::UnsignedMulHigh
        ) {
            return Ok(());
        }
        let op = self.get_operation().deref(ctx);
        let long = |value: Value| {
            let ty = value.get_type(ctx);
            ty.deref(ctx)
                .downcast_ref::<IntegerType>()
                .is_some_and(|int| int.width() == 64)
        };
        if !op.operands().chain(op.results()).all(long) {
            return verify_err!(
                self.loc(ctx),
                "java.binop {} takes and yields long",
                kind.as_str()
            );
        }
        Ok(())
    }
}

impl JavaBinOp {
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
        op.set_attr_java_binop_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> JavaBinOpKind {
        let s = self
            .get_attr_java_binop_kind(ctx)
            .expect("java.binop must carry java_binop_kind");
        JavaBinOpKind::parse(s.as_str())
    }
}

/// Unary negation or primitive conversion operation.
#[pliron_op(
    name = "java.unaryop",
    format = "$java_unary_kind $0 `:` type($0)",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (java_unary_kind: StringAttr),
    verifier = "succ",
)]
pub struct JavaUnaryOp;

impl JavaUnaryOp {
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
        op.set_attr_java_unary_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> JavaUnaryOpKind {
        let s = self
            .get_attr_java_unary_kind(ctx)
            .expect("java.unaryop must carry java_unary_kind");
        JavaUnaryOpKind::parse(s.as_str())
    }
}

/// What the check before a view access compares its index with.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ViewBound {
    /// The length of the array that is accessed.
    Length,
    /// The limit of a buffer over the array, with the access at the buffer's offset plus the
    /// checked index. The library keeps the offset and the limit inside the array.
    Buffer,
}

impl ViewBound {
    fn as_str(self) -> &'static str {
        match self {
            Self::Length => "length",
            Self::Buffer => "buffer",
        }
    }

    fn parse(s: &str) -> Self {
        match s {
            "length" => Self::Length,
            "buffer" => Self::Buffer,
            other => panic!("invalid ViewBound attribute: {other}"),
        }
    }
}

/// Reads a number of `kind` from the bytes of a `byte[]` at an index, which need not be aligned.
/// It checks nothing, so what proves the array non-null and the bytes inside it runs before it.
#[pliron_op(
    name = "java.view_load",
    format = "$java_view_load_kind $java_view_load_order $java_view_load_bound $0 `[` $1 `]` `:` type($0)",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (
        java_view_load_kind: StringAttr,
        java_view_load_order: StringAttr,
        java_view_load_bound: StringAttr
    ),
    verifier = "succ",
)]
pub struct JavaViewLoadOp;

impl JavaViewLoadOp {
    pub fn new(
        ctx: &mut Context,
        kind: ElemKind,
        order: ByteOrder,
        bound: ViewBound,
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
        op.set_attr_java_view_load_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op.set_attr_java_view_load_order(ctx, StringAttr::new(order.as_str().to_owned()));
        op.set_attr_java_view_load_bound(ctx, StringAttr::new(bound.as_str().to_owned()));
        op
    }

    pub fn elem_kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_java_view_load_kind(ctx)
            .expect("java.view_load must carry java_view_load_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn order(&self, ctx: &Context) -> ByteOrder {
        let s = self
            .get_attr_java_view_load_order(ctx)
            .expect("java.view_load must carry java_view_load_order");
        ByteOrder::parse(s.as_str())
    }

    pub fn bound(&self, ctx: &Context) -> ViewBound {
        let s = self
            .get_attr_java_view_load_bound(ctx)
            .expect("java.view_load must carry java_view_load_bound");
        ViewBound::parse(s.as_str())
    }
}

/// Writes a number of `kind` over the bytes of a `byte[]` at an index, which need not be aligned:
/// it changes elements of the array. It checks nothing, as `java.view_load` does not.
#[pliron_op(
    name = "java.view_store",
    format = "$java_view_store_kind $java_view_store_order $java_view_store_bound $0 `[` $1 `]` `,` $2",
    interfaces = [NOpdsInterface<3>, NResultsInterface<0>],
    attributes = (
        java_view_store_kind: StringAttr,
        java_view_store_order: StringAttr,
        java_view_store_bound: StringAttr
    ),
    verifier = "succ",
)]
pub struct JavaViewStoreOp;

impl JavaViewStoreOp {
    pub fn new(
        ctx: &mut Context,
        kind: ElemKind,
        order: ByteOrder,
        bound: ViewBound,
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
        op.set_attr_java_view_store_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op.set_attr_java_view_store_order(ctx, StringAttr::new(order.as_str().to_owned()));
        op.set_attr_java_view_store_bound(ctx, StringAttr::new(bound.as_str().to_owned()));
        op
    }

    pub fn elem_kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_java_view_store_kind(ctx)
            .expect("java.view_store must carry java_view_store_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn order(&self, ctx: &Context) -> ByteOrder {
        let s = self
            .get_attr_java_view_store_order(ctx)
            .expect("java.view_store must carry java_view_store_order");
        ByteOrder::parse(s.as_str())
    }

    pub fn bound(&self, ctx: &Context) -> ViewBound {
        let s = self
            .get_attr_java_view_store_bound(ctx)
            .expect("java.view_store must carry java_view_store_bound");
        ViewBound::parse(s.as_str())
    }
}

/// Loads from an address outside the heap. It cannot throw, so what makes the address safe to
/// read runs before it. It reads no field, static or array element.
#[pliron_op(
    name = "java.native_load",
    format = "$java_native_load_kind $0 `:` type($0)",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (java_native_load_kind: StringAttr),
    verifier = "succ",
)]
pub struct JavaNativeLoadOp;

impl JavaNativeLoadOp {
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
        op.set_attr_java_native_load_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> NativeKind {
        let s = self
            .get_attr_java_native_load_kind(ctx)
            .expect("java.native_load must carry java_native_load_kind");
        NativeKind::parse(s.as_str())
    }
}

/// Stores to an address outside the heap. It cannot throw, and it writes no field, static or array
/// element.
#[pliron_op(
    name = "java.native_store",
    format = "$java_native_store_kind $0 `,` $1",
    interfaces = [NOpdsInterface<2>, NResultsInterface<0>],
    attributes = (java_native_store_kind: StringAttr),
    verifier = "succ",
)]
pub struct JavaNativeStoreOp;

impl JavaNativeStoreOp {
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
        op.set_attr_java_native_store_kind(ctx, StringAttr::new(kind.as_str().to_owned()));
        op
    }

    pub fn kind(&self, ctx: &Context) -> NativeKind {
        let s = self
            .get_attr_java_native_store_kind(ctx)
            .expect("java.native_store must carry java_native_store_kind");
        NativeKind::parse(s.as_str())
    }
}

/// A type a C function takes or returns: the C type that a Java carrier of `java.lang.foreign`
/// stands for. An address travels as [`CType::I64`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum CType {
    Bool,
    I8,
    U16,
    I16,
    I32,
    I64,
    F32,
    F64,
}

impl CType {
    pub fn from_letter(letter: u8) -> Option<Self> {
        Some(match letter {
            b'Z' => Self::Bool,
            b'B' => Self::I8,
            b'C' => Self::U16,
            b'S' => Self::I16,
            b'I' => Self::I32,
            b'J' => Self::I64,
            b'F' => Self::F32,
            b'D' => Self::F64,
            _ => return None,
        })
    }

    pub fn letter(self) -> char {
        match self {
            Self::Bool => 'Z',
            Self::I8 => 'B',
            Self::U16 => 'C',
            Self::I16 => 'S',
            Self::I32 => 'I',
            Self::I64 => 'J',
            Self::F32 => 'F',
            Self::F64 => 'D',
        }
    }

    /// Whether `ty` is the type of the Java value that stands for this C type: `int` for the
    /// narrow ones, as everywhere in Java code.
    pub fn is_carried_by(self, ctx: &Context, ty: TypeHandle) -> bool {
        let ty = ty.deref(ctx);
        let integer = |width| {
            ty.downcast_ref::<IntegerType>()
                .is_some_and(|i| i.width() == width)
        };
        match self {
            Self::Bool | Self::I8 | Self::U16 | Self::I16 | Self::I32 => integer(32),
            Self::I64 => integer(64),
            Self::F32 => ty.downcast_ref::<FP32Type>().is_some(),
            Self::F64 => ty.downcast_ref::<FP64Type>().is_some(),
        }
    }
}

/// A C function's signature, written as a method descriptor over the letters of [`CType`] and
/// `V`, such as `(JIF)D`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CSignature {
    pub params: Vec<CType>,
    pub result: Option<CType>,
}

impl CSignature {
    pub fn parse(text: &str) -> Option<Self> {
        let (params, result) = text.strip_prefix('(')?.split_once(')')?;
        let params = params
            .bytes()
            .map(CType::from_letter)
            .collect::<Option<Vec<_>>>()?;
        let result = match result.as_bytes() {
            [b'V'] => None,
            [letter] => Some(CType::from_letter(*letter)?),
            _ => return None,
        };
        Some(Self { params, result })
    }

    pub fn text(&self) -> String {
        let params: String = self.params.iter().map(|t| t.letter()).collect();
        format!("({params}){}", self.result.map_or('V', CType::letter))
    }

    /// Whether `op` calls such a function: its operands are an address and then the arguments,
    /// and it has a result where the function returns one.
    pub fn describes(&self, ctx: &Context, op: Ptr<Operation>) -> bool {
        let op = op.deref(ctx);
        let operands: Vec<_> = op.operands().map(|v| v.get_type(ctx)).collect();
        let mut takes = std::iter::once(CType::I64).chain(self.params.iter().copied());
        let results: Vec<_> = op.results().map(|v| v.get_type(ctx)).collect();
        operands.len() == self.params.len() + 1
            && operands
                .iter()
                .all(|&ty| takes.next().is_some_and(|c| c.is_carried_by(ctx, ty)))
            && match (self.result, results.as_slice()) {
                (None, []) => true,
                (Some(c), &[ty]) => c.is_carried_by(ctx, ty),
                _ => false,
            }
    }
}

/// Calls the C function at the address in operand 0 with the other operands, under the
/// platform's C calling convention.
///
/// What may be assumed about it: nothing but its signature. It may read and write any memory
/// outside the heap, and whatever else the process holds, and it has effects even when its result
/// is unused, so no pass may remove, merge, repeat or move it across a load or store. It counts
/// as a call to the load eliminator. It leaves no exception pending. C can call Java back, which
/// runs any code and collects, so the references live across it are in its stack map; no Java
/// thread switches during it, and C is given no heap address. What makes the address and the
/// arguments safe runs before it.
#[pliron_op(
    name = "java.c_call",
    format = "$java_c_call_signature `(` operands(CharSpace(`,`)) `)`",
    attributes = (java_c_call_signature: StringAttr),
)]
pub struct JavaCCallOp;

impl Verify for JavaCCallOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let signature = self.get_attr_java_c_call_signature(ctx);
        let signature = signature.and_then(|s| CSignature::parse(s.as_str()));
        if !signature.is_some_and(|s| s.describes(ctx, self.get_operation())) {
            return verify_err!(
                self.loc(ctx),
                "java.c_call takes an address and arguments, and gives a result, as its signature says"
            );
        }
        Ok(())
    }
}

impl JavaCCallOp {
    pub fn new(
        ctx: &mut Context,
        signature: &CSignature,
        address: Value,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let results = result_ty.into_iter().collect();
        let operands = std::iter::once(address).chain(args).collect();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            results,
            operands,
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_c_call_signature(ctx, StringAttr::new(signature.text()));
        op
    }

    pub fn signature(&self, ctx: &Context) -> CSignature {
        let text = self
            .get_attr_java_c_call_signature(ctx)
            .expect("java.c_call must carry java_c_call_signature");
        CSignature::parse(text.as_str()).expect("java.c_call verifies its signature")
    }
}

/// Signed integer comparison producing a 32-bit 0/1 boolean.
#[pliron_op(
    name = "java.icmp",
    format = "$java_cmp_pred $0 `,` $1",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (java_cmp_pred: StringAttr),
    verifier = "succ",
)]
pub struct JavaICmpOp;

impl JavaICmpOp {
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
        op.set_attr_java_cmp_pred(ctx, StringAttr::new(pred.as_str().to_owned()));
        op
    }

    pub fn pred(&self, ctx: &Context) -> JavaCmpPred {
        let s = self
            .get_attr_java_cmp_pred(ctx)
            .expect("java.icmp must carry java_cmp_pred");
        JavaCmpPred::parse(s.as_str())
    }
}

/// Reads a JVM static field (`getstatic`).
#[pliron_op(
    name = "java.get_static",
    format = "$java_get_static_owner `.` $java_get_static_name `:` $java_get_static_descriptor",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (
        java_get_static_owner: StringAttr,
        java_get_static_name: StringAttr,
        java_get_static_descriptor: StringAttr,
        java_get_static_nonnull: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JavaGetStaticOp;

impl JavaGetStaticOp {
    pub fn new(
        ctx: &mut Context,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
        result_ty: TypeHandle,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_get_static_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_get_static_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_get_static_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_get_static_owner(ctx)
            .expect("java.get_static must carry java_get_static_owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_get_static_name(ctx)
            .expect("java.get_static must carry java_get_static_name")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_get_static_descriptor(ctx)
            .expect("java.get_static must carry java_get_static_descriptor")
            .as_str()
            .to_owned()
    }

    /// Whether the null-check pass relies on this read being non-null, because it reads a
    /// singleton field. A binary built with proof checks checks such a read.
    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_get_static_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_get_static_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }
}

/// Writes a JVM static field (`putstatic`).
#[pliron_op(
    name = "java.put_static",
    format = "$java_put_static_owner `.` $java_put_static_name `:` $java_put_static_descriptor `,` $0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (
        java_put_static_owner: StringAttr,
        java_put_static_name: StringAttr,
        java_put_static_descriptor: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JavaPutStaticOp;

impl JavaPutStaticOp {
    pub fn new(
        ctx: &mut Context,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
        value: Value,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_put_static_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_put_static_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_put_static_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_put_static_owner(ctx)
            .expect("java.put_static must carry java_put_static_owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_put_static_name(ctx)
            .expect("java.put_static must carry java_put_static_name")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_put_static_descriptor(ctx)
            .expect("java.put_static must carry java_put_static_descriptor")
            .as_str()
            .to_owned()
    }
}

/// Calls a JVM static method (`invokestatic`).
#[pliron_op(
    name = "java.invoke_static",
    format = "$java_invoke_static_owner `.` $java_invoke_static_name $java_invoke_static_descriptor `(` operands(CharSpace(`,`)) `)`",
    attributes = (
        java_invoke_static_owner: StringAttr,
        java_invoke_static_name: StringAttr,
        java_invoke_static_descriptor: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JavaInvokeStaticOp;

impl JavaInvokeStaticOp {
    pub fn new(
        ctx: &mut Context,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let results = result_ty.into_iter().collect();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), results, args, vec![], 0);
        let op = Self { op };
        op.set_attr_java_invoke_static_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_invoke_static_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_invoke_static_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_static_owner(ctx)
            .expect("java.invoke_static must carry java_invoke_static_owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_static_name(ctx)
            .expect("java.invoke_static must carry java_invoke_static_name")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_static_descriptor(ctx)
            .expect("java.invoke_static must carry java_invoke_static_descriptor")
            .as_str()
            .to_owned()
    }
}

/// Calls a JVM virtual method (`invokevirtual`); operand 0 is the receiver.
#[pliron_op(
    name = "java.invoke_virtual",
    format = "$java_invoke_virtual_owner `.` $java_invoke_virtual_name $java_invoke_virtual_descriptor `(` operands(CharSpace(`,`)) `)`",
    attributes = (
        java_invoke_virtual_owner: StringAttr,
        java_invoke_virtual_name: StringAttr,
        java_invoke_virtual_descriptor: StringAttr,
        java_invoke_virtual_nonnull: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JavaInvokeVirtualOp;

impl JavaInvokeVirtualOp {
    pub fn new(
        ctx: &mut Context,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let results = result_ty.into_iter().collect();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), results, args, vec![], 0);
        let op = Self { op };
        op.set_attr_java_invoke_virtual_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_invoke_virtual_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_invoke_virtual_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_virtual_owner(ctx)
            .expect("java.invoke_virtual must carry java_invoke_virtual_owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_virtual_name(ctx)
            .expect("java.invoke_virtual must carry java_invoke_virtual_name")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_virtual_descriptor(ctx)
            .expect("java.invoke_virtual must carry java_invoke_virtual_descriptor")
            .as_str()
            .to_owned()
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_invoke_virtual_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_invoke_virtual_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }
}

/// Unconditional branch forwarding operands to the target block's arguments.
#[pliron_op(
    name = "java.br",
    format = "succ($0) `(` operands(CharSpace(`,`)) `)`",
    interfaces = [IsTerminatorInterface, OneSuccInterface],
    verifier = "succ",
)]
pub struct JavaBrOp;

impl JavaBrOp {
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
impl BranchOpInterface for JavaBrOp {
    fn verify_successor_operand_layout(&self, _ctx: &Context) -> PlironResult<()> {
        Ok(())
    }

    fn successor_operand_range(&self, ctx: &Context, succ_idx: usize) -> Range<usize> {
        assert_eq!(succ_idx, 0, "java.br has exactly 1 successor");
        0..self.get_operation().deref(ctx).get_num_operands()
    }

    fn add_successor_operand(&self, ctx: &mut Context, succ_idx: usize, operand: Value) -> usize {
        assert_eq!(succ_idx, 0, "java.br has exactly 1 successor");
        Operation::push_operand(self.get_operation(), ctx, operand)
    }

    fn remove_successor_operand(
        &self,
        ctx: &mut Context,
        succ_idx: usize,
        arg_idx: usize,
    ) -> Value {
        assert_eq!(succ_idx, 0, "java.br has exactly 1 successor");
        Operation::remove_operand(self.get_operation(), ctx, arg_idx)
    }
}

/// Conditional branch on a 32-bit non-zero condition.
/// Operands are laid out as `[cond, true_args..., false_args...]`.
#[pliron_op(
    name = "java.cond_br",
    format = "$0 `,` succ($0) `,` succ($1)",
    interfaces = [IsTerminatorInterface, NSuccsInterface<2>],
    attributes = (java_true_arg_count: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaCondBrOp;

impl JavaCondBrOp {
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
        op.set_attr_java_true_arg_count(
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
            .get_attr_java_true_arg_count(ctx)
            .expect("java.cond_br must carry java_true_arg_count");
        Into::<APInt>::into(attr.clone()).to_u32() as usize
    }
}

#[op_interface_impl]
impl BranchOpInterface for JavaCondBrOp {
    fn verify_successor_operand_layout(&self, _ctx: &Context) -> PlironResult<()> {
        Ok(())
    }

    fn successor_operand_range(&self, ctx: &Context, succ_idx: usize) -> Range<usize> {
        let total = self.get_operation().deref(ctx).get_num_operands();
        let true_end = 1 + self.true_arg_count(ctx);
        match succ_idx {
            0 => 1..true_end,
            1 => true_end..total,
            _ => panic!("java.cond_br has exactly 2 successors"),
        }
    }

    fn add_successor_operand(&self, ctx: &mut Context, succ_idx: usize, operand: Value) -> usize {
        match succ_idx {
            0 => {
                let true_count = self.true_arg_count(ctx);
                let pos = 1 + true_count;
                Operation::insert_operand(self.get_operation(), ctx, pos, operand);
                let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
                self.set_attr_java_true_arg_count(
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
            _ => panic!("java.cond_br has exactly 2 successors"),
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
                self.set_attr_java_true_arg_count(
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
            _ => panic!("java.cond_br has exactly 2 successors"),
        }
    }
}

/// Multi-way integer switch (`tableswitch` and `lookupswitch`).
/// Successor 0 is the default target; successors `1..=N` match comma-separated keys in `java_switch_keys`.
/// Operands are `[key_value, shared_stack_args...]`.
#[pliron_op(
    name = "java.switch",
    format = "$0 `cases` $java_switch_keys",
    interfaces = [IsTerminatorInterface],
    attributes = (java_switch_keys: StringAttr),
    verifier = "succ",
)]
pub struct JavaSwitchOp;

impl JavaSwitchOp {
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
        op.set_attr_java_switch_keys(ctx, StringAttr::new(keys_csv));
        op
    }

    pub fn case_keys(&self, ctx: &Context) -> Vec<i32> {
        let raw = self
            .get_attr_java_switch_keys(ctx)
            .expect("java.switch must carry java_switch_keys");
        let s = raw.as_str();
        if s.is_empty() {
            return Vec::new();
        }
        s.split(',')
            .map(|part| {
                part.parse::<i32>()
                    .expect("java_switch_keys must contain comma-separated i32 values")
            })
            .collect()
    }
}

#[op_interface_impl]
impl BranchOpInterface for JavaSwitchOp {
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

/// The order of a number's bytes in memory.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ByteOrder {
    Big,
    Little,
}

impl ByteOrder {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Big => "big",
            Self::Little => "little",
        }
    }

    pub fn parse(s: &str) -> Self {
        match s {
            "big" => Self::Big,
            "little" => Self::Little,
            other => panic!("invalid ByteOrder attribute: {other}"),
        }
    }
}

/// Element kinds for JVM arrays and field storage widths.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ElemKind {
    Boolean,
    Byte,
    /// The element of an array that is a `byte[]` or a `boolean[]`, known only at run time. A
    /// store through it narrows the value as the array's own kind does (JVMS 6.5, `bastore`).
    /// Only a `bastore` that cannot name its array's type uses it.
    ByteOrBoolean,
    Char,
    Short,
    Int,
    Long,
    Float,
    Double,
    Ref,
}

impl ElemKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Boolean => "boolean",
            Self::Byte => "byte",
            Self::ByteOrBoolean => "byte_or_boolean",
            Self::Char => "char",
            Self::Short => "short",
            Self::Int => "int",
            Self::Long => "long",
            Self::Float => "float",
            Self::Double => "double",
            Self::Ref => "ref",
        }
    }

    pub fn parse(s: &str) -> Self {
        match s {
            "boolean" => Self::Boolean,
            "byte" => Self::Byte,
            "byte_or_boolean" => Self::ByteOrBoolean,
            "char" => Self::Char,
            "short" => Self::Short,
            "int" => Self::Int,
            "long" => Self::Long,
            "float" => Self::Float,
            "double" => Self::Double,
            "ref" => Self::Ref,
            other => panic!("invalid ElemKind attribute: {other}"),
        }
    }

    pub fn from_jvm_type(ty: &JvmType) -> Self {
        match ty {
            JvmType::Boolean => Self::Boolean,
            JvmType::Byte => Self::Byte,
            JvmType::Char => Self::Char,
            JvmType::Short => Self::Short,
            JvmType::Int => Self::Int,
            JvmType::Long => Self::Long,
            JvmType::Float => Self::Float,
            JvmType::Double => Self::Double,
            JvmType::Reference(_) => Self::Ref,
        }
    }

    pub fn byte_size(self) -> u32 {
        match self {
            Self::Boolean | Self::Byte | Self::ByteOrBoolean => 1,
            Self::Char | Self::Short => 2,
            Self::Int | Self::Float => 4,
            Self::Long | Self::Double | Self::Ref => 8,
        }
    }
}

/// Module-level declaration of a class in the `java` dialect (used for IR inspection and CHA).
#[pliron_op(
    name = "java.class_decl",
    format = "$java_class_name `extends` $java_super_name",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (
        java_class_name: StringAttr,
        java_super_name: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JavaClassDeclOp;

impl JavaClassDeclOp {
    pub fn new(ctx: &mut Context, name: impl Into<String>, super_name: Option<&str>) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_java_class_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_super_name(ctx, StringAttr::new(super_name.unwrap_or("").to_owned()));
        op
    }
}

/// Allocates a new zero-initialized instance of a class (`new`).
#[pliron_op(
    name = "java.new",
    format = "$java_new_class `:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_new_class: StringAttr),
    verifier = "succ",
)]
pub struct JavaNewOp;

impl JavaNewOp {
    pub fn new(ctx: &mut Context, class_name: impl Into<String>) -> Self {
        let name = class_name.into();
        let ty = JavaRefType::get(ctx, name.clone()).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_new_class(ctx, StringAttr::new(name));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_java_new_class(ctx)
            .expect("java.new must carry java_new_class")
            .as_str()
            .to_owned()
    }
}

/// The attribute on a `java.new` whose object lives in its function's frame.
const IN_FRAME: &str = "java_new_in_frame";

impl JavaNewOp {
    /// Puts the object in the frame of its function. Nothing may keep it past the function.
    pub fn set_in_frame(&self, ctx: &mut Context) {
        let key: Identifier = IN_FRAME.try_into().expect("an identifier");
        self.op
            .deref_mut(ctx)
            .attributes
            .set(key, BoolAttr::new(true));
    }

    pub fn in_frame(&self, ctx: &Context) -> bool {
        let key: Identifier = IN_FRAME.try_into().expect("an identifier");
        self.op
            .deref(ctx)
            .attributes
            .get::<BoolAttr>(&key)
            .is_some()
    }
}

/// Initializes a class or interface unless its initialization has already started (JLS 12.4.2).
/// It precedes each `new`, static field access and static call whose class needs
/// initialization, and may throw. Initialization in progress on this thread counts as started.
#[pliron_op(
    name = "java.init_class",
    format = "$java_init_class",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (java_init_class: StringAttr),
    verifier = "succ",
)]
pub struct JavaInitClassOp;

impl JavaInitClassOp {
    pub fn new(ctx: &mut Context, class_name: impl Into<String>) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_java_init_class(ctx, StringAttr::new(class_name.into()));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_java_init_class(ctx)
            .expect("java.init_class must carry java_init_class")
            .as_str()
            .to_owned()
    }
}

/// Stands where the class initialization guard of a lazy class was erased because the class is
/// ready on every path to it. When proof checks trap, codegen aborts if the class's record is
/// neither done nor in progress; otherwise it emits nothing.
#[pliron_op(
    name = "java.init_class_check",
    format = "$java_init_class_check",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    attributes = (java_init_class_check: StringAttr),
    verifier = "succ",
)]
pub struct JavaInitClassCheckOp;

impl JavaInitClassCheckOp {
    pub fn new(ctx: &mut Context, class_name: impl Into<String>) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        let op = Self { op };
        op.set_attr_java_init_class_check(ctx, StringAttr::new(class_name.into()));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_java_init_class_check(ctx)
            .expect("java.init_class_check must carry java_init_class_check")
            .as_str()
            .to_owned()
    }
}

/// Reads the constant `java_enum_label_name` of the enum `java_enum_label_class` for a pattern
/// switch label (`typeSwitch` or `enumSwitch`), whose selector is already known to be an instance
/// of the enum.
///
/// The JVM matches such a label through the enum's constant table, the array
/// `Class.getEnumConstants()` returns, rather than through the enum's initialization. So the op
/// yields the constant when the enum is initialized or its table exists, even after its
/// initializer failed, and builds the table as `getEnumConstants()` does when it is missing. It
/// yields null, which no selector equals, while the table cannot be built because the constants
/// are not assigned yet. It throws `NoClassDefFoundError` when the enum's initializer failed
/// before any table was built.
///
/// It reads its field without a separate `java.init_class` guard, and it never reads before the
/// table exists. The lifter admits a label only on an enum with javac's shape
/// (`enum_shape`), whose `<clinit>` stores every constant before the array the table copies.
/// Guard erasure replaces it with a plain `java.get_static` on an enum that is not lazy.
///
/// The verifier checks that the result is a reference to the label's class. That the class is
/// an enum with that constant needs the program's metadata, so the lifter checks it. Guard
/// erasure asserts again that the field is a static field of the class with the class's type.
#[pliron_op(
    name = "java.enum_label",
    format = "$java_enum_label_class `.` $java_enum_label_name `:` type($0)",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_enum_label_class: StringAttr, java_enum_label_name: StringAttr)
)]
pub struct JavaEnumLabelOp;

impl Verify for JavaEnumLabelOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let (Some(class), Some(_)) = (
            self.get_attr_java_enum_label_class(ctx),
            self.get_attr_java_enum_label_name(ctx),
        ) else {
            return verify_err!(self.loc(ctx), "java.enum_label lacks its class or constant");
        };
        let class = class.as_str().to_owned();
        let ty = self.get_result(ctx).get_type(ctx);
        let yields_class = ty
            .deref(ctx)
            .downcast_ref::<JavaRefType>()
            .is_some_and(|r| r.descriptor() == class);
        if !yields_class {
            return verify_err!(
                self.loc(ctx),
                "java.enum_label on {class} yields something other than a {class} reference"
            );
        }
        Ok(())
    }
}

impl JavaEnumLabelOp {
    pub fn new(ctx: &mut Context, class_name: impl Into<String>, name: impl Into<String>) -> Self {
        let class_name = class_name.into();
        let ty = JavaRefType::get(ctx, class_name.clone()).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_enum_label_class(ctx, StringAttr::new(class_name));
        op.set_attr_java_enum_label_name(ctx, StringAttr::new(name.into()));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_java_enum_label_class(ctx)
            .expect("java.enum_label must carry java_enum_label_class")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_enum_label_name(ctx)
            .expect("java.enum_label must carry java_enum_label_name")
            .as_str()
            .to_owned()
    }

    /// The descriptor of the constant's field, which has the enum's own type.
    pub fn descriptor(&self, ctx: &Context) -> String {
        format!("L{};", self.class_name(ctx))
    }
}

/// Materializes the canonical `java/lang/Class` object for a named class (`ldc <Class>`).
#[pliron_op(
    name = "java.const_class",
    format = "$java_const_class_name",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_const_class_name: StringAttr),
    verifier = "succ",
)]
pub struct JavaConstClassOp;

impl JavaConstClassOp {
    pub fn new(ctx: &mut Context, class_name: impl Into<String>) -> Self {
        let ty = JavaRefType::get(ctx, "java/lang/Class".to_owned()).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_const_class_name(ctx, StringAttr::new(class_name.into()));
        op
    }

    pub fn class_name(&self, ctx: &Context) -> String {
        self.get_attr_java_const_class_name(ctx)
            .expect("java.const_class must carry java_const_class_name")
            .as_str()
            .to_owned()
    }
}

/// Materializes the `java/lang/Class` object of a primitive type or `void`, such as `int.class`,
/// which `javac` compiles to `getstatic java/lang/Integer.TYPE`.
#[pliron_op(
    name = "java.const_primitive_class",
    format = "$java_primitive_descriptor",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_primitive_descriptor: StringAttr),
    verifier = "succ",
)]
pub struct JavaConstPrimitiveClassOp;

impl JavaConstPrimitiveClassOp {
    /// `descriptor` is the type's descriptor letter: `I` for `int`, `V` for `void`.
    pub fn new(ctx: &mut Context, descriptor: char) -> Self {
        assert!(
            "ZBCSIJFDV".contains(descriptor),
            "not a primitive descriptor: {descriptor}"
        );
        let ty = JavaRefType::get(ctx, "java/lang/Class".to_owned()).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_primitive_descriptor(ctx, StringAttr::new(descriptor.to_string()));
        op
    }

    pub fn descriptor(&self, ctx: &Context) -> char {
        let attr = self
            .get_attr_java_primitive_descriptor(ctx)
            .expect("java.const_primitive_class must carry java_primitive_descriptor");
        let mut chars = attr.as_str().chars();
        match (chars.next(), chars.next()) {
            (Some(c), None) => c,
            _ => panic!("primitive descriptor must be one letter"),
        }
    }
}

/// Materializes an interned `java/lang/String` constant (`ldc` of a string constant).
#[pliron_op(
    name = "java.const_string",
    format = "$java_string_value",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    attributes = (java_string_value: JavaStringAttr),
    verifier = "succ",
)]
pub struct JavaConstStringOp;

impl JavaConstStringOp {
    /// A literal with exactly the UTF-16 code units `units`.
    pub fn new(ctx: &mut Context, units: Vec<u16>) -> Self {
        let ty = JavaRefType::get(ctx, "java/lang/String".to_owned()).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_string_value(ctx, JavaStringAttr::new(units));
        op
    }

    /// A literal holding the valid Unicode text `text`.
    pub fn from_str(ctx: &mut Context, text: &str) -> Self {
        Self::new(ctx, text.encode_utf16().collect())
    }

    pub fn units(&self, ctx: &Context) -> Vec<u16> {
        self.get_attr_java_string_value(ctx)
            .expect("java.const_string must carry java_string_value")
            .units()
            .to_vec()
    }
}

/// Widens a reference value to a supertype or `java/lang/Object` at SSA merge/call boundaries.
#[pliron_op(
    name = "java.upcast",
    format = "$0 `:` type($0)",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    verifier = "succ",
)]
pub struct JavaUpcastOp;

impl JavaUpcastOp {
    pub fn new(ctx: &mut Context, value: Value, target_ty: TypeHandle) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![target_ty],
            vec![value],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Reads an instance field (`getfield`).
#[pliron_op(
    name = "java.get_field",
    format = "$0 `,` $java_get_field_owner `.` $java_get_field_name `:` $java_get_field_descriptor",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (
        java_get_field_owner: StringAttr,
        java_get_field_name: StringAttr,
        java_get_field_descriptor: StringAttr,
        java_get_field_nonnull: IntegerAttr,
        java_get_field_value_nonnull: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JavaGetFieldOp;

impl JavaGetFieldOp {
    pub fn new(
        ctx: &mut Context,
        object: Value,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
        result_ty: TypeHandle,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![result_ty],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_get_field_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_get_field_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_get_field_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_get_field_owner(ctx)
            .expect("java.get_field must carry java_get_field_owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_get_field_name(ctx)
            .expect("java.get_field must carry java_get_field_name")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_get_field_descriptor(ctx)
            .expect("java.get_field must carry java_get_field_descriptor")
            .as_str()
            .to_owned()
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_get_field_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_get_field_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }
    /// Whether the optimizer proved the value read is never null, from what every write of the
    /// field stores. The receiver's check is `is_nonnull`.
    pub fn is_value_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_get_field_value_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_value_nonnull(&self, ctx: &mut Context) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_get_field_value_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(1, bw(32))),
        );
    }
}

/// Writes an instance field (`putfield`).
#[pliron_op(
    name = "java.put_field",
    format = "$0 `,` $java_put_field_owner `.` $java_put_field_name `:` $java_put_field_descriptor `,` $1",
    interfaces = [NOpdsInterface<2>, NResultsInterface<0>],
    attributes = (
        java_put_field_owner: StringAttr,
        java_put_field_name: StringAttr,
        java_put_field_descriptor: StringAttr,
        java_put_field_nonnull: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JavaPutFieldOp;

impl JavaPutFieldOp {
    pub fn new(
        ctx: &mut Context,
        object: Value,
        value: Value,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object, value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_put_field_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_put_field_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_put_field_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_put_field_owner(ctx)
            .expect("java.put_field must carry java_put_field_owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_put_field_name(ctx)
            .expect("java.put_field must carry java_put_field_name")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_put_field_descriptor(ctx)
            .expect("java.put_field must carry java_put_field_descriptor")
            .as_str()
            .to_owned()
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_put_field_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_put_field_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }
}

/// Calls a JVM constructor, private method, or superclass method directly (`invokespecial`).
///
/// The receiver is in one of three states. A call on `this` or on an object under construction
/// needs no check. Any other call checks its receiver, because a class file below version 55
/// calls a private method of another instance this way. A fact the null pass proved removes the
/// check and leaves the call in the third state.
#[pliron_op(
    name = "java.invoke_special",
    format = "$java_invoke_special_owner `.` $java_invoke_special_name $java_invoke_special_descriptor `(` operands(CharSpace(`,`)) `)`",
    attributes = (
        java_invoke_special_owner: StringAttr,
        java_invoke_special_name: StringAttr,
        java_invoke_special_descriptor: StringAttr,
        java_invoke_special_check_null: IntegerAttr,
        java_invoke_special_interface: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JavaInvokeSpecialOp;

impl JavaInvokeSpecialOp {
    pub fn new(
        ctx: &mut Context,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let results = result_ty.into_iter().collect();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), results, args, vec![], 0);
        let op = Self { op };
        op.set_attr_java_invoke_special_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_invoke_special_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_invoke_special_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_special_owner(ctx)
            .expect("java.invoke_special must carry java_invoke_special_owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_special_name(ctx)
            .expect("java.invoke_special must carry java_invoke_special_name")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_special_descriptor(ctx)
            .expect("java.invoke_special must carry java_invoke_special_descriptor")
            .as_str()
            .to_owned()
    }

    /// The interface the receiver must implement, for a call that had to check it: one that was
    /// an `invokeinterface`, or an `invokespecial` in an interface. A
    /// [`JavaCheckReceiverOp`] or a proof of the receiver dominates such a call.
    pub fn receiver_interface(&self, ctx: &Context) -> Option<String> {
        self.get_attr_java_invoke_special_interface(ctx)
            .map(|a| a.as_str().to_owned())
    }

    pub fn set_receiver_interface(&self, ctx: &mut Context, interface: impl Into<String>) {
        self.set_attr_java_invoke_special_interface(ctx, StringAttr::new(interface.into()));
    }

    fn receiver_state(&self, ctx: &Context) -> u32 {
        self.get_attr_java_invoke_special_check_null(ctx)
            .map_or(RECEIVER_NOT_NEEDED, |a| {
                Into::<APInt>::into(a.clone()).to_u32()
            })
    }

    fn set_receiver_state(&self, ctx: &mut Context, state: u32) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_invoke_special_check_null(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(state, bw(32))),
        );
    }

    /// Whether the call must throw `NullPointerException` for a null receiver.
    pub fn checks_receiver_null(&self, ctx: &Context) -> bool {
        self.receiver_state(ctx) == RECEIVER_CHECKED
    }

    /// Marks the receiver as one the call must check (`true`) or as one that needs no check,
    /// because it is `this` or an object under construction.
    pub fn set_check_receiver_null(&self, ctx: &mut Context, check: bool) {
        self.set_receiver_state(
            ctx,
            if check {
                RECEIVER_CHECKED
            } else {
                RECEIVER_NOT_NEEDED
            },
        );
    }

    /// Whether an optimizer fact removed the receiver check. Codegen emits nothing for it, or,
    /// when proof checks trap, a check that aborts on a null receiver.
    pub fn receiver_proven_nonnull(&self, ctx: &Context) -> bool {
        self.receiver_state(ctx) == RECEIVER_PROVEN
    }

    pub fn set_receiver_proven_nonnull(&self, ctx: &mut Context) {
        self.set_receiver_state(ctx, RECEIVER_PROVEN);
    }
}

/// Receiver states of a [`JavaInvokeSpecialOp`], as stored in its `java_invoke_special_check_null`.
const RECEIVER_NOT_NEEDED: u32 = 0;
const RECEIVER_CHECKED: u32 = 1;
const RECEIVER_PROVEN: u32 = 2;

/// How the call a [`JavaDispatchCheckOp`] covers was dispatched before devirtualization.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum DispatchKind {
    /// `invokevirtual`, through the receiver's vtable.
    Virtual,
    /// `invokeinterface`, through the receiver's itable.
    Interface,
}

impl DispatchKind {
    fn as_str(self) -> &'static str {
        match self {
            Self::Virtual => "virtual",
            Self::Interface => "interface",
        }
    }

    fn parse(text: &str) -> Option<Self> {
        match text {
            "virtual" => Some(Self::Virtual),
            "interface" => Some(Self::Interface),
            _ => None,
        }
    }
}

/// A call the optimizer devirtualized: dispatching `owner.name descriptor` of kind `kind`
/// selects the method `target` declares.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct DispatchCall {
    pub kind: DispatchKind,
    pub owner: String,
    pub name: String,
    pub descriptor: String,
    pub target: String,
}

/// The [`DispatchCall`] a dispatch check covers. Copies of one check share it, so cloning the
/// op copies no strings.
#[pliron_attr(name = "java.dispatch_call", verifier = "succ")]
#[derive(PartialEq, Eq, Clone, Debug, Hash)]
pub struct DispatchCallAttr(Arc<DispatchCall>);

impl DispatchCallAttr {
    pub fn new(call: Arc<DispatchCall>) -> Self {
        Self(call)
    }

    pub fn call(&self) -> &Arc<DispatchCall> {
        &self.0
    }
}

impl Printable for DispatchCallAttr {
    fn fmt(
        &self,
        ctx: &Context,
        state: &printable::State,
        f: &mut core::fmt::Formatter<'_>,
    ) -> core::fmt::Result {
        let call = &*self.0;
        let parts = [
            call.kind.as_str(),
            &call.owner,
            &call.name,
            &call.descriptor,
            &call.target,
        ];
        for (i, part) in parts.into_iter().enumerate() {
            if i > 0 {
                write!(f, " ")?;
            }
            quoted(part).fmt(ctx, state, f)?;
        }
        Ok(())
    }
}

impl Parsable for DispatchCallAttr {
    type Arg = ();
    type Parsed = Self;

    fn parse<'a>(
        state_stream: &mut StateStream<'a>,
        _arg: Self::Arg,
    ) -> ParseResult<'a, Self::Parsed> {
        use pliron::combine::{Parser, parser::char::spaces};
        let part = || quoted_string_parser().skip(spaces());
        (
            part().and_then(|kind: String| {
                DispatchKind::parse(&kind)
                    .ok_or(pliron::combine::error::UnexpectedParse::Unexpected)
            }),
            part(),
            part(),
            part(),
            part(),
        )
            .map(|(kind, owner, name, descriptor, target)| {
                Self(Arc::new(DispatchCall {
                    kind,
                    owner,
                    name,
                    descriptor,
                    target,
                }))
            })
            .parse_stream(state_stream)
            .into()
    }
}

/// Marks a call the optimizer devirtualized: dispatching the [`DispatchCall`] on the operand
/// selects the method its target declares. Devirtualization writes one right before each direct
/// call it creates, so it stands where the callee's body begins once the call is inlined.
///
/// It has no effect on the optimizer. Codegen emits nothing for it, or, when proof checks trap,
/// a check that aborts if dispatch would select another method. Later passes may:
/// - copy it, with the body of a callee that holds it;
/// - erase it with its receiver, when scalar replacement removes the allocation it names;
/// - erase it with the unreachable block that holds it.
///
/// No other pass moves or erases it.
#[pliron_op(
    name = "java.dispatch_check",
    format = "$java_dispatch_call `(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_dispatch_call: DispatchCallAttr),
)]
pub struct JavaDispatchCheckOp;

impl JavaDispatchCheckOp {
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
        op.set_attr_java_dispatch_call(ctx, DispatchCallAttr::new(call));
        op
    }

    pub fn call(&self, ctx: &Context) -> Arc<DispatchCall> {
        self.get_attr_java_dispatch_call(ctx)
            .expect("java.dispatch_check must carry java_dispatch_call")
            .call()
            .clone()
    }

    pub fn receiver(&self, ctx: &Context) -> Value {
        self.get_operation().deref(ctx).get_operand(0)
    }
}

/// Stands where an inlined callee returned, when the null-check pass had proven that callee
/// never returns null, and names the callee's mangled symbol. A caller may have folded a null
/// test of the call's result on that proof, and the callee's own return check is gone with the
/// call.
///
/// It has no effect on the optimizer. Codegen emits nothing for it, or, when proof checks trap,
/// a check that aborts if the operand is null. Later passes may:
/// - copy it, with the body of a callee that holds it;
/// - erase it with its operand, when scalar replacement removes that allocation;
/// - erase it with the unreachable block that holds it.
///
/// No other pass moves or erases it.
#[pliron_op(
    name = "java.nonnull_return_check",
    format = "$java_method `(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_method: StringAttr),
    verifier = "succ",
)]
pub struct JavaNonnullReturnCheckOp;

impl JavaNonnullReturnCheckOp {
    pub fn new(ctx: &mut Context, value: Value, method: String) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![value],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_method(ctx, StringAttr::new(method));
        op
    }

    /// The mangled symbol of the callee proven never to return null.
    pub fn method(&self, ctx: &Context) -> String {
        self.get_attr_java_method(ctx)
            .expect("java.nonnull_return_check names its method")
            .as_str()
            .to_owned()
    }
}

/// Marks a comparison with null that the null-check pass folded because it knew the operand is
/// non-null. The operand is the value it knew.
///
/// It has no effect on the optimizer. Codegen emits nothing for it, or, when proof checks trap,
/// a check that aborts if the operand is null. Later passes may:
/// - copy it, with the body of a callee that holds it;
/// - erase it with its operand, when scalar replacement removes that allocation;
/// - erase it with the unreachable block that holds it.
///
/// No other pass moves or erases it.
#[pliron_op(
    name = "java.nonnull_fold_check",
    format = "`(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_nonnull_fold_receiver: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaNonnullFoldCheckOp;

impl JavaNonnullFoldCheckOp {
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

    /// A check of the receiver of a call whose own null check a fact removed, which aborts with
    /// the message of a removed null check.
    pub fn for_receiver(ctx: &mut Context, value: Value) -> Self {
        let op = Self::new(ctx, value);
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        op.set_attr_java_nonnull_fold_receiver(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(1, bw(32))),
        );
        op
    }

    pub fn checks_receiver(&self, ctx: &Context) -> bool {
        self.get_attr_java_nonnull_fold_receiver(ctx).is_some()
    }

    /// A copy of this check on `value`.
    pub fn copy_on(&self, ctx: &mut Context, value: Value) -> Self {
        if self.checks_receiver(ctx) {
            Self::for_receiver(ctx, value)
        } else {
            Self::new(ctx, value)
        }
    }
}

/// Stands where a callee with a parameter fact was inlined, on the argument it passed in that
/// position, and names the parameter as `parameter <index> of <callee symbol>`. The callee's own
/// entry check is gone with the call, so this checks the fact where the call was.
///
/// Created only when proof checks trap. It has no effect on the optimizer. Codegen emits a check
/// that aborts if the operand is null. Later passes may:
/// - copy it, with the body of a callee that holds it;
/// - erase it with the unreachable block that holds it.
///
/// No other pass moves or erases it.
#[pliron_op(
    name = "java.param_fact_check",
    format = "$java_param `(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_param: StringAttr),
    verifier = "succ",
)]
pub struct JavaParamFactCheckOp;

impl JavaParamFactCheckOp {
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
        op.set_attr_java_param(ctx, StringAttr::new(param));
        op
    }

    /// The parameter, as `parameter <index> of <callee symbol>`.
    pub fn param(&self, ctx: &Context) -> String {
        self.get_attr_java_param(ctx)
            .expect("java.param_fact_check names its parameter")
            .as_str()
            .to_owned()
    }
}

/// Stands before each normal return of a constructor whose class declares a field with a fact,
/// and reads that field of the operand, the object under construction. A field the analysis
/// wrongly proved assigned is caught here, whether or not anything reads it later.
///
/// Created only when proof checks trap. It has no effect on the optimizer: it writes nothing and
/// load elimination does not treat it as a read. Codegen emits the field's load and a check that
/// aborts if the value is null. Later passes may:
/// - copy it, with the body of a callee that holds it;
/// - replace it with a `java.field_value_fact_check` of the field's value, when scalar
///   replacement removes the object;
/// - erase it with the unreachable block that holds it.
///
/// No other pass moves or erases it.
#[pliron_op(
    name = "java.field_fact_check",
    format = "$0 `,` $java_field_owner `.` $java_field_name `:` $java_field_descriptor",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (
        java_field_owner: StringAttr,
        java_field_name: StringAttr,
        java_field_descriptor: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JavaFieldFactCheckOp;

impl JavaFieldFactCheckOp {
    pub fn new(
        ctx: &mut Context,
        object: Value,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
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
        op.set_attr_java_field_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_field_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_field_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_field_owner(ctx)
            .expect("java.field_fact_check names its field's owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_field_name(ctx)
            .expect("java.field_fact_check names its field")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_field_descriptor(ctx)
            .expect("java.field_fact_check names its field's descriptor")
            .as_str()
            .to_owned()
    }
}

/// A `java.field_fact_check` whose object scalar replacement removed: the operand is the value
/// the field held there, and the attribute names the field as the field-read trap does.
///
/// It has no effect on the optimizer. Codegen emits a check that aborts if the operand is null.
/// Later passes may erase it with the unreachable block that holds it. No other pass moves or
/// erases it.
#[pliron_op(
    name = "java.field_value_fact_check",
    format = "$java_field `(` $0 `)`",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_field: StringAttr),
    verifier = "succ",
)]
pub struct JavaFieldValueFactCheckOp;

impl JavaFieldValueFactCheckOp {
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
        op.set_attr_java_field(ctx, StringAttr::new(field));
        op
    }

    /// The field, as the field-read trap names it.
    pub fn field(&self, ctx: &Context) -> String {
        self.get_attr_java_field(ctx)
            .expect("java.field_value_fact_check names its field")
            .as_str()
            .to_owned()
    }
}

/// What a `java.load_check` reads again.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CheckedLocation {
    /// An instance field, of the object that is operand 1.
    Field {
        owner: String,
        name: String,
        descriptor: String,
    },
    /// A static field.
    Static {
        owner: String,
        name: String,
        descriptor: String,
    },
    /// An element of the array that is operand 1, at the index that is operand 2.
    Element(ElemKind),
}

/// Reads a location again where load elimination removed a load of it, or moved one from.
/// Operand 0 is the value used in the load's place; the rest are the load's own operands. When
/// proof checks trap, codegen aborts if the two values differ in any bit. The op exists only
/// then. Later passes may erase it with the unreachable block that holds it.
#[pliron_op(
    name = "java.load_check",
    format = "$java_load_check_kind `(` operands(CharSpace(`,`)) `)`",
    interfaces = [NResultsInterface<0>],
    attributes = (
        java_load_check_kind: StringAttr,
        java_load_check_owner: StringAttr,
        java_load_check_name: StringAttr,
        java_load_check_descriptor: StringAttr,
    ),
    verifier = "succ",
)]
pub struct JavaLoadCheckOp;

impl JavaLoadCheckOp {
    /// `operands` are the value used and then the load's own operands.
    pub fn new(ctx: &mut Context, location: CheckedLocation, operands: Vec<Value>) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            operands,
            vec![],
            0,
        );
        let op = Self { op };
        let (kind, owner, name, descriptor) = match location {
            CheckedLocation::Field {
                owner,
                name,
                descriptor,
            } => ("field", owner, name, descriptor),
            CheckedLocation::Static {
                owner,
                name,
                descriptor,
            } => ("static", owner, name, descriptor),
            CheckedLocation::Element(kind) => (
                "element",
                String::new(),
                kind.as_str().to_owned(),
                String::new(),
            ),
        };
        op.set_attr_java_load_check_kind(ctx, StringAttr::new(kind.to_owned()));
        op.set_attr_java_load_check_owner(ctx, StringAttr::new(owner));
        op.set_attr_java_load_check_name(ctx, StringAttr::new(name));
        op.set_attr_java_load_check_descriptor(ctx, StringAttr::new(descriptor));
        op
    }

    pub fn location(&self, ctx: &Context) -> CheckedLocation {
        const CARRIES: &str = "java.load_check carries its location";
        let kind = self.get_attr_java_load_check_kind(ctx).expect(CARRIES);
        let owner = self.get_attr_java_load_check_owner(ctx).expect(CARRIES);
        let name = self.get_attr_java_load_check_name(ctx).expect(CARRIES);
        let descriptor = self
            .get_attr_java_load_check_descriptor(ctx)
            .expect(CARRIES);
        let (owner, name, descriptor) = (
            owner.as_str().to_owned(),
            name.as_str().to_owned(),
            descriptor.as_str().to_owned(),
        );
        match kind.as_str() {
            "field" => CheckedLocation::Field {
                owner,
                name,
                descriptor,
            },
            "static" => CheckedLocation::Static {
                owner,
                name,
                descriptor,
            },
            "element" => CheckedLocation::Element(ElemKind::parse(&name)),
            other => panic!("invalid java.load_check kind: {other}"),
        }
    }
}

/// Checks an operand of a `java.checkcast` the type-check pass proved redundant. When proof
/// checks trap, codegen aborts if the non-null value is not an instance of `target`; otherwise
/// it emits nothing.
#[pliron_op(
    name = "java.cast_proof_check",
    format = "$0 `as` $java_cast_proof_target",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_cast_proof_target: StringAttr),
    verifier = "succ",
)]
pub struct JavaCastProofCheckOp;

impl JavaCastProofCheckOp {
    pub fn new(ctx: &mut Context, object: Value, target: impl Into<String>) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_cast_proof_target(ctx, StringAttr::new(target.into()));
        op
    }

    pub fn target(&self, ctx: &Context) -> String {
        self.get_attr_java_cast_proof_target(ctx)
            .expect("java.cast_proof_check must carry java_cast_proof_target")
            .as_str()
            .to_owned()
    }
}

/// Checks an operand of a `java.instanceof` the type-check pass folded to `expected` (0 or 1).
/// When proof checks trap, codegen aborts if the runtime test disagrees with `expected`;
/// otherwise it emits nothing.
#[pliron_op(
    name = "java.instanceof_fold_check",
    format = "$0 `is` $java_io_fold_target `==` $java_io_fold_expected",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (
        java_io_fold_target: StringAttr,
        java_io_fold_expected: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JavaInstanceOfFoldCheckOp;

impl JavaInstanceOfFoldCheckOp {
    pub fn new(ctx: &mut Context, object: Value, target: impl Into<String>, expected: i32) -> Self {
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
        op.set_attr_java_io_fold_target(ctx, StringAttr::new(target.into()));
        op.set_attr_java_io_fold_expected(
            ctx,
            IntegerAttr::new(i32_ty, APInt::from_i32(expected, bw(32))),
        );
        op
    }

    pub fn target(&self, ctx: &Context) -> String {
        self.get_attr_java_io_fold_target(ctx)
            .expect("java.instanceof_fold_check must carry java_io_fold_target")
            .as_str()
            .to_owned()
    }

    pub fn expected(&self, ctx: &Context) -> i32 {
        let attr = self
            .get_attr_java_io_fold_expected(ctx)
            .expect("java.instanceof_fold_check must carry java_io_fold_expected");
        Into::<APInt>::into(attr.clone()).to_i32()
    }
}

impl Verify for JavaDispatchCheckOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let Some(attr) = self.get_attr_java_dispatch_call(ctx) else {
            return verify_err!(self.loc(ctx), "java.dispatch_check has no call");
        };
        let call = attr.call();
        let names = [&call.owner, &call.name, &call.descriptor, &call.target];
        if names.into_iter().any(|n| n.is_empty()) {
            return verify_err!(
                self.loc(ctx),
                "java.dispatch_check must name its call and target"
            );
        }
        let receiver_ty = self.receiver(ctx).get_type(ctx);
        if !receiver_ty.deref(ctx).is::<JavaRefType>() {
            return verify_err!(
                self.loc(ctx),
                "java.dispatch_check's receiver is not a reference"
            );
        }
        Ok(())
    }
}

/// Allocates a primitive or reference array (`newarray` / `anewarray`).
#[pliron_op(
    name = "java.new_array",
    format = "$java_array_elem_kind `[` $0 `]` `:` type($0)",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (java_array_elem_kind: StringAttr),
    verifier = "succ",
)]
pub struct JavaNewArrayOp;

impl JavaNewArrayOp {
    pub fn new(ctx: &mut Context, elem_kind: ElemKind, length: Value, array_desc: String) -> Self {
        let ty = JavaRefType::get(ctx, array_desc).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![length],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_array_elem_kind(ctx, StringAttr::new(elem_kind.as_str().to_owned()));
        op
    }

    pub fn elem_kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_java_array_elem_kind(ctx)
            .expect("java.new_array must carry java_array_elem_kind");
        ElemKind::parse(s.as_str())
    }
}

/// Allocates a multidimensional array (`multianewarray`) with one count operand per allocated
/// dimension, outermost first. The result type carries the full array descriptor, which may
/// have more dimensions than there are counts.
#[pliron_op(
    name = "java.multi_new_array",
    format = "`[` operands(CharSpace(`,`)) `]`",
    interfaces = [OneResultInterface],
    verifier = "succ",
)]
pub struct JavaMultiNewArrayOp;

impl JavaMultiNewArrayOp {
    pub fn new(ctx: &mut Context, counts: Vec<Value>, array_desc: String) -> Self {
        assert!(
            !counts.is_empty(),
            "multianewarray needs at least one dimension"
        );
        let ty = JavaRefType::get(ctx, array_desc).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            counts,
            vec![],
            0,
        );
        Self { op }
    }

    /// Full array descriptor of the result, such as `[[I`.
    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_result(ctx)
            .get_type(ctx)
            .deref(ctx)
            .downcast_ref::<JavaRefType>()
            .expect("java.multi_new_array result must be JavaRefType")
            .descriptor()
            .to_owned()
    }
}

/// Throws at the original call site when an inlined method's receiver is null.
#[pliron_op(
    name = "java.null_check",
    format = "$0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_null_check_nonnull: IntegerAttr),
)]
pub struct JavaNullCheckOp;

impl Verify for JavaNullCheckOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let receiver = self.get_operation().deref(ctx).get_operand(0);
        if !receiver.get_type(ctx).deref(ctx).is::<JavaRefType>() {
            return verify_err!(self.loc(ctx), "java.null_check needs a reference");
        }
        Ok(())
    }
}

impl JavaNullCheckOp {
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

    /// Whether the null-check pass proved the operand non-null. A binary built with proof
    /// checks still checks it.
    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_null_check_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_null_check_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }
}

/// Enters an object's monitor (`monitorenter`).
#[pliron_op(
    name = "java.monitor_enter",
    format = "$0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JavaMonitorEnterOp;

impl JavaMonitorEnterOp {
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

/// Exits an object's monitor (`monitorexit`).
#[pliron_op(
    name = "java.monitor_exit",
    format = "$0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JavaMonitorExitOp;

impl JavaMonitorExitOp {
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

/// Returns the length of a JVM array (`arraylength`).
#[pliron_op(
    name = "java.array_length",
    format = "$0",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (java_array_length_nonnull: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaArrayLengthOp;

impl JavaArrayLengthOp {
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
        Self { op }
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_array_length_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_array_length_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }
}

/// Loads an element from a JVM array (`*aload`).
#[pliron_op(
    name = "java.array_get",
    format = "$java_array_get_kind $0 `[` $1 `]` `:` type($0)",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (
        java_array_get_kind: StringAttr,
        java_array_get_nonnull: IntegerAttr,
        java_array_get_inbounds: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JavaArrayGetOp;

impl JavaArrayGetOp {
    pub fn new(
        ctx: &mut Context,
        elem_kind: ElemKind,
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
        op.set_attr_java_array_get_kind(ctx, StringAttr::new(elem_kind.as_str().to_owned()));
        op
    }

    pub fn elem_kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_java_array_get_kind(ctx)
            .expect("java.array_get must carry java_array_get_kind");
        ElemKind::parse(s.as_str())
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_array_get_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_array_get_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }

    pub fn is_inbounds(&self, ctx: &Context) -> bool {
        self.get_attr_java_array_get_inbounds(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_inbounds(&self, ctx: &mut Context, inbounds: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_array_get_inbounds(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(inbounds), bw(32))),
        );
    }
}

/// Stores an element into a JVM array (`*astore`).
#[pliron_op(
    name = "java.array_set",
    format = "$java_array_set_kind $0 `[` $1 `]` `,` $2",
    interfaces = [NOpdsInterface<3>, NResultsInterface<0>],
    attributes = (
        java_array_set_kind: StringAttr,
        java_array_set_nonnull: IntegerAttr,
        java_array_set_inbounds: IntegerAttr,
        java_array_set_store_safe: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JavaArraySetOp;

impl JavaArraySetOp {
    pub fn new(
        ctx: &mut Context,
        elem_kind: ElemKind,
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
        op.set_attr_java_array_set_kind(ctx, StringAttr::new(elem_kind.as_str().to_owned()));
        op
    }

    pub fn elem_kind(&self, ctx: &Context) -> ElemKind {
        let s = self
            .get_attr_java_array_set_kind(ctx)
            .expect("java.array_set must carry java_array_set_kind");
        ElemKind::parse(s.as_str())
    }

    /// Names the element kind the optimizer proved for a store that did not know its array's
    /// kind (`ByteOrBoolean`).
    pub fn set_elem_kind(&self, ctx: &mut Context, elem_kind: ElemKind) {
        self.set_attr_java_array_set_kind(ctx, StringAttr::new(elem_kind.as_str().to_owned()));
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_array_set_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_array_set_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }

    pub fn is_inbounds(&self, ctx: &Context) -> bool {
        self.get_attr_java_array_set_inbounds(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_inbounds(&self, ctx: &mut Context, inbounds: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_array_set_inbounds(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(inbounds), bw(32))),
        );
    }

    /// Whether the array's element type is proven to admit the stored reference, so the store
    /// needs no `ArrayStoreException` check.
    pub fn is_store_safe(&self, ctx: &Context) -> bool {
        self.get_attr_java_array_set_store_safe(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_store_safe(&self, ctx: &mut Context, safe: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_array_set_store_safe(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(safe), bw(32))),
        );
    }
}

/// Reference equality/inequality comparison (`if_acmpeq`, `if_acmpne`, `ifnull`, `ifnonnull`).
#[pliron_op(
    name = "java.ref_cmp",
    format = "$java_ref_cmp_pred $0 `,` $1",
    interfaces = [NOpdsInterface<2>, OneResultInterface],
    attributes = (java_ref_cmp_pred: StringAttr),
    verifier = "succ",
)]
pub struct JavaRefCmpOp;

impl JavaRefCmpOp {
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
        op.set_attr_java_ref_cmp_pred(ctx, StringAttr::new(pred.as_str().to_owned()));
        op
    }

    pub fn pred(&self, ctx: &Context) -> JavaCmpPred {
        let s = self
            .get_attr_java_ref_cmp_pred(ctx)
            .expect("java.ref_cmp must carry java_ref_cmp_pred");
        JavaCmpPred::parse(s.as_str())
    }
}

/// Calls a JVM interface method (`invokeinterface`); operand 0 is the receiver.
#[pliron_op(
    name = "java.invoke_interface",
    format = "$java_invoke_interface_owner `.` $java_invoke_interface_name $java_invoke_interface_descriptor `(` operands(CharSpace(`,`)) `)`",
    attributes = (
        java_invoke_interface_owner: StringAttr,
        java_invoke_interface_name: StringAttr,
        java_invoke_interface_descriptor: StringAttr,
        java_invoke_interface_nonnull: IntegerAttr,
    ),
    verifier = "succ",
)]
pub struct JavaInvokeInterfaceOp;

impl JavaInvokeInterfaceOp {
    pub fn new(
        ctx: &mut Context,
        owner: impl Into<String>,
        name: impl Into<String>,
        descriptor: impl Into<String>,
        args: Vec<Value>,
        result_ty: Option<TypeHandle>,
    ) -> Self {
        let results = result_ty.into_iter().collect();
        let op = Operation::new(ctx, Self::get_concrete_op_info(), results, args, vec![], 0);
        let op = Self { op };
        op.set_attr_java_invoke_interface_owner(ctx, StringAttr::new(owner.into()));
        op.set_attr_java_invoke_interface_name(ctx, StringAttr::new(name.into()));
        op.set_attr_java_invoke_interface_descriptor(ctx, StringAttr::new(descriptor.into()));
        op
    }

    pub fn owner(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_interface_owner(ctx)
            .expect("java.invoke_interface must carry java_invoke_interface_owner")
            .as_str()
            .to_owned()
    }

    pub fn name(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_interface_name(ctx)
            .expect("java.invoke_interface must carry java_invoke_interface_name")
            .as_str()
            .to_owned()
    }

    pub fn descriptor(&self, ctx: &Context) -> String {
        self.get_attr_java_invoke_interface_descriptor(ctx)
            .expect("java.invoke_interface must carry java_invoke_interface_descriptor")
            .as_str()
            .to_owned()
    }

    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_invoke_interface_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context, nonnull: bool) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_invoke_interface_nonnull(
            ctx,
            IntegerAttr::new(u32_ty, APInt::from_u32(u32::from(nonnull), bw(32))),
        );
    }
}

/// Tests whether an object reference is an instance of a class, interface, or array type (`instanceof`).
#[pliron_op(
    name = "java.instanceof",
    format = "$0 `is` $java_instanceof_target",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (java_instanceof_target: StringAttr),
    verifier = "succ",
)]
pub struct JavaInstanceOfOp;

impl JavaInstanceOfOp {
    pub fn new(ctx: &mut Context, object: Value, target: impl Into<String>) -> Self {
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
        op.set_attr_java_instanceof_target(ctx, StringAttr::new(target.into()));
        op
    }

    pub fn target(&self, ctx: &Context) -> String {
        self.get_attr_java_instanceof_target(ctx)
            .expect("java.instanceof must carry java_instanceof_target")
            .as_str()
            .to_owned()
    }
}

/// Checks that an object reference is null or an instance of `target`, throwing `ClassCastException`
/// otherwise (`checkcast`).
#[pliron_op(
    name = "java.checkcast",
    format = "$0 `as` $java_checkcast_target",
    interfaces = [NOpdsInterface<1>, OneResultInterface],
    attributes = (java_checkcast_target: StringAttr),
    verifier = "succ",
)]
pub struct JavaCheckCastOp;

impl JavaCheckCastOp {
    pub fn new(ctx: &mut Context, object: Value, target: impl Into<String>) -> Self {
        let target_str = target.into();
        let res_ty = JavaRefType::get(ctx, target_str.clone()).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![res_ty],
            vec![object],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_checkcast_target(ctx, StringAttr::new(target_str));
        op
    }

    pub fn target(&self, ctx: &Context) -> String {
        self.get_attr_java_checkcast_target(ctx)
            .expect("java.checkcast must carry java_checkcast_target")
            .as_str()
            .to_owned()
    }
}

/// The rule a [`JavaCheckReceiverOp`] enforces, which decides the error it throws.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReceiverRule {
    /// The receiver of an `invokeinterface` implements the interface, or the call throws
    /// `IncompatibleClassChangeError`.
    InterfaceCall,
    /// The receiver of an `invokespecial` in an interface is a subtype of that interface, or the
    /// call throws `IllegalAccessError`.
    InterfaceSpecial,
}

/// Throws unless an object reference is null or its class implements `interface`. It precedes
/// every call that needs a receiver of that interface, because the verifier treats an interface
/// type as `Object` (JVMS 4.10.1.2) and so no declared type proves it. A null receiver passes,
/// and the call throws `NullPointerException`. Where a fact proves the receiver, the type-check
/// pass replaces the op with a [`JavaCastProofCheckOp`].
#[pliron_op(
    name = "java.check_receiver",
    format = "$0 `implements` $java_check_receiver_interface",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (
        java_check_receiver_interface: StringAttr,
        java_check_receiver_special: BoolAttr,
    ),
    verifier = "succ",
)]
pub struct JavaCheckReceiverOp;

impl JavaCheckReceiverOp {
    pub fn new(
        ctx: &mut Context,
        receiver: Value,
        interface: impl Into<String>,
        rule: ReceiverRule,
    ) -> Self {
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![],
            vec![receiver],
            vec![],
            0,
        );
        let op = Self { op };
        op.set_attr_java_check_receiver_interface(ctx, StringAttr::new(interface.into()));
        op.set_attr_java_check_receiver_special(
            ctx,
            BoolAttr::new(rule == ReceiverRule::InterfaceSpecial),
        );
        op
    }

    pub fn interface(&self, ctx: &Context) -> String {
        self.get_attr_java_check_receiver_interface(ctx)
            .expect("java.check_receiver must carry java_check_receiver_interface")
            .as_str()
            .to_owned()
    }

    pub fn rule(&self, ctx: &Context) -> ReceiverRule {
        let special = self
            .get_attr_java_check_receiver_special(ctx)
            .expect("java.check_receiver must carry java_check_receiver_special");
        if bool::from(special.clone()) {
            ReceiverRule::InterfaceSpecial
        } else {
            ReceiverRule::InterfaceCall
        }
    }
}

/// Throws a `Throwable` object (`athrow`), setting the pending exception.
#[pliron_op(
    name = "java.throw",
    format = "$0",
    interfaces = [NOpdsInterface<1>, NResultsInterface<0>],
    attributes = (java_throw_nonnull: IntegerAttr),
    verifier = "succ",
)]
pub struct JavaThrowOp;

impl JavaThrowOp {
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

    /// Whether the optimizer proved the thrown reference non-null.
    pub fn is_nonnull(&self, ctx: &Context) -> bool {
        self.get_attr_java_throw_nonnull(ctx)
            .is_some_and(|a| Into::<APInt>::into(a.clone()).to_u32() != 0)
    }

    pub fn set_nonnull(&self, ctx: &mut Context) {
        let u32_ty = IntegerType::get(ctx, 32, Signedness::Unsigned);
        self.set_attr_java_throw_nonnull(ctx, IntegerAttr::new(u32_ty, APInt::from_u32(1, bw(32))));
    }
}

/// Reads the currently pending exception object without clearing it.
#[pliron_op(
    name = "java.catch_exception",
    format = "",
    interfaces = [NOpdsInterface<0>, OneResultInterface],
    verifier = "succ",
)]
pub struct JavaCatchExceptionOp;

impl JavaCatchExceptionOp {
    pub fn new(ctx: &mut Context) -> Self {
        let ty = JavaRefType::get(ctx, "java/lang/Throwable".to_owned()).into();
        let op = Operation::new(
            ctx,
            Self::get_concrete_op_info(),
            vec![ty],
            vec![],
            vec![],
            0,
        );
        Self { op }
    }
}

/// Calls the runtime when a signal has arrived in a program that can register a shutdown hook.
/// The running task may switch there, so another task may have written any field or array
/// element by the time it returns. It stands only in program code, where the placement of polls
/// (`brolgac`'s `shutdown::place_polls`) puts it.
#[pliron_op(
    name = "java.poll_signal",
    format = "",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JavaPollSignalOp;

impl JavaPollSignalOp {
    pub fn new(ctx: &mut Context) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        Self { op }
    }
}

/// Marks where inlined program code is entered from library code, or from a function with no
/// frame of its own, such as a lambda's. It does nothing. The inliner puts one before the jump
/// into the callee, so it survives whatever is left of the callee, and every later inlining copies
/// it. In a program that can register a shutdown hook, the placement of polls puts a
/// `java.poll_signal` right before each one, and lowering checks that it is there.
#[pliron_op(
    name = "java.program_entry",
    format = "",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JavaProgramEntryOp;

impl JavaProgramEntryOp {
    pub fn new(ctx: &mut Context) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        Self { op }
    }
}

/// Clears the currently pending exception after a catch handler accepts it.
#[pliron_op(
    name = "java.clear_exception",
    format = "",
    interfaces = [NOpdsInterface<0>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JavaClearExceptionOp;

impl JavaClearExceptionOp {
    pub fn new(ctx: &mut Context) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        Self { op }
    }
}

/// Branches to `succ($0)` if no exception is pending, or to `succ($1)` (catch dispatch) if an
/// exception is pending. Both successors take zero block arguments.
///
/// Where it may stand:
///
/// - It ends its block, and the op right before it is the one it covers, which may throw
///   ([`may_throw`]). IR verification checks this.
/// - A pass that erases or replaces the covered op with ops that cannot throw replaces the check
///   with a `java.br` to its normal successor, and erases the blocks no longer reachable. The
///   optimizer's `drop_covering_check` and `erase_unreachable_blocks` do both.
/// - Inside a `try`, the op a check covers is the last op the lifter emitted for its
///   instruction, so a call inside a `try` is followed by its check.
#[pliron_op(
    name = "java.check_exception",
    format = "`normal` succ($0) `unwind` succ($1)",
    interfaces = [IsTerminatorInterface, NSuccsInterface<2>, NOpdsInterface<0>]
)]
pub struct JavaCheckExceptionOp;

impl Verify for JavaCheckExceptionOp {
    fn verify(&self, ctx: &Context) -> PlironResult<()> {
        let op = self.get_operation();
        match op.deref(ctx).get_prev() {
            None => verify_err!(
                self.loc(ctx),
                "java.check_exception is the first op of its block, so it covers no op"
            ),
            Some(prev) if !may_throw(ctx, prev) => verify_err!(
                self.loc(ctx),
                "java.check_exception covers {}, which cannot throw",
                Operation::get_opid(prev, ctx)
            ),
            Some(_) => Ok(()),
        }
    }
}

/// The attribute on a function whose callers should take in its body.
const INLINE_REQUEST: &str = "java_inline_requested";

/// Marks `func` as a method that asks to be inlined (`@brolga.internal.Inline`).
pub fn request_inline(ctx: &mut Context, func: FuncOp) {
    let key: Identifier = INLINE_REQUEST.try_into().expect("an identifier");
    func.get_operation()
        .deref_mut(ctx)
        .attributes
        .set(key, BoolAttr::new(true));
}

/// Whether `func` asks to be inlined.
pub fn inline_requested(ctx: &Context, func: FuncOp) -> bool {
    let key: Identifier = INLINE_REQUEST.try_into().expect("an identifier");
    func.get_operation()
        .deref(ctx)
        .attributes
        .get::<BoolAttr>(&key)
        .is_some()
}

/// Whether `op` may leave an exception pending: integer division and remainder by zero, and
/// every op `may_throw_ops!` lists. Allocation throws `OutOfMemoryError` past the maximum heap.
pub fn may_throw(ctx: &Context, op: Ptr<Operation>) -> bool {
    if let Some(bin) = Operation::get_op::<JavaBinOp>(op, ctx) {
        return matches!(bin.kind(ctx), JavaBinOpKind::Div | JavaBinOpKind::Rem)
            && op
                .deref(ctx)
                .get_result(0)
                .get_type(ctx)
                .deref(ctx)
                .is::<IntegerType>();
    }
    is_throwing_op(ctx, op)
}

/// Defines `is_throwing_op` over the listed ops, with their names for the test that checks every
/// op is classified.
macro_rules! may_throw_ops {
    ($($op:ident),* $(,)?) => {
        fn is_throwing_op(ctx: &Context, op: Ptr<Operation>) -> bool {
            $(Operation::is_op::<$op>(op, ctx))||*
        }

        #[cfg(test)]
        const MAY_THROW_OPS: &[&str] = &[$(stringify!($op)),*];
    };
}

may_throw_ops!(
    JavaInitClassOp,
    JavaEnumLabelOp,
    JavaInvokeStaticOp,
    JavaInvokeSpecialOp,
    JavaInvokeVirtualOp,
    JavaInvokeInterfaceOp,
    JavaGetFieldOp,
    JavaPutFieldOp,
    JavaArrayGetOp,
    JavaArraySetOp,
    JavaArrayLengthOp,
    JavaCheckCastOp,
    JavaCheckReceiverOp,
    JavaNewOp,
    JavaNewArrayOp,
    JavaMultiNewArrayOp,
    JavaNullCheckOp,
    JavaMonitorEnterOp,
    JavaMonitorExitOp,
);

impl JavaCheckExceptionOp {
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
impl BranchOpInterface for JavaCheckExceptionOp {
    fn verify_successor_operand_layout(&self, _ctx: &Context) -> PlironResult<()> {
        Ok(())
    }

    fn successor_operand_range(&self, _ctx: &Context, succ_idx: usize) -> Range<usize> {
        assert!(
            succ_idx < 2,
            "java.check_exception has exactly 2 successors"
        );
        0..0
    }

    fn add_successor_operand(
        &self,
        _ctx: &mut Context,
        _succ_idx: usize,
        _operand: Value,
    ) -> usize {
        panic!("java.check_exception does not forward operands");
    }

    fn remove_successor_operand(
        &self,
        _ctx: &mut Context,
        _succ_idx: usize,
        _arg_idx: usize,
    ) -> Value {
        panic!("java.check_exception does not forward operands");
    }
}

/// Exits the current method abnormally while keeping the pending exception active.
#[pliron_op(
    name = "java.unwind_return",
    format = "",
    interfaces = [IsTerminatorInterface, NOpdsInterface<0>, NResultsInterface<0>],
    verifier = "succ",
)]
pub struct JavaUnwindReturnOp;

impl JavaUnwindReturnOp {
    pub fn new(ctx: &mut Context) -> Self {
        let op = Operation::new(ctx, Self::get_concrete_op_info(), vec![], vec![], vec![], 0);
        Self { op }
    }
}

/// Returns from a JVM method.
#[pliron_op(
    name = "java.return",
    format = "operands(CharSpace(`,`))",
    interfaces = [IsTerminatorInterface],
    verifier = "succ",
)]
pub struct JavaReturnOp;

impl JavaReturnOp {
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
    use std::collections::BTreeSet;

    use super::MAY_THROW_OPS;

    #[test]
    fn receiver_check_rejects_an_integer_operand() {
        use super::{JavaConstIntOp, JavaConstNullOp, JavaNullCheckOp};
        use pliron::{
            builtin::op_interfaces::OneResultInterface, common_traits::Verify, context::Context,
            op::Op, operation::Operation,
        };

        let ctx = &mut Context::new();
        let reference = JavaConstNullOp::new(ctx).get_result(ctx);
        let check = JavaNullCheckOp::new(ctx, reference);
        check.verify(ctx).unwrap();
        let int = JavaConstIntOp::new(ctx, 0).get_result(ctx);
        Operation::replace_operand(check.get_operation(), ctx, 0, int);
        assert!(check.verify(ctx).is_err());
    }

    #[test]
    fn a_call_to_c_takes_and_gives_what_its_signature_says() {
        use super::{CSignature, JavaCCallOp, JavaConstIntOp, JavaConstLongOp};
        use pliron::{
            builtin::op_interfaces::OneResultInterface, common_traits::Verify, context::Context,
            op::Op, operation::Operation,
        };

        let ctx = &mut Context::new();
        let address = JavaConstLongOp::new(ctx, 0).get_result(ctx);
        let int = JavaConstIntOp::new(ctx, 0).get_result(ctx);
        let signature = CSignature::parse("(I)V").expect("a signature");
        let call = JavaCCallOp::new(ctx, &signature, address, vec![int], None);
        call.verify(ctx).unwrap();
        // An argument of another width, then an address that is no address.
        Operation::replace_operand(call.get_operation(), ctx, 1, address);
        assert!(call.verify(ctx).is_err());
        Operation::replace_operand(call.get_operation(), ctx, 1, int);
        Operation::replace_operand(call.get_operation(), ctx, 0, int);
        assert!(call.verify(ctx).is_err());
        // A missing argument and a missing result.
        let missing = JavaCCallOp::new(ctx, &signature, address, vec![], None);
        assert!(missing.verify(ctx).is_err());
        let returns = CSignature::parse("()I").expect("a signature");
        let without = JavaCCallOp::new(ctx, &returns, address, vec![], None);
        assert!(without.verify(ctx).is_err());
    }

    #[test]
    fn high_products_reject_int_operands() {
        use super::{JavaBinOp, JavaBinOpKind, JavaConstIntOp, JavaConstLongOp};
        use pliron::{
            builtin::op_interfaces::OneResultInterface, common_traits::Verify, context::Context,
            op::Op, operation::Operation, r#type::Typed,
        };

        let ctx = &mut Context::new();
        for kind in [JavaBinOpKind::MulHigh, JavaBinOpKind::UnsignedMulHigh] {
            let long = JavaConstLongOp::new(ctx, 1).get_result(ctx);
            let int = JavaConstIntOp::new(ctx, 1).get_result(ctx);
            let (long_ty, int_ty) = (long.get_type(ctx), int.get_type(ctx));
            let product = JavaBinOp::new(ctx, kind, long, long, long_ty);
            product.verify(ctx).unwrap();
            for operand in [0, 1] {
                Operation::replace_operand(product.get_operation(), ctx, operand, int);
                assert!(product.verify(ctx).is_err());
                Operation::replace_operand(product.get_operation(), ctx, operand, long);
            }
            let narrow = JavaBinOp::new(ctx, kind, long, long, int_ty);
            assert!(narrow.verify(ctx).is_err());
        }
    }

    /// Ops that never leave an exception pending. `java.throw` and `java.unwind_return` exit with
    /// one, but as terminators no check can follow them.
    const CANNOT_THROW_OPS: &[&str] = &[
        "JavaStaticFieldOp",
        "JavaClassDeclOp",
        "JavaConstIntOp",
        "JavaConstLongOp",
        "JavaConstFloatOp",
        "JavaConstDoubleOp",
        "JavaConstNullOp",
        "JavaConstClassOp",
        "JavaConstPrimitiveClassOp",
        "JavaConstStringOp",
        "JavaLocalLoadOp",
        "JavaLocalStoreOp",
        "JavaUnaryOp",
        "JavaNativeLoadOp",
        "JavaNativeStoreOp",
        "JavaViewLoadOp",
        "JavaViewStoreOp",
        "JavaCCallOp",
        "JavaICmpOp",
        "JavaRefCmpOp",
        "JavaGetStaticOp",
        "JavaPutStaticOp",
        "JavaUpcastOp",
        "JavaInstanceOfOp",
        "JavaBrOp",
        "JavaCondBrOp",
        "JavaSwitchOp",
        "JavaThrowOp",
        "JavaCatchExceptionOp",
        "JavaClearExceptionOp",
        "JavaPollSignalOp",
        "JavaProgramEntryOp",
        "JavaCheckExceptionOp",
        "JavaUnwindReturnOp",
        "JavaReturnOp",
        "JavaDispatchCheckOp",
        "JavaNonnullReturnCheckOp",
        "JavaNonnullFoldCheckOp",
        "JavaParamFactCheckOp",
        "JavaFieldFactCheckOp",
        "JavaFieldValueFactCheckOp",
        "JavaLoadCheckOp",
        "JavaCastProofCheckOp",
        "JavaInstanceOfFoldCheckOp",
        "JavaInitClassCheckOp",
    ];

    /// Ops that may throw for some operands only, which `may_throw` decides.
    const DEPENDS_ON_OPERANDS: &[&str] = &["JavaBinOp"];

    /// The struct name of every op this file defines with `#[pliron_op]`.
    fn dialect_ops() -> BTreeSet<&'static str> {
        let source = include_str!("java_dialect.rs");
        let mut ops = BTreeSet::new();
        let mut in_op = false;
        for line in source.lines() {
            if line.starts_with("#[pliron_op(") {
                in_op = true;
            } else if in_op && let Some(rest) = line.strip_prefix("pub struct ") {
                let name = rest
                    .split(|c: char| !c.is_alphanumeric())
                    .next()
                    .expect("a struct name");
                ops.insert(name);
                in_op = false;
            }
        }
        ops
    }

    #[test]
    fn every_op_is_classified_as_throwing_or_not_once() {
        let dialect = dialect_ops();
        assert!(dialect.len() > 40, "found only {} java ops", dialect.len());
        let mut classified: BTreeSet<&str> = BTreeSet::new();
        for op in [MAY_THROW_OPS, CANNOT_THROW_OPS, DEPENDS_ON_OPERANDS].concat() {
            assert!(classified.insert(op), "{op} is classified twice");
        }
        let missing: Vec<_> = dialect.difference(&classified).collect();
        assert!(
            missing.is_empty(),
            "{missing:?} are not classified as throwing or not"
        );
        let unknown: Vec<_> = classified.difference(&dialect).collect();
        assert!(unknown.is_empty(), "{unknown:?} are not java ops");
    }
}
