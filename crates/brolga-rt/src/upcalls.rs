//! Calls from C into Java.
//!
//! Before each call to C, compiled code writes down where it stands ([`JRT_C_BOUNDARY`]). C
//! calls a stub, a trampoline of its own that leads to [`upcall`] with the number of its slot.
//! That links a [`CSegment`], so that the collector and stack traces go from the callback's
//! frames to the frame that called C without reading anything C owns, and calls the one Java
//! method that runs callbacks.
//!
//! Only the thread that runs Java may call a stub, and only while a call to C from Java runs.
//! No callback switches Java threads. Every break of these rules ends the program with a report.

use std::{
    ffi::c_void,
    sync::{
        Mutex, PoisonError,
        atomic::{AtomicUsize, Ordering, compiler_fence},
    },
};

use crate::gc::{self, CSegment, JrtObjectHeader};

/// The call to C that runs, if one does: its [`CSite`], then the frame pointer of the Java
/// frame that made it. The frame pointer makes the record valid, so compiled code stores it
/// last and clears only it.
#[unsafe(no_mangle)]
pub static JRT_C_BOUNDARY: [AtomicUsize; 2] = [AtomicUsize::new(0), AtomicUsize::new(0)];

/// One call instruction that calls C. The compiler emits one for each.
#[repr(C)]
pub struct CSite {
    pub function: *const u8,
    /// Where the call returns to, from the start of `function`.
    pub return_offset: u32,
    /// The distance from the frame pointer down to the stack pointer of the body.
    pub frame_span: u32,
    /// Whether the collector has a stack map for the call.
    pub has_map: u32,
}

/// The status of a program that a JVM would abort.
const ABORTED: i32 = 134;
const FAILED: i32 = 1;

/// The most words a callback passes: a method takes at most 255 slots.
const MOST_ARGUMENTS: usize = 255;
/// The most words that fit the frame of an ordinary callback.
const FEW_ARGUMENTS: usize = 16;
/// The stack a callback must find below it: less, and it could not even report an exception
/// that leaves it.
const HEADROOM: usize = 32 * 1024;
#[cfg(not(windows))]
const INTEGER_REGISTERS: usize = 6;
#[cfg(not(windows))]
const FLOAT_REGISTERS: usize = 8;
/// On Windows an argument's place follows from its position alone: each of the first four comes
/// in the integer or the float register of its position, and every later one on the stack.
#[cfg(windows)]
const REGISTERS: usize = 4;

/// How many slots must have been closed before one is used again, so that a stub that C kept
/// past its arena is reported rather than running another callback.
const KEPT_CLOSED: usize = 1024;

/// The Java method that runs every callback: the handle and the address of the argument words.
type Run = extern "C" fn(*mut JrtObjectHeader, i64) -> i64;

static RUN: AtomicUsize = AtomicUsize::new(0);
static JAVA_THREAD: AtomicUsize = AtomicUsize::new(0);

struct Slot {
    /// The handle, or 0 once the stub is closed.
    handle: usize,
    /// One bit for each argument that comes in a float register.
    floats: [u64; 4],
    arguments: u16,
    /// How many callbacks run through the slot.
    running: u32,
}

#[derive(Default)]
struct Slots {
    slots: Vec<Slot>,
    /// Closed slots, the first closed in front.
    closed: Vec<usize>,
    /// The first trampoline of each mapped pair of pages.
    pages: Vec<usize>,
}

static SLOTS: Mutex<Slots> = Mutex::new(Slots {
    slots: Vec::new(),
    closed: Vec::new(),
    pages: Vec::new(),
});

fn slots() -> std::sync::MutexGuard<'static, Slots> {
    let table = SLOTS.lock().unwrap_or_else(PoisonError::into_inner);
    #[cfg(test)]
    tests::table_locked();
    table
}

/// Makes the record invalid. A stub that a signal handler of C's calls on this thread from here
/// on is reported, so it never waits for a lock that the code it interrupted holds.
fn clear_boundary() {
    JRT_C_BOUNDARY[1].store(0, Ordering::Relaxed);
    compiler_fence(Ordering::SeqCst);
}

