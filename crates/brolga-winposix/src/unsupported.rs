//! What Windows has no equivalent for, or none yet: owners and groups, links, POSIX timers,
//! terminal settings and resource limits. Each call fails as POSIX says it may.

use std::ptr;

use libc::{c_char, c_int, c_void, size_t, ssize_t, time_t};

use crate::{c_long, timespec};

use crate::{
    errno::fail,
    gid_t, mode_t, rlim_t,
    time::{clockid_t, timer_t},
    uid_t,
};

pub const RLIMIT_STACK: c_int = 3;
pub const RLIMIT_NOFILE: c_int = 7;
pub const RLIMIT_AS: c_int = 9;
pub const RLIM_INFINITY: rlim_t = !0;

pub const UTIME_NOW: c_long = (1 << 30) - 1;
pub const UTIME_OMIT: c_long = (1 << 30) - 2;

pub const CODESET: c_int = 14;

pub const ECHO: u32 = 0o10;
pub const TCSANOW: c_int = 0;

pub const SIGEV_SIGNAL: c_int = 0;

#[repr(C)]
#[derive(Clone, Copy)]
pub struct rlimit {
    pub rlim_cur: rlim_t,
    pub rlim_max: rlim_t,
}

#[repr(C)]
pub struct passwd {
    pub pw_name: *mut c_char,
    pub pw_passwd: *mut c_char,
    pub pw_uid: uid_t,
    pub pw_gid: gid_t,
    pub pw_gecos: *mut c_char,
    pub pw_dir: *mut c_char,
    pub pw_shell: *mut c_char,
}

