//! The code of an access: the field's own read or write, and the conversions from a site's types
//! to the field's. The conversions are those of `MethodHandle.asType`, and the order of the
//! checks and every message are what a probe prints on a JVM.

use ristretto_classfile::attributes::Instruction;

use super::{Field, Target, arrays::ARRAY_HANDLES, views::BUFFER_VIEWS};
use crate::{
    FrontendError,
    handles::{
        assembler::{
            Builder, Code, constant_name, descriptor_of, joined, load, push_small, returns, split,
            store, words,
        },
        classes::Classes,
    },
};

const VAR_HANDLES: &str = "brolga/internal/VarHandles";
const VAR_HANDLE: &str = "java/lang/invoke/VarHandle";
const OBJECT_DESCRIPTOR: &str = "Ljava/lang/Object;";

/// What an access does with its field.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(in crate::handles) enum Kind {
    Get,
    Set,
    CompareAndSet,
    CompareAndExchange,
    GetAndSet,
    GetAndAdd,
    GetAndOr,
    GetAndAnd,
    GetAndXor,
}

/// The access mode `name`, as what it does.
///
/// This is where memory order is decided. One OS thread runs Java and threads switch only in
/// blocking calls and callbacks, so every order is a plain access, and no body below calls or
/// loops between its read and its write. Parallel threads have to keep the order here.
pub(super) fn kind(name: &str) -> Option<Kind> {
    Some(match name {
        "get" | "getVolatile" | "getAcquire" | "getOpaque" => Kind::Get,
        "set" | "setVolatile" | "setRelease" | "setOpaque" => Kind::Set,
        "compareAndSet"
        | "weakCompareAndSetPlain"
        | "weakCompareAndSet"
        | "weakCompareAndSetAcquire"
        | "weakCompareAndSetRelease" => Kind::CompareAndSet,
        "compareAndExchange" | "compareAndExchangeAcquire" | "compareAndExchangeRelease" => {
            Kind::CompareAndExchange
        }
        "getAndSet" | "getAndSetAcquire" | "getAndSetRelease" => Kind::GetAndSet,
        "getAndAdd" | "getAndAddAcquire" | "getAndAddRelease" => Kind::GetAndAdd,
        "getAndBitwiseOr" | "getAndBitwiseOrRelease" | "getAndBitwiseOrAcquire" => Kind::GetAndOr,
        "getAndBitwiseAnd" | "getAndBitwiseAndRelease" | "getAndBitwiseAndAcquire" => {
            Kind::GetAndAnd
        }
        "getAndBitwiseXor" | "getAndBitwiseXorRelease" | "getAndBitwiseXorAcquire" => {
            Kind::GetAndXor
        }
        _ => return None,
    })
}

/// Whether `mode` is one of the two that order nothing and that any position of a buffer has.
pub(super) fn is_plain(mode: &str) -> bool {
    matches!(mode, "get" | "set")
}

pub(crate) fn is_access_mode(name: &str) -> bool {
    kind(name).is_some()
}

impl Kind {
    /// The name of the method that holds this kind of access.
    pub(in crate::handles) fn method_name(self) -> &'static str {
        match self {
            Self::Get => "get",
            Self::Set => "set",
            Self::CompareAndSet => "cas",
            Self::CompareAndExchange => "cax",
            Self::GetAndSet => "gas",
            Self::GetAndAdd => "gaa",
            Self::GetAndOr => "gor",
            Self::GetAndAnd => "gand",
            Self::GetAndXor => "gxor",
        }
    }

    /// Whether `target` has the access mode `mode`, which is of this kind.
    fn supported(self, mode: &str, target: &Target) -> bool {
        let field = match target {
            Target::Field { field, .. } => field,
            // A view has the plain modes alone.
            Target::View(_) => return is_plain(mode),
            // Numbers of two bytes have the reads and writes alone, and no floating-point
            // number is updated by arithmetic.
            Target::BufferView(_) => {
                return match target.value() {
                    "S" | "C" => matches!(self, Self::Get | Self::Set),
                    "F" | "D" => self.supported_on("Ljava/lang/Object;", false),
                    letter => self.supported_on(letter, false),
                };
            }
            Target::Element(_) => return self.supported_on(target.value(), false),
        };
        self.supported_on(&field.descriptor, field.is_final)
    }

    /// Whether a variable of the type `letter` has the modes of this kind.
    fn supported_on(self, letter: &str, is_final: bool) -> bool {
        match self {
            Self::Get => true,
            _ if is_final => false,
            Self::GetAndAdd => matches!(letter, "B" | "C" | "S" | "I" | "J" | "F" | "D"),
            Self::GetAndOr | Self::GetAndAnd | Self::GetAndXor => {
                matches!(letter, "Z" | "B" | "C" | "S" | "I" | "J")
            }
            _ => true,
        }
    }

    /// How many values of the field's type the mode takes.
    fn values(self) -> usize {
        match self {
            Self::Get => 0,
            Self::CompareAndSet | Self::CompareAndExchange => 2,
            _ => 1,
        }
    }

    /// The mode's return type on a variable of the type `value`.
    fn result(self, value: &str) -> &str {
        match self {
            Self::Set => "V",
            Self::CompareAndSet => "Z",
            _ => value,
        }
    }
}

