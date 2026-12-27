/* The C side of the Foreign* fixtures. */
#include <signal.h>
#include <stddef.h>
#include <stdint.h>

/* Whatever is above the bits a narrow result has is left as it came. */
int narrow(int value) { return value; }

/* The low half of the register a narrow argument came in. */
long see_int(int value) { return value; }

/* The whole register, or stack slot, that an argument came in. Six integer arguments of x86-64
 * and eight of AArch64 go in registers, so the last of nine is on the stack. */
long whole(long value) { return value; }
long whole_on_stack(long a, long b, long c, long d, long e, long f, long g, long h, long value) {
    return value;
}

static long long counted;
long long counter(void) { return ++counted; }
void count(void) { counted++; }

void bump(int *cell) { (*cell)++; }
void add_to(int amount, int *cell) { *cell += amount; }
void put_long(long long *cell, long long value) { *cell = value; }

static int answer = 42;
int *answer_pointer(void) { return &answer; }
void *nothing(void) { return 0; }
void *number_three(void) { return (void *) 3; }
void *echo_pointer(void *pointer) { return pointer; }
long long address_of(void *pointer) { return (long long) (intptr_t) pointer; }

void empty(void) {}

/* A stop signal that arrives while a loop of calls runs. */
void ask_to_stop(void) { raise(SIGTERM); }

/* Writes to `bytes` of stack from the top down and counts the pages it reached. */
__attribute__((noinline)) long deep(long bytes) {
    volatile char *block = __builtin_alloca(bytes);
    long pages = 0;
    for (long at = bytes - 1; at >= 0; at -= 512) {
        block[at] = 1;
        pages += block[at];
    }
    return pages;
}
