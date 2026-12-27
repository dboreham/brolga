//! Closed-world class and interface hierarchy metadata extracted from JVM class files.

use crate::resolve::package_of;
use rustc_hash::{FxHashMap, FxHashSet};
use std::{borrow::Cow, collections::BTreeSet, sync::OnceLock};

use ristretto_classfile::{
    ClassAccessFlags, ClassFile, JavaStr, MethodAccessFlags,
    attributes::{Attribute, Instruction},
};

use crate::{
    Enclosing, FrontendError, MethodName,
    descriptor::{ArrayComponent, JvmType, array_component, element_class},
    enum_shape::StoreElsewhere,
    facts::{ClassFacts, is_package_info},
    finding::{
        EnumLabelDefect, Finding, FindingKind, FindingLocation, LoadFailure, MissingSupertype,
        SupertypeEdge, UnloadableSuperclass, WrongSupertype, is_jdk_class,
    },
    indy::{LAMBDA_INSTANCE_FIELD, SynthesizedLambda},
    is_library_class, mangle_method_symbol,
    subtypes::SubtypeIndex,
};

/// Origin of a class or interface in the closed-world program.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ClassOrigin {
    /// Compiled from user `.class` bytecode (or synthesized lambda class).
    User,
    /// Built-in core class whose `ClassMeta` lives in `brolga-rt` (`Object`, `Class`).
    BuiltinCore,
    /// Built-in class whose `ClassMeta` is emitted by `brolgac` (`Record` and exceptions).
    BuiltinEmitted,
}

/// Metadata for a single declared instance field.
#[derive(Debug, Clone, PartialEq)]
pub struct FieldInfo {
    pub name: String,
    pub descriptor: String,
    pub jvm_type: JvmType,
    pub visibility: Visibility,
    pub is_final: bool,
    pub is_volatile: bool,
    pub is_transient: bool,
}

/// Declared access level of a field or method.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Visibility {
    Public,
    Protected,
    Package,
    Private,
}

/// Metadata for a single declared method, including static, private and `<init>` methods.
#[derive(Debug, Clone, PartialEq)]
pub struct MethodInfo {
    pub name: String,
    pub descriptor: String,
    pub symbol: String,
    pub visibility: Visibility,
    pub is_static: bool,
    pub is_abstract: bool,
    pub is_final: bool,
    pub is_native: bool,
    pub is_synthetic: bool,
    pub is_bridge: bool,
    /// `ACC_SYNCHRONIZED`: a call holds the monitor of `this`, or of the class for a static
    /// method, while the body runs.
    pub is_synchronized: bool,
    /// The symbol names a `brolga-rt` function rather than a compiled Java method.
    pub is_runtime: bool,
    /// Internal class names from the method's `Exceptions` attribute (`throws` clause).
    pub declared_exceptions: Vec<String>,
}

/// The generic signature `java.lang.Class` would have, with the interfaces it has here.
pub(crate) const CLASS_SIGNATURE: &str = "<T:Ljava/lang/Object;>Ljava/lang/Object;Ljava/io/Serializable;\
     Ljava/lang/reflect/GenericDeclaration;Ljava/lang/reflect/Type;\
     Ljava/lang/reflect/AnnotatedElement;";

/// The standard library class whose static methods implement `Class`'s resource methods.
const RESOURCES_HELPER: &str = "brolga/internal/Resources";

/// The standard library class whose static methods implement `Class`'s simple and canonical
/// names. A program carries the declared-name data only when it compiles one of them.
pub const CLASS_NAMES_HELPER: &str = "brolga/internal/Classes";

/// The standard library class whose static methods implement `Class`'s generic signature
/// methods. A program carries the signature table only when it compiles one of them.
pub const SIGNATURES_HELPER: &str = "brolga/internal/Signatures";

/// The standard library class whose static methods implement `Object`'s monitor methods.
const MONITORS_HELPER: &str = "brolga/internal/Monitors";

/// The standard library class whose static methods implement `Throwable`'s stack trace methods.
const THROWABLE_HELPER: &str = "brolga/internal/Throwables";

impl MethodInfo {
    /// A public instance method implemented by the runtime function `symbol`.
    pub fn runtime(name: &str, descriptor: &str, symbol: &str) -> Self {
        Self {
            name: name.to_owned(),
            descriptor: descriptor.to_owned(),
            symbol: symbol.to_owned(),
            visibility: Visibility::Public,
            is_static: false,
            is_abstract: false,
            is_final: false,
            is_native: true,
            is_synthetic: false,
            is_bridge: false,
            is_synchronized: false,
            is_runtime: true,
            declared_exceptions: Vec::new(),
        }
    }

    /// An instance method of a final built-in class implemented by the static Java method
    /// `owner.name` with descriptor `static_descriptor`, which takes the receiver first. The two
    /// share a calling convention, so calls go straight to the Java method. It is recorded as
    /// private so it takes no slot in the class's vtable, which `brolga-rt` fixes; a private
    /// method is called directly, as a method of a final class may be.
    pub fn java_helper(name: &str, descriptor: &str, owner: &str, static_descriptor: &str) -> Self {
        Self {
            name: name.to_owned(),
            descriptor: descriptor.to_owned(),
            symbol: crate::mangle_method_symbol(owner, name, static_descriptor),
            visibility: Visibility::Private,
            is_static: false,
            is_abstract: false,
            is_final: false,
            is_native: false,
            is_synthetic: false,
            is_bridge: false,
            is_synchronized: false,
            is_runtime: false,
            declared_exceptions: Vec::new(),
        }
    }

    /// A final `Object` method implemented by the same-named static method of
    /// [`MONITORS_HELPER`], which takes the receiver first. `wait` declares
    /// `InterruptedException`.
    fn monitor_helper(name: &str, descriptor: &str, static_descriptor: &str, waits: bool) -> Self {
        Self {
            is_final: true,
            declared_exceptions: if waits {
                vec!["java/lang/InterruptedException".to_owned()]
            } else {
                Vec::new()
            },
            ..Self::java_helper(name, descriptor, MONITORS_HELPER, static_descriptor)
        }
    }

    /// A public instance method of a built-in class implemented by the static Java method
    /// `owner.name` with descriptor `static_descriptor`, which takes the receiver first. It takes
    /// a slot in the class's vtable, so a subclass may override it, and calls dispatch through
    /// the vtable as for any virtual method.
    pub fn virtual_java_helper(
        name: &str,
        descriptor: &str,
        owner: &str,
        static_descriptor: &str,
    ) -> Self {
        Self {
            visibility: Visibility::Public,
            ..Self::java_helper(name, descriptor, owner, static_descriptor)
        }
    }

    /// A public abstract interface method.
    pub fn interface_abstract(name: &str, descriptor: &str) -> Self {
        Self {
            name: name.to_owned(),
            descriptor: descriptor.to_owned(),
            symbol: String::new(),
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
        }
    }

    /// True for instance methods that take part in overriding: not static, private or `<init>`.
    pub fn is_virtual(&self) -> bool {
        !self.is_static && self.visibility != Visibility::Private && self.name != "<init>"
    }
}

/// The names `Class.getSimpleName()` and `Class.getCanonicalName()` report. A class's own
/// declared name may contain `$`, so they cannot be read off its binary name.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeclaredNames {
    /// The name as written in source: empty for an anonymous class.
    pub simple: String,
    /// The name as written in source with its enclosing classes, or `None` for a local or
    /// anonymous class and for a member of one.
    pub canonical: Option<String>,
    pub nesting: Nesting,
    /// The binary name of the immediately enclosing class. `None` for a top-level class, and for
    /// a local or anonymous class whose class file names none.
    pub enclosing: Option<String>,
}

/// Where a class is declared (JLS 8, 14.3, 15.9.5).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Nesting {
    TopLevel,
    Member,
    Local,
    Anonymous,
}

impl DeclaredNames {
    /// The names of the top-level class with the binary name `binary`.
    pub fn top_level(binary: &str) -> Self {
        Self {
            simple: binary
                .rsplit_once('/')
                .map_or(binary, |(_, simple)| simple)
                .to_owned(),
            canonical: Some(binary.replace('/', ".")),
            nesting: Nesting::TopLevel,
            enclosing: None,
        }
    }
}

