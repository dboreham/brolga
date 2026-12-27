//! `ServiceLoader` providers, resolved at compile time. The compiler reads the class path's
//! `META-INF/services` files for every service a program class could load and generates
//! [`SERVICE_TABLE`], whose method for each service builds the loader's entries in class path
//! order: a factory per provider, or a `ServiceError` where the JVM would fail. The lifter sends
//! each `ServiceLoader.load` call with a class literal to that method, so a provider is
//! reachable only through a load of its service, and nothing is read at run time.
//!
//! The checks follow what `java -cp` does. A service file is UTF-8, decoded leniently; `#`
//! starts a comment; a line is trimmed, and a line with inner whitespace or a name that is not a
//! Java identifier with dots rejects the whole file. A name listed again, in any file, is
//! ignored. A provider must exist, implement the service and have a public no-arg constructor;
//! a class that is not public or is abstract fails only when instantiated. Class names are data:
//! they are looked up among the program's classes and never become paths. Module descriptors'
//! `provides` load nothing, because a class path program runs in the unnamed module, where the
//! JVM ignores them too. Each provider of a loadable service that only a descriptor names is a
//! finding.
//!
//! `System.LoggerFinder` providers are not supported. A service file that names one generates
//! [`LISTED_LOGGER_FINDER`], which makes each `System.getLogger` call a finding.

use rustc_hash::{FxHashMap, FxHashSet};
use std::{
    collections::{BTreeMap, BTreeSet},
    fmt,
};

use brolga_frontend::bundles::BUNDLE_FACTORY;
use brolga_frontend::{
    Finding, FindingKind, FindingLocation, ProvidesRemedy, is_jdk_class,
    services::{
        CLASS_PATH_PROVIDERS, HOOKED_SERVICES, LISTED_LOGGER_FINDER, LISTED_PROVIDERS,
        LOAD_DESCRIPTORS, LOGGER_FINDER, PROVIDER_HOOKS, SERVICE_LOADER, SERVICE_TABLE,
        table_method,
    },
};
use ristretto_classfile::{
    ClassAccessFlags, ClassFile, Constant, ConstantPool, JAVA_25, Method, MethodAccessFlags,
    attributes::{Attribute, Instruction},
};
use serde::Serialize;

use crate::{
    CompilerError,
    resources::{ResourceProvider, ServiceFile},
    unloadable::Unloadable,
};

pub(crate) const FACTORY: &str = "brolga/internal/ServiceFactory";
const ERROR: &str = "brolga/internal/ServiceError";
const OBJECT: &str = "java/lang/Object";
const SERVICES: &str = "META-INF/services/";
/// The longest string a class file constant holds, in modified UTF-8 bytes.
const MAX_CONSTANT_BYTES: usize = 65535;

/// The classes a compile adds for the service files, and what was wrong with them.
#[derive(Debug, Default)]
pub struct ServicePlan {
    pub classes: Vec<Vec<u8>>,
    pub problems: Vec<ServiceProblem>,
    /// Providers declared where `ServiceLoader` does not look. They do not stop a build.
    pub findings: Vec<Finding>,
    /// What the generated classes stand for, for `--why`: each service's table method as
    /// `class.method`, and each factory class, by name.
    pub names: BTreeMap<String, String>,
}

/// A service file the JVM rejects, or an entry the compiler cannot represent.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ServiceProblem {
    /// The file, as `dir/META-INF/services/svc.Greeter` or `lib.jar!META-INF/services/...`.
    pub origin: String,
    /// The 1-based line.
    pub line: usize,
    pub kind: ServiceProblemKind,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "type")]
pub enum ServiceProblemKind {
    /// Whitespace inside a name.
    Syntax,
    /// A name that is not a Java identifier with dots.
    IllegalName { name: String },
    /// A name too long for a class file constant; the entry is left out.
    NameTooLong,
}

impl fmt::Display for ServiceProblem {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        const REJECTED: &str =
            "ServiceLoader throws ServiceConfigurationError for this file and uses none of it";
        let ServiceProblem { origin, line, kind } = self;
        match kind {
            ServiceProblemKind::Syntax => {
                write!(
                    f,
                    "{origin}:{line}: illegal configuration-file syntax; {REJECTED}"
                )
            }
            ServiceProblemKind::IllegalName { name } => {
                write!(
                    f,
                    "{origin}:{line}: illegal provider-class name {name}; {REJECTED}"
                )
            }
            ServiceProblemKind::NameTooLong => write!(
                f,
                "{origin}:{line}: a provider name longer than any class name; the entry is left \
                 out, where the JVM reports it as not found"
            ),
        }
    }
}

/// The `ServiceError` kinds, as `brolga.internal.ServiceError` numbers them.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ErrorKind {
    NotFound = 0,
    NotSubtype = 1,
    NoConstructor = 2,
    Inaccessible = 3,
    Abstract = 4,
    Malformed = 5,
}

/// One entry of a service's table.
#[derive(Debug, Clone, PartialEq, Eq)]
enum Entry {
    /// A provider that instantiates, by internal name.
    Factory(String),
    /// An entry that fails. `class` is the provider, for errors raised at instantiation.
    Error {
        kind: ErrorKind,
        detail: String,
        class: Option<String>,
    },
}

/// What a service file lists.
enum Listing {
    Names(Vec<(usize, String)>),
    Malformed { line: usize, reason: Reason },
}

