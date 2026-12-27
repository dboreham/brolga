//! Field and method resolution and method selection over the closed-world `ProgramMetadata`,
//! following JVMS §5.4.3.2 to §5.4.3.4, §5.4.6, and the `invokespecial` lookup in §6.5.
//!
//! Every pass that maps a symbolic reference `(owner, name, descriptor)` to a declaration uses
//! these functions, so lowering, vtable layout and the optimizer agree on the target.
//!
//! A superinterface missing from the program is treated as declaring nothing, because it has no
//! class file and so no code or storage to resolve to. A missing superclass ends the search.

use crate::{
    hierarchy::{ClassInfo, FieldInfo, MethodInfo, ProgramMetadata, Visibility},
    mangle_field_symbol,
};

const OBJECT: &str = "java/lang/Object";

/// The declaration a field reference resolves to.
#[derive(Debug, Clone, Copy)]
pub struct ResolvedField<'a> {
    pub declarer: &'a ClassInfo,
    pub field: &'a FieldInfo,
    pub is_static: bool,
}

impl ResolvedField<'_> {
    /// Symbol of the global that holds a static field.
    pub fn static_symbol(&self) -> String {
        assert!(self.is_static, "instance field has no global symbol");
        mangle_field_symbol(
            &self.declarer.name,
            &self.field.name,
            &self.field.descriptor,
        )
    }
}

/// A method declaration together with the class or interface that declares it.
#[derive(Debug, Clone, Copy)]
pub struct ResolvedMethod<'a> {
    pub declarer: &'a ClassInfo,
    pub method: &'a MethodInfo,
}

impl ProgramMetadata {
    /// Field resolution (JVMS §5.4.3.2): the class, then its direct superinterfaces recursively,
    /// then its superclass.
    pub fn resolve_field(
        &self,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedField<'_>> {
        self.field_lookup(self.get(owner)?, name, descriptor)
    }

    fn field_lookup<'a>(
        &'a self,
        class: &'a ClassInfo,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedField<'a>> {
        let matches = |f: &&FieldInfo| f.name == name && f.descriptor == descriptor;
        if let Some(field) = class.instance_fields.iter().find(matches) {
            return Some(ResolvedField {
                declarer: class,
                field,
                is_static: false,
            });
        }
        if let Some(field) = class.static_fields.iter().find(matches) {
            return Some(ResolvedField {
                declarer: class,
                field,
                is_static: true,
            });
        }
        for iface in &class.interfaces {
            if let Some(info) = self.get(iface)
                && let Some(found) = self.field_lookup(info, name, descriptor)
            {
                return Some(found);
            }
        }
        let superclass = self.get(class.super_name.as_deref()?)?;
        self.field_lookup(superclass, name, descriptor)
    }

    /// Method resolution: JVMS §5.4.3.3 when `owner` is a class and interface method
    /// resolution (§5.4.3.4) when it is an interface. The constant pool entry kind must agree
    /// with the owner, so the owner decides which rule applies.
    pub fn resolve_method(
        &self,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'_>> {
        let class = self.get(owner)?;
        if class.is_interface {
            self.resolve_interface_method(class, name, descriptor)
        } else {
            self.resolve_class_method(class, name, descriptor)
        }
    }

    fn resolve_class_method<'a>(
        &'a self,
        class: &'a ClassInfo,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'a>> {
        let mut cur = class;
        loop {
            if let Some(found) = declared(cur, name, descriptor, |_| true) {
                return Some(found);
            }
            match cur.super_name.as_deref() {
                Some(sup) => cur = self.get(sup)?,
                None => break,
            }
        }
        self.superinterface_method(class, name, descriptor)
    }

    /// Interface method resolution (JVMS §5.4.3.4). `Object`'s public methods are consulted
    /// before superinterfaces, where the specification lists them after. The order cannot be
    /// observed: an interface may not declare a default method that overrides a method of
    /// `Object` (JLS §9.4.1.3), so no superinterface method competes with one.
    fn resolve_interface_method<'a>(
        &'a self,
        iface: &'a ClassInfo,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'a>> {
        if let Some(found) = declared(iface, name, descriptor, |_| true) {
            return Some(found);
        }
        if let Some(found) = self.public_object_method(name, descriptor) {
            return Some(found);
        }
        self.superinterface_method(iface, name, descriptor)
    }

