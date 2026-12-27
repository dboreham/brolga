//! What the runtime writes into Java objects and static fields outside compiled code, and the
//! classes whose objects it creates without running a constructor. The compiler reads these
//! lists and holds no copy: its layout checks them, and the optimizer proves no fact about a
//! field or class they name that such a write would break. Debug builds assert that every such
//! write and allocation in the runtime is listed, so a new one cannot make a proof wrong
//! unnoticed. What is checked:
//!
//! - A field write goes through [`write_field`], which asserts that a listed field of the
//!   object's class or a superclass sits at the offset and has the written type's size.
//! - Tests read the runtime's sources, so that a pointer into an object leads to a payload or to
//!   [`write_field`], and only the system streams hand over a static field's address to write.
//!   They catch the forms the runtime uses, not every way to compute an address. A write
//!   through a `#[repr(C)]` struct laid over an object passes them.
//! - The class of an object the runtime allocates on its own is a `RuntimeClassMetas` slot, and
//!   a test requires [`RUNTIME_CLASSES`] to name every slot. The one allocation whose class
//!   arrives as an argument, an exception thrown by [`crate::throw_vm_error`], is asserted by
//!   [`debug_assert_runtime_class`].
//!
//! Allocations a Java program asks for (`new`, array creation, `Array.newInstance`) take their
//! class from the program. `jrt_object_clone` copies every field of an object whose constructor
//! has run, so the copy holds only values that object already held.

use std::{mem::offset_of, slice};

use crate::gc::{
    ClassMeta, JrtObjectHeader, REFERENCE_REFERENT_OFFSET, RuntimeClassMetas,
    THROWABLE_BACKTRACE_OFFSET, THROWABLE_CAUSE_OFFSET, THROWABLE_CAUSE_SET_OFFSET,
    THROWABLE_DETAIL_MSG_OFFSET, THROWABLE_STACK_TRACE_DISABLED_OFFSET,
    THROWABLE_STACK_TRACE_OFFSET, THROWABLE_SUPPRESSED_OFFSET,
    THROWABLE_SUPPRESSION_DISABLED_OFFSET, runtime_class_meta,
};

/// The types whose objects the runtime creates, each with the `RuntimeClassMetas` field that
/// holds its `ClassMeta`, and `Cloneable`, which `Object.clone()` tests for.
pub const RUNTIME_CLASSES: &[(&str, usize)] = &[
    ("java/lang/String", offset_of!(RuntimeClassMetas, string)),
    (
        "java/lang/StringIndexOutOfBoundsException",
        offset_of!(RuntimeClassMetas, sioobe),
    ),
    (
        "java/lang/NumberFormatException",
        offset_of!(RuntimeClassMetas, nfe),
    ),
    (
        "java/lang/OutOfMemoryError",
        offset_of!(RuntimeClassMetas, oom),
    ),
    (
        "java/lang/StackOverflowError",
        offset_of!(RuntimeClassMetas, soe),
    ),
    (
        "java/lang/NullPointerException",
        offset_of!(RuntimeClassMetas, npe),
    ),
    (
        "java/lang/ArrayIndexOutOfBoundsException",
        offset_of!(RuntimeClassMetas, aioobe),
    ),
    (
        "java/lang/ClassCastException",
        offset_of!(RuntimeClassMetas, cce),
    ),
    (
        "java/lang/ArithmeticException",
        offset_of!(RuntimeClassMetas, ae),
    ),
    (
        "java/lang/NegativeArraySizeException",
        offset_of!(RuntimeClassMetas, nase),
    ),
    (
        "java/lang/IllegalArgumentException",
        offset_of!(RuntimeClassMetas, iae),
    ),
    (
        "java/lang/IllegalStateException",
        offset_of!(RuntimeClassMetas, ise),
    ),
    (
        "java/lang/ArrayStoreException",
        offset_of!(RuntimeClassMetas, ase),
    ),
    (
        "[Ljava/lang/Throwable;",
        offset_of!(RuntimeClassMetas, throwable_array),
    ),
    (
        "java/lang/CloneNotSupportedException",
        offset_of!(RuntimeClassMetas, cnse),
    ),
    (
        "java/lang/Cloneable",
        offset_of!(RuntimeClassMetas, cloneable),
    ),
    ("[J", offset_of!(RuntimeClassMetas, long_array)),
    ("[C", offset_of!(RuntimeClassMetas, char_array)),
    (
        "java/lang/IncompatibleClassChangeError",
        offset_of!(RuntimeClassMetas, icce),
    ),
    (
        "java/lang/IllegalAccessError",
        offset_of!(RuntimeClassMetas, illegal_access),
    ),
];

