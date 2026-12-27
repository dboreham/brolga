//! The end of a program: its shutdown hooks, and the signals that ask for it.
//!
//! `SIGHUP`, `SIGINT` and `SIGTERM` get a handler at startup, and a program one of them stops
//! exits with 128 plus the signal's number, as on the JVM. A signal ignored at startup stays
//! ignored, again as on the JVM. The kernel delivers to the init process of a PID namespace only
//! the signals it has a handler for (pid_namespaces(7)), so without one a container's first
//! process cannot be stopped.
//!
//! A handler can interrupt an allocation or a collection, so this one runs no Java and touches
//! no heap. With no shutdown work registered it calls `_exit`, which is async-signal-safe
//! (signal-safety(7)). Otherwise it only stores the signal's number, and the thread that runs
//! Java acts on it when it next looks:
//!
//! - compiled program code reads [`JRT_POLL_REQUESTED`] at its loop headers, as each of its
//!   functions begins, and where library code calls it. Library code never polls, so a task
//!   switches inside a library operation only where it would block, holding the locks that
//!   guard what it has changed, and a hook sees every library object whole;
//! - a read or write that has to wait does so with the signals unblocked by the wait itself
//!   (select(2)). During the shutdown it lets the other tasks run while it waits;
//! - `Thread.sleep` waits the same way;
//! - an `open` that a signal interrupts looks before it retries ([`call_interruptibly`]);
//! - `main` looks once more when it returns.
//!
//! A runtime call in between, such as a collection or an array copy, finishes first. Its work is
//! bounded by the size of the heap.
//!
//! A program that can register a hook runs its hooks as tasks, and every task keeps running
//! beside them, the one that saw the signal included ([`jrt_signal_poll`], [`Wait`]).
//!
//! `SIGPIPE` and `SIGXFSZ` get a handler that does nothing, so a write that has no reader fails
//! with `EPIPE`, one past the file size limit with `EFBIG`, and the program goes on
//! ([`on_failed_write`]).

use std::{
    ffi::CStr,
    io::Write,
    mem, ptr,
    sync::{
        Mutex,
        atomic::{AtomicBool, AtomicPtr, AtomicU8, AtomicU32, AtomicU64, AtomicUsize, Ordering},
    },
    time::{Duration, Instant},
};

use libc::c_int;

use crate::{console, gc, limits, throw_guard, waits, waits::Source};

/// The signals that ask the program to stop.
pub(crate) const SIGNALS: [c_int; 3] = [libc::SIGHUP, libc::SIGINT, libc::SIGTERM];

/// The signals a system call raises as it fails: a write that has no reader, and a write or an
/// `ftruncate` past the file size limit (setrlimit(2)).
const FAILED_WRITE: [c_int; 2] = [libc::SIGPIPE, libc::SIGXFSZ];

/// The signal that asked the program to stop and that it has yet to act on, or 0. Compiled code
/// reads it as a byte.
#[unsafe(no_mangle)]
pub static JRT_PENDING_SIGNAL: AtomicU8 = AtomicU8::new(0);

/// How many hooks are registered, plus one when a file is registered for deletion. A signal then
/// begins the shutdown instead of ending the process at once.
static HOOKS: AtomicUsize = AtomicUsize::new(0);
/// How many application hooks are registered.
static APP_HOOKS: AtomicUsize = AtomicUsize::new(0);

/// Whether the shutdown has begun. From then on signals change nothing.
pub(crate) static BEGUN: AtomicBool = AtomicBool::new(false);

/// Whether `main` returned in a program without tasks, so its `Thread` has ended.
static MAIN_RETURNED: AtomicBool = AtomicBool::new(false);

/// The compiled Java method that runs the hooks that have not started. Null in a program that
/// cannot register one.
static RUNNER: AtomicPtr<()> = AtomicPtr::new(ptr::null_mut());

/// The files to delete once the shutdown has completed, in the order they were registered, each
/// with the process that registered it. A forked child inherits the list and must not act on it.
static DELETIONS: Mutex<Vec<(libc::pid_t, Vec<u8>)>> = Mutex::new(Vec::new());
/// Makes the lock of [`DELETIONS`], which every program takes when it ends.
#[cfg(target_os = "macos")]
pub(crate) fn make_lock() {
    drop(DELETIONS.lock().expect("the deletion list is not poisoned"));
}

/// Whether [`DELETIONS`] holds a file.
static HAS_DELETE: AtomicBool = AtomicBool::new(false);

/// The exit status of a program that `signal` stopped.
pub(crate) fn status_of(signal: u8) -> i32 {
    128 + i32::from(signal)
}
// The ordinary signal handler uses only calls shared by Linux and macOS.
extern "C" fn on_signal(signal: c_int) {
    if BEGUN.load(Ordering::Relaxed) {
        return;
    }
    let exits_now = HOOKS.load(Ordering::Relaxed) == 0;
    if !decide_signal(signal, exits_now) {
        return;
    }
    let signal = signal as u8;
    console::jrt_console_echo_restore();
    if exits_now {
        // SAFETY: `_exit` has no preconditions and is async-signal-safe.
        unsafe { libc::_exit(status_of(signal)) };
    }
    // The first signal decides the status.
    let _ = JRT_PENDING_SIGNAL.compare_exchange(0, signal, Ordering::Relaxed, Ordering::Relaxed);
}

/// Makes a runtime panic print its message and place, then abort. An executable's `main` calls
/// this first; a process that hosts the runtime, such as the compiler under the JIT, keeps its
/// own hook.
///
/// Rust's default hook also prints a backtrace here when `RUST_BACKTRACE` asks for one, since a
/// panic cannot unwind out of an entry point. The backtrace holds instruction pointers, which tell
/// the caller of a privileged program where it is loaded, and function names that differ between
/// a stripped program and one with symbols. This hook reads no environment variable, so a panic
/// prints the same two lines whatever the variable says and whether or not the process is
/// privileged.
///
/// An allocation failure does not reach the panic hook. Rust's allocation error hook reads
/// `RUST_BACKTRACE` itself, on the first failure, and `std` offers no stable way to replace it. A
/// privileged process therefore removes the variable here, before anything can fail, so the
/// hook prints its one line and a note and no frames. An unprivileged process keeps the variable,
/// because its caller owns the process and `System.getenv` must read what the JVM's reads.
///
/// On macOS the variables that name files for the C library go too.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_install_panic_hook() {
    if crate::privilege::is_privileged() {
        // SAFETY: `main` calls this before it starts a thread or reads the environment, so
        // nothing else can touch the environment concurrently.
        unsafe { std::env::remove_var("RUST_BACKTRACE") };
        // SAFETY: As above.
        #[cfg(target_os = "macos")]
        unsafe {
            crate::privilege::remove_the_callers_files()
        };
    }
    std::panic::set_hook(Box::new(|info| {
        // A write that fails must not panic inside the hook.
        let _ = writeln!(std::io::stderr(), "brolga runtime {info}");
        std::process::abort();
    }));
}

/// Installs the handler. The synthesized `main` calls this right after the panic hook.
///
/// The handler of a signal that stops the program has no `SA_RESTART`, so a blocked system call
/// returns `EINTR` (signal(7)). The one for [`FAILED_WRITE`] has it, since no call need notice.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_install_signal_handlers() {
    // SAFETY: A zeroed `sigaction` has no flags and an empty mask. Every pointer is to a live
    // local, and `on_signal` calls only async-signal-safe functions.
    unsafe {
        let mut action: libc::sigaction = mem::zeroed();
        action.sa_sigaction = on_signal as extern "C" fn(c_int) as libc::sighandler_t;
        let mut handled = empty_set();
        for signal in SIGNALS {
            let mut old: libc::sigaction = mem::zeroed();
            assert_eq!(libc::sigaction(signal, ptr::null(), &mut old), 0);
            if old.sa_sigaction == libc::SIG_IGN {
                continue;
            }
            assert_eq!(libc::sigaction(signal, &action, ptr::null_mut()), 0);
            libc::sigaddset(&mut handled, signal);
        }
        // The JVM stops on a signal that was blocked when it started.
        let unblocked = libc::pthread_sigmask(libc::SIG_UNBLOCK, &handled, ptr::null_mut());
        assert_eq!(unblocked, 0);

        action.sa_sigaction = on_failed_write as extern "C" fn(c_int) as libc::sighandler_t;
        action.sa_flags = libc::SA_RESTART;
        for signal in FAILED_WRITE {
            assert_eq!(libc::sigaction(signal, &action, ptr::null_mut()), 0);
        }
    }
}

/// Handles [`FAILED_WRITE`] by doing nothing. The call that raised the signal returns `EPIPE` or
/// `EFBIG`, which Java code sees as an `IOException`, and a signal that another process sends
/// changes nothing.
///
/// As on the JVM, this replaces the action the program started with, even `SIG_IGN`, and a
/// blocked signal stays blocked. The signals are handled and not ignored, because an ignored
/// signal stays ignored through `execve(2)` and a handled one gets its default action back.
extern "C" fn on_failed_write(_signal: c_int) {}

