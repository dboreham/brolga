//! File system calls for `java.io.File`, the file streams and `java.nio.file.Files`.
//!
//! Paths arrive as NUL-terminated `byte[]` arrays that Java encoded. Every function returns a
//! non-negative result or the negated `errno`, and Java turns the `errno` into the exception the
//! JVM throws. Nothing here allocates on the Java heap, so the raw array pointers stay valid for
//! the whole call, also when a signal interrupts it and [`retry`] repeats it.
//!
//! A descriptor that Java code keeps comes from [`above_standard`].

use std::{cell::RefCell, collections::BTreeMap, ffi::CStr, mem::ManuallyDrop, ptr};

use crate::{
    gc::{ARRAY_PAYLOAD_OFFSET, JrtArrayHeader, JrtObjectHeader},
    shutdown::{self, before_read},
};

/// Open flags as `brolga.internal.NativeFiles` passes them.
const OPEN_READ: i32 = 1;
const OPEN_WRITE: i32 = 2;
const OPEN_APPEND: i32 = 4;
const OPEN_CREATE: i32 = 8;
const OPEN_CREATE_NEW: i32 = 16;
const OPEN_TRUNCATE: i32 = 32;
/// Fail with `EISDIR` when the opened file is a directory, as `FileInputStream` does.
const OPEN_REJECT_DIRECTORY: i32 = 64;
const OPEN_SYNC: i32 = 128;
const OPEN_DSYNC: i32 = 256;
const OPEN_NOFOLLOW: i32 = 512;

/// File kinds in the first slot of a stat result.
const KIND_FILE: i64 = 1;
const KIND_DIRECTORY: i64 = 2;
const KIND_SYMLINK: i64 = 3;
const KIND_OTHER: i64 = 4;

struct Directory {
    dir: *mut libc::DIR,
    pending: Vec<u8>,
}

impl Drop for Directory {
    fn drop(&mut self) {
        // SAFETY: This slot owns the open directory and drops it once.
        unsafe { libc::closedir(self.dir) };
    }
}

#[derive(Default)]
struct DirectoryTable {
    next_handle: i64,
    entries: BTreeMap<i64, Directory>,
}

thread_local! {
    // Avoid a TLS destructor in programs that never open a directory stream.
    static DIRECTORIES: ManuallyDrop<RefCell<DirectoryTable>> =
        ManuallyDrop::new(RefCell::new(DirectoryTable::default()));
}

pub fn reset_directories() {
    DIRECTORIES.with(|table| {
        let mut table = table.borrow_mut();
        table.entries.clear();
        table.next_handle = 0;
    });
}

fn with_directory<R>(handle: i64, f: impl FnOnce(&mut Directory) -> R) -> Option<R> {
    DIRECTORIES.with(|table| table.borrow_mut().entries.get_mut(&handle).map(f))
}

fn directory_fd(handle: i64) -> libc::c_int {
    with_directory(handle, |directory| {
        // SAFETY: The handle table owns this open DIR.
        unsafe { libc::dirfd(directory.dir) }
    })
    .expect("a directory handle is open")
}

fn save_directory(dir: *mut libc::DIR) -> i64 {
    DIRECTORIES.with(|table| {
        let mut table = table.borrow_mut();
        let handle = table
            .next_handle
            .checked_add(1)
            .expect("directory handle fits in a long");
        table.next_handle = handle;
        table.entries.insert(
            handle,
            Directory {
                dir,
                pending: Vec::new(),
            },
        );
        handle
    })
}

/// Opens a directory and returns an opaque slot, or negated errno.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_open_directory(path: *const JrtObjectHeader) -> i64 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // SAFETY: `path` is a C string.
    keep_directory(retry(
        || unsafe { libc::open(path.as_ptr(), DIRECTORY_FLAGS) } as isize,
    ))
}

/// How a folder is opened. Without `O_DIRECTORY` a file that cannot be read fails with `EACCES`, as
/// on the JVM, and [`keep_directory`] refuses a readable one. `O_NONBLOCK` keeps a FIFO from
/// blocking the call.
const DIRECTORY_FLAGS: libc::c_int =
    libc::O_RDONLY | libc::O_CLOEXEC | libc::O_NONBLOCK | libc::O_NOCTTY;

/// Takes the result of opening a folder. Returns the handle of its directory stream, or the negated
/// errno, which is `ENOTDIR` for anything but a folder.
fn keep_directory(opened: isize) -> i64 {
    if opened < 0 {
        return -i64::from(errno());
    }
    let fd = above_standard(opened as libc::c_int);
    if fd < 0 {
        return i64::from(fd);
    }
    // SAFETY: `fd` is open and owned here.
    let dir = unsafe { libc::fdopendir(fd) };
    if dir.is_null() {
        let e = errno();
        // SAFETY: `fdopendir` takes the descriptor only when it succeeds.
        unsafe { libc::close(fd) };
        return -i64::from(e);
    }
    save_directory(dir)
}

/// Gives the open descriptor `fd` a number above the three standard ones. Returns the number, or
/// the negated errno with `fd` closed.
///
/// `System.out`, the streams on `FileDescriptor.in`, `out` and `err`, and the runtime's messages
/// use 0, 1 and 2 by number, also when the program started without them or has closed them. A file
/// that had such a number would be written or closed through them.
fn above_standard(fd: libc::c_int) -> libc::c_int {
    if fd > libc::STDERR_FILENO {
        return fd;
    }
    // SAFETY: `fd` is open and owned here.
    let moved = unsafe { libc::fcntl(fd, libc::F_DUPFD_CLOEXEC, libc::STDERR_FILENO + 1) };
    let failure = errno();
    // SAFETY: As above, and nothing uses `fd` after this.
    unsafe { libc::close(fd) };
    if moved < 0 { -failure } else { moved }
}

/// Returns the next name's byte length, 0 at end, or negated errno.
///
/// # Safety
/// `buf` must be a live `byte[]`; `handle` must be open on this thread.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_next_directory(handle: i64, buf: *mut JrtObjectHeader) -> i32 {
    loop {
        let result = with_directory(handle, |directory| {
            if directory.pending.is_empty() {
                loop {
                    // SAFETY: Clearing errno distinguishes end from a failed `readdir`.
                    unsafe { *crate::platform::errno_location() = 0 };
                    // SAFETY: The slot owns an open `DIR`.
                    let entry = unsafe { libc::readdir(directory.dir) };
                    if entry.is_null() {
                        let failure = errno_or_zero();
                        return if failure == libc::EINTR {
                            None
                        } else {
                            Some(if failure == 0 { 0 } else { -failure })
                        };
                    }
                    // SAFETY: `readdir` returned a NUL-terminated name.
                    let name = unsafe { CStr::from_ptr((*entry).d_name.as_ptr()) }.to_bytes();
                    if name != b"." && name != b".." {
                        directory.pending.extend_from_slice(name);
                        break;
                    }
                }
            }
            // SAFETY: The caller guarantees `buf` is a live `byte[]`.
            let copied = unsafe { fill(buf, &directory.pending) };
            if copied <= 0 {
                directory.pending.clear();
            } else {
                // `fill` returns the needed length even when the array is short.
                // SAFETY: The caller guarantees `buf` is a live byte array with a readable header.
                let len = unsafe { (*(buf as *const JrtArrayHeader)).length };
                if copied <= len {
                    directory.pending.clear();
                }
            }
            Some(copied)
        });
        match result {
            Some(Some(result)) => return result,
            None => return 0,
            Some(None) => shutdown::begin_if_signalled(),
        }
    }
}

/// Closes an open directory slot.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_fs_close_directory(handle: i64) {
    DIRECTORIES.with(|table| {
        table
            .borrow_mut()
            .entries
            .remove(&handle)
            .expect("a directory handle is open");
    });
}

/// Opens `name` relative to the directory handle, or from the root if it is absolute.
///
/// # Safety
/// `name` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_open_directory_at(
    handle: i64,
    name: *const JrtObjectHeader,
    nofollow: i32,
) -> i64 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let name = unsafe { c_path(name) };
    let dirfd = directory_fd(handle);
    let flags = DIRECTORY_FLAGS | if nofollow != 0 { libc::O_NOFOLLOW } else { 0 };
    // SAFETY: The directory handle owns an open descriptor and `name` is a C string.
    keep_directory(retry(
        || unsafe { libc::openat(dirfd, name.as_ptr(), flags) } as isize,
    ))
}

/// Removes `name` relative to the directory handle. An absolute name ignores the handle.
///
/// # Safety
/// `name` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_remove_at(
    handle: i64,
    name: *const JrtObjectHeader,
    directory: i32,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let name = unsafe { c_path(name) };
    let flags = if directory != 0 {
        libc::AT_REMOVEDIR
    } else {
        0
    };
    // SAFETY: The handle owns an open folder and `name` is NUL terminated.
    if unsafe { crate::platform::unlinkat(directory_fd(handle), name.as_ptr(), flags) } < 0 {
        let error = errno();
        // The JVM shows what the system answers to the removal of a folder as a file.
        #[cfg(target_os = "macos")]
        let error = if error == libc::EISDIR {
            libc::EPERM
        } else {
            error
        };
        -error
    } else {
        0
    }
}

/// Moves an entry between two open directories. Absolute names ignore their handle.
///
/// # Safety
/// Both names must be live NUL-terminated `byte[]` arrays.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_move_at(
    source: i64,
    from: *const JrtObjectHeader,
    target: i64,
    to: *const JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees live NUL-terminated arrays.
    let (from, to) = unsafe { (c_path(from), c_path(to)) };
    // SAFETY: Both handles own open folders and both names are NUL terminated.
    if unsafe {
        libc::renameat(
            directory_fd(source),
            from.as_ptr(),
            directory_fd(target),
            to.as_ptr(),
        )
    } < 0
    {
        -errno()
    } else {
        0
    }
}

/// Reads the open folder itself when `name` is null, or a name in it otherwise.
///
/// # Safety
/// `name`, if non-null, must be a live NUL-terminated `byte[]`; `out` must be a live
/// `long[]` of at least `ATTR_SLOTS` elements.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_attributes_at(
    handle: i64,
    name: *const JrtObjectHeader,
    follow: i32,
    out: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees the arrays' sizes and lifetimes.
    let out = unsafe { attribute_slots(out) };
    let path = if name.is_null() {
        c""
    } else {
        // SAFETY: The caller guarantees a live NUL-terminated array.
        unsafe { c_path(name) }
    };
    let flags = if name.is_null() {
        crate::platform::EMPTY_PATH
    } else if follow == 0 {
        libc::AT_SYMLINK_NOFOLLOW
    } else {
        0
    };
    read_attributes(directory_fd(handle), path, flags, out)
}

/// Changes permissions on the open folder itself or on an entry in it.
///
/// # Safety
/// `name`, if non-null, must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_chmod_at(
    handle: i64,
    name: *const JrtObjectHeader,
    mode: i32,
    follow: i32,
) -> i32 {
    let dirfd = directory_fd(handle);
    if name.is_null() {
        // SAFETY: The handle owns an open directory descriptor.
        return if unsafe { libc::fchmod(dirfd, mode as libc::mode_t) } < 0 {
            -errno()
        } else {
            0
        };
    }
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let name = unsafe { c_path(name) };
    if follow != 0 {
        // SAFETY: The directory descriptor is open and `name` is a C string.
        let rc = unsafe { libc::fchmodat(dirfd, name.as_ptr(), mode as libc::mode_t, 0) };
        return if rc < 0 { -errno() } else { 0 };
    }
    chmod_entry(dirfd, name, mode)
}

/// Changes the permissions of the entry `name` in `dirfd` itself, a link too, whether or not this
/// user can open it, as the JVM does on macOS.
#[cfg(target_os = "macos")]
fn chmod_entry(dirfd: libc::c_int, name: &CStr, mode: i32) -> i32 {
    let mode = mode as libc::mode_t;
    // An empty name is the folder itself for this change alone.
    // SAFETY: The directory descriptor is open and `name` is a C string.
    let rc = unsafe {
        if name.is_empty() {
            libc::fchmod(dirfd, mode)
        } else {
            libc::fchmodat(dirfd, name.as_ptr(), mode, libc::AT_SYMLINK_NOFOLLOW)
        }
    };
    if rc < 0 { -errno() } else { 0 }
}

