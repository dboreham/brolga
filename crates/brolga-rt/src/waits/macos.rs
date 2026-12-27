//! `pselect`, the alarm and ticked writes, under the names Linux gives its own.
//!
//! Its tests run it on Linux, where `pselect` and the clock go by other names.

use std::{
    ffi::c_void,
    mem,
    os::fd::{AsRawFd, FromRawFd, IntoRawFd, OwnedFd},
    ptr,
    sync::{
        Mutex, MutexGuard,
        atomic::{AtomicI32, AtomicUsize, Ordering::Relaxed, Ordering::SeqCst},
    },
};

use libc::c_int;

use super::{
    Source,
    alarm::{Alarm, Bell},
};
use crate::gc;
use crate::shutdown::{
    FILES, Hooks, JRT_PENDING_SIGNAL, Wait, Wrote, after, begin_if_signalled, begun, empty_set,
    errno, file_bit, ready_now, refuse_hooked_copy, returned, signals_are_deferred, wait,
    wait_for_room_hooked,
};

/// Marks a runtime that runs this file on Linux, for the tests. `scripts/dist_check.py` refuses a
/// release that holds it.
#[cfg(all(target_os = "linux", feature = "test-macos-waits"))]
#[unsafe(no_mangle)]
pub static JRT_TEST_MACOS_WAITS: u8 = 1;

/// The clock of Rust's `Instant`. It stops while the machine sleeps.
#[cfg(target_os = "macos")]
const CLOCK: libc::clockid_t = libc::CLOCK_UPTIME_RAW;
#[cfg(target_os = "linux")]
const CLOCK: libc::clockid_t = libc::CLOCK_MONOTONIC;

/// Reads the clock that sleeps and `System.nanoTime` count by into `now`, and returns what
/// `clock_gettime` does.
#[inline(always)]
pub(crate) fn clock(now: &mut libc::timespec) -> c_int {
    // SAFETY: `now` is a valid out-pointer.
    unsafe { libc::clock_gettime(CLOCK, now) }
}

unsafe extern "C" {
    /// `pselect` with no limit of 1024 descriptors, where a set is as long as `count` needs
    /// (select(2)).
    #[cfg_attr(target_os = "macos", link_name = "pselect$DARWIN_EXTSN")]
    #[cfg_attr(target_os = "linux", link_name = "pselect")]
    fn pselect_unlimited(
        count: c_int,
        read: *mut u32,
        write: *mut u32,
        error: *mut u32,
        limit: *const libc::timespec,
        mask: *const libc::sigset_t,
    ) -> c_int;
}

/// The words of a set of descriptors below `FD_SETSIZE`, which needs no allocation.
const SHORT: usize = libc::FD_SETSIZE / 32;

/// The longest limit given to one wait, in seconds, since `pselect` refuses a long one. A caller
/// whose time is not up waits again.
const LONGEST_WAIT: libc::time_t = 86_400;

/// How long to wait before a kernel that is short of memory is asked again, in nanoseconds.
const RETRY_NANOS: libc::c_long = 1_000_000;

/// Waits until a source is ready or has an error, or `limit` passes, and returns what `ppoll`
/// does on Linux. `mask` is the thread's signal mask for as long as the call waits, and with
/// none the mask stays as it is.
pub(crate) fn wait_masked(
    sources: &mut [Source],
    limit: Option<&libc::timespec>,
    mask: Option<&libc::sigset_t>,
) -> c_int {
    let mut closed = 0;
    let mut count = 0;
    for source in sources.iter_mut() {
        source.revents = 0;
        if source.fd < 0 {
            continue;
        }
        // A closed descriptor has to count as ready, so that the transfer reports it. `pselect`
        // would refuse its number, or ignore it past the end of the process's table.
        // SAFETY: `F_GETFD` only reads.
        if unsafe { libc::fcntl(source.fd, libc::F_GETFD) } < 0 {
            source.revents = libc::POLLNVAL;
            closed += 1;
        } else {
            count = count.max(source.fd + 1);
        }
    }
    if closed > 0 {
        return closed;
    }

    let words = usize::try_from(count)
        .expect("a count of descriptors is not negative")
        .div_ceil(32);
    let mut short = [0u32; 2 * SHORT];
    let mut long = Vec::new();
    let sets = if words <= SHORT {
        &mut short[..]
    } else {
        // Rounded up for a kernel that reads and writes a set in units of 8 bytes, as Linux does.
        let words = words.next_multiple_of(2);
        if long.try_reserve_exact(2 * words).is_err() {
            return ask_again();
        }
        long.resize(2 * words, 0);
        &mut long[..]
    };
    let (read, write) = sets.split_at_mut(sets.len() / 2);
    for source in sources.iter() {
        let Ok(fd) = usize::try_from(source.fd) else {
            continue;
        };
        let bit = 1 << (fd % 32);
        if source.events & libc::POLLIN != 0 {
            read[fd / 32] |= bit;
        }
        if source.events & libc::POLLOUT != 0 {
            write[fd / 32] |= bit;
        }
    }

    let limit = limit.map(|limit| {
        if limit.tv_sec < LONGEST_WAIT {
            *limit
        } else {
            libc::timespec {
                tv_sec: LONGEST_WAIT,
                tv_nsec: 0,
            }
        }
    });
    // SAFETY: Each set holds `count` bits, and the limit and the mask are each null or live.
    let ready = unsafe {
        pselect_unlimited(
            count,
            read.as_mut_ptr(),
            write.as_mut_ptr(),
            ptr::null_mut(),
            limit.as_ref().map_or(ptr::null(), ptr::from_ref),
            mask.map_or(ptr::null(), ptr::from_ref),
        )
    };
    if ready < 0 {
        return if errno() == libc::EAGAIN {
            ask_again()
        } else {
            ready
        };
    }

    let mut found = 0;
    for source in sources.iter_mut() {
        let Ok(fd) = usize::try_from(source.fd) else {
            continue;
        };
        let bit = 1 << (fd % 32);
        if source.events & libc::POLLIN != 0 && read[fd / 32] & bit != 0 {
            source.revents |= libc::POLLIN;
        }
        if source.events & libc::POLLOUT != 0 && write[fd / 32] & bit != 0 {
            source.revents |= libc::POLLOUT;
        }
        found += c_int::from(source.revents != 0);
    }
    found
}