/// Runs `change` with the signals that stop a program held back until it returns.
pub(crate) fn with_signals_held<T>(change: impl FnOnce() -> T) -> T {
    let mut held = empty_set();
    let mut before = empty_set();
    // SAFETY: Both sets are initialized and outlive the calls.
    unsafe {
        for signal in SIGNALS {
            libc::sigaddset(&mut held, signal);
        }
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_BLOCK, &held, &mut before),
            0
        );
    }
    let result = change();
    // SAFETY: `before` is the mask the call above stored.
    unsafe {
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_SETMASK, &before, ptr::null_mut()),
            0
        );
    }
    result
}

pub(crate) fn empty_set() -> libc::sigset_t {
    // SAFETY: `sigemptyset` initializes the whole set.
    unsafe {
        let mut set: libc::sigset_t = mem::zeroed();
        libc::sigemptyset(&mut set);
        set
    }
}

/// Records the method that runs the hooks, and has a signal ask the polls to call the runtime.
/// # Safety
/// `runner` must be the compiled `ShutdownHooks.__jrtRun()`, and live as long as the program.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_set_shutdown_runner(runner: *const ()) {
    RUNNER.store(runner.cast_mut(), Ordering::Relaxed);
    ask_polls_on_signal();
}

/// Keeps an exact path until this process completes its Java shutdown.
pub(crate) fn register_delete(path: &CStr) {
    with_signals_held(|| {
        // SAFETY: `getpid` has no preconditions.
        let pid = unsafe { libc::getpid() };
        let mut paths = DELETIONS.lock().expect("the deletion list is not poisoned");
        if !paths.iter().any(|(owner, existing)| {
            *owner == pid && existing.as_slice() == path.to_bytes_with_nul()
        }) {
            paths.push((pid, path.to_bytes_with_nul().to_vec()));
        }
        if !HAS_DELETE.swap(true, Ordering::Relaxed) {
            HOOKS.fetch_add(1, Ordering::Relaxed);
        }
    });
}

/// Removes this process's paths after the Java shutdown sequence completes.
pub(crate) fn complete_deletions() {
    // SAFETY: `getpid` has no preconditions.
    let pid = unsafe { libc::getpid() };
    let mut paths = DELETIONS.lock().expect("the deletion list is not poisoned");
    for (owner, path) in paths.iter().rev() {
        if *owner != pid {
            continue;
        }
        // SAFETY: Each stored path ends in NUL, as the Java caller gave it.
        unsafe {
            if crate::platform::unlink(path.as_ptr().cast()) < 0 {
                libc::rmdir(path.as_ptr().cast());
            }
        }
    }
    paths.clear();
    HAS_DELETE.store(false, Ordering::Relaxed);
}

/// Records how many hooks are registered, after each registration and removal.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_set_shutdown_hook_count(count: i32) {
    let count = usize::try_from(count).expect("a count of hooks is not negative");
    APP_HOOKS.store(count, Ordering::Relaxed);
    HOOKS.store(
        count + usize::from(HAS_DELETE.load(Ordering::Relaxed)),
        Ordering::Relaxed,
    );
    if crate::limits::address_space_limited() {
        crate::tasks::reserve_hook_stacks(count);
    }
    if count == 0 {
        // Nothing looks for a pending signal once no hook is registered.
        begin_if_signalled();
    }
}

/// Whether the shutdown has begun, so `Runtime` refuses to add or remove a hook. In a program
/// with tasks, tasks that were ready when it began run before the hooks. A pending signal begins
/// it here, so that a hook registered when the signal came is not removed. In a callback from C
/// it begins only once C has returned, and the answer is already that it has, as on a JVM.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_shutdown_begun() -> i32 {
    begin_if_signalled();
    let waits_for_c = gc::in_callback() && pending_signal().is_some();
    i32::from(BEGUN.load(Ordering::Relaxed) || waits_for_c)
}

/// Whether `main` returned in a program without tasks, so a hook that joins it returns.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_shutdown_main_returned() -> i32 {
    i32::from(MAIN_RETURNED.load(Ordering::Relaxed))
}

/// Ends the process with no hooks, backing `Runtime.halt(int)`.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_halt(status: i32) -> ! {
    if let Some(tasks) = crate::tasks::cooperative() {
        (tasks.halt)(status);
    }
    std::process::exit(status);
}

/// Runs the hooks and ends the process with `status`, backing `System.exit(int)`.
///
/// Called by a hook, it runs the hooks that have not started and then blocks for good:
/// `Runtime.exit` documents that it never returns once the shutdown has begun, "this will
/// prevent the shutdown sequence from finishing". `halt` still ends the process.
pub(crate) fn exit(status: i32) -> ! {
    if let Some(tasks) = crate::tasks::cooperative() {
        (tasks.exit)(status);
    }
    let from_hook = BEGUN.load(Ordering::Relaxed);
    run_hooks();
    if from_hook {
        loop {
            // SAFETY: `pause` has no preconditions.
            unsafe { libc::pause() };
        }
    }
    complete_deletions();
    std::process::exit(status);
}

/// Compiled polls call this while [`JRT_POLL_REQUESTED`] is set ([`crate::tasks::poll_signal`]).
/// A poll stands only in program code, and the task paths abort when a poll that switches is
/// called from a library method's frame.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_signal_poll() {
    crate::tasks::poll_signal();
}

/// Begins the shutdown if a signal is pending, and keeps the running task alive. It does not
/// switch tasks.
///
/// Every place that waits in the system looks here first, or after the signal interrupts it, so
/// a signal that came before the wait, or during a call that cannot be polled, starts the hooks.
/// Only a program that can register a hook has a signal pending, and such a program has tasks.
/// In a callback from C the signal waits for C to return.
pub(crate) fn begin_if_signalled() {
    if gc::in_callback() {
        return;
    }
    if let Some(signal) = pending_signal() {
        let tasks = crate::tasks::cooperative().expect("a program with hooks has tasks");
        tasks
            .hook_begin
            .expect("and begins its shutdown through them")(signal);
    }
}

/// Runs the hooks as `main` returns, and gives the status to return: `status`, unless a signal
/// was pending.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_main_returned(status: i32) -> i32 {
    if let Some(tasks) = crate::tasks::cooperative() {
        return (tasks.main_returned)(status);
    }
    let signal = JRT_PENDING_SIGNAL.load(Ordering::Relaxed);
    MAIN_RETURNED.store(true, Ordering::Relaxed);
    run_hooks();
    complete_deletions();
    if signal == 0 {
        status
    } else {
        status_of(signal)
    }
}

/// Begins the shutdown, or carries it on when a hook calls `exit`, and runs the hooks that have
/// not started.
fn run_hooks() {
    BEGUN.store(true, Ordering::Relaxed);
    JRT_PENDING_SIGNAL.store(0, Ordering::Relaxed);
    if APP_HOOKS.load(Ordering::Relaxed) == 0 {
        return;
    }
    // The shutdown can begin while an exception is in flight or deep in the stack, and a hook
    // can call `exit` deep in its own. The frames above never resume, so the remaining hooks get
    // a stack of the armed size from here, as each would on a thread of its own.
    gc::set_pending_exception(ptr::null_mut());
    limits::rearm_for_hooks();
    call_runner();
}

/// Marks the shutdown as begun in a program that can start tasks, whose scheduler runs the
/// hooks. From then on signals change nothing, and every compiled poll calls the runtime until
/// the process ends, so the hooks get their share of time however the shutdown began.
pub(crate) fn begin() {
    BEGUN.store(true, Ordering::Relaxed);
    JRT_PENDING_SIGNAL.store(0, Ordering::Relaxed);
    JRT_POLL_REQUESTED.store(1, Ordering::Relaxed);
}

/// Whether the shutdown has begun.
pub(crate) fn begun() -> bool {
    BEGUN.load(Ordering::Relaxed)
}

/// How many hooks are registered.
pub(crate) fn hook_count() -> usize {
    APP_HOOKS.load(Ordering::Relaxed)
}

/// The signal that asked the program to stop, if one is pending.
pub(crate) fn pending_signal() -> Option<i32> {
    match JRT_PENDING_SIGNAL.load(Ordering::Relaxed) {
        0 => None,
        signal => Some(i32::from(signal)),
    }
}

/// Calls the Java method that runs the hooks that have not started. A stack trace taken in a
/// hook ends here, as a hook's thread on the JVM has no frames of `main`.
#[inline(never)]
pub(crate) fn call_runner() {
    let runner = RUNNER.load(Ordering::Relaxed);
    assert!(
        !runner.is_null(),
        "a program that registers a hook registers the runner at startup"
    );
    // SAFETY: `jrt_set_shutdown_runner` stored a compiled static method with no arguments.
    let runner = unsafe { mem::transmute::<*mut (), unsafe extern "C" fn()>(runner) };
    let outer = gc::set_trace_top(gc::current_frame_pointer());
    let _pause = throw_guard::pause_runtime_entry();
    // SAFETY: As above. The method catches everything a hook throws.
    unsafe { runner() };
    gc::set_trace_top(outer);
}

/// The descriptors below 64 that a write has found to be files, one bit each. Later writes skip
/// the attempt not to block, which a file refuses.
///
/// A number keeps its bit until it is closed. Nothing in the runtime makes an open number name
/// something else, which `dup2` would.
pub(crate) static FILES: AtomicU64 = AtomicU64::new(0);

