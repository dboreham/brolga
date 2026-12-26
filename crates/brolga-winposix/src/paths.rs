//! Calls that take a path. Paths arrive as UTF-8 and go to Windows as UTF-16.
//!
//! A path relative to a folder's descriptor is joined to the folder's own path, read from its
//! handle. Windows has no open relative to a handle, so the folder can be renamed between the
//! two steps, which POSIX rules out.

use std::{ffi::CStr, mem, ptr};

use libc::{c_char, c_int};
use windows_sys::Win32::{
    Foundation::{CloseHandle, ERROR_PATH_NOT_FOUND, GetLastError, HANDLE, INVALID_HANDLE_VALUE},
    Storage::FileSystem::{
        CreateDirectoryW, CreateFileW, CreateHardLinkW, DeleteFileW, FILE_ATTRIBUTE_DIRECTORY,
        FILE_ATTRIBUTE_NORMAL, FILE_ATTRIBUTE_READONLY, FILE_ATTRIBUTE_REPARSE_POINT,
        FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT, FILE_READ_ATTRIBUTES,
        FILE_SHARE_DELETE, FILE_SHARE_READ, FILE_SHARE_WRITE, FILE_WRITE_ATTRIBUTES, FindClose,
        FindFirstFileW, FindNextFileW, GetFileAttributesW, GetFinalPathNameByHandleW,
        GetFullPathNameW, INVALID_FILE_ATTRIBUTES, MOVEFILE_REPLACE_EXISTING, MoveFileExW,
        OPEN_EXISTING, ReOpenFile, RemoveDirectoryW, SetFileAttributesW, SetFileTime,
        WIN32_FIND_DATAW,
    },
};

use crate::{
    errno::{errno_of, fail, fail_win32},
    file::{O_DIRECTORY, handle_of, open_wide, stat, stat_of_handle},
    mode_t,
};

pub const AT_FDCWD: c_int = -100;
pub const AT_SYMLINK_NOFOLLOW: c_int = 0x100;
pub const AT_REMOVEDIR: c_int = 0x200;
pub const AT_SYMLINK_FOLLOW: c_int = 0x400;
pub const AT_EMPTY_PATH: c_int = 0x1000;

pub const F_OK: c_int = 0;
pub const X_OK: c_int = 1;
pub const W_OK: c_int = 2;
pub const R_OK: c_int = 4;

pub const PATH_MAX: c_int = 4096;

pub const DT_UNKNOWN: u8 = 0;
pub const DT_DIR: u8 = 4;
pub const DT_REG: u8 = 8;
pub const DT_LNK: u8 = 10;

#[repr(C)]
pub struct dirent {
    pub d_ino: u64,
    pub d_off: i64,
    pub d_reclen: u16,
    pub d_type: u8,
    /// A name is at most 255 UTF-16 units, each at most three bytes of UTF-8.
    pub d_name: [c_char; 768],
}

/// An open folder being listed.
pub struct DIR {
    find: HANDLE,
    found: WIN32_FIND_DATAW,
    /// Whether `found` holds an entry that `readdir` has not returned.
    unread: bool,
    /// The folder's descriptor, or -1 until `dirfd` asks for one.
    fd: c_int,
    path: Vec<u16>,
    entry: dirent,
}

/// The longest name of one entry, in UTF-16 units.
const NAME_MAX: usize = 255;

/// The shortest path that Windows may refuse in its plain form: a folder's path may have 248
/// units, and a file's 260.
const LONG_PATH: usize = 248;