enum Reason {
    Syntax,
    IllegalName(String),
}

/// The classes the class path's service files call for: the table classes for the services
/// `program` can load, and the [`LISTED_LOGGER_FINDER`] marker. `stdlib` supplies the classes
/// providers may extend, and is called only when the table lists a provider.
pub fn plan(
    program: &[Vec<u8>],
    stdlib: &dyn Fn() -> Result<Vec<Vec<u8>>, CompilerError>,
    provider: Option<&dyn ResourceProvider>,
    unloadable: &Unloadable,
) -> Result<ServicePlan, CompilerError> {
    let mut services = candidate_services(program);
    let findings = match provider {
        Some(provider) => unread_provides(program, stdlib, &services, provider)?,
        None => Vec::new(),
    };
    // The library loads the hooked services and `System.getLogger` stands for a logger finder's,
    // so their files are read for every program.
    let mut read: BTreeMap<String, Vec<ServiceFile>> = BTreeMap::new();
    let mut marker = Vec::new();
    if let Some(provider) = provider {
        let names: Vec<String> = HOOKED_SERVICES
            .iter()
            .chain([&LOGGER_FINDER])
            .map(|service| service.replace('/', "."))
            .collect();
        let mut files = provider.service_files(&names)?;
        if names_a_provider(&files.pop().expect("a list for each name")) {
            marker.push(Builder::new(LISTED_LOGGER_FINDER, &[])?.finish()?);
        }
        for (service, files) in HOOKED_SERVICES.iter().zip(files) {
            read.insert((*service).to_owned(), files);
        }
    }
    let hooked_listed = read.values().any(|files| !files.is_empty());
    if hooked_listed {
        services.extend(HOOKED_SERVICES.map(str::to_owned));
    }
    if services.is_empty() {
        return Ok(ServicePlan {
            classes: marker,
            problems: Vec::new(),
            findings,
            names: BTreeMap::new(),
        });
    }
    // An array has no service file the JVM would read.
    let unread: Vec<&String> = services
        .iter()
        .filter(|s| !s.starts_with('[') && !read.contains_key(*s))
        .collect();
    let binary_names: Vec<String> = unread.iter().map(|s| s.replace('/', ".")).collect();
    let files = match provider {
        Some(provider) => provider.service_files(&binary_names)?,
        None => vec![Vec::new(); binary_names.len()],
    };
    for (service, files) in unread.into_iter().zip(files) {
        read.insert(service.clone(), files);
    }
    let mut problems = Vec::new();
    let mut listings: BTreeMap<&str, Vec<(String, Listing)>> = BTreeMap::new();
    for (service, files) in read {
        let parsed = files
            .into_iter()
            .map(|ServiceFile { origin, bytes }| {
                let listing = parse(&bytes);
                if let Listing::Malformed { line, reason } = &listing {
                    let kind = match reason {
                        Reason::Syntax => ServiceProblemKind::Syntax,
                        Reason::IllegalName(name) => {
                            ServiceProblemKind::IllegalName { name: name.clone() }
                        }
                    };
                    problems.push(ServiceProblem {
                        origin: origin.clone(),
                        line: *line,
                        kind,
                    });
                }
                (origin, listing)
            })
            .collect::<Vec<_>>();
        if !parsed.is_empty() {
            let service = services
                .get(&service)
                .expect("a listed service is loadable");
            listings.insert(service.as_str(), parsed);
        }
    }

    let index = if listings.is_empty() {
        FxHashMap::default()
    } else {
        build_index(program, &stdlib()?)
    };
    let mut tables: BTreeMap<&str, Vec<Entry>> = BTreeMap::new();
    // The files that list each provider that instantiates, for `--why`.
    let mut listed_in: BTreeMap<String, Vec<String>> = BTreeMap::new();
    for service in &services {
        let mut entries = Vec::new();
        let mut seen = FxHashSet::default();
        let binary_name = service.replace('/', ".");
        for (origin, listing) in listings.get(service.as_str()).into_iter().flatten() {
            match listing {
                Listing::Malformed { line, reason } => {
                    // The runtime message names the file by its resource name, not the build
                    // machine's path.
                    let file = format!("{SERVICES}{binary_name}:{line}");
                    let detail = match reason {
                        Reason::Syntax => format!("{file}: Illegal configuration-file syntax"),
                        Reason::IllegalName(name) => format!(
                            "{file}: Illegal provider-class name: {}",
                            shorten(name, MAX_CONSTANT_BYTES / 2)
                        ),
                    };
                    entries.push(Entry::Error {
                        kind: ErrorKind::Malformed,
                        detail,
                        class: None,
                    });
                }
                Listing::Names(names) => {
                    for (line, name) in names {
                        if !seen.insert(name.as_str()) {
                            continue;
                        }
                        if modified_utf8_len(name) > MAX_CONSTANT_BYTES {
                            problems.push(ServiceProblem {
                                origin: origin.clone(),
                                line: *line,
                                kind: ServiceProblemKind::NameTooLong,
                            });
                            continue;
                        }
                        // A provider that cannot be loaded gets a factory, so a build that can
                        // reach it finds the class missing and names the file.
                        let internal = name.replace('.', "/");
                        let entry = if cannot_load(&index, &internal, unloadable) {
                            Entry::Factory(internal)
                        } else {
                            classify(&index, service, name)
                        };
                        if let Entry::Factory(provider) = &entry {
                            let files = listed_in.entry(provider.clone()).or_default();
                            if !files.contains(origin) {
                                files.push(origin.clone());
                            }
                        }
                        entries.push(entry);
                    }
                }
            }
        }
        tables.insert(service.as_str(), entries);
    }
    let (mut classes, factories) = generate(&tables)?;
    let mut names: BTreeMap<String, String> = tables
        .keys()
        .map(|service| {
            (
                format!("{SERVICE_TABLE}.{}", table_method(service)),
                format!("the providers of service {}", service.replace('/', ".")),
            )
        })
        .collect();
    for (provider, factory) in factories {
        let files = listed_in
            .get(provider)
            .map_or(String::new(), |f| f.join(", "));
        names.insert(factory, format!("listed in {files}"));
    }
    names.insert(SERVICE_TABLE.to_owned(), "the service table".to_owned());
    classes.append(&mut marker);
    if hooked_listed {
        classes.push(class_path_providers_class()?);
    }
    Ok(ServicePlan {
        classes,
        problems,
        findings,
        names,
    })
}