pub(crate) fn file_bit(fd: i32) -> u64 {
    u32::try_from(fd)
        .ok()
        .and_then(|fd| 1u64.checked_shl(fd))
        .unwrap_or(0)
}

/// Whether waits go through the task paths while a hook or deletion is registered: before the
/// shutdown a signal leaves the program running until the runtime or compiled code looks, and
/// during it the hooks must run while a task waits.
pub(crate) fn signals_are_deferred() -> bool {
    HOOKS.load(Ordering::Relaxed) != 0
}

/// Called before an open of `path`, whose array is `root`, and after a signal interrupts it.
/// While signals are deferred, this begins the shutdown for a pending signal. Once the shutdown
/// has begun it lets the hooks run before an open that can wait for good, which cannot be polled.
pub(crate) fn before_open(path: &CStr, root: *mut gc::JrtObjectHeader) {
    if signals_are_deferred() {
        wait(Wait::Open { path, root });
    }
}

/// Called before each `read` on `fd` into the array `root`. While signals are deferred, this
/// begins the shutdown for a pending signal, so that a loop over endless input lets the hooks
/// run, and then waits as [`Wait::Ready`] does, beginning the shutdown if a signal arrives first.
pub(crate) fn before_read(fd: i32, root: *mut gc::JrtObjectHeader) {
    if signals_are_deferred() {
        wait(Wait::Ready {
            fd,
            events: libc::POLLIN,
            root,
        });
    }
}

/// `write(2)` that begins the shutdown if a signal arrives while `fd` is full. It may write fewer
/// than `len` bytes, as `write` may.
///
/// While signals are deferred, a blocking write could sleep through one that arrived just before
/// it. So the write asks not to block ([`write_now`]), and only a descriptor that would block is
/// waited for, with a copy of the bytes ([`write_copy`]).
///
/// A write that need not wait goes ahead whatever is pending, so that a hook does not run in the
/// middle of a print.
///
/// When there is no memory for the copy, the result is -1 with `errno` `ENOMEM` and
/// `OutOfMemoryError` is pending, so the caller must be a `MayThrow::Yes` entry.
///
/// # Safety
/// `data` must point to `len` readable bytes.
pub(crate) unsafe fn write(fd: i32, data: *const u8, len: usize) -> isize {
    if !signals_are_deferred() || FILES.load(Ordering::Relaxed) & file_bit(fd) != 0 {
        // SAFETY: The caller's range.
        return unsafe { libc::write(fd, data.cast(), len) };
    }
    // SAFETY: The caller's range, which no one changes before the copy is made.
    let bytes = unsafe { std::slice::from_raw_parts(data, len) };
    match write_now(fd, bytes) {
        Attempt::Over(n) => n,
        blocks => {
            let mut copy = Vec::new();
            if copy.try_reserve_exact(len).is_err() {
                return refuse_copy();
            }
            copy.extend_from_slice(bytes);
            write_copy(fd, copy, blocks)
        }
    }
}

/// Whether `poll`'s descriptor is ready for its events now, or has an error that the transfer
/// will report.
pub(crate) fn ready_now(poll: &mut Source) -> bool {
    let now = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // With no mask the wait leaves the thread's signals as they are.
    waits::wait_masked(std::slice::from_mut(poll), Some(&now), None) > 0
}

/// Waits, with no task ready to run, until the monotonic clock passes `deadline` (nanoseconds,
/// as `now` reads it). Returns a signal that is pending or arrives meanwhile: no task is running
/// to poll it, so the scheduler begins the shutdown itself.
pub(crate) fn idle_until(deadline: u64, now: impl Fn() -> u64) -> Option<i32> {
    wait_unless_signalled(&mut [], || {
        let left = Duration::from_nanos(deadline.saturating_sub(now()));
        Some(sleep_left(left, Duration::ZERO))
    })
    .map(i32::from)
}

/// Waits until a descriptor is ready or has an error, or the timeout passes. Returns the
/// pending signal instead, with the mask restored, if one is pending or arrives while it waits.
pub(crate) fn wait_unless_signalled(
    fds: &mut [Source],
    time_left: impl Fn() -> Option<libc::timespec>,
) -> Option<u8> {
    // The signals stay blocked from the test of the flag until the wait unblocks them, so one
    // cannot arrive between the two and leave the wait asleep.
    let mut blocked = empty_set();
    let mut before = empty_set();
    // SAFETY: Both sets are live and initialized.
    unsafe {
        for signal in SIGNALS {
            libc::sigaddset(&mut blocked, signal);
        }
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_BLOCK, &blocked, &mut before),
            0
        );
    }
    loop {
        let signal = JRT_PENDING_SIGNAL.load(Ordering::Relaxed);
        if signal != 0 {
            restore_mask(&before);
            return Some(signal);
        }
        let left = time_left();
        // The wait takes the mask that held before the block, so the signals are unblocked for
        // exactly as long as it waits. A handler that runs then ends it with `EINTR`, and the
        // loop looks at the flag again. A signal before the wait is pending until the mask
        // changes, and ends it at once.
        let ready = waits::wait_masked(fds, left.as_ref(), Some(&before));
        if ready >= 0 || crate::platform::last_errno() != libc::EINTR {
            break;
        }
    }
    restore_mask(&before);
    // The handler can run as the wait returns ready, and the wait still ends with its signal.
    match JRT_PENDING_SIGNAL.load(Ordering::Relaxed) {
        0 => None,
        signal => Some(signal),
    }
}

/// The length `Thread.sleep` asks for, to the nanosecond.
fn sleep_length(seconds: i64, nanos: i32) -> Duration {
    let seconds = u64::try_from(seconds).expect("Thread.sleep rejects a negative length");
    let nanos = u32::try_from(nanos).expect("Thread.sleep rejects negative nanoseconds");
    Duration::new(seconds, nanos)
}

/// What is left of a sleep of `length` once `elapsed` has passed, as the timeout a wait takes.
pub(crate) fn sleep_left(length: Duration, elapsed: Duration) -> libc::timespec {
    let left = length.saturating_sub(elapsed);
    libc::timespec {
        tv_sec: libc::time_t::try_from(left.as_secs()).unwrap_or(libc::time_t::MAX),
        tv_nsec: left.subsec_nanos().into(),
    }
}

/// Sleeps for the length, backing `Thread.sleep` where the scheduler does not. A signal that
/// arrives meanwhile begins the shutdown without waiting for the sleep to end.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_sleep(seconds: i64, nanos: i32) {
    let length = sleep_length(seconds, nanos);
    if !signals_are_deferred() {
        std::thread::sleep(length);
        return;
    }
    wait(Wait::Until(Instant::now().checked_add(length)));
}

fn restore_mask(mask: &libc::sigset_t) {
    // SAFETY: `mask` is a set `pthread_sigmask` filled.
    let restored = unsafe { libc::pthread_sigmask(libc::SIG_SETMASK, mask, ptr::null_mut()) };
    assert_eq!(restored, 0);
}

/// Forgets a finished program's hooks.
pub(crate) fn reset() {
    JRT_PENDING_SIGNAL.store(0, Ordering::Relaxed);
    JRT_POLL_REQUESTED.store(0, Ordering::Relaxed);
    HOOKS.store(0, Ordering::Relaxed);
    APP_HOOKS.store(0, Ordering::Relaxed);
    FILES.store(0, Ordering::Relaxed);
    BEGUN.store(false, Ordering::Relaxed);
    // A handler on another thread may have claimed the exit and not yet reached `_exit`, so a
    // later run in the same process must still find the claim.
    HOLD.fetch_and(EXITING, Ordering::SeqCst);
    RUNNER.store(ptr::null_mut(), Ordering::Relaxed);
    DELETIONS
        .lock()
        .expect("the deletion list is not poisoned")
        .clear();
    HAS_DELETE.store(false, Ordering::Relaxed);
}

/// A `read` or `write` under way on a descriptor that Java code can close. Until it is dropped,
/// [`close`] leaves the descriptor open. So when a hook closes a stream that another task waits
/// in, no file opened after it gets the number, and the wait goes on with its own file, as a
/// blocked system call does on the JVM.
pub(crate) struct Transfer {
    fd: i32,
    /// Whether the task paths count it, which they do in a program with a hook.
    counted: bool,
}

impl Transfer {
    pub(crate) fn begin(fd: i32) -> Self {
        let counted = signals_are_deferred();
        if counted {
            transfer(TransferStep::Begin(fd));
        }
        Self { fd, counted }
    }
}

impl Drop for Transfer {
    fn drop(&mut self) {
        if self.counted && transfer(TransferStep::End(self.fd)) {
            close_now(self.fd);
        }
    }
}

/// `close(2)` of a descriptor Java code opened, which waits for the last [`Transfer`] on it to
/// end. Returns the result of `close`, or 0 when it waits.
pub(crate) fn close(fd: i32) -> i32 {
    if signals_are_deferred() && transfer(TransferStep::Close(fd)) {
        return 0;
    }
    close_now(fd)
}

