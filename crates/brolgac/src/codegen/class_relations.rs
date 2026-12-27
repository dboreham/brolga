//! The read-only records of what classes declare, for `Class.getInterfaces` and the members
//! that answer about nesting.

use std::mem::{offset_of, size_of};

use brolga_frontend::{
    ClassInfo, LoadFailure, Nesting, ProgramMetadata, SupertypeEdge, mangle_class_meta_symbol,
};
use brolga_rt::gc::{
    ClassRelations, FAULT_ACCESS, FAULT_INCOMPATIBLE, FAULT_MISSING, LoadFault, NESTING_ANONYMOUS,
    NESTING_LOCAL, NESTING_MEMBER, NESTING_TOP_LEVEL,
};
use cranelift_module::{DataDescription, DataId, Linkage, Module};
use rustc_hash::FxHashMap;

use crate::{CompilerError, layout::ProgramLayout};

/// Which halves of the records the program reads.
#[derive(Clone, Copy)]
pub(super) struct Wanted {
    pub interfaces: bool,
    pub nesting: bool,
    /// Simple or canonical names, which read only the faults.
    pub names: bool,
}

/// One class's record. A class with nothing to say has none.
pub(super) struct Relations {
    nesting: u32,
    enclosing: Option<String>,
    interfaces: Vec<String>,
    enclosing_fault: Option<Fault>,
    canonical_fault: Option<Fault>,
}

/// Why a JVM cannot load a class, as the runtime's `LoadFault` holds it.
#[derive(Clone)]
struct Fault {
    kind: u32,
    text: String,
}

/// Why a JVM cannot load the class that immediately encloses `info`.
fn enclosing_fault(metadata: &ProgramMetadata, info: &ClassInfo) -> Option<Fault> {
    let enclosing = info.declared_names.enclosing.as_ref()?;
    let missing = |name: &str| Fault {
        kind: FAULT_MISSING,
        text: name.to_owned(),
    };
    // This message names classes with dots, unlike that of a missing class.
    let incompatible = |text: String| Fault {
        kind: FAULT_INCOMPATIBLE,
        text: text.replace('/', "."),
    };
    if metadata.get(enclosing).is_none() {
        return Some(missing(enclosing));
    }
    Some(match metadata.unloadable.get(enclosing)? {
        LoadFailure::MissingSupertype(found) => missing(&found.supertype),
        LoadFailure::WrongSupertype(found) => incompatible(match found.edge {
            SupertypeEdge::Superclass => format!(
                "class {} has interface {} as super class",
                found.class, found.supertype
            ),
            SupertypeEdge::Superinterface => format!(
                "class {} can not implement {}, because it is not an interface",
                found.class, found.supertype
            ),
        }),
        LoadFailure::InaccessibleSupertype { class, supertype } => {
            // HotSpot's words for two classes of the unnamed module.
            let edge = if metadata.is_interface(supertype) {
                "superinterface"
            } else {
                "superclass"
            };
            let (class, supertype) = (class.replace('/', "."), supertype.replace('/', "."));
            Fault {
                kind: FAULT_ACCESS,
                text: format!(
                    "class {class} cannot access its {edge} {supertype} ({class} and \
                     {supertype} are in unnamed module of loader 'app')"
                ),
            }
        }
        LoadFailure::UnloadableSuperclass(found) => incompatible(format!(
            "class {} has a superclass that no class may have",
            found.class
        )),
    })
}

/// The fault `getCanonicalName` meets: it asks each member class's enclosing class in turn.
fn canonical_fault(metadata: &ProgramMetadata, info: &ClassInfo) -> Option<Fault> {
    let mut at = info;
    // A chain is no longer than the program, which stops a malformed cycle.
    for _ in 0..metadata.classes.len() {
        if let Some(fault) = enclosing_fault(metadata, at) {
            return Some(fault);
        }
        if at.declared_names.nesting != Nesting::Member {
            return None;
        }
        at = metadata.get(at.declared_names.enclosing.as_ref()?)?;
    }
    None
}

