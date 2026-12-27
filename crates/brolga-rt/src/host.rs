//! Facts about the host for `System.getProperty` and `System.getenv`.
//!
//! Each function copies a block of NUL-separated byte strings into a Java `byte[]` and returns
//! the block's full length. A caller whose array was too short calls again with a larger one.
//! Java decodes the bytes, as UTF-8 on macOS and in the locale's charset elsewhere, so the runtime
//! allocates nothing.

#[cfg(unix)]
use std::os::unix::ffi::OsStrExt;
use std::{ffi::CStr, mem::MaybeUninit, ptr};

#[cfg(windows)]
use crate::platform::OsStrExt;

use crate::{
    gc::{ARRAY_PAYLOAD_OFFSET, JrtArrayHeader, JrtObjectHeader},
    launcher_options, stdio,
};

/// Copies as much of `block` as fits into `buf` and returns the block's length.
///
/// # Safety
/// `buf` must be a live `byte[]`.
pub(crate) unsafe fn fill(buf: *mut JrtObjectHeader, block: &[u8]) -> i32 {
    // SAFETY: The caller guarantees `buf` is a live array, so its header is readable.
    let capacity = unsafe { (*(buf as *const JrtArrayHeader)).length } as usize;
    let n = block.len().min(capacity);
    // SAFETY: The payload holds `capacity >= n` bytes, and `block` cannot overlap the GC heap.
    unsafe {
        ptr::copy_nonoverlapping(
            block.as_ptr(),
            (buf as *mut u8).add(ARRAY_PAYLOAD_OFFSET),
            n,
        );
    }
    i32::try_from(block.len()).expect("a host data block fits in a Java array")
}

/// The process environment as `NAME=value` entries, each followed by a NUL.
///
/// # Safety
/// `buf` must be a live `byte[]`; the Java caller passes a non-null one.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_system_environment(buf: *mut JrtObjectHeader) -> i32 {
    let mut block = Vec::new();
    for (name, value) in std::env::vars_os() {
        block.extend_from_slice(name.as_bytes());
        block.push(b'=');
        block.extend_from_slice(value.as_bytes());
        block.push(0);
    }
    // SAFETY: The caller guarantees `buf` is a live `byte[]`.
    unsafe { fill(buf, &block) }
}

/// System properties that depend on the host, as alternating keys and values, each followed by
/// a NUL. A property the host cannot supply is left out.
///
/// # Safety
/// `buf` must be a live `byte[]`; the Java caller passes a non-null one.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_system_host_properties(buf: *mut JrtObjectHeader) -> i32 {
    let mut block = Vec::new();
    let mut put = |key: &str, value: &[u8]| {
        block.extend_from_slice(key.as_bytes());
        block.push(0);
        block.extend_from_slice(value);
        block.push(0);
    };

    #[cfg(target_os = "macos")]
    {
        // The JVM kept the system's name of before 2016.
        put("os.name", b"Mac OS X");
        if let Some(version) = crate::platform::product_version() {
            put("os.version", &version);
        }
        if let Some(folder) = crate::platform::temporary_folder() {
            put("java.io.tmpdir", &folder);
        }
        put("sun.jnu.encoding", b"UTF-8");
    }
    // SAFETY: `uname` fills the whole struct when it succeeds.
    #[cfg(any(target_os = "linux", windows))]
    let mut uts = unsafe { MaybeUninit::<libc::utsname>::zeroed().assume_init() };
    // SAFETY: `uts` is a writable `utsname`.
    #[cfg(any(target_os = "linux", windows))]
    if unsafe { libc::uname(&mut uts) } == 0 {
        // SAFETY: On success both fields hold NUL-terminated strings.
        let (sysname, release) = unsafe {
            (
                CStr::from_ptr(uts.sysname.as_ptr()),
                CStr::from_ptr(uts.release.as_ptr()),
            )
        };
        put("os.name", sysname.to_bytes());
        put("os.version", release.to_bytes());
    }
    put("os.arch", os_arch().as_bytes());

    if let Some((name, home)) = user_entry() {
        put("user.name", &name);
        put("user.home", &home);
    }
    #[cfg(not(windows))]
    if let Ok(dir) = std::env::current_dir() {
        put("user.dir", dir.as_os_str().as_bytes());
    }
    // A program sees Windows's folders as paths under `/`.
    #[cfg(windows)]
    {
        let seen = |folder: std::path::PathBuf| {
            let path = libc::posix_path(&folder.to_string_lossy());
            let trimmed = path.trim_end_matches('/');
            (if trimmed.is_empty() { "/" } else { trimmed }).to_owned()
        };
        if let Ok(dir) = std::env::current_dir() {
            put("user.dir", seen(dir).as_bytes());
        }
        put("java.io.tmpdir", seen(std::env::temp_dir()).as_bytes());
    }

    let codeset = stdio::locale_codeset();
    put("native.encoding", codeset);
    // The encoding of file names, which follows the locale's as the native encoding does.
    put("sun.jnu.encoding", codeset);
    let streams = stdio::stream_encoding_name(codeset);
    for key in ["stdout.encoding", "stderr.encoding", "stdin.encoding"] {
        put(key, streams);
    }
    put("java.vm.version", env!("CARGO_PKG_VERSION").as_bytes());

    // `-D` options come last, so they win over everything above.
    for (name, value) in &launcher_options::options().properties {
        block.extend_from_slice(name);
        block.push(0);
        block.extend_from_slice(value);
        block.push(0);
    }

    // SAFETY: The caller guarantees `buf` is a live `byte[]`.
    unsafe { fill(buf, &block) }
}

