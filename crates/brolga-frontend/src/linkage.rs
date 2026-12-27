//! Linkage errors of classes compiled at different times: member instructions that contradict
//! the class they name, and table entries of concrete classes that select no method to run.
//!
//! A class can change between a class and an interface, or a member between static and
//! instance, after the code that names it was compiled. The JVM throws
//! `IncompatibleClassChangeError` each time such an instruction runs (JVMS §5.4.3, §6.5), so
//! the lifter replaces the instruction with that throw.
//!
//! Classes compiled at different times can leave a concrete class without an implementation of
//! a method one of its supertypes declares: an abstract method added later, a default removed,
//! two defaults that now conflict. `javac` never sees such a class path, but the JVM accepts it
//! and throws a linkage error when a call selects nothing (JVMS §6.5 `invokevirtual`,
//! `invokeinterface`), not when the class loads. An `invokeinterface` that selects a method that
//! is not public throws too.
//!
//! Each such entry calls a stub that throws the JVM's error. The message and the stack trace
//! follow HotSpot, which words the error two ways. When any superinterface of the class has a
//! default method, HotSpot generates an "overpass" method in the class for each interface method
//! that nothing in the class chain declares. The overpass names the class, and shows as a frame
//! of the class with no line. Otherwise the error comes from the dispatch itself, names the
//! resolved method, and shows no frame of its own.

use pliron::{
    builtin::{op_interfaces::OneResultInterface, ops::FuncOp, types::FunctionType},
    context::{Context, Ptr},
    identifier::Identifier,
    linked_list::ContainsLinkedList,
    op::Op,
    operation::Operation,
    r#type::TypeHandle,
};
use rustc_hash::FxHashMap;

use crate::{
    access::Access,
    descriptor::{JvmType, parse_method_descriptor},
    finding::BytecodeSite,
    frames::is_library_class,
    hierarchy::{ClassInfo, ProgramMetadata, Visibility},
    java_dialect::{
        JavaConstStringOp, JavaInitClassOp, JavaInvokeSpecialOp, JavaNewOp, JavaThrowOp,
        JavaUnwindReturnOp, jvm_type_to_pliron,
    },
    mangle_empty_slot_symbol,
};

const OBJECT: &str = "java/lang/Object";

/// An instruction that invokes a method.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Invoke {
    Virtual,
    Interface,
    Special,
    Static,
}

/// What a member instruction does when it contradicts the class it names.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum Mismatch {
    /// It throws `IncompatibleClassChangeError` with this message, worded as HotSpot words it.
    Throws(String),
    /// The compiler does not model what the JVM does, so the instruction is a finding.
    Refused,
}

/// An `invokespecial` that selects an abstract method, which throws `AbstractMethodError` each
/// time it runs (JVMS §6.5).
#[derive(Debug, PartialEq, Eq)]
pub(crate) struct AbstractSpecial {
    /// The exception's message, worded as HotSpot words it.
    pub message: String,
    /// The class that HotSpot gives an overpass method, which a stack trace shows as a frame
    /// with no line.
    pub overpass: Option<String>,
}

impl ProgramMetadata {
    /// Whether a method constant names the program's `owner` as a class where it is an
    /// interface, or the reverse. Resolving it fails before the method is looked up
    /// (JVMS §5.4.3.3, §5.4.3.4), so no access to a method is checked.
    pub(crate) fn wrong_kind(&self, owner: &str, interface_ref: bool) -> bool {
        !is_library_class(owner)
            && self
                .get(owner)
                .is_some_and(|class| class.is_interface != interface_ref)
    }

