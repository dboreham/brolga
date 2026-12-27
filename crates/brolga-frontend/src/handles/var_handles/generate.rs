//! The generated classes: one of handles for each field a lookup can give, one of the reads and
//! writes of each field, an interface for each mode and type that an access goes through, and one
//! for each lookup's search.

use std::collections::{BTreeMap, BTreeSet};

use ristretto_classfile::{
    ClassAccessFlags, ClassFile, MethodAccessFlags, attributes::Instruction,
};

use super::{
    Access, AccessSite, Answer, FIELD_DESCRIPTOR, Field, Fields, Find, GENERATED_FIND,
    GENERATED_FIND_DESCRIPTOR, Held, LOOKUP_PREFIX, Query, SEARCH_PREFIX, Scan, Target, VAR_HANDLE,
    VarPlan, View,
    access::{self, Adapter},
    arrays::{self, ARRAY_HANDLE, PRIMITIVES},
    views::{BUFFER_VIEW, BUFFER_VIEWS, BYTE_VIEW, BYTE_VIEWS, MAKE, MAKE_DESCRIPTOR},
};
use crate::{
    FrontendError,
    handles::{
        EXACT_HANDLES_QUERY_CLASS, EXACT_HANDLES_QUERY_METHOD, Missing,
        assembler::{Builder, Code, descriptor_of, load, split, words},
        encoded,
        lookup_tests::{by_lookup, when_one_of},
        missing_members,
    },
    hierarchy::Visibility,
};

const OBJECT: &str = "java/lang/Object";
const VAR_HANDLES: &str = "brolga/internal/VarHandles";
const HANDLE_PREFIX: &str = "brolga/internal/VarHandle$";
const FIELD_PREFIX: &str = "brolga/internal/VarField$";
const INTERFACE_PREFIX: &str = "brolga/internal/Access$";
const REFUSAL_PREFIX: &str = "brolga/internal/Refusal$";
/// How many constants a class of a search takes before the rest of it goes into another. A class
/// file holds 65,535, and one more class to search adds far fewer than are left.
const FULL: usize = 30_000;
/// The method of every refusal class.
pub(crate) const REFUSE: &str = "refuse";
const CONSTRUCTOR: &str = "(Ljava/lang/Class;Ljava/lang/Class;ZZ)V";
const VIEW_CONSTRUCTOR: &str = "(Ljava/lang/Class;Z)V";
const VIEW_FACTORY: &str = "brolga/internal/ByteViewFactory";
const BUFFER_FACTORY: &str = "brolga/internal/ByteBufferViewFactory";
const ARRAY_FACTORY: &str = "brolga/internal/ArrayHandleFactory";
const ELEMENTS_PREFIX: &str = "brolga/internal/VarElements$";

/// Which factories of handles of arrays the program calls.
#[derive(Debug, Clone, Copy)]
pub(super) struct Factories {
    pub(super) views: bool,
    pub(super) buffers: bool,
    pub(super) arrays: bool,
}

/// Whether `target` is the elements of a reference type that the build knows. Only accesses of a
/// handle in a `static final` field run its code, so it has no handles of its own.
fn known_references(target: &Target) -> bool {
    matches!(target, Target::Element(Some(of)) if !PRIMITIVES.contains(&of.as_str()))
}

/// A generated class and the methods it has so far.
struct Made {
    name: String,
    builder: Builder,
    methods: BTreeSet<(String, String)>,
}

impl Made {
    fn new(name: String, superclass: &str, interfaces: &[&str]) -> Result<Self, FrontendError> {
        Ok(Self {
            builder: Builder::final_class(&name, superclass, interfaces)?,
            name,
            methods: BTreeSet::new(),
        })
    }

    /// Declares the method that reads or writes the variable of `target` for `mode`, when the
    /// class of the handle is where it is.
    fn add_core(&mut self, target: &Target, mode: &str) -> Result<(), FrontendError> {
        let kind = access::kind(mode).expect("the site is an access");
        let (descriptor, code, locals) = match target {
            Target::Element(_) => access::element_core(&mut self.builder, target, kind)?,
            Target::BufferView(_) if !access::is_plain(mode) => {
                access::ordered_core(&mut self.builder, target, kind)?
            }
            _ => return Ok(()),
        };
        self.add(
            &access::core_name(mode, target),
            &descriptor,
            (code, locals),
        )
    }

    /// Declares the static method `name` unless the class has it.
    fn add(
        &mut self,
        name: &str,
        descriptor: &str,
        body: (Code, u16),
    ) -> Result<(), FrontendError> {
        if self
            .methods
            .insert((name.to_owned(), descriptor.to_owned()))
        {
            self.builder.method(
                MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
                name,
                descriptor,
                Some(body),
            )?;
        }
        Ok(())
    }
}