/// Makes the record valid again, after everything written before.
fn restore_boundary(site: &CSite, java_fp: usize) {
    compiler_fence(Ordering::SeqCst);
    JRT_C_BOUNDARY[0].store(std::ptr::from_ref(site).addr(), Ordering::Relaxed);
    compiler_fence(Ordering::SeqCst);
    JRT_C_BOUNDARY[1].store(java_fp, Ordering::Relaxed);
}

fn this_thread() -> usize {
    // SAFETY: `pthread_self` has no preconditions.
    unsafe { libc::pthread_self() as usize }
}

/// Prepares callbacks. `main` of a program that makes stubs calls this on the thread that runs
/// Java, before any other code of the program.
///
/// # Safety
/// `run` is the compiled `static long (Object, long)` that runs a callback.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_upcalls_init(run: *const c_void) {
    RUN.store(run as usize, Ordering::Relaxed);
    JAVA_THREAD.store(this_thread(), Ordering::Relaxed);
    for word in &JRT_C_BOUNDARY {
        word.store(0, Ordering::Relaxed);
    }
    let mut table = slots();
    table.slots.clear();
    table.closed.clear();
    drop(table);
    gc::set_stub_roots(mark_slots);
}

fn mark_slots(mark: &mut dyn FnMut(*mut JrtObjectHeader)) {
    for slot in &slots().slots {
        mark(slot.handle as *mut JrtObjectHeader);
    }
}

/// Makes a stub that calls `handle`, whose method type has the descriptor `descriptor`, and
/// returns its address, or 0 when the system gives no memory for it.
///
/// # Safety
/// `handle` must be a live object and `descriptor` a live `String` with a method descriptor of
/// primitive types.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn jrt_upcall_open(
    handle: *mut JrtObjectHeader,
    descriptor: *mut JrtObjectHeader,
) -> i64 {
    // SAFETY: The caller passes a live `String`.
    let descriptor = String::from_utf16_lossy(unsafe { crate::string_utf16_slice(descriptor) });
    let mut floats = [0u64; 4];
    let mut arguments = 0;
    for &letter in descriptor.as_bytes()[1..]
        .iter()
        .take_while(|&&c| c != b')')
    {
        if matches!(letter, b'F' | b'D') {
            floats[arguments / 64] |= 1 << (arguments % 64);
        }
        arguments += 1;
    }
    assert!(arguments <= MOST_ARGUMENTS, "a method type has that many");
    let slot = Slot {
        handle: handle as usize,
        floats,
        arguments: u16::try_from(arguments).expect("at most 255"),
        running: 0,
    };
    let mut table = slots();
    let reused = (table.closed.len() > KEPT_CLOSED)
        .then(|| {
            let at = table
                .closed
                .iter()
                .position(|&index| table.slots[index].running == 0)?;
            Some(table.closed.remove(at))
        })
        .flatten();
    let index = match reused {
        Some(index) => {
            table.slots[index] = slot;
            index
        }
        None => {
            let index = table.slots.len();
            if index == table.pages.len() * stubs_per_page() {
                let Some(page) = arch::map_trampolines(index) else {
                    return 0;
                };
                table.pages.push(page);
            }
            table.slots.push(slot);
            index
        }
    };
    let page = table.pages[index / stubs_per_page()];
    let address = page + (index % stubs_per_page()) * arch::TRAMPOLINE;
    i64::try_from(address).expect("an address of user space")
}

/// Closes the stub at `address`: a later call of it is reported.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_upcall_close(address: i64) {
    let address = usize::try_from(address).expect("a stub's address");
    let mut table = slots();
    let size = page_size();
    let page = table
        .pages
        .iter()
        .position(|&page| (page..page + size).contains(&address))
        .expect("only an open stub is closed");
    let index = page * stubs_per_page() + (address - table.pages[page]) / arch::TRAMPOLINE;
    table.slots[index].handle = 0;
    table.closed.push(index);
}

fn page_size() -> usize {
    // SAFETY: `sysconf` has no preconditions.
    let size = unsafe { libc::sysconf(libc::_SC_PAGESIZE) };
    usize::try_from(size).expect("a page has a size")
}

