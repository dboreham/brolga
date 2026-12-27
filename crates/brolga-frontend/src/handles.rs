//! Method handles of Java methods, resolved at compile time. A handle is an object of a class
//! generated here whose `invoke` is an ordinary call of its target, so every analysis sees a
//! call through a handle as the call it is.
//!
//! A lookup whose class, name and type are all constants gets a generated method that holds its
//! answer: a new handle, or the throw. For each class that another lookup site names, [`plan`]
//! generates a class with a `findStatic` and a `findVirtual` that compare the name and type with
//! the class's members, and the lifter sends the site there. A site whose name is a constant gets
//! a class that holds only the members of that name, and of that type if it is a constant too.
//! A match whose type some `invokeExact` has, itself or once `bindTo` has bound its leading
//! references, gets a handle class that implements the
//! [`invoker_name`] interface of that type. Any other match gets a handle that has a type and no
//! code. What is generated and never reached is never lifted.
//!
//! Which class a site names is read from the bytecode, before anything is optimized: a class
//! literal, or a parameter of a private or static method whose every call passes one.

pub(crate) mod assembler;
pub(crate) mod classes;
pub(crate) mod flow;
mod generate;
mod lookup_tests;
pub(crate) mod updaters;
pub(crate) mod var_handles;

/// The generated query guarding access paths that require an exact handle.
pub const EXACT_HANDLES_QUERY_CLASS: &str = "brolga/internal/ExactHandlesQuery";
/// The method of [`EXACT_HANDLES_QUERY_CLASS`] answered by program reachability.
pub const EXACT_HANDLES_QUERY_METHOD: &str = "possible";

/// Whether `owner` answers a lookup, of a `VarHandle` or an atomic field updater, that searches
/// for its field at run time.
pub fn is_search_class(owner: &str) -> bool {
    var_handles::is_search_class(owner) || is_updater_search_class(owner)
}

/// Whether `owner` answers a `newUpdater` call that searches for its field at run time.
pub fn is_updater_search_class(owner: &str) -> bool {
    updaters::is_search_class(owner)
}

use rustc_hash::FxHashMap;
use std::{collections::BTreeSet, sync::LazyLock};

use ristretto_classfile::{
    ClassFile, Constant, MethodAccessFlags,
    attributes::{Attribute, Instruction},
};

use crate::{
    FrontendError,
    descriptor::{JvmType, parse_method_descriptor},
    facts::ClassFacts,
    frames::is_library_class,
    hierarchy::{ClassInfo, ProgramMetadata, builtin_classes},
};

pub(crate) const METHOD_HANDLES: &str = "java/lang/invoke/MethodHandles";
pub(crate) const LOOKUP: &str = "java/lang/invoke/MethodHandles$Lookup";
pub(crate) const METHOD_HANDLE: &str = "java/lang/invoke/MethodHandle";
pub(crate) const FIND_STATIC: &str = "findStatic";
pub(crate) const FIND_VIRTUAL: &str = "findVirtual";
pub(crate) const INVOKE: &str = "invoke";
const INVOKE_EXACT: &str = "invokeExact";
const LINKER: &str = "java/lang/foreign/Linker";
const MEMORY_SEGMENT: &str = "java/lang/foreign/MemorySegment";
const OBJECT: &str = "java/lang/Object";

/// The descriptor of `Lookup.findStatic` and `findVirtual`.
const FIND_DESCRIPTOR: &str = "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;";

/// The descriptor of the generated method that stands for one of them.
pub(crate) const GENERATED_FIND_DESCRIPTOR: &str = "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/Class;Ljava/lang/String;\
     Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;";

/// The class of the generated lookups of one class.
const LOOKUP_PREFIX: &str = "brolga/internal/Lookup$";

/// The class that picks one of several classes' lookups. No class's name makes it one of
/// [`LOOKUP_PREFIX`].
const CHOOSER_PREFIX: &str = "brolga/internal/AnyLookup$";

/// The same two for the sites whose name is a constant, each followed by a number.
const NAMED_LOOKUP_PREFIX: &str = "brolga/internal/NamedLookup$";
const NAMED_CHOOSER_PREFIX: &str = "brolga/internal/NamedChooser$";