/// Metadata for a single class or interface in the closed-world program.
#[derive(Debug, Clone, PartialEq)]
pub struct ClassInfo {
    pub name: String,
    pub super_name: Option<String>,
    pub interfaces: Vec<String>,
    pub is_interface: bool,
    pub is_abstract: bool,
    pub is_final: bool,
    pub is_synthetic: bool,
    /// The class file's own `ACC_PUBLIC`, which access control reads (JVMS 5.4.4). `modifiers`
    /// can say otherwise for a nested class.
    pub is_public: bool,
    /// What `Class.getModifiers()` reports: a nested class's flags from its own `InnerClasses`
    /// entry, any other class's access flags, both without `ACC_SUPER`.
    pub modifiers: u16,
    /// What `Class.getSimpleName()` and `getCanonicalName()` report.
    pub declared_names: DeclaredNames,
    pub instance_fields: Vec<FieldInfo>,
    pub static_fields: Vec<FieldInfo>,
    /// Every declared method in class file order.
    pub methods: Vec<MethodInfo>,
    pub clinit_symbol: Option<String>,
    pub origin: ClassOrigin,
    /// For an `ACC_ENUM` class extending `java/lang/Enum`, what its pattern switch labels rely
    /// on; `None` for every other class.
    pub enum_info: Option<EnumInfo>,
}

/// What an enum class's pattern switch labels rely on.
#[derive(Debug, Clone, PartialEq)]
pub struct EnumInfo {
    /// The names of its constants: its `ACC_ENUM` static fields of its own type.
    pub constants: Vec<String>,
    /// Whether its `values()` and `<clinit>` have javac's shape (`enum_shape`), with the stores
    /// a label must resolve before it trusts that.
    pub shape: Result<Vec<StoreElsewhere>, EnumLabelDefect>,
}

/// Nullness facts guaranteed by JVM dispatch semantics and built-in runtime contracts.
#[derive(Debug, Clone, Default)]
pub struct NullnessMetadata {
    /// Non-static mangled method symbols whose parameter 0 (`this`) is guaranteed non-null by the JVM.
    pub instance_methods: FxHashSet<String>,
    /// Mangled symbols of native methods, which have no Java body, that return a non-null
    /// reference on every path that returns. The null-check pass trusts these and proves the
    /// fact for every method with a Java body. `NATIVE_NONNULL_RETURNS` lists them. A
    /// binary built with proof checks checks each listed call's result.
    pub native_nonnull_returns: FxHashSet<String>,
}

/// What a class file says about its nest (JVMS §5.4.4).
#[derive(Debug, Clone)]
pub(crate) struct Nest {
    host: Option<String>,
    members: Vec<String>,
}

/// The nests that the class files of `facts` name. A host that the JVM could not load is left
/// with no members, so that each class that names it is its own host (JVMS §5.4.4).
pub(crate) fn nests(facts: &[ClassFacts]) -> FxHashMap<String, Nest> {
    let mut nests: FxHashMap<String, Nest> = facts
        .iter()
        .filter(|class| class.nest_host.is_some() || !class.nest_members.is_empty())
        .map(|class| {
            let nest = Nest {
                host: class.nest_host.clone(),
                members: class.nest_members.clone(),
            };
            (class.info.name.clone(), nest)
        })
        .collect();
    let hosts = |nest: &Nest| !nest.members.is_empty();
    if nests.values().any(hosts) {
        let classes: FxHashMap<&str, &ClassInfo> = facts
            .iter()
            .map(|class| (class.info.name.as_str(), &class.info))
            .collect();
        let mut loads = FxHashMap::default();
        for (name, nest) in &mut nests {
            if hosts(nest) && !is_library_class(name) && !loadable(name, &classes, &mut loads) {
                nest.members.clear();
            }
        }
    }
    nests
}

/// Whether the JVM can load the class `name` of `classes`: every supertype is there, is of the
/// right kind, is not a `final` superclass and is accessible to its subtype (JVMS §5.3.5). The
/// JDK has a supertype under its names, also one that the class library lacks. `loads` keeps
/// the answers.
fn loadable<'a>(
    name: &'a str,
    classes: &FxHashMap<&'a str, &'a ClassInfo>,
    loads: &mut FxHashMap<&'a str, bool>,
) -> bool {
    if let Some(&known) = loads.get(name) {
        return known;
    }
    // A class that is its own supertype does not load.
    loads.insert(name, false);
    let answer = classes.get(name).is_some_and(|info| {
        let superclass = info.super_name.iter().map(|name| (name, false));
        let interfaces = info.interfaces.iter().map(|name| (name, true));
        info.super_name.is_some()
            && superclass.chain(interfaces).all(|(supertype, interface)| {
                if is_library_class(supertype) {
                    return true;
                }
                match classes.get(supertype.as_str()) {
                    None => is_jdk_class(supertype),
                    Some(found) => {
                        found.is_interface == interface
                            && (interface || !found.is_final)
                            && (found.is_public || package_of(supertype) == package_of(name))
                            && loadable(supertype, classes, loads)
                    }
                }
            })
    });
    loads.insert(name, answer);
    answer
}

/// The host of `class`'s nest as a JVM determines it: the class its `NestHost` names when that
/// one can be loaded, is of the same package and lists it, and else `class` itself.
pub(crate) fn nest_host_of<'a>(nests: &'a FxHashMap<String, Nest>, class: &'a str) -> &'a str {
    nests
        .get(class)
        .and_then(|nest| nest.host.as_deref())
        .filter(|host| {
            package_of(host) == package_of(class)
                && nests
                    .get(*host)
                    .is_some_and(|nest| nest.members.iter().any(|member| member == class))
        })
        .unwrap_or(class)
}

impl ProgramMetadata {
    /// The class that `class`'s `NestHost` names.
    pub(crate) fn named_nest_host(&self, class: &str) -> Option<&str> {
        self.nests.get(class)?.host.as_deref()
    }

    /// Whether the two classes are in one nest, so that each may use the other's private members.
    pub(crate) fn nestmates(&self, first: &str, second: &str) -> bool {
        nest_host_of(&self.nests, first) == nest_host_of(&self.nests, second)
    }
}

/// Topologically ordered class and interface hierarchy (superclasses/superinterfaces first).
#[derive(Debug, Clone)]
pub struct ProgramMetadata {
    /// The nest attributes of the classes that have them.
    pub(crate) nests: FxHashMap<String, Nest>,
    pub classes: Vec<ClassInfo>,
    pub class_index: FxHashMap<String, usize>,
    pub interface_ids: FxHashMap<String, u32>,
    pub entry_class: String,
    pub entry_symbol: String,
    pub clinit_symbols: Vec<String>,
    pub nullness: NullnessMetadata,
    /// Each class that the JVM could not load for a supertype, its own or inherited, with the
    /// reason. These include every class that is outside the superclass tree under `Object`, so
    /// no code may test for, allocate or call through one.
    pub unloadable: FxHashMap<String, LoadFailure>,
    /// Each class's generic signature, for the classes that have one.
    pub signatures: FxHashMap<String, String>,
    /// The class each member class is declared in.
    pub declaring_classes: FxHashMap<String, String>,
    /// Where each local and anonymous class is declared.
    pub enclosing_classes: FxHashMap<String, Enclosing>,
    /// The signature of each method that declares type parameters, by class and by name
    /// followed by descriptor.
    pub generic_methods: FxHashMap<(String, MethodName), String>,
    /// The classes whose `<clinit>` only stores a new instance of the class itself, which no code
    /// can observe. The lambda classes that capture nothing are these.
    unobservable_initializers: FxHashSet<String>,
    /// Whether `java.io.File` gives the names it finds in Unicode Normalization Form C on the
    /// system the program is built for. Set it before a body is lifted.
    pub composes_file_names: bool,
    /// Built on the first subtype query, after which no class may be added.
    subtype_index: OnceLock<SubtypeIndex>,
}

/// `System`, whose initializer runs after every other standard library class and before any
/// user class.
const CLS_SYSTEM: &str = "java/lang/System";

/// `Serializable`, whose interface id is [`SERIALIZABLE_INTERFACE_ID`] in every program, because
/// the runtime's static metadata for `Class` names it.
pub const SERIALIZABLE: &str = "java/io/Serializable";
pub const SERIALIZABLE_INTERFACE_ID: u32 = 0;

/// The interfaces `Class` implements beside `Serializable`. The runtime's `Class` record does
/// not list them; a program that needs one installs a table.
pub const CLASS_REFLECT_INTERFACES: &[&str] = &[
    "java/lang/reflect/GenericDeclaration",
    "java/lang/reflect/Type",
    "java/lang/reflect/AnnotatedElement",
    "java/lang/invoke/TypeDescriptor",
    "java/lang/invoke/TypeDescriptor$OfField",
    "java/lang/constant/Constable",
];

/// The interfaces that take their ids after every other interface, so that a program that names
/// none of them numbers its interfaces as if the library lacked them.
const LATE_INTERFACES: &[&str] = &[
    "java/lang/annotation/Annotation",
    "java/lang/constant/Constable",
    "java/lang/constant/ConstantDesc",
    "java/lang/invoke/TypeDescriptor",
    "java/lang/invoke/TypeDescriptor$OfField",
    "java/lang/invoke/TypeDescriptor$OfMethod",
    "java/nio/file/Watchable",
    "java/lang/reflect/AnnotatedElement",
    "java/lang/reflect/GenericArrayType",
    "java/lang/reflect/GenericDeclaration",
    "java/lang/reflect/ParameterizedType",
    "java/lang/reflect/Type",
    "java/lang/reflect/TypeVariable",
    "java/lang/reflect/WildcardType",
];