/// The `errno` for the Win32 error `code` of a call on `path`. Windows says only that a path is
/// not found where POSIX says that a name is too long, or that a name before the last is a file.
pub(crate) fn errno_at(path: &[u16], code: u32) -> c_int {
    let error = errno_of(code);
    if error != crate::ENOENT {
        return error;
    }
    let names = path.strip_suffix(&[0]).unwrap_or(path);
    if names
        .split(|&unit| is_separator(unit))
        .any(|name| name.len() > NAME_MAX)
    {
        return crate::ENAMETOOLONG;
    }
    if code != ERROR_PATH_NOT_FOUND {
        return error;
    }
    // The nearest name above that exists decides.
    let mut end = names.len();
    loop {
        while end > 0 && is_separator(names[end - 1]) {
            end -= 1;
        }
        while end > 0 && !is_separator(names[end - 1]) {
            end -= 1;
        }
        while end > 0 && is_separator(names[end - 1]) {
            end -= 1;
        }
        if end == 0 {
            return error;
        }
        let mut above = names[..end].to_vec();
        above.push(0);
        // SAFETY: `above` ends in a zero.
        let attributes = unsafe { GetFileAttributesW(above.as_ptr()) };
        if attributes != INVALID_FILE_ATTRIBUTES {
            return if attributes & FILE_ATTRIBUTE_DIRECTORY != 0 {
                error
            } else {
                crate::ENOTDIR
            };
        }
    }
}

/// Sets `errno` for a call on `path` from the calling thread's last Win32 error, and returns -1.
pub(crate) fn fail_at<T: From<i8>>(path: &[u16]) -> T {
    // SAFETY: Reads the thread's last error.
    let code = unsafe { GetLastError() };
    fail(errno_at(path, code))
}