/// Answers a wait that could not be made as an interrupted one, a little later, so that the
/// caller looks at the signal and the time and asks again.
fn ask_again() -> c_int {
    let time = libc::timespec {
        tv_sec: 0,
        tv_nsec: RETRY_NANOS,
    };
    // SAFETY: A live `timespec`, no remainder, and this thread's own `errno`.
    unsafe {
        libc::nanosleep(&time, ptr::null_mut());
        *crate::platform::errno_location() = libc::EINTR;
    }
    -1
}

/// Writes `part` as `write(2)` does, since macOS cannot ask one write not to wait.
/// [`crate::shutdown::write`] comes here only while signals are deferred, and a program that can
/// defer them writes through [`write_hooked`], so only that write's own tests do.
///
/// # Safety
/// `part` must describe readable bytes.
pub(crate) unsafe fn write_nowait(fd: i32, part: &libc::iovec) -> isize {
    // SAFETY: The caller's range.
    unsafe { libc::write(fd, part.iov_base, part.iov_len) }
}

/// [`crate::shutdown::write`] for a program with a shutdown runner, whose two write entries
/// ([`crate::hook_entries`]) call this in its place.
///
/// With no signal pending and no shutdown under way it is one `write`, which a signal ends. After
/// that, and when such a write moved nothing before its signal, [`write_in_rounds`] takes over.
///
/// `OutOfMemoryError` can be pending, as for that write.
///
/// # Safety
/// As for [`crate::shutdown::write`].
pub(crate) unsafe fn write_hooked(fd: i32, data: *const u8, len: usize) -> isize {
    // In a callback from C a signal waits for C to return, so the write is a plain one.
    if !signals_are_deferred() || gc::in_callback() || FILES.load(Relaxed) & file_bit(fd) != 0 {
        // SAFETY: The caller's range.
        return unsafe { libc::write(fd, data.cast(), len) };
    }
    // SAFETY: The caller's range, which no one changes before the copy is made.
    let bytes = unsafe { std::slice::from_raw_parts(data, len) };
    if !begun() && enter() {
        let wrote = write_once(fd, bytes);
        leave();
        if wrote != Err(libc::EINTR) {
            return returned(wrote);
        }
    }
    write_in_rounds(fd, bytes)
}

/// The most that one round asks of a descriptor that takes bytes in pieces. It is `PIPE_BUF` on
/// macOS, and `pselect` calls a pipe writable when that much fits.
const ROOM: usize = 512;

/// What a descriptor is, as far as a write that has to end needs to know.
#[derive(Clone, Copy)]
enum Kind {
    /// A regular file or a block device, which never waits for a reader.
    File,
    /// A pipe, FIFO or terminal, which takes the bytes in pieces.
    Stream,
    /// A stream socket, which does too.
    Socket,
    /// One of these two, opened not to block.
    Nonblocking,
    /// A message socket or anything else, or a descriptor that cannot be asked. Its write is never
    /// cut into pieces.
    Message,
}