/// The class of one lookup whose class, name and type are all constants, followed by a number.
const CONSTANT_LOOKUP_PREFIX: &str = "brolga/internal/ConstantLookup$";

/// The public and protected methods and fields of the JDK's classes that our library lacks, one per line:
/// class, name, descriptor, `static` or `virtual`, and `public` or `protected`. `jdk_members_are_current` in brolgac keeps it.
const MISSING_MEMBERS: &str = include_str!("jdk_members.txt");

/// A member of a JDK class that our library lacks.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct Missing {
    pub(crate) name: &'static str,
    pub(crate) descriptor: &'static str,
    pub(crate) is_static: bool,
    pub(crate) is_protected: bool,
}

static MISSING: LazyLock<FxHashMap<&'static str, Vec<Missing>>> = LazyLock::new(|| {
    let mut by_class: FxHashMap<&str, Vec<Missing>> = FxHashMap::default();
    for line in MISSING_MEMBERS.lines().filter(|l| !l.starts_with('#')) {
        let mut parts = line.split(' ');
        let (Some(class), Some(name), Some(descriptor), Some(kind), Some(visibility)) = (
            parts.next(),
            parts.next(),
            parts.next(),
            parts.next(),
            parts.next(),
        ) else {
            panic!("a line of jdk_members.txt has five parts: {line}");
        };
        by_class.entry(class).or_default().push(Missing {
            name,
            descriptor,
            is_static: kind == "static",
            is_protected: visibility == "protected",
        });
    }
    by_class
});

fn missing_members(class: &str) -> &'static [Missing] {
    MISSING.get(class).map_or(&[], Vec::as_slice)
}

/// `text` as part of a class name, which may hold none of `.`, `;`, `[` and `/`.
fn encoded(text: &str) -> String {
    let mut name = String::with_capacity(text.len());
    for c in text.chars() {
        match c {
            '_' => name.push_str("__"),
            '/' => name.push_str("_s"),
            ';' => name.push_str("_e"),
            '[' => name.push_str("_a"),
            '.' => name.push_str("_d"),
            '(' => name.push_str("_o"),
            ')' => name.push_str("_c"),
            c => name.push(c),
        }
    }
    name
}

/// The interface of the handles whose type has `descriptor`.
pub(crate) fn invoker_name(descriptor: &str) -> String {
    format!("brolga/internal/Invoker${}", encoded(descriptor))
}

/// Each class the compiler declares without a class file, as a line with its name, followed by
/// one line with the class, name and descriptor of each method a lookup finds in it. The list of
/// members our library lacks is made against these and the library's class files.
pub fn builtin_members() -> BTreeSet<String> {
    let mut lines = BTreeSet::new();
    for (name, class) in builtin_classes() {
        for method in &class.methods {
            lines.insert(format!("{name} {} {}", method.name, method.descriptor));
        }
        lines.insert(name);
    }
    lines.insert(format!("{OBJECT} getClass ()Ljava/lang/Class;"));
    lines
}

/// Whether `owner` is a class that answers lookups of any name, which keeps every member that
/// some name could match.
pub fn is_computed_lookup(owner: &str) -> bool {
    owner.starts_with(LOOKUP_PREFIX) || owner.starts_with(CHOOSER_PREFIX)
}

/// How many public and protected JDK methods of `class` and its superclasses the standard library lacks.
pub fn lacking_members(metadata: &ProgramMetadata, class: &str) -> usize {
    let mut count = 0;
    let mut current = Some(class);
    while let Some(name) = current {
        count += missing_members(name)
            .iter()
            .filter(|member| member.descriptor.starts_with('('))
            .count();
        current = metadata
            .get(name)
            .and_then(|info| info.super_name.as_deref());
    }
    count
}