    /// How the method instruction `invoke` contradicts `owner`, if it does.
    /// `interface_ref` says its constant is an `InterfaceMethodref`.
    ///
    /// A constant of the wrong kind fails resolution before the method is looked up
    /// (JVMS §5.4.3.3 step 1, §5.4.3.4 step 1). A resolved method must then be static for
    /// `invokestatic` and not static for the others (§6.5). A reference that does not resolve
    /// is not a mismatch.
    pub(crate) fn method_mismatch(
        &self,
        invoke: Invoke,
        interface_ref: bool,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<Mismatch> {
        let class = self.get(owner)?;
        if class.is_interface != interface_ref {
            // Our library's type may not be what the JDK's is. A class file whose `invokespecial`
            // names a superclass or superinterface of the wrong kind does not load on the JVM.
            if is_library_class(owner) || invoke == Invoke::Special {
                return Some(Mismatch::Refused);
            }
            return Some(Mismatch::Throws(match invoke {
                Invoke::Virtual => format!(
                    "Found interface {}, but class was expected",
                    external(owner)
                ),
                Invoke::Interface => format!(
                    "Found class {}, but interface was expected",
                    external(owner)
                ),
                Invoke::Static => format!(
                    "Method '{}' must be {} constant",
                    external_method(Some(owner), name, descriptor),
                    if class.is_interface {
                        "InterfaceMethodref"
                    } else {
                        "Methodref"
                    },
                ),
                Invoke::Special => unreachable!("refused above"),
            }));
        }
        let resolved = self.resolve_method(owner, name, descriptor)?;
        let needs_static = invoke == Invoke::Static;
        // A library method that differs is a gap in the library, which lowering reports.
        if resolved.method.is_static == needs_static || is_library_class(&resolved.declarer.name) {
            return None;
        }
        let wanted = if needs_static {
            "Expected static"
        } else if resolved.declarer.is_interface {
            "Expected instance not static"
        } else {
            "Expecting non-static"
        };
        Some(Mismatch::Throws(format!(
            "{wanted} method '{}'",
            external_method(Some(&resolved.declarer.name), name, descriptor)
        )))
    }

    /// The error of an `invokespecial` of `caller` naming `owner` that selects an abstract
    /// method. `None` means the lookup selects something else or fails in another way, and
    /// also that the library may hold the method the JDK would run: the abstract declaration is
    /// the library's, or only interfaces declare the method and a library supertype takes part.
    pub(crate) fn abstract_special(
        &self,
        caller: &str,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<AbstractSpecial> {
        if name == "<init>" {
            return None;
        }
        let resolved = self.resolve_method(owner, name, descriptor)?;
        let visibility = resolved.method.visibility;
        // The JVM checks access before it looks for the method to run. A private method is
        // never the abstract one.
        let access = self.member_access(
            caller,
            owner,
            &resolved.declarer.name,
            visibility,
            resolved.method.is_static,
        );
        if resolved.method.is_static
            || visibility == Visibility::Private
            || access == Access::Denied
            || !self.class_accessible(caller, self.get(owner)?)
        {
            return None;
        }
        let start = self
            .super_lookup_start(caller, owner, name)
            .unwrap_or(owner);
        let class = self.get(start)?;
        let plain = |declarer: &str| AbstractSpecial {
            message: format!("'{}'", external_method(Some(declarer), name, descriptor)),
            overpass: None,
        };
        if let Some(found) = self.special_declaration(class, name, descriptor) {
            return (found.method.is_abstract && !is_library_class(&found.declarer.name))
                .then(|| plain(owner));
        }
        let maximal = self.maximally_specific_methods(class, name, descriptor);
        // `Object` has these in the JDK and the metadata's `Object` does not.
        let object_member = matches!(
            (name, descriptor),
            ("clone", "()Ljava/lang/Object;") | ("finalize", "()V")
        );
        if object_member
            || maximal.is_empty()
            || maximal
                .iter()
                .any(|m| !m.method.is_abstract || is_library_class(&m.declarer.name))
            || self.library_may_implement(class)
        {
            return None;
        }
        // HotSpot gives an overpass to an interface as it does to a class.
        if self.has_default_above(class) {
            return Some(AbstractSpecial {
                message: format!("Method {}.{name}{descriptor} is abstract", class.name),
                overpass: Some(class.name.clone()),
            });
        }
        if class.is_interface {
            return Some(plain(owner));
        }
        let declarers: Vec<&str> = maximal.iter().map(|m| m.declarer.name.as_str()).collect();
        Some(plain(self.hotspot_order(class, &declarers)[0]))
    }

    /// How a field instruction contradicts the field it resolves to, if it does
    /// (JVMS §6.5): `getstatic` and `putstatic` need a static field, `getfield` and `putfield`
    /// an instance field. The message names `owner`, the class the instruction names, where a
    /// method's names the declaring class.
    pub(crate) fn field_mismatch(
        &self,
        needs_static: bool,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<Mismatch> {
        let resolved = self.resolve_field(owner, name, descriptor)?;
        // A library field that differs is a gap in the library, which lowering reports.
        if resolved.is_static == needs_static || is_library_class(&resolved.declarer.name) {
            return None;
        }
        let wanted = if needs_static { "static" } else { "non-static" };
        Some(Mismatch::Throws(format!(
            "Expected {wanted} field {}.{name}",
            external(owner)
        )))
    }
}

/// The linkage error a call through an entry with no method throws.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum SlotError {
    /// Selection finds an abstract method, or no method and no default.
    AbstractMethod,
    /// Selection finds no method and several maximally-specific defaults.
    ConflictingDefaults,
    /// `invokeinterface` selects a method that is not public.
    IllegalAccess,
}

impl SlotError {
    pub const fn exception_class(self) -> &'static str {
        match self {
            Self::AbstractMethod => "java/lang/AbstractMethodError",
            Self::ConflictingDefaults => "java/lang/IncompatibleClassChangeError",
            Self::IllegalAccess => "java/lang/IllegalAccessError",
        }
    }
}

/// A table entry of a concrete class that calls a stub throwing `error`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EmptySlot {
    /// The stub's function symbol.
    pub symbol: String,
    /// The class whose table holds the entry.
    pub class: String,
    pub name: String,
    pub descriptor: String,
    /// The class or interface whose method a call through the entry resolves to.
    pub resolved: String,
    pub error: SlotError,
    /// The exception's message, worded as HotSpot words it.
    pub message: String,
    /// Whether a stack trace shows the stub as a frame of `class`, as HotSpot shows an overpass.
    pub has_frame: bool,
}