fn kind_of(fd: i32) -> Kind {
    // SAFETY: A zeroed `stat` is valid, and `fstat` writes only into it.
    let mut stat: libc::stat = unsafe { mem::zeroed() };
    // SAFETY: As above.
    if unsafe { libc::fstat(fd, &mut stat) } != 0 {
        return Kind::Message;
    }
    let format = stat.st_mode & libc::S_IFMT;
    let in_pieces = match format {
        libc::S_IFREG | libc::S_IFBLK => return Kind::File,
        libc::S_IFIFO => true,
        libc::S_IFSOCK => socket_type(fd) == Some(libc::SOCK_STREAM),
        // SAFETY: `isatty` only asks about the descriptor.
        libc::S_IFCHR => unsafe { libc::isatty(fd) == 1 },
        _ => false,
    };
    if !in_pieces {
        return Kind::Message;
    }
    // SAFETY: `F_GETFL` only reads.
    let flags = unsafe { libc::fcntl(fd, libc::F_GETFL) };
    if flags >= 0 && flags & libc::O_NONBLOCK != 0 {
        Kind::Nonblocking
    } else if format == libc::S_IFSOCK {
        Kind::Socket
    } else {
        Kind::Stream
    }
}

fn socket_type(fd: i32) -> Option<c_int> {
    let mut kind: c_int = 0;
    let mut length = size_of::<c_int>() as libc::socklen_t;
    // SAFETY: The call writes at most `length` bytes into `kind`.
    let asked = unsafe {
        libc::getsockopt(
            fd,
            libc::SOL_SOCKET,
            libc::SO_TYPE,
            (&raw mut kind).cast(),
            &mut length,
        )
    };
    (asked == 0).then_some(kind)
}

fn write_once(fd: i32, bytes: &[u8]) -> Wrote {
    // SAFETY: The call reads only `bytes`.
    let n = unsafe { libc::write(fd, bytes.as_ptr().cast(), bytes.len()) };
    usize::try_from(n).map_err(|_| errno())
}

/// [`write_once`] that a tick ends if it waits.
fn write_ticked(fd: i32, bytes: &[u8]) -> Wrote {
    enter_ticked();
    let wrote = write_once(fd, bytes);
    leave();
    wrote
}

/// Writes all of `bytes` while a signal is pending or a shutdown is under way, so that no write
/// keeps the hooks from running.
///
/// A descriptor that takes bytes in pieces and can block is first waited for, which lets the other
/// tasks run, and then gets at most [`ROOM`]. Any other gets the whole rest at once. Each write
/// that waits is ticked. A round that a tick or anything else cuts short begins the shutdown of a
/// pending signal and then gives the ready tasks a turn. A pending signal alone cuts nothing while
/// there is room.
///
/// A socket whose other end was shut down but is still open takes every byte, and `pselect` never
/// says that it has room. Nothing but a write tells it from a full one, so a socket without room is
/// offered one before each wait, which the tick ends if it is full.
fn write_in_rounds(fd: i32, bytes: &[u8]) -> isize {
    let mut kind = kind_of(fd);
    if let Kind::File = kind {
        FILES.fetch_or(file_bit(fd), Relaxed);
        return returned(write_once(fd, bytes));
    }
    // Empty until another task may run, which can change the caller's array. The JVM sends what
    // the array held when the call began.
    let mut copy = Vec::new();
    let mut done = 0;
    // Whether a socket without room has been offered bytes since the last wait.
    let mut tried = false;
    loop {
        let stream = matches!(kind, Kind::Stream | Kind::Socket);
        if stream && !has_room(fd) {
            if tried || !matches!(kind, Kind::Socket) {
                if !keep(&mut copy, bytes) {
                    return without_a_copy(done);
                }
                wait_for_room_hooked(fd, false);
                // The wait returns at once for a descriptor that another process has made
                // non-blocking. Its write then has to be made, so that it fails.
                kind = kind_of(fd);
                tried = false;
                continue;
            }
            tried = true;
        }
        let rest = after(if copy.is_empty() { bytes } else { &copy }, done);
        let offered = if stream {
            &rest[..rest.len().min(ROOM)]
        } else {
            rest
        };
        let wrote = write_ticked(fd, offered);
        let cut = wrote != Ok(offered.len());
        match wrote {
            Ok(n) => done += n,
            Err(libc::EINTR) => {}
            Err(error) => return returned(Err(error)),
        }
        if cut {
            begin_if_signalled();
        } else {
            tried = false;
        }
        if done == bytes.len() {
            return returned(Ok(done));
        }
        if cut && begun() {
            if !keep(&mut copy, bytes) {
                return without_a_copy(done);
            }
            wait(Wait::Hooks(Hooks::Turn));
        }
    }
}

fn has_room(fd: i32) -> bool {
    ready_now(&mut Source {
        fd,
        events: libc::POLLOUT,
        revents: 0,
    })
}

/// Fills an empty `copy` with `bytes`, and returns false if there is no memory for it.
fn keep(copy: &mut Vec<u8>, bytes: &[u8]) -> bool {
    if copy.is_empty() {
        if copy.try_reserve_exact(bytes.len()).is_err() {
            return false;
        }
        copy.extend_from_slice(bytes);
    }
    true
}