/// `path`, which has no trailing zero, in the form in which Windows takes a path of any length:
/// whole, with `\\?\` before it. A path that already has that form comes back as it is.
fn long_form(path: Vec<u16>) -> Vec<u16> {
    let prefix: Vec<u16> = r"\\?\".encode_utf16().collect();
    if path.starts_with(&prefix) {
        return path;
    }
    let mut ended = path.clone();
    ended.push(0);
    let mut whole = vec![0u16; path.len() + 300];
    loop {
        // SAFETY: `ended` ends in a zero, and the buffer is this call's own, of the length given.
        let length = unsafe {
            GetFullPathNameW(
                ended.as_ptr(),
                whole.len() as u32,
                whole.as_mut_ptr(),
                ptr::null_mut(),
            )
        } as usize;
        if length == 0 {
            return path;
        }
        if length < whole.len() {
            whole.truncate(length);
            break;
        }
        whole.resize(length + 1, 0);
    }
    let share: Vec<u16> = r"\\".encode_utf16().collect();
    let mut long = prefix;
    if whole.starts_with(&share) {
        long.extend(r"UNC\".encode_utf16());
        long.extend_from_slice(&whole[share.len()..]);
    } else {
        long.extend_from_slice(&whole);
    }
    long
}

fn is_separator(unit: u16) -> bool {
    unit == u16::from(b'/') || unit == u16::from(b'\\')
}

fn is_absolute(path: &[u16]) -> bool {
    path.first().copied().is_some_and(is_separator) || path.len() >= 2 && path[1] == u16::from(b':')
}

/// The path of the open file `handle`, with no trailing zero.
fn path_of_handle(handle: HANDLE) -> Result<Vec<u16>, c_int> {
    let mut buffer = vec![0u16; 1024];
    loop {
        // SAFETY: The buffer is this call's own, of the length given.
        let length = unsafe {
            GetFinalPathNameByHandleW(handle, buffer.as_mut_ptr(), buffer.len() as u32, 0)
        } as usize;
        if length == 0 {
            return Err(crate::EBADF);
        }
        if length < buffer.len() {
            buffer.truncate(length);
            break;
        }
        buffer.resize(length + 1, 0);
    }
    // `\\?\C:\folder` reads as `C:\folder`, and `\\?\UNC\host\share` as `\\host\share`. The
    // plain forms take `/` and `..`, which the prefixed ones do not.
    let prefix: Vec<u16> = r"\\?\".encode_utf16().collect();
    let unc: Vec<u16> = r"\\?\UNC\".encode_utf16().collect();
    if buffer.starts_with(&unc) {
        let mut plain: Vec<u16> = r"\\".encode_utf16().collect();
        plain.extend_from_slice(&buffer[unc.len()..]);
        return Ok(plain);
    }
    if buffer.starts_with(&prefix) {
        buffer.drain(..prefix.len());
    }
    Ok(buffer)
}

/// The Windows path that a program's path names.
///
/// A program sees one tree, as on Linux, in which a drive is a folder at the root named by its
/// letter and a network share lies under `/unc`: `/c/Users/me` is `C:\Users\me`, and
/// `/unc/host/share/file` is `\\host\share\file`. A path in Windows's own form is taken as it
/// is, so one a user types works too. `/dev/null` is the null device. Any other path that begins
/// with `/` starts at the root of the current drive, as Windows reads it.
pub(crate) fn windows_path(path: &str) -> std::borrow::Cow<'_, str> {
    let bytes = path.as_bytes();
    if path == "/dev/null" {
        return "NUL".into();
    }
    if let Some(share) = path.strip_prefix("/unc/")
        && !share.is_empty()
    {
        return format!(r"\\{}", share.replace('/', r"\")).into();
    }
    if bytes.len() >= 2
        && bytes[0] == b'/'
        && bytes[1].is_ascii_alphabetic()
        && bytes.get(2).is_none_or(|&after| after == b'/')
    {
        let drive = char::from(bytes[1].to_ascii_uppercase());
        let rest = path.get(3..).unwrap_or("").replace('/', r"\");
        return format!(r"{drive}:\{rest}").into();
    }
    path.into()
}

/// The path a program sees for a Windows path, the reverse of what [`windows_path`] reads: a
/// path with a drive or a share becomes one under `/`, and every separator becomes `/`. A path
/// with neither stays relative.
pub fn posix_path(path: &str) -> String {
    let path = path.strip_prefix(r"\\?\UNC\").map_or_else(
        || path.strip_prefix(r"\\?\").unwrap_or(path).to_owned(),
        |share| format!(r"\\{share}"),
    );
    let slashed = path.replace('\\', "/");
    let bytes = slashed.as_bytes();
    if let Some(share) = slashed.strip_prefix("//") {
        format!("/unc/{share}")
    } else if bytes.len() >= 2 && bytes[0].is_ascii_alphabetic() && bytes[1] == b':' {
        let drive = char::from(bytes[0].to_ascii_lowercase());
        let rest = slashed[2..].trim_start_matches('/');
        if rest.is_empty() {
            format!("/{drive}")
        } else {
            format!("/{drive}/{rest}")
        }
    } else {
        slashed
    }
}

/// The path of `/proc/self/fd/N` and of names below it, which is how Linux names the file a
/// descriptor holds open; `None` for any other path.
fn open_file_path(path: &str) -> Option<Result<Vec<u16>, c_int>> {
    let rest = path.strip_prefix("/proc/self/fd/")?;
    let (number, below) = rest.split_once('/').unwrap_or((rest, ""));
    let fd: c_int = number.parse().ok()?;
    Some(
        handle_of(fd)
            .ok_or(crate::EBADF)
            .and_then(path_of_handle)
            .map(|mut found| {
                if !below.is_empty() {
                    found.push(u16::from(b'\\'));
                    found.extend(below.encode_utf16());
                }
                found
            }),
    )
}

/// `path` relative to the folder `folder`, in UTF-16 with a trailing zero.
pub(crate) unsafe fn wide_path_at(folder: c_int, path: *const c_char) -> Result<Vec<u16>, c_int> {
    if path.is_null() {
        return Err(crate::EFAULT);
    }
    // SAFETY: The caller's C string.
    let text = unsafe { CStr::from_ptr(path) }
        .to_str()
        .map_err(|_| crate::EILSEQ)?;
    let mut wide: Vec<u16> = match open_file_path(text) {
        Some(path) => path?,
        None => windows_path(text).encode_utf16().collect(),
    };
    if wide.is_empty() {
        if folder == AT_FDCWD {
            return Err(crate::ENOENT);
        }
        // The folder itself, as with `AT_EMPTY_PATH`.
        wide = path_of_handle(handle_of(folder).ok_or(crate::EBADF)?)?;
    } else if folder != AT_FDCWD && !is_absolute(&wide) {
        let mut joined = path_of_handle(handle_of(folder).ok_or(crate::EBADF)?)?;
        if !joined.last().copied().is_some_and(is_separator) {
            joined.push(u16::from(b'\\'));
        }
        joined.extend_from_slice(&wide);
        wide = joined;
    }
    if wide.len() >= LONG_PATH {
        wide = long_form(wide);
    }
    wide.push(0);
    Ok(wide)
}

/// What `stat` reports for `path`, following a final link or not.
fn stat_wide(path: &[u16], follow: bool, out: &mut stat) -> c_int {
    let mut flags = FILE_FLAG_BACKUP_SEMANTICS;
    if !follow {
        flags |= FILE_FLAG_OPEN_REPARSE_POINT;
    }
    // SAFETY: `path` ends in a zero. The handle asks for attributes alone.
    let handle = unsafe {
        CreateFileW(
            path.as_ptr(),
            FILE_READ_ATTRIBUTES,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
            ptr::null(),
            OPEN_EXISTING,
            flags,
            ptr::null_mut(),
        )
    };
    if handle == INVALID_HANDLE_VALUE {
        return fail_at(path);
    }
    let result = stat_of_handle(handle, out);
    // SAFETY: The handle is this call's own.
    unsafe { CloseHandle(handle) };
    result
}

pub unsafe fn fstatat(folder: c_int, path: *const c_char, out: *mut stat, flags: c_int) -> c_int {
    // SAFETY: The caller's path and record.
    unsafe {
        match wide_path_at(folder, path) {
            Ok(path) => stat_wide(&path, flags & AT_SYMLINK_NOFOLLOW == 0, &mut *out),
            Err(error) => fail(error),
        }
    }
}

pub unsafe fn stat(path: *const c_char, out: *mut stat) -> c_int {
    // SAFETY: The caller's arguments.
    unsafe { fstatat(AT_FDCWD, path, out, 0) }
}

pub unsafe fn lstat(path: *const c_char, out: *mut stat) -> c_int {
    // SAFETY: The caller's arguments.
    unsafe { fstatat(AT_FDCWD, path, out, AT_SYMLINK_NOFOLLOW) }
}

/// Runs `call` on `path` relative to `folder`, and turns a zero result into a failure with the
/// Win32 error.
unsafe fn with_path(folder: c_int, path: *const c_char, call: impl FnOnce(&[u16]) -> i32) -> c_int {
    // SAFETY: The caller's path.
    match unsafe { wide_path_at(folder, path) } {
        Ok(path) if call(&path) != 0 => 0,
        Ok(path) => fail_at(&path),
        Err(error) => fail(error),
    }
}

pub unsafe fn mkdirat(folder: c_int, path: *const c_char, _mode: mode_t) -> c_int {
    // SAFETY: The caller's path, and a path that ends in a zero.
    unsafe {
        with_path(folder, path, |path| {
            CreateDirectoryW(path.as_ptr(), ptr::null())
        })
    }
}

pub unsafe fn mkdir(path: *const c_char, mode: mode_t) -> c_int {
    // SAFETY: The caller's path.
    unsafe { mkdirat(AT_FDCWD, path, mode) }
}

pub unsafe fn rmdir(path: *const c_char) -> c_int {
    // SAFETY: The caller's path.
    unsafe { unlinkat(AT_FDCWD, path, AT_REMOVEDIR) }
}

pub unsafe fn unlink(path: *const c_char) -> c_int {
    // SAFETY: The caller's path.
    unsafe { unlinkat(AT_FDCWD, path, 0) }
}

pub unsafe fn unlinkat(folder: c_int, path: *const c_char, flags: c_int) -> c_int {
    // SAFETY: The caller's path.
    let path = match unsafe { wide_path_at(folder, path) } {
        Ok(path) => path,
        Err(error) => return fail(error),
    };
    // SAFETY: `path` ends in a zero.
    let attributes = unsafe { GetFileAttributesW(path.as_ptr()) };
    if attributes == INVALID_FILE_ATTRIBUTES {
        return fail_at(&path);
    }
    let is_folder = attributes & FILE_ATTRIBUTE_DIRECTORY != 0;
    let is_link = attributes & FILE_ATTRIBUTE_REPARSE_POINT != 0;
    let as_folder = if flags & AT_REMOVEDIR != 0 {
        if !is_folder {
            return fail(crate::ENOTDIR);
        }
        // Windows removes the folder that `.` names, which POSIX refuses.
        let names = &path[..path.len() - 1];
        if names.rsplit(|&unit| is_separator(unit)).next() == Some(&[u16::from(b'.')]) {
            return fail(crate::EINVAL);
        }
        true
    } else if is_folder && !is_link {
        return fail(crate::EISDIR);
    } else {
        // A link to a folder is itself a folder entry, and `unlink` removes a link.
        is_folder
    };
    // Removing an entry needs leave from its folder, not from the entry, so a read-only one
    // goes too. Windows refuses to remove it while the attribute is set.
    let read_only = attributes & FILE_ATTRIBUTE_READONLY != 0;
    if read_only {
        // SAFETY: `path` ends in a zero.
        unsafe { SetFileAttributesW(path.as_ptr(), attributes & !FILE_ATTRIBUTE_READONLY) };
    }
    // SAFETY: `path` ends in a zero.
    let removed = unsafe {
        if as_folder {
            RemoveDirectoryW(path.as_ptr())
        } else {
            DeleteFileW(path.as_ptr())
        }
    };
    if removed != 0 {
        return 0;
    }
    let result = fail_win32();
    if read_only {
        // SAFETY: `path` ends in a zero. `GetLastError` is spent, and `errno` is not touched.
        unsafe { SetFileAttributesW(path.as_ptr(), attributes) };
    }
    result
}

pub unsafe fn renameat(
    old_folder: c_int,
    old: *const c_char,
    new_folder: c_int,
    new: *const c_char,
) -> c_int {
    // SAFETY: The caller's paths.
    let (old, new) = unsafe {
        match (wide_path_at(old_folder, old), wide_path_at(new_folder, new)) {
            (Ok(old), Ok(new)) => (old, new),
            (Err(error), _) | (_, Err(error)) => return fail(error),
        }
    };
    // SAFETY: Both paths end in a zero.
    if unsafe { MoveFileExW(old.as_ptr(), new.as_ptr(), MOVEFILE_REPLACE_EXISTING) } == 0 {
        return fail_win32();
    }
    0
}

pub unsafe fn rename(old: *const c_char, new: *const c_char) -> c_int {
    // SAFETY: The caller's paths.
    unsafe { renameat(AT_FDCWD, old, AT_FDCWD, new) }
}

pub unsafe fn link(old: *const c_char, new: *const c_char) -> c_int {
    // SAFETY: The caller's paths.
    let (old, new) = unsafe {
        match (wide_path_at(AT_FDCWD, old), wide_path_at(AT_FDCWD, new)) {
            (Ok(old), Ok(new)) => (old, new),
            (Err(error), _) | (_, Err(error)) => return fail(error),
        }
    };
    // SAFETY: Both paths end in a zero.
    if unsafe { CreateHardLinkW(new.as_ptr(), old.as_ptr(), ptr::null()) } == 0 {
        return fail_win32();
    }
    0
}

pub unsafe fn faccessat(folder: c_int, path: *const c_char, mode: c_int, _flags: c_int) -> c_int {
    // SAFETY: The caller's path.
    let path = match unsafe { wide_path_at(folder, path) } {
        Ok(path) => path,
        Err(error) => return fail(error),
    };
    // SAFETY: `path` ends in a zero.
    let attributes = unsafe { GetFileAttributesW(path.as_ptr()) };
    if attributes == INVALID_FILE_ATTRIBUTES {
        return fail_at(&path);
    }
    let read_only =
        attributes & FILE_ATTRIBUTE_READONLY != 0 && attributes & FILE_ATTRIBUTE_DIRECTORY == 0;
    if mode & W_OK != 0 && read_only {
        return fail(crate::EACCES);
    }
    0
}

pub unsafe fn access(path: *const c_char, mode: c_int) -> c_int {
    // SAFETY: The caller's path.
    unsafe { faccessat(AT_FDCWD, path, mode, 0) }
}

fn open_listing(mut path: Vec<u16>, fd: c_int) -> *mut DIR {
    // `path` ends in a zero, which the pattern replaces.
    path.pop();
    let mut pattern = path.clone();
    if !pattern.last().copied().is_some_and(is_separator) {
        pattern.push(u16::from(b'\\'));
    }
    pattern.extend([u16::from(b'*'), 0]);
    // SAFETY: A zeroed record is valid, and the pattern ends in a zero.
    let (find, found) = unsafe {
        let mut found: WIN32_FIND_DATAW = mem::zeroed();
        (FindFirstFileW(pattern.as_ptr(), &mut found), found)
    };
    if find == INVALID_HANDLE_VALUE {
        fail_at::<i8>(&pattern);
        return ptr::null_mut();
    }
    path.push(0);
    Box::into_raw(Box::new(DIR {
        find,
        found,
        unread: true,
        fd,
        path,
        // SAFETY: A zeroed entry is valid.
        entry: unsafe { mem::zeroed() },
    }))
}

pub unsafe fn opendir(path: *const c_char) -> *mut DIR {
    // SAFETY: The caller's path.
    match unsafe { wide_path_at(AT_FDCWD, path) } {
        Ok(path) => open_listing(path, -1),
        Err(error) => {
            fail::<i8>(error);
            ptr::null_mut()
        }
    }
}

/// Lists the folder open at `fd`, which the listing owns from here on.
pub unsafe fn fdopendir(fd: c_int) -> *mut DIR {
    let Some(handle) = handle_of(fd) else {
        return ptr::null_mut();
    };
    match path_of_handle(handle) {
        Ok(mut path) => {
            path.push(0);
            open_listing(path, fd)
        }
        Err(error) => {
            fail::<i8>(error);
            ptr::null_mut()
        }
    }
}

pub unsafe fn dirfd(listing: *mut DIR) -> c_int {
    // SAFETY: The caller's open listing.
    let listing = unsafe { &mut *listing };
    if listing.fd < 0 {
        listing.fd = open_wide(&listing.path, libc::O_RDONLY | O_DIRECTORY, 0);
    }
    listing.fd
}

pub unsafe fn readdir(listing: *mut DIR) -> *mut dirent {
    // SAFETY: The caller's open listing.
    let listing = unsafe { &mut *listing };
    // SAFETY: The find handle is open, and the record is the listing's own.
    if !listing.unread && unsafe { FindNextFileW(listing.find, &mut listing.found) } == 0 {
        return ptr::null_mut();
    }
    listing.unread = false;
    let found = &listing.found;
    let length = found
        .cFileName
        .iter()
        .position(|&unit| unit == 0)
        .unwrap_or(0);
    let name = String::from_utf16_lossy(&found.cFileName[..length]);
    let entry = &mut listing.entry;
    for (to, from) in entry.d_name.iter_mut().zip(name.bytes().chain([0])) {
        *to = from as c_char;
    }
    entry.d_type = if found.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT != 0 {
        DT_LNK
    } else if found.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY != 0 {
        DT_DIR
    } else {
        DT_REG
    };
    entry
}

pub unsafe fn closedir(listing: *mut DIR) -> c_int {
    // SAFETY: The caller's open listing, which `opendir` or `fdopendir` boxed.
    let listing = unsafe { Box::from_raw(listing) };
    // SAFETY: The find handle is open, and the descriptor is the listing's own.
    unsafe {
        FindClose(listing.find);
        if listing.fd >= 0 {
            libc::close(listing.fd);
        }
    }
    0
}

/// Sets or clears the read-only attribute, which is all of a mode that Windows keeps.
pub unsafe fn fchmodat(folder: c_int, path: *const c_char, mode: mode_t, _flags: c_int) -> c_int {
    // SAFETY: The caller's path.
    let path = match unsafe { wide_path_at(folder, path) } {
        Ok(path) => path,
        Err(error) => return fail(error),
    };
    // SAFETY: `path` ends in a zero.
    unsafe {
        let attributes = GetFileAttributesW(path.as_ptr());
        if attributes == INVALID_FILE_ATTRIBUTES {
            return fail_win32();
        }
        let mut wanted = if mode & 0o200 == 0 {
            attributes | FILE_ATTRIBUTE_READONLY
        } else {
            attributes & !FILE_ATTRIBUTE_READONLY
        };
        if wanted == 0 {
            wanted = FILE_ATTRIBUTE_NORMAL;
        }
        if wanted != attributes && SetFileAttributesW(path.as_ptr(), wanted) == 0 {
            return fail_win32();
        }
    }
    0
}

pub unsafe fn chmod(path: *const c_char, mode: mode_t) -> c_int {
    // SAFETY: The caller's path.
    unsafe { fchmodat(AT_FDCWD, path, mode, 0) }
}

/// A time for `SetFileTime`: `None` leaves the file's time as it is.
fn file_time(time: &crate::timespec, now: i64) -> Result<Option<i64>, c_int> {
    /// 100 ns units in a second, and seconds from 1601 to 1970.
    const TICKS: i64 = 10_000_000;
    const TO_1970: i64 = 11_644_473_600;
    match time.tv_nsec {
        crate::UTIME_OMIT => Ok(None),
        crate::UTIME_NOW => Ok(Some(now)),
        nanos if (0..1_000_000_000).contains(&nanos) => time
            .tv_sec
            .checked_add(TO_1970)
            .and_then(|seconds| seconds.checked_mul(TICKS))
            .map(|ticks| ticks + nanos / 100)
            // Windows reads a time of zero as "leave it", and has no time before 1601.
            .filter(|&ticks| ticks > 0)
            .map(Some)
            .ok_or(crate::EINVAL),
        _ => Err(crate::EINVAL),
    }
}

/// Sets the access and write times of the file behind `handle`, which is closed here.
///
/// # Safety
/// `times` is null or points to two values.
unsafe fn set_times(handle: HANDLE, times: *const crate::timespec) -> c_int {
    use windows_sys::Win32::{Foundation::FILETIME, System::SystemInformation};
    let as_filetime = |ticks: i64| FILETIME {
        dwLowDateTime: ticks as u32,
        dwHighDateTime: (ticks >> 32) as u32,
    };
    let mut current = as_filetime(0);
    // SAFETY: Writes this call's own value.
    unsafe { SystemInformation::GetSystemTimeAsFileTime(&mut current) };
    let now = (i64::from(current.dwHighDateTime) << 32) | i64::from(current.dwLowDateTime);
    let wanted = if times.is_null() {
        Ok((Some(now), Some(now)))
    } else {
        // SAFETY: The caller's two values.
        let (access, write) = unsafe { (&*times, &*times.add(1)) };
        file_time(access, now).and_then(|a| Ok((a, file_time(write, now)?)))
    };
    let result = match wanted {
        Err(error) => fail(error),
        Ok((access, write)) => {
            let (access, write) = (access.map(as_filetime), write.map(as_filetime));
            let pointer =
                |time: &Option<FILETIME>| time.as_ref().map_or(ptr::null(), ptr::from_ref);
            // SAFETY: Each pointer is null or to a value that lives through the call.
            if unsafe { SetFileTime(handle, ptr::null(), pointer(&access), pointer(&write)) } == 0 {
                fail_win32()
            } else {
                0
            }
        }
    };
    // SAFETY: The handle is this call's own.
    unsafe { CloseHandle(handle) };
    result
}

/// Sets a file's times through its descriptor, however the descriptor was opened: the file is
/// opened again for this one change.
pub unsafe fn futimens(fd: c_int, times: *const crate::timespec) -> c_int {
    let Some(handle) = handle_of(fd) else {
        return -1;
    };
    // SAFETY: The handle is open, and the new one is closed by `set_times`.
    let again = unsafe {
        ReOpenFile(
            handle,
            FILE_WRITE_ATTRIBUTES,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
            FILE_FLAG_BACKUP_SEMANTICS,
        )
    };
    if again == INVALID_HANDLE_VALUE {
        return fail_win32();
    }
    // SAFETY: The caller's `times`.
    unsafe { set_times(again, times) }
}

pub unsafe fn utimensat(
    folder: c_int,
    path: *const c_char,
    times: *const crate::timespec,
    flags: c_int,
) -> c_int {
    // SAFETY: The caller's C string.
    let path = match unsafe { wide_path_at(folder, path) } {
        Ok(path) => path,
        Err(error) => return fail(error),
    };
    let mut open_flags = FILE_FLAG_BACKUP_SEMANTICS;
    if flags & AT_SYMLINK_NOFOLLOW != 0 {
        open_flags |= FILE_FLAG_OPEN_REPARSE_POINT;
    }
    // SAFETY: `path` ends in a zero. The handle asks to write attributes alone.
    let handle = unsafe {
        CreateFileW(
            path.as_ptr(),
            FILE_WRITE_ATTRIBUTES,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
            ptr::null(),
            OPEN_EXISTING,
            open_flags,
            ptr::null_mut(),
        )
    };
    if handle == INVALID_HANDLE_VALUE {
        return fail_win32();
    }
    // SAFETY: The caller's `times`.
    unsafe { set_times(handle, times) }
}

/// The path of the file `path` names with every link and `..` followed, as a program sees it
/// ([`posix_path`]). `resolved` holds `PATH_MAX` bytes; a null one is not taken.
pub unsafe fn realpath(path: *const c_char, resolved: *mut c_char) -> *mut c_char {
    if resolved.is_null() {
        fail::<c_int>(crate::EINVAL);
        return ptr::null_mut();
    }
    // SAFETY: The caller's C string.
    let wide = match unsafe { wide_path_at(AT_FDCWD, path) } {
        Ok(wide) => wide,
        Err(error) => {
            fail::<c_int>(error);
            return ptr::null_mut();
        }
    };
    // SAFETY: `wide` ends in a zero. The handle asks for attributes alone.
    let handle = unsafe {
        CreateFileW(
            wide.as_ptr(),
            FILE_READ_ATTRIBUTES,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
            ptr::null(),
            OPEN_EXISTING,
            FILE_FLAG_BACKUP_SEMANTICS,
            ptr::null_mut(),
        )
    };
    if handle == INVALID_HANDLE_VALUE {
        fail_win32::<c_int>();
        return ptr::null_mut();
    }
    let found = path_of_handle(handle);
    // SAFETY: The handle is this call's own.
    unsafe { CloseHandle(handle) };
    let seen = match found {
        Ok(found) => posix_path(&String::from_utf16_lossy(&found)),
        Err(error) => {
            fail::<c_int>(error);
            return ptr::null_mut();
        }
    };
    if seen.len() >= PATH_MAX as usize {
        fail::<c_int>(crate::ENAMETOOLONG);
        return ptr::null_mut();
    }
    // SAFETY: The caller's buffer has room for the path and its end, as just checked.
    unsafe {
        ptr::copy_nonoverlapping(seen.as_ptr(), resolved.cast::<u8>(), seen.len());
        *resolved.add(seen.len()) = 0;
    }
    resolved
}
