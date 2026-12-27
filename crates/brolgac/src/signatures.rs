//! The generic signature table, built for a program that asks a `Class` for a generic type.
//!
//! The JVM evaluates a signature when asked, in parts: the superclass, the interfaces, each type
//! variable's bounds, and each wildcard's bound. Each part gives types or throws, whatever the program does, so the
//! table holds the outcome of each and no name is looked up at run time. The order of the checks
//! is what probes of the JVM showed, and fixtures `GenericFaults` and `GenericScopeFaults`
//! compare it.
//!
//! `brolga.internal.Signatures` reads the records and names each constant below.

use std::{
    collections::{BTreeMap, BTreeSet},
    rc::Rc,
};

use brolga_frontend::{
    LoadFailure, MethodName, ProgramMetadata, SIGNATURES_HELPER,
    descriptor::{JvmType, MethodSignature, element_class, parse_method_descriptor},
    generic_signature::{
        ClassSignature, ClassType, ReferenceType, Refusal, TypeArgument, TypeParameter,
        class_signature, method_type_parameters,
    },
    mangle_method_symbol,
};
use rustc_hash::{FxHashMap, FxHashSet};

use crate::CompilerError;

// How a record starts.
const REFUSED: u8 = 0;
const READABLE: u8 = 1;
const TOO_DEEP_TO_READ: u8 = 2;

// How a part ends.
const TYPES: u8 = 0;
const TYPE_NOT_PRESENT: u8 = 1;
const NO_CLASS_DEFINITION: u8 = 2;
const MALFORMED_PARAMETERIZED: u8 = 3;
const FORMAT_ERROR: u8 = 4;
const TOO_DEEP: u8 = 5;
const TOO_MANY_DIMENSIONS: u8 = 6;
const NO_ENCLOSING_METHOD: u8 = 7;
const MALFORMED_ENCLOSING_METHOD: u8 = 8;
const ENDLESS_SCOPES: u8 = 9;

// The kinds of type.
const CLASS: u8 = 0;
const PARAMETERIZED: u8 = 1;
const ARRAY: u8 = 2;
const VARIABLE: u8 = 3;
const UNBOUNDED: u8 = 4;
const EXTENDS: u8 = 5;
const SUPER: u8 = 6;

/// The most dimensions an array class has (JVMS 4.3.2).
const MAX_DIMENSIONS: usize = 255;

/// What precedes the classes' addresses in the emitted table.
pub(crate) const HEADER: usize = 16;

/// What the runtime prints for a class the table has no entry for, after the records.
pub(crate) const MISSING_ENTRY: &[u8] = b"fatal: no generic signature entry for a class\n";

/// The most bytes the emitted table takes: its readers hold positions in an `int`.
const MAX_TABLE: usize = i32::MAX as usize;

/// Where a record of `length` bytes that follows `start` bytes of records ends, or `None` if the
/// table of `references` classes and those records is over [`MAX_TABLE`].
fn records_end(references: usize, start: usize, length: usize) -> Option<usize> {
    let end = start.checked_add(length)?;
    let table = references
        .checked_mul(8)?
        .checked_add(end)?
        .checked_add(HEADER + MISSING_ENTRY.len())?;
    (table <= MAX_TABLE).then_some(end)
}

/// Whether `symbol_exists` finds a method of the helper that reads signatures.
pub(crate) fn asked(symbol_exists: impl Fn(&str) -> bool) -> bool {
    [
        (
            "getGenericSuperclass",
            "(Ljava/lang/Class;)Ljava/lang/reflect/Type;",
        ),
        (
            "getGenericInterfaces",
            "(Ljava/lang/Class;)[Ljava/lang/reflect/Type;",
        ),
        (
            "getTypeParameters",
            "(Ljava/lang/Class;)[Ljava/lang/reflect/TypeVariable;",
        ),
    ]
    .iter()
    .any(|(name, descriptor)| {
        symbol_exists(&mangle_method_symbol(SIGNATURES_HELPER, name, descriptor))
    })
}

/// What a program that asks for generic types carries.
#[derive(Debug, Default, Clone)]
pub struct SignatureTable {
    /// The classes and array types the records refer to by position.
    pub(crate) references: Vec<String>,
    pub(crate) records: Vec<u8>,
    /// Each class that can have a `Class` object, with where its record starts if it needs one.
    /// A class outside this map has no answer, and asking it panics.
    pub(crate) classes: FxHashMap<String, Option<u32>>,
}

