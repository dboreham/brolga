//! Per-class facts the frontend reads from a class file before reachability: everything metadata,
//! lambda naming, initializer ordering and module loading need, and nothing that needs a body.

use ristretto_classfile::{
    ClassAccessFlags, ClassFile, Constant, ConstantPool, FieldAccessFlags, MethodAccessFlags,
    attributes::Attribute,
};

use crate::{
    FrontendError,
    descriptor::{parse_field_descriptor, parse_method_descriptor},
    enum_shape,
    finding::{Finding, FindingKind, FindingLocation},
    generic_signature::method_type_parameters,
    glue_references::refuse_glue_references,
    hierarchy::{
        ClassInfo, ClassOrigin, DeclaredNames, EnumInfo, FieldInfo, MethodInfo, Nesting,
        Visibility, clinit_refs,
    },
    indy::{LambdaSite, lambda_sites},
    mangle_method_symbol,
    unique_attributes::check_unique_attributes,
};

/// What one class file says about its class, short of method bodies.
#[derive(Debug, Clone, PartialEq)]
pub struct ClassFacts {
    /// The class's metadata. Fields and methods are in class file order.
    pub info: ClassInfo,
    /// The initial value of each of `info.static_fields`, from its `ConstantValue` attribute.
    pub static_values: Vec<Option<StaticValue>>,
    /// The `SourceFile` attribute.
    pub source_file: Option<String>,
    /// The `Signature` attribute of the class (JVMS 4.7.9).
    pub signature: Option<String>,
    /// The class this one is a member of, from its own `InnerClasses` entry.
    pub declaring_class: Option<String>,
    /// The `EnclosingMethod` attribute of a local or anonymous class.
    pub enclosing: Option<Enclosing>,
    /// The methods whose `Signature` declares type parameters or cannot be read, with it.
    pub generic_methods: Vec<(MethodName, String)>,
    /// The other classes that `<clinit>` and the static methods name in `getstatic`,
    /// `putstatic`, `invokestatic` and `new`, sorted and without duplicates.
    pub clinit_refs: Vec<String>,
    /// The `LambdaMetafactory` sites, in method and instruction order. They get class names
    /// once every class in the program is known.
    pub lambda_sites: Vec<LambdaSite>,
    /// The class that the `NestHost` attribute names, if it names one.
    pub nest_host: Option<String>,
    /// The classes that the `NestMembers` attribute lists.
    pub nest_members: Vec<String>,
}

/// The nest host and members that `cf` names. Each has to be a class constant, which a JVM asks of
/// a class it loads.
fn nest_of(cf: &ClassFile) -> Result<(Option<String>, Vec<String>), FrontendError> {
    let class = |index: u16| -> Result<String, FrontendError> {
        Ok(cf.constant_pool.try_get_class(index)?.to_rust_string())
    };
    let mut host = None;
    let mut members = Vec::new();
    for attribute in &cf.attributes {
        match attribute {
            Attribute::NestHost {
                host_class_index, ..
            } => host = Some(class(*host_class_index)?),
            Attribute::NestMembers { class_indexes, .. } => {
                for index in class_indexes {
                    members.push(class(*index)?);
                }
            }
            _ => {}
        }
    }
    Ok((host, members))
}

/// Where a local or anonymous class is declared (JVMS 4.7.7).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Enclosing {
    pub class: String,
    /// The enclosing method, where one is named.
    pub method: Option<MethodName>,
}

/// A method's name and descriptor. A name may hold `(`, so the two are never joined.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct MethodName {
    pub name: String,
    /// Where an `EnclosingMethod` attribute gives it, this may be a field's descriptor.
    pub descriptor: String,
}

/// What a static field's `ConstantValue` attribute starts it as.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum StaticValue {
    /// The raw bits of an `int`, `long`, `float` or `double`.
    Bits(u64),
    /// The UTF-16 code units of a `String`.
    String(Vec<u16>),
}

