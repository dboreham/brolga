//! The library index: the [`ClassFacts`] of every class in a built standard library folder,
//! with each class file's path, size and content hash. The library build writes it beside the
//! class files, so the index and the classes are one artifact. A compile decodes it in one pass
//! and opens a class file only for a class it reaches, checking that file against its record.
//!
//! Layout, all integers unsigned LEB128 unless noted:
//! - [`MAGIC`], then [`COMPILER_KEY`] and the library's content key, 32 bytes each.
//! - The record count, then per class: relative path, size, the first [`HASH_BYTES`] bytes of
//!   the file's SHA-256, then its facts.
//!
//! Strings are a length and UTF-8 bytes, lists a count and items, options a 0 or 1 byte and
//! the value. The compiler key covers this file, so a change to the layout makes every index
//! written before it stale; there is no separate format version to bump.

use std::cell::OnceCell;
use std::fmt;
use std::fs;
use std::io;
use std::path::{Component, Path, PathBuf};

use ristretto_classfile::{ClassFile, ReferenceKind};
use sha2::{Digest, Sha256};

use crate::{
    descriptor::{JvmType, MethodSignature},
    enum_shape::StoreElsewhere,
    facts::{ClassFacts, Enclosing, MethodName, StaticValue},
    finding::{BytecodeSite, EnumLabelDefect, MethodId},
    hierarchy::{
        ClassInfo, ClassOrigin, DeclaredNames, EnumInfo, FieldInfo, MethodInfo, Nesting, Visibility,
    },
    indy::LambdaSite,
};

/// The index's file name inside a library folder.
pub const INDEX_FILE: &str = ".brolgac-index";

const MAGIC: [u8; 8] = *b"BRLGIDX\n";

/// A hash of the code that defines the facts and this layout (`build.rs`).
pub const COMPILER_KEY: [u8; 32] = include!(concat!(env!("OUT_DIR"), "/compiler_key.rs"));

/// How many leading bytes of a class file's SHA-256 its record keeps.
pub const HASH_BYTES: usize = 8;

/// A class file the index describes.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct IndexedFile {
    /// The path below the library folder, with `/` separators. A decoded one is relative and
    /// has no `..`.
    pub path: String,
    pub size: u64,
    pub hash: [u8; HASH_BYTES],
}

/// The class files of an indexed library folder, read on demand.
#[derive(Debug)]
pub struct LibraryFiles {
    folder: PathBuf,
    /// One per class, in class path order.
    pub records: Vec<IndexedFile>,
}

/// A decoded library index.
#[derive(Debug)]
pub struct LibraryIndex {
    pub files: LibraryFiles,
    /// Aligned with `files.records`.
    pub facts: Vec<ClassFacts>,
}

/// Why an index or a class file it lists cannot be used. Every case stops the compile.
#[derive(Debug)]
pub enum IndexError {
    /// The folder has no index.
    Missing {
        folder: PathBuf,
    },
    /// The index was written by a compiler with another key.
    Stale {
        folder: PathBuf,
    },
    /// The index does not decode, or its records do not match its content key.
    Corrupt {
        folder: PathBuf,
    },
    /// A class file the index lists is gone.
    ClassMissing {
        folder: PathBuf,
        path: String,
    },
    /// A class file differs in size or content from its record.
    ClassChanged {
        folder: PathBuf,
        path: String,
    },
    Io {
        path: PathBuf,
        error: io::Error,
    },
}

impl fmt::Display for IndexError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        const REBUILD: &str = "rebuild the folder with --build-stdlib";
        match self {
            IndexError::Missing { folder } => write!(
                f,
                "{} has no library index ({INDEX_FILE}), so it is not a standard library \
                 folder; build one with --build-stdlib",
                folder.display()
            ),
            IndexError::Stale { folder } => write!(
                f,
                "the library index in {} was written by another build of brolgac; {REBUILD}",
                folder.display()
            ),
            IndexError::Corrupt { folder } => write!(
                f,
                "the library index in {} is damaged; {REBUILD}",
                folder.display()
            ),
            IndexError::ClassMissing { folder, path } => write!(
                f,
                "{path} is listed in the library index of {} but is missing; {REBUILD}",
                folder.display()
            ),
            IndexError::ClassChanged { folder, path } => write!(
                f,
                "{path} in {} changed after its library index was written; {REBUILD}",
                folder.display()
            ),
            IndexError::Io { path, error } => write!(f, "cannot read {}: {error}", path.display()),
        }
    }
}

impl std::error::Error for IndexError {}