struct Generator<'a, 'f> {
    fields: &'a Fields<'f>,
    handles: BTreeMap<Target, Made>,
    cores: BTreeMap<Field, Made>,
}

impl Generator<'_, '_> {
    /// The method that a site with `site` as its descriptor calls for `mode` of `target`, by
    /// class and name, made if it is not there yet.
    fn access(
        &mut self,
        target: &Target,
        mode: &str,
        site: &str,
        exact: bool,
    ) -> Result<(String, String), FrontendError> {
        let core_owner = match target {
            Target::Field { field, .. } => match self.cores.get(field) {
                Some(made) => made.name.clone(),
                None => {
                    let name = format!("{FIELD_PREFIX}{}", self.cores.len());
                    let made = Made::new(name.clone(), OBJECT, &[])?;
                    self.cores.insert(field.clone(), made);
                    name
                }
            },
            // The library has the methods that read and write a view.
            Target::View(_) => BYTE_VIEWS.to_owned(),
            Target::BufferView(_) if access::is_plain(mode) => BUFFER_VIEWS.to_owned(),
            Target::BufferView(_) | Target::Element(_) => self.handles[target].name.clone(),
        };
        let handle = self
            .handles
            .get_mut(target)
            .expect("every target has a class of handles");
        let (adapter, body) = access::adapter(
            &mut handle.builder,
            &self.fields.classes,
            target,
            &core_owner,
            mode,
            site,
            exact,
        )?;
        let kind = access::kind(mode).expect("the site is an access");
        if let Target::Field { field, .. } = target
            && !matches!(adapter, Adapter::Throws(_))
        {
            let core = self.cores.get_mut(field).expect("the class was just made");
            let (descriptor, code, locals) = access::core(&mut core.builder, field, kind)?;
            core.add(kind.method_name(), &descriptor, (code, locals))?;
        }
        if !matches!(adapter, Adapter::Throws(_)) {
            handle.add_core(target, mode)?;
        }
        Ok(match adapter {
            Adapter::Core => (core_owner, access::core_name(mode, target)),
            Adapter::Converts(name) | Adapter::Throws(name) => {
                if let Some(body) = body {
                    handle.add(&name, site, body)?;
                }
                (handle.name.clone(), name)
            }
        })
    }
}

impl Generator<'_, '_> {
    /// The body of the access interface's method of `mode` and `descriptor` for the handles of
    /// reference arrays, whose element type only the run knows.
    fn any_element_method(
        &mut self,
        target: &Target,
        mode: &str,
        descriptor: &str,
    ) -> Result<(Code, u16), FrontendError> {
        let kind = access::kind(mode).expect("the site is an access");
        let made = self
            .handles
            .get_mut(target)
            .expect("every target has a class of handles");
        made.add_core(target, mode)?;
        let (parameters, result) = split(descriptor);
        let taking = format!("({FIELD_DESCRIPTOR}{}){result}", parameters.concat());
        let body = access::any_element_adapter(
            &mut made.builder,
            &self.fields.classes,
            target,
            &made.name,
            mode,
            descriptor,
        )?;
        made.add(kind.method_name(), &taking, body)?;

        let mut code = Code::default();
        code.push(Instruction::Aload_0);
        let mut slot = 1;
        for parameter in &parameters {
            code.push(load(parameter, slot));
            slot += words(parameter);
        }
        made.builder
            .call_static(&mut code, &made.name, kind.method_name(), &taking)?;
        code.push(crate::handles::assembler::returns(&result));
        Ok((code, slot))
    }
}

/// The method of the access interfaces of `mode`.
fn interface_method_name(mode: &str) -> String {
    format!("access${mode}")
}

fn interface_name(mode: &str, descriptor: &str) -> String {
    format!("{INTERFACE_PREFIX}{mode}${}", encoded(descriptor))
}

fn interface_class(
    name: &str,
    method: &str,
    descriptor: &str,
) -> Result<ClassFile<'static>, FrontendError> {
    let mut builder = Builder::new(
        name,
        OBJECT,
        &[],
        ClassAccessFlags::PUBLIC | ClassAccessFlags::INTERFACE | ClassAccessFlags::ABSTRACT,
    )?;
    builder.method(
        MethodAccessFlags::PUBLIC | MethodAccessFlags::ABSTRACT,
        method,
        descriptor,
        None,
    )?;
    Ok(builder.class)
}

fn refusal_name(mode: &str, descriptor: &str) -> String {
    format!("{REFUSAL_PREFIX}{mode}${}", encoded(descriptor))
}

