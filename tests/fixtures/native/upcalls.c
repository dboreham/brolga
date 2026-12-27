// C that calls Java back. It is built without frame pointers, so that a walk that follows
// one through C reads whatever C keeps in that register.
#include <arpa/inet.h>
#include <fcntl.h>
#include <fenv.h>
#include <pthread.h>
#include <setjmp.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <ucontext.h>
#include <unistd.h>

typedef int (*compare)(long, long);

// Calls f(a, b) with a number that is no address in rbp.
long with_junk(long a, long b, long (*f)(long, long));
__asm__(".text\n"
        ".globl with_junk\n"
        "with_junk:\n"
        "    push %rbp\n"
        "    movabs $0x1234567812345678, %rbp\n"
        "    call *%rdx\n"
        "    pop %rbp\n"
        "    ret\n");

static void insertion(int64_t *items, long count, compare by, int junk) {
    for (long i = 1; i < count; i++) {
        for (long j = i; j > 0; j--) {
            long a = items[j - 1], b = items[j];
            int order = junk ? (int)with_junk(a, b, (long (*)(long, long))by) : by(a, b);
            if (order <= 0) {
                break;
            }
            items[j - 1] = b;
            items[j] = a;
        }
    }
}

void sort_plain(int64_t *items, long count, compare by) { insertion(items, count, by, 0); }

void sort_junk(int64_t *items, long count, compare by) { insertion(items, count, by, 1); }

long apply(long (*f)(long), long value) { return f(value); }

long apply_twice(long (*f)(long), long value) { return f(f(value)); }

void run(void (*f)(void)) { f(); }

static void (*on_signal)(void);

static void call_on_signal(int signal) { on_signal(); }

// Raises a signal whose handler calls f, which so runs while this call to C does.
void run_on_signal(void (*f)(void)) {
    on_signal = f;
    signal(SIGALRM, call_on_signal);
    raise(SIGALRM);
    signal(SIGALRM, SIG_DFL);
}

// Calls f while C rounds upward, and gives -1 if that setting did not survive the call.
double rounding_upward(double (*f)(double, double)) {
    fesetround(FE_UPWARD);
    double result = f(1, 3);
    int kept = fegetround() == FE_UPWARD;
    fesetround(FE_TONEAREST);
    return kept ? result : -1;
}

long many(long (*f)(long, long, long, long, long, long, long, long, double, double, double,
                    double, double, double, double, double, double, double, float, int)) {
    return f(1, 2, 3, 4, 5, 6, 7, 8, 1.5, 2.5, 3.5, 4.5, 5.5, 6.5, 7.5, 8.5, 9.5, 10.5,
             11.5f, -12);
}

long narrow(long (*f)(int8_t, int16_t, uint16_t, _Bool, int, float)) {
    return f(-3, -4000, 60000, 1, -5, 2.25f);
}

// Calls f with ones, or other leftovers, in every bit above each narrow argument, in registers
// and on the stack. A caller need not clear them.
long dirty(void (*f)(void)) {
    typedef long (*wide)(uint64_t, uint64_t, uint64_t, uint64_t, uint64_t, uint64_t, uint64_t,
                         uint64_t, uint64_t, uint64_t, double);
    uint64_t bits = 0xffffffff40100000u; // 2.25f below ones.
    double f32;
    memcpy(&f32, &bits, sizeof f32);
    return ((wide)f)(0xffffffffffffff85u, 0xffffffffffff8001u, 0xfffffffffffffffeu,
                     0xffffffffffffff00u, 0x0101010101010102u, 0xffffffff87654321u,
                     0xffffffffffffff7fu, 0xffffffffffff7ffeu, 0xffffffffffff0041u,
                     0x0000000000000100u, f32);
}

double returns(int8_t (*b)(void), int16_t (*s)(void), uint16_t (*c)(void), _Bool (*z)(void),
               int (*i)(void), float (*f)(void), double (*d)(void), long (*j)(void)) {
    double total = 0;
    total = total * 1000 + b();
    total = total * 1000 + s();
    total = total * 1000 + c();
    total = total * 1000 + z();
    total = total * 1000 + i();
    total = total * 1000 + f();
    total = total * 1000 + d();
    total = total * 1000 + j();
    return total;
}

// What follows breaks a rule, so that the program ends with a report.

static jmp_buf jumped;

// Called from a callback, it leaves that callback's frames behind.
void jump_out(void) { longjmp(jumped, 1); }

// Jumps over one callback, then calls another before it returns.
long jump_then_call(long (*leaves)(long), long (*f)(long)) {
    if (setjmp(jumped) == 0) {
        leaves(0);
        return -1;
    }
    return f(1);
}

// Jumps over a callback and returns to Java.
long jump_then_return(long (*leaves)(long)) {
    if (setjmp(jumped) == 0) {
        leaves(0);
    }
    return 0;
}

static ucontext_t outside, own;
static void (*on_own_stack)(void);

static void enter_own_stack(void) { on_own_stack(); }