fn stubs_per_page() -> usize {
    page_size() / arch::TRAMPOLINE
}

/// Writes `message` and ends the process at once. A callback may run inside `exit`, or beside
/// the Java thread, where nothing else is safe to do.
fn end(status: i32, message: &str) -> ! {
    #[cfg(test)]
    tests::ending();
    for part in ["brolgac: ", message, "\n"] {
        // SAFETY: `part` is readable for its length.
        unsafe { libc::write(libc::STDERR_FILENO, part.as_ptr().cast(), part.len()) };
    }
    // SAFETY: `_exit` has no preconditions.
    unsafe { libc::_exit(status) }
}

/// Ends the program because a callback had to let another thread run, which it never does.
pub(crate) fn cannot_switch() -> ! {
    end(
        FAILED,
        "a callback from C had to wait for another thread, which is not supported: a join, \
         wait or park with no time limit, a monitor or class initialization that another thread \
         holds, or System.exit with shutdown hooks",
    );
}

/// Ends the program because a call to C returned to a frame that did not make it.
#[unsafe(no_mangle)]
pub extern "C" fn jrt_c_call_unbalanced() {
    // The record names a frame that is gone.
    clear_boundary();
    end(
        ABORTED,
        "C jumped over a call from Java to C, which is not supported",
    );
}

/// The handler of every trampoline.
extern "C" fn upcall(
    index: usize,
    registers: *const u64,
    stack: *const u64,
    stub_fp: usize,
) -> u64 {
    // Nothing shared is read before this.
    if this_thread() != JAVA_THREAD.load(Ordering::Relaxed) {
        end(
            FAILED,
            "C called a Java callback on a thread of its own, which is not supported",
        );
    }
    let [site, java_fp] = [0, 1].map(|i| JRT_C_BOUNDARY[i].load(Ordering::Relaxed));
    if java_fp == 0 {
        end(
            ABORTED,
            "C called a Java callback outside a call from Java to C, which is not supported",
        );
    }
    if stub_fp >= java_fp || stub_fp < gc::stack_limit().saturating_add(HEADROOM) {
        // C's own stack can lie anywhere, also right below this one.
        if (crate::tasks::running_stack_low()..java_fp).contains(&stub_fp) {
            end(
                FAILED,
                "java.lang.StackOverflowError: no stack left for a callback from C",
            );
        }
        end(
            ABORTED,
            "C called a Java callback from a stack of its own, or after it jumped over a \
             callback, which is not supported",
        );
    }
    // SAFETY: Compiled code stores only addresses of its `CSite`s.
    let site = unsafe { &*(site as *const CSite) };
    let return_address = site.function as usize + site.return_offset as usize;
    // SAFETY: `java_fp` is above this frame on the same stack, and a call pushes its return
    // address right below the frame of its caller.
    let found = unsafe { *((java_fp - site.frame_span as usize - 8) as *const usize) };
    if found != return_address {
        end(ABORTED, "C jumped over a callback, which is not supported");
    }
    // Linked before the record is cleared and until it is restored, so that a signal handler
    // always finds one of the two.
    let segment = CSegment::new(stub_fp, java_fp, return_address, site.has_map != 0);
    // SAFETY: The segment lives in this frame until it is unlinked below.
    let previous = unsafe { gc::link_c_segment(&segment) };
    // A callback that interrupts the code above runs whole and puts the same record back.
    clear_boundary();

    let (handle, floats, arguments) = {
        let mut table = slots();
        match table.slots.get_mut(index) {
            Some(slot) if slot.handle != 0 => {
                slot.running += 1;
                (slot.handle, slot.floats, usize::from(slot.arguments))
            }
            _ => {
                drop(table);
                end(
                    ABORTED,
                    "C called a Java callback whose arena has been closed",
                )
            }
        }
    };
    let call = Call {
        handle,
        floats,
        arguments,
        registers,
        stack,
    };
    // Most callbacks take few arguments, and a nest of them must not pay for the most.
    let result = if arguments <= FEW_ARGUMENTS {
        call.run::<FEW_ARGUMENTS>()
    } else {
        call.run::<MOST_ARGUMENTS>()
    };
    if let Some(slot) = slots().slots.get_mut(index) {
        slot.running -= 1;
    }
    // Last, when no lock is held and the table says what it will.
    restore_boundary(site, java_fp);
    gc::unlink_c_segment(previous);
    result
}

