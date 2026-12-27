//! The attributes that a class file may hold only once in one place (JVMS 4.7).

use ristretto_classfile::{ClassFile, attributes::Attribute};

use crate::FrontendError;

/// The name of an attribute that may stand only once, and `None` for one that may stand again. An
/// attribute that a JVM of the class file's version does not know is parsed as `Unknown`.
fn unique(attribute: &Attribute) -> Option<&'static str> {
    Some(match attribute {
        Attribute::ConstantValue { .. } => "ConstantValue",
        Attribute::Code { .. } => "Code",
        Attribute::Exceptions { .. } => "Exceptions",
        Attribute::InnerClasses { .. } => "InnerClasses",
        Attribute::SourceFile { .. } => "SourceFile",
        Attribute::MethodParameters { .. } => "MethodParameters",
        Attribute::EnclosingMethod { .. } => "EnclosingMethod",
        Attribute::Signature { .. } => "Signature",
        Attribute::SourceDebugExtension { .. } => "SourceDebugExtension",
        Attribute::AnnotationDefault { .. } => "AnnotationDefault",
        Attribute::RuntimeVisibleAnnotations { .. } => "RuntimeVisibleAnnotations",
        Attribute::RuntimeInvisibleAnnotations { .. } => "RuntimeInvisibleAnnotations",
        Attribute::RuntimeVisibleParameterAnnotations { .. } => {
            "RuntimeVisibleParameterAnnotations"
        }
        Attribute::RuntimeInvisibleParameterAnnotations { .. } => {
            "RuntimeInvisibleParameterAnnotations"
        }
        Attribute::RuntimeVisibleTypeAnnotations { .. } => "RuntimeVisibleTypeAnnotations",
        Attribute::RuntimeInvisibleTypeAnnotations { .. } => "RuntimeInvisibleTypeAnnotations",
        Attribute::StackMapTable { .. } => "StackMapTable",
        Attribute::BootstrapMethods { .. } => "BootstrapMethods",
        Attribute::NestHost { .. } => "NestHost",
        Attribute::NestMembers { .. } => "NestMembers",
        Attribute::Record { .. } => "Record",
        Attribute::PermittedSubclasses { .. } => "PermittedSubclasses",
        _ => return None,
    })
}

/// Refuses the class file when an attribute that may stand once in a place stands there again, or
/// when it names both a nest host and nest members. A JVM does not load such a class.
pub(crate) fn check_unique_attributes(cf: &ClassFile, class: &str) -> Result<(), FrontendError> {
    let check = |attributes: &[Attribute], member: Option<u16>| {
        repeated(attributes).map_or(Ok(()), |defect| {
            let place = match member {
                Some(name) => {
                    let name = cf.constant_pool.try_get_utf8(name)?.to_rust_string();
                    format!("{class}.{name}")
                }
                None => class.to_owned(),
            };
            Err(FrontendError::DamagedClass { place, defect })
        })
    };
    check(&cf.attributes, None)?;
    for attribute in &cf.attributes {
        if let Attribute::Record { records, .. } = attribute {
            for component in records {
                check(&component.attributes, Some(component.name_index))?;
            }
        }
    }
    for field in &cf.fields {
        check(&field.attributes, Some(field.name_index))?;
    }
    for method in &cf.methods {
        check(&method.attributes, Some(method.name_index))?;
        for attribute in &method.attributes {
            if let Attribute::Code { attributes, .. } = attribute {
                check(attributes, Some(method.name_index))?;
            }
        }
    }
    Ok(())
}

/// What a JVM refuses about the attributes of one place.
fn repeated(attributes: &[Attribute]) -> Option<String> {
    attributes.iter().enumerate().find_map(|(i, attribute)| {
        let name = unique(attribute)?;
        attributes[..i]
            .iter()
            .filter_map(unique)
            .find_map(|earlier| match (earlier, name) {
                _ if earlier == name => Some(format!("more than one {name} attribute")),
                ("NestHost", "NestMembers") | ("NestMembers", "NestHost") => {
                    Some("both a NestHost and a NestMembers attribute".to_owned())
                }
                _ => None,
            })
    })
}