/// Writes the index of `folder`, whose class files are `classes` in class path order. Every
/// class is the library build's own output, so one the frontend cannot read is a bug in the
/// library or the frontend and panics.
pub fn write_index(folder: &Path, classes: &[PathBuf]) -> io::Result<()> {
    let mut records = Vec::with_capacity(classes.len());
    let mut body = Encoder::default();
    for class in classes {
        let bytes = fs::read(class)?;
        let path = class
            .strip_prefix(folder)
            .unwrap_or_else(|_| panic!("{} is not in {}", class.display(), folder.display()))
            .to_str()
            .unwrap_or_else(|| panic!("{} is not UTF-8", class.display()))
            .to_owned();
        let cf = ClassFile::from_slice(&bytes)
            .unwrap_or_else(|e| panic!("library class {path} does not parse: {e}"));
        let facts = ClassFacts::from_class_file(&cf)
            .unwrap_or_else(|e| panic!("library class {path} has unreadable facts: {e}"));
        let record = IndexedFile {
            path,
            size: bytes.len() as u64,
            hash: file_hash(&bytes),
        };
        body.record(&record);
        body.facts(&facts);
        records.push(record);
    }
    let mut out = Vec::with_capacity(MAGIC.len() + 64 + body.0.len() + 8);
    out.extend_from_slice(&MAGIC);
    out.extend_from_slice(&COMPILER_KEY);
    out.extend_from_slice(&content_key(&records));
    let mut count = Encoder::default();
    count.len(records.len());
    out.extend_from_slice(&count.0);
    out.extend_from_slice(&body.0);
    fs::write(folder.join(INDEX_FILE), out)
}

impl LibraryIndex {
    /// Reads and decodes the index of `folder`. No class file is read.
    pub fn open(folder: &Path) -> Result<Self, IndexError> {
        let path = folder.join(INDEX_FILE);
        let bytes = fs::read(&path).map_err(|error| match error.kind() {
            io::ErrorKind::NotFound => IndexError::Missing {
                folder: folder.to_owned(),
            },
            _ => IndexError::Io { path, error },
        })?;
        let corrupt = || IndexError::Corrupt {
            folder: folder.to_owned(),
        };
        let header = MAGIC.len() + 64;
        if bytes.len() < header || bytes[..MAGIC.len()] != MAGIC {
            return Err(corrupt());
        }
        if bytes[MAGIC.len()..MAGIC.len() + 32] != COMPILER_KEY {
            return Err(IndexError::Stale {
                folder: folder.to_owned(),
            });
        }
        let (records, facts) = decode_body(&bytes[header..]).map_err(|Malformed| corrupt())?;
        if bytes[MAGIC.len() + 32..header] != content_key(&records) {
            return Err(corrupt());
        }
        Ok(LibraryIndex {
            files: LibraryFiles {
                folder: folder.to_owned(),
                records,
            },
            facts,
        })
    }
}

impl LibraryFiles {
    pub fn folder(&self) -> &Path {
        &self.folder
    }

    /// The bytes of class `index`, checked against its record.
    pub fn read(&self, index: usize) -> Result<Vec<u8>, IndexError> {
        let record = &self.records[index];
        let path = self.folder.join(&record.path);
        let bytes = fs::read(&path).map_err(|error| match error.kind() {
            io::ErrorKind::NotFound => IndexError::ClassMissing {
                folder: self.folder.clone(),
                path: record.path.clone(),
            },
            _ => IndexError::Io { path, error },
        })?;
        if bytes.len() as u64 != record.size || file_hash(&bytes) != record.hash {
            return Err(IndexError::ClassChanged {
                folder: self.folder.clone(),
                path: record.path.clone(),
            });
        }
        Ok(bytes)
    }
}

/// Whether `folder` holds an index this compiler wrote. Reads only the header.
pub fn matches_compiler(folder: &Path) -> io::Result<bool> {
    let mut header = [0; MAGIC.len() + 32];
    let read = fs::File::open(folder.join(INDEX_FILE))
        .and_then(|mut file| io::Read::read_exact(&mut file, &mut header));
    match read {
        Ok(()) => Ok(header[..MAGIC.len()] == MAGIC && header[MAGIC.len()..] == COMPILER_KEY),
        Err(error)
            if matches!(
                error.kind(),
                io::ErrorKind::NotFound | io::ErrorKind::UnexpectedEof
            ) =>
        {
            Ok(false)
        }
        Err(error) => Err(error),
    }
}

/// The classes of one or more indexed library folders, in class path order, with their facts.
pub struct IndexedLibrary<'c> {
    pub classes: &'c LibraryClasses,
    /// Aligned with the classes.
    pub facts: Vec<ClassFacts>,
}