/// An instance field the runtime writes, at the offset it writes it.
#[derive(Debug, Clone, Copy)]
pub struct RuntimeField {
    pub class: &'static str,
    pub name: &'static str,
    pub descriptor: &'static str,
    pub offset: usize,
}

/// Every instance field the runtime writes.
pub const RUNTIME_WRITTEN_FIELDS: &[RuntimeField] = &[
    throwable(
        "detailMessage",
        "Ljava/lang/String;",
        THROWABLE_DETAIL_MSG_OFFSET,
    ),
    throwable("cause", "Ljava/lang/Throwable;", THROWABLE_CAUSE_OFFSET),
    throwable(
        "suppressedExceptions",
        "[Ljava/lang/Throwable;",
        THROWABLE_SUPPRESSED_OFFSET,
    ),
    throwable(
        "suppressionDisabled",
        "I",
        THROWABLE_SUPPRESSION_DISABLED_OFFSET,
    ),
    throwable("backtrace", "[J", THROWABLE_BACKTRACE_OFFSET),
    throwable(
        "stackTrace",
        "[Ljava/lang/StackTraceElement;",
        THROWABLE_STACK_TRACE_OFFSET,
    ),
    throwable(
        "stackTraceDisabled",
        "I",
        THROWABLE_STACK_TRACE_DISABLED_OFFSET,
    ),
    throwable("causeSet", "I", THROWABLE_CAUSE_SET_OFFSET),
    RuntimeField {
        class: "java/lang/ref/Reference",
        name: "referent",
        descriptor: "Ljava/lang/Object;",
        offset: REFERENCE_REFERENT_OFFSET,
    },
];

const fn throwable(name: &'static str, descriptor: &'static str, offset: usize) -> RuntimeField {
    RuntimeField {
        class: "java/lang/Throwable",
        name,
        descriptor,
        offset,
    }
}

/// `System`'s static fields the runtime writes for `setIn`, `setOut` and `setErr`, in the order
/// `jrt_init_system_streams` takes their addresses.
pub const SYSTEM_STREAM_FIELDS: [(&str, &str); 3] = [
    ("in", "Ljava/io/InputStream;"),
    ("out", "Ljava/io/PrintStream;"),
    ("err", "Ljava/io/PrintStream;"),
];

/// The bytes a field with `descriptor` takes in an object.
fn descriptor_size(descriptor: &str) -> usize {
    match descriptor.as_bytes()[0] {
        b'I' => size_of::<i32>(),
        b'J' => size_of::<i64>(),
        b'L' | b'[' => size_of::<*mut JrtObjectHeader>(),
        other => panic!("RUNTIME_WRITTEN_FIELDS lists descriptor {descriptor} ({other})"),
    }
}

