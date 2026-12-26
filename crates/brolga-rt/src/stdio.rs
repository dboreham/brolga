//! The standard streams behind `java.lang.System`: unbuffered reads and writes on file
//! descriptors 0, 1 and 2, the locale's character encoding, and the static fields that hold
//! `System.in`, `System.out` and `System.err`.
//!
//! All buffering happens in Java, so what reaches a descriptor and when is decided by the
//! `java.io` classes, as on the JVM.

use std::{
    ffi::CStr,
    ptr,
    sync::OnceLock,
    sync::atomic::{AtomicPtr, Ordering},
};

use crate::{
    gc::{ARRAY_PAYLOAD_OFFSET, JrtObjectHeader},
    shutdown::{self, before_read},
};

/// The address of a static reference field, as the compiler emits it.
type StaticSlot = *mut *mut JrtObjectHeader;

static SYSTEM_IN: AtomicPtr<*mut JrtObjectHeader> = AtomicPtr::new(ptr::null_mut());
static SYSTEM_OUT: AtomicPtr<*mut JrtObjectHeader> = AtomicPtr::new(ptr::null_mut());
static SYSTEM_ERR: AtomicPtr<*mut JrtObjectHeader> = AtomicPtr::new(ptr::null_mut());

/// The `System.getProperty("stdout.encoding")` the JVM picks from the locale: `0` for UTF-8,
/// `1` for US-ASCII, `2` for ISO-8859-1, `3` for ISO-8859-15.
#[repr(i32)]
enum StreamEncoding {
    Utf8 = 0,
    Ascii = 1,
    Latin1 = 2,
    Latin9 = 3,
}

/// The code points at which ISO-8859-15 differs from ISO-8859-1, by byte.
const LATIN9_DIFFERENCES: [(u8, char); 8] = [
    (0xA4, '\u{20AC}'),
    (0xA6, '\u{0160}'),
    (0xA8, '\u{0161}'),
    (0xB4, '\u{017D}'),
    (0xB8, '\u{017E}'),
    (0xBC, '\u{0152}'),
    (0xBD, '\u{0153}'),
    (0xBE, '\u{0178}'),
];

/// Registers the static fields `System.in`, `System.out` and `System.err`, so `setIn`,
/// `setOut` and `setErr` can replace them although Java declares them `final`.
///
/// # Safety
/// Each pointer must be the address of a static reference field that outlives the program.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_init_system_streams(
    input: StaticSlot,
    output: StaticSlot,
    error: StaticSlot,
) {
    SYSTEM_IN.store(input, Ordering::Relaxed);
    SYSTEM_OUT.store(output, Ordering::Relaxed);
    SYSTEM_ERR.store(error, Ordering::Relaxed);
}

/// Forgets the registered fields, which belong to a program that has finished.
pub(crate) fn reset_system_streams() {
    for slot in [&SYSTEM_IN, &SYSTEM_OUT, &SYSTEM_ERR] {
        slot.store(ptr::null_mut(), Ordering::Relaxed);
    }
}

fn store_stream(slot: &AtomicPtr<*mut JrtObjectHeader>, stream: *mut JrtObjectHeader) {
    let field = slot.load(Ordering::Relaxed);
    assert!(
        !field.is_null(),
        "a program that calls System.setIn, setOut or setErr registers System's fields at startup"
    );
    // SAFETY: `jrt_init_system_streams` registered `field` as a live static reference field.
    unsafe { *field = stream };
}

/// `System.setIn(InputStream)`.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_system_set_in(stream: *mut JrtObjectHeader) {
    store_stream(&SYSTEM_IN, stream);
}

/// `System.setOut(PrintStream)`.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_system_set_out(stream: *mut JrtObjectHeader) {
    store_stream(&SYSTEM_OUT, stream);
}

/// `System.setErr(PrintStream)`.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_system_set_err(stream: *mut JrtObjectHeader) {
    store_stream(&SYSTEM_ERR, stream);
}

/// The address of element `off` of `array`.
///
/// # Safety
/// `array` must be a live `byte[]` and `off` a non-negative index no larger than its length.
unsafe fn byte_range(array: *const JrtObjectHeader, off: i32) -> *mut u8 {
    // SAFETY: The caller guarantees the range lies inside the array's payload.
    unsafe { (array as *mut u8).add(ARRAY_PAYLOAD_OFFSET + off as usize) }
}