/// The descriptor of the access mode's type for `target`, without the handle.
pub(super) fn access_type(kind: Kind, target: &Target) -> String {
    let mut parameters = target.coordinates();
    parameters.extend(std::iter::repeat_n(
        target.value().to_owned(),
        kind.values(),
    ));
    joined(&parameters, kind.result(target.value()))
}

/// The descriptor of the method that reads or writes the variable of `target` for `kind`.
fn target_core_type(kind: Kind, target: &Target) -> String {
    match target {
        Target::Field { field, .. } => core_type(kind, field),
        Target::View(_) | Target::BufferView(_) | Target::Element(_) => access_type(kind, target),
    }
}

/// The name of that method for the access mode `mode`.
pub(super) fn core_name(mode: &str, target: &Target) -> String {
    let kind = kind(mode).expect("the site is an access");
    match target {
        Target::Field { .. } | Target::Element(_) => kind.method_name().to_owned(),
        Target::View(view) => view.method(kind.method_name()),
        Target::BufferView(view) if is_plain(mode) => view.method(kind.method_name()),
        Target::BufferView(_) => format!("{}Ordered", kind.method_name()),
    }
}

/// The descriptor of the method that reads or writes `field` for `kind`, which takes the object
/// as the class that declares the field.
fn core_type(kind: Kind, field: &Field) -> String {
    let mut parameters = Vec::new();
    if !field.is_static {
        parameters.push(descriptor_of(&field.declarer));
    }
    parameters.extend(std::iter::repeat_n(field.descriptor.clone(), kind.values()));
    joined(&parameters, kind.result(&field.descriptor))
}

fn is_primitive(descriptor: &str) -> bool {
    !matches!(descriptor.as_bytes()[0], b'L' | b'[')
}

fn box_of(primitive: &str) -> &'static str {
    match primitive {
        "Z" => "java/lang/Boolean",
        "B" => "java/lang/Byte",
        "C" => "java/lang/Character",
        "S" => "java/lang/Short",
        "I" => "java/lang/Integer",
        "J" => "java/lang/Long",
        "F" => "java/lang/Float",
        "D" => "java/lang/Double",
        other => panic!("no box of {other}"),
    }
}

fn unboxed(descriptor: &str) -> Option<&'static str> {
    Some(match descriptor {
        "Ljava/lang/Boolean;" => "Z",
        "Ljava/lang/Byte;" => "B",
        "Ljava/lang/Character;" => "C",
        "Ljava/lang/Short;" => "S",
        "Ljava/lang/Integer;" => "I",
        "Ljava/lang/Long;" => "J",
        "Ljava/lang/Float;" => "F",
        "Ljava/lang/Double;" => "D",
        _ => return None,
    })
}

/// Whether `from` is `to` or widens to it.
fn widens(from: &str, to: &str) -> bool {
    from == to
        || match from {
            "B" => matches!(to, "S" | "I" | "J" | "F" | "D"),
            "S" | "C" => matches!(to, "I" | "J" | "F" | "D"),
            "I" => matches!(to, "J" | "F" | "D"),
            "J" => matches!(to, "F" | "D"),
            "F" => to == "D",
            _ => false,
        }
}

