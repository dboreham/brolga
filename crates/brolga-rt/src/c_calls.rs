//! What a stop signal does while a program waits for C.
//!
//! A signal that a hook has to answer waits for the thread that runs Java to get back to it,
//! which it cannot while a call to C runs. So a later one, when no poll has reached the runtime
//! since the one before, ends the program if C still runs: it says which call, and leaves with
//! that signal's status and no hooks.
//!
//! A call to C costs nothing for this. Whether one runs is read from the stack as the signal finds
//! it, by unwinding to the first return address that the compiler listed, so C code built without
//! unwind tables is not seen. Compiled Java has none either, so in a program that makes stubs the
//! call to C is then read from what such a program records of it. Only a program that calls C and
//! can register a hook links this.

use std::sync::atomic::{AtomicU64, Ordering};

/// One call to C: the address it returns to, and the line that says the program waits there.
#[repr(C)]
pub struct CCallSite {
    pub function: *const u8,
    pub line: *const u8,
    pub line_len: usize,
    pub return_offset: u32,
}

/// Every call to C of a program.
#[repr(C)]
pub struct CCallSites {
    pub sites: *const CCallSite,
    pub count: usize,
    /// The line for a library that runs its constructors or destructors.
    pub loading: *const u8,
    pub loading_len: usize,
}

/// How many compiled polls have reached the runtime.
static POLLS: AtomicU64 = AtomicU64::new(0);

/// The poll of a program that calls C: the other one, counted. It calls that one, not what that
/// one calls, so the code of the poll that other programs link stays as it is.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_signal_poll_c_calls() {
    // In a callback the call to C has still not returned, however often its Java polls.
    if !crate::gc::in_callback() {
        POLLS.fetch_add(1, Ordering::Relaxed);
    }
    crate::shutdown::jrt_signal_poll();
}

/// Has the stop signals watch for calls to C that do not return. `main` calls this on the thread
/// that runs Java, after it has given the signals the handler of a program with hooks. It does
/// nothing outside Linux.
///
/// # Safety
/// `sites` and everything it points at must stay valid while the program runs.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_watch_c_calls(sites: *const CCallSites) {
    #[cfg(target_os = "linux")]
    // SAFETY: The caller's.
    unsafe {
        linux::watch(sites)
    };
    #[cfg(not(target_os = "linux"))]
    let _ = sites;
}

#[cfg(target_os = "linux")]
mod linux {
    use std::{
        ffi::{c_int, c_void},
        ptr, slice,
        sync::atomic::{AtomicI32, AtomicPtr, AtomicU64, Ordering},
    };

    use super::{CCallSite, CCallSites, POLLS};
    use crate::{console, native_libraries, shutdown, upcalls};

    static SITES: AtomicPtr<CCallSites> = AtomicPtr::new(ptr::null_mut());
    /// The thread that runs Java.
    static JAVA_THREAD: AtomicI32 = AtomicI32::new(0);
    /// One more than [`POLLS`] was at the last stop signal, or 0 before the first.
    static LAST_SIGNAL: AtomicU64 = AtomicU64::new(0);
    static ALTERNATE_STACK: AtomicPtr<c_void> = AtomicPtr::new(ptr::null_mut());

    /// Room for the handler and the unwinder, apart from the stack C may have filled.
    const ALTERNATE_STACK_SIZE: usize = 1 << 16;

    /// The most frames a search visits, more than the stack room of C can hold.
    const MOST_FRAMES: u32 = 1 << 20;

    /// `_URC_NO_REASON` and `_URC_END_OF_STACK` of the unwinder's interface.
    const GO_ON: c_int = 0;
    const STOP: c_int = 5;

    // The system's unwinder, which every program links already.
    unsafe extern "C" {
        fn _Unwind_Backtrace(
            visit: extern "C" fn(*mut c_void, *mut c_void) -> c_int,
            argument: *mut c_void,
        ) -> c_int;
        fn _Unwind_GetIPInfo(context: *mut c_void, before_instruction: *mut c_int) -> usize;
    }

    /// # Safety
    /// As for [`super::jrt_watch_c_calls`].
    pub(super) unsafe fn watch(sites: *const CCallSites) {
        SITES.store(sites.cast_mut(), Ordering::Relaxed);
        // SAFETY: `gettid` has no preconditions.
        JAVA_THREAD.store(unsafe { libc::gettid() }, Ordering::Relaxed);
        LAST_SIGNAL.store(0, Ordering::Relaxed);
        // The unwinder sets its tables up on first use, which a handler must not be the one to do.
        // SAFETY: The visitor reads no argument.
        unsafe { _Unwind_Backtrace(stop_at_once, ptr::null_mut()) };
        use_alternate_stack();
        let ticking = shutdown::handler_ticking();
        // SAFETY: A zeroed `sigaction` is valid, every pointer is to a live local, and
        // `on_signal` calls only what a handler may.
        unsafe {
            let mut action: libc::sigaction = std::mem::zeroed();
            action.sa_sigaction = on_signal
                as extern "C" fn(c_int, *mut libc::siginfo_t, *mut c_void)
                as libc::sighandler_t;
            action.sa_flags = libc::SA_SIGINFO | libc::SA_ONSTACK;
            action.sa_mask = shutdown::empty_set();
            for signal in shutdown::SIGNALS {
                libc::sigaddset(&mut action.sa_mask, signal);
            }
            for signal in shutdown::SIGNALS {
                let mut installed: libc::sigaction = std::mem::zeroed();
                libc::sigaction(signal, ptr::null(), &mut installed);
                // An ignored signal stays ignored.
                if installed.sa_sigaction == ticking {
                    libc::sigaction(signal, &action, ptr::null_mut());
                }
            }
        }
    }

