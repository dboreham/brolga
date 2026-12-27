//! The classes of a program's lookups: which members each named class has and who may see
//! them, and the bytecode of the lookup methods, the invoker interfaces and the handles.
//!
//! The rules are those of the `Lookup` documentation and of method resolution (JVMS 5.4.3),
//! with the answers a JVM gives for each case.

use rustc_hash::{FxHashMap, FxHashSet};
use std::collections::{BTreeMap, BTreeSet, btree_map::Entry};

use ristretto_classfile::{
    ClassAccessFlags, ClassFile, MethodAccessFlags, attributes::Instruction,
};

use super::{
    CHOOSER_PREFIX, CONSTANT_LOOKUP_PREFIX, FIND_STATIC, FIND_VIRTUAL, GENERATED_FIND_DESCRIPTOR,
    INVOKE, LOOKUP_PREFIX, Lookup, Missing, NAMED_CHOOSER_PREFIX, NAMED_LOOKUP_PREFIX, Named, Plan,
    answered_at_call, encoded, invoker_name, missing_members,
};
use super::{
    assembler::{
        Builder, Code, constant_name, descriptor_of, is_reference, joined, load, returns, split,
        words,
    },
    classes::{Classes, nest_hosts, package},
    lookup_tests::{by_lookup, when_one_of},
};
use crate::{
    FrontendError,
    facts::ClassFacts,
    frames::is_library_class,
    hierarchy::{Visibility, builtin_classes},
};

const OBJECT: &str = "java/lang/Object";
const METHOD_HANDLE: &str = "java/lang/invoke/MethodHandle";
const METHOD_TYPE: &str = "java/lang/invoke/MethodType";
const LOOKUPS: &str = "brolga/internal/Lookups";
const HANDLE_PREFIX: &str = "brolga/internal/Handle$";
const BOUND: &str = "__jrtBound";
const UPCALLABLE: &str = "brolga/internal/foreign/Upcallable";
const DECLARES_EXCEPTIONS: &str = "brolga/internal/foreign/DeclaresExceptions";
const UPCALLS: &str = "brolga/internal/foreign/Upcalls";
const UPCALL: &str = "__jrtUpcall";
const UPCALL_DESCRIPTOR: &str = "(JLjava/lang/Object;)J";
const SEGMENT: &str = "Ljava/lang/foreign/MemorySegment;";
const NATIVE_MEMORY: &str = "brolga/internal/NativeMemory";
const BOUND_DESCRIPTOR: &str = "(Ljava/lang/Object;)Ljava/lang/invoke/MethodHandle;";

/// How a handle calls its target.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Invoke {
    Static,
    /// A static method of an interface.
    StaticInterface,
    Virtual,
    Interface,
}

impl Invoke {
    fn is_static(self) -> bool {
        matches!(self, Self::Static | Self::StaticInterface)
    }
}

/// A method that a lookup on one class can find.
#[derive(Debug, Clone)]
struct Member {
    name: String,
    descriptor: String,
    /// The class that declares it, which access control reads.
    declarer: String,
    visibility: Visibility,
    invoke: Invoke,
    /// The class the call instruction names.
    owner: String,
    /// The internal names in its `throws` clause.
    exceptions: Vec<String>,
}