impl ProgramMetadata {
    /// The stub for an entry of the concrete class `class` whose method `name descriptor`
    /// selects no method, for calls that resolve to the method of `resolved`.
    pub fn empty_slot(
        &self,
        class: &ClassInfo,
        resolved: &str,
        name: &str,
        descriptor: &str,
    ) -> EmptySlot {
        let in_class_chain = self.class_chain_declares(class, name, descriptor);
        let maximal = self.maximally_specific_methods(class, name, descriptor);
        let defaults: Vec<&str> = maximal
            .iter()
            .filter(|m| !m.method.is_abstract)
            .map(|m| m.declarer.name.as_str())
            .collect();
        let error = if !in_class_chain && defaults.len() > 1 {
            SlotError::ConflictingDefaults
        } else {
            SlotError::AbstractMethod
        };
        let overpass = !in_class_chain && self.has_default_above(class);
        let (message, resolved, tag) = if error == SlotError::ConflictingDefaults {
            let mut message = "Conflicting default methods:".to_owned();
            for declarer in self.hotspot_order(class, &defaults) {
                message.push_str(&format!(" {declarer}.{name}"));
            }
            (message, resolved, "conflict".to_owned())
        } else if overpass {
            let message = format!("Method {}.{name}{descriptor} is abstract", class.name);
            (message, resolved, "overpass".to_owned())
        } else {
            let kind = match self.get(resolved) {
                Some(info) if info.is_interface => "interface",
                Some(info) if info.is_abstract => "abstract class",
                _ => "class",
            };
            let message = format!(
                "Receiver class {} does not define or inherit an implementation of the resolved \
                 method 'abstract {}' of {kind} {}.",
                external(&class.name),
                external_method(None, name, descriptor),
                external(resolved),
            );
            (message, resolved, format!("abstract.{resolved}"))
        };
        EmptySlot {
            symbol: mangle_empty_slot_symbol(&class.name, name, descriptor, &tag),
            class: class.name.clone(),
            name: name.to_owned(),
            descriptor: descriptor.to_owned(),
            resolved: resolved.to_owned(),
            error,
            message,
            has_frame: overpass,
        }
    }

    /// The stub for an itable entry of the concrete class `class` for the interface method
    /// `name descriptor` of `resolved`, whose selected method is not public.
    pub fn illegal_access_slot(
        &self,
        class: &ClassInfo,
        resolved: &str,
        name: &str,
        descriptor: &str,
    ) -> EmptySlot {
        EmptySlot {
            symbol: mangle_empty_slot_symbol(&class.name, name, descriptor, "access"),
            class: class.name.clone(),
            name: name.to_owned(),
            descriptor: descriptor.to_owned(),
            resolved: resolved.to_owned(),
            error: SlotError::IllegalAccess,
            message: format!("'{}'", external_method(Some(&class.name), name, descriptor)),
            has_frame: false,
        }
    }