fn widening(from: &str, to: &str) -> Option<Instruction> {
    let wide = |d: &str| match d {
        "J" | "F" | "D" => d.as_bytes()[0],
        _ => b'I',
    };
    Some(match (wide(from), wide(to)) {
        (b'I', b'J') => Instruction::I2l,
        (b'I', b'F') => Instruction::I2f,
        (b'I', b'D') => Instruction::I2d,
        (b'J', b'F') => Instruction::L2f,
        (b'J', b'D') => Instruction::L2d,
        (b'F', b'D') => Instruction::F2d,
        _ => return None,
    })
}

/// Whether a value of the reference type `sub` is one of `sup` without a check.
fn assignable(classes: &Classes<'_>, sub: &str, sup: &str) -> bool {
    if sub == sup || sup == OBJECT_DESCRIPTOR {
        return true;
    }
    if sup == "[Ljava/lang/Object;" {
        return sub.starts_with("[[") || sub.starts_with("[L");
    }
    if sub.starts_with('[') || sup.starts_with('[') {
        return false;
    }
    let (sub, sup) = (constant_name(sub), constant_name(sup));
    classes.is_subclass(sub, sup) || classes.interfaces(sub).iter().any(|i| i == sup)
}

/// Whether a site may pass a value of type `from` where `to` is wanted.
fn convertible(classes: &Classes<'_>, from: &str, to: &str) -> bool {
    match (is_primitive(from), is_primitive(to)) {
        (true, true) => widens(from, to),
        (true, false) => assignable(classes, &descriptor_of(box_of(from)), to),
        (false, true) => match unboxed(from) {
            Some(primitive) => widens(primitive, to),
            None => assignable(classes, &descriptor_of(box_of(to)), from),
        },
        (false, false) => true,
    }
}

/// Converts the value on the stack from `from` to `to`, which [`convertible`] allows.
fn convert(
    builder: &mut Builder,
    code: &mut Code,
    classes: &Classes<'_>,
    from: &str,
    to: &str,
) -> Result<(), FrontendError> {
    match (is_primitive(from), is_primitive(to)) {
        (true, true) => code.0.extend(widening(from, to)),
        (true, false) => {
            let boxed = box_of(from);
            builder.call_static(code, boxed, "valueOf", &format!("({from})L{boxed};"))?;
        }
        (false, true) => {
            let name = primitive_name(to);
            let method = format!("to{}{}", name[..1].to_uppercase(), &name[1..]);
            let descriptor = format!("({OBJECT_DESCRIPTOR}){to}");
            builder.call_static(code, VAR_HANDLES, &method, &descriptor)?;
        }
        (false, false) => {
            if !assignable(classes, from, to) {
                builder.class_object(code, to)?;
                builder.call_static(
                    code,
                    VAR_HANDLES,
                    "cast",
                    "(Ljava/lang/Object;Ljava/lang/Class;)Ljava/lang/Object;",
                )?;
                let class = builder.class(constant_name(to))?;
                code.push(Instruction::Checkcast(class));
            }
        }
    }
    Ok(())
}

fn primitive_name(primitive: &str) -> &'static str {
    match primitive {
        "Z" => "boolean",
        "B" => "byte",
        "C" => "char",
        "S" => "short",
        "I" => "int",
        "J" => "long",
        "F" => "float",
        "D" => "double",
        other => panic!("no primitive {other}"),
    }
}

/// Throws a new `class`, made with `message` when it has one.
pub(in crate::handles) fn throw_new(
    builder: &mut Builder,
    code: &mut Code,
    class: &str,
    message: Option<&str>,
) -> Result<(), FrontendError> {
    let index = builder.class(class)?;
    code.push(Instruction::New(index));
    code.push(Instruction::Dup);
    match message {
        Some(message) => {
            code.push(builder.text(message)?);
            builder.call_special(code, class, "<init>", "(Ljava/lang/String;)V")?;
        }
        None => builder.call_special(code, class, "<init>", "()V")?,
    }
    code.push(Instruction::Athrow);
    Ok(())
}

/// Throws if the reference in `slot` is null.
fn require(builder: &mut Builder, code: &mut Code, slot: u16) -> Result<(), FrontendError> {
    let mut thrown = Code::default();
    throw_new(builder, &mut thrown, "java/lang/NullPointerException", None)?;
    code.push(load(OBJECT_DESCRIPTOR, slot));
    code.guarded(Instruction::Ifnonnull, thrown);
    Ok(())
}

