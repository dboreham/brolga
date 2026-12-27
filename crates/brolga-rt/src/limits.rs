//! The maximum heap and the stack limit: their settings, arming at startup, and the error a
//! call past the stack limit throws. Startup also raises the limit for open files.
//!
//! Each limit has a value compiled into the program and an environment variable that
//! overrides it, `BROLGA_MAX_HEAP` and `BROLGA_STACK_SIZE`. `-Xmx` and `-Xss` in
//! `JAVA_TOOL_OPTIONS` come between the two, so the variables win. Values use the JVM's `-Xmx`
//! syntax: a byte count, optionally followed by `k`, `m`, `g` or `t` in either case. A
//! privileged process reads neither variable.

use crate::{gc, launcher_options, privilege};
use std::{
    ffi::OsString,
    sync::atomic::{AtomicBool, AtomicUsize, Ordering},
};

/// What [`jrt_arm_limits`] armed the stack limit from, for [`rearm_for_hooks`].
static STACK_LOW: AtomicUsize = AtomicUsize::new(0);
static ARMED_RESERVE: AtomicUsize = AtomicUsize::new(0);
static ARMED_SIZE: AtomicUsize = AtomicUsize::new(0);
static ADDRESS_SPACE_LIMITED: AtomicBool = AtomicBool::new(false);

pub(crate) fn address_space_limited() -> bool {
    ADDRESS_SPACE_LIMITED.load(Ordering::Relaxed)
}

/// The stack below the armed limit, kept for runtime code called from a frame that passed its
/// check, for functions that make no Java call, and for reserve scopes. A thread stack with
/// less than twice this below `main` keeps half of what it has, but never less than
/// `MIN_STACK_RESERVE`.
pub const STACK_RESERVE: usize = 256 * 1024;

/// The smallest reserve. A stack with less than this below `main` fails at startup.
pub const MIN_STACK_RESERVE: usize = 80 * 1024;

/// The smallest distance from the floor to the end of the stack. Inside a reserve scope a
/// check passes anywhere above the floor, so this holds the deepest chain of compiled frames
/// that do not check, and `RUNTIME_STACK` below it. The compiler asserts both fit.
pub const MIN_STACK_FLOOR: usize = 56 * 1024;

/// The stack runtime code may use below the deepest compiled frame. The high-water test
/// bounds what the runtime's deep paths use.
pub const RUNTIME_STACK: usize = 16 * 1024;

const _: () = assert!(
    MIN_STACK_FLOOR < MIN_STACK_RESERVE,
    "the floor lies below the limit"
);

/// The reserve on a thread with `available` bytes of stack below the arming frame.
pub fn stack_reserve(available: usize) -> usize {
    STACK_RESERVE.min(available / 2).max(MIN_STACK_RESERVE)
}

/// The stack size when neither the program nor the environment sets one: the JVM's default
/// thread stack on Linux for this architecture, as `java -XX:+PrintFlagsFinal` reports it in
/// `ThreadStackSize`.
#[cfg(target_arch = "x86_64")]
pub const DEFAULT_STACK_SIZE: usize = 1024 * 1024;
#[cfg(target_arch = "aarch64")]
pub const DEFAULT_STACK_SIZE: usize = 2040 * 1024;

pub const MAX_HEAP_VAR: &str = "BROLGA_MAX_HEAP";
pub const STACK_SIZE_VAR: &str = "BROLGA_STACK_SIZE";

/// Parses a size in the JVM's syntax. Returns `None` for anything else, including signs,
/// whitespace and values that overflow.
pub fn parse_size(text: &str) -> Option<usize> {
    let (digits, unit) = match text.as_bytes().last()? {
        b'k' | b'K' => (&text[..text.len() - 1], 1 << 10),
        b'm' | b'M' => (&text[..text.len() - 1], 1 << 20),
        b'g' | b'G' => (&text[..text.len() - 1], 1 << 30),
        b't' | b'T' => (&text[..text.len() - 1], 1 << 40),
        _ => (text, 1),
    };
    let count = match digits
        .strip_prefix("0x")
        .or_else(|| digits.strip_prefix("0X"))
    {
        Some(hex) if hex.bytes().all(|b| b.is_ascii_hexdigit()) && !hex.is_empty() => {
            usize::from_str_radix(hex, 16).ok()?
        }
        Some(_) => return None,
        None if !digits.is_empty() && digits.bytes().all(|b| b.is_ascii_digit()) => {
            digits.parse::<usize>().ok()?
        }
        None => return None,
    };
    count.checked_mul(unit)
}