/// The class that `owner`'s lookups were generated for, if it is a generated lookup class of
/// one class.
pub fn lookup_target(owner: &str) -> Option<String> {
    let encoded_name = owner.strip_prefix(LOOKUP_PREFIX)?;
    let mut name = String::new();
    let mut chars = encoded_name.chars();
    while let Some(c) = chars.next() {
        if c != '_' {
            name.push(c);
            continue;
        }
        name.push(match chars.next()? {
            's' => '/',
            'e' => ';',
            'a' => '[',
            'd' => '.',
            'o' => '(',
            'c' => ')',
            other => other,
        });
    }
    Some(name)
}

/// Where one `findStatic` or `findVirtual` call is.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub(crate) struct Site {
    pub(crate) class: String,
    pub(crate) name: String,
    pub(crate) descriptor: String,
    /// The index of the call among the method's instructions.
    pub(crate) instruction: usize,
}

/// What the lifter does at each site of a program's method handles and `VarHandle`s.
#[derive(Debug, Default)]
pub(crate) struct Sites {
    /// The generated class each `findStatic` or `findVirtual` call goes to.
    pub(crate) lookups: FxHashMap<Site, String>,
    pub(crate) var_finds: FxHashMap<Site, var_handles::Find>,
    pub(crate) var_accesses: FxHashMap<Site, var_handles::Access>,
    pub(crate) updater_finds: FxHashMap<Site, var_handles::Find>,
    pub(crate) view_factory: Option<String>,
    pub(crate) array_factory: Option<String>,
    pub(crate) buffer_factory: Option<String>,
}

/// The constants a lookup site names its member by.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) struct Named {
    pub(crate) name: String,
    /// The descriptor of the method type, when that is a constant too.
    pub(crate) descriptor: Option<String>,
}

/// One lookup site that is answered.
#[derive(Debug)]
pub(crate) struct Lookup {
    pub(crate) site: Site,
    /// `findStatic` or `findVirtual`.
    pub(crate) find: String,
    /// The classes it may look in.
    pub(crate) classes: BTreeSet<String>,
    /// What it looks for, unless its name is computed.
    pub(crate) named: Option<Named>,
    /// Whether the class is a literal at the site, and not one that callers pass.
    pub(crate) literal: bool,
}

/// What a program that looks methods up or makes callbacks adds.
#[derive(Debug, Default)]
pub(crate) struct Plan {
    /// Whether the program makes stubs through which C calls Java.
    pub(crate) upcalls: bool,
    pub(crate) classes: Vec<ClassFile<'static>>,
    /// The generated class each lookup call goes to. A call that names no class is absent.
    pub(crate) sites: FxHashMap<Site, String>,
}

/// One method of a program class that has code.
struct Body<'a, 'c> {
    cf: &'a ClassFile<'c>,
    class: String,
    name: String,
    descriptor: String,
    is_static: bool,
    is_private: bool,
    instructions: &'a [Instruction],
    handlers: &'a [ristretto_classfile::attributes::ExceptionTableEntry],
    max_locals: u16,
}

impl Body<'_, '_> {
    /// The local slot of each parameter, `this` included.
    fn parameter_slots(&self) -> Result<Vec<u16>, FrontendError> {
        let signature = parse_method_descriptor(&self.descriptor)?;
        let mut slots = Vec::new();
        let mut next = 0;
        if !self.is_static {
            slots.push(0);
            next = 1;
        }
        for param in &signature.params {
            slots.push(next);
            next += if matches!(param, JvmType::Long | JvmType::Double) {
                2
            } else {
                1
            };
        }
        Ok(slots)
    }

    fn stacks_before(
        &self,
        calls: &[usize],
    ) -> Result<Vec<Option<Vec<flow::Value>>>, FrontendError> {
        let code = flow::Code {
            cp: &self.cf.constant_pool,
            instructions: self.instructions,
            handlers: self.handlers,
            max_locals: self.max_locals,
            parameter_slots: self.parameter_slots()?,
        };
        flow::stacks_before(&code, calls)
    }