/// The method of `builder`'s class that reads or writes `field` for `kind`: its descriptor, code
/// and local count. [`Kind::method_name`] names it.
pub(in crate::handles) fn core(
    builder: &mut Builder,
    field: &Field,
    kind: Kind,
) -> Result<(String, Code, u16), FrontendError> {
    let descriptor = core_type(kind, field);
    let (parameters, _) = split(&descriptor);
    let value = field.descriptor.as_str();
    let index = builder.field_ref(&field.declarer, &field.name, value)?;
    let mut slots = Vec::new();
    let mut locals = 0;
    for parameter in &parameters {
        slots.push(locals);
        locals += words(parameter);
    }
    let first = usize::from(!field.is_static);
    let old = locals;
    locals += words(value);

    let read = |code: &mut Code| {
        if field.is_static {
            code.push(Instruction::Getstatic(index));
        } else {
            code.push(load(OBJECT_DESCRIPTOR, 0));
            code.push(Instruction::Getfield(index));
        }
    };
    // Stores what `push` leaves on the stack.
    let write = |code: &mut Code, push: &dyn Fn(&mut Code)| {
        if field.is_static {
            push(code);
            code.push(Instruction::Putstatic(index));
        } else {
            code.push(load(OBJECT_DESCRIPTOR, 0));
            push(code);
            code.push(Instruction::Putfield(index));
        }
    };

    let mut code = Code::default();
    if !field.is_static {
        require(builder, &mut code, 0)?;
    }
    match kind {
        Kind::Get => read(&mut code),
        Kind::Set => write(&mut code, &|code| code.push(load(value, slots[first]))),
        Kind::CompareAndSet => {
            let mut swap = Code::default();
            write(&mut swap, &|code| code.push(load(value, slots[first + 1])));
            swap.push(Instruction::Iconst_1);
            swap.push(Instruction::Ireturn);
            read(&mut code);
            when_equal(builder, &mut code, value, slots[first], swap)?;
            code.push(Instruction::Iconst_0);
        }
        Kind::CompareAndExchange => {
            read(&mut code);
            code.push(store(value, old));
            let mut swap = Code::default();
            write(&mut swap, &|code| code.push(load(value, slots[first + 1])));
            code.push(load(value, old));
            when_equal(builder, &mut code, value, slots[first], swap)?;
            code.push(load(value, old));
        }
        Kind::GetAndSet => {
            read(&mut code);
            code.push(store(value, old));
            write(&mut code, &|code| code.push(load(value, slots[first])));
            code.push(load(value, old));
        }
        Kind::GetAndAdd | Kind::GetAndOr | Kind::GetAndAnd | Kind::GetAndXor => {
            read(&mut code);
            code.push(store(value, old));
            write(&mut code, &|code| {
                code.push(load(value, old));
                code.push(load(value, slots[first]));
                combine(code, kind, value);
            });
            code.push(load(value, old));
        }
    }
    code.push(returns(kind.result(&field.descriptor)));
    Ok((descriptor, code, locals))
}