fn close_now(fd: i32) -> i32 {
    FILES.fetch_and(!file_bit(fd), Ordering::Relaxed);
    if (libc::STDIN_FILENO..=libc::STDERR_FILENO).contains(&fd) {
        return discard(fd);
    }
    // SAFETY: Java closes each descriptor it opened once. A retried `close` could close a
    // descriptor reused by another open, so `EINTR` is not retried.
    unsafe { libc::close(fd) }
}

/// Closes a standard descriptor by pointing it at a write-only `/dev/null`, as the JVM keeps the
/// number taken: a later `open`, also a foreign one, must not get what still uses it. Returns 0,
/// or a negative number when the close fails.
fn discard(fd: i32) -> i32 {
    // SAFETY: The path is a C string.
    let open = || unsafe { libc::open(c"/dev/null".as_ptr(), libc::O_WRONLY) };
    let mut null = open();
    if null < 0 {
        // A full descriptor table has room again once `fd` is closed.
        // SAFETY: As in `close_now`.
        let closed = unsafe { libc::close(fd) };
        null = open();
        if null < 0 {
            return closed;
        }
    }
    // `open` gives `fd` itself when it was free.
    if null == fd {
        return 0;
    }
    // SAFETY: Both are descriptor numbers, and `null` is owned here.
    unsafe {
        let moved = libc::dup2(null, fd);
        libc::close(null);
        moved.min(0)
    }
}

/// What [`crate::tasks::Cooperative::hook_transfer`] is told about a descriptor.
pub(crate) enum TransferStep {
    /// A transfer on it begins.
    Begin(i32),
    /// One ends. The answer is whether the descriptor is to be closed now.
    End(i32),
    /// Java closes it. The answer is whether the close waits for a transfer.
    Close(i32),
}

fn transfer(step: TransferStep) -> bool {
    let tasks = crate::tasks::cooperative().expect("a program with hooks has tasks");
    tasks.hook_transfer.expect("and counts its transfers")(step)
}

/// What a wait asks of the task paths ([`crate::tasks::Cooperative::hook_wait`]).
pub(crate) enum Wait<'a> {
    /// Begin a pending signal's shutdown, then, once one has begun, let the hooks run for a bounded
    /// time before an open of `path` that can wait for good. `root` keeps the path's array alive.
    Open {
        path: &'a CStr,
        root: *mut gc::JrtObjectHeader,
    },
    /// Return once `fd` is ready or failed, or does not block. `root` stays alive.
    Ready {
        fd: i32,
        events: libc::c_short,
        root: *mut gc::JrtObjectHeader,
    },
    /// Return at this time, or never.
    Until(Option<Instant>),
    /// Ask about the hooks, or give them a turn ([`Hooks`]).
    Hooks(Hooks<'a>),
}

/// Waits through the task paths. A program with hooks or deletions has tasks.
pub(crate) fn wait(wait: Wait) {
    let tasks = crate::tasks::cooperative().expect("a program with hooks has tasks");
    tasks.hook_wait.expect("and waits through them")(wait);
}

// The items below serve only programs that can register a hook. They stand after every item
// that other programs link, so those programs' panic locations keep their lines.

/// What came of a write that asked not to block.
enum Attempt {
    /// It ended, with what `write(2)` returns.
    Over(isize),
    /// `fd` is a pipe or socket with no room.
    Full,
    /// `fd` cannot be asked, as a terminal cannot.
    Refused,
}

/// Writes from `bytes` if that need not wait for a reader.
///
/// Which descriptors can be asked not to wait is for the system to say
/// ([`waits::write_nowait`]). One that can't be asked is judged by its type.
fn write_now(fd: i32, bytes: &[u8]) -> Attempt {
    let part = libc::iovec {
        iov_base: bytes.as_ptr().cast_mut().cast(),
        iov_len: bytes.len(),
    };
    // SAFETY: One `iovec` over `bytes`, which the call only reads. The offset -1 writes at the
    // current position.
    let n = unsafe { waits::write_nowait(fd, &part) };
    if n >= 0 {
        return Attempt::Over(n);
    }
    let error = Some(crate::platform::last_errno());
    let full = error == Some(libc::EAGAIN);
    // The flag can be refused with `EOPNOTSUPP` or `EINVAL`, and a sandbox can refuse the call
    // with `ENOSYS` or `EPERM`. A plain write repeats any error that is real.
    let refused = matches!(
        error,
        Some(libc::EOPNOTSUPP | libc::EINVAL | libc::ENOSYS | libc::EPERM)
    );
    if !full && !refused {
        return Attempt::Over(n);
    }
    match file_type(fd) {
        // The plain write reports what is wrong with the descriptor.
        None => Attempt::Over(write_blocking(fd, bytes)),
        // A file never waits for a reader, and a wait always calls it ready.
        Some(libc::S_IFREG | libc::S_IFBLK) => {
            FILES.fetch_or(file_bit(fd), Ordering::Relaxed);
            Attempt::Over(write_blocking(fd, bytes))
        }
        Some(libc::S_IFIFO | libc::S_IFSOCK) if full => Attempt::Full,
        Some(_) => Attempt::Refused,
    }
}

#[cold]
fn refuse_copy() -> isize {
    gc::throw_out_of_memory();
    // SAFETY: The address of this thread's `errno`.
    unsafe { *crate::platform::errno_location() = libc::ENOMEM };
    -1
}

/// Writes all of `copy`, waiting for a reader, and returns its length, or -1 with `errno` set.
/// `attempt` is what came of writing it at once.
///
/// Another task can change the caller's array while this one waits. The JVM sends what the array
/// held when the call began, so the bytes come from a copy.
fn write_copy(fd: i32, copy: Vec<u8>, mut attempt: Attempt) -> isize {
    let mut rest = &copy[..];
    let mut waited = false;
    loop {
        let n = match attempt {
            Attempt::Over(n) => n,
            // It reported room and still refuses the write. Waiting again would return at once
            // and spin. The write asks for the whole length, so that a datagram stays in one
            // piece.
            Attempt::Full if waited => write_blocking(fd, rest),
            Attempt::Full => {
                wait_for_room(fd);
                waited = true;
                attempt = write_now(fd, rest);
                continue;
            }
            // A large write can block even on a descriptor that is ready (select(2)). Linux
            // calls a pipe or terminal ready only while it has room for this much.
            Attempt::Refused => {
                wait_for_room(fd);
                write_blocking(fd, &rest[..rest.len().min(libc::PIPE_BUF)])
            }
        };
        if n >= 0 {
            rest = &rest[n as usize..];
        } else if crate::platform::last_errno() == libc::EINTR {
            // The shutdown begins before the retry, which then waits as the shutdown's waits do.
            begin_if_signalled();
        } else {
            return -1;
        }
        if rest.is_empty() {
            return isize::try_from(copy.len()).expect("an array's length fits");
        }
        waited = false;
        attempt = write_now(fd, rest);
    }
}

fn write_blocking(fd: i32, bytes: &[u8]) -> isize {
    // SAFETY: The call reads only `bytes`.
    unsafe { libc::write(fd, bytes.as_ptr().cast(), bytes.len()) }
}

fn wait_for_room(fd: i32) {
    wait(Wait::Ready {
        fd,
        events: libc::POLLOUT,
        root: ptr::null_mut(),
    });
}

/// The `S_IFMT` bits of `fd`, or `None` if `fstat` fails, as it does on a closed descriptor.
fn file_type(fd: i32) -> Option<libc::mode_t> {
    // SAFETY: A zeroed `stat` is valid, and `fstat` writes only into it.
    unsafe {
        let mut stat: libc::stat = mem::zeroed();
        (libc::fstat(fd, &mut stat) == 0).then_some(stat.st_mode & libc::S_IFMT)
    }
}

/// Whether an open of `path` can wait for good: a FIFO waits for its other end, and a terminal
/// for its line. A file, a folder, or a name that does not exist yet opens at once.
pub(crate) fn open_can_wait(path: &CStr) -> bool {
    // SAFETY: A zeroed `stat` is valid, `path` is a C string, and `stat` writes only into it.
    unsafe {
        let mut stat: libc::stat = mem::zeroed();
        stat_uninterrupted(path, &mut stat) == 0
            && !matches!(
                stat.st_mode & libc::S_IFMT,
                libc::S_IFREG | libc::S_IFDIR | libc::S_IFBLK
            )
    }
}

/// The runtime functions that switch tasks in a program that can register a hook: they wait
/// through [`Wait`], which lets the other tasks run during the shutdown.
pub const SWITCHING_WAITS: [&str; 6] = [
    "jrt_fd_read",
    "jrt_fd_write",
    "jrt_fs_open",
    "jrt_fs_read",
    "jrt_fs_write",
    "jrt_sleep",
];

/// Nonzero once a signal has arrived in a program that can register a hook, or the shutdown has
/// begun, until the process ends. Compiled polls read it as a byte and call [`jrt_signal_poll`]
/// while it is set.
#[unsafe(no_mangle)]
pub static JRT_POLL_REQUESTED: AtomicU8 = AtomicU8::new(0);