    /// The superinterface steps shared by §5.4.3.3 and §5.4.3.4: the single non-abstract
    /// maximally-specific method if there is one, otherwise any candidate. The choice among
    /// several candidates is arbitrary in the specification; this takes the first in name order.
    fn superinterface_method<'a>(
        &'a self,
        class: &'a ClassInfo,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'a>> {
        let maximal = self.maximally_specific_methods(class, name, descriptor);
        single_concrete(&maximal).or_else(|| maximal.first().copied())
    }

    fn public_object_method(&self, name: &str, descriptor: &str) -> Option<ResolvedMethod<'_>> {
        declared(self.get(OBJECT)?, name, descriptor, |m| {
            m.visibility == Visibility::Public && !m.is_static
        })
    }

    /// The maximally-specific superinterface methods of `class` for a name and descriptor
    /// (JVMS §5.4.3.3), in interface name order.
    pub fn maximally_specific_methods<'a>(
        &'a self,
        class: &'a ClassInfo,
        name: &str,
        descriptor: &str,
    ) -> Vec<ResolvedMethod<'a>> {
        let candidates: Vec<ResolvedMethod<'a>> = self
            .transitive_interfaces(&class.name)
            .iter()
            .filter(|iface| **iface != class.name)
            .filter_map(|iface| self.get(iface))
            .filter_map(|iface| {
                declared(iface, name, descriptor, |m| {
                    !m.is_static && m.visibility != Visibility::Private
                })
            })
            .collect();
        candidates
            .iter()
            .filter(|c| {
                !candidates.iter().any(|other| {
                    other.declarer.name != c.declarer.name
                        && self.is_subtype(&other.declarer.name, &c.declarer.name)
                })
            })
            .copied()
            .collect()
    }

    /// Method selection (JVMS §5.4.6) for a receiver of exactly `class` and a resolved
    /// interface method, which every non-private instance method with the same name and
    /// descriptor overrides. Returns the selected declaration, which may be abstract, or `None`
    /// when no method is selected. [`Self::select_override`] handles class methods.
    ///
    /// When several maximally-specific defaults remain and no class declares the method, this
    /// selects nothing, because the JVM throws at that call. Resolution in
    /// [`Self::superinterface_method`] may pick any one of them, as §5.4.3.3 allows. The two
    /// must stay different: a caller that devirtualizes on this answer declines, where the
    /// arbitrary pick would name a method dispatch never runs.
    pub fn select_virtual(
        &self,
        class: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'_>> {
        let start = self.get(class)?;
        let mut cur = Some(start);
        while let Some(info) = cur {
            if let Some(found) = declared(info, name, descriptor, MethodInfo::is_virtual) {
                return Some(found);
            }
            cur = info.super_name.as_deref().and_then(|s| self.get(s));
        }
        single_concrete(&self.maximally_specific_methods(start, name, descriptor))
    }

    /// Method selection (JVMS §5.4.6) for a receiver of exactly `class` and the resolved
    /// non-private method `name descriptor` of `declarer`: the nearest declaration that
    /// overrides it (§5.4.5), or the resolved method itself. A package-private method is
    /// overridden only from its own run-time package, so a method of the same name in another
    /// package is skipped. Returns `None` when `class` does not inherit the method.
    pub fn select_override(
        &self,
        class: &str,
        declarer: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'_>> {
        let target = self.get(declarer)?;
        if target.is_interface {
            return self.select_virtual(class, name, descriptor);
        }
        let resolved = declared(target, name, descriptor, MethodInfo::is_virtual)
            .unwrap_or_else(|| panic!("{declarer} declares {name}{descriptor}"));
        let mut cur = self.get(class);
        while let Some(info) = cur {
            if info.name == target.name {
                return Some(resolved);
            }
            if let Some(found) = declared(info, name, descriptor, MethodInfo::is_virtual)
                && self.overrides(info, found.method, target, resolved.method)
            {
                return Some(found);
            }
            cur = info.super_name.as_deref().and_then(|s| self.get(s));
        }
        None
    }

    /// Whether `mc`, declared in class `c`, overrides `ma`, declared in `a`, a superclass or
    /// superinterface of `c` (JVMS §5.4.5). A package-private `ma` of another run-time package
    /// is overridden only through a method in a class between the two that overrides it.
    pub fn overrides(
        &self,
        c: &ClassInfo,
        mc: &MethodInfo,
        a: &ClassInfo,
        ma: &MethodInfo,
    ) -> bool {
        if !mc.is_virtual()
            || !ma.is_virtual()
            || mc.name != ma.name
            || mc.descriptor != ma.descriptor
        {
            return false;
        }
        if a.is_interface
            || ma.visibility != Visibility::Package
            || package_of(&c.name) == package_of(&a.name)
        {
            return true;
        }
        let mut cur = c.super_name.as_deref().and_then(|s| self.get(s));
        while let Some(b) = cur {
            if b.name == a.name {
                return false;
            }
            if let Some(mb) = declared(b, &ma.name, &ma.descriptor, MethodInfo::is_virtual)
                && self.overrides(c, mc, b, mb.method)
                && self.overrides(b, mb.method, a, ma)
            {
                return true;
            }
            cur = b.super_name.as_deref().and_then(|s| self.get(s));
        }
        false
    }

    /// The class that an `invokespecial` of `caller` naming `owner` is lifted to name.
    ///
    /// Where `owner` is a superclass of `caller`, the JVM looks the method up from the direct
    /// superclass of `caller`, not from `owner` (JVMS §6.5), and this is the class that lookup
    /// finds the method in. The two can differ after separate compilation: `javac` names
    /// `java/lang/Object` for a method of `Object` that no superclass declares, and a
    /// superclass may declare one since. Elsewhere, as in an interface's `I.super.m()`, this
    /// is `owner`.
    pub(crate) fn super_call_owner<'a>(
        &'a self,
        caller: &str,
        owner: &'a str,
        name: &str,
        descriptor: &str,
    ) -> &'a str {
        let Some(direct) = self.super_lookup_start(caller, owner, name) else {
            return owner;
        };
        let found = self.select_special(direct, name, descriptor);
        // The metadata's `Object` declares no `clone`: the runtime has it, for the calls that
        // name `Object`. It is a class's method, so it comes before any interface's.
        if (name, descriptor) == ("clone", "()Ljava/lang/Object;")
            && found.is_none_or(|found| found.declarer.is_interface)
        {
            return OBJECT;
        }
        found.map_or(owner, |found| &found.declarer.name)
    }

    /// The direct superclass of `caller`, where an `invokespecial` naming `owner` looks its
    /// method up from that class (JVMS §6.5): `owner` is a superclass of `caller`.
    pub(crate) fn super_lookup_start(&self, caller: &str, owner: &str, name: &str) -> Option<&str> {
        let names_superclass = name != "<init>"
            && owner != caller
            && self.get(owner).is_some_and(|c| !c.is_interface)
            && self.is_subtype(caller, owner);
        self.get(caller)
            .filter(|c| names_superclass && !c.is_interface)
            .and_then(|c| c.super_name.as_deref())
    }

    /// The `invokespecial` lookup (JVMS §6.5) from C = `owner`. The class that a lifted call
    /// names is C already: see [`Self::super_call_owner`].
    fn select_special(
        &self,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'_>> {
        let class = self.get(owner)?;
        self.special_declaration(class, name, descriptor)
            .or_else(|| single_concrete(&self.maximally_specific_methods(class, name, descriptor)))
    }

    /// Steps 1 to 3 of the `invokespecial` lookup from C = `class`: the declaration of C, of a
    /// superclass, or of `Object` for an interface. It may be abstract.
    pub(crate) fn special_declaration<'a>(
        &'a self,
        class: &'a ClassInfo,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'a>> {
        let instance = |m: &MethodInfo| !m.is_static;
        if let Some(found) = declared(class, name, descriptor, instance) {
            return Some(found);
        }
        if class.is_interface {
            return self.public_object_method(name, descriptor);
        }
        let mut cur = class.super_name.as_deref().and_then(|s| self.get(s));
        while let Some(info) = cur {
            if let Some(found) = declared(info, name, descriptor, instance) {
                return Some(found);
            }
            cur = info.super_name.as_deref().and_then(|s| self.get(s));
        }
        None
    }

    /// The method an `invokestatic` calls: the resolved method, which must be static.
    pub fn static_call_target(
        &self,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'_>> {
        self.resolve_method(owner, name, descriptor)
            .filter(|r| r.method.is_static)
    }

    /// The method an `invokespecial` calls (JVMS §6.5): resolution, then the lookup from
    /// `owner`. An `<init>` must be declared by `owner` itself. `None` covers every linkage or
    /// selection error, which the JVM reports as an `Error` subclass.
    pub fn special_call_target(
        &self,
        owner: &str,
        name: &str,
        descriptor: &str,
    ) -> Option<ResolvedMethod<'_>> {
        let resolved = self.resolve_method(owner, name, descriptor)?;
        if resolved.method.is_static {
            return None;
        }
        if name == "<init>" {
            return (resolved.declarer.name == owner).then_some(resolved);
        }
        self.select_special(owner, name, descriptor)
            .filter(|s| !s.method.is_abstract)
    }
}

