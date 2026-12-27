//! The class path: directories and jar files searched in order, as `java -cp` searches them,
//! then what the command line names without an option, which may also be class files.
//!
//! An entry that is `*` or ends in `/*` stands for the jars in that folder, unless a file of that
//! name exists. The first entry that defines a class wins and later definitions are shadowed. A jar's
//! manifest `Class-Path` entries are searched right after the jar. In a multi-release jar the
//! newest `META-INF/versions/N/` entry with `N <= 25` replaces the base entry, as on JDK 25.
//! A `module-info.class` defines no class and changes nothing, because a class path program runs
//! in the unnamed module. Its `provides` are read only to warn about them.
//!
//! A jar is input from outside the compiler. An archive that is malformed, names an entry
//! outside the archive root, holds two entries with one name, uses a compression method other
//! than stored or deflated, is encrypted, or decompresses past [`Limits`] is refused whole with a
//! [`Problem`]. What the compiler reads but does not act on, such as a signature, is reported as a
//! warning [`Problem`] instead of being skipped silently.

use rustc_hash::{FxHashMap, FxHashSet};
use std::{
    collections::BTreeMap,
    fmt, fs,
    io::{self, Read},
    path::{Path, PathBuf},
};

use brolga_frontend::{MAX_CLASS_FILE_MAJOR, java_release};
use ristretto_classfile::{ClassFile, Constant, attributes::Attribute};
use serde::Serialize;
use zip::{CompressionMethod, ZipArchive, result::ZipError};

use crate::{resources::ResourceError, unloadable::Unreadable};

/// The Java feature release the compiler targets; multi-release entries above it are ignored.
const JAVA_RELEASE: u32 = java_release(MAX_CLASS_FILE_MAJOR) as u32;

/// Caps on what the class path may expand to. `max_entries` and `max_total_bytes` cover the
/// whole class path, every jar and directory together; `max_entry_bytes` caps one file;
/// `max_depth` caps folder nesting inside a class path directory and the length of a chain of
/// manifest `Class-Path` references. Sizes count the bytes actually decompressed, so an entry
/// whose header understates its size is still stopped. The first cap exceeded stops loading.
///
/// One cost comes before these checks: opening a jar, the zip crate reads its whole central
/// directory into memory. It bounds the entry count by the directory's size over 46 bytes, the
/// smallest header, so the cost grows with the jar's file size, which is capped at
/// `max_total_bytes` before the jar is opened.
#[derive(Clone, Copy, Debug)]
pub struct Limits {
    pub max_entries: usize,
    pub max_entry_bytes: u64,
    pub max_total_bytes: u64,
    pub max_depth: usize,
}

impl Default for Limits {
    fn default() -> Self {
        Self {
            max_entries: 1 << 17,
            max_entry_bytes: 1 << 28,
            max_total_bytes: 1 << 30,
            max_depth: 64,
        }
    }
}

/// Something about one class path entry that the compiler refused, or read but did not act on.
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct Problem {
    /// The directory or jar.
    pub source: PathBuf,
    /// The entry inside a jar, or the file inside a directory, when one entry is at fault.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub entry: Option<String>,
    pub kind: ProblemKind,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
#[serde(tag = "type")]
pub enum ProblemKind {
    /// The archive cannot be read as a zip file.
    Malformed { detail: String },
    /// The jar's manifest can be read in two ways: `java` does not read it, or not all of it.
    MalformedManifest { detail: String },
    /// A file in a class path directory cannot be read.
    Unreadable { detail: String },
    /// An entry name is absolute, contains `..`, `\` or NUL, or is not UTF-8.
    UnsafeEntryName,
    /// Two entries share one name, so which one the JVM would read is unclear.
    DuplicateEntry,
    /// A folder, or a jar's folder entry, has a class file's name. `java` reads it as that class
    /// and looks no further.
    FolderForClass,
    /// A symbolic link in a class path directory to a folder that holds the link. It is not
    /// followed.
    LinkToParent { target: String },
    /// A class path holds more files and folders than [`Limits::max_entries`].
    TooManyEntries { limit: usize },
    /// The archive or one entry decompresses past a [`Limits`] cap.
    TooLarge { limit: String },
    /// An entry uses a compression method other than stored or deflated.
    UnsupportedCompression { method: String },
    /// An entry is encrypted.
    Encrypted,
    /// The jar is signed; the compiler does not verify signatures as the JVM does.
    SignatureNotVerified,
    /// A class path entry, or a manifest `Class-Path` entry, that does not exist. The JVM skips
    /// these silently.
    MissingEntry,
    /// A class path entry that is neither a regular file nor a directory, such as a FIFO or a
    /// device.
    NotFileOrDirectory,
    /// A symbolic link in a class path directory whose target lies outside that directory. It is
    /// not followed, so nothing outside the directory is read or embedded.
    LinkOutsideRoot,
    /// A manifest `Class-Path` entry that resolves outside the folder of the jar naming it. The
    /// JVM follows these; the compiler does not, because it reads them at build time.
    ManifestEntryOutsideJarFolder,
    /// A manifest `Class-Path` entry whose `%` escapes do not decode to a UTF-8 path.
    MalformedManifestEntry,
    /// A manifest `Class-Path` entry that names a jar with a `#` fragment.
    ManifestEntryHasFragment,
    /// A manifest `Class-Path` entry with a `..` segment that stays in the jar's folder.
    ManifestEntryHasParent { written: String },
    /// A wildcard entry whose folder does not exist.
    WildcardFolderMissing { folder: String },
    /// A wildcard entry whose folder holds no jar.
    NoJarInWildcardFolder { folder: String },
    /// Two jars of a wildcard entry hold different files for `class`, the first such class by
    /// name, and for `others` more. Those of `used` are the ones searched first.
    DifferingClasses {
        class: String,
        others: usize,
        used: String,
        shadowed: String,
    },
}

impl ProblemKind {
    /// Whether the whole archive is refused rather than read.
    pub fn refuses_archive(&self) -> bool {
        matches!(
            self,
            Self::Malformed { .. }
                | Self::MalformedManifest { .. }
                | Self::Unreadable { .. }
                | Self::UnsafeEntryName
                | Self::DuplicateEntry
                | Self::FolderForClass
                | Self::TooManyEntries { .. }
                | Self::TooLarge { .. }
                | Self::UnsupportedCompression { .. }
                | Self::Encrypted
                | Self::NotFileOrDirectory
                | Self::ManifestEntryOutsideJarFolder
                | Self::MalformedManifestEntry
                | Self::ManifestEntryHasParent { .. }
                | Self::ManifestEntryHasFragment
        )
    }
}

impl fmt::Display for Problem {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}", self.source.display())?;
        if let Some(entry) = &self.entry {
            write!(f, "!{entry}")?;
        }
        let message = match &self.kind {
            ProblemKind::Malformed { detail } => format!(
                "cannot be read as a jar: {detail}; get a fresh copy of it, or build it again"
            ),
            ProblemKind::MalformedManifest { detail } => {
                format!("manifest can be read in two ways, so brolgac refuses it: {detail}")
            }
            ProblemKind::Unreadable { detail } => format!("cannot be read: {detail}"),
            ProblemKind::UnsafeEntryName => "entry name escapes the archive root".to_owned(),
            ProblemKind::DuplicateEntry => "two entries have this name".to_owned(),
            ProblemKind::FolderForClass => "is a folder with a class file's name, which `java` \
                 takes for that class; remove it, or build the jar again without it"
                .to_owned(),
            ProblemKind::LinkToParent { target } => {
                format!("symbolic link to '{target}', a folder that holds it; not followed")
            }
            ProblemKind::TooManyEntries { limit } => {
                format!("contains more than {limit} entries, counting linked paths")
            }
            ProblemKind::TooLarge { limit } => format!("decompresses past the {limit} limit"),
            ProblemKind::UnsupportedCompression { method } => {
                format!(
                    "compression method {method} is not supported; build the jar again with \
                     stored or deflated entries"
                )
            }
            ProblemKind::Encrypted => {
                "entry is encrypted; build the jar again without encryption, \
                with stored or deflated entries"
                    .to_owned()
            }
            ProblemKind::SignatureNotVerified => {
                "signed jar: the signature is not verified".to_owned()
            }
            ProblemKind::MissingEntry => "does not exist".to_owned(),
            ProblemKind::NotFileOrDirectory => "not a regular file or a directory".to_owned(),
            ProblemKind::LinkOutsideRoot => {
                "symbolic link points outside its class path directory; not followed".to_owned()
            }
            ProblemKind::ManifestEntryOutsideJarFolder => "manifest Class-Path entry resolves \
                 outside the jar's folder and is not followed; put it on -cp to use it"
                .to_owned(),
            ProblemKind::MalformedManifestEntry => {
                "manifest Class-Path entry has a malformed % escape".to_owned()
            }
            ProblemKind::ManifestEntryHasFragment => "manifest Class-Path entry names a jar \
                 with a `#`, through which `java` finds its classes and not its resources; \
                 remove the `#` and what follows it"
                .to_owned(),
            ProblemKind::ManifestEntryHasParent { written } => format!(
                "manifest Class-Path entries with `..` are not followed; write it as {written} \
                 in the jar's manifest"
            ),
            ProblemKind::WildcardFolderMissing { folder } => {
                format!("folder '{folder}' does not exist")
            }
            ProblemKind::NoJarInWildcardFolder { folder } => {
                format!("no .jar files found in '{folder}'")
            }
            ProblemKind::DifferingClasses {
                class,
                others: 0,
                used,
                shadowed,
            } => format!("{class} differs in {used} and {shadowed}; {used} is used."),
            ProblemKind::DifferingClasses {
                class,
                others,
                used,
                shadowed,
            } => {
                let classes = if *others == 1 { "class" } else { "classes" };
                format!(
                    "{class} and {others} other {classes} differ in {used} and {shadowed}; those \
                     of {used} are used."
                )
            }
        };
        let severity = if self.kind.refuses_archive() {
            "refused"
        } else {
            "warning"
        };
        match &self.kind {
            ProblemKind::WildcardFolderMissing { .. }
            | ProblemKind::NoJarInWildcardFolder { .. } => write!(f, ": {message}"),
            _ => write!(f, ": {severity}: {message}"),
        }
    }
}

/// A class found on the class path, named by its path (`pkg/Name`).
#[derive(Debug)]
pub struct ClassEntry {
    pub name: String,
    pub bytes: Vec<u8>,
    /// The directory or jar it came from.
    pub source: PathBuf,
    /// The `N` of the `META-INF/versions/N/` entry of a multi-release jar that was read.
    pub version: Option<u32>,
}

/// A non-class file found on the class path, named by its path (`pkg/data.txt`). Its bytes are
/// read only when a compile embeds it.
#[derive(Debug)]
pub struct Resource {
    pub name: String,
    /// The size when the class path was read; a later read must find the same size.
    pub size: u64,
    /// Whether the name, or the real path of the file inside its directory, has a component
    /// starting with `.`.
    pub hidden: bool,
    origin: Origin,
}

impl Resource {
    /// Where the bytes come from, as `dir/file` or `jar!entry`.
    pub fn origin(&self) -> String {
        match &self.origin {
            Origin::File(path) => path.display().to_string(),
            Origin::JarEntry { jar, entry } => format!("{}!{entry}", jar.display()),
        }
    }
}

#[derive(Debug, Clone)]
enum Origin {
    File(PathBuf),
    JarEntry { jar: PathBuf, entry: String },
}

impl Origin {
    /// The file or jar that holds the bytes.
    fn source(&self) -> PathBuf {
        match self {
            Self::File(path) | Self::JarEntry { jar: path, .. } => path.clone(),
        }
    }
}

/// A resource that a wildcard entry's order shadows.
#[derive(Debug)]
struct Rival {
    /// How a warning names the file that is used, and this one.
    used: String,
    shadowed: String,
    other: Resource,
    /// The wildcard entry as given.
    folder: PathBuf,
}

/// Everything the class path defines, after shadowing.
#[derive(Debug, Default)]
pub struct Classpath {
    pub classes: Vec<ClassEntry>,
    pub resources: Vec<Resource>,
    pub problems: Vec<Problem>,
    /// `Main-Class` from the manifest when the class path is a single jar, as `pkg/Name`. A
    /// wildcard entry never counts as one.
    pub main_class: Option<String>,
    /// Every manifest `Class-Path` entry that was followed, resolved against its jar's folder.
    pub followed_manifest_entries: Vec<PathBuf>,
    /// Every jar a wildcard entry stood for, in the order searched.
    pub wildcard_jars: Vec<PathBuf>,
    /// Every class file named by itself, as given.
    pub class_files: Vec<PathBuf>,
    /// Whether the program was given as class files alone, which hold no resource.
    pub only_class_files: bool,
    limits: Limits,
    /// Bytes counted so far against [`Limits::max_total_bytes`].
    total_bytes: u64,
    /// Entries counted so far against [`Limits::max_entries`].
    total_entries: usize,
    /// Why `java -jar` would not start the last jar named directly on the class path, though
    /// its classes can be read.
    pub launch_fault: Option<&'static str>,
    /// Set when a cap was exceeded; nothing more is loaded.
    exhausted: bool,
    /// `Main-Class` of the last jar named directly on the class path that was accepted.
    named_jar_main_class: Option<String>,
    seen_classes: FxHashSet<String>,
    /// Set while the jars of a wildcard entry are added.
    wildcard: Option<Wildcard>,
    /// The classes whose bytes could not be read, in class path order.
    unreadable: Unreadable,
    /// Each resource name, with its index in `resources`.
    resource_index: FxHashMap<String, usize>,
    /// Folders that `java` would find as a resource, having no file of the name before them:
    /// the name, and where it is.
    folder_names: FxHashMap<String, String>,
    /// Resources of a wildcard entry that another member also holds, by name.
    rivals: FxHashMap<String, Vec<Rival>>,
    /// Every file in `META-INF/services`, in class path order, shadowed copies included. They
    /// are read only for the services a program loads.
    service_files: Vec<Resource>,
    /// Every `module-info.class`, in class path order.
    module_infos: Vec<ModuleInfo>,
}