/// The class files of one or more indexed library folders, in class path order. Each file is
/// read and checked against its record when first asked for, then kept.
pub struct LibraryClasses {
    folders: Vec<LibraryFiles>,
    /// The folder and record of each class.
    slots: Vec<(usize, usize)>,
    bytes: Vec<OnceCell<Box<[u8]>>>,
}

impl LibraryClasses {
    /// Opens the index of every folder in `folders`, in order, and returns the classes with
    /// their facts.
    pub fn open(folders: &[PathBuf]) -> Result<(Self, Vec<ClassFacts>), IndexError> {
        let mut files = Vec::with_capacity(folders.len());
        let mut slots = Vec::new();
        let mut facts = Vec::new();
        for (folder_idx, folder) in folders.iter().enumerate() {
            let index = LibraryIndex::open(folder)?;
            slots.extend((0..index.files.records.len()).map(|record| (folder_idx, record)));
            facts.extend(index.facts);
            files.push(index.files);
        }
        let bytes = slots.iter().map(|_| OnceCell::new()).collect();
        let classes = LibraryClasses {
            folders: files,
            slots,
            bytes,
        };
        Ok((classes, facts))
    }

    pub fn len(&self) -> usize {
        self.slots.len()
    }

    pub fn is_empty(&self) -> bool {
        self.slots.is_empty()
    }

    /// The bytes of class `class`, read and checked on first use.
    pub fn bytes(&self, class: usize) -> Result<&[u8], IndexError> {
        let cell = &self.bytes[class];
        if let Some(bytes) = cell.get() {
            return Ok(bytes);
        }
        let (folder, record) = self.slots[class];
        let read = self.folders[folder].read(record)?;
        Ok(cell.get_or_init(|| read.into_boxed_slice()))
    }

    /// Every class's bytes, each checked against its record.
    pub fn read_all(&self) -> Result<Vec<Vec<u8>>, IndexError> {
        (0..self.len())
            .map(|class| self.bytes(class).map(<[u8]>::to_vec))
            .collect()
    }
}

fn file_hash(bytes: &[u8]) -> [u8; HASH_BYTES] {
    Sha256::digest(bytes)[..HASH_BYTES]
        .try_into()
        .expect("a SHA-256 is longer than the prefix")
}

/// A hash over every record's path, size and file hash.
fn content_key(records: &[IndexedFile]) -> [u8; 32] {
    let mut hash = Sha256::new();
    for record in records {
        hash.update((record.path.len() as u64).to_le_bytes());
        hash.update(record.path.as_bytes());
        hash.update(record.size.to_le_bytes());
        hash.update(record.hash);
    }
    hash.finalize().into()
}

/// The index does not decode.
#[derive(Debug)]
struct Malformed;

type Decoded<T> = Result<T, Malformed>;

fn decode_body(bytes: &[u8]) -> Decoded<(Vec<IndexedFile>, Vec<ClassFacts>)> {
    let mut d = Decoder { bytes, pos: 0 };
    let count = d.len()?;
    let mut records = Vec::with_capacity(count);
    let mut facts = Vec::with_capacity(count);
    for _ in 0..count {
        records.push(d.record()?);
        facts.push(d.facts()?);
    }
    if d.pos != bytes.len() {
        return Err(Malformed);
    }
    Ok((records, facts))
}

const CLASS_INTERFACE: u8 = 1;
const CLASS_ABSTRACT: u8 = 2;
const CLASS_FINAL: u8 = 4;
const CLASS_SYNTHETIC: u8 = 8;
const CLASS_PUBLIC: u8 = 16;

const METHOD_STATIC: u8 = 1;
const METHOD_ABSTRACT: u8 = 2;
const METHOD_FINAL: u8 = 4;
const METHOD_NATIVE: u8 = 8;
const METHOD_SYNTHETIC: u8 = 16;
const METHOD_BRIDGE: u8 = 32;
const METHOD_RUNTIME: u8 = 64;
const METHOD_SYNCHRONIZED: u8 = 128;

/// The tag of a reference type; primitive types take the tags below it.
const TYPE_REFERENCE: u8 = 8;

#[derive(Default)]
struct Encoder(Vec<u8>);

impl Encoder {
    fn u8(&mut self, v: u8) {
        self.0.push(v);
    }

    fn uint(&mut self, mut v: u64) {
        loop {
            let low = (v & 0x7f) as u8;
            v >>= 7;
            if v == 0 {
                self.0.push(low);
                return;
            }
            self.0.push(low | 0x80);
        }
    }

    fn len(&mut self, n: usize) {
        self.uint(n as u64);
    }

    fn bool(&mut self, v: bool) {
        self.u8(u8::from(v));
    }

