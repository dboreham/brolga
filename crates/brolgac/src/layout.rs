//! Concrete memory layouts, GC reference-offset tables, Euler-tour subtype intervals,
//! vtables, and compressed interface tables (itables) for `jrt`.

use rustc_hash::{FxHashMap, FxHashSet};
use std::{cell::OnceCell, collections::BTreeSet, mem::size_of, ops::Deref};

use crate::lowering::CLS_REFERENCE;
use brolga_frontend::{
    CLASS_REFLECT_INTERFACES, ClassInfo, ClassOrigin, EmptySlot, ProgramMetadata, Visibility,
    descriptor::{ArrayComponent, array_component, parse_field_descriptor},
    hierarchy::{ARRAY_INTERFACES, SERIALIZABLE, SERIALIZABLE_INTERFACE_ID},
    java_dialect::{
        ElemKind, JavaCastProofCheckOp, JavaCheckCastOp, JavaConstClassOp,
        JavaInstanceOfFoldCheckOp, JavaInstanceOfOp, JavaMultiNewArrayOp, JavaNewArrayOp,
        JavaRefType,
    },
    mangle_class_meta_symbol,
};
pub use brolga_rt::runtime_writes::RUNTIME_CLASSES;
use brolga_rt::{
    CLASS_VTABLE_METHODS,
    gc::{JrtObjectHeader, REFERENCE_QUEUE_OFFSET, STRING_PAYLOAD_OFFSET},
    runtime_writes::RUNTIME_WRITTEN_FIELDS,
};
use pliron::{
    builtin::{
        op_interfaces::{OneRegionInterface, OneResultInterface, SingleBlockRegionInterface},
        ops::{FuncOp, ModuleOp},
    },
    context::Context,
    linked_list::ContainsLinkedList,
    operation::Operation,
    r#type::Typed,
};

const OBJECT_HEADER_SIZE: u32 = offset_u32(size_of::<JrtObjectHeader>());

/// An offset or size of generated data, in the width data relocations take. A runtime constant
/// is checked when the compiler is built.
pub(crate) const fn offset_u32(offset: usize) -> u32 {
    assert!(offset <= u32::MAX as usize, "an offset fits in u32");
    offset as u32
}

/// An offset in the width a Cranelift memory access takes, checked as [`offset_u32`] is.
pub(crate) const fn offset_i32(offset: usize) -> i32 {
    assert!(offset <= i32::MAX as usize, "an offset fits in i32");
    offset as i32
}

/// Byte offset and storage kind of a single instance field.
#[derive(Debug, Clone, Copy)]
pub struct FieldLayout {
    pub offset: u32,
    pub kind: ElemKind,
}

/// One slot in a class's virtual method table.
#[derive(Debug, Clone)]
pub struct VTableEntry {
    pub name: String,
    pub descriptor: String,
    /// The class or interface whose method introduced the slot. The slot holds the methods
    /// that override that method (JVMS §5.4.5).
    pub introducer: String,
    pub impl_symbol: Option<String>,
    pub is_runtime: bool,
    /// Whether an interface method or a public or protected method has reached the slot, as its
    /// introducer or as a class method that overrides the introducer. Any method that overrides
    /// one method of an open slot then overrides them all, from any package, so calls resolved
    /// to any of them select alike in every subclass. A package-private method shares only a
    /// slot that is not open, because a subclass in another package overrides the others but
    /// not it.
    pub open: bool,
}

/// Identifies a method by its declaring class or interface, name and descriptor.
pub type MethodKey = (String, String, String);

/// Method slot numbering for a single interface, inherited methods first.
#[derive(Debug, Clone)]
pub struct InterfaceLayout {
    pub name: String,
    pub interface_id: u32,
    pub methods: Vec<(String, String)>,
    pub method_slots: FxHashMap<(String, String), usize>,
}

/// One compressed itable entry on a concrete class for an implemented interface.
#[derive(Debug, Clone)]
pub struct ITableLayout {
    pub interface_id: u32,
    /// `(impl_symbol, is_runtime)` per method slot of that interface.
    pub methods: Vec<Option<(String, bool)>>,
}

/// Concrete runtime layout for a single Java class.
#[derive(Debug, Clone)]
pub struct ClassLayout {
    pub class_name: String,
    pub meta_symbol: String,
    pub super_meta_symbol: Option<String>,
    pub instance_size: u32,
    pub origin: ClassOrigin,
    pub is_interface: bool,
    pub is_enum: bool,
    /// What `Class.getModifiers()` reports for the class.
    pub modifiers: u16,
    /// The subtype ids of the class and its subclasses, or an interface's own id. A class that
    /// the JVM could not load (`ProgramMetadata::unloadable`) may have none, because it is not
    /// under `Object` in the superclass tree.
    pub interval: Option<(u32, u32)>,
    /// Keyed by `(declaring_class, field_name, descriptor)`.
    pub fields: FxHashMap<(String, String, String), FieldLayout>,
    pub ref_field_offsets: Vec<u32>,
    pub vtable: Vec<VTableEntry>,
    /// The slot of each virtual method this class declares or inherits, and of each method of
    /// its interfaces. A method that overrides several slots maps to the lowest.
    pub vtable_slots: FxHashMap<MethodKey, usize>,
    pub itables: Vec<ITableLayout>,
    /// Whether the class is abstract or an interface, so no object has it as its class.
    pub is_abstract: bool,
    /// The stubs that entries of this concrete class call where selection finds no method to
    /// run, or where an `invokeinterface` would select a method that is not public. Every other
    /// entry of a concrete class names a method.
    pub empty_slots: Vec<EmptySlot>,
    /// Whether reachability analysis counted the class as instantiated. Cleared by
    /// [`ProgramLayout::retarget_uninstantiated`].
    pub counted: bool,
}

impl ClassLayout {
    /// The ids a type test for this class accepts.
    pub fn subtype_interval(&self) -> (u32, u32) {
        self.interval
            .unwrap_or_else(|| panic!("a type test names {}, which has no ids", self.class_name))
    }
}

/// Runtime metadata for one array type. Its `ClassMeta` is named by the descriptor.
#[derive(Debug, Clone)]
pub struct ArrayMetaLayout {
    /// Descriptor such as `[I` or `[Ljava/lang/String;`, which is also `Class.getName()` with
    /// slashes.
    pub descriptor: String,
    pub meta_symbol: String,
    pub elem_kind: ElemKind,
    pub elem_size: u32,
    /// `ClassMeta` symbol of the component type of a reference array.
    pub component_meta_symbol: Option<String>,
    /// Euler interval of the component class, which the inline `aastore` check tests a stored
    /// value against. `[u32::MAX, u32::MAX]` matches no class and sends every store to the
    /// runtime, for an interface component; primitive arrays have `[0, 0]`.
    pub elem_euler_in: u32,
    pub elem_euler_out: u32,
    /// An id no class interval holds, so a class `instanceof` test is false for an array.
    pub euler_in: u32,
    pub euler_out: u32,
}