/// The handler of a program that can register a hook: [`on_signal`], and a request that the
/// compiled polls call the runtime. The shutdown clears the pending signal as it begins, and a
/// signal after that changes nothing.
extern "C" fn on_signal_with_polls(signal: c_int) {
    on_signal(signal);
    if JRT_PENDING_SIGNAL.load(Ordering::Relaxed) != 0 {
        JRT_POLL_REQUESTED.store(1, Ordering::Relaxed);
    }
}

/// Gives each signal that [`jrt_install_signal_handlers`] gave [`on_signal`] the handler
/// [`on_signal_with_polls`] instead. A signal before the swap comes before any hook is
/// registered, so it ends the process either way.
fn ask_polls_on_signal() {
    let plain = on_signal as extern "C" fn(c_int) as libc::sighandler_t;
    // SAFETY: As in `jrt_install_signal_handlers`; `on_signal_with_polls` calls only
    // async-signal-safe functions and stores to atomics.
    unsafe {
        let mut action: libc::sigaction = mem::zeroed();
        action.sa_sigaction = on_signal_with_polls as extern "C" fn(c_int) as libc::sighandler_t;
        for signal in SIGNALS {
            let mut installed: libc::sigaction = mem::zeroed();
            assert_eq!(libc::sigaction(signal, ptr::null(), &mut installed), 0);
            if installed.sa_sigaction == plain {
                assert_eq!(libc::sigaction(signal, &action, ptr::null_mut()), 0);
            }
        }
    }
}

/// The state of [`jrt_signals_hold`] and of a handler that is about to end the process. The low
/// byte is the first signal that came during a hold, or 0.
///
/// A hold and the decision to exit are one atomic step on this word, so they exclude each other.
/// Either the hold began first and every signal waits for the release, or a handler claimed the
/// exit first and no hold can begin.
pub(crate) static HOLD: AtomicU32 = AtomicU32::new(0);

/// A hold is in progress.
pub(crate) const HELD: u32 = 1 << 8;

/// A handler has decided to end the process with `_exit`.
const EXITING: u32 = 1 << 9;

thread_local! {
    /// The mask that held before [`jrt_signals_hold`], while it is held.
    static MASK_BEFORE_HOLD: std::cell::Cell<Option<libc::sigset_t>> =
        const { std::cell::Cell::new(None) };
}

/// Decides what a handler does with `signal`. Returns false when a hold keeps it for
/// [`jrt_signals_release`]. A handler that ends the process with `_exit` (`exits_now`) claims the
/// exit in the same step, so a hold that starts afterwards cannot begin.
///
/// The handler runs on any thread that does not block the signal, so a hold that only blocks its
/// own thread would not keep it out.
fn decide_signal(signal: c_int, exits_now: bool) -> bool {
    let mut state = HOLD.load(Ordering::SeqCst);
    loop {
        let next = if state & HELD != 0 {
            // Only the first signal is kept, as the first signal decides the status.
            if state & 0xff == 0 {
                state | signal as u32
            } else {
                state
            }
        } else if exits_now && state & EXITING == 0 {
            state | EXITING
        } else {
            return true;
        };
        match HOLD.compare_exchange_weak(state, next, Ordering::SeqCst, Ordering::SeqCst) {
            Ok(_) if state & HELD != 0 => return false,
            Ok(_) => return true,
            Err(now) => state = now,
        }
    }
}

/// Starts a hold. Returns false when a handler has already claimed the exit, in which case the
/// process is about to end and no hold begins.
fn begin_hold() -> bool {
    match HOLD.compare_exchange(0, HELD, Ordering::SeqCst, Ordering::SeqCst) {
        Ok(_) => true,
        Err(state) if state & EXITING != 0 => false,
        Err(_) => panic!("signals are already held"),
    }
}

/// Holds `SIGHUP`, `SIGINT` and `SIGTERM` until [`jrt_signals_release`], so that a short run of
/// library calls ends before a signal can stop the program in the middle of it. A signal that
/// arrives meanwhile, on any thread, waits and is handled at the release. When a handler has
/// already decided to end the process, the call does not return.
///
/// The run must not wait, because a held signal cannot wake a wait. Holds do not nest.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_signals_hold() {
    if !begin_hold() {
        // A handler on another thread is ending the process, so no library call may start.
        loop {
            // SAFETY: `pause` has no preconditions.
            unsafe { libc::pause() };
        }
    }
    // Blocking this thread's signals as well means no handler interrupts its system calls.
    let mut held = empty_set();
    let mut before = empty_set();
    // SAFETY: Both sets are live and initialized.
    unsafe {
        for signal in SIGNALS {
            libc::sigaddset(&mut held, signal);
        }
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_BLOCK, &held, &mut before),
            0
        );
    }
    MASK_BEFORE_HOLD.set(Some(before));
}

/// Ends the hold of [`jrt_signals_hold`] and handles the signal that came during it, if any,
/// before it returns.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_signals_release() {
    let before = MASK_BEFORE_HOLD
        .take()
        .expect("signals are released only after they are held");
    let kept = HOLD.swap(0, Ordering::SeqCst) & 0xff;
    if kept != 0 {
        let signal = kept as c_int;
        if RUNNER.load(Ordering::Relaxed).is_null() {
            on_signal(signal);
        } else {
            on_signal_with_polls(signal);
        }
    }
    restore_mask(&before);
}

// These items serve programs with hooks and `--run`; the compiler names them in place of the
// adjacent entries, after all items linked into other programs, preserving their bytes.

/// [`jrt_set_shutdown_runner`] for a program whose opens a timer can interrupt. It publishes the
/// runner, and gives each signal [`on_signal_ticking`] and what ends a call in flight for it. A
/// signal before the swap comes before any hook is registered, so it ends the process either way.
///
/// # Safety
/// As for [`jrt_set_shutdown_runner`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_set_shutdown_runner_ticking(runner: *const ()) {
    waits::install();
    RUNNER.store(runner.cast_mut(), Ordering::Relaxed);
    let plain = on_signal as extern "C" fn(c_int) as libc::sighandler_t;
    let ticking = handler_ticking();
    // SAFETY: As in `jrt_install_signal_handlers`; `on_signal_ticking` calls only
    // async-signal-safe functions and stores to atomics.
    unsafe {
        let mut action: libc::sigaction = mem::zeroed();
        action.sa_sigaction = ticking;
        action.sa_flags = libc::SA_SIGINFO;
        for (signal, interrupt) in SIGNALS.into_iter().zip(waits::interrupts()) {
            let mut installed: libc::sigaction = mem::zeroed();
            assert_eq!(libc::sigaction(signal, ptr::null(), &mut installed), 0);
            if installed.sa_sigaction == plain {
                assert_eq!(libc::sigaction(signal, &action, ptr::null_mut()), 0);
            } else if installed.sa_sigaction != ticking {
                continue;
            }
            interrupt.prepare(signal);
        }
    }
}

/// The handler of a program that can register a hook: [`on_signal`], and a request that the
/// compiled polls call the runtime. A signal that comes while an `open` or a write is in the
/// system also asks for that call to end.
///
/// A tick is the same signal, sent to end such a call, and changes nothing else. `info` is null
/// when [`jrt_signals_release_hooked`] calls.
pub(crate) extern "C" fn on_signal_ticking(
    signal: c_int,
    info: *mut libc::siginfo_t,
    _context: *mut libc::c_void,
) {
    // The handler can interrupt code between a system call and its look at `errno`.
    let saved = errno();
    let interrupt = waits::interrupt_of(signal);
    // SAFETY: The kernel gives an `SA_SIGINFO` handler a live `siginfo_t`, or `info` is null.
    if !unsafe { interrupt.take_tick(signal, info) } {
        on_signal(signal);
        // Pairs with the fences in `waits::enter` and the writes that may wait, so that either
        // the call is known here to be in flight or it sees the signal.
        std::sync::atomic::fence(Ordering::SeqCst);
        if JRT_PENDING_SIGNAL.load(Ordering::Relaxed) != 0 {
            JRT_POLL_REQUESTED.store(1, Ordering::Relaxed);
            interrupt.ask(signal);
        }
    }
    // SAFETY: `__errno_location` points at this thread's `errno`.
    unsafe { *crate::platform::errno_location() = saved };
}

/// The address of [`on_signal_ticking`].
pub(crate) fn handler_ticking() -> libc::sighandler_t {
    on_signal_ticking as extern "C" fn(c_int, *mut libc::siginfo_t, *mut libc::c_void)
        as libc::sighandler_t
}

/// [`jrt_signals_release`] for a program whose signals have [`on_signal_ticking`].
#[unsafe(no_mangle)]
pub extern "C" fn jrt_signals_release_hooked() {
    let before = MASK_BEFORE_HOLD
        .take()
        .expect("signals are released only after they are held");
    let kept = HOLD.swap(0, Ordering::SeqCst) & 0xff;
    if kept != 0 {
        let signal = kept as c_int;
        if RUNNER.load(Ordering::Relaxed).is_null() {
            on_signal(signal);
        } else {
            on_signal_ticking(signal, ptr::null_mut(), ptr::null_mut());
        }
    }
    restore_mask(&before);
}

