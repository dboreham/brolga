/* The C side of ForeignCallSignals: calls that take as long as the test likes. */
#include <errno.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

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

static void nap(void) {
    struct timespec left = {0, 300 * 1000 * 1000};
    while (nanosleep(&left, &left) != 0) {
    }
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
        nap();
        int signal = i == 0 ? SIGINT : SIGTERM;
        if (sending->to_itself) {
            pthread_kill(pthread_self(), signal);
        } else {
            kill(getpid(), signal);
        }
    }
    nap();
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