/// A finding for each provider a module descriptor declares and no service file lists, where
/// the service is one of `candidates` or one the library loads itself.
fn unread_provides(
    program: &[Vec<u8>],
    stdlib: &dyn Fn() -> Result<Vec<Vec<u8>>, CompilerError>,
    candidates: &BTreeSet<String>,
    provider: &dyn ResourceProvider,
) -> Result<Vec<Finding>, CompilerError> {
    let mut declared = provider.module_provides();
    declared.retain(|d| {
        let service = d.service.as_str();
        candidates.contains(service)
            || HOOKED_SERVICES.contains(&service)
            || service == LOGGER_FINDER
    });
    if declared.is_empty() {
        return Ok(Vec::new());
    }
    let services: BTreeSet<&str> = declared.iter().map(|d| d.service.as_str()).collect();
    let binary_names: Vec<String> = services.iter().map(|s| s.replace('/', ".")).collect();
    let mut listed: FxHashSet<(&str, String)> = FxHashSet::default();
    for (service, files) in services.iter().zip(provider.service_files(&binary_names)?) {
        for file in files {
            if let Listing::Names(names) = parse(&file.bytes) {
                listed.extend(names.into_iter().map(|(_, name)| (*service, name)));
            }
        }
    }
    let unlisted: Vec<_> = declared
        .iter()
        .filter(|d| !listed.contains(&(d.service.as_str(), d.provider.replace('/', "."))))
        .collect();
    if unlisted.is_empty() {
        return Ok(Vec::new());
    }
    let index = build_index(program, &stdlib()?);
    Ok(unlisted
        .into_iter()
        .map(|d| {
            let remedy = if d.service == LOGGER_FINDER {
                ProvidesRemedy::UnsupportedService
            } else if let Entry::Factory(_) = classify(&index, &d.service, &d.provider) {
                ProvidesRemedy::ServiceFile
            } else {
                ProvidesRemedy::UnusableOnClassPath
            };
            Finding::ignored(
                FindingKind::UnreadModuleProvides {
                    source: d.source.clone(),
                    module: d.module.clone(),
                    service: d.service.clone(),
                    provider: d.provider.clone(),
                    remedy,
                },
                FindingLocation {
                    class: "module-info".to_owned(),
                    method_name: String::new(),
                    method_descriptor: String::new(),
                    bytecode_offset: None,
                    line: None,
                },
            )
        })
        .collect())
}

/// Whether a logger finder's service files name anything. The JVM uses its own logger for a
/// file of comments and blank lines. For a name it cannot load it prints a warning first, so
/// such a name counts too.
fn names_a_provider(files: &[ServiceFile]) -> bool {
    files.iter().any(|file| match parse(&file.bytes) {
        Listing::Names(names) => !names.is_empty(),
        Listing::Malformed { .. } => true,
    })
}

/// The [`CLASS_PATH_PROVIDERS`] class whose hooks pass their service's table loader to
/// [`LISTED_PROVIDERS`].
fn class_path_providers_class() -> Result<Vec<u8>, CompilerError> {
    let mut b = Builder::new(CLASS_PATH_PROVIDERS, &[])?;
    for hook in &PROVIDER_HOOKS {
        let arguments = u16::from(!hook.params.is_empty());
        let service = b.class(hook.service)?;
        let load = b.method_ref(
            SERVICE_TABLE,
            &table_method(hook.service),
            LOAD_DESCRIPTORS[0],
        )?;
        let work = b.method_ref(
            LISTED_PROVIDERS,
            hook.name,
            &format!("(Ljava/util/ServiceLoader;{}){}", hook.params, hook.ret),
        )?;
        let mut code = vec![Instruction::Ldc_w(service), Instruction::Invokestatic(load)];
        if arguments == 1 {
            code.push(Instruction::Aload_0);
        }
        code.push(Instruction::Invokestatic(work));
        code.push(if hook.ret == "V" {
            Instruction::Return
        } else {
            Instruction::Areturn
        });
        b.method(
            MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
            hook.name,
            &format!("({}){}", hook.params, hook.ret),
            2,
            arguments,
            code,
        )?;
    }
    b.finish()
}

