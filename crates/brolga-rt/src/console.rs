//! The terminal behind `java.io.Console`.
//!
//! Reading a password turns the terminal's echo off. The settings from before are put back when
//! the read ends, and by the signal handler when a signal stops the program during the read.

use std::{
    cell::UnsafeCell,
    mem::MaybeUninit,
    sync::atomic::{AtomicBool, Ordering},
};

use crate::shutdown;

/// The terminal settings from before echo was turned off.
struct Saved(UnsafeCell<MaybeUninit<libc::termios>>);

// SAFETY: Only the one thread that runs Java writes the settings, and only while `ECHO_IS_OFF`
// is false. The signal handler reads them only while it is true.
unsafe impl Sync for Saved {}

static SAVED: Saved = Saved(UnsafeCell::new(MaybeUninit::uninit()));
static ECHO_IS_OFF: AtomicBool = AtomicBool::new(false);

/// Whether standard input and output are both terminals, which is when the JVM has a console.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_console_is_terminal() -> i32 {
    // SAFETY: `isatty` reads no memory.
    let both = unsafe { libc::isatty(0) == 1 && libc::isatty(1) == 1 };
    i32::from(both)
}

/// Stops the terminal on standard input from showing what is typed. Returns `0`, or the negated
/// `errno` with echo unchanged.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_console_echo_off() -> i32 {
    assert!(
        !ECHO_IS_OFF.load(Ordering::Relaxed),
        "echo is turned off once for each read"
    );
    let mut settings = MaybeUninit::<libc::termios>::uninit();
    // SAFETY: `settings` is writable.
    if unsafe { libc::tcgetattr(0, settings.as_mut_ptr()) } < 0 {
        return -errno();
    }
    // SAFETY: `tcgetattr` filled `settings`.
    let mut settings = unsafe { settings.assume_init() };
    // SAFETY: The flag is false, so nothing else reads or writes the settings.
    unsafe { (*SAVED.0.get()).write(settings) };
    settings.c_lflag &= !libc::ECHO;
    // A signal between the flag and the terminal would restore echo before it is off, so the
    // signals wait until both are done.
    shutdown::with_signals_held(|| {
        ECHO_IS_OFF.store(true, Ordering::Release);
        // `TCSANOW` keeps what has been typed ahead.
        // SAFETY: `settings` is a valid `termios`.
        if unsafe { libc::tcsetattr(0, libc::TCSANOW, &settings) } < 0 {
            let error = errno();
            jrt_console_echo_restore();
            return -error;
        }
        0
    })
}

/// Puts back the settings [`jrt_console_echo_off`] saved, if it saved any. It is safe to call
/// from a signal handler: `tcsetattr` is async-signal-safe (signal-safety(7)).
#[unsafe(no_mangle)]
pub extern "C" fn jrt_console_echo_restore() {
    if ECHO_IS_OFF.load(Ordering::Acquire) {
        // SAFETY: The flag is true, so the settings were written before it was set.
        unsafe { libc::tcsetattr(0, libc::TCSANOW, (*SAVED.0.get()).as_ptr()) };
        // The flag clears after the terminal is restored, so that a signal in between restores it
        // again.
        ECHO_IS_OFF.store(false, Ordering::Release);
    }
}

fn host_errno() -> i32 {
    crate::platform::last_errno()
}

/// The last call's error number as Java code knows it.
#[inline]
fn errno() -> i32 {
    crate::platform::translate_errno(host_errno())
}