/// Writes `value` to the field at `offset` of `obj`.
///
/// # Safety
/// `obj` must be a live object whose class has a field of type `T` at `offset`.
pub(crate) unsafe fn write_field<T>(obj: *mut JrtObjectHeader, offset: usize, value: T) {
    if cfg!(debug_assertions) {
        // SAFETY: The caller guarantees `obj` is a live object, so its class chain is valid.
        let listed = unsafe { is_listed(obj, offset, size_of::<T>()) };
        assert!(
            listed,
            "the runtime writes {} bytes at offset {offset} that RUNTIME_WRITTEN_FIELDS does not \
             list for the object's class or a superclass",
            size_of::<T>()
        );
    }
    // SAFETY: The caller guarantees a field of type `T` at `offset` of the live object `obj`.
    unsafe { (obj as *mut u8).add(offset).cast::<T>().write(value) };
}

/// Whether `RUNTIME_WRITTEN_FIELDS` lists a field of `size` bytes at `offset` of `obj`'s class or
/// a superclass.
///
/// # Safety
/// `obj` must be a live object.
unsafe fn is_listed(obj: *mut JrtObjectHeader, offset: usize, size: usize) -> bool {
    // SAFETY: A live object's `class_meta` is null or a valid class, as is each `super_meta`.
    let mut meta = unsafe { (*obj).class_meta };
    while !meta.is_null() {
        // SAFETY: `meta` is a valid class whose name is `name_len` bytes at `name_ptr`.
        let name = unsafe { slice::from_raw_parts((*meta).name_ptr, (*meta).name_len) };
        if RUNTIME_WRITTEN_FIELDS.iter().any(|f| {
            f.offset == offset
                && f.class.as_bytes() == name
                && descriptor_size(f.descriptor) == size
        }) {
            return true;
        }
        // SAFETY: `meta` is a valid class.
        meta = unsafe { (*meta).super_meta };
    }
    false
}

/// Asserts in debug builds that the runtime may create objects of `meta`'s class without a
/// constructor: that `meta` fills a `RuntimeClassMetas` slot `RUNTIME_CLASSES` names.
pub(crate) fn debug_assert_runtime_class(meta: *const ClassMeta) {
    if cfg!(debug_assertions) {
        let listed = RUNTIME_CLASSES.iter().any(|&(_, slot)| {
            runtime_class_meta(|metas| {
                let base = (metas as *const RuntimeClassMetas).cast::<u8>();
                // SAFETY: Every `RUNTIME_CLASSES` slot is the offset of a `*const ClassMeta`
                // field of `RuntimeClassMetas`.
                unsafe { base.add(slot).cast::<*const ClassMeta>().read() }
            }) == meta
        });
        assert!(
            listed,
            "the runtime allocates a class RUNTIME_CLASSES does not list"
        );
    }
}

#[cfg(test)]
mod tests {
    use std::{path::Path, ptr};

    use super::*;

    /// Every runtime allocation takes its class from a `RuntimeClassMetas` slot, so naming every
    /// slot once covers every class the runtime creates without a constructor.
    #[test]
    fn runtime_classes_name_every_slot_once() {
        let slot = size_of::<*const ClassMeta>();
        let mut named: Vec<usize> = RUNTIME_CLASSES.iter().map(|&(_, at)| at).collect();
        named.sort_unstable();
        let every: Vec<usize> = (0..size_of::<RuntimeClassMetas>() / slot)
            .map(|i| i * slot)
            .collect();
        assert_eq!(named, every);
    }

    /// A class record named `name` with superclass `super_meta`, for the write checks.
    const fn class(name: &'static str, super_meta: *const ClassMeta) -> ClassMeta {
        ClassMeta {
            name_ptr: name.as_ptr(),
            name_len: name.len(),
            instance_size: 128,
            flags: 0,
            elem_size: 0,
            ref_field_count: 0,
            ref_offsets: ptr::null(),
            super_meta,
            vtable_len: 0,
            itable_len: 0,
            vtable: ptr::null(),
            itable: ptr::null(),
            euler_in: 0,
            euler_out: 0,
            component_meta: ptr::null(),
            elem_euler_in: 0,
            elem_euler_out: 0,
        }
    }

