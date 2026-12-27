//! Resource bundle classes, found at compile time. `ResourceBundle.getBundle` finds a class
//! bundle by name at run time; a compiled program can create only classes it was built with. So
//! for each string constant that a program class mentioning `getBundle` holds, the compiler
//! looks for class path classes named that base name or the base name followed by `_`, keeps
//! those the JVM would instantiate, and generates [`BUNDLE_TABLE`] methods that pass them to the
//! library. The lifter sends a `getBundle` call whose name is such a constant to its method, so a
//! bundle class is compiled only when a reachable lookup can find it.
//!
//! The JVM, by probe, skips a class of a bundle's name that is not a `ResourceBundle`, is
//! abstract, or has no public no-argument constructor, and creates one that is not public. A
//! base name with a `/` names no class. Properties bundles are resources, embedded by the
//! resource plan.
//!
//! A class of a bundle's name that cannot be loaded, itself or through a supertype, gets a
//! factory, so a build that can reach the lookup names the file. Where a properties file stands
//! in for it, the lookup succeeds on the JVM, so the table holds its name instead and creating it
//! throws, as a direct `newBundle` call does for every such class.
//!
//! A direct `ResourceBundle.Control.newBundle` call may name any class, with a name built at run
//! time, and throws for one that cannot be a bundle. So a program with a class that calls it also
//! gets a `BundleFactory` whose `declared` lists every program class: a factory for each bundle class
//! that can be created, and the names of the others.

use std::collections::{BTreeMap, BTreeSet};

use brolga_frontend::bundles::{
    BUNDLE_FACTORY, BUNDLE_TABLE, GET_BUNDLE_DESCRIPTORS, HIDDEN_GET_BUNDLE, NEW_BUNDLE,
    NEW_BUNDLE_DESCRIPTOR, RESOURCE_BUNDLE, hidden_descriptor, table_method,
};
use brolga_frontend::descriptor::parse_method_descriptor;
use ristretto_classfile::{
    ClassAccessFlags, ClassFile, Constant, MethodAccessFlags, attributes::Instruction,
};
use rustc_hash::FxHashSet;

use crate::{
    CompilerError,
    resources::ResourceProvider,
    services::{
        Builder, ClassIndex, FACTORY as SERVICE_FACTORY, build_index, bundle_factory_class,
        cannot_load, is_subtype,
    },
    unloadable::Unloadable,
};

/// The classes a compile adds for resource bundles, and what they stand for.
#[derive(Debug, Default)]
pub struct BundlePlan {
    pub classes: Vec<Vec<u8>>,
    /// For `--why`: each bundle's table method as `class.method`, and each factory class.
    pub names: BTreeMap<String, String>,
}