/// The class whose method takes the handle before the site's arguments and throws what an access
/// of `mode` with `descriptor` throws on a handle that cannot serve it.
fn refusal_class(mode: &str, descriptor: &str) -> Result<ClassFile<'static>, FrontendError> {
    let mut builder = Builder::final_class(&refusal_name(mode, descriptor), OBJECT, &[])?;
    let (parameters, result) = split(descriptor);
    let mut code = Code::default();
    code.push(Instruction::Aload_0);
    code.push(builder.text(mode)?);
    builder.method_type(&mut code, descriptor)?;
    builder.call_static(
        &mut code,
        VAR_HANDLES,
        "refusedAccess",
        "(Ljava/lang/invoke/VarHandle;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/Throwable;",
    )?;
    code.push(Instruction::Athrow);
    let locals = 1 + parameters.iter().map(|p| words(p)).sum::<u16>();
    let taking = format!("({FIELD_DESCRIPTOR}{}){result}", parameters.concat());
    builder.method(
        MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
        REFUSE,
        &taking,
        Some((code, locals)),
    )?;
    Ok(builder.class)
}

/// The class of handles of `target`, with its constructor and `__jrtWith`.
fn handle_class(name: String, target: &Target, interfaces: &[&str]) -> Result<Made, FrontendError> {
    let superclass = match target {
        Target::Field { .. } => VAR_HANDLE,
        Target::View(_) => BYTE_VIEW,
        Target::BufferView(_) => BUFFER_VIEW,
        Target::Element(_) => ARRAY_HANDLE,
    };
    let mut made = Made::new(name, superclass, interfaces)?;
    let name = made.name.clone();
    let builder = &mut made.builder;

    let mut code = Code::default();
    code.push(Instruction::Aload_0);
    if let Target::Element(element) = target {
        // The array class is what differs between the handles of reference arrays.
        match element {
            Some(_) => builder.class_object(&mut code, &target.coordinates()[0])?,
            None => code.push(Instruction::Aload_1),
        }
    } else {
        builder.class_object(&mut code, target.value())?;
    }
    // The handles of reference arrays take their array class before the exact behavior.
    let taken = u8::from(matches!(target, Target::Element(None)));
    let takes = if taken == 1 {
        "(Ljava/lang/Class;Z)V"
    } else {
        "(Z)V"
    };
    let constructor = match target {
        Target::Field { field, coordinate } => {
            match coordinate {
                Some(coordinate) => builder.class_object(&mut code, &descriptor_of(coordinate))?,
                None => code.push(Instruction::Aconst_null),
            }
            code.push(if field.is_final {
                Instruction::Iconst_1
            } else {
                Instruction::Iconst_0
            });
            CONSTRUCTOR
        }
        Target::View(_) | Target::BufferView(_) | Target::Element(_) => VIEW_CONSTRUCTOR,
    };
    code.push(Instruction::Iload(1 + taken));
    builder.call_special(&mut code, superclass, "<init>", constructor)?;
    code.push(Instruction::Return);
    let locals = 2 + u16::from(taken);
    builder.method(
        MethodAccessFlags::PUBLIC,
        "<init>",
        takes,
        Some((code, locals)),
    )?;

    let mut code = Code::default();
    let class = builder.class(&name)?;
    code.push(Instruction::New(class));
    code.push(Instruction::Dup);
    if taken == 1 {
        code.push(Instruction::Aload_0);
        let source = builder.method_ref(VAR_HANDLE, "__jrtSource", "()Ljava/lang/Class;", false)?;
        code.push(Instruction::Invokevirtual(source));
    }
    code.push(Instruction::Iload_1);
    builder.call_special(&mut code, &name, "<init>", takes)?;
    code.push(Instruction::Areturn);
    builder.method(
        MethodAccessFlags::PROTECTED,
        "__jrtWith",
        "(Z)Ljava/lang/invoke/VarHandle;",
        Some((code, 2)),
    )?;
    Ok(made)
}

/// The class that makes a handle of the view that a component type and a byte order name.
fn view_factory(
    handles: &BTreeMap<Target, Made>,
    factory: &str,
    target: fn(View) -> Target,
) -> Result<ClassFile<'static>, FrontendError> {
    let mut builder = Builder::final_class(factory, OBJECT, &[])?;
    let mut code = Code::default();
    for view in View::all() {
        let name = &handles[&target(view)].name;
        let mut new = Code::default();
        let class = builder.class(name)?;
        new.push(Instruction::New(class));
        new.push(Instruction::Dup);
        new.push(Instruction::Iconst_0);
        builder.call_special(&mut new, name, "<init>", "(Z)V")?;
        new.push(Instruction::Areturn);
        let mut typed = Code::default();
        typed.push(Instruction::Iload_1);
        if view.big_endian {
            typed.when(new);
        } else {
            typed.guarded(Instruction::Ifne, new);
        }
        code.push(Instruction::Aload_0);
        builder.class_object(&mut code, view.descriptor())?;
        code.when_same(typed);
    }
    // The library passes one of the six types.
    code.push(Instruction::Aconst_null);
    code.push(Instruction::Areturn);
    builder.method(
        MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
        MAKE,
        MAKE_DESCRIPTOR,
        Some((code, 2)),
    )?;
    Ok(builder.class)
}