/// Full closed-world layout tables computed from `ProgramMetadata`.
#[derive(Debug, Clone)]
pub struct ProgramLayout {
    /// Each class's layout, by metadata index, laid out the first time [`Layouts::class`] asks
    /// for it.
    classes: Vec<OnceCell<ClassLayout>>,
    class_index: FxHashMap<String, usize>,
    pub interfaces: FxHashMap<String, InterfaceLayout>,
    /// The Euler-tour interval of every class that is not an interface.
    euler_intervals: FxHashMap<String, (u32, u32)>,
    /// What [`Self::retarget_uninstantiated`] did, applied again to each class laid out after.
    retarget: Option<Retarget>,
    pub array_metas: Vec<ArrayMetaLayout>,
    pub array_index: FxHashMap<String, usize>,
    /// Interface ids of `ARRAY_INTERFACES` present in the program, in id order: the itable of
    /// every array type.
    pub array_interface_ids: Vec<u32>,
    /// The first subtype id after every class interval, where array type ids start.
    array_id_base: u32,
    /// The generic signatures, in a program that asks for one.
    pub(crate) signature_table: Option<crate::signatures::SignatureTable>,
}

/// The table entries [`ProgramLayout::retarget_uninstantiated`] points away from removed
/// methods and unused runtime functions.
#[derive(Debug, Clone)]
struct Retarget {
    instantiated: FxHashSet<String>,
    compiled: FxHashSet<String>,
    /// The runtime functions a reachable call selects from a table.
    dispatched: FxHashSet<String>,
}

impl Retarget {
    /// Points every entry of `class` that names a runtime function no table call selects at that
    /// function's [`unused_native_symbol`]. For a class that is not instantiated, also points
    /// every entry whose method is not compiled at [`UNINSTANTIATED_DISPATCH`].
    fn apply(&self, class: &mut ClassLayout) {
        // The runtime holds the tables of its built-in classes. Arrays use a copy of `Object`'s.
        if class.origin == ClassOrigin::BuiltinCore && class.class_name != "java/lang/Object" {
            return;
        }
        let unused = |symbol: &mut String, is_runtime: &mut bool| {
            if *is_runtime && !self.dispatched.contains(symbol.as_str()) {
                *symbol = unused_native_symbol(symbol);
                *is_runtime = false;
                return true;
            }
            false
        };
        let instantiated = self.instantiated.contains(&class.class_name);
        let retarget = |symbol: &mut String, is_runtime: &mut bool| {
            if !*is_runtime && !self.compiled.contains(symbol.as_str()) {
                *symbol = UNINSTANTIATED_DISPATCH.to_owned();
                *is_runtime = true;
            }
        };
        class.counted &= instantiated;
        for entry in &mut class.vtable {
            if let Some(symbol) = &mut entry.impl_symbol
                && !unused(symbol, &mut entry.is_runtime)
                && !instantiated
            {
                retarget(symbol, &mut entry.is_runtime);
            }
        }
        for itable in &mut class.itables {
            for (symbol, is_runtime) in itable.methods.iter_mut().flatten() {
                if !unused(symbol, is_runtime) && !instantiated {
                    retarget(symbol, is_runtime);
                }
            }
        }
    }
}

/// A program layout read with the metadata it lays out, so each class is laid out the first
/// time it is asked for.
#[derive(Clone, Copy)]
pub struct Layouts<'a> {
    layout: &'a ProgramLayout,
    metadata: &'a ProgramMetadata,
}

impl Deref for Layouts<'_> {
    type Target = ProgramLayout;

    fn deref(&self) -> &ProgramLayout {
        self.layout
    }
}

impl<'a> Layouts<'a> {
    pub fn class(self, name: &str) -> Option<&'a ClassLayout> {
        let &idx = self.metadata.class_index.get(name)?;
        Some(self.layout.lay_out(self.metadata, idx))
    }

    /// The layout of interface `name` for code that asks an object about it by id alone. Lays
    /// out the interface's record too when `java/lang/Class` implements it, because
    /// [`ProgramLayout::class_record_itables`] installs `Class`'s table for those records.
    pub fn asked_interface(self, name: &str) -> Option<&'a InterfaceLayout> {
        let interface = self.layout.interfaces.get(name)?;
        if CLASS_REFLECT_INTERFACES.contains(&name) {
            self.class(name)
                .expect("an interface with an interface layout has a class layout");
        }
        Some(interface)
    }

    /// The slot through which a call to `declarer`'s method `name descriptor` dispatches on a
    /// receiver of static type `owner`.
    pub fn method_vtable_slot(
        self,
        owner: &str,
        declarer: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<usize> {
        self.class(owner)?
            .vtable_slots
            .get(&(declarer.to_owned(), name.to_owned(), descriptor.to_owned()))
            .copied()
    }

    /// The one slot of the methods named `name descriptor` in `owner`'s vtable, for a public
    /// method that no package-private method shares a name with.
    pub fn vtable_slot(self, owner: &str, name: &str, descriptor: &str) -> Option<usize> {
        layout_vtable_slot(self.class(owner)?, name, descriptor)
    }
}

const _: () = assert!(SERIALIZABLE_INTERFACE_ID == brolga_rt::SERIALIZABLE_INTERFACE_ID);

/// The class whose objects carry their UTF-16 units inline (`CLASS_FLAG_STRING`).
pub const STRING_CLASS: &str = "java/lang/String";

/// The runtime function that table entries of never-instantiated classes point to, in place of
/// the entry for a removed method.
pub const UNINSTANTIATED_DISPATCH: &str = "jrt_uninstantiated_dispatch";

/// Starts the symbol of the stand-in for a runtime function that no table call selects.
pub(crate) const UNUSED_NATIVE_PREFIX: &str = "jnative_unused_";

/// The stand-in for the table entries naming `runtime`. Like a removed method's entry, it ends
/// the program with the method's name.
pub(crate) fn unused_native_symbol(runtime: &str) -> String {
    format!("{UNUSED_NATIVE_PREFIX}{runtime}")
}

/// Array types the runtime creates whatever the program contains: `main`'s arguments,
/// `Throwable.getSuppressed()` and a throwable's captured return addresses.
pub const RUNTIME_ARRAY_TYPES: &[&str] =
    &["[Ljava/lang/String;", "[Ljava/lang/Throwable;", "[J", "[C"];

/// Every array type `module` creates, tests, casts to or names as a class constant.
pub fn array_types_in(ctx: &Context, module: ModuleOp) -> BTreeSet<String> {
    let mut types: BTreeSet<String> = RUNTIME_ARRAY_TYPES.iter().map(|&d| d.to_owned()).collect();
    for op_ptr in module.get_body(ctx, 0).deref(ctx).iter(ctx) {
        let Some(func) = Operation::get_op::<FuncOp>(op_ptr, ctx) else {
            continue;
        };
        for block in func.get_region(ctx).deref(ctx).iter(ctx) {
            for op in block.deref(ctx).iter(ctx) {
                let named = if let Some(new) = Operation::get_op::<JavaNewArrayOp>(op, ctx) {
                    new.get_result(ctx)
                        .get_type(ctx)
                        .deref(ctx)
                        .downcast_ref::<JavaRefType>()
                        .map(|t| t.descriptor().to_owned())
                } else if let Some(new) = Operation::get_op::<JavaMultiNewArrayOp>(op, ctx) {
                    Some(new.descriptor(ctx))
                } else if let Some(cast) = Operation::get_op::<JavaCheckCastOp>(op, ctx) {
                    Some(cast.target(ctx))
                } else if let Some(cast) = Operation::get_op::<JavaCastProofCheckOp>(op, ctx) {
                    Some(cast.target(ctx))
                } else if let Some(test) = Operation::get_op::<JavaInstanceOfOp>(op, ctx) {
                    Some(test.target(ctx))
                } else if let Some(test) = Operation::get_op::<JavaInstanceOfFoldCheckOp>(op, ctx) {
                    Some(test.target(ctx))
                } else {
                    Operation::get_op::<JavaConstClassOp>(op, ctx).map(|c| c.class_name(ctx))
                };
                if let Some(name) = named.filter(|n| n.starts_with('[')) {
                    types.insert(name);
                }
            }
        }
    }
    types
}