/// Writes all `len` bytes of `bytes` from `off` to descriptor `fd`. Returns `0`, or `-1` when
/// the write fails. `OutOfMemoryError` can be pending.
///
/// # Safety
/// `bytes` must be a live `byte[]` holding the range; the Java caller checks it.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fd_write(
    fd: i32,
    bytes: *const JrtObjectHeader,
    off: i32,
    len: i32,
) -> i32 {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_fd_write);
    // SAFETY: The caller checked the range.
    let mut data = unsafe { byte_range(bytes, off) } as *const u8;
    let mut left = len as usize;
    while left > 0 {
        // SAFETY: `data` points to `left` readable bytes.
        let n = unsafe { shutdown::write(fd, data, left) };
        if n < 0 {
            if crate::platform::last_errno() == libc::EINTR {
                // The signal ended a blocked write. The shutdown begins before the retry, which
                // then waits as the shutdown's waits do.
                shutdown::begin_if_signalled();
                continue;
            }
            return -1;
        }
        // SAFETY: `write` consumed `n <= left` bytes.
        data = unsafe { data.add(n as usize) };
        left -= n as usize;
    }
    0
}

/// Reads up to `len` bytes from descriptor `fd` into `bytes` from `off`. Returns the count,
/// `-1` at end of input, or `-1 - errno` when the read fails. A zero `len` reads nothing.
///
/// # Safety
/// `bytes` must be a live `byte[]` holding the range; the Java caller checks it.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fd_read(
    fd: i32,
    bytes: *mut JrtObjectHeader,
    off: i32,
    len: i32,
) -> i32 {
    if len == 0 {
        return 0;
    }
    // SAFETY: The caller checked the range.
    let data = unsafe { byte_range(bytes, off) };
    let _transfer = shutdown::Transfer::begin(fd);
    loop {
        before_read(fd, bytes);
        // SAFETY: `data` points to `len` writable bytes.
        let n = unsafe { libc::read(fd, data.cast(), len as usize) };
        if n < 0 {
            let errno = crate::platform::last_errno();
            if errno == libc::EINTR {
                continue;
            }
            return -1 - crate::platform::translate_errno(errno);
        }
        return if n == 0 { -1 } else { n as i32 };
    }
}

/// The bytes descriptor `fd` can deliver without blocking, or `0` when it cannot tell.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_fd_available(fd: i32) -> i32 {
    let mut n: libc::c_int = 0;
    // SAFETY: `FIONREAD` writes one `int` through the pointer.
    let rc = unsafe { libc::ioctl(fd, libc::FIONREAD, &mut n as *mut libc::c_int) };
    if rc < 0 { 0 } else { n }
}

/// The encoding the JVM gives `System.out` and `System.err`: the codeset of the locale that
/// `LC_ALL`, `LC_CTYPE` and `LANG` select, or the C locale's when that locale is not installed.
/// Codesets other than the four below fall back to UTF-8.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_locale_encoding() -> i32 {
    stream_encoding(locale_codeset()) as i32
}

/// The encoding of file names on macOS, which is UTF-8 in every locale. Linux programs ask
/// [`jrt_locale_encoding`] instead.
#[cfg(target_os = "macos")]
#[unsafe(no_mangle)]
pub extern "C" fn jrt_name_encoding() -> i32 {
    StreamEncoding::Utf8 as i32
}

/// The codeset name of the locale the environment selects, such as `UTF-8` or
/// `ANSI_X3.4-1968`. The C locale's codeset stands in when the machine lacks any locale the
/// environment names, as `Locale.getDefault` does.
///
/// Read once, with the only calls to `setlocale` the runtime makes: it must not run beside a
/// thread that uses the locale, so the poller reads this before it starts any helper.
pub(crate) fn locale_codeset() -> &'static [u8] {
    static CODESET: OnceLock<Vec<u8>> = OnceLock::new();
    CODESET.get_or_init(read_codeset)
}

fn read_codeset() -> Vec<u8> {
    // Its answer is kept too, and the default locales ask for it later.
    crate::locale::environment_locale_is_installed();
    #[cfg(target_os = "macos")]
    if !crate::locale::selects_a_codeset() {
        return b"UTF-8".to_vec();
    }
    let name = if crate::locale::environment_locale_is_installed() {
        c""
    } else {
        c"C"
    };
    // SAFETY: `setlocale` selects the locale for one category; only one thread runs Java code,
    // and the runtime copies the result immediately.
    unsafe {
        libc::setlocale(libc::LC_CTYPE, name.as_ptr());
        let name = libc::nl_langinfo(libc::CODESET);
        assert!(
            !name.is_null(),
            "nl_langinfo returns a string for every valid item"
        );
        let codeset = CStr::from_ptr(name).to_bytes();
        // macOS has no codeset for a locale named without one, such as `en_US`.
        #[cfg(target_os = "macos")]
        let codeset = if codeset.is_empty() {
            b"ISO8859-1"
        } else {
            codeset
        };
        codeset.to_vec()
    }
}