/// The class that makes a handle of the elements of an array class.
fn array_factory(handles: &BTreeMap<Target, Made>) -> Result<ClassFile<'static>, FrontendError> {
    let mut builder = Builder::final_class(ARRAY_FACTORY, OBJECT, &[])?;
    let mut code = Code::default();
    for primitive in PRIMITIVES {
        let target = Target::Element(Some(primitive.to_owned()));
        let name = &handles[&target].name;
        let mut new = Code::default();
        let class = builder.class(name)?;
        new.push(Instruction::New(class));
        new.push(Instruction::Dup);
        new.push(Instruction::Iconst_0);
        builder.call_special(&mut new, name, "<init>", "(Z)V")?;
        new.push(Instruction::Areturn);
        code.push(Instruction::Aload_0);
        builder.class_object(&mut code, &target.coordinates()[0])?;
        code.when_same(new);
    }
    let name = &handles[&Target::Element(None)].name;
    let class = builder.class(name)?;
    code.push(Instruction::New(class));
    code.push(Instruction::Dup);
    code.push(Instruction::Aload_0);
    code.push(Instruction::Iconst_0);
    builder.call_special(&mut code, name, "<init>", "(Ljava/lang/Class;Z)V")?;
    code.push(Instruction::Areturn);
    builder.method(
        MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
        MAKE,
        arrays::MAKE_DESCRIPTOR,
        Some((code, 1)),
    )?;
    Ok(builder.class)
}

/// The method of an access interface with `descriptor`, in the class of `target`'s handles:
/// the exact one for an exact handle, and the other for one that is not.
fn interface_method(
    builder: &mut Builder,
    descriptor: &str,
    plain: &(String, String),
    exact: &(String, String),
) -> Result<(Code, u16), FrontendError> {
    let (parameters, result) = split(descriptor);
    let call = |builder: &mut Builder, (owner, name): &(String, String)| {
        let mut code = Code::default();
        let mut slot = 1;
        for parameter in &parameters {
            code.push(load(parameter, slot));
            slot += words(parameter);
        }
        builder.call_static(&mut code, owner, name, descriptor)?;
        code.push(crate::handles::assembler::returns(&result));
        Ok::<_, FrontendError>(code)
    };
    let mut code = Code::default();
    if plain != exact {
        let mut possible = Code::default();
        possible.push(Instruction::Aload_0);
        let method = builder.method_ref(VAR_HANDLE, "hasInvokeExactBehavior", "()Z", false)?;
        possible.push(Instruction::Invokevirtual(method));
        possible.when(call(builder, exact)?);
        builder.call_static(
            &mut code,
            EXACT_HANDLES_QUERY_CLASS,
            EXACT_HANDLES_QUERY_METHOD,
            "()Z",
        )?;
        code.when(possible);
    }
    code.0.extend(call(builder, plain)?.0);
    let locals = 1 + parameters.iter().map(|p| words(p)).sum::<u16>();
    Ok((code, locals))
}

/// The candidates of a search on one class.
struct Candidates {
    class: String,
    fields: Vec<(Field, Visibility)>,
    /// JDK fields of the class and its supertypes that the library lacks and the search takes.
    lacking: Vec<(String, Missing)>,
}

impl Candidates {
    fn of(fields: &Fields<'_>, class: &str, query: &Query) -> Self {
        let present = fields.of(class);
        let mut lacking = Vec::new();
        let mut seen = BTreeSet::new();
        for declarer in fields.classes.search_order(class) {
            for &member in missing_members(&declarer) {
                if !member.descriptor.starts_with('(')
                    && query.takes(member.name, member.descriptor)
                    && !present
                        .iter()
                        .any(|(f, _)| f.name == member.name && f.descriptor == member.descriptor)
                    && seen.insert((member.name, member.descriptor))
                {
                    lacking.push((declarer.clone(), member));
                }
            }
        }
        Self {
            class: class.to_owned(),
            fields: present
                .into_iter()
                .filter(|(f, _)| query.takes(&f.name, &f.descriptor))
                .collect(),
            lacking,
        }
    }

    /// The handles a search of these can return.
    fn targets<'a>(&'a self, fields: &'a Fields<'_>, is_static: bool) -> Vec<Target> {
        let mut targets = Vec::new();
        for (field, visibility) in &self.fields {
            if field.is_static != is_static {
                continue;
            }
            for lookup in &fields.lookup_classes {
                if let Answer::Given(target) =
                    fields.answer(&self.class, field, *visibility, lookup)
                {
                    targets.push(target);
                    // Only a protected field's handle depends on who asks.
                    if *visibility != Visibility::Protected {
                        break;
                    }
                }
            }
        }
        targets
    }
}