/// The records of the classes laid out, by class name. Lays out every class a record names, and
/// gives it its own record. Each class is visited once.
///
/// A named class that the program lacks has no `Class` object, so it is left out.
pub(super) fn collect(
    metadata: &ProgramMetadata,
    layout: &ProgramLayout,
    wanted: Wanted,
) -> FxHashMap<String, Relations> {
    let mut records = FxHashMap::default();
    if !wanted.interfaces && !wanted.nesting && !wanted.names {
        return records;
    }
    let mut pending: Vec<String> = layout
        .laid_out()
        .map(|class| class.class_name.clone())
        .collect();
    pending.sort_unstable();
    let mut seen: rustc_hash::FxHashSet<String> = pending.iter().cloned().collect();
    while let Some(name) = pending.pop() {
        let info = metadata
            .get(&name)
            .expect("a laid out class is in the program");
        let enclosing_fault = (wanted.nesting || wanted.names)
            .then(|| enclosing_fault(metadata, info))
            .flatten();
        let canonical_fault = wanted
            .names
            .then(|| canonical_fault(metadata, info))
            .flatten();
        let faulty = enclosing_fault.is_some() || canonical_fault.is_some();
        let nesting = if wanted.nesting || faulty {
            match info.declared_names.nesting {
                Nesting::TopLevel => NESTING_TOP_LEVEL,
                Nesting::Member => NESTING_MEMBER,
                Nesting::Local => NESTING_LOCAL,
                Nesting::Anonymous => NESTING_ANONYMOUS,
            }
        } else {
            NESTING_TOP_LEVEL
        };
        let enclosing = info
            .declared_names
            .enclosing
            .as_ref()
            .filter(|_| wanted.nesting && enclosing_fault.is_none())
            .cloned();
        let interfaces: Vec<String> = if wanted.interfaces {
            info.interfaces
                .iter()
                .filter(|name| metadata.get(name).is_some_and(|i| !is_library_internal(i)))
                .cloned()
                .collect()
        } else {
            Vec::new()
        };
        for other in enclosing.iter().chain(&interfaces) {
            // A superclass comes with its subclass, so it is visited too.
            let mut next = Some(other.clone());
            while let Some(class) = next.take() {
                if !seen.insert(class.clone()) {
                    break;
                }
                layout
                    .view(metadata)
                    .class(&class)
                    .expect("a class in the program has a layout");
                next = metadata
                    .get(&class)
                    .and_then(|info| info.super_name.clone())
                    .filter(|name| metadata.get(name).is_some());
                pending.push(class);
            }
        }
        if (wanted.nesting && nesting != NESTING_TOP_LEVEL) || faulty || !interfaces.is_empty() {
            records.insert(
                name,
                Relations {
                    nesting,
                    enclosing,
                    interfaces,
                    enclosing_fault,
                    canonical_fault,
                },
            );
        }
    }
    records
}

/// Whether an interface is the library's own, which no class of the JDK declares.
fn is_library_internal(info: &ClassInfo) -> bool {
    info.name.starts_with("brolga/") || (info.name.starts_with("java/") && !info.is_public)
}

/// Defines the record of the class whose metadata symbol is `meta_symbol`.
pub(super) fn define<M: Module>(
    module: &mut M,
    meta_symbol: &str,
    relations: &Relations,
    meta_datas: &FxHashMap<String, DataId>,
) -> Result<DataId, CompilerError> {
    let symbol = format!("{meta_symbol}_relations");
    let id = module
        .declare_data(&symbol, Linkage::Local, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let fields = size_of::<ClassRelations>();
    let mut bytes = vec![0u8; fields + relations.interfaces.len() * 8];
    let mut word = |at: usize, value: u32| bytes[at..at + 4].copy_from_slice(&value.to_le_bytes());
    word(offset_of!(ClassRelations, nesting), relations.nesting);
    word(
        offset_of!(ClassRelations, interface_count),
        u32::try_from(relations.interfaces.len()).expect("a class's interfaces fit in u32"),
    );
    let mut desc = DataDescription::new();
    desc.set_align(8);
    desc.define(bytes.into_boxed_slice());
    for (at, part, fault) in [
        (
            offset_of!(ClassRelations, enclosing_fault),
            "enclosing",
            &relations.enclosing_fault,
        ),
        (
            offset_of!(ClassRelations, canonical_fault),
            "canonical",
            &relations.canonical_fault,
        ),
    ] {
        let Some(fault) = fault else { continue };
        let data = define_fault(module, &format!("{symbol}_{part}_fault"), fault)?;
        let data = module.declare_data_in_data(data, &mut desc);
        desc.write_data_addr(offset_u32(at), data, 0);
    }
    let mut point_at = |at: usize, class: &str| {
        let target = meta_datas[&mangle_class_meta_symbol(class)];
        let target = module.declare_data_in_data(target, &mut desc);
        desc.write_data_addr(offset_u32(at), target, 0);
    };
    if let Some(enclosing) = &relations.enclosing {
        point_at(offset_of!(ClassRelations, enclosing), enclosing);
    }
    for (index, interface) in relations.interfaces.iter().enumerate() {
        point_at(fields + index * 8, interface);
    }
    module
        .define_data(id, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    Ok(id)
}

fn offset_u32(at: usize) -> u32 {
    u32::try_from(at).expect("an offset in a record fits in u32")
}

/// Defines a `LoadFault` and the text after it.
fn define_fault<M: Module>(
    module: &mut M,
    symbol: &str,
    fault: &Fault,
) -> Result<DataId, CompilerError> {
    let id = module
        .declare_data(symbol, Linkage::Local, false, false)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    let head = size_of::<LoadFault>();
    let mut bytes = vec![0u8; head];
    let length = u32::try_from(fault.text.len()).expect("a class name fits in u32");
    for (at, value) in [
        (offset_of!(LoadFault, kind), fault.kind),
        (offset_of!(LoadFault, len), length),
    ] {
        bytes[at..at + 4].copy_from_slice(&value.to_le_bytes());
    }
    bytes.extend_from_slice(fault.text.as_bytes());
    let mut desc = DataDescription::new();
    desc.set_align(4);
    desc.define(bytes.into_boxed_slice());
    module
        .define_data(id, &desc)
        .map_err(|e| CompilerError::Codegen(e.to_string()))?;
    Ok(id)
}
