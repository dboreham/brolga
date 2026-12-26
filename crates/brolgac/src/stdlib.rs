//! The Java standard library that compiled programs link against.
//!
//! Its sources live in two folders of the workspace: `jstdlib/`, written for this project, and
//! `classlib/src/`, derived from TeaVM's class library. Both compile together as one patch of
//! `java.base`, so a class may live in either folder but never in both. Every consumer (tests,
//! corpus tools, benchmarks) builds the library through [`compile`].

use std::collections::BTreeMap;
use std::ffi::OsStr;
use std::fmt;
use std::fs;
use std::io::{self, Read};
use std::os::unix::ffi::OsStrExt;
use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
use std::path::{Path, PathBuf};
use std::process::{Command, Output};

use brolga_frontend::index;
use sha2::{Digest, Sha256};

use crate::install::{self, InstallError};

/// Source folders of the standard library, relative to the workspace root.
pub const SOURCE_ROOTS: [&str; 2] = ["jstdlib", "classlib/src"];

/// javac options for the standard library, before `--patch-module` and the output folder. The
/// `serial` lint is off because compiled programs have no serialization.
const JAVAC_FLAGS: [&str; 6] = [
    "-proc:none",
    "-encoding",
    "UTF-8",
    "-Xlint:all,-serial",
    "-Werror",
    "-implicit:none",
];

/// The Java release the library is built for, `--release` to javac: the newest whose class files
/// the compiler reads. A newer javac then writes the same class version, and its JDK's API does
/// not leak into the library.
const LIBRARY_RELEASE: u16 = brolga_frontend::java_release(brolga_frontend::MAX_CLASS_FILE_MAJOR);

/// Options for the JVM javac runs on. They change its cost, never the class files, which a test
/// checks. C1 alone makes the library build use about a fifth of the CPU at the same wall time,
/// because C2 spends most of a short run compiling javac itself. A JVM that does not know the
/// flag would refuse to start, so unknown options are ignored.
const JAVAC_JVM_FLAGS: [&str; 2] = [
    "-J-XX:+IgnoreUnrecognizedVMOptions",
    "-J-XX:TieredStopAtLevel=1",
];

/// Why the standard library failed to build.
#[derive(Debug)]
pub enum StdlibError {
    /// The same source file exists under two roots.
    Duplicate {
        path: String,
        roots: [&'static str; 2],
    },
    /// javac rejected the sources.
    Javac {
        stderr: String,
    },
    /// The javac found is older than [`LIBRARY_RELEASE`], so it cannot write that release.
    OldJavac {
        version: String,
    },
    /// The folder exists and brolgac did not make it, so it is neither written nor removed.
    NotOurs {
        folder: PathBuf,
    },
    /// `--build-stdlib` writes only into a missing or empty folder.
    NotEmpty {
        folder: PathBuf,
    },
    /// The lock beside a default library folder cannot be taken.
    Lock {
        lock: PathBuf,
        error: io::Error,
    },
    /// `--build-stdlib` in a compiler without its source tree.
    NoSourceTree,
    /// A release build cannot use its installed library.
    Install(InstallError),
    Io(io::Error),
}

impl fmt::Display for StdlibError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            StdlibError::Duplicate { path, roots } => {
                write!(f, "{path} exists in both {} and {}", roots[0], roots[1])
            }
            StdlibError::Javac { stderr } => write!(f, "javac failed for the stdlib:\n{stderr}"),
            StdlibError::OldJavac { version } => write!(
                f,
                "javac {version} cannot build the standard library, which is Java \
                 {LIBRARY_RELEASE}: put the javac of JDK {LIBRARY_RELEASE} or later on the PATH"
            ),
            StdlibError::NotOurs { folder } => write!(
                f,
                "{} exists and was not made by brolgac; it is left untouched. Move it, or pass \
                 --stdlib with a library folder",
                folder.display()
            ),
            StdlibError::NotEmpty { folder } => write!(
                f,
                "{} is not empty; --build-stdlib writes only into a missing or empty folder",
                folder.display()
            ),
            StdlibError::Lock { lock, error } => write!(
                f,
                "cannot lock {}: {error}. The default library folder needs a regular lock file on \
                 a file system with flock; pass --stdlib with a library built by --build-stdlib",
                lock.display()
            ),
            StdlibError::NoSourceTree => write!(
                f,
                "--build-stdlib needs a source checkout, and this compiler has none: it is a \
                 release build, or its checkout was removed"
            ),
            StdlibError::Install(e) => e.fmt(f),
            StdlibError::Io(e) => write!(f, "stdlib build I/O error: {e}"),
        }
    }
}

impl std::error::Error for StdlibError {}

impl From<io::Error> for StdlibError {
    fn from(e: io::Error) -> Self {
        StdlibError::Io(e)
    }
}

/// The workspace this compiler was built from, when its library sources are still there.
#[cfg(not(feature = "dist"))]
fn source_root() -> Option<PathBuf> {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    root.join(SOURCE_ROOTS[0]).is_dir().then_some(root)
}