/// The heap limit a setting gives: the one compiled in, else the one `JAVA_TOOL_OPTIONS` gives,
/// else none, which leaves it to the container. The
/// compiled one stands for the JVM's command line, which wins over the variable.
fn heap_limit(compiled: usize, options: Option<usize>) -> usize {
    match (compiled, options) {
        (0, Some(from_options)) => from_options.min(isize::MAX.unsigned_abs()),
        (0, None) => usize::MAX,
        // The largest number stands for no setting, so a maximum that large is cut to half.
        (compiled, _) => compiled.min(isize::MAX.unsigned_abs()),
    }
}

/// The stack size: the one compiled in (0 when none was), else the one `JAVA_TOOL_OPTIONS` gives,
/// else the default. A size of 0 means the default.
fn stack_limit(compiled: usize, options: Option<usize>) -> usize {
    let chosen = if compiled == 0 {
        options.unwrap_or(0)
    } else {
        compiled
    };
    match chosen {
        0 => DEFAULT_STACK_SIZE,
        size => size,
    }
}

/// The environment's value for `var`, or `compiled` when the variable is unset. An unusable
/// value ends the process before `main`, as the JVM does for a bad `-Xmx`.
pub(crate) fn setting(
    var: &str,
    what: &str,
    compiled: usize,
    accept: impl Fn(usize) -> bool,
) -> usize {
    let Some(raw) = privilege::own_variable(var) else {
        return compiled;
    };
    match raw.to_str().and_then(parse_size).filter(|&v| accept(v)) {
        Some(value) if var == MAX_HEAP_VAR => value.min(isize::MAX.unsigned_abs()),
        Some(value) => value,
        None => invalid(var, what, &raw),
    }
}

fn invalid(var: &str, what: &str, raw: &OsString) -> ! {
    crate::report(format_args!(
        "Invalid {what}: {var}={}",
        raw.to_string_lossy()
    ));
    std::process::exit(1);
}

/// Raises the open-file limit and arms both limits. `max_heap` and `stack_size` are the
/// compiled-in sizes, 0 for none. The order is the environment variables, then the compiled-in
/// size, then `JAVA_TOOL_OPTIONS`.
/// The variables are this program's own settings for one run. The compiled-in size is what
/// `java -Xmx` is for a JVM, and the JVM lets that win over the tool variable, which a host
/// sets for every JVM on it. The synthesized `main` calls this after the pure initializers, and
/// it is where `JAVA_TOOL_OPTIONS` is first read.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_arm_limits(max_heap: usize, stack_size: usize) {
    set_open_file_limit();
    let launcher = launcher_options::options();
    let heap = setting(
        MAX_HEAP_VAR,
        "maximum heap size",
        heap_limit(max_heap, launcher.max_heap),
        |v| v > 0,
    );
    let stack = match setting(
        STACK_SIZE_VAR,
        "thread stack size",
        stack_limit(stack_size, launcher.stack_size),
        |_| true,
    ) {
        0 => DEFAULT_STACK_SIZE,
        size => size,
    };
    if heap != usize::MAX {
        let minimum = gc::minimum_heap();
        if heap < minimum {
            crate::report(format_args!(
                "Error occurred during initialization\nToo small maximum heap: minimum is {minimum} bytes"
            ));
            std::process::exit(1);
        }
    }
    match heap {
        usize::MAX => gc::set_heap_max_from_container(),
        limit => gc::set_heap_max(limit),
    }
    gc::arm_cushion();
    if gc::heap_over_limit() {
        crate::report(format_args!(
            "Error occurred during initialization\nToo small maximum heap"
        ));
        std::process::exit(1);
    }
    let main_thread = is_main_thread();
    let low = thread_stack_low(main_thread);
    let reserve = stack_reserve(gc::current_frame_pointer() - low);
    let (limit, floor) = stack_limits(low, reserve, stack);
    if main_thread {
        grow_stack(limit.saturating_sub(reserve).max(floor));
    }
    gc::set_stack_limit(limit, floor);
    STACK_LOW.store(low, Ordering::Relaxed);
    ARMED_RESERVE.store(reserve, Ordering::Relaxed);
    ARMED_SIZE.store(stack, Ordering::Relaxed);
    #[cfg(all(debug_assertions, not(miri)))]
    high_water::arm(low, limit, reserve);
}