/// Changes the permissions of the entry `name` in `dirfd` through a descriptor. A link is refused.
#[cfg(any(target_os = "linux", windows))]
#[inline(always)]
fn chmod_entry(dirfd: libc::c_int, name: &CStr, mode: i32) -> i32 {
    let flags =
        libc::O_RDONLY | libc::O_CLOEXEC | libc::O_NONBLOCK | libc::O_NOCTTY | libc::O_NOFOLLOW;
    // SAFETY: The handle owns an open directory and `name` is a C string.
    let fd = retry(|| unsafe { libc::openat(dirfd, name.as_ptr(), flags) } as isize);
    if fd < 0 {
        return -errno();
    }
    // SAFETY: `fd` is open.
    let rc = unsafe { libc::fchmod(fd as i32, mode as libc::mode_t) };
    let failure = if rc < 0 { -errno() } else { 0 };
    // SAFETY: `fd` is owned here.
    unsafe { libc::close(fd as i32) };
    failure
}

/// Changes owner and group on the open folder itself or an entry in it.
///
/// # Safety
/// `name`, if non-null, must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_chown_at(
    handle: i64,
    name: *const JrtObjectHeader,
    user: i32,
    group: i32,
    follow: i32,
) -> i32 {
    let dirfd = directory_fd(handle);
    let rc = if name.is_null() {
        // SAFETY: The handle owns an open directory descriptor.
        unsafe { libc::fchown(dirfd, user as libc::uid_t, group as libc::gid_t) }
    } else {
        // SAFETY: The caller guarantees a live NUL-terminated array.
        let name = unsafe { c_path(name) };
        let flags = libc::O_RDONLY
            | libc::O_CLOEXEC
            | libc::O_NONBLOCK
            | libc::O_NOCTTY
            | if follow == 0 { libc::O_NOFOLLOW } else { 0 };
        // SAFETY: `dirfd` is open and `name` is a C string.
        let fd = retry(|| unsafe { libc::openat(dirfd, name.as_ptr(), flags) } as isize);
        if fd < 0 {
            return -errno();
        }
        // SAFETY: `fd` is open.
        let rc = unsafe { libc::fchown(fd as i32, user as libc::uid_t, group as libc::gid_t) };
        let failure = if rc < 0 { -errno() } else { 0 };
        // SAFETY: `fd` is owned here.
        unsafe { libc::close(fd as i32) };
        return failure;
    };
    if rc < 0 { -errno() } else { 0 }
}

/// Changes modification and access times on the open folder or an entry in it.
///
/// # Safety
/// `name`, if non-null, must be a live NUL-terminated `byte[]`; `times` must be a live
/// `long[]` with at least four elements.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_set_times_at(
    handle: i64,
    name: *const JrtObjectHeader,
    flags: i32,
    times: *const JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees four `long` elements.
    let given = unsafe { &*((times as *const u8).add(ARRAY_PAYLOAD_OFFSET) as *const [i64; 4]) };
    let stamp = |wanted: bool, seconds: i64, nanos: i64| libc::timespec {
        tv_sec: if wanted { seconds } else { 0 },
        tv_nsec: if wanted { nanos } else { libc::UTIME_OMIT },
    };
    let spec = [
        stamp(flags & TIMES_ACCESSED != 0, given[2], given[3]),
        stamp(flags & TIMES_MODIFIED != 0, given[0], given[1]),
    ];
    let dirfd = directory_fd(handle);
    let rc = if name.is_null() {
        // SAFETY: `dirfd` is open and `spec` holds two timespecs.
        unsafe { libc::futimens(dirfd, spec.as_ptr()) }
    } else {
        // SAFETY: The caller guarantees a live NUL-terminated array.
        let name = unsafe { c_path(name) };
        let open_flags = libc::O_RDONLY
            | libc::O_CLOEXEC
            | libc::O_NONBLOCK
            | libc::O_NOCTTY
            | if flags & TIMES_NOFOLLOW != 0 {
                libc::O_NOFOLLOW
            } else {
                0
            };
        // SAFETY: `dirfd` is open and `name` is a C string.
        let fd = retry(|| unsafe { libc::openat(dirfd, name.as_ptr(), open_flags) } as isize);
        if fd < 0 {
            return -errno();
        }
        // SAFETY: `fd` is open and `spec` holds two timespecs.
        let rc = unsafe { libc::futimens(fd as i32, spec.as_ptr()) };
        let failure = if rc < 0 { -errno() } else { 0 };
        // SAFETY: `fd` is owned here.
        unsafe { libc::close(fd as i32) };
        return failure;
    };
    if rc < 0 { -errno() } else { 0 }
}

fn host_errno() -> i32 {
    std::io::Error::last_os_error()
        .raw_os_error()
        .expect("a failed system call sets errno")
}

/// Available bytes on the file store holding `path`, or negated errno.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_usable_space(path: *const JrtObjectHeader) -> i64 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    match crate::platform::available_blocks(path) {
        Some((blocks, size)) => {
            (u128::from(blocks) * u128::from(size)).min(i64::MAX as u128) as i64
        }
        None => -i64::from(errno()),
    }
}

/// The path bytes of a NUL-terminated `byte[]`.
///
/// # Safety
/// `path` must be a live `byte[]` whose last element is NUL.
unsafe fn c_path<'a>(path: *const JrtObjectHeader) -> &'a CStr {
    // SAFETY: The caller guarantees a live array, so the header and payload are readable.
    let bytes = unsafe {
        let len = (*(path as *const JrtArrayHeader)).length as usize;
        std::slice::from_raw_parts((path as *const u8).add(ARRAY_PAYLOAD_OFFSET), len)
    };
    CStr::from_bytes_with_nul(bytes).expect("Java appends one NUL and rejects NUL inside a path")
}

/// A pointer to element `off` of a `byte[]`.
///
/// # Safety
/// `array` must be a live `byte[]` and `off` no larger than its length.
unsafe fn element(array: *const JrtObjectHeader, off: i32) -> *mut u8 {
    // SAFETY: The caller guarantees the offset lies inside the payload.
    unsafe { (array as *mut u8).add(ARRAY_PAYLOAD_OFFSET + off as usize) }
}

/// Retries a system call that `EINTR` interrupted, beginning the shutdown first when a signal
/// interrupted it.
///
/// Beginning the shutdown runs no Java code and allocates nothing on the Java heap, so the arrays
/// and descriptors that `call` uses are the same ones when it runs again.
fn retry(mut call: impl FnMut() -> isize) -> isize {
    loop {
        let n = call();
        if n >= 0 || host_errno() != libc::EINTR {
            return n;
        }
        shutdown::begin_if_signalled();
    }
}

/// Opens `path` and returns the descriptor.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_open(path: *const JrtObjectHeader, flags: i32) -> i32 {
    // Creating or truncating changes the file, so a read-only open must never ask for either.
    assert!(
        flags & (OPEN_WRITE | OPEN_APPEND) != 0
            || flags & (OPEN_CREATE | OPEN_CREATE_NEW | OPEN_TRUNCATE) == 0,
        "jrt_fs_open: create or truncate without write access (flags {flags:#x})"
    );
    let mut os = match (
        flags & OPEN_READ != 0,
        flags & (OPEN_WRITE | OPEN_APPEND) != 0,
    ) {
        (true, true) => libc::O_RDWR,
        (false, true) => libc::O_WRONLY,
        _ => libc::O_RDONLY,
    } | libc::O_CLOEXEC;
    if flags & OPEN_APPEND != 0 {
        os |= libc::O_APPEND;
    }
    if flags & OPEN_CREATE_NEW != 0 {
        os |= libc::O_CREAT | libc::O_EXCL;
    } else if flags & OPEN_CREATE != 0 {
        os |= libc::O_CREAT;
    }
    if flags & OPEN_TRUNCATE != 0 {
        os |= libc::O_TRUNC;
    }
    for (bit, os_flag) in [
        (OPEN_SYNC, libc::O_SYNC),
        (OPEN_DSYNC, libc::O_DSYNC),
        (OPEN_NOFOLLOW, libc::O_NOFOLLOW),
    ] {
        if flags & bit != 0 {
            os |= os_flag;
        }
    }
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let name = unsafe { c_path(path) };

    // Opening a FIFO or a terminal can block for good, and a signal that arrived before the call
    // will not interrupt it, so the shutdown begins first and the hooks run. A program that can
    // register a hook opens through `jrt_fs_open_hooked`, which also covers the gap after this.
    let root = path.cast_mut();
    shutdown::before_open(name, root);
    let fd = loop {
        // SAFETY: `name` is a C string; the mode applies only when the call creates the file.
        let fd = unsafe { libc::open(name.as_ptr(), os, 0o666 as libc::c_uint) };
        if fd >= 0 || host_errno() != libc::EINTR {
            break fd;
        }
        shutdown::before_open(name, root);
    };
    if fd < 0 {
        return -errno();
    }
    let fd = above_standard(fd);
    if fd < 0 {
        return fd;
    }
    if flags & OPEN_REJECT_DIRECTORY != 0 {
        let mut st = std::mem::MaybeUninit::<libc::stat>::uninit();
        // SAFETY: `fd` is open and `st` is writable.
        let rc = unsafe { libc::fstat(fd, st.as_mut_ptr()) };
        // SAFETY: `fstat` filled `st` when it returned 0.
        let failure = if rc < 0 {
            Some(errno())
        } else if unsafe { st.assume_init() }.st_mode & libc::S_IFMT == libc::S_IFDIR {
            Some(libc::EISDIR)
        } else {
            None
        };
        if let Some(e) = failure {
            // SAFETY: `fd` is open and owned here.
            unsafe { libc::close(fd) };
            return -e;
        }
    }
    fd
}

/// Reads up to `len > 0` bytes into `buf` from `off`. Returns the count, `0` at end of file.
///
/// # Safety
/// `buf` must be a live `byte[]` holding the range; the Java caller checks it.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_read(
    fd: i32,
    buf: *mut JrtObjectHeader,
    off: i32,
    len: i32,
) -> i32 {
    // SAFETY: The caller checked the range.
    let data = unsafe { element(buf, off) };
    let _transfer = shutdown::Transfer::begin(fd);
    let n = retry(|| {
        before_read(fd, buf);
        // SAFETY: `data` points to `len` writable bytes.
        unsafe { libc::read(fd, data.cast(), len as usize) }
    });
    if n < 0 { -errno() } else { n as i32 }
}

/// Writes all `len` bytes of `buf` from `off`. Returns `0`. `OutOfMemoryError` can be pending.
///
/// # Safety
/// `buf` must be a live `byte[]` holding the range; the Java caller checks it.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_write(
    fd: i32,
    buf: *const JrtObjectHeader,
    off: i32,
    len: i32,
) -> i32 {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_fs_write);
    // SAFETY: The caller checked the range.
    let mut data = unsafe { element(buf, off) } as *const u8;
    let _transfer = shutdown::Transfer::begin(fd);
    let mut left = len as usize;
    while left > 0 {
        // SAFETY: `data` points to `left` readable bytes.
        let n = retry(|| unsafe { shutdown::write(fd, data, left) });
        if n < 0 {
            return -errno();
        }
        // SAFETY: `write` consumed `n <= left` bytes.
        data = unsafe { data.add(n as usize) };
        left -= n as usize;
    }
    0
}

#[unsafe(no_mangle)]
pub extern "C" fn jrt_fs_close(fd: i32) -> i32 {
    if shutdown::close(fd) < 0 { -errno() } else { 0 }
}

/// Moves the file position, as `lseek` does, and returns the new position.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_fs_seek(fd: i32, offset: i64, whence: i32) -> i64 {
    let whence = match whence {
        0 => libc::SEEK_SET,
        1 => libc::SEEK_CUR,
        2 => libc::SEEK_END,
        _ => panic!("NativeFiles passes whence 0, 1 or 2"),
    };
    // SAFETY: `lseek` reads no memory.
    let pos = unsafe { libc::lseek(fd, offset, whence) };
    if pos < 0 { -i64::from(errno()) } else { pos }
}

