//! Descriptors, which are the C runtime's, over handles this crate opens itself.
//!
//! A file is opened with `CreateFileW`, so that it can be a folder, can be deleted and renamed
//! while open as on POSIX (`FILE_SHARE_DELETE`), and is not inherited by a child unless asked.
//! Every descriptor is in binary mode: no byte is translated.

use std::{mem, ptr, sync::Once};

use libc::{c_char, c_int, c_uint, c_void, size_t, ssize_t};
use windows_sys::Win32::{
    Foundation::{
        ERROR_ACCESS_DENIED, ERROR_ALREADY_EXISTS, ERROR_BROKEN_PIPE, ERROR_FILE_EXISTS,
        GENERIC_READ, GENERIC_WRITE, GetLastError, HANDLE, INVALID_HANDLE_VALUE, WAIT_OBJECT_0,
    },
    Storage::FileSystem::{
        BY_HANDLE_FILE_INFORMATION, CREATE_ALWAYS, CREATE_NEW, CreateFileW, FILE_APPEND_DATA,
        FILE_ATTRIBUTE_DIRECTORY, FILE_ATTRIBUTE_NORMAL, FILE_ATTRIBUTE_READONLY,
        FILE_ATTRIBUTE_REPARSE_POINT, FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT,
        FILE_READ_ATTRIBUTES, FILE_SHARE_DELETE, FILE_SHARE_READ, FILE_SHARE_WRITE, FILE_TYPE_CHAR,
        FILE_TYPE_DISK, FILE_TYPE_PIPE, FlushFileBuffers, GetFileAttributesW,
        GetFileInformationByHandle, GetFileType, INVALID_FILE_ATTRIBUTES, OPEN_ALWAYS,
        OPEN_EXISTING, TRUNCATE_EXISTING,
    },
    System::{Pipes::PeekNamedPipe, Threading::WaitForSingleObject},
};

use crate::{
    errno::{fail, fail_win32, set_errno},
    mode_t, off_t,
    paths::{AT_FDCWD, errno_at, wide_path_at},
    signals::{MaskedWait, sigset_t},
    time::{CLOCK_MONOTONIC, clock_gettime},
    timespec,
};

// The C runtime's own flags are below 0x100000. These have no meaning to it.
pub const O_CLOEXEC: c_int = 0x0010_0000;
pub const O_NOFOLLOW: c_int = 0x0020_0000;
pub const O_NOCTTY: c_int = 0x0040_0000;
pub const O_NONBLOCK: c_int = 0x0080_0000;
pub const O_DIRECTORY: c_int = 0x0100_0000;
pub const O_SYNC: c_int = 0x0200_0000;
pub const O_DSYNC: c_int = 0x0400_0000;
pub const O_PATH: c_int = 0x0800_0000;
pub const O_ACCMODE: c_int = 3;

pub const F_DUPFD: c_int = 0;
pub const F_GETFD: c_int = 1;
pub const F_SETFD: c_int = 2;
pub const F_GETFL: c_int = 3;
pub const F_SETFL: c_int = 4;
pub const F_DUPFD_CLOEXEC: c_int = 1030;
pub const FD_CLOEXEC: c_int = 1;

pub const FIONREAD: c_int = 0x541B;

pub const POLLIN: i16 = 0x01;
pub const POLLPRI: i16 = 0x02;
pub const POLLOUT: i16 = 0x04;
pub const POLLERR: i16 = 0x08;
pub const POLLHUP: i16 = 0x10;
pub const POLLNVAL: i16 = 0x20;

pub const PIPE_BUF: usize = 4096;
pub const RWF_NOWAIT: c_int = 8;

pub const S_IFMT: mode_t = 0o170000;
pub const S_IFSOCK: mode_t = 0o140000;
pub const S_IFLNK: mode_t = 0o120000;
pub const S_IFREG: mode_t = 0o100000;
pub const S_IFBLK: mode_t = 0o060000;
pub const S_IFDIR: mode_t = 0o040000;
pub const S_IFCHR: mode_t = 0o020000;
pub const S_IFIFO: mode_t = 0o010000;
pub const S_ISUID: mode_t = 0o4000;
pub const S_ISGID: mode_t = 0o2000;
pub const S_ISVTX: mode_t = 0o1000;
pub const S_IRWXU: mode_t = 0o700;
pub const S_IRUSR: mode_t = 0o400;
pub const S_IWUSR: mode_t = 0o200;
pub const S_IXUSR: mode_t = 0o100;
pub const S_IRWXG: mode_t = 0o070;
pub const S_IRGRP: mode_t = 0o040;
pub const S_IWGRP: mode_t = 0o020;
pub const S_IXGRP: mode_t = 0o010;
pub const S_IRWXO: mode_t = 0o007;
pub const S_IROTH: mode_t = 0o004;
pub const S_IWOTH: mode_t = 0o002;
pub const S_IXOTH: mode_t = 0o001;