/// Sets the soft limit for open files as the JVM does when it starts: to the hard limit on Linux,
/// and on macOS to at most 1048576, which can also lower it. When the system refuses, the limit
/// stays as it was and nothing is printed.
#[cfg(not(miri))]
fn set_open_file_limit() {
    let mut files = libc::rlimit {
        rlim_cur: 0,
        rlim_max: 0,
    };
    // SAFETY: `files` is a valid out-pointer.
    if unsafe { libc::getrlimit(libc::RLIMIT_NOFILE, &mut files) } != 0 {
        return;
    }
    let limit = crate::platform::new_open_file_limit(files.rlim_cur, files.rlim_max);
    if let Some(soft) = limit {
        files.rlim_cur = soft;
        // SAFETY: `files` is a valid `rlimit`.
        unsafe { libc::setrlimit(libc::RLIMIT_NOFILE, &files) };
    }
}

#[cfg(miri)]
fn set_open_file_limit() {}

/// Maps the main thread's stack down to `lowest`. The kernel maps that stack as calls reach it, and
/// ends the process with `SIGSEGV` when the address space is used up by then. Mapped now, a deep
/// call finds its stack whatever the heap has taken. Only the page at `lowest` takes memory.
///
/// With no address-space limit, it leaves the stack to grow on demand. With a limit, a process
/// that cannot map the stack ends here with a message.
///
/// Inlined into both of its callers, so that [`jrt_arm_limits`], which every program runs, has the
/// same code whether or not the program has the other.
#[cfg(all(not(miri), target_os = "linux"))]
#[inline(always)]
fn grow_stack(lowest: usize) {
    let mut space = libc::rlimit {
        rlim_cur: 0,
        rlim_max: 0,
    };
    // SAFETY: `space` is a valid out-pointer.
    assert_eq!(unsafe { libc::getrlimit(libc::RLIMIT_AS, &mut space) }, 0);
    ADDRESS_SPACE_LIMITED.store(space.rlim_cur != libc::RLIM_INFINITY, Ordering::Relaxed);
    if space.rlim_cur == libc::RLIM_INFINITY {
        return;
    }
    let Some(depth) = gc::current_frame_pointer().checked_sub(lowest) else {
        // The existing stack-limit check reports a stack too small to start.
        return;
    };
    if !has_address_space(depth) {
        crate::report(format_args!(
            "Not enough address space for a stack of {depth} bytes"
        ));
        std::process::exit(1);
    }
    // Older kernels refuse an access far below the stack pointer. Block signals while moving it:
    // the installed handlers use this stack, and their frames would fall below `lowest`.
    let mut all = std::mem::MaybeUninit::<libc::sigset_t>::uninit();
    let mut old = std::mem::MaybeUninit::<libc::sigset_t>::uninit();
    // SAFETY: Both sets are valid storage; `sigfillset` initializes `all`, and
    // `pthread_sigmask` initializes `old` on success.
    unsafe {
        assert_eq!(libc::sigfillset(all.as_mut_ptr()), 0);
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_BLOCK, all.as_ptr(), old.as_mut_ptr()),
            0
        );
    }
    // SAFETY: `lowest` lies in the room the kernel keeps for this stack, below every live frame.
    // All catchable signals are blocked, so no handler can use the temporary stack pointer; the
    // pointer is restored before Rust or libc runs. A successful probe found room for the growth.
    unsafe {
        #[cfg(target_arch = "x86_64")]
        std::arch::asm!(
            "mov r11, rsp",
            "mov rsp, {lowest}",
            "mov byte ptr [rsp], 0",
            "mov rsp, r11",
            lowest = in(reg) lowest & !15,
            out("r11") _,
        );
        #[cfg(target_arch = "aarch64")]
        std::arch::asm!(
            "mov x9, sp",
            "mov sp, {lowest}",
            "strb wzr, [sp]",
            "mov sp, x9",
            lowest = in(reg) lowest & !15,
            out("x9") _,
        );
        assert_eq!(
            libc::pthread_sigmask(libc::SIG_SETMASK, old.as_ptr(), std::ptr::null_mut()),
            0
        );
    }
}

#[cfg(miri)]
fn grow_stack(_lowest: usize) {}

