//! What the system a binary is built for asks of the compiler: what goes into the object file
//! beyond the program, and how that file is linked. Each system has one [`Platform`].

mod linux;
mod macos;
mod windows;

use std::{
    collections::BTreeMap,
    ffi::OsString,
    io,
    path::{Path, PathBuf},
    sync::OnceLock,
};

use cranelift_module::DataDescription;
use cranelift_object::object::{self, BinaryFormat};

pub(crate) use macos::MacOs;
pub(crate) use windows::Windows;

use crate::{CompilerError, Symbols};

/// Every system whose binaries brolgac can read.
const ALL: [&dyn Platform; 3] = [&linux::Linux, &MacOs, &Windows];

/// The system the compiler runs on.
pub(crate) fn host() -> &'static dyn Platform {
    #[cfg(target_os = "linux")]
    return &linux::Linux;
    #[cfg(target_os = "macos")]
    return &MacOs;
}

/// A machine and system a build can be for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Target {
    /// The machine and system the compiler runs on.
    Host,
    /// Windows on x86-64, linked with MinGW-w64.
    WindowsX64,
}

impl Target {
    /// Every target of this compiler. The code generator has the machine it runs on and no
    /// other, so only a compiler on x86-64 builds for Windows.
    pub fn all() -> &'static [Target] {
        if cfg!(target_arch = "x86_64") {
            &[Target::Host, Target::WindowsX64]
        } else {
            &[Target::Host]
        }
    }

    /// The name `--target` takes and the settings record gives.
    pub fn name(self) -> String {
        match self {
            Target::Host => target_lexicon::HOST.to_string(),
            Target::WindowsX64 => "x86_64-pc-windows-gnu".to_owned(),
        }
    }

    /// The target with that name, if this compiler builds for it.
    pub fn named(name: &str) -> Option<Target> {
        Self::all().iter().copied().find(|t| t.name() == name)
    }
}

/// What the build is for, once [`select`] has said so.
static SELECTED: OnceLock<Target> = OnceLock::new();

/// Sets what every build of this process is for. Without it they are for [`Target::Host`].
///
/// # Panics
/// When the process already builds for another target.
pub fn select(target: Target) {
    let selected = *SELECTED.get_or_init(|| target);
    assert_eq!(selected, target, "one process builds for one target");
}

/// What the build is for.
pub fn selected() -> Target {
    SELECTED.get().copied().unwrap_or(Target::Host)
}

/// Whether the build is for Windows and not for the system the compiler runs on.
pub(crate) fn targets_windows() -> bool {
    selected() == Target::WindowsX64
}

/// The system the build is for.
pub(crate) fn target() -> &'static dyn Platform {
    if targets_windows() { &Windows } else { host() }
}

/// The system whose binaries have the format `format`.
pub(crate) fn of_binary(format: BinaryFormat) -> Option<&'static dyn Platform> {
    // A Windows program is a PE image, whose object files are COFF.
    let format = match format {
        BinaryFormat::Pe => BinaryFormat::Coff,
        other => other,
    };
    ALL.into_iter().find(|p| p.binary_format() == format)
}

/// One link of a program's object file and the runtime into an executable.
pub(crate) struct Link<'a> {
    pub object: &'a Path,
    pub runtime: &'a Path,
    pub output: &'a Path,
    pub symbols: Symbols,
    /// Set when the linker is to say which functions it dropped. It is where a linker that
    /// writes a file for this writes it.
    pub listing: Option<&'a Path>,
    /// Whether the executable runs under AddressSanitizer.
    pub address_sanitizer: bool,
}

pub(crate) trait Platform: Sync {
    fn binary_format(&self) -> BinaryFormat;

    /// The system's name, when the runtime has no sockets on it.
    fn without_sockets(&self) -> Option<&'static str>;

    /// Whether `java.io.File` gives names in Unicode Normalization Form C there.
    fn composes_file_names(&self) -> bool;

    /// The name of the section of a binary that holds its settings record.
    fn settings_section(&self) -> &'static str;

    /// Puts `record` in that section, where the link keeps it although nothing refers to it.
    fn place_settings_record(&self, record: &mut DataDescription);

    /// The name of the section of a binary that holds its code.
    fn code_section(&self) -> &'static str;

    /// Adds to the finished object file what the system's linker reads there.
    fn finish_object(&self, object: &mut object::write::Object<'static>);

    /// The C compiler driver that links for this system.
    fn linker(&self) -> &'static str {
        "cc"
    }

    /// The arguments the linker gets for `link`, in order.
    fn link_arguments(&self, link: &Link<'_>) -> Vec<OsString>;

    /// The object file to hand to a link that says what it drops. It is `object` itself, or a
    /// copy written to `copy` that links to the same bytes.
    fn listable_object(&self, object: &Path, copy: &Path) -> io::Result<PathBuf>;

    /// The symbols of the functions the link dropped. `functions` is keyed by the symbol of each
    /// function of the program, `printed` is what the linker wrote to standard error, and
    /// `listing` is the path [`Link::listing`] gave.
    fn dropped_functions(
        &self,
        functions: &BTreeMap<String, u64>,
        printed: &str,
        listing: &Path,
    ) -> Result<Vec<String>, CompilerError>;

    /// Why `cc` could not be started, and what to install.
    fn linker_not_started(&self, error: &io::Error) -> CompilerError;

    /// The output of a failed link, led by what to install when something is missing.
    fn explain_link_failure(&self, printed: &str) -> String;
}