/// Where the call to C that has not returned will return to, in a program that makes stubs: the
/// record's call while C runs, and else the call that the innermost callback runs under. A signal
/// handler may ask.
#[cfg(target_os = "linux")]
pub(crate) fn running_call() -> Option<usize> {
    if JRT_C_BOUNDARY[1].load(Ordering::Relaxed) == 0 {
        return gc::callback_return_address();
    }
    compiler_fence(Ordering::SeqCst);
    let site = JRT_C_BOUNDARY[0].load(Ordering::Relaxed) as *const CSite;
    // SAFETY: A valid record holds the address of a `CSite`, which lives as long as the program.
    let site = unsafe { &*site };
    Some(site.function as usize + site.return_offset as usize)
}

/// What C passed to one callback.
struct Call {
    handle: usize,
    floats: [u64; 4],
    arguments: usize,
    registers: *const u64,
    stack: *const u64,
}

impl Call {
    /// Runs the callback with room for `N` argument words.
    #[inline(never)]
    fn run<const N: usize>(&self) -> u64 {
        let &Call {
            handle,
            floats,
            arguments,
            registers,
            stack,
        } = self;
        let mut words = [0u64; N];
        #[cfg(windows)]
        for (i, word) in words.iter_mut().enumerate().take(arguments) {
            let float = floats[i / 64] & (1 << (i % 64)) != 0;
            *word = if i < REGISTERS {
                // SAFETY: The entry routine saved the integer registers, then the float ones.
                unsafe { *registers.add(if float { REGISTERS + i } else { i }) }
            } else {
                // SAFETY: C passed this argument on the stack.
                unsafe { *stack.add(i - REGISTERS) }
            };
        }
        #[cfg(not(windows))]
        let (mut integers, mut doubles, mut spilled) = (0, 0, 0);
        #[cfg(not(windows))]
        for (i, word) in words.iter_mut().enumerate().take(arguments) {
            let float = floats[i / 64] & (1 << (i % 64)) != 0;
            let (used, most, first) = if float {
                (&mut doubles, FLOAT_REGISTERS, INTEGER_REGISTERS)
            } else {
                (&mut integers, INTEGER_REGISTERS, 0)
            };
            *word = if *used < most {
                *used += 1;
                // SAFETY: The entry routine saved the integer registers, then the float ones.
                unsafe { *registers.add(first + *used - 1) }
            } else {
                spilled += 1;
                // SAFETY: C passed this argument on the stack.
                unsafe { *stack.add(spilled - 1) }
            };
        }

        let run = RUN.load(Ordering::Relaxed) as *const c_void;
        // SAFETY: `jrt_upcalls_init` stored the compiled method of this type.
        let run: Run = unsafe { std::mem::transmute(run) };
        let words = i64::try_from(words.as_ptr().expose_provenance()).expect("a stack address");
        // The handle is an argument of the method, so its frame roots it.
        let result = run(handle as *mut JrtObjectHeader, words);
        if !gc::get_pending_exception().is_null() {
            end(FAILED, "an exception left a callback from C");
        }
        result.cast_unsigned()
    }
}

#[cfg(test)]
mod tests {
    use std::{
        cell::Cell,
        process::{Command, Stdio},
        time::{Duration, Instant},
    };

    use super::*;

    /// What the hooks do in a child process of [`a_callback_inside_the_entry_is_reported`].
    const CHILD: &str = "JRT_TEST_UPCALL_CASE";

    thread_local! {
        /// How many of the next locks of the table pass before a signal handler's stub is
        /// called under one.
        static LOCKS_BEFORE_SIGNAL: Cell<Option<u32>> = const { Cell::new(None) };
    }

    const RETURN_ADDRESS: u32 = 0x40;

    pub(super) fn table_locked() {
        match LOCKS_BEFORE_SIGNAL.get() {
            Some(0) => {
                LOCKS_BEFORE_SIGNAL.set(None);
                call_stub();
            }
            Some(n) => LOCKS_BEFORE_SIGNAL.set(Some(n - 1)),
            None => {}
        }
    }