impl SignatureTable {
    /// The array types the table refers to.
    pub(crate) fn array_types(&self) -> impl Iterator<Item = String> {
        self.references
            .iter()
            .filter(|name| name.starts_with('['))
            .cloned()
    }
}

/// The table for a program in which each of `seeds`, a class's internal name or an array
/// descriptor, can have a `Class` object. It adds their supertypes and every class their
/// records name, and those of these. A class that only declares a variable gets a record of
/// its parameters and no answer of its own.
pub(crate) fn plan(
    metadata: &ProgramMetadata,
    seeds: BTreeSet<String>,
) -> Result<SignatureTable, CompilerError> {
    let mut planner = Planner {
        metadata,
        parsed: FxHashMap::default(),
        parsed_methods: FxHashMap::default(),
        unloadable_members: FxHashMap::default(),
        references: Vec::new(),
        reference_index: FxHashMap::default(),
        pending: seeds.into_iter().collect(),
        scopes: Vec::new(),
    };
    let mut seen = FxHashSet::default();
    let mut classes = Vec::new();
    let mut records = BTreeMap::new();
    let mut next = 0;
    // Ends because each class is listed once and each scope gets one record of its parameters.
    loop {
        if let Some(name) = planner.pending.get(next).cloned() {
            next += 1;
            if !seen.insert(name.clone()) {
                continue;
            }
            if name.starts_with('[') {
                if let Some(element) = element_class(&name) {
                    planner.pending.push(element.to_owned());
                }
                continue;
            }
            let Some(info) = metadata.get(&name) else {
                continue;
            };
            planner.pending.extend(info.super_name.clone());
            planner.pending.extend(info.interfaces.iter().cloned());
            // This replaces a record of the parameters alone, which starts the same way.
            if let Some(record) = planner.class_record(&name) {
                records.insert(Scope::Class(name.clone()), record);
            }
            classes.push(name);
        } else if let Some(scope) = planner.scopes.pop() {
            records
                .entry(scope)
                .or_insert_with_key(|scope| planner.scope_record(scope));
        } else {
            break;
        }
    }
    planner.assemble(classes, records)
}

/// A declaration that type variables belong to.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord)]
enum Scope {
    Class(String),
    /// A method of a class.
    Method(String, MethodName),
}

#[derive(Debug, Clone, PartialEq, Eq, Hash)]
struct Record {
    bytes: Vec<u8>,
    /// Where `bytes` waits for the offset of a scope's record.
    fixups: Vec<(usize, Scope)>,
    declares_variables: bool,
}

/// Why the JVM throws instead of giving a part of a signature.
#[derive(Clone)]
enum Fault {
    /// The type's name, and whether a missing class causes it rather than an unknown variable.
    TypeNotPresent(String, bool),
    /// The class's internal name, and whether it or a supertype is missing.
    NoClassDefinition(String, bool),
    /// The raw type's name and the formal and actual argument counts.
    Malformed(String, usize, usize),
    Format,
    TooDeep,
    TooManyDimensions,
    /// The class file names an enclosing method that the class does not have, and whether it
    /// names a constructor.
    NoEnclosingMethod(bool),
    /// The class names itself as what encloses it, and no method.
    MalformedEnclosingMethod,
    /// Classes enclose each other, and none declares the variable.
    EndlessScopes,
}

impl From<Refusal> for Fault {
    fn from(refusal: Refusal) -> Self {
        match refusal {
            Refusal::Format => Fault::Format,
            Refusal::TooDeep => Fault::TooDeep,
        }
    }
}

enum Node {
    Class(String),
    Parameterized {
        owner: Option<Box<Node>>,
        raw: String,
        arguments: Vec<Node>,
    },
    /// The dimensions and the element.
    Array(usize, Box<Node>),
    Variable(Scope, usize),
    Unbounded,
    /// A wildcard's bound is a part of its own, which only asking for the bounds evaluates.
    Extends(Result<Box<Node>, Fault>),
    Super(Result<Box<Node>, Fault>),
}

type Parsed<T> = Result<Rc<T>, Refusal>;