#[repr(C)]
pub struct group {
    pub gr_name: *mut c_char,
    pub gr_passwd: *mut c_char,
    pub gr_gid: gid_t,
    pub gr_mem: *mut *mut c_char,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct termios {
    pub c_iflag: u32,
    pub c_oflag: u32,
    pub c_cflag: u32,
    pub c_lflag: u32,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct itimerspec {
    pub it_interval: timespec,
    pub it_value: timespec,
}

#[repr(C)]
pub struct sigevent {
    pub sigev_notify: c_int,
    pub sigev_signo: c_int,
    pub sigev_value: *mut c_void,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct tm {
    pub tm_sec: c_int,
    pub tm_min: c_int,
    pub tm_hour: c_int,
    pub tm_mday: c_int,
    pub tm_mon: c_int,
    pub tm_year: c_int,
    pub tm_wday: c_int,
    pub tm_yday: c_int,
    pub tm_isdst: c_int,
    pub tm_gmtoff: i64,
    pub tm_zone: *const c_char,
}

unsafe extern "C" {
    fn _localtime64_s(out: *mut libc::tm, time: *const i64) -> c_int;
    fn _mkgmtime64(time: *mut libc::tm) -> i64;
    fn _getmaxstdio() -> c_int;
    fn _setmaxstdio(count: c_int) -> c_int;
}

/// The local time of `time`, with its offset from UTC.
pub unsafe fn localtime_r(time: *const time_t, out: *mut tm) -> *mut tm {
    // SAFETY: A zeroed `tm` is valid, and the C runtime fills and reads this call's own.
    unsafe {
        let mut local: libc::tm = std::mem::zeroed();
        if _localtime64_s(&mut local, time) != 0 {
            return ptr::null_mut();
        }
        let mut as_utc = local;
        let offset = _mkgmtime64(&mut as_utc) - *time;
        *out = tm {
            tm_sec: local.tm_sec,
            tm_min: local.tm_min,
            tm_hour: local.tm_hour,
            tm_mday: local.tm_mday,
            tm_mon: local.tm_mon,
            tm_year: local.tm_year,
            tm_wday: local.tm_wday,
            tm_yday: local.tm_yday,
            tm_isdst: local.tm_isdst,
            tm_gmtoff: offset,
            tm_zone: ptr::null(),
        };
        out
    }
}

/// The limit on open descriptors is the C runtime's. No other limit exists.
pub unsafe fn getrlimit(resource: c_int, out: *mut rlimit) -> c_int {
    let limit = match resource {
        RLIMIT_NOFILE => rlimit {
            // SAFETY: Reads the C runtime's limit.
            rlim_cur: unsafe { _getmaxstdio() } as rlim_t,
            rlim_max: 8192,
        },
        _ => rlimit {
            rlim_cur: RLIM_INFINITY,
            rlim_max: RLIM_INFINITY,
        },
    };
    // SAFETY: The caller's record.
    unsafe { *out = limit };
    0
}

pub unsafe fn setrlimit(resource: c_int, limit: *const rlimit) -> c_int {
    if resource != RLIMIT_NOFILE {
        return fail(crate::EPERM);
    }
    // SAFETY: The caller's record.
    let wanted = unsafe { (*limit).rlim_cur };
    let Ok(wanted) = c_int::try_from(wanted) else {
        return fail(crate::EINVAL);
    };
    // SAFETY: The C runtime checks the count.
    if unsafe { _setmaxstdio(wanted) } < 0 {
        return fail(crate::EPERM);
    }
    0
}

/// Windows has no numeric user id. Every process reports the same one.
pub unsafe fn getuid() -> uid_t {
    0
}

pub unsafe fn geteuid() -> uid_t {
    0
}

pub unsafe fn getgid() -> gid_t {
    0
}

pub unsafe fn getegid() -> gid_t {
    0
}

/// No user database is read: the result is null with no error, as for an unknown id.
pub unsafe fn getpwuid_r(
    _uid: uid_t,
    _entry: *mut passwd,
    _buffer: *mut c_char,
    _length: size_t,
    result: *mut *mut passwd,
) -> c_int {
    // SAFETY: The caller's out-pointer.
    unsafe { *result = ptr::null_mut() };
    0
}

pub unsafe fn getgrgid_r(
    _gid: gid_t,
    _entry: *mut group,
    _buffer: *mut c_char,
    _length: size_t,
    result: *mut *mut group,
) -> c_int {
    // SAFETY: The caller's out-pointer.
    unsafe { *result = ptr::null_mut() };
    0
}

/// The codeset is reported as UTF-8, whatever the console's code page is.
pub unsafe fn nl_langinfo(item: c_int) -> *mut c_char {
    let text: &'static [u8] = if item == CODESET { b"UTF-8\0" } else { b"\0" };
    text.as_ptr().cast_mut().cast()
}

pub unsafe fn chown(_path: *const c_char, _owner: uid_t, _group: gid_t) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn lchown(_path: *const c_char, _owner: uid_t, _group: gid_t) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn fchown(_fd: c_int, _owner: uid_t, _group: gid_t) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn fchmod(_fd: c_int, _mode: mode_t) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn futimens(_fd: c_int, _times: *const timespec) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn utimensat(
    _folder: c_int,
    _path: *const c_char,
    _times: *const timespec,
    _flags: c_int,
) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn symlink(_target: *const c_char, _path: *const c_char) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn readlink(_path: *const c_char, _buffer: *mut c_char, _length: size_t) -> ssize_t {
    fail::<i8>(crate::ENOSYS) as ssize_t
}

pub unsafe fn readlinkat(
    _folder: c_int,
    _path: *const c_char,
    _buffer: *mut c_char,
    _length: size_t,
) -> ssize_t {
    fail::<i8>(crate::ENOSYS) as ssize_t
}

pub unsafe fn realpath(_path: *const c_char, _resolved: *mut c_char) -> *mut c_char {
    fail::<i8>(crate::ENOSYS);
    ptr::null_mut()
}

pub unsafe fn tcgetattr(_fd: c_int, _settings: *mut termios) -> c_int {
    fail(crate::ENOTTY)
}

pub unsafe fn tcsetattr(_fd: c_int, _when: c_int, _settings: *const termios) -> c_int {
    fail(crate::ENOTTY)
}

/// No timer raises a signal here, so none is made, as when a resource limit refuses one.
pub unsafe fn timer_create(
    _clock: clockid_t,
    _event: *mut sigevent,
    _timer: *mut timer_t,
) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn timer_settime(
    _timer: timer_t,
    _flags: c_int,
    _new: *const itimerspec,
    _old: *mut itimerspec,
) -> c_int {
    fail(crate::EINVAL)
}

pub unsafe fn timer_gettime(_timer: timer_t, _left: *mut itimerspec) -> c_int {
    fail(crate::EINVAL)
}