fn throw_glue(
    builder: &mut Builder,
    code: &mut Code,
    method: &str,
    descriptor: &str,
) -> Result<(), FrontendError> {
    builder.call_static(code, VAR_HANDLES, method, descriptor)?;
    code.push(Instruction::Athrow);
    Ok(())
}

const LOOKUP_TYPE: &str = "Ljava/lang/invoke/MethodHandles$Lookup;";
const CLASS_TYPE: &str = "Ljava/lang/Class;";
const STRING_TYPE: &str = "Ljava/lang/String;";
const THROWABLE: &str = "Ljava/lang/Throwable;";

impl Generator<'_, '_> {
    /// What the search does for a lookup that gets `answer` for `field`: a new handle or a
    /// refusal, each of which ends the method.
    fn give(
        &self,
        builder: &mut Builder,
        field: &Field,
        answer: Answer,
    ) -> Result<Code, FrontendError> {
        let mut code = Code::default();
        match answer {
            Answer::Given(target) => {
                let name = &self.handles[&target].name;
                let class = builder.class(name)?;
                code.push(Instruction::New(class));
                code.push(Instruction::Dup);
                code.push(Instruction::Iconst_0);
                builder.call_special(&mut code, name, "<init>", "(Z)V")?;
                code.push(Instruction::Areturn);
            }
            Answer::Refused(why) => {
                code.push(builder.text(why)?);
                builder.class_object(&mut code, &descriptor_of(&field.declarer))?;
                code.push(Instruction::Aload_2);
                code.push(Instruction::Aload_3);
                code.push(if field.is_static {
                    Instruction::Iconst_1
                } else {
                    Instruction::Iconst_0
                });
                code.push(Instruction::Aload_0);
                let descriptor = format!(
                    "({STRING_TYPE}{CLASS_TYPE}{STRING_TYPE}{CLASS_TYPE}Z{LOOKUP_TYPE}){THROWABLE}"
                );
                throw_glue(builder, &mut code, "refused", &descriptor)?;
            }
        }
        Ok(code)
    }

    /// The part of a search that answers for one class. It ends the method.
    fn search(
        &self,
        builder: &mut Builder,
        candidates: &Candidates,
        query: &Query,
    ) -> Result<Code, FrontendError> {
        let mut code = Code::default();
        let (visible, hidden): (Vec<&str>, Vec<&str>) =
            (self.fields.lookup_classes.iter().map(String::as_str)).partition(|lookup| {
                self.fields
                    .classes
                    .class_accessible(&candidates.class, lookup)
            });
        if !hidden.is_empty() {
            let mut body = Code::default();
            body.push(Instruction::Aload_1);
            body.push(Instruction::Aload_0);
            body.push(Instruction::Invokestatic(builder.method_ref(
                "brolga/internal/Lookups",
                "hidden",
                &format!("({CLASS_TYPE}{LOOKUP_TYPE}){THROWABLE}"),
                false,
            )?));
            body.push(Instruction::Athrow);
            when_one_of(builder, &mut code, &hidden, &visible, body)?;
            // Nobody gets past that.
            if visible.is_empty() {
                return Ok(code);
            }
        }

        // Runs `case` if the name and type are the arguments'.
        let matching = |builder: &mut Builder,
                        code: &mut Code,
                        name: &str,
                        descriptor: &str,
                        case: Code|
         -> Result<(), FrontendError> {
            let mut typed = Code::default();
            typed.push(Instruction::Aload_3);
            builder.class_object(&mut typed, descriptor)?;
            typed.when_same(case);
            code.push(Instruction::Aload_2);
            code.push(builder.text(name)?);
            let equals =
                builder.method_ref("java/lang/String", "equals", "(Ljava/lang/Object;)Z", false)?;
            code.push(Instruction::Invokevirtual(equals));
            code.when(typed);
            Ok(())
        };

        for (field, visibility) in &candidates.fields {
            let mut case = Code::default();
            if field.is_static != query.is_static {
                builder.class_object(&mut case, &descriptor_of(&field.declarer))?;
                case.push(Instruction::Aload_2);
                case.push(Instruction::Aload_3);
                case.push(if field.is_static {
                    Instruction::Iconst_1
                } else {
                    Instruction::Iconst_0
                });
                case.push(Instruction::Aload_0);
                let descriptor =
                    format!("({CLASS_TYPE}{STRING_TYPE}{CLASS_TYPE}Z{LOOKUP_TYPE}){THROWABLE}");
                throw_glue(builder, &mut case, "otherKind", &descriptor)?;
            } else {
                let mut answers: Vec<(Answer, Vec<&str>)> = Vec::new();
                for &lookup in &visible {
                    let answer =
                        (self.fields).answer(&candidates.class, field, *visibility, lookup);
                    match answers.iter_mut().find(|(a, _)| *a == answer) {
                        Some((_, lookups)) => lookups.push(lookup),
                        None => answers.push((answer, vec![lookup])),
                    }
                }
                let mut cases = Vec::new();
                for (answer, lookups) in answers {
                    cases.push((lookups, self.give(builder, field, answer)?));
                }
                if cases.is_empty() {
                    // Without a `lookup()` call no lookup exists, and the arguments' check throws.
                    case.push(Instruction::Aconst_null);
                    case.push(Instruction::Areturn);
                } else {
                    by_lookup(builder, &mut case, cases)?;
                }
            }
            matching(builder, &mut code, &field.name, &field.descriptor, case)?;
        }
        for (declarer, member) in &candidates.lacking {
            let mut case = Code::default();
            case.push(Instruction::Aload_1);
            case.push(Instruction::Aload_2);
            case.push(builder.text(&declarer.replace('/', "."))?);
            let descriptor = format!("({CLASS_TYPE}{STRING_TYPE}{STRING_TYPE}){THROWABLE}");
            throw_glue(builder, &mut case, "lacking", &descriptor)?;
            matching(builder, &mut code, member.name, member.descriptor, case)?;
        }
        Ok(code)
    }