/// The method that reads or writes an element of an array of `value` for `kind`, as [`core`]
/// does a field. An access of a reference array that reads first makes the store check itself,
/// whether or not it then stores, with the exception a JVM throws there.
pub(super) fn element_core(
    builder: &mut Builder,
    target: &Target,
    kind: Kind,
) -> Result<(String, Code, u16), FrontendError> {
    use Instruction as I;
    let descriptor = access_type(kind, target);
    let value = target.value();
    let (load_element, store_element) = match value {
        "Z" | "B" => (I::Baload, I::Bastore),
        "C" => (I::Caload, I::Castore),
        "S" => (I::Saload, I::Sastore),
        "I" => (I::Iaload, I::Iastore),
        "J" => (I::Laload, I::Lastore),
        "F" => (I::Faload, I::Fastore),
        "D" => (I::Daload, I::Dastore),
        _ => (I::Aaload, I::Aastore),
    };
    let first = 2;
    let second = first + words(value);
    let old = first + words(value) * u16::try_from(kind.values()).expect("at most two values");
    let locals = old + words(value);
    let element = |code: &mut Code| {
        code.push(load(OBJECT_DESCRIPTOR, 0));
        code.push(load("I", 1));
    };
    let read = |code: &mut Code| {
        element(code);
        code.push(load_element.clone());
    };
    // Stores what `push` leaves on the stack.
    let write = |code: &mut Code, push: &dyn Fn(&mut Code)| {
        element(code);
        push(code);
        code.push(store_element.clone());
    };

    let mut code = Code::default();
    if !matches!(kind, Kind::Get | Kind::Set) {
        // The array and the index are checked before the value that is to be stored.
        if !is_primitive(value) {
            read(&mut code);
            code.push(I::Pop);
            code.push(load(OBJECT_DESCRIPTOR, 0));
            let new = if kind == Kind::GetAndSet {
                first
            } else {
                second
            };
            code.push(load(value, new));
            builder.call_static(
                &mut code,
                ARRAY_HANDLES,
                "checkStore",
                "([Ljava/lang/Object;Ljava/lang/Object;)V",
            )?;
        }
        // Nothing calls between this read and the write.
        read(&mut code);
        code.push(store(value, old));
    }
    match kind {
        Kind::Get => read(&mut code),
        Kind::Set => write(&mut code, &|code| code.push(load(value, first))),
        Kind::CompareAndSet | Kind::CompareAndExchange => {
            let mut swap = Code::default();
            write(&mut swap, &|code| code.push(load(value, second)));
            if kind == Kind::CompareAndSet {
                swap.push(I::Iconst_1);
                swap.push(I::Ireturn);
            }
            code.push(load(value, old));
            when_equal(builder, &mut code, value, first, swap)?;
            code.push(if kind == Kind::CompareAndSet {
                I::Iconst_0
            } else {
                load(value, old)
            });
        }
        Kind::GetAndSet => {
            write(&mut code, &|code| code.push(load(value, first)));
            code.push(load(value, old));
        }
        Kind::GetAndAdd | Kind::GetAndOr | Kind::GetAndAnd | Kind::GetAndXor => {
            write(&mut code, &|code| {
                code.push(load(value, old));
                code.push(load(value, first));
                combine(code, kind, value);
            });
            code.push(load(value, old));
        }
    }
    code.push(returns(kind.result(value)));
    Ok((descriptor, code, locals))
}

/// The method of an access mode of a buffer that orders something. Only a direct buffer has
/// these, and the class library makes none, so it throws what a heap buffer does.
pub(super) fn ordered_core(
    builder: &mut Builder,
    target: &Target,
    kind: Kind,
) -> Result<(String, Code, u16), FrontendError> {
    let descriptor = access_type(kind, target);
    let locals = split(&descriptor).0.iter().map(|p| words(p)).sum();
    let mut code = Code::default();
    code.push(Instruction::Aload_0);
    builder.call_static(
        &mut code,
        BUFFER_VIEWS,
        "refusedOrdered",
        "(Ljava/nio/ByteBuffer;)Ljava/lang/Throwable;",
    )?;
    code.push(Instruction::Athrow);
    Ok((descriptor, code, locals))
}

/// Combines the old value and the argument on the stack into the new value.
fn combine(code: &mut Code, kind: Kind, value: &str) {
    use Instruction as I;
    code.push(match (kind, value) {
        (Kind::GetAndAdd, "J") => I::Ladd,
        (Kind::GetAndAdd, "F") => I::Fadd,
        (Kind::GetAndAdd, "D") => I::Dadd,
        (Kind::GetAndAdd, _) => I::Iadd,
        (Kind::GetAndOr, "J") => I::Lor,
        (Kind::GetAndOr, _) => I::Ior,
        (Kind::GetAndAnd, "J") => I::Land,
        (Kind::GetAndAnd, _) => I::Iand,
        (Kind::GetAndXor, "J") => I::Lxor,
        (Kind::GetAndXor, _) => I::Ixor,
        _ => panic!("{kind:?} combines nothing"),
    });
    match value {
        "B" => code.push(I::I2b),
        "C" => code.push(I::I2c),
        "S" => code.push(I::I2s),
        _ => {}
    }
}

/// Runs `body` if the value on the stack is the one in `slot`. A `float` or `double` is compared
/// by its bits, and a reference by identity.
fn when_equal(
    builder: &mut Builder,
    code: &mut Code,
    value: &str,
    slot: u16,
    body: Code,
) -> Result<(), FrontendError> {
    use Instruction as I;
    let bits: Option<(&str, &str, &str)> = match value {
        "F" => Some(("java/lang/Float", "floatToRawIntBits", "(F)I")),
        "D" => Some(("java/lang/Double", "doubleToRawLongBits", "(D)J")),
        _ => None,
    };
    if let Some((owner, name, descriptor)) = bits {
        builder.call_static(code, owner, name, descriptor)?;
    }
    code.push(load(value, slot));
    if let Some((owner, name, descriptor)) = bits {
        builder.call_static(code, owner, name, descriptor)?;
    }
    match value {
        "J" | "D" => {
            code.push(I::Lcmp);
            code.guarded(I::Ifne, body);
        }
        "Z" | "B" | "C" | "S" | "I" | "F" => code.guarded(I::If_icmpne, body),
        _ => code.guarded(I::If_acmpne, body),
    }
    Ok(())
}