    /// Whether the JDK's library may give `class` an implementation this library lacks: a
    /// library supertype declares or inherits a method besides `Object`'s. The JDK's version of
    /// that type can declare methods and defaults this one does not, so a program compiled
    /// against the JDK can rely on any of them. A marker such as `Serializable`, which declares
    /// nothing here, is taken to declare nothing there.
    pub fn library_may_implement(&self, class: &ClassInfo) -> bool {
        let mut cur = Some(class);
        while let Some(info) = cur {
            if is_library_class(&info.name) && self.declares_methods(&info.name) {
                return true;
            }
            cur = info.super_name.as_deref().and_then(|s| self.get(s));
        }
        self.transitive_interfaces(&class.name)
            .iter()
            .any(|iface| is_library_class(iface) && self.declares_methods(iface))
    }

    /// Whether `name` or a supertype other than `Object` declares a method besides constructors
    /// and static initializers. A class missing here counts, since nothing is known of it.
    fn declares_methods(&self, name: &str) -> bool {
        if name == OBJECT {
            return false;
        }
        let Some(info) = self.get(name) else {
            return true;
        };
        info.methods
            .iter()
            .any(|m| m.name != "<init>" && m.name != "<clinit>")
            || info
                .super_name
                .as_deref()
                .is_some_and(|s| self.declares_methods(s))
            || info.interfaces.iter().any(|i| self.declares_methods(i))
    }

    /// Whether `class` or a superclass declares a non-static, non-private method `name
    /// descriptor`, abstract or not. Otherwise the method is what HotSpot calls a miranda.
    fn class_chain_declares(&self, class: &ClassInfo, name: &str, descriptor: &str) -> bool {
        let mut cur = Some(class);
        while let Some(info) = cur {
            if info.methods.iter().any(|m| {
                m.name == name
                    && m.descriptor == descriptor
                    && !m.is_static
                    && m.visibility != Visibility::Private
            }) {
                return true;
            }
            cur = info.super_name.as_deref().and_then(|s| self.get(s));
        }
        false
    }

    /// Whether `class` itself, if an interface, or a superinterface of it or of a superclass
    /// declares an instance method with a body, private ones included, which makes HotSpot look
    /// for defaults when it loads `class`.
    fn has_default_above(&self, class: &ClassInfo) -> bool {
        self.transitive_interfaces(&class.name).iter().any(|iface| {
            self.get(iface).is_some_and(|info| {
                info.methods
                    .iter()
                    .any(|m| !m.is_static && !m.is_abstract && m.name != "<clinit>")
            })
        })
    }

    /// `declarers` in the order HotSpot finds them: depth first from `class`, each type's
    /// superclass before its interfaces in declaration order.
    fn hotspot_order<'a>(&self, class: &ClassInfo, declarers: &[&'a str]) -> Vec<&'a str> {
        let mut rank: FxHashMap<&str, usize> = FxHashMap::default();
        let mut stack: Vec<&str> = vec![class.name.as_str()];
        while let Some(name) = stack.pop() {
            let Some(info) = self.get(name) else {
                continue;
            };
            // A type met again was expanded on its first visit, and the hierarchy has no
            // cycles, so its supertypes all have their ranks already.
            if rank.contains_key(info.name.as_str()) {
                continue;
            }
            rank.insert(info.name.as_str(), rank.len());
            for iface in info.interfaces.iter().rev() {
                stack.push(iface);
            }
            if let Some(sup) = &info.super_name {
                stack.push(sup);
            }
        }
        let mut ordered = declarers.to_vec();
        ordered.sort_by_key(|d| rank[d]);
        ordered
    }
}

/// `java/lang/String` as `java.lang.String`.
fn external(internal: &str) -> String {
    internal.replace('/', ".")
}

/// A type as Java source writes it: `int`, `java.lang.String[]`.
fn external_type(ty: &JvmType) -> String {
    match ty {
        JvmType::Boolean => "boolean".to_owned(),
        JvmType::Byte => "byte".to_owned(),
        JvmType::Char => "char".to_owned(),
        JvmType::Short => "short".to_owned(),
        JvmType::Int => "int".to_owned(),
        JvmType::Long => "long".to_owned(),
        JvmType::Float => "float".to_owned(),
        JvmType::Double => "double".to_owned(),
        JvmType::Reference(name) => match name.strip_prefix('[') {
            Some(component) => {
                let component = crate::descriptor::parse_field_descriptor(component)
                    .expect("an array descriptor's component parses");
                format!("{}[]", external_type(&component))
            }
            None => external(name),
        },
    }
}

