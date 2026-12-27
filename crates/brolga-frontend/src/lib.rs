//! Bytecode frontend lifting Java 25 class files into the high-level `java` dialect.

mod access;
mod bootstrap_check;
pub mod bundles;
mod class_version;
pub mod descriptor;
pub mod enum_shape;
pub mod facts;
pub mod finding;
pub mod format_calls;
pub mod frames;
pub mod generic_signature;
mod glue_references;
pub mod handles;
pub mod hierarchy;
pub mod index;
pub mod indy;
pub mod java_dialect;
mod lambda_check;
mod launch;
pub mod lifter;
pub mod linkage;
pub mod locking;
pub mod logging_format;
pub mod message_format;
pub mod null_messages;
pub mod regex_calls;
pub mod resolve;
pub mod services;
pub mod shown_names;
pub mod spliterator_streams;
pub mod subtypes;
mod unique_attributes;

use pliron::context::Context;
use ristretto_classfile::ClassFile;
use thiserror::Error;

use class_version::parse_program_class;
pub use class_version::{MAX_CLASS_FILE_MAJOR, java_release, newer_class_finding};
pub use facts::{ClassFacts, Enclosing, MethodName, StaticValue};
pub use finding::{
    BootstrapMismatch, BytecodeSite, CallKind, CheckedClassInfo, CheckedMethodInfo, ConcatPart,
    ConstantKind, EnumLabelDefect, Finding, FindingCategory, FindingKind, FindingLocation,
    ImplementationMismatch, LambdaPart, LoadFailure, MethodHandleKind, MethodId, MissingSupertype,
    ProvidesRemedy, SupertypeEdge, UnloadableSuperclass, UnusableReason, WrongSupertype,
    is_jdk_class,
};
pub use frames::{
    ChainId, Frame, FrameChains, LIBRARY_PACKAGES, MessageId, MethodIdx, OpFrames,
    RUNTIME_GLUE_PACKAGE, is_library_class,
};
pub use handles::check_planned_code;
pub use hierarchy::{
    CLASS_NAMES_HELPER, CLASS_REFLECT_INTERFACES, ClassInfo, ClassOrigin, DeclaredNames, EnumInfo,
    FieldInfo, MethodInfo, Nesting, NullnessMetadata, ProgramMetadata, SIGNATURES_HELPER,
    Visibility,
};
pub use index::{IndexError, IndexedLibrary, LibraryClasses};
pub use lifter::{
    BodyLifter, ConcreteMethods, DeclaredCatchHandler, KnownFacts, LiftFailure, LiftedProgram,
    lift_program, lift_program_for_check, lift_program_lazily,
};
pub use linkage::{EmptySlot, SlotError};
pub use null_messages::{NullAction, NullMessage, NullSource};
pub use resolve::{ResolvedField, ResolvedMethod};
pub use shown_names::shown_name;

#[derive(Debug, Error)]
pub enum FrontendError {
    #[error("failed to parse class file: {0}")]
    ClassFile(#[from] ristretto_classfile::Error),
    #[error(
        "class `{0}` has no `main` to launch: it needs a `void main(String[])` or a `void main()` \
         that is not private, declared or inherited"
    )]
    MissingMain(String),
    #[error("class `{0}` is abstract, so its `main` has no object to run on; make `main` static")]
    AbstractMain(String),
    #[error(
        "class `{0}` has no non-private constructor without parameters, which launching its \
         instance `main` needs"
    )]
    NoMainConstructor(String),
    #[error("no class `{0}` on the class path; --main takes a full name such as com.example.Main")]
    MissingMainClass(String),
    #[error("method `{0}` has no Code attribute")]
    MissingCode(String),
    #[error("unsupported method or field descriptor: {0}")]
    UnsupportedDescriptor(String),
    #[error("operand stack underflow while lifting `{0}`")]
    StackUnderflow(String),
    #[error("generated java dialect IR failed verification: {0}")]
    Verification(String),
    #[error("{0}")]
    Unsupported(Box<Finding>),
    #[error("`{place}` has {defect}, and a JVM does not load such a class")]
    DamagedClass { place: String, defect: String },
    #[error("code offset {0} is not the start of an instruction")]
    CodeOffset(i64),
    #[error("{0}")]
    Library(#[from] index::IndexError),
}