/// Whether an access of `mode` with `site` as its descriptor does anything with `target` but
/// throw what the site's types alone decide.
pub(super) fn serves(classes: &Classes<'_>, target: &Target, mode: &str, site: &str) -> bool {
    let kind = kind(mode).expect("the site is an access");
    let (parameters, result) = split(site);
    let coordinates = target.coordinates();
    let receivers = coordinates.len();
    let value = target.value();
    let core_result = kind.result(value);
    kind.supported(mode, target)
        && parameters.len() == receivers + kind.values()
        && coordinates
            .iter()
            .zip(&parameters)
            .all(|(c, p)| convertible(classes, p, c))
        && parameters[receivers..]
            .iter()
            .all(|p| convertible(classes, p, value))
        && (result == "V" || core_result == "V" || convertible(classes, core_result, &result))
}

/// What a site with `site` as its descriptor runs for `mode` of `target`.
pub(super) enum Adapter {
    /// The method that reads or writes the field, whose descriptor the site's is.
    Core,
    /// A method of the handle's class, with the site's descriptor, that converts and calls the
    /// method that reads or writes.
    Converts(String),
    /// One that only throws.
    Throws(String),
}

/// Which method a site runs, and its code and local count when it is one of the handle's class.
/// `core_owner` is the class of the methods that read and write the variable.
#[allow(
    clippy::too_many_arguments,
    reason = "The parts of one access, taken apart by the two callers."
)]
pub(super) fn adapter(
    builder: &mut Builder,
    classes: &Classes<'_>,
    target: &Target,
    core_owner: &str,
    mode: &str,
    site: &str,
    exact: bool,
) -> Result<(Adapter, Option<(Code, u16)>), FrontendError> {
    let kind = kind(mode).expect("the site is an access");
    let access = access_type(kind, target);
    let (parameters, result) = split(site);
    let mut slots = Vec::new();
    let mut locals = 0;
    for parameter in &parameters {
        slots.push(locals);
        locals += words(parameter);
    }
    let mut code = Code::default();

    if exact && site != access {
        builder.method_type(&mut code, &access)?;
        builder.method_type(&mut code, site)?;
        refuse(builder, &mut code, "wrongExactType")?;
        let name = format!("exact${}", kind.method_name());
        return Ok((Adapter::Throws(name), Some((code, locals))));
    }
    if !kind.supported(mode, target) {
        throw_new(
            builder,
            &mut code,
            "java/lang/UnsupportedOperationException",
            Some(mode),
        )?;
        return Ok((Adapter::Throws(mode.to_owned()), Some((code, locals))));
    }
    // The method takes any object of the declaring class, and a handle may take fewer.
    let narrowed = matches!(
        target,
        Target::Field { field, coordinate: Some(c) } if *c != field.declarer
    );
    if site == target_core_type(kind, target) && !narrowed {
        return Ok((Adapter::Core, None));
    }

    let coordinates = target.coordinates();
    let receivers = coordinates.len();
    let value = target.value();
    let core_result = kind.result(value);
    let name = kind.method_name().to_owned();
    if !serves(classes, target, mode, site) {
        builder.method_type(&mut code, &access)?;
        builder.method_type(&mut code, site)?;
        refuse(builder, &mut code, "wrongType")?;
        return Ok((Adapter::Throws(name), Some((code, locals))));
    }

    // Where each argument of the site is after its conversion.
    let mut converted = slots.clone();
    let primitive = is_primitive(value);
    // A JVM converts the arguments of a view or of a primitive array from the last to the
    // first, and of a reference array the index and then the array. For a field it takes the
    // object first and then unboxes the values from the last to the first.
    let order: Vec<usize> = match target {
        Target::Field { .. } => (0..receivers)
            .chain((receivers..parameters.len()).rev().filter(|_| primitive))
            .collect(),
        Target::View(_) | Target::BufferView(_) => (0..parameters.len()).rev().collect(),
        Target::Element(_) if primitive => (0..parameters.len()).rev().collect(),
        Target::Element(_) => vec![1, 0],
    };
    // These two cast their array as `checkcast` words it, and not as `Class.cast` does.
    let checkcast = match target {
        Target::View(_) | Target::BufferView(_) => true,
        Target::Element(_) => primitive,
        Target::Field { .. } => false,
    };
    for i in order {
        let to = coordinates.get(i).map_or(value, String::as_str);
        code.push(load(&parameters[i], slots[i]));
        if checkcast && i == 0 && !assignable(classes, &parameters[i], to) {
            let class = builder.class(constant_name(to))?;
            code.push(Instruction::Checkcast(class));
        } else {
            convert(builder, &mut code, classes, &parameters[i], to)?;
        }
        converted[i] = locals;
        code.push(store(to, locals));
        locals += words(to);
    }
    // A reference value is checked after the object, and after the class of a static field is
    // initialized.
    let checks = !primitive
        && parameters[receivers..]
            .iter()
            .any(|p| is_primitive(p) || !assignable(classes, p, value));
    // An atomic update of a reference array checks the array and the index before the values.
    if matches!(target, Target::Element(_)) && checks && !matches!(kind, Kind::Get | Kind::Set) {
        code.push(load(&coordinates[0], converted[0]));
        code.push(load("I", converted[1]));
        code.push(Instruction::Aaload);
        code.push(Instruction::Pop);
    }
    if let Target::Field { field, .. } = target
        && checks
    {
        if field.is_static {
            let index = builder.field_ref(&field.declarer, &field.name, value)?;
            code.push(Instruction::Getstatic(index));
            code.push(Instruction::Pop);
        } else {
            require(builder, &mut code, converted[0])?;
        }
    }
    for (i, coordinate) in coordinates.iter().enumerate() {
        code.push(load(coordinate, converted[i]));
    }
    for i in receivers..parameters.len() {
        if primitive {
            code.push(load(value, converted[i]));
        } else {
            code.push(load(&parameters[i], slots[i]));
            convert(builder, &mut code, classes, &parameters[i], value)?;
        }
    }
    builder.call_static(
        &mut code,
        core_owner,
        &core_name(mode, target),
        &target_core_type(kind, target),
    )?;
    convert_result(builder, &mut code, classes, core_result, &result)?;
    code.push(returns(&result));
    Ok((Adapter::Converts(name), Some((code, locals))))
}