/// Commits the thread's stack down to `lowest`. Windows commits a stack one page at a time, as
/// each access reaches the guard page below the last committed one, and an access that skips
/// the guard page faults. Compiled code has no stack probes and checks the stack limit
/// instead, so every page above the limit is touched here, in order, before any of it runs.
#[cfg(all(not(miri), windows, target_arch = "x86_64"))]
fn grow_stack(lowest: usize) {
    const PAGE: usize = 4096;
    // SAFETY: The loop reads one byte of each page from this frame's down to `lowest`, which
    // lies above the thread's lowest stack address by the floor. Nothing lives below the stack
    // pointer, and each read reaches at most the current guard page.
    unsafe {
        std::arch::asm!(
            "mov {page}, rsp",
            "and {page}, -4096",
            "2:",
            "sub {page}, {size}",
            "cmp {page}, {lowest}",
            "jb 3f",
            "test byte ptr [{page}], 0",
            "jmp 2b",
            "3:",
            page = out(reg) _,
            size = const PAGE,
            lowest = in(reg) lowest,
            options(nostack),
        );
    }
}

/// Whether `bytes` of virtual address space fit under the current limit now, tested by a
/// temporary mapping. This does not establish that the stack's particular address can grow.
#[cfg(all(not(miri), target_os = "linux"))]
fn has_address_space(bytes: usize) -> bool {
    // SAFETY: A new anonymous mapping overlaps nothing, and only it is unmapped.
    unsafe {
        let probe = libc::mmap(
            std::ptr::null_mut(),
            bytes,
            libc::PROT_NONE,
            libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
            -1,
            0,
        );
        probe != libc::MAP_FAILED && libc::munmap(probe, bytes) == 0
    }
}

#[cfg(not(miri))]
fn is_main_thread() -> bool {
    // The platform identifies the main thread for its stack bounds.
    crate::platform::is_main_thread()
}

#[cfg(miri)]
fn is_main_thread() -> bool {
    false
}

/// Gives the shutdown hooks a stack of the armed size from here, as far as the thread's stack
/// allows. The JVM runs each hook on a thread with a stack of its own, so a program that exits
/// from deep recursion can still run them.
pub(crate) fn rearm_for_hooks() {
    let [low, reserve, size] =
        [&STACK_LOW, &ARMED_RESERVE, &ARMED_SIZE].map(|v| v.load(Ordering::Relaxed));
    // Only Java code registers a hook, and `main` arms the limits before running any that can.
    assert_ne!(size, 0, "hooks run only after the limits are armed");
    let (limit, floor) = stack_limits(low, reserve, size);
    gc::restart_stack_limit(limit, floor);
}

/// The stack size [`jrt_arm_limits`] armed, which every task's stack holds for Java.
pub(crate) fn armed_stack_size() -> usize {
    let size = ARMED_SIZE.load(Ordering::Relaxed);
    assert_ne!(size, 0, "tasks start only after the limits are armed");
    size
}

/// The limit for a stack of `size` bytes from this frame, and the floor below it, on a thread
/// whose stack ends at `low` and keeps `reserve` bytes. The frame pointer, not a local's
/// address, marks the frame, because ASan may keep locals off the stack. A thread whose stack is
/// smaller than `size` plus the reserve gets a limit that keeps the reserve, so an overflow is
/// still caught. The floor keeps a quarter of the reserve, and at least `MIN_STACK_FLOOR`.
fn stack_limits(low: usize, reserve: usize, size: usize) -> (usize, usize) {
    let sp = gc::current_frame_pointer();
    let limit = sp.saturating_sub(size).max(low + reserve);
    (limit, low + (reserve / 4).max(MIN_STACK_FLOOR))
}

/// The end of the main thread's stack. The kernel copies the program's file name (`AT_EXECFN`)
/// into the stack's top page, so the page after that string ends the stack.
#[cfg(all(not(miri), any(target_os = "linux", windows)))]
#[inline(always)]
fn main_stack_top() -> usize {
    // SAFETY: `AT_EXECFN` is always present on Linux and points to a NUL-terminated string that
    // lives as long as the process.
    let name_end = unsafe {
        let name = libc::getauxval(libc::AT_EXECFN) as *const libc::c_char;
        name.addr() + libc::strlen(name) + 1
    };
    // SAFETY: `sysconf` has no preconditions.
    let page = usize::try_from(unsafe { libc::sysconf(libc::_SC_PAGESIZE) })
        .expect("the page size is positive");
    name_end.next_multiple_of(page)
}