/// What the members of one wildcard entry have supplied so far: each jar or folder it stands
/// for, with whatever a member's manifest brings along.
#[derive(Debug, Default)]
struct Wildcard {
    /// The entry as given.
    entry: PathBuf,
    folder: PathBuf,
    /// The canonical paths of the members.
    members: FxHashSet<PathBuf>,
    /// The member being added.
    member: PathBuf,
    /// Each entry read, with the member that reached it first.
    reached: FxHashMap<EntryKey, PathBuf>,
    /// Set once two members reach one file, which leaves no order within a member certain.
    shared: bool,
    /// Each class a member was first to supply: its place in the class list, the member, and
    /// the file that holds it.
    classes: FxHashMap<String, (usize, PathBuf, String)>,
    /// Files that hold one class differently: the two names, the class, and whether one member
    /// reached both.
    differing: Vec<((String, String), String, bool)>,
    /// Each resource a member was first to supply: the member, and the file that holds it.
    resources: FxHashMap<String, (PathBuf, String)>,
    /// Shadowed resources: the place in the resource list of the one used, and whether one
    /// member reached both. Their bytes are compared only when the program asks for the name.
    rivals: Vec<(usize, Rival, bool)>,
}

impl Wildcard {
    /// How a warning names `source`.
    fn label(&self, source: &Path) -> String {
        let inner = source.strip_prefix(&self.folder).unwrap_or(source);
        inner.display().to_string()
    }

    /// One warning for each pair of files whose difference the members' order decides.
    fn problems(mut self) -> Vec<ProblemKind> {
        self.differing
            .retain(|(_, _, one_member)| self.shared || !one_member);
        let mut pairs: Vec<((String, String), String, usize)> = Vec::new();
        let mut index = FxHashMap::default();
        for (pair, class, _) in self.differing {
            let at = *index.entry(pair.clone()).or_insert_with(|| {
                pairs.push((pair, class.clone(), 0));
                pairs.len() - 1
            });
            let (_, first, count) = &mut pairs[at];
            if class < *first {
                *first = class;
            }
            *count += 1;
        }
        pairs
            .into_iter()
            .map(
                |((used, shadowed), class, count)| ProblemKind::DifferingClasses {
                    class,
                    others: count - 1,
                    used,
                    shadowed,
                },
            )
            .collect()
    }
}

/// What tells two class path entries apart: the file itself, and the folder its manifest's
/// entries are found from.
type EntryKey = (PathBuf, PathBuf);

fn entry_key(path: &Path, base: &Path) -> EntryKey {
    let real = |path: &Path| fs::canonicalize(path).unwrap_or_else(|_| path.to_path_buf());
    (real(path), real(base))
}

#[derive(Debug)]
struct ModuleInfo {
    /// The directory or jar it came from.
    source: PathBuf,
    bytes: Vec<u8>,
}

/// The folder of service configuration files, as a resource name prefix.
const SERVICES: &str = "META-INF/services/";

/// Splits a class path string on `:`. An empty element names the current directory, as it does
/// for `java -cp`.
pub fn split(path: impl AsRef<std::ffi::OsStr>) -> Vec<PathBuf> {
    use std::os::unix::ffi::OsStrExt;

    path.as_ref()
        .as_bytes()
        .split(|b| *b == b':')
        .map(|p| {
            PathBuf::from(if p.is_empty() {
                std::ffi::OsStr::new(".")
            } else {
                std::ffi::OsStr::from_bytes(p)
            })
        })
        .collect()
}

impl Classpath {
    pub fn load(entries: &[PathBuf]) -> Self {
        Self::load_with_limits(entries, Limits::default())
    }

    /// [`Self::load`] of `entries`, followed by `named`: what the command line names without an
    /// option. Each of those is an entry too, or a class file taken as it is. A class file that
    /// is the only one named gives the main class, as a lone jar does.
    pub fn load_program(entries: &[PathBuf], named: &[PathBuf]) -> Self {
        Self::load_all(entries, named, Limits::default())
    }

    pub fn load_with_limits(entries: &[PathBuf], limits: Limits) -> Self {
        Self::load_all(entries, &[], limits)
    }

    fn load_all(entries: &[PathBuf], named: &[PathBuf], limits: Limits) -> Self {
        let mut cp = Classpath {
            limits,
            ..Classpath::default()
        };
        let mut visited = FxHashSet::default();
        let mut only_class = None;
        cp.only_class_files =
            entries.is_empty() && !named.is_empty() && named.iter().all(|path| is_class_file(path));
        let all = entries
            .iter()
            .map(|entry| (entry, false))
            .chain(named.iter().map(|entry| (entry, true)));
        for (entry, is_named) in all {
            match wildcard_folder(entry) {
                Some(folder) => cp.add_wildcard(entry, folder, &mut visited),
                None if is_named && is_class_file(entry) => {
                    only_class = cp.add_class_file(entry, &mut visited);
                }
                None => cp.add_entry(entry, &mut visited, 0),
            }
        }
        if let ([_], Some(class)) = (named, only_class) {
            cp.main_class = Some(class);
        } else if let [only] = &[entries, named].concat()[..]
            && wildcard_folder(only).is_none()
        {
            cp.main_class = cp.named_jar_main_class.take();
        }
        cp
    }

    /// Adds the class file `path` under the name it declares, or its file name when it declares
    /// none, and returns that name.
    fn add_class_file(&mut self, path: &Path, visited: &mut FxHashSet<EntryKey>) -> Option<String> {
        if self.exhausted {
            return None;
        }
        if !visited.insert(entry_key(path, jar_folder(path))) {
            return None;
        }
        let stem = path.file_stem()?.to_string_lossy().into_owned();
        self.class_files.push(path.to_path_buf());
        if self.entries_left() == 0 {
            let limit = format!("{} entries", self.limits.max_entries);
            self.exceeded(path, None, limit);
            return None;
        }
        self.total_entries += 1;
        let allowed = self.limits.max_entry_bytes.min(self.bytes_left());
        let mut bytes = Vec::new();
        let read = fs::File::open(path)
            .and_then(|file| file.take(allowed.saturating_add(1)).read_to_end(&mut bytes));
        if let Err(e) = read {
            self.add_unreadable(path, None, stem.clone(), e.to_string());
            return Some(stem);
        }
        if bytes.len() as u64 > allowed {
            let limit = format!("{}-byte entry", self.limits.max_entry_bytes);
            self.exceeded(path, None, limit);
            return None;
        }
        self.total_bytes += bytes.len() as u64;
        let name = ClassFile::from_slice(&bytes)
            .ok()
            .and_then(|class| {
                let name = class.class_name().ok()?;
                Some(name.to_str_lossy().into_owned())
            })
            .unwrap_or(stem);
        self.add_class(path, None, name.clone(), bytes);
        Some(name)
    }

    /// Whether any problem refused an archive.
    pub fn refused(&self) -> bool {
        self.problems.iter().any(|p| p.kind.refuses_archive())
    }

    /// The bytes of `resources`, in the order given, read again from their directories and
    /// jars. Each jar is opened once and closed before the next is opened. A size other than the
    /// one listed when the class path was read means the file changed, which is an error.
    fn read(&self, resources: &[&Resource]) -> Result<Vec<Vec<u8>>, ResourceError> {
        let mut out: Vec<Option<Vec<u8>>> = vec![None; resources.len()];
        let mut by_jar: BTreeMap<&Path, Vec<(usize, &str)>> = BTreeMap::new();
        for (index, resource) in resources.iter().enumerate() {
            match &resource.origin {
                Origin::File(path) => {
                    let mut bytes = Vec::new();
                    fs::File::open(path)
                        .and_then(|file| {
                            file.take(resource.size.saturating_add(1))
                                .read_to_end(&mut bytes)
                        })
                        .map_err(|source| ResourceError {
                            origin: resource.origin(),
                            source,
                        })?;
                    out[index] = Some(bytes);
                }
                Origin::JarEntry { jar, entry } => {
                    by_jar.entry(jar).or_default().push((index, entry));
                }
            }
        }
        for (jar, wanted) in by_jar {
            let mut archive = fs::File::open(jar)
                .and_then(|file| ZipArchive::new(file).map_err(archive_error))
                .map_err(|source| ResourceError {
                    origin: jar.display().to_string(),
                    source,
                })?;
            for (index, entry) in wanted {
                let mut bytes = Vec::new();
                archive
                    .by_name(entry)
                    .map_err(archive_error)
                    .and_then(|file| {
                        file.take(resources[index].size.saturating_add(1))
                            .read_to_end(&mut bytes)
                            .map_err(|e| archive_error(ZipError::Io(e)))
                    })
                    .map_err(|source| ResourceError {
                        origin: resources[index].origin(),
                        source,
                    })?;
                out[index] = Some(bytes);
            }
        }
        resources
            .iter()
            .zip(out)
            .map(|(resource, bytes)| {
                let bytes = bytes.expect("every resource was read");
                if bytes.len() as u64 == resource.size {
                    Ok(bytes)
                } else {
                    Err(ResourceError {
                        origin: resource.origin(),
                        source: io::Error::other("it changed size since the class path was read"),
                    })
                }
            })
            .collect()
    }

    fn problem(&mut self, source: &Path, entry: Option<&str>, kind: ProblemKind) {
        self.problems.push(Problem {
            source: source.to_path_buf(),
            entry: entry.map(str::to_owned),
            kind,
        });
    }

    /// A [`ProblemKind::TooLarge`] for `limit`, which also stops all further loading.
    fn exceeded(&mut self, source: &Path, entry: Option<&str>, limit: String) {
        self.exhausted = true;
        self.problem(source, entry, ProblemKind::TooLarge { limit });
    }

    /// A [`ProblemKind::TooManyEntries`], which also stops all further loading.
    fn too_many_entries(&mut self, source: &Path) {
        self.exhausted = true;
        let limit = self.limits.max_entries;
        self.problem(source, None, ProblemKind::TooManyEntries { limit });
    }

    /// The entries the class path may still hold.
    fn entries_left(&self) -> usize {
        self.limits
            .max_entries
            .checked_sub(self.total_entries)
            .expect("loading stops once the entry cap is passed")
    }

    /// The bytes the class path may still hold.
    fn bytes_left(&self) -> u64 {
        self.limits
            .max_total_bytes
            .checked_sub(self.total_bytes)
            .expect("loading stops once the byte cap is passed")
    }

    /// Adds the files of `folder` whose names end in `.jar` or `.JAR`, in name order, so that
    /// two builds search them alike.
    fn add_wildcard(&mut self, entry: &Path, folder: &Path, visited: &mut FxHashSet<EntryKey>) {
        let shown = folder.display().to_string();
        let names = fs::read_dir(folder).and_then(|listing| {
            listing
                .map(|item| item.map(|item| item.file_name()))
                .collect::<io::Result<Vec<_>>>()
        });
        let mut names = match names {
            Ok(names) => names,
            Err(e) => {
                let kind = match e.kind() {
                    io::ErrorKind::NotFound | io::ErrorKind::NotADirectory => {
                        ProblemKind::WildcardFolderMissing { folder: shown }
                    }
                    _ => ProblemKind::Unreadable {
                        detail: e.to_string(),
                    },
                };
                return self.problem(entry, None, kind);
            }
        };
        names.retain(|name| {
            let name = name.as_encoded_bytes();
            name.ends_with(b".jar") || name.ends_with(b".JAR")
        });
        names.sort();
        let jars: Vec<PathBuf> = names
            .into_iter()
            // A bare `*` names the jars as they are, without `./`.
            .map(|name| {
                if entry == Path::new("*") {
                    PathBuf::from(name)
                } else {
                    folder.join(name)
                }
            })
            // A folder of such a name is searched as a class folder.
            // One that cannot be resolved stays, to be reported.
            .filter(|member| match fs::metadata(member) {
                Ok(meta) => meta.is_file() || meta.is_dir(),
                Err(e) => !is_missing(&e),
            })
            .collect();
        if jars.is_empty() {
            let kind = ProblemKind::NoJarInWildcardFolder { folder: shown };
            return self.problem(entry, None, kind);
        }
        self.wildcard = Some(Wildcard {
            entry: entry.to_path_buf(),
            folder: if entry == Path::new("*") {
                PathBuf::new()
            } else {
                folder.to_path_buf()
            },
            members: jars
                .iter()
                .filter_map(|jar| fs::canonicalize(jar).ok())
                .collect(),
            ..Wildcard::default()
        });
        for jar in jars {
            self.wildcard.as_mut().expect("set above").member =
                fs::canonicalize(&jar).unwrap_or_else(|_| jar.clone());
            self.add_entry(&jar, visited, 0);
            self.wildcard_jars.push(jar);
        }
        let mut wildcard = self.wildcard.take().expect("set above");
        for (at, rival, one_member) in std::mem::take(&mut wildcard.rivals) {
            if wildcard.shared || !one_member {
                let name = self.resources[at].name.clone();
                self.rivals.entry(name).or_default().push(rival);
            }
        }
        for kind in wildcard.problems() {
            self.problem(entry, None, kind);
        }
    }