    pub(super) fn ending() {
        if std::env::var_os(CHILD).is_some() && JRT_C_BOUNDARY[1].load(Ordering::Relaxed) != 0 {
            // SAFETY: The text is readable for its length.
            unsafe { libc::write(libc::STDERR_FILENO, c"record left\n".as_ptr().cast(), 12) };
        }
    }

    extern "C" fn run(_handle: *mut JrtObjectHeader, _words: i64) -> i64 {
        assert_eq!(JRT_C_BOUNDARY[1].load(Ordering::Relaxed), 0);
        7
    }

    /// Calls slot 0 as C would from a frame below the one the record names.
    #[inline(never)]
    fn call_stub() -> u64 {
        let below = 0u64;
        let stub_fp = std::hint::black_box(&raw const below).addr();
        upcall(0, std::ptr::null(), std::ptr::null(), stub_fp)
    }

    /// Sets up one open slot and a record that passes every check, then calls `then`.
    #[inline(never)]
    fn with_record(then: impl FnOnce(&CSite, usize)) {
        let site = CSite {
            function: std::ptr::null(),
            return_offset: RETURN_ADDRESS,
            frame_span: 16,
            has_map: 0,
        };
        let mut frame = [0usize; 8];
        // The frame pointer is past the end, and the return address one word below the span.
        let java_fp = (&raw mut frame).addr() + size_of_val(&frame);
        frame[8 - 3] = RETURN_ADDRESS as usize;
        std::hint::black_box(&frame);
        // SAFETY: `run` has the type of the runner, and no other test reads the record.
        unsafe { jrt_upcalls_init(run as Run as *const c_void) };
        slots().slots.push(Slot {
            handle: 1,
            floats: [0; 4],
            arguments: 0,
            running: 0,
        });
        restore_boundary(&site, java_fp);
        then(&site, java_fp);
        clear_boundary();
        slots().slots.clear();
    }

    #[test]
    #[cfg_attr(miri, ignore = "reads a frame at an address made of an integer")]
    fn a_callback_leaves_the_record_as_it_found_it() {
        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        with_record(|site, java_fp| {
            assert_eq!(call_stub(), 7);
            assert_eq!(JRT_C_BOUNDARY[1].load(Ordering::Relaxed), java_fp);
            assert_eq!(
                JRT_C_BOUNDARY[0].load(Ordering::Relaxed),
                std::ptr::from_ref(site).addr()
            );
            assert_eq!(slots().slots[0].running, 0);
        });
    }

    #[cfg(target_arch = "x86_64")]
    #[test]
    #[cfg_attr(miri, ignore = "maps executable pages")]
    fn a_closed_stub_that_is_still_running_is_not_given_out_again() {
        use crate::gc::JrtStringHeader;

        let _guard = gc::TEST_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        // SAFETY: `run` has the type of the runner, and nothing here calls a stub.
        unsafe { jrt_upcalls_init(run as Run as *const c_void) };
        // A `String` of `()V` made by hand: the header, then the characters.
        let mut words = [0u64; 3];
        let descriptor = words.as_mut_ptr().cast::<JrtObjectHeader>();
        // SAFETY: The words hold the string's header and, after it, three characters.
        unsafe {
            (*descriptor.cast::<JrtStringHeader>()).length = 3;
            let characters = words.as_mut_ptr().add(2).cast::<[u16; 3]>();
            characters.write(['(', ')', 'V'].map(|c| c as u16));
        }
        // SAFETY: The string is live, and no collection runs to trace the handle.
        let open = || unsafe { jrt_upcall_open(descriptor, descriptor) };
        let running = open();
        slots().slots[0].running = 1;
        jrt_upcall_close(running);
        // Enough closes after it that a closed slot is used again.
        for _ in 0..KEPT_CLOSED + 2 {
            let stub = open();
            assert_ne!(stub, running);
            jrt_upcall_close(stub);
        }
        slots().slots.clear();
        slots().closed.clear();
    }