/// Asserts that the fields of `class` that `brolga-rt` reads or writes sit where it does. Asked
/// only of a class being laid out: asking for a layout would give the program the class's record.
fn check_runtime_fields(class: &str, fields: &FxHashMap<(String, String, String), FieldLayout>) {
    let at = |name: &str, descriptor: &str| {
        let key = (class.to_owned(), name.to_owned(), descriptor.to_owned());
        fields[&key].offset as usize
    };
    for field in RUNTIME_WRITTEN_FIELDS.iter().filter(|f| f.class == class) {
        assert_eq!(
            at(field.name, field.descriptor),
            field.offset,
            "{class}.{} must sit where brolga-rt writes it",
            field.name
        );
    }
    if class == CLS_REFERENCE {
        assert_eq!(
            at("queue", "Ljava/lang/Object;"),
            REFERENCE_QUEUE_OFFSET,
            "Reference.queue must sit where the collector reads it"
        );
    }
}

impl ProgramLayout {
    /// Lays out `metadata`'s classes and the array types in `array_types`, with their
    /// component types. An array type whose innermost element class is not in the program
    /// gets no layout, since no instance can exist.
    pub fn build(metadata: &ProgramMetadata, array_types: &BTreeSet<String>) -> Self {
        let mut layout = Self::build_classes(metadata);
        layout.add_array_types(metadata, array_types);
        layout
    }

    /// Lays out `metadata`'s classes and no array type. Class layouts do not depend on which
    /// array types exist, because array ids follow every class interval.
    pub fn build_classes(metadata: &ProgramMetadata) -> Self {
        // Step 1: build interface method slot layouts (topological order: super-interfaces first).
        let mut interfaces: FxHashMap<String, InterfaceLayout> = FxHashMap::default();
        for info in &metadata.classes {
            if !info.is_interface {
                continue;
            }
            let interface_id = metadata.interface_ids[&info.name];
            let mut methods: Vec<(String, String)> = Vec::new();
            let mut method_slots: FxHashMap<(String, String), usize> = FxHashMap::default();

            let mut add_slot = |key: (String, String)| {
                method_slots.entry(key.clone()).or_insert_with(|| {
                    methods.push(key);
                    methods.len() - 1
                });
            };
            for super_iface in &info.interfaces {
                if let Some(sup_layout) = interfaces.get(super_iface) {
                    sup_layout.methods.iter().cloned().for_each(&mut add_slot);
                }
            }
            for m in info.methods.iter().filter(|m| m.is_virtual()) {
                add_slot((m.name.clone(), m.descriptor.clone()));
            }

            interfaces.insert(
                info.name.clone(),
                InterfaceLayout {
                    name: info.name.clone(),
                    interface_id,
                    methods,
                    method_slots,
                },
            );
        }

        // Step 2: compute Euler-tour [in, out] intervals for all non-interface classes.
        // Object is fixed at [0, u32::MAX] and Class at [2, 2] to match brolga-rt's statics.
        let mut children: FxHashMap<String, Vec<String>> = FxHashMap::default();
        for info in &metadata.classes {
            if info.is_interface || info.origin == ClassOrigin::BuiltinCore {
                continue;
            }
            if let Some(sup) = &info.super_name {
                children
                    .entry(sup.clone())
                    .or_default()
                    .push(info.name.clone());
            }
        }
        for kids in children.values_mut() {
            kids.sort();
        }

        let mut euler_intervals: FxHashMap<String, (u32, u32)> = FxHashMap::default();
        euler_intervals.insert("java/lang/Object".to_owned(), (0, u32::MAX));
        euler_intervals.insert("java/lang/Class".to_owned(), (2, 2));
        let mut timer = 3u32;

        fn dfs_euler(
            node: &str,
            children: &FxHashMap<String, Vec<String>>,
            timer: &mut u32,
            out: &mut FxHashMap<String, (u32, u32)>,
        ) {
            let enter = *timer;
            *timer += 1;
            if let Some(kids) = children.get(node) {
                for kid in kids {
                    dfs_euler(kid, children, timer, out);
                }
            }
            let exit = *timer - 1;
            out.insert(node.to_owned(), (enter, exit));
        }

        if let Some(root_kids) = children.get("java/lang/Object") {
            for kid in root_kids {
                dfs_euler(kid, &children, &mut timer, &mut euler_intervals);
            }
        }

        let mut array_interface_ids: Vec<u32> = ARRAY_INTERFACES
            .iter()
            .filter_map(|name| interfaces.get(*name).map(|il| il.interface_id))
            .collect();
        array_interface_ids.sort_unstable();

        let layout = Self {
            classes: (0..metadata.classes.len())
                .map(|_| OnceCell::new())
                .collect(),
            class_index: metadata.class_index.clone(),
            interfaces,
            euler_intervals,
            retarget: None,
            array_metas: Vec::new(),
            array_index: FxHashMap::default(),
            array_interface_ids,
            array_id_base: timer,
            signature_table: None,
        };
        let classes = layout.view(metadata);

        // Absent only when the program is built without the standard library.
        if let Some(serializable) = layout.interfaces.get(SERIALIZABLE) {
            assert_eq!(
                serializable.interface_id,
                brolga_rt::SERIALIZABLE_INTERFACE_ID,
                "Class's static itable names Serializable by this id"
            );
        }

        let class_layout = classes
            .class("java/lang/Class")
            .expect("Class has a layout");
        assert_eq!(class_layout.vtable.len(), CLASS_VTABLE_METHODS.len());
        for (slot, (name, descriptor)) in CLASS_VTABLE_METHODS.iter().enumerate() {
            assert_eq!(
                layout_vtable_slot(class_layout, name, descriptor),
                Some(slot),
                "Class.{name}{descriptor} must have the slot brolga-rt's Class vtable gives it"
            );
        }

        // Laid out in every program, so that its fields are checked in every build.
        classes
            .class("java/lang/Throwable")
            .expect("Throwable has a layout");

        layout
    }

