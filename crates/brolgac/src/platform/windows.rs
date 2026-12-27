//! Windows on x86-64, built from another system: COFF objects, linked by MinGW-w64's GCC driver
//! and GNU ld.

use std::{
    collections::BTreeMap,
    ffi::OsString,
    io,
    path::{Path, PathBuf},
    process::Command,
};

use cranelift_module::DataDescription;
use cranelift_object::object::{self, BinaryFormat};

use super::{Link, Platform};
use crate::{CompilerError, Symbols, project};

pub(crate) struct Windows;

/// Holds the settings record. An image's section header keeps eight bytes of a name, and GNU ld
/// writes a longer one to the string table, where `object` finds it.
const SETTINGS_SECTION: &str = ".brolga.settings";

/// The main thread's stack. Windows fixes it when the program starts, so it holds the largest
/// stack a program may ask for without the linker's help: the default stack and the runtime's
/// reserve fit eight times over.
const STACK_BYTES: u64 = 16 * 1024 * 1024;

impl Platform for Windows {
    fn without_sockets(&self) -> Option<&'static str> {
        Some("Windows")
    }

    fn composes_file_names(&self) -> bool {
        false
    }

    fn binary_format(&self) -> BinaryFormat {
        BinaryFormat::Coff
    }

    fn settings_section(&self) -> &'static str {
        SETTINGS_SECTION
    }

    fn place_settings_record(&self, record: &mut DataDescription) {
        record.set_custom_section(SETTINGS_SECTION);
    }

    fn code_section(&self) -> &'static str {
        ".text"
    }

    fn finish_object(&self, _object: &mut object::write::Object<'static>) {}

    fn linker(&self) -> &'static str {
        "x86_64-w64-mingw32-gcc"
    }

    /// GNU ld drops unreferenced sections of a COFF object as it does of an ELF one, and each
    /// function has its own section. The libraries after the runtime are the Windows ones that
    /// Rust's standard library and the runtime call. `-static` leaves the program needing no
    /// MinGW library at run time. Windows loads the program at an address it picks for each run
    /// when the linker can be trusted with that.
    fn link_arguments(&self, link: &Link<'_>) -> Vec<OsString> {
        let mut arguments: Vec<OsString> = vec![
            link.object.into(),
            link.runtime.into(),
            "-o".into(),
            link.output.into(),
            "-static".into(),
            "-Wl,--gc-sections".into(),
            format!("-Wl,--undefined={}", project::RECORD_SYMBOL).into(),
            format!("-Wl,--stack,{STACK_BYTES}").into(),
        ];
        if !places_thread_locals(&linker_version(self.linker())) {
            // The executable loads where it was linked for.
            arguments.push("-Wl,--disable-dynamicbase,--disable-reloc-section".into());
        }
        match link.symbols {
            Symbols::Stripped => arguments.push("-Wl,--strip-all".into()),
            Symbols::Kept => {}
        }
        arguments.extend(
            [
                "-lkernel32",
                "-ladvapi32",
                "-lntdll",
                "-luserenv",
                "-lws2_32",
                "-ldbghelp",
            ]
            .map(OsString::from),
        );
        arguments
    }

    fn listable_object(&self, object: &Path, _copy: &Path) -> io::Result<PathBuf> {
        Ok(object.to_owned())
    }

    /// Every function's section has one name, so the linker's list of what it drops names no
    /// function, and none is reported.
    fn dropped_functions(
        &self,
        _functions: &BTreeMap<String, u64>,
        _printed: &str,
        _listing: &Path,
    ) -> Result<Vec<String>, CompilerError> {
        Ok(Vec::new())
    }

    fn linker_not_started(&self, error: &io::Error) -> CompilerError {
        CompilerError::Linker(format!(
            "cannot run the C compiler `{}`: {error}. brolgac links with it; on Debian or \
             Ubuntu, install the package mingw-w64",
            self.linker()
        ))
    }

    fn explain_link_failure(&self, printed: &str) -> String {
        printed.to_owned()
    }
}

/// The first GNU ld whose programs keep their thread-local variables when Windows moves them.
const THREAD_LOCALS_PLACED: (u32, u32) = (2, 44);

/// What the linker that `driver` runs prints about its version, or nothing when it cannot be
/// asked. The link that follows reports a driver that does not start.
fn linker_version(driver: &str) -> String {
    Command::new(driver)
        .arg("-Wl,--version")
        .output()
        .map(|output| String::from_utf8_lossy(&output.stdout).into_owned())
        .unwrap_or_default()
}

/// Whether a program from the linker that printed `version` runs at any address. The runtime's
/// thread-local variables are found by their offsets in a block. An older GNU ld lists each
/// offset among the addresses that a move of the image changes, so a moved program reads its
/// thread-local variables from the wrong place. A linker that is not recognized counts as one
/// of those.
fn places_thread_locals(version: &str) -> bool {
    version.lines().any(|line| {
        if line.starts_with("LLD ") {
            return true;
        }
        let Some(number) = line
            .strip_prefix("GNU ld ")
            .and_then(|rest| rest.split_whitespace().last())
        else {
            return false;
        };
        let mut parts = number.split('.').map(str::parse::<u32>);
        match (parts.next(), parts.next()) {
            (Some(Ok(major)), Some(Ok(minor))) => (major, minor) >= THREAD_LOCALS_PLACED,
            _ => false,
        }
    })
}

#[cfg(test)]
mod tests {
    use super::places_thread_locals;

    #[test]
    fn gnu_ld_places_thread_locals_from_2_44() {
        assert!(!places_thread_locals(
            "GNU ld (GNU Binutils) 2.41.90.20240122\nCopyright (C) 2024\n"
        ));
        assert!(!places_thread_locals(
            "GNU ld (GNU Binutils for Ubuntu) 2.43.1\n"
        ));
        assert!(places_thread_locals("GNU ld (GNU Binutils) 2.44\n"));
        assert!(places_thread_locals(
            "GNU ld (GNU Binutils) 2.45.90.20260105\n"
        ));
        assert!(places_thread_locals("GNU ld (GNU Binutils) 3.0\n"));
    }

    #[test]
    fn lld_places_thread_locals() {
        assert!(places_thread_locals(
            "LLD 21.0.0 (compatible with GNU linkers)\n"
        ));
    }

    #[test]
    fn an_unrecognized_linker_does_not_place_thread_locals() {
        assert!(!places_thread_locals(""));
        assert!(!places_thread_locals("GNU ld (GNU Binutils) trunk\n"));
        assert!(!places_thread_locals(
            "mold 2.40.4 (compatible with GNU ld)\n"
        ));
    }
}