/// The interfaces every array type implements (JLS 10.8).
pub const ARRAY_INTERFACES: &[&str] = &["java/lang/Cloneable", "java/io/Serializable"];

const ACC_PUBLIC: u16 = ClassAccessFlags::PUBLIC.bits();
const ACC_FINAL: u16 = ClassAccessFlags::FINAL.bits();
const ACC_ABSTRACT: u16 = ClassAccessFlags::ABSTRACT.bits();
const ACC_SYNTHETIC: u16 = ClassAccessFlags::SYNTHETIC.bits();

/// The built-in exceptions the JDK declares `final`.
const FINAL_BUILTIN_EXCEPTIONS: &[&str] = &["java/lang/MatchException"];

/// Built-in runtime exception hierarchy rooted at `java/lang/Throwable`.
pub const BUILTIN_EXCEPTIONS: &[(&str, &str)] = &[
    ("java/lang/Throwable", "java/lang/Object"),
    ("java/lang/Exception", "java/lang/Throwable"),
    ("java/lang/RuntimeException", "java/lang/Exception"),
    (
        "java/lang/NullPointerException",
        "java/lang/RuntimeException",
    ),
    (
        "java/lang/IndexOutOfBoundsException",
        "java/lang/RuntimeException",
    ),
    (
        "java/lang/ArrayIndexOutOfBoundsException",
        "java/lang/IndexOutOfBoundsException",
    ),
    ("java/lang/ClassCastException", "java/lang/RuntimeException"),
    (
        "java/lang/ArithmeticException",
        "java/lang/RuntimeException",
    ),
    (
        "java/lang/IllegalArgumentException",
        "java/lang/RuntimeException",
    ),
    (
        "java/lang/IllegalStateException",
        "java/lang/RuntimeException",
    ),
    (
        "java/lang/NegativeArraySizeException",
        "java/lang/RuntimeException",
    ),
    (
        "java/lang/UnsupportedOperationException",
        "java/lang/RuntimeException",
    ),
    ("java/lang/MatchException", "java/lang/RuntimeException"),
    (
        "java/util/NoSuchElementException",
        "java/lang/RuntimeException",
    ),
];

impl ProgramMetadata {
    /// Why the JVM could not load the class that `name` names, a class's internal name or an
    /// array descriptor.
    pub fn load_failure_of(&self, name: &str) -> Option<&LoadFailure> {
        self.unloadable.get(element_class(name)?)
    }

    /// The class that `name` names, if the program does not contain it. `name` is a class's
    /// internal name or an array descriptor.
    pub fn absent_class<'a>(&self, name: &'a str) -> Option<&'a str> {
        element_class(name).filter(|class| self.get(class).is_none())
    }

    pub fn get(&self, class_name: &str) -> Option<&ClassInfo> {
        self.class_index.get(class_name).map(|&i| &self.classes[i])
    }

    pub fn is_interface(&self, name: &str) -> bool {
        self.get(name).is_some_and(|c| c.is_interface)
    }

    /// Returns true if `class_name` is a built-in exception class (or `java/lang/Throwable`).
    pub fn is_builtin_exception(&self, class_name: &str) -> bool {
        BUILTIN_EXCEPTIONS
            .iter()
            .any(|&(name, _)| name == class_name)
    }

    fn subtypes(&self) -> &SubtypeIndex {
        let index = self.subtype_index.get_or_init(|| SubtypeIndex::build(self));
        assert_eq!(
            index.class_count,
            self.classes.len(),
            "a class was added after the subtype index was built"
        );
        index
    }

    /// Collects all interfaces transitively implemented by `class_name` (including via
    /// superclasses and super-interfaces) in deterministic sorted order.
    pub fn transitive_interfaces(&self, class_name: &str) -> Vec<String> {
        self.class_index
            .get(class_name)
            .map_or_else(Vec::new, |&idx| self.subtypes().interface_names(idx))
    }

    /// [`Self::transitive_interfaces`] by walking the hierarchy, which the subtype index is
    /// checked against.
    pub fn transitive_interfaces_by_walk(&self, class_name: &str) -> Vec<String> {
        let mut result = BTreeSet::new();
        let mut stack = vec![class_name.to_owned()];
        let mut visited_classes = FxHashSet::default();

        while let Some(name) = stack.pop() {
            if !visited_classes.insert(name.clone()) {
                continue;
            }
            let Some(info) = self.get(&name) else {
                continue;
            };
            if info.is_interface {
                result.insert(info.name.clone());
            }
            for iface in &info.interfaces {
                result.insert(iface.clone());
                stack.push(iface.clone());
            }
            if let Some(sup) = &info.super_name {
                stack.push(sup.clone());
            }
        }

        result.into_iter().collect()
    }

    /// The classes that initializing `class` initializes first, in order (JLS 12.4.2 step 7,
    /// JVMS §5.5). For a class: its superclass, then every superinterface, direct or indirect,
    /// that declares a non-abstract, non-static method, each after its own superinterfaces and
    /// in `interfaces` order. Initializing an interface initializes nothing first.
    pub fn init_predecessors(&self, class: &str) -> Vec<&str> {
        let Some(info) = self.get(class) else {
            return Vec::new();
        };
        if info.is_interface {
            return Vec::new();
        }
        let mut out: Vec<&str> = info.super_name.as_deref().into_iter().collect();
        let mut seen = FxHashSet::default();
        for iface in &info.interfaces {
            self.push_default_interfaces(iface, &mut seen, &mut out);
        }
        out
    }

    fn push_default_interfaces<'a>(
        &'a self,
        iface: &'a str,
        seen: &mut FxHashSet<&'a str>,
        out: &mut Vec<&'a str>,
    ) {
        if !seen.insert(iface) {
            return;
        }
        let Some(info) = self.get(iface) else {
            return;
        };
        for sup in &info.interfaces {
            self.push_default_interfaces(sup, seen, out);
        }
        if info.methods.iter().any(|m| !m.is_abstract && !m.is_static) {
            out.push(&info.name);
        }
    }

    /// Whether `class`'s `<clinit>` runs no code a program can observe, so the class may be
    /// initialized before the classes that initializing it initializes first.
    pub fn initializer_is_unobservable(&self, class: &str) -> bool {
        self.unobservable_initializers.contains(class)
    }

    /// `class` and every class its initialization initializes, transitively.
    pub fn init_closure<'a>(&'a self, class: &'a str) -> FxHashSet<&'a str> {
        let mut closure = FxHashSet::default();
        let mut stack = vec![class];
        while let Some(current) = stack.pop() {
            if closure.insert(current) {
                stack.extend(self.init_predecessors(current));
            }
        }
        closure
    }

    /// Whether initializing `class` runs code: it, or a class its initialization initializes,
    /// has a `<clinit>`.
    pub fn needs_init(&self, class: &str) -> bool {
        self.init_closure(class)
            .into_iter()
            .any(|c| self.get(c).is_some_and(|info| info.clinit_symbol.is_some()))
    }

    /// Whether `sub` is assignable to `sup` (JVMS 4.10.1.2). Array types are written as
    /// descriptors, and are covariant in their reference components.
    pub fn is_subtype(&self, sub: &str, sup: &str) -> bool {
        if sub == sup || sup == "java/lang/Object" {
            return true;
        }
        if let Some(sub_component) = array_component(sub) {
            return match (sub_component, array_component(sup)) {
                (ArrayComponent::Ref(s), Some(ArrayComponent::Ref(t))) => self.is_subtype(s, t),
                (_, Some(_)) => false,
                (_, None) => ARRAY_INTERFACES.contains(&sup),
            };
        }
        if sup.starts_with('[') {
            return false;
        }
        let Some(&idx) = self.class_index.get(sub) else {
            return false;
        };
        if self.is_interface(sup) {
            self.subtypes().implements(idx, sup)
        } else {
            self.subtypes().chain_contains(idx, sup)
        }
    }

    /// [`Self::is_subtype`] by walking the hierarchy, which the subtype index is checked
    /// against.
    pub fn is_subtype_by_walk(&self, sub: &str, sup: &str) -> bool {
        if sub == sup || sup == "java/lang/Object" {
            return true;
        }
        if let Some(sub_component) = array_component(sub) {
            return match (sub_component, array_component(sup)) {
                (ArrayComponent::Ref(s), Some(ArrayComponent::Ref(t))) => {
                    self.is_subtype_by_walk(s, t)
                }
                (_, Some(_)) => false,
                (_, None) => ARRAY_INTERFACES.contains(&sup),
            };
        }
        if sup.starts_with('[') {
            return false;
        }
        if self.is_interface(sup) {
            return self
                .transitive_interfaces_by_walk(sub)
                .iter()
                .any(|i| i == sup);
        }
        let mut cur = Some(sub);
        while let Some(name) = cur {
            if name == sup {
                return true;
            }
            cur = self.get(name).and_then(|c| c.super_name.as_deref());
        }
        false
    }

    /// Whether `ty` has no proper subtype that can be the class of an object or the component
    /// of an array: a class nothing extends, a primitive array, or an array of such a type.
    /// An array of type `T[]` then always has exactly that type.
    pub fn is_leaf_type(&self, ty: &str) -> bool {
        match array_component(ty) {
            Some(ArrayComponent::Primitive(_)) => true,
            Some(ArrayComponent::Ref(component)) => self.is_leaf_type(component),
            None => {
                self.get(ty).is_some_and(|c| !c.is_interface)
                    && ty != "java/lang/Object"
                    && !self
                        .classes
                        .iter()
                        .any(|c| c.super_name.as_deref() == Some(ty))
            }
        }
    }

    /// Whether arrays are instances of `ty`: `Object`, `Cloneable` and `Serializable`.
    /// `concrete_subtypes` lists classes only, so a caller reasoning about every instance of
    /// such a type must account for arrays too.
    pub fn arrays_are_subtypes_of(ty: &str) -> bool {
        ty == "java/lang/Object" || ARRAY_INTERFACES.contains(&ty)
    }

    /// Whether a proper subtype of `owner` declares a concrete instance method `name descriptor`,
    /// so a virtual or interface call whose static owner is `owner` may run another method body.
    pub fn is_overridden_below(&self, owner: &str, name: &str, descriptor: &str) -> bool {
        self.classes.iter().any(|c| {
            c.name != owner
                && c.methods.iter().any(|m| {
                    m.is_virtual() && !m.is_abstract && m.name == name && m.descriptor == descriptor
                })
                && self.is_subtype(&c.name, owner)
        })
    }

    /// Returns all concrete (instantiable) classes in the program that are subtypes of `target`.
    pub fn concrete_subtypes(&self, target: &str) -> Vec<&ClassInfo> {
        self.subtypes()
            .concrete_subtypes(target)
            .iter()
            .map(|&idx| &self.classes[idx])
            .collect()
    }

    /// [`Self::concrete_subtypes`] by testing every class, which the subtype index is checked
    /// against.
    pub fn concrete_subtypes_by_walk(&self, target: &str) -> Vec<&ClassInfo> {
        self.classes
            .iter()
            .filter(|c| {
                !c.is_interface && !c.is_abstract && self.is_subtype_by_walk(&c.name, target)
            })
            .collect()
    }
}