    /// Ends a search that found no field.
    fn absent(
        builder: &mut Builder,
        code: &mut Code,
        is_static: bool,
    ) -> Result<(), FrontendError> {
        code.push(Instruction::Aload_1);
        code.push(Instruction::Aload_2);
        code.push(Instruction::Aload_3);
        code.push(if is_static {
            Instruction::Iconst_1
        } else {
            Instruction::Iconst_0
        });
        let descriptor = format!("({CLASS_TYPE}{STRING_TYPE}{CLASS_TYPE}Z){THROWABLE}");
        throw_glue(builder, code, "absent", &descriptor)
    }

    /// The class `name` whose `find` searches `candidates`, choosing among them by the class
    /// argument when the query names none. A class file holds only so many constants, so a long
    /// list goes on in further classes, each of which the `find` before it ends in.
    fn search_classes(
        &self,
        name: &str,
        query: &Query,
        candidates: &[Candidates],
    ) -> Result<Vec<ClassFile<'static>>, FrontendError> {
        let mut builder = Builder::final_class(name, OBJECT, &[])?;
        let mut code = Code::default();
        for slot in 0..4 {
            code.push(Instruction::Aload(slot));
        }
        builder.call_static(
            &mut code,
            VAR_HANDLES,
            "arguments",
            &format!("({LOOKUP_TYPE}{CLASS_TYPE}{STRING_TYPE}{CLASS_TYPE})V"),
        )?;
        let dispatch = Dispatch {
            name,
            descriptor: GENERATED_FIND_DESCRIPTOR,
            parameters: 4,
            class_slot: 1,
        };
        if query.class.is_some() {
            let candidates = &candidates[0];
            code.0
                .extend(self.search(&mut builder, candidates, query)?.0);
            Self::absent(&mut builder, &mut code, query.is_static)?;
            return Ok(vec![dispatch.finish(builder, code)?]);
        }
        let classes: Vec<&str> = candidates.iter().map(|c| c.class.as_str()).collect();
        dispatch.classes(
            builder,
            code,
            &classes,
            |builder, i| {
                let mut body = self.search(builder, &candidates[i], query)?;
                Self::absent(builder, &mut body, query.is_static)?;
                Ok(body)
            },
            |builder, code| {
                // A class of the JDK that none of these is may have the field.
                code.push(Instruction::Aload_1);
                code.push(Instruction::Aload_2);
                builder.call_static(
                    code,
                    VAR_HANDLES,
                    "unlisted",
                    &format!("({CLASS_TYPE}{STRING_TYPE})V"),
                )?;
                Self::absent(builder, code, query.is_static)
            },
        )
    }
}

/// A generated `find` method, of reference arguments alone, in a class of its own.
pub(in crate::handles) struct Dispatch<'a> {
    pub(in crate::handles) name: &'a str,
    pub(in crate::handles) descriptor: &'a str,
    pub(in crate::handles) parameters: u8,
    /// The slot of the class to search.
    pub(in crate::handles) class_slot: u8,
}