/// Every class a program class that mentions `ServiceLoader` names in its constant pool. A
/// `load` call's class literal is one of them.
fn candidate_services(program: &[Vec<u8>]) -> BTreeSet<String> {
    let finder = memchr::memmem::Finder::new(SERVICE_LOADER);
    let mut services = BTreeSet::new();
    for bytes in program {
        if finder.find(bytes).is_none() {
            continue;
        }
        // A class that does not parse is reported by the lifter.
        let Ok(class) = ClassFile::from_slice(bytes) else {
            continue;
        };
        for constant in class.constant_pool.iter() {
            if let Constant::Class(name) = constant
                && let Ok(name) = class.constant_pool.try_get_utf8(*name)
            {
                services.insert(name.to_str_lossy().into_owned());
            }
        }
    }
    services
}

/// The names a service file lists, or why the JVM rejects it.
fn parse(bytes: &[u8]) -> Listing {
    let text = String::from_utf8_lossy(bytes);
    let mut names = Vec::new();
    for (index, line) in text
        .split("\r\n")
        .flat_map(|l| l.split(['\r', '\n']))
        .enumerate()
    {
        let line_number = index + 1;
        let content = line.split('#').next().expect("split yields one piece");
        let name = content.trim_matches(|c: char| c <= ' ');
        if name.is_empty() {
            continue;
        }
        if name.contains([' ', '\t']) {
            return Listing::Malformed {
                line: line_number,
                reason: Reason::Syntax,
            };
        }
        if !is_provider_name(name) {
            return Listing::Malformed {
                line: line_number,
                reason: Reason::IllegalName(name.to_owned()),
            };
        }
        names.push((line_number, name.to_owned()));
    }
    Listing::Names(names)
}

/// Whether `name` starts with a Java identifier start and continues with identifier parts or
/// dots. Letters and digits are judged by Unicode's alphabetic and numeric properties, close to
/// but not exactly the JVM's Java identifier rules.
fn is_provider_name(name: &str) -> bool {
    let start = |c: char| c.is_alphabetic() || c == '$' || c == '_';
    let mut chars = name.chars();
    chars.next().is_some_and(start) && chars.all(|c| start(c) || c.is_numeric() || c == '.')
}

/// `s`, cut to at most `max` bytes of modified UTF-8 and marked with `...` when cut, so it fits
/// in a class file constant.
fn shorten(s: &str, max: usize) -> String {
    if modified_utf8_len(s) <= max {
        return s.to_owned();
    }
    let mut out = String::new();
    let mut len = 0;
    for c in s.chars() {
        len += modified_utf8_len(c.encode_utf8(&mut [0; 4]));
        if len > max {
            break;
        }
        out.push(c);
    }
    out.push_str("...");
    out
}

/// The length of `s` in modified UTF-8, as a class file stores it.
fn modified_utf8_len(s: &str) -> usize {
    s.chars()
        .map(|c| match c as u32 {
            0 => 2,
            1..=0x7F => 1,
            0x80..=0x7FF => 2,
            0x800..=0xFFFF => 3,
            _ => 6,
        })
        .sum()
}

/// What the provider checks need to know about a class.
pub(crate) struct ClassSummary {
    pub(crate) access: ClassAccessFlags,
    superclass: Option<String>,
    interfaces: Vec<String>,
    pub(crate) public_no_arg_constructor: bool,
    /// Whether it has a constructor without parameters, of any access.
    pub(crate) no_arg_constructor: bool,
}

pub(crate) type ClassIndex = FxHashMap<String, ClassSummary>;

/// Every class in `program` and `stdlib`, the first definition of a name winning.
pub(crate) fn build_index(program: &[Vec<u8>], stdlib: &[Vec<u8>]) -> ClassIndex {
    {
        let mut index = FxHashMap::default();
        for bytes in program.iter().chain(stdlib) {
            let Ok(class) = ClassFile::from_slice(bytes) else {
                continue;
            };
            let cp = &class.constant_pool;
            let name_of = |i: u16| {
                cp.try_get_class(i)
                    .ok()
                    .map(|n| n.to_str_lossy().into_owned())
            };
            let Some(name) = name_of(class.this_class) else {
                continue;
            };
            let no_arg_constructor = class.methods.iter().find(|m| {
                cp.try_get_utf8(m.name_index)
                    .is_ok_and(|n| n.to_str_lossy() == "<init>")
                    && cp
                        .try_get_utf8(m.descriptor_index)
                        .is_ok_and(|d| d.to_str_lossy() == "()V")
            });
            let public_no_arg_constructor = no_arg_constructor
                .is_some_and(|m| m.access_flags.contains(MethodAccessFlags::PUBLIC));
            let no_arg_constructor = no_arg_constructor.is_some();
            index.entry(name).or_insert_with(|| ClassSummary {
                access: class.access_flags,
                superclass: (class.super_class != 0)
                    .then(|| name_of(class.super_class))
                    .flatten(),
                interfaces: class
                    .interfaces
                    .iter()
                    .filter_map(|&i| name_of(i))
                    .collect(),
                public_no_arg_constructor,
                no_arg_constructor,
            });
        }
        index
    }
}