    /// The layout of the class at metadata index `idx`, laid out on first request. A class's
    /// layout depends only on itself, its superclasses, the interface layouts and the interval
    /// numbering, which are all fixed when the program layout is built, so the order classes
    /// are laid out in changes nothing.
    fn lay_out<'a>(&'a self, metadata: &ProgramMetadata, idx: usize) -> &'a ClassLayout {
        self.classes[idx].get_or_init(|| self.compute_class(metadata, idx))
    }

    fn compute_class(&self, metadata: &ProgramMetadata, idx: usize) -> ClassLayout {
        let info = &metadata.classes[idx];
        // A class whose superclass is missing from the program still extends Object, so it
        // keeps Object's fields and vtable slots.
        let parent_layout = info.super_name.as_deref().map(|s| {
            let parent = if metadata.get(s).is_some() {
                s
            } else {
                "java/lang/Object"
            };
            self.lay_out(metadata, metadata.class_index[parent])
        });

        let mut offset: u32 = parent_layout.map_or(OBJECT_HEADER_SIZE, |p| p.instance_size);
        let mut fields = parent_layout.map_or_else(FxHashMap::default, |p| p.fields.clone());
        let mut ref_field_offsets =
            parent_layout.map_or_else(Vec::new, |p| p.ref_field_offsets.clone());

        for field in &info.instance_fields {
            let kind = ElemKind::from_jvm_type(&field.jvm_type);
            let align = kind.byte_size();
            offset = align_up(offset, align);
            fields.insert(
                (
                    info.name.clone(),
                    field.name.clone(),
                    field.descriptor.clone(),
                ),
                FieldLayout { offset, kind },
            );
            // The collector does not trace a reference's referent. The test names the declaring
            // class, so a subclass's own field of that name is traced.
            let weak = info.name == CLS_REFERENCE && field.name == "referent";
            if kind == ElemKind::Ref && !weak {
                ref_field_offsets.push(offset);
            }
            offset += align;
        }
        check_runtime_fields(&info.name, &fields);
        let instance_size = if info.name == STRING_CLASS {
            // A string's UTF-16 units follow its header inline, so the record gives the
            // header size and the runtime sizes each string from its length.
            assert!(
                info.instance_fields.is_empty(),
                "String must declare no instance fields, because the runtime owns its layout"
            );
            offset_u32(STRING_PAYLOAD_OFFSET)
        } else {
            align_up(offset.max(OBJECT_HEADER_SIZE), OBJECT_HEADER_SIZE)
        };

        let concrete =
            !info.is_interface && !info.is_abstract && info.origin != ClassOrigin::BuiltinCore;
        let mut empty_slots: Vec<EmptySlot> = Vec::new();
        let mut targets: Vec<EntryTarget> = Vec::new();
        let mut vtable = parent_layout.map_or_else(Vec::new, |p| p.vtable.clone());
        let mut vtable_slots =
            parent_layout.map_or_else(FxHashMap::default, |p| p.vtable_slots.clone());

        if !info.is_interface {
            // Inherited slots first. Calls resolved to a declared method use the first slot whose
            // introducer it overrides, unless the method is package-private and the slot is
            // open, and a new slot otherwise. So a package-private method of another package,
            // or one that overrides a public method, keeps its own slot (JVMS §5.4.5).
            for method in info.methods.iter().filter(|m| m.is_virtual()) {
                let reaches_all = method.visibility != Visibility::Package;
                let mut taken = None;
                for (slot, e) in vtable.iter_mut().enumerate() {
                    let overrides = e.name == method.name
                        && e.descriptor == method.descriptor
                        && metadata
                            .get(&e.introducer)
                            .and_then(|intro| {
                                metadata
                                    .resolve_method(&intro.name, &e.name, &e.descriptor)
                                    .map(|r| (intro, r.method))
                            })
                            .is_some_and(|(intro, introduced)| {
                                metadata.overrides(info, method, intro, introduced)
                            });
                    if !overrides {
                        continue;
                    }
                    e.open |= reaches_all;
                    if taken.is_none() && !(e.open && !reaches_all) {
                        taken = Some(slot);
                    }
                }
                let slot = taken.unwrap_or_else(|| {
                    vtable.push(VTableEntry {
                        name: method.name.clone(),
                        descriptor: method.descriptor.clone(),
                        introducer: info.name.clone(),
                        impl_symbol: None,
                        is_runtime: false,
                        open: reaches_all,
                    });
                    vtable.len() - 1
                });
                vtable_slots.insert(
                    (
                        info.name.clone(),
                        method.name.clone(),
                        method.descriptor.clone(),
                    ),
                    slot,
                );
            }

            // Then each interface method gets the slot of the class method selected for it when
            // that slot is open, or a slot another interface method of that name opened, or a
            // new slot, so a call resolved to an interface method through a class reference has
            // a slot. Built-in core vtables are fixed by `brolga-rt` and get no interface slots.
            if info.origin != ClassOrigin::BuiltinCore {
                for iface_name in metadata.transitive_interfaces(&info.name) {
                    let Some(il) = self.interfaces.get(&iface_name) else {
                        continue;
                    };
                    for (name, descriptor) in &il.methods {
                        let key = (iface_name.clone(), name.clone(), descriptor.clone());
                        if vtable_slots.contains_key(&key) {
                            continue;
                        }
                        let by_class = metadata
                            .select_virtual(&info.name, name, descriptor)
                            .filter(|s| !s.declarer.is_interface)
                            .map(|s| {
                                vtable_slots
                                    [&(s.declarer.name.clone(), name.clone(), descriptor.clone())]
                            })
                            .filter(|&slot| vtable[slot].open);
                        let by_interface = || {
                            vtable.iter().position(|e| {
                                &e.name == name
                                    && &e.descriptor == descriptor
                                    && metadata.is_interface(&e.introducer)
                            })
                        };
                        let slot = by_class.or_else(by_interface).unwrap_or_else(|| {
                            vtable.push(VTableEntry {
                                name: name.clone(),
                                descriptor: descriptor.clone(),
                                introducer: iface_name.clone(),
                                impl_symbol: None,
                                is_runtime: false,
                                open: true,
                            });
                            vtable.len() - 1
                        });
                        vtable_slots.insert(key, slot);
                    }
                }
            }

            // Each entry holds the method JVMS selection picks for this exact class. An entry of
            // a concrete class whose selection finds no method to run holds a stub that throws
            // the JVM's linkage error.
            for entry in &mut vtable {
                let selected = metadata.select_override(
                    &info.name,
                    &entry.introducer,
                    &entry.name,
                    &entry.descriptor,
                );
                let target = match selected.filter(|s| !s.method.is_abstract) {
                    Some(s) => {
                        entry.impl_symbol = Some(s.method.symbol.clone());
                        entry.is_runtime = s.method.is_runtime;
                        EntryTarget::Method {
                            public: s.method.visibility == Visibility::Public,
                        }
                    }
                    None if concrete => {
                        let resolved = selected.map_or(&entry.introducer, |s| &s.declarer.name);
                        let slot =
                            metadata.empty_slot(info, resolved, &entry.name, &entry.descriptor);
                        entry.impl_symbol = Some(slot.symbol.clone());
                        entry.is_runtime = false;
                        add_empty_slot(&mut empty_slots, slot);
                        EntryTarget::Stub {
                            selected_public: selected
                                .map(|s| s.method.visibility == Visibility::Public),
                        }
                    }
                    None => {
                        entry.impl_symbol = None;
                        entry.is_runtime = false;
                        EntryTarget::None
                    }
                };
                targets.push(target);
            }
        }

        // Build compressed itables for classes implementing one or more interfaces. An
        // interface lists its superinterfaces without methods, so the runtime can test
        // whether an array of it is an array of a superinterface.
        let mut itables = Vec::new();
        if info.origin != ClassOrigin::BuiltinCore {
            let implemented = metadata.transitive_interfaces(&info.name);
            let mut iface_layouts: Vec<&InterfaceLayout> = implemented
                .iter()
                .filter(|name| **name != info.name)
                .filter_map(|name| self.interfaces.get(name))
                .collect();
            iface_layouts.sort_by_key(|il| il.interface_id);

            for il in &iface_layouts {
                let resolved_methods = if info.is_interface {
                    Vec::new()
                } else {
                    il.methods
                        .iter()
                        .map(|(name, descriptor)| {
                            let key = (il.name.clone(), name.clone(), descriptor.clone());
                            let slot = vtable_slots[&key];
                            let entry = &vtable[slot];
                            let stub = match targets[slot] {
                                EntryTarget::Method { public: false } if !concrete => None,
                                EntryTarget::Method { public: true } | EntryTarget::None => None,
                                // JVMS checks access before it checks for an abstract method.
                                EntryTarget::Method { public: false }
                                | EntryTarget::Stub {
                                    selected_public: Some(false),
                                } => Some(
                                    metadata.illegal_access_slot(info, &il.name, name, descriptor),
                                ),
                                // A call through the interface resolves to the interface's own
                                // method, which a stub's message names.
                                EntryTarget::Stub { .. } => {
                                    let resolved = metadata
                                        .resolve_method(&il.name, name, descriptor)
                                        .map_or(&il.name, |r| &r.declarer.name);
                                    Some(metadata.empty_slot(info, resolved, name, descriptor))
                                }
                            };
                            match stub {
                                Some(stub) => {
                                    let symbol = stub.symbol.clone();
                                    add_empty_slot(&mut empty_slots, stub);
                                    Some((symbol, false))
                                }
                                None => {
                                    entry.impl_symbol.clone().map(|sym| (sym, entry.is_runtime))
                                }
                            }
                        })
                        .collect()
                };
                itables.push(ITableLayout {
                    interface_id: il.interface_id,
                    methods: resolved_methods,
                });
            }
        }

        if info.name == "java/lang/Class" {
            itables = self.class_itables(metadata, info);
        }

        let super_meta_symbol = parent_layout.map(|p| p.meta_symbol.clone());

        let interval = if info.is_interface {
            let id = self.interfaces[&info.name].interface_id;
            Some((id, id))
        } else {
            self.euler_intervals.get(&info.name).copied()
        };
        assert!(
            interval.is_some() || metadata.unloadable.contains_key(&info.name),
            "{} can be loaded and has no subtype ids",
            info.name
        );
        let is_enum = info.super_name.as_deref() == Some("java/lang/Enum");

        let mut layout = ClassLayout {
            class_name: info.name.clone(),
            meta_symbol: mangle_class_meta_symbol(&info.name),
            super_meta_symbol,
            instance_size,
            origin: info.origin,
            is_interface: info.is_interface,
            is_enum,
            modifiers: info.modifiers,
            interval,
            fields,
            ref_field_offsets,
            vtable,
            vtable_slots,
            itables,
            is_abstract: info.is_interface || info.is_abstract,
            empty_slots,
            counted: true,
        };
        if let Some(retarget) = &self.retarget {
            retarget.apply(&mut layout);
        }
        layout
    }

    /// The itables of `java/lang/Class` for [`CLASS_REFLECT_INTERFACES`]. The runtime's record
    /// names `Serializable` alone, so a program that uses one of these installs a table.
    fn class_itables(&self, metadata: &ProgramMetadata, info: &ClassInfo) -> Vec<ITableLayout> {
        let mut itables: Vec<ITableLayout> = CLASS_REFLECT_INTERFACES
            .iter()
            .filter_map(|name| self.interfaces.get(*name))
            .map(|il| ITableLayout {
                interface_id: il.interface_id,
                methods: il
                    .methods
                    .iter()
                    .map(|(name, descriptor)| {
                        let selected = metadata
                            .select_virtual(&info.name, name, descriptor)
                            .expect("Class has a method for each of its interfaces' methods");
                        Some((selected.method.symbol.clone(), selected.method.is_runtime))
                    })
                    .collect(),
            })
            .collect();
        itables.sort_by_key(|table| table.interface_id);
        itables
    }

    /// Every entry of the table a program installs in the runtime's `Class` record, or `None`
    /// when it has the metadata of none of [`CLASS_REFLECT_INTERFACES`], without which no code
    /// can ask a `Class` object about them. Final once every layout is.
    pub(crate) fn class_record_itables(&self) -> Option<Vec<ITableLayout>> {
        CLASS_REFLECT_INTERFACES
            .iter()
            .any(|name| self.laid_out_class(name).is_some())
            .then(|| {
                let serializable = ITableLayout {
                    interface_id: SERIALIZABLE_INTERFACE_ID,
                    methods: Vec::new(),
                };
                let class = self
                    .laid_out_class("java/lang/Class")
                    .expect("Class is laid out in every program");
                std::iter::once(serializable)
                    .chain(class.itables.iter().cloned())
                    .collect()
            })
    }

    /// Points every table entry naming a runtime function outside `dispatched` at its
    /// [`unused_native_symbol`], so the function is not linked for the table's sake. Also points
    /// every table entry of a class outside `instantiated` whose method is not `compiled`
    /// at [`UNINSTANTIATED_DISPATCH`], so the entry needs no stub. Calls dispatch only through
    /// the tables of the receiver object's own class, so such an entry is called only if
    /// `instantiated` misses a class. Interface ids stay, because array subtype checks read them
    /// from any class.
    pub fn retarget_uninstantiated(
        &mut self,
        instantiated: &FxHashSet<String>,
        compiled: &FxHashSet<String>,
        dispatched: &FxHashSet<String>,
    ) {
        assert!(self.retarget.is_none(), "table entries are retargeted once");
        let retarget = Retarget {
            instantiated: instantiated.clone(),
            compiled: compiled.clone(),
            dispatched: dispatched.clone(),
        };
        for class in self.classes.iter_mut().filter_map(OnceCell::get_mut) {
            retarget.apply(class);
        }
        self.retarget = Some(retarget);
    }

    /// Counts the methods `uncalled` as not compiled in each class laid out from now on, after
    /// [`Self::retarget_uninstantiated`]. The classes laid out already keep their entries.
    pub fn leave_uncompiled(&mut self, uncalled: &BTreeSet<String>) {
        let retarget = self
            .retarget
            .as_mut()
            .expect("table entries are retargeted before any method is left out");
        for symbol in uncalled {
            retarget.compiled.remove(symbol);
        }
    }

    /// Lays out the array types in `array_types`, with their component types. Called once, on a
    /// layout with no array types yet.
    pub fn add_array_types(&mut self, metadata: &ProgramMetadata, array_types: &BTreeSet<String>) {
        assert!(self.array_metas.is_empty(), "array types are added once");
        let classes = self.view(metadata);
        let mut timer = self.array_id_base;
        // Give each array type, and each array type it is built from, an id after
        // every class interval (but inside Object's), shortest descriptor first so a component
        // array is laid out before the arrays of it.
        let mut descriptors: BTreeSet<&str> = BTreeSet::new();
        for desc in array_types {
            let mut cur = desc.as_str();
            while let Some(component) = array_component(cur) {
                descriptors.insert(cur);
                match component {
                    ArrayComponent::Ref(inner) if inner.starts_with('[') => cur = inner,
                    _ => break,
                }
            }
        }
        let mut ordered: Vec<&str> = descriptors.into_iter().collect();
        ordered.sort_by_key(|d| (d.len(), *d));

        let mut array_metas: Vec<ArrayMetaLayout> = Vec::with_capacity(ordered.len());
        let mut array_index: FxHashMap<String, usize> = FxHashMap::default();
        for desc in ordered {
            let (elem_kind, component_meta_symbol, (elem_euler_in, elem_euler_out)) =
                match array_component(desc).expect("array descriptor") {
                    ArrayComponent::Primitive(_) => {
                        let elem = parse_field_descriptor(&desc[1..]).expect("primitive element");
                        (ElemKind::from_jvm_type(&elem), None, (0, 0))
                    }
                    ArrayComponent::Ref(inner) => {
                        let interval = if let Some(&i) = array_index.get(inner) {
                            (array_metas[i].euler_in, array_metas[i].euler_out)
                        } else if let Some(cls) = classes.class(inner) {
                            if cls.is_interface {
                                (u32::MAX, u32::MAX)
                            } else {
                                cls.subtype_interval()
                            }
                        } else {
                            continue;
                        };
                        (
                            ElemKind::Ref,
                            Some(mangle_class_meta_symbol(inner)),
                            interval,
                        )
                    }
                };
            let id = timer;
            timer += 1;
            array_index.insert(desc.to_owned(), array_metas.len());
            array_metas.push(ArrayMetaLayout {
                descriptor: desc.to_owned(),
                meta_symbol: mangle_class_meta_symbol(desc),
                elem_kind,
                elem_size: elem_kind.byte_size(),
                component_meta_symbol,
                elem_euler_in,
                elem_euler_out,
                euler_in: id,
                euler_out: id,
            });
        }

        self.array_metas = array_metas;
        self.array_index = array_index;
        self.array_id_base = timer;
    }

    /// Reads the layout with `metadata`, which it was built from.
    pub fn view<'a>(&'a self, metadata: &'a ProgramMetadata) -> Layouts<'a> {
        assert_eq!(
            self.classes.len(),
            metadata.classes.len(),
            "the layout is read with the metadata it was built from"
        );
        Layouts {
            layout: self,
            metadata,
        }
    }

    /// Every class laid out so far, in metadata order.
    pub fn laid_out(&self) -> impl Iterator<Item = &ClassLayout> {
        self.classes.iter().filter_map(OnceCell::get)
    }

    /// The layout of `name` if it has been laid out.
    pub fn laid_out_class(&self, name: &str) -> Option<&ClassLayout> {
        self.class_index
            .get(name)
            .and_then(|&i| self.classes[i].get())
    }

    pub fn interface_method_slot(
        &self,
        interface_name: &str,
        method_name: &str,
        descriptor: &str,
    ) -> Option<(u32, usize)> {
        let iface = self.interfaces.get(interface_name)?;
        let &slot = iface
            .method_slots
            .get(&(method_name.to_owned(), descriptor.to_owned()))?;
        Some((iface.interface_id, slot))
    }

    /// The layout of the array type `desc`, such as `[I`, `[Ljava/lang/String;` or `[[I`.
    pub fn array(&self, desc: &str) -> Option<&ArrayMetaLayout> {
        self.array_index.get(desc).map(|&i| &self.array_metas[i])
    }

    /// The class an array type is ultimately built from, which must exist for the array type
    /// to have a layout: `Foo` for `[[LFoo;`, and `None` for arrays of a primitive type.
    pub fn innermost_class(desc: &str) -> Option<&str> {
        let mut cur = desc;
        while let Some(component) = array_component(cur) {
            match component {
                ArrayComponent::Ref(inner) if inner.starts_with('[') => cur = inner,
                ArrayComponent::Ref(class) => return Some(class),
                ArrayComponent::Primitive(_) => return None,
            }
        }
        None
    }
}