fn kind_of(mode: libc::mode_t) -> i64 {
    match mode & libc::S_IFMT {
        libc::S_IFREG => KIND_FILE,
        libc::S_IFDIR => KIND_DIRECTORY,
        libc::S_IFLNK => KIND_SYMLINK,
        _ => KIND_OTHER,
    }
}

/// Writes kind, size and modification time in milliseconds into `out[0..3]`.
///
/// # Safety
/// `out` must be a live `long[]` of length 3 or more.
unsafe fn fill_stat(st: &libc::stat, out: *mut JrtObjectHeader) {
    let kind = kind_of(st.st_mode);
    let millis = st.st_mtime * 1000 + st.st_mtime_nsec / 1_000_000;
    // SAFETY: The caller guarantees three writable `long` elements.
    unsafe {
        let slots = (out as *mut u8).add(ARRAY_PAYLOAD_OFFSET) as *mut i64;
        *slots = kind;
        *slots.add(1) = st.st_size;
        *slots.add(2) = millis;
    }
}

/// Stats `path`, following a final symbolic link unless `follow` is 0.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]` and `out` a live `long[]` of length 3 or more.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_stat(
    path: *const JrtObjectHeader,
    follow: i32,
    out: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    let mut st = std::mem::MaybeUninit::<libc::stat>::uninit();
    // SAFETY: `path` is a C string and `st` is writable.
    let rc = unsafe {
        if follow != 0 {
            libc::stat(path.as_ptr(), st.as_mut_ptr())
        } else {
            libc::lstat(path.as_ptr(), st.as_mut_ptr())
        }
    };
    if rc < 0 {
        return -errno();
    }
    // SAFETY: `stat` filled `st`, and the caller guarantees `out`.
    unsafe { fill_stat(&st.assume_init(), out) };
    0
}

/// Stats an open descriptor into `out`, as [`jrt_fs_stat`] does.
///
/// # Safety
/// `out` must be a live `long[]` of length 3 or more.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_fstat(fd: i32, out: *mut JrtObjectHeader) -> i32 {
    let mut st = std::mem::MaybeUninit::<libc::stat>::uninit();
    // SAFETY: `st` is writable.
    if unsafe { libc::fstat(fd, st.as_mut_ptr()) } < 0 {
        return -errno();
    }
    // SAFETY: `fstat` filled `st`, and the caller guarantees `out`.
    unsafe { fill_stat(&st.assume_init(), out) };
    0
}

/// Checks access to `path`: bit 4 read, 2 write, 1 execute, 0 existence.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_access(path: *const JrtObjectHeader, mode: i32) -> i32 {
    let mut os = 0;
    for (bit, flag) in [(4, libc::R_OK), (2, libc::W_OK), (1, libc::X_OK)] {
        if mode & bit != 0 {
            os |= flag;
        }
    }
    if os == 0 {
        os = libc::F_OK;
    }
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // SAFETY: `path` is a C string.
    if unsafe { libc::access(path.as_ptr(), os) } < 0 {
        -errno()
    } else {
        0
    }
}

/// Creates a directory with mode 0777 before the umask.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_mkdir(path: *const JrtObjectHeader) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // SAFETY: `path` is a C string.
    if unsafe { libc::mkdir(path.as_ptr(), 0o777) } < 0 {
        -errno()
    } else {
        0
    }
}

/// Creates a directory with `mode` before the umask.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_mkdir_mode(path: *const JrtObjectHeader, mode: i32) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // SAFETY: `path` is a C string.
    if unsafe { libc::mkdir(path.as_ptr(), mode as libc::mode_t) } < 0 {
        -errno()
    } else {
        0
    }
}

/// Removes a directory when `directory` is nonzero, otherwise any other file.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_remove(path: *const JrtObjectHeader, directory: i32) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // SAFETY: `path` is a C string.
    let rc = unsafe {
        if directory != 0 {
            libc::rmdir(path.as_ptr())
        } else {
            crate::platform::unlink(path.as_ptr())
        }
    };
    if rc < 0 { -errno() } else { 0 }
}

/// Registers a path for removal after shutdown hooks finish.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_register_delete(path: *const JrtObjectHeader) {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    crate::shutdown::register_delete(path);
}

/// Slots of an attributes result, as `brolga.internal.NativeFiles` reads them.
const ATTR_KIND: usize = 0;
const ATTR_SIZE: usize = 1;
const ATTR_DEVICE: usize = 2;
const ATTR_INODE: usize = 3;
const ATTR_MODE: usize = 4;
const ATTR_USER: usize = 5;
const ATTR_GROUP: usize = 6;
const ATTR_MODIFIED_SECONDS: usize = 7;
const ATTR_MODIFIED_NANOS: usize = 8;
const ATTR_ACCESSED_SECONDS: usize = 9;
const ATTR_ACCESSED_NANOS: usize = 10;
const ATTR_CHANGED_SECONDS: usize = 11;
const ATTR_CHANGED_NANOS: usize = 12;
const ATTR_LINKS: usize = 13;
const ATTR_RDEV: usize = 14;
const ATTR_BIRTH_SECONDS: usize = 15;
const ATTR_BIRTH_NANOS: usize = 16;
/// 1 when the file system recorded a creation time, 0 when the two birth slots are unset.
const ATTR_HAS_BIRTH: usize = 17;
/// The file type bits of the mode, `st_mode & S_IFMT`.
const ATTR_TYPE: usize = 18;
const ATTR_SLOTS: usize = 19;

/// The `ATTR_SLOTS` elements of a `long[]`.
///
/// # Safety
/// `array` must be a live `long[]` of that length or more, borrowed for the whole of `'a`.
unsafe fn attribute_slots<'a>(array: *mut JrtObjectHeader) -> &'a mut [i64; ATTR_SLOTS] {
    // SAFETY: The caller guarantees the payload holds that many `long` elements.
    unsafe { &mut *((array as *mut u8).add(ARRAY_PAYLOAD_OFFSET) as *mut [i64; ATTR_SLOTS]) }
}

/// Writes what a program can ask about `path`, following a final symbolic link unless `follow` is
/// 0, in the slots `brolga.internal.NativeFiles` names.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]` and `out` a live `long[]` of length
/// `ATTR_SLOTS` or more.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_attributes(
    path: *const JrtObjectHeader,
    follow: i32,
    out: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    let flags = if follow == 0 {
        libc::AT_SYMLINK_NOFOLLOW
    } else {
        0
    };
    // SAFETY: The caller guarantees `out`.
    let out = unsafe { attribute_slots(out) };
    read_attributes(libc::AT_FDCWD, path, flags, out)
}
#[cfg(any(target_os = "linux", windows))]
/// Fills `out` with what `statx` reports about `path`, relative to `dirfd` as `flags` say. A kernel
/// or a sandbox without `statx` answers the older call, which has no creation time.
fn read_attributes(
    dirfd: libc::c_int,
    path: &CStr,
    flags: libc::c_int,
    out: &mut [i64; ATTR_SLOTS],
) -> i32 {
    let mut sx = std::mem::MaybeUninit::<libc::statx>::zeroed();
    // SAFETY: `path` is a C string and `sx` is writable.
    let rc = unsafe {
        libc::statx(
            dirfd,
            path.as_ptr(),
            flags | libc::AT_STATX_SYNC_AS_STAT,
            libc::STATX_BASIC_STATS | libc::STATX_BTIME,
            sx.as_mut_ptr(),
        )
    };
    if rc == 0 {
        // SAFETY: `statx` filled `sx` when it returned 0.
        let sx = unsafe { sx.assume_init() };
        out[ATTR_KIND] = kind_of(libc::mode_t::from(sx.stx_mode));
        out[ATTR_SIZE] = sx.stx_size as i64;
        out[ATTR_DEVICE] = libc::makedev(sx.stx_dev_major, sx.stx_dev_minor) as i64;
        out[ATTR_INODE] = sx.stx_ino as i64;
        out[ATTR_MODE] = i64::from(sx.stx_mode & 0o7777);
        out[ATTR_TYPE] = i64::from(sx.stx_mode & libc::S_IFMT as u16);
        out[ATTR_USER] = i64::from(sx.stx_uid);
        out[ATTR_GROUP] = i64::from(sx.stx_gid);
        out[ATTR_MODIFIED_SECONDS] = sx.stx_mtime.tv_sec;
        out[ATTR_MODIFIED_NANOS] = i64::from(sx.stx_mtime.tv_nsec);
        out[ATTR_ACCESSED_SECONDS] = sx.stx_atime.tv_sec;
        out[ATTR_ACCESSED_NANOS] = i64::from(sx.stx_atime.tv_nsec);
        out[ATTR_CHANGED_SECONDS] = sx.stx_ctime.tv_sec;
        out[ATTR_CHANGED_NANOS] = i64::from(sx.stx_ctime.tv_nsec);
        out[ATTR_LINKS] = i64::from(sx.stx_nlink);
        out[ATTR_RDEV] = libc::makedev(sx.stx_rdev_major, sx.stx_rdev_minor) as i64;
        let has_birth = sx.stx_mask & libc::STATX_BTIME != 0;
        out[ATTR_HAS_BIRTH] = i64::from(has_birth);
        out[ATTR_BIRTH_SECONDS] = if has_birth { sx.stx_btime.tv_sec } else { 0 };
        out[ATTR_BIRTH_NANOS] = if has_birth {
            i64::from(sx.stx_btime.tv_nsec)
        } else {
            0
        };
        return 0;
    }
    let e = host_errno();
    if !matches!(e, libc::ENOSYS | libc::EPERM) {
        return -crate::platform::translate_errno(e);
    }
    let mut st = std::mem::MaybeUninit::<libc::stat>::uninit();
    // SAFETY: `path` is a C string and `st` is writable.
    let rc = unsafe { libc::fstatat(dirfd, path.as_ptr(), st.as_mut_ptr(), flags) };
    if rc < 0 {
        return -errno();
    }
    // SAFETY: `fstatat` filled `st`.
    let st = unsafe { st.assume_init() };
    out[ATTR_KIND] = kind_of(st.st_mode);
    out[ATTR_SIZE] = st.st_size;
    out[ATTR_DEVICE] = st.st_dev as i64;
    out[ATTR_INODE] = st.st_ino as i64;
    out[ATTR_MODE] = i64::from(st.st_mode & 0o7777);
    out[ATTR_TYPE] = i64::from(st.st_mode & libc::S_IFMT);
    out[ATTR_USER] = i64::from(st.st_uid);
    out[ATTR_GROUP] = i64::from(st.st_gid);
    out[ATTR_MODIFIED_SECONDS] = st.st_mtime;
    out[ATTR_MODIFIED_NANOS] = st.st_mtime_nsec;
    out[ATTR_ACCESSED_SECONDS] = st.st_atime;
    out[ATTR_ACCESSED_NANOS] = st.st_atime_nsec;
    out[ATTR_CHANGED_SECONDS] = st.st_ctime;
    out[ATTR_CHANGED_NANOS] = st.st_ctime_nsec;
    out[ATTR_LINKS] = st.st_nlink as i64;
    out[ATTR_RDEV] = st.st_rdev as i64;
    out[ATTR_HAS_BIRTH] = 0;
    out[ATTR_BIRTH_SECONDS] = 0;
    out[ATTR_BIRTH_NANOS] = 0;
    0
}