/// The codesets of the locales on macOS that the JVM encodes the standard streams in and this
/// runtime does not. For any other it has no charset, writes UTF-8 and still names the codeset, as
/// `eucJP` or `UTF-8@latin`. Found by asking the JVM for each codeset that `locale -a` lists.
#[cfg(target_os = "macos")]
const CODESETS_ONLY_THE_JVM_WRITES: [&[u8]; 11] = [
    b"CP1251",
    b"CP866",
    b"GB18030",
    b"ISO8859-13",
    b"ISO8859-2",
    b"ISO8859-4",
    b"ISO8859-5",
    b"ISO8859-7",
    b"ISO8859-9",
    b"KOI8-R",
    b"KOI8-U",
];

/// The name of the encoding the standard streams use for a locale codeset: the codeset itself
/// when the streams support it, else UTF-8. On macOS it is also the codeset where the JVM names it
/// and writes UTF-8.
pub(crate) fn stream_encoding_name(codeset: &[u8]) -> &[u8] {
    match stream_encoding(codeset) {
        #[cfg(target_os = "macos")]
        StreamEncoding::Utf8 if !CODESETS_ONLY_THE_JVM_WRITES.contains(&codeset) => codeset,
        StreamEncoding::Utf8 => b"UTF-8",
        StreamEncoding::Ascii | StreamEncoding::Latin1 | StreamEncoding::Latin9 => codeset,
    }
}

/// Decodes bytes from the environment, such as a program argument, in the locale's codeset as
/// the JVM does: ASCII replaces each byte above 0x7F, Latin-1 maps each byte to its code point,
/// ISO-8859-15 does the same except at the eight bytes in [`LATIN9_DIFFERENCES`], and every
/// other codeset reads as UTF-8 with invalid sequences replaced.
pub(crate) fn decode_locale_bytes(bytes: &[u8]) -> String {
    if bytes.is_ascii() {
        return String::from_utf8(bytes.to_vec()).expect("ASCII is UTF-8");
    }
    // Arguments are UTF-8 in every locale on macOS, as file names are.
    #[cfg(target_os = "macos")]
    let locale_codeset = || b"UTF-8".as_slice();
    match stream_encoding(locale_codeset()) {
        StreamEncoding::Ascii => bytes
            .iter()
            .map(|&b| if b.is_ascii() { b as char } else { '\u{fffd}' })
            .collect(),
        StreamEncoding::Latin1 => bytes.iter().map(|&b| b as char).collect(),
        StreamEncoding::Latin9 => bytes.iter().map(|&b| latin9_char(b)).collect(),
        StreamEncoding::Utf8 => decode_utf8_like_jvm(bytes),
    }
}

fn latin9_char(byte: u8) -> char {
    LATIN9_DIFFERENCES
        .iter()
        .find(|&&(b, _)| b == byte)
        .map_or(byte as char, |&(_, c)| c)
}

/// UTF-8 with each malformed sequence replaced by U+FFFD, sized as the JVM sizes it. That is the
/// maximal valid prefix, as in [`String::from_utf8_lossy`], except that `ED` followed by
/// `A0`-`BF` (an encoded surrogate) is one sequence of up to three bytes.
fn decode_utf8_like_jvm(mut bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len());
    loop {
        match std::str::from_utf8(bytes) {
            Ok(valid) => {
                out.push_str(valid);
                return out;
            }
            Err(e) => {
                let (valid, rest) = bytes.split_at(e.valid_up_to());
                out.push_str(std::str::from_utf8(valid).expect("prefix checked valid"));
                out.push('\u{fffd}');
                let skip = match rest {
                    [0xED, 0xA0..=0xBF, 0x80..=0xBF, ..] => 3,
                    [0xED, 0xA0..=0xBF, ..] => 2,
                    _ => e.error_len().unwrap_or(rest.len()),
                };
                bytes = &rest[skip..];
            }
        }
    }
}

fn stream_encoding(codeset: &[u8]) -> StreamEncoding {
    match codeset.to_ascii_uppercase().as_slice() {
        b"ANSI_X3.4-1968" | b"US-ASCII" | b"ASCII" => StreamEncoding::Ascii,
        b"ISO-8859-1" | b"ISO8859-1" => StreamEncoding::Latin1,
        b"ISO-8859-15" | b"ISO8859-15" => StreamEncoding::Latin9,
        _ => StreamEncoding::Utf8,
    }
}

/// `System.nanoTime()`: the monotonic clock, in nanoseconds.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_nano_time() -> i64 {
    let mut ts = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // The read fails for no argument that this one gives.
    let rc = crate::waits::clock(&mut ts);
    assert_eq!(rc, 0, "the monotonic clock is always available");
    ts.tv_sec * 1_000_000_000 + ts.tv_nsec
}

