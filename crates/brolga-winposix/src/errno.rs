//! `errno`, which is the C runtime's.

use libc::c_int;

// Linux's numbers. The C runtime's agree with them up to 34, and this crate reports no error
// of the C runtime's above that.
pub const EPERM: c_int = 1;
pub const ENOENT: c_int = 2;
pub const ESRCH: c_int = 3;
pub const EINTR: c_int = 4;
pub const EIO: c_int = 5;
pub const ENXIO: c_int = 6;
pub const E2BIG: c_int = 7;
pub const ENOEXEC: c_int = 8;
pub const EBADF: c_int = 9;
pub const ECHILD: c_int = 10;
pub const EAGAIN: c_int = 11;
pub const EWOULDBLOCK: c_int = EAGAIN;
pub const ENOMEM: c_int = 12;
pub const EACCES: c_int = 13;
pub const EFAULT: c_int = 14;
pub const EBUSY: c_int = 16;
pub const EEXIST: c_int = 17;
pub const EXDEV: c_int = 18;
pub const ENODEV: c_int = 19;
pub const ENOTDIR: c_int = 20;
pub const EISDIR: c_int = 21;
pub const EINVAL: c_int = 22;
pub const ENFILE: c_int = 23;
pub const EMFILE: c_int = 24;
pub const ENOTTY: c_int = 25;
pub const EFBIG: c_int = 27;
pub const ENOSPC: c_int = 28;
pub const ESPIPE: c_int = 29;
pub const EROFS: c_int = 30;
pub const EMLINK: c_int = 31;
pub const EPIPE: c_int = 32;
pub const EDOM: c_int = 33;
pub const ERANGE: c_int = 34;
pub const EDEADLK: c_int = 35;
pub const ENAMETOOLONG: c_int = 36;
pub const ENOLCK: c_int = 37;
pub const ENOSYS: c_int = 38;
pub const ENOTEMPTY: c_int = 39;
pub const ELOOP: c_int = 40;
pub const ENODATA: c_int = 61;
pub const EOVERFLOW: c_int = 75;
pub const EILSEQ: c_int = 84;
pub const ENOTSUP: c_int = 95;
pub const EOPNOTSUPP: c_int = 95;
pub const ETIMEDOUT: c_int = 110;

unsafe extern "C" {
    fn _errno() -> *mut c_int;
}

/// Where the calling thread's `errno` is, under the name glibc gives it.
pub unsafe fn __errno_location() -> *mut c_int {
    // SAFETY: The C runtime returns the thread's own cell.
    unsafe { _errno() }
}

pub(crate) fn set_errno(value: c_int) {
    // SAFETY: The cell is the calling thread's.
    unsafe { *_errno() = value };
}

/// Fails a call with `error`.
pub(crate) fn fail<T: From<i8>>(error: c_int) -> T {
    set_errno(error);
    T::from(-1)
}

/// Sets `errno` from the calling thread's last Win32 error, and returns -1.
pub(crate) fn fail_win32<T: From<i8>>() -> T {
    // SAFETY: Reads the thread's last error.
    let code = unsafe { windows_sys::Win32::Foundation::GetLastError() };
    fail(errno_of(code))
}

/// The `errno` for a Win32 error code.
pub(crate) fn errno_of(code: u32) -> c_int {
    use windows_sys::Win32::Foundation as w;
    match code {
        w::ERROR_FILE_NOT_FOUND
        | w::ERROR_PATH_NOT_FOUND
        | w::ERROR_INVALID_DRIVE
        | w::ERROR_BAD_NETPATH
        | w::ERROR_BAD_NET_NAME
        | w::ERROR_INVALID_NAME
        | w::ERROR_BAD_PATHNAME => ENOENT,
        w::ERROR_ACCESS_DENIED
        | w::ERROR_SHARING_VIOLATION
        | w::ERROR_LOCK_VIOLATION
        | w::ERROR_PRIVILEGE_NOT_HELD => EACCES,
        w::ERROR_FILE_EXISTS | w::ERROR_ALREADY_EXISTS => EEXIST,
        w::ERROR_NOT_ENOUGH_MEMORY | w::ERROR_OUTOFMEMORY | w::ERROR_COMMITMENT_LIMIT => ENOMEM,
        w::ERROR_INVALID_HANDLE => EBADF,
        w::ERROR_NOT_SAME_DEVICE => EXDEV,
        w::ERROR_DIR_NOT_EMPTY => ENOTEMPTY,
        w::ERROR_DIRECTORY => ENOTDIR,
        w::ERROR_BROKEN_PIPE | w::ERROR_NO_DATA => EPIPE,
        w::ERROR_DISK_FULL | w::ERROR_HANDLE_DISK_FULL => ENOSPC,
        w::ERROR_WRITE_PROTECT => EROFS,
        w::ERROR_NOT_SUPPORTED | w::ERROR_CALL_NOT_IMPLEMENTED => ENOSYS,
        w::ERROR_FILENAME_EXCED_RANGE => ENAMETOOLONG,
        w::ERROR_INVALID_PARAMETER => EINVAL,
        _ => EIO,
    }
}

/// The message for an error number, in the words the GNU C library uses for it, which a
/// program's exception messages carry on Linux. The C runtime here numbers errors differently
/// and words them differently.
pub unsafe fn strerror(error: c_int) -> *mut libc::c_char {
    let message: &'static std::ffi::CStr = match error {
        0 => c"Success",
        EPERM => c"Operation not permitted",
        ENOENT => c"No such file or directory",
        ESRCH => c"No such process",
        EINTR => c"Interrupted system call",
        EIO => c"Input/output error",
        ENXIO => c"No such device or address",
        E2BIG => c"Argument list too long",
        ENOEXEC => c"Exec format error",
        EBADF => c"Bad file descriptor",
        ECHILD => c"No child processes",
        EAGAIN => c"Resource temporarily unavailable",
        ENOMEM => c"Cannot allocate memory",
        EACCES => c"Permission denied",
        EFAULT => c"Bad address",
        EBUSY => c"Device or resource busy",
        EEXIST => c"File exists",
        EXDEV => c"Invalid cross-device link",
        ENODEV => c"No such device",
        ENOTDIR => c"Not a directory",
        EISDIR => c"Is a directory",
        EINVAL => c"Invalid argument",
        ENFILE => c"Too many open files in system",
        EMFILE => c"Too many open files",
        ENOTTY => c"Inappropriate ioctl for device",
        EFBIG => c"File too large",
        ENOSPC => c"No space left on device",
        ESPIPE => c"Illegal seek",
        EROFS => c"Read-only file system",
        EMLINK => c"Too many links",
        EPIPE => c"Broken pipe",
        EDOM => c"Numerical argument out of domain",
        ERANGE => c"Numerical result out of range",
        EDEADLK => c"Resource deadlock avoided",
        ENAMETOOLONG => c"File name too long",
        ENOLCK => c"No locks available",
        ENOSYS => c"Function not implemented",
        ENOTEMPTY => c"Directory not empty",
        ELOOP => c"Too many levels of symbolic links",
        ENODATA => c"No data available",
        EOVERFLOW => c"Value too large for defined data type",
        EILSEQ => c"Invalid or incomplete multibyte or wide character",
        ENOTSUP => c"Operation not supported",
        ETIMEDOUT => c"Connection timed out",
        _ => c"Unknown error",
    };
    message.as_ptr().cast_mut()
}