    /// `depth` counts the manifest `Class-Path` references that led to `path`.
    fn add_entry(&mut self, path: &Path, visited: &mut FxHashSet<EntryKey>, depth: usize) {
        if self.exhausted {
            return;
        }
        // As `java` does, a link named on the command line or found by a wildcard is followed
        // to find what its manifest names, and one that a manifest names is not.
        let linked = depth == 0 && fs::symlink_metadata(path).is_ok_and(|meta| meta.is_symlink());
        let base = fs::canonicalize(path)
            .ok()
            .filter(|_| linked)
            .and_then(|real| real.parent().map(Path::to_path_buf))
            .unwrap_or_else(|| jar_folder(path).to_path_buf());
        let meta = fs::metadata(path);
        let key = if meta.as_ref().is_ok_and(|meta| meta.is_file()) {
            entry_key(path, &base)
        } else {
            entry_key(path, path)
        };
        if let Some(wildcard) = &mut self.wildcard {
            let first = wildcard
                .reached
                .entry(key.clone())
                .or_insert_with(|| wildcard.member.clone());
            wildcard.shared |= *first != wildcard.member;
        }
        if !visited.insert(key) {
            return;
        }
        match meta {
            Err(e) if is_missing(&e) => self.problem(path, None, ProblemKind::MissingEntry),
            Err(e) => {
                let detail = e.to_string();
                self.problem(path, None, ProblemKind::Unreadable { detail });
            }
            Ok(meta) if meta.is_dir() => self.add_directory(path),
            Ok(meta) if meta.is_file() => {
                // A member reached through another's manifest still counts as itself.
                let outer = self.wildcard.as_mut().and_then(|wildcard| {
                    let real = fs::canonicalize(path).ok()?;
                    wildcard
                        .members
                        .contains(&real)
                        .then(|| std::mem::replace(&mut wildcard.member, real))
                });
                self.add_jar(path, &base, meta.len(), visited, depth);
                if let (Some(outer), Some(wildcard)) = (outer, &mut self.wildcard) {
                    wildcard.member = outer;
                }
            }
            Ok(_) => self.problem(path, None, ProblemKind::NotFileOrDirectory),
        }
    }

    /// Shadowing is by path, as the JVM looks a class up by the path its name maps to.
    fn add_class(&mut self, source: &Path, version: Option<u32>, name: String, bytes: Vec<u8>) {
        if name == "module-info" {
            self.module_infos.push(ModuleInfo {
                source: source.to_path_buf(),
                bytes,
            });
        } else if self.seen_classes.insert(name.clone()) {
            if let Some(wildcard) = &mut self.wildcard {
                let held = (
                    self.classes.len(),
                    wildcard.member.clone(),
                    wildcard.label(source),
                );
                wildcard.classes.insert(name.clone(), held);
            }
            self.classes.push(ClassEntry {
                name,
                bytes,
                source: source.to_path_buf(),
                version,
            });
        } else if let Some(wildcard) = &mut self.wildcard
            && let Some((at, member, used)) = wildcard.classes.get(&name)
            && self.classes[*at].bytes != bytes
            && name.rsplit('/').next() != Some("package-info")
        {
            let pair = (used.clone(), wildcard.label(source));
            let one_member = *member == wildcard.member;
            if pair.0 != pair.1 {
                let class = name.replace('/', ".");
                wildcard.differing.push((pair, class, one_member));
            }
        }
    }

    /// A class whose file cannot be read. It shadows later files of its name, as a JVM stops
    /// at the first file it finds.
    fn add_unreadable(
        &mut self,
        source: &Path,
        version: Option<u32>,
        name: String,
        detail: String,
    ) {
        if name != "module-info" && self.seen_classes.insert(name.clone()) {
            self.unreadable
                .push((name, source.to_path_buf(), version, detail));
        }
    }

    pub(crate) fn take_unreadable(&mut self) -> Unreadable {
        std::mem::take(&mut self.unreadable)
    }

    fn add_folder_name(&mut self, name: String, found: String) {
        let file_first = self.resource_index.contains_key(&name);
        if !file_first {
            self.folder_names.entry(name).or_insert(found);
        }
    }

    fn add_resource(&mut self, name: String, size: u64, hidden: bool, origin: Origin) {
        if name
            .strip_prefix(SERVICES)
            .is_some_and(|file| !file.contains('/'))
        {
            self.service_files.push(Resource {
                name: name.clone(),
                size,
                hidden,
                origin: origin.clone(),
            });
        }
        if let Some(wildcard) = &mut self.wildcard {
            match self.resource_index.get(&name) {
                None => {
                    let held = (wildcard.member.clone(), wildcard.label(&origin.source()));
                    wildcard.resources.insert(name.clone(), held);
                }
                Some(&at) => {
                    if let Some((member, used)) = wildcard.resources.get(&name) {
                        let shadowed = wildcard.label(&origin.source());
                        if *used != shadowed {
                            let rival = Rival {
                                used: used.clone(),
                                shadowed,
                                other: Resource {
                                    name: name.clone(),
                                    size,
                                    hidden,
                                    origin: origin.clone(),
                                },
                                folder: wildcard.entry.clone(),
                            };
                            let one_member = *member == wildcard.member;
                            wildcard.rivals.push((at, rival, one_member));
                        }
                    }
                }
            }
        }
        if !self.resource_index.contains_key(&name) {
            self.resource_index
                .insert(name.clone(), self.resources.len());
            let hidden = hidden || has_hidden_component(&name);
            self.resources.push(Resource {
                name,
                size,
                hidden,
                origin,
            });
        }
    }

    /// Every regular file under `root`, in name order. A symbolic link is followed only when its
    /// target lies inside `root`, and a link to a folder that holds it is not. A directory past a [`Limits`] cap is refused as a whole.
    fn add_directory(&mut self, root: &Path) {
        let canonical_root = match fs::canonicalize(root) {
            Ok(path) => path,
            Err(e) => {
                let detail = e.to_string();
                self.problem(root, None, ProblemKind::Unreadable { detail });
                return;
            }
        };
        let mut walk = Walk {
            root: &canonical_root,
            files: Vec::new(),
            outside: Vec::new(),
            folders: Vec::new(),
            loops: Vec::new(),
            open: vec![canonical_root.clone()],
            max_files: self.entries_left(),
            max_depth: self.limits.max_depth,
        };
        match walk.dir(root, 0) {
            Ok(()) => {}
            Err(WalkStop::Entries) => return self.too_many_entries(root),
            Err(WalkStop::Unreadable(path, e)) => {
                let detail = e.to_string();
                return self.problem(&path, None, ProblemKind::Unreadable { detail });
            }
            Err(WalkStop::Depth) => {
                let limit = format!("{}-deep folder", self.limits.max_depth);
                return self.exceeded(root, None, limit);
            }
        }
        let Walk {
            mut files,
            mut outside,
            mut folders,
            mut loops,
            ..
        } = walk;
        folders.sort();
        loops.sort();
        files.sort();
        outside.sort();
        let name_of = |file: &Path| {
            file.strip_prefix(root)
                .ok()
                .and_then(Path::to_str)
                .map(str::to_owned)
        };
        for link in outside {
            if let Some(name) = name_of(&link) {
                self.problem(root, Some(&name), ProblemKind::LinkOutsideRoot);
            }
        }
        for (link, target) in loops {
            if let Some(name) = name_of(&link) {
                let target = target.display().to_string();
                self.problem(root, Some(&name), ProblemKind::LinkToParent { target });
            }
        }
        // Folders count against the limit as files do.
        self.total_entries += folders.len();
        let mut folder_names = Vec::new();
        for folder in folders {
            let Some(name) = name_of(&folder) else {
                continue;
            };
            if names_a_class(&name) {
                self.problem(root, Some(&name), ProblemKind::FolderForClass);
            } else {
                folder_names.push(name);
            }
        }
        self.total_entries += files.len();
        let mut total = 0u64;
        let mut accepted = Vec::new();
        for file in files {
            let Some(name) = name_of(&file) else {
                continue;
            };
            let read = |e: io::Error| ProblemKind::Unreadable {
                detail: e.to_string(),
            };
            let size = match fs::metadata(&file) {
                Ok(meta) => meta.len(),
                Err(e) => {
                    self.problem(root, Some(&name), read(e));
                    continue;
                }
            };
            if size > self.limits.max_entry_bytes {
                let limit = format!("{}-byte entry", self.limits.max_entry_bytes);
                return self.exceeded(root, Some(&name), limit);
            }
            match total.checked_add(size) {
                Some(sum) if sum <= self.bytes_left() => total = sum,
                _ => {
                    let limit = format!("{}-byte class path", self.limits.max_total_bytes);
                    return self.exceeded(root, Some(&name), limit);
                }
            }
            accepted.push((name, size, file));
        }
        self.total_bytes += total;
        for (name, size, file) in accepted {
            match name.strip_suffix(".class").filter(|_| !name_is_meta(&name)) {
                Some(class) => {
                    let mut bytes = Vec::new();
                    match fs::File::open(&file)
                        .and_then(|f| f.take(size.saturating_add(1)).read_to_end(&mut bytes))
                    {
                        Ok(_) if bytes.len() as u64 == size => {
                            self.add_class(root, None, class.to_owned(), bytes);
                        }
                        Ok(_) => self.problem(
                            root,
                            Some(&name),
                            ProblemKind::Unreadable {
                                detail: "changed size while it was read".to_owned(),
                            },
                        ),
                        Err(e) => self.add_unreadable(root, None, class.to_owned(), e.to_string()),
                    }
                }
                None => {
                    // A link's target is what gets read, so its real path decides hiddenness.
                    let hidden = fs::canonicalize(&file).map_or(true, |real| {
                        real.strip_prefix(&canonical_root)
                            .map_or(true, |inner| has_hidden_component(&inner.to_string_lossy()))
                    });
                    self.add_resource(name, size, hidden, Origin::File(file));
                }
            }
        }
        for name in folder_names {
            let found = root.join(&name).display().to_string();
            self.add_folder_name(name, found);
        }
    }

    fn add_jar(
        &mut self,
        jar: &Path,
        base: &Path,
        file_len: u64,
        visited: &mut FxHashSet<EntryKey>,
        depth: usize,
    ) {
        if file_len > self.limits.max_total_bytes {
            let limit = format!("{}-byte class path", self.limits.max_total_bytes);
            return self.exceeded(jar, None, limit);
        }
        let budget = Budget {
            entries: self.entries_left(),
            bytes: self.bytes_left(),
        };
        let contents = match read_jar(jar, self.limits, budget) {
            Ok(contents) => contents,
            Err((entry, kind)) => {
                if matches!(kind, ProblemKind::TooLarge { .. }) {
                    self.exhausted = true;
                }
                self.problem(jar, entry.as_deref(), kind);
                return;
            }
        };
        self.total_entries += contents.entries;
        if depth == 0 {
            self.named_jar_main_class = contents.main_class;
            self.launch_fault = contents.launch_fault;
        }
        if contents.signed {
            self.problem(jar, None, ProblemKind::SignatureNotVerified);
        }
        for (name, version, bytes) in contents.classes {
            match bytes {
                Ok(bytes) => self.add_class(jar, version, name, bytes),
                Err(detail) => self.add_unreadable(jar, version, name, detail),
            }
        }
        self.total_bytes += contents.total_bytes;
        for (name, size, entry) in contents.resources {
            self.add_resource(
                name,
                size,
                false,
                Origin::JarEntry {
                    jar: jar.to_path_buf(),
                    entry,
                },
            );
        }
        // After the jar's own files, which `java` finds before a folder entry of the name.
        for name in contents.folders {
            let found = format!("{}!{name}/", jar.display());
            self.add_folder_name(name, found);
        }
        if !contents.manifest_class_path.is_empty() && depth >= self.limits.max_depth {
            let limit = format!("{}-deep manifest Class-Path chain", self.limits.max_depth);
            return self.exceeded(jar, None, limit);
        }
        for dependency in contents.manifest_class_path {
            // A URL: a fragment is no part of the file's name, and only one that ends in `/`
            // or a `.` segment names a folder.
            let url = dependency.split('#').next().unwrap_or_default();
            if url.is_empty() {
                continue;
            }
            let folder = url == "." || url.ends_with('/') || url.ends_with("/.");
            let Some(decoded) = percent_decode(url) else {
                self.problem(jar, Some(&dependency), ProblemKind::MalformedManifestEntry);
                continue;
            };
            if let Some(written) = without_parents(url) {
                let kind = ProblemKind::ManifestEntryHasParent { written };
                self.problem(jar, Some(&dependency), kind);
                continue;
            }
            match inside_folder(base, &decoded) {
                // What is there but is the other kind of thing is passed over.
                Some(path) if is_other_kind(&path, folder) => {}
                // `java` finds the classes of such a jar and none of its resources.
                Some(path) if url != dependency && path.is_file() => self.problem(
                    jar,
                    Some(&dependency),
                    ProblemKind::ManifestEntryHasFragment,
                ),
                Some(path) => {
                    self.followed_manifest_entries.push(path.clone());
                    self.add_entry(&path, visited, depth + 1);
                }
                None => self.problem(
                    jar,
                    Some(&dependency),
                    ProblemKind::ManifestEntryOutsideJarFolder,
                ),
            }
        }
    }
}

/// The relative URL `entry` without its `..` segments, when it has some and stays where it
/// starts; `./` for the folder itself. The other segments stay as written.
fn without_parents(entry: &str) -> Option<String> {
    let mut kept = Vec::new();
    let mut parents = false;
    if entry.starts_with('/') || entry.contains(':') {
        return None;
    }
    for segment in entry.split('/') {
        match percent_decode(segment)?.as_str() {
            ".." => {
                parents = true;
                kept.pop()?;
            }
            "." | "" => {}
            decoded if decoded.contains('/') => return None,
            _ => kept.push(segment),
        }
    }
    let slash = if entry.ends_with('/') { "/" } else { "" };
    parents.then(|| match kept.as_slice() {
        [] => "./".to_owned(),
        kept => format!("{}{slash}", kept.join("/")),
    })
}

