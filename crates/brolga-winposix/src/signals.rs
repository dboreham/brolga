//! Signals, over console events.
//!
//! The process has one signal mask, which is the Java thread's: the runtime runs Java on one
//! thread, and only that thread changes the mask. A console event arrives on a thread Windows
//! starts for it. Its handler runs there at once when the signal is not blocked. A blocked
//! signal is kept and its handler runs on the thread that unblocks it.
//!
//! Every delivery sets [`wake_event`], which the waits in this crate watch, so a wait under
//! way returns `EINTR` as it would when a signal interrupts it.

use std::{
    ptr,
    sync::{
        Once,
        atomic::{AtomicI32, AtomicU64, AtomicUsize, Ordering},
    },
};

use libc::{c_int, c_void};
use windows_sys::Win32::{
    Foundation::HANDLE,
    System::{
        Console::{
            CTRL_BREAK_EVENT, CTRL_C_EVENT, CTRL_CLOSE_EVENT, CTRL_LOGOFF_EVENT,
            CTRL_SHUTDOWN_EVENT, SetConsoleCtrlHandler,
        },
        Threading::{CreateEventW, INFINITE, SetEvent, Sleep, WaitForSingleObject},
    },
};

use crate::errno::fail;

pub type sigset_t = u64;
pub type sighandler_t = usize;

pub const SIGHUP: c_int = 1;
pub const SIGINT: c_int = 2;
pub const SIGQUIT: c_int = 3;
pub const SIGKILL: c_int = 9;
pub const SIGUSR1: c_int = 10;
pub const SIGSEGV: c_int = 11;
pub const SIGUSR2: c_int = 12;
pub const SIGPIPE: c_int = 13;
pub const SIGALRM: c_int = 14;
pub const SIGTERM: c_int = 15;
pub const SIGURG: c_int = 23;
pub const SIGXFSZ: c_int = 25;

pub const SIG_DFL: sighandler_t = 0;
pub const SIG_IGN: sighandler_t = 1;
pub const SIG_ERR: sighandler_t = !0;

pub const SIG_BLOCK: c_int = 0;
pub const SIG_UNBLOCK: c_int = 1;
pub const SIG_SETMASK: c_int = 2;

pub const SA_SIGINFO: c_int = 4;
pub const SA_RESTART: c_int = 0x1000_0000;
pub const SA_NODEFER: c_int = 0x4000_0000;
pub const SA_RESETHAND: c_int = 0x8000_0000_u32 as c_int;

pub const SI_USER: c_int = 0;
pub const SI_TIMER: c_int = -2;

const COUNT: usize = 64;

