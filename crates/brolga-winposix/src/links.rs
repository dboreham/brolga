//! Symbolic links.
//!
//! Reading and following a link needs no privilege. Making one needs a privilege that only an
//! elevated administrator holds, unless the system's developer mode is on; a refusal reads as
//! `EPERM`. Other reparse points, such as junctions and cloud placeholders, are not links here:
//! they are followed as the folders and files they stand for.

use std::{ffi::CStr, mem, ptr};

use libc::{c_char, c_int, size_t, ssize_t};
use windows_sys::Win32::{
    Foundation::{CloseHandle, HANDLE, INVALID_HANDLE_VALUE},
    Storage::FileSystem::{
        CreateFileW, CreateSymbolicLinkW, FILE_ATTRIBUTE_DIRECTORY, FILE_ATTRIBUTE_TAG_INFO,
        FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT, FILE_READ_ATTRIBUTES,
        FILE_SHARE_DELETE, FILE_SHARE_READ, FILE_SHARE_WRITE, FileAttributeTagInfo,
        GetFileAttributesW, GetFileInformationByHandleEx, INVALID_FILE_ATTRIBUTES, OPEN_EXISTING,
        SYMBOLIC_LINK_FLAG_ALLOW_UNPRIVILEGED_CREATE, SYMBOLIC_LINK_FLAG_DIRECTORY,
    },
    System::{
        IO::DeviceIoControl, Ioctl::FSCTL_GET_REPARSE_POINT, SystemServices::IO_REPARSE_TAG_SYMLINK,
    },
};

use crate::{
    errno::{fail, fail_win32},
    file::handle_of,
    paths::{AT_FDCWD, posix_path, wide_path_at, windows_path},
};

/// The most bytes a reparse point holds (`MAXIMUM_REPARSE_DATA_BUFFER_SIZE`).
const REPARSE_BYTES: usize = 16 * 1024;
/// Where a link's reparse data keeps its names: after the tag, two lengths, four name fields
/// and the flags.
const NAMES_AT: usize = 20;

/// Whether the open file is a symbolic link itself, which it can be only when it was opened
/// without following links.
pub(crate) fn is_symlink(handle: HANDLE) -> bool {
    // SAFETY: A zeroed record is valid, and the call fills this call's own.
    unsafe {
        let mut info: FILE_ATTRIBUTE_TAG_INFO = mem::zeroed();
        GetFileInformationByHandleEx(
            handle,
            FileAttributeTagInfo,
            (&raw mut info).cast(),
            size_of::<FILE_ATTRIBUTE_TAG_INFO>() as u32,
        ) != 0
            && info.ReparseTag == IO_REPARSE_TAG_SYMLINK
    }
}