    /// The class, name and descriptor that the invoke instruction `instruction` names.
    fn invoked(&self, instruction: &Instruction) -> Option<(String, String, String)> {
        let cp = &self.cf.constant_pool;
        let index = match instruction {
            Instruction::Invokevirtual(i)
            | Instruction::Invokestatic(i)
            | Instruction::Invokespecial(i)
            | Instruction::Invokeinterface(i, _) => *i,
            _ => return None,
        };
        let (class, name_and_type) = match cp.try_get(index).ok()? {
            Constant::MethodRef {
                class_index,
                name_and_type_index,
            }
            | Constant::InterfaceMethodRef {
                class_index,
                name_and_type_index,
            } => (*class_index, *name_and_type_index),
            _ => return None,
        };
        let (name, descriptor) = cp.try_get_name_and_type(name_and_type).ok()?;
        Some((
            cp.try_get_class(class).ok()?.to_str_lossy().into_owned(),
            cp.try_get_utf8(*name).ok()?.to_str_lossy().into_owned(),
            cp.try_get_utf8(*descriptor)
                .ok()?
                .to_str_lossy()
                .into_owned(),
        ))
    }
}

/// Every member reference of `cf`'s constant pool, as class, name and descriptor.
fn method_references(cf: &ClassFile) -> Vec<(String, String, String)> {
    let cp = &cf.constant_pool;
    cp.iter()
        .filter_map(|constant| {
            let (Constant::MethodRef {
                class_index,
                name_and_type_index,
            }
            | Constant::InterfaceMethodRef {
                class_index,
                name_and_type_index,
            }) = constant
            else {
                return None;
            };
            let (name, descriptor) = cp.try_get_name_and_type(*name_and_type_index).ok()?;
            Some((
                cp.try_get_class(*class_index)
                    .ok()?
                    .to_str_lossy()
                    .into_owned(),
                cp.try_get_utf8(*name).ok()?.to_str_lossy().into_owned(),
                cp.try_get_utf8(*descriptor)
                    .ok()?
                    .to_str_lossy()
                    .into_owned(),
            ))
        })
        .collect()
}

/// Checks that the method handle and `VarHandle` analyses can read the code of `cf`. They read
/// every class of a program that uses those types, whether or not anything uses the class.
pub fn check_planned_code(cf: &ClassFile) -> Result<(), FrontendError> {
    let cp = &cf.constant_pool;
    var_handles::check_stores(cf)?;
    // Only a class that calls a method of one of the two types has a site whose stack is
    // followed. Most classes name `Lookup` for their lambdas without calling it.
    let calls = cp.iter().any(|constant| {
        let (Constant::MethodRef { class_index, .. }
        | Constant::InterfaceMethodRef { class_index, .. }) = constant
        else {
            return false;
        };
        cp.try_get_class(*class_index).is_ok_and(|class| {
            let class = class.as_bytes();
            class == LOOKUP.as_bytes() || class == var_handles::VAR_HANDLE.as_bytes()
        })
    });
    if !calls {
        return Ok(());
    }
    for body in bodies(cf)? {
        var_handles::check_sites(&body)?;
        let finds: Vec<usize> = body
            .instructions
            .iter()
            .enumerate()
            .filter(|(_, instruction)| {
                body.invoked(instruction)
                    .is_some_and(|(class, name, descriptor)| {
                        is_find(&class, &name) && descriptor == FIND_DESCRIPTOR
                    })
            })
            .map(|(at, _)| at)
            .collect();
        if !finds.is_empty() {
            body.stacks_before(&finds)?;
        }
    }
    Ok(())
}

/// The written name of a method that the compiler answers where it is called, so that a method
/// reference to it has nothing to run.
pub(crate) fn answered_at_call(class: &str, name: &str) -> Option<&'static str> {
    Some(match (class, name) {
        (METHOD_HANDLES, "lookup") => "MethodHandles.lookup",
        (LOOKUP, FIND_STATIC) => "Lookup.findStatic",
        (LOOKUP, FIND_VIRTUAL) => "Lookup.findVirtual",
        (LOOKUP, "findVarHandle") => "Lookup.findVarHandle",
        (LOOKUP, "findStaticVarHandle") => "Lookup.findStaticVarHandle",
        (updaters::INTEGER, updaters::NEW_UPDATER) => "AtomicIntegerFieldUpdater.newUpdater",
        (updaters::LONG, updaters::NEW_UPDATER) => "AtomicLongFieldUpdater.newUpdater",
        (updaters::REFERENCE, updaters::NEW_UPDATER) => "AtomicReferenceFieldUpdater.newUpdater",
        _ => return None,
    })
}