#[repr(C)]
#[derive(Clone, Copy)]
pub struct stat {
    pub st_dev: u64,
    pub st_ino: u64,
    pub st_nlink: u64,
    pub st_mode: mode_t,
    pub st_uid: u32,
    pub st_gid: u32,
    pub st_rdev: u64,
    pub st_size: i64,
    pub st_blksize: i64,
    pub st_blocks: i64,
    pub st_atime: i64,
    pub st_atime_nsec: i64,
    pub st_mtime: i64,
    pub st_mtime_nsec: i64,
    pub st_ctime: i64,
    pub st_ctime_nsec: i64,
    /// When the file was made, which Linux reports through `statx` alone.
    pub st_birthtime: i64,
    pub st_birthtime_nsec: i64,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct pollfd {
    pub fd: c_int,
    pub events: i16,
    pub revents: i16,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct iovec {
    pub iov_base: *mut c_void,
    pub iov_len: size_t,
}

unsafe extern "C" {
    fn _get_osfhandle(fd: c_int) -> isize;
    fn _open_osfhandle(handle: isize, flags: c_int) -> c_int;
    fn _setmode(fd: c_int, mode: c_int) -> c_int;
    fn _lseeki64(fd: c_int, offset: i64, origin: c_int) -> i64;
    fn _chsize_s(fd: c_int, size: i64) -> c_int;
    fn _dup(fd: c_int) -> c_int;
    fn _dup2(fd: c_int, onto: c_int) -> c_int;

    #[link_name = "brolga_posix_open"]
    pub fn open(path: *const c_char, flags: c_int, ...) -> c_int;
    #[link_name = "brolga_posix_openat"]
    pub fn openat(folder: c_int, path: *const c_char, flags: c_int, ...) -> c_int;
    #[link_name = "brolga_posix_fcntl"]
    pub fn fcntl(fd: c_int, command: c_int, ...) -> c_int;
    #[link_name = "brolga_posix_ioctl"]
    pub fn ioctl(fd: c_int, request: c_int, ...) -> c_int;
}

static BINARY: Once = Once::new();

/// Puts the three standard descriptors in binary mode, once.
fn standard_streams_are_binary() {
    BINARY.call_once(|| {
        for fd in 0..3 {
            // SAFETY: Changes the mode of a descriptor, and fails harmlessly on a closed one.
            unsafe { _setmode(fd, libc::O_BINARY) };
        }
    });
}

/// The handle behind `fd`, or `None` with `EBADF` set.
pub(crate) fn handle_of(fd: c_int) -> Option<HANDLE> {
    if fd < 0 {
        set_errno(crate::EBADF);
        return None;
    }
    // SAFETY: The C runtime checks the descriptor. The MinGW runtimes return -1 for a bad one.
    let handle = unsafe { _get_osfhandle(fd) };
    if handle == -1 || handle == -2 {
        set_errno(crate::EBADF);
        return None;
    }
    Some(handle as HANDLE)
}

/// Opens `path`, which is already in UTF-16, as [`open`] does.
pub(crate) fn open_wide(path: &[u16], flags: c_int, _mode: mode_t) -> c_int {
    let path_only = flags & O_PATH != 0;
    let access = if path_only {
        FILE_READ_ATTRIBUTES
    } else {
        match flags & O_ACCMODE {
            libc::O_WRONLY if flags & libc::O_APPEND != 0 => FILE_APPEND_DATA,
            libc::O_WRONLY => GENERIC_WRITE,
            libc::O_RDWR => GENERIC_READ | GENERIC_WRITE,
            _ => GENERIC_READ,
        }
    };
    let creates = flags & libc::O_CREAT != 0;
    let disposition = match (
        creates,
        flags & libc::O_EXCL != 0,
        flags & libc::O_TRUNC != 0,
    ) {
        (true, true, _) => CREATE_NEW,
        (true, false, true) => CREATE_ALWAYS,
        (true, false, false) => OPEN_ALWAYS,
        (false, _, true) => TRUNCATE_EXISTING,
        (false, _, false) => OPEN_EXISTING,
    };
    let mut attributes = FILE_ATTRIBUTE_NORMAL | FILE_FLAG_BACKUP_SEMANTICS;
    // A file that must be new is not made through a link, as `O_EXCL` has it.
    let new = creates && flags & libc::O_EXCL != 0;
    if flags & O_NOFOLLOW != 0 || new {
        attributes |= FILE_FLAG_OPEN_REPARSE_POINT;
    }
    // SAFETY: `path` ends in a zero, and the other arguments are plain values.
    let handle = unsafe {
        CreateFileW(
            path.as_ptr(),
            access,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
            ptr::null(),
            disposition,
            attributes,
            ptr::null_mut(),
        )
    };
    if handle == INVALID_HANDLE_VALUE {
        // SAFETY: Reads the thread's last error.
        let code = unsafe { GetLastError() };
        // Windows refuses to make, replace or empty a file where a folder is, with an error
        // that depends on what the process may do.
        let refused = matches!(
            code,
            ERROR_ACCESS_DENIED | ERROR_ALREADY_EXISTS | ERROR_FILE_EXISTS
        );
        let over_folder =
            refused && !path_only && (new || flags & O_ACCMODE != libc::O_RDONLY) && {
                // SAFETY: `path` ends in a zero.
                let found = unsafe { GetFileAttributesW(path.as_ptr()) };
                found != INVALID_FILE_ATTRIBUTES && found & FILE_ATTRIBUTE_DIRECTORY != 0
            };
        return fail(match (over_folder, new) {
            (true, true) => crate::EEXIST,
            (true, false) => crate::EISDIR,
            (false, _) => errno_at(path, code),
        });
    }
    // SAFETY: A zeroed record is valid, and the call fills it for the handle just opened.
    let is_folder = unsafe {
        let mut info: BY_HANDLE_FILE_INFORMATION = mem::zeroed();
        GetFileInformationByHandle(handle, &mut info) != 0
            && info.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY != 0
    };
    let refused = if flags & O_DIRECTORY != 0 && !is_folder {
        Some(crate::ENOTDIR)
    } else if is_folder && !path_only && flags & O_ACCMODE != libc::O_RDONLY {
        Some(crate::EISDIR)
    } else {
        None
    };
    if let Some(error) = refused {
        // SAFETY: The handle is this call's own.
        unsafe { windows_sys::Win32::Foundation::CloseHandle(handle) };
        return fail(error);
    }
    let mut mode = libc::O_BINARY | (flags & libc::O_APPEND);
    if flags & O_ACCMODE == libc::O_RDONLY {
        mode |= libc::O_RDONLY;
    }
    // SAFETY: Hands the handle to the C runtime, which closes it with the descriptor.
    let fd = unsafe { _open_osfhandle(handle as isize, mode) };
    if fd < 0 {
        // SAFETY: The C runtime did not take the handle.
        unsafe { windows_sys::Win32::Foundation::CloseHandle(handle) };
        return fail(crate::EMFILE);
    }
    fd
}

mod entries {
    use super::*;

    #[unsafe(export_name = "brolga_posix_open")]
    unsafe extern "C" fn open(path: *const c_char, flags: c_int, mode: mode_t) -> c_int {
        // SAFETY: The caller's arguments.
        unsafe { openat(AT_FDCWD, path, flags, mode) }
    }

    #[unsafe(export_name = "brolga_posix_openat")]
    unsafe extern "C" fn openat(
        folder: c_int,
        path: *const c_char,
        flags: c_int,
        mode: mode_t,
    ) -> c_int {
        // SAFETY: The caller's path.
        match unsafe { wide_path_at(folder, path) } {
            Ok(path) => open_wide(&path, flags, mode),
            Err(error) => fail(error),
        }
    }

    #[unsafe(export_name = "brolga_posix_fcntl")]
    unsafe extern "C" fn fcntl(fd: c_int, command: c_int, _argument: usize) -> c_int {
        if handle_of(fd).is_none() {
            return -1;
        }
        match command {
            // A descriptor made here is not inherited, and the flag cannot be changed.
            F_GETFD => FD_CLOEXEC,
            F_SETFD | F_SETFL => 0,
            // Whether the descriptor reads or writes is not recorded. Nothing here blocks less
            // for `O_NONBLOCK`, so it is never reported as set.
            F_GETFL => libc::O_RDWR,
            // SAFETY: Duplicates a valid descriptor.
            F_DUPFD | F_DUPFD_CLOEXEC => unsafe { _dup(fd) },
            _ => fail(crate::EINVAL),
        }
    }

    #[unsafe(export_name = "brolga_posix_ioctl")]
    unsafe extern "C" fn ioctl(fd: c_int, request: c_int, argument: *mut c_int) -> c_int {
        let Some(handle) = handle_of(fd) else {
            return -1;
        };
        if request != FIONREAD {
            return fail(crate::ENOTTY);
        }
        // SAFETY: Each call reads the state of a valid handle into this function's own values.
        let available = unsafe {
            match GetFileType(handle) {
                FILE_TYPE_PIPE => {
                    let mut available = 0u32;
                    if PeekNamedPipe(
                        handle,
                        ptr::null_mut(),
                        0,
                        ptr::null_mut(),
                        &mut available,
                        ptr::null_mut(),
                    ) == 0
                    {
                        0
                    } else {
                        i64::from(available)
                    }
                }
                FILE_TYPE_DISK => {
                    let mut info: stat = mem::zeroed();
                    let position = _lseeki64(fd, 0, libc::SEEK_CUR);
                    if fstat(fd, &mut info) != 0 || position < 0 {
                        return -1;
                    }
                    (info.st_size - position).max(0)
                }
                _ => return fail(crate::ENOTTY),
            }
        };
        // SAFETY: The caller's out-pointer.
        unsafe { *argument = c_int::try_from(available).unwrap_or(c_int::MAX) };
        0
    }
}

pub unsafe fn read(fd: c_int, buffer: *mut c_void, count: size_t) -> ssize_t {
    standard_streams_are_binary();
    let count = c_uint::try_from(count)
        .unwrap_or(c_int::MAX as c_uint)
        .min(c_int::MAX as c_uint);
    // SAFETY: The caller's buffer, of at least `count` bytes.
    unsafe { libc::read(fd, buffer, count) as ssize_t }
}

pub unsafe fn write(fd: c_int, buffer: *const c_void, count: size_t) -> ssize_t {
    standard_streams_are_binary();
    let count = c_uint::try_from(count)
        .unwrap_or(c_int::MAX as c_uint)
        .min(c_int::MAX as c_uint);
    // SAFETY: The caller's buffer, of at least `count` bytes.
    unsafe { libc::write(fd, buffer, count) as ssize_t }
}

/// A write that never waits for a reader. Windows offers none for an anonymous pipe.
pub unsafe fn pwritev2(
    _fd: c_int,
    _parts: *const iovec,
    _count: c_int,
    _offset: off_t,
    _flags: c_int,
) -> ssize_t {
    fail::<i8>(crate::ENOSYS) as ssize_t
}

pub unsafe fn lseek(fd: c_int, offset: off_t, origin: c_int) -> off_t {
    // SAFETY: The C runtime checks the descriptor.
    unsafe { _lseeki64(fd, offset, origin) }
}

pub unsafe fn ftruncate(fd: c_int, length: off_t) -> c_int {
    // SAFETY: The C runtime checks the descriptor.
    match unsafe { _chsize_s(fd, length) } {
        0 => 0,
        error => fail(error),
    }
}

pub unsafe fn fsync(fd: c_int) -> c_int {
    let Some(handle) = handle_of(fd) else {
        return -1;
    };
    // SAFETY: A valid handle.
    if unsafe { FlushFileBuffers(handle) } == 0 {
        return fail_win32();
    }
    0
}

pub unsafe fn fdatasync(fd: c_int) -> c_int {
    // SAFETY: As for `fsync`.
    unsafe { fsync(fd) }
}

/// Seconds and nanoseconds since 1970 of a `FILETIME`.
pub(crate) fn unix_time(low: u32, high: u32) -> (i64, i64) {
    let ticks = (i64::from(high) << 32 | i64::from(low)) - 116_444_736_000_000_000;
    (
        ticks.div_euclid(10_000_000),
        ticks.rem_euclid(10_000_000) * 100,
    )
}

/// What `stat` reports for the open file `handle`.
pub(crate) fn stat_of_handle(handle: HANDLE, out: &mut stat) -> c_int {
    // SAFETY: A zeroed `stat` is valid.
    *out = unsafe { mem::zeroed() };
    out.st_nlink = 1;
    out.st_blksize = 4096;
    // SAFETY: Reads the type of a valid handle.
    match unsafe { GetFileType(handle) } {
        FILE_TYPE_CHAR => {
            out.st_mode = S_IFCHR | 0o620;
            return 0;
        }
        FILE_TYPE_PIPE => {
            out.st_mode = S_IFIFO | 0o600;
            return 0;
        }
        FILE_TYPE_DISK => {}
        _ => return fail(crate::EBADF),
    }
    // SAFETY: A zeroed record is valid, and the call fills it.
    let info = unsafe {
        let mut info: BY_HANDLE_FILE_INFORMATION = mem::zeroed();
        if GetFileInformationByHandle(handle, &mut info) == 0 {
            return fail_win32();
        }
        info
    };
    let attributes = info.dwFileAttributes;
    let writable = if attributes & FILE_ATTRIBUTE_READONLY != 0 {
        0
    } else {
        0o200
    };
    out.st_mode =
        if attributes & FILE_ATTRIBUTE_REPARSE_POINT != 0 && crate::links::is_symlink(handle) {
            S_IFLNK | 0o777
        } else if attributes & FILE_ATTRIBUTE_DIRECTORY != 0 {
            S_IFDIR | 0o555 | writable
        } else {
            S_IFREG | 0o444 | writable
        };
    out.st_dev = u64::from(info.dwVolumeSerialNumber);
    out.st_ino = u64::from(info.nFileIndexHigh) << 32 | u64::from(info.nFileIndexLow);
    out.st_nlink = u64::from(info.nNumberOfLinks);
    out.st_size = i64::from(info.nFileSizeHigh) << 32 | i64::from(info.nFileSizeLow);
    out.st_blocks = (out.st_size + 511) / 512;
    let time =
        |t: windows_sys::Win32::Foundation::FILETIME| unix_time(t.dwLowDateTime, t.dwHighDateTime);
    (out.st_atime, out.st_atime_nsec) = time(info.ftLastAccessTime);
    (out.st_mtime, out.st_mtime_nsec) = time(info.ftLastWriteTime);
    (out.st_ctime, out.st_ctime_nsec) = time(info.ftLastWriteTime);
    (out.st_birthtime, out.st_birthtime_nsec) = time(info.ftCreationTime);
    0
}

pub unsafe fn fstat(fd: c_int, out: *mut stat) -> c_int {
    let Some(handle) = handle_of(fd) else {
        return -1;
    };
    // SAFETY: The caller's record.
    stat_of_handle(handle, unsafe { &mut *out })
}

/// What a wait would find for one source right now.
fn ready_events(source: &pollfd) -> i16 {
    let Some(handle) = handle_of(source.fd) else {
        return POLLNVAL;
    };
    // SAFETY: Each call reads the state of a valid handle.
    unsafe {
        match GetFileType(handle) {
            FILE_TYPE_PIPE => {
                let mut available = 0u32;
                let peeked = PeekNamedPipe(
                    handle,
                    ptr::null_mut(),
                    0,
                    ptr::null_mut(),
                    &mut available,
                    ptr::null_mut(),
                );
                if peeked == 0 {
                    // The write end refuses the peek, and a read end with no writer reports a
                    // broken pipe.
                    return if GetLastError() == ERROR_BROKEN_PIPE {
                        POLLHUP
                    } else {
                        source.events & POLLOUT
                    };
                }
                let mut events = source.events & POLLOUT;
                if available > 0 {
                    events |= source.events & POLLIN;
                }
                events
            }
            FILE_TYPE_CHAR => {
                let mut events = source.events & POLLOUT;
                // A console's input handle is signalled while any input record waits, which
                // can be one a read does not return.
                if source.events & POLLIN != 0 && WaitForSingleObject(handle, 0) == WAIT_OBJECT_0 {
                    events |= POLLIN;
                }
                events
            }
            _ => source.events & (POLLIN | POLLOUT),
        }
    }
}

/// Whether a wait on the source's handle ends when the source becomes ready: true of a
/// console's input. A pipe has no such wait, so its sources are looked at again after a pause.
fn wakes_a_wait(source: &pollfd) -> Option<HANDLE> {
    let handle = handle_of(source.fd)?;
    // SAFETY: Reads the type of a valid handle.
    (source.events & POLLIN != 0 && unsafe { GetFileType(handle) } == FILE_TYPE_CHAR)
        .then_some(handle)
}

/// Whether the source can become ready with nothing to wake a wait: a pipe.
fn needs_a_look(source: &pollfd) -> bool {
    // SAFETY: Reads the type of a valid handle.
    handle_of(source.fd).is_some_and(|handle| unsafe { GetFileType(handle) } == FILE_TYPE_PIPE)
}

/// Waits until a source is ready, `limit` passes or a signal is delivered.
///
/// The wait is one system wait on the signal event and on each console among the sources, for
/// as long as the limit allows. Only when a pipe is among them does it end early, after at
/// most 16 ms, to look at the pipe again, since Windows has no wait for a pipe's data.
pub unsafe fn ppoll(
    sources: *mut pollfd,
    count: crate::nfds_t,
    limit: *const timespec,
    mask: *const sigset_t,
) -> c_int {
    // SAFETY: The caller's array of `count` sources.
    let sources = unsafe { std::slice::from_raw_parts_mut(sources, count) };
    let now = || {
        // SAFETY: A zeroed `timespec` is valid, and the clock fills it.
        unsafe {
            let mut now: timespec = mem::zeroed();
            clock_gettime(CLOCK_MONOTONIC, &mut now);
            now.tv_sec as i128 * 1_000_000_000 + now.tv_nsec as i128
        }
    };
    // SAFETY: The caller's limit, when there is one.
    let deadline = unsafe { limit.as_ref() }
        .map(|limit| now() + limit.tv_sec as i128 * 1_000_000_000 + limit.tv_nsec as i128);
    let _masked = MaskedWait::new(mask);
    let mut pause = 1u32;
    // The consoles a wait can watch. A wait takes 64 handles, the signal event and the timer
    // among them, and a source past that is looked at as a pipe is.
    let mut waited = Vec::new();
    let mut polled = false;
    for source in sources.iter().filter(|source| source.fd >= 0) {
        match wakes_a_wait(source) {
            Some(handle) if waited.len() < 62 => waited.push(handle),
            Some(_) => polled = true,
            None => polled |= needs_a_look(source),
        }
    }
    loop {
        let mut ready = 0;
        for source in sources.iter_mut() {
            source.revents = if source.fd < 0 {
                0
            } else {
                ready_events(source)
            };
            ready += c_int::from(source.revents != 0);
        }
        if ready != 0 {
            return ready;
        }
        let left = deadline.map(|deadline| deadline - now());
        if matches!(left, Some(left) if left <= 0) {
            return 0;
        }
        // With a pipe among the sources the wait ends early, to look at it again.
        let limit = match (left, polled) {
            (Some(left), true) => Some(left.min(i128::from(pause) * 1_000_000)),
            (None, true) => Some(i128::from(pause) * 1_000_000),
            (left, false) => left,
        };
        if crate::time::wait(&waited, limit) == crate::time::Woke::Signal {
            return fail(crate::EINTR);
        }
        pause = (pause * 2).min(16);
    }
}

pub unsafe fn poll(sources: *mut pollfd, count: crate::nfds_t, millis: c_int) -> c_int {
    let limit = timespec {
        tv_sec: (millis / 1000).into(),
        tv_nsec: (millis % 1000 * 1_000_000) as _,
    };
    let limit = if millis < 0 {
        ptr::null()
    } else {
        &raw const limit
    };
    // SAFETY: The caller's sources, and a limit that is null or this call's own.
    unsafe { ppoll(sources, count, limit, ptr::null()) }
}

/// Makes `onto` name what `fd` names, closing what it named before, and returns `onto`.
pub unsafe fn dup2(fd: c_int, onto: c_int) -> c_int {
    // SAFETY: Two descriptor numbers. The C runtime's call returns zero where POSIX's returns
    // the descriptor.
    if unsafe { _dup2(fd, onto) } == 0 {
        onto
    } else {
        -1
    }
}