    /// A stub that a signal handler calls while the entry holds the table's lock, on the way in
    /// or out, is reported and waits for nothing. So is one while a call to C is found
    /// unbalanced.
    #[test]
    #[cfg_attr(miri, ignore = "starts a process")]
    fn a_callback_inside_the_entry_is_reported() {
        if let Ok(case) = std::env::var(CHILD) {
            let _guard = gc::TEST_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
            with_record(|_, _| match case.as_str() {
                "in" | "out" => {
                    LOCKS_BEFORE_SIGNAL.set(Some(u32::from(case == "out")));
                    call_stub();
                }
                _ => jrt_c_call_unbalanced(),
            });
            unreachable!("the program ends inside");
        }
        for (case, report) in [
            ("in", "outside a call from Java to C"),
            ("out", "outside a call from Java to C"),
            ("unbalanced", "C jumped over a call from Java to C"),
        ] {
            let mut child = Command::new(std::env::current_exe().expect("test binary path"))
                .args([
                    "--exact",
                    "upcalls::tests::a_callback_inside_the_entry_is_reported",
                    "--nocapture",
                ])
                .env(CHILD, case)
                .stdout(Stdio::null())
                .stderr(Stdio::piped())
                .spawn()
                .expect("the test binary runs");
            let deadline = Instant::now() + Duration::from_secs(20);
            while child.try_wait().expect("the child is ours").is_none() {
                if Instant::now() > deadline {
                    child.kill().expect("the child is ours");
                    panic!("{case}: the nested callback hangs");
                }
                std::thread::sleep(Duration::from_millis(10));
            }
            let out = child.wait_with_output().expect("the child ended");
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert_eq!(out.status.code(), Some(ABORTED), "{case}: {stderr}");
            assert!(stderr.contains(report), "{case}: {stderr}");
            assert!(!stderr.contains("record left"), "{case}: {stderr}");
        }
    }
}

#[cfg(all(target_arch = "x86_64", not(miri)))]
mod arch {
    use std::ptr;

    use super::{page_size, upcall};

    /// The bytes of one trampoline, and of its two words on the data page.
    pub(super) const TRAMPOLINE: usize = 16;

    /// Saves the argument registers and calls [`upcall`] with the slot that the trampoline left
    /// in `r11`. The callback runs with the floating-point settings a thread starts with, and C
    /// gets its own back.
    #[cfg(not(windows))]
    #[unsafe(naked)]
    unsafe extern "C" fn enter() {
        core::arch::naked_asm!(
            "push rbp",
            "mov rbp, rsp",
            "sub rsp, 128",
            "mov [rsp], rdi",
            "mov [rsp + 8], rsi",
            "mov [rsp + 16], rdx",
            "mov [rsp + 24], rcx",
            "mov [rsp + 32], r8",
            "mov [rsp + 40], r9",
            "movq [rsp + 48], xmm0",
            "movq [rsp + 56], xmm1",
            "movq [rsp + 64], xmm2",
            "movq [rsp + 72], xmm3",
            "movq [rsp + 80], xmm4",
            "movq [rsp + 88], xmm5",
            "movq [rsp + 96], xmm6",
            "movq [rsp + 104], xmm7",
            // Loading the register is slow, so it is written only when C's control bits, all but
            // the six status flags, are not a new thread's.
            "stmxcsr [rsp + 112]",
            "mov eax, [rsp + 112]",
            "and eax, 0xffc0",
            "cmp eax, 0x1f80",
            "je 2f",
            "mov dword ptr [rsp + 120], 0x1f80",
            "ldmxcsr [rsp + 120]",
            "2:",
            "mov rdi, r11",
            "mov rsi, rsp",
            "lea rdx, [rbp + 16]",
            "mov rcx, rbp",
            "call {upcall}",
            // The result is in `rax`, and in `xmm0` for a `float` or `double`.
            "movq xmm0, rax",
            // A call to C inside the callback may have changed them.
            "stmxcsr [rsp + 120]",
            "mov ecx, [rsp + 120]",
            "xor ecx, [rsp + 112]",
            "test ecx, 0xffc0",
            "jz 3f",
            "ldmxcsr [rsp + 112]",
            "3:",
            "leave",
            "ret",
            upcall = sym upcall,
        )
    }