fn is_find(class: &str, name: &str) -> bool {
    class == LOOKUP && (name == FIND_STATIC || name == FIND_VIRTUAL)
}

/// The methods of `cf` that have code.
fn bodies<'a, 'c>(cf: &'a ClassFile<'c>) -> Result<Vec<Body<'a, 'c>>, FrontendError> {
    let cp = &cf.constant_pool;
    let class = cf.class_name()?.to_rust_string();
    let mut bodies = Vec::new();
    for method in &cf.methods {
        let Some(code) = method.attributes.iter().find_map(|a| match a {
            Attribute::Code {
                code,
                exception_table,
                max_locals,
                ..
            } => Some((code, exception_table, *max_locals)),
            _ => None,
        }) else {
            continue;
        };
        bodies.push(Body {
            cf,
            class: class.clone(),
            name: cp.try_get_utf8(method.name_index)?.to_rust_string(),
            descriptor: cp.try_get_utf8(method.descriptor_index)?.to_rust_string(),
            is_static: method.access_flags.contains(MethodAccessFlags::STATIC),
            is_private: method.access_flags.contains(MethodAccessFlags::PRIVATE),
            instructions: code.0,
            handlers: code.1,
            max_locals: code.2,
        });
    }
    Ok(bodies)
}

/// The methods each class declares, to tell which method a call or a handle constant means.
struct Declared<'a>(FxHashMap<&'a str, &'a ClassInfo>);

impl<'a> Declared<'a> {
    fn new(facts: &'a [ClassFacts]) -> Self {
        Self(
            facts
                .iter()
                .map(|class| (class.info.name.as_str(), &class.info))
                .collect(),
        )
    }

    /// Whether a reference to `name` and `descriptor` of `owner` means the one that `body`
    /// declares: `owner` declares it, or inherits it from there.
    fn means(&self, owner: &str, name: &str, descriptor: &str, body: &Body<'_, '_>) -> bool {
        if name != body.name || descriptor != body.descriptor {
            return false;
        }
        let mut current = Some(owner);
        while let Some(class) = current {
            if class == body.class {
                return true;
            }
            let Some(info) = self.0.get(class) else { break };
            if info
                .methods
                .iter()
                .any(|m| m.name == name && m.descriptor == descriptor)
            {
                break;
            }
            current = info.super_name.as_deref();
        }
        false
    }

    fn is_subclass(&self, class: &str, of: &str) -> bool {
        let mut current = Some(class);
        while let Some(name) = current {
            if name == of {
                return true;
            }
            current = self.0.get(name).and_then(|info| info.super_name.as_deref());
        }
        false
    }
}

/// Whether a method handle constant of some program class names the method, so that it can be
/// called from where no invoke instruction is.
fn has_handle_constant(
    declared: &Declared<'_>,
    class_files: &[&ClassFile],
    body: &Body<'_, '_>,
) -> bool {
    class_files.iter().any(|cf| {
        let cp = &cf.constant_pool;
        cp.iter().any(|constant| {
            let Constant::MethodHandle {
                reference_index, ..
            } = constant
            else {
                return false;
            };
            let Ok(
                Constant::MethodRef {
                    class_index,
                    name_and_type_index,
                }
                | Constant::InterfaceMethodRef {
                    class_index,
                    name_and_type_index,
                },
            ) = cp.try_get(*reference_index)
            else {
                return false;
            };
            let named = || {
                let (name, descriptor) = cp.try_get_name_and_type(*name_and_type_index).ok()?;
                Some(declared.means(
                    &cp.try_get_class(*class_index).ok()?.to_str_lossy(),
                    &cp.try_get_utf8(*name).ok()?.to_str_lossy(),
                    &cp.try_get_utf8(*descriptor).ok()?.to_str_lossy(),
                    body,
                ))
            };
            named().unwrap_or(false)
        })
    })
}

