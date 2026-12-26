//! The processor's floating-point settings, which a call to C can change: the rounding mode,
//! whether subnormal numbers are taken and given as zero, and which errors trap. Java's own
//! arithmetic follows them, so each task keeps its own (`tasks` switches them). Here are the two
//! places where the runtime's Rust code has to decide them around a call.
//!
//! Both set the settings in a naked function that calls the work, because Rust code may not be
//! compiled around an `asm!` block that leaves them changed.

/// Runs `work` with the settings IEEE 754 starts with: round to nearest, subnormal numbers as
/// they are, no traps. The runtime's arithmetic that must give one result, such as the text of a
/// `double`, runs here. It costs one read of the settings when they are those already.
///
/// A panic in `work` ends the process when the settings are others.
pub(crate) fn in_ieee<T>(work: impl FnOnce() -> T) -> T {
    if arch::is_ieee() {
        return work();
    }
    through(arch::call_in_ieee, work)
}

/// Runs `work`, which loads a C library, and puts the settings back when its constructors left
/// them so that arithmetic no longer rounds to nearest or takes subnormal numbers as zero. A JVM
/// does the same, and likewise keeps any other change, such as flush-to-zero alone.
pub(crate) fn around_library_load<T>(work: impl FnOnce() -> T) -> T {
    through(arch::call_keeping_arithmetic, work)
}

/// A naked function that calls its first argument with its second.
type Trampoline = unsafe extern "C" fn(extern "C" fn(*mut u8), *mut u8);

#[inline(never)]
fn through<F: FnOnce() -> T, T>(trampoline: Trampoline, work: F) -> T {
    struct Call<F, T> {
        work: Option<F>,
        result: Option<T>,
    }
    extern "C" fn run<F: FnOnce() -> T, T>(call: *mut u8) {
        // SAFETY: `through` passes its own live `Call<F, T>`, which nothing else reads meanwhile.
        let call = unsafe { &mut *call.cast::<Call<F, T>>() };
        let work = call.work.take().expect("a trampoline calls once");
        call.result = Some(work());
    }
    let mut call = Call {
        work: Some(work),
        result: None,
    };
    // SAFETY: `run::<F, T>` takes the `Call<F, T>` it is given.
    unsafe { trampoline(run::<F, T>, (&raw mut call).cast()) };
    call.result.expect("a trampoline calls once")
}

#[cfg(all(target_arch = "x86_64", not(miri)))]
mod arch {
    /// The sticky flags of MXCSR, which are not settings.
    const FLAGS: u32 = 0x3f;
    /// MXCSR as IEEE 754 starts: every trap masked, round to nearest, nothing flushed.
    const IEEE: u32 = 0x1f80;
    /// Where a trampoline keeps its words above its stack pointer: on Windows, above the room a
    /// callee may use for its arguments.
    #[cfg(not(windows))]
    const KEPT: usize = 0;
    #[cfg(windows)]
    const KEPT: usize = 32;
    /// The bytes of a trampoline's frame: those words, 16 bytes, and what lies below them.
    const FRAME: usize = KEPT + 16;

    pub(super) fn is_ieee() -> bool {
        let mut mxcsr = 0u32;
        // SAFETY: `stmxcsr` writes the four bytes of the local.
        unsafe {
            std::arch::asm!(
                "stmxcsr [{}]",
                in(reg) &raw mut mxcsr,
                options(nostack, preserves_flags),
            );
        }
        mxcsr & !FLAGS == IEEE
    }

    #[unsafe(naked)]
    pub(super) unsafe extern "C" fn call_in_ieee(work: extern "C" fn(*mut u8), data: *mut u8) {
        core::arch::naked_asm!(
            "push rbp",
            "mov rbp, rsp",
            "sub rsp, {frame}",
            "stmxcsr [rsp + {kept}]",
            "mov dword ptr [rsp + {kept} + 4], {ieee}",
            "ldmxcsr [rsp + {kept} + 4]",
            #[cfg(not(windows))]
            "mov rax, rdi",
            #[cfg(not(windows))]
            "mov rdi, rsi",
            #[cfg(windows)]
            "mov rax, rcx",
            #[cfg(windows)]
            "mov rcx, rdx",
            "call rax",
            "ldmxcsr [rsp + {kept}]",
            "leave",
            "ret",
            ieee = const IEEE,
            frame = const FRAME,
            kept = const KEPT,
        )
    }