struct Planner<'a> {
    metadata: &'a ProgramMetadata,
    parsed: FxHashMap<String, Parsed<ClassSignature>>,
    parsed_methods: FxHashMap<(String, MethodName), Parsed<Vec<TypeParameter>>>,
    /// The first class that a class's constructors, or its other methods, name and that cannot
    /// be loaded.
    unloadable_members: FxHashMap<(String, bool), Option<Fault>>,
    references: Vec<String>,
    reference_index: FxHashMap<String, usize>,
    /// Classes still to be listed, in the order they were met.
    pending: Vec<String>,
    /// Scopes that a record's variables refer to.
    scopes: Vec<Scope>,
}

impl Planner<'_> {
    /// The parsed signature of `class`, or `None` without one.
    fn signature(&mut self, class: &str) -> Option<Parsed<ClassSignature>> {
        let text = self.metadata.signatures.get(class)?;
        Some(
            self.parsed
                .entry(class.to_owned())
                .or_insert_with(|| class_signature(text).map(Rc::new))
                .clone(),
        )
    }

    fn method_parameters(
        &mut self,
        class: &str,
        method: &MethodName,
    ) -> Option<Parsed<Vec<TypeParameter>>> {
        let key = (class.to_owned(), method.clone());
        let text = self.metadata.generic_methods.get(&key)?;
        Some(
            self.parsed_methods
                .entry(key)
                .or_insert_with(|| method_type_parameters(text).map(Rc::new))
                .clone(),
        )
    }

    /// Loads the class that a signature names.
    fn load(&self, class: &str) -> Result<(), Fault> {
        if self.metadata.get(class).is_none() {
            return Err(Fault::TypeNotPresent(class.replace('/', "."), true));
        }
        self.load_linked(class)
    }

    /// Loads a class that a class file's structure names: a declaring or enclosing class, or a
    /// type of a method's descriptor.
    fn load_linked(&self, class: &str) -> Result<(), Fault> {
        // An array class loads its element's, and is the one named when that is missing.
        if class.starts_with('[') {
            return match element_class(class) {
                Some(element) => self.load_linked(element).map_err(|fault| match fault {
                    Fault::NoClassDefinition(_, missing) => {
                        Fault::NoClassDefinition(class.to_owned(), missing)
                    }
                    other => other,
                }),
                None => Ok(()),
            };
        }
        if self.metadata.get(class).is_none() {
            return Err(Fault::NoClassDefinition(class.to_owned(), true));
        }
        match self.metadata.load_failure_of(class) {
            None => Ok(()),
            Some(LoadFailure::MissingSupertype(missing)) => {
                Err(Fault::NoClassDefinition(missing.supertype.clone(), true))
            }
            Some(_) => Err(Fault::NoClassDefinition(class.to_owned(), false)),
        }
    }

    /// The classes a method's signature names: the return type's, then the parameters'.
    fn named_by(signature: MethodSignature) -> impl Iterator<Item = String> {
        signature
            .return_type
            .into_iter()
            .chain(signature.params)
            .filter_map(|ty| match ty {
                JvmType::Reference(name) => element_class(&name).map(str::to_owned),
                _ => None,
            })
    }

    /// What the JVM does to find the method of `class` that encloses a class: it loads that
    /// descriptor's types, then those of every method beside it, or of every constructor for a
    /// constructor. A constructor is found by its parameters alone, so this returns the method
    /// found.
    fn find_enclosing(&mut self, class: &str, method: &MethodName) -> Result<MethodName, Fault> {
        // A field's descriptor, which the class file may hold.
        let mut wanted = parse_method_descriptor(&method.descriptor).map_err(|_| Fault::Format)?;
        let constructor = method.name == "<init>";
        if constructor {
            wanted.return_type = None;
        }
        for named in Self::named_by(wanted.clone()) {
            // An absent type of the enclosing method itself is a type that is not present.
            self.load(&named)?;
        }
        let metadata = self.metadata;
        // An array class has no methods of its own.
        let methods = metadata
            .get(class)
            .map_or(&[][..], |info| &info.methods[..]);
        let found = methods.iter().find(|m| {
            m.name == method.name
                && if constructor {
                    parse_method_descriptor(&m.descriptor)
                        .expect("a method descriptor parses")
                        .params
                        == wanted.params
                } else {
                    m.descriptor == method.descriptor
                }
        });
        let Some(found) = found else {
            return Err(Fault::NoEnclosingMethod(constructor));
        };
        let found = MethodName {
            name: found.name.clone(),
            descriptor: found.descriptor.clone(),
        };
        let key = (class.to_owned(), constructor);
        if !self.unloadable_members.contains_key(&key) {
            let fault = methods
                .iter()
                .filter(|m| m.name != "<clinit>" && (m.name == "<init>") == constructor)
                .flat_map(|m| {
                    let signature = parse_method_descriptor(&m.descriptor);
                    Self::named_by(signature.expect("a method descriptor parses"))
                })
                .find_map(|named| self.load_linked(&named).err());
            self.unloadable_members.insert(key.clone(), fault);
        }
        self.unloadable_members[&key].clone().map_or(Ok(found), Err)
    }

    /// What encloses `scope`, loading what the JVM loads to reach it. Whether a class is static
    /// makes no difference (fixture `GenericTypes`).
    fn outer(&mut self, scope: Scope) -> Result<Option<Scope>, Fault> {
        let class = match scope {
            Scope::Method(class, _) => return Ok(Some(Scope::Class(class))),
            Scope::Class(class) => class,
        };
        let metadata = self.metadata;
        if let Some(enclosing) = metadata.enclosing_classes.get(&class) {
            self.load_linked(&enclosing.class)?;
            // A class initializer is no method, so it counts as none.
            let method = enclosing.method.as_ref().filter(|m| m.name != "<clinit>");
            return Ok(Some(match method {
                Some(method) => {
                    let found = self.find_enclosing(&enclosing.class, method)?;
                    Scope::Method(enclosing.class.clone(), found)
                }
                None if enclosing.class == class => return Err(Fault::MalformedEnclosingMethod),
                None => Scope::Class(enclosing.class.clone()),
            }));
        }
        let Some(declaring) = metadata.declaring_classes.get(&class) else {
            return Ok(None);
        };
        self.load_linked(declaring)?;
        Ok(Some(Scope::Class(declaring.clone())))
    }

    /// The variable `name` as seen from `scope`: in it, or in what encloses it.
    fn variable(&mut self, scope: &Scope, name: &str) -> Result<Node, Fault> {
        let mut at = Some(scope.clone());
        // Class files can claim to enclose each other, so each scope is looked in once.
        let mut path = Vec::new();
        let mut visited = FxHashMap::default();
        while let Some(scope) = at {
            if let Some(&from) = visited.get(&scope) {
                // A loop of `InnerClasses` entries alone ends the search, as on the JVM.
                let enclosing = &self.metadata.enclosing_classes;
                if path[from..]
                    .iter()
                    .any(|s| matches!(s, Scope::Class(class) if enclosing.contains_key(class)))
                {
                    return Err(Fault::EndlessScopes);
                }
                break;
            }
            visited.insert(scope.clone(), path.len());
            path.push(scope.clone());
            let position =
                |parameters: &[TypeParameter]| parameters.iter().position(|p| p.name == name);
            let found = match &scope {
                Scope::Class(class) => match self.signature(class) {
                    None => None,
                    Some(signature) => position(&signature?.parameters),
                },
                Scope::Method(class, method) => match self.method_parameters(class, method) {
                    None => None,
                    Some(parameters) => position(&parameters?),
                },
            };
            if let Some(position) = found {
                return Ok(Node::Variable(scope, position));
            }
            at = self.outer(scope)?;
        }
        Err(Fault::TypeNotPresent(name.to_owned(), false))
    }

    fn reference(&mut self, scope: &Scope, ty: &ReferenceType) -> Result<Node, Fault> {
        match ty {
            ReferenceType::Class(class) => self.class_type(scope, class),
            ReferenceType::Variable(name) => self.variable(scope, name),
            ReferenceType::Primitive(descriptor) => Ok(Node::Class(descriptor.to_string())),
            ReferenceType::Array {
                dimensions,
                element,
            } => Ok(match self.reference(scope, element)? {
                // An array of a class is itself a class.
                Node::Class(_) if *dimensions > MAX_DIMENSIONS => {
                    return Err(Fault::TooManyDimensions);
                }
                Node::Class(name) => {
                    let brackets = "[".repeat(*dimensions);
                    Node::Class(if matches!(**element, ReferenceType::Primitive(_)) {
                        format!("{brackets}{name}")
                    } else {
                        format!("{brackets}L{name};")
                    })
                }
                other => Node::Array(*dimensions, Box::new(other)),
            }),
        }
    }

    fn arguments(&mut self, scope: &Scope, arguments: &[TypeArgument]) -> Result<Vec<Node>, Fault> {
        arguments
            .iter()
            .map(|argument| {
                Ok(match argument {
                    TypeArgument::Any => Node::Unbounded,
                    TypeArgument::Extends(ty) => {
                        Node::Extends(self.reference(scope, ty).map(Box::new))
                    }
                    TypeArgument::Super(ty) => Node::Super(self.reference(scope, ty).map(Box::new)),
                    TypeArgument::Exact(ty) => self.reference(scope, ty)?,
                })
            })
            .collect()
    }

    fn check_count(&mut self, raw: &str, actual: usize) -> Result<(), Fault> {
        let formal = match self.signature(raw) {
            None => 0,
            Some(signature) => signature?.parameters.len(),
        };
        if formal == actual {
            Ok(())
        } else {
            Err(Fault::Malformed(raw.replace('/', "."), formal, actual))
        }
    }

    fn class_type(&mut self, scope: &Scope, class: &ClassType) -> Result<Node, Fault> {
        let mut raw = class.name.clone();
        self.load(&raw)?;
        if class.arguments.is_empty() {
            return Ok(Node::Class(raw));
        }
        let owner = match self.metadata.declaring_classes.get(&raw).cloned() {
            None => None,
            Some(outer) => {
                self.load_linked(&outer)?;
                Some(Box::new(Node::Class(outer)))
            }
        };
        let arguments = self.arguments(scope, &class.arguments)?;
        self.check_count(&raw, arguments.len())?;
        let mut here = Node::Parameterized {
            owner,
            raw: raw.clone(),
            arguments,
        };
        for (name, arguments) in &class.inner {
            raw = format!("{raw}${name}");
            self.load(&raw)?;
            let arguments = self.arguments(scope, arguments)?;
            self.check_count(&raw, arguments.len())?;
            here = Node::Parameterized {
                owner: Some(Box::new(here)),
                raw: raw.clone(),
                arguments,
            };
        }
        Ok(here)
    }

    fn index_of(&mut self, class: &str) -> usize {
        if let Some(&index) = self.reference_index.get(class) {
            return index;
        }
        let index = self.references.len();
        self.references.push(class.to_owned());
        self.reference_index.insert(class.to_owned(), index);
        self.pending.push(class.to_owned());
        index
    }

    fn encode_type(&mut self, record: &mut Record, node: &Node) {
        match node {
            Node::Class(name) => {
                record.bytes.push(CLASS);
                // A primitive type only appears as the element of an array.
                let index = self.index_of(name);
                number(&mut record.bytes, index);
            }
            Node::Parameterized {
                owner,
                raw,
                arguments,
            } => {
                record.bytes.push(PARAMETERIZED);
                record.bytes.push(u8::from(owner.is_some()));
                if let Some(owner) = owner {
                    self.encode_type(record, owner);
                }
                let index = self.index_of(raw);
                number(&mut record.bytes, index);
                number(&mut record.bytes, arguments.len());
                for argument in arguments {
                    self.encode_type(record, argument);
                }
            }
            Node::Array(dimensions, element) => {
                record.bytes.push(ARRAY);
                number(&mut record.bytes, *dimensions);
                self.encode_type(record, element);
            }
            Node::Variable(scope, position) => {
                record.bytes.push(VARIABLE);
                self.scopes.push(scope.clone());
                record.fixups.push((record.bytes.len(), scope.clone()));
                record.bytes.extend_from_slice(&[0; 4]);
                number(&mut record.bytes, *position);
            }
            Node::Unbounded => record.bytes.push(UNBOUNDED),
            Node::Extends(bound) => {
                record.bytes.push(EXTENDS);
                self.part(record, bound.as_ref().map(|b| std::slice::from_ref(&**b)));
            }
            Node::Super(bound) => {
                record.bytes.push(SUPER);
                self.part(record, bound.as_ref().map(|b| std::slice::from_ref(&**b)));
            }
        }
    }

    /// Appends a part to `record`: its length, then `types` or why there are none.
    fn part(&mut self, record: &mut Record, types: Result<&[Node], &Fault>) {
        let mut part = Record {
            bytes: Vec::new(),
            fixups: Vec::new(),
            declares_variables: false,
        };
        match types {
            Ok(types) => {
                part.bytes.push(TYPES);
                number(&mut part.bytes, types.len());
                for ty in types {
                    self.encode_type(&mut part, ty);
                }
            }
            Err(Fault::TypeNotPresent(name, missing_class)) => {
                part.bytes.push(TYPE_NOT_PRESENT);
                string(&mut part.bytes, name);
                part.bytes.push(u8::from(*missing_class));
            }
            Err(Fault::NoClassDefinition(name, missing_class)) => {
                part.bytes.push(NO_CLASS_DEFINITION);
                string(&mut part.bytes, name);
                part.bytes.push(u8::from(*missing_class));
            }
            Err(Fault::Malformed(raw, formal, actual)) => {
                part.bytes.push(MALFORMED_PARAMETERIZED);
                string(&mut part.bytes, raw);
                number(&mut part.bytes, *formal);
                number(&mut part.bytes, *actual);
            }
            Err(Fault::Format) => part.bytes.push(FORMAT_ERROR),
            Err(Fault::TooDeep) => part.bytes.push(TOO_DEEP),
            Err(Fault::TooManyDimensions) => part.bytes.push(TOO_MANY_DIMENSIONS),
            Err(Fault::NoEnclosingMethod(constructor)) => {
                part.bytes.push(NO_ENCLOSING_METHOD);
                part.bytes.push(u8::from(*constructor));
            }
            Err(Fault::MalformedEnclosingMethod) => part.bytes.push(MALFORMED_ENCLOSING_METHOD),
            Err(Fault::EndlessScopes) => part.bytes.push(ENDLESS_SCOPES),
        }
        number(&mut record.bytes, part.bytes.len());
        let start = record.bytes.len();
        record.bytes.extend(part.bytes);
        record.fixups.extend(
            part.fixups
                .into_iter()
                .map(|(at, scope)| (start + at, scope)),
        );
    }

    fn parameters(&mut self, record: &mut Record, scope: &Scope, parameters: &[TypeParameter]) {
        record.declares_variables = !parameters.is_empty();
        number(&mut record.bytes, parameters.len());
        for parameter in parameters {
            string(&mut record.bytes, &parameter.name);
            let bounds = parameter
                .bounds
                .iter()
                .map(|bound| self.reference(scope, bound))
                .collect::<Result<Vec<_>, _>>();
            self.part(record, bounds.as_deref());
        }
    }

    /// The record of `class`, or `None` when it has no signature and no interface.
    fn class_record(&mut self, class: &str) -> Option<Record> {
        let signature = self.signature(class);
        let interfaces = &self.metadata.get(class)?.interfaces;
        if signature.is_none() && interfaces.is_empty() {
            return None;
        }
        let mut record = Record {
            bytes: vec![READABLE],
            fixups: Vec::new(),
            declares_variables: false,
        };
        match signature {
            Some(Err(Refusal::Format)) => record.bytes = vec![REFUSED],
            Some(Err(Refusal::TooDeep)) => record.bytes = vec![TOO_DEEP_TO_READ],
            Some(Ok(signature)) => {
                let scope = Scope::Class(class.to_owned());
                self.parameters(&mut record, &scope, &signature.parameters);
                let superclass = self
                    .class_type(&scope, &signature.superclass)
                    .map(|superclass| [superclass]);
                self.part(&mut record, superclass.as_ref().map(<[Node; 1]>::as_slice));
                let interfaces = signature
                    .interfaces
                    .iter()
                    .map(|interface| self.class_type(&scope, interface))
                    .collect::<Result<Vec<_>, _>>();
                self.part(&mut record, interfaces.as_deref());
            }
            None => {
                // No type parameters, and an empty superclass: `getSuperclass` answers.
                let interfaces = interfaces.clone();
                number(&mut record.bytes, 0);
                self.part(&mut record, Ok(&[]));
                let interfaces = interfaces
                    .into_iter()
                    // A library class may name an interface of the JDK that the library lacks.
                    .filter(|name| self.metadata.get(name).is_some())
                    .map(Node::Class)
                    .collect::<Vec<_>>();
                self.part(&mut record, Ok(&interfaces));
            }
        }
        Some(record)
    }

    /// A record of the type parameters of `scope`, in which a variable was found.
    fn scope_record(&mut self, scope: &Scope) -> Record {
        let mut record = Record {
            bytes: vec![READABLE],
            fixups: Vec::new(),
            declares_variables: true,
        };
        match scope {
            Scope::Class(class) => {
                let signature = self
                    .signature(class)
                    .and_then(Result::ok)
                    .expect("a variable was found in this signature");
                self.parameters(&mut record, scope, &signature.parameters);
            }
            Scope::Method(class, method) => {
                let parameters = self
                    .method_parameters(class, method)
                    .and_then(Result::ok)
                    .expect("a variable was found among these parameters");
                self.parameters(&mut record, scope, &parameters);
            }
        }
        record
    }

    /// Places the records of `classes`, then those of the other scopes, equal ones once unless
    /// their variables tell them apart, and writes the offsets that variables refer to.
    fn assemble(
        self,
        classes: Vec<String>,
        mut records: BTreeMap<Scope, Record>,
    ) -> Result<SignatureTable, CompilerError> {
        let references = self.references.len();
        let mut scopes: FxHashMap<Scope, u32> = FxHashMap::default();
        let mut shared: FxHashMap<Record, u32> = FxHashMap::default();
        let mut fixups = Vec::new();
        let mut offsets = FxHashMap::default();
        let mut bytes: Vec<u8> = Vec::new();
        let mut place = |record: Record| {
            if !record.declares_variables
                && let Some(&at) = shared.get(&record)
            {
                return Ok(at);
            }
            let at = bytes.len();
            records_end(references, at, record.bytes.len())
                .ok_or(CompilerError::SignatureTableTooLarge)?;
            bytes.extend_from_slice(&record.bytes);
            fixups.extend(
                record
                    .fixups
                    .iter()
                    .map(|(offset, scope)| (at + offset, scope.clone())),
            );
            let at = u32::try_from(at).expect("the table's size was checked");
            if !record.declares_variables {
                shared.insert(record, at);
            }
            Ok::<_, CompilerError>(at)
        };
        for name in classes {
            let scope = Scope::Class(name.clone());
            let at = records.remove(&scope).map(&mut place).transpose()?;
            if let Some(at) = at {
                scopes.insert(scope, at);
            }
            offsets.insert(name, at);
        }
        for (scope, record) in records {
            let at = place(record)?;
            scopes.insert(scope, at);
        }
        for (at, scope) in fixups {
            let target = scopes[&scope];
            bytes[at..at + 4].copy_from_slice(&target.to_le_bytes());
        }
        Ok(SignatureTable {
            references: self.references,
            records: bytes,
            classes: offsets,
        })
    }
}

/// Appends `value` in groups of seven bits, the low ones first.
fn number(out: &mut Vec<u8>, mut value: usize) {
    loop {
        let low = u8::try_from(value & 0x7f).expect("seven bits fit a byte");
        value >>= 7;
        out.push(if value == 0 { low } else { low | 0x80 });
        if value == 0 {
            break;
        }
    }
}

/// Appends the count of `text`'s UTF-16 units, then each.
fn string(out: &mut Vec<u8>, text: &str) {
    number(out, text.encode_utf16().count());
    for unit in text.encode_utf16() {
        number(out, usize::from(unit));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_table_stays_within_what_an_int_reaches() {
        let fixed = HEADER + MISSING_ENTRY.len();
        let last = MAX_TABLE - fixed;
        assert_eq!(records_end(0, last - 1, 1), Some(last));
        assert_eq!(records_end(0, last, 1), None);
        assert_eq!(records_end(1, last - 8, 1), None);
        assert_eq!(records_end(1, last - 9, 1), Some(last - 8));
        assert_eq!(records_end(0, usize::MAX, 1), None);
        assert_eq!(records_end(usize::MAX, 0, 1), None);
    }
}