void call_on_own_stack(void (*f)(void)) {
    static const size_t size = 256 * 1024;
    on_own_stack = f;
    getcontext(&own);
    own.uc_stack.ss_sp = malloc(size);
    own.uc_stack.ss_size = size;
    own.uc_link = &outside;
    makecontext(&own, enter_own_stack, 0);
    swapcontext(&outside, &own);
}

// The same on a stack in static memory, which lies below every stack of Java's.
void call_on_static_stack(void (*f)(void)) {
    static _Alignas(16) char stack[256 * 1024];
    on_own_stack = f;
    getcontext(&own);
    own.uc_stack.ss_sp = stack;
    own.uc_stack.ss_size = sizeof stack;
    own.uc_link = &outside;
    makecontext(&own, enter_own_stack, 0);
    swapcontext(&outside, &own);
}

// The same on a stack right below the one that calls this, where a new mapping often lands.
void call_on_stack_below(void (*f)(void)) {
    static const size_t size = 256 * 1024;
    char line[512];
    unsigned long here = (unsigned long)line, low = 0, start, end, before = 0;
    void *stack = MAP_FAILED;
    FILE *maps = fopen("/proc/self/maps", "r");
    // The lowest address of the run of mappings without a gap that holds this frame.
    while (maps && fgets(line, sizeof line, maps)) {
        if (sscanf(line, "%lx-%lx", &start, &end) != 2) continue;
        if (start != before) low = start;
        before = end;
        if (here < end) break;
    }
    if (maps) {
        fclose(maps);
        stack = mmap((void *)(low - size), size, PROT_READ | PROT_WRITE,
                     MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    }
    if (stack == MAP_FAILED) return;
    on_own_stack = f;
    getcontext(&own);
    own.uc_stack.ss_sp = stack;
    own.uc_stack.ss_size = size;
    own.uc_link = &outside;
    makecontext(&own, enter_own_stack, 0);
    swapcontext(&outside, &own);
}

static void (*kept)(void);

void keep(void (*f)(void)) { kept = f; }

void call_kept(void) { kept(); }

static void at_exit_call(void) { kept(); }

void call_at_exit(void (*f)(void)) {
    kept = f;
    atexit(at_exit_call);
}

static void *on_thread(void *f) {
    ((void (*)(void))f)();
    return 0;
}

void call_on_thread(void (*f)(void)) {
    pthread_t thread;
    pthread_create(&thread, 0, on_thread, (void *)f);
    pthread_join(thread, 0);
}

static void *send_slowly(void *port) {
    struct sockaddr_in to = {.sin_family = AF_INET, .sin_port = htons((uint16_t)(intptr_t)port)};
    to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    usleep(50000);
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (connect(fd, (struct sockaddr *)&to, sizeof to) == 0) {
        usleep(50000);
        // A write that fails shows in what Java reads.
        ssize_t sent = write(fd, "hi", 2);
        (void)sent;
    }
    close(fd);
    return NULL;
}

// Calls f(port) while a thread of C's connects to that port of this machine, and sends two bytes
// after a while.
long apply_with_a_peer(long (*f)(long), long port) {
    pthread_t peer;
    pthread_create(&peer, NULL, send_slowly, (void *)(intptr_t)port);
    long result = f(port);
    pthread_join(peer, NULL);
    return result;
}

// What follows passes addresses to a callback and takes them back.

typedef void *(*pick)(void *, void *);

// Calls f with two pointers and returns what it returns.
void *choose(pick f, void *first, void *second) { return f(first, second); }

// The same with two pointers into C's own memory, and gives what the result points at.
long choose_own(pick f) {
    static int64_t first = 111, second = 222;
    int64_t *chosen = f(&first, &second);
    return chosen ? *chosen : -1;
}

// Null pointers in, and whether a null pointer came out.
long choose_nulls(pick f) { return f(0, 0) == 0; }

// Pointers among numbers, more of each than there are registers for them.
long spread(long (*f)(void *, double, void *, long, void *, float, void *, long, void *, long,
                      void *, double, void *, void *)) {
    static int64_t n[8] = {1, 2, 3, 4, 5, 6, 7, 8};
    return f(&n[0], 1.5, &n[1], 10, &n[2], 2.5f, &n[3], 20, &n[4], 30, &n[5], 3.5, &n[6], &n[7]);
}

// Calls f for good, with nothing of C's own that waits.
void call_for_good(void (*f)(void)) {
    for (;;) f();
}

// Calls f, then waits for good.
void call_then_wait(void (*f)(void)) {
    f();
    for (;;) pause();
}

void raise_term(void) { raise(SIGTERM); }

void nonblocking_input(void) { fcntl(0, F_SETFL, fcntl(0, F_GETFL) | O_NONBLOCK); }

// Puts a full pipe that does not block in place of standard input. Nothing has written to that
// descriptor, so the runtime has not yet learned what it is.
void full_input(void) {
    int ends[2];
    char byte[4096] = {0};
    if (pipe(ends) != 0) abort();
    fcntl(ends[1], F_SETFL, O_NONBLOCK);
    while (write(ends[1], byte, sizeof byte) > 0) {}
    while (write(ends[1], byte, 1) > 0) {}
    dup2(ends[1], 0);
    close(ends[1]);
}
