//! Structured parsers for JVM field and method descriptors (JVMS §4.3).

use crate::FrontendError;

/// Parsed JVM field or parameter type.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub enum JvmType {
    Boolean,
    Byte,
    Char,
    Short,
    Int,
    Long,
    Float,
    Double,
    /// Object class (`Lfoo/Bar;`) or array (`[I`, `[Ljava/lang/String;`) descriptor.
    Reference(String),
}

impl JvmType {
    /// Returns true for JVM Category 2 computational types (`long` and `double`), which occupy
    /// two local-variable slots and two stack units in JVMS §2.11.1.
    pub fn is_category2(&self) -> bool {
        matches!(self, Self::Long | Self::Double)
    }

    /// Number of JVM local variable slots occupied by a value of this type.
    pub fn slot_width(&self) -> u16 {
        if self.is_category2() { 2 } else { 1 }
    }
}

/// Component type of an array type.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ArrayComponent<'a> {
    /// A primitive element, by its descriptor letter (`I` for `[I`).
    Primitive(u8),
    /// A reference element: a class's internal name (`java/lang/String` for
    /// `[Ljava/lang/String;`) or an array descriptor (`[I` for `[[I`).
    Ref(&'a str),
}

/// The component type of the array type `name`, written as a descriptor such as `[I`, `[[I`
/// or `[Ljava/lang/String;`. Returns `None` when `name` is not an array type.
pub fn array_component(name: &str) -> Option<ArrayComponent<'_>> {
    let elem = name.strip_prefix('[')?;
    Some(if elem.starts_with('[') {
        ArrayComponent::Ref(elem)
    } else if let Some(class) = elem.strip_prefix('L') {
        ArrayComponent::Ref(
            class
                .strip_suffix(';')
                .expect("class descriptor ends with `;`"),
        )
    } else {
        assert_eq!(elem.len(), 1, "primitive array descriptor {name}");
        ArrayComponent::Primitive(elem.as_bytes()[0])
    })
}

/// The class that `name` names, a class's internal name or an array descriptor: an array names
/// the class of its innermost elements, and `None` for a primitive array, which names no class.
pub fn element_class(name: &str) -> Option<&str> {
    let element = name.trim_start_matches('[');
    if element.len() == name.len() {
        return Some(name);
    }
    element.strip_prefix('L')?.strip_suffix(';')
}

/// Parsed JVM method signature (`(Params...)Return`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MethodSignature {
    pub params: Vec<JvmType>,
    pub return_type: Option<JvmType>,
}

/// Parses a single JVM field descriptor such as `I`, `J`, `Ljava/lang/String;`, or `[I`.
pub fn parse_field_descriptor(desc: &str) -> Result<JvmType, FrontendError> {
    let (ty, rest) = parse_one_type(desc)?;
    if rest.is_empty() {
        Ok(ty)
    } else {
        Err(FrontendError::UnsupportedDescriptor(desc.to_owned()))
    }
}

/// Parses a JVM method descriptor such as `(II)I` or `([Ljava/lang/String;)V`.
pub fn parse_method_descriptor(desc: &str) -> Result<MethodSignature, FrontendError> {
    let Some(mut rest) = desc.strip_prefix('(') else {
        return Err(FrontendError::UnsupportedDescriptor(desc.to_owned()));
    };

    let mut params = Vec::new();
    while !rest.starts_with(')') {
        if rest.is_empty() {
            return Err(FrontendError::UnsupportedDescriptor(desc.to_owned()));
        }
        let (ty, next) = parse_one_type(rest)?;
        params.push(ty);
        rest = next;
    }

    let ret_str = &rest[1..];
    let return_type = if ret_str == "V" {
        None
    } else {
        Some(parse_field_descriptor(ret_str)?)
    };

    Ok(MethodSignature {
        params,
        return_type,
    })
}

