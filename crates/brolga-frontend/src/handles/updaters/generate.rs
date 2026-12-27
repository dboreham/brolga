//! The generated classes: a subclass of an updater class for each field and the class of objects
//! it takes, the reads and writes of each field, and a `find` method for each distinct call.

use rustc_hash::FxHashSet;
use std::collections::{BTreeMap, BTreeSet};

use ristretto_classfile::{ClassFile, MethodAccessFlags, attributes::Instruction};

use super::{LOOKUP_PREFIX, Query, SEARCH_PREFIX, Updater, UpdaterPlan};
use crate::{
    FrontendError,
    frames::is_library_class,
    handles::{
        Missing, Site,
        assembler::{Builder, Code, constant_name, descriptor_of, joined, load, returns, words},
        missing_members,
        var_handles::{
            Answer, Field, Fields, Find, Target,
            access::{self, Kind},
            generate::Dispatch,
        },
    },
    hierarchy::Visibility,
};

const OBJECT: &str = "java/lang/Object";
const OBJECT_DESCRIPTOR: &str = "Ljava/lang/Object;";
const FIELD_UPDATERS: &str = "brolga/internal/FieldUpdaters";
const VAR_HANDLES: &str = "brolga/internal/VarHandles";
const UPDATER_PREFIX: &str = "brolga/internal/FieldUpdater$";
const FIELD_PREFIX: &str = "brolga/internal/UpdaterField$";
const CLASS_TYPE: &str = "Ljava/lang/Class;";
const STRING_TYPE: &str = "Ljava/lang/String;";
const THROWABLE: &str = "Ljava/lang/Throwable;";

/// A field of an updater, and the class of the objects the updater takes, which is narrower than
/// the field's class for a protected field used from another package.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
struct Updated {
    updater: Updater,
    field: Field,
    receiver: String,
}

