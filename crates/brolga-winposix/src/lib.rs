//! The POSIX calls `brolga-rt` makes, for Windows.
//!
//! On Windows the runtime's `libc` is this crate. It passes on what the C runtime of the
//! target already has, and adds the rest under the names and with the types Linux gives them:
//! memory mappings, signals, descriptors, waits and file calls. Each is built from Win32 and
//! the C runtime's descriptors.
//!
//! Where Windows has no honest equivalent the call fails with `ENOSYS`, as it would on a Linux
//! kernel that lacks it, and the runtime's own fallback decides what follows.
//!
//! Signals differ most. Windows interrupts no thread: a console event arrives on a thread of
//! its own. So a handler runs on that thread, unless the signal is blocked, in which case it
//! runs on the thread that unblocks it. A wait that a signal should end is woken by an event
//! and returns `EINTR`.

#![cfg(windows)]
#![allow(
    non_camel_case_types,
    reason = "the names are POSIX's, which the runtime's code is written against"
)]
#![allow(
    clippy::missing_safety_doc,
    reason = "each call has the contract POSIX documents for it"
)]

// What the C runtime already has under POSIX's name and with POSIX's types.
pub use libc::{
    _exit, LC_ALL, LC_CTYPE, SEEK_CUR, SEEK_END, SEEK_SET, atexit, c_char, c_int, c_short, c_uint,
    c_void, calloc, close, free, getpid, isatty, setlocale, size_t, ssize_t, strlen, time_t,
};

/// `long` as Linux has it. The C runtime's is 32 bits wide, and no value of this type goes to it.
pub type c_long = i64;

#[repr(C)]
#[derive(Clone, Copy, Debug)]
pub struct timespec {
    pub tv_sec: time_t,
    pub tv_nsec: c_long,
}

// What an open takes, with the C runtime's values.
pub use libc::{O_APPEND, O_CREAT, O_EXCL, O_RDONLY, O_RDWR, O_TRUNC, O_WRONLY};

pub const STDIN_FILENO: c_int = 0;
pub const STDOUT_FILENO: c_int = 1;
pub const STDERR_FILENO: c_int = 2;

mod dl;
mod errno;
mod file;
pub mod frames;
mod links;
mod linux;
mod memory;
mod paths;
mod signals;
mod threads;
mod time;
mod unsupported;
mod zone;

pub use dl::*;
pub use errno::*;
pub use file::*;
pub use links::*;
pub use linux::*;
pub use memory::*;
pub use paths::*;
pub use signals::*;
pub use threads::*;
pub use time::*;
pub use unsupported::*;

pub type mode_t = u32;
pub type uid_t = u32;
pub type gid_t = u32;
pub type pid_t = i32;
pub type off_t = i64;
pub type nfds_t = usize;
pub type rlim_t = u64;
pub type pthread_t = usize;
pub type ino_t = u64;
pub type dev_t = u64;