fn parse_one_type(input: &str) -> Result<(JvmType, &str), FrontendError> {
    let mut bytes = input.bytes();
    let Some(first) = bytes.next() else {
        return Err(FrontendError::UnsupportedDescriptor(input.to_owned()));
    };

    match first {
        b'Z' => Ok((JvmType::Boolean, &input[1..])),
        b'B' => Ok((JvmType::Byte, &input[1..])),
        b'C' => Ok((JvmType::Char, &input[1..])),
        b'S' => Ok((JvmType::Short, &input[1..])),
        b'I' => Ok((JvmType::Int, &input[1..])),
        b'J' => Ok((JvmType::Long, &input[1..])),
        b'F' => Ok((JvmType::Float, &input[1..])),
        b'D' => Ok((JvmType::Double, &input[1..])),
        b'L' => {
            let Some(semi) = input.find(';') else {
                return Err(FrontendError::UnsupportedDescriptor(input.to_owned()));
            };
            let class_name = input[1..semi].to_owned();
            Ok((JvmType::Reference(class_name), &input[semi + 1..]))
        }
        b'[' => {
            // In a loop, so that no number of dimensions takes stack.
            let element = input.trim_start_matches('[');
            let (_elem, rest) = parse_one_type(element)?;
            let consumed = input.len() - rest.len();
            Ok((JvmType::Reference(input[..consumed].to_owned()), rest))
        }
        _ => Err(FrontendError::UnsupportedDescriptor(input.to_owned())),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_primitive_reference_and_array_field_descriptors() {
        assert_eq!(parse_field_descriptor("Z").unwrap(), JvmType::Boolean);
        assert_eq!(parse_field_descriptor("B").unwrap(), JvmType::Byte);
        assert_eq!(parse_field_descriptor("C").unwrap(), JvmType::Char);
        assert_eq!(parse_field_descriptor("S").unwrap(), JvmType::Short);
        assert_eq!(parse_field_descriptor("I").unwrap(), JvmType::Int);
        assert_eq!(parse_field_descriptor("J").unwrap(), JvmType::Long);
        assert_eq!(parse_field_descriptor("F").unwrap(), JvmType::Float);
        assert_eq!(parse_field_descriptor("D").unwrap(), JvmType::Double);
        assert_eq!(
            parse_field_descriptor("Ljava/lang/String;").unwrap(),
            JvmType::Reference("java/lang/String".to_owned())
        );
        assert_eq!(
            parse_field_descriptor("[[I").unwrap(),
            JvmType::Reference("[[I".to_owned())
        );
        assert_eq!(
            parse_field_descriptor("[Ljava/lang/Object;").unwrap(),
            JvmType::Reference("[Ljava/lang/Object;".to_owned())
        );
    }

    #[test]
    fn parses_method_descriptors_and_category2_slot_widths() {
        let sig = parse_method_descriptor("(IJDLjava/lang/String;[B)Ljava/lang/Object;").unwrap();
        assert_eq!(
            sig.params,
            vec![
                JvmType::Int,
                JvmType::Long,
                JvmType::Double,
                JvmType::Reference("java/lang/String".to_owned()),
                JvmType::Reference("[B".to_owned()),
            ]
        );
        assert_eq!(
            sig.return_type,
            Some(JvmType::Reference("java/lang/Object".to_owned()))
        );
        assert_eq!(JvmType::Int.slot_width(), 1);
        assert_eq!(JvmType::Long.slot_width(), 2);
        assert_eq!(JvmType::Double.slot_width(), 2);

        let void_sig = parse_method_descriptor("()V").unwrap();
        assert!(void_sig.params.is_empty());
        assert_eq!(void_sig.return_type, None);
    }

    #[test]
    fn rejects_malformed_descriptors() {
        for bad in ["", "V", "II", "Ljava/lang/String", "[", "Q"] {
            assert!(
                parse_field_descriptor(bad).is_err(),
                "expected error for field descriptor {bad:?}"
            );
        }
        for bad in ["", "I)V", "(I", "()", "(I)VV", "(X)V"] {
            assert!(
                parse_method_descriptor(bad).is_err(),
                "expected error for method descriptor {bad:?}"
            );
        }
    }
}