/// Renames `from` to `to`. With `replace` 0 an existing `to` fails with `EEXIST`; otherwise it
/// is replaced where `rename(2)` can replace it.
///
/// A file system that cannot refuse to replace (renameat2(2), `RENAME_NOREPLACE`) gets a plain
/// rename, so the caller checks that `to` is absent first.
///
/// # Safety
/// `from` and `to` must be live NUL-terminated `byte[]` arrays.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_rename(
    from: *const JrtObjectHeader,
    to: *const JrtObjectHeader,
    replace: i32,
) -> i32 {
    // SAFETY: The caller guarantees live NUL-terminated arrays.
    let (from, to) = unsafe { (c_path(from), c_path(to)) };
    if replace == 0 {
        return rename_noreplace(libc::AT_FDCWD, from, to);
    }
    // SAFETY: Both are C strings.
    if unsafe { libc::rename(from.as_ptr(), to.as_ptr()) } < 0 {
        -errno()
    } else {
        0
    }
}
#[cfg(any(target_os = "linux", windows))]
/// Renames `from` to `to` inside the folder `dirfd`, failing with `EEXIST` when `to` exists. A
/// file system that cannot refuse to replace gets a plain rename.
fn rename_noreplace(dirfd: libc::c_int, from: &CStr, to: &CStr) -> i32 {
    // SAFETY: Both are C strings.
    let rc = unsafe {
        libc::renameat2(
            dirfd,
            from.as_ptr(),
            dirfd,
            to.as_ptr(),
            libc::RENAME_NOREPLACE,
        )
    };
    if rc == 0 {
        return 0;
    }
    // `EINVAL` also reports a directory moved into itself, which the plain rename repeats.
    let e = host_errno();
    if !matches!(e, libc::EINVAL | libc::ENOSYS | libc::EOPNOTSUPP) {
        return -crate::platform::translate_errno(e);
    }
    // SAFETY: Both are C strings.
    if unsafe { libc::renameat(dirfd, from.as_ptr(), dirfd, to.as_ptr()) } < 0 {
        -errno()
    } else {
        0
    }
}

/// Creates a file that must not exist yet, with `mode` before the umask, and returns a
/// descriptor open for writing. A symbolic link at `path` fails with `EEXIST`.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_create(path: *const JrtObjectHeader, mode: i32) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    let flags = libc::O_WRONLY | libc::O_CREAT | libc::O_EXCL | libc::O_CLOEXEC;
    // SAFETY: `path` is a C string.
    let fd = retry(|| unsafe { libc::open(path.as_ptr(), flags, mode as libc::c_uint) } as isize);
    if fd < 0 {
        -errno()
    } else {
        above_standard(fd as libc::c_int)
    }
}

/// Creates a symbolic link at `path` that stores `target`.
///
/// # Safety
/// `target` and `path` must be live NUL-terminated `byte[]` arrays.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_symlink(
    target: *const JrtObjectHeader,
    path: *const JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees live NUL-terminated arrays.
    let (target, path) = unsafe { (c_path(target), c_path(path)) };
    // SAFETY: Both are C strings.
    if unsafe { libc::symlink(target.as_ptr(), path.as_ptr()) } < 0 {
        -errno()
    } else {
        0
    }
}
#[cfg(any(target_os = "linux", windows))]
/// Copies the extended attributes of `from`, POSIX ACLs among them, as far as the target file
/// system and the caller's privileges allow.
fn copy_extended_attributes(from: i32, to: i32) {
    // The kernel limits a name list and a value to 64 KiB each (xattr(7)).
    let mut names = vec![0u8; 1 << 16];
    // SAFETY: `names` holds `names.len()` writable bytes.
    let n = unsafe { libc::flistxattr(from, names.as_mut_ptr().cast(), names.len()) };
    if n <= 0 {
        return;
    }
    let mut value = vec![0u8; 1 << 16];
    for name in names[..n as usize].split_inclusive(|&b| b == 0) {
        let name = CStr::from_bytes_with_nul(name).expect("the kernel ends each name with a NUL");
        // SAFETY: `name` is a C string and `value` holds `value.len()` writable bytes.
        let len =
            unsafe { libc::fgetxattr(from, name.as_ptr(), value.as_mut_ptr().cast(), value.len()) };
        if len >= 0 {
            // SAFETY: `name` is a C string and the first `len` bytes of `value` are filled.
            unsafe { libc::fsetxattr(to, name.as_ptr(), value.as_ptr().cast(), len as usize, 0) };
        }
    }
}

/// Creates an empty file or directory that only its owner can use, at a path that must not exist
/// yet. `granted[0]` receives the mode that creating it with `mode` gave, which the umask and the
/// parent's default ACL decide, for [`jrt_fs_copy_metadata`]. Returns a descriptor open for
/// writing for a file, and 0 for a directory.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]` and `granted` a live `long[]` with an element.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_create_private(
    path: *const JrtObjectHeader,
    mode: i32,
    directory: i32,
    granted: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let name = unsafe { c_path(path) };
    let fd = if directory != 0 {
        // SAFETY: `name` is a C string.
        if unsafe { libc::mkdir(name.as_ptr(), mode as libc::mode_t) } < 0 {
            return -errno();
        }
        0
    } else {
        // SAFETY: The caller guarantees `path`.
        let fd = unsafe { jrt_fs_create(path, mode) };
        if fd < 0 {
            return fd;
        }
        fd
    };
    let restricted = if directory != 0 {
        restrict_directory(name)
    } else {
        restrict(fd, 0o600)
    };
    match restricted {
        Ok(mode) => {
            // SAFETY: The caller guarantees the payload holds a `long`.
            unsafe {
                *((granted as *mut u8).add(ARRAY_PAYLOAD_OFFSET) as *mut i64) = i64::from(mode);
            }
            fd
        }
        Err(error) => {
            // SAFETY: `name` is a C string, and `fd` is the descriptor opened above.
            unsafe {
                if directory != 0 {
                    libc::rmdir(name.as_ptr());
                } else {
                    libc::close(fd);
                    crate::platform::unlink(name.as_ptr());
                }
            }
            -error
        }
    }
}

/// Gives the open file or directory `fd` the mode `to`, and returns the mode it had.
fn restrict(fd: i32, to: libc::mode_t) -> Result<libc::mode_t, i32> {
    // SAFETY: A zeroed `stat` is a valid value for `fstat` to overwrite.
    let mut before: libc::stat = unsafe { std::mem::zeroed() };
    // SAFETY: `before` is writable, and `fchmod` reads no memory.
    if unsafe { libc::fstat(fd, &mut before) != 0 || libc::fchmod(fd, to) != 0 } {
        return Err(errno());
    }
    Ok(before.st_mode & 0o7777)
}

/// [`restrict`] to 0700 for the directory `name`.
///
/// A umask can leave a new directory that its owner cannot open. Only its name reaches it then,
/// through `AT_SYMLINK_NOFOLLOW`, which needs glibc 2.32 and Linux 6.5 (chmod(2)).
fn restrict_directory(name: &CStr) -> Result<libc::mode_t, i32> {
    let flags = libc::O_RDONLY | libc::O_DIRECTORY | libc::O_NOFOLLOW | libc::O_CLOEXEC;
    // SAFETY: `name` is a C string.
    let fd = retry(|| unsafe { libc::open(name.as_ptr(), flags) } as isize) as i32;
    if fd >= 0 {
        let restricted = restrict(fd, 0o700);
        // SAFETY: `fd` was opened above.
        unsafe { libc::close(fd) };
        return restricted;
    }
    if host_errno() != libc::EACCES {
        return Err(errno());
    }
    // SAFETY: A zeroed `stat` is a valid value for `lstat` to overwrite.
    let mut before: libc::stat = unsafe { std::mem::zeroed() };
    // SAFETY: `name` is a C string and `before` is writable.
    let failed = unsafe {
        libc::lstat(name.as_ptr(), &mut before) != 0
            || libc::fchmodat(
                libc::AT_FDCWD,
                name.as_ptr(),
                0o700,
                libc::AT_SYMLINK_NOFOLLOW,
            ) != 0
    };
    if failed {
        return Err(errno());
    }
    Ok(before.st_mode & 0o7777)
}

/// Gives the open file or directory `to`, which [`jrt_fs_create_private`] made, the owner,
/// mode, extended attributes and times that `attributes` holds for the open `from`, as
/// [`jrt_fs_attributes`] wrote them. The calls and their order are the JVM's.
///
/// Where the owner and group can be set, `to` gets the source's mode. Where they cannot, it gets
/// the `granted` mode, which has no set-uid bit. A set-gid bit stays on a file the group may not
/// execute, as it does when the JVM writes such a file. An extended attribute that cannot be set,
/// which includes any on a file whose mode forbids writing, is left out.
///
/// # Safety
/// `attributes` must be a live `long[]` of length `ATTR_SLOTS` or more.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_copy_metadata(
    from: i32,
    to: i32,
    attributes: *mut JrtObjectHeader,
    granted: i32,
) -> i32 {
    // SAFETY: The caller guarantees the array.
    let attributes = unsafe { attribute_slots(attributes) };
    let user = attributes[ATTR_USER] as libc::uid_t;
    let group = attributes[ATTR_GROUP] as libc::gid_t;
    let source = attributes[ATTR_MODE] as libc::mode_t;
    #[cfg(target_os = "macos")]
    let clone = is_clone(from, to, attributes);
    // The mode may forbid every attribute, so these come while the copy is still private. Outside
    // a clone the JVM's copy of a read-only file loses the attributes, but the fork is contents.
    #[cfg(target_os = "macos")]
    if let Err(error) = copy_resource_fork(from, to) {
        return -error;
    }
    #[cfg(target_os = "macos")]
    if clone {
        copy_extended_attributes(from, to);
    }
    #[cfg(target_os = "macos")]
    let source = if clone { source & 0o1777 } else { source };
    // SAFETY: `fchown` reads no memory.
    let owned = unsafe { libc::fchown(to, user, group) } == 0;
    let mode = if owned {
        source
    } else {
        let mut mode = granted as libc::mode_t;
        if attributes[ATTR_KIND] == KIND_FILE && mode & libc::S_IXGRP == 0 {
            mode |= source & libc::S_ISGID;
        }
        mode
    };
    // The mode comes after the owner, because a change of owner clears the set-id bits.
    // SAFETY: `fchmod` reads no memory.
    if unsafe { libc::fchmod(to, mode) } < 0 {
        return -errno();
    }
    #[cfg(any(target_os = "linux", windows))]
    copy_extended_attributes(from, to);
    #[cfg(target_os = "macos")]
    if !clone {
        copy_extended_attributes(from, to);
    }
    let times = [
        libc::timespec {
            tv_sec: attributes[ATTR_ACCESSED_SECONDS],
            tv_nsec: attributes[ATTR_ACCESSED_NANOS],
        },
        libc::timespec {
            tv_sec: attributes[ATTR_MODIFIED_SECONDS],
            tv_nsec: attributes[ATTR_MODIFIED_NANOS],
        },
    ];
    // SAFETY: `times` holds the two entries `futimens` reads.
    if unsafe { libc::futimens(to, times.as_ptr()) } < 0 {
        return -errno();
    }
    #[cfg(target_os = "macos")]
    if clone {
        finish_clone(from, to);
    }
    0
}

/// Gives the symbolic link `path` the owner and group in `attributes`, as far as the caller may.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]` and `attributes` a live `long[]` of length
/// `ATTR_SLOTS` or more.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_copy_link_owner(
    path: *const JrtObjectHeader,
    attributes: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees both arrays.
    let (path, attributes) = unsafe { (c_path(path), attribute_slots(attributes)) };
    let user = attributes[ATTR_USER] as libc::uid_t;
    let group = attributes[ATTR_GROUP] as libc::gid_t;
    // SAFETY: `path` is a C string.
    unsafe { libc::lchown(path.as_ptr(), user, group) };
    0
}

/// Copies as much of `block` as fits into `buf` and returns the block's length.
///
/// # Safety
/// `buf` must be a live `byte[]`.
unsafe fn fill(buf: *mut JrtObjectHeader, block: &[u8]) -> i32 {
    // SAFETY: The caller guarantees a live array, so its header is readable.
    let capacity = unsafe { (*(buf as *const JrtArrayHeader)).length } as usize;
    // SAFETY: The payload holds `capacity` bytes, and `block` cannot overlap the GC heap.
    unsafe {
        ptr::copy_nonoverlapping(block.as_ptr(), element(buf, 0), block.len().min(capacity));
    }
    i32::try_from(block.len()).expect("a directory listing fits in a Java array")
}