/// Ends a write that cannot go on without a copy: with the count already written, or with
/// `OutOfMemoryError` if there is none.
fn without_a_copy(done: usize) -> isize {
    if done > 0 {
        return returned(Ok(done));
    }
    refuse_hooked_copy();
    returned(Err(libc::ENOMEM))
}

/// The one alarm. Its tick is `SIGURG`, which only its helper thread sends.
static ALARM: Alarm = Alarm::new();

/// The time between ticks, in nanoseconds.
const TICK_NANOS: libc::c_long = 20_000_000;

/// The ends of the wake pipe, or -1 before the helper is made. Both last as long as the process.
static WAKE_READ: AtomicI32 = AtomicI32::new(-1);
static WAKE_WRITE: AtomicI32 = AtomicI32::new(-1);
/// The thread the ticks go to, which is the one that called [`install`] last.
static TARGET: AtomicUsize = AtomicUsize::new(0);

/// What [`install`] replaced and [`stop_ticks`] brings back.
static REPLACED: Mutex<Option<Replaced>> = Mutex::new(None);

struct Replaced {
    action: libc::sigaction,
    blocked: bool,
}

fn replaced() -> MutexGuard<'static, Option<Replaced>> {
    REPLACED.lock().expect("no holder of the lock panics")
}

/// The calls the alarm makes.
struct Calls;

impl Bell for Calls {
    fn ring(&self) {
        // A full pipe already holds what wakes the helper, and the write end does not block.
        loop {
            // SAFETY: One byte from a live buffer.
            let written = unsafe { libc::write(WAKE_WRITE.load(SeqCst), b"t".as_ptr().cast(), 1) };
            if written >= 0 || errno() != libc::EINTR {
                return;
            }
        }
    }

    fn listen(&self) {
        let mut bytes = [0u8; 64];
        loop {
            let fd = WAKE_READ.load(SeqCst);
            // SAFETY: The read writes only into `bytes`.
            let read = unsafe { libc::read(fd, bytes.as_mut_ptr().cast(), bytes.len()) };
            if read > 0 {
                return;
            }
            assert!(
                read < 0 && errno() == libc::EINTR,
                "the wake pipe stays open"
            );
        }
    }

    fn rest(&self) {
        let time = libc::timespec {
            tv_sec: 0,
            tv_nsec: TICK_NANOS,
        };
        // SAFETY: A live `timespec`, and no remainder is asked for.
        unsafe { libc::nanosleep(&time, ptr::null_mut()) };
    }

    fn tick(&self) {
        // SAFETY: The thread that runs Java lives while a call of its own has to end.
        let sent =
            unsafe { libc::pthread_kill(TARGET.load(SeqCst) as libc::pthread_t, libc::SIGURG) };
        assert_eq!(sent, 0, "the thread that runs Java can be signalled");
    }

    fn give_way(&self) {
        // SAFETY: `sched_yield` has no preconditions.
        unsafe { libc::sched_yield() };
    }

    fn take_tick(&self) {
        mask_tick(libc::SIG_UNBLOCK);
    }
}

fn mask_tick(how: c_int) {
    let mut tick = empty_set();
    // SAFETY: `tick` is an initialized set, and no old mask is asked for.
    let masked = unsafe {
        libc::sigaddset(&mut tick, libc::SIGURG);
        libc::pthread_sigmask(how, &tick, ptr::null_mut())
    };
    assert_eq!(masked, 0);
}

/// The tick has nothing to do but end the call, which it does by having a handler.
///
/// Its address says whose handler is installed, so there may be only one. The compiler puts a copy
/// of a function as small as this in each codegen unit that uses it, unless it is never inlined.
#[inline(never)]
extern "C" fn on_tick(_: c_int) {}

/// Makes the alarm ready for the calling thread, which runs Java. It comes before any stop
/// signal gets the handler that asks the alarm.
pub(crate) fn install() {
    if let Err((call, error)) = arm() {
        // Gives `SIGURG` back what it had.
        stop_ticks();
        refuse(call, error);
    }
}

/// A program without its alarm can miss the signal that should stop it, so it does not start.
fn refuse(call: &str, error: c_int) -> ! {
    crate::report(format_args!(
        "Error: cannot start the thread that ends blocked calls at a signal: {call}: {}",
        std::io::Error::from_raw_os_error(error)
    ));
    std::process::exit(1);
}