    /// 128 bytes whose header names a class. The header is pointer-typed so the class pointer
    /// keeps its provenance.
    #[repr(C)]
    struct TestObject {
        meta: *const ClassMeta,
        words: [u64; 15],
    }

    impl TestObject {
        fn of(meta: &ClassMeta) -> Self {
            TestObject {
                meta: ptr::from_ref(meta),
                words: [0; 15],
            }
        }

        fn header(&mut self) -> *mut JrtObjectHeader {
            ptr::from_mut(self).cast()
        }
    }

    fn detail_offset() -> usize {
        RUNTIME_WRITTEN_FIELDS
            .iter()
            .find(|f| f.name == "detailMessage")
            .unwrap()
            .offset
    }

    #[test]
    #[cfg(debug_assertions)]
    #[should_panic(expected = "RUNTIME_WRITTEN_FIELDS does not list")]
    fn an_unlisted_offset_panics() {
        let throwable = class("java/lang/Throwable", ptr::null());
        let mut object = TestObject::of(&throwable);
        // The header's offset is never a field's. The check panics before the write.
        // SAFETY: `object` holds 128 aligned bytes.
        unsafe { write_field(object.header(), 0, 1u64) };
    }

    #[test]
    #[cfg(debug_assertions)]
    #[should_panic(expected = "RUNTIME_WRITTEN_FIELDS does not list")]
    fn a_listed_offset_on_another_class_panics() {
        let object_class = class("java/lang/Object", ptr::null());
        let other = class("Other", &object_class);
        let mut object = TestObject::of(&other);
        // SAFETY: `object` holds 128 aligned bytes, past every Throwable field offset.
        unsafe { write_field(object.header(), detail_offset(), 7u64) };
    }

    #[test]
    #[cfg(debug_assertions)]
    #[should_panic(expected = "writes 8 bytes at offset")]
    fn a_write_wider_than_the_field_panics() {
        let throwable = class("java/lang/Throwable", ptr::null());
        let mut object = TestObject::of(&throwable);
        let int_field = RUNTIME_WRITTEN_FIELDS
            .iter()
            .find(|f| f.descriptor == "I")
            .unwrap()
            .offset;
        // SAFETY: `object` holds 128 aligned bytes, past every Throwable field offset.
        unsafe { write_field(object.header(), int_field, 1u64) };
    }

    #[test]
    #[cfg(debug_assertions)]
    #[should_panic(expected = "writes 4 bytes at offset")]
    fn a_write_narrower_than_the_field_panics() {
        let throwable = class("java/lang/Throwable", ptr::null());
        let mut object = TestObject::of(&throwable);
        // SAFETY: `object` holds 128 aligned bytes, past every Throwable field offset.
        unsafe { write_field(object.header(), detail_offset(), 1i32) };
    }

    #[test]
    fn every_listed_field_has_a_known_size() {
        for f in RUNTIME_WRITTEN_FIELDS {
            assert!(descriptor_size(f.descriptor) <= 8, "{}", f.name);
        }
    }

    #[test]
    #[cfg(debug_assertions)]
    #[should_panic(expected = "RUNTIME_CLASSES does not list")]
    fn allocating_an_unlisted_class_panics() {
        let unlisted = class("Unlisted", ptr::null());
        debug_assert_runtime_class(&unlisted);
    }

