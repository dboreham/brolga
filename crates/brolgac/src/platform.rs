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
};

use cranelift_module::DataDescription;
use cranelift_object::object::{self, BinaryFormat};

pub(crate) use macos::MacOs;
pub(crate) use windows::Windows;

use crate::{CompilerError, Symbols};

/// Every system whose binaries brolgac can read.
const ALL: [&dyn Platform; 3] = [&linux::Linux, &MacOs, &Windows];

/// The system the compiler runs on, which is the one it builds for.
pub(crate) fn host() -> &'static dyn Platform {
    #[cfg(target_os = "linux")]
    return &linux::Linux;
    #[cfg(target_os = "macos")]
    return &MacOs;
}

/// The variable that names a system to build for other than the one the compiler runs on.
pub const TARGET_VARIABLE: &str = "BROLGAC_TARGET";

/// The one value [`TARGET_VARIABLE`] takes: Windows on x86-64, linked with MinGW-w64.
pub const WINDOWS_TARGET: &str = "x86_64-pc-windows-gnu";

/// Whether the build is for Windows and not for the system the compiler runs on.
///
/// # Panics
/// When [`TARGET_VARIABLE`] names anything else.
pub(crate) fn targets_windows() -> bool {
    match std::env::var(TARGET_VARIABLE) {
        Err(_) => false,
        Ok(name) if name == WINDOWS_TARGET => true,
        Ok(name) => panic!("{TARGET_VARIABLE} is {name}, and only {WINDOWS_TARGET} is known"),
    }
}

/// The system the build is for: the one the compiler runs on, unless [`TARGET_VARIABLE`] names
/// another.
pub(crate) fn target() -> &'static dyn Platform {
    if targets_windows() { &Windows } else { host() }
}

/// The system whose binaries have the format `format`.
pub(crate) fn of_binary(format: BinaryFormat) -> Option<&'static dyn Platform> {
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
