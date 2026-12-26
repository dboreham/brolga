//! The declared names of a class, which its binary name cannot give because `$` may be part of
//! a declared name.
//!
//! A program that reports simple or canonical names has the bytes of [`encode`] after the
//! binary name in each class's name data, and `CLASS_FLAG_DECLARED_NAMES` set in its record. A
//! program that only names an object's class in an exception message has, in each nested class's
//! record, the [`tail_flags`] that say how much of the binary name's end is the simple name. A
//! program that does neither has neither.

use crate::gc::{CLASS_FLAG_DECLARED_NAMES, CLASS_SIMPLE_TAIL_SHIFT, ClassMeta};

/// The canonical-name length that stands for a class with no canonical name.
const NO_CANONICAL: u32 = u32::MAX;

/// The names a class declares.
pub struct DeclaredNames {
    pub simple: &'static str,
    pub canonical: Option<&'static str>,
}

/// The bytes that follow a class's binary name in its name data: the byte length of the simple
/// name and of the canonical name (`u32::MAX` for none), both little-endian, then the two names.
pub fn encode(simple: &str, canonical: Option<&str>) -> Vec<u8> {
    let length =
        |text: &str| u32::try_from(text.len()).expect("a class name is shorter than 4 GiB");
    let mut bytes = Vec::new();
    bytes.extend_from_slice(&length(simple).to_le_bytes());
    bytes.extend_from_slice(&canonical.map_or(NO_CANONICAL, length).to_le_bytes());
    bytes.extend_from_slice(simple.as_bytes());
    bytes.extend_from_slice(canonical.unwrap_or_default().as_bytes());
    bytes
}

/// The flag bits that give the simple name `simple` of the class `binary` as the end of its
/// binary name, which is where `javac` puts it. `None` when it is not there or is too long for
/// the bits, so that the record needs [`encode`]'s bytes.
pub fn tail_flags(binary: &str, simple: &str) -> Option<u32> {
    if !binary.ends_with(simple) {
        return None;
    }
    let length = u8::try_from(simple.len() + 1).ok()?;
    Some(u32::from(length) << CLASS_SIMPLE_TAIL_SHIFT)
}

/// The simple name of the class the record `meta` describes, which is not an array. A record
/// that says nothing belongs to a top-level class, whose simple name follows the last `/` of
/// its binary name.
///
/// # Safety
/// As for [`declared`].
pub unsafe fn simple(meta: *const ClassMeta) -> &'static str {
    // SAFETY: The caller's contract is `declared`'s.
    if let Some(names) = unsafe { declared(meta) } {
        return names.simple;
    }
    // SAFETY: Caller guarantees a valid record, whose name is static UTF-8.
    let (flags, bytes) = unsafe {
        let name = std::slice::from_raw_parts((*meta).name_ptr, (*meta).name_len);
        ((*meta).flags, name)
    };
    let binary = std::str::from_utf8(bytes).expect("class names are UTF-8");
    let start = match (flags >> CLASS_SIMPLE_TAIL_SHIFT) & 0xff {
        // A search of the bytes: splitting the string links far more code.
        0 => bytes
            .iter()
            .rposition(|&byte| byte == b'/')
            .map_or(0, |slash| slash + 1),
        length => bytes.len() - (length as usize - 1),
    };
    &binary[start..]
}

/// The names the record `meta` declares, or `None` for a record that carries none.
///
/// # Safety
/// `meta` must point to a valid static `ClassMeta`. When `CLASS_FLAG_DECLARED_NAMES` is set,
/// its name data must hold [`encode`]'s bytes after its binary name.
pub unsafe fn declared(meta: *const ClassMeta) -> Option<DeclaredNames> {
    // SAFETY: Caller guarantees a valid record.
    let (flags, name_ptr, name_len) =
        unsafe { ((*meta).flags, (*meta).name_ptr, (*meta).name_len) };
    if flags & CLASS_FLAG_DECLARED_NAMES == 0 {
        return None;
    }
    // SAFETY: Caller guarantees the record's name data holds the encoded names after the name.
    let tail = unsafe { name_ptr.add(name_len) };
    let word = |at: usize| {
        // SAFETY: The two lengths come first, as four bytes each.
        u32::from_le_bytes(unsafe { std::ptr::read_unaligned(tail.add(at) as *const [u8; 4]) })
    };
    let simple_len = word(0) as usize;
    let canonical_len = word(4);
    let text = |at: usize, len: usize| {
        // SAFETY: The two names follow the lengths, as `encode` lays them out.
        let bytes = unsafe { std::slice::from_raw_parts(tail.add(at), len) };
        std::str::from_utf8(bytes).expect("class names are UTF-8")
    };
    Some(DeclaredNames {
        simple: text(8, simple_len),
        canonical: (canonical_len != NO_CANONICAL)
            .then(|| text(8 + simple_len, canonical_len as usize)),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn declared_in(name: &str, simple: &str, canonical: Option<&str>) -> (String, Option<String>) {
        let mut data = name.as_bytes().to_vec();
        data.extend(encode(simple, canonical));
        let meta = ClassMeta {
            name_ptr: data.as_ptr(),
            name_len: name.len(),
            flags: CLASS_FLAG_DECLARED_NAMES,
            ..crate::gc::TEST_STRING_META
        };
        // SAFETY: The record is valid and its name data holds the encoded names.
        let names = unsafe { declared(&meta) }.expect("the record carries names");
        (names.simple.to_owned(), names.canonical.map(str::to_owned))
    }

    #[test]
    fn encoded_names_read_back() {
        assert_eq!(
            declared_in("p/A$B$C", "C", Some("p.A.B.C")),
            ("C".to_owned(), Some("p.A.B.C".to_owned()))
        );
        assert_eq!(declared_in("p/A$1", "", None), (String::new(), None));
        assert_eq!(
            declared_in("A$b$$", "$", Some("A.b.$")),
            ("$".to_owned(), Some("A.b.$".to_owned()))
        );
    }

    fn simple_of(name: &'static str, flags: u32) -> &'static str {
        let meta = ClassMeta {
            name_ptr: name.as_ptr(),
            name_len: name.len(),
            flags,
            ..crate::gc::TEST_STRING_META
        };
        // SAFETY: The record is valid and its name is static.
        unsafe { simple(&meta) }
    }

    #[test]
    fn the_end_of_a_binary_name_is_the_simple_name_its_flags_say() {
        for (binary, expected) in [("p/A$B$C", "C"), ("p/A$1Local", "Local"), ("p/A$1", "")] {
            let flags = tail_flags(binary, expected).expect("the name is the end");
            assert_eq!(simple_of(binary, flags), expected);
        }
        assert_eq!(simple_of("p/q/Top$Level", 0), "Top$Level");
        assert_eq!(simple_of("Top", 0), "Top");
    }

    #[test]
    fn a_name_that_is_not_the_end_or_is_too_long_has_no_tail_flags() {
        assert_eq!(tail_flags("p/A$B", "C"), None);
        let long = "n".repeat(255);
        assert_eq!(tail_flags(&long, &long), None);
        assert!(tail_flags(&long, &long[1..]).is_some());
    }

    #[test]
    fn a_record_without_the_flag_carries_no_names() {
        let meta = ClassMeta {
            flags: 0,
            ..crate::gc::TEST_STRING_META
        };
        // SAFETY: The record is valid.
        assert!(unsafe { declared(&meta) }.is_none());
    }
}