/// Whether loading `class`, a provider or a bundle, fails for a file on the class path: its own,
/// or that of a supertype at any distance. A JVM throws the error of that file before it looks at
/// whether the class fits.
pub(crate) fn cannot_load<'i>(index: &'i ClassIndex, class: &str, unloadable: &Unloadable) -> bool {
    let Some(summary) = index.get(class) else {
        return unloadable.finding(class).is_some();
    };
    let supertypes = |summary: &'i ClassSummary| {
        let superclass = summary.superclass.iter();
        superclass.chain(&summary.interfaces).map(String::as_str)
    };
    let mut seen = FxHashSet::default();
    let mut pending: Vec<&str> = supertypes(summary).collect();
    while let Some(name) = pending.pop() {
        if !seen.insert(name) {
            continue;
        }
        match index.get(name) {
            Some(summary) => pending.extend(supertypes(summary)),
            // A JDK type that is nowhere is one the compiler builds in or the library lacks.
            None if unloadable.finding(name).is_some() || !is_jdk_class(name) => return true,
            None => {}
        }
    }
    false
}

/// Whether `class` is `service` or extends or implements it. A supertype missing from the
/// index is one the compiler builds in, such as `java/lang/Throwable`, and ends that branch.
pub(crate) fn is_subtype(index: &ClassIndex, class: &str, service: &str) -> bool {
    if service == OBJECT {
        return true;
    }
    let mut pending = vec![class.to_owned()];
    let mut visited = FxHashSet::default();
    while let Some(current) = pending.pop() {
        if current == service {
            return true;
        }
        if !visited.insert(current.clone()) {
            continue;
        }
        if let Some(summary) = index.get(&current) {
            pending.extend(summary.superclass.iter().cloned());
            pending.extend(summary.interfaces.iter().cloned());
        }
    }
    false
}

/// The table entry for provider `name` of `service`, in the order the JVM checks.
fn classify(index: &ClassIndex, service: &str, name: &str) -> Entry {
    let internal = name.replace('.', "/");
    let error = |kind, class: Option<&str>| Entry::Error {
        kind,
        detail: name.to_owned(),
        class: class.map(str::to_owned),
    };
    let Some(summary) = index.get(&internal) else {
        return error(ErrorKind::NotFound, None);
    };
    if !is_subtype(index, &internal, service) {
        return error(ErrorKind::NotSubtype, None);
    }
    if !summary.public_no_arg_constructor {
        return error(ErrorKind::NoConstructor, None);
    }
    if !summary.access.contains(ClassAccessFlags::PUBLIC) {
        return error(ErrorKind::Inaccessible, Some(&internal));
    }
    if summary.access.contains(ClassAccessFlags::ABSTRACT) {
        return error(ErrorKind::Abstract, Some(&internal));
    }
    Entry::Factory(internal)
}

/// Generated class files, and the factory class made for each provider or bundle class.
pub(crate) type Generated<'t> = (Vec<Vec<u8>>, BTreeMap<&'t str, String>);

/// The table class and one factory class per provider, and the factory of each provider.
fn generate<'t>(tables: &'t BTreeMap<&str, Vec<Entry>>) -> Result<Generated<'t>, CompilerError> {
    let mut factories: BTreeMap<&str, String> = BTreeMap::new();
    for entry in tables.values().flatten() {
        if let Entry::Factory(provider) = entry {
            let next = format!("{SERVICE_TABLE}$Factory{}", factories.len());
            factories.entry(provider.as_str()).or_insert(next);
        }
    }
    let mut classes = Vec::with_capacity(factories.len() + 1);
    let mut table = Builder::new(SERVICE_TABLE, &[])?;
    for (service, entries) in tables {
        for descriptor in LOAD_DESCRIPTORS {
            let code = table.load_method(entries, &factories)?;
            table.method(
                MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
                &table_method(service),
                descriptor,
                9,
                2,
                code,
            )?;
        }
    }
    classes.push(table.finish()?);
    for (provider, factory) in &factories {
        classes.push(factory_class(factory, provider)?);
    }
    Ok((classes, factories))
}

/// A class `name` implementing `ServiceFactory` for `provider`.
pub(crate) fn factory_class(name: &str, provider: &str) -> Result<Vec<u8>, CompilerError> {
    factory_builder(name, provider, FACTORY)?.finish()
}

/// A [`factory_class`] that also implements `BundleFactory`: its `initialize` runs the provider's
/// static initializer and no constructor.
pub(crate) fn bundle_factory_class(name: &str, provider: &str) -> Result<Vec<u8>, CompilerError> {
    let mut b = factory_builder(name, provider, BUNDLE_FACTORY)?;
    let class = b.class(provider)?;
    b.method(
        MethodAccessFlags::PUBLIC,
        "initialize",
        "()V",
        1,
        1,
        vec![
            Instruction::New(class),
            Instruction::Pop,
            Instruction::Return,
        ],
    )?;
    b.finish()
}