fn align_up(value: u32, align: u32) -> u32 {
    (value + align - 1) & !(align - 1)
}

/// What JVMS selection finds for one vtable entry of the class being laid out.
#[derive(Clone, Copy)]
enum EntryTarget {
    /// A method with a body.
    Method { public: bool },
    /// No method to run, in a concrete class: the entry holds a stub. `selected_public` is the
    /// visibility of the abstract method selection found, if it found one.
    Stub { selected_public: Option<bool> },
    /// No method to run, in a class no object has.
    None,
}

/// Adds `slot` unless an entry already calls the same stub.
fn add_empty_slot(slots: &mut Vec<EmptySlot>, slot: EmptySlot) {
    if !slots.iter().any(|s| s.symbol == slot.symbol) {
        slots.push(slot);
    }
}

/// The one slot of the methods named `name descriptor` in `class`'s vtable.
fn layout_vtable_slot(class: &ClassLayout, name: &str, descriptor: &str) -> Option<usize> {
    let mut slots = class
        .vtable_slots
        .iter()
        .filter(|((_, n, d), _)| n == name && d == descriptor)
        .map(|(_, &slot)| slot);
    let first = slots.next()?;
    assert!(
        slots.all(|slot| slot == first),
        "{}.{name}{descriptor} has several vtable slots",
        class.class_name
    );
    Some(first)
}