/// The classes that every call of `helper` passes as the parameter in `slot`, if they are all
/// class literals and the helper is one that only invoke instructions call.
fn passed_to(
    declared: &Declared<'_>,
    program: &[&ClassFile],
    bodies: &[Body<'_, '_>],
    helper: &Body<'_, '_>,
    slot: u16,
) -> Result<Option<BTreeSet<String>>, FrontendError> {
    if !(helper.is_static || helper.is_private) || has_handle_constant(declared, program, helper) {
        return Ok(None);
    }
    let parameters = helper.parameter_slots()?;
    let Some(position) = parameters.iter().position(|&s| s == slot) else {
        return Ok(None);
    };
    // How far the argument is below the top of the stack at a call.
    let depth = parameters.len() - position;
    let mut classes = BTreeSet::new();
    for caller in bodies {
        let calls: Vec<usize> = caller
            .instructions
            .iter()
            .enumerate()
            .filter(|(_, instruction)| {
                caller
                    .invoked(instruction)
                    .is_some_and(|(owner, name, descriptor)| {
                        declared.means(&owner, &name, &descriptor, helper)
                    })
            })
            .map(|(at, _)| at)
            .collect();
        if calls.is_empty() {
            continue;
        }
        for stack in caller.stacks_before(&calls)?.into_iter().flatten() {
            match stack.len().checked_sub(depth).map(|at| &stack[at]) {
                Some(flow::Value::Class(class)) => {
                    classes.insert(class.clone());
                }
                _ => return Ok(None),
            }
        }
    }
    Ok(Some(classes))
}

/// Whether some `invokeExact` has the type of a handle of `helper`: its type as it is, or, in a
/// program that calls `bindTo`, without some leading references. C can also call a handle whose
/// leading references are bound and whose type has only primitives and segments.
fn handle_can_call(
    called: &BTreeSet<String>,
    binds: bool,
    upcalls: bool,
    helper: &Body<'_, '_>,
) -> Result<bool, FrontendError> {
    let helper_type = parse_method_descriptor(&helper.descriptor)?;
    // The handle of an instance method takes its receiver first.
    let mut params = helper_type.params.clone();
    if !helper.is_static {
        params.insert(0, JvmType::Reference(helper.class.clone()));
    }
    let primitive = |ty: &JvmType| !matches!(ty, JvmType::Reference(_));
    let passable = |ty: &JvmType| {
        primitive(ty) || matches!(ty, JvmType::Reference(name) if name == MEMORY_SEGMENT)
    };
    let references = params.iter().take_while(|p| !primitive(p)).count();
    if upcalls
        && binds
        && params[references..].iter().all(passable)
        && helper_type.return_type.as_ref().is_none_or(passable)
    {
        return Ok(true);
    }
    for descriptor in called {
        let call = parse_method_descriptor(descriptor)?;
        if call.return_type != helper_type.return_type {
            continue;
        }
        let Some(bound) = params.len().checked_sub(call.params.len()) else {
            continue;
        };
        let (dropped, mut kept) = (&params[..bound], params[bound..].to_vec());
        // A call may name the receiver by any class that it has.
        if !helper.is_static
            && bound == 0
            && let Some(receiver @ JvmType::Reference(_)) = call.params.first()
        {
            kept[0] = receiver.clone();
        }
        if kept == call.params
            && (bound == 0 || binds && dropped.iter().all(|p| matches!(p, JvmType::Reference(_))))
        {
            return Ok(true);
        }
    }
    Ok(false)
}