/// The running thread's stack, as `[low, high)`. Windows gives every thread's bounds, the
/// first thread's too.
#[cfg(all(not(miri), any(target_os = "linux", windows)))]
pub(crate) fn running_thread_stack() -> (usize, usize) {
    #[cfg(target_os = "linux")]
    if is_main_thread() {
        return (thread_stack_low(true), main_stack_top());
    }
    // SAFETY: `attr` is initialized by `pthread_getattr_np` before it is read and destroyed
    // once after; the out-pointers are valid locals.
    unsafe {
        let mut attr: libc::pthread_attr_t = std::mem::zeroed();
        assert_eq!(libc::pthread_getattr_np(libc::pthread_self(), &mut attr), 0);
        let mut addr: *mut libc::c_void = std::ptr::null_mut();
        let mut size: libc::size_t = 0;
        assert_eq!(libc::pthread_attr_getstack(&attr, &mut addr, &mut size), 0);
        libc::pthread_attr_destroy(&mut attr);
        (addr.addr(), addr.addr() + size)
    }
}

#[cfg(all(not(miri), target_os = "macos"))]
pub(crate) fn running_thread_stack() -> (usize, usize) {
    // SAFETY: The call queries the current thread's stack mapping.
    let high = unsafe { libc::pthread_get_stackaddr_np(libc::pthread_self()) };
    (thread_stack_low(is_main_thread()), high.addr())
}

/// No address is taken for a stack's, so the checks that ask find nothing.
#[cfg(miri)]
pub(crate) fn running_thread_stack() -> (usize, usize) {
    (0, 0)
}

/// The lowest address of the current thread's stack. For the main thread under a finite
/// `RLIMIT_STACK` it is the top of the stack less the limit, the room the kernel keeps free
/// below it, as glibc computes it. A limit above half the stack's top address is not such a
/// room, since it can exceed the address space itself. That limit, and an unlimited one, are
/// read from the thread's mappings through `pthread_getattr_np`, which costs more than the
/// rest of startup.
#[cfg(all(not(miri), any(target_os = "linux", windows)))]
#[inline(always)]
fn thread_stack_low(main_thread: bool) -> usize {
    if main_thread {
        let mut limit = libc::rlimit {
            rlim_cur: 0,
            rlim_max: 0,
        };
        // SAFETY: `limit` is a valid out-pointer.
        let status = unsafe { libc::getrlimit(libc::RLIMIT_STACK, &mut limit) };
        assert_eq!(status, 0);
        let top = main_stack_top();
        // An unlimited stack is `u64::MAX`, which also fails this test.
        if let Ok(room) = usize::try_from(limit.rlim_cur)
            && room <= top / 2
        {
            return top - room;
        }
    }
    // SAFETY: `attr` is initialized by `pthread_getattr_np` before it is read and destroyed
    // once after; the out-pointers are valid locals.
    unsafe {
        let mut attr: libc::pthread_attr_t = std::mem::zeroed();
        assert_eq!(libc::pthread_getattr_np(libc::pthread_self(), &mut attr), 0);
        let mut addr: *mut libc::c_void = std::ptr::null_mut();
        let mut size: libc::size_t = 0;
        assert_eq!(libc::pthread_attr_getstack(&attr, &mut addr, &mut size), 0);
        libc::pthread_attr_destroy(&mut attr);
        addr.addr()
    }
}

#[cfg(miri)]
fn thread_stack_low(_main_thread: bool) -> usize {
    0
}

/// Sets a pending `StackOverflowError`. Compiled prologues call it when the stack pointer is
/// below the limit, and leave through their unwind exit.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_throw_stack_overflow() {
    let _entry = crate::throw_guard::enter_runtime_entry!(jrt_throw_stack_overflow);
    let soe = gc::runtime_class_meta(|m| m.soe);
    crate::throw_vm_error(soe, "java.lang.StackOverflowError", None);
}

/// Throws `StackOverflowError` and returns true when the caller is below the stack limit. The
/// runtime calls it before each call into compiled Java.
pub fn check_stack() -> bool {
    let exhausted = gc::stack_exhausted();
    if exhausted {
        jrt_throw_stack_overflow();
    }
    exhausted
}

