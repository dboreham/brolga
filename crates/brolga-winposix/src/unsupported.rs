//! What Windows has no equivalent for, or none yet: owners and groups, links, POSIX timers,
//! terminal settings and resource limits. Each call fails as POSIX says it may.

use std::ptr;

use libc::{c_char, c_int, c_void, size_t, time_t};
use windows_sys::Win32::{
    Foundation::{CloseHandle, HANDLE},
    Security::TOKEN_QUERY,
    System::{
        Threading::{GetCurrentProcess, OpenProcessToken},
        WindowsProgramming::GetUserNameW,
    },
    UI::Shell::GetUserProfileDirectoryW,
};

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
    fn _getmaxstdio() -> c_int;
    fn _setmaxstdio(count: c_int) -> c_int;
}

/// The local time at `time`, with its offset from UTC, from the system's own zone rules
/// (`SystemTimeToTzSpecificLocalTimeEx`), which take times before 1970 and apply the rules of
/// the year asked about as far back as Windows records them. Whether daylight time holds is
/// not reported.
pub unsafe fn localtime_r(time: *const time_t, out: *mut tm) -> *mut tm {
    use windows_sys::Win32::{
        Foundation::{FILETIME, SYSTEMTIME},
        System::Time::{
            FileTimeToSystemTime, SystemTimeToFileTime, SystemTimeToTzSpecificLocalTimeEx,
        },
    };
    /// 100 ns units in a second, and seconds from 1601 to 1970.
    const TICKS: i64 = 10_000_000;
    const TO_1970: i64 = 11_644_473_600;
    const DAYS_BEFORE: [i32; 12] = [0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334];

    // SAFETY: The caller's valid pointer.
    let seconds = unsafe { *time };
    let Some(ticks) = seconds
        .checked_add(TO_1970)
        .and_then(|s| s.checked_mul(TICKS))
        .filter(|&t| t >= 0)
    else {
        return ptr::null_mut();
    };
    let utc_file = FILETIME {
        dwLowDateTime: ticks as u32,
        dwHighDateTime: (ticks >> 32) as u32,
    };
    // SAFETY: Zeroed values of these plain structs are valid, and each call reads and writes
    // this call's own.
    let (local, local_file) = unsafe {
        let mut utc: SYSTEMTIME = std::mem::zeroed();
        let mut local: SYSTEMTIME = std::mem::zeroed();
        let mut local_file: FILETIME = std::mem::zeroed();
        if FileTimeToSystemTime(&utc_file, &mut utc) == 0
            || SystemTimeToTzSpecificLocalTimeEx(ptr::null(), &utc, &mut local) == 0
            || SystemTimeToFileTime(&local, &mut local_file) == 0
        {
            return ptr::null_mut();
        }
        (local, local_file)
    };
    let local_ticks =
        (i64::from(local_file.dwHighDateTime) << 32) | i64::from(local_file.dwLowDateTime);
    let year = i32::from(local.wYear);
    let month = i32::from(local.wMonth) - 1;
    let leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0);
    let value = tm {
        tm_sec: i32::from(local.wSecond),
        tm_min: i32::from(local.wMinute),
        tm_hour: i32::from(local.wHour),
        tm_mday: i32::from(local.wDay),
        tm_mon: month,
        tm_year: year - 1900,
        tm_wday: i32::from(local.wDayOfWeek),
        tm_yday: DAYS_BEFORE[month as usize] + i32::from(local.wDay) - 1
            + i32::from(leap && month > 1),
        tm_isdst: -1,
        tm_gmtoff: (local_ticks - ticks).div_euclid(TICKS),
        tm_zone: ptr::null(),
    };
    // SAFETY: The caller's valid pointer.
    unsafe { *out = value };
    out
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

/// The name of the user the process runs as, as Windows gives it.
fn account_name() -> Option<String> {
    // The longest user name (`UNLEN`) and its end.
    let mut name = [0u16; 257];
    let mut length = name.len() as u32;
    // SAFETY: `name` has room for `length` units, and the call writes the count it used.
    if unsafe { GetUserNameW(name.as_mut_ptr(), &mut length) } == 0 {
        return None;
    }
    // The count includes the end.
    String::from_utf16(&name[..(length as usize).saturating_sub(1)]).ok()
}

/// The profile folder of the user the process runs as, in Windows's own form.
fn profile_folder() -> Option<String> {
    let mut token: HANDLE = ptr::null_mut();
    // SAFETY: The process's own handle, and an out-pointer of this call.
    if unsafe { OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut token) } == 0 {
        return None;
    }
    // The longest path in this form (`MAX_PATH`).
    let mut folder = [0u16; 260];
    let mut length = folder.len() as u32;
    // SAFETY: `token` is open, and `folder` has room for `length` units.
    let found = unsafe { GetUserProfileDirectoryW(token, folder.as_mut_ptr(), &mut length) };
    // SAFETY: `token` is this call's own and is not used again.
    unsafe { CloseHandle(token) };
    if found == 0 {
        return None;
    }
    // The count includes the end.
    String::from_utf16(&folder[..(length as usize).saturating_sub(1)]).ok()
}

/// No user database is read: every id is the one user the process runs as. The name is
/// `USERNAME` when the environment has one, as on the JVM, and otherwise the account's. The
/// home folder is the account's profile folder whatever the environment says, as a program sees
/// that folder ([`crate::posix_path`]). The result is null with no error, as for an unknown id,
/// when Windows gives neither.
pub unsafe fn getpwuid_r(
    _uid: uid_t,
    entry: *mut passwd,
    buffer: *mut c_char,
    length: size_t,
    result: *mut *mut passwd,
) -> c_int {
    // SAFETY: The caller's out-pointer.
    unsafe { *result = ptr::null_mut() };
    let named = std::env::var("USERNAME")
        .ok()
        .filter(|name| !name.is_empty());
    let (Some(user), Some(home)) = (named.or_else(account_name), profile_folder()) else {
        return 0;
    };
    let home = crate::posix_path(&home);
    if user.len() + home.len() + 3 > length {
        return crate::ERANGE;
    }
    // SAFETY: The buffer has room for both strings, their ends and one empty string, as just
    // checked, and the entry is the caller's to fill.
    unsafe {
        let name = buffer;
        ptr::copy_nonoverlapping(user.as_ptr(), name.cast(), user.len());
        *name.add(user.len()) = 0;
        let folder = name.add(user.len() + 1);
        ptr::copy_nonoverlapping(home.as_ptr(), folder.cast(), home.len());
        *folder.add(home.len()) = 0;
        let empty = folder.add(home.len() + 1);
        *empty = 0;
        *entry = passwd {
            pw_name: name,
            pw_passwd: empty,
            pw_uid: 0,
            pw_gid: 0,
            pw_gecos: empty,
            pw_dir: folder,
            pw_shell: empty,
        };
        *result = entry;
    }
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

pub unsafe fn fchownat(
    _folder: c_int,
    _path: *const c_char,
    _owner: uid_t,
    _group: gid_t,
    _flags: c_int,
) -> c_int {
    fail(crate::ENOSYS)
}

pub unsafe fn fchmod(_fd: c_int, _mode: mode_t) -> c_int {
    fail(crate::ENOSYS)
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