/// The constructor, `create` and `type` of a factory that implements `interface`.
fn factory_builder(name: &str, provider: &str, interface: &str) -> Result<Builder, CompilerError> {
    let mut b = Builder::new(name, &[interface])?;
    let object_init = b.method_ref(OBJECT, "<init>", "()V")?;
    b.method(
        MethodAccessFlags::PUBLIC,
        "<init>",
        "()V",
        1,
        1,
        vec![
            Instruction::Aload_0,
            Instruction::Invokespecial(object_init),
            Instruction::Return,
        ],
    )?;
    let class = b.class(provider)?;
    let init = b.method_ref(provider, "<init>", "()V")?;
    b.method(
        MethodAccessFlags::PUBLIC,
        "create",
        "()Ljava/lang/Object;",
        2,
        1,
        vec![
            Instruction::New(class),
            Instruction::Dup,
            Instruction::Invokespecial(init),
            Instruction::Areturn,
        ],
    )?;
    b.method(
        MethodAccessFlags::PUBLIC,
        "type",
        "()Ljava/lang/Class;",
        1,
        1,
        vec![Instruction::Ldc_w(class), Instruction::Areturn],
    )?;
    Ok(b)
}

/// Builds one class file.
pub(crate) struct Builder {
    class: ClassFile<'static>,
}

fn class_file_error(e: ristretto_classfile::Error) -> CompilerError {
    CompilerError::Verification(format!("generating a class: {e}"))
}

impl Builder {
    pub(crate) fn new(name: &str, interfaces: &[&str]) -> Result<Self, CompilerError> {
        let mut cp = ConstantPool::default();
        let this_class = cp.add_class(name).map_err(class_file_error)?;
        let super_class = cp.add_class(OBJECT).map_err(class_file_error)?;
        let interfaces = interfaces
            .iter()
            .map(|i| cp.add_class(i))
            .collect::<Result<_, _>>()
            .map_err(class_file_error)?;
        Ok(Self {
            class: ClassFile {
                version: JAVA_25,
                constant_pool: cp,
                access_flags: ClassAccessFlags::PUBLIC
                    | ClassAccessFlags::FINAL
                    | ClassAccessFlags::SUPER,
                this_class,
                super_class,
                interfaces,
                ..ClassFile::default()
            },
        })
    }

    /// A public interface `name` that extends `interfaces`.
    pub(crate) fn interface(name: &str, interfaces: &[&str]) -> Result<Self, CompilerError> {
        let mut builder = Self::new(name, interfaces)?;
        builder.class.access_flags =
            ClassAccessFlags::PUBLIC | ClassAccessFlags::INTERFACE | ClassAccessFlags::ABSTRACT;
        Ok(builder)
    }

    /// Declares a public abstract method.
    pub(crate) fn abstract_method(
        &mut self,
        name: &str,
        descriptor: &str,
    ) -> Result<(), CompilerError> {
        let cp = &mut self.class.constant_pool;
        let name_index = cp.add_utf8(name).map_err(class_file_error)?;
        let descriptor_index = cp.add_utf8(descriptor).map_err(class_file_error)?;
        self.class.methods.push(Method {
            access_flags: MethodAccessFlags::PUBLIC | MethodAccessFlags::ABSTRACT,
            name_index,
            descriptor_index,
            attributes: Vec::new(),
        });
        Ok(())
    }

    pub(crate) fn class(&mut self, name: &str) -> Result<u16, CompilerError> {
        self.class
            .constant_pool
            .add_class(name)
            .map_err(class_file_error)
    }

    pub(crate) fn string(&mut self, text: &str) -> Result<u16, CompilerError> {
        self.class
            .constant_pool
            .add_string(text)
            .map_err(class_file_error)
    }

    pub(crate) fn method_ref(
        &mut self,
        owner: &str,
        name: &str,
        desc: &str,
    ) -> Result<u16, CompilerError> {
        let owner = self.class(owner)?;
        self.class
            .constant_pool
            .add_method_ref(owner, name, desc)
            .map_err(class_file_error)
    }

    pub(crate) fn push_int(&mut self, value: usize) -> Result<Instruction, CompilerError> {
        Ok(match value {
            0 => Instruction::Iconst_0,
            1 => Instruction::Iconst_1,
            2 => Instruction::Iconst_2,
            3 => Instruction::Iconst_3,
            4 => Instruction::Iconst_4,
            5 => Instruction::Iconst_5,
            v if v <= 127 => Instruction::Bipush(i8::try_from(v).expect("fits")),
            v if v <= 32767 => Instruction::Sipush(i16::try_from(v).expect("fits")),
            v => {
                let v = i32::try_from(v).map_err(|_| {
                    CompilerError::Verification("too many service providers".to_owned())
                })?;
                let index = self
                    .class
                    .constant_pool
                    .add_integer(v)
                    .map_err(class_file_error)?;
                Instruction::Ldc_w(index)
            }
        })
    }