/// Arms the high-water report over a window inside the calling thread's stack, for the tests
/// of which processes read `JRT_STACK_HIGH_WATER`.
#[cfg(all(test, debug_assertions, not(miri)))]
pub(crate) fn arm_high_water_for_test() {
    let sp = gc::current_frame_pointer();
    high_water::arm(sp - 256 * 1024, sp - 64 * 1024, 0);
}

/// Test builds measure how far code runs below the stack limit when `JRT_STACK_HIGH_WATER`
/// names a file. Arming fills the stack below the limit with a pattern, and at exit the runtime
/// writes to the file how many bytes below the limit the deepest overwritten word lies, then
/// the size of the reserve.
#[cfg(all(debug_assertions, not(miri)))]
mod high_water {
    use std::sync::Mutex;

    const PATTERN: usize = 0x5a5a_5a5a_5a5a_5a5a;
    const VAR: &str = "JRT_STACK_HIGH_WATER";

    /// The lowest page is left alone; the frames that arm the limit stay this far above the fill.
    const MARGIN: usize = 16 * 1024;

    struct Painted {
        start: usize,
        limit: usize,
        reserve: usize,
        path: std::ffi::OsString,
    }

    static PAINTED: Mutex<Option<Painted>> = Mutex::new(None);

    pub(super) fn arm(low: usize, limit: usize, reserve: usize) {
        let Some(path) = crate::privilege::own_variable(VAR) else {
            return;
        };
        let sp = crate::gc::current_frame_pointer();
        assert!(
            limit + MARGIN <= sp,
            "{VAR} needs a limit at least {MARGIN} bytes below the arming frame"
        );
        let start = low + 4096;
        for addr in (start..limit).step_by(size_of::<usize>()) {
            // SAFETY: The range lies in this thread's stack, more than `MARGIN` below the
            // current frame, so no live frame uses it; the kernel maps the pages on first touch.
            unsafe { std::ptr::with_exposed_provenance_mut::<usize>(addr).write_volatile(PATTERN) };
        }
        *PAINTED
            .lock()
            .expect("no holder of this lock panics before releasing it") = Some(Painted {
            start,
            limit,
            reserve,
            path,
        });
        // SAFETY: `report` is an `extern "C" fn()` that does not unwind.
        assert_eq!(unsafe { libc::atexit(report) }, 0);
    }

    extern "C" fn report() {
        let painted = PAINTED
            .lock()
            .expect("arming released the lock without panicking");
        let Painted {
            start,
            limit,
            reserve,
            path,
        } = painted.as_ref().expect("armed before exit");
        let mut lowest = *start;
        while lowest < *limit {
            // SAFETY: The painted range is this thread's stack, and the frames that used it
            // have returned; `atexit` handlers run on the thread that returns from `main`.
            let word =
                unsafe { std::ptr::with_exposed_provenance::<usize>(lowest).read_volatile() };
            if word != PATTERN {
                break;
            }
            lowest += size_of::<usize>();
        }
        std::fs::write(path, format!("{} {reserve}", limit - lowest))
            .expect("high-water file is writable");
    }
}

#[cfg(all(not(miri), target_os = "macos"))]
fn thread_stack_low(main_thread: bool) -> usize {
    crate::platform::thread_stack_low(main_thread)
}

/// Whether a soft `RLIMIT_AS` of `soft` limits the address space. `getrlimit` reads
/// `RLIM_INFINITY` when nothing is set.
#[cfg(any(target_os = "macos", test))]
fn limits_address_space(soft: libc::rlim_t) -> bool {
    soft != libc::RLIM_INFINITY
}

/// Records whether the address space is limited, which makes the runtime reserve the shutdown
/// hooks' stacks ahead. The main thread's stack needs no mapping here: macOS gives it a fixed one,
/// reported by `pthread_get_stacksize_np`.
#[cfg(all(not(miri), target_os = "macos"))]
fn grow_stack(_lowest: usize) {
    let mut space = libc::rlimit {
        rlim_cur: 0,
        rlim_max: 0,
    };
    // SAFETY: `space` is a valid out-pointer.
    assert_eq!(unsafe { libc::getrlimit(libc::RLIMIT_AS, &mut space) }, 0);
    ADDRESS_SPACE_LIMITED.store(limits_address_space(space.rlim_cur), Ordering::Relaxed);
}

/// The stack a C function has below the Java code that calls it, on every thread.
pub const C_STACK: usize = 1024 * 1024;