/// What a `newUpdater` call gets for one field.
enum Made {
    Updater(Updated),
    /// An `IllegalAccessException` with this message, wrapped.
    Inaccessible(String),
    IllegalArgument(Option<&'static str>),
}

/// The fields a class declares that a call can name, with the access answer and modifiers.
struct Candidate {
    field: Field,
    visibility: Visibility,
    is_volatile: bool,
    is_transient: bool,
}

struct Candidates {
    class: String,
    fields: Vec<Candidate>,
    /// JDK fields of the class that the library lacks and the call can name.
    lacking: Vec<Missing>,
}

impl Candidates {
    fn of(fields: &Fields<'_>, class: &str, query: &Query) -> Self {
        let takes = |name: &str| query.name.as_ref().is_none_or(|n| n == name);
        // Only the fields the class declares itself, the first of each name.
        let mut seen = FxHashSet::default();
        let mut present = Vec::new();
        for (field, visibility) in fields.of(class) {
            if field.declarer != class || !takes(&field.name) || !seen.insert(field.name.clone()) {
                continue;
            }
            let info = fields
                .classes
                .get(class)
                .expect("a class with fields is loaded");
            let declared = info
                .instance_fields
                .iter()
                .chain(&info.static_fields)
                .find(|f| f.name == field.name && f.descriptor == field.descriptor)
                .expect("the field was just found");
            present.push(Candidate {
                is_volatile: declared.is_volatile,
                is_transient: declared.is_transient,
                field,
                visibility,
            });
        }
        let lacking = missing_members(class)
            .iter()
            .copied()
            .filter(|member| {
                !member.descriptor.starts_with('(')
                    && takes(member.name)
                    && !seen.contains(member.name)
            })
            .collect();
        Self {
            class: class.to_owned(),
            fields: present,
            lacking,
        }
    }
}

/// The words of `Modifier.toString` for a field.
fn modifiers(candidate: &Candidate) -> String {
    let visibility = match candidate.visibility {
        Visibility::Public => "public",
        Visibility::Protected => "protected",
        Visibility::Private => "private",
        Visibility::Package => "",
    };
    [
        (true, visibility),
        (candidate.field.is_static, "static"),
        (candidate.field.is_final, "final"),
        (candidate.is_transient, "transient"),
        (candidate.is_volatile, "volatile"),
    ]
    .into_iter()
    .filter(|&(has, word)| has && !word.is_empty())
    .map(|(_, word)| word)
    .collect::<Vec<_>>()
    .join(" ")
}

/// What a call of `query` gets for `candidate` of `class`, apart from the value class of a
/// reference updater.
fn answer(fields: &Fields<'_>, class: &str, candidate: &Candidate, query: &Query) -> Made {
    let field = &candidate.field;
    let given = (fields.classes)
        .class_accessible(class, &query.caller)
        .then(|| fields.answer(class, field, candidate.visibility, &query.caller));
    let Some(Answer::Given(Target::Field { coordinate, .. })) = given else {
        let module = if is_library_class(class) {
            " (in module java.base)"
        } else {
            ""
        };
        let why = if candidate.visibility == Visibility::Package {
            "package access".to_owned()
        } else {
            format!("modifiers \"{}\"", modifiers(candidate))
        };
        return Made::Inaccessible(format!(
            "class {} cannot access a member of class {}{module} with {why}",
            query.caller.replace('/', "."),
            class.replace('/', "."),
        ));
    };
    let wrong_type = match query.updater {
        Updater::Integer => (field.descriptor != "I").then_some("Must be integer type"),
        Updater::Long => (field.descriptor != "J").then_some("Must be long type"),
        Updater::Reference => {
            (!field.descriptor.starts_with(['L', '['])).then_some("Must be reference type")
        }
    };
    if let Some(message) = wrong_type {
        Made::IllegalArgument(Some(message))
    } else if !candidate.is_volatile {
        Made::IllegalArgument(Some("Must be volatile type"))
    } else if field.is_static {
        Made::IllegalArgument(None)
    } else {
        Made::Updater(Updated {
            updater: query.updater,
            field: field.clone(),
            receiver: coordinate.expect("an instance field takes an object"),
        })
    }
}

/// The method of an updater class: its name, the read or write it is, the number of values it
/// takes, and what it does with the old value.
struct Operation {
    name: &'static str,
    kind: Kind,
    arguments: usize,
    /// What `getAndAdd` adds when the method takes no delta.
    delta: Option<i8>,
    /// Whether the method returns the new value of a `getAndAdd`.
    new: bool,
}

fn operations(updater: Updater) -> Vec<Operation> {
    let of = |name, kind, arguments, delta, new| Operation {
        name,
        kind,
        arguments,
        delta,
        new,
    };
    let mut operations = vec![
        of("get", Kind::Get, 0, None, false),
        of("set", Kind::Set, 1, None, false),
        of("lazySet", Kind::Set, 1, None, false),
        of("compareAndSet", Kind::CompareAndSet, 2, None, false),
        of("weakCompareAndSet", Kind::CompareAndSet, 2, None, false),
        of("getAndSet", Kind::GetAndSet, 1, None, false),
    ];
    if updater != Updater::Reference {
        operations.extend([
            of("getAndAdd", Kind::GetAndAdd, 1, None, false),
            of("addAndGet", Kind::GetAndAdd, 1, None, true),
            of("getAndIncrement", Kind::GetAndAdd, 0, Some(1), false),
            of("getAndDecrement", Kind::GetAndAdd, 0, Some(-1), false),
            of("incrementAndGet", Kind::GetAndAdd, 0, Some(1), true),
            of("decrementAndGet", Kind::GetAndAdd, 0, Some(-1), true),
        ]);
    }
    operations
}

/// Pushes 1 or -1 of the type `value`.
fn push_one(code: &mut Code, value: &str, delta: i8) {
    match (value, delta) {
        ("J", 1) => code.push(Instruction::Lconst_1),
        ("J", _) => {
            code.push(Instruction::Lconst_1);
            code.push(Instruction::Lneg);
        }
        (_, 1) => code.push(Instruction::Iconst_1),
        _ => code.push(Instruction::Iconst_m1),
    }
}

fn throw_new(
    builder: &mut Builder,
    code: &mut Code,
    class: &str,
    message: Option<&str>,
) -> Result<(), FrontendError> {
    access::throw_new(builder, code, class, message)
}

/// The class `name` of the updaters of `updated`, whose reads and writes go into `cores`.
fn updater_class(
    name: &str,
    updated: &Updated,
    core_owner: &str,
    cores: &mut Builder,
    core_methods: &mut BTreeSet<&'static str>,
    caller: &str,
    interfaces: &FxHashSet<&str>,
) -> Result<ClassFile<'static>, FrontendError> {
    let Updated {
        updater,
        field,
        receiver,
    } = updated;
    let superclass = updater.class();
    let mut builder = Builder::final_class(name, superclass, &[])?;
    let mut code = Code::default();
    code.push(Instruction::Aload_0);
    builder.call_special(&mut code, superclass, "<init>", "()V")?;
    code.push(Instruction::Return);
    builder.method(MethodAccessFlags::PUBLIC, "<init>", "()V", Some((code, 1)))?;