/// The method that a handle of a reference array runs for a site with `site` as its descriptor,
/// with the handle before the site's arguments: its code and local count. The element type is
/// the handle's, so the casts and the refusals that depend on it are made as it runs.
pub(super) fn any_element_adapter(
    builder: &mut Builder,
    classes: &Classes<'_>,
    target: &Target,
    core_owner: &str,
    mode: &str,
    site: &str,
) -> Result<(Code, u16), FrontendError> {
    use Instruction as I;
    let kind = kind(mode).expect("the site is an access");
    let (parameters, result) = split(site);
    let mut slots = Vec::new();
    let mut locals = 1;
    for parameter in &parameters {
        slots.push(locals);
        locals += words(parameter);
    }
    let mut code = Code::default();
    let handle = |code: &mut Code| code.push(load(OBJECT_DESCRIPTOR, 0));

    // The site's type is made only where it is needed: for an exact handle and to refuse.
    let refusal = |builder: &mut Builder, method: &str| -> Result<Code, FrontendError> {
        let mut code = Code::default();
        handle(&mut code);
        code.push(builder.text(mode)?);
        builder.method_type(&mut code, site)?;
        builder.call_static(
            &mut code,
            ARRAY_HANDLES,
            method,
            "(Ljava/lang/invoke/VarHandle;Ljava/lang/String;Ljava/lang/invoke/MethodType;)V",
        )?;
        Ok(code)
    };
    let exact = refusal(builder, "checkExact")?;
    handle(&mut code);
    let method = builder.method_ref(VAR_HANDLE, "hasInvokeExactBehavior", "()Z", false)?;
    code.push(I::Invokevirtual(method));
    code.when(exact);
    // Whether the element type takes each primitive argument and gives the primitive result.
    let element_result = !matches!(kind, Kind::Set | Kind::CompareAndSet);
    let primitives = parameters
        .iter()
        .skip(2)
        .map(|p| (p.as_str(), "takes"))
        .chain(element_result.then_some((result.as_str(), "gives")))
        .filter(|(of, _)| is_primitive(of) && *of != "V");
    for (primitive, method) in primitives {
        let refused = refusal(builder, "refuse")?;
        handle(&mut code);
        builder.class_object(&mut code, &descriptor_of(box_of(primitive)))?;
        builder.call_static(
            &mut code,
            ARRAY_HANDLES,
            method,
            "(Ljava/lang/invoke/VarHandle;Ljava/lang/Class;)Z",
        )?;
        code.guarded(I::Ifne, refused);
    }

    code.push(load(&parameters[1], slots[1]));
    if is_primitive(&parameters[1]) {
        code.0.extend(widening(&parameters[1], "I"));
    } else {
        builder.call_static(&mut code, VAR_HANDLES, "toInt", "(Ljava/lang/Object;)I")?;
    }
    let index = locals;
    code.push(store("I", index));
    handle(&mut code);
    code.push(load(&parameters[0], slots[0]));
    builder.call_static(
        &mut code,
        ARRAY_HANDLES,
        "array",
        "(Ljava/lang/invoke/VarHandle;Ljava/lang/Object;)[Ljava/lang/Object;",
    )?;
    let array = locals + 1;
    code.push(store(OBJECT_DESCRIPTOR, array));
    locals += 2;

    let values = parameters.len() - 2;
    if values > 0 && !matches!(kind, Kind::Set) {
        code.push(load(OBJECT_DESCRIPTOR, array));
        code.push(load("I", index));
        code.push(I::Aaload);
        code.push(I::Pop);
    }
    let mut converted = Vec::new();
    for i in 2..parameters.len() {
        handle(&mut code);
        code.push(load(&parameters[i], slots[i]));
        if is_primitive(&parameters[i]) {
            let boxed = box_of(&parameters[i]);
            let descriptor = format!("({})L{boxed};", parameters[i]);
            builder.call_static(&mut code, boxed, "valueOf", &descriptor)?;
        }
        builder.call_static(
            &mut code,
            ARRAY_HANDLES,
            "value",
            "(Ljava/lang/invoke/VarHandle;Ljava/lang/Object;)Ljava/lang/Object;",
        )?;
        code.push(store(OBJECT_DESCRIPTOR, locals));
        converted.push(locals);
        locals += 1;
    }
    code.push(load(OBJECT_DESCRIPTOR, array));
    code.push(load("I", index));
    for slot in converted {
        code.push(load(OBJECT_DESCRIPTOR, slot));
    }
    builder.call_static(
        &mut code,
        core_owner,
        &core_name(mode, target),
        &target_core_type(kind, target),
    )?;
    // The result is an `Object`, which converts without the program's hierarchy.
    convert_result(
        builder,
        &mut code,
        classes,
        kind.result(target.value()),
        &result,
    )?;
    code.push(returns(&result));
    Ok((code, locals))
}