#[cfg(test)]
mod tests {
    use brolga_frontend::{
        ClassInfo, DeclaredNames, FieldInfo, MethodInfo, Visibility, descriptor::JvmType,
        hierarchy::build_program_metadata, mangle_method_symbol,
    };

    use super::*;

    fn build_hierarchy_metadata() -> ProgramMetadata {
        let mut meta = build_program_metadata(Vec::new(), &[], Some("TestMain")).unwrap();

        // Interface `Greeter` with one abstract method and one default method.
        let iface_id = meta.interface_ids.len() as u32;
        meta.interface_ids.insert("Greeter".to_owned(), iface_id);
        let default_sym = mangle_method_symbol("Greeter", "loud", "()I");
        let iface_idx = meta.classes.len();
        meta.classes.push(ClassInfo {
            name: "Greeter".to_owned(),
            super_name: Some("java/lang/Object".to_owned()),
            interfaces: Vec::new(),
            is_interface: true,
            is_abstract: true,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("Greeter"),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods: vec![
                MethodInfo {
                    name: "greet".to_owned(),
                    descriptor: "()I".to_owned(),
                    symbol: mangle_method_symbol("Greeter", "greet", "()I"),
                    visibility: Visibility::Public,
                    is_static: false,
                    is_abstract: true,
                    is_final: false,
                    is_native: false,
                    is_synthetic: false,
                    is_bridge: false,
                    is_synchronized: false,
                    is_runtime: false,
                    declared_exceptions: Vec::new(),
                },
                MethodInfo {
                    name: "loud".to_owned(),
                    descriptor: "()I".to_owned(),
                    symbol: default_sym,
                    visibility: Visibility::Public,
                    is_static: false,
                    is_abstract: false,
                    is_final: false,
                    is_native: false,
                    is_synthetic: false,
                    is_bridge: false,
                    is_synchronized: false,
                    is_runtime: false,
                    declared_exceptions: Vec::new(),
                },
            ],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta.class_index.insert("Greeter".to_owned(), iface_idx);

        // Base class `Parent` with mixed-width fields and `greet()I`.
        let parent_greet = mangle_method_symbol("Parent", "greet", "()I");
        let parent_idx = meta.classes.len();
        meta.classes.push(ClassInfo {
            name: "Parent".to_owned(),
            super_name: Some("java/lang/Object".to_owned()),
            interfaces: vec!["Greeter".to_owned()],
            is_interface: false,
            is_abstract: false,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("Parent"),
            modifiers: 0,
            instance_fields: vec![
                FieldInfo {
                    name: "flag".to_owned(),
                    descriptor: "B".to_owned(),
                    jvm_type: JvmType::Byte,
                    visibility: Visibility::Public,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
                FieldInfo {
                    name: "label".to_owned(),
                    descriptor: "Ljava/lang/String;".to_owned(),
                    jvm_type: JvmType::Reference("java/lang/String".to_owned()),
                    visibility: Visibility::Public,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
            ],
            static_fields: Vec::new(),
            methods: vec![MethodInfo {
                name: "greet".to_owned(),
                descriptor: "()I".to_owned(),
                symbol: parent_greet,
                visibility: Visibility::Public,
                is_static: false,
                is_abstract: false,
                is_final: false,
                is_native: false,
                is_synthetic: false,
                is_bridge: false,
                is_synchronized: false,
                is_runtime: false,
                declared_exceptions: Vec::new(),
            }],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta.class_index.insert("Parent".to_owned(), parent_idx);

        // Subclass `Child` adds a `long` field and overrides `greet()I`.
        let child_greet = mangle_method_symbol("Child", "greet", "()I");
        let child_idx = meta.classes.len();
        meta.classes.push(ClassInfo {
            name: "Child".to_owned(),
            super_name: Some("Parent".to_owned()),
            interfaces: Vec::new(),
            is_interface: false,
            is_abstract: false,
            is_final: true,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("Child"),
            modifiers: 0,
            instance_fields: vec![FieldInfo {
                name: "stamp".to_owned(),
                descriptor: "J".to_owned(),
                jvm_type: JvmType::Long,
                visibility: Visibility::Public,
                is_final: false,
                is_volatile: false,
                is_transient: false,
            }],
            static_fields: Vec::new(),
            methods: vec![MethodInfo {
                name: "greet".to_owned(),
                descriptor: "()I".to_owned(),
                symbol: child_greet,
                visibility: Visibility::Public,
                is_static: false,
                is_abstract: false,
                is_final: false,
                is_native: false,
                is_synthetic: false,
                is_bridge: false,
                is_synchronized: false,
                is_runtime: false,
                declared_exceptions: Vec::new(),
            }],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
        meta.class_index.insert("Child".to_owned(), child_idx);

        meta
    }

    #[test]
    fn layout_aligns_fields_tracks_gc_refs_and_orders_euler_intervals() {
        let meta = build_hierarchy_metadata();
        let built = ProgramLayout::build(&meta, &Default::default());
        let layout = built.view(&meta);

        let object = layout.class("java/lang/Object").unwrap();
        let parent = layout.class("Parent").unwrap();
        let child = layout.class("Child").unwrap();

        let flag = parent.fields[&("Parent".into(), "flag".into(), "B".into())];
        let label = parent.fields[&("Parent".into(), "label".into(), "Ljava/lang/String;".into())];
        let stamp = child.fields[&("Child".into(), "stamp".into(), "J".into())];

        assert_eq!(flag.offset, OBJECT_HEADER_SIZE);
        assert_eq!(label.offset, 16, "reference field must be 8-byte aligned");
        assert_eq!(parent.ref_field_offsets, vec![16]);
        assert_eq!(
            child.ref_field_offsets,
            vec![16],
            "subclass must inherit superclass GC reference offsets"
        );
        assert_eq!(stamp.offset, 24);
        assert_eq!(child.instance_size, 32);

        // Euler intervals must satisfy `super.in <= sub.in && sub.out <= super.out`.
        let [object, parent, child] = [object, parent, child].map(ClassLayout::subtype_interval);
        assert!(object.0 <= parent.0 && parent.1 <= object.1);
        assert!(parent.0 <= child.0 && child.1 <= parent.1);
        assert!(parent.0 < child.0);
    }

    #[test]
    fn layout_inherits_vtable_overrides_and_builds_compressed_itables() {
        let meta = build_hierarchy_metadata();
        let built = ProgramLayout::build(&meta, &Default::default());
        let layout = built.view(&meta);

        let parent = layout.class("Parent").unwrap();
        let child = layout.class("Child").unwrap();

        let parent_slot = layout.vtable_slot("Parent", "greet", "()I").unwrap();
        let child_slot = layout.vtable_slot("Child", "greet", "()I").unwrap();
        assert_eq!(
            parent_slot, child_slot,
            "overriding method must reuse superclass vtable slot"
        );
        assert_eq!(
            parent.vtable[parent_slot].impl_symbol.as_deref(),
            Some(mangle_method_symbol("Parent", "greet", "()I").as_str())
        );
        assert_eq!(
            child.vtable[child_slot].impl_symbol.as_deref(),
            Some(mangle_method_symbol("Child", "greet", "()I").as_str())
        );

        let (iface_id, greet_islot) = layout
            .interface_method_slot("Greeter", "greet", "()I")
            .unwrap();
        let (_, loud_islot) = layout
            .interface_method_slot("Greeter", "loud", "()I")
            .unwrap();
        let child_itable = child
            .itables
            .iter()
            .find(|e| e.interface_id == iface_id)
            .expect("subclass must inherit superclass interface itable");
        assert_eq!(
            child_itable.methods[greet_islot],
            Some((mangle_method_symbol("Child", "greet", "()I"), false))
        );
        assert_eq!(
            child_itable.methods[loud_islot],
            Some((mangle_method_symbol("Greeter", "loud", "()I"), false)),
            "unoverridden interface default method must populate itable slot"
        );
    }

    fn push_class(
        meta: &mut ProgramMetadata,
        name: &str,
        super_name: &str,
        interfaces: &[&str],
        is_interface: bool,
        methods: &[(&str, bool)],
    ) {
        if is_interface {
            let id = meta.interface_ids.len() as u32;
            meta.interface_ids.insert(name.to_owned(), id);
        }
        meta.class_index.insert(name.to_owned(), meta.classes.len());
        meta.classes.push(ClassInfo {
            name: name.to_owned(),
            super_name: Some(super_name.to_owned()),
            interfaces: interfaces.iter().map(|s| (*s).to_owned()).collect(),
            is_interface,
            is_abstract: is_interface || methods.iter().any(|(_, is_abstract)| *is_abstract),
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level(name),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods: methods
                .iter()
                .map(|&(method, is_abstract)| MethodInfo {
                    name: method.to_owned(),
                    descriptor: "()I".to_owned(),
                    symbol: mangle_method_symbol(name, method, "()I"),
                    visibility: Visibility::Public,
                    is_static: false,
                    is_abstract,
                    is_final: false,
                    is_native: false,
                    is_synthetic: false,
                    is_bridge: false,
                    is_synchronized: false,
                    is_runtime: false,
                    declared_exceptions: Vec::new(),
                })
                .collect(),
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        });
    }

    #[test]
    fn empty_entries_of_concrete_classes_hold_stubs_and_abstract_ones_stay_empty() {
        let mut meta = build_program_metadata(Vec::new(), &[], Some("TestMain")).unwrap();
        let object = "java/lang/Object";
        push_class(&mut meta, "Getter", object, &[], true, &[("get", true)]);
        push_class(&mut meta, "Partial", object, &["Getter"], false, &[]);
        meta.classes.last_mut().unwrap().is_abstract = true;
        push_class(&mut meta, "Stale", "Partial", &[], false, &[]);
        push_class(
            &mut meta,
            "Hidden",
            object,
            &["Getter"],
            false,
            &[("get", false)],
        );
        meta.classes.last_mut().unwrap().methods[0].visibility = Visibility::Package;
        let built = ProgramLayout::build(&meta, &Default::default());
        let layout = built.view(&meta);
        let slot = layout.vtable_slot("Partial", "get", "()I").unwrap();
        let (getter_id, get_islot) = layout
            .interface_method_slot("Getter", "get", "()I")
            .unwrap();
        let itable_entry = |class: &str| {
            let table = layout.class(class).unwrap().itables.iter();
            table
                .clone()
                .find(|t| t.interface_id == getter_id)
                .unwrap()
                .methods[get_islot]
                .clone()
        };

        let partial = layout.class("Partial").unwrap();
        assert!(partial.is_abstract && partial.empty_slots.is_empty());
        assert_eq!(partial.vtable[slot].impl_symbol, None);
        assert_eq!(itable_entry("Partial"), None);

        // `Stale` has no `get`: both tables call one stub, which names the interface's method.
        let stale = layout.class("Stale").unwrap();
        let [stub] = &stale.empty_slots[..] else {
            panic!("{:?}", stale.empty_slots);
        };
        assert_eq!(stub.error, brolga_frontend::SlotError::AbstractMethod);
        assert!(!stub.has_frame);
        assert_eq!(
            stub.message,
            "Receiver class Stale does not define or inherit an implementation of the resolved \
             method 'abstract int get()' of interface Getter."
        );
        assert_eq!(stale.vtable[slot].impl_symbol.as_ref(), Some(&stub.symbol));
        assert_eq!(itable_entry("Stale"), Some((stub.symbol.clone(), false)));

        // `Hidden.get` is not public: a virtual call runs it, an interface call throws.
        let hidden = layout.class("Hidden").unwrap();
        let [stub] = &hidden.empty_slots[..] else {
            panic!("{:?}", hidden.empty_slots);
        };
        assert_eq!(stub.error, brolga_frontend::SlotError::IllegalAccess);
        assert_eq!(stub.message, "'int Hidden.get()'");
        // A package-private method shares no slot with the public interface method it
        // overrides, because a subclass in another package overrides only the interface method.
        let hidden_slot = layout
            .method_vtable_slot("Hidden", "Hidden", "get", "()I")
            .unwrap();
        let getter_slot = layout
            .method_vtable_slot("Hidden", "Getter", "get", "()I")
            .unwrap();
        assert_ne!(hidden_slot, getter_slot);
        for slot in [hidden_slot, getter_slot] {
            assert_eq!(
                hidden.vtable[slot].impl_symbol.as_deref(),
                Some(mangle_method_symbol("Hidden", "get", "()I").as_str())
            );
        }
        assert_eq!(itable_entry("Hidden"), Some((stub.symbol.clone(), false)));
    }

    #[test]
    fn layout_gives_interface_only_methods_a_class_slot_and_selects_the_most_specific_default() {
        let mut meta = build_program_metadata(Vec::new(), &[], Some("TestMain")).unwrap();
        let object = "java/lang/Object";
        push_class(&mut meta, "Getter", object, &[], true, &[("get", true)]);
        push_class(&mut meta, "AbstractGetter", object, &["Getter"], false, &[]);
        meta.classes.last_mut().unwrap().is_abstract = true;
        push_class(
            &mut meta,
            "Five",
            "AbstractGetter",
            &[],
            false,
            &[("get", false)],
        );
        push_class(&mut meta, "Zeta", object, &[], true, &[("who", false)]);
        push_class(
            &mut meta,
            "Alpha",
            object,
            &["Zeta"],
            true,
            &[("who", false)],
        );
        push_class(&mut meta, "Both", object, &["Zeta", "Alpha"], false, &[]);
        let built = ProgramLayout::build(&meta, &Default::default());
        let layout = built.view(&meta);

        // `AbstractGetter.get` exists only on `Getter`, yet `invokevirtual AbstractGetter.get`
        // needs a slot, and the subclass fills that same slot.
        let slot = layout.vtable_slot("AbstractGetter", "get", "()I").unwrap();
        assert_eq!(layout.vtable_slot("Five", "get", "()I"), Some(slot));
        assert_eq!(
            layout.class("AbstractGetter").unwrap().vtable[slot].impl_symbol,
            None
        );
        let five = layout.class("Five").unwrap();
        let five_get = mangle_method_symbol("Five", "get", "()I");
        assert_eq!(
            five.vtable[slot].impl_symbol.as_deref(),
            Some(five_get.as_str())
        );
        let (getter_id, get_islot) = layout
            .interface_method_slot("Getter", "get", "()I")
            .unwrap();
        let itable = five
            .itables
            .iter()
            .find(|t| t.interface_id == getter_id)
            .unwrap();
        assert_eq!(itable.methods[get_islot], Some((five_get, false)));

        // `Alpha.who` overrides `Zeta.who`, so it wins in the vtable and in both itables.
        let both = layout.class("Both").unwrap();
        let alpha_who = mangle_method_symbol("Alpha", "who", "()I");
        let who_slot = layout.vtable_slot("Both", "who", "()I").unwrap();
        assert_eq!(
            both.vtable[who_slot].impl_symbol.as_deref(),
            Some(alpha_who.as_str())
        );
        for iface in ["Zeta", "Alpha"] {
            let (id, islot) = layout.interface_method_slot(iface, "who", "()I").unwrap();
            let itable = both.itables.iter().find(|t| t.interface_id == id).unwrap();
            assert_eq!(
                itable.methods[islot],
                Some((alpha_who.clone(), false)),
                "{iface}"
            );
        }
    }
}