impl Dispatch<'_> {
    fn add(&self, builder: &mut Builder, method: &str, code: Code) -> Result<(), FrontendError> {
        builder.method(
            MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
            method,
            self.descriptor,
            Some((code, u16::from(self.parameters))),
        )
    }

    fn call(
        &self,
        builder: &mut Builder,
        owner: &str,
        method: &str,
    ) -> Result<Code, FrontendError> {
        let mut call = Code::default();
        for slot in 0..self.parameters {
            call.push(Instruction::Aload(slot));
        }
        builder.call_static(&mut call, owner, method, self.descriptor)?;
        call.push(Instruction::Areturn);
        Ok(call)
    }

    /// The class whose `find` is `code`.
    pub(in crate::handles) fn finish(
        &self,
        mut builder: Builder,
        code: Code,
    ) -> Result<ClassFile<'static>, FrontendError> {
        self.add(&mut builder, GENERATED_FIND, code)?;
        Ok(builder.class)
    }

    /// The classes of a `find` that runs `code`, then `body` of the class among `classes` that
    /// its class argument is, and `otherwise` if it is none. A class file holds only so many
    /// constants, so a long list goes on in further classes, each of which the `find` before it
    /// ends in.
    pub(in crate::handles) fn classes(
        &self,
        mut builder: Builder,
        mut code: Code,
        classes: &[&str],
        mut body: impl FnMut(&mut Builder, usize) -> Result<Code, FrontendError>,
        otherwise: impl FnOnce(&mut Builder, &mut Code) -> Result<(), FrontendError>,
    ) -> Result<Vec<ClassFile<'static>>, FrontendError> {
        let mut made = Vec::new();
        let mut own = self.name.to_owned();
        for (i, class) in classes.iter().enumerate() {
            if builder.class.constant_pool.len() > FULL {
                let next = format!("{}${}", self.name, made.len() + 1);
                code.0
                    .extend(self.call(&mut builder, &next, GENERATED_FIND)?.0);
                self.add(&mut builder, GENERATED_FIND, std::mem::take(&mut code))?;
                let started = Builder::final_class(&next, OBJECT, &[])?;
                made.push(std::mem::replace(&mut builder, started).class);
                own = next;
            }
            let method = format!("in{i}");
            let body = body(&mut builder, i)?;
            self.add(&mut builder, &method, body)?;
            let call = self.call(&mut builder, &own, &method)?;
            code.push(Instruction::Aload(self.class_slot));
            let class = builder.class(class)?;
            code.push(Instruction::Ldc_w(class));
            code.when_same(call);
        }
        otherwise(&mut builder, &mut code)?;
        made.push(self.finish(builder, code)?);
        Ok(made)
    }
}

/// The field that a `getstatic` or `putstatic` of a `VarHandle` field means, by its declaring
/// class and name.
fn declared(fields: &Fields<'_>, (class, name): &(String, String)) -> Option<(String, String)> {
    fields
        .of(class)
        .into_iter()
        .find(|(f, _)| f.name == *name && f.descriptor == FIELD_DESCRIPTOR && f.is_static)
        .map(|(f, _)| (f.declarer, f.name))
}