    /// Gives this thread a stack for the handler. Without one, the handler runs below C's frames.
    fn use_alternate_stack() {
        let mut memory = ALTERNATE_STACK.load(Ordering::Relaxed);
        if memory.is_null() {
            // SAFETY: A new mapping of nothing that exists.
            memory = unsafe {
                libc::mmap(
                    ptr::null_mut(),
                    ALTERNATE_STACK_SIZE,
                    libc::PROT_READ | libc::PROT_WRITE,
                    libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                    -1,
                    0,
                )
            };
            if memory == libc::MAP_FAILED {
                return;
            }
            ALTERNATE_STACK.store(memory, Ordering::Relaxed);
        }
        let stack = libc::stack_t {
            ss_sp: memory,
            ss_flags: 0,
            ss_size: ALTERNATE_STACK_SIZE,
        };
        // SAFETY: The mapping lives as long as the process.
        unsafe { libc::sigaltstack(&stack, ptr::null_mut()) };
    }

    extern "C" fn on_signal(signal: c_int, info: *mut libc::siginfo_t, context: *mut c_void) {
        // SAFETY: The kernel gives an `SA_SIGINFO` handler a live `siginfo_t`. A tick of a
        // deadline's timer is not a signal from outside.
        if unsafe { (*info).si_code } != libc::SI_TIMER {
            let saved = shutdown::errno();
            let java = JAVA_THREAD.load(Ordering::Relaxed);
            // A signal on a thread of C's own goes to the thread that can answer it. The send
            // fails in a child that C forked, which handles the signal itself.
            // SAFETY: `gettid`, `getpid` and `tgkill` take no pointers.
            let sent_on = unsafe {
                libc::gettid() != java
                    && libc::syscall(libc::SYS_tgkill, libc::getpid(), java, signal) == 0
            };
            if !sent_on {
                let now = POLLS.load(Ordering::Relaxed) + 1;
                if LAST_SIGNAL.swap(now, Ordering::Relaxed) == now
                    && let Some(line) = waiting_for_c()
                {
                    end(signal, line);
                }
            }
            // SAFETY: `__errno_location` points at this thread's `errno`.
            unsafe { *crate::platform::errno_location() = saved };
            if sent_on {
                return;
            }
        }
        shutdown::on_signal_ticking(signal, info, context);
    }

    fn end(signal: c_int, line: &[u8]) -> ! {
        console::jrt_console_echo_restore();
        // SAFETY: `line` is readable for its length, and `write` and `_exit` may be called from
        // a handler.
        unsafe {
            libc::write(libc::STDERR_FILENO, line.as_ptr().cast(), line.len());
            libc::_exit(shutdown::status_of(signal as u8))
        }
    }

    /// The call to C the thread is in, as the line that names it.
    fn waiting_for_c() -> Option<&'static [u8]> {
        // SAFETY: `watch` stored a table that lives as long as the program, before it installed
        // this handler.
        unsafe {
            let table = &*SITES.load(Ordering::Relaxed);
            if native_libraries::loading() {
                return Some(slice::from_raw_parts(table.loading, table.loading_len));
            }
            let mut search = Search {
                sites: slice::from_raw_parts(table.sites, table.count),
                found: None,
                frames: 0,
            };
            _Unwind_Backtrace(visit, (&raw mut search).cast());
            search
                .found
                // The unwinder stops at a callback's Java frame, and at the entry to one.
                .or_else(|| upcalls::running_call().and_then(|at| site_at(search.sites, at)))
                .map(|site| slice::from_raw_parts(site.line, site.line_len))
        }
    }

    struct Search {
        sites: &'static [CCallSite],
        found: Option<&'static CCallSite>,
        frames: u32,
    }

    fn site_at(sites: &'static [CCallSite], return_address: usize) -> Option<&'static CCallSite> {
        sites
            .iter()
            .find(|site| site.function as usize + site.return_offset as usize == return_address)
    }

    extern "C" fn stop_at_once(_context: *mut c_void, _argument: *mut c_void) -> c_int {
        STOP
    }

    extern "C" fn visit(context: *mut c_void, argument: *mut c_void) -> c_int {
        let mut before_instruction = 0;
        // SAFETY: The unwinder gives a live context, and `argument` is the caller's `Search`.
        let (address, search) = unsafe {
            (
                _Unwind_GetIPInfo(context, &mut before_instruction),
                &mut *argument.cast::<Search>(),
            )
        };
        // A frame a signal interrupted stands at an instruction it has not run: at the return
        // address, C has returned.
        if before_instruction == 0 {
            search.found = site_at(search.sites, address);
        }
        search.frames += 1;
        if search.found.is_some() || search.frames == MOST_FRAMES {
            STOP
        } else {
            GO_ON
        }
    }
}