    let is_reference = *updater == Updater::Reference;
    let value = field.descriptor.as_str();
    // What the public class's signature takes and returns, erased.
    let erased = if is_reference {
        OBJECT_DESCRIPTOR
    } else {
        value
    };
    // A field of `Object` takes every value, and the verifier takes an interface for `Object`.
    let checked = is_reference && value != OBJECT_DESCRIPTOR;
    let narrowed = checked && !interfaces.contains(constant_name(value));

    for operation in operations(*updater) {
        let mut parameters = vec![OBJECT_DESCRIPTOR.to_owned()];
        parameters.extend(std::iter::repeat_n(erased.to_owned(), operation.arguments));
        let result = match operation.kind {
            Kind::Set => "V",
            Kind::CompareAndSet => "Z",
            _ => erased,
        };
        let mut slots = Vec::new();
        let mut locals = 1;
        for parameter in &parameters {
            slots.push(locals);
            locals += words(parameter);
        }

        let mut code = Code::default();
        // The object is checked first.
        let mut refused = Code::default();
        if *receiver == field.declarer {
            throw_new(
                &mut builder,
                &mut refused,
                "java/lang/ClassCastException",
                None,
            )?;
        } else {
            refused.push(Instruction::Aload_1);
            builder.class_object(&mut refused, &descriptor_of(caller))?;
            builder.class_object(&mut refused, &descriptor_of(&field.declarer))?;
            builder.call_static(
                &mut refused,
                FIELD_UPDATERS,
                "protectedReceiver",
                &format!("({OBJECT_DESCRIPTOR}{CLASS_TYPE}{CLASS_TYPE}){THROWABLE}"),
            )?;
            refused.push(Instruction::Athrow);
        }
        code.push(Instruction::Aload_1);
        let class = builder.class(receiver)?;
        code.push(Instruction::Instanceof(class));
        code.guarded(Instruction::Ifne, refused);

        // Then the value to be stored, which is the last argument, and then the expected one,
        // which no field of a class holds unless it is of that class.
        if checked && operation.arguments > 0 {
            let class = builder.class(constant_name(value))?;
            let stored = slots[operation.arguments];
            let mut thrown = Code::default();
            throw_new(
                &mut builder,
                &mut thrown,
                "java/lang/ClassCastException",
                None,
            )?;
            let mut test = Code::default();
            test.push(load(OBJECT_DESCRIPTOR, stored));
            test.push(Instruction::Instanceof(class));
            test.guarded(Instruction::Ifne, thrown);
            code.push(load(OBJECT_DESCRIPTOR, stored));
            code.guarded(Instruction::Ifnull, test);
            if operation.arguments == 2 && narrowed {
                let mut test = Code::default();
                test.push(load(OBJECT_DESCRIPTOR, slots[1]));
                test.push(Instruction::Instanceof(class));
                test.guarded(
                    Instruction::Ifne,
                    Code(vec![Instruction::Iconst_0, Instruction::Ireturn]),
                );
                code.push(load(OBJECT_DESCRIPTOR, slots[1]));
                code.guarded(Instruction::Ifnull, test);
            }
        }

        let (core_descriptor, core_code, core_locals) = access::core(cores, field, operation.kind)?;
        let core_name = operation.kind.method_name();
        if core_methods.insert(core_name) {
            cores.method(
                MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
                core_name,
                &core_descriptor,
                Some((core_code, core_locals)),
            )?;
        }

        code.push(Instruction::Aload_1);
        let declarer = builder.class(&field.declarer)?;
        code.push(Instruction::Checkcast(declarer));
        for &slot in &slots[1..] {
            code.push(load(erased, slot));
            if narrowed {
                let class = builder.class(constant_name(value))?;
                code.push(Instruction::Checkcast(class));
            }
        }
        if let Some(delta) = operation.delta {
            push_one(&mut code, value, delta);
        }
        builder.call_static(&mut code, core_owner, core_name, &core_descriptor)?;
        if operation.new {
            match operation.delta {
                Some(delta) => push_one(&mut code, value, delta),
                None => code.push(load(value, slots[1])),
            }
            code.push(if value == "J" {
                Instruction::Ladd
            } else {
                Instruction::Iadd
            });
        }
        code.push(returns(result));
        builder.method(
            MethodAccessFlags::PUBLIC,
            operation.name,
            &joined(&parameters, result),
            Some((code, locals)),
        )?;
        // Each is a few instructions on the path that runs, behind a check of the updater that
        // keeps the size limits from taking it in.
        builder.request_inline()?;
    }
    Ok(builder.class)
}