    fn str(&mut self, s: &str) {
        self.len(s.len());
        self.0.extend_from_slice(s.as_bytes());
    }

    fn strs(&mut self, list: &[String]) {
        self.len(list.len());
        for s in list {
            self.str(s);
        }
    }

    fn opt_str(&mut self, s: Option<&str>) {
        self.bool(s.is_some());
        if let Some(s) = s {
            self.str(s);
        }
    }

    fn opt_u32(&mut self, v: Option<u32>) {
        self.bool(v.is_some());
        if let Some(v) = v {
            self.uint(u64::from(v));
        }
    }

    fn record(&mut self, r: &IndexedFile) {
        self.str(&r.path);
        self.uint(r.size);
        self.0.extend_from_slice(&r.hash);
    }

    fn facts(&mut self, facts: &ClassFacts) {
        let ClassFacts {
            info,
            static_values,
            source_file,
            signature,
            declaring_class,
            enclosing,
            generic_methods,
            clinit_refs,
            lambda_sites,
            // The library's classes are in nests of their own, which no program class is in.
            nest_host: _,
            nest_members: _,
        } = facts;
        self.class_info(info);
        self.len(static_values.len());
        for value in static_values {
            match value {
                None => self.u8(0),
                Some(StaticValue::Bits(bits)) => {
                    self.u8(1);
                    self.0.extend_from_slice(&bits.to_le_bytes());
                }
                Some(StaticValue::String(units)) => {
                    self.u8(2);
                    self.len(units.len());
                    for unit in units {
                        self.0.extend_from_slice(&unit.to_le_bytes());
                    }
                }
            }
        }
        self.opt_str(source_file.as_deref());
        self.opt_str(signature.as_deref());
        self.opt_str(declaring_class.as_deref());
        self.bool(enclosing.is_some());
        if let Some(Enclosing { class, method }) = enclosing {
            self.str(class);
            self.bool(method.is_some());
            if let Some(method) = method {
                self.method_name(method);
            }
        }
        self.len(generic_methods.len());
        for (method, signature) in generic_methods {
            self.method_name(method);
            self.str(signature);
        }
        self.strs(clinit_refs);
        self.len(lambda_sites.len());
        for site in lambda_sites {
            self.lambda_site(site);
        }
    }

    fn method_name(&mut self, method: &MethodName) {
        let MethodName { name, descriptor } = method;
        self.str(name);
        self.str(descriptor);
    }

    fn class_info(&mut self, info: &ClassInfo) {
        let ClassInfo {
            name,
            super_name,
            interfaces,
            is_interface,
            is_abstract,
            is_final,
            is_synthetic,
            is_public,
            modifiers,
            declared_names,
            instance_fields,
            static_fields,
            methods,
            clinit_symbol,
            origin,
            enum_info,
        } = info;
        self.str(name);
        self.opt_str(super_name.as_deref());
        self.strs(interfaces);
        self.u8(flags(&[
            (*is_interface, CLASS_INTERFACE),
            (*is_abstract, CLASS_ABSTRACT),
            (*is_final, CLASS_FINAL),
            (*is_synthetic, CLASS_SYNTHETIC),
            (*is_public, CLASS_PUBLIC),
        ]));
        self.uint(u64::from(*modifiers));
        self.str(&declared_names.simple);
        self.opt_str(declared_names.canonical.as_deref());
        self.u8(match declared_names.nesting {
            Nesting::TopLevel => 0,
            Nesting::Member => 1,
            Nesting::Local => 2,
            Nesting::Anonymous => 3,
        });
        self.opt_str(declared_names.enclosing.as_deref());
        for fields in [instance_fields, static_fields] {
            self.len(fields.len());
            for FieldInfo {
                name,
                descriptor,
                jvm_type,
                visibility,
                is_final,
                is_volatile,
                is_transient,
            } in fields
            {
                self.str(name);
                self.str(descriptor);
                self.jvm_type(jvm_type);
                self.visibility(*visibility);
                self.bool(*is_final);
                self.bool(*is_volatile);
                self.bool(*is_transient);
            }
        }
        self.len(methods.len());
        for method in methods {
            self.method(method);
        }
        self.opt_str(clinit_symbol.as_deref());
        self.u8(match origin {
            ClassOrigin::User => 0,
            ClassOrigin::BuiltinCore => 1,
            ClassOrigin::BuiltinEmitted => 2,
        });
        self.bool(enum_info.is_some());
        if let Some(EnumInfo { constants, shape }) = enum_info {
            self.strs(constants);
            match shape {
                Ok(elsewhere) => {
                    self.u8(0);
                    self.len(elsewhere.len());
                    for StoreElsewhere {
                        owner,
                        name,
                        descriptor,
                    } in elsewhere
                    {
                        self.str(owner);
                        self.str(name);
                        self.str(descriptor);
                    }
                }
                Err(defect) => self.u8(defect_tag(*defect)),
            }
        }
    }