    /// What a build without tests compiles of `source`, a file of the runtime, as trimmed
    /// lines with comments left out, and the names of the modules it declares in other files
    /// for tests alone.
    fn production_lines(source: &str) -> (Vec<&str>, Vec<&str>) {
        let (mut production, mut test_modules) = (Vec::new(), Vec::new());
        let mut lines = source.lines();
        while let Some(mut line) = lines.next() {
            if line.trim() == "#[cfg(test)]" {
                // The item the attribute is on, past any further attributes.
                let Some(item) = lines.by_ref().find(|l| !l.trim_start().starts_with("#[")) else {
                    break;
                };
                let declaration = item.trim_start();
                let declaration = declaration
                    .strip_prefix("pub(crate) ")
                    .or_else(|| declaration.strip_prefix("pub "))
                    .unwrap_or(declaration);
                let Some(module) = declaration.strip_prefix("mod ") else {
                    // Another item. Its lines are scanned, which can only report too much.
                    production.push(item.trim());
                    continue;
                };
                if let Some(name) = module.strip_suffix(';') {
                    test_modules.push(name);
                } else if module.ends_with('{') {
                    // `cargo fmt` puts the closing brace at the indent of `mod`.
                    let indent = &item[..item.len() - item.trim_start().len()];
                    let close = format!("{indent}}}");
                    lines
                        .by_ref()
                        .find(|l| *l == close)
                        .expect("an inline module closes");
                }
                continue;
            }
            line = line.trim();
            if !line.starts_with("//") {
                production.push(line);
            }
        }
        (production, test_modules)
    }

    /// Calls `line` with the file, relative to `src`, and the text of each line of the
    /// runtime's sources that a build without tests compiles.
    fn for_each_source_line(line: &mut impl FnMut(&str, &str)) {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("src");
        let mut folders = vec![root.clone()];
        let mut files = Vec::new();
        while let Some(folder) = folders.pop() {
            for entry in std::fs::read_dir(folder).expect("read the sources") {
                let path = entry.expect("a source").path();
                if path.is_dir() {
                    folders.push(path);
                } else if path.extension().is_some_and(|e| e == "rs") {
                    let text = std::fs::read_to_string(&path).expect("read a source");
                    files.push((path, text));
                }
            }
        }
        files.sort();
        let mut test_modules = Vec::new();
        for (path, text) in &files {
            let folder = if path.ends_with("mod.rs") || path.ends_with("lib.rs") {
                path.parent().expect("a source has a folder").to_owned()
            } else {
                path.with_extension("")
            };
            test_modules.extend(
                production_lines(text)
                    .1
                    .iter()
                    .map(|name| folder.join(name)),
            );
        }
        for (path, text) in &files {
            // A test module is `name.rs` or `name/mod.rs`, and its own modules are in `name/`.
            let stem = path.with_extension("");
            if test_modules.iter().any(|module| stem.starts_with(module)) {
                continue;
            }
            let name = path.strip_prefix(&root).expect("a source is under `src`");
            let name = name.to_string_lossy();
            for source in production_lines(text).0 {
                line(&name, source);
            }
        }
    }

    #[test]
    fn the_source_scan_skips_test_modules_and_reads_on_after_them() {
        let source = concat!(
            "fn before() {}\n",
            "#[cfg(test)]\n",
            "mod check;\n",
            "// A comment.\n",
            "fn after_a_declaration() {}\n",
            "mod outer {\n",
            "    #[cfg(test)]\n",
            "    #[allow(dead_code)]\n",
            "    pub(crate) mod inline {\n",
            "        fn in_a_test() {}\n",
            "    }\n",
            "    fn after_an_inline_module() {}\n",
            "}\n",
            "#[cfg(test)]\n",
            "fn helper() {}\n",
        );
        let (production, test_modules) = production_lines(source);
        assert_eq!(test_modules, ["check"]);
        assert_eq!(
            production,
            [
                "fn before() {}",
                "fn after_a_declaration() {}",
                "mod outer {",
                "fn after_an_inline_module() {}",
                "}",
                "fn helper() {}",
            ]
        );
    }

