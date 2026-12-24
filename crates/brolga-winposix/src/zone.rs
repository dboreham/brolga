//! The system's time zone, shown the way Linux shows it: as the text of the link
//! `/etc/localtime`, which names a file under `/usr/share/zoneinfo`.
//!
//! Windows names its zones in its own way ("Mountain Standard Time"). The ICU library that is
//! part of Windows 10 version 1703 and later maps the current one to an IANA name
//! (`ucal_getDefaultTimeZone`). It is loaded when first asked, so a system without it still
//! runs the program, and the link then reads as missing.

use std::{ptr, sync::OnceLock};

use windows_sys::Win32::System::LibraryLoader::{
    GetProcAddress, LOAD_LIBRARY_SEARCH_SYSTEM32, LoadLibraryExW,
};

/// The link whose text names the zone.
pub(crate) const LOCALTIME: &[u8] = b"/etc/localtime";

/// `int32_t ucal_getDefaultTimeZone(UChar *result, int32_t capacity, UErrorCode *status)`.
type GetDefaultTimeZone = unsafe extern "C" fn(*mut u16, i32, *mut i32) -> i32;

/// The IANA name of the system's zone, or `None` when ICU is missing or has no name for it.
fn iana_name() -> Option<String> {
    // `icu.dll` holds all of ICU from version 1903. Before that the calendar functions are in
    // `icuin.dll`.
    for library in ["icu.dll", "icuin.dll"] {
        let wide: Vec<u16> = library.encode_utf16().chain([0]).collect();
        // SAFETY: The name ends in a zero, and the search is the system folder alone.
        let module =
            unsafe { LoadLibraryExW(wide.as_ptr(), ptr::null_mut(), LOAD_LIBRARY_SEARCH_SYSTEM32) };
        if module.is_null() {
            continue;
        }
        // SAFETY: The module stays loaded, and the name is a C string.
        let Some(found) =
            (unsafe { GetProcAddress(module, c"ucal_getDefaultTimeZone".as_ptr().cast()) })
        else {
            continue;
        };
        // SAFETY: ICU documents the function at this name with this signature.
        let get: GetDefaultTimeZone = unsafe { std::mem::transmute(found) };
        let mut name = [0u16; 128];
        let mut status = 0i32;
        // SAFETY: The buffer and the status are this call's own.
        let length = unsafe { get(name.as_mut_ptr(), name.len() as i32, &mut status) };
        // A status above zero is a failure, and "Etc/Unknown" is ICU's name for no answer.
        let length = usize::try_from(length)
            .ok()
            .filter(|&n| status <= 0 && n <= name.len())?;
        let name = String::from_utf16(&name[..length]).ok()?;
        return (!name.is_empty() && name != "Etc/Unknown").then_some(name);
    }
    None
}

/// The text of `/etc/localtime`, or `None` when the zone has no name.
pub(crate) fn localtime_link() -> Option<&'static [u8]> {
    static LINK: OnceLock<Option<Vec<u8>>> = OnceLock::new();
    LINK.get_or_init(|| iana_name().map(|name| format!("/usr/share/zoneinfo/{name}").into_bytes()))
        .as_deref()
}