    /// [`enter`] for Windows: the four argument registers of each kind, and the room a callee
    /// may use for its own arguments below them. The arguments C passed on the stack lie above
    /// that room of this routine's caller.
    #[cfg(windows)]
    #[unsafe(naked)]
    unsafe extern "C" fn enter() {
        core::arch::naked_asm!(
            "push rbp",
            "mov rbp, rsp",
            "sub rsp, 112",
            "mov [rsp + 32], rcx",
            "mov [rsp + 40], rdx",
            "mov [rsp + 48], r8",
            "mov [rsp + 56], r9",
            "movq [rsp + 64], xmm0",
            "movq [rsp + 72], xmm1",
            "movq [rsp + 80], xmm2",
            "movq [rsp + 88], xmm3",
            "stmxcsr [rsp + 96]",
            "mov eax, [rsp + 96]",
            "and eax, 0xffc0",
            "cmp eax, 0x1f80",
            "je 2f",
            "mov dword ptr [rsp + 104], 0x1f80",
            "ldmxcsr [rsp + 104]",
            "2:",
            "mov rcx, r11",
            "lea rdx, [rsp + 32]",
            "lea r8, [rbp + 48]",
            "mov r9, rbp",
            "call {upcall}",
            "movq xmm0, rax",
            "stmxcsr [rsp + 104]",
            "mov ecx, [rsp + 104]",
            "xor ecx, [rsp + 96]",
            "test ecx, 0xffc0",
            "jz 3f",
            "ldmxcsr [rsp + 96]",
            "3:",
            "leave",
            "ret",
            upcall = sym upcall,
        )
    }

    /// Maps a page of trampolines for the slots from `first` on, beside a page with the words
    /// each one loads. The code page is written once and then only runs.
    pub(super) fn map_trampolines(first: usize) -> Option<usize> {
        let size = page_size();
        // SAFETY: A new mapping of nothing that exists.
        let pages = unsafe {
            libc::mmap(
                ptr::null_mut(),
                2 * size,
                libc::PROT_READ | libc::PROT_WRITE,
                libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                -1,
                0,
            )
        };
        if pages == libc::MAP_FAILED {
            return None;
        }
        let code = pages.cast::<u8>();
        let distance = u32::try_from(size).expect("a page is small");
        // `mov r11, [rip + slot]`, 7 bytes, then `jmp [rip + entry]`, 6 bytes, then `int3`.
        // Each word is one page after its trampoline, so every trampoline is the same.
        let mut trampoline = [0xcc_u8; TRAMPOLINE];
        trampoline[..3].copy_from_slice(&[0x4c, 0x8b, 0x1d]);
        trampoline[3..7].copy_from_slice(&(distance - 7).to_le_bytes());
        trampoline[7..9].copy_from_slice(&[0xff, 0x25]);
        trampoline[9..13].copy_from_slice(&(distance + 8 - 13).to_le_bytes());
        for i in 0..size / TRAMPOLINE {
            // SAFETY: Both pages are mapped and writable, and `i` stays within one.
            unsafe {
                ptr::copy_nonoverlapping(trampoline.as_ptr(), code.add(i * TRAMPOLINE), TRAMPOLINE);
                let words = code.add(size + i * TRAMPOLINE).cast::<usize>();
                words.write(first + i);
                words.add(1).write(enter as *const () as usize);
            }
        }
        // SAFETY: The first page of the mapping.
        let sealed = unsafe { libc::mprotect(pages, size, libc::PROT_READ | libc::PROT_EXEC) };
        if sealed != 0 {
            // SAFETY: The whole mapping, which nothing points into yet.
            unsafe { libc::munmap(pages, 2 * size) };
            return None;
        }
        Some(pages.expose_provenance())
    }
}

#[cfg(not(all(target_arch = "x86_64", not(miri))))]
mod arch {
    pub(super) const TRAMPOLINE: usize = 16;

    /// The compiler reports a program that makes stubs for another processor.
    pub(super) fn map_trampolines(_first: usize) -> Option<usize> {
        let _ = super::upcall;
        unreachable!("only x86-64 has callbacks")
    }
}
