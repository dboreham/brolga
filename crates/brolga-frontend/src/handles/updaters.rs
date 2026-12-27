//! The atomic field updaters. A `newUpdater` call is a call of a generated `find` method, which
//! holds its answer when the class, name and value class are constants and otherwise searches the
//! fields they leave. Each field an updater can be made for gets a generated subclass of the
//! public class. Its methods check their arguments and call the reads and writes that a
//! `VarHandle` of the field calls, so the memory order and atomicity of both are decided in
//! [`access`], and every analysis sees an updater's write as the write it is.
//!
//! What each check throws and the order of the checks are what the `FieldUpdaterChecks` fixture
//! prints on a JVM.

mod generate;

use rustc_hash::{FxHashMap, FxHashSet};
use std::collections::BTreeSet;

use ristretto_classfile::ClassFile;

use super::{
    Body, Site, bodies,
    classes::{Classes, nest_hosts},
    flow, method_references,
    var_handles::{Fields, Find},
};
use crate::{
    FrontendError,
    facts::ClassFacts,
    frames::is_library_class,
    hierarchy::{MethodInfo, builtin_classes},
};

pub(crate) const INTEGER: &str = "java/util/concurrent/atomic/AtomicIntegerFieldUpdater";
pub(crate) const LONG: &str = "java/util/concurrent/atomic/AtomicLongFieldUpdater";
pub(crate) const REFERENCE: &str = "java/util/concurrent/atomic/AtomicReferenceFieldUpdater";
pub(crate) const NEW_UPDATER: &str = "newUpdater";
/// The name of the generated method that stands for a `newUpdater` call, with its descriptor.
pub(crate) const GENERATED_FIND: &str = "find";
/// The class of a call whose arguments are constants.
const LOOKUP_PREFIX: &str = "brolga/internal/UpdaterLookup$";
/// The class of a call that finds its field by a value known only at run time.
const SEARCH_PREFIX: &str = "brolga/internal/UpdaterSearch$";

pub(super) fn is_search_class(owner: &str) -> bool {
    owner.starts_with(SEARCH_PREFIX)
}

/// Which of the three classes.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub(super) enum Updater {
    Integer,
    Long,
    Reference,
}

impl Updater {
    const ALL: [Self; 3] = [Self::Integer, Self::Long, Self::Reference];

    fn of(class: &str) -> Option<Self> {
        match class {
            INTEGER => Some(Self::Integer),
            LONG => Some(Self::Long),
            REFERENCE => Some(Self::Reference),
            _ => None,
        }
    }

    pub(super) fn class(self) -> &'static str {
        match self {
            Self::Integer => INTEGER,
            Self::Long => LONG,
            Self::Reference => REFERENCE,
        }
    }

    pub(super) fn descriptor(self) -> String {
        let value_class = if self == Self::Reference {
            "Ljava/lang/Class;"
        } else {
            ""
        };
        format!(
            "(Ljava/lang/Class;{value_class}Ljava/lang/String;)L{};",
            self.class()
        )
    }
}

/// What a call's constants say about the updater it asks for.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
pub(super) struct Query {
    pub(super) updater: Updater,
    /// The class that makes the call, whose access decides.
    pub(super) caller: String,
    pub(super) class: Option<String>,
    pub(super) name: Option<String>,
    /// The descriptor of the value class of a reference updater.
    pub(super) value: Option<String>,
}

impl Query {
    pub(super) fn is_constant(&self) -> bool {
        self.class.is_some()
            && self.name.is_some()
            && (self.updater != Updater::Reference || self.value.is_some())
    }
}

/// What a program with updaters adds.
#[derive(Debug, Default)]
pub(crate) struct UpdaterPlan {
    pub(crate) classes: Vec<ClassFile<'static>>,
    pub(crate) finds: FxHashMap<Site, Find>,
}

/// The class a class literal or a primitive `TYPE` names. A primitive type keeps its keyword,
/// which no class is called.
fn class_of(value: &flow::Value) -> Option<String> {
    Some(match value {
        flow::Value::Class(class) => class.clone(),
        flow::Value::Primitive(letter) => match letter {
            'Z' => "boolean",
            'B' => "byte",
            'C' => "char",
            'S' => "short",
            'I' => "int",
            'J' => "long",
            'F' => "float",
            'D' => "double",
            _ => return None,
        }
        .to_owned(),
        _ => return None,
    })
}