fn arm() -> Result<(), (&'static str, c_int)> {
    let mut replaced = replaced();
    if replaced.is_none() {
        let mut mask = empty_set();
        // SAFETY: A zeroed `sigaction` has an empty mask and no flags, so no `SA_RESTART`. Every
        // pointer is to a live local, and the handler does nothing.
        let old = unsafe {
            let mut action: libc::sigaction = mem::zeroed();
            action.sa_sigaction = on_tick as extern "C" fn(c_int) as libc::sighandler_t;
            let mut old: libc::sigaction = mem::zeroed();
            assert_eq!(libc::sigaction(libc::SIGURG, &action, &mut old), 0);
            assert_eq!(
                libc::pthread_sigmask(libc::SIG_BLOCK, ptr::null(), &mut mask),
                0
            );
            old
        };
        *replaced = Some(Replaced {
            action: old,
            // SAFETY: `mask` is a set `pthread_sigmask` filled.
            blocked: unsafe { libc::sigismember(&mask, libc::SIGURG) } == 1,
        });
    }
    if WAKE_WRITE.load(SeqCst) < 0 {
        start_helper()?;
    }
    // SAFETY: `pthread_self` has no preconditions.
    let this = unsafe { libc::pthread_self() };
    TARGET.store(this as usize, SeqCst);
    // A parent can leave the tick blocked, and `execve` keeps it so.
    mask_tick(libc::SIG_UNBLOCK);
    // SAFETY: Signal 0 is not sent, and only asks whether the thread can be signalled.
    assert_eq!(unsafe { libc::pthread_kill(this, 0) }, 0);
    Ok(())
}

/// Makes the wake pipe and the helper thread. An error names the call that was refused, and
/// leaves no descriptor open.
fn start_helper() -> Result<(), (&'static str, c_int)> {
    let (read, write) = wake_pipe()?;
    WAKE_READ.store(read.as_raw_fd(), SeqCst);
    WAKE_WRITE.store(write.as_raw_fd(), SeqCst);

    // The helper takes the mask of the thread that makes it, so with every signal blocked here no
    // handler ever runs on it.
    let mut all = empty_set();
    let mut before = empty_set();
    let mut thread: libc::pthread_t = 0;
    // SAFETY: Every pointer is to a live local, and `helper` takes no argument.
    let made = unsafe {
        libc::sigfillset(&mut all);
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_SETMASK, &all, &mut before),
            0
        );
        let made = libc::pthread_create(&mut thread, ptr::null(), helper, ptr::null_mut());
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_SETMASK, &before, ptr::null_mut()),
            0
        );
        made
    };
    if made != 0 {
        WAKE_READ.store(-1, SeqCst);
        WAKE_WRITE.store(-1, SeqCst);
        return Err(("pthread_create", made));
    }
    // Both ends last as long as the process.
    let _ = (read.into_raw_fd(), write.into_raw_fd());
    // SAFETY: `thread` was just made, and nothing joins it.
    assert_eq!(unsafe { libc::pthread_detach(thread) }, 0);
    Ok(())
}

/// The read and write ends of a new pipe, whose write end does not block.
fn wake_pipe() -> Result<(OwnedFd, OwnedFd), (&'static str, c_int)> {
    let mut ends = [0; 2];
    // SAFETY: `pipe` writes two descriptors into `ends`.
    if unsafe { libc::pipe(ends.as_mut_ptr()) } != 0 {
        return Err(("pipe", errno()));
    }
    // SAFETY: Both are new, and nothing else owns them.
    let [read, write] = ends.map(|fd| unsafe { OwnedFd::from_raw_fd(fd) });
    let read = above_standard(&read)?;
    let write = above_standard(&write)?;
    // SAFETY: `F_SETFL` changes only the flags of the pipe's write end.
    if unsafe { libc::fcntl(write.as_raw_fd(), libc::F_SETFL, libc::O_NONBLOCK) } != 0 {
        return Err(("fcntl", errno()));
    }
    Ok((read, write))
}

/// A copy of a descriptor of the runtime's own above the standard three, which a program can
/// start without. `exec` closes the copy.
fn above_standard(fd: &OwnedFd) -> Result<OwnedFd, (&'static str, c_int)> {
    // SAFETY: `fd` is open.
    let copy = unsafe { libc::fcntl(fd.as_raw_fd(), libc::F_DUPFD_CLOEXEC, 3) };
    if copy < 0 {
        return Err(("fcntl", errno()));
    }
    // SAFETY: The copy is new, and nothing else owns it.
    Ok(unsafe { OwnedFd::from_raw_fd(copy) })
}

/// The helper thread. [`Alarm::help`] says what it must never do.
extern "C" fn helper(_: *mut c_void) -> *mut c_void {
    ALARM.help(&Calls)
}

/// Marks a call that can wait for good as under way, so that a signal from here on ends it.
/// Returns false, with the call not entered, if a signal is already pending.
pub(crate) fn enter() -> bool {
    ALARM.enter(&Calls, &JRT_PENDING_SIGNAL)
}

/// [`enter`] for a call that has to end whatever comes, which the ticks see to.
fn enter_ticked() {
    ALARM.enter_ticked(&Calls);
}

/// Ends the span of [`enter`] or [`enter_ticked`], after which no tick arrives.
pub(crate) fn leave() {
    ALARM.leave(&Calls);
}

/// What the stop handler asks for one signal. The one alarm serves them all.
pub(crate) struct Interrupt;

static INTERRUPTS: [Interrupt; 3] = [Interrupt, Interrupt, Interrupt];