impl Classes<'_> {
    /// The methods a lookup on `class` can find, one for each name and descriptor.
    fn members(&self, class: &str) -> Vec<Member> {
        let mut members: Vec<Member> = Vec::new();
        let mut seen: FxHashSet<(String, String)> = FxHashSet::default();
        let is_interface = self.get(class).is_some_and(|info| info.is_interface);
        let mut add = |member: Member| {
            if seen.insert((member.name.clone(), member.descriptor.clone())) {
                members.push(member);
            }
        };
        if class.starts_with('[') {
            add(Member {
                name: "clone".to_owned(),
                descriptor: "()Ljava/lang/Object;".to_owned(),
                declarer: OBJECT.to_owned(),
                visibility: Visibility::Public,
                invoke: Invoke::Virtual,
                owner: class.to_owned(),
                exceptions: Vec::new(),
            });
        }
        for declarer in self.search_order(class) {
            let Some(info) = self.get(&declarer) else {
                continue;
            };
            // A static or private method of an interface is found on that interface alone.
            let inherited_interface = info.is_interface && declarer != class;
            for method in &info.methods {
                let library = is_library_class(&declarer);
                // The JDK has none of the library's private and `__jrt` methods.
                if method.name.starts_with('<')
                    || (inherited_interface
                        && (method.is_static || method.visibility == Visibility::Private))
                    || (library
                        && (method.name.starts_with("__jrt")
                            || !matches!(
                                method.visibility,
                                Visibility::Public | Visibility::Protected
                            )))
                {
                    continue;
                }
                let invoke = match (method.is_static, info.is_interface) {
                    (true, false) => Invoke::Static,
                    (true, true) => Invoke::StaticInterface,
                    (false, _) if is_interface && declarer != OBJECT => Invoke::Interface,
                    (false, _) => Invoke::Virtual,
                };
                let owner = if method.is_static || method.visibility == Visibility::Private {
                    declarer.clone()
                } else if (is_interface || class.starts_with('[')) && declarer == OBJECT {
                    OBJECT.to_owned()
                } else {
                    class.to_owned()
                };
                // A private method of an interface is called as one.
                let invoke = if method.visibility == Visibility::Private
                    && !method.is_static
                    && info.is_interface
                {
                    Invoke::Interface
                } else {
                    invoke
                };
                add(Member {
                    name: method.name.clone(),
                    descriptor: method.descriptor.clone(),
                    declarer: declarer.clone(),
                    visibility: method.visibility,
                    invoke,
                    owner,
                    exceptions: method.declared_exceptions.clone(),
                });
            }
        }
        if self.search_order(class).iter().any(|c| c == OBJECT) {
            add(Member {
                name: "getClass".to_owned(),
                descriptor: "()Ljava/lang/Class;".to_owned(),
                declarer: OBJECT.to_owned(),
                visibility: Visibility::Public,
                invoke: Invoke::Virtual,
                owner: OBJECT.to_owned(),
                exceptions: Vec::new(),
            });
        }
        members
    }

    /// The JDK members that a lookup on `class` would find and this library lacks.
    fn missing(&self, class: &str) -> Vec<(String, Missing)> {
        let mut missing = Vec::new();
        let mut seen = FxHashSet::default();
        // An interface and an array have none of `Object`'s protected methods.
        let no_protected =
            class.starts_with('[') || self.get(class).is_some_and(|i| i.is_interface);
        for declarer in self.search_order(class) {
            let inherited_interface =
                declarer != class && self.get(&declarer).is_some_and(|info| info.is_interface);
            for &member in missing_members(&declarer)
                .iter()
                .filter(|member| member.descriptor.starts_with('('))
            {
                if (inherited_interface && member.is_static)
                    || (no_protected && declarer == OBJECT && member.is_protected)
                    || !seen.insert((member.name, member.descriptor))
                {
                    continue;
                }
                missing.push((declarer.clone(), member));
            }
        }
        missing
    }

    /// The receiver type of the handle that a lookup of `lookup` gets for `member` of `class`,
    /// or `None` when it may not have one.
    fn receiver(&self, class: &str, member: &Member, lookup: &str) -> Option<String> {
        let same_package = package(lookup) == package(&member.declarer);
        let allowed = match member.visibility {
            Visibility::Public => true,
            Visibility::Private => self.nest(lookup) == self.nest(&member.declarer),
            Visibility::Package => same_package,
            Visibility::Protected => {
                if !same_package
                    && !member.invoke.is_static()
                    && self.is_subclass(lookup, &member.declarer)
                    && !self.is_subclass(class, lookup)
                    && self.is_subclass(lookup, class)
                {
                    // The receiver is narrowed to the class that looked up.
                    return Some(lookup.to_owned());
                }
                same_package
                    || (self.is_subclass(lookup, &member.declarer)
                        && (member.invoke.is_static() || self.is_subclass(class, lookup)))
            }
        };
        allowed.then(|| class.to_owned())
    }
}

struct Generator<'a> {
    classes: Classes<'a>,
    /// The descriptor of every `invokeExact`.
    called: &'a BTreeSet<String>,
    /// Whether the program makes stubs, so that C can call a handle of primitives.
    upcalls: bool,
    lookup_classes: &'a BTreeSet<String>,
    generated: Vec<ClassFile<'static>>,
    handles: usize,
    /// The number of the first handle class of each target generated so far.
    made: FxHashMap<TargetKey, usize>,
}

/// What the handle classes of a target follow from: the class its call names, its name and
/// descriptor, how it is called, and the handle's parameter types.
type TargetKey = (String, String, String, bool, Vec<String>);

/// The target of one handle: the member, with the parameter types of its handle.
struct Target<'a> {
    member: &'a Member,
    parameters: Vec<String>,
    result: String,
}

/// The descriptor of the constructor of the handle of `target` with `bound` leading values held,
/// which takes the handle's type and those values.
fn constructor(target: &Target<'_>, bound: usize) -> String {
    let held = target.parameters[..bound].concat();
    format!("(L{METHOD_TYPE};{held})V")
}

impl Target<'_> {
    fn type_after(&self, bound: usize) -> String {
        joined(&self.parameters[bound..], &self.result)
    }
}

impl<'a> Generator<'a> {
    /// Pushes the type of the unbound handle of `target`, made from the type the lookup was
    /// asked for, which is the method's and is in local 3.
    fn unbound_type(
        builder: &mut Builder,
        code: &mut Code,
        target: &Target<'_>,
    ) -> Result<(), FrontendError> {
        code.push(Instruction::Aload_3);
        if target.member.invoke.is_static() {
            return Ok(());
        }
        builder.class_object(code, &target.parameters[0])?;
        builder.call_static(
            code,
            LOOKUPS,
            "taking",
            "(Ljava/lang/invoke/MethodType;Ljava/lang/Class;)Ljava/lang/invoke/MethodType;",
        )
    }

