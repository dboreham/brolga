/* The C side of the ForeignFp* fixtures: the floating-point settings of the calling thread. */
#define _GNU_SOURCE
#include <fenv.h>
#include <signal.h>

#if defined(__x86_64__)
#include <xmmintrin.h>
#endif

/* 0 to nearest, 1 down, 2 up, 3 toward zero. */
void fp_round(int mode) {
    static const int modes[] = {FE_TONEAREST, FE_DOWNWARD, FE_UPWARD, FE_TOWARDZERO};
    fesetround(modes[mode]);
}

/* The mode as C reads it back, which on x86-64 is from the x87 control word. */
int fp_get_round(void) {
    int mode = fegetround();
    return mode == FE_TONEAREST ? 0 : mode == FE_DOWNWARD ? 1 : mode == FE_UPWARD ? 2 : 3;
}

/* Flush-to-zero, and on x86-64 denormals-are-zero, as -ffast-math sets them. */
void fp_flush(int on) {
#if defined(__x86_64__)
    _mm_setcsr(on ? _mm_getcsr() | 0x8040 : _mm_getcsr() & ~0x8040u);
#elif defined(__aarch64__)
    unsigned long long fpcr;
    __asm__ volatile("mrs %0, fpcr" : "=r"(fpcr));
    fpcr = on ? fpcr | (1ULL << 24) : fpcr & ~(1ULL << 24);
    __asm__ volatile("msr fpcr, %0" : : "r"(fpcr));
#endif
}

static void change_in_handler(int number) {
    (void) number;
    fp_round(1);
    fp_flush(1);
}

/* A handler changes the settings while it runs. What it interrupted keeps its own. */
void fp_change_in_a_handler(void) {
    signal(SIGUSR1, change_in_handler);
    raise(SIGUSR1);
    signal(SIGUSR1, SIG_DFL);
}

#if defined(__x86_64__)
/* Makes an invalid operation trap, in SSE and x87 arithmetic, or no longer. */
void fp_trap_invalid(int on) {
    if (on) {
        feenableexcept(FE_INVALID);
    } else {
        fedisableexcept(FE_INVALID);
    }
}

int fp_traps_invalid(void) { return (fegetexcept() & FE_INVALID) != 0; }

/* Raises the x87 unit's invalid flag, which stays set. */
void fp_x87_invalid(void) {
    volatile long double zero = 0.0L;
    zero = zero / zero;
}

/* An x87 instruction that waits: it takes a trap that is pending. */
int fp_x87_add(void) {
    volatile long double one = 1.0L, two = 2.0L;
    return one + two == 3.0L;
}
#endif