impl ClassFacts {
    pub fn from_class_file(cf: &ClassFile) -> Result<Self, FrontendError> {
        let cp = &cf.constant_pool;
        let name = cf.class_name()?.to_rust_string();
        check_unique_attributes(cf, &name)?;
        check_descriptors(cf, &name)?;
        refuse_glue_references(cf, &name)?;
        let lambda_sites = lambda_sites(cf, &name)?;

        let super_name = if cf.super_class == 0 {
            None
        } else {
            Some(cp.try_get_class(cf.super_class)?.to_rust_string())
        };
        let mut interfaces = Vec::with_capacity(cf.interfaces.len());
        for &iface_idx in &cf.interfaces {
            interfaces.push(cp.try_get_class(iface_idx)?.to_rust_string());
        }

        let mut instance_fields = Vec::new();
        let mut static_fields = Vec::new();
        let mut static_values = Vec::new();
        for field in &cf.fields {
            let fname = cp.try_get_utf8(field.name_index)?.to_rust_string();
            let fdesc = cp.try_get_utf8(field.descriptor_index)?.to_rust_string();
            let jvm_type = parse_field_descriptor(&fdesc)?;
            let visibility = if field.access_flags.contains(FieldAccessFlags::PUBLIC) {
                Visibility::Public
            } else if field.access_flags.contains(FieldAccessFlags::PROTECTED) {
                Visibility::Protected
            } else if field.access_flags.contains(FieldAccessFlags::PRIVATE) {
                Visibility::Private
            } else {
                Visibility::Package
            };
            let is_final = field.access_flags.contains(FieldAccessFlags::FINAL);
            let is_volatile = field.access_flags.contains(FieldAccessFlags::VOLATILE);
            let is_transient = field.access_flags.contains(FieldAccessFlags::TRANSIENT);
            if field.access_flags.contains(FieldAccessFlags::STATIC) {
                let value =
                    match constant_value(cp, &field.attributes, &fdesc).map_err(|reason| {
                        FrontendError::Verification(format!("{name}.{fname}: {reason}"))
                    })? {
                        None => None,
                        Some(InitialValue::Bits(bits)) => Some(StaticValue::Bits(bits)),
                        Some(InitialValue::String(index)) => {
                            Some(StaticValue::String(cp.try_get_string(index)?.to_utf16()?))
                        }
                    };
                static_values.push(value);
                static_fields.push(FieldInfo {
                    name: fname,
                    descriptor: fdesc,
                    jvm_type,
                    visibility,
                    is_final,
                    is_volatile,
                    is_transient,
                });
            } else {
                instance_fields.push(FieldInfo {
                    name: fname,
                    descriptor: fdesc,
                    jvm_type,
                    visibility,
                    is_final,
                    is_volatile,
                    is_transient,
                });
            }
        }

        let is_enum = cf.access_flags.contains(ClassAccessFlags::ENUM)
            && super_name.as_deref() == Some("java/lang/Enum");
        let enum_info = is_enum.then(|| EnumInfo {
            constants: cf
                .fields
                .iter()
                .filter(|f| {
                    f.access_flags
                        .contains(FieldAccessFlags::STATIC | FieldAccessFlags::ENUM)
                        && cp
                            .try_get_utf8(f.descriptor_index)
                            .is_ok_and(|d| d.to_rust_string() == format!("L{name};"))
                })
                .filter_map(|f| cp.try_get_utf8(f.name_index).ok())
                .map(|n| n.to_rust_string())
                .collect(),
            shape: enum_shape::check(cf, &name),
        });

        let mut methods = Vec::with_capacity(cf.methods.len());
        let mut clinit_symbol = None;
        for method in &cf.methods {
            let mname = &*cp.try_get_utf8(method.name_index)?.to_str_lossy();
            let mdesc = &*cp.try_get_utf8(method.descriptor_index)?.to_str_lossy();
            let flags = method.access_flags;
            let is_static = flags.contains(MethodAccessFlags::STATIC);
            let symbol = mangle_method_symbol(&name, mname, mdesc);
            if is_static && mname == "<clinit>" && mdesc == "()V" {
                clinit_symbol = Some(symbol.clone());
            }
            let visibility = if flags.contains(MethodAccessFlags::PUBLIC) {
                Visibility::Public
            } else if flags.contains(MethodAccessFlags::PROTECTED) {
                Visibility::Protected
            } else if flags.contains(MethodAccessFlags::PRIVATE) {
                Visibility::Private
            } else {
                Visibility::Package
            };
            let mut declared_exceptions = Vec::new();
            for attr in &method.attributes {
                if let Attribute::Exceptions {
                    exception_indexes, ..
                } = attr
                {
                    declared_exceptions.reserve(exception_indexes.len());
                    for &idx in exception_indexes {
                        declared_exceptions.push(cp.try_get_class(idx)?.to_rust_string());
                    }
                }
            }
            methods.push(MethodInfo {
                name: mname.to_owned(),
                descriptor: mdesc.to_owned(),
                symbol,
                visibility,
                is_static,
                is_abstract: flags.contains(MethodAccessFlags::ABSTRACT),
                is_final: flags.contains(MethodAccessFlags::FINAL),
                is_native: flags.contains(MethodAccessFlags::NATIVE),
                is_synthetic: flags.contains(MethodAccessFlags::SYNTHETIC),
                is_bridge: flags.contains(MethodAccessFlags::BRIDGE),
                is_synchronized: flags.contains(MethodAccessFlags::SYNCHRONIZED),
                is_runtime: false,
                declared_exceptions,
            });
        }

        let mut generic_methods = Vec::new();
        for method in &cf.methods {
            for attr in &method.attributes {
                if let Attribute::Signature {
                    signature_index, ..
                } = attr
                {
                    let signature = cp.try_get_utf8(*signature_index)?.to_rust_string();
                    // One that declares no type parameters matters only if it cannot be read.
                    if signature.starts_with('<') || method_type_parameters(&signature).is_err() {
                        let method = MethodName {
                            name: cp.try_get_utf8(method.name_index)?.to_rust_string(),
                            descriptor: cp.try_get_utf8(method.descriptor_index)?.to_rust_string(),
                        };
                        generic_methods.push((method, signature));
                    }
                }
            }
        }

        let mut source_file = None;
        for attr in &cf.attributes {
            if let Attribute::SourceFile {
                source_file_index, ..
            } = attr
            {
                source_file = Some(cp.try_get_utf8(*source_file_index)?.to_rust_string());
            }
        }

        let mut signature = None;
        let mut declaring_class = None;
        let mut enclosing = None;
        for attr in &cf.attributes {
            match attr {
                Attribute::EnclosingMethod {
                    class_index,
                    method_index,
                    ..
                } => {
                    let method = if *method_index == 0 {
                        None
                    } else {
                        let (name, descriptor) = cp.try_get_name_and_type(*method_index)?;
                        Some(MethodName {
                            name: cp.try_get_utf8(*name)?.to_rust_string(),
                            descriptor: cp.try_get_utf8(*descriptor)?.to_rust_string(),
                        })
                    };
                    enclosing = Some(Enclosing {
                        class: cp.try_get_class(*class_index)?.to_rust_string(),
                        method,
                    });
                }
                Attribute::Signature {
                    signature_index, ..
                } => signature = Some(cp.try_get_utf8(*signature_index)?.to_rust_string()),
                Attribute::InnerClasses { classes, .. } => {
                    for inner in classes {
                        if inner.outer_class_info_index != 0
                            && cp.try_get_class(inner.class_info_index)?.to_rust_string() == name
                        {
                            let outer = cp.try_get_class(inner.outer_class_info_index)?;
                            declaring_class = Some(outer.to_rust_string());
                        }
                    }
                }
                _ => {}
            }
        }
        let clinit_refs = clinit_refs(cf, &name);
        let modifiers = modifiers(cf, &name)?;
        let declared_names = declared_names(cf, &name)?;
        let (nest_host, nest_members) = nest_of(cf)?;
        Ok(Self {
            info: ClassInfo {
                name,
                super_name,
                interfaces,
                is_interface: cf.access_flags.contains(ClassAccessFlags::INTERFACE),
                is_abstract: cf.access_flags.contains(ClassAccessFlags::ABSTRACT),
                is_final: cf.access_flags.contains(ClassAccessFlags::FINAL),
                is_synthetic: cf.access_flags.contains(ClassAccessFlags::SYNTHETIC),
                is_public: cf.access_flags.contains(ClassAccessFlags::PUBLIC),
                modifiers,
                declared_names,
                instance_fields,
                static_fields,
                methods,
                clinit_symbol,
                origin: ClassOrigin::User,
                enum_info,
            },
            static_values,
            source_file,
            signature,
            declaring_class,
            enclosing,
            generic_methods,
            clinit_refs,
            lambda_sites,
            nest_host,
            nest_members,
        })
    }
}