    /// `ServiceLoader.__jrtOf(service, new Object[] { entries })`, with the service in local 0.
    fn load_method(
        &mut self,
        entries: &[Entry],
        factories: &BTreeMap<&str, String>,
    ) -> Result<Vec<Instruction>, CompilerError> {
        let object = self.class(OBJECT)?;
        let mut code = vec![Instruction::Aload_0, self.push_int(entries.len())?];
        code.push(Instruction::Anewarray(object));
        for (i, entry) in entries.iter().enumerate() {
            code.push(Instruction::Dup);
            code.push(self.push_int(i)?);
            match entry {
                Entry::Factory(provider) => {
                    let factory = &factories[provider.as_str()];
                    let class = self.class(factory)?;
                    let init = self.method_ref(factory, "<init>", "()V")?;
                    code.extend([
                        Instruction::New(class),
                        Instruction::Dup,
                        Instruction::Invokespecial(init),
                    ]);
                }
                Entry::Error {
                    kind,
                    detail,
                    class,
                } => {
                    let error = self.class(ERROR)?;
                    let init = self.method_ref(
                        ERROR,
                        "<init>",
                        "(ILjava/lang/String;Ljava/lang/Class;)V",
                    )?;
                    let detail = self
                        .class
                        .constant_pool
                        .add_string(detail)
                        .map_err(class_file_error)?;
                    code.extend([
                        Instruction::New(error),
                        Instruction::Dup,
                        self.push_int(*kind as usize)?,
                        Instruction::Ldc_w(detail),
                    ]);
                    code.push(match class {
                        Some(class) => Instruction::Ldc_w(self.class(class)?),
                        None => Instruction::Aconst_null,
                    });
                    code.push(Instruction::Invokespecial(init));
                }
            }
            code.push(Instruction::Aastore);
        }
        let of = self.method_ref(
            SERVICE_LOADER,
            "__jrtOf",
            "(Ljava/lang/Class;[Ljava/lang/Object;)Ljava/util/ServiceLoader;",
        )?;
        code.push(Instruction::Invokestatic(of));
        code.push(Instruction::Areturn);
        Ok(code)
    }

    pub(crate) fn method(
        &mut self,
        access_flags: MethodAccessFlags,
        name: &str,
        descriptor: &str,
        max_stack: u16,
        max_locals: u16,
        code: Vec<Instruction>,
    ) -> Result<(), CompilerError> {
        let cp = &mut self.class.constant_pool;
        let name_index = cp.add_utf8(name).map_err(class_file_error)?;
        let descriptor_index = cp.add_utf8(descriptor).map_err(class_file_error)?;
        let code_name = cp.add_utf8("Code").map_err(class_file_error)?;
        self.class.methods.push(Method {
            access_flags,
            name_index,
            descriptor_index,
            attributes: vec![Attribute::Code {
                name_index: code_name,
                max_stack,
                max_locals,
                code,
                exception_table: Vec::new(),
                attributes: Vec::new(),
            }],
        });
        Ok(())
    }