/// The target of symbolic link `path`, as the link stores it. Returns the target's full length;
/// a caller whose array was too short calls again with a larger one.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]` and `buf` a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_readlink(
    path: *const JrtObjectHeader,
    buf: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // Neither system stores a link target longer than PATH_MAX.
    let mut target = vec![0u8; libc::PATH_MAX as usize];
    // SAFETY: `path` is a C string and `target` holds `target.len()` writable bytes.
    let n = unsafe { libc::readlink(path.as_ptr(), target.as_mut_ptr().cast(), target.len()) };
    if n < 0 {
        return -errno();
    }
    // SAFETY: The caller guarantees `buf` is a live `byte[]`.
    unsafe { fill(buf, &target[..n as usize]) }
}

/// The absolute path `path` names with every symbolic link resolved, as `realpath` returns it.
/// Returns the result's full length; a caller whose array was too short calls again with a
/// larger one.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]` and `buf` a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_realpath(
    path: *const JrtObjectHeader,
    buf: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // `realpath` writes at most PATH_MAX bytes, the terminator included.
    let mut resolved = [0u8; libc::PATH_MAX as usize];
    // SAFETY: `path` is a C string and `resolved` holds PATH_MAX writable bytes.
    if unsafe { libc::realpath(path.as_ptr(), resolved.as_mut_ptr().cast()) }.is_null() {
        return -errno();
    }
    let len = resolved
        .iter()
        .position(|&b| b == 0)
        .expect("realpath terminates its result");
    // SAFETY: The caller guarantees `buf` is a live `byte[]`.
    unsafe { fill(buf, &resolved[..len]) }
}

/// Sets the length of the file open as `fd` to `length`, as `ftruncate` does. Returns `0`.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_fs_truncate(fd: i32, length: i64) -> i32 {
    // SAFETY: `ftruncate` reads no memory.
    if unsafe { libc::ftruncate(fd, length) } < 0 {
        -errno()
    } else {
        0
    }
}

/// The names in directory `path` other than `.` and `..`, each followed by a NUL, in the order
/// the directory returns them. Returns the listing's full length; a caller whose array was
/// too short calls again with a larger one.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]` and `buf` a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_list(
    path: *const JrtObjectHeader,
    buf: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // SAFETY: `path` is a C string.
    let dir = unsafe { libc::opendir(path.as_ptr()) };
    if dir.is_null() {
        return -errno();
    }
    let mut block = Vec::new();
    let failure = loop {
        // SAFETY: Clearing errno tells end of directory from a failure, as readdir requires.
        unsafe { *crate::platform::errno_location() = 0 };
        // SAFETY: `dir` is an open directory stream.
        let entry = unsafe { libc::readdir(dir) };
        if entry.is_null() {
            let e = errno_or_zero();
            break e;
        }
        // SAFETY: `readdir` returned an entry whose name is NUL-terminated.
        let name = unsafe { CStr::from_ptr((*entry).d_name.as_ptr()) }.to_bytes();
        if name != b"." && name != b".." {
            block.extend_from_slice(name);
            block.push(0);
        }
    };
    // SAFETY: `dir` is open and closed once.
    unsafe { libc::closedir(dir) };
    if failure != 0 {
        return -failure;
    }
    // SAFETY: The caller guarantees `buf` is a live `byte[]`.
    unsafe { fill(buf, &block) }
}

/// Changes the mode of `path`. With `by_descriptor` 0 it calls `chmod`, which follows a final link.
/// Otherwise it opens the file, for reading and when that is refused for writing, and changes the
/// mode through the descriptor.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_chmod(
    path: *const JrtObjectHeader,
    mode: i32,
    by_descriptor: i32,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    if by_descriptor == 0 {
        // SAFETY: `path` is a C string.
        let rc = unsafe { libc::chmod(path.as_ptr(), mode as libc::mode_t) };
        return if rc < 0 { -errno() } else { 0 };
    }
    let open = |access: libc::c_int| {
        let flags = access | libc::O_CLOEXEC | libc::O_NONBLOCK | libc::O_NOCTTY;
        // SAFETY: `path` is a C string.
        retry(|| unsafe { libc::open(path.as_ptr(), flags) } as isize) as i32
    };
    let mut fd = open(libc::O_RDONLY);
    if fd < 0 && host_errno() == libc::EACCES {
        fd = open(libc::O_WRONLY);
    }
    if fd < 0 {
        return -errno();
    }
    // SAFETY: `fd` is open.
    let rc = unsafe { libc::fchmod(fd, mode as libc::mode_t) };
    let failure = errno();
    // SAFETY: `fd` is open and owned here.
    unsafe { libc::close(fd) };
    if rc < 0 { -failure } else { 0 }
}

/// Changes the owner and group of `path`; -1 leaves one as it is. A final symbolic link is
/// followed when `follow` is nonzero.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_chown(
    path: *const JrtObjectHeader,
    user: i32,
    group: i32,
    follow: i32,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // SAFETY: `path` is a C string; `-1` as an unsigned id is the call's "no change".
    let rc = unsafe {
        if follow != 0 {
            libc::chown(path.as_ptr(), user as libc::uid_t, group as libc::gid_t)
        } else {
            libc::lchown(path.as_ptr(), user as libc::uid_t, group as libc::gid_t)
        }
    };
    if rc < 0 { -errno() } else { 0 }
}

/// Times flags for `jrt_fs_set_times`.
const TIMES_NOFOLLOW: i32 = 1;
const TIMES_MODIFIED: i32 = 2;
const TIMES_ACCESSED: i32 = 4;

/// Sets the modification and access times of `path` from `times`, which holds the modified
/// seconds and nanoseconds, then the accessed ones. Only the times `flags` names change.
///
/// The file is opened first, as for any other change of attributes, so a file the caller may not
/// open cannot be changed. With `TIMES_NOFOLLOW` a link is not followed, and the link itself is
/// changed. A nanosecond field below zero, which the kernel refuses, is retried as the epoch.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]` and `times` a live `long[]` of length 4.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_set_times(
    path: *const JrtObjectHeader,
    flags: i32,
    times: *const JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    // SAFETY: The caller guarantees four `long` elements.
    let given = unsafe { &*((times as *const u8).add(ARRAY_PAYLOAD_OFFSET) as *const [i64; 4]) };
    let stamp = |wanted: bool, seconds: i64, nanos: i64| libc::timespec {
        tv_sec: if wanted { seconds } else { 0 },
        tv_nsec: if wanted { nanos } else { libc::UTIME_OMIT },
    };
    let mut spec = [
        stamp(flags & TIMES_ACCESSED != 0, given[2], given[3]),
        stamp(flags & TIMES_MODIFIED != 0, given[0], given[1]),
    ];
    let nofollow = flags & TIMES_NOFOLLOW != 0;
    let mut open_flags = libc::O_RDONLY | libc::O_CLOEXEC | libc::O_NONBLOCK | libc::O_NOCTTY;
    if nofollow {
        open_flags |= libc::O_NOFOLLOW;
    }
    // SAFETY: `path` is a C string.
    let fd = retry(|| unsafe { libc::open(path.as_ptr(), open_flags) } as isize) as i32;
    if fd < 0 && !(nofollow && host_errno() == libc::ELOOP) {
        return -errno();
    }
    let apply = |spec: &[libc::timespec; 2]| {
        // SAFETY: `spec` holds two timespecs, `fd` is open or -1 with a path to use, and `path` is
        // a C string.
        unsafe {
            if fd >= 0 {
                libc::futimens(fd, spec.as_ptr())
            } else {
                libc::utimensat(
                    libc::AT_FDCWD,
                    path.as_ptr(),
                    spec.as_ptr(),
                    libc::AT_SYMLINK_NOFOLLOW,
                )
            }
        }
    };
    let mut rc = apply(&spec);
    if rc < 0 && host_errno() == libc::EINVAL {
        let mut changed = false;
        for stamp in &mut spec {
            if stamp.tv_nsec < 0 {
                *stamp = libc::timespec {
                    tv_sec: 0,
                    tv_nsec: 0,
                };
                changed = true;
            }
        }
        if changed {
            rc = apply(&spec);
        }
    }
    let failure = errno();
    if fd >= 0 {
        // SAFETY: `fd` is open and owned here.
        unsafe { libc::close(fd) };
    }
    if rc < 0 { -failure } else { 0 }
}

/// Makes a hard link `link` to `existing`, without following a final symbolic link.
///
/// # Safety
/// `existing` and `link` must be live NUL-terminated `byte[]` arrays.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_link(
    existing: *const JrtObjectHeader,
    link: *const JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees live NUL-terminated arrays.
    let (existing, link) = unsafe { (c_path(existing), c_path(link)) };
    // SAFETY: Both are C strings.
    if unsafe { libc::link(existing.as_ptr(), link.as_ptr()) } < 0 {
        -errno()
    } else {
        0
    }
}

/// The name of user `id`, or of group `id` when `group` is nonzero, written into `buf`. Returns
/// the name's length, which a caller whose array was too short asks again with a larger one, or -1
/// when no such user or group exists.
///
/// # Safety
/// `buf` must be a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_principal_name(
    group: i32,
    id: i32,
    buf: *mut JrtObjectHeader,
) -> i32 {
    let mut scratch = vec![0u8; 1024];
    loop {
        let mut found: *mut libc::c_char = ptr::null_mut();
        let rc = if group != 0 {
            let mut entry = std::mem::MaybeUninit::<libc::group>::zeroed();
            let mut result: *mut libc::group = ptr::null_mut();
            // SAFETY: Every pointer is to writable memory of the size given.
            let rc = unsafe {
                libc::getgrgid_r(
                    id as libc::gid_t,
                    entry.as_mut_ptr(),
                    scratch.as_mut_ptr().cast(),
                    scratch.len(),
                    &mut result,
                )
            };
            if rc == 0 && !result.is_null() {
                // SAFETY: A successful lookup filled `entry`.
                found = unsafe { entry.assume_init() }.gr_name;
            }
            rc
        } else {
            let mut entry = std::mem::MaybeUninit::<libc::passwd>::zeroed();
            let mut result: *mut libc::passwd = ptr::null_mut();
            // SAFETY: Every pointer is to writable memory of the size given.
            let rc = unsafe {
                libc::getpwuid_r(
                    id as libc::uid_t,
                    entry.as_mut_ptr(),
                    scratch.as_mut_ptr().cast(),
                    scratch.len(),
                    &mut result,
                )
            };
            if rc == 0 && !result.is_null() {
                // SAFETY: A successful lookup filled `entry`.
                found = unsafe { entry.assume_init() }.pw_name;
            }
            rc
        };
        if rc == libc::ERANGE {
            scratch.resize(scratch.len() * 2, 0);
            continue;
        }
        if found.is_null() {
            return -1;
        }
        // SAFETY: The name is a NUL-terminated string inside `scratch`.
        let name = unsafe { CStr::from_ptr(found) }.to_bytes();
        // SAFETY: The caller guarantees `buf`.
        return unsafe { fill(buf, name) };
    }
}

fn errno_or_zero() -> i32 {
    crate::platform::translate_errno(std::io::Error::last_os_error().raw_os_error().unwrap_or(0))
}

/// The C library's message for `errno`, as the JVM prints it. Returns the message's length.
///
/// # Safety
/// `buf` must be a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_strerror(errno: i32, buf: *mut JrtObjectHeader) -> i32 {
    // SAFETY: `strerror` returns a NUL-terminated string that stays valid until the next call;
    // only one thread runs Java code, and the bytes are copied before returning.
    let message = unsafe { CStr::from_ptr(java_strerror(errno)) }.to_bytes();
    // SAFETY: The caller guarantees `buf` is a live `byte[]`.
    unsafe { fill(buf, message) }
}

/// Writes what `jrt_fs_attributes` writes for the file open as `fd`, which may be a descriptor
/// from [`jrt_fs_open_path`].
///
/// # Safety
/// `out` must be a live `long[]` of length `ATTR_SLOTS` or more.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_descriptor_attributes(fd: i32, out: *mut JrtObjectHeader) -> i32 {
    // SAFETY: The caller guarantees `out`.
    let out = unsafe { attribute_slots(out) };
    read_attributes(fd, c"", crate::platform::EMPTY_PATH, out)
}