/// The installer under `--run`, which can run one program after another in one process. A tick
/// can be on its way from an earlier run, so a signal that may have one only ever gets
/// [`on_signal_ticking`], whatever a host has set in between. Everything else is as in
/// [`jrt_install_signal_handlers`].
pub extern "C" fn reinstall_signal_handlers() {
    // SAFETY: A zeroed `sigaction` has no flags and an empty mask. Every pointer is to a live
    // local, and each handler calls only async-signal-safe functions.
    unsafe {
        let mut action: libc::sigaction = mem::zeroed();
        action.sa_sigaction = on_signal as extern "C" fn(c_int) as libc::sighandler_t;
        let mut ticking = action;
        ticking.sa_sigaction = handler_ticking();
        ticking.sa_flags = libc::SA_SIGINFO;
        let mut handled = empty_set();
        for (signal, interrupt) in SIGNALS.into_iter().zip(waits::interrupts()) {
            let mut old: libc::sigaction = mem::zeroed();
            assert_eq!(libc::sigaction(signal, ptr::null(), &mut old), 0);
            if old.sa_sigaction == libc::SIG_IGN {
                continue;
            }
            let chosen = if interrupt.may_tick() {
                &ticking
            } else {
                &action
            };
            assert_eq!(libc::sigaction(signal, chosen, ptr::null_mut()), 0);
            libc::sigaddset(&mut handled, signal);
        }
        // The JVM stops on a signal that was blocked when it started.
        let unblocked = libc::pthread_sigmask(libc::SIG_UNBLOCK, &handled, ptr::null_mut());
        assert_eq!(unblocked, 0);

        action.sa_sigaction = on_failed_write as extern "C" fn(c_int) as libc::sighandler_t;
        action.sa_flags = libc::SA_RESTART;
        for signal in FAILED_WRITE {
            assert_eq!(libc::sigaction(signal, &action, ptr::null_mut()), 0);
        }
    }
}

/// Takes back what an open of an earlier run may have left: the flag, then each tick that may be
/// on its way. `--run` calls this on both sides of a program, before the reset.
pub fn stop_ticks() {
    waits::stop_ticks();
}

/// Leaves what an open that never returned would: the flag set, and `SIGTERM`'s timer armed an
/// hour ahead. For the test of what `--run` takes back around a program.
#[doc(hidden)]
pub fn leave_an_open_armed() {
    assert!(waits::leave_an_open_armed(), "the test's timer is set");
}

/// Sets `SIGTERM`'s timer to fire once, `millis` from now, with no record of it, as a refused
/// stop can leave it. For the test of two runs in one process.
#[doc(hidden)]
pub fn leave_a_stale_tick(millis: u32) {
    assert!(
        waits::leave_a_stale_tick(millis),
        "a run made the timer, and it is set"
    );
}

/// How many of the timers exist, and whether an open's flag is set or one of them is running.
/// For the tests of `--run`.
#[doc(hidden)]
pub fn open_tick_state() -> (usize, bool) {
    waits::open_tick_state().expect("a timer that exists can be read")
}