    /// The compiler proves facts about fields from the stores it sees, so every field the
    /// runtime writes has to be listed, which [`write_field`] asserts. A raw write would slip
    /// past it, so a pointer into an object may only lead to a payload.
    #[test]
    #[cfg_attr(miri, ignore = "reads the sources")]
    fn a_pointer_into_an_object_leads_to_a_payload_or_to_write_field() {
        const PAYLOADS: [&str; 4] = [
            "ARRAY_PAYLOAD_OFFSET",
            "STRING_PAYLOAD_OFFSET",
            "GC_HEADER_SIZE",
            "LARGE_PREFIX_SIZE",
        ];
        const OTHERS: [(&str, &str); 3] = [
            // `write_field` itself.
            (
                "runtime_writes.rs",
                "unsafe { (obj as *mut u8).add(offset).cast::<T>().write(value) };",
            ),
            // `Object.clone()` copies every field of an object of the same class.
            ("lib.rs", "(copy as *mut u8).add(header),"),
            // The last word of a new string, which holds no field.
            (
                "gc.rs",
                "unsafe { obj.cast::<u64>().add(words - 1).write(0) };",
            ),
        ];
        let mut unknown = Vec::new();
        let mut seen = [false; OTHERS.len()];
        for_each_source_line(&mut |file, line| {
            let offsets_a_cast = [".add(", ".offset(", ".byte_add("].iter().any(|step| {
                line.match_indices(step).any(|(at, _)| {
                    let before = &line[..at];
                    before.contains("as *mut ") || before.contains("cast")
                })
            });
            if !offsets_a_cast || PAYLOADS.iter().any(|p| line.contains(p)) {
                return;
            }
            match OTHERS.iter().position(|&other| other == (file, line)) {
                Some(i) => seen[i] = true,
                None => unknown.push(format!("{file}: {line}")),
            }
        });
        assert!(
            unknown.is_empty(),
            "write a Java field through `write_field`, or list here what else this reaches: \
             {unknown:#?}"
        );
        assert_eq!(
            seen,
            [true; OTHERS.len()],
            "an exception no source line matches"
        );
    }

    /// The runtime can write a static field only through an address compiled code hands it.
    #[test]
    #[cfg_attr(miri, ignore = "reads the sources")]
    fn only_the_system_streams_hand_the_runtime_a_static_field_to_write() {
        const KNOWN: [(&str, &str); 7] = [
            // `jrt_init_system_streams` takes the fields `SYSTEM_STREAM_FIELDS` names.
            ("stdio.rs", "type StaticSlot = *mut *mut JrtObjectHeader;"),
            ("stdio.rs", "input: StaticSlot,"),
            ("stdio.rs", "output: StaticSlot,"),
            ("stdio.rs", "error: StaticSlot,"),
            // The collector reads roots and writes none.
            ("gc.rs", "pub slots: *mut *mut JrtObjectHeader,"),
            ("gc.rs", "slots_ptr: *mut *mut JrtObjectHeader,"),
            (
                "gc.rs",
                "pub unsafe extern \"C\" fn jrt_gc_register_global_root(slot: *mut *mut \
                 JrtObjectHeader) {",
            ),
        ];
        let mut found = Vec::new();
        for_each_source_line(&mut |file, line| {
            if line.contains("StaticSlot") || line.contains(": *mut *mut JrtObjectHeader") {
                found.push((file.to_owned(), line.to_owned()));
            }
        });
        for (file, line) in &found {
            assert!(
                KNOWN.contains(&(file.as_str(), line.as_str())),
                "{file}: a new way to write a static field, which `SYSTEM_STREAM_FIELDS` or \
                 another list has to name: {line}"
            );
        }
        assert_eq!(found.len(), KNOWN.len(), "{found:#?}");
    }

    #[test]
    fn a_listed_write_on_a_subclass_lands_at_its_offset() {
        let throwable = class("java/lang/Throwable", ptr::null());
        let error = class("MyError", &throwable);
        let mut object = TestObject::of(&error);
        let offset = detail_offset();
        // SAFETY: `object` holds 128 aligned bytes, past every Throwable field offset.
        unsafe { write_field(object.header(), offset, 7u64) };
        assert_eq!(object.words[offset / 8 - 1], 7);
    }
}