    pub(crate) fn finish(self) -> Result<Vec<u8>, CompilerError> {
        let mut bytes = Vec::new();
        self.class.to_bytes(&mut bytes).map_err(class_file_error)?;
        Ok(bytes)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::resources::ResourceError;

    fn names(listing: Listing) -> Vec<String> {
        match listing {
            Listing::Names(names) => names.into_iter().map(|(_, n)| n).collect(),
            Listing::Malformed { .. } => panic!("malformed"),
        }
    }

    fn malformed(text: &[u8]) -> (usize, String) {
        match parse(text) {
            Listing::Malformed { line, reason } => (
                line,
                match reason {
                    Reason::Syntax => "syntax".to_owned(),
                    Reason::IllegalName(name) => name,
                },
            ),
            Listing::Names(_) => panic!("accepted"),
        }
    }

    /// A program that never mentions `ServiceLoader` gets no classes, and only the
    /// service files of the services the library loads are read for it.
    #[test]
    fn programs_without_service_loader_pay_nothing() {
        struct Unreadable;
        impl ResourceProvider for Unreadable {
            fn listing(&self) -> Vec<crate::resources::ResourceListing> {
                Vec::new()
            }
            fn read_resources(&self, _: &[String]) -> Result<Vec<Vec<u8>>, ResourceError> {
                unreachable!("no resource is read")
            }
            fn service_files(
                &self,
                names: &[String],
            ) -> Result<Vec<Vec<ServiceFile>>, ResourceError> {
                assert_eq!(
                    names,
                    [
                        "java.time.zone.ZoneRulesProvider",
                        "java.time.chrono.Chronology",
                        "java.nio.file.spi.FileTypeDetector",
                        "com.sun.net.httpserver.spi.HttpServerProvider",
                        "java.net.spi.URLStreamHandlerProvider",
                        "java.net.ContentHandlerFactory",
                        "java.lang.System$LoggerFinder",
                    ]
                );
                Ok(vec![Vec::new(); names.len()])
            }
        }
        let hello = Builder::new("Hello", &[]).unwrap().finish().unwrap();
        let plan = plan(
            &[hello],
            &|| Ok(Vec::new()),
            Some(&Unreadable),
            &Default::default(),
        )
        .unwrap();
        assert!(plan.classes.is_empty() && plan.problems.is_empty());

        let mut user = Builder::new("User", &[]).unwrap();
        user.class(SERVICE_LOADER).unwrap();
        let user = user.finish().unwrap();
        let plan = plan_for(&user);
        assert_eq!(plan.classes.len(), 1, "only the table, with no providers");
    }

    /// A class path that lists one service the library loads gets a table for all of them and a
    /// [`CLASS_PATH_PROVIDERS`] whose hooks pass the table's loaders on, even when no program class
    /// mentions `ServiceLoader`.
    #[test]
    fn a_listed_library_service_replaces_the_library_hook() {
        struct Chronologies;
        impl ResourceProvider for Chronologies {
            fn listing(&self) -> Vec<crate::resources::ResourceListing> {
                Vec::new()
            }
            fn read_resources(&self, _: &[String]) -> Result<Vec<Vec<u8>>, ResourceError> {
                Ok(Vec::new())
            }
            fn service_files(
                &self,
                names: &[String],
            ) -> Result<Vec<Vec<ServiceFile>>, ResourceError> {
                Ok(names
                    .iter()
                    .map(|name| match name.as_str() {
                        "java.time.chrono.Chronology" => vec![ServiceFile {
                            origin: format!("cp/{SERVICES}{name}"),
                            bytes: b"p.Missing\n".to_vec(),
                        }],
                        _ => Vec::new(),
                    })
                    .collect())
            }
        }
        let hello = Builder::new("Hello", &[]).unwrap().finish().unwrap();
        let plan = plan(
            &[hello],
            &|| Ok(Vec::new()),
            Some(&Chronologies),
            &Default::default(),
        )
        .unwrap();
        assert!(plan.problems.is_empty());
        let classes: Vec<ClassFile> = plan
            .classes
            .iter()
            .map(|bytes| ClassFile::from_slice(bytes).unwrap())
            .collect();
        let names: Vec<String> = classes
            .iter()
            .map(|c| c.class_name().unwrap().to_rust_string())
            .collect();
        assert_eq!(names, [SERVICE_TABLE, CLASS_PATH_PROVIDERS]);
        let hook = &classes[1];
        let code = |method: &str| {
            let m = hook
                .methods
                .iter()
                .find(|m| {
                    hook.constant_pool
                        .try_get_utf8(m.name_index)
                        .unwrap()
                        .to_str_lossy()
                        == method
                })
                .unwrap();
            match &m.attributes[0] {
                Attribute::Code { code, .. } => code.clone(),
                other => panic!("{other:?}"),
            }
        };
        let called = |method: &str| -> Vec<String> {
            code(method)
                .iter()
                .filter_map(|instruction| match instruction {
                    Instruction::Invokestatic(index) => {
                        let cp = &hook.constant_pool;
                        let (_, name_and_type) = cp.try_get_method_ref(*index).unwrap();
                        let (name, _) = cp.try_get_name_and_type(*name_and_type).unwrap();
                        Some(cp.try_get_utf8(*name).unwrap().to_str_lossy().into_owned())
                    }
                    _ => None,
                })
                .collect()
        };
        let zones = table_method("java/time/zone/ZoneRulesProvider");
        assert_eq!(
            called("registerZoneRulesProviders"),
            [zones.as_str(), "registerZoneRulesProviders"]
        );
        let load = table_method("java/time/chrono/Chronology");
        assert_eq!(called("chronology"), [load.as_str(), "chronology"]);
        assert_eq!(
            called("addChronologies"),
            [load.as_str(), "addChronologies"]
        );
        let detectors = table_method("java/nio/file/spi/FileTypeDetector");
        assert_eq!(
            called("fileTypeDetectors"),
            [detectors.as_str(), "fileTypeDetectors"]
        );
    }

    fn plan_for(class: &[u8]) -> ServicePlan {
        plan(
            &[class.to_vec()],
            &|| Ok(Vec::new()),
            None,
            &Default::default(),
        )
        .unwrap()
    }

    #[test]
    fn service_files_follow_the_jvm_format() {
        assert_eq!(
            names(parse(
                b"# c\n a.A1 # x\r\n\n\ta.A2\t\r a..b\na.\n_.x\na$b.C"
            )),
            ["a.A1", "a.A2", "a..b", "a.", "_.x", "a$b.C"]
        );
        assert_eq!(malformed(b"p.Ok\nbad name\n"), (2, "syntax".to_owned()));
        assert_eq!(malformed(b"p.Ok\tx\n"), (1, "syntax".to_owned()));
        assert_eq!(malformed(b"1p.Ok\n"), (1, "1p.Ok".to_owned()));
        assert_eq!(malformed(b".a\n"), (1, ".a".to_owned()));
        assert_eq!(malformed(b"a-b\n"), (1, "a-b".to_owned()));
        assert_eq!(malformed(b"p.\xff\n"), (1, "p.\u{FFFD}".to_owned()));
        assert_eq!(malformed(b"a/b\n"), (1, "a/b".to_owned()));
    }

    /// Names past a class file constant's limit neither fail the compile nor reach the table.
    #[test]
    fn overlong_names_fit_the_table() {
        struct Files(Vec<u8>);
        impl ResourceProvider for Files {
            fn listing(&self) -> Vec<crate::resources::ResourceListing> {
                Vec::new()
            }
            fn read_resources(&self, _: &[String]) -> Result<Vec<Vec<u8>>, ResourceError> {
                Ok(Vec::new())
            }
            fn service_files(
                &self,
                services: &[String],
            ) -> Result<Vec<Vec<ServiceFile>>, ResourceError> {
                Ok(services
                    .iter()
                    .map(|s| {
                        vec![ServiceFile {
                            origin: format!("x/{s}"),
                            bytes: self.0.clone(),
                        }]
                    })
                    .collect())
            }
        }
        let mut user = Builder::new("User", &[]).unwrap();
        user.class(SERVICE_LOADER).unwrap();
        let user = user.finish().unwrap();
        let long = "a".repeat(70_000);
        for text in [long.clone(), format!("-{long}")] {
            let plan = plan(
                std::slice::from_ref(&user),
                &|| Ok(Vec::new()),
                Some(&Files(text.into_bytes())),
                &Default::default(),
            )
            .unwrap();
            assert!(!plan.problems.is_empty());
            assert!(!plan.classes.is_empty());
        }
    }
}