/// Opens the file or folder at `path` itself, a symbolic link too, without reading it
/// (`O_PATH`). The descriptor keeps the file's inode number from being given to another file.
///
/// # Safety
/// `path` must be a live NUL-terminated `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_open_path(path: *const JrtObjectHeader) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let path = unsafe { c_path(path) };
    let flags = crate::platform::OPEN_PATH_FLAGS;
    // SAFETY: `path` is a C string.
    let fd = retry(|| unsafe { libc::open(path.as_ptr(), flags) } as isize);
    if fd < 0 {
        -errno()
    } else {
        above_standard(fd as libc::c_int)
    }
}

/// Runs `call` with a descriptor for the folder at `folder`, so that a name inside it is reached
/// by a path no longer than the name.
///
/// # Safety
/// `folder` must be a live NUL-terminated `byte[]`.
unsafe fn in_folder(folder: *const JrtObjectHeader, call: impl FnOnce(libc::c_int) -> i32) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let folder = unsafe { c_path(folder) };
    let flags = crate::platform::OPEN_FOLDER_FLAGS;
    // SAFETY: `folder` is a C string.
    let dirfd = retry(|| unsafe { libc::open(folder.as_ptr(), flags) } as isize);
    if dirfd < 0 {
        return -errno();
    }
    let rc = call(dirfd as libc::c_int);
    // SAFETY: `dirfd` is open and nothing else closes it.
    unsafe { libc::close(dirfd as libc::c_int) };
    rc
}

/// Renames `from` to `to`, two names in `folder`, and fails with `EEXIST` when `to` exists.
///
/// # Safety
/// All three must be live NUL-terminated `byte[]` arrays.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_rename_in(
    folder: *const JrtObjectHeader,
    from: *const JrtObjectHeader,
    to: *const JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees live NUL-terminated arrays.
    let (from, to) = unsafe { (c_path(from), c_path(to)) };
    // SAFETY: The caller guarantees `folder`.
    unsafe { in_folder(folder, |dirfd| rename_noreplace(dirfd, from, to)) }
}

/// Writes what `jrt_fs_attributes` writes for the entry `name` in `folder`, itself and not what a
/// link there points to.
///
/// # Safety
/// `folder` and `name` must be live NUL-terminated `byte[]` arrays and `out` a live `long[]` of
/// length `ATTR_SLOTS` or more.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_attributes_in(
    folder: *const JrtObjectHeader,
    name: *const JrtObjectHeader,
    out: *mut JrtObjectHeader,
) -> i32 {
    // SAFETY: The caller guarantees live NUL-terminated arrays and `out`.
    let (name, out) = unsafe { (c_path(name), attribute_slots(out)) };
    // SAFETY: The caller guarantees `folder`.
    unsafe {
        in_folder(folder, |dirfd| {
            read_attributes(dirfd, name, libc::AT_SYMLINK_NOFOLLOW, out)
        })
    }
}

/// Removes the entry `name` in `folder`: a folder when `directory` is nonzero, any other file
/// otherwise.
///
/// # Safety
/// `folder` and `name` must be live NUL-terminated `byte[]` arrays.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_remove_in(
    folder: *const JrtObjectHeader,
    name: *const JrtObjectHeader,
    directory: i32,
) -> i32 {
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let name = unsafe { c_path(name) };
    let flags = if directory != 0 {
        libc::AT_REMOVEDIR
    } else {
        0
    };
    // SAFETY: The caller guarantees `folder`; `name` is a C string.
    unsafe {
        in_folder(folder, |dirfd| {
            if crate::platform::unlinkat(dirfd, name.as_ptr(), flags) < 0 {
                -errno()
            } else {
                0
            }
        })
    }
}

/// The target of the symbolic link that `fd` holds open with `OPEN_PATH_FLAGS`, as the link
/// stores it, with the call and the full length returned as for [`jrt_fs_readlink`]. Reads the
/// link the descriptor holds, whatever the name it was opened by now means.
///
/// # Safety
/// `buf` must be a live `byte[]`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_descriptor_readlink(fd: i32, buf: *mut JrtObjectHeader) -> i32 {
    // Neither system stores a link target longer than PATH_MAX.
    let mut target = vec![0u8; libc::PATH_MAX as usize];
    // SAFETY: `target` holds `target.len()` writable bytes.
    let n =
        unsafe { crate::platform::read_open_link(fd, target.as_mut_ptr().cast(), target.len()) };
    if n < 0 {
        return -errno();
    }
    // SAFETY: The caller guarantees `buf` is a live `byte[]`.
    unsafe { fill(buf, &target[..n as usize]) }
}

/// [`jrt_fs_open`] for a program that can register a hook: a signal that lands at any
/// instruction before the call still ends a wait for a FIFO or a terminal
/// ([`shutdown::call_interruptibly`]).
///
/// The flags and the refusal of a folder are a copy of [`jrt_fs_open`]'s, because sharing them
/// changes the bytes of programs that have no hook. A test compares the two.
///
/// # Safety
/// As for [`jrt_fs_open`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_open_hooked(path: *const JrtObjectHeader, flags: i32) -> i32 {
    // Creating or truncating changes the file, so a read-only open must never ask for either.
    assert!(
        flags & (OPEN_WRITE | OPEN_APPEND) != 0
            || flags & (OPEN_CREATE | OPEN_CREATE_NEW | OPEN_TRUNCATE) == 0,
        "jrt_fs_open_hooked: create or truncate without write access (flags {flags:#x})"
    );
    let mut os = match (
        flags & OPEN_READ != 0,
        flags & (OPEN_WRITE | OPEN_APPEND) != 0,
    ) {
        (true, true) => libc::O_RDWR,
        (false, true) => libc::O_WRONLY,
        _ => libc::O_RDONLY,
    } | libc::O_CLOEXEC;
    if flags & OPEN_APPEND != 0 {
        os |= libc::O_APPEND;
    }
    if flags & OPEN_CREATE_NEW != 0 {
        os |= libc::O_CREAT | libc::O_EXCL;
    } else if flags & OPEN_CREATE != 0 {
        os |= libc::O_CREAT;
    }
    if flags & OPEN_TRUNCATE != 0 {
        os |= libc::O_TRUNC;
    }
    for (bit, os_flag) in [
        (OPEN_SYNC, libc::O_SYNC),
        (OPEN_DSYNC, libc::O_DSYNC),
        (OPEN_NOFOLLOW, libc::O_NOFOLLOW),
    ] {
        if flags & bit != 0 {
            os |= os_flag;
        }
    }
    // SAFETY: The caller guarantees a live NUL-terminated array.
    let name = unsafe { c_path(path) };

    let root = path.cast_mut();
    let look = || shutdown::before_open(name, root);
    // SAFETY: `name` is a C string; the mode applies only when the call creates the file.
    let open = || unsafe { libc::open(name.as_ptr(), os, 0o666 as libc::c_uint) };
    let fd = match shutdown::call_interruptibly(look, open) {
        Ok(fd) => above_standard(fd),
        Err(error) => return -crate::platform::translate_errno(error),
    };
    if fd < 0 {
        return fd;
    }
    if flags & OPEN_REJECT_DIRECTORY != 0 {
        let mut st = std::mem::MaybeUninit::<libc::stat>::uninit();
        // SAFETY: `fd` is open and `st` is writable.
        let rc = unsafe { libc::fstat(fd, st.as_mut_ptr()) };
        // SAFETY: `fstat` filled `st` when it returned 0.
        let failure = if rc < 0 {
            Some(errno())
        } else if unsafe { st.assume_init() }.st_mode & libc::S_IFMT == libc::S_IFDIR {
            Some(libc::EISDIR)
        } else {
            None
        };
        if let Some(e) = failure {
            // SAFETY: `fd` is open and owned here.
            unsafe { libc::close(fd) };
            return -e;
        }
    }
    fd
}

/// [`jrt_fs_write`] for a program with a shutdown runner, whose write can be interrupted so that
/// a hook runs ([`crate::waits::write_hooked`]). It opens with its base's guard, and the rest is a
/// copy, as for [`crate::stdio::jrt_fd_write_hooked`].
///
/// # Safety
/// As for [`jrt_fs_write`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_fs_write_hooked(
    fd: i32,
    buf: *const JrtObjectHeader,
    off: i32,
    len: i32,
) -> i32 {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_fs_write);
    // SAFETY: The caller checked the range.
    let mut data = unsafe { (buf as *const u8).add(ARRAY_PAYLOAD_OFFSET + off as usize) };
    let _transfer = shutdown::Transfer::begin(fd);
    let mut left = len as usize;
    while left > 0 {
        // SAFETY: `data` points to `left` readable bytes.
        let n = retry(|| unsafe { crate::waits::write_hooked(fd, data, left) });
        if n < 0 {
            return -errno();
        }
        // SAFETY: `write_hooked` consumed `n <= left` bytes.
        data = unsafe { data.add(n as usize) };
        left -= n as usize;
    }
    0
}

/// Fills `out` with what `fstatat` reports about `path`, relative to `dirfd` as `flags` say, or
/// about `dirfd` itself with `EMPTY_PATH`. Neither call opens the file, so its own mode does not
/// matter.
#[cfg(target_os = "macos")]
fn read_attributes(
    dirfd: libc::c_int,
    path: &CStr,
    flags: libc::c_int,
    out: &mut [i64; ATTR_SLOTS],
) -> i32 {
    let itself = flags & crate::platform::EMPTY_PATH != 0;
    let mut st = std::mem::MaybeUninit::<libc::stat>::uninit();
    // SAFETY: `path` is a C string and `st` is writable.
    let rc = unsafe {
        if itself {
            libc::fstat(dirfd, st.as_mut_ptr())
        } else {
            libc::fstatat(dirfd, path.as_ptr(), st.as_mut_ptr(), flags)
        }
    };
    if rc < 0 {
        return -errno();
    }
    // SAFETY: The call filled `st` when it returned 0.
    let st = unsafe { st.assume_init() };
    out[ATTR_KIND] = kind_of(st.st_mode);
    out[ATTR_SIZE] = st.st_size;
    out[ATTR_DEVICE] = i64::from(st.st_dev);
    out[ATTR_INODE] = st.st_ino as i64;
    out[ATTR_MODE] = i64::from(st.st_mode & 0o7777);
    out[ATTR_TYPE] = i64::from(st.st_mode & libc::S_IFMT);
    out[ATTR_USER] = i64::from(st.st_uid);
    out[ATTR_GROUP] = i64::from(st.st_gid);
    out[ATTR_MODIFIED_SECONDS] = st.st_mtime;
    out[ATTR_MODIFIED_NANOS] = st.st_mtime_nsec;
    out[ATTR_ACCESSED_SECONDS] = st.st_atime;
    out[ATTR_ACCESSED_NANOS] = st.st_atime_nsec;
    out[ATTR_CHANGED_SECONDS] = st.st_ctime;
    out[ATTR_CHANGED_NANOS] = st.st_ctime_nsec;
    out[ATTR_LINKS] = i64::from(st.st_nlink);
    out[ATTR_RDEV] = i64::from(st.st_rdev);
    // The JVM reports whole seconds, and the start of 1970 where the file system keeps no such
    // time, as in `/dev`. `stat` gives one there too.
    let kept = keeps_birth_time(dirfd, path, flags, itself);
    out[ATTR_HAS_BIRTH] = 1;
    out[ATTR_BIRTH_SECONDS] = if kept { st.st_birthtime } else { 0 };
    out[ATTR_BIRTH_NANOS] = 0;
    0
}