/// Refuses a malformed array class name, method descriptor or `EnclosingMethod` descriptor, as
/// the JVM does when it loads the class. Later stages parse the first two and expect them to be
/// well formed.
fn check_descriptors(cf: &ClassFile, class: &str) -> Result<(), FrontendError> {
    let cp = &cf.constant_pool;
    let refused = |method_name: &str, descriptor: &str| {
        FrontendError::Unsupported(Box::new(Finding::unsupported(
            FindingKind::MalformedDescriptor {
                descriptor: descriptor.to_owned(),
            },
            FindingLocation {
                class: class.to_owned(),
                method_name: method_name.to_owned(),
                method_descriptor: if method_name.is_empty() {
                    String::new()
                } else {
                    descriptor.to_owned()
                },
                bytecode_offset: None,
                line: None,
            },
        )))
    };
    for constant in cp.iter() {
        if let Constant::Class(name_index) = constant {
            let name = &*cp.try_get_utf8(*name_index)?.to_str_lossy();
            if name.starts_with('[') && parse_field_descriptor(name).is_err() {
                return Err(refused("", name));
            }
        }
    }
    for method in &cf.methods {
        let descriptor = &*cp.try_get_utf8(method.descriptor_index)?.to_str_lossy();
        if parse_method_descriptor(descriptor).is_err() {
            let name = &*cp.try_get_utf8(method.name_index)?.to_str_lossy();
            return Err(refused(name, descriptor));
        }
    }
    for attr in &cf.attributes {
        if let Attribute::EnclosingMethod { method_index, .. } = attr
            && *method_index != 0
        {
            let (_, descriptor) = cp.try_get_name_and_type(*method_index)?;
            let descriptor = &*cp.try_get_utf8(*descriptor)?.to_str_lossy();
            // The JVM loads a field's descriptor here, and refuses it only when asked for the
            // method.
            if parse_method_descriptor(descriptor).is_err()
                && parse_field_descriptor(descriptor).is_err()
            {
                return Err(refused("", descriptor));
            }
        }
    }
    Ok(())
}