    /// Restores MXCSR and the x87 control word when the call leaves MXCSR with a rounding mode
    /// (bits 13 and 14) or with denormals-are-zero (bit 6).
    #[unsafe(naked)]
    pub(super) unsafe extern "C" fn call_keeping_arithmetic(
        work: extern "C" fn(*mut u8),
        data: *mut u8,
    ) {
        core::arch::naked_asm!(
            "push rbp",
            "mov rbp, rsp",
            "sub rsp, {frame}",
            "stmxcsr [rsp + {kept}]",
            "fnstcw [rsp + {kept} + 4]",
            #[cfg(not(windows))]
            "mov rax, rdi",
            #[cfg(not(windows))]
            "mov rdi, rsi",
            #[cfg(windows)]
            "mov rax, rcx",
            #[cfg(windows)]
            "mov rcx, rdx",
            "call rax",
            "stmxcsr [rsp + {kept} + 8]",
            "test dword ptr [rsp + {kept} + 8], 0x6040",
            "jz 2f",
            "ldmxcsr [rsp + {kept}]",
            "fnclex",
            "fldcw [rsp + {kept} + 4]",
            "2:",
            "leave",
            "ret",
            frame = const FRAME,
            kept = const KEPT,
        )
    }
}

#[cfg(all(target_arch = "aarch64", not(miri)))]
mod arch {
    /// FPCR holds settings only, the flags being in FPSR, and is 0 as IEEE 754 starts.
    pub(super) fn is_ieee() -> bool {
        let fpcr: u64;
        // SAFETY: Reading FPCR has no effect.
        unsafe {
            std::arch::asm!("mrs {}, fpcr", out(reg) fpcr, options(nomem, nostack, preserves_flags));
        }
        fpcr == 0
    }

    #[unsafe(naked)]
    pub(super) unsafe extern "C" fn call_in_ieee(work: extern "C" fn(*mut u8), data: *mut u8) {
        core::arch::naked_asm!(
            "stp x29, x30, [sp, #-32]!",
            "mov x29, sp",
            "mrs x9, fpcr",
            "str x9, [sp, #16]",
            "msr fpcr, xzr",
            "mov x9, x0",
            "mov x0, x1",
            "blr x9",
            "ldr x9, [sp, #16]",
            "msr fpcr, x9",
            "ldp x29, x30, [sp], #32",
            "ret",
        )
    }

    /// Restores FPCR when the call leaves it with a rounding mode (bits 22 and 23) or with
    /// flush-to-zero (bit 24), which on this processor covers operands too.
    #[unsafe(naked)]
    pub(super) unsafe extern "C" fn call_keeping_arithmetic(
        work: extern "C" fn(*mut u8),
        data: *mut u8,
    ) {
        core::arch::naked_asm!(
            "stp x29, x30, [sp, #-32]!",
            "mov x29, sp",
            "mrs x9, fpcr",
            "str x9, [sp, #16]",
            "mov x9, x0",
            "mov x0, x1",
            "blr x9",
            "mrs x9, fpcr",
            "tst x9, #0x1c00000",
            "b.eq 2f",
            "ldr x9, [sp, #16]",
            "msr fpcr, x9",
            "2:",
            "ldp x29, x30, [sp], #32",
            "ret",
        )
    }
}

/// Miri runs no C and has no inline assembly, so the settings never change.
#[cfg(not(all(any(target_arch = "x86_64", target_arch = "aarch64"), not(miri))))]
mod arch {
    pub(super) fn is_ieee() -> bool {
        true
    }

    pub(super) unsafe extern "C" fn call_in_ieee(work: extern "C" fn(*mut u8), data: *mut u8) {
        work(data);
    }

    pub(super) unsafe extern "C" fn call_keeping_arithmetic(
        work: extern "C" fn(*mut u8),
        data: *mut u8,
    ) {
        work(data);
    }
}