/// Whether there is something at `path` that a URL for a folder, or for a file, does not name.
fn is_other_kind(path: &Path, folder: bool) -> bool {
    let bare: PathBuf = path.components().collect();
    fs::metadata(bare).is_ok_and(|meta| {
        if folder {
            !meta.is_dir()
        } else {
            meta.is_dir()
        }
    })
}

/// Whether a file named on the command line is a class file and not a jar, told by its first
/// bytes. A `.class` file that starts like neither is taken for a damaged class.
pub fn is_class_file(path: &Path) -> bool {
    if !fs::metadata(path).is_ok_and(|meta| meta.is_file()) {
        return false;
    }
    let mut magic = Vec::new();
    let read = fs::File::open(path).and_then(|file| file.take(4).read_to_end(&mut magic));
    if read.is_err() {
        return path.extension().is_some_and(|e| e == "class");
    }
    magic == [0xCA, 0xFE, 0xBA, 0xBE]
        || !magic.starts_with(b"PK") && path.extension().is_some_and(|e| e == "class")
}

/// Whether an error says that nothing is there, which `java` passes over.
fn is_missing(e: &io::Error) -> bool {
    matches!(
        e.kind(),
        io::ErrorKind::NotFound | io::ErrorKind::NotADirectory
    )
}

/// Whether `entry` stands for the jars of a folder.
pub fn is_wildcard(entry: &Path) -> bool {
    wildcard_folder(entry).is_some()
}

/// The folder whose jars `entry` stands for, when its last component is `*` and no file has that
/// name, as the `java` command reads a class path.
fn wildcard_folder(entry: &Path) -> Option<&Path> {
    let bytes = entry.as_os_str().as_encoded_bytes();
    let wild = bytes == b"*" || bytes.ends_with(b"/*");
    if !wild || entry.exists() {
        return None;
    }
    match entry.parent() {
        Some(folder) if !folder.as_os_str().is_empty() => Some(folder),
        _ => Some(Path::new(".")),
    }
}

/// The folder a jar's manifest `Class-Path` entries resolve against; `.` for a bare file name.
fn jar_folder(jar: &Path) -> &Path {
    match jar.parent() {
        Some(parent) if !parent.as_os_str().is_empty() => parent,
        _ => Path::new("."),
    }
}

/// Whether a `/`-separated name has a component starting with `.`.
fn has_hidden_component(name: &str) -> bool {
    name.split('/').any(|c| c.starts_with('.'))
}

/// A manifest `Class-Path` entry, a relative URL, with its `%XX` escapes decoded; `None` when an
/// escape is malformed or the result is not UTF-8 or holds NUL.
fn percent_decode(entry: &str) -> Option<String> {
    let bytes = entry.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            let digits = bytes.get(i + 1..i + 3)?;
            if !digits.iter().all(u8::is_ascii_hexdigit) {
                return None;
            }
            let hex = std::str::from_utf8(digits).expect("hex digits are ASCII");
            out.push(u8::from_str_radix(hex, 16).expect("two hex digits"));
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).ok().filter(|s| !s.contains('\0'))
}

/// `base/entry` when it stays inside `base`: a relative entry with no URL scheme and no `..`
/// components whose target, if it exists, does not leave `base` through a symbolic link. A
/// `base` that cannot be resolved contains nothing.
fn inside_folder(base: &Path, entry: &str) -> Option<PathBuf> {
    let has_scheme = entry.split_once(':').is_some_and(|(scheme, _)| {
        scheme.starts_with(|c: char| c.is_ascii_alphabetic())
            && scheme
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || matches!(c, '+' | '-' | '.'))
    });
    if has_scheme {
        return None;
    }
    let relative = Path::new(entry);
    let plain = relative.components().all(|c| {
        matches!(
            c,
            std::path::Component::Normal(_) | std::path::Component::CurDir
        )
    });
    if !plain {
        return None;
    }
    let canonical_base = fs::canonicalize(base).ok()?;
    let path = base.join(relative);
    // Without a final `/`, so that a file named with one is still found and judged.
    let bare: PathBuf = path.components().collect();
    match fs::canonicalize(bare) {
        Ok(target) if target.starts_with(&canonical_base) => Some(path),
        Ok(_) => None,
        // A missing target is reported as missing when it is opened.
        Err(e) if e.kind() == io::ErrorKind::NotFound => Some(path),
        Err(_) => None,
    }
}

/// Why a directory walk stopped early.
enum WalkStop {
    Entries,
    Depth,
    /// A folder that cannot be listed, or a path that cannot be resolved.
    Unreadable(PathBuf, io::Error),
}

/// Collects the regular files under a class path directory, and the symbolic links whose target
/// lies outside it, stopping once either exceeds its cap.
struct Walk<'a> {
    root: &'a Path,
    files: Vec<PathBuf>,
    outside: Vec<PathBuf>,
    folders: Vec<PathBuf>,
    /// Links to a folder that holds them, and where they lead.
    loops: Vec<(PathBuf, PathBuf)>,
    /// The real paths of the folders being walked, so that a link to one of them ends there.
    open: Vec<PathBuf>,
    max_files: usize,
    max_depth: usize,
}

impl Walk<'_> {
    fn dir(&mut self, dir: &Path, depth: usize) -> Result<(), WalkStop> {
        let unreadable = |path: &Path, e| WalkStop::Unreadable(path.to_path_buf(), e);
        for entry in fs::read_dir(dir).map_err(|e| unreadable(dir, e))? {
            let entry = entry.map_err(|e| unreadable(dir, e))?;
            let path = entry.path();
            let kind = entry.file_type().map_err(|e| unreadable(&path, e))?;
            if kind.is_dir() {
                self.folder(path, depth)?;
            } else if kind.is_file() {
                self.files.push(path);
            } else if kind.is_symlink() {
                match fs::canonicalize(&path) {
                    Ok(target) if !target.starts_with(self.root) => self.outside.push(path),
                    Ok(target) if target.is_file() => self.files.push(path),
                    Ok(target) if target.is_dir() => self.folder(path, depth)?,
                    Ok(_) => {}
                    // A link that points nowhere is no file, as to `java`.
                    Err(e) if e.kind() == io::ErrorKind::NotFound => {}
                    Err(e) => return Err(unreadable(&path, e)),
                }
            }
            if self.files.len() + self.outside.len() + self.folders.len() > self.max_files {
                return Err(WalkStop::Entries);
            }
        }
        Ok(())
    }

    fn folder(&mut self, path: PathBuf, depth: usize) -> Result<(), WalkStop> {
        let real = match fs::canonicalize(&path) {
            Ok(real) => real,
            Err(e) => return Err(WalkStop::Unreadable(path, e)),
        };
        if self.open.contains(&real) {
            self.loops.push((path, real));
            return Ok(());
        }
        if depth >= self.max_depth {
            return Err(WalkStop::Depth);
        }
        self.folders.push(path.clone());
        self.open.push(real);
        self.dir(&path, depth + 1)?;
        self.open.pop();
        Ok(())
    }
}

/// What `java` reads of a manifest.
#[derive(Debug, Default)]
struct Manifest {
    /// `Main-Class` of the main section, as `pkg/Name`.
    main_class: Option<String>,
    multi_release: bool,
    class_path: Vec<String>,
    /// What is wrong with a last line of the main section that has no newline, which `java -cp`
    /// passes over and `java -jar` refuses the jar for.
    last_line: Option<LastLine>,
}

#[derive(Debug, Clone, Copy)]
enum LastLine {
    NoHeader,
    Long,
}

/// The most bytes of a manifest line `java` takes, its first line end byte included.
const MANIFEST_LINE: usize = 512;