/// The classes that hold each base name's bundle classes, and the list for direct `newBundle`
/// calls, with what each stands for; empty when no lookup can find a class.
pub fn plan(
    program: &[Vec<u8>],
    stdlib: &dyn Fn() -> Result<Vec<Vec<u8>>, CompilerError>,
    resources: Option<&dyn ResourceProvider>,
    unloadable: &Unloadable,
) -> Result<BundlePlan, CompilerError> {
    let bases = candidate_bases(program);
    let direct = calls_new_bundle(program);
    if bases.is_empty() && !direct {
        return Ok(BundlePlan::default());
    }
    let names: BTreeSet<String> = program
        .iter()
        .filter_map(|bytes| {
            let class = ClassFile::from_slice(bytes).ok()?;
            let name = class.constant_pool.try_get_class(class.this_class).ok()?;
            Some(name.to_str_lossy().into_owned())
        })
        // A class whose file cannot be loaded may be a bundle the program asks for.
        .chain(unloadable.names().map(str::to_owned))
        .collect();
    let mut matches: BTreeMap<&str, Vec<&str>> = BTreeMap::new();
    for base in &bases {
        if base.contains('/') || base.is_empty() {
            continue;
        }
        let internal = base.replace('.', "/");
        let prefix = format!("{internal}_");
        let found: Vec<&str> = names
            .get(&internal)
            .into_iter()
            .chain(
                names
                    .range(prefix.clone()..)
                    .take_while(|n| n.starts_with(&prefix)),
            )
            .map(String::as_str)
            .collect();
        if !found.is_empty() {
            matches.insert(base, found);
        }
    }
    if matches.is_empty() && !direct {
        return Ok(BundlePlan::default());
    }
    let index = build_index(program, &stdlib()?);
    let mut tables: BTreeMap<&str, Vec<Listed>> = BTreeMap::new();
    // Listed only when some class cannot be loaded.
    let mut files: Option<FxHashSet<String>> = None;
    for (base, found) in matches {
        let base_name_length = base.len();
        let bundles: Vec<Listed> = found
            .into_iter()
            .filter_map(|class| {
                if !cannot_load(&index, class, unloadable) {
                    return matches!(kind(&index, class), Kind::Bundle)
                        .then_some(Listed::Class(class));
                }
                let files = files.get_or_insert_with(|| {
                    let listing = resources.map(|r| r.listing()).unwrap_or_default();
                    listing.into_iter().map(|file| file.name).collect()
                });
                Some(if has_properties(files, class, base_name_length) {
                    Listed::Throws(class)
                } else {
                    Listed::Class(class)
                })
            })
            .collect();
        if !bundles.is_empty() {
            tables.insert(base, bundles);
        }
    }
    let mut declared = Vec::new();
    let mut others = Vec::new();
    if direct {
        // The compiler's generated classes and `module-info` are no one's to name.
        for class in names
            .iter()
            .map(String::as_str)
            .filter(|name| !is_library(name) && !name.ends_with("-info"))
        {
            if cannot_load(&index, class, unloadable) {
                others.push(listed_name(CANNOT_LOAD, class));
                continue;
            }
            match kind(&index, class) {
                Kind::Bundle => declared.push(class),
                Kind::Refused(letter) => others.push(listed_name(letter, class)),
            }
        }
    }
    if tables.is_empty() && !direct {
        return Ok(BundlePlan::default());
    }
    let created = tables.values().flatten().filter_map(|listed| match listed {
        Listed::Class(class) => Some(*class),
        Listed::Throws(_) => None,
    });
    let factories = factory_names(created.chain(declared.iter().copied()));
    let mut classes = Vec::new();
    let mut names = BTreeMap::new();
    if !tables.is_empty() {
        classes.push(table_class(&tables, &factories)?);
        names.extend(tables.keys().map(|base| {
            (
                format!("{BUNDLE_TABLE}.{}", table_method(base)),
                format!("the bundles named {base}"),
            )
        }));
        names.insert(BUNDLE_TABLE.to_owned(), "the bundle table".to_owned());
    }
    if direct {
        classes.push(declared_class(&declared, &factories, &others)?);
        names.insert(
            BUNDLE_FACTORY.to_owned(),
            "the classes a newBundle call can name".to_owned(),
        );
    }
    for (class, factory) in &factories {
        classes.push(bundle_factory_class(factory, class)?);
        let bundle = bundle_of(&tables, class);
        let what = if bundle.is_empty() {
            "a bundle class a newBundle call can name".to_owned()
        } else {
            format!("a class of bundle {bundle}")
        };
        names.insert(factory.clone(), what);
    }
    Ok(BundlePlan { classes, names })
}