    fn visibility(&mut self, visibility: Visibility) {
        self.u8(match visibility {
            Visibility::Public => 0,
            Visibility::Protected => 1,
            Visibility::Package => 2,
            Visibility::Private => 3,
        });
    }

    fn method(&mut self, method: &MethodInfo) {
        let MethodInfo {
            name,
            descriptor,
            symbol,
            visibility,
            is_static,
            is_abstract,
            is_final,
            is_native,
            is_synthetic,
            is_bridge,
            is_synchronized,
            is_runtime,
            declared_exceptions,
        } = method;
        self.str(name);
        self.str(descriptor);
        self.str(symbol);
        self.visibility(*visibility);
        self.u8(flags(&[
            (*is_static, METHOD_STATIC),
            (*is_abstract, METHOD_ABSTRACT),
            (*is_final, METHOD_FINAL),
            (*is_native, METHOD_NATIVE),
            (*is_synthetic, METHOD_SYNTHETIC),
            (*is_bridge, METHOD_BRIDGE),
            (*is_runtime, METHOD_RUNTIME),
            (*is_synchronized, METHOD_SYNCHRONIZED),
        ]));
        self.strs(declared_exceptions);
    }

    fn jvm_type(&mut self, ty: &JvmType) {
        match ty {
            JvmType::Boolean => self.u8(0),
            JvmType::Byte => self.u8(1),
            JvmType::Char => self.u8(2),
            JvmType::Short => self.u8(3),
            JvmType::Int => self.u8(4),
            JvmType::Long => self.u8(5),
            JvmType::Float => self.u8(6),
            JvmType::Double => self.u8(7),
            JvmType::Reference(name) => {
                self.u8(TYPE_REFERENCE);
                self.str(name);
            }
        }
    }

    fn signature(&mut self, sig: &MethodSignature) {
        let MethodSignature {
            params,
            return_type,
        } = sig;
        self.len(params.len());
        for param in params {
            self.jvm_type(param);
        }
        self.bool(return_type.is_some());
        if let Some(ty) = return_type {
            self.jvm_type(ty);
        }
    }

    fn lambda_site(&mut self, site: &LambdaSite) {
        let LambdaSite {
            host_method:
                MethodId {
                    class,
                    name,
                    descriptor,
                },
            site:
                BytecodeSite {
                    bytecode_offset,
                    line,
                },
            functional_interface,
            marker_interfaces,
            sam_name,
            sam_descriptor,
            sam_sig,
            bridges,
            instantiated_sig,
            captured_types,
            init_descriptor,
            impl_kind,
            impl_owner,
            impl_name,
            impl_descriptor,
            impl_sig,
        } = site;
        self.str(class);
        self.str(name);
        self.str(descriptor);
        self.uint(u64::from(*bytecode_offset));
        self.opt_u32(*line);
        self.str(functional_interface);
        self.strs(marker_interfaces);
        self.str(sam_name);
        self.str(sam_descriptor);
        self.signature(sam_sig);
        self.len(bridges.len());
        for (descriptor, sig) in bridges {
            self.str(descriptor);
            self.signature(sig);
        }
        self.signature(instantiated_sig);
        self.len(captured_types.len());
        for (descriptor, ty) in captured_types {
            self.str(descriptor);
            self.jvm_type(ty);
        }
        self.str(init_descriptor);
        self.u8(impl_kind.kind());
        self.str(impl_owner);
        self.str(impl_name);
        self.str(impl_descriptor);
        self.signature(impl_sig);
    }
}

fn flags(bits: &[(bool, u8)]) -> u8 {
    bits.iter()
        .filter(|(set, _)| *set)
        .fold(0, |acc, (_, bit)| acc | bit)
}

fn defect_tag(defect: EnumLabelDefect) -> u8 {
    match defect {
        EnumLabelDefect::NotEnum => 1,
        EnumLabelDefect::NotConstant => 2,
        EnumLabelDefect::NoStaticValues => 3,
        EnumLabelDefect::ValuesNotClone => 4,
        EnumLabelDefect::ArrayNotStoredOnce => 5,
        EnumLabelDefect::ConstantAfterArray => 6,
        EnumLabelDefect::UnreadableCode => 7,
    }
}