pub(super) fn generate(
    fields: &Fields<'_>,
    program: &[String],
    held: &Held,
    scan: Scan,
    factories: Factories,
) -> Result<VarPlan, FrontendError> {
    let mut plan = VarPlan::default();
    // A conservative body also lets whole-program checking lower the generated query.
    let mut query = Builder::final_class(EXACT_HANDLES_QUERY_CLASS, OBJECT, &[])?;
    let mut answer = Code::default();
    answer.push(Instruction::Iconst_1);
    answer.push(Instruction::Ireturn);
    query.method(
        MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
        EXACT_HANDLES_QUERY_METHOD,
        "()Z",
        Some((answer, 0)),
    )?;
    plan.classes.push(query.class);

    // The searches: each distinct query once, with the classes it can search.
    let mut queries: BTreeMap<Query, Vec<Candidates>> = BTreeMap::new();
    let mut finds = scan.finds;
    finds.sort();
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
            .filter(|c| query.class.is_some() || !c.fields.is_empty() || !c.lacking.is_empty())
            .collect();
        queries.insert(query.clone(), candidates);
    }

    let mut targets = BTreeSet::new();
    for (query, candidates) in &queries {
        for candidate in candidates {
            targets.extend(candidate.targets(fields, query.is_static));
        }
    }

    // The sites that go through an interface, and the ones that call the code themselves.
    let mut virtual_shapes: BTreeSet<(String, String)> = BTreeSet::new();
    let mut direct = Vec::new();
    for site in scan.accesses {
        let AccessSite {
            site,
            mode,
            descriptor,
            held: from,
        } = site;
        let known = from
            .and_then(|from| declared(fields, &from))
            .and_then(|field| held.get(&field));
        match known {
            Some((target, exact)) => direct.push((site, mode, descriptor, target.clone(), *exact)),
            None => {
                plan.accesses.insert(
                    site,
                    Access::Virtual {
                        interface: interface_name(&mode, &descriptor),
                        method: interface_method_name(&mode),
                        refusal: refusal_name(&mode, &descriptor),
                    },
                );
                virtual_shapes.insert((mode, descriptor));
            }
        }
    }
    targets.extend(direct.iter().map(|(_, _, _, target, _)| target.clone()));
    // The type and the order can be computed, so a program that asks for a view can get any.
    if factories.views {
        targets.extend(View::all().map(Target::View));
    }
    if factories.buffers {
        targets.extend(View::all().map(Target::BufferView));
    }
    // So can the array class.
    if factories.arrays {
        let primitives = PRIMITIVES.map(|of| Target::Element(Some(of.to_owned())));
        targets.extend(primitives);
        targets.insert(Target::Element(None));
    }

    let interfaces: Vec<String> = virtual_shapes
        .iter()
        .map(|(mode, descriptor)| interface_name(mode, descriptor))
        .collect();
    for (interface, (mode, descriptor)) in interfaces.iter().zip(&virtual_shapes) {
        let method = interface_method_name(mode);
        plan.classes
            .push(interface_class(interface, &method, descriptor)?);
        plan.classes.push(refusal_class(mode, descriptor)?);
    }

    let mut generator = Generator {
        fields,
        handles: BTreeMap::new(),
        cores: BTreeMap::new(),
    };
    for (i, target) in targets.iter().enumerate() {
        let implemented: Vec<&str> = interfaces
            .iter()
            .zip(&virtual_shapes)
            .filter(|(_, (mode, site))| access::serves(&fields.classes, target, mode, site))
            .map(|(interface, _)| interface.as_str())
            .collect();
        let made = if known_references(target) {
            Made::new(format!("{ELEMENTS_PREFIX}{i}"), OBJECT, &[])?
        } else {
            handle_class(format!("{HANDLE_PREFIX}{i}"), target, &implemented)?
        };
        generator.handles.insert(target.clone(), made);
    }
    for (site, mode, descriptor, target, exact) in direct {
        let (owner, name) = generator.access(&target, &mode, &descriptor, exact)?;
        plan.accesses.insert(site, Access::Direct { owner, name });
    }
    // A handle can be read from anywhere, so each has every shape that goes through an
    // interface.
    for target in targets.iter().filter(|t| !known_references(t)) {
        for (mode, descriptor) in &virtual_shapes {
            if !access::serves(&fields.classes, target, mode, descriptor) {
                continue;
            }
            if *target == Target::Element(None) {
                let body = generator.any_element_method(target, mode, descriptor)?;
                let made = generator
                    .handles
                    .get_mut(target)
                    .expect("every target has a class of handles");
                made.builder.method(
                    MethodAccessFlags::PUBLIC,
                    &interface_method_name(mode),
                    descriptor,
                    Some(body),
                )?;
                continue;
            }
            let plain = generator.access(target, mode, descriptor, false)?;
            let exact = generator.access(target, mode, descriptor, true)?;
            let made = generator
                .handles
                .get_mut(target)
                .expect("every target has a class of handles");
            let body = interface_method(&mut made.builder, descriptor, &plain, &exact)?;
            made.builder.method(
                MethodAccessFlags::PUBLIC,
                &interface_method_name(mode),
                descriptor,
                Some(body),
            )?;
        }
    }

    let mut owners = BTreeMap::new();
    for (i, (query, candidates)) in queries.iter().enumerate() {
        let prefix = if query.is_constant() {
            LOOKUP_PREFIX
        } else {
            SEARCH_PREFIX
        };
        let name = format!("{prefix}{i}");
        plan.classes
            .extend(generator.search_classes(&name, query, candidates)?);
        owners.insert(query.clone(), name);
    }
    for (site, query) in finds {
        let candidates = &queries[&query];
        let lacking = (query.is_constant())
            .then(|| candidates.first())
            .flatten()
            .filter(|c| c.fields.is_empty())
            .and_then(|c| c.lacking.first());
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

    if factories.views {
        let made = view_factory(&generator.handles, VIEW_FACTORY, Target::View)?;
        plan.classes.push(made);
        plan.view_factory = Some(VIEW_FACTORY.to_owned());
    }
    if factories.buffers {
        let made = view_factory(&generator.handles, BUFFER_FACTORY, Target::BufferView)?;
        plan.classes.push(made);
        plan.buffer_factory = Some(BUFFER_FACTORY.to_owned());
    }
    if factories.arrays {
        plan.classes.push(array_factory(&generator.handles)?);
        plan.array_factory = Some(ARRAY_FACTORY.to_owned());
    }
    plan.classes.extend(
        generator
            .handles
            .into_values()
            .chain(generator.cores.into_values())
            .map(|made| made.builder.class),
    );
    Ok(plan)
}
