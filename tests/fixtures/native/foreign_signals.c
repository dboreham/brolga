/* The C side of ForeignCallSignals: calls that take as long as the test likes. */
#define _GNU_SOURCE
#include <errno.h>
#include <pthread.h>
#include <malloc.h>
#include <signal.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

static int acknowledged[2];

static void say(const char *line) {
    if (write(1, line, strlen(line)) < 0) {
        abort();
    }
}

/* Waits for a byte of input, however often a signal interrupts it. */
static void read_a_byte(void) {
    char byte;
    while (read(0, &byte, 1) < 0) {
        if (errno != EINTR) {
            abort();
        }
    }
}

void wait_for_input(void) {
    say("in C\n");
    read_a_byte();
}

__attribute__((noreturn)) static void never(void) {
    for (;;) {
        pause();
    }
}

void forever(void) {
    say("in C\n");
    never();
}

/* Never returns, from below `bytes` of its own stack. */
__attribute__((noinline)) void deep_forever(long bytes) {
    volatile char *block = __builtin_alloca(bytes);
    for (long at = bytes - 1; at >= 0; at -= 512) {
        block[at] = 1;
    }
    forever();
}

struct sending {
    int to_itself;
    int count;
};

/* Sends the process SIGINT and then, if asked for two, SIGTERM, from a thread of C's own: with
 * `to_itself` to this thread alone, so it has to pass them on. */
static void *send(void *argument) {
    const struct sending *sending = argument;
    for (int i = 0; i < sending->count; i++) {
        int signal = i == 0 ? SIGINT : SIGTERM;
        if (sending->to_itself) {
            pthread_kill(pthread_self(), signal);
        } else {
            kill(getpid(), signal);
        }
        char byte;
        while (read(acknowledged[0], &byte, 1) < 0) {
            if (errno != EINTR) {
                abort();
            }
        }
    }
    return 0;
}

/* One signal: returns once it is sent. Two: never returns. */
void signalled_from_a_thread(int to_itself, int count) {
    static struct sending sending;
    sending.to_itself = to_itself;
    sending.count = count;
    say("in C\n");
    pthread_t thread;
    if (pthread_create(&thread, 0, send, &sending) != 0 || pthread_join(thread, 0) != 0) {
        abort();
    }
    if (count > 1) {
        never();
    }
}
/* Acknowledge delivery after the runtime's handler, on the Java thread. */
static struct sigaction watched[NSIG];
static pid_t java_thread;
static int gate_collection;
static int gate_allocation;
static unsigned allocations;

static void observed(int signal, siginfo_t *info, void *context) {
    int saved = errno;
    struct sigaction *previous = &watched[signal];
    if (previous->sa_flags & SA_SIGINFO) {
        previous->sa_sigaction(signal, info, context);
    } else {
        previous->sa_handler(signal);
    }
    if (gettid() == java_thread && info->si_code != SI_TIMER) {
        say(signal == SIGINT ? "handled INT\n" : "handled TERM\n");
        if (write(acknowledged[1], "x", 1) != 1) {
            _exit(125);
        }
    }
    errno = saved;
}

void observe_signals(int gate) {
    if (pipe(acknowledged) != 0) {
        abort();
    }
    java_thread = gettid();
    gate_collection = gate == 2;
    gate_allocation = gate == 3;
    int signals[] = {SIGHUP, SIGINT, SIGTERM};
    for (unsigned i = 0; i < sizeof signals / sizeof *signals; i++) {
        int signal = signals[i];
        if (sigaction(signal, 0, &watched[signal]) != 0) {
            abort();
        }
        struct sigaction action = watched[signal];
        action.sa_sigaction = observed;
        action.sa_flags |= SA_SIGINFO;
        if (sigaction(signal, &action, 0) != 0) {
            abort();
        }
    }
}

/* Two equal standard signals pending together represent one delivery. */
void merged_signals(void) {
    sigset_t held;
    sigemptyset(&held);
    sigaddset(&held, SIGINT);
    if (sigprocmask(SIG_BLOCK, &held, 0) != 0) {
        abort();
    }
    say("blocked\n");
    read_a_byte();
    if (sigprocmask(SIG_UNBLOCK, &held, 0) != 0) {
        abort();
    }
    forever();
}

/* LD_PRELOAD runs this before the executable has installed its runtime handlers. */
__attribute__((constructor)) static void before_main(void) {
    const char *image = getenv("SIGNAL_BEFORE_MAIN");
    if (image && strcmp(image, program_invocation_short_name) == 0) {
        raise(SIGTERM);
        abort();
    }
}

/* In the preloaded collection cases the collector frees the fixture's large, dead array here.
 * Holding that free puts delivery inside a collection, without a sleep or a Java callback. */
extern void __libc_free(void *allocation);
extern void __interceptor_free(void *allocation) __attribute__((weak));

void free(void *allocation) {
    if (gate_collection && allocation && malloc_usable_size(allocation) >= 32000000) {
        gate_collection = 0;
        say("collecting\n");
        read_a_byte();
    }
    if (__interceptor_free) {
        __interceptor_free(allocation);
    } else {
        __libc_free(allocation);
    }
}

/* The first large array is the input; the second is the sort's workspace. */
extern void *__libc_calloc(size_t count, size_t size);
extern void *__interceptor_calloc(size_t count, size_t size) __attribute__((weak));

void *calloc(size_t count, size_t size) {
    void *allocation = __interceptor_calloc
            ? __interceptor_calloc(count, size) : __libc_calloc(count, size);
    if (gate_allocation && count * size >= 24000000 && ++allocations == 2) {
        gate_allocation = 0;
        say("sorting allocation\n");
        read_a_byte();
    }
    return allocation;
}
