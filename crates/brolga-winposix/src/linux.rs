//! Calls that Linux adds to POSIX and the runtime's Linux code makes: `statx`, `renameat2`,
//! `getrandom`, the auxiliary vector, processor affinity and the thread's stack bounds.

use std::{mem, ptr};

use libc::{c_char, c_int, c_uint, c_void, size_t, ssize_t};
use windows_sys::Win32::{
    Storage::FileSystem::{GetDiskFreeSpaceExW, MoveFileExW},
    System::Threading::{GetCurrentProcess, GetCurrentThreadStackLimits, GetProcessAffinityMask},
};

use crate::{
    errno::{fail, fail_win32},
    file::stat,
    paths::{fstatat, wide_path_at},
    pid_t, pthread_t,
    threads::pthread_attr_t,
};

pub const AT_STATX_SYNC_AS_STAT: c_int = 0;
pub const STATX_BASIC_STATS: c_uint = 0x7ff;
pub const STATX_BTIME: c_uint = 0x800;
pub const RENAME_NOREPLACE: c_uint = 1;
pub const AT_SECURE: u64 = 23;
pub const AT_EXECFN: u64 = 31;

#[repr(C)]
#[derive(Clone, Copy)]
pub struct statx_timestamp {
    pub tv_sec: i64,
    pub tv_nsec: u32,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct statx {
    pub stx_mask: u32,
    pub stx_blksize: u32,
    pub stx_attributes: u64,
    pub stx_nlink: u32,
    pub stx_uid: u32,
    pub stx_gid: u32,
    pub stx_mode: u16,
    pub stx_ino: u64,
    pub stx_size: u64,
    pub stx_blocks: u64,
    pub stx_atime: statx_timestamp,
    pub stx_btime: statx_timestamp,
    pub stx_ctime: statx_timestamp,
    pub stx_mtime: statx_timestamp,
    pub stx_rdev_major: u32,
    pub stx_rdev_minor: u32,
    pub stx_dev_major: u32,
    pub stx_dev_minor: u32,
}

pub unsafe fn statx(
    folder: c_int,
    path: *const c_char,
    flags: c_int,
    _mask: c_uint,
    out: *mut statx,
) -> c_int {
    // SAFETY: A zeroed `stat` is valid, and the path and the record are the caller's.
    unsafe {
        let mut found: stat = mem::zeroed();
        if fstatat(folder, path, &mut found, flags) != 0 {
            return -1;
        }
        let time = |tv_sec, nanos: i64| statx_timestamp {
            tv_sec,
            tv_nsec: nanos as u32,
        };
        *out = statx {
            stx_mask: STATX_BASIC_STATS | STATX_BTIME,
            stx_blksize: found.st_blksize as u32,
            stx_attributes: 0,
            stx_nlink: found.st_nlink as u32,
            stx_uid: found.st_uid,
            stx_gid: found.st_gid,
            stx_mode: found.st_mode as u16,
            stx_ino: found.st_ino,
            stx_size: found.st_size as u64,
            stx_blocks: found.st_blocks as u64,
            stx_atime: time(found.st_atime, found.st_atime_nsec),
            stx_btime: time(found.st_birthtime, found.st_birthtime_nsec),
            stx_ctime: time(found.st_ctime, found.st_ctime_nsec),
            stx_mtime: time(found.st_mtime, found.st_mtime_nsec),
            stx_rdev_major: 0,
            stx_rdev_minor: 0,
            stx_dev_major: 0,
            stx_dev_minor: found.st_dev as u32,
        };
    }
    0
}

pub const fn makedev(major: c_uint, minor: c_uint) -> u64 {
    (major as u64) << 32 | minor as u64
}

/// A rename that fails with `EEXIST` when the new name is taken.
pub unsafe fn renameat2(
    old_folder: c_int,
    old: *const c_char,
    new_folder: c_int,
    new: *const c_char,
    flags: c_uint,
) -> c_int {
    if flags != RENAME_NOREPLACE {
        return fail(crate::EINVAL);
    }
    // SAFETY: The caller's paths.
    let (old, new) = unsafe {
        match (wide_path_at(old_folder, old), wide_path_at(new_folder, new)) {
            (Ok(old), Ok(new)) => (old, new),
            (Err(error), _) | (_, Err(error)) => return fail(error),
        }
    };
    // SAFETY: Both paths end in a zero. With no flag the move refuses an existing name.
    if unsafe { MoveFileExW(old.as_ptr(), new.as_ptr(), 0) } == 0 {
        return fail_win32();
    }
    0
}

pub unsafe fn flistxattr(_fd: c_int, _names: *mut c_char, _length: size_t) -> ssize_t {
    fail::<i8>(crate::ENOTSUP) as ssize_t
}

pub unsafe fn fgetxattr(
    _fd: c_int,
    _name: *const c_char,
    _value: *mut c_void,
    _length: size_t,
) -> ssize_t {
    fail::<i8>(crate::ENOTSUP) as ssize_t
}

pub unsafe fn fsetxattr(
    _fd: c_int,
    _name: *const c_char,
    _value: *const c_void,
    _length: size_t,
    _flags: c_int,
) -> c_int {
    fail(crate::ENOTSUP)
}

#[link(name = "advapi32")]
unsafe extern "system" {
    /// `RtlGenRandom`.
    fn SystemFunction036(buffer: *mut c_void, length: u32) -> u8;
}

pub unsafe fn getrandom(buffer: *mut c_void, length: size_t, _flags: c_uint) -> ssize_t {
    let part = u32::try_from(length).unwrap_or(u32::MAX);
    // SAFETY: The caller's buffer, of at least `part` bytes.
    if unsafe { SystemFunction036(buffer, part) } == 0 {
        return fail::<i8>(crate::EIO) as ssize_t;
    }
    part as ssize_t
}

/// The auxiliary vector has no Windows form. No process here runs with privileges its user
/// lacks in the sense of `AT_SECURE`, and the program's name is given as an empty string.
pub unsafe fn getauxval(kind: u64) -> u64 {
    match kind {
        AT_EXECFN => c"".as_ptr() as u64,
        _ => 0,
    }
}

/// The calling thread's id, which equals the process's id on no thread: Windows names no
/// first thread.
pub unsafe fn gettid() -> pid_t {
    // SAFETY: Reads the calling thread's id.
    unsafe { windows_sys::Win32::System::Threading::GetCurrentThreadId() as pid_t }
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct cpu_set_t {
    bits: u64,
}

pub unsafe fn sched_getaffinity(_pid: pid_t, _size: size_t, set: *mut cpu_set_t) -> c_int {
    let (mut process, mut system) = (0usize, 0usize);
    // SAFETY: Reads this process's mask into this call's own values.
    if unsafe { GetProcessAffinityMask(GetCurrentProcess(), &mut process, &mut system) } == 0 {
        return fail_win32();
    }
    // SAFETY: The caller's set.
    unsafe { (*set).bits = process as u64 };
    0
}

#[allow(non_snake_case, reason = "glibc's name")]
pub unsafe fn CPU_COUNT(set: &cpu_set_t) -> c_int {
    set.bits.count_ones() as c_int
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct statvfs {
    pub f_bsize: u64,
    pub f_frsize: u64,
    pub f_blocks: u64,
    pub f_bfree: u64,
    pub f_bavail: u64,
}

pub unsafe fn statvfs(path: *const c_char, out: *mut statvfs) -> c_int {
    const BLOCK: u64 = 4096;
    // SAFETY: The caller's path.
    let path = match unsafe { wide_path_at(crate::AT_FDCWD, path) } {
        Ok(path) => path,
        Err(error) => return fail(error),
    };
    let (mut available, mut total, mut free) = (0u64, 0u64, 0u64);
    // SAFETY: `path` ends in a zero, and the three counts are this call's own.
    if unsafe { GetDiskFreeSpaceExW(path.as_ptr(), &mut available, &mut total, &mut free) } == 0 {
        return fail_win32();
    }
    // SAFETY: The caller's record.
    unsafe {
        *out = statvfs {
            f_bsize: BLOCK,
            f_frsize: BLOCK,
            f_blocks: total / BLOCK,
            f_bfree: free / BLOCK,
            f_bavail: available / BLOCK,
        };
    }
    0
}

/// The calling thread's stack, which is the only thread this answers for.
pub unsafe fn pthread_getattr_np(_thread: pthread_t, attributes: *mut pthread_attr_t) -> c_int {
    let (mut low, mut high) = (0usize, 0usize);
    // SAFETY: Reads the calling thread's bounds into this call's own values.
    unsafe { GetCurrentThreadStackLimits(&mut low, &mut high) };
    // SAFETY: The caller's record.
    unsafe {
        (*attributes).stack_low = low;
        (*attributes).stack_size = high - low;
    }
    0
}

pub unsafe fn pthread_attr_getstack(
    attributes: *const pthread_attr_t,
    low: *mut *mut c_void,
    size: *mut size_t,
) -> c_int {
    // SAFETY: The caller's record and out-pointers.
    unsafe {
        *low = ptr::with_exposed_provenance_mut((*attributes).stack_low);
        *size = (*attributes).stack_size;
    }
    0
}

pub unsafe fn pthread_attr_destroy(_attributes: *mut pthread_attr_t) -> c_int {
    0
}

const NAME: usize = 65;

#[repr(C)]
pub struct utsname {
    pub sysname: [c_char; NAME],
    pub nodename: [c_char; NAME],
    pub release: [c_char; NAME],
    pub version: [c_char; NAME],
    pub machine: [c_char; NAME],
}

#[repr(C)]
struct VersionInfo {
    size: u32,
    major: u32,
    minor: u32,
    build: u32,
    platform: u32,
    service_pack: [u16; 128],
}

#[link(name = "ntdll")]
unsafe extern "system" {
    fn RtlGetVersion(info: *mut VersionInfo) -> i32;
}

/// The system's name and version as a JVM gives them in `os.name` and `os.version`: Windows 11
/// reports version 10.0, and is told from Windows 10 by its build number.
pub unsafe fn uname(out: *mut utsname) -> c_int {
    // SAFETY: A zeroed record with its size set is what the call asks for.
    let info = unsafe {
        let mut info: VersionInfo = mem::zeroed();
        info.size = mem::size_of::<VersionInfo>() as u32;
        RtlGetVersion(&mut info);
        info
    };
    let name = match (info.major, info.build) {
        (10, build) if build >= 22000 => "Windows 11".to_string(),
        (major, _) => format!("Windows {major}"),
    };
    let release = format!("{}.{}", info.major, info.minor);
    let put = |to: &mut [c_char; NAME], text: &str| {
        for (to, from) in to.iter_mut().zip(text.bytes().take(NAME - 1).chain([0])) {
            *to = from as c_char;
        }
    };
    // SAFETY: The caller's record.
    unsafe {
        *out = mem::zeroed();
        put(&mut (*out).sysname, &name);
        put(&mut (*out).release, &release);
        put(&mut (*out).version, &info.build.to_string());
        put(&mut (*out).machine, "x86_64");
    }
    0
}
