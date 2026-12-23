//! Calls that take a path. Paths arrive as UTF-8 and go to Windows as UTF-16.
//!
//! A path relative to a folder's descriptor is joined to the folder's own path, read from its
//! handle. Windows has no open relative to a handle, so the folder can be renamed between the
//! two steps, which POSIX rules out.

use std::{ffi::CStr, mem, ptr};

use libc::{c_char, c_int};
use windows_sys::Win32::{
    Foundation::{CloseHandle, HANDLE, INVALID_HANDLE_VALUE},
    Storage::FileSystem::{
        CreateDirectoryW, CreateFileW, CreateHardLinkW, DeleteFileW, FILE_ATTRIBUTE_DIRECTORY,
        FILE_ATTRIBUTE_NORMAL, FILE_ATTRIBUTE_READONLY, FILE_ATTRIBUTE_REPARSE_POINT,
        FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT, FILE_READ_ATTRIBUTES,
        FILE_SHARE_DELETE, FILE_SHARE_READ, FILE_SHARE_WRITE, FindClose, FindFirstFileW,
        FindNextFileW, GetFileAttributesW, GetFinalPathNameByHandleW, INVALID_FILE_ATTRIBUTES,
        MOVEFILE_REPLACE_EXISTING, MoveFileExW, OPEN_EXISTING, RemoveDirectoryW, WIN32_FIND_DATAW,
    },
};

use crate::{
    errno::{fail, fail_win32},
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

/// `path` relative to the folder `folder`, in UTF-16 with a trailing zero.
pub(crate) unsafe fn wide_path_at(folder: c_int, path: *const c_char) -> Result<Vec<u16>, c_int> {
    if path.is_null() {
        return Err(crate::EFAULT);
    }
    // SAFETY: The caller's C string.
    let text = unsafe { CStr::from_ptr(path) }
        .to_str()
        .map_err(|_| crate::EILSEQ)?;
    let mut wide: Vec<u16> = text.encode_utf16().collect();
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
        return fail_win32();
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
        Ok(_) => fail_win32(),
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
        return fail_win32();
    }
    let is_folder = attributes & FILE_ATTRIBUTE_DIRECTORY != 0;
    let is_link = attributes & FILE_ATTRIBUTE_REPARSE_POINT != 0;
    // SAFETY: `path` ends in a zero.
    let removed = unsafe {
        if flags & AT_REMOVEDIR != 0 {
            if !is_folder {
                return fail(crate::ENOTDIR);
            }
            RemoveDirectoryW(path.as_ptr())
        } else if is_folder && is_link {
            // A link to a folder is itself a folder entry, and `unlink` removes a link.
            RemoveDirectoryW(path.as_ptr())
        } else if is_folder {
            return fail(crate::EISDIR);
        } else {
            DeleteFileW(path.as_ptr())
        }
    };
    if removed == 0 { fail_win32() } else { 0 }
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
        return fail_win32();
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
        fail_win32::<i8>();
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
        if wanted != attributes
            && windows_sys::Win32::Storage::FileSystem::SetFileAttributesW(path.as_ptr(), wanted)
                == 0
        {
            return fail_win32();
        }
    }
    0
}

pub unsafe fn chmod(path: *const c_char, mode: mode_t) -> c_int {
    // SAFETY: The caller's path.
    unsafe { fchmodat(AT_FDCWD, path, mode, 0) }
}