    /// Generates the handle classes of `target`, and returns the instructions that leave a new
    /// unbound handle on the stack of the lookup method `builder` builds.
    fn handle(
        &mut self,
        builder: &mut Builder,
        code: &mut Code,
        target: &Target<'_>,
    ) -> Result<(), FrontendError> {
        let bindable = target
            .parameters
            .iter()
            .take_while(|p| is_reference(p))
            .count();
        // The number of bound values that the last handle with code holds.
        let last = (0..=bindable).rev().find(|&bound| {
            self.called.contains(&target.type_after(bound)) || self.upcallable(target, bound)
        });
        let Some(last) = last else {
            Self::unbound_type(builder, code, target)?;
            if let Some(exceptions) = self.declared(target, 0) {
                code.push(builder.text(&exceptions)?);
                return builder.call_static(
                    code,
                    METHOD_HANDLE,
                    "__jrtThrowing",
                    "(Ljava/lang/invoke/MethodType;Ljava/lang/String;)Ljava/lang/invoke/MethodHandle;",
                );
            }
            return builder.call_static(
                code,
                METHOD_HANDLE,
                "__jrtTyped",
                "(Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;",
            );
        };
        let member = target.member;
        let key = (
            member.owner.clone(),
            member.name.clone(),
            member.descriptor.clone(),
            member.invoke.is_static(),
            target.parameters.clone(),
        );
        let first = if let Some(&first) = self.made.get(&key) {
            first
        } else {
            let first = self.handles;
            self.handles += last + 1;
            for bound in 0..=last {
                let name = format!("{HANDLE_PREFIX}{}", first + bound);
                let next = (bound < last).then(|| format!("{HANDLE_PREFIX}{}", first + bound + 1));
                let class = self.handle_class(&name, next.as_deref(), bound, target)?;
                self.generated.push(class);
            }
            self.made.insert(key, first);
            first
        };
        let name = format!("{HANDLE_PREFIX}{first}");
        let class = builder.class(&name)?;
        code.push(Instruction::New(class));
        code.push(Instruction::Dup);
        Self::unbound_type(builder, code, target)?;
        builder.call_special(code, &name, "<init>", &constructor(target, 0))
    }

    /// Whether C can call the handle of `target` with `bound` leading values held.
    fn upcallable(&self, target: &Target<'_>, bound: usize) -> bool {
        let passable = |ty: &str| !is_reference(ty) || ty == SEGMENT;
        self.upcalls
            && target.parameters[bound..].iter().all(|p| passable(p))
            && passable(&target.result)
    }

    /// What `upcallStub` refuses the handle of `target` with `bound` leading values held for: the
    /// exceptions its method declares, as a JVM lists them. A bound handle declares none.
    fn declared(&self, target: &Target<'_>, bound: usize) -> Option<String> {
        let exceptions = &target.member.exceptions;
        if !self.upcalls || bound != 0 || exceptions.is_empty() {
            return None;
        }
        let classes: Vec<String> = exceptions
            .iter()
            .map(|name| format!("class {}", name.replace('/', ".")))
            .collect();
        Some(format!("[{}]", classes.join(", ")))
    }

    /// The class `name` of the handle of `target` with `bound` leading values held, which
    /// `bindTo` turns into one of the class `next`.
    fn handle_class(
        &self,
        name: &str,
        next: Option<&str>,
        bound: usize,
        target: &Target<'_>,
    ) -> Result<ClassFile<'static>, FrontendError> {
        let descriptor = target.type_after(bound);
        let invokable = self.called.contains(&descriptor);
        let invoker = invoker_name(&descriptor);
        let upcallable = self.upcallable(target, bound);
        let declared = self.declared(target, bound);
        let interfaces: Vec<&str> = invokable
            .then_some(invoker.as_str())
            .into_iter()
            .chain(upcallable.then_some(UPCALLABLE))
            .chain(declared.is_some().then_some(DECLARES_EXCEPTIONS))
            .collect();
        let interfaces = interfaces.as_slice();
        let mut builder = Builder::final_class(name, METHOD_HANDLE, interfaces)?;
        let held = &target.parameters[..bound];
        for (i, ty) in held.iter().enumerate() {
            builder.field(&format!("v{i}"), ty)?;
        }

        // <init>(type, held values): the type to the superclass, and the values to the fields.
        let mut code = Code::default();
        code.push(Instruction::Aload_0);
        code.push(Instruction::Aload_1);
        builder.call_special(
            &mut code,
            METHOD_HANDLE,
            "<init>",
            "(Ljava/lang/invoke/MethodType;)V",
        )?;
        let mut slot = 2;
        for (i, ty) in held.iter().enumerate() {
            code.push(Instruction::Aload_0);
            code.push(load(ty, slot));
            let field = builder.field_ref(name, &format!("v{i}"), ty)?;
            code.push(Instruction::Putfield(field));
            slot += words(ty);
        }
        code.push(Instruction::Return);
        builder.method(
            MethodAccessFlags::PUBLIC,
            "<init>",
            &constructor(target, bound),
            Some((code, slot)),
        )?;

        if upcallable {
            let (code, locals) = Self::upcall_body(&mut builder, name, bound, target)?;
            builder.method(
                MethodAccessFlags::PUBLIC,
                UPCALL,
                UPCALL_DESCRIPTOR,
                Some((code, locals)),
            )?;
        }