/// The JVM's name for the processor architecture.
fn os_arch() -> &'static str {
    match std::env::consts::ARCH {
        "x86_64" => "amd64",
        "x86" => "x86",
        other => other,
    }
}

/// The login name and home directory of the real user, from the password database.
fn user_entry() -> Option<(Vec<u8>, Vec<u8>)> {
    let mut storage = vec![0 as libc::c_char; 16 * 1024];
    // SAFETY: `getpwuid_r` fills the whole struct when it reports an entry.
    let mut entry = unsafe { MaybeUninit::<libc::passwd>::zeroed().assume_init() };
    let mut found: *mut libc::passwd = ptr::null_mut();
    // SAFETY: Every pointer refers to writable storage of the stated size.
    let rc = unsafe {
        libc::getpwuid_r(
            libc::getuid(),
            &mut entry,
            storage.as_mut_ptr(),
            storage.len(),
            &mut found,
        )
    };
    if rc != 0 || found.is_null() {
        return None;
    }
    // SAFETY: A found entry's name and directory are NUL-terminated strings inside `storage`.
    unsafe {
        Some((
            CStr::from_ptr(entry.pw_name).to_bytes().to_vec(),
            CStr::from_ptr(entry.pw_dir).to_bytes().to_vec(),
        ))
    }
}

/// Fills `buf` from the kernel's random source with `getrandom(2)`, which blocks only until the
/// source is first seeded. `SecureRandom`, `UUID.randomUUID`, temporary file names and the seed of
/// `Math.random` use it.
///
/// # Safety
/// `buf` must be a live `byte[]`; the Java caller passes a non-null one.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_random_bytes(buf: *mut JrtObjectHeader) {
    // SAFETY: The caller guarantees `buf` is a live array, so its header is readable.
    let length = unsafe { (*(buf as *const JrtArrayHeader)).length } as usize;
    // SAFETY: The payload starts `ARRAY_PAYLOAD_OFFSET` bytes into the array and holds `length` bytes.
    let payload = unsafe { (buf as *mut u8).add(ARRAY_PAYLOAD_OFFSET) };
    let mut done = 0;
    while done < length {
        // SAFETY: `payload + done` has `length - done` writable bytes, and nothing runs that could
        // move the array.
        let n = unsafe { crate::platform::random_bytes(payload.add(done).cast(), length - done) };
        if n < 0 {
            let error = crate::platform::last_errno();
            if error == libc::EINTR {
                continue;
            }
            panic!("getrandom failed with error {error}");
        }
        if n == 0 {
            let wanted = length - done;
            panic!("getrandom returned 0 with {wanted} bytes still wanted");
        }
        done += n as usize;
    }
}

/// Whether the program is built for macOS, for library code that answers differently there. The
/// `os.name` property can't tell, because a program can set it.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_on_macos() -> i32 {
    i32::from(cfg!(target_os = "macos"))
}

/// The offset from UTC, in seconds, of the local time zone at `epoch_second`, from the zone the
/// `TZ` variable or `/etc/localtime` selects. `0` when the C library cannot convert the time.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_local_utc_offset(epoch_second: i64) -> i32 {
    let time: libc::time_t = epoch_second;
    // SAFETY: `localtime_r` fills the whole struct when it succeeds.
    let mut tm = unsafe { MaybeUninit::<libc::tm>::zeroed().assume_init() };
    // SAFETY: Both pointers refer to valid storage; `localtime_r` reads `TZ` itself.
    let converted = unsafe { libc::localtime_r(&time, &mut tm) };
    if converted.is_null() {
        return 0;
    }
    i32::try_from(tm.tm_gmtoff).expect("a UTC offset fits in an int")
}