pub(crate) fn interrupts() -> &'static [Interrupt; 3] {
    &INTERRUPTS
}

pub(crate) fn interrupt_of(_signal: c_int) -> &'static Interrupt {
    &INTERRUPTS[0]
}

impl Interrupt {
    /// Nothing is made for one signal, since [`install`] has made the alarm.
    pub(crate) fn prepare(&self, _signal: c_int) {}

    /// A stop signal is never a tick here.
    pub(crate) fn may_tick(&self) -> bool {
        false
    }

    /// # Safety
    /// `info` must be null or the live `siginfo_t` of a delivery of `signal`.
    pub(crate) unsafe fn take_tick(&self, _signal: c_int, _info: *mut libc::siginfo_t) -> bool {
        false
    }

    /// Async-signal-safe: it uses atomics and `write`.
    pub(crate) fn ask(&self, _signal: c_int) {
        ALARM.ask(&Calls);
    }
}

/// Takes the alarm back, so that no tick follows, and gives `SIGURG` what it had. `--run` calls
/// this on both sides of a program.
pub(crate) fn stop_ticks() {
    let Some(old) = replaced().take() else {
        ALARM.leave(&Calls);
        return;
    };
    ALARM.stop(&Calls);
    // SAFETY: `old.action` is what `sigaction` gave when the alarm was installed.
    let restored = unsafe { libc::sigaction(libc::SIGURG, &old.action, ptr::null_mut()) };
    assert_eq!(restored, 0);
    if old.blocked {
        mask_tick(libc::SIG_BLOCK);
    }
}

/// Marks a call as under way that no one will leave, and returns whether the alarm for it exists.
pub(crate) fn leave_an_open_armed() -> bool {
    arm().is_ok() && enter()
}

/// For the tests of `--run`, which arm a timer.
pub(crate) fn leave_a_stale_tick(_millis: u32) -> bool {
    panic!("macOS has no per-signal timer")
}

/// No per-signal timer exists here. The second value says whether a call is marked as under way.
pub(crate) fn open_tick_state() -> Option<(usize, bool)> {
    Some((0, ALARM.busy()))
}

#[cfg(test)]
mod tests {
    use std::{
        sync::{Arc, atomic::AtomicBool, atomic::Ordering, atomic::fence},
        time::{Duration, Instant},
    };

    use super::*;

    const CHILD: &str = "BROLGA_MACOS_WAITS_TEST_CHILD";

    /// Runs `body` in a process of its own, since it takes signals and changes their actions.
    fn in_a_child(name: &str, body: fn()) {
        if std::env::var_os(CHILD).is_some() {
            body();
            return;
        }
        let (_crate, module) = module_path!()
            .split_once("::")
            .expect("a module of the crate");
        let child = std::process::Command::new(std::env::current_exe().expect("this test binary"))
            .args(["--exact", &format!("{module}::{name}"), "--test-threads=1"])
            .env(CHILD, "1")
            .output()
            .expect("the child runs");
        let out = String::from_utf8_lossy(&child.stdout);
        let err = String::from_utf8_lossy(&child.stderr);
        assert!(child.status.success(), "{out}{err}");
        assert!(out.contains("1 passed"), "{out}{err}");
    }

    /// What the runtime's stop handler does, for a signal no other test uses.
    extern "C" fn ask_the_alarm(_: c_int) {
        let saved = errno();
        JRT_PENDING_SIGNAL.store(15, Ordering::Relaxed);
        fence(SeqCst);
        ALARM.ask(&Calls);
        // SAFETY: The address of this thread's `errno`.
        unsafe { *crate::platform::errno_location() = saved };
    }

    extern "C" fn host_action(_: c_int) {}
    extern "C" fn other_host_action(_: c_int) {}

    fn handler(action: extern "C" fn(c_int)) -> libc::sighandler_t {
        action as libc::sighandler_t
    }

    fn set_action(signal: c_int, action: extern "C" fn(c_int)) {
        // SAFETY: A zeroed `sigaction` has no flags and an empty mask, and each handler here
        // makes only calls a handler may.
        unsafe {
            let mut new: libc::sigaction = mem::zeroed();
            new.sa_sigaction = handler(action);
            assert_eq!(libc::sigaction(signal, &new, ptr::null_mut()), 0);
        }
    }

    fn action_of(signal: c_int) -> libc::sighandler_t {
        // SAFETY: A zeroed `sigaction` is valid, and the call only writes it.
        unsafe {
            let mut old: libc::sigaction = mem::zeroed();
            assert_eq!(libc::sigaction(signal, ptr::null(), &mut old), 0);
            old.sa_sigaction
        }
    }

    fn tick_is_blocked() -> bool {
        let mut mask = empty_set();
        // SAFETY: With no new set the call only writes the old mask.
        unsafe {
            assert_eq!(
                libc::pthread_sigmask(libc::SIG_BLOCK, ptr::null(), &mut mask),
                0
            );
            libc::sigismember(&mask, libc::SIGURG) == 1
        }
    }