/// The updater class whose `newUpdater` a call names, through `class` itself or a subclass that
/// inherits it (JVMS §5.4.3.3).
fn factory(classes: &Classes<'_>, class: &str, descriptor: &str) -> Option<Updater> {
    let mut class = class;
    loop {
        if let Some(updater) = Updater::of(class) {
            return (descriptor == updater.descriptor()).then_some(updater);
        }
        let info = classes.get(class)?;
        let hidden = |m: &MethodInfo| m.name == NEW_UPDATER && m.descriptor == descriptor;
        if info.methods.iter().any(hidden) {
            return None;
        }
        class = info.super_name.as_deref()?;
    }
}

/// Reads the `newUpdater` calls of `body` into `finds`.
fn scan_body(
    classes: &Classes<'_>,
    body: &Body<'_, '_>,
    finds: &mut Vec<(Site, Query)>,
) -> Result<(), FrontendError> {
    let called = |index: usize| {
        let (class, name, descriptor) = body.invoked(&body.instructions[index])?;
        (name == NEW_UPDATER)
            .then(|| factory(classes, &class, &descriptor))
            .flatten()
    };
    let at: Vec<usize> = (0..body.instructions.len())
        .filter(|&index| called(index).is_some())
        .collect();
    if at.is_empty() {
        return Ok(());
    }
    for (&index, stack) in at.iter().zip(body.stacks_before(&at)?) {
        let updater = called(index).expect("the site is a newUpdater call");
        // The name is on top, the value class of a reference updater below it, then the class.
        let stack = stack.unwrap_or_default();
        let mut top = stack.iter().rev();
        let name = match top.next() {
            Some(flow::Value::Text(name)) => Some(name.clone()),
            _ => None,
        };
        let value = (updater == Updater::Reference)
            .then(|| top.next().and_then(flow::field_descriptor))
            .flatten();
        let class = top.next().and_then(class_of);
        finds.push((
            Site {
                class: body.class.clone(),
                name: body.name.clone(),
                descriptor: body.descriptor.clone(),
                instruction: index,
            },
            Query {
                updater,
                caller: body.class.clone(),
                class,
                name,
                value,
            },
        ));
    }
    Ok(())
}

/// The generated classes and `newUpdater` sites of a program, or nothing for one that makes no
/// updater. `class_files` are the classes being compiled and `facts` those of every loaded class.
pub(crate) fn plan(
    class_files: &[ClassFile],
    facts: &[ClassFacts],
) -> Result<UpdaterPlan, FrontendError> {
    let mut program = Vec::new();
    for cf in class_files {
        if !is_library_class(&cf.class_name()?.to_rust_string()) {
            program.push(cf);
        }
    }
    let makes = program.iter().any(|cf| {
        method_references(cf).iter().any(|(_, name, descriptor)| {
            name == NEW_UPDATER && Updater::ALL.iter().any(|u| *descriptor == u.descriptor())
        })
    });
    if !makes {
        return Ok(UpdaterPlan::default());
    }

    let mut program_classes = BTreeSet::new();
    for cf in &program {
        program_classes.insert(cf.class_name()?.to_rust_string());
    }
    let mut interfaces = FxHashSet::default();
    for class in facts {
        if class.info.is_interface {
            interfaces.insert(class.info.name.as_str());
        }
    }
    let fields = Fields {
        classes: Classes {
            loaded: facts
                .iter()
                .map(|class| (class.info.name.as_str(), &class.info))
                .collect(),
            builtin: builtin_classes(),
            nest_hosts: nest_hosts(facts),
        },
        lookup_classes: BTreeSet::new(),
    };
    let mut finds = Vec::new();
    for cf in &program {
        for body in bodies(cf)? {
            scan_body(&fields.classes, &body, &mut finds)?;
        }
    }
    finds.sort();
    generate::generate(&fields, &program_classes, &interfaces, finds)
}