/// Parses a single `.class` binary as a one-class program whose method bodies are lifted on
/// demand (see [`lift_program_lazily`]).
pub fn lift_class_bytes<'c>(
    ctx: &mut Context,
    bytes: &'c [u8],
) -> Result<LiftedProgram<'c>, FrontendError> {
    let class_file = parse_program_class(bytes)?;
    let entry_class = class_file.class_name()?.to_rust_string();
    lift_program_lazily(
        ctx,
        None,
        vec![class_file],
        KnownFacts::default(),
        &entry_class,
    )
}

/// Whether `bytes` parse as a class file; the error says why not.
pub fn check_class_bytes(bytes: &[u8]) -> Result<(), FrontendError> {
    ClassFile::from_slice(bytes)?;
    Ok(())
}

/// Parses multiple `.class` binaries into a closed-world `LiftedProgram` whose method bodies are
/// lifted on demand (see [`lift_program_lazily`]).
pub fn lift_program_bytes<'c>(
    ctx: &mut Context,
    class_binaries: &'c [Vec<u8>],
    entry_class: &str,
) -> Result<LiftedProgram<'c>, FrontendError> {
    lift_program_with_library(
        ctx,
        None,
        class_binaries,
        KnownFacts::default(),
        entry_class,
    )
}

/// [`lift_program_bytes`] after the classes of an indexed `library`, which come before
/// `class_binaries` in class path order.
pub fn lift_program_with_library<'c>(
    ctx: &mut Context,
    library: Option<IndexedLibrary<'c>>,
    class_binaries: &'c [Vec<u8>],
    known: KnownFacts,
    entry_class: &str,
) -> Result<LiftedProgram<'c>, FrontendError> {
    let mut class_files = Vec::with_capacity(class_binaries.len());
    for bytes in class_binaries {
        class_files.push(parse_program_class(bytes)?);
    }
    lift_program_lazily(ctx, library, class_files, known, entry_class)
}

/// Parses multiple `.class` binaries and lifts every concrete method in check mode, collecting
/// frontend findings without requiring an entry `main` method.
pub fn lift_program_bytes_for_check<'c>(
    ctx: &mut Context,
    class_binaries: &'c [Vec<u8>],
) -> Result<LiftedProgram<'c>, FrontendError> {
    let mut class_files = Vec::with_capacity(class_binaries.len());
    for bytes in class_binaries {
        class_files.push(parse_program_class(bytes)?);
    }
    lift_program_for_check(ctx, class_files, KnownFacts::default())
}

/// Parses program and explicit `jstdlib` `.class` binaries for check mode and lifts them.
/// Without `entry_class`, every concrete method is lifted. With it, that class must define
/// `main`, and no body is lifted: reachability analysis lifts each method it reaches, as a
/// compile does.
pub fn lift_program_bytes_for_check_with_stdlib<'c>(
    ctx: &mut Context,
    program_binaries: &'c [Vec<u8>],
    known: KnownFacts,
    stdlib_binaries: &'c [Vec<u8>],
    entry_class: Option<&str>,
) -> Result<LiftedProgram<'c>, FrontendError> {
    let mut program = Vec::with_capacity(program_binaries.len());
    for bytes in program_binaries {
        program.push(parse_program_class(bytes)?);
    }
    // A generated class replaces the library class of its name.
    let mut replaced = Vec::new();
    for cf in &program {
        let name = cf.class_name()?.to_rust_string();
        if lifter::REPLACEABLE.contains(&name.as_str()) {
            replaced.push(name);
        }
    }
    let mut class_files = Vec::with_capacity(program_binaries.len() + stdlib_binaries.len());
    for bytes in stdlib_binaries {
        let cf = ClassFile::from_slice(bytes)?;
        if !replaced.is_empty() && replaced.contains(&cf.class_name()?.to_rust_string()) {
            continue;
        }
        class_files.push(cf);
    }
    let passed_library = class_files.len();
    class_files.extend(program);
    let known = known.after(passed_library);
    let mut lifted = match entry_class {
        Some(entry_class) => lift_program_lazily(ctx, None, class_files, known, entry_class)?,
        None => lift_program_for_check(ctx, class_files, known)?,
    };
    lifted.passed_library = passed_library;
    Ok(lifted)
}

