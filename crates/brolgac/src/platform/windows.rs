//! Windows on x86-64, built from another system: COFF objects, linked by MinGW-w64's GCC driver
//! and GNU ld.

use std::{
    collections::BTreeMap,
    ffi::OsString,
    io,
    path::{Path, PathBuf},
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
    /// MinGW library at run time.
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
            // The executable loads where it was linked for. GNU ld 2.41 lists the offset
            // of each thread-local variable among the addresses that a move of the image
            // changes, so a moved program reads its thread-local variables from the wrong place.
            "-Wl,--disable-dynamicbase,--disable-reloc-section".into(),
        ];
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

    fn missing_linker(&self) -> &'static str {
        "on Debian or Ubuntu, install the package mingw-w64"
    }

    fn explain_link_failure(&self, printed: &str) -> String {
        printed.to_owned()
    }
}