/// The text of the link open as `handle`, as a program sees it.
fn link_text(handle: HANDLE) -> Result<String, c_int> {
    let mut data = vec![0u8; REPARSE_BYTES];
    let mut length = 0u32;
    // SAFETY: The buffer is this call's own, of the length given.
    let read = unsafe {
        DeviceIoControl(
            handle,
            FSCTL_GET_REPARSE_POINT,
            ptr::null(),
            0,
            data.as_mut_ptr().cast(),
            data.len() as u32,
            &mut length,
            ptr::null_mut(),
        )
    };
    let word = |at: usize| usize::from(u16::from_le_bytes([data[at], data[at + 1]]));
    let tag = u32::from_le_bytes([data[0], data[1], data[2], data[3]]);
    // A file that is no reparse point fails the call, and one of another kind is no link.
    if read == 0 || (length as usize) < NAMES_AT || tag != IO_REPARSE_TAG_SYMLINK {
        return Err(crate::EINVAL);
    }
    // The name Windows follows, in bytes from `NAMES_AT`.
    let (start, bytes) = (NAMES_AT + word(8), word(10));
    let name = data.get(start..start + bytes).ok_or(crate::EIO)?;
    let units: Vec<u16> = name
        .as_chunks::<2>()
        .0
        .iter()
        .map(|pair| u16::from_le_bytes(*pair))
        .collect();
    let text = String::from_utf16(&units).map_err(|_| crate::EILSEQ)?;
    // An absolute target is stored in the form the kernel reads.
    Ok(posix_path(text.strip_prefix(r"\??\").unwrap_or(&text)))
}

/// Opens `path` itself, a link included, to read what it is.
fn open_unfollowed(path: &[u16]) -> HANDLE {
    // SAFETY: `path` ends in a zero. The handle asks for attributes alone.
    unsafe {
        CreateFileW(
            path.as_ptr(),
            FILE_READ_ATTRIBUTES,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
            ptr::null(),
            OPEN_EXISTING,
            FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT,
            ptr::null_mut(),
        )
    }
}

/// Makes the link `path` with the text `target`. Windows keeps whether a link names a folder,
/// so the target is looked at now: a link made before its folder exists is a link to a file.
pub unsafe fn symlink(target: *const c_char, path: *const c_char) -> c_int {
    // SAFETY: The caller's C strings.
    unsafe { symlinkat(target, AT_FDCWD, path) }
}

/// [`symlink`] for a `path` that starts at the open folder `folder`.
pub unsafe fn symlinkat(target: *const c_char, folder: c_int, path: *const c_char) -> c_int {
    // SAFETY: The caller's C strings.
    let (link, text) = unsafe {
        let link = match wide_path_at(folder, path) {
            Ok(link) => link,
            Err(error) => return fail(error),
        };
        let Ok(text) = CStr::from_ptr(target).to_str() else {
            return fail(crate::EILSEQ);
        };
        (link, text)
    };
    if text.is_empty() {
        return fail(crate::ENOENT);
    }
    let stored = windows_path(text).replace('/', r"\");
    let separator = |unit: &u16| *unit == u16::from(b'\\') || *unit == u16::from(b'/');
    let absolute = stored.starts_with('\\') || stored.as_bytes().get(1) == Some(&b':');
    // Where the target is from here: a relative one starts at the link's folder.
    let mut reached: Vec<u16> = if absolute {
        Vec::new()
    } else {
        let folder = link[..link.len() - 1]
            .iter()
            .rposition(separator)
            .map_or(0, |at| at + 1);
        link[..folder].to_vec()
    };
    reached.extend(stored.encode_utf16().chain([0]));
    // SAFETY: `reached` ends in a zero.
    let attributes = unsafe { GetFileAttributesW(reached.as_ptr()) };
    let mut flags = SYMBOLIC_LINK_FLAG_ALLOW_UNPRIVILEGED_CREATE;
    if attributes != INVALID_FILE_ATTRIBUTES && attributes & FILE_ATTRIBUTE_DIRECTORY != 0 {
        flags |= SYMBOLIC_LINK_FLAG_DIRECTORY;
    }
    let stored: Vec<u16> = stored.encode_utf16().chain([0]).collect();
    // SAFETY: Both paths end in a zero.
    if !unsafe { CreateSymbolicLinkW(link.as_ptr(), stored.as_ptr(), flags) } {
        return fail_win32();
    }
    0
}

/// Reads the text of the link `path` names from `folder`, or of the link `folder` itself holds
/// open when `path` is empty. As on Linux, the text is cut to `length` bytes with no end mark.
pub unsafe fn readlinkat(
    folder: c_int,
    path: *const c_char,
    buffer: *mut c_char,
    length: size_t,
) -> ssize_t {
    // SAFETY: The caller's C string.
    let own = folder != AT_FDCWD && !path.is_null() && unsafe { *path } == 0;
    let text = if own {
        let Some(handle) = handle_of(folder) else {
            return -1;
        };
        link_text(handle)
    } else {
        // SAFETY: The caller's C string.
        let wide = match unsafe { wide_path_at(folder, path) } {
            Ok(wide) => wide,
            Err(error) => return fail::<i8>(error) as ssize_t,
        };
        let handle = open_unfollowed(&wide);
        if handle == INVALID_HANDLE_VALUE {
            return fail_win32::<i8>() as ssize_t;
        }
        let text = link_text(handle);
        // SAFETY: The handle is this call's own.
        unsafe { CloseHandle(handle) };
        text
    };
    let text = match text {
        Ok(text) => text,
        Err(error) => return fail::<i8>(error) as ssize_t,
    };
    let count = text.len().min(length);
    // SAFETY: The caller's buffer has room for `length` bytes.
    unsafe { ptr::copy_nonoverlapping(text.as_ptr(), buffer.cast::<u8>(), count) };
    count as ssize_t
}

/// As [`readlinkat`] from the current folder. `/etc/localtime` is the one link that exists
/// without a file: its text names the system's time zone.
pub unsafe fn readlink(path: *const c_char, buffer: *mut c_char, length: size_t) -> ssize_t {
    // SAFETY: The caller's C string.
    if unsafe { CStr::from_ptr(path) }.to_bytes() == crate::zone::LOCALTIME {
        let Some(text) = crate::zone::localtime_link() else {
            return fail::<i8>(crate::ENOENT) as ssize_t;
        };
        let count = text.len().min(length);
        // SAFETY: The caller's buffer has room for `length` bytes.
        unsafe { ptr::copy_nonoverlapping(text.as_ptr(), buffer.cast::<u8>(), count) };
        return count as ssize_t;
    }
    // SAFETY: The caller's arguments.
    unsafe { readlinkat(AT_FDCWD, path, buffer, length) }
}