/// Produces a deterministic ASCII symbol name for a JVM method.
pub fn mangle_method_symbol(owner: &str, name: &str, descriptor: &str) -> String {
    mangle_symbol("jm_", owner, name, descriptor)
}

/// Produces a deterministic ASCII symbol name for the stub of an empty table entry of `class`
/// (see [`linkage`]). `tag` tells apart the stubs of one method, which differ in what they throw.
pub fn mangle_empty_slot_symbol(class: &str, name: &str, descriptor: &str, tag: &str) -> String {
    let mut out = mangle_symbol("je_", class, name, descriptor);
    out.push_str("__");
    push_symbol_part(&mut out, tag);
    out
}

/// Whether `symbol` was made by [`mangle_empty_slot_symbol`]. No other symbol starts `je_`.
pub fn is_empty_slot_symbol(symbol: &str) -> bool {
    symbol.starts_with("je_")
}

/// Whether `symbol`, made by [`mangle_method_symbol`], names a constructor. Only `<init>` encodes to
/// a name part that starts with an escaped `<`.
pub fn is_constructor_symbol(symbol: &str) -> bool {
    symbol.contains(&format!("__{}__", encode_symbol_part("<init>")))
}

/// Produces a deterministic ASCII symbol name for a JVM static field.
pub fn mangle_field_symbol(owner: &str, name: &str, descriptor: &str) -> String {
    mangle_symbol("jf_", owner, name, descriptor)
}

/// Produces a deterministic ASCII symbol name for a class's runtime `ClassMeta` record.
pub fn mangle_class_meta_symbol(class_name: &str) -> String {
    format!("jmeta_{}", encode_symbol_part(class_name))
}

/// `prefix`, then the three parts encoded and joined by `__`.
fn mangle_symbol(prefix: &str, owner: &str, name: &str, descriptor: &str) -> String {
    let parts = owner.len() + name.len() + descriptor.len();
    let mut out = String::with_capacity(prefix.len() + 4 + 2 * parts);
    out.push_str(prefix);
    push_symbol_part(&mut out, owner);
    out.push_str("__");
    push_symbol_part(&mut out, name);
    out.push_str("__");
    push_symbol_part(&mut out, descriptor);
    out
}

fn encode_symbol_part(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    push_symbol_part(&mut out, input);
    out
}

/// Appends `input` to `out`, keeping ASCII letters and digits, writing `/` as `_` and every other
/// byte as `_` and two lowercase hex digits.
fn push_symbol_part(out: &mut String, input: &str) {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    for b in input.bytes() {
        match b {
            b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' => out.push(char::from(b)),
            b'/' => out.push('_'),
            _ => {
                out.push('_');
                out.push(char::from(HEX[usize::from(b >> 4)]));
                out.push(char::from(HEX[usize::from(b & 0xf)]));
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The encoding symbols have always used: `_xx` through `format!` for each escaped byte.
    fn reference_encoding(input: &str) -> String {
        let mut out = String::new();
        for b in input.bytes() {
            match b {
                b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' => out.push(char::from(b)),
                b'/' => out.push('_'),
                _ => out.push_str(&format!("_{b:02x}")),
            }
        }
        out
    }

    #[test]
    fn symbol_encoding_matches_the_reference_for_every_char() {
        for c in (0..=0x10FFFF).filter_map(char::from_u32) {
            let input = format!("a{c}/{c}");
            assert_eq!(
                encode_symbol_part(&input),
                reference_encoding(&input),
                "{c:?}"
            );
        }
    }

    #[test]
    fn mangled_symbols_join_encoded_parts() {
        let (owner, name, descriptor) =
            ("java/util/Map$Entry", "<init>", "([ILjava/lang/Object;)V");
        let parts = [owner, name, descriptor].map(reference_encoding).join("__");
        assert_eq!(
            mangle_method_symbol(owner, name, descriptor),
            format!("jm_{parts}")
        );
        assert_eq!(
            mangle_field_symbol(owner, name, descriptor),
            format!("jf_{parts}")
        );
    }
}