struct Generator<'a, 'f> {
    fields: &'a Fields<'f>,
    /// The updater class of each field, by the class that uses it for a protected one.
    updaters: BTreeMap<(Updated, String), String>,
}

impl Generator<'_, '_> {
    /// The class of `updated` as `caller` gets it.
    fn name(&self, updated: &Updated, caller: &str) -> &str {
        &self.updaters[&key(updated.clone(), caller)]
    }

    /// The code that answers for `candidate`. It ends the method.
    fn give(
        &self,
        builder: &mut Builder,
        class: &str,
        candidate: &Candidate,
        query: &Query,
    ) -> Result<Code, FrontendError> {
        let mut code = Code::default();
        match answer(self.fields, class, candidate, query) {
            Made::Inaccessible(message) => {
                code.push(builder.text(&message)?);
                builder.call_static(
                    &mut code,
                    FIELD_UPDATERS,
                    "inaccessible",
                    &format!("({STRING_TYPE}){THROWABLE}"),
                )?;
                code.push(Instruction::Athrow);
            }
            made => {
                // The value class of a reference updater is compared before anything about the
                // field's type.
                if query.updater == Updater::Reference {
                    let mut mismatch = Code::default();
                    throw_new(builder, &mut mismatch, "java/lang/ClassCastException", None)?;
                    match &query.value {
                        Some(value) if *value != candidate.field.descriptor => return Ok(mismatch),
                        Some(_) => {}
                        None => {
                            code.push(Instruction::Aload_1);
                            builder.class_object(&mut code, &candidate.field.descriptor)?;
                            code.guarded(Instruction::If_acmpeq, mismatch);
                        }
                    }
                }
                match made {
                    Made::Updater(updated) => {
                        let name = self.name(&updated, &query.caller);
                        let class = builder.class(name)?;
                        code.push(Instruction::New(class));
                        code.push(Instruction::Dup);
                        builder.call_special(&mut code, name, "<init>", "()V")?;
                        code.push(Instruction::Areturn);
                    }
                    Made::IllegalArgument(message) => throw_new(
                        builder,
                        &mut code,
                        "java/lang/IllegalArgumentException",
                        message,
                    )?,
                    Made::Inaccessible(_) => unreachable!("matched above"),
                }
            }
        }
        Ok(code)
    }