/// A method as HotSpot prints it in a linkage error: `int m(java.lang.String[], long)`, with
/// its class when `class` is given: `int p.C.m(long)`.
fn external_method(class: Option<&str>, name: &str, descriptor: &str) -> String {
    let sig = parse_method_descriptor(descriptor).expect("a method descriptor parses");
    let ret = sig
        .return_type
        .as_ref()
        .map_or_else(|| "void".to_owned(), external_type);
    let params: Vec<String> = sig.params.iter().map(external_type).collect();
    let owner = class.map_or_else(String::new, |c| format!("{}.", external(c)));
    format!("{ret} {owner}{name}({})", params.join(", "))
}

/// Builds `slot`'s stub: a function with the method's signature, receiver first, that throws
/// the slot's error. An overpass stub's ops carry a site with no line, so a trace shows a frame
/// of the class.
pub(crate) fn emit_empty_slot_stub(
    ctx: &mut Context,
    slot: &EmptySlot,
    metadata: &ProgramMetadata,
    op_locations: &mut FxHashMap<Ptr<Operation>, BytecodeSite>,
) -> FuncOp {
    let sig = parse_method_descriptor(&slot.descriptor).expect("a method descriptor parses");
    let mut param_tys: Vec<TypeHandle> = Vec::with_capacity(1 + sig.params.len());
    param_tys.push(jvm_type_to_pliron(
        ctx,
        &JvmType::Reference(slot.class.clone()),
    ));
    for ty in &sig.params {
        param_tys.push(jvm_type_to_pliron(ctx, ty));
    }
    let ret_tys: Vec<TypeHandle> = sig
        .return_type
        .iter()
        .map(|t| jvm_type_to_pliron(ctx, t))
        .collect();
    let func_ty = FunctionType::get(ctx, param_tys, ret_tys);
    let ident: Identifier = slot
        .symbol
        .clone()
        .try_into()
        .expect("a mangled symbol is an identifier");
    let func = FuncOp::new(ctx, ident, func_ty);
    let bb = func.get_entry_block(ctx);

    let exception = slot.error.exception_class();
    if metadata.needs_init(exception) {
        let guard = JavaInitClassOp::new(ctx, exception);
        guard.get_operation().insert_at_back(bb, ctx);
    }
    let new_op = JavaNewOp::new(ctx, exception);
    new_op.get_operation().insert_at_back(bb, ctx);
    let obj = new_op.get_result(ctx);
    let message = JavaConstStringOp::new(ctx, slot.message.encode_utf16().collect());
    message.get_operation().insert_at_back(bb, ctx);
    let message = message.get_result(ctx);
    let init = JavaInvokeSpecialOp::new(
        ctx,
        exception,
        "<init>",
        "(Ljava/lang/String;)V",
        vec![obj, message],
        None,
    );
    init.get_operation().insert_at_back(bb, ctx);
    let throw = JavaThrowOp::new(ctx, obj);
    throw.get_operation().insert_at_back(bb, ctx);
    let unwind = JavaUnwindReturnOp::new(ctx);
    unwind.get_operation().insert_at_back(bb, ctx);

    if slot.has_frame {
        let site = BytecodeSite {
            bytecode_offset: 0,
            line: None,
        };
        for op in bb.deref(ctx).iter(ctx) {
            op_locations.insert(op, site);
        }
    }
    func
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::hierarchy::{ClassOrigin, DeclaredNames, MethodInfo, build_program_metadata};

    fn type_info(
        name: &str,
        interfaces: &[String],
        is_interface: bool,
        default_m: bool,
    ) -> ClassInfo {
        ClassInfo {
            name: name.to_owned(),
            super_name: Some(OBJECT.to_owned()),
            interfaces: interfaces.to_vec(),
            is_interface,
            is_abstract: is_interface,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level(name),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods: default_m
                .then(|| MethodInfo {
                    name: "m".to_owned(),
                    descriptor: "()I".to_owned(),
                    symbol: format!("{name}.m"),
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
                })
                .into_iter()
                .collect(),
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::User,
        }
    }

    /// A lattice 60 levels deep has 2^60 paths from `C` to its top, so this finishes only if
    /// the conflict message's walk expands each type once.
    #[test]
    fn a_conflict_message_walks_each_shared_superinterface_once() {
        let mut meta = build_program_metadata(Vec::new(), &[], Some("Main")).unwrap();
        let mut types = vec![
            type_info("L", &[], true, true),
            type_info("R", &[], true, true),
        ];
        let mut below = vec!["L".to_owned(), "R".to_owned()];
        for level in 0..60 {
            let pair = [format!("D{level}a"), format!("D{level}b")];
            for name in &pair {
                types.push(type_info(name, &below, true, false));
            }
            below = pair.to_vec();
        }
        types.push(type_info("C", &below[..1], false, false));
        for info in types {
            meta.class_index
                .insert(info.name.clone(), meta.classes.len());
            meta.classes.push(info);
        }
        let class = meta.get("C").unwrap();
        let slot = meta.empty_slot(class, "L", "m", "()I");
        assert_eq!(slot.error, SlotError::ConflictingDefaults);
        assert_eq!(slot.message, "Conflicting default methods: L.m R.m");
    }

    /// The `super` call of `p/Sub`, whose superclass is `Parent`, to `m()I` of `Parent`.
    fn super_call(parent: ClassInfo, interfaces: Vec<ClassInfo>) -> Option<AbstractSpecial> {
        let mut meta = build_program_metadata(Vec::new(), &[], Some("Main")).unwrap();
        let name = parent.name.clone();
        let mut sub = type_info("p/Sub", &[], false, false);
        sub.super_name = Some(name.clone());
        for info in interfaces.into_iter().chain([parent, sub]) {
            meta.class_index
                .insert(info.name.clone(), meta.classes.len());
            meta.classes.push(info);
        }
        meta.abstract_special("p/Sub", &name, "m", "()I")
    }

    /// A class that declares `m` with what `change` makes of a public concrete method.
    fn declaring(name: &str, change: impl FnOnce(&mut MethodInfo)) -> ClassInfo {
        let mut info = type_info(name, &[], false, true);
        change(&mut info.methods[0]);
        info
    }

    #[test]
    fn only_an_abstract_selection_is_an_abstract_call() {
        let public = super_call(declaring("q/P", |m| m.is_abstract = true), vec![]);
        assert_eq!(public.unwrap().message, "'int q.P.m()'");
        let protected = declaring("q/P", |m| {
            m.is_abstract = true;
            m.visibility = Visibility::Protected;
        });
        assert!(super_call(protected, vec![]).is_some());

        // Each of these throws another error or runs a method.
        let refused: [fn(&mut MethodInfo); 4] = [
            |_| {},
            |m| m.is_static = true,
            |m| m.visibility = Visibility::Private,
            |m| {
                m.is_abstract = true;
                m.visibility = Visibility::Package;
            },
        ];
        for change in refused {
            assert_eq!(super_call(declaring("q/P", change), vec![]), None);
        }
        let gone = type_info("q/P", &[], false, false);
        assert_eq!(super_call(gone, vec![]), None);

        let defaults = vec![
            type_info("L", &[], true, true),
            type_info("R", &[], true, true),
        ];
        let conflicting = type_info("q/P", &["L".to_owned(), "R".to_owned()], false, false);
        assert_eq!(super_call(conflicting, defaults), None);
    }

    #[test]
    fn an_abstract_method_the_library_may_implement_is_not_an_abstract_call() {
        let abstract_interface = |name: &str| {
            let mut info = type_info(name, &[], true, true);
            info.methods[0].is_abstract = true;
            info
        };
        let inheriting = |interfaces: &[&str]| {
            let interfaces: Vec<String> = interfaces.iter().map(|&i| i.to_owned()).collect();
            type_info("q/P", &interfaces, false, false)
        };
        let user = super_call(inheriting(&["I"]), vec![abstract_interface("I")]);
        assert_eq!(user.unwrap().message, "'int I.m()'");

        let library = "java/util/Gap";
        let declared_there = super_call(inheriting(&[library]), vec![abstract_interface(library)]);
        assert_eq!(declared_there, None);
        let beside_it = vec![abstract_interface("I"), type_info(library, &[], true, true)];
        assert_eq!(super_call(inheriting(&["I", library]), beside_it), None);
        let superclass = declaring("java/util/Base", |m| m.is_abstract = true);
        assert_eq!(super_call(superclass, vec![]), None);
    }
}