/// What `Class.getModifiers()` reports for the class `name` that `cf` defines. A nested class's
/// own `InnerClasses` entry holds its declared modifiers, such as `private` and `static`, which
/// its access flags cannot express (JVMS 4.7.6).
fn modifiers(cf: &ClassFile, name: &str) -> Result<u16, FrontendError> {
    for attr in &cf.attributes {
        if let Attribute::InnerClasses { classes, .. } = attr {
            for inner in classes {
                if cf
                    .constant_pool
                    .try_get_class(inner.class_info_index)?
                    .to_rust_string()
                    == name
                {
                    return Ok(inner.access_flags.bits());
                }
            }
        }
    }
    Ok((cf.access_flags - ClassAccessFlags::SUPER).bits())
}

/// The simple and canonical names of the class `name` that `cf` defines, from its `InnerClasses`
/// entries (JVMS 4.7.6), because `$` may be part of a declared name. A class with no entry of
/// its own is top-level. An entry with no outer class is local or anonymous, and a member of
/// such a class has no canonical name either. javac lists every enclosing class of a nested
/// class in that class's own attribute, so no other class file is read.
fn declared_names(cf: &ClassFile, name: &str) -> Result<DeclaredNames, FrontendError> {
    struct Nested {
        class: String,
        outer: Option<String>,
        simple: Option<String>,
    }
    let cp = &cf.constant_pool;
    let mut entries = Vec::new();
    for attr in &cf.attributes {
        if let Attribute::InnerClasses { classes, .. } = attr {
            for inner in classes {
                entries.push(Nested {
                    class: cp.try_get_class(inner.class_info_index)?.to_rust_string(),
                    outer: match inner.outer_class_info_index {
                        0 => None,
                        index => Some(cp.try_get_class(index)?.to_rust_string()),
                    },
                    simple: match inner.name_index {
                        0 => None,
                        index => Some(cp.try_get_utf8(index)?.to_rust_string()),
                    },
                });
            }
        }
    }
    let Some(own) = entries.iter().find(|entry| entry.class == name) else {
        return Ok(DeclaredNames::top_level(name));
    };
    let (nesting, enclosing) = nesting(cf, own.simple.is_some(), own.outer.as_ref())?;
    let simple = own.simple.clone().unwrap_or_default();
    // Names from the innermost class out, joined once the chain reaches a top-level class. The
    // chain is as long as the entries at most, which stops a malformed cycle.
    let mut parts = vec![simple.clone()];
    let mut at = own;
    let mut canonical = None;
    for _ in 0..=entries.len() {
        let (Some(outer), Some(_)) = (&at.outer, &at.simple) else {
            break;
        };
        match entries.iter().find(|entry| &entry.class == outer) {
            None => {
                let mut dotted = outer.replace('/', ".");
                for part in parts.iter().rev() {
                    dotted.push('.');
                    dotted.push_str(part);
                }
                canonical = Some(dotted);
                break;
            }
            Some(enclosing) => {
                if let Some(enclosing_simple) = &enclosing.simple {
                    parts.push(enclosing_simple.clone());
                }
                at = enclosing;
            }
        }
    }
    Ok(DeclaredNames {
        simple,
        canonical,
        nesting,
        enclosing,
    })
}