    /// The part of a `find` that answers for one class. It ends the method.
    fn search(
        &self,
        builder: &mut Builder,
        candidates: &Candidates,
        query: &Query,
    ) -> Result<Code, FrontendError> {
        let name_slot = if query.updater == Updater::Reference {
            2
        } else {
            1
        };
        let mut code = Code::default();
        // Runs `case` if `name` is the argument, which a constant name is.
        let named = |builder: &mut Builder,
                     code: &mut Code,
                     name: &str,
                     case: Code|
         -> Result<(), FrontendError> {
            if query.name.is_some() {
                code.0.extend(case.0);
                return Ok(());
            }
            code.push(load(OBJECT_DESCRIPTOR, name_slot));
            code.push(builder.text(name)?);
            let equals =
                builder.method_ref("java/lang/String", "equals", "(Ljava/lang/Object;)Z", false)?;
            code.push(Instruction::Invokevirtual(equals));
            code.when(case);
            Ok(())
        };
        for candidate in &candidates.fields {
            let case = self.give(builder, &candidates.class, candidate, query)?;
            named(builder, &mut code, &candidate.field.name, case)?;
        }
        for member in &candidates.lacking {
            let mut case = Code::default();
            builder.class_object(&mut case, &descriptor_of(&candidates.class))?;
            case.push(load(OBJECT_DESCRIPTOR, name_slot));
            case.push(builder.text(&candidates.class.replace('/', "."))?);
            builder.call_static(
                &mut case,
                VAR_HANDLES,
                "lacking",
                &format!("({CLASS_TYPE}{STRING_TYPE}{STRING_TYPE}){THROWABLE}"),
            )?;
            case.push(Instruction::Athrow);
            named(builder, &mut code, member.name, case)?;
        }
        // A constant name that was found has already ended the method.
        let found = query.name.is_some()
            && !(candidates.fields.is_empty() && candidates.lacking.is_empty());
        if !found {
            code.push(load(OBJECT_DESCRIPTOR, name_slot));
            builder.call_static(
                &mut code,
                FIELD_UPDATERS,
                "absent",
                &format!("({STRING_TYPE}){THROWABLE}"),
            )?;
            code.push(Instruction::Athrow);
        }
        Ok(code)
    }

    /// The class `name` whose `find` answers `query` from `candidates`.
    fn find_classes(
        &self,
        name: &str,
        query: &Query,
        candidates: &[Candidates],
    ) -> Result<Vec<ClassFile<'static>>, FrontendError> {
        let reference = query.updater == Updater::Reference;
        let (parameters, name_slot) = if reference { (3, 2) } else { (2, 1) };
        let descriptor = query.updater.descriptor();
        let dispatch = Dispatch {
            name,
            descriptor: &descriptor,
            parameters,
            class_slot: 0,
        };
        let mut builder = Builder::final_class(name, OBJECT, &[])?;
        let mut code = Code::default();
        // Constants are never null.
        if query.class.is_none() || query.name.is_none() {
            code.push(Instruction::Aload_0);
            code.push(load(OBJECT_DESCRIPTOR, name_slot));
            builder.call_static(
                &mut code,
                FIELD_UPDATERS,
                "arguments",
                &format!("({CLASS_TYPE}{STRING_TYPE})V"),
            )?;
        }
        if query.class.is_some() {
            code.0
                .extend(self.search(&mut builder, &candidates[0], query)?.0);
            return Ok(vec![dispatch.finish(builder, code)?]);
        }
        let classes: Vec<&str> = candidates.iter().map(|c| c.class.as_str()).collect();
        dispatch.classes(
            builder,
            code,
            &classes,
            |builder, i| self.search(builder, &candidates[i], query),
            |builder, code| {
                // A class of the JDK that none of these is may have the field.
                code.push(Instruction::Aload_0);
                code.push(load(OBJECT_DESCRIPTOR, name_slot));
                builder.call_static(
                    code,
                    VAR_HANDLES,
                    "unlisted",
                    &format!("({CLASS_TYPE}{STRING_TYPE})V"),
                )?;
                code.push(load(OBJECT_DESCRIPTOR, name_slot));
                builder.call_static(
                    code,
                    FIELD_UPDATERS,
                    "absent",
                    &format!("({STRING_TYPE}){THROWABLE}"),
                )?;
                code.push(Instruction::Athrow);
                Ok(())
            },
        )
    }
}

