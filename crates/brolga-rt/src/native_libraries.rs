//! Shared libraries of C that a program opens while it runs, for `java.lang.foreign` and
//! `System.load`. A program's build needs none of them.

use std::{
    ffi::CStr,
    sync::{
        Mutex,
        atomic::{AtomicU32, Ordering},
    },
};
#[cfg(unix)]
use std::{
    ffi::OsStr,
    os::unix::ffi::{OsStrExt, OsStringExt},
};

#[cfg(windows)]
use crate::platform::OsStringExt;
use crate::{
    fp_control,
    gc::{ARRAY_PAYLOAD_OFFSET, JrtArrayHeader, JrtObjectHeader},
    launcher_options, privilege,
};

/// What the loader said about the last library it refused.
static REFUSAL: Mutex<Vec<u8>> = Mutex::new(Vec::new());

/// The C library and the libraries that are part of it on the JVM's list: what the default
/// lookup searches.
#[cfg(target_os = "linux")]
const STANDARD: &[&CStr] = &[c"libc.so.6", c"libm.so.6", c"libdl.so.2"];
#[cfg(target_os = "macos")]
const STANDARD: &[&CStr] = &[c"libSystem.B.dylib"];
#[cfg(windows)]
const STANDARD: &[&CStr] = &[c"msvcrt.dll"];

/// The payload of a `byte[]`.
///
/// # Safety
/// `array` must be a live `byte[]` that nothing else reads or writes while the slice is held.
unsafe fn payload<'a>(array: *mut JrtObjectHeader) -> &'a mut [u8] {
    // SAFETY: The caller guarantees a live array, so the header and payload are readable.
    unsafe {
        let len = (*(array as *const JrtArrayHeader)).length as usize;
        std::slice::from_raw_parts_mut((array as *mut u8).add(ARRAY_PAYLOAD_OFFSET), len)
    }
}

/// The C string that a `byte[]` holds.
///
/// # Safety
/// `array` must be a live `byte[]` whose only NUL is its last element.
unsafe fn c_string<'a>(array: *mut JrtObjectHeader) -> &'a CStr {
    // SAFETY: The caller guarantees the array.
    let bytes = unsafe { payload(array) };
    CStr::from_bytes_with_nul(bytes).expect("Java appends one NUL and rejects NUL inside a name")
}

/// Writes what fits of `bytes` into `buffer` and returns the length of `bytes`.
///
/// # Safety
/// `buffer` must be a live `byte[]`.
unsafe fn answer(buffer: *mut JrtObjectHeader, bytes: &[u8]) -> i32 {
    // SAFETY: The caller guarantees the array.
    let out = unsafe { payload(buffer) };
    let fits = bytes.len().min(out.len());
    out[..fits].copy_from_slice(&bytes[..fits]);
    i32::try_from(bytes.len()).expect("a path or a loader message is short")
}

/// How many calls that run a library's constructors or destructors are in progress.
static LOADING: AtomicU32 = AtomicU32::new(0);

/// Whether a library's constructors or destructors may be running.
#[cfg(target_os = "linux")]
pub(crate) fn loading() -> bool {
    LOADING.load(Ordering::Relaxed) != 0
}

fn open(name: &CStr) -> i64 {
    LOADING.fetch_add(1, Ordering::Relaxed);
    let library = fp_control::around_library_load(|| {
        // SAFETY: `name` is a C string. Loading runs the library's constructors, which is what
        // the program asked for.
        unsafe { libc::dlopen(name.as_ptr(), libc::RTLD_LAZY | libc::RTLD_LOCAL) }
    });
    LOADING.fetch_sub(1, Ordering::Relaxed);
    library.expose_provenance() as i64
}

fn find(library: i64, symbol: &CStr) -> i64 {
    let library = std::ptr::with_exposed_provenance_mut(library as usize);
    // SAFETY: `library` is a handle from `dlopen` that has not been closed, and `symbol` is a
    // C string.
    let address = unsafe { libc::dlsym(library, symbol.as_ptr()) };
    address.expose_provenance() as i64
}

/// Opens the library that `name` names, a path or a file name the loader searches for. Returns
/// 0 when the loader refuses it, and keeps what it said.
///
/// # Safety
/// `name` must be a live `byte[]` whose only NUL is its last element.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_library_open(name: *mut JrtObjectHeader) -> i64 {
    // SAFETY: The caller guarantees the array.
    let library = open(unsafe { c_string(name) });
    if library == 0 {
        // SAFETY: `dlerror` returns null or a C string that lives until the next loader call.
        let said = unsafe {
            let said = libc::dlerror();
            (!said.is_null()).then(|| CStr::from_ptr(said).to_bytes().to_vec())
        };
        *REFUSAL.lock().unwrap_or_else(|e| e.into_inner()) = said.unwrap_or_default();
    }
    library
}

/// Gives up one opening of `library`.
///
/// # Safety
/// `library` must be a handle that [`jrt_library_open`] returned, closed no more often than it
/// was opened, and no address in the library may be used after its last close.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_library_close(library: i64) {
    LOADING.fetch_add(1, Ordering::Relaxed);
    // SAFETY: The caller guarantees the handle.
    unsafe { libc::dlclose(std::ptr::with_exposed_provenance_mut(library as usize)) };
    LOADING.fetch_sub(1, Ordering::Relaxed);
}