/// Whether the file system keeps a creation time for the file that [`read_attributes`] reads.
#[cfg(target_os = "macos")]
fn keeps_birth_time(dirfd: libc::c_int, path: &CStr, flags: libc::c_int, itself: bool) -> bool {
    /// What `getattrlist` writes for the two attributes asked for, packed to 4 bytes.
    #[repr(C, packed(4))]
    struct Answer {
        length: u32,
        returned: libc::attribute_set_t,
        created: libc::timespec,
    }
    // SAFETY: Both hold only integers, for which zero is a value.
    let (mut wanted, mut answer): (libc::attrlist, Answer) = unsafe { std::mem::zeroed() };
    wanted.bitmapcount = libc::ATTR_BIT_MAP_COUNT;
    wanted.commonattr = libc::ATTR_CMN_RETURNED_ATTRS | libc::ATTR_CMN_CRTIME;
    let options = if flags & libc::AT_SYMLINK_NOFOLLOW != 0 {
        libc::FSOPT_NOFOLLOW
    } else {
        0
    };
    let (list, buffer, size) = (
        (&raw mut wanted).cast(),
        (&raw mut answer).cast(),
        size_of::<Answer>(),
    );
    // SAFETY: `path` is a C string, `wanted` is a filled list and `answer` has `size` bytes.
    let rc = unsafe {
        if itself {
            libc::fgetattrlist(dirfd, list, buffer, size, options)
        } else {
            libc::getattrlistat(dirfd, path.as_ptr(), list, buffer, size, options.into())
        }
    };
    let returned = answer.returned;
    rc == 0 && returned.commonattr & libc::ATTR_CMN_CRTIME != 0
}

/// As on Linux. ExFAT and FAT are the file systems that cannot refuse to replace.
#[cfg(target_os = "macos")]
fn rename_noreplace(dirfd: libc::c_int, from: &CStr, to: &CStr) -> i32 {
    // SAFETY: Both paths are NUL-terminated strings and dirfd names the directory.
    let rc =
        unsafe { libc::renameatx_np(dirfd, from.as_ptr(), dirfd, to.as_ptr(), libc::RENAME_EXCL) };
    if rc == 0 {
        return 0;
    }
    if host_errno() != libc::ENOTSUP {
        return -errno();
    }
    // SAFETY: Both are C strings.
    if unsafe { libc::renameat(dirfd, from.as_ptr(), dirfd, to.as_ptr()) } < 0 {
        -errno()
    } else {
        0
    }
}

/// A part of a file's contents that macOS keeps as an extended attribute.
#[cfg(target_os = "macos")]
const RESOURCE_FORK: &CStr = c"com.apple.ResourceFork";

/// Copies the extended attributes of `from` as far as the target file system and the caller's
/// privileges allow. The access control list is not among them, as in a copy the JVM makes, and
/// [`copy_resource_fork`] copies the resource fork.
#[cfg(target_os = "macos")]
fn copy_extended_attributes(from: i32, to: i32) {
    // SAFETY: A null list of no length asks for the size.
    let size = unsafe { libc::flistxattr(from, std::ptr::null_mut(), 0, 0) };
    if size <= 0 {
        return;
    }
    let mut names = vec![0_u8; size as usize];
    // SAFETY: `names` holds that many writable bytes.
    let n = unsafe { libc::flistxattr(from, names.as_mut_ptr().cast(), names.len(), 0) };
    let mut value = Vec::new();
    for name in names[..n.max(0) as usize].split_inclusive(|&b| b == 0) {
        let name = CStr::from_bytes_with_nul(name).expect("the kernel ends each name with a NUL");
        if name == RESOURCE_FORK {
            continue;
        }
        let name = name.as_ptr();
        // SAFETY: `name` is a C string, and a null value of no length asks for the size.
        let size = unsafe { libc::fgetxattr(from, name, std::ptr::null_mut(), 0, 0, 0) };
        if size < 0 {
            continue;
        }
        value.resize(size as usize, 0_u8);
        // SAFETY: `name` is a C string and `value` holds `value.len()` writable bytes.
        let len =
            unsafe { libc::fgetxattr(from, name, value.as_mut_ptr().cast(), value.len(), 0, 0) };
        if len >= 0 {
            // SAFETY: `name` is a C string and the first `len` bytes of `value` are filled.
            unsafe { libc::fsetxattr(to, name, value.as_ptr().cast(), len as usize, 0, 0) };
        }
    }
}

/// Copies the resource fork, if `from` has one. A fork that does not arrive whole is an error,
/// because a move deletes its source afterwards. It is asked for by name, so that a list of
/// attributes that cannot be read does not pass for a file without a fork.
///
/// It can be as large as a file and goes in parts. No other attribute takes a position.
#[cfg(target_os = "macos")]
fn copy_resource_fork(from: i32, to: i32) -> Result<(), i32> {
    let name = RESOURCE_FORK.as_ptr();
    let mut part = vec![0_u8; 1 << 20];
    let mut at = 0_u32;
    loop {
        // SAFETY: `name` is a C string and `part` holds `part.len()` writable bytes.
        let n = unsafe { libc::fgetxattr(from, name, part.as_mut_ptr().cast(), part.len(), at, 0) };
        if n < 0 {
            let none = at == 0 && matches!(host_errno(), libc::ENOATTR | libc::ENOTSUP);
            return if none { Ok(()) } else { Err(errno()) };
        }
        if n == 0 {
            return Ok(());
        }
        // SAFETY: `name` is a C string and the first `n` bytes of `part` are filled.
        if unsafe { libc::fsetxattr(to, name, part.as_ptr().cast(), n as usize, at, 0) } < 0 {
            return Err(errno());
        }
        at = at.checked_add(n as u32).ok_or(libc::EFBIG)?;
        // A full HFS+ volume reports success for a part it did not store. The size shows that only
        // until a later part is stored, which leaves a hole before it.
        // SAFETY: `name` is a C string, and a null value of no length asks for the size.
        let stored = unsafe { libc::fgetxattr(to, name, std::ptr::null_mut(), 0, 0, 0) };
        if i64::from(at) != stored as i64 {
            return Err(libc::ENOSPC);
        }
    }
}

/// Whether the JVM's copy of the file `from` to `to` is a clone, which macOS makes within an APFS
/// volume. A clone keeps more than another copy: the attributes of a file nobody may write, the
/// flags and the creation time. It loses the set-id bits.
#[cfg(target_os = "macos")]
fn is_clone(from: i32, to: i32, attributes: &[i64; ATTR_SLOTS]) -> bool {
    let volume = |fd| {
        let mut stat = std::mem::MaybeUninit::<libc::statfs>::uninit();
        // SAFETY: `stat` is writable.
        if unsafe { libc::fstatfs(fd, stat.as_mut_ptr()) } < 0 {
            return None;
        }
        // SAFETY: `fstatfs` succeeded and initialized the structure.
        let stat = unsafe { stat.assume_init() };
        // SAFETY: The kernel ends the type's name with a NUL.
        let apfs = unsafe { CStr::from_ptr(stat.f_fstypename.as_ptr()) } == c"apfs";
        // SAFETY: A zeroed `stat` is a valid value for `fstat` to overwrite.
        let mut file: libc::stat = unsafe { std::mem::zeroed() };
        // SAFETY: `file` is writable.
        let read = unsafe { libc::fstat(fd, &mut file) } == 0;
        (apfs && read).then_some(file.st_dev)
    };
    attributes[ATTR_KIND] == KIND_FILE && volume(from).is_some_and(|v| volume(to) == Some(v))
}

/// Gives `to` the flags and the creation time of `from`, as far as the caller may. This comes last,
/// because an older modification time moves the creation time back.
///
/// The flags that lock a file are left out: a locked file cannot be renamed, and a copy that
/// replaces a file is renamed after this.
#[cfg(target_os = "macos")]
fn finish_clone(from: i32, to: i32) {
    // SAFETY: A zeroed `stat` is a valid value for `fstat` to overwrite.
    let mut source: libc::stat = unsafe { std::mem::zeroed() };
    // SAFETY: `source` is writable.
    if unsafe { libc::fstat(from, &mut source) } < 0 {
        return;
    }
    let mut created = libc::timespec {
        tv_sec: source.st_birthtime,
        tv_nsec: source.st_birthtime_nsec,
    };
    // SAFETY: The list holds only integers, for which zero is a value.
    let mut wanted: libc::attrlist = unsafe { std::mem::zeroed() };
    wanted.bitmapcount = libc::ATTR_BIT_MAP_COUNT;
    wanted.commonattr = libc::ATTR_CMN_CRTIME;
    let flags = source.st_flags & (libc::UF_NODUMP | libc::UF_OPAQUE | libc::UF_HIDDEN);
    // SAFETY: `wanted` is a filled list, and `created` holds the one attribute it names.
    unsafe {
        libc::fsetattrlist(
            to,
            (&raw mut wanted).cast(),
            (&raw mut created).cast(),
            size_of::<libc::timespec>(),
            0,
        );
        if flags != 0 {
            libc::fchflags(to, flags);
        }
    }
}

/// The last call's error number as Java code knows it. Compare [`host_errno`] with `libc`'s
/// constants.
#[inline]
fn errno() -> i32 {
    crate::platform::translate_errno(host_errno())
}

/// `strerror(3)` of a number as Java code knows it.
///
/// # Safety
/// As `strerror(3)`: the message holds until the next call.
#[inline]
unsafe fn java_strerror(errno: i32) -> *mut libc::c_char {
    // SAFETY: `strerror` takes any number.
    unsafe { libc::strerror(crate::platform::translate_errno(errno)) }
}

#[cfg(test)]
mod tests {
    use std::{
        fs,
        os::unix::fs::{MetadataExt, symlink},
        path::{Path, PathBuf},
    };

    use super::*;

    /// A NUL-terminated `byte[]` as compiled code passes a path, in words for its alignment.
    fn java_path(path: &Path) -> Vec<u64> {
        let mut bytes = path.as_os_str().as_encoded_bytes().to_vec();
        bytes.push(0);
        let mut words = vec![0_u64; (ARRAY_PAYLOAD_OFFSET + bytes.len()).div_ceil(8)];
        let start = words.as_mut_ptr().cast::<u8>();
        // SAFETY: The words hold a header and the payload, and are aligned for the header.
        unsafe {
            let header = start.cast::<JrtArrayHeader>();
            std::ptr::addr_of_mut!((*header).length)
                .write(i32::try_from(bytes.len()).expect("a short path"));
            std::ptr::copy_nonoverlapping(
                bytes.as_ptr(),
                start.add(ARRAY_PAYLOAD_OFFSET),
                bytes.len(),
            );
        }
        words
    }

    /// One of each thing a path can name, and a name for none.
    fn files(folder: &Path) {
        fs::create_dir(folder).expect("a fresh folder");
        fs::write(folder.join("file"), b"abc").expect("a file");
        fs::create_dir(folder.join("folder")).expect("a folder");
        symlink("file", folder.join("link")).expect("a link");
        symlink("nowhere", folder.join("dangling")).expect("a dangling link");
    }

    /// What [`read_attributes`] stores, or its error.
    fn attributes(dirfd: i32, path: &Path, flags: i32) -> Result<[i64; ATTR_SLOTS], i32> {
        let path = std::ffi::CString::new(path.as_os_str().as_encoded_bytes()).expect("no NUL");
        let mut out = [0; ATTR_SLOTS];
        match read_attributes(dirfd, &path, flags, &mut out) {
            0 => Ok(out),
            error => Err(-error),
        }
    }

