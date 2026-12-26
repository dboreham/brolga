/* A library whose constructor changes the floating-point settings, as one built with
 * -ffast-math does. ACTION says how; each build is a library of its own. x86-64. */
#include <fenv.h>
#include <xmmintrin.h>

__attribute__((constructor)) static void change(void) {
#if ACTION == 1
    fesetround(FE_UPWARD);
#elif ACTION == 2
    _mm_setcsr(_mm_getcsr() | 0x8040); /* flush-to-zero and denormals-are-zero */
#elif ACTION == 3
    _mm_setcsr(_mm_getcsr() | 0x8000); /* flush-to-zero alone */
#elif ACTION == 4
    unsigned short word = 0x077f; /* the x87 unit alone rounds down */
    __asm__ volatile("fldcw %0" : : "m"(word));
#elif ACTION == 5
    _mm_setcsr(0x1f80); /* back to the start */
#endif
}