/// Converts what the core method leaves, of the type `from`, to the site's result.
fn convert_result(
    builder: &mut Builder,
    code: &mut Code,
    classes: &Classes<'_>,
    from: &str,
    to: &str,
) -> Result<(), FrontendError> {
    if from == "V" {
        // Only a set has no result, and no `javac` site wants one of it.
        match to.as_bytes()[0] {
            b'V' => {}
            b'J' => code.push(Instruction::Lconst_0),
            b'F' => code.push(Instruction::Fconst_0),
            b'D' => code.push(Instruction::Dconst_0),
            b'L' | b'[' => code.push(Instruction::Aconst_null),
            _ => code.push(push_small(0)),
        }
    } else if to == "V" {
        code.push(if words(from) == 2 {
            Instruction::Pop2
        } else {
            Instruction::Pop
        });
    } else {
        convert(builder, code, classes, from, to)?;
    }
    Ok(())
}

/// Throws what the glue method `method` returns for the two method types on the stack.
fn refuse(builder: &mut Builder, code: &mut Code, method: &str) -> Result<(), FrontendError> {
    builder.call_static(
        code,
        VAR_HANDLES,
        method,
        "(Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;)Ljava/lang/Throwable;",
    )?;
    code.push(Instruction::Athrow);
    Ok(())
}