/// The name and value of a `Name: value` line.
fn header(line: &[u8]) -> Option<(&[u8], &[u8])> {
    let colon = line.iter().position(|&b| b == b':')?;
    let (name, rest) = line.split_at(colon);
    let value = rest.strip_prefix(b": ")?;
    let named = (1..=70).contains(&name.len())
        && name
            .iter()
            .all(|&b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_');
    named.then_some((name, value))
}

/// A named section of a manifest while it is read.
#[derive(Default)]
struct Section {
    name: Vec<u8>,
    /// Whether a continuation line adds to the name.
    in_name: bool,
    /// The headers after `Name:`, in lower case, with their lines.
    headers: Vec<(Vec<u8>, usize)>,
}

impl Section {
    /// Adds the headers to those of the sections of this name, noting the first repeat.
    fn merge(
        self,
        sections: &mut FxHashMap<Vec<u8>, FxHashSet<Vec<u8>>>,
        repeated: &mut Option<usize>,
    ) {
        let seen = sections.entry(self.name).or_default();
        for (header, line) in self.headers {
            if !seen.insert(header) {
                repeated.get_or_insert(line);
            }
        }
    }
}

/// `bytes` as `java` reads a manifest, or why it is refused. A line ends with CR, LF or CRLF, and
/// one without an end does not count.
fn parse_manifest(bytes: &[u8]) -> Result<Manifest, String> {
    let mut manifest = Manifest::default();
    // The main section's headers, each with its continuation lines joined on.
    let mut headers: Vec<(&[u8], Vec<u8>)> = Vec::new();
    let mut in_main = true;
    let mut opens_section = false;
    // For the repeated header that upsets `java`: the names of the section read so far, the first
    // line that repeats one, and whether any section has a header that makes `java` care.
    let mut names = FxHashSet::default();
    let mut repeated = None;
    // `java` merges the sections of one `Name`, so their headers are looked at together.
    let mut sections: FxHashMap<Vec<u8>, FxHashSet<Vec<u8>>> = FxHashMap::default();
    let mut section = Section::default();
    let mut searched = false;
    let mut continues = false;
    // Whether some line reads `Multi-Release: true` and no text continues it, which `java`
    // asks for beside the attribute's value.
    let mut flag_line = false;
    let mut after_flag_line = false;
    let mut rest = bytes;
    let mut number = 0;
    while let Some(end) = rest.iter().position(|&b| b == b'\r' || b == b'\n') {
        number += 1;
        if end >= MANIFEST_LINE {
            return Err(format!("line {number} is {MANIFEST_LINE} bytes or more"));
        }
        let line = &rest[..end];
        // A CR in the last byte a line may take leaves its LF as an empty line.
        let crlf = rest[end..].starts_with(b"\r\n") && end + 1 < MANIFEST_LINE;
        rest = &rest[end + 1 + usize::from(crlf)..];

        let continuation = line.strip_prefix(b" ");
        if after_flag_line && continuation.is_none_or(<[u8]>::is_empty) {
            flag_line = true;
        }
        after_flag_line = line.eq_ignore_ascii_case(b"Multi-Release: true");

        if line.is_empty() {
            in_main = false;
            opens_section = true;
            std::mem::take(&mut section).merge(&mut sections, &mut repeated);
            names.clear();
            continues = false;
        } else if let Some(more) = continuation {
            if !continues {
                return Err(format!(
                    "line {number} starts with a space and continues no header"
                ));
            }
            if in_main && let Some((_, value)) = headers.last_mut() {
                value.extend_from_slice(more);
            } else if section.in_name {
                section.name.extend_from_slice(more);
            }
        } else {
            let Some((name, value)) = header(line) else {
                return Err(format!(
                    "line {number} is not a `Name: value` header, with a space after the colon"
                ));
            };
            if opens_section && !name.eq_ignore_ascii_case(b"Name") {
                return Err(format!(
                    "line {number} opens a section and is not a `Name:` header"
                ));
            }
            let name_key = name.to_ascii_lowercase();
            searched |= matches!(name_key.as_slice(), b"class-path" | b"multi-release");
            section.in_name = std::mem::take(&mut opens_section);
            if section.in_name {
                section.name = value.to_vec();
            } else if !in_main {
                section.headers.push((name_key.clone(), number));
            }
            if !names.insert(name_key) {
                repeated.get_or_insert(number);
            }
            continues = true;
            if in_main {
                headers.push((name, value.to_vec()));
            }
        }
    }
    // What an unfinished continuation would have added to is not what `java` reads.
    if in_main && rest.starts_with(b" ") {
        return Err(format!(
            "line {} continues the line before and ends without a newline",
            number + 1
        ));
    }
    section.merge(&mut sections, &mut repeated);
    flag_line |= after_flag_line;
    manifest.last_line = if !in_main || rest.is_empty() {
        None
    } else if rest.len() >= MANIFEST_LINE {
        Some(LastLine::Long)
    } else {
        header(rest).is_none().then_some(LastLine::NoHeader)
    };

    // With one of these headers, `java -cp` reads a manifest before it searches the jar, and a
    // warning about a repeated header then makes it take the jar's classes from later entries.
    if let Some(number) = repeated.filter(|_| searched) {
        return Err(format!(
            "line {number} repeats a header of its section, which makes `java` search the class \
             path out of order; write each header once"
        ));
    }

    let mut multi_release = false;
    for (name, value) in headers {
        let value = String::from_utf8_lossy(&value);
        match name.to_ascii_lowercase().as_slice() {
            b"main-class" => {
                // Every control byte and space around the name goes; no other blank does.
                let class = value.trim_matches(|c| c <= ' ').replace('.', "/");
                manifest.main_class = (!class.is_empty()).then_some(class);
            }
            b"multi-release" => multi_release = value.eq_ignore_ascii_case("true"),
            b"class-path" => {
                manifest.class_path = value.split_ascii_whitespace().map(str::to_owned).collect();
                if manifest
                    .class_path
                    .iter()
                    .flat_map(|e| e.bytes())
                    .any(|b| b < b' ')
                {
                    return Err("a Class-Path entry holds a control character".to_owned());
                }
            }
            _ => {}
        }
    }
    manifest.multi_release = multi_release && flag_line;
    Ok(manifest)
}

/// A class of a jar: the name its path gives, the version folder its entry is in, and its bytes
/// or why they cannot be read.
type JarClass = (String, Option<u32>, Result<Vec<u8>, String>);

struct JarContents {
    /// Every entry in the central directory, counted against [`Limits::max_entries`].
    entries: usize,
    classes: Vec<JarClass>,
    /// Resource name, size and the entry that holds it.
    resources: Vec<(String, u64, String)>,
    /// The names of folder entries, without the `/`.
    folders: Vec<String>,
    manifest_class_path: Vec<String>,
    /// `Main-Class` from the manifest, as `pkg/Name`.
    main_class: Option<String>,
    launch_fault: Option<&'static str>,
    signed: bool,
    total_bytes: u64,
}

type JarError = (Option<String>, ProblemKind);

/// What the class path still allows.
struct Budget {
    entries: usize,
    bytes: u64,
}

/// The most one read of an entry unpacks.
const UNPACK_CHUNK: usize = 8 << 10;

/// Appends what `entry` unpacks to `into`, which keeps what came before a failure. `chunk` is
/// the room for one read.
fn unpack(
    entry: &mut impl Read,
    chunk: &mut [u8; UNPACK_CHUNK],
    into: &mut Vec<u8>,
) -> io::Result<()> {
    loop {
        match entry.read(chunk) {
            Ok(0) => return Ok(()),
            Ok(read) => into.extend_from_slice(&chunk[..read]),
            Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
            Err(e) => return Err(e),
        }
    }
}

/// What a failed read of a jar says: the system's words, or ours for damaged data, never the
/// archive library's.
fn damage(e: &io::Error) -> String {
    if e.raw_os_error().is_some() {
        e.to_string()
    } else {
        "its data is damaged".to_owned()
    }
}

fn archive_error(e: ZipError) -> io::Error {
    match e {
        ZipError::Io(e) if e.raw_os_error().is_some() => e,
        _ => io::Error::other("its data is damaged"),
    }
}

fn damaged_entry(e: ZipError) -> ProblemKind {
    ProblemKind::Malformed {
        detail: damage(&archive_error(e)),
    }
}

/// Reads a jar within `budget`.
fn read_jar(jar: &Path, limits: Limits, budget: Budget) -> Result<JarContents, JarError> {
    let malformed = |detail: String| (None, ProblemKind::Malformed { detail });
    let mut file = fs::File::open(jar).map_err(|e| {
        let detail = e.to_string();
        (None, ProblemKind::Unreadable { detail })
    })?;
    let mut magic = Vec::new();
    file.by_ref()
        .take(2)
        .read_to_end(&mut magic)
        .map_err(|e| malformed(e.to_string()))?;
    let mut archive = ZipArchive::new(file).map_err(|e| {
        malformed(match e {
            ZipError::Io(e) if e.raw_os_error().is_some() => e.to_string(),
            _ if magic.is_empty() => "the file is empty".to_owned(),
            _ if magic != b"PK" => "it is not a zip archive".to_owned(),
            _ => "the archive is cut short or damaged".to_owned(),
        })
    })?;
    if archive.len() > budget.entries {
        return Err((
            None,
            ProblemKind::TooLarge {
                limit: format!("{} entries", limits.max_entries),
            },
        ));
    }
    // The archive keys entries by name, so only the fact of a duplicate survives, not which.
    if archive.has_duplicate_names() {
        return Err((None, ProblemKind::DuplicateEntry));
    }

    // Every entry of the manifest's name in any case. `java` takes the values of the last, and
    // `java -jar` also reads the one of the exact name.
    let mut manifests: Vec<(String, Vec<u8>)> = Vec::new();
    let mut exact_manifest = false;
    let mut signed = false;
    let mut entries = Vec::new();
    let mut folder_entries = Vec::new();
    let mut total = 0u64;
    let mut chunk = [0; UNPACK_CHUNK];
    for index in 0..archive.len() {
        // The header is checked before anything is decompressed.
        let name = {
            let listed = archive
                .name_for_index(index)
                .and_then(Result::ok)
                .map(|name| name.into_owned());
            let raw = archive
                .by_index_raw(index)
                .map_err(|e| (listed, damaged_entry(e)))?;
            let Ok(name) = String::from_utf8(raw.name_raw().to_vec()) else {
                return Err((None, ProblemKind::UnsafeEntryName));
            };
            if !safe_entry_name(&name) {
                return Err((Some(name), ProblemKind::UnsafeEntryName));
            }
            if raw.is_dir() {
                folder_entries.push(name);
                continue;
            }
            if raw.encrypted() {
                return Err((Some(name), ProblemKind::Encrypted));
            }
            let method = raw.compression();
            if method != CompressionMethod::Stored && method != CompressionMethod::Deflated {
                #[allow(deprecated, reason = "the number is what the archive holds")]
                let method = method.to_u16().to_string();
                return Err((Some(name), ProblemKind::UnsupportedCompression { method }));
            }
            name
        };
        let mut file = archive
            .by_index(index)
            .map_err(|e| (Some(name.clone()), damaged_entry(e)))?;
        let too_large = |limit: String| (Some(name.clone()), ProblemKind::TooLarge { limit });
        let upper = name.to_ascii_uppercase();
        let is_manifest = upper == "META-INF/MANIFEST.MF";
        if let Some(file_name) = upper.strip_prefix("META-INF/")
            && !file_name.contains('/')
            && [".SF", ".RSA", ".DSA", ".EC"]
                .iter()
                .any(|s| file_name.ends_with(s))
        {
            signed = true;
        }
        exact_manifest |= name == "META-INF/MANIFEST.MF";
        let logical = versioned_name(&name).1;
        let is_class = logical.ends_with(".class") && !name_is_meta(logical);
        // Class bytes and the manifest are read now, other entries only when embedded. Either
        // way the size counted is what decompression produced, or the header's for unread ones.
        let mut unpacked = None;
        let bytes = if is_class || is_manifest {
            // No further than one byte past what the limits still allow, whatever the header says.
            let allowed = limits.max_entry_bytes.min(budget.bytes - total);
            let mut bytes = Vec::new();
            let read = unpack(
                &mut file.by_ref().take(allowed.saturating_add(1)),
                &mut chunk,
                &mut bytes,
            );
            match read {
                Ok(()) => {
                    unpacked = Some(bytes.len() as u64);
                    Some(Ok(bytes))
                }
                // A damaged class entry matters only to a program that asks for the class. The
                // read that failed may have unpacked up to a chunk that it did not hand over.
                Err(e) if is_class => {
                    unpacked = Some(bytes.len() as u64 + UNPACK_CHUNK as u64);
                    Some(Err(damage(&e)))
                }
                Err(e) => {
                    let detail = damage(&e);
                    return Err((Some(name.clone()), ProblemKind::Malformed { detail }));
                }
            }
        } else {
            None
        };
        let size = unpacked.unwrap_or_else(|| file.size());
        if size > limits.max_entry_bytes {
            return Err(too_large(format!("{}-byte entry", limits.max_entry_bytes)));
        }
        match total.checked_add(size) {
            Some(sum) if sum <= budget.bytes => total = sum,
            _ => {
                return Err(too_large(format!(
                    "{}-byte class path",
                    limits.max_total_bytes
                )));
            }
        }
        match bytes {
            Some(Ok(bytes)) if is_manifest => {
                manifests.push((name.clone(), bytes));
                entries.push((name, size, None));
            }
            bytes => entries.push((name, size, bytes)),
        }
    }
    // `java` looks `X` up as the entry `X/` when there is no `X`.
    let mut folders = Vec::new();
    for mut name in folder_entries {
        name.pop();
        if archive.index_for_name(&name).is_some() || name.starts_with("META-INF/versions/") {
            continue;
        }
        if names_a_class(&name) {
            return Err((Some(format!("{name}/")), ProblemKind::FolderForClass));
        }
        folders.push(name);
    }
    let has_manifest = !manifests.is_empty();
    let mut manifest = Manifest::default();
    let mut last_line = None;
    for (name, bytes) in manifests {
        manifest = parse_manifest(&bytes)
            .map_err(|detail| (Some(name), ProblemKind::MalformedManifest { detail }))?;
        last_line = last_line.or(manifest.last_line);
    }
    let launch_fault = if has_manifest && !exact_manifest {
        Some("its manifest entry has to be named exactly META-INF/MANIFEST.MF")
    } else {
        last_line.map(|fault| match fault {
            LastLine::NoHeader => {
                "its manifest's last line ends without a newline and is no header"
            }
            LastLine::Long => {
                "its manifest's last line is 512 bytes or more without a newline; fold the value and \
                 end the line"
            }
        })
    };

    // In a multi-release jar the newest versioned entry replaces the base one; in any other jar
    // versioned entries are ordinary resources under META-INF.
    let mut chosen: FxHashMap<String, (u32, usize)> = FxHashMap::default();
    let mut order = Vec::new();
    for (index, (name, ..)) in entries.iter().enumerate() {
        let (version, logical) = if manifest.multi_release {
            versioned_name(name)
        } else {
            (0, name.as_str())
        };
        match chosen.get(logical) {
            Some((v, _)) if *v >= version => {}
            Some(_) => {
                chosen.insert(logical.to_owned(), (version, index));
            }
            None => {
                order.push(logical.to_owned());
                chosen.insert(logical.to_owned(), (version, index));
            }
        }
    }
    let mut classes = Vec::new();
    let mut resources = Vec::new();
    for logical in order {
        let (version, index) = chosen[&logical];
        let (entry, size, bytes) = &mut entries[index];
        match logical.strip_suffix(".class") {
            Some(class) if !name_is_meta(&logical) => {
                let version = (version > 0).then_some(version);
                let bytes = bytes.take().expect("class bytes read");
                classes.push((class.to_owned(), version, bytes));
            }
            _ => resources.push((logical, *size, entry.clone())),
        }
    }
    Ok(JarContents {
        entries: archive.len(),
        classes,
        resources,
        folders,
        manifest_class_path: manifest.class_path,
        main_class: manifest.main_class,
        launch_fault,
        signed,
        total_bytes: total,
    })
}

fn name_is_meta(name: &str) -> bool {
    name.starts_with("META-INF/")
}

/// Whether `java` can look `name` up as a class: `.class` after segments that hold no `.`.
fn names_a_class(name: &str) -> bool {
    name.strip_suffix(".class").is_some_and(|class| {
        !name_is_meta(name) && class.split('/').all(|c| !c.is_empty() && !c.contains('.'))
    })
}

/// For `META-INF/versions/N/rest` with `8 <= N <= 25` written without leading zeros or a sign,
/// `(N, rest)`; otherwise `(0, name)`.
fn versioned_name(name: &str) -> (u32, &str) {
    let Some(rest) = name.strip_prefix("META-INF/versions/") else {
        return (0, name);
    };
    let Some((number, rest)) = rest.split_once('/') else {
        return (0, name);
    };
    let canonical = !number.starts_with('0') && number.bytes().all(|b| b.is_ascii_digit());
    match number.parse::<u32>() {
        Ok(n) if canonical && (8..=JAVA_RELEASE).contains(&n) && !rest.is_empty() => (n, rest),
        _ => (0, name),
    }
}

/// A relative name with no `.`, `..` or empty components, no backslash and no NUL.
fn safe_entry_name(name: &str) -> bool {
    let name = name.strip_suffix('/').unwrap_or(name);
    !name.is_empty()
        && !name.contains(['\\', '\0'])
        && name
            .split('/')
            .all(|c| !c.is_empty() && c != "." && c != "..")
}

impl crate::resources::ResourceProvider for Classpath {
    fn listing(&self) -> Vec<crate::resources::ResourceListing> {
        self.resources
            .iter()
            .map(|r| crate::resources::ResourceListing {
                name: r.name.clone(),
                size: r.size,
                origin: r.origin(),
                hidden: r.hidden,
            })
            .collect()
    }

    fn read_resources(&self, names: &[String]) -> Result<Vec<Vec<u8>>, ResourceError> {
        let resources: Vec<&Resource> = names
            .iter()
            .map(|name| {
                let index = self.resource_index[name.as_str()];
                &self.resources[index]
            })
            .collect();
        self.read(&resources)
    }

    fn service_files(
        &self,
        services: &[String],
    ) -> Result<Vec<Vec<crate::resources::ServiceFile>>, ResourceError> {
        let wanted: FxHashMap<&str, usize> = services
            .iter()
            .enumerate()
            .map(|(i, service)| (service.as_str(), i))
            .collect();
        let (slots, files): (Vec<usize>, Vec<&Resource>) = self
            .service_files
            .iter()
            .filter_map(|file| {
                let service = file.name.strip_prefix(SERVICES).expect("a service file");
                wanted.get(service).map(|&slot| (slot, file))
            })
            .unzip();
        let mut out = vec![Vec::new(); services.len()];
        for ((slot, file), bytes) in slots.into_iter().zip(&files).zip(self.read(&files)?) {
            out[slot].push(crate::resources::ServiceFile {
                origin: file.origin(),
                bytes,
            });
        }
        Ok(out)
    }

    fn resource_notes(&self, name: &str) -> Vec<String> {
        let mut notes = Vec::new();
        let used = self.resource_index.get(name).map(|&at| &self.resources[at]);
        if let Some(folder) = self.folder_names.get(name) {
            let here = match used {
                Some(file) => format!("{} is used", file.origin()),
                None => "nothing is found".to_owned(),
            };
            notes.push(format!(
                "{folder}: warning: `java` finds this folder as resource \"{name}\"; a folder is \
                 no resource in the compiled program, so {here}"
            ));
        }
        // A file that cannot be read again is reported when it is embedded.
        if let Some(used) = used
            && let Some(rivals) = self.rivals.get(name)
            && let Some(rival) = rivals.iter().find(|rival| {
                let bytes = self.read(&[used, &rival.other]);
                bytes.is_ok_and(|bytes| bytes[0] != bytes[1])
            })
        {
            notes.push(format!(
                "{}: warning: {name} differs in {} and {}; {} is used.",
                rival.folder.display(),
                rival.used,
                rival.shadowed,
                rival.used
            ));
        }
        notes
    }

    fn module_provides(&self) -> Vec<crate::resources::ModuleProvides> {
        self.module_infos
            .iter()
            .flat_map(declared_provides)
            .collect()
    }
}

/// The providers a module descriptor declares. A descriptor that does not parse declares
/// nothing, since `java -cp` never reads it.
fn declared_provides(info: &ModuleInfo) -> Vec<crate::resources::ModuleProvides> {
    let Ok(class) = ClassFile::from_slice(&info.bytes) else {
        return Vec::new();
    };
    let pool = &class.constant_pool;
    let text = |index| {
        let name = pool.try_get_utf8(index).ok()?;
        Some(name.to_str_lossy().into_owned())
    };
    let class_name = |index| match pool.try_get(index) {
        Ok(Constant::Class(name)) => text(*name),
        _ => None,
    };
    let mut out = Vec::new();
    for attribute in &class.attributes {
        let Attribute::Module { module, .. } = attribute else {
            continue;
        };
        let Ok(Constant::Module(name)) = pool.try_get(module.module_name_index) else {
            continue;
        };
        let Some(module_name) = text(*name) else {
            continue;
        };
        for provides in &module.provides {
            let Some(service) = class_name(provides.index) else {
                continue;
            };
            for provider in provides.with_index.iter().filter_map(|&i| class_name(i)) {
                out.push(crate::resources::ModuleProvides {
                    source: info.source.display().to_string(),
                    module: module_name.clone(),
                    service: service.clone(),
                    provider,
                });
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use std::io::Write;

    use zip::{ZipWriter, write::SimpleFileOptions};

    use super::*;

    fn write_jar(path: &Path, entries: &[(&str, &[u8])], method: CompressionMethod) {
        let mut writer = ZipWriter::new(fs::File::create(path).unwrap());
        let options = SimpleFileOptions::default().compression_method(method);
        for (name, bytes) in entries {
            writer.start_file(*name, options).unwrap();
            writer.write_all(bytes).unwrap();
        }
        writer.finish().unwrap();
    }

    /// Replaces every occurrence of `from` with `to`, which has the same length, in both the
    /// local and the central headers.
    fn patch(path: &Path, from: &[u8], to: &[u8]) {
        assert_eq!(from.len(), to.len());
        let mut bytes = fs::read(path).unwrap();
        let mut found = 0;
        for i in 0..=bytes.len() - from.len() {
            if &bytes[i..i + from.len()] == from {
                bytes[i..i + from.len()].copy_from_slice(to);
                found += 1;
            }
        }
        assert!(found >= 2, "expected {from:?} in both headers");
        fs::write(path, bytes).unwrap();
    }

    /// Sets a 16-bit field at `local` bytes into each local header and `central` bytes into
    /// each central directory header.
    fn patch_header_field(path: &Path, local: usize, central: usize, value: u16) {
        let mut bytes = fs::read(path).unwrap();
        for i in 0..bytes.len() - 4 {
            let offset = match &bytes[i..i + 4] {
                [0x50, 0x4b, 0x03, 0x04] => local,
                [0x50, 0x4b, 0x01, 0x02] => central,
                _ => continue,
            };
            bytes[i + offset..i + offset + 2].copy_from_slice(&value.to_le_bytes());
        }
        fs::write(path, bytes).unwrap();
    }

    fn class_bytes<'a>(cp: &'a Classpath, name: &str) -> Option<&'a [u8]> {
        cp.classes
            .iter()
            .find(|c| c.name == name)
            .map(|c| c.bytes.as_slice())
    }

    fn only_problem(cp: &Classpath) -> &ProblemKind {
        let [problem] = cp.problems.as_slice() else {
            panic!("expected one problem, got {:?}", cp.problems);
        };
        &problem.kind
    }

    #[test]
    fn split_reads_an_empty_element_as_the_current_directory() {
        assert_eq!(
            split("a::b.jar"),
            vec![
                PathBuf::from("a"),
                PathBuf::from("."),
                PathBuf::from("b.jar")
            ]
        );
    }

    #[test]
    fn a_wildcard_entry_takes_the_jars_of_its_folder_in_name_order() {
        let dir = tempfile::tempdir().expect("temp dir");
        let lib = dir.path().join("lib");
        fs::create_dir_all(lib.join("folder.jar")).expect("a folder named like a jar");
        for name in ["b.jar", "a.JAR", ".hidden.jar", "c.Jar", "d.zip"] {
            write_jar(
                &lib.join(name),
                &[("p/Same.class", name.as_bytes())],
                CompressionMethod::Stored,
            );
        }
        fs::write(lib.join("Loose.class"), b"loose").expect("a class file");
        std::os::unix::fs::symlink("gone", lib.join("broken.jar")).expect("a broken link");

        let cp = Classpath::load(&[lib.join("*")]);
        // A folder of such a name is searched too, as a class folder.
        let jars = [".hidden.jar", "a.JAR", "b.jar", "folder.jar"].map(|name| lib.join(name));
        assert_eq!(cp.wildcard_jars, jars);
        assert_eq!(class_bytes(&cp, "p/Same"), Some(&b".hidden.jar"[..]));
        assert_eq!(class_bytes(&cp, "Loose"), None);
        // The three jars hold different files for `p/Same`.
        assert_eq!(cp.problems.len(), 2);

        // A file of that name is the entry itself.
        write_jar(
            &lib.join("*"),
            &[("p/Star.class", b"star")],
            CompressionMethod::Stored,
        );
        let cp = Classpath::load(&[lib.join("*")]);
        assert_eq!(cp.wildcard_jars, Vec::<PathBuf>::new());
        assert_eq!(class_bytes(&cp, "p/Star"), Some(&b"star"[..]));
    }

    /// A jar in `lib` holding `files`, each with its contents.
    fn jar_of(lib: &Path, name: &str, files: &[(&str, &str)]) {
        let entries: Vec<(&str, &[u8])> = files
            .iter()
            .map(|(name, text)| (*name, text.as_bytes()))
            .collect();
        write_jar(&lib.join(name), &entries, CompressionMethod::Stored);
    }

    fn lines(cp: &Classpath) -> Vec<String> {
        cp.problems.iter().map(ToString::to_string).collect()
    }

    #[test]
    fn differing_classes_of_two_wildcard_jars_are_named_once_a_pair() {
        let dir = tempfile::tempdir().expect("temp dir");
        let lib = dir.path().join("lib");
        fs::create_dir(&lib).expect("lib");
        jar_of(
            &lib,
            "a.jar",
            &[
                ("p/Z.class", "a"),
                ("p/Dep.class", "a"),
                ("p/One.class", "a"),
            ],
        );
        jar_of(&lib, "b.jar", &[("p/Z.class", "b"), ("p/Dep.class", "b")]);
        jar_of(&lib, "c.jar", &[("p/One.class", "c"), ("p/Own.class", "c")]);
        // Only `b.jar` and `d.jar` hold `Own`, which `c.jar` was first to define.
        jar_of(&lib, "d.jar", &[("p/Own.class", "d")]);
        let entry = lib.join("*");
        let cp = Classpath::load(std::slice::from_ref(&entry));
        let entry = entry.display();
        assert_eq!(
            lines(&cp),
            [
                format!(
                    "{entry}: warning: p.Dep and 1 other class differ in a.jar and b.jar; \
                     those of a.jar are used."
                ),
                format!("{entry}: warning: p.One differs in a.jar and c.jar; a.jar is used."),
                format!("{entry}: warning: p.Own differs in c.jar and d.jar; c.jar is used."),
            ]
        );
        assert!(!cp.refused());
    }

    #[test]
    fn same_contents_descriptors_and_versions_do_not_differ() {
        let dir = tempfile::tempdir().expect("temp dir");
        let lib = dir.path().join("lib");
        fs::create_dir(&lib).expect("lib");
        for (name, text) in [("a.jar", "a"), ("b.jar", "b")] {
            jar_of(
                &lib,
                name,
                &[
                    ("p/Same.class", "same"),
                    ("module-info.class", text),
                    ("p/package-info.class", text),
                    ("META-INF/versions/11/p/Versioned.class", text),
                    ("data.txt", text),
                ],
            );
        }
        assert_eq!(lines(&Classpath::load(&[lib.join("*")])), [""; 0]);
    }

    /// A multi-release jar supplies the class of its newest version folder, which is what is
    /// compared.
    #[test]
    fn the_class_a_jar_supplies_on_this_release_is_the_one_compared() {
        let dir = tempfile::tempdir().expect("temp dir");
        let lib = dir.path().join("lib");
        fs::create_dir(&lib).expect("lib");
        let manifest = ("META-INF/MANIFEST.MF", "Multi-Release: true\r\n");
        for (name, newest) in [("a.jar", "a"), ("b.jar", "b")] {
            jar_of(
                &lib,
                name,
                &[
                    manifest,
                    ("p/Dep.class", "base"),
                    ("META-INF/versions/25/p/Dep.class", newest),
                    // Shadowed in both, so it does not matter that these differ.
                    ("p/Same.class", newest),
                    ("META-INF/versions/11/p/Same.class", "same"),
                    ("META-INF/versions/25/p/Added.class", newest),
                ],
            );
        }
        assert_eq!(
            lines(&Classpath::load(&[lib.join("*")])),
            [format!(
                "{}: warning: p.Added and 1 other class differ in a.jar and b.jar; those of a.jar \
                 are used.",
                lib.join("*").display()
            )]
        );
    }

    /// Whatever a member brings along counts for it: a jar its manifest names, or the classes of
    /// a folder that is a member itself.
    #[test]
    fn what_a_member_brings_along_is_compared_too() {
        let differs = |used: &str, shadowed: &str| {
            format!("warning: p.Dep differs in {used} and {shadowed}; {used} is used.")
        };
        let dir = tempfile::tempdir().expect("temp dir");
        let folder = |name: &str| {
            let folder = dir.path().join(name);
            fs::create_dir(&folder).expect("folder");
            folder
        };
        let warned = |lib: &Path, expected: &[String]| {
            let shown = lib.join("*").display().to_string();
            let expected: Vec<_> = expected.iter().map(|w| format!("{shown}: {w}")).collect();
            assert_eq!(lines(&Classpath::load(&[lib.join("*")])), expected);
        };
        let manifest = ("META-INF/MANIFEST.MF", "Class-Path: d.zip\r\n");

        let through = folder("through");
        jar_of(&through, "x.jar", &[manifest]);
        jar_of(&through, "d.zip", &[("p/Dep.class", "d")]);
        jar_of(&through, "y.jar", &[("p/Dep.class", "y")]);
        warned(&through, &[differs("d.zip", "y.jar")]);

        // A dependency two members share leaves the order within one uncertain too.
        let shared = folder("shared");
        jar_of(&shared, "d.zip", &[("p/Dep.class", "d")]);
        jar_of(&shared, "a.jar", &[manifest, ("p/Dep.class", "a")]);
        jar_of(&shared, "b.jar", &[manifest]);
        warned(&shared, &[differs("a.jar", "d.zip")]);

        // Within one member the order is `java`'s own.
        let one = folder("one");
        jar_of(&one, "d.zip", &[("p/Dep.class", "d")]);
        jar_of(&one, "a.jar", &[manifest, ("p/Dep.class", "a")]);
        warned(&one, &[]);

        let member = folder("member");
        fs::create_dir_all(member.join("d.jar/p")).expect("a folder member");
        fs::write(member.join("d.jar/p/Dep.class"), "folder").expect("Dep");
        jar_of(&member, "e.jar", &[("p/Dep.class", "jar")]);
        warned(&member, &[differs("d.jar", "e.jar")]);
    }

    #[test]
    fn only_jars_of_one_wildcard_entry_are_compared() {
        let dir = tempfile::tempdir().expect("temp dir");
        let (one, two) = (dir.path().join("one"), dir.path().join("two"));
        fs::create_dir(&one).expect("one");
        fs::create_dir(&two).expect("two");
        jar_of(&one, "a.jar", &[("p/Dep.class", "a")]);
        jar_of(&two, "b.jar", &[("p/Dep.class", "b")]);
        // Named by the user, each in turn and in two entries.
        for entries in [
            [one.join("a.jar"), two.join("b.jar")],
            [one.join("*"), two.join("*")],
            [one.join("a.jar"), two.join("*")],
        ] {
            assert_eq!(lines(&Classpath::load(&entries)), [""; 0], "{entries:?}");
        }
        jar_of(&one, "b.jar", &[("p/Dep.class", "b")]);
        // A jar named before the entry is the user's choice.
        let named = [one.join("a.jar"), one.join("*")];
        assert_eq!(lines(&Classpath::load(&named)), [""; 0]);
    }

    /// A jar whose manifest lists its neighbours loads them before the wildcard reaches them.
    #[test]
    fn jars_a_manifest_reaches_first_are_still_compared() {
        let dir = tempfile::tempdir().expect("temp dir");
        let lib = dir.path().join("lib");
        fs::create_dir(&lib).expect("lib");
        jar_of(
            &lib,
            "a.jar",
            &[
                ("META-INF/MANIFEST.MF", "Class-Path: b.jar\r\n\r\n"),
                ("p/Dep.class", "a"),
            ],
        );
        jar_of(&lib, "b.jar", &[("p/Dep.class", "b")]);
        let cp = Classpath::load(&[lib.join("*")]);
        assert_eq!(cp.problems.len(), 1, "{:?}", cp.problems);
    }

    #[test]
    fn one_jar_behind_a_wildcard_does_not_give_the_main_class() {
        let dir = tempfile::tempdir().expect("temp dir");
        let manifest: &[u8] = b"Main-Class: p.Main\r\n\r\n";
        write_jar(
            &dir.path().join("a.jar"),
            &[("META-INF/MANIFEST.MF", manifest)],
            CompressionMethod::Stored,
        );
        assert_eq!(Classpath::load(&[dir.path().join("*")]).main_class, None);
        assert!(
            Classpath::load(&[dir.path().join("a.jar")])
                .main_class
                .is_some()
        );
    }

    #[test]
    fn first_definition_wins_across_directories_and_jars() {
        let tmp = tempfile::tempdir().unwrap();
        let dir = tmp.path().join("dir");
        fs::create_dir_all(dir.join("p")).unwrap();
        fs::write(dir.join("p/A.class"), b"dir A").unwrap();
        fs::write(dir.join("p/data.txt"), b"dir data").unwrap();
        let jar = tmp.path().join("lib.jar");
        write_jar(
            &jar,
            &[
                ("p/A.class", b"jar A"),
                ("p/B.class", b"jar B"),
                ("p/data.txt", b"jar data"),
                ("module-info.class", b"module"),
            ],
            CompressionMethod::Deflated,
        );
        let cp = Classpath::load(&[dir.clone(), jar.clone()]);
        assert!(cp.problems.is_empty(), "{:?}", cp.problems);
        assert_eq!(class_bytes(&cp, "p/A"), Some(&b"dir A"[..]));
        assert_eq!(class_bytes(&cp, "p/B"), Some(&b"jar B"[..]));
        assert!(class_bytes(&cp, "module-info").is_none());
        let [data] = cp.resources.as_slice() else {
            panic!("{:?}", cp.resources)
        };
        assert_eq!(cp.read(&[data]).unwrap(), [b"dir data"]);

        let reversed = Classpath::load(&[jar, dir]);
        assert_eq!(class_bytes(&reversed, "p/A"), Some(&b"jar A"[..]));
        assert_eq!(
            reversed.read(&[&reversed.resources[0]]).unwrap(),
            [b"jar data"]
        );
    }

    #[test]
    fn manifest_names_the_main_class_and_more_jars() {
        let tmp = tempfile::tempdir().unwrap();
        fs::create_dir(tmp.path().join("lib")).unwrap();
        write_jar(
            &tmp.path().join("lib/dep.jar"),
            &[("d/D.class", b"D")],
            CompressionMethod::Stored,
        );
        let app = tmp.path().join("app.jar");
        write_jar(
            &app,
            &[
                (
                    "META-INF/MANIFEST.MF",
                    b"Manifest-Version: 1.0\r\nMain-Class: app.Ma\r\n in\r\nClass-Path: lib/dep.jar lib/gone.jar\r\n\r\n",
                ),
                ("app/Main.class", b"main"),
            ],
            CompressionMethod::Deflated,
        );
        let cp = Classpath::load(std::slice::from_ref(&app));
        assert_eq!(cp.main_class.as_deref(), Some("app/Main"));
        assert_eq!(class_bytes(&cp, "d/D"), Some(&b"D"[..]));
        assert_eq!(only_problem(&cp), &ProblemKind::MissingEntry);
        assert!(!cp.refused());

        // Main-Class is a default only when the class path is that one jar.
        let two = Classpath::load(&[app, tmp.path().join("lib/dep.jar")]);
        assert_eq!(two.main_class, None);
    }

    #[test]
    fn multi_release_jar_takes_the_newest_version_up_to_25() {
        let tmp = tempfile::tempdir().unwrap();
        let entries = |manifest: &'static [u8]| -> Vec<(&'static str, &'static [u8])> {
            vec![
                ("META-INF/MANIFEST.MF", manifest),
                ("X.class", b"base"),
                ("META-INF/versions/11/X.class", b"v11"),
                ("META-INF/versions/17/X.class", b"v17"),
                ("META-INF/versions/99/X.class", b"v99"),
            ]
        };
        let multi = tmp.path().join("multi.jar");
        write_jar(
            &multi,
            &entries(b"Multi-Release: true\n"),
            CompressionMethod::Deflated,
        );
        let cp = Classpath::load(&[multi]);
        assert_eq!(class_bytes(&cp, "X"), Some(&b"v17"[..]));
        assert_eq!(cp.classes.len(), 1);

        let plain = tmp.path().join("plain.jar");
        write_jar(
            &plain,
            &entries(b"Manifest-Version: 1.0\n"),
            CompressionMethod::Deflated,
        );
        let cp = Classpath::load(&[plain]);
        assert_eq!(class_bytes(&cp, "X"), Some(&b"base"[..]));
        assert_eq!(cp.classes.len(), 1);
        assert!(
            cp.resources
                .iter()
                .any(|r| r.name == "META-INF/versions/17/X.class")
        );
    }

    #[test]
    fn signed_jar_is_read_with_a_warning() {
        let tmp = tempfile::tempdir().unwrap();
        let jar = tmp.path().join("signed.jar");
        write_jar(
            &jar,
            &[("META-INF/SIGNER.SF", b"sig"), ("A.class", b"A")],
            CompressionMethod::Deflated,
        );
        let cp = Classpath::load(&[jar]);
        assert_eq!(only_problem(&cp), &ProblemKind::SignatureNotVerified);
        assert!(!cp.refused());
        assert!(class_bytes(&cp, "A").is_some());
    }

    #[test]
    fn entry_outside_the_archive_root_refuses_the_jar() {
        let tmp = tempfile::tempdir().unwrap();
        let jar = tmp.path().join("evil.jar");
        write_jar(
            &jar,
            &[("A.class", b"A"), ("xx/evil.class", b"evil")],
            CompressionMethod::Deflated,
        );
        patch(&jar, b"xx/evil", b"../evil");
        let cp = Classpath::load(&[jar]);
        assert_eq!(only_problem(&cp), &ProblemKind::UnsafeEntryName);
        assert!(cp.refused());
        assert!(cp.classes.is_empty());
    }

    #[test]
    fn duplicate_entries_refuse_the_jar() {
        let tmp = tempfile::tempdir().unwrap();
        let jar = tmp.path().join("dup.jar");
        write_jar(
            &jar,
            &[("A.class", b"one"), ("B.class", b"two")],
            CompressionMethod::Stored,
        );
        patch(&jar, b"B.class", b"A.class");
        let cp = Classpath::load(&[jar]);
        assert_eq!(only_problem(&cp), &ProblemKind::DuplicateEntry);
        assert!(cp.classes.is_empty());
    }

    #[test]
    fn zip_bomb_stops_at_the_limits() {
        let tmp = tempfile::tempdir().unwrap();
        let zeros = vec![0u8; 4 << 20];
        let limits = Limits {
            max_entries: 16,
            max_entry_bytes: 1 << 20,
            max_total_bytes: 3 << 19,
            ..Limits::default()
        };
        let one = tmp.path().join("one.jar");
        write_jar(&one, &[("Big.class", &zeros)], CompressionMethod::Deflated);
        assert!(fs::metadata(&one).unwrap().len() < 64 << 10);
        let cp = Classpath::load_with_limits(&[one], limits);
        assert!(
            matches!(only_problem(&cp), ProblemKind::TooLarge { limit } if limit.contains("entry"))
        );

        let many = tmp.path().join("many.jar");
        let piece = vec![0u8; 900 << 10];
        write_jar(
            &many,
            &[("A.class", &piece), ("B.class", &piece)],
            CompressionMethod::Deflated,
        );
        let cp = Classpath::load_with_limits(&[many], limits);
        assert!(
            matches!(only_problem(&cp), ProblemKind::TooLarge { limit } if limit.contains("class path"))
        );

        let wide = tmp.path().join("wide.jar");
        let names: Vec<String> = (0..17).map(|i| format!("C{i}.class")).collect();
        let entries: Vec<(&str, &[u8])> = names.iter().map(|n| (n.as_str(), &b"c"[..])).collect();
        write_jar(&wide, &entries, CompressionMethod::Stored);
        let cp = Classpath::load_with_limits(&[wide], limits);
        assert!(
            matches!(only_problem(&cp), ProblemKind::TooLarge { limit } if limit.contains("entries"))
        );
    }

    #[test]
    fn a_damaged_entry_counts_what_it_unpacked() {
        let tmp = tempfile::tempdir().unwrap();
        let zeros = vec![0u8; 900 << 10];
        let limits = Limits {
            max_entry_bytes: 1 << 20,
            max_total_bytes: 3 << 19,
            ..Limits::default()
        };
        // A wrong checksum fails the read at its end; `claimed` is the size the headers give.
        let jar = |name: &str, entries: &[&str], claimed: u32| {
            let path = tmp.path().join(name);
            let entries: Vec<(&str, &[u8])> = entries.iter().map(|&e| (e, &zeros[..])).collect();
            write_jar(&path, &entries, CompressionMethod::Deflated);
            let mut crc = flate2::Crc::new();
            crc.update(&zeros);
            patch(&path, &crc.sum().to_le_bytes(), &[1, 2, 3, 4]);
            let size = u32::try_from(zeros.len()).unwrap();
            patch(&path, &size.to_le_bytes(), &claimed.to_le_bytes());
            Classpath::load_with_limits(&[path], limits)
        };
        let honest = u32::try_from(zeros.len()).unwrap();

        let cp = jar("one.jar", &["A.class"], honest);
        assert!(cp.problems.is_empty(), "{:?}", cp.problems);
        assert!(cp.classes.is_empty() && cp.unreadable.len() == 1);
        assert!(cp.total_bytes >= zeros.len() as u64);

        let cp = jar("many.jar", &["A.class", "B.class"], honest);
        assert!(
            matches!(only_problem(&cp), ProblemKind::TooLarge { limit } if limit.contains("class path"))
        );

        // An entry is stopped where it passes what its header claims, and what it unpacked is
        // counted, not the claim.
        for claimed in [1, 1 << 30] {
            let cp = jar(&format!("{claimed}.jar"), &["A.class"], claimed);
            assert!(cp.problems.is_empty(), "{claimed}: {:?}", cp.problems);
            assert!(cp.total_bytes >= UNPACK_CHUNK as u64);
            assert!(cp.total_bytes <= (zeros.len() + UNPACK_CHUNK) as u64);
        }
    }

    #[test]
    fn malformed_archive_is_refused() {
        let tmp = tempfile::tempdir().unwrap();
        let jar = tmp.path().join("junk.jar");
        fs::write(&jar, b"PK\x03\x04 this is not a zip archive").unwrap();
        let cp = Classpath::load(&[jar]);
        assert!(matches!(only_problem(&cp), ProblemKind::Malformed { .. }));
    }

    #[test]
    fn unsupported_compression_and_encryption_refuse_the_jar() {
        let tmp = tempfile::tempdir().unwrap();
        let bzip = tmp.path().join("bzip.jar");
        write_jar(&bzip, &[("A.class", b"A")], CompressionMethod::Stored);
        // Compression method: offset 8 in a local header, 10 in a central one; 12 is bzip2.
        patch_header_field(&bzip, 8, 10, 12);
        let cp = Classpath::load(&[bzip]);
        assert!(matches!(
            only_problem(&cp),
            ProblemKind::UnsupportedCompression { .. }
        ));

        let locked = tmp.path().join("locked.jar");
        write_jar(&locked, &[("A.class", b"A")], CompressionMethod::Stored);
        // General purpose flags: offset 6 locally, 8 centrally; bit 0 marks encryption.
        patch_header_field(&locked, 6, 8, 1);
        let cp = Classpath::load(&[locked]);
        assert_eq!(only_problem(&cp), &ProblemKind::Encrypted);
    }

    #[test]
    fn missing_entry_is_a_warning() {
        let cp = Classpath::load(&[PathBuf::from("/nonexistent/brolgac/classes")]);
        assert_eq!(only_problem(&cp), &ProblemKind::MissingEntry);
        assert!(!cp.refused());
    }

    #[test]
    fn a_symlink_out_of_its_root_is_not_followed() {
        let tmp = tempfile::TempDir::new().unwrap();
        let root = tmp.path().join("root");
        fs::create_dir_all(root.join("pkg")).unwrap();
        fs::write(tmp.path().join("secret.env"), b"KEY=1").unwrap();
        fs::write(root.join("pkg/inside.txt"), b"in").unwrap();
        std::os::unix::fs::symlink(tmp.path().join("secret.env"), root.join("pkg/.env")).unwrap();
        std::os::unix::fs::symlink(root.join("pkg/inside.txt"), root.join("pkg/alias.txt"))
            .unwrap();
        let cp = Classpath::load(std::slice::from_ref(&root));
        let names: Vec<_> = cp.resources.iter().map(|r| r.name.as_str()).collect();
        assert_eq!(names, ["pkg/alias.txt", "pkg/inside.txt"]);
        assert_eq!(only_problem(&cp), &ProblemKind::LinkOutsideRoot);
        assert_eq!(cp.problems[0].entry.as_deref(), Some("pkg/.env"));
        assert!(!cp.refused());
    }

    #[test]
    fn a_manifest_entry_outside_the_jar_folder_is_refused() {
        let tmp = tempfile::TempDir::new().unwrap();
        let lib = tmp.path().join("lib");
        let outside = tmp.path().join("outside");
        fs::create_dir_all(lib.join("deps")).unwrap();
        fs::create_dir_all(&outside).unwrap();
        fs::write(outside.join("Evil.class"), b"x").unwrap();
        fs::write(lib.join("deps/Dep.class"), b"d").unwrap();
        for (entry, followed) in [
            ("../outside/", false),
            (outside.to_str().unwrap(), false),
            ("deps/", true),
        ] {
            let jar = lib.join("app.jar");
            let manifest = format!("Manifest-Version: 1.0\r\nClass-Path: {entry}\r\n\r\n");
            write_jar(
                &jar,
                &[("META-INF/MANIFEST.MF", manifest.as_bytes())],
                CompressionMethod::Stored,
            );
            let cp = Classpath::load(std::slice::from_ref(&jar));
            assert!(class_bytes(&cp, "Evil").is_none(), "{entry}");
            if followed {
                assert_eq!(class_bytes(&cp, "Dep"), Some(&b"d"[..]));
                assert!(cp.problems.is_empty(), "{:?}", cp.problems);
                assert_eq!(cp.followed_manifest_entries, [lib.join("deps/")]);
            } else {
                assert!(
                    matches!(
                        only_problem(&cp),
                        ProblemKind::ManifestEntryOutsideJarFolder
                    ),
                    "{entry}: {:?}",
                    cp.problems
                );
                assert_eq!(cp.problems[0].entry.as_deref(), Some(entry));
                assert!(cp.refused());
                assert!(cp.followed_manifest_entries.is_empty());
            }
        }
    }

    #[test]
    fn only_files_and_directories_are_opened() {
        let tmp = tempfile::TempDir::new().unwrap();
        let fifo = tmp.path().join("pipe.jar");
        let status = std::process::Command::new("mkfifo")
            .arg(&fifo)
            .status()
            .unwrap();
        assert!(status.success());
        let cp = Classpath::load(std::slice::from_ref(&fifo));
        assert_eq!(only_problem(&cp), &ProblemKind::NotFileOrDirectory);
    }

    #[test]
    fn directory_classes_count_toward_the_limits() {
        let tmp = tempfile::TempDir::new().unwrap();
        let (a, b) = (tmp.path().join("a"), tmp.path().join("b"));
        fs::create_dir_all(&a).unwrap();
        fs::create_dir_all(&b).unwrap();
        fs::write(a.join("Big.class"), vec![0u8; 200]).unwrap();
        fs::write(a.join("One.class"), vec![0u8; 60]).unwrap();
        fs::write(b.join("Two.class"), vec![0u8; 60]).unwrap();
        let limits = Limits {
            max_entries: 100,
            max_entry_bytes: 100,
            max_total_bytes: 100,
            ..Limits::default()
        };
        let cp = Classpath::load_with_limits(std::slice::from_ref(&a), limits);
        assert!(
            matches!(only_problem(&cp), ProblemKind::TooLarge { .. }),
            "{:?}",
            cp.problems
        );
        fs::remove_file(a.join("Big.class")).unwrap();
        // Each folder is under the total; together they are over it.
        let cp = Classpath::load_with_limits(&[a, b], limits);
        assert!(
            matches!(only_problem(&cp), ProblemKind::TooLarge { .. }),
            "{:?}",
            cp.problems
        );
    }

    #[test]
    fn version_folders_must_be_canonical_numbers() {
        let tmp = tempfile::TempDir::new().unwrap();
        let jar = tmp.path().join("mr.jar");
        write_jar(
            &jar,
            &[
                (
                    "META-INF/MANIFEST.MF",
                    b"Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n",
                ),
                ("A.class", b"base"),
                ("META-INF/versions/09/A.class", b"zero-nine"),
                ("META-INF/versions/9/A.class", b"nine"),
            ],
            CompressionMethod::Stored,
        );
        let cp = Classpath::load(std::slice::from_ref(&jar));
        assert_eq!(class_bytes(&cp, "A"), Some(&b"nine"[..]));
    }

    #[test]
    fn a_refused_folder_stops_loading_without_underflow() {
        let tmp = tempfile::tempdir().unwrap();
        let dir = tmp.path().join("dir");
        fs::create_dir(&dir).unwrap();
        fs::write(dir.join("A.class"), vec![0u8; 60]).unwrap();
        fs::write(dir.join("B.class"), vec![0u8; 60]).unwrap();
        let jar = tmp.path().join("lib.jar");
        write_jar(&jar, &[("C.class", b"c")], CompressionMethod::Stored);
        let limits = Limits {
            max_total_bytes: 100,
            ..Limits::default()
        };
        let cp = Classpath::load_with_limits(&[dir, jar], limits);
        assert!(
            matches!(only_problem(&cp), ProblemKind::TooLarge { .. }),
            "{:?}",
            cp.problems
        );
        assert!(cp.classes.is_empty(), "loading stops at the first limit");
    }

    #[test]
    fn the_entry_budget_covers_the_whole_class_path() {
        let tmp = tempfile::tempdir().unwrap();
        let (a, b) = (tmp.path().join("a"), tmp.path().join("b"));
        fs::create_dir(&a).unwrap();
        fs::create_dir(&b).unwrap();
        for name in ["A1.class", "A2.class", "A3.class"] {
            fs::write(a.join(name), b"x").unwrap();
        }
        let jar = tmp.path().join("lib.jar");
        write_jar(
            &jar,
            &[("B1.class", b"x"), ("B2.class", b"x"), ("B3.class", b"x")],
            CompressionMethod::Stored,
        );
        for name in ["B1.class", "B2.class", "B3.class"] {
            fs::write(b.join(name), b"x").unwrap();
        }
        let limits = Limits {
            max_entries: 5,
            ..Limits::default()
        };
        for second in [b, jar] {
            let cp = Classpath::load_with_limits(&[a.clone(), second], limits);
            assert!(
                matches!(
                    only_problem(&cp),
                    ProblemKind::TooLarge { .. } | ProblemKind::TooManyEntries { limit: 5 }
                ),
                "{:?}",
                cp.problems
            );
        }
    }

    #[test]
    fn deep_folders_and_manifest_chains_are_bounded() {
        let tmp = tempfile::tempdir().unwrap();
        let limits = Limits {
            max_depth: 4,
            ..Limits::default()
        };
        let root = tmp.path().join("deep");
        fs::create_dir_all(root.join("a/b/c/d/e/f")).unwrap();
        fs::write(root.join("a/b/c/d/e/f/X.class"), b"x").unwrap();
        let cp = Classpath::load_with_limits(std::slice::from_ref(&root), limits);
        assert!(
            matches!(only_problem(&cp), ProblemKind::TooLarge { limit } if limit.contains("deep")),
            "{:?}",
            cp.problems
        );

        let chain = tmp.path().join("chain");
        fs::create_dir(&chain).unwrap();
        for i in 0..8 {
            let manifest = format!(
                "Manifest-Version: 1.0\r\nClass-Path: j{}.jar\r\n\r\n",
                i + 1
            );
            write_jar(
                &chain.join(format!("j{i}.jar")),
                &[("META-INF/MANIFEST.MF", manifest.as_bytes())],
                CompressionMethod::Stored,
            );
        }
        let cp = Classpath::load_with_limits(&[chain.join("j0.jar")], limits);
        assert!(
            cp.problems.iter().any(|p| matches!(&p.kind,
                ProblemKind::TooLarge { limit } if limit.contains("manifest"))),
            "{:?}",
            cp.problems
        );
    }

    #[test]
    fn manifest_entries_are_decoded_before_containment() {
        let tmp = tempfile::tempdir().unwrap();
        let lib = tmp.path().join("lib");
        fs::create_dir(&lib).unwrap();
        write_jar(
            &lib.join("my lib.jar"),
            &[("A.class", b"a")],
            CompressionMethod::Stored,
        );
        write_jar(
            &tmp.path().join("out.jar"),
            &[("B.class", b"b")],
            CompressionMethod::Stored,
        );
        write_jar(
            &lib.join("app.jar"),
            &[(
                "META-INF/MANIFEST.MF",
                b"Manifest-Version: 1.0\r\nClass-Path: my%20lib.jar %2E%2E/out.jar \
                  file:/etc/x.jar bad%zz.jar bad%+1.jar\r\n\r\n",
            )],
            CompressionMethod::Stored,
        );
        let cp = Classpath::load(&[lib.join("app.jar")]);
        assert_eq!(class_bytes(&cp, "A"), Some(&b"a"[..]));
        assert!(class_bytes(&cp, "B").is_none());
        let refused: Vec<_> = cp
            .problems
            .iter()
            .map(|p| (p.entry.clone().unwrap_or_default(), p.kind.clone()))
            .collect();
        assert_eq!(
            refused,
            [
                (
                    "%2E%2E/out.jar".to_owned(),
                    ProblemKind::ManifestEntryOutsideJarFolder
                ),
                (
                    "file:/etc/x.jar".to_owned(),
                    ProblemKind::ManifestEntryOutsideJarFolder
                ),
                ("bad%zz.jar".to_owned(), ProblemKind::MalformedManifestEntry),
                ("bad%+1.jar".to_owned(), ProblemKind::MalformedManifestEntry),
            ]
        );
    }

    #[test]
    fn the_jar_folder_of_a_bare_name_is_the_current_directory() {
        assert_eq!(jar_folder(Path::new("app.jar")), Path::new("."));
        assert_eq!(jar_folder(Path::new("./app.jar")), Path::new("."));
        assert_eq!(jar_folder(Path::new("lib/app.jar")), Path::new("lib"));
        // A folder that cannot be resolved contains nothing.
        assert_eq!(
            inside_folder(Path::new("/nonexistent-brolgac-folder"), "a.jar"),
            None
        );
    }

    #[test]
    fn hidden_names_and_hidden_link_targets_are_marked() {
        let tmp = tempfile::tempdir().unwrap();
        let dir = tmp.path().join("dir");
        fs::create_dir_all(dir.join(".git")).unwrap();
        fs::write(dir.join(".git/config"), b"secret").unwrap();
        fs::write(dir.join(".env"), b"secret").unwrap();
        fs::write(dir.join("plain.txt"), b"plain").unwrap();
        std::os::unix::fs::symlink(".git/config", dir.join("config.txt")).unwrap();
        let cp = Classpath::load(std::slice::from_ref(&dir));
        let mut hidden: Vec<_> = cp
            .resources
            .iter()
            .map(|r| (r.name.as_str(), r.hidden))
            .collect();
        hidden.sort();
        assert_eq!(
            hidden,
            [
                (".env", true),
                (".git/config", true),
                ("config.txt", true),
                ("plain.txt", false)
            ]
        );
    }

    #[test]
    fn resources_are_read_by_name_in_the_order_asked() {
        use crate::resources::ResourceProvider;
        let tmp = tempfile::tempdir().unwrap();
        let jar = tmp.path().join("lib.jar");
        write_jar(
            &jar,
            &[("a.txt", b"A"), ("b.txt", b"BB")],
            CompressionMethod::Deflated,
        );
        let other = tmp.path().join("other.jar");
        write_jar(&other, &[("c.txt", b"CCC")], CompressionMethod::Stored);
        let dir = tmp.path().join("dir");
        fs::create_dir(&dir).unwrap();
        fs::write(dir.join("d.txt"), "DDDD").unwrap();
        let cp = Classpath::load(&[jar, dir, other]);
        let names = ["c.txt", "b.txt", "d.txt", "a.txt"].map(str::to_owned);
        assert_eq!(
            cp.read_resources(&names).unwrap(),
            [
                b"CCC".to_vec(),
                b"BB".to_vec(),
                b"DDDD".to_vec(),
                b"A".to_vec()
            ]
        );
    }

    #[test]
    fn a_failed_read_names_the_file_or_jar() {
        use crate::resources::ResourceProvider;
        let tmp = tempfile::tempdir().unwrap();
        let jar = tmp.path().join("lib.jar");
        write_jar(&jar, &[("a.txt", b"A")], CompressionMethod::Stored);
        let dir = tmp.path().join("dir");
        fs::create_dir(&dir).unwrap();
        let removed = dir.join("removed.txt");
        let grown = dir.join("grown.txt");
        fs::write(&removed, "R").unwrap();
        fs::write(&grown, "G").unwrap();
        let cp = Classpath::load(&[jar.clone(), dir]);
        fs::remove_file(&jar).unwrap();
        fs::remove_file(&removed).unwrap();
        fs::write(&grown, "GG").unwrap();
        for (name, origin) in [
            ("a.txt", &jar),
            ("removed.txt", &removed),
            ("grown.txt", &grown),
        ] {
            let error = cp.read_resources(&[name.to_owned()]).unwrap_err();
            assert_eq!(error.origin, origin.display().to_string(), "{error}");
        }
    }

    #[test]
    fn main_class_comes_from_the_accepted_jar_under_any_limits() {
        let tmp = tempfile::tempdir().unwrap();
        let jar = tmp.path().join("app.jar");
        write_jar(
            &jar,
            &[
                ("META-INF/MANIFEST.MF", b"Main-Class: app.Main\r\n\r\n"),
                ("app/Main.class", b"m"),
                ("r.txt", b"r"),
            ],
            CompressionMethod::Stored,
        );
        let refusing = Limits {
            max_entries: 2,
            ..Limits::default()
        };
        let cp = Classpath::load_with_limits(std::slice::from_ref(&jar), refusing);
        assert!(cp.refused());
        assert_eq!(cp.main_class, None);

        let unbounded = Limits {
            max_entries: usize::MAX,
            max_entry_bytes: u64::MAX,
            max_total_bytes: u64::MAX,
            max_depth: usize::MAX,
        };
        let dir = tmp.path().join("dir");
        fs::create_dir(&dir).unwrap();
        fs::write(dir.join("d.txt"), "d").unwrap();
        let cp = Classpath::load_with_limits(std::slice::from_ref(&jar), unbounded);
        assert_eq!(cp.main_class.as_deref(), Some("app/Main"));
        let cp = Classpath::load_with_limits(&[dir, jar], unbounded);
        assert!(cp.problems.is_empty(), "{:?}", cp.problems);
        assert_eq!(cp.main_class, None);
    }
}