    fn pipe() -> [c_int; 2] {
        let mut ends = [0; 2];
        // SAFETY: `pipe` writes two descriptors into `ends`.
        assert_eq!(unsafe { libc::pipe(ends.as_mut_ptr()) }, 0);
        ends
    }

    /// Reads an empty pipe, and returns the result and `errno`. A call that no signal ends gets
    /// a byte after 5 s.
    fn blocked_read() -> (isize, c_int) {
        let [read, write] = pipe();
        let done = Arc::new(AtomicBool::new(false));
        let seen = done.clone();
        let watchdog = std::thread::spawn(move || {
            for _ in 0..500 {
                std::thread::sleep(Duration::from_millis(10));
                if seen.load(SeqCst) {
                    return;
                }
            }
            // SAFETY: One byte from a live buffer.
            unsafe { libc::write(write, b"w".as_ptr().cast(), 1) };
        });
        let mut byte = 0u8;
        // SAFETY: The read writes one byte at most.
        let n = unsafe { libc::read(read, (&raw mut byte).cast(), 1) };
        let error = if n < 0 { errno() } else { 0 };
        done.store(true, SeqCst);
        watchdog.join().expect("the watchdog returns");
        (n, error)
    }

    /// Whether a sleep longer than several ticks is left alone.
    fn no_tick_arrives() -> bool {
        let time = libc::timespec {
            tv_sec: 0,
            tv_nsec: 6 * TICK_NANOS,
        };
        // SAFETY: A live `timespec`, and no remainder is asked for.
        unsafe { libc::nanosleep(&time, ptr::null_mut()) == 0 }
    }

    fn source(fd: c_int, events: libc::c_short) -> Source {
        Source {
            fd,
            events,
            revents: 0,
        }
    }