/// The metadata of the classes no class file declares: `Object`, `Class`, `Record` and the core
/// exceptions.
pub(crate) fn builtin_classes() -> FxHashMap<String, ClassInfo> {
    let mut raw_classes: FxHashMap<String, ClassInfo> = FxHashMap::default();

    raw_classes.insert(
        "java/lang/Object".to_owned(),
        ClassInfo {
            name: "java/lang/Object".to_owned(),
            super_name: None,
            interfaces: vec![],
            is_interface: false,
            is_abstract: false,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("java/lang/Object"),
            modifiers: ACC_PUBLIC,
            instance_fields: vec![],
            static_fields: vec![],
            methods: vec![
                MethodInfo::runtime("equals", "(Ljava/lang/Object;)Z", "jrt_object_equals"),
                MethodInfo::runtime("hashCode", "()I", "jrt_object_hash_code"),
                MethodInfo::runtime("toString", "()Ljava/lang/String;", "jrt_object_to_string"),
                MethodInfo::monitor_helper("wait", "()V", "(Ljava/lang/Object;)V", true),
                MethodInfo::monitor_helper("wait", "(J)V", "(Ljava/lang/Object;J)V", true),
                MethodInfo::monitor_helper("wait", "(JI)V", "(Ljava/lang/Object;JI)V", true),
                MethodInfo::monitor_helper("notify", "()V", "(Ljava/lang/Object;)V", false),
                MethodInfo::monitor_helper("notifyAll", "()V", "(Ljava/lang/Object;)V", false),
            ],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::BuiltinCore,
        },
    );

    // Built-in `java/lang/Class` metadata for `ldc <Class>`, `Object.getClass()`, and `EnumSet`.
    raw_classes.insert(
        "java/lang/Class".to_owned(),
        ClassInfo {
            name: "java/lang/Class".to_owned(),
            super_name: Some("java/lang/Object".to_owned()),
            interfaces: std::iter::once(SERIALIZABLE)
                .chain(CLASS_REFLECT_INTERFACES.iter().copied())
                .map(str::to_owned)
                .collect(),
            is_interface: false,
            is_abstract: false,
            is_final: true,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("java/lang/Class"),
            modifiers: ACC_PUBLIC | ACC_FINAL,
            instance_fields: vec![],
            static_fields: vec![],
            methods: vec![
                MethodInfo::runtime(
                    "isInstance",
                    "(Ljava/lang/Object;)Z",
                    "jrt_class_is_instance",
                ),
                MethodInfo::java_helper(
                    "getSimpleName",
                    "()Ljava/lang/String;",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Ljava/lang/String;",
                ),
                MethodInfo::java_helper(
                    "getTypeName",
                    "()Ljava/lang/String;",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Ljava/lang/String;",
                ),
                MethodInfo::java_helper(
                    "getGenericSuperclass",
                    "()Ljava/lang/reflect/Type;",
                    SIGNATURES_HELPER,
                    "(Ljava/lang/Class;)Ljava/lang/reflect/Type;",
                ),
                MethodInfo::java_helper(
                    "getGenericInterfaces",
                    "()[Ljava/lang/reflect/Type;",
                    SIGNATURES_HELPER,
                    "(Ljava/lang/Class;)[Ljava/lang/reflect/Type;",
                ),
                MethodInfo::java_helper(
                    "getTypeParameters",
                    "()[Ljava/lang/reflect/TypeVariable;",
                    SIGNATURES_HELPER,
                    "(Ljava/lang/Class;)[Ljava/lang/reflect/TypeVariable;",
                ),
                MethodInfo::runtime("toString", "()Ljava/lang/String;", "jrt_class_to_string"),
                MethodInfo::runtime("getName", "()Ljava/lang/String;", "jrt_class_get_name"),
                MethodInfo::runtime(
                    "getEnumConstants",
                    "()[Ljava/lang/Object;",
                    "jrt_class_get_enum_constants",
                ),
                MethodInfo::runtime(
                    "getSuperclass",
                    "()Ljava/lang/Class;",
                    "jrt_class_get_superclass",
                ),
                MethodInfo::runtime(
                    "cast",
                    "(Ljava/lang/Object;)Ljava/lang/Object;",
                    "jrt_class_cast",
                ),
                MethodInfo::runtime("isPrimitive", "()Z", "jrt_class_is_primitive"),
                MethodInfo::runtime(
                    "getComponentType",
                    "()Ljava/lang/Class;",
                    "jrt_class_get_component_type",
                ),
                MethodInfo::java_helper(
                    "getCanonicalName",
                    "()Ljava/lang/String;",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Ljava/lang/String;",
                ),
                MethodInfo::runtime(
                    "desiredAssertionStatus",
                    "()Z",
                    "jrt_class_desired_assertion_status",
                ),
                MethodInfo::runtime("isArray", "()Z", "jrt_class_is_array"),
                MethodInfo::java_helper(
                    "isEnum",
                    "()Z",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Z",
                ),
                MethodInfo::java_helper(
                    "isRecord",
                    "()Z",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Z",
                ),
                MethodInfo::java_helper(
                    "isAnnotation",
                    "()Z",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Z",
                ),
                MethodInfo::java_helper(
                    "isSynthetic",
                    "()Z",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Z",
                ),
                MethodInfo::java_helper(
                    "getInterfaces",
                    "()[Ljava/lang/Class;",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)[Ljava/lang/Class;",
                ),
                MethodInfo::java_helper(
                    "getPackageName",
                    "()Ljava/lang/String;",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Ljava/lang/String;",
                ),
                MethodInfo::java_helper(
                    "asSubclass",
                    "(Ljava/lang/Class;)Ljava/lang/Class;",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;Ljava/lang/Class;)Ljava/lang/Class;",
                ),
                MethodInfo::java_helper(
                    "getEnclosingClass",
                    "()Ljava/lang/Class;",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Ljava/lang/Class;",
                ),
                MethodInfo::java_helper(
                    "getDeclaringClass",
                    "()Ljava/lang/Class;",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Ljava/lang/Class;",
                ),
                MethodInfo::java_helper(
                    "isMemberClass",
                    "()Z",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Z",
                ),
                MethodInfo::java_helper(
                    "isLocalClass",
                    "()Z",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Z",
                ),
                MethodInfo::java_helper(
                    "isAnonymousClass",
                    "()Z",
                    CLASS_NAMES_HELPER,
                    "(Ljava/lang/Class;)Z",
                ),
                MethodInfo::java_helper(
                    "getResourceAsStream",
                    "(Ljava/lang/String;)Ljava/io/InputStream;",
                    RESOURCES_HELPER,
                    "(Ljava/lang/Class;Ljava/lang/String;)Ljava/io/InputStream;",
                ),
                MethodInfo::java_helper(
                    "getClassLoader",
                    "()Ljava/lang/ClassLoader;",
                    RESOURCES_HELPER,
                    "(Ljava/lang/Class;)Ljava/lang/ClassLoader;",
                ),
            ],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::BuiltinCore,
        },
    );

    // Built-in `java/lang/Record` base class for Java records.
    raw_classes.insert(
        "java/lang/Record".to_owned(),
        ClassInfo {
            name: "java/lang/Record".to_owned(),
            super_name: Some("java/lang/Object".to_owned()),
            interfaces: vec![],
            is_interface: false,
            is_abstract: true,
            is_final: false,
            is_synthetic: false,
            is_public: true,
            declared_names: DeclaredNames::top_level("java/lang/Record"),
            modifiers: ACC_PUBLIC | ACC_ABSTRACT,
            instance_fields: vec![],
            static_fields: vec![],
            methods: vec![],
            clinit_symbol: None,
            enum_info: None,
            origin: ClassOrigin::BuiltinEmitted,
        },
    );

    // Built-in exception classes. The fields and the vtable order of `Throwable`'s methods
    // match `brolga-rt`'s `THROWABLE_*_OFFSET` and `THROWABLE_*_SLOT` constants.
    for &(exc_name, super_name) in BUILTIN_EXCEPTIONS {
        let is_throwable = exc_name == "java/lang/Throwable";
        let instance_fields = if is_throwable {
            vec![
                FieldInfo {
                    name: "detailMessage".to_owned(),
                    descriptor: "Ljava/lang/String;".to_owned(),
                    jvm_type: JvmType::Reference("java/lang/String".to_owned()),
                    visibility: Visibility::Private,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
                FieldInfo {
                    name: "cause".to_owned(),
                    descriptor: "Ljava/lang/Throwable;".to_owned(),
                    jvm_type: JvmType::Reference("java/lang/Throwable".to_owned()),
                    visibility: Visibility::Private,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
                FieldInfo {
                    name: "suppressedExceptions".to_owned(),
                    descriptor: "[Ljava/lang/Throwable;".to_owned(),
                    jvm_type: JvmType::Reference("[Ljava/lang/Throwable;".to_owned()),
                    visibility: Visibility::Private,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
                FieldInfo {
                    name: "suppressionDisabled".to_owned(),
                    descriptor: "I".to_owned(),
                    jvm_type: JvmType::Int,
                    visibility: Visibility::Private,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
                FieldInfo {
                    name: "backtrace".to_owned(),
                    descriptor: "[J".to_owned(),
                    jvm_type: JvmType::Reference("[J".to_owned()),
                    visibility: Visibility::Private,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
                FieldInfo {
                    name: "stackTrace".to_owned(),
                    descriptor: "[Ljava/lang/StackTraceElement;".to_owned(),
                    jvm_type: JvmType::Reference("[Ljava/lang/StackTraceElement;".to_owned()),
                    visibility: Visibility::Private,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
                FieldInfo {
                    name: "stackTraceDisabled".to_owned(),
                    descriptor: "I".to_owned(),
                    jvm_type: JvmType::Int,
                    visibility: Visibility::Private,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
                FieldInfo {
                    name: "causeSet".to_owned(),
                    descriptor: "I".to_owned(),
                    jvm_type: JvmType::Int,
                    visibility: Visibility::Private,
                    is_final: false,
                    is_volatile: false,
                    is_transient: false,
                },
            ]
        } else {
            vec![]
        };
        let methods = if is_throwable {
            vec![
                MethodInfo::runtime(
                    "getMessage",
                    "()Ljava/lang/String;",
                    "jrt_throwable_get_message",
                ),
                MethodInfo::runtime(
                    "getCause",
                    "()Ljava/lang/Throwable;",
                    "jrt_throwable_get_cause",
                ),
                MethodInfo::runtime(
                    "initCause",
                    "(Ljava/lang/Throwable;)Ljava/lang/Throwable;",
                    "jrt_throwable_init_cause_method",
                ),
                MethodInfo::runtime(
                    "toString",
                    "()Ljava/lang/String;",
                    "jrt_throwable_to_string",
                ),
                MethodInfo::runtime(
                    "getLocalizedMessage",
                    "()Ljava/lang/String;",
                    "jrt_throwable_get_localized_message",
                ),
                MethodInfo::runtime(
                    "addSuppressed",
                    "(Ljava/lang/Throwable;)V",
                    "jrt_throwable_add_suppressed",
                ),
                MethodInfo::runtime(
                    "getSuppressed",
                    "()[Ljava/lang/Throwable;",
                    "jrt_throwable_get_suppressed",
                ),
                MethodInfo::runtime(
                    "fillInStackTrace",
                    "()Ljava/lang/Throwable;",
                    "jrt_throwable_fill_in_stack_trace",
                ),
                MethodInfo::virtual_java_helper(
                    "getStackTrace",
                    "()[Ljava/lang/StackTraceElement;",
                    THROWABLE_HELPER,
                    "(Ljava/lang/Throwable;)[Ljava/lang/StackTraceElement;",
                ),
                MethodInfo::virtual_java_helper(
                    "setStackTrace",
                    "([Ljava/lang/StackTraceElement;)V",
                    THROWABLE_HELPER,
                    "(Ljava/lang/Throwable;[Ljava/lang/StackTraceElement;)V",
                ),
                MethodInfo::virtual_java_helper(
                    "printStackTrace",
                    "()V",
                    THROWABLE_HELPER,
                    "(Ljava/lang/Throwable;)V",
                ),
                MethodInfo::virtual_java_helper(
                    "printStackTrace",
                    "(Ljava/io/PrintStream;)V",
                    THROWABLE_HELPER,
                    "(Ljava/lang/Throwable;Ljava/io/PrintStream;)V",
                ),
                MethodInfo::virtual_java_helper(
                    "printStackTrace",
                    "(Ljava/io/PrintWriter;)V",
                    THROWABLE_HELPER,
                    "(Ljava/lang/Throwable;Ljava/io/PrintWriter;)V",
                ),
            ]
        } else {
            vec![]
        };
        let interfaces = if is_throwable {
            vec![SERIALIZABLE.to_owned()]
        } else {
            vec![]
        };
        let is_final = FINAL_BUILTIN_EXCEPTIONS.contains(&exc_name);
        raw_classes.insert(
            exc_name.to_owned(),
            ClassInfo {
                name: exc_name.to_owned(),
                super_name: Some(super_name.to_owned()),
                interfaces,
                is_interface: false,
                is_abstract: false,
                is_final,
                is_synthetic: false,
                is_public: true,
                declared_names: DeclaredNames::top_level(exc_name),
                modifiers: if is_final {
                    ACC_PUBLIC | ACC_FINAL
                } else {
                    ACC_PUBLIC
                },
                instance_fields,
                static_fields: vec![],
                methods,
                clinit_symbol: None,
                enum_info: None,
                origin: ClassOrigin::BuiltinEmitted,
            },
        );
    }

    raw_classes
}

/// Builds a topologically sorted `ProgramMetadata` from the facts of each class file and the
/// synthesized lambda classes, adding built-in metadata for `Object`, `String`, `Record`,
/// `Class`, and core exceptions.
pub fn build_program_metadata(
    classes: Vec<ClassFacts>,
    lambdas: &[SynthesizedLambda],
    entry_class: Option<&str>,
) -> Result<ProgramMetadata, FrontendError> {
    build_metadata_without(classes, lambdas, entry_class, &FxHashSet::default())
}

/// [`build_program_metadata`] for a program that left out the files of the classes in
/// `set_aside`, which are therefore no gap of the library.
pub(crate) fn build_metadata_without(
    classes: Vec<ClassFacts>,
    lambdas: &[SynthesizedLambda],
    entry_class: Option<&str>,
    set_aside: &FxHashSet<String>,
) -> Result<ProgramMetadata, FrontendError> {
    let class_nests = nests(&classes);
    let mut raw_classes = builtin_classes();

    let mut nullness = NullnessMetadata::default();
    seed_native_nonnull_returns(&mut nullness);

    let mut clinit_refs: FxHashMap<String, Vec<String>> = FxHashMap::default();
    for class in classes {
        let info = class.info;
        if is_package_info(&info.name) {
            continue;
        }
        for method in info.methods.iter().filter(|m| !m.is_static) {
            nullness.instance_methods.insert(method.symbol.clone());
        }
        let name = info.name.clone();
        if let Some(existing) = raw_classes.get(&name) {
            let class = name.clone();
            let kind = if existing.origin == ClassOrigin::User {
                FindingKind::DuplicateClass { class }
            } else {
                FindingKind::RedefinesBuiltinClass { class }
            };
            return Err(FrontendError::Unsupported(Box::new(Finding::unsupported(
                kind,
                FindingLocation {
                    class: name,
                    method_name: String::new(),
                    method_descriptor: String::new(),
                    bytecode_offset: None,
                    line: None,
                },
            ))));
        }
        clinit_refs.insert(name.clone(), class.clinit_refs);
        raw_classes.insert(name, info);
    }

    for lambda in lambdas {
        let instance_fields = lambda
            .captured_types
            .iter()
            .enumerate()
            .map(|(i, (desc, jvm_type))| FieldInfo {
                name: format!("cap${i}"),
                descriptor: desc.clone(),
                jvm_type: jvm_type.clone(),
                visibility: Visibility::Private,
                is_final: false,
                is_volatile: false,
                is_transient: false,
            })
            .collect();
        let init_sym = mangle_method_symbol(&lambda.class_name, "<init>", &lambda.init_descriptor);
        nullness.instance_methods.insert(init_sym.clone());
        let mut methods = vec![MethodInfo {
            name: "<init>".to_owned(),
            descriptor: lambda.init_descriptor.clone(),
            symbol: init_sym,
            visibility: Visibility::Private,
            is_static: false,
            is_abstract: false,
            is_final: false,
            is_native: false,
            is_synthetic: true,
            is_bridge: false,
            is_synchronized: false,
            is_runtime: false,
            declared_exceptions: Vec::new(),
        }];
        let descriptors = std::iter::once((&lambda.sam_descriptor, false)).chain(
            lambda
                .bridges
                .iter()
                .map(|(descriptor, _)| (descriptor, true)),
        );
        for (descriptor, is_bridge) in descriptors {
            let symbol = mangle_method_symbol(&lambda.class_name, &lambda.sam_name, descriptor);
            nullness.instance_methods.insert(symbol.clone());
            methods.push(MethodInfo {
                name: lambda.sam_name.clone(),
                descriptor: descriptor.clone(),
                symbol,
                visibility: Visibility::Public,
                is_static: false,
                is_abstract: false,
                is_final: false,
                is_native: false,
                is_synthetic: true,
                is_bridge,
                is_synchronized: false,
                is_runtime: false,
                declared_exceptions: Vec::new(),
            });
        }
        let interfaces = std::iter::once(&lambda.functional_interface)
            .chain(&lambda.marker_interfaces)
            // The site check reports a class here. Layout takes interfaces only.
            .filter(|name| raw_classes.get(*name).is_none_or(|c| c.is_interface))
            .cloned()
            .collect();
        let (static_fields, clinit_symbol) = if lambda.is_singleton() {
            let clinit = lambda.clinit_symbol();
            methods.push(MethodInfo {
                name: "<clinit>".to_owned(),
                descriptor: "()V".to_owned(),
                symbol: clinit.clone(),
                visibility: Visibility::Package,
                is_static: true,
                is_abstract: false,
                is_final: false,
                is_native: false,
                is_synthetic: true,
                is_bridge: false,
                is_synchronized: false,
                is_runtime: false,
                declared_exceptions: Vec::new(),
            });
            let field = FieldInfo {
                name: LAMBDA_INSTANCE_FIELD.to_owned(),
                descriptor: lambda.instance_descriptor(),
                jvm_type: JvmType::Reference(lambda.class_name.clone()),
                visibility: Visibility::Private,
                is_final: false,
                is_volatile: false,
                is_transient: false,
            };
            (vec![field], Some(clinit))
        } else {
            (vec![], None)
        };
        let replaced = raw_classes.insert(
            lambda.class_name.clone(),
            ClassInfo {
                name: lambda.class_name.clone(),
                super_name: Some("java/lang/Object".to_owned()),
                interfaces,
                is_interface: false,
                is_abstract: false,
                is_final: true,
                is_synthetic: true,
                is_public: false,
                declared_names: DeclaredNames::top_level(&lambda.class_name),
                modifiers: ACC_FINAL | ACC_SYNTHETIC,
                instance_fields,
                static_fields,
                methods,
                clinit_symbol,
                enum_info: None,
                origin: ClassOrigin::User,
            },
        );
        // The namer skips every name a class file has, and built-in classes have no `$$Lambda$`
        // names.
        assert!(
            replaced.is_none(),
            "synthesized class {} replaced a class",
            lambda.class_name
        );
    }

    // Topological sort: superclasses and superinterfaces always precede subclasses/subinterfaces.
    let mut names: Vec<String> = raw_classes.keys().cloned().collect();
    names.sort();
    let mut on_path = FxHashSet::default();
    let mut sorted = Vec::with_capacity(names.len());

    /// Moves `name` and its supertypes from `raw` to `sorted`, supertypes first. A class met
    /// again while its own supertypes are being visited is on a cycle, and is returned.
    fn visit(
        name: &str,
        raw: &mut FxHashMap<String, ClassInfo>,
        on_path: &mut FxHashSet<String>,
        sorted: &mut Vec<ClassInfo>,
    ) -> Result<(), String> {
        // A class not in `raw` is sorted already, outside the program, or on the current path.
        let Some(info) = raw.remove(name) else {
            return match on_path.contains(name) {
                true => Err(name.to_owned()),
                false => Ok(()),
            };
        };
        on_path.insert(name.to_owned());
        if let Some(super_name) = &info.super_name {
            visit(super_name, raw, on_path, sorted)?;
        }
        for iface in &info.interfaces {
            visit(iface, raw, on_path, sorted)?;
        }
        on_path.remove(name);
        sorted.push(info);
        Ok(())
    }

    let builtin_roots = ["java/lang/Object", "java/lang/Record", "java/lang/Class"]
        .into_iter()
        .chain(BUILTIN_EXCEPTIONS.iter().map(|&(exc_name, _)| exc_name));
    for name in builtin_roots.chain(names.iter().map(String::as_str)) {
        visit(name, &mut raw_classes, &mut on_path, &mut sorted).map_err(|class| {
            FrontendError::Unsupported(Box::new(Finding::unsupported(
                FindingKind::CircularHierarchy {
                    class: class.clone(),
                },
                FindingLocation {
                    class,
                    method_name: String::new(),
                    method_descriptor: String::new(),
                    bytecode_offset: None,
                    line: None,
                },
            )))
        })?;
    }

    let mut class_index = FxHashMap::default();
    let mut interface_ids = FxHashMap::default();
    let mut next_iface_id = SERIALIZABLE_INTERFACE_ID + 1;

    let mut unloadable = FxHashMap::default();
    // A lambda's class is made by its site, which is where its interfaces are checked.
    let closures: FxHashSet<&str> = lambdas.iter().map(|l| l.class_name.as_str()).collect();
    for (idx, info) in sorted.iter().enumerate() {
        let checks_access = !is_library_class(&info.name) && !closures.contains(info.name.as_str());
        let failure =
            load_failure(info, &sorted, &class_index, &unloadable, set_aside).or_else(|| {
                checks_access
                    .then(|| inaccessible_supertype(info, &sorted, &class_index))
                    .flatten()
            });
        if let Some(failure) = failure {
            unloadable.insert(info.name.clone(), failure);
        }
        class_index.insert(info.name.clone(), idx);
        if info.name == SERIALIZABLE {
            interface_ids.insert(info.name.clone(), SERIALIZABLE_INTERFACE_ID);
        } else if info.is_interface && !LATE_INTERFACES.contains(&info.name.as_str()) {
            interface_ids.insert(info.name.clone(), next_iface_id);
            next_iface_id += 1;
        }
    }

    for &name in LATE_INTERFACES {
        if class_index
            .get(name)
            .is_some_and(|&i| sorted[i].is_interface)
        {
            interface_ids.insert(name.to_owned(), next_iface_id);
            next_iface_id += 1;
        }
    }

    let clinit_symbols = compute_clinit_order(&clinit_refs, lambdas, &sorted);

    let entry_class = entry_class.unwrap_or("");
    let entry_symbol = if entry_class.is_empty() {
        String::new()
    } else {
        mangle_method_symbol(entry_class, "main", "([Ljava/lang/String;)V")
    };

    Ok(ProgramMetadata {
        nests: class_nests,
        signatures: FxHashMap::default(),
        declaring_classes: FxHashMap::default(),
        enclosing_classes: FxHashMap::default(),
        generic_methods: FxHashMap::default(),
        classes: sorted,
        class_index,
        interface_ids,
        entry_class: entry_class.to_owned(),
        entry_symbol,
        clinit_symbols,
        nullness,
        unloadable,
        unobservable_initializers: lambdas
            .iter()
            .filter(|l| l.is_singleton())
            .map(|l| l.class_name.clone())
            .collect(),
        composes_file_names: true,
        subtype_index: OnceLock::new(),
    })
}

/// Why the JVM could not load `info`, for a supertype it declares or inherits. `class_index` and
/// `unloadable` hold every supertype of `info` that is in the program.
///
/// A missing interface of the JDK is a gap in the class library, and the class is laid out
/// correctly without it, unless the program has a file of that name in `set_aside`.
fn load_failure(
    info: &ClassInfo,
    classes: &[ClassInfo],
    class_index: &FxHashMap<String, usize>,
    unloadable: &FxHashMap<String, LoadFailure>,
    set_aside: &FxHashSet<String>,
) -> Option<LoadFailure> {
    let forbidden = match &info.super_name {
        None => info.name != "java/lang/Object",
        Some(name) => name == "java/lang/Class",
    };
    if forbidden {
        return Some(LoadFailure::UnloadableSuperclass(UnloadableSuperclass {
            class: info.name.clone(),
            superclass: info.super_name.clone(),
        }));
    }
    let superclass = info
        .super_name
        .iter()
        .map(|name| (name, SupertypeEdge::Superclass));
    let interfaces = info
        .interfaces
        .iter()
        .map(|name| (name, SupertypeEdge::Superinterface));
    superclass.chain(interfaces).find_map(|(name, edge)| {
        let Some(&idx) = class_index.get(name) else {
            // A name the class path holds a file for, which cannot be loaded, is no library gap.
            let tolerated = edge == SupertypeEdge::Superinterface
                && is_jdk_class(name)
                && !set_aside.contains(name);
            return (!tolerated).then(|| {
                LoadFailure::MissingSupertype(MissingSupertype {
                    class: info.name.clone(),
                    supertype: name.clone(),
                    edge,
                })
            });
        };
        if classes[idx].is_interface == (edge == SupertypeEdge::Superclass) {
            return Some(LoadFailure::WrongSupertype(WrongSupertype {
                class: info.name.clone(),
                supertype: name.clone(),
                edge,
            }));
        }
        unloadable.get(name).cloned()
    })
}

/// The first supertype of `info` that it may not access, which stops the JVM from loading it
/// (JVMS 5.3.5).
fn inaccessible_supertype(
    info: &ClassInfo,
    classes: &[ClassInfo],
    class_index: &FxHashMap<String, usize>,
) -> Option<LoadFailure> {
    info.super_name
        .iter()
        .chain(&info.interfaces)
        .filter(|name| !is_library_class(name))
        .filter_map(|name| class_index.get(name).map(|&idx| &classes[idx]))
        .find(|supertype| {
            !supertype.is_public && package_of(&supertype.name) != package_of(&info.name)
        })
        .map(|supertype| LoadFailure::InaccessibleSupertype {
            class: info.name.clone(),
            supertype: supertype.name.clone(),
        })
}

/// A native method, one with no Java body, that returns a non-null reference on every path that
/// returns.
#[derive(Debug, Clone, Copy)]
pub struct NativeNonnullReturn {
    pub owner: &'static str,
    pub name: &'static str,
    pub descriptor: &'static str,
    pub is_static: bool,
}

const fn native(
    owner: &'static str,
    name: &'static str,
    descriptor: &'static str,
    is_static: bool,
) -> NativeNonnullReturn {
    NativeNonnullReturn {
        owner,
        name,
        descriptor,
        is_static,
    }
}

const STRING: &str = "java/lang/String";
const ARRAYS: &str = "java/util/Arrays";

/// The native methods the null-check pass trusts never to return null. A test checks that
/// lowering sends every call of each to the runtime.
pub const NATIVE_NONNULL_RETURNS: &[NativeNonnullReturn] = &[
    native(
        "__jrt/StringBuilder",
        "finish",
        "(J)Ljava/lang/String;",
        true,
    ),
    native(STRING, "valueOf", "(I)Ljava/lang/String;", true),
    native(STRING, "valueOf", "(J)Ljava/lang/String;", true),
    native(STRING, "valueOf", "(F)Ljava/lang/String;", true),
    native(STRING, "valueOf", "(D)Ljava/lang/String;", true),
    native(STRING, "valueOf", "(Z)Ljava/lang/String;", true),
    native(STRING, "valueOf", "(C)Ljava/lang/String;", true),
    native(
        STRING,
        "concat",
        "(Ljava/lang/String;)Ljava/lang/String;",
        false,
    ),
    native(STRING, "substring", "(I)Ljava/lang/String;", false),
    native(STRING, "substring", "(II)Ljava/lang/String;", false),
    native(STRING, "trim", "()Ljava/lang/String;", false),
    native(STRING, "toLowerCase", "()Ljava/lang/String;", false),
    native(
        STRING,
        "lowerCaseFor",
        "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
        true,
    ),
    native(
        STRING,
        "upperCaseFor",
        "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
        true,
    ),
    native(STRING, "replace", "(CC)Ljava/lang/String;", false),
    native(STRING, "charsOf", "(Ljava/lang/String;)[C", true),
    native(
        STRING,
        "repeated",
        "(Ljava/lang/String;I)Ljava/lang/String;",
        true,
    ),
    native(ARRAYS, "copyElements", "([ZII)[Z", true),
    native(ARRAYS, "copyElements", "([BII)[B", true),
    native(ARRAYS, "copyElements", "([CII)[C", true),
    native(ARRAYS, "copyElements", "([SII)[S", true),
    native(ARRAYS, "copyElements", "([III)[I", true),
    native(ARRAYS, "copyElements", "([JII)[J", true),
    native(ARRAYS, "copyElements", "([FII)[F", true),
    native(ARRAYS, "copyElements", "([DII)[D", true),
    native(
        ARRAYS,
        "copyElements",
        "([Ljava/lang/Object;II)[Ljava/lang/Object;",
        true,
    ),
];

/// Whether a static call is a string concatenation, which returns a new string or throws. Its
/// descriptor lists the pieces, so `NATIVE_NONNULL_RETURNS` can't name it.
pub fn is_concatenation(owner: &str, name: &str) -> bool {
    owner == "__jrt/StringBuilder" && name == "concat"
}

fn seed_native_nonnull_returns(nullness: &mut NullnessMetadata) {
    for m in NATIVE_NONNULL_RETURNS {
        nullness
            .native_nonnull_returns
            .insert(mangle_method_symbol(m.owner, m.name, m.descriptor));
    }
}

/// The other classes that `<clinit>` and the static methods of `cf`, the class `class`, name in
/// `getstatic`, `putstatic`, `invokestatic` and `new`, sorted and without duplicates. A `java/*`
/// class's references to `System` are left out: they are for `arraycopy` and the clock, which
/// need no initialization, so `System` can still run after every library class.
pub(crate) fn clinit_refs(cf: &ClassFile, class: &str) -> Vec<String> {
    let cp = &cf.constant_pool;
    let mut refs: BTreeSet<Cow<str>> = BTreeSet::new();
    for method in &cf.methods {
        let Ok(mname) = cp.try_get_utf8(method.name_index) else {
            continue;
        };
        // `<clinit>` frequently delegates initialization to private static helpers.
        let relevant =
            mname == "<clinit>" || method.access_flags.contains(MethodAccessFlags::STATIC);
        if !relevant {
            continue;
        }
        for attr in &method.attributes {
            let Attribute::Code { code, .. } = attr else {
                continue;
            };
            for instr in code {
                let target_class = match instr {
                    Instruction::Getstatic(idx) | Instruction::Putstatic(idx) => cp
                        .try_get_field_ref(*idx)
                        .ok()
                        .and_then(|(c, _)| cp.try_get_class(*c).ok()),
                    Instruction::Invokestatic(idx) => cp
                        .try_get_method_ref(*idx)
                        .or_else(|_| cp.try_get_interface_method_ref(*idx))
                        .ok()
                        .and_then(|(c, _)| cp.try_get_class(*c).ok()),
                    Instruction::New(idx) => cp.try_get_class(*idx).ok(),
                    _ => None,
                }
                .map(JavaStr::to_str_lossy);
                if let Some(target) = target_class
                    && target != class
                    && !(target == CLS_SYSTEM && class.starts_with("java/"))
                {
                    refs.insert(target);
                }
            }
        }
    }
    refs.into_iter().map(Cow::into_owned).collect()
}

/// Orders `<clinit>` methods so `java/*` stdlib classes, superclasses, and any class referenced by
/// a `<clinit>` body (or static helpers on the same class) initialize before their dependents.
fn compute_clinit_order(
    class_refs: &FxHashMap<String, Vec<String>>,
    lambdas: &[SynthesizedLambda],
    sorted: &[ClassInfo],
) -> Vec<String> {
    let mut clinit_by_class: FxHashMap<String, String> = FxHashMap::default();
    let mut super_by_class: FxHashMap<String, String> = FxHashMap::default();
    for info in sorted {
        if let Some(clinit) = &info.clinit_symbol {
            clinit_by_class.insert(info.name.clone(), clinit.clone());
        }
        if let Some(sup) = &info.super_name {
            super_by_class.insert(info.name.clone(), sup.clone());
        }
    }

    let mut deps: FxHashMap<String, BTreeSet<String>> = FxHashMap::default();
    for (cls, sup) in &super_by_class {
        if clinit_by_class.contains_key(cls) && clinit_by_class.contains_key(sup) {
            deps.entry(cls.clone()).or_default().insert(sup.clone());
        }
    }

    // A lambda site reads the instance its class's initializer creates, when the lambda captures
    // nothing. Bytecode does not name the synthesized class, so the host gets the edge here.
    let mut lambda_refs: FxHashMap<&str, Vec<&str>> = FxHashMap::default();
    for lambda in lambdas.iter().filter(|l| l.is_singleton()) {
        lambda_refs
            .entry(lambda.host_method.class.as_str())
            .or_default()
            .push(lambda.class_name.as_str());
    }
    let refs = |class: &str| {
        let direct = class_refs
            .get(class)
            .into_iter()
            .flatten()
            .map(String::as_str);
        direct.chain(lambda_refs.get(class).into_iter().flatten().copied())
    };

    // A class with an initializer depends on each initializer its code reaches, directly or
    // through classes that have none, such as a factory method that reads a nested enum.
    for cls in clinit_by_class.keys() {
        let mut seen: FxHashSet<&str> = FxHashSet::from_iter([cls.as_str()]);
        let mut stack: Vec<&str> = vec![cls.as_str()];
        while let Some(current) = stack.pop() {
            for target in refs(current) {
                if !seen.insert(target) {
                    continue;
                }
                if clinit_by_class.contains_key(target) {
                    deps.entry(cls.clone())
                        .or_default()
                        .insert(target.to_owned());
                } else {
                    stack.push(target);
                }
            }
        }
    }

    // Visit `java/*` stdlib classes first, then user classes in deterministic sorted order.
    // `System` comes last among the stdlib classes: its initializer builds the standard streams
    // from classes whose own initializers must already have run, and it must run before any
    // user class's initializer, whose exception it prints.
    let mut ordered_classes: Vec<String> = clinit_by_class.keys().cloned().collect();
    ordered_classes.sort_by_key(|c| {
        let rank = if c == CLS_SYSTEM {
            1
        } else if c.starts_with("java/") {
            0
        } else {
            2
        };
        (rank, c.clone())
    });

    let mut visited: FxHashSet<String> = FxHashSet::default();
    let mut visiting: FxHashSet<String> = FxHashSet::default();
    let mut out: Vec<String> = Vec::with_capacity(ordered_classes.len());

    fn dfs(
        cls: &str,
        deps: &FxHashMap<String, BTreeSet<String>>,
        clinit_by_class: &FxHashMap<String, String>,
        visited: &mut FxHashSet<String>,
        visiting: &mut FxHashSet<String>,
        out: &mut Vec<String>,
    ) {
        if visited.contains(cls) || !visiting.insert(cls.to_owned()) {
            return;
        }
        if let Some(cls_deps) = deps.get(cls) {
            for dep in cls_deps {
                dfs(dep, deps, clinit_by_class, visited, visiting, out);
            }
        }
        visiting.remove(cls);
        visited.insert(cls.to_owned());
        if let Some(sym) = clinit_by_class.get(cls) {
            out.push(sym.clone());
        }
    }

    for cls in &ordered_classes {
        dfs(
            cls,
            &deps,
            &clinit_by_class,
            &mut visited,
            &mut visiting,
            &mut out,
        );
    }

    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builtin_hierarchy_models_exceptions() {
        let meta = build_program_metadata(Vec::new(), &[], Some("Main")).unwrap();
        assert!(meta.is_subtype(
            "java/lang/IllegalStateException",
            "java/lang/RuntimeException"
        ));
        assert!(meta.is_subtype("java/lang/IllegalStateException", "java/lang/Throwable"));
        assert!(!meta.is_subtype("java/lang/Class", "java/lang/Throwable"));
        let resolved = meta
            .resolve_method(
                "java/lang/IllegalStateException",
                "getCause",
                "()Ljava/lang/Throwable;",
            )
            .unwrap();
        assert_eq!(resolved.declarer.name, "java/lang/Throwable");
        assert_eq!(resolved.method.symbol, "jrt_throwable_get_cause");
    }

    #[test]
    fn method_mangling_distinguishes_overloads() {
        let s1 = mangle_method_symbol("Foo", "bar", "(I)V");
        let s2 = mangle_method_symbol("Foo", "bar", "(J)V");
        let s3 = mangle_method_symbol("Foo", "bar", "(Ljava/lang/String;)V");
        assert_ne!(s1, s2);
        assert_ne!(s1, s3);
        assert_ne!(s2, s3);
    }

    #[test]
    fn parses_method_exceptions_attribute_and_access_flags() {
        use ristretto_classfile::{ClassAccessFlags, ConstantPool, Method};

        let mut cp = ConstantPool::default();
        let this_class = cp.add_class("app/Sample").unwrap();
        let super_class = cp.add_class("java/lang/Object").unwrap();
        let exc_attr_name = cp.add_utf8("Exceptions").unwrap();
        let io_exc = cp.add_class("java/io/IOException").unwrap();
        let parse_exc = cp.add_class("java/text/ParseException").unwrap();

        let m1_name = cp.add_utf8("load").unwrap();
        let m1_desc = cp.add_utf8("()V").unwrap();
        let m2_name = cp.add_utf8("bridgeTarget").unwrap();
        let m2_desc = cp.add_utf8("(Ljava/lang/Object;)V").unwrap();
        let m3_name = cp.add_utf8("nativeHook").unwrap();
        let m3_desc = cp.add_utf8("()I").unwrap();

        let cf = ClassFile {
            constant_pool: cp,
            access_flags: ClassAccessFlags::PUBLIC | ClassAccessFlags::SUPER,
            this_class,
            super_class,
            methods: vec![
                Method {
                    access_flags: MethodAccessFlags::PUBLIC | MethodAccessFlags::FINAL,
                    name_index: m1_name,
                    descriptor_index: m1_desc,
                    attributes: vec![Attribute::Exceptions {
                        name_index: exc_attr_name,
                        exception_indexes: vec![io_exc, parse_exc],
                    }],
                },
                Method {
                    access_flags: MethodAccessFlags::PUBLIC
                        | MethodAccessFlags::BRIDGE
                        | MethodAccessFlags::SYNTHETIC,
                    name_index: m2_name,
                    descriptor_index: m2_desc,
                    attributes: vec![],
                },
                Method {
                    access_flags: MethodAccessFlags::PRIVATE | MethodAccessFlags::NATIVE,
                    name_index: m3_name,
                    descriptor_index: m3_desc,
                    attributes: vec![],
                },
            ],
            ..Default::default()
        };

        let facts = ClassFacts::from_class_file(&cf).unwrap();
        let meta = build_program_metadata(vec![facts], &[], Some("app/Sample")).unwrap();
        let cls = meta.get("app/Sample").unwrap();

        let load = cls.methods.iter().find(|m| m.name == "load").unwrap();
        assert!(load.is_final);
        assert!(!load.is_native && !load.is_synthetic && !load.is_bridge);
        assert_eq!(
            load.declared_exceptions,
            vec!["java/io/IOException", "java/text/ParseException"]
        );

        let bridge = cls
            .methods
            .iter()
            .find(|m| m.name == "bridgeTarget")
            .unwrap();
        assert!(bridge.is_bridge && bridge.is_synthetic);
        assert!(bridge.declared_exceptions.is_empty());

        let native = cls.methods.iter().find(|m| m.name == "nativeHook").unwrap();
        assert!(native.is_native);
        assert!(!native.is_synthetic && !native.is_bridge);
    }
}
