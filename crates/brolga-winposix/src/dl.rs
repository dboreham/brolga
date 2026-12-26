//! Shared libraries, opened by name as `dlopen` does, over the Windows loader.

use std::{cell::RefCell, ffi::CStr, ptr};

use libc::{c_char, c_int, c_void};
use windows_sys::Win32::{
    Foundation::{FreeLibrary, GetLastError, HMODULE},
    System::LibraryLoader::{GetProcAddress, LoadLibraryW},
};

use crate::paths::windows_path;

pub const RTLD_LAZY: c_int = 1;
pub const RTLD_LOCAL: c_int = 0;

thread_local! {
    /// What `dlerror` says next: the last failure on this thread that it has not yet told.
    static FAILURE: RefCell<Option<Vec<u8>>> = const { RefCell::new(None) };
    /// The text `dlerror` last returned, which lives until the next call.
    static TOLD: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
}

fn failed(what: &str) {
    // SAFETY: Reads the calling thread's last error.
    let error = unsafe { GetLastError() };
    // SAFETY: `strerror` returns a C string that is never freed.
    let reason = unsafe { CStr::from_ptr(crate::errno::strerror(crate::errno::errno_of(error))) };
    let text = format!(
        "{what}: {} (Windows error {error})",
        reason.to_string_lossy()
    )
    .into_bytes();
    FAILURE.with(|failure| *failure.borrow_mut() = Some(text));
}

/// Opens the library `name` names. A name with a separator is a path, in either form; any other
/// is searched for as Windows searches. Windows binds every symbol at once and keeps each
/// library's names to itself, whatever `flags` say.
pub unsafe fn dlopen(name: *const c_char, _flags: c_int) -> *mut c_void {
    // SAFETY: The caller's C string.
    let name = unsafe { CStr::from_ptr(name) }.to_string_lossy();
    let is_path = name.contains(['/', '\\']);
    let wide: Vec<u16> = if is_path {
        windows_path(&name).replace('/', r"\")
    } else {
        name.to_string()
    }
    .encode_utf16()
    .chain([0])
    .collect();
    // SAFETY: `wide` ends in a zero. Loading runs the library's entry point, as the caller asks.
    let module = unsafe { LoadLibraryW(wide.as_ptr()) };
    if module.is_null() {
        failed(&name);
    }
    module.cast()
}

pub unsafe fn dlsym(library: *mut c_void, symbol: *const c_char) -> *mut c_void {
    // SAFETY: The caller's open handle and C string.
    match unsafe { GetProcAddress(library as HMODULE, symbol.cast()) } {
        Some(address) => address as *mut c_void,
        None => {
            // SAFETY: The caller's C string.
            failed(&unsafe { CStr::from_ptr(symbol) }.to_string_lossy());
            ptr::null_mut()
        }
    }
}

pub unsafe fn dlclose(library: *mut c_void) -> c_int {
    // SAFETY: The caller's open handle.
    if unsafe { FreeLibrary(library as HMODULE) } == 0 {
        failed("closing a library");
        return -1;
    }
    0
}

/// The last failure on this thread since the last call, or null. The text lives until the
/// thread's next call.
pub unsafe fn dlerror() -> *mut c_char {
    let Some(mut text) = FAILURE.with(|failure| failure.borrow_mut().take()) else {
        return ptr::null_mut();
    };
    text.push(0);
    TOLD.with(|told| {
        *told.borrow_mut() = text;
        told.borrow_mut().as_mut_ptr().cast()
    })
}