/// A class in a base name's table.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Listed<'a> {
    /// Created by its factory.
    Class(&'a str),
    /// Cannot be loaded, and a properties file stands in for it.
    Throws(&'a str),
}

/// `BundleFactory.declared`'s letter for a class that cannot be loaded.
const CANNOT_LOAD: char = 'n';

/// One class in a string of names, as `BundleFactory.declared` describes it.
fn listed_name(letter: char, class: &str) -> String {
    format!("{letter}{}\n", class.replace('/', "."))
}

/// Whether a properties file has the name of `class`, or of a parent of it down to the base name,
/// which is the first `base` bytes. A lookup that tries `class` then finds a bundle without it.
fn has_properties(files: &FxHashSet<String>, class: &str, base: usize) -> bool {
    let mut name = class;
    loop {
        if files.contains(&format!("{name}.properties")) {
            return true;
        }
        match name.rfind('_') {
            Some(end) if end >= base => name = &name[..end],
            _ => return false,
        }
    }
}

/// What a direct `newBundle` call makes of a program class.
enum Kind {
    Bundle,
    /// It throws; the letter is `BundleFactory.declared`'s for the reason.
    Refused(char),
}

/// The checks in the order the JVM makes them (fixture BundleDirect).
fn kind(index: &ClassIndex, class: &str) -> Kind {
    let Some(summary) = index.get(class) else {
        return Kind::Refused('c');
    };
    if !is_subtype(index, class, RESOURCE_BUNDLE) {
        Kind::Refused('c')
    } else if !summary.public_no_arg_constructor {
        Kind::Refused(if summary.no_arg_constructor { 'a' } else { 'i' })
    } else if summary.access.contains(ClassAccessFlags::ABSTRACT) {
        Kind::Refused('i')
    } else {
        Kind::Bundle
    }
}

/// Whether `class` is in one of the library's packages. Loose input class files can hold the
/// library's own classes, as the differential tests' JIT run does.
fn is_library(class: &str) -> bool {
    [
        "java/",
        "javax/",
        "jdk/",
        "com/sun/net/httpserver/",
        "brolga/",
    ]
    .iter()
    .any(|package| class.starts_with(package))
}

/// Whether a program class refers to a method with `newBundle`'s name and descriptor. The
/// library's own call, in `getBundle`, does not count.
fn calls_new_bundle(program: &[Vec<u8>]) -> bool {
    let method = memchr::memmem::Finder::new(NEW_BUNDLE);
    program.iter().any(|bytes| {
        if method.find(bytes).is_none() {
            return false;
        }
        // A class that does not parse is reported by the lifter.
        let Ok(class) = ClassFile::from_slice(bytes) else {
            return false;
        };
        let cp = &class.constant_pool;
        if cp
            .try_get_class(class.this_class)
            .is_ok_and(|name| is_library(&name.to_str_lossy()))
        {
            return false;
        }
        cp.iter().any(|constant| {
            let (Constant::MethodRef {
                name_and_type_index,
                ..
            }
            | Constant::InterfaceMethodRef {
                name_and_type_index,
                ..
            }) = constant
            else {
                return false;
            };
            cp.try_get_name_and_type(*name_and_type_index)
                .is_ok_and(|(name, descriptor)| {
                    cp.try_get_utf8(*name)
                        .is_ok_and(|n| n.to_str_lossy() == NEW_BUNDLE)
                        && cp
                            .try_get_utf8(*descriptor)
                            .is_ok_and(|d| d.to_str_lossy() == NEW_BUNDLE_DESCRIPTOR)
                })
        })
    })
}

/// Every string constant of a program class that mentions `ResourceBundle` and `getBundle`. A
/// constant base name passed to `getBundle` is one of them.
fn candidate_bases(program: &[Vec<u8>]) -> BTreeSet<String> {
    let owner = memchr::memmem::Finder::new(RESOURCE_BUNDLE);
    let method = memchr::memmem::Finder::new("getBundle");
    let mut bases = BTreeSet::new();
    for bytes in program {
        if owner.find(bytes).is_none() || method.find(bytes).is_none() {
            continue;
        }
        // A class that does not parse is reported by the lifter.
        let Ok(class) = ClassFile::from_slice(bytes) else {
            continue;
        };
        for constant in class.constant_pool.iter() {
            if let Constant::String(index) = constant
                && let Ok(text) = class.constant_pool.try_get_utf8(*index)
            {
                bases.insert(text.to_str_lossy().into_owned());
            }
        }
    }
    bases
}

/// The bundle names whose table lists `class`, joined.
fn bundle_of(tables: &BTreeMap<&str, Vec<Listed>>, class: &str) -> String {
    let bases: Vec<&str> = tables
        .iter()
        .filter(|(_, classes)| classes.contains(&Listed::Class(class)))
        .map(|(base, _)| *base)
        .collect();
    bases.join(", ")
}

/// The factory class of each of `classes`.
fn factory_names<'t>(classes: impl Iterator<Item = &'t str>) -> BTreeMap<&'t str, String> {
    let mut factories: BTreeMap<&str, String> = BTreeMap::new();
    for class in classes {
        let next = format!("{BUNDLE_TABLE}$Factory{}", factories.len());
        factories.entry(class).or_insert(next);
    }
    factories
}

/// Stores a new instance of `factory` at `index` of the array on the stack.
fn store_factory(
    builder: &mut Builder,
    code: &mut Vec<Instruction>,
    index: usize,
    factory: &str,
) -> Result<(), CompilerError> {
    let factory_ref = builder.class(factory)?;
    let init = builder.method_ref(factory, "<init>", "()V")?;
    code.extend([Instruction::Dup, builder.push_int(index)?]);
    code.extend([
        Instruction::New(factory_ref),
        Instruction::Dup,
        Instruction::Invokespecial(init),
        Instruction::Aastore,
    ]);
    Ok(())
}