        if let Some(exceptions) = declared {
            let mut code = Code::default();
            code.push(builder.text(&exceptions)?);
            code.push(Instruction::Areturn);
            builder.method(
                MethodAccessFlags::PUBLIC,
                "__jrtExceptions",
                "()Ljava/lang/String;",
                Some((code, 1)),
            )?;
        }

        if invokable || upcallable {
            let (code, locals) = self.invoke_body(&mut builder, name, bound, target)?;
            builder.method(
                MethodAccessFlags::PUBLIC,
                INVOKE,
                &descriptor,
                Some((code, locals)),
            )?;
        }

        if let Some(next) = next {
            let mut code = Code::default();
            let class = builder.class(next)?;
            code.push(Instruction::New(class));
            code.push(Instruction::Dup);
            code.push(Instruction::Aload_0);
            let method =
                builder.method_ref(name, "type", "()Ljava/lang/invoke/MethodType;", false)?;
            code.push(Instruction::Invokevirtual(method));
            code.push(Instruction::Iconst_0);
            code.push(Instruction::Iconst_1);
            let method = builder.method_ref(
                METHOD_TYPE,
                "dropParameterTypes",
                "(II)Ljava/lang/invoke/MethodType;",
                false,
            )?;
            code.push(Instruction::Invokevirtual(method));
            for (i, ty) in held.iter().enumerate() {
                code.push(Instruction::Aload_0);
                let field = builder.field_ref(name, &format!("v{i}"), ty)?;
                code.push(Instruction::Getfield(field));
            }
            code.push(Instruction::Aload_1);
            // `bindTo` has checked the value; this gives it its type.
            let cast = builder.class(constant_name(&target.parameters[bound]))?;
            code.push(Instruction::Checkcast(cast));
            builder.call_special(&mut code, next, "<init>", &constructor(target, bound + 1))?;
            code.push(Instruction::Areturn);
            builder.method(
                MethodAccessFlags::PROTECTED,
                BOUND,
                BOUND_DESCRIPTOR,
                Some((code, 2)),
            )?;
        }
        Ok(builder.class)
    }

    /// `__jrtUpcall(long words, Object signature)`: reads each argument from its word, calls
    /// `invoke`, and makes the result a word.
    fn upcall_body(
        builder: &mut Builder,
        name: &str,
        bound: usize,
        target: &Target<'_>,
    ) -> Result<(Code, u16), FrontendError> {
        let mut code = Code::default();
        code.push(Instruction::Aload_0);
        for (i, ty) in target.parameters[bound..].iter().enumerate() {
            if ty == SEGMENT {
                code.push(Instruction::Aload_3);
                let index = i16::try_from(i).expect("a method takes at most 255 arguments");
                code.push(Instruction::Sipush(index));
            }
            code.push(Instruction::Lload_1);
            let offset = builder
                .class
                .constant_pool
                .add_long(i64::try_from(8 * i).expect("a method takes at most 255 arguments"))?;
            code.push(Instruction::Ldc2_w(offset));
            code.push(Instruction::Ladd);
            builder.call_static(&mut code, NATIVE_MEMORY, "getLong", "(J)J")?;
            match ty.as_str() {
                "J" => {}
                "Z" => builder.call_static(&mut code, UPCALLS, "truth", "(J)Z")?,
                SEGMENT => builder.call_static(
                    &mut code,
                    UPCALLS,
                    "segment",
                    "(Ljava/lang/Object;IJ)Ljava/lang/foreign/MemorySegment;",
                )?,
                "D" => builder.call_static(
                    &mut code,
                    "java/lang/Double",
                    "longBitsToDouble",
                    "(J)D",
                )?,
                narrow => {
                    code.push(Instruction::L2i);
                    match narrow {
                        "B" => code.push(Instruction::I2b),
                        "C" => code.push(Instruction::I2c),
                        "S" => code.push(Instruction::I2s),
                        "F" => builder.call_static(
                            &mut code,
                            "java/lang/Float",
                            "intBitsToFloat",
                            "(I)F",
                        )?,
                        _ => {}
                    }
                }
            }
        }
        let method = builder.method_ref(name, INVOKE, &target.type_after(bound), false)?;
        code.push(Instruction::Invokevirtual(method));
        match target.result.as_str() {
            "J" => {}
            "V" => code.push(Instruction::Lconst_0),
            SEGMENT => builder.call_static(
                &mut code,
                UPCALLS,
                "address",
                "(Ljava/lang/foreign/MemorySegment;)J",
            )?,
            "D" => {
                builder.call_static(&mut code, "java/lang/Double", "doubleToRawLongBits", "(D)J")?
            }
            "F" => {
                builder.call_static(&mut code, "java/lang/Float", "floatToRawIntBits", "(F)I")?;
                code.push(Instruction::I2l);
            }
            _ => code.push(Instruction::I2l),
        }
        code.push(Instruction::Lreturn);
        Ok((code, 4))
    }

    fn invoke_body(
        &self,
        builder: &mut Builder,
        name: &str,
        bound: usize,
        target: &Target<'_>,
    ) -> Result<(Code, u16), FrontendError> {
        let member = target.member;
        let mut code = Code::default();
        let mut slot = 1;
        for (i, ty) in target.parameters.iter().enumerate() {
            if i < bound {
                code.push(Instruction::Aload_0);
                let field = builder.field_ref(name, &format!("v{i}"), ty)?;
                code.push(Instruction::Getfield(field));
            } else {
                code.push(load(ty, slot));
                slot += words(ty);
            }
            // The receiver of an instance method: null throws here, with no message.
            if i == 0 && !member.invoke.is_static() {
                builder.call_static(
                    &mut code,
                    LOOKUPS,
                    "receiver",
                    "(Ljava/lang/Object;)Ljava/lang/Object;",
                )?;
                let class = builder.class(constant_name(ty))?;
                code.push(Instruction::Checkcast(class));
            }
        }
        let interface = matches!(member.invoke, Invoke::Interface | Invoke::StaticInterface);
        let method =
            builder.method_ref(&member.owner, &member.name, &member.descriptor, interface)?;
        code.push(match member.invoke {
            Invoke::Static | Invoke::StaticInterface => Instruction::Invokestatic(method),
            Invoke::Virtual => Instruction::Invokevirtual(method),
            Invoke::Interface => {
                let count = 1 + split(&member.descriptor)
                    .0
                    .iter()
                    .map(|p| words(p))
                    .sum::<u16>();
                Instruction::Invokeinterface(
                    method,
                    u8::try_from(count).expect("parameters take at most 255 slots"),
                )
            }
        });
        code.push(returns(&target.result));
        Ok((code, slot))
    }

    /// Throws what `method` of the glue class returns for the lookup in locals 1 to 3.
    fn throw(builder: &mut Builder, method: &str, reference: &str) -> Result<Code, FrontendError> {
        let mut code = Code::default();
        code.push(Instruction::Aload_1);
        code.push(Instruction::Aload_2);
        code.push(Instruction::Aload_3);
        code.push(builder.text(reference)?);
        builder.call_static(
            &mut code,
            LOOKUPS,
            method,
            "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/String;)\
             Ljava/lang/Throwable;",
        )?;
        code.push(Instruction::Athrow);
        Ok(code)
    }

    /// Ends with an `Error` unless the name in local 2, and the type in local 3 if `named` has
    /// one, are those that the class was generated for.
    fn check_named(
        builder: &mut Builder,
        code: &mut Code,
        named: &Named,
    ) -> Result<(), FrontendError> {
        code.push(Instruction::Aload_2);
        code.push(Instruction::Aload_3);
        code.push(builder.text(&named.name)?);
        code.push(match &named.descriptor {
            Some(descriptor) => builder.text(descriptor)?,
            None => Instruction::Aconst_null,
        });
        builder.call_static(
            code,
            LOOKUPS,
            "planned",
            "(Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/String;Ljava/lang/String;)V",
        )
    }

    /// The `findStatic` or `findVirtual` method of `class`, for the members that `named` may
    /// mean.
    fn find(
        &mut self,
        builder: &mut Builder,
        class: &str,
        named: Option<&Named>,
        is_static: bool,
    ) -> Result<Code, FrontendError> {
        let wanted = |name: &str, descriptor: &str| {
            named.is_none_or(|named| {
                named.name == name && named.descriptor.as_ref().is_none_or(|d| d == descriptor)
            })
        };
        let mut code = Code::default();
        if let Some(named) = named {
            Self::check_named(builder, &mut code, named)?;
        }
        // The key, the name and descriptor, is checked and built by the glue, into local 4.
        for slot in [
            Instruction::Aload_0,
            Instruction::Aload_1,
            Instruction::Aload_2,
            Instruction::Aload_3,
        ] {
            code.push(slot);
        }
        builder.call_static(
            &mut code,
            LOOKUPS,
            "key",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/Class;Ljava/lang/String;\
             Ljava/lang/invoke/MethodType;)Ljava/lang/String;",
        )?;
        code.push(Instruction::Astore(4));

        // The class that the compiler found the call to name is the only one answered here.
        code.push(Instruction::Aload_1);
        let constant = builder.class(class)?;
        code.push(Instruction::Ldc_w(constant));
        let mut other = Code::default();
        other.push(Instruction::Aload_1);
        builder.call_static(
            &mut other,
            LOOKUPS,
            "unnamed",
            "(Ljava/lang/Class;)Ljava/lang/Throwable;",
        )?;
        other.push(Instruction::Athrow);
        code.unless_same(other);

        // None of the members is answered to a lookup class that may not name this one.
        if self.check_accessible(builder, &mut code, class)? {
            return Ok(code);
        }

        let equals = |builder: &mut Builder,
                      code: &mut Code,
                      name: &str,
                      descriptor: &str|
         -> Result<(), FrontendError> {
            code.push(Instruction::Aload(4));
            code.push(builder.text(&format!("{name}.{descriptor}"))?);
            let method =
                builder.method_ref("java/lang/String", "equals", "(Ljava/lang/Object;)Z", false)?;
            code.push(Instruction::Invokevirtual(method));
            Ok(())
        };

        let members = self.classes.members(class);
        for member in members.iter().filter(|m| wanted(&m.name, &m.descriptor)) {
            let case = self.member_case(builder, class, member, is_static)?;
            equals(builder, &mut code, &member.name, &member.descriptor)?;
            code.when(case);
        }

        for (declarer, member) in self.classes.missing(class) {
            if !wanted(member.name, member.descriptor)
                || members
                    .iter()
                    .any(|m| m.name == member.name && m.descriptor == member.descriptor)
            {
                continue;
            }
            let case = self.missing_case(builder, class, &declarer, member, is_static)?;
            equals(builder, &mut code, member.name, member.descriptor)?;
            code.when(case);
        }
        let reference = self.reference_kind(class, is_static);
        code.0.extend(Self::throw(builder, "absent", reference)?.0);
        Ok(code)
    }

    /// The `findStatic` or `findVirtual` method of one lookup whose class, name and type are
    /// constants: what [`Self::find`] answers for them, without looking.
    fn constant_find(
        &mut self,
        builder: &mut Builder,
        class: &str,
        named: (&str, &str),
        is_static: bool,
    ) -> Result<Code, FrontendError> {
        let (name, descriptor) = named;
        let mut code = Code::default();
        // A null lookup throws before anything else; the other arguments are constants.
        code.push(Instruction::Aload_0);
        builder.call_static(
            &mut code,
            LOOKUPS,
            "receiver",
            "(Ljava/lang/Object;)Ljava/lang/Object;",
        )?;
        code.push(Instruction::Pop);
        if name == "<init>" || name == "<clinit>" {
            code.push(builder.text(name)?);
            builder.call_static(
                &mut code,
                LOOKUPS,
                "illegal",
                "(Ljava/lang/String;)Ljava/lang/Throwable;",
            )?;
            code.push(Instruction::Athrow);
            return Ok(code);
        }
        if self.check_accessible(builder, &mut code, class)? {
            return Ok(code);
        }
        let means = |other: &str, of: &str| other == name && of == descriptor;
        let members = self.classes.members(class);
        let answer = if let Some(member) = members.iter().find(|m| means(&m.name, &m.descriptor)) {
            self.member_case(builder, class, member, is_static)?
        } else if let Some((declarer, member)) = self
            .classes
            .missing(class)
            .into_iter()
            .find(|(_, m)| means(m.name, m.descriptor))
        {
            self.missing_case(builder, class, &declarer, member, is_static)?
        } else {
            let reference = self.reference_kind(class, is_static);
            Self::throw(builder, "absent", reference)?
        };
        code.0.extend(answer.0);
        Ok(code)
    }

    /// The kind of reference that a refusal's message names.
    fn reference_kind(&self, class: &str, is_static: bool) -> &'static str {
        if is_static {
            "invokeStatic"
        } else if self
            .classes
            .get(class)
            .is_some_and(|info| info.is_interface)
        {
            "invokeInterface"
        } else {
            "invokeVirtual"
        }
    }

    /// The lookup classes that may name `class`, and those that may not.
    fn by_access(&self, class: &str) -> (Vec<&'a str>, Vec<&'a str>) {
        (self.lookup_classes.iter())
            .map(String::as_str)
            .partition(|lookup| self.classes.class_accessible(class, lookup))
    }

    /// Refuses the lookup classes that may not name `class`, and says whether that is all of
    /// them, so that nothing may follow.
    fn check_accessible(
        &self,
        builder: &mut Builder,
        code: &mut Code,
        class: &str,
    ) -> Result<bool, FrontendError> {
        let (visible, hidden) = self.by_access(class);
        if hidden.is_empty() {
            return Ok(false);
        }
        let mut body = Code::default();
        body.push(Instruction::Aload_1);
        body.push(Instruction::Aload_0);
        builder.call_static(
            &mut body,
            LOOKUPS,
            "hidden",
            "(Ljava/lang/Class;Ljava/lang/invoke/MethodHandles$Lookup;)Ljava/lang/Throwable;",
        )?;
        body.push(Instruction::Athrow);
        when_one_of(builder, code, &hidden, &visible, body)?;
        Ok(visible.is_empty())
    }

    /// What a lookup on `class` that means `member` does.
    fn member_case(
        &mut self,
        builder: &mut Builder,
        class: &str,
        member: &Member,
        is_static: bool,
    ) -> Result<Code, FrontendError> {
        let reference = self.reference_kind(class, is_static);
        let (visible, _) = self.by_access(class);
        let mut case = Code::default();
        if member.invoke.is_static() != is_static {
            case = Self::throw(builder, "refused", reference)?;
        } else if answered_at_call(&member.declarer, &member.name).is_some() {
            // A handle would run it for the generated class and not for its caller.
            case = Self::throw(builder, "lacking", &member.declarer.replace('/', "."))?;
        } else {
            // The handles this member gives, by receiver type, with who gets each.
            let mut receivers: Vec<(String, Vec<&str>)> = Vec::new();
            let mut refused = Vec::new();
            for lookup in visible {
                let Some(receiver) = self.classes.receiver(class, member, lookup) else {
                    refused.push(lookup);
                    continue;
                };
                match receivers.iter_mut().find(|(r, _)| *r == receiver) {
                    Some((_, lookups)) => lookups.push(lookup),
                    None => receivers.push((receiver, vec![lookup])),
                }
            }
            let mut cases = Vec::new();
            for (receiver, lookups) in receivers {
                let (mut parameters, result) = split(&member.descriptor);
                if !member.invoke.is_static() {
                    parameters.insert(0, descriptor_of(&receiver));
                }
                let target = Target {
                    member,
                    parameters,
                    result,
                };
                let mut made = Code::default();
                self.handle(builder, &mut made, &target)?;
                made.push(Instruction::Areturn);
                cases.push((lookups, made));
            }
            if !refused.is_empty() || cases.is_empty() {
                cases.push((refused, Self::throw(builder, "refused", reference)?));
            }
            by_lookup(builder, &mut case, cases)?;
        }
        Ok(case)
    }

    /// What a lookup on `class` that means the JDK method `member`, which the library lacks,
    /// throws.
    fn missing_case(
        &mut self,
        builder: &mut Builder,
        class: &str,
        declarer: &str,
        member: Missing,
        is_static: bool,
    ) -> Result<Code, FrontendError> {
        let reference = self.reference_kind(class, is_static);
        let case = if member.is_static != is_static {
            Self::throw(builder, "refused", reference)?
        } else if member.is_protected {
            self.lacking_protected(builder, class, declarer, member, reference)?
        } else {
            Self::throw(builder, "lacking", &declarer.replace('/', "."))?
        };
        Ok(case)
    }

    /// What a lookup on `class` of a protected JDK method that the library lacks throws: the
    /// error that names the method to a lookup class that may have it, and a refusal to others.
    fn lacking_protected(
        &self,
        builder: &mut Builder,
        class: &str,
        declarer: &str,
        member: Missing,
        reference: &str,
    ) -> Result<Code, FrontendError> {
        let member = Member {
            // It gives no handle, so its `throws` clause is not asked for.
            exceptions: Vec::new(),
            name: member.name.to_owned(),
            descriptor: member.descriptor.to_owned(),
            declarer: declarer.to_owned(),
            visibility: Visibility::Protected,
            invoke: if member.is_static {
                Invoke::Static
            } else {
                Invoke::Virtual
            },
            owner: declarer.to_owned(),
        };
        let (has, refused): (Vec<&str>, Vec<&str>) = (self.lookup_classes.iter())
            .map(String::as_str)
            .partition(|lookup| self.classes.receiver(class, &member, lookup).is_some());
        let lacking = Self::throw(builder, "lacking", &declarer.replace('/', "."))?;
        let refusal = Self::throw(builder, "refused", reference)?;
        let mut code = Code::default();
        by_lookup(builder, &mut code, vec![(refused, refusal), (has, lacking)])?;
        Ok(code)
    }

    /// The class `name` with the lookups of `class` for what `named` may mean.
    fn lookup_class(
        &mut self,
        name: &str,
        class: &str,
        named: Option<&Named>,
    ) -> Result<(), FrontendError> {
        let mut builder = Builder::final_class(name, OBJECT, &[])?;
        for (find, is_static) in [(FIND_STATIC, true), (FIND_VIRTUAL, false)] {
            let code = self.find(&mut builder, class, named, is_static)?;
            builder.method(
                MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
                find,
                GENERATED_FIND_DESCRIPTOR,
                Some((code, 5)),
            )?;
        }
        self.generated.push(builder.class);
        Ok(())
    }

    /// The class `name` with the one method `find` that answers a lookup on `class` of
    /// `named`, a name and a method descriptor.
    fn constant_class(
        &mut self,
        name: &str,
        class: &str,
        named: (&str, &str),
        find: &str,
    ) -> Result<(), FrontendError> {
        let mut builder = Builder::final_class(name, OBJECT, &[])?;
        let code = self.constant_find(&mut builder, class, named, find == FIND_STATIC)?;
        builder.method(
            MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
            find,
            GENERATED_FIND_DESCRIPTOR,
            Some((code, 4)),
        )?;
        self.generated.push(builder.class);
        Ok(())
    }

    /// The class `name` whose lookups go to the one of `lookups`, each a class and the class
    /// with its lookups, that the call passes.
    fn chooser_class(
        &mut self,
        name: &str,
        lookups: &[(&str, String)],
    ) -> Result<(), FrontendError> {
        let mut builder = Builder::final_class(name, OBJECT, &[])?;
        for find in [FIND_STATIC, FIND_VIRTUAL] {
            let mut code = Code::default();
            for (class, lookup) in lookups {
                let mut body = Code::default();
                for slot in [
                    Instruction::Aload_0,
                    Instruction::Aload_1,
                    Instruction::Aload_2,
                    Instruction::Aload_3,
                ] {
                    body.push(slot);
                }
                builder.call_static(&mut body, lookup, find, GENERATED_FIND_DESCRIPTOR)?;
                body.push(Instruction::Areturn);
                code.push(Instruction::Aload_1);
                let constant = builder.class(class)?;
                code.push(Instruction::Ldc_w(constant));
                code.when_same(body);
            }
            code.push(Instruction::Aload_1);
            builder.call_static(
                &mut code,
                LOOKUPS,
                "unnamed",
                "(Ljava/lang/Class;)Ljava/lang/Throwable;",
            )?;
            code.push(Instruction::Athrow);
            builder.method(
                MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
                find,
                GENERATED_FIND_DESCRIPTOR,
                Some((code, 4)),
            )?;
        }
        self.generated.push(builder.class);
        Ok(())
    }
}