/// The generated classes and lookup sites of a program, or nothing for one that looks no method
/// up. `class_files` are the classes being compiled and `facts` those of every loaded class.
pub(crate) fn plan(class_files: &[ClassFile], facts: &[ClassFacts]) -> Result<Plan, FrontendError> {
    let mut program = Vec::new();
    for cf in class_files {
        if !is_library_class(&cf.class_name()?.to_rust_string()) {
            program.push(cf);
        }
    }
    let mut called = BTreeSet::new();
    let mut lookup_classes = BTreeSet::new();
    let mut looks_up = false;
    let mut binds = false;
    let mut upcalls = false;
    for cf in &program {
        for (class, name, descriptor) in method_references(cf) {
            if is_find(&class, &name) && descriptor == FIND_DESCRIPTOR {
                looks_up = true;
            } else if class == LINKER && name == "upcallStub" {
                upcalls = true;
            } else if class == METHOD_HANDLE && name == "bindTo" {
                binds = true;
            } else if class == METHOD_HANDLE && name == INVOKE_EXACT {
                called.insert(descriptor);
            } else if class == METHOD_HANDLES && name == "lookup" {
                lookup_classes.insert(cf.class_name()?.to_rust_string());
            }
        }
    }
    if !looks_up {
        return Ok(Plan {
            upcalls,
            ..Plan::default()
        });
    }

    let mut all = Vec::new();
    for cf in &program {
        all.extend(bodies(cf)?);
    }
    let declared = Declared::new(facts);
    let mut sites = Vec::new();
    // The name and the method type each site looks up, each when it is a constant.
    let mut members = Vec::new();
    // The sites that take their class from the callers of the method they are in.
    let mut helpers = Vec::new();
    for body in &all {
        let calls: Vec<usize> = body
            .instructions
            .iter()
            .enumerate()
            .filter(|(_, instruction)| {
                body.invoked(instruction)
                    .is_some_and(|(class, name, descriptor)| {
                        is_find(&class, &name) && descriptor == FIND_DESCRIPTOR
                    })
            })
            .map(|(at, _)| at)
            .collect();
        if calls.is_empty() {
            continue;
        }
        for (&at, stack) in calls.iter().zip(body.stacks_before(&calls)?) {
            // The class is below the name and the type.
            let class = stack
                .as_ref()
                .and_then(|stack| stack.len().checked_sub(3).map(|at| &stack[at]));
            let literal = matches!(class, Some(flow::Value::Class(_)));
            let named = match class {
                Some(flow::Value::Class(class)) => Some(BTreeSet::from([class.clone()])),
                Some(&flow::Value::Param(slot)) => {
                    let passed = passed_to(&declared, &program, &all, body, slot)?;
                    if passed.is_some() {
                        helpers.push((sites.len(), body));
                    }
                    passed
                }
                _ => None,
            };
            let Some(named) = named.filter(|named| !named.is_empty()) else {
                continue;
            };
            let find = body
                .invoked(&body.instructions[at])
                .expect("the site is an invoke")
                .1;
            // The type is on top, and the name below it.
            let mut top = stack.iter().flatten().rev();
            let of_type = match top.next() {
                Some(flow::Value::Type(descriptor)) => Some(descriptor.clone()),
                _ => None,
            };
            let name = match top.next() {
                Some(flow::Value::Text(name)) => Some(name.clone()),
                _ => None,
            };
            members.push((name, of_type));
            sites.push((
                Site {
                    class: body.class.clone(),
                    name: body.name.clone(),
                    descriptor: body.descriptor.clone(),
                    instruction: at,
                },
                find,
                named,
                literal,
            ));
        }
    }
    // A lookup may itself give a handle of a helper, which then has a caller that names any
    // class. Such a helper's lookup names none.
    let mut unnamed = BTreeSet::new();
    for (at, helper) in helpers {
        let found = sites
            .iter()
            .zip(&members)
            .any(|((_, _, named, _), (name, of_type))| {
                name.as_ref().is_none_or(|name| *name == helper.name)
                    && of_type.as_ref().is_none_or(|of| *of == helper.descriptor)
                    && named
                        .iter()
                        .any(|class| declared.is_subclass(class, &helper.class))
            });
        if found && handle_can_call(&called, binds, upcalls, helper)? {
            unnamed.insert(at);
        }
    }
    let mut lookups: Vec<Lookup> = sites
        .into_iter()
        .zip(members)
        .enumerate()
        .filter(|(at, _)| !unnamed.contains(at))
        .map(
            |(_, ((site, find, classes, literal), (name, descriptor)))| Lookup {
                site,
                find,
                classes,
                literal,
                named: name.map(|name| Named { name, descriptor }),
            },
        )
        .collect();
    lookups.sort_by(|a, b| a.site.cmp(&b.site));
    generate::generate(facts, &called, upcalls, &lookup_classes, lookups)
}