/// What tells updater classes apart. Only the message of a protected field's refusal names the
/// class that asked.
fn key(updated: Updated, caller: &str) -> (Updated, String) {
    let caller = if updated.receiver == updated.field.declarer {
        String::new()
    } else {
        caller.to_owned()
    };
    (updated, caller)
}

pub(super) fn generate(
    fields: &Fields<'_>,
    program: &BTreeSet<String>,
    interfaces: &FxHashSet<&str>,
    finds: Vec<(Site, Query)>,
) -> Result<UpdaterPlan, FrontendError> {
    let mut queries: BTreeMap<Query, Vec<Candidates>> = BTreeMap::new();
    for (_, query) in &finds {
        if queries.contains_key(query) {
            continue;
        }
        let classes: Vec<&str> = match &query.class {
            Some(class) => vec![class.as_str()],
            None => program.iter().map(String::as_str).collect(),
        };
        let candidates = classes
            .into_iter()
            .map(|class| Candidates::of(fields, class, query))
            .filter(|c| query.class.is_some() || !c.fields.is_empty())
            .collect();
        queries.insert(query.clone(), candidates);
    }

    let mut updated = BTreeSet::new();
    for (query, candidates) in &queries {
        for candidates in candidates {
            for candidate in &candidates.fields {
                let other = query
                    .value
                    .as_ref()
                    .is_some_and(|value| *value != candidate.field.descriptor);
                if !other
                    && let Made::Updater(made) = answer(fields, &candidates.class, candidate, query)
                {
                    updated.insert(key(made, &query.caller));
                }
            }
        }
    }

    let mut plan = UpdaterPlan::default();
    let mut generator = Generator {
        fields,
        updaters: BTreeMap::new(),
    };
    let mut cores: BTreeMap<Field, (String, Builder, BTreeSet<&'static str>)> = BTreeMap::new();
    for (i, (made, caller)) in updated.into_iter().enumerate() {
        if !cores.contains_key(&made.field) {
            let name = format!("{FIELD_PREFIX}{}", cores.len());
            let builder = Builder::final_class(&name, OBJECT, &[])?;
            cores.insert(made.field.clone(), (name, builder, BTreeSet::new()));
        }
        let (core_owner, core, methods) =
            cores.get_mut(&made.field).expect("the class was just made");
        let name = format!("{UPDATER_PREFIX}{i}");
        plan.classes.push(updater_class(
            &name, &made, core_owner, core, methods, &caller, interfaces,
        )?);
        generator.updaters.insert((made, caller), name);
    }
    plan.classes
        .extend(cores.into_values().map(|(_, builder, _)| builder.class));

    let mut owners = BTreeMap::new();
    for (i, (query, candidates)) in queries.iter().enumerate() {
        let prefix = if query.is_constant() {
            LOOKUP_PREFIX
        } else {
            SEARCH_PREFIX
        };
        let name = format!("{prefix}{i}");
        plan.classes
            .extend(generator.find_classes(&name, query, candidates)?);
        owners.insert(query.clone(), name);
    }
    for (site, query) in finds {
        // A field of the JDK that the library lacks, which the constants name.
        let lacking = (query.class.is_some() && query.name.is_some())
            .then(|| queries[&query].first())
            .flatten()
            .filter(|c| c.fields.is_empty())
            .and_then(|c| c.lacking.first().map(|member| (&c.class, member)));
        let find = match lacking {
            Some((declarer, member)) => Find::Lacking {
                owner: declarer.clone(),
                name: member.name.to_owned(),
                descriptor: member.descriptor.to_owned(),
                is_static: member.is_static,
            },
            None => Find::Call(owners[&query].clone()),
        };
        plan.finds.insert(site, find);
    }
    Ok(plan)
}