/// Keeps [`C_STACK`] bytes at the end of the running thread's stack for C, by arming the limits
/// again as if the stack ended that far above where it does. The synthesized `main` of a program
/// that calls C calls this right after [`jrt_arm_limits`]. Ends the process when the stack is too
/// small to hold that and a Java frame.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_arm_native_stack() {
    let [bottom, size] = [&STACK_LOW, &ARMED_SIZE].map(|v| v.load(Ordering::Relaxed));
    let low = bottom + C_STACK;
    let available = gc::current_frame_pointer().saturating_sub(low);
    if cfg!(not(miri)) && available < MIN_STACK_RESERVE {
        crate::report(format_args!(
            "Not enough stack for calls to C, which need {C_STACK} bytes of it"
        ));
        std::process::exit(1);
    }
    let reserve = stack_reserve(available);
    let (limit, floor) = stack_limits(low, reserve, size);
    if is_main_thread() {
        grow_stack(
            limit
                .saturating_sub(reserve)
                .max(floor)
                .saturating_sub(C_STACK)
                .max(bottom),
        );
    }
    gc::set_stack_limit(limit, floor);
    STACK_LOW.store(low, Ordering::Relaxed);
    ARMED_RESERVE.store(reserve, Ordering::Relaxed);
}

/// The lowest address of the OS thread's stack, after [`jrt_arm_native_stack`].
pub(crate) fn native_stack_low() -> usize {
    STACK_LOW.load(Ordering::Relaxed) - C_STACK
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_finite_address_space_limit_counts() {
        assert!(!limits_address_space(libc::RLIM_INFINITY));
        // A new macOS process already uses about 466 GiB, so a limit there is at least that.
        for soft in [0, 1 << 30, 466 << 30, libc::RLIM_INFINITY - 1] {
            assert!(limits_address_space(soft), "{soft}");
        }
    }

    #[test]
    fn sizes_use_the_jvm_syntax() {
        assert_eq!(parse_size("4096"), Some(4096));
        assert_eq!(parse_size("64k"), Some(64 << 10));
        assert_eq!(parse_size("64K"), Some(64 << 10));
        assert_eq!(parse_size("32m"), Some(32 << 20));
        assert_eq!(parse_size("2G"), Some(2 << 30));
        assert_eq!(parse_size("1t"), Some(1 << 40));
        assert_eq!(parse_size("0x4000000"), Some(64 << 20));
        assert_eq!(parse_size("0X40M"), Some(64 << 20));
        assert_eq!(parse_size("0xFFk"), Some(255 << 10));
        for refused in ["0x", "0xg", "0x-1", "x10", "0x1.5"] {
            assert_eq!(parse_size(refused), None, "{refused}");
        }
        assert_eq!(parse_size("0"), Some(0));
        for bad in [
            "",
            "m",
            "-5m",
            "+5m",
            " 8m",
            "8m ",
            "8 m",
            "8x",
            "8mb",
            "1.5g",
            "99999999999999999999",
            "17179869184g",
        ] {
            assert_eq!(parse_size(bad), None, "{bad:?}");
        }
    }

    #[test]
    fn the_compiled_heap_wins_over_the_tool_options_which_win_over_none() {
        assert_eq!(heap_limit(64 << 20, Some(128 << 20)), 64 << 20);
        assert_eq!(heap_limit(128 << 20, Some(64 << 20)), 128 << 20);
        assert_eq!(heap_limit(0, Some(64 << 20)), 64 << 20);
        assert_eq!(heap_limit(64 << 20, None), 64 << 20);
        assert_eq!(heap_limit(0, None), usize::MAX);
        assert_eq!(heap_limit(usize::MAX, None), isize::MAX.unsigned_abs());
        assert_eq!(heap_limit(0, Some(usize::MAX)), isize::MAX.unsigned_abs());
    }

    #[test]
    fn the_compiled_stack_wins_over_the_tool_options_which_win_over_the_default() {
        assert_eq!(stack_limit(512 << 10, Some(4 << 20)), 512 << 10);
        assert_eq!(stack_limit(4 << 20, Some(512 << 10)), 4 << 20);
        assert_eq!(stack_limit(0, Some(4 << 20)), 4 << 20);
        assert_eq!(stack_limit(0, Some(0)), DEFAULT_STACK_SIZE);
        assert_eq!(stack_limit(0, None), DEFAULT_STACK_SIZE);
        assert_eq!(stack_limit(2 << 20, None), 2 << 20);
    }
}