/// [`jrt_fd_write`] for a program with a shutdown runner, whose write can be interrupted so that
/// a hook runs ([`crate::waits::write_hooked`]). It opens with its base's guard, whose name a debug
/// build looks up. The rest is a copy, because sharing it changes the bytes of programs that
/// have no hook.
///
/// # Safety
/// As for [`jrt_fd_write`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fd_write_hooked(
    fd: i32,
    bytes: *const JrtObjectHeader,
    off: i32,
    len: i32,
) -> i32 {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_fd_write);
    // SAFETY: The caller checked the range.
    let mut data = unsafe { (bytes as *const u8).add(ARRAY_PAYLOAD_OFFSET + off as usize) };
    let _transfer = shutdown::Transfer::begin(fd);
    let mut left = len as usize;
    while left > 0 {
        // SAFETY: `data` points to `left` readable bytes.
        let n = unsafe { crate::waits::write_hooked(fd, data, left) };
        if n < 0 {
            if crate::platform::last_errno() == libc::EINTR {
                shutdown::begin_if_signalled();
                continue;
            }
            return -1;
        }
        // SAFETY: `write_hooked` consumed `n <= left` bytes.
        data = unsafe { data.add(n as usize) };
        left -= n as usize;
    }
    0
}

#[cfg(test)]
mod tests {
    /// A helper may be inside the resolver, which reads the locale, when a later caller asks.
    #[test]
    #[cfg(target_os = "linux")]
    #[cfg_attr(miri, ignore = "Miri has no setlocale")]
    fn the_codeset_is_read_without_selecting_the_locale_again() {
        use std::ffi::CStr;

        let _lock = crate::gc::TEST_LOCK
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        let first = super::locale_codeset();
        // SAFETY: A null name only queries, and the result is copied at once.
        let selected = || unsafe {
            CStr::from_ptr(libc::setlocale(libc::LC_CTYPE, std::ptr::null())).to_owned()
        };
        let before = selected();
        // A locale the environment does not select here, so that selecting again would show.
        let other = if before.as_c_str() == c"C" {
            c"C.UTF-8"
        } else {
            c"C"
        };
        // SAFETY: The lock keeps the other tests of the locale away.
        assert!(!unsafe { libc::setlocale(libc::LC_CTYPE, other.as_ptr()) }.is_null());
        let again = super::locale_codeset();
        let after = selected();
        // SAFETY: As above.
        unsafe { libc::setlocale(libc::LC_CTYPE, before.as_ptr()) };
        assert_eq!(again, first);
        assert_eq!(after.as_c_str(), other);
    }

    use super::decode_utf8_like_jvm;

    #[cfg(target_os = "macos")]
    #[test]
    fn the_streams_name_a_codeset_only_when_the_jvm_writes_the_same_bytes() {
        for (codeset, named) in [
            ("UTF-8", "UTF-8"),
            ("UTF-8@latin", "UTF-8@latin"),
            ("eucJP", "eucJP"),
            ("US-ASCII", "US-ASCII"),
            ("ISO8859-15", "ISO8859-15"),
            ("KOI8-R", "UTF-8"),
            ("GB18030", "UTF-8"),
        ] {
            let name = super::stream_encoding_name(codeset.as_bytes());
            assert_eq!(name, named.as_bytes(), "{codeset}");
        }
    }

    /// Each case's expected UTF-16 units were printed by `new String(bytes, UTF_8)` on the JVM.
    #[test]
    fn malformed_utf8_is_replaced_as_the_jvm_replaces_it() {
        let cases: &[(&[u8], &[u16])] = &[
            (b"\xc0\xaf", &[0xfffd, 0xfffd]),
            (b"\xe0\x80\x80", &[0xfffd, 0xfffd, 0xfffd]),
            (b"\xe2\x82A", &[0xfffd, 0x41]),
            (b"\xed\xa0\x80", &[0xfffd]),
            (b"\xed\xa0", &[0xfffd]),
            (b"\xed\xa0A", &[0xfffd, 0x41]),
            (b"\xed\xa0\x80\xed\xb0\x80", &[0xfffd, 0xfffd]),
            (b"\xed\xa0\xc2\x80", &[0xfffd, 0x80]),
            (b"\xed\x9f\xbf", &[0xd7ff]),
            (b"\xf4\x90\x80\x80", &[0xfffd, 0xfffd, 0xfffd, 0xfffd]),
            (b"\xf0\x9f\x98A", &[0xfffd, 0x41]),
            (b"\xf8\x88\x80\x80\x80", &[0xfffd; 5]),
        ];
        for (bytes, expected) in cases {
            let units: Vec<u16> = decode_utf8_like_jvm(bytes).encode_utf16().collect();
            assert_eq!(&units, expected, "{bytes:x?}");
        }
    }
}