/// The entry of `each` that is `signal`'s, where `each` has one for each of the [`SIGNALS`], in
/// their order.
#[cfg_attr(macos_waits, expect(dead_code, reason = "for the timers"))]
pub(crate) fn for_signal<T>(each: &'static [T; 3], signal: c_int) -> &'static T {
    &each[SIGNALS
        .iter()
        .position(|&handled| handled == signal)
        .expect("the handler is installed for these signals only")]
}

/// `stat` of `path`, made again while a signal interrupts it. It asks here, where the call's own
/// result says whether it failed, so no `errno` that a success or another task left is read.
fn stat_uninterrupted(path: &CStr, stat: &mut libc::stat) -> c_int {
    loop {
        // SAFETY: `path` is a C string, and `stat` writes only into `stat`.
        let result = unsafe { libc::stat(path.as_ptr(), stat) };
        if result == 0 || errno() != libc::EINTR {
            return result;
        }
    }
}

pub(crate) fn errno() -> c_int {
    // SAFETY: `__errno_location` points at this thread's `errno`.
    unsafe { *crate::platform::errno_location() }
}

/// Makes `call`, a system call that can wait for good and that a signal interrupts, until it
/// ends in something other than `EINTR`. Returns its result, or its `errno`. `look` runs before
/// each attempt and acts on a pending signal.
///
/// A signal that lands at any instruction after the look ends the wait, unless the system
/// refuses what would end it or shutdown has begun. One that comes before the call is entered
/// ([`waits::enter`]) is found by the second look there. A later one has the handler end the
/// call. With no hook registered a signal ends the process in the handler, and there is nothing
/// to do.
///
/// In a callback from C the call is made whatever is pending, and a first signal does not end it.
///
/// A signal goes to the main thread when it can, so an open on another thread of a host process
/// is not sure to be interrupted.
pub(crate) fn call_interruptibly(
    mut look: impl FnMut(),
    mut call: impl FnMut() -> c_int,
) -> Result<c_int, c_int> {
    loop {
        look();
        // In a callback the signal waits for C to return, so it must not keep the call from being made.
        let deferred = signals_are_deferred() && !gc::in_callback();
        if deferred && !waits::enter() {
            continue;
        }
        let result = call();
        let error = if result < 0 { errno() } else { 0 };
        if deferred {
            waits::leave();
        }
        if result >= 0 {
            return Ok(result);
        }
        if error != libc::EINTR {
            return Err(error);
        }
    }
}

// The items below are what the writes of a program with a shutdown runner
// ([`waits::write_hooked`]) need on every system.

/// What a write returned: the count, or `errno` as the call left it.
/// It is kept apart from `errno`, which later calls overwrite.
pub(crate) type Wrote = Result<usize, c_int>;

/// What a write asks of the task paths about the hooks ([`Wait::Hooks`]).
#[cfg_attr(macos_waits, expect(dead_code, reason = "for Linux's writes"))]
pub(crate) enum Hooks<'a> {
    /// Set to the signal of a signal shutdown under way while a ready hook waits for the running
    /// task.
    Awaiting(&'a mut Option<c_int>),
    /// Give the ready hooks a turn before the running task goes on.
    Turn,
}

/// The signal of a signal shutdown under way while a ready hook waits for the running task, or
/// 0. It fires the scheduler's expired timers first.
#[cfg_attr(macos_waits, expect(dead_code, reason = "for Linux's writes"))]
pub(crate) fn hook_awaits_turn() -> c_int {
    if !begun() {
        return 0;
    }
    let mut signal = None;
    wait(Wait::Hooks(Hooks::Awaiting(&mut signal)));
    signal.unwrap_or(0)
}

/// `wrote` as `write(2)` returns it, with `errno` set for a failure.
/// The hooked writes of both systems return through it.
pub(crate) fn returned(wrote: Wrote) -> isize {
    match wrote {
        Ok(n) => isize::try_from(n).expect("a write's count fits"),
        Err(error) => {
            // SAFETY: The address of this thread's `errno`.
            unsafe { *crate::platform::errno_location() = error };
            -1
        }
    }
}

/// [`gc::throw_out_of_memory`] for [`waits::write_hooked`]. A call of that function from there
/// changes how it is inlined into the allocation entries that every program links.
/// It leaves `errno` to the caller.
#[cold]
#[inline(never)]
pub(crate) fn refuse_hooked_copy() {
    let meta = gc::runtime_class_meta(|m| m.oom);
    crate::throw_vm_error(
        meta,
        "java.lang.OutOfMemoryError",
        Some(format_args!("Java heap space")),
    );
}

/// `rest` without the `moved` bytes that a write's count says are gone.
/// A write goes on from that count and from nothing else.
pub(crate) fn after(rest: &[u8], moved: usize) -> &[u8] {
    &rest[moved..]
}

/// Waits for room in `fd`. Just after the hooks' turn it looks first and goes on if there is
/// room, so that a turn at each slice's end cannot keep the write from ever being made.
/// macOS looks for room itself and passes false.
pub(crate) fn wait_for_room_hooked(fd: i32, turned: bool) {
    if turned {
        let mut poll = Source {
            fd,
            events: libc::POLLOUT,
            revents: 0,
        };
        let now = libc::timespec {
            tv_sec: 0,
            tv_nsec: 0,
        };
        // With no mask the wait leaves the thread's signals as they are.
        if waits::wait_masked(std::slice::from_mut(&mut poll), Some(&now), None) > 0 {
            return;
        }
    }
    wait(Wait::Ready {
        fd,
        events: libc::POLLOUT,
        root: ptr::null_mut(),
    });
}

/// Gives the test what a program that can register a hook has once it registers one: the
/// task paths that wait for it, and a hook. Dropping it resets the runtime.
#[cfg(test)]
#[must_use]
pub(crate) fn hook_program() -> impl Drop {
    struct Reset;
    impl Drop for Reset {
        fn drop(&mut self) {
            crate::reset_runtime();
        }
    }
    extern "C" fn no_runner(_: *mut gc::JrtObjectHeader) {
        panic!("the test starts no task");
    }
    crate::reset_runtime();
    // SAFETY: No tables: both lengths are 0.
    unsafe { gc::jrt_gc_init_stack_maps(ptr::null(), 0, ptr::null(), 0) };
    // SAFETY: The test starts no task, so the runner is never called.
    unsafe {
        crate::tasks::jrt_set_task_runner(
            no_runner as *const (),
            0,
            &crate::tasks::JRT_HOOK_TASK_PATHS,
            0,
            0,
        );
    }
    jrt_set_shutdown_hook_count(1);
    Reset
}

/// A new file in memory, under a descriptor this process has not written to.
#[cfg(all(test, target_os = "linux"))]
pub(crate) fn memory_file() -> std::os::fd::OwnedFd {
    use std::os::fd::FromRawFd;
    // SAFETY: The name is NUL-terminated, and the new descriptor has no other owner.
    unsafe { std::os::fd::OwnedFd::from_raw_fd(libc::memfd_create(c"written".as_ptr(), 0)) }
}

/// A new file that no folder names, under a descriptor this process has not written to. macOS has
/// no files in memory.
#[cfg(all(test, not(target_os = "linux")))]
pub(crate) fn memory_file() -> std::os::fd::OwnedFd {
    use std::os::fd::FromRawFd;
    let mut path = std::env::temp_dir()
        .join("brolga-written-XXXXXX")
        .into_os_string()
        .into_encoded_bytes();
    path.push(0);
    // SAFETY: `path` is a NUL-terminated template that `mkstemp` fills in place, `unlink` reads
    // it back, and the new descriptor has no other owner.
    unsafe {
        let fd = libc::mkstemp(path.as_mut_ptr().cast());
        assert!(fd >= 0, "{}", std::io::Error::last_os_error());
        assert_eq!(libc::unlink(path.as_ptr().cast()), 0);
        std::os::fd::OwnedFd::from_raw_fd(fd)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    #[cfg_attr(miri, ignore = "fork and process exit need the OS")]
    fn foreign_exits_keep_registered_files() {
        const CHILD_PATH: &str = "BROLGA_DELETE_EXIT_TEST_PATH";
        if let Ok(path) = std::env::var(CHILD_PATH) {
            let path = std::ffi::CString::new(path).expect("the test path has no NUL");
            register_delete(&path);
            // SAFETY: `exit` has no preconditions and ends the child process.
            unsafe { libc::exit(5) };
        }
        let _guard = gc::TEST_LOCK
            .lock()
            .unwrap_or_else(|error| error.into_inner());
        crate::reset_runtime();
        let stamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .expect("the clock is after the Unix epoch")
            .as_nanos();
        let dir =
            std::env::temp_dir().join(format!("brolga-delete-exit-{}-{stamp}", std::process::id()));
        std::fs::create_dir(&dir).expect("create the test directory");
        let file = dir.join("kept");
        std::fs::write(&file, b"kept").expect("create the test file");
        let name = file.to_str().expect("the test path is UTF-8");
        let child = std::process::Command::new(std::env::current_exe().expect("the test binary"))
            .args([
                "--exact",
                "shutdown::tests::foreign_exits_keep_registered_files",
            ])
            .env(CHILD_PATH, name)
            .output()
            .expect("run the native-exit child");
        assert_eq!(child.status.code(), Some(5));
        assert!(file.exists(), "native process exit keeps the file");

        #[cfg(not(jrt_asan))]
        {
            let path = std::ffi::CString::new(name).expect("the test path has no NUL");
            register_delete(&path);
            // SAFETY: The child immediately calls `exit`; it touches no Rust state after the fork.
            let pid = unsafe { libc::fork() };
            assert!(pid >= 0, "fork succeeded");
            if pid == 0 {
                // SAFETY: `exit` has no preconditions and ends the child process.
                unsafe { libc::exit(7) };
            }
            let mut status = 0;
            // SAFETY: `pid` is the live child and `status` is a writable local.
            assert_eq!(unsafe { libc::waitpid(pid, &mut status, 0) }, pid);
            assert_eq!(status, 7 << 8);
            assert!(
                file.exists(),
                "the forked child's exit keeps the parent's file"
            );
        }
        crate::reset_runtime();
        std::fs::remove_file(&file).expect("remove the test file");
        std::fs::remove_dir(&dir).expect("remove the test directory");
    }

    #[test]
    fn a_sleep_asks_for_exactly_the_length_it_was_given() {
        assert_eq!(sleep_length(0, 1), Duration::from_nanos(1));
        assert_eq!(sleep_length(0, 999_999), Duration::from_nanos(999_999));
        assert_eq!(sleep_length(2, 500_000_000), Duration::from_millis(2_500));
        assert_eq!(
            sleep_length(i64::MAX, 999_999_999).as_secs(),
            i64::MAX as u64
        );
    }

    #[test]
    fn the_time_left_follows_an_injected_clock_with_no_rounding() {
        let left = |length: Duration, elapsed: Duration| {
            let spec = sleep_left(length, elapsed);
            (spec.tv_sec, spec.tv_nsec)
        };
        let one_ns = Duration::from_nanos(1);
        assert_eq!(left(one_ns, Duration::ZERO), (0, 1));
        assert_eq!(left(one_ns, one_ns), (0, 0));
        assert_eq!(left(one_ns, Duration::from_secs(5)), (0, 0));
        let long = Duration::new(3, 250);
        assert_eq!(left(long, Duration::ZERO), (3, 250));
        assert_eq!(left(long, Duration::new(1, 300)), (1, 999_999_950));
        assert_eq!(left(Duration::MAX, Duration::ZERO).0, libc::time_t::MAX);
    }

    #[test]
    fn with_a_hook_the_first_signal_is_kept_until_the_shutdown_begins() {
        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset();
        jrt_set_shutdown_hook_count(1);
        on_signal(libc::SIGTERM);
        on_signal(libc::SIGINT);
        assert_eq!(
            i32::from(JRT_PENDING_SIGNAL.load(Ordering::Relaxed)),
            libc::SIGTERM
        );
        reset();
    }

    #[test]
    fn a_signal_changes_nothing_once_the_shutdown_has_begun() {
        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset();
        BEGUN.store(true, Ordering::Relaxed);
        // With no hook this would end the test process, were the shutdown not under way.
        on_signal(libc::SIGTERM);
        assert_eq!(JRT_PENDING_SIGNAL.load(Ordering::Relaxed), 0);
        reset();
    }

    #[test]
    fn a_program_with_no_hook_reads_without_waiting() {
        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset();
        // No wait on descriptor -1 would ever end.
        before_read(-1, ptr::null_mut());
    }

    #[test]
    fn with_a_hook_a_close_waits_for_the_transfers_on_its_descriptor() {
        use std::os::fd::IntoRawFd;

        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let _program = hook_program();
        let (reader, writer) = std::io::pipe().expect("a pipe opens");
        let (reader, writer) = (reader.into_raw_fd(), writer.into_raw_fd());

        // The file a number names. Another test can take a number as soon as it is closed, so
        // only the pipe's own inode, which both ends share, tells whether an end is still open.
        #[cfg(not(miri))]
        let file = |fd| {
            // SAFETY: A zeroed `stat` is valid, and `fstat` writes only into it.
            unsafe {
                let mut stat: libc::stat = mem::zeroed();
                (libc::fstat(fd, &mut stat) == 0).then_some((stat.st_dev, stat.st_ino))
            }
        };

        // Miri refuses `fstat` under isolation. It runs one test at a time, so no other test
        // takes a number and an open number is enough.
        #[cfg(miri)]
        // SAFETY: `F_GETFD` reads no memory.
        let file = |fd| (unsafe { libc::fcntl(fd, libc::F_GETFD) } >= 0).then_some(());

        let pipe = file(reader).expect("the reader is open");
        let open = |fd| file(fd) == Some(pipe);

        let first = Transfer::begin(reader);
        let second = Transfer::begin(reader);
        assert_eq!(close(reader), 0);
        drop(first);
        assert!(open(reader), "a second transfer is under way");
        assert_eq!(close(writer), 0);
        assert!(!open(writer), "no transfer uses the other descriptor");
        drop(second);
        assert!(!open(reader), "the last transfer has ended");
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri has no pwritev2")]
    fn with_a_hook_pipes_sockets_and_files_get_every_byte_in_order() {
        use std::{
            io::{Read, Seek},
            os::{fd::AsRawFd, unix::net::UnixStream},
        };

        fn write_all(fd: i32, mut bytes: &[u8]) {
            // Lengths on both sides of `PIPE_BUF`, and one that no buffer holds at once.
            for len in [1, 4095, 4096, 4097, 65_536, usize::MAX].iter().cycle() {
                if bytes.is_empty() {
                    return;
                }
                let ask = bytes.len().min(*len);
                // SAFETY: `bytes` holds at least `ask` bytes.
                let n = unsafe { write(fd, bytes.as_ptr(), ask) };
                assert!(n > 0, "write: {}", std::io::Error::last_os_error());
                bytes = &bytes[n as usize..];
            }
        }

        /// Writes `sent` to `writer` while another thread reads `reader`, late enough that the
        /// writer finds it full.
        fn through(mut reader: impl Read + Send, writer: impl AsRawFd, sent: &[u8]) -> Vec<u8> {
            std::thread::scope(|scope| {
                let received = scope.spawn(move || {
                    std::thread::sleep(std::time::Duration::from_millis(20));
                    let mut received = Vec::new();
                    reader.read_to_end(&mut received).expect("read");
                    received
                });
                write_all(writer.as_raw_fd(), sent);
                drop(writer);
                received.join().expect("the reader panicked")
            })
        }

        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset();
        let _program = hook_program();
        let sent: Vec<u8> = (0..3_000_000).map(|i| (i % 251) as u8).collect();

        let (reader, writer) = std::io::pipe().expect("pipe");
        assert!(through(reader, writer, &sent) == sent, "through a pipe");
        let (reader, writer) = UnixStream::pair().expect("socket pair");
        assert!(through(reader, writer, &sent) == sent, "through a socket");

        let mut file = std::fs::File::from(memory_file());
        write_all(file.as_raw_fd(), &sent);
        file.rewind().expect("rewind");
        let mut stored = Vec::new();
        file.read_to_end(&mut stored).expect("read");
        assert!(stored == sent, "into a file");

        reset();
    }

    fn write_a_byte(fd: i32) {
        // SAFETY: One readable byte.
        assert_eq!(unsafe { write(fd, b"x".as_ptr(), 1) }, 1);
    }

    fn remembered_as_file(fd: i32) -> bool {
        FILES.load(Ordering::Relaxed) & file_bit(fd) != 0
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri has no pwritev2")]
    #[cfg_attr(macos_waits, ignore = "only Linux marks a file at its first write")]
    fn a_closed_descriptor_is_forgotten_before_its_number_is_used_again() {
        use std::{
            io::Read,
            os::fd::{AsRawFd, FromRawFd, IntoRawFd, OwnedFd},
        };

        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset();
        let _program = hook_program();
        // A number high enough that no other test takes it while this one has it free.
        const NUMBER: i32 = 60;
        let at_number = |fd: i32| {
            // SAFETY: `F_DUPFD` takes a descriptor and a number, and returns one nothing owns.
            let copy = unsafe { libc::fcntl(fd, libc::F_DUPFD, NUMBER) };
            assert_eq!(copy, NUMBER, "descriptor {NUMBER} is free");
            // SAFETY: As above.
            unsafe { OwnedFd::from_raw_fd(copy) }
        };

        let file = at_number(memory_file().as_raw_fd()).into_raw_fd();
        assert!(!remembered_as_file(file));
        write_a_byte(file);
        assert!(remembered_as_file(file));
        assert_eq!(crate::fs::jrt_fs_close(file), 0);
        assert!(!remembered_as_file(NUMBER));

        // The same number now names a pipe, and is written as one.
        let (mut reader, writer) = std::io::pipe().expect("pipe");
        let reused = at_number(writer.as_raw_fd());
        drop(writer);
        write_a_byte(reused.as_raw_fd());
        assert!(!remembered_as_file(NUMBER));
        drop(reused);
        let mut received = Vec::new();
        reader.read_to_end(&mut received).expect("read");
        assert_eq!(received, b"x");
        reset();
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri has no pwritev2")]
    #[cfg_attr(macos_waits, ignore = "only Linux marks a file at its first write")]
    fn a_duplicate_of_a_remembered_file_is_judged_for_itself() {
        use std::os::fd::AsRawFd;

        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset();
        let _program = hook_program();
        let file = memory_file();
        write_a_byte(file.as_raw_fd());
        let duplicate = file.try_clone().expect("dup");
        assert!(!remembered_as_file(duplicate.as_raw_fd()));
        write_a_byte(duplicate.as_raw_fd());
        assert!(remembered_as_file(duplicate.as_raw_fd()));
        reset();
    }

    /// `dup2` and `dup3` make an open number name something else without closing it, which would
    /// leave its bit in `FILES` wrong. Whoever adds either must forget the number there. The one
    /// call is `discard`'s, which `close_now` reaches after forgetting the number.
    #[test]
    #[cfg_attr(miri, ignore = "Miri does not read the source folder")]
    fn the_runtime_rebinds_only_a_number_it_has_forgotten() {
        let calls = [concat!("libc::", "dup2"), concat!("libc::", "dup3")];
        let mut found = Vec::new();
        for path in crate::runtime_sources() {
            let text = std::fs::read_to_string(&path).expect("read a source");
            for call in calls {
                for _ in text.matches(call) {
                    let name = path.file_name().expect("a source file");
                    found.push((name.to_string_lossy().into_owned(), call));
                }
            }
        }
        assert_eq!(found, [("shutdown.rs".to_owned(), calls[0])]);
    }

    fn stop_signals_blocked() -> Vec<bool> {
        let mut mask = empty_set();
        // SAFETY: A null set changes nothing, and `mask` is live.
        let read = unsafe { libc::pthread_sigmask(libc::SIG_BLOCK, ptr::null(), &mut mask) };
        assert_eq!(read, 0);
        // SAFETY: `mask` was filled by `pthread_sigmask`.
        SIGNALS
            .map(|signal| unsafe { libc::sigismember(&mask, signal) } == 1)
            .to_vec()
    }

    /// Clears an exit claim, which only a test may do: the process this stands for would have
    /// ended.
    fn forget_exit() {
        HOLD.store(0, Ordering::SeqCst);
    }

    /// A handler that runs on another thread, which the hold does not mask, still leaves the
    /// signal until the release. A second signal during the hold changes nothing, and the release
    /// raises the first one once.
    #[test]
    #[cfg_attr(miri, ignore = "Miri cannot call sigemptyset")]
    fn a_signal_handled_on_another_thread_waits_for_the_release() {
        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let _hooks = hook_program();
        jrt_signals_hold();
        std::thread::spawn(|| {
            on_signal(libc::SIGTERM);
            on_signal(libc::SIGINT);
        })
        .join()
        .expect("the handler returns");
        assert_eq!(JRT_PENDING_SIGNAL.load(Ordering::Relaxed), 0);
        jrt_signals_release();
        assert_eq!(
            JRT_PENDING_SIGNAL.load(Ordering::Relaxed),
            libc::SIGTERM as u8
        );
        assert_eq!(HOLD.load(Ordering::SeqCst), 0);
        // A signal after the release is handled as it comes.
        reset();
        jrt_set_shutdown_hook_count(1);
        on_signal(libc::SIGINT);
        assert_eq!(
            JRT_PENDING_SIGNAL.load(Ordering::Relaxed),
            libc::SIGINT as u8
        );
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri cannot call sigemptyset")]
    fn held_signals_stay_blocked_until_released() {
        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        let before = stop_signals_blocked();
        jrt_signals_hold();
        assert_eq!(stop_signals_blocked(), [true; 3]);
        jrt_signals_release();
        assert_eq!(stop_signals_blocked(), before);
        assert_eq!(HOLD.load(Ordering::SeqCst), 0);
    }

    /// A handler that ends the process and a hold that starts a library window exclude each other
    /// in either order, so a process cannot exit after a file has been set aside.
    #[test]
    fn a_hold_and_an_exiting_handler_exclude_each_other() {
        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        forget_exit();

        // The handler decides first. No hold begins afterwards, and a reset between two runs of
        // a process that hosts the runtime does not forget the claim.
        assert!(decide_signal(libc::SIGTERM, true));
        assert_eq!(HOLD.load(Ordering::SeqCst), EXITING);
        reset();
        assert_eq!(HOLD.load(Ordering::SeqCst), EXITING);
        assert!(!begin_hold());
        forget_exit();

        // The hold begins first. The handler leaves its signal for the release.
        assert!(begin_hold());
        assert!(!decide_signal(libc::SIGHUP, true));
        assert!(!decide_signal(libc::SIGTERM, true));
        assert_eq!(HOLD.load(Ordering::SeqCst), HELD | libc::SIGHUP as u32);
        reset();
        assert_eq!(HOLD.load(Ordering::SeqCst), 0);

        // A handler that only records a signal for a hook takes no part in the exclusion.
        assert!(decide_signal(libc::SIGINT, false));
        assert!(begin_hold());
        forget_exit();

        // Raced on real threads, exactly one side wins each round.
        for _ in 0..2000 {
            let barrier = std::sync::Barrier::new(2);
            let (held, exits) = std::thread::scope(|scope| {
                let handler = scope.spawn(|| {
                    barrier.wait();
                    decide_signal(libc::SIGTERM, true)
                });
                barrier.wait();
                let held = begin_hold();
                (held, handler.join().expect("the handler returns"))
            });
            // `exits` is true when the handler claimed the exit, false when it was kept.
            assert_ne!(
                held, exits,
                "a hold and an exit both happened or neither did"
            );
            forget_exit();
        }
    }

    #[test]
    fn an_open_looks_again_for_a_signal_that_came_after_its_look() {
        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
        reset();
        jrt_set_shutdown_hook_count(1);
        let (mut looks, mut calls) = (0, 0);
        let opened = call_interruptibly(
            || {
                looks += 1;
                // The first look ends just before a signal lands, and the second acts on it.
                let pending = if looks == 1 { libc::SIGTERM } else { 0 };
                JRT_PENDING_SIGNAL.store(pending as u8, Ordering::SeqCst);
            },
            || {
                calls += 1;
                7
            },
        );
        assert_eq!((looks, calls, opened), (2, 1, Ok(7)));
        reset();
    }
}