fn declared<'a>(
    class: &'a ClassInfo,
    name: &str,
    descriptor: &str,
    accept: impl Fn(&MethodInfo) -> bool,
) -> Option<ResolvedMethod<'a>> {
    class
        .methods
        .iter()
        .find(|m| m.name == name && m.descriptor == descriptor && accept(m))
        .map(|method| ResolvedMethod {
            declarer: class,
            method,
        })
}

fn single_concrete<'a>(methods: &[ResolvedMethod<'a>]) -> Option<ResolvedMethod<'a>> {
    let mut concrete = methods.iter().filter(|m| !m.method.is_abstract);
    match (concrete.next(), concrete.next()) {
        (Some(only), None) => Some(*only),
        _ => None,
    }
}

/// Run-time package of a binary class name. One class loader defines the whole program, so the
/// package name alone identifies it.
pub(crate) fn package_of(class: &str) -> &str {
    class.rsplit_once('/').map_or("", |(pkg, _)| pkg)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::descriptor::JvmType;
    use crate::hierarchy::{ClassOrigin, DeclaredNames, build_program_metadata};

    const D: &str = "()I";

    struct Decl {
        name: &'static str,
        visibility: Visibility,
        is_static: bool,
        is_abstract: bool,
    }

    fn public(name: &'static str) -> Decl {
        Decl {
            name,
            visibility: Visibility::Public,
            is_static: false,
            is_abstract: false,
        }
    }

    fn with(
        name: &'static str,
        visibility: Visibility,
        is_static: bool,
        is_abstract: bool,
    ) -> Decl {
        Decl {
            name,
            visibility,
            is_static,
            is_abstract,
        }
    }

    fn class(
        name: &str,
        super_name: Option<&str>,
        interfaces: &[&str],
        is_interface: bool,
        methods: Vec<Decl>,
    ) -> ClassInfo {
        ClassInfo {
            name: name.to_owned(),
            super_name: super_name.map(str::to_owned),
            interfaces: interfaces.iter().map(|s| (*s).to_owned()).collect(),
            is_interface,
            is_abstract: is_interface,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level(name),
            modifiers: 0,
            instance_fields: Vec::new(),
            static_fields: Vec::new(),
            methods: methods
                .into_iter()
                .map(|d| MethodInfo {
                    name: d.name.to_owned(),
                    descriptor: D.to_owned(),
                    symbol: format!("{name}.{}", d.name),
                    visibility: d.visibility,
                    is_static: d.is_static,
                    is_abstract: d.is_abstract,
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
        }
    }

    fn iface(name: &str, interfaces: &[&str], methods: Vec<Decl>) -> ClassInfo {
        class(name, Some(OBJECT), interfaces, true, methods)
    }

    fn program(classes: Vec<ClassInfo>) -> ProgramMetadata {
        let mut meta = build_program_metadata(Vec::new(), &[], Some("Main")).unwrap();
        for c in classes {
            meta.class_index.insert(c.name.clone(), meta.classes.len());
            meta.classes.push(c);
        }
        meta
    }

    fn int_field(name: &str) -> FieldInfo {
        FieldInfo {
            name: name.to_owned(),
            descriptor: "I".to_owned(),
            jvm_type: JvmType::Int,
            visibility: Visibility::Public,
            is_final: false,
            is_volatile: false,
            is_transient: false,
        }
    }

    fn selected(meta: &ProgramMetadata, class: &str, name: &str) -> Option<String> {
        meta.select_virtual(class, name, D)
            .map(|r| r.method.symbol.clone())
    }

    #[test]
    fn fields_resolve_through_superinterfaces_before_the_superclass() {
        let mut top = iface("Top", &[], vec![]);
        top.static_fields.push(int_field("X"));
        let mid = iface("Mid", &["Top"], vec![]);
        let mut base = class("Base", Some(OBJECT), &[], false, vec![]);
        base.static_fields.push(int_field("X"));
        base.instance_fields.push(int_field("Y"));
        let mut sub = class("Sub", Some("Base"), &["Missing", "Mid"], false, vec![]);
        sub.static_fields.push(int_field("Z"));
        let meta = program(vec![top, mid, base, sub]);

        let x = meta.resolve_field("Sub", "X", "I").unwrap();
        assert_eq!(x.declarer.name, "Top");
        assert!(x.is_static);
        assert_eq!(x.static_symbol(), mangle_field_symbol("Top", "X", "I"));
        let y = meta.resolve_field("Sub", "Y", "I").unwrap();
        assert_eq!((y.declarer.name.as_str(), y.is_static), ("Base", false));
        assert_eq!(
            meta.resolve_field("Sub", "Z", "I").unwrap().declarer.name,
            "Sub"
        );
        assert_eq!(
            meta.resolve_field("Base", "X", "I").unwrap().declarer.name,
            "Base"
        );
        assert!(meta.resolve_field("Sub", "X", "J").is_none());
    }

    #[test]
    fn a_missing_superclass_ends_resolution() {
        let orphan = class("Orphan", Some("Gone"), &[], false, vec![]);
        let meta = program(vec![orphan]);
        assert!(meta.resolve_method("Orphan", "hashCode", "()I").is_none());
        assert!(meta.resolve_field("Orphan", "X", "I").is_none());
    }

    #[test]
    fn the_most_specific_default_is_selected_whatever_the_names() {
        let z = iface("Z", &[], vec![public("m")]);
        let a = iface("A", &["Z"], vec![public("m")]);
        let c = class("C", Some(OBJECT), &["Z", "A"], false, vec![]);
        let meta = program(vec![z, a, c]);

        assert_eq!(selected(&meta, "C", "m").as_deref(), Some("A.m"));
        let maximal = meta.maximally_specific_methods(meta.get("C").unwrap(), "m", D);
        assert_eq!(maximal.len(), 1);
        assert_eq!(meta.resolve_method("C", "m", D).unwrap().declarer.name, "A");
        assert_eq!(meta.resolve_method("Z", "m", D).unwrap().declarer.name, "Z");
    }

    #[test]
    fn unrelated_defaults_select_nothing_but_still_resolve() {
        let p = iface("P", &[], vec![public("m")]);
        let q = iface("Q", &[], vec![public("m")]);
        let c = class("C", Some(OBJECT), &["P", "Q"], false, vec![]);
        let meta = program(vec![p, q, c]);

        assert_eq!(selected(&meta, "C", "m"), None);
        assert_eq!(meta.resolve_method("C", "m", D).unwrap().declarer.name, "P");
    }

    #[test]
    fn an_abstract_redeclaration_hides_the_default_it_overrides() {
        let a = iface("A", &[], vec![public("m")]);
        let b = iface(
            "B",
            &["A"],
            vec![with("m", Visibility::Public, false, true)],
        );
        let c = class("C", Some(OBJECT), &["A", "B"], false, vec![]);
        let meta = program(vec![a, b, c]);

        assert_eq!(selected(&meta, "C", "m"), None);
        let maximal = meta.maximally_specific_methods(meta.get("C").unwrap(), "m", D);
        assert_eq!(maximal.len(), 1);
        assert_eq!(maximal[0].declarer.name, "B");
    }

    #[test]
    fn a_superclass_method_beats_a_default() {
        let a = iface("A", &[], vec![public("m")]);
        let base = class("Base", Some(OBJECT), &[], false, vec![public("m")]);
        let c = class("C", Some("Base"), &["A"], false, vec![]);
        let meta = program(vec![a, base, c]);
        assert_eq!(selected(&meta, "C", "m").as_deref(), Some("Base.m"));
    }

    #[test]
    fn private_and_static_methods_do_not_override() {
        let base = class(
            "Base",
            Some(OBJECT),
            &[],
            false,
            vec![public("m"), public("n")],
        );
        let sub = class(
            "Sub",
            Some("Base"),
            &[],
            false,
            vec![
                with("m", Visibility::Private, false, false),
                with("n", Visibility::Public, true, false),
            ],
        );
        let meta = program(vec![base, sub]);
        assert_eq!(selected(&meta, "Sub", "m").as_deref(), Some("Base.m"));
        assert_eq!(selected(&meta, "Sub", "n").as_deref(), Some("Base.n"));
        assert_eq!(
            meta.resolve_method("Sub", "m", D).unwrap().method.symbol,
            "Sub.m"
        );
    }

    #[test]
    fn interface_resolution_finds_public_object_methods() {
        let marker = iface("Marker", &[], vec![]);
        let meta = program(vec![marker]);
        let resolved = meta.resolve_method("Marker", "hashCode", "()I").unwrap();
        assert_eq!(resolved.declarer.name, OBJECT);
        assert!(meta.resolve_method("Marker", "nothing", D).is_none());
    }

    #[test]
    fn invokespecial_targets() {
        let top = iface("Top", &[], vec![public("q")]);
        let middle = iface("Middle", &["Top"], vec![]);
        let grand = class(
            "Grand",
            Some(OBJECT),
            &[],
            false,
            vec![
                public("<init>"),
                public("m"),
                with("s", Visibility::Public, true, false),
            ],
        );
        let mut parent = class(
            "Parent",
            Some("Grand"),
            &[],
            false,
            vec![with("a", Visibility::Public, false, true)],
        );
        parent.is_abstract = true;
        let meta = program(vec![top, middle, grand, parent]);

        let q = meta.special_call_target("Middle", "q", D).unwrap();
        assert_eq!(q.method.symbol, "Top.q");
        assert_eq!(
            meta.special_call_target("Parent", "m", D)
                .unwrap()
                .method
                .symbol,
            "Grand.m"
        );
        assert_eq!(
            meta.special_call_target("Grand", "<init>", D)
                .unwrap()
                .method
                .symbol,
            "Grand.<init>"
        );
        assert!(meta.special_call_target("Parent", "<init>", D).is_none());
        assert!(meta.special_call_target("Parent", "s", D).is_none());
        assert!(meta.special_call_target("Parent", "a", D).is_none());
        assert_eq!(
            meta.static_call_target("Parent", "s", D)
                .unwrap()
                .method
                .symbol,
            "Grand.s"
        );
        assert!(meta.static_call_target("Parent", "m", D).is_none());
    }

    #[test]
    fn package_private_methods_are_overridden_only_from_their_package() {
        // a/A.m is package-private; b/B redeclares m; a/C overrides A.m but not B.m; b/D
        // overrides B.m only. With public b/P.m, a/Q overrides both A.m and P.m.
        let a = class(
            "a/A",
            Some(OBJECT),
            &[],
            false,
            vec![with("m", Visibility::Package, false, false)],
        );
        let b = class(
            "b/B",
            Some("a/A"),
            &[],
            false,
            vec![with("m", Visibility::Package, false, false)],
        );
        let c = class(
            "a/C",
            Some("b/B"),
            &[],
            false,
            vec![with("m", Visibility::Package, false, false)],
        );
        let d = class(
            "b/D",
            Some("a/C"),
            &[],
            false,
            vec![with("m", Visibility::Package, false, false)],
        );
        let p = class("b/P", Some("a/A"), &[], false, vec![public("m")]);
        let q = class("a/Q", Some("b/P"), &[], false, vec![public("m")]);
        let meta = program(vec![a, b, c, d, p, q]);

        let pick = |class: &str, declarer: &str| {
            meta.select_override(class, declarer, "m", D)
                .map(|s| s.declarer.name.clone())
        };
        assert_eq!(pick("b/B", "a/A").as_deref(), Some("a/A"));
        assert_eq!(pick("a/C", "a/A").as_deref(), Some("a/C"));
        assert_eq!(pick("a/C", "b/B").as_deref(), Some("b/B"));
        assert_eq!(pick("b/D", "a/A").as_deref(), Some("a/C"));
        assert_eq!(pick("b/D", "b/B").as_deref(), Some("b/D"));
        assert_eq!(pick("a/Q", "a/A").as_deref(), Some("a/Q"));
        assert_eq!(pick("a/Q", "b/P").as_deref(), Some("a/Q"));
        assert_eq!(pick("b/P", "a/A").as_deref(), Some("a/A"));
    }
}