    fn wait_answers_as_ppoll_does() {
        let limit = |tv_sec, tv_nsec| libc::timespec { tv_sec, tv_nsec };
        let [read, write] = pipe();
        let mut closed = [source(987, libc::POLLIN)];
        assert_eq!(wait_masked(&mut closed, None, None), 1);
        assert_eq!(closed[0].revents, libc::POLLNVAL);

        let mut empty = [source(read, libc::POLLIN)];
        let start = Instant::now();
        assert_eq!(
            wait_masked(&mut empty, Some(&limit(0, 30_000_000)), None),
            0
        );
        assert!(start.elapsed() >= Duration::from_millis(30));
        assert_eq!(empty[0].revents, 0);

        let mut room = [source(write, libc::POLLOUT)];
        assert_eq!(wait_masked(&mut room, None, None), 1);
        assert_eq!(room[0].revents, libc::POLLOUT);

        // SAFETY: One byte from a live buffer.
        assert_eq!(unsafe { libc::write(write, b"x".as_ptr().cast(), 1) }, 1);
        let long = limit(libc::time_t::MAX, 0);
        assert_eq!(wait_masked(&mut empty, Some(&long), None), 1);
        assert_eq!(empty[0].revents, libc::POLLIN);

        // SAFETY: A zeroed `rlimit` is valid, and both calls use a live one.
        unsafe {
            let mut files: libc::rlimit = mem::zeroed();
            assert_eq!(libc::getrlimit(libc::RLIMIT_NOFILE, &mut files), 0);
            // Above every number below, and macOS takes no more.
            files.rlim_cur = files.rlim_max.min(10_240);
            assert_eq!(libc::setrlimit(libc::RLIMIT_NOFILE, &files), 0);
        }
        for high in [1023, 1024, 1087, 5000] {
            // SAFETY: The test owns the number it gets.
            assert_eq!(unsafe { libc::fcntl(read, libc::F_DUPFD, high) }, high);
            let mut sources = [source(high, libc::POLLIN)];
            assert_eq!(
                wait_masked(&mut sources, Some(&limit(0, 0)), None),
                1,
                "{high}"
            );
            assert_eq!(sources[0].revents, libc::POLLIN, "{high}");
            // SAFETY: As above.
            unsafe { libc::close(high) };
        }

        // A signal that waits behind the block ends the wait that unblocks it.
        set_action(libc::SIGUSR1, host_action);
        let [nothing, _writer] = pipe();
        let mut sources = [source(nothing, libc::POLLIN)];
        let mut blocked = empty_set();
        let mut before = empty_set();
        // SAFETY: Both sets are live and initialized.
        unsafe {
            libc::sigaddset(&mut blocked, libc::SIGUSR1);
            libc::pthread_sigmask(libc::SIG_BLOCK, &blocked, &mut before);
            libc::raise(libc::SIGUSR1);
        }
        let answer = wait_masked(&mut sources, Some(&limit(5, 0)), Some(&before));
        assert_eq!((answer, errno()), (-1, libc::EINTR));
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri has no pselect or processes")]
    fn the_macos_wait_answers_as_ppoll_does() {
        in_a_child(
            "the_macos_wait_answers_as_ppoll_does",
            wait_answers_as_ppoll_does,
        );
    }

    fn signal_between_look_and_call() {
        set_action(libc::SIGUSR1, ask_the_alarm);
        // As a parent can leave it.
        mask_tick(libc::SIG_BLOCK);
        install();
        assert!(!tick_is_blocked(), "the install unblocks the tick");
        assert!(enter());
        // SAFETY: The handler runs before `raise` returns.
        unsafe { libc::raise(libc::SIGUSR1) };
        // The first ticks come before the call, so only a later one can end it.
        let start = Instant::now();
        while start.elapsed() < Duration::from_millis(70) {
            std::hint::spin_loop();
        }
        let ended = blocked_read();
        leave();
        assert_eq!(ended, (-1, libc::EINTR));
        assert!(no_tick_arrives(), "no tick comes after the call is left");
        stop_ticks();
        assert!(tick_is_blocked(), "the block comes back");
        assert_eq!(action_of(libc::SIGURG), libc::SIG_DFL);
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri has no threads that take signals")]
    fn a_signal_between_the_look_and_the_call_ends_it() {
        in_a_child(
            "a_signal_between_the_look_and_the_call_ends_it",
            signal_between_look_and_call,
        );
    }

    fn socket(kind: c_int) -> c_int {
        let mut ends = [0; 2];
        // SAFETY: `socketpair` writes two descriptors into `ends`.
        let made = unsafe { libc::socketpair(libc::AF_UNIX, kind, 0, ends.as_mut_ptr()) };
        assert_eq!(made, 0);
        ends[0]
    }

    /// The descriptors are left open, so that no number names two of them.
    #[test]
    #[cfg_attr(miri, ignore = "Miri has no sockets or terminals")]
    fn each_kind_of_descriptor_is_written_in_its_own_way() {
        let [read, write] = pipe();
        assert!(matches!(kind_of(read), Kind::Stream));
        // SAFETY: `F_SETFL` changes only the flags.
        let set = unsafe { libc::fcntl(write, libc::F_SETFL, libc::O_NONBLOCK) };
        assert_eq!(set, 0);
        assert!(matches!(kind_of(write), Kind::Nonblocking));
        assert!(matches!(kind_of(socket(libc::SOCK_STREAM)), Kind::Socket));
        assert!(matches!(kind_of(socket(libc::SOCK_DGRAM)), Kind::Message));
        // macOS has no such socket in the Unix domain.
        #[cfg(target_os = "linux")]
        assert!(matches!(
            kind_of(socket(libc::SOCK_SEQPACKET)),
            Kind::Message
        ));
        // SAFETY: The calls take no memory but the path.
        let (terminal, device) = unsafe {
            (
                libc::posix_openpt(libc::O_RDWR | libc::O_NOCTTY),
                libc::open(c"/dev/null".as_ptr(), libc::O_WRONLY),
            )
        };
        let program = std::env::current_exe().expect("this test binary");
        let file = std::fs::File::open(program).expect("a regular file");
        assert!(matches!(kind_of(terminal), Kind::Stream));
        // A character device that is no terminal, and a number that names nothing.
        assert!(matches!(kind_of(device), Kind::Message));
        assert!(matches!(kind_of(-1), Kind::Message));
        assert!(matches!(kind_of(file.as_raw_fd()), Kind::File));
    }

    /// Two runs on two threads, with a host's own action and block around each.
    fn two_runs_on_two_threads() {
        for (action, blocked) in [
            (host_action as extern "C" fn(c_int), true),
            (other_host_action, false),
        ] {
            set_action(libc::SIGURG, action);
            std::thread::spawn(move || {
                if blocked {
                    mask_tick(libc::SIG_BLOCK);
                }
                install();
                assert!(!tick_is_blocked());
                assert_eq!(action_of(libc::SIGURG), handler(on_tick));
                // The ticks go to this thread.
                enter_ticked();
                let ended = blocked_read();
                leave();
                assert_eq!(ended, (-1, libc::EINTR));
                stop_ticks();
                assert_eq!(tick_is_blocked(), blocked);
                assert_eq!(action_of(libc::SIGURG), handler(action));
                // A second stop changes nothing.
                stop_ticks();
                assert_eq!(action_of(libc::SIGURG), handler(action));
            })
            .join()
            .expect("the run's asserts hold");
        }
    }

    #[test]
    #[cfg_attr(miri, ignore = "Miri has no threads that take signals")]
    fn each_run_gets_the_ticks_and_gives_back_the_hosts_action_and_block() {
        in_a_child(
            "each_run_gets_the_ticks_and_gives_back_the_hosts_action_and_block",
            two_runs_on_two_threads,
        );
    }
}