/// How a class with an `InnerClasses` entry of its own is declared. javac gives a local or
/// anonymous class an `EnclosingMethod` attribute, which names the enclosing class (JVMS 4.7.7),
/// and a member class an outer class in its entry.
fn nesting(
    cf: &ClassFile,
    named: bool,
    outer: Option<&String>,
) -> Result<(Nesting, Option<String>), FrontendError> {
    let local_kind = if named {
        Nesting::Local
    } else {
        Nesting::Anonymous
    };
    for attr in &cf.attributes {
        if let Attribute::EnclosingMethod { class_index, .. } = attr {
            let class = cf.constant_pool.try_get_class(*class_index)?;
            return Ok((local_kind, Some(class.to_rust_string())));
        }
    }
    Ok(match outer {
        Some(outer) if named => (Nesting::Member, Some(outer.clone())),
        _ => (local_kind, None),
    })
}

/// Whether `class_name` names a `package-info` class, which declares no type.
pub(crate) fn is_package_info(class_name: &str) -> bool {
    class_name.ends_with("/package-info") || class_name == "package-info"
}

/// What a static field's `ConstantValue` attribute points at.
enum InitialValue {
    Bits(u64),
    /// The constant pool index of a `String` entry.
    String(u16),
}

/// The `ConstantValue` of a static field, checked against its descriptor as JVMS 4.7.2 requires.
/// The error says why the attribute is invalid.
fn constant_value(
    cp: &ConstantPool,
    attrs: &[Attribute],
    descriptor: &str,
) -> Result<Option<InitialValue>, String> {
    let index = attrs.iter().find_map(|attr| match attr {
        Attribute::ConstantValue {
            constant_value_index,
            ..
        } => Some(constant_value_index),
        _ => None,
    });
    let Some(&index) = index else {
        return Ok(None);
    };
    let (value, kind, fits) = match cp.get(index) {
        Some(Constant::Integer(v)) => (
            InitialValue::Bits(u64::from(*v as u32)),
            "int",
            matches!(descriptor, "I" | "S" | "C" | "B" | "Z"),
        ),
        Some(Constant::Long(v)) => (InitialValue::Bits(*v as u64), "long", descriptor == "J"),
        Some(Constant::Float(v)) => (
            InitialValue::Bits(u64::from(v.to_bits())),
            "float",
            descriptor == "F",
        ),
        Some(Constant::Double(v)) => (InitialValue::Bits(v.to_bits()), "double", descriptor == "D"),
        Some(Constant::String(_)) => (
            InitialValue::String(index),
            "String",
            descriptor == "Ljava/lang/String;",
        ),
        _ => (InitialValue::Bits(0), "non-loadable", false),
    };
    if fits {
        Ok(Some(value))
    } else {
        Err(format!(
            "a {kind} ConstantValue does not fit field type {descriptor}"
        ))
    }
}