/// The table class, with one method per base name and `getBundle` descriptor.
fn table_class(
    tables: &BTreeMap<&str, Vec<Listed>>,
    factories: &BTreeMap<&str, String>,
) -> Result<Vec<u8>, CompilerError> {
    let mut table = Builder::new(BUNDLE_TABLE, &[])?;
    for (base, classes) in tables {
        for descriptor in GET_BUNDLE_DESCRIPTORS {
            let params = parse_method_descriptor(descriptor)
                .expect("a getBundle descriptor parses")
                .params
                .len();
            let object = table.class("java/lang/Object")?;
            let mut code: Vec<Instruction> = (0..params)
                .map(|i| match i {
                    0 => Instruction::Aload_0,
                    1 => Instruction::Aload_1,
                    2 => Instruction::Aload_2,
                    _ => Instruction::Aload_3,
                })
                .collect();
            code.push(table.push_int(classes.len())?);
            code.push(Instruction::Anewarray(object));
            for (i, class) in classes.iter().enumerate() {
                match class {
                    Listed::Class(class) => {
                        store_factory(&mut table, &mut code, i, &factories[class])?;
                    }
                    Listed::Throws(class) => {
                        let names = format!("\n{}", listed_name(CANNOT_LOAD, class));
                        let constant = table.string(&names)?;
                        code.extend([
                            Instruction::Dup,
                            table.push_int(i)?,
                            Instruction::Ldc_w(constant),
                            Instruction::Aastore,
                        ]);
                    }
                }
            }
            let hidden = table.method_ref(
                RESOURCE_BUNDLE,
                HIDDEN_GET_BUNDLE,
                &hidden_descriptor(descriptor),
            )?;
            code.push(Instruction::Invokestatic(hidden));
            code.push(Instruction::Areturn);
            let params = u16::try_from(params).expect("at most four parameters");
            table.method(
                MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
                &table_method(base),
                descriptor,
                params + 5,
                params,
                code,
            )?;
        }
    }
    table.finish()
}

/// The most bytes of names in one string constant, whose limit is 65535. A class name is shorter
/// than what is left.
const NAMES_PER_STRING: usize = 32_000;

/// `others`, joined into strings that each start with a line break.
fn name_strings(others: &[String]) -> Vec<String> {
    let mut strings: Vec<String> = Vec::new();
    for entry in others {
        match strings.last_mut() {
            Some(last) if last.len() < NAMES_PER_STRING => last.push_str(entry),
            _ => strings.push(format!("\n{entry}")),
        }
    }
    strings
}

/// The replacement `BundleFactory`, whose `declared` returns a factory for each of `declared` and
/// then the strings that name `others`.
fn declared_class(
    declared: &[&str],
    factories: &BTreeMap<&str, String>,
    others: &[String],
) -> Result<Vec<u8>, CompilerError> {
    let mut list = Builder::interface(BUNDLE_FACTORY, &[SERVICE_FACTORY])?;
    list.abstract_method("initialize", "()V")?;
    let object = list.class("java/lang/Object")?;
    let strings = name_strings(others);
    let mut code = vec![
        list.push_int(declared.len() + strings.len())?,
        Instruction::Anewarray(object),
    ];
    for (i, class) in declared.iter().enumerate() {
        store_factory(&mut list, &mut code, i, &factories[class])?;
    }
    for (i, names) in strings.iter().enumerate() {
        let constant = list.string(names)?;
        code.extend([
            Instruction::Dup,
            list.push_int(declared.len() + i)?,
            Instruction::Ldc_w(constant),
            Instruction::Aastore,
        ]);
    }
    code.push(Instruction::Areturn);
    list.method(
        MethodAccessFlags::PUBLIC | MethodAccessFlags::STATIC,
        "declared",
        "()[Ljava/lang/Object;",
        5,
        0,
        code,
    )?;
    list.finish()
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A class file with this name and string constants, and no code.
    fn class(name: &str, strings: &[&str]) -> Vec<u8> {
        let mut b = Builder::new(name, &[]).expect("builder");
        for s in strings {
            b.string(s).expect("string constant");
        }
        b.finish().expect("class bytes")
    }

    fn no_stdlib() -> Result<Vec<Vec<u8>>, CompilerError> {
        panic!("the library is read only when a class has a bundle's name")
    }

    /// A program whose classes never name `getBundle` gets no classes and reads no library.
    #[test]
    fn programs_without_get_bundle_pay_nothing() {
        let program = [
            class("app/Main", &["app.Messages"]),
            class("app/Messages_fr", &[]),
        ];
        assert!(
            plan(&program, &no_stdlib, None, &Default::default())
                .expect("plan")
                .classes
                .is_empty()
        );
    }

    /// A constant that names no class gets no table, and reads no library either.
    #[test]
    fn names_without_classes_pay_nothing() {
        let program = [class(
            "app/Main",
            &["java/util/ResourceBundle", "getBundle", "app.Messages"],
        )];
        assert!(
            plan(&program, &no_stdlib, None, &Default::default())
                .expect("plan")
                .classes
                .is_empty()
        );
    }
}