    /// A file's attributes do not depend on whether this user can open it, or on opening it.
    #[test]
    #[cfg_attr(miri, ignore = "Miri has no such files")]
    fn attributes_are_read_without_opening_the_file() {
        use std::os::unix::{fs::PermissionsExt, net::UnixListener};

        // A socket's name has room for about 100 bytes.
        let base = PathBuf::from(format!("/tmp/brolga-attr-{}", std::process::id()));
        files(&base);
        let _listener = UnixListener::bind(base.join("socket")).expect("a socket");
        let fifo = std::ffi::CString::new(base.join("fifo").as_os_str().as_encoded_bytes())
            .expect("no NUL in the name");
        // SAFETY: `fifo` is a C string.
        assert_eq!(unsafe { libc::mkfifo(fifo.as_ptr(), 0o600) }, 0, "a FIFO");
        fs::set_permissions(base.join("file"), fs::Permissions::from_mode(0o0)).expect("mode 000");

        for name in ["file", "folder", "link", "dangling", "socket", "fifo"] {
            let real = fs::symlink_metadata(base.join(name)).expect("its metadata");
            let got = attributes(libc::AT_FDCWD, &base.join(name), libc::AT_SYMLINK_NOFOLLOW)
                .unwrap_or_else(|error| panic!("{name}: error {error}"));
            assert_eq!(got[ATTR_SIZE], real.len() as i64, "size of {name}");
            assert_eq!(got[ATTR_INODE], real.ino() as i64, "inode of {name}");
            assert_eq!(got[ATTR_MODIFIED_SECONDS], real.mtime(), "time of {name}");
            assert_eq!(
                got[ATTR_MODIFIED_NANOS],
                real.mtime_nsec(),
                "time of {name}"
            );
        }

        // Nobody writes to the FIFO, and the JVM on macOS waits for a writer here.
        let mut times = vec![0_u64; ARRAY_PAYLOAD_OFFSET.div_ceil(8) + 4];
        times[ARRAY_PAYLOAD_OFFSET.div_ceil(8)] = 1_500_000_000;
        let path = java_path(&base.join("fifo"));
        // SAFETY: `path` is a live NUL-terminated `byte[]`, and `times` has room for four longs.
        let rc = unsafe {
            jrt_fs_set_times(path.as_ptr().cast(), TIMES_MODIFIED, times.as_ptr().cast())
        };
        assert_eq!(rc, 0, "the FIFO's time is set");
        let fifo = fs::symlink_metadata(base.join("fifo")).expect("its metadata");
        assert_eq!(fifo.mtime(), 1_500_000_000);

        // An empty name is no file, and the open folder is read when no name is given.
        let folder = fs::File::open(&base).expect("the folder opens");
        let fd = std::os::fd::AsRawFd::as_raw_fd(&folder);
        let empty = attributes(fd, Path::new(""), 0);
        assert_eq!(empty.expect_err("an empty name"), libc::ENOENT);
        let open = attributes(fd, Path::new(""), crate::platform::EMPTY_PATH)
            .expect("the open folder reads");
        let real = folder.metadata().expect("its metadata");
        assert_eq!(open[ATTR_INODE], real.ino() as i64);
        fs::remove_dir_all(&base).expect("the folder goes");
    }

    /// The JVM's copy within an APFS volume is a clone. The temporary folder is on one.
    #[cfg(target_os = "macos")]
    #[test]
    fn a_copy_within_a_volume_keeps_what_a_clone_keeps() {
        use std::os::{darwin::fs::MetadataExt as _, fd::AsRawFd, unix::fs::PermissionsExt};

        let base = std::env::temp_dir().join(format!("brolga-clone-{}", std::process::id()));
        files(&base);
        let from = fs::File::open(base.join("file")).expect("the source opens");
        // Longer than one part, so that a second one has to land at its place.
        let fork: Vec<u8> = (0..(1_u32 << 20) + 5).map(|i| (i % 251) as u8).collect();
        let fork_name = c"com.apple.ResourceFork";
        for (name, value) in [(c"org.example.note", &b"kept"[..]), (fork_name, &fork)] {
            // SAFETY: `name` is a C string and `value` holds `value.len()` bytes.
            let rc = unsafe {
                libc::fsetxattr(
                    from.as_raw_fd(),
                    name.as_ptr(),
                    value.as_ptr().cast(),
                    value.len(),
                    0,
                    0,
                )
            };
            assert_eq!(rc, 0, "{name:?} is set");
        }
        from.set_permissions(fs::Permissions::from_mode(0o4444))
            .expect("a read-only source");
        // SAFETY: `fchflags` reads no memory.
        let rc = unsafe { libc::fchflags(from.as_raw_fd(), libc::UF_HIDDEN | libc::UF_IMMUTABLE) };
        assert_eq!(rc, 0, "the flags are set");

        let to = fs::File::create_new(base.join("copy")).expect("the copy is made");
        let mut words = vec![0_u64; ARRAY_PAYLOAD_OFFSET.div_ceil(8) + ATTR_SLOTS];
        let array: *mut JrtObjectHeader = words.as_mut_ptr().cast();
        // SAFETY: The words hold a header and the slots, and both descriptors are open.
        let rc = unsafe {
            read_attributes(
                from.as_raw_fd(),
                c"",
                crate::platform::EMPTY_PATH,
                attribute_slots(array),
            );
            jrt_fs_copy_metadata(from.as_raw_fd(), to.as_raw_fd(), array, 0o444)
        };
        assert_eq!(rc, 0, "the attributes are copied");

        let (old, new) = (
            from.metadata().expect("metadata"),
            to.metadata().expect("metadata"),
        );
        // SAFETY: `fchflags` reads no memory.
        unsafe { libc::fchflags(from.as_raw_fd(), 0) };
        let mut arrived = vec![0_u8; fork.len() + 1];
        // SAFETY: The name is a C string and `arrived` holds that many writable bytes.
        let n = unsafe {
            let room = arrived.as_mut_ptr().cast();
            libc::fgetxattr(
                to.as_raw_fd(),
                fork_name.as_ptr(),
                room,
                arrived.len(),
                0,
                0,
            )
        };
        fs::remove_dir_all(&base).expect("the folder goes");
        assert_eq!(new.mode() & 0o7777, 0o444, "a clone has no set-user-ID bit");
        assert_eq!(
            new.st_flags(),
            libc::UF_HIDDEN,
            "a locking flag is left to the caller"
        );
        assert_eq!(
            (
                new.st_birthtime(),
                new.st_birthtime_nsec(),
                new.mtime(),
                new.mtime_nsec()
            ),
            (
                old.st_birthtime(),
                old.st_birthtime_nsec(),
                old.mtime(),
                old.mtime_nsec()
            )
        );
        assert_eq!(usize::try_from(n).expect("the fork reads"), fork.len());
        assert!(arrived[..fork.len()] == fork[..], "the whole fork arrives");
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri has no such files")]
    fn a_held_link_reads_as_the_link_it_was() {
        let base = std::env::temp_dir().join(format!("brolga-held-{}", std::process::id()));
        files(&base);
        let name = std::ffi::CString::new(base.join("dangling").as_os_str().as_encoded_bytes())
            .expect("no NUL in the name");
        // SAFETY: `name` is a C string.
        let fd = unsafe { libc::open(name.as_ptr(), crate::platform::OPEN_PATH_FLAGS) };
        assert!(fd >= 0, "the link opens");
        fs::remove_file(base.join("dangling")).expect("the link goes");
        symlink("another", base.join("dangling")).expect("another link");
        let mut text = [0_u8; 32];
        // SAFETY: `text` holds that many writable bytes.
        let n =
            unsafe { crate::platform::read_open_link(fd, text.as_mut_ptr().cast(), text.len()) };
        // SAFETY: `fd` is open and owned here.
        unsafe { libc::close(fd) };
        fs::remove_dir_all(&base).expect("the folder goes");
        assert_eq!(
            &text[..usize::try_from(n).expect("the link reads")],
            b"nowhere"
        );
    }

    /// The descriptor's flags or the error of an open, and what is in the folder afterwards.
    type Outcome = (Result<(i32, i32), i32>, Vec<(PathBuf, u32, u64)>);

    fn outcome(
        open: unsafe extern "C" fn(*const JrtObjectHeader, i32) -> i32,
        folder: &Path,
        name: &str,
        flags: i32,
    ) -> Outcome {
        files(folder);
        let path = java_path(&folder.join(name));
        // SAFETY: `path` is a live NUL-terminated `byte[]`.
        let fd = unsafe { open(path.as_ptr().cast(), flags) };
        let opened = if fd < 0 {
            Err(-fd)
        } else {
            // SAFETY: `fd` is open and owned here.
            unsafe {
                let both = (
                    libc::fcntl(fd, libc::F_GETFL),
                    libc::fcntl(fd, libc::F_GETFD),
                );
                libc::close(fd);
                Ok(both)
            }
        };
        let mut left: Vec<_> = fs::read_dir(folder)
            .expect("the folder reads")
            .map(|entry| {
                let path = entry.expect("an entry reads").path();
                let meta = fs::symlink_metadata(&path).expect("its metadata");
                let name = path.strip_prefix(folder).expect("in the folder").to_owned();
                (name, meta.mode(), meta.len())
            })
            .collect();
        left.sort();
        fs::remove_dir_all(folder).expect("the folder goes");
        (opened, left)
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri has no such files")]
    fn the_open_of_a_hook_program_does_what_the_plain_open_does() {
        let _guard = crate::gc::TEST_LOCK
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        crate::reset_runtime();
        let base = std::env::temp_dir().join(format!("brolga-open-{}", std::process::id()));
        fs::create_dir_all(&base).expect("a folder for the test");
        let folder = base.join("case");
        let creates = OPEN_CREATE | OPEN_CREATE_NEW | OPEN_TRUNCATE;
        let mut compared = 0;
        for flags in 0..OPEN_NOFOLLOW * 2 {
            // The plain open refuses these with a panic.
            if flags & (OPEN_WRITE | OPEN_APPEND) == 0 && flags & creates != 0 {
                continue;
            }
            for name in ["file", "folder", "link", "dangling", "missing"] {
                assert_eq!(
                    outcome(jrt_fs_open_hooked, &folder, name, flags),
                    outcome(jrt_fs_open, &folder, name, flags),
                    "{name} with flags {flags:#x}"
                );
                compared += 1;
            }
        }
        fs::remove_dir(&base).expect("the folder is empty");
        // 1024 sets of flags, less those that create or truncate and cannot write.
        assert_eq!(compared, (1024 - 224) * 5);
    }

    #[test]
    #[cfg(any(target_os = "linux", windows))]
    #[cfg_attr(miri, ignore = "Miri has no O_NOFOLLOW")]
    fn a_hook_programs_failed_open_reports_javas_error_number() {
        let _guard = crate::gc::TEST_LOCK
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        crate::reset_runtime();
        let base = std::env::temp_dir().join(format!("brolga-open-errno-{}", std::process::id()));
        fs::create_dir_all(&base).expect("a folder for the test");
        let folder = base.join("case");
        // As on macOS, the system's number for this failure is not the one Java knows.
        crate::platform::test_errnos::PAIRS.set(&[(libc::ELOOP, 62)]);
        let plain = outcome(jrt_fs_open, &folder, "link", OPEN_NOFOLLOW);
        let hooked = outcome(jrt_fs_open_hooked, &folder, "link", OPEN_NOFOLLOW);
        crate::platform::test_errnos::PAIRS.set(&[]);
        fs::remove_dir(&base).expect("the folder is empty");
        assert_eq!(plain.0, Err(62));
        assert_eq!(hooked, plain);
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri does not support host directory streams")]
    fn closed_directory_handles_are_not_reused_or_retained() {
        reset_directories();
        let path = java_path(Path::new("."));
        let mut last = 0;
        for _ in 0..1_000 {
            // SAFETY: `java_path` makes a live NUL-terminated byte array.
            let handle = unsafe { jrt_fs_open_directory(path.as_ptr().cast()) };
            assert!(handle > last);
            assert_eq!(DIRECTORIES.with(|table| table.borrow().entries.len()), 1);
            jrt_fs_close_directory(handle);
            assert!(with_directory(handle, |_| ()).is_none());
            assert_eq!(DIRECTORIES.with(|table| table.borrow().entries.len()), 0);
            last = handle;
        }
        reset_directories();
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri does not support host directory streams")]
    fn runtime_reset_closes_an_open_directory_on_a_test_thread() {
        std::thread::spawn(|| {
            reset_directories();
            let path = java_path(Path::new("."));
            // SAFETY: `java_path` makes a live NUL-terminated byte array.
            let handle = unsafe { jrt_fs_open_directory(path.as_ptr().cast()) };
            assert!(handle > 0);
            assert!(with_directory(handle, |_| ()).is_some());
            reset_directories();
            assert!(with_directory(handle, |_| ()).is_none());
        })
        .join()
        .expect("the directory test thread finishes");
    }
}