/// A release build has no source tree, so it carries no path of the machine that built it.
#[cfg(feature = "dist")]
fn source_root() -> Option<PathBuf> {
    None
}

/// The workspace root this compiler was built from.
pub fn workspace_root() -> PathBuf {
    source_root()
        .expect("a development build has its source tree")
        .canonicalize()
        .expect("brolgac sits two levels below the workspace root")
}

fn collect(dir: &Path, ext: &str, out: &mut Vec<PathBuf>) -> io::Result<()> {
    for entry in fs::read_dir(dir)? {
        let path = entry?.path();
        if path.is_dir() {
            collect(&path, ext, out)?;
        } else if path.extension().is_some_and(|e| e == ext) {
            out.push(path);
        }
    }
    Ok(())
}

/// Every standard library source file, sorted, after checking no class is defined twice.
pub fn sources(workspace: &Path) -> Result<Vec<PathBuf>, StdlibError> {
    let mut by_relative: BTreeMap<String, (&'static str, PathBuf)> = BTreeMap::new();
    for root in SOURCE_ROOTS {
        let base = workspace.join(root);
        let mut files = Vec::new();
        collect(&base, "java", &mut files)?;
        for file in files {
            let relative = file
                .strip_prefix(&base)
                .expect("collected under base")
                .to_string_lossy()
                .into_owned();
            if let Some((first, _)) = by_relative.get(&relative) {
                return Err(StdlibError::Duplicate {
                    path: relative,
                    roots: [first, root],
                });
            }
            by_relative.insert(relative, (root, file));
        }
    }
    Ok(by_relative.into_values().map(|(_, file)| file).collect())
}

/// The package-private class that holds facts about the JDK that builds the library. It is
/// generated for each build, so it is in neither source folder.
const GENERATED_CLASS: &str = "java/lang/BuildJdk.java";

/// The version javac reports, such as `25.0.5.1`. `System.getProperty("java.version")`
/// returns it, because programs compile against the API of this JDK.
fn javac_version() -> Result<String, StdlibError> {
    version_of(Command::new("javac"))
}

/// The full runtime version of the JDK that built the library. A javac shim can report a
/// different release; then its reported version is all the information available.
fn java_runtime_version(javac_version: &str) -> Result<String, StdlibError> {
    let output = Command::new("java")
        .args(["-XshowSettings:properties", "-version"])
        .output()?;
    let properties = String::from_utf8_lossy(&output.stderr);
    let property = |name: &str| {
        properties.lines().find_map(|line| {
            line.trim()
                .strip_prefix(name)
                .and_then(|value| value.strip_prefix(" = "))
                .map(str::to_owned)
        })
    };
    let short = property("java.version");
    Ok(
        if output.status.success() && short.as_deref() == Some(javac_version) {
            property("java.runtime.version").unwrap_or_else(|| javac_version.to_owned())
        } else {
            javac_version.to_owned()
        },
    )
}

/// The version `javac -version` prints. The JVM can print warnings on the same stream, such as a
/// locked `hsperfdata` file or a `JAVA_TOOL_OPTIONS` notice, so only the `javac ` line counts.
fn version_of(mut javac: Command) -> Result<String, StdlibError> {
    let output = javac.arg("-version").output()?;
    if !output.status.success() {
        return Err(StdlibError::Javac {
            stderr: String::from_utf8_lossy(&output.stderr).into_owned(),
        });
    }
    let text = String::from_utf8_lossy(&output.stdout);
    let version = text
        .lines()
        .find_map(|line| line.trim_end().strip_prefix("javac "))
        .ok_or_else(|| StdlibError::Javac {
            stderr: format!("no version line in `javac -version` output: {text}"),
        })?;
    Ok(version.to_owned())
}

/// The feature release of a JDK version string, its leading number (JEP 223): 25 for
/// `25.0.5.1`, 28 for `28-ea`.
fn feature_of(version: &str) -> Result<u16, StdlibError> {
    let digits: String = version.chars().take_while(char::is_ascii_digit).collect();
    digits.parse().map_err(|_| StdlibError::Javac {
        stderr: format!("`javac -version` gave {version:?}, which starts with no release number"),
    })
}

/// Writes the generated source under `dir` and returns its path. `version` is the javac's, and
/// names the JDK that built the library; the release and class version are the library's own.
fn write_generated(
    dir: &Path,
    version: &str,
    runtime_version: &str,
) -> Result<PathBuf, StdlibError> {
    let feature = LIBRARY_RELEASE;
    let class_version = brolga_frontend::MAX_CLASS_FILE_MAJOR;
    let path = dir.join(GENERATED_CLASS);
    fs::create_dir_all(path.parent().expect("the generated class is in a package"))?;
    let source = format!(
        r#"package java.lang;

/** Generated by the standard library build: the javac that built it, and the release it is. */
final class BuildJdk {{
    static final String VERSION = "{version}";
    static final String RUNTIME_VERSION = "{runtime_version}";
    static final String FEATURE = "{feature}";
    static final String CLASS_VERSION = "{class_version}.0";

    private BuildJdk() {{
    }}
}}
"#
    );
    fs::write(&path, source)?;
    Ok(path)
}

/// Compiles the standard library into `out` and returns the class files it produced, sorted.
/// `out` must be missing or an empty directory; anything else is [`StdlibError::NotEmpty`].
pub fn compile(workspace: &Path, out: &Path) -> Result<Vec<PathBuf>, StdlibError> {
    compile_with(workspace, out, &JAVAC_JVM_FLAGS)
}

/// The javac run [`compile`] makes, for a caller that runs it itself. The generated source it
/// reads is written under `out` first; [`finish`] takes the run's output.
pub fn javac_command(workspace: &Path, out: &Path) -> Result<Command, StdlibError> {
    prepare(workspace, out, &JAVAC_JVM_FLAGS)
}

/// Checks the output of the run [`javac_command`] made, removes the generated source from `out`,
/// writes the library index (`brolga_frontend::index`) and returns the class files, sorted.
/// Sorted paths compare by component, so this is the order a class path walk of `out` gives.
pub fn finish(out: &Path, output: &Output) -> Result<Vec<PathBuf>, StdlibError> {
    fs::remove_dir_all(out.join(GENERATED_DIR))?;
    if !output.status.success() {
        return Err(StdlibError::Javac {
            stderr: String::from_utf8_lossy(&output.stderr).into_owned(),
        });
    }
    let mut classes = Vec::new();
    collect(out, "class", &mut classes)?;
    classes.sort();
    for class in &classes {
        assert_not_preview(class)?;
    }
    index::write_index(out, &classes)?;
    Ok(classes)
}

/// Panics when the class file at `path` was compiled with `--enable-preview`. The library is
/// built without it, and the frontend refuses a preview class file as the user's mistake, so one
/// in the library must stop the build here.
fn assert_not_preview(path: &Path) -> io::Result<()> {
    // magic (u4), minor_version (u2), major_version (u2), JVMS 4.1.
    let mut header = [0u8; 8];
    fs::File::open(path)?.read_exact(&mut header)?;
    let minor = u16::from_be_bytes([header[4], header[5]]);
    let major = u16::from_be_bytes([header[6], header[7]]);
    assert!(
        !(major >= 56 && minor == 0xFFFF),
        "javac wrote library class {} as preview version {major}.{minor}",
        path.display()
    );
    Ok(())
}

/// [`compile`] with `jvm_flags` for the JVM javac runs on.
fn compile_with(
    workspace: &Path,
    out: &Path,
    jvm_flags: &[&str],
) -> Result<Vec<PathBuf>, StdlibError> {
    let output = prepare(workspace, out, jvm_flags)?.output()?;
    finish(out, &output)
}

/// Folder under the output folder that holds the generated source during a build.
const GENERATED_DIR: &str = "generated-sources";

/// Writes the generated source under `out` and returns the javac run that compiles the library
/// into `out`, with every source file on its command line.
fn prepare(workspace: &Path, out: &Path, jvm_flags: &[&str]) -> Result<Command, StdlibError> {
    // Before anything is written, so a javac that cannot build the library leaves no trace.
    let version = javac_version()?;
    if feature_of(&version)? < LIBRARY_RELEASE {
        return Err(StdlibError::OldJavac { version });
    }
    let runtime_version = java_runtime_version(&version)?;
    let mut files = sources(workspace)?;
    match fs::symlink_metadata(out) {
        Err(e) if e.kind() == io::ErrorKind::NotFound => fs::create_dir_all(out)?,
        Err(e) => return Err(e.into()),
        Ok(meta) if meta.is_dir() && fs::read_dir(out)?.next().is_none() => {}
        Ok(_) => {
            return Err(StdlibError::NotEmpty {
                folder: out.to_owned(),
            });
        }
    }
    let generated = out.join(GENERATED_DIR);
    files.push(write_generated(&generated, &version, &runtime_version)?);
    let patch = SOURCE_ROOTS
        .iter()
        .map(|r| workspace.join(r))
        .chain(std::iter::once(generated))
        .map(|r| r.display().to_string())
        .collect::<Vec<_>>()
        .join(":");
    let mut cmd = Command::new("javac");
    cmd.args(jvm_flags)
        .args(JAVAC_FLAGS)
        .arg("--release")
        .arg(LIBRARY_RELEASE.to_string())
        .arg("--patch-module")
        .arg(format!("java.base={patch}"))
        .arg("-d")
        .arg(out)
        .args(&files);
    Ok(cmd)
}

/// File in a default library folder that records what the library was built from.
const STAMP: &str = ".brolgac-stamp";

/// A stamp is one short line; anything longer is not one.
const MAX_STAMP_BYTES: u64 = 256;

/// Whether `text` has the form [`build_stamp`] writes: four decimal numbers and a newline.
fn is_stamp(text: &str) -> bool {
    text.strip_suffix('\n').is_some_and(|line| {
        let fields: Vec<&str> = line.split(' ').collect();
        fields.len() == 4
            && fields
                .iter()
                .all(|f| !f.is_empty() && f.bytes().all(|b| b.is_ascii_digit()))
    })
}

/// The stamp of `dir` when `dir` is a real directory (not a symbolic link) holding a stamp that
/// is a regular file in the stamp's form, which marks a folder a default-folder build made. A
/// user folder that happens to hold such a file is taken for one; that residual is accepted.
fn read_stamp(dir: &Path) -> io::Result<Option<String>> {
    let is = |path: &Path, kind: fn(&fs::Metadata) -> bool| match fs::symlink_metadata(path) {
        Ok(meta) => Ok(kind(&meta)),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(false),
        Err(e) => Err(e),
    };
    let stamp = dir.join(STAMP);
    if !is(dir, |m| m.is_dir())? || !is(&stamp, |m| m.is_file())? {
        return Ok(None);
    }
    let mut bytes = Vec::new();
    fs::File::open(&stamp)?
        .take(MAX_STAMP_BYTES)
        .read_to_end(&mut bytes)?;
    Ok(String::from_utf8(bytes).ok().filter(|text| is_stamp(text)))
}

/// Opens the lock file beside a default library folder without following a symbolic link, and
/// requires a regular file.
fn open_lock(dir: &Path) -> Result<fs::File, StdlibError> {
    let path = dir.with_extension("lock");
    let fail = |error: io::Error| StdlibError::Lock {
        lock: path.clone(),
        error,
    };
    let lock = fs::OpenOptions::new()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .custom_flags(libc::O_NOFOLLOW)
        .open(&path)
        .map_err(fail)?;
    if !lock.metadata().map_err(fail)?.is_file() {
        return Err(fail(io::Error::other("not a regular file")));
    }
    Ok(lock)
}

/// The library folder used when no `--stdlib` is given: `stdlib` in the compiler's files
/// folder ([`install::files_dir`]).
pub fn default_dir(compiler: &Path) -> Result<PathBuf, StdlibError> {
    Ok(install::files_dir(compiler)
        .map_err(StdlibError::Install)?
        .join("stdlib"))
}

/// The library used when no `--stdlib` is given, current and kept so until the returned value
/// is dropped. See [`ensure_current`].
#[cfg(not(feature = "dist"))]
pub fn default_library(compiler: &Path) -> Result<(PathBuf, Library), StdlibError> {
    let dir = default_dir(compiler)?;
    let library = ensure_current(&dir, compiler)?;
    Ok((dir, library))
}

/// The library used when no `--stdlib` is given. A release's library is never rebuilt or
/// written, so it takes no lock.
#[cfg(feature = "dist")]
pub fn default_library(compiler: &Path) -> Result<(PathBuf, Library), StdlibError> {
    let library = Library {
        built: false,
        leftovers: Vec::new(),
        _lock: None,
    };
    Ok((default_dir(compiler)?, library))
}

/// A standard library folder that is current and stays so while this value lives: it holds a
/// shared lock that a rebuild must wait for, so a reader never sees a partial library.
pub struct Library {
    /// Whether this call built the library.
    pub built: bool,
    /// Folders beside the library left by a rebuild that was interrupted. They are never removed
    /// automatically.
    pub leftovers: Vec<PathBuf>,
    _lock: Option<fs::File>,
}

/// Makes `dir` hold a current library and returns it locked for reading. The library is rebuilt
/// when it is missing, older than the compiler binary or any library source, or its index was
/// written by another compiler key. Without the source tree the compiler was built from, an
/// existing folder is used as it is, and a stale index stops the compile when it is opened.
///
/// A lock file beside the folder orders compilers: readers hold it shared while they read the
/// library, and a rebuild holds it exclusively across checking, building and replacing. The
/// build happens in a fresh folder beside `dir`, which then replaces `dir`. Only a folder a
/// library build made is ever removed; any other `dir` is [`StdlibError::NotOurs`].
pub fn ensure_current(dir: &Path, compiler: &Path) -> Result<Library, StdlibError> {
    let Some(workspace) = source_root() else {
        return if dir.is_dir() {
            Ok(Library {
                built: false,
                leftovers: Vec::new(),
                _lock: None,
            })
        } else {
            Err(StdlibError::Io(io::Error::new(
                io::ErrorKind::NotFound,
                format!(
                    "no standard library at {} and no source tree to build it from; pass --stdlib",
                    dir.display()
                ),
            )))
        };
    };
    let workspace = workspace.canonicalize()?;
    let stamp = build_stamp(&workspace, compiler)?;
    let current = || {
        Ok::<_, io::Error>(
            read_stamp(dir)?.is_some_and(|s| s == stamp) && index::matches_compiler(dir)?,
        )
    };
    let lock = open_lock(dir)?;
    let locked = |result: io::Result<()>| {
        result.map_err(|error| StdlibError::Lock {
            lock: dir.with_extension("lock"),
            error,
        })
    };

    let mut built = false;
    loop {
        locked(lock.lock_shared())?;
        if current()? {
            return Ok(Library {
                built,
                leftovers: leftovers(dir)?,
                _lock: Some(lock),
            });
        }
        // flock(2) converts a lock by releasing it first, so the stamp is read again under every
        // lock this function takes.
        locked(lock.lock())?;
        if !current()? {
            replace(&workspace, dir, &stamp)?;
            built = true;
        }
    }
}

/// Builds the library into `out` for `--build-stdlib`. When `out` is the default folder of
/// `compiler`, the build holds that folder's lock, so it cannot race a compiler rebuilding it.
pub fn build_into(out: &Path, compiler: &Path) -> Result<Vec<PathBuf>, StdlibError> {
    let workspace = source_root()
        .ok_or(StdlibError::NoSourceTree)?
        .canonicalize()?;
    let resolve = |dir: &Path| -> Option<PathBuf> {
        let parent = match dir.parent() {
            Some(p) if !p.as_os_str().is_empty() => p,
            _ => Path::new("."),
        };
        Some(parent.canonicalize().ok()?.join(dir.file_name()?))
    };
    let default = default_dir(compiler)?;
    let _lock = match (resolve(out), resolve(&default)) {
        (Some(a), Some(b)) if a == b => {
            let lock = open_lock(&default)?;
            lock.lock().map_err(|error| StdlibError::Lock {
                lock: default.with_extension("lock"),
                error,
            })?;
            Some(lock)
        }
        _ => None,
    };
    compile(&workspace, out)
}

/// The name prefixes of the folders a rebuild of `dir` creates beside it: the build in progress,
/// and the replaced library before it is removed.
fn sibling_prefixes(dir: &Path) -> (String, String) {
    let name = dir
        .file_name()
        .expect("the library folder has a name")
        .to_string_lossy()
        .into_owned();
    (format!("{name}.building-"), format!("{name}.old-"))
}

/// Folders beside `dir` with a rebuild's prefixes. With a lock on `dir` held, no rebuild is in
/// progress, so each one is left by an interrupted rebuild.
fn leftovers(dir: &Path) -> io::Result<Vec<PathBuf>> {
    let (building, old) = sibling_prefixes(dir);
    let parent = dir.parent().expect("the library folder sits in a folder");
    let mut found = Vec::new();
    for entry in fs::read_dir(parent)? {
        let entry = entry?;
        let name = entry.file_name().to_string_lossy().into_owned();
        if name.starts_with(&building) || name.starts_with(&old) {
            found.push(entry.path());
        }
    }
    found.sort();
    Ok(found)
}

/// Builds the library in a fresh folder beside `dir` and puts it in place of `dir`: the old
/// folder is renamed to a fresh sibling, the new one renamed into place, and the old one removed.
/// Folders an interrupted rebuild left behind are not touched. The caller holds the exclusive
/// lock.
fn replace(workspace: &Path, dir: &Path, stamp: &str) -> Result<(), StdlibError> {
    let not_ours = || StdlibError::NotOurs {
        folder: dir.to_owned(),
    };
    let exists = || fs::symlink_metadata(dir).is_ok();
    if exists() && read_stamp(dir)?.is_none() {
        return Err(not_ours());
    }
    let parent = dir.parent().expect("the library folder sits in a folder");
    let (building, old) = sibling_prefixes(dir);
    let staging = tempfile::Builder::new()
        .prefix(&building)
        .tempdir_in(parent)?;
    compile(workspace, staging.path())?;
    fs::write(staging.path().join(STAMP), stamp)?;
    let retired = if exists() {
        if read_stamp(dir)?.is_none() {
            return Err(not_ours());
        }
        // Renaming a directory onto an empty one replaces it.
        let retired = tempfile::Builder::new()
            .prefix(&old)
            .tempdir_in(parent)?
            .keep();
        fs::rename(dir, &retired)?;
        Some(retired)
    } else {
        None
    };
    fs::rename(staging.keep(), dir)?;
    if let Some(retired) = retired {
        fs::remove_dir_all(retired)?;
    }
    Ok(())
}

/// The compiler binary's size and time, a hash of the JDK and the environment javac reads, and
/// a hash of every library source's name and bytes. Each hash is the first eight bytes of a
/// SHA-256, so the stamp stays four decimal numbers.
fn build_stamp(workspace: &Path, compiler: &Path) -> Result<String, StdlibError> {
    let path = std::env::var_os("PATH").unwrap_or_default();
    let jdk = jdk_identity(&path, std::env::var_os("JAVA_HOME").as_deref())?;
    stamp_of(workspace, compiler, &jdk, &|name| std::env::var_os(name))
}

/// [`build_stamp`] for the JDK identity `jdk` and the environment `env`.
fn stamp_of(
    workspace: &Path,
    compiler: &Path,
    jdk: &str,
    env: &dyn Fn(&str) -> Option<std::ffi::OsString>,
) -> Result<String, StdlibError> {
    let exe = fs::metadata(compiler)?;
    let mtime = exe
        .modified()?
        .duration_since(std::time::UNIX_EPOCH)
        .map_err(io::Error::other)?
        .as_nanos();

    let mut jdk_hash = Sha256::new();
    field(&mut jdk_hash, "jdk", jdk.as_bytes());
    for name in JAVAC_ENV {
        let value = env(name);
        field(
            &mut jdk_hash,
            name,
            value
                .as_deref()
                .map_or(b"<unset>".as_slice(), OsStr::as_bytes),
        );
    }

    let mut sources_hash = Sha256::new();
    for file in sources(workspace)? {
        let name = file
            .strip_prefix(workspace)
            .expect("sources lie in the workspace");
        field(&mut sources_hash, "name", name.as_os_str().as_bytes());
        field(&mut sources_hash, "bytes", &fs::read(&file)?);
    }
    Ok(format!(
        "{} {mtime} {} {}\n",
        exe.len(),
        first_u64(jdk_hash),
        first_u64(sources_hash)
    ))
}

/// Adds a labelled, length-prefixed field to `hash`, so no two field lists hash alike.
fn field(hash: &mut Sha256, label: &str, bytes: &[u8]) {
    hash.update(label.as_bytes());
    hash.update((bytes.len() as u64).to_le_bytes());
    hash.update(bytes);
}

fn first_u64(hash: Sha256) -> u64 {
    let digest = hash.finalize();
    u64::from_le_bytes(digest[..8].try_into().expect("a SHA-256 has eight bytes"))
}

/// Environment variables that change what javac does.
pub const JAVAC_ENV: [&str; 5] = [
    "JDK_JAVAC_OPTIONS",
    "JAVA_TOOL_OPTIONS",
    "LANG",
    "LC_ALL",
    "LC_CTYPE",
];

/// What identifies the JDK that the `javac` on `PATH` runs, found without starting it. A `javac`
/// found through links inside `<home>/bin` of a JDK gives its home, the home's `release` file
/// and its module image's size and time. Any other `javac` is a launcher shim, such as a
/// version manager's, which picks a JDK only when it runs. Learning that JDK would cost a JVM
/// start on every compile, so the shim's target and `JAVA_HOME` stand in for it, and a JDK the
/// shim's own configuration switches is not seen.
///
/// `path` and `java_home` are the values of `PATH` and `JAVA_HOME`.
fn jdk_identity(path: &OsStr, java_home: Option<&OsStr>) -> Result<String, StdlibError> {
    let javac = std::env::split_paths(path)
        .map(|dir| dir.join("javac"))
        .find(|candidate| {
            fs::metadata(candidate)
                .is_ok_and(|m| m.is_file() && m.permissions().mode() & 0o111 != 0)
        })
        .ok_or_else(|| StdlibError::Javac {
            stderr: "no javac on PATH".to_owned(),
        })?;
    let javac = javac.canonicalize()?;
    let Some(home) = jdk_home_of(&javac) else {
        return Ok(format!("shim {}\nJAVA_HOME={java_home:?}", javac.display()));
    };
    let release = fs::read_to_string(home.join("release"))?;
    let modules = fs::metadata(home.join("lib/modules"))?;
    Ok(format!(
        "jdk {}\n{release}\n{} {:?}",
        home.display(),
        modules.len(),
        modules.modified()?
    ))
}

/// The JDK home of a `javac` binary at `<home>/bin/javac`, when `<home>` holds a `release` file.
fn jdk_home_of(javac: &Path) -> Option<PathBuf> {
    let bin = javac.parent()?;
    let home = bin.parent()?;
    (bin.file_name() == Some(OsStr::new("bin")) && home.join("release").is_file())
        .then(|| home.to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A workspace with one source in each root, and a stand-in compiler binary.
    fn small_workspace() -> (tempfile::TempDir, PathBuf) {
        let ws = tempfile::tempdir().unwrap();
        for (root, name, text) in [
            (SOURCE_ROOTS[0], "A.java", "class A {}"),
            (SOURCE_ROOTS[1], "B.java", "class B {}"),
        ] {
            fs::create_dir_all(ws.path().join(root)).unwrap();
            fs::write(ws.path().join(root).join(name), text).unwrap();
        }
        let compiler = ws.path().join("brolgac");
        fs::write(&compiler, "binary").unwrap();
        (ws, compiler)
    }

    /// Writes `text` to `path` and gives it `time`, as a copy that keeps times would.
    fn write_keeping_time(path: &Path, text: &str, time: std::time::SystemTime) {
        fs::write(path, text).unwrap();
        fs::File::options()
            .write(true)
            .open(path)
            .unwrap()
            .set_modified(time)
            .unwrap();
    }

    #[test]
    fn stamp_follows_source_names_and_bytes_not_times() {
        let (ws, compiler) = small_workspace();
        let stamp = || build_stamp(ws.path(), &compiler).unwrap();
        let first = stamp();
        assert!(is_stamp(&first), "{first:?}");
        assert_eq!(stamp(), first);

        // A rename that keeps the file's time.
        let a = ws.path().join(SOURCE_ROOTS[0]).join("A.java");
        let renamed = a.with_file_name("C.java");
        fs::rename(&a, &renamed).unwrap();
        assert_ne!(stamp(), first);
        fs::rename(&renamed, &a).unwrap();
        assert_eq!(stamp(), first);

        // An edit of the same size that keeps the file's time.
        let b = ws.path().join(SOURCE_ROOTS[1]).join("B.java");
        let time = fs::metadata(&b).unwrap().modified().unwrap();
        write_keeping_time(&b, "class D {}", time);
        assert_ne!(stamp(), first);
        write_keeping_time(&b, "class B {}", time);
        assert_eq!(stamp(), first);
    }

    #[test]
    fn stamp_follows_the_jdk_and_javacs_environment() {
        let (ws, compiler) = small_workspace();
        let stamp = |jdk: &str, lang: Option<&str>| {
            let env = |name: &str| (name == "LANG").then(|| lang.map(Into::into)).flatten();
            stamp_of(ws.path(), &compiler, jdk, &env).unwrap()
        };
        let first = stamp("jdk A", None);
        assert_eq!(stamp("jdk A", None), first);
        assert_ne!(stamp("jdk B", None), first);
        assert_ne!(stamp("jdk A", Some("C.UTF-8")), first);
        assert_ne!(
            stamp("jdk A", Some("")),
            first,
            "an empty value is not an unset one"
        );
    }

    fn executable(path: &Path, text: &str) {
        fs::write(path, text).unwrap();
        fs::set_permissions(path, fs::Permissions::from_mode(0o755)).unwrap();
    }

    #[test]
    fn the_version_comes_from_the_javac_line_alone() {
        let dir = tempfile::tempdir().unwrap();
        let script = dir.path().join("javac");
        // `sh` reads the script rather than executing it, so a fork in another test thread
        // holding it open for writing cannot fail the exec with ETXTBSY.
        let javac = |text: &str| {
            fs::write(&script, text).unwrap();
            let mut cmd = Command::new("sh");
            cmd.arg(&script);
            cmd
        };
        let warning = "[0.001s][warning][perf,memops] Cannot use file /tmp/hsperfdata_u/1 \
                       because it is locked by another process (errno = 11)";
        let around = javac(&format!(
            "echo '{warning}'\necho 'javac 25.0.5'\necho '{warning}'\n"
        ));
        assert_eq!(version_of(around).unwrap(), "25.0.5");

        let err = version_of(javac(&format!("echo '{warning}'\n"))).unwrap_err();
        assert!(
            matches!(&err, StdlibError::Javac { stderr } if stderr.contains("no version line")),
            "{err}"
        );
    }

    /// Version strings `javac -version` printed for JDK 25, 27 and a 28 early-access build.
    #[test]
    fn the_feature_release_is_the_leading_number() {
        assert_eq!(feature_of("25.0.5.1").unwrap(), 25);
        assert_eq!(feature_of("27.0.1.1").unwrap(), 27);
        assert_eq!(feature_of("28-ea").unwrap(), 28);
        assert!(feature_of("ea-28").is_err());
    }

    #[test]
    fn jdk_identity_follows_links_into_a_jdk_and_stands_in_for_a_shim() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().canonicalize().unwrap();
        let home = root.join("jdk");
        fs::create_dir_all(home.join("bin")).unwrap();
        fs::create_dir_all(home.join("lib")).unwrap();
        executable(&home.join("bin/javac"), "");
        fs::write(home.join("release"), "JAVA_VERSION=\"25\"").unwrap();
        fs::write(home.join("lib/modules"), "image").unwrap();

        // A link on PATH into the JDK, behind a non-executable `javac` that is skipped.
        let (skipped, linked) = (root.join("skipped"), root.join("linked"));
        fs::create_dir_all(&skipped).unwrap();
        fs::create_dir_all(&linked).unwrap();
        fs::write(skipped.join("javac"), "").unwrap();
        std::os::unix::fs::symlink(home.join("bin/javac"), linked.join("javac")).unwrap();
        let path = std::env::join_paths([&skipped, &linked]).unwrap();
        let id = |java_home: Option<&str>| jdk_identity(&path, java_home.map(OsStr::new)).unwrap();
        let first = id(None);
        assert!(
            first.starts_with(&format!("jdk {}\n", home.display())),
            "{first}"
        );
        assert!(first.contains("JAVA_VERSION"), "{first}");
        assert_eq!(
            id(Some("/elsewhere")),
            first,
            "JAVA_HOME does not choose this javac"
        );
        fs::write(home.join("release"), "JAVA_VERSION=\"26\"").unwrap();
        assert_ne!(id(None), first);

        // A shim stands in by its target and JAVA_HOME.
        let shims = root.join("shims");
        fs::create_dir_all(&shims).unwrap();
        executable(&shims.join("javac"), "#!/bin/sh\n");
        let shim_path = std::env::join_paths([&shims, &linked]).unwrap();
        let shim =
            |java_home: Option<&str>| jdk_identity(&shim_path, java_home.map(OsStr::new)).unwrap();
        assert!(shim(None).starts_with(&format!("shim {}\n", shims.join("javac").display())));
        assert_ne!(shim(Some("/a")), shim(Some("/b")));

        assert!(matches!(
            jdk_identity(skipped.as_os_str(), None),
            Err(StdlibError::Javac { .. })
        ));
    }

    #[test]
    fn a_javac_inside_a_jdk_names_its_home_and_a_shim_does_not() {
        let dir = tempfile::tempdir().unwrap();
        let home = dir.path().join("jdk");
        fs::create_dir_all(home.join("bin")).unwrap();
        fs::write(home.join("bin/javac"), "").unwrap();
        fs::write(home.join("release"), "JAVA_VERSION=\"25\"").unwrap();
        assert_eq!(jdk_home_of(&home.join("bin/javac")), Some(home.clone()));

        // A shim folder, and a `bin` folder whose parent is no JDK.
        fs::create_dir_all(dir.path().join("shims")).unwrap();
        assert_eq!(jdk_home_of(&dir.path().join("shims/javac")), None);
        fs::remove_file(home.join("release")).unwrap();
        assert_eq!(jdk_home_of(&home.join("bin/javac")), None);
    }

    /// The JVM options change what the build costs, not what it writes.
    #[test]
    fn jvm_flags_leave_every_class_file_unchanged() {
        let root = workspace_root();
        let (with, without) = (tempfile::tempdir().unwrap(), tempfile::tempdir().unwrap());
        let tuned = compile_with(&root, with.path(), &JAVAC_JVM_FLAGS).unwrap();
        let plain = compile_with(&root, without.path(), &[]).unwrap();
        let relative = |files: &[PathBuf], base: &Path| -> Vec<PathBuf> {
            files
                .iter()
                .map(|f| f.strip_prefix(base).unwrap().to_owned())
                .collect()
        };
        assert_eq!(
            relative(&tuned, with.path()),
            relative(&plain, without.path())
        );
        for (a, b) in tuned.iter().zip(&plain) {
            assert!(
                fs::read(a).unwrap() == fs::read(b).unwrap(),
                "{} differs",
                a.display()
            );
        }
    }

    /// The list of public and protected JDK members our library lacks, which the lookups of method handles
    /// answer from, is what the probe prints now. `UPDATE_JDK_MEMBERS=1` writes it.
    #[test]
    fn jdk_members_list_is_current() {
        use ristretto_classfile::{ClassFile, FieldAccessFlags, MethodAccessFlags};
        use std::collections::BTreeSet;
        use std::io::Write;

        const HEADER: &str = "# The members of JDK classes that our library lacks: class, name, descriptor, kind, visibility.\n\
                              # Made by crates/brolgac/tests/jdk_members/JdkMembers.java; do not edit.\n\
                              # To rewrite: UPDATE_JDK_MEMBERS=1 cargo test -p brolgac jdk_members_list_is_current\n";
        let root = workspace_root();
        let out = tempfile::TempDir::new().expect("temp dir");
        let mut ours: BTreeSet<String> = brolga_frontend::handles::builtin_members();
        for path in compile(&root, out.path()).unwrap_or_else(|e| panic!("{e}")) {
            let bytes = fs::read(&path).expect("read class file");
            let cf = ClassFile::from_bytes(&bytes).expect("parse class file");
            let cp = &cf.constant_pool;
            let class = cf.class_name().expect("class name").to_rust_string();
            if !class.starts_with("java/") {
                continue;
            }
            for method in &cf.methods {
                let visible = method
                    .access_flags
                    .intersects(MethodAccessFlags::PUBLIC | MethodAccessFlags::PROTECTED);
                if visible {
                    let name = cp.try_get_utf8(method.name_index).expect("name");
                    let descriptor = cp
                        .try_get_utf8(method.descriptor_index)
                        .expect("descriptor");
                    ours.insert(format!("{class} {name} {descriptor}"));
                }
            }
            for field in &cf.fields {
                let visible = field
                    .access_flags
                    .intersects(FieldAccessFlags::PUBLIC | FieldAccessFlags::PROTECTED);
                if visible {
                    let name = cp.try_get_utf8(field.name_index).expect("name");
                    let descriptor = cp.try_get_utf8(field.descriptor_index).expect("descriptor");
                    ours.insert(format!("{class} {name} {descriptor}"));
                }
            }
            ours.insert(class);
        }

        let probe = root.join("crates/brolgac/tests/jdk_members/JdkMembers.java");
        let mut java = std::process::Command::new("java")
            .arg(probe)
            .stdin(std::process::Stdio::piped())
            .stdout(std::process::Stdio::piped())
            .spawn()
            .expect("run java");
        let mut stdin = java.stdin.take().expect("piped");
        for line in &ours {
            writeln!(stdin, "{line}").expect("write to the probe");
        }
        drop(stdin);
        let output = java.wait_with_output().expect("the probe ends");
        assert!(output.status.success(), "the probe failed");
        let printed = String::from_utf8(output.stdout).expect("the probe prints UTF-8");

        let list = root.join("crates/brolga-frontend/src/jdk_members.txt");
        let expected = format!("{HEADER}{printed}");
        if std::env::var_os("UPDATE_JDK_MEMBERS").is_some() {
            fs::write(&list, &expected).expect("write the list");
        }
        let held = fs::read_to_string(&list).expect("read the list");
        assert!(
            held == expected,
            "{} is stale; run UPDATE_JDK_MEMBERS=1 cargo test -p brolgac jdk_members_list_is_current",
            list.display()
        );
    }
}