fn lookup_name(class: &str) -> String {
    format!("{LOOKUP_PREFIX}{}", encoded(class))
}

fn invoker_class(descriptor: &str) -> Result<ClassFile<'static>, FrontendError> {
    let mut builder = Builder::new(
        &invoker_name(descriptor),
        OBJECT,
        &[],
        ClassAccessFlags::PUBLIC | ClassAccessFlags::INTERFACE | ClassAccessFlags::ABSTRACT,
    )?;
    builder.method(
        MethodAccessFlags::PUBLIC | MethodAccessFlags::ABSTRACT,
        INVOKE,
        descriptor,
        None,
    )?;
    Ok(builder.class)
}

/// Generates the classes of `lookups`, the answered sites in order.
pub(super) fn generate(
    facts: &[ClassFacts],
    called: &BTreeSet<String>,
    upcalls: bool,
    lookup_classes: &BTreeSet<String>,
    lookups: Vec<Lookup>,
) -> Result<Plan, FrontendError> {
    let mut generator = Generator {
        classes: Classes {
            loaded: facts
                .iter()
                .map(|class| (class.info.name.as_str(), &class.info))
                .collect(),
            builtin: builtin_classes(),
            nest_hosts: nest_hosts(facts),
        },
        called,
        upcalls,
        lookup_classes,
        generated: Vec::new(),
        handles: 0,
        made: FxHashMap::default(),
    };
    for descriptor in called {
        generator.generated.push(invoker_class(descriptor)?);
    }
    // A site whose arguments are all constants gets its answer, one class for each.
    let constant = |lookup: &Lookup| -> Option<(String, String, String, String)> {
        let named = lookup.named.as_ref()?;
        let descriptor = named.descriptor.clone()?;
        let class = lookup.classes.first().filter(|_| lookup.literal)?;
        Some((
            class.clone(),
            named.name.clone(),
            descriptor,
            lookup.find.clone(),
        ))
    };
    let mut plan = Plan {
        upcalls,
        ..Plan::default()
    };
    let mut answers = BTreeMap::new();
    for lookup in &lookups {
        let Some(key) = constant(lookup) else {
            continue;
        };
        let count = answers.len();
        let owner = match answers.entry(key) {
            Entry::Occupied(made) => String::clone(made.get()),
            Entry::Vacant(free) => {
                let name = format!("{CONSTANT_LOOKUP_PREFIX}{count}");
                let (class, member, descriptor, find) = free.key();
                generator.constant_class(&name, class, (member, descriptor), find)?;
                free.insert(name).clone()
            }
        };
        plan.sites.insert(lookup.site.clone(), owner);
    }
    // The lookups of one class for one `Named`, shared by every other site that wants them.
    let wanted: BTreeSet<(&str, Option<&Named>)> = lookups
        .iter()
        .filter(|lookup| constant(lookup).is_none())
        .flat_map(|lookup| {
            let named = lookup.named.as_ref();
            lookup.classes.iter().map(move |c| (c.as_str(), named))
        })
        .collect();
    let mut names = BTreeMap::new();
    let mut narrowed = 0;
    for (class, named) in wanted {
        let name = if named.is_some() {
            narrowed += 1;
            format!("{NAMED_LOOKUP_PREFIX}{}", narrowed - 1)
        } else {
            lookup_name(class)
        };
        generator.lookup_class(&name, class, named)?;
        names.insert((class, named), name);
    }
    let mut choosers = BTreeMap::new();
    let (mut any, mut narrowed) = (0, 0);
    for lookup in lookups.iter().filter(|lookup| constant(lookup).is_none()) {
        let named = lookup.named.as_ref();
        let of = |class: &str| names[&(class, named)].clone();
        let owner = if let (1, Some(class)) = (lookup.classes.len(), lookup.classes.first()) {
            of(class)
        } else if let Some(chooser) = choosers.get(&(&lookup.classes, named)) {
            String::clone(chooser)
        } else {
            let (prefix, count) = if named.is_some() {
                (NAMED_CHOOSER_PREFIX, &mut narrowed)
            } else {
                (CHOOSER_PREFIX, &mut any)
            };
            let chooser = format!("{prefix}{count}");
            *count += 1;
            let targets: Vec<_> = lookup
                .classes
                .iter()
                .map(|class| (class.as_str(), of(class)))
                .collect();
            generator.chooser_class(&chooser, &targets)?;
            choosers.insert((&lookup.classes, named), chooser.clone());
            chooser
        };
        plan.sites.insert(lookup.site.clone(), owner);
    }
    plan.classes = generator.generated;
    Ok(plan)
}