#[repr(C)]
#[derive(Clone, Copy)]
pub struct sigaction {
    pub sa_sigaction: sighandler_t,
    pub sa_mask: sigset_t,
    pub sa_flags: c_int,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct siginfo_t {
    pub si_signo: c_int,
    pub si_errno: c_int,
    pub si_code: c_int,
}

static HANDLERS: [AtomicUsize; COUNT] = [const { AtomicUsize::new(SIG_DFL) }; COUNT];
static FLAGS: [AtomicI32; COUNT] = [const { AtomicI32::new(0) }; COUNT];
static MASK: AtomicU64 = AtomicU64::new(0);
static PENDING: AtomicU64 = AtomicU64::new(0);
static WAKE: AtomicUsize = AtomicUsize::new(0);
static CONSOLE: Once = Once::new();

fn bit(signal: c_int) -> u64 {
    1 << (signal - 1)
}

fn valid(signal: c_int) -> bool {
    signal >= 1 && signal as usize <= COUNT
}

/// The event every delivery sets. It resets when a wait takes it.
pub(crate) fn wake_event() -> HANDLE {
    let event = WAKE.load(Ordering::Acquire);
    if event != 0 {
        return event as HANDLE;
    }
    // SAFETY: Creates an unnamed auto-reset event.
    let made = unsafe { CreateEventW(ptr::null(), 0, 0, ptr::null()) } as usize;
    match WAKE.compare_exchange(0, made, Ordering::AcqRel, Ordering::Acquire) {
        Ok(_) => made as HANDLE,
        Err(other) => {
            // SAFETY: `made` is this call's own handle, which lost the race.
            unsafe { windows_sys::Win32::Foundation::CloseHandle(made as HANDLE) };
            other as HANDLE
        }
    }
}

/// Runs the handler of `signal` on this thread. Returns false when the signal has its default
/// action, which the caller carries out.
fn run_handler(signal: c_int) -> bool {
    let index = (signal - 1) as usize;
    let handler = HANDLERS[index].load(Ordering::SeqCst);
    if handler == SIG_IGN {
        return true;
    }
    if handler == SIG_DFL {
        return false;
    }
    if FLAGS[index].load(Ordering::SeqCst) & SA_SIGINFO != 0 {
        let mut info = siginfo_t {
            si_signo: signal,
            si_errno: 0,
            si_code: SI_USER,
        };
        // SAFETY: `sigaction` stored a function of this type with `SA_SIGINFO`.
        let handler: extern "C" fn(c_int, *mut siginfo_t, *mut c_void) =
            unsafe { std::mem::transmute(handler) };
        handler(signal, &mut info, ptr::null_mut());
    } else {
        // SAFETY: `sigaction` or `signal` stored a function of this type.
        let handler: extern "C" fn(c_int) = unsafe { std::mem::transmute(handler) };
        handler(signal);
    }
    // SAFETY: The event lives as long as the process.
    unsafe { SetEvent(wake_event()) };
    true
}

/// Delivers `signal`, or keeps it while it is blocked. Returns false when it has its default
/// action.
fn deliver(signal: c_int) -> bool {
    let handler = HANDLERS[(signal - 1) as usize].load(Ordering::SeqCst);
    if handler == SIG_DFL {
        return false;
    }
    if MASK.load(Ordering::SeqCst) & bit(signal) != 0 {
        PENDING.fetch_or(bit(signal), Ordering::SeqCst);
        // The mask may have opened between the two steps.
        if MASK.load(Ordering::SeqCst) & bit(signal) != 0 {
            return true;
        }
        if PENDING.fetch_and(!bit(signal), Ordering::SeqCst) & bit(signal) == 0 {
            return true;
        }
    }
    run_handler(signal)
}

/// Runs the handlers of the signals that are kept and no longer blocked.
fn deliver_pending() {
    loop {
        let ready = PENDING.load(Ordering::SeqCst) & !MASK.load(Ordering::SeqCst);
        if ready == 0 {
            return;
        }
        let signal = ready.trailing_zeros() as c_int + 1;
        if PENDING.fetch_and(!bit(signal), Ordering::SeqCst) & bit(signal) != 0
            && !run_handler(signal)
        {
            default_action(signal);
        }
    }
}

fn default_action(signal: c_int) -> ! {
    // SAFETY: Ends the process with the status a shell reports for the signal.
    unsafe { libc::_exit(128 + signal) }
}

unsafe extern "system" fn on_console_event(event: u32) -> i32 {
    let signal = match event {
        CTRL_C_EVENT | CTRL_BREAK_EVENT => SIGINT,
        CTRL_CLOSE_EVENT => SIGHUP,
        CTRL_LOGOFF_EVENT | CTRL_SHUTDOWN_EVENT => SIGTERM,
        _ => return 0,
    };
    if !deliver(signal) {
        // The next handler, which is the system's, ends the process.
        return 0;
    }
    if event != CTRL_C_EVENT && event != CTRL_BREAK_EVENT {
        // Windows ends the process when this handler returns, so the thread that runs Java
        // gets the time the system allows a close, which is about five seconds.
        // SAFETY: Sleeps this thread, which only handles console events.
        unsafe { Sleep(INFINITE) };
    }
    1
}

fn watch_console() {
    CONSOLE.call_once(|| {
        // SAFETY: Registers a handler that lives as long as the process.
        unsafe { SetConsoleCtrlHandler(Some(on_console_event), 1) };
    });
}

pub unsafe fn sigemptyset(set: *mut sigset_t) -> c_int {
    // SAFETY: The caller's set.
    unsafe { *set = 0 };
    0
}

pub unsafe fn sigfillset(set: *mut sigset_t) -> c_int {
    // SAFETY: The caller's set.
    unsafe { *set = !0 };
    0
}

pub unsafe fn sigaddset(set: *mut sigset_t, signal: c_int) -> c_int {
    if !valid(signal) {
        return fail(crate::EINVAL);
    }
    // SAFETY: The caller's set.
    unsafe { *set |= bit(signal) };
    0
}

pub unsafe fn sigdelset(set: *mut sigset_t, signal: c_int) -> c_int {
    if !valid(signal) {
        return fail(crate::EINVAL);
    }
    // SAFETY: The caller's set.
    unsafe { *set &= !bit(signal) };
    0
}

pub unsafe fn sigismember(set: *const sigset_t, signal: c_int) -> c_int {
    if !valid(signal) {
        return fail(crate::EINVAL);
    }
    // SAFETY: The caller's set.
    c_int::from(unsafe { *set } & bit(signal) != 0)
}

pub unsafe fn sigaction(signal: c_int, new: *const sigaction, old: *mut sigaction) -> c_int {
    if !valid(signal) || signal == SIGKILL && !new.is_null() {
        return fail(crate::EINVAL);
    }
    let index = (signal - 1) as usize;
    if !old.is_null() {
        // SAFETY: The caller's record.
        unsafe {
            *old = sigaction {
                sa_sigaction: HANDLERS[index].load(Ordering::SeqCst),
                sa_mask: 0,
                sa_flags: FLAGS[index].load(Ordering::SeqCst),
            };
        }
    }
    if !new.is_null() {
        // SAFETY: The caller's record.
        let new = unsafe { *new };
        FLAGS[index].store(new.sa_flags, Ordering::SeqCst);
        HANDLERS[index].store(new.sa_sigaction, Ordering::SeqCst);
        if matches!(signal, SIGHUP | SIGINT | SIGTERM) {
            watch_console();
        }
    }
    0
}

pub unsafe fn signal(signal: c_int, handler: sighandler_t) -> sighandler_t {
    let new = sigaction {
        sa_sigaction: handler,
        sa_mask: 0,
        sa_flags: 0,
    };
    let mut old = new;
    // SAFETY: Both records are this call's own.
    if unsafe { sigaction(signal, &new, &mut old) } != 0 {
        return SIG_ERR;
    }
    old.sa_sigaction
}

/// Changes the signal mask. Signals that were kept and are no longer blocked are delivered
/// before this returns, on the calling thread.
pub unsafe fn pthread_sigmask(how: c_int, set: *const sigset_t, old: *mut sigset_t) -> c_int {
    let before = MASK.load(Ordering::SeqCst);
    if !old.is_null() {
        // SAFETY: The caller's set.
        unsafe { *old = before };
    }
    if set.is_null() {
        return 0;
    }
    // SAFETY: The caller's set.
    let set = unsafe { *set } & !bit(SIGKILL);
    let after = match how {
        SIG_BLOCK => before | set,
        SIG_UNBLOCK => before & !set,
        SIG_SETMASK => set,
        _ => return crate::EINVAL,
    };
    MASK.store(after, Ordering::SeqCst);
    deliver_pending();
    0
}

pub unsafe fn sigprocmask(how: c_int, set: *const sigset_t, old: *mut sigset_t) -> c_int {
    // SAFETY: The caller's sets.
    match unsafe { pthread_sigmask(how, set, old) } {
        0 => 0,
        error => fail(error),
    }
}

/// Sends `signal` to this process, on the calling thread.
pub unsafe fn raise(signal: c_int) -> c_int {
    if !valid(signal) {
        return fail(crate::EINVAL);
    }
    if signal == SIGKILL || !deliver(signal) {
        default_action(signal);
    }
    0
}

/// Sends `signal` to this process. No other process can be signalled.
pub unsafe fn kill(pid: pid_t_, signal: c_int) -> c_int {
    // SAFETY: Reads this process's id.
    if pid != unsafe { libc::getpid() } {
        return fail(crate::EPERM);
    }
    if signal == 0 {
        return 0;
    }
    // SAFETY: A valid signal is checked by `raise`.
    unsafe { raise(signal) }
}

type pid_t_ = i32;

/// Waits until a signal is delivered.
pub unsafe fn pause() -> c_int {
    // SAFETY: The event lives as long as the process.
    unsafe { WaitForSingleObject(wake_event(), INFINITE) };
    fail(crate::EINTR)
}

/// The mask in effect, and the same mask set to `mask` until the guard drops, for a wait that
/// takes a mask.
pub(crate) struct MaskedWait(Option<sigset_t>);

impl MaskedWait {
    pub(crate) fn new(mask: *const sigset_t) -> Self {
        if mask.is_null() {
            return Self(None);
        }
        let mut old = 0;
        // SAFETY: The caller's mask, and this call's own `old`.
        unsafe { pthread_sigmask(SIG_SETMASK, mask, &mut old) };
        Self(Some(old))
    }
}

impl Drop for MaskedWait {
    fn drop(&mut self) {
        if let Some(old) = self.0 {
            // Restoring can only block more, so nothing is delivered here.
            MASK.store(old, Ordering::SeqCst);
        }
    }
}