fn defect_of(tag: u8) -> Decoded<EnumLabelDefect> {
    Ok(match tag {
        1 => EnumLabelDefect::NotEnum,
        2 => EnumLabelDefect::NotConstant,
        3 => EnumLabelDefect::NoStaticValues,
        4 => EnumLabelDefect::ValuesNotClone,
        5 => EnumLabelDefect::ArrayNotStoredOnce,
        6 => EnumLabelDefect::ConstantAfterArray,
        7 => EnumLabelDefect::UnreadableCode,
        _ => return Err(Malformed),
    })
}

struct Decoder<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl Decoder<'_> {
    fn take(&mut self, n: usize) -> Decoded<&[u8]> {
        let end = self.pos.checked_add(n).ok_or(Malformed)?;
        let slice = self.bytes.get(self.pos..end).ok_or(Malformed)?;
        self.pos = end;
        Ok(slice)
    }

    fn array<const N: usize>(&mut self) -> Decoded<[u8; N]> {
        Ok(self.take(N)?.try_into().expect("take returns N bytes"))
    }

    fn u8(&mut self) -> Decoded<u8> {
        Ok(self.take(1)?[0])
    }

    fn uint(&mut self) -> Decoded<u64> {
        let mut value = 0u64;
        for shift in (0..64).step_by(7) {
            let byte = self.u8()?;
            let low = u64::from(byte & 0x7f);
            // The last byte has room for fewer than seven bits.
            if low > u64::MAX >> shift {
                return Err(Malformed);
            }
            value |= low << shift;
            if byte & 0x80 == 0 {
                return Ok(value);
            }
        }
        Err(Malformed)
    }

    fn u32(&mut self) -> Decoded<u32> {
        u32::try_from(self.uint()?).map_err(|_| Malformed)
    }

    /// A count or length, which cannot exceed the bytes left.
    fn len(&mut self) -> Decoded<usize> {
        let n = usize::try_from(self.uint()?).map_err(|_| Malformed)?;
        if n > self.bytes.len() - self.pos {
            return Err(Malformed);
        }
        Ok(n)
    }

    fn bool(&mut self) -> Decoded<bool> {
        match self.u8()? {
            0 => Ok(false),
            1 => Ok(true),
            _ => Err(Malformed),
        }
    }

    fn str(&mut self) -> Decoded<String> {
        let n = self.len()?;
        let bytes = self.take(n)?;
        Ok(std::str::from_utf8(bytes)
            .map_err(|_| Malformed)?
            .to_owned())
    }

    fn strs(&mut self) -> Decoded<Vec<String>> {
        self.list(Self::str)
    }

    fn list<T>(&mut self, mut item: impl FnMut(&mut Self) -> Decoded<T>) -> Decoded<Vec<T>> {
        let n = self.len()?;
        let mut out = Vec::with_capacity(n);
        for _ in 0..n {
            out.push(item(self)?);
        }
        Ok(out)
    }

    fn opt<T>(&mut self, item: impl FnOnce(&mut Self) -> Decoded<T>) -> Decoded<Option<T>> {
        if self.bool()? {
            Ok(Some(item(self)?))
        } else {
            Ok(None)
        }
    }

    /// A path that, joined to the library folder, stays inside it.
    fn path(&mut self) -> Decoded<String> {
        let path = self.str()?;
        let mut parts = Path::new(&path).components();
        if path.is_empty() || !parts.all(|part| matches!(part, Component::Normal(_))) {
            return Err(Malformed);
        }
        Ok(path)
    }

    fn record(&mut self) -> Decoded<IndexedFile> {
        Ok(IndexedFile {
            path: self.path()?,
            size: self.uint()?,
            hash: self.array()?,
        })
    }

    fn facts(&mut self) -> Decoded<ClassFacts> {
        let info = self.class_info()?;
        let static_values = self.list(|d| {
            Ok(match d.u8()? {
                0 => None,
                1 => Some(StaticValue::Bits(u64::from_le_bytes(d.array()?))),
                2 => Some(StaticValue::String(
                    d.list(|d| Ok(u16::from_le_bytes(d.array()?)))?,
                )),
                _ => return Err(Malformed),
            })
        })?;
        // The lifter pairs the two lists by position.
        if static_values.len() != info.static_fields.len() {
            return Err(Malformed);
        }
        Ok(ClassFacts {
            info,
            static_values,
            source_file: self.opt(Self::str)?,
            signature: self.opt(Self::str)?,
            declaring_class: self.opt(Self::str)?,
            enclosing: self.opt(|d| {
                Ok(Enclosing {
                    class: d.str()?,
                    method: d.opt(Self::method_name)?,
                })
            })?,
            generic_methods: self.list(|d| Ok((d.method_name()?, d.str()?)))?,
            clinit_refs: self.strs()?,
            lambda_sites: self.list(Self::lambda_site)?,
            // No program class is in a nest with a library class.
            nest_host: None,
            nest_members: Vec::new(),
        })
    }

    fn method_name(&mut self) -> Decoded<MethodName> {
        Ok(MethodName {
            name: self.str()?,
            descriptor: self.str()?,
        })
    }

    fn class_info(&mut self) -> Decoded<ClassInfo> {
        let name = self.str()?;
        let super_name = self.opt(Self::str)?;
        let interfaces = self.strs()?;
        let class_flags = self.u8()?;
        let modifiers = u16::try_from(self.uint()?).map_err(|_| Malformed)?;
        let declared_names = DeclaredNames {
            simple: self.str()?,
            canonical: self.opt(Self::str)?,
            nesting: match self.u8()? {
                0 => Nesting::TopLevel,
                1 => Nesting::Member,
                2 => Nesting::Local,
                3 => Nesting::Anonymous,
                _ => return Err(Malformed),
            },
            enclosing: self.opt(Self::str)?,
        };
        let instance_fields = self.list(Self::field)?;
        let static_fields = self.list(Self::field)?;
        let methods = self.list(Self::method)?;
        let clinit_symbol = self.opt(Self::str)?;
        let origin = match self.u8()? {
            0 => ClassOrigin::User,
            1 => ClassOrigin::BuiltinCore,
            2 => ClassOrigin::BuiltinEmitted,
            _ => return Err(Malformed),
        };
        let enum_info = self.opt(|d| {
            let constants = d.strs()?;
            let shape = match d.u8()? {
                0 => Ok(d.list(Self::store_elsewhere)?),
                tag => Err(defect_of(tag)?),
            };
            Ok(EnumInfo { constants, shape })
        })?;
        Ok(ClassInfo {
            name,
            super_name,
            interfaces,
            is_interface: class_flags & CLASS_INTERFACE != 0,
            is_abstract: class_flags & CLASS_ABSTRACT != 0,
            is_final: class_flags & CLASS_FINAL != 0,
            is_synthetic: class_flags & CLASS_SYNTHETIC != 0,
            is_public: class_flags & CLASS_PUBLIC != 0,
            modifiers,
            declared_names,
            instance_fields,
            static_fields,
            methods,
            clinit_symbol,
            origin,
            enum_info,
        })
    }

    fn field(&mut self) -> Decoded<FieldInfo> {
        Ok(FieldInfo {
            name: self.str()?,
            descriptor: self.str()?,
            jvm_type: self.jvm_type()?,
            visibility: self.visibility()?,
            is_final: self.bool()?,
            is_volatile: self.bool()?,
            is_transient: self.bool()?,
        })
    }

    fn store_elsewhere(&mut self) -> Decoded<StoreElsewhere> {
        Ok(StoreElsewhere {
            owner: self.str()?,
            name: self.str()?,
            descriptor: self.str()?,
        })
    }

    fn visibility(&mut self) -> Decoded<Visibility> {
        Ok(match self.u8()? {
            0 => Visibility::Public,
            1 => Visibility::Protected,
            2 => Visibility::Package,
            3 => Visibility::Private,
            _ => return Err(Malformed),
        })
    }

    fn method(&mut self) -> Decoded<MethodInfo> {
        let name = self.str()?;
        let descriptor = self.str()?;
        let symbol = self.str()?;
        let visibility = self.visibility()?;
        let f = self.u8()?;
        Ok(MethodInfo {
            name,
            descriptor,
            symbol,
            visibility,
            is_static: f & METHOD_STATIC != 0,
            is_abstract: f & METHOD_ABSTRACT != 0,
            is_final: f & METHOD_FINAL != 0,
            is_native: f & METHOD_NATIVE != 0,
            is_synthetic: f & METHOD_SYNTHETIC != 0,
            is_bridge: f & METHOD_BRIDGE != 0,
            is_synchronized: f & METHOD_SYNCHRONIZED != 0,
            is_runtime: f & METHOD_RUNTIME != 0,
            declared_exceptions: self.strs()?,
        })
    }

    fn jvm_type(&mut self) -> Decoded<JvmType> {
        Ok(match self.u8()? {
            0 => JvmType::Boolean,
            1 => JvmType::Byte,
            2 => JvmType::Char,
            3 => JvmType::Short,
            4 => JvmType::Int,
            5 => JvmType::Long,
            6 => JvmType::Float,
            7 => JvmType::Double,
            TYPE_REFERENCE => JvmType::Reference(self.str()?),
            _ => return Err(Malformed),
        })
    }

    fn signature(&mut self) -> Decoded<MethodSignature> {
        Ok(MethodSignature {
            params: self.list(Self::jvm_type)?,
            return_type: self.opt(Self::jvm_type)?,
        })
    }

    fn lambda_site(&mut self) -> Decoded<LambdaSite> {
        Ok(LambdaSite {
            host_method: MethodId {
                class: self.str()?,
                name: self.str()?,
                descriptor: self.str()?,
            },
            site: BytecodeSite {
                bytecode_offset: self.u32()?,
                line: self.opt(Self::u32)?,
            },
            functional_interface: self.str()?,
            marker_interfaces: self.strs()?,
            sam_name: self.str()?,
            sam_descriptor: self.str()?,
            sam_sig: self.signature()?,
            bridges: self.list(|d| Ok((d.str()?, d.signature()?)))?,
            instantiated_sig: self.signature()?,
            captured_types: self.list(|d| Ok((d.str()?, d.jvm_type()?)))?,
            init_descriptor: self.str()?,
            impl_kind: ReferenceKind::try_from(self.u8()?).map_err(|_| Malformed)?,
            impl_owner: self.str()?,
            impl_name: self.str()?,
            impl_descriptor: self.str()?,
            impl_sig: self.signature()?,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_enum_defect_tag_decodes_to_the_defect_it_encodes() {
        for tag in 1..=7 {
            assert_eq!(defect_tag(defect_of(tag).unwrap()), tag);
        }
        assert!(defect_of(0).is_err() && defect_of(8).is_err());
    }

    fn decode_uint(bytes: &[u8]) -> Option<u64> {
        Decoder { bytes, pos: 0 }.uint().ok()
    }

    #[test]
    fn an_integer_above_64_bits_is_refused() {
        let ten = |last| {
            let mut bytes = [0x80; 10];
            bytes[9] = last;
            bytes
        };
        assert_eq!(decode_uint(&ten(0x01)), Some(1 << 63));
        for last in [0x02, 0x7f, 0x81] {
            assert_eq!(decode_uint(&ten(last)), None, "last byte {last:#04x}");
        }
    }

    /// The facts of an empty class, with `values` for its static fields, of which it has none.
    fn facts_with_values(values: Vec<Option<StaticValue>>) -> ClassFacts {
        ClassFacts {
            nest_host: None,
            nest_members: Vec::new(),
            info: ClassInfo {
                name: "A".to_owned(),
                super_name: None,
                interfaces: Vec::new(),
                is_interface: false,
                is_abstract: false,
                is_final: false,
                is_synthetic: false,
                is_public: true,
                declared_names: DeclaredNames::top_level("A"),
                modifiers: 0,
                instance_fields: Vec::new(),
                static_fields: Vec::new(),
                methods: Vec::new(),
                clinit_symbol: None,
                origin: ClassOrigin::User,
                enum_info: None,
            },
            static_values: values,
            source_file: None,
            signature: None,
            declaring_class: None,
            enclosing: None,
            generic_methods: Vec::new(),
            clinit_refs: Vec::new(),
            lambda_sites: Vec::new(),
        }
    }

    /// Decodes a body of one record, written by the encoder.
    fn decodes(path: &str, facts: &ClassFacts) -> bool {
        let mut body = Encoder::default();
        body.len(1);
        body.record(&IndexedFile {
            path: path.to_owned(),
            size: 0,
            hash: [0; HASH_BYTES],
        });
        body.facts(facts);
        decode_body(&body.0).is_ok()
    }

    #[test]
    fn a_record_path_outside_the_library_folder_is_refused() {
        let facts = facts_with_values(Vec::new());
        for path in ["A.class", "java/lang/A.class", "a..b/..A.class"] {
            assert!(decodes(path, &facts), "{path}");
        }
        for path in [
            "",
            "/etc/passwd",
            "..",
            "../A.class",
            "java/../../A.class",
            "java/..",
            "./A.class",
        ] {
            assert!(!decodes(path, &facts), "{path:?}");
        }
    }

    #[test]
    fn a_static_value_without_a_static_field_is_refused() {
        assert!(!decodes("A.class", &facts_with_values(vec![None])));
    }

    #[test]
    fn integers_round_trip_at_every_width() {
        for v in [
            0,
            1,
            0x7f,
            0x80,
            0x3fff,
            0x4000,
            u64::from(u32::MAX),
            u64::MAX,
        ] {
            let mut e = Encoder::default();
            e.uint(v);
            let mut d = Decoder {
                bytes: &e.0,
                pos: 0,
            };
            assert_eq!(d.uint().unwrap(), v);
            assert_eq!(d.pos, e.0.len());
        }
    }
}