/// The address of `symbol` in `library` or a library it depends on, or 0.
///
/// # Safety
/// `library` must be an open handle, and `symbol` a live `byte[]` whose only NUL is its last
/// element.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_library_find(library: i64, symbol: *mut JrtObjectHeader) -> i64 {
    // SAFETY: The caller guarantees the array.
    find(library, unsafe { c_string(symbol) })
}

/// The address of `symbol` in the standard C libraries, or 0.
///
/// # Safety
/// `symbol` must be a live `byte[]` whose only NUL is its last element.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_library_find_standard(symbol: *mut JrtObjectHeader) -> i64 {
    // SAFETY: The caller guarantees the array.
    let symbol = unsafe { c_string(symbol) };
    for name in STANDARD {
        // These stay open: the program links the C library, so closing would free nothing.
        let library = open(name);
        if library != 0 {
            let address = find(library, symbol);
            if address != 0 {
                return address;
            }
        }
    }
    0
}

/// Copies what the loader said about the last refusal into `buffer` and returns how many bytes
/// it holds.
///
/// # Safety
/// `buffer` must be a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_library_last_error(buffer: *mut JrtObjectHeader) -> i32 {
    let said = REFUSAL.lock().unwrap_or_else(|e| e.into_inner());
    // SAFETY: The caller guarantees the array.
    let length = unsafe { answer(buffer, &said) };
    // SAFETY: As above.
    length.min(unsafe { payload(buffer) }.len() as i32)
}

/// Writes the absolute path, free of links, of the file `path` names into `buffer` and returns
/// its length, or -1 when there is no such file or the path does not fit.
///
/// # Safety
/// `path` must be a live `byte[]` whose only NUL is its last element, and `buffer` another live
/// `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_library_canonical(
    path: *mut JrtObjectHeader,
    buffer: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees the array.
    let path = unsafe { c_string(path) };
    let Some(resolved) = canonical(path) else {
        return -1;
    };
    // SAFETY: The caller guarantees the array.
    if resolved.len() > unsafe { payload(buffer) }.len() {
        return -1;
    }
    // SAFETY: As above.
    unsafe { answer(buffer, &resolved) }
}

#[cfg(unix)]
fn canonical(path: &CStr) -> Option<Vec<u8>> {
    let resolved = std::fs::canonicalize(OsStr::from_bytes(path.to_bytes())).ok()?;
    Some(resolved.into_os_string().into_vec())
}

/// The path in the form a program sees, which the standard library does not give.
#[cfg(windows)]
fn canonical(path: &CStr) -> Option<Vec<u8>> {
    let mut resolved = [0u8; libc::PATH_MAX as usize];
    // SAFETY: `path` is a C string and `resolved` has `PATH_MAX` bytes.
    let found = unsafe { libc::realpath(path.as_ptr(), resolved.as_mut_ptr().cast()) };
    (!found.is_null()).then(|| {
        CStr::from_bytes_until_nul(&resolved)
            .expect("`realpath` ends what it writes")
            .to_bytes()
            .to_vec()
    })
}

/// The folders a JVM on this host would search for a library by name, unless it was told others:
/// Debian's builds add the host's multiarch folders to those of other builds.
fn default_folders() -> &'static str {
    #[cfg(windows)]
    return ".";
    #[cfg(target_os = "macos")]
    return "/Library/Java/Extensions:/usr/lib/java:.";
    #[cfg(all(target_os = "linux", target_arch = "x86_64"))]
    let (multiarch, debian) = (
        "/usr/lib/x86_64-linux-gnu",
        "/usr/java/packages/lib:/usr/lib/x86_64-linux-gnu/jni:/lib/x86_64-linux-gnu:\
         /usr/lib/x86_64-linux-gnu:/usr/lib/jni:/lib:/usr/lib",
    );
    #[cfg(all(target_os = "linux", target_arch = "aarch64"))]
    let (multiarch, debian) = (
        "/usr/lib/aarch64-linux-gnu",
        "/usr/java/packages/lib:/usr/lib/aarch64-linux-gnu/jni:/lib/aarch64-linux-gnu:\
         /usr/lib/aarch64-linux-gnu:/usr/lib/jni:/lib:/usr/lib",
    );
    #[cfg(target_os = "linux")]
    if std::path::Path::new(multiarch).is_dir() {
        debian
    } else {
        "/usr/java/packages/lib:/usr/lib64:/lib64:/lib:/usr/lib"
    }
}

/// Writes what a JVM would give `java.library.path` into `buffer` and returns its length, which
/// may exceed the buffer's: `-Djava.library.path` from `JAVA_TOOL_OPTIONS`, or the default
/// folders after those of `LD_LIBRARY_PATH`.
///
/// # Safety
/// `buffer` must be a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_library_search_path(buffer: *mut JrtObjectHeader) -> i32 {
    let folders = match launcher_options::options().property(b"java.library.path") {
        Some(given) => given.to_vec(),
        None => {
            let mut folders = Vec::new();
            if let Some(first) = privilege::own_variable("LD_LIBRARY_PATH") {
                folders = first.into_vec();
                folders.push(b':');
            }
            folders.extend_from_slice(default_folders().as_bytes());
            folders
        }
    };
    // SAFETY: The caller guarantees the array.
    unsafe { answer(buffer, &folders) }
}

/// Whether a library's file name ends in `.dylib` here and not in `.so`.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_library_dylib() -> i32 {
    i32::from(cfg!(target_os = "macos"))
}
