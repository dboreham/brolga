/* Raises a signal at a chosen point of a wait or of a write, and records how the call then
   ended.

   A wait is a ppoll, or the pselect of the macOS waits, that has a mask or a time limit other
   than zero. WAIT_WINDOW_RAISE picks where the first one gets WAIT_WINDOW_SIGNAL:
     block   just before the call that blocks the signals for it. WAIT_WINDOW_SITE names that
             call, as a run with "before" printed it: where it was made from, and how many
             calls had been made from there by then
     before  just before the wait, which comes after the runtime's last look for a signal
     after   as the wait returns ready or at the end of its time
   A wait that follows a raise is given at most 10 s, and one that takes that long is recorded as
   stalled. With "block", a call that restores the stop signals' mask before any wait, on the
   thread that blocked them, is recorded as unblocked once it has succeeded.

   WAIT_WINDOW_INPUT puts a pipe that holds "g", and keeps its writer, on the descriptor of that
   wait first, so that the wait finds it ready and nothing else.

   WAIT_WINDOW_LATE is a time in milliseconds to spend in each call that blocks the signals up
   to the first wait, to let a sleep's time run out before that wait.

   WAIT_WINDOW_MARK raises the signal once, inside the first access call for the path MARK.

   WAIT_WINDOW_NONBLOCK makes the descriptor of the first wait non-blocking just before it waits,
   as another process that shares it can.

   WAIT_WINDOW_REFUSE=pipe or thread makes every new pipe or thread fail.

   WAIT_WINDOW_FEED=recv, accept4 or send acts as the peer of a socket after each such call that
   found nothing to do: before the call reports that, a byte "g" is sent to the socket, a
   connection is made to the listener, or what the socket has sent is read, and the shim waits
   until the socket is ready. So the event comes between the try and the wait. The other end of
   a connection must be in this process.

   WAIT_WINDOW_STOP stops a terminal's output before the first write to it of bytes that start
   with MARK, and then raises the signal, so that the write waits with nothing written. A stopped
   terminal of macOS still takes some bytes, so it is filled first. After 10 s the output is
   started again, which is recorded as stalled.

   The first descriptor found closed is recorded, as ppoll reports it or as fcntl(F_GETFD) does
   before a pselect. One found closed a hundred times ends the process.

   With WAIT_WINDOW_LOG set, the process prints the events on standard error as it exits, one a
   line after "shim: ". With "before" it also prints, after "shim-site: ", the call that blocked
   the signals for the wait. */
#define _GNU_SOURCE
/* On macOS `pselect` then means `pselect$DARWIN_EXTSN`, the one the runtime calls. */
#define _DARWIN_UNLIMITED_SELECT
#include <dlfcn.h>
#include <errno.h>
#include <execinfo.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <termios.h>
#include <time.h>
#include <unistd.h>

#include "replace.h"

#define EVENTS 64
#define LINE 64
static char events[EVENTS][LINE];
static int recorded;

__attribute__((format(printf, 1, 2))) static void record(const char *format, ...) {
    int slot = __atomic_fetch_add(&recorded, 1, __ATOMIC_SEQ_CST);
    if (slot >= EVENTS) {
        _exit(95);
    }
    va_list args;
    va_start(args, format);
    vsnprintf(events[slot], LINE, format, args);
    va_end(args);
}

#ifdef __linux__
static int (*real_ppoll)(struct pollfd *, nfds_t, const struct timespec *, const sigset_t *);
#endif
static int (*real_pselect)(int, fd_set *, fd_set *, fd_set *, const struct timespec *,
                           const sigset_t *);
static int (*real_fcntl)(int, int, ...);
static int (*real_sigmask)(int, const sigset_t *, sigset_t *);
static ssize_t (*real_write)(int, const void *, size_t);

/* One call that blocks the signals: where it was made from, and which of the calls from there it
   was, counted from 1. */
struct block {
    uint64_t site;
    int occurrence;
};

#ifdef __linux__
static ssize_t (*real_recv)(int, void *, size_t, int);
static ssize_t (*real_send)(int, const void *, size_t, int);
static int (*real_accept4)(int, struct sockaddr *, socklen_t *, int);
#endif

static struct {
    const char *raise;
    const char *feed;
    struct block block;
    int signo, input, stop, mark, nonblock;
    long late;
} wanted;

/* This thread's last call that blocked the signals. */
static _Thread_local struct block last_block;
/* The one before the first wait. */
static struct block wait_block;
/* Set from a raise before the block until the mask is restored or a wait begins. */
static int raised_at_block;
/* The thread that raised before its block, and its mask then. */
static pthread_t blocker;
static sigset_t mask_before_block;
/* Set once the first wait has been chosen. */
static int waited;

static int raise_is(const char *when) { return wanted.raise && strcmp(wanted.raise, when) == 0; }

static void print(const char *line, int length) {
    if (real_write(2, line, (size_t)length) != length) {
        _exit(99);
    }
}

static void report(void) {
    char line[LINE + 16];
    for (int slot = 0; slot < recorded && slot < EVENTS; slot++) {
        print(line, snprintf(line, sizeof line, "shim: %s\n", events[slot]));
    }
    if (raise_is("before")) {
        print(line, snprintf(line, sizeof line, "shim-site: %llx %d\n",
                             (unsigned long long)wait_block.site, wait_block.occurrence));
    }
}

__attribute__((constructor)) static void prepare(void) {
    static int prepared;
    if (__atomic_exchange_n(&prepared, 1, __ATOMIC_SEQ_CST)) {
        return;
    }
#ifdef __linux__
    real_ppoll = (int (*)(struct pollfd *, nfds_t, const struct timespec *,
                          const sigset_t *))SYSTEMS(ppoll);
#endif
    real_pselect = (int (*)(int, fd_set *, fd_set *, fd_set *, const struct timespec *,
                            const sigset_t *))SYSTEMS(pselect);
    real_fcntl = (int (*)(int, int, ...))SYSTEMS(fcntl);
    real_write = (ssize_t (*)(int, const void *, size_t))SYSTEMS(write);
#ifdef __linux__
    real_recv = (ssize_t (*)(int, void *, size_t, int))SYSTEMS(recv);
    real_send = (ssize_t (*)(int, const void *, size_t, int))SYSTEMS(send);
    real_accept4 = (int (*)(int, struct sockaddr *, socklen_t *, int))SYSTEMS(accept4);
#endif
    wanted.feed = getenv("WAIT_WINDOW_FEED");
    const char *signo = getenv("WAIT_WINDOW_SIGNAL");
    const char *site = getenv("WAIT_WINDOW_SITE");
    const char *late = getenv("WAIT_WINDOW_LATE");
    wanted.raise = getenv("WAIT_WINDOW_RAISE");
    wanted.signo = signo ? atoi(signo) : 0;
    if (site) {
        char *rest;
        wanted.block.site = strtoull(site, &rest, 16);
        wanted.block.occurrence = atoi(rest);
    }
    wanted.late = late ? atol(late) : 0;
    wanted.input = getenv("WAIT_WINDOW_INPUT") != NULL;
    wanted.stop = getenv("WAIT_WINDOW_STOP") != NULL;
    wanted.mark = getenv("WAIT_WINDOW_MARK") != NULL;
    wanted.nonblock = getenv("WAIT_WINDOW_NONBLOCK") != NULL;
    /* The first backtrace loads the unwinder, which must not happen inside a wrapped call. */
    void *frame[1];
    backtrace(frame, 1);
    if (getenv("WAIT_WINDOW_LOG")) {
        atexit(report);
    }
}

static void raise_the_signal(void) {
    record("raise %d", wanted.signo);
    raise(wanted.signo);
}

/* Names the call that reached the caller of this by the code offsets of the frames above it. A
   sanitizer's interceptor adds a frame, so several are taken. */
__attribute__((noinline)) static uint64_t call_site(void) {
    void *frames[5];
    int depth = backtrace(frames, 5);
    uint64_t site = 0;
    for (int frame = 2; frame < depth; frame++) {
        Dl_info object;
        if (dladdr(frames[frame], &object)) {
            site = site * 1000003 ^ (uint64_t)((char *)frames[frame] - (char *)object.dli_fbase);
        }
    }
    return site;
}

/* Counts this call among those made from `site`. */
static struct block block_at(uint64_t site) {
    static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
    static struct block sites[64];
    pthread_mutex_lock(&lock);
    size_t each = 0;
    size_t room = sizeof sites / sizeof *sites;
    while (each < room && sites[each].occurrence && sites[each].site != site) {
        each++;
    }
    if (each == room) {
        _exit(98);
    }
    sites[each].site = site;
    sites[each].occurrence++;
    struct block block = sites[each];
    pthread_mutex_unlock(&lock);
    return block;
}

/* Whether `set` blocks and unblocks the stop signals as `other` does. */
static int same_stop_signals(const sigset_t *set, const sigset_t *other) {
    return sigismember(set, SIGHUP) == sigismember(other, SIGHUP) &&
           sigismember(set, SIGINT) == sigismember(other, SIGINT) &&
           sigismember(set, SIGTERM) == sigismember(other, SIGTERM);
}

int REPLACEMENT(pthread_sigmask)(int how, const sigset_t *set, sigset_t *old) {
    if (!real_sigmask) {
        real_sigmask =
            (int (*)(int, const sigset_t *, sigset_t *))SYSTEMS(pthread_sigmask);
    }
    if (how == SIG_BLOCK && set && sigismember(set, SIGHUP) == 1 &&
        sigismember(set, SIGINT) == 1 && sigismember(set, SIGTERM) == 1) {
        if (wanted.late && !__atomic_load_n(&waited, __ATOMIC_SEQ_CST)) {
            struct timespec left = {wanted.late / 1000, wanted.late % 1000 * 1000 * 1000};
            while (nanosleep(&left, &left) != 0 && errno == EINTR) {
            }
        }
        if (wanted.raise) {
            last_block = block_at(call_site());
            if (raise_is("block") && last_block.site == wanted.block.site &&
                last_block.occurrence == wanted.block.occurrence) {
                blocker = pthread_self();
                real_sigmask(SIG_SETMASK, NULL, &mask_before_block);
                raised_at_block = 1;
                raise_the_signal();
            }
        }
    }
    int restores = how == SIG_SETMASK && set && raised_at_block &&
                   pthread_equal(blocker, pthread_self()) &&
                   same_stop_signals(set, &mask_before_block);
    int result = real_sigmask(how, set, old);
    if (restores && result == 0) {
        raised_at_block = 0;
        record("unblocked");
    }
    return result;
}
REPLACE(pthread_sigmask);

static const char *named(short events) {
    static const struct {
        short bit;
        const char *name;
    } bits[] = {{POLLIN, "in"},   {POLLOUT, "out"},       {POLLERR, "err"},
                {POLLHUP, "hup"}, {POLLNVAL, "invalid"}};
    static char names[40];
    names[0] = 0;
    for (size_t each = 0; each < sizeof bits / sizeof *bits; each++) {
        if (events & bits[each].bit) {
            strcat(names, names[0] ? "+" : "");
            strcat(names, bits[each].name);
        }
    }
    return names;
}

/* One wait, by either call. */
struct waiting {
    /* How many descriptors it waits for: 0 or 1. */
    nfds_t count;
    int fd;
    short events;
    /* What the call found, once it has returned more than 0. */
    short found;
    const sigset_t *mask;
    struct pollfd *polled;
    int bound;
    fd_set *reads, *writes, *errors;
    /* Makes the call itself, with `limit`. */
    int (*make)(struct waiting *, const struct timespec *limit);
};

#ifdef __linux__
static int make_ppoll(struct waiting *wait, const struct timespec *limit) {
    int result = real_ppoll(wait->polled, wait->count, limit, wait->mask);
    if (result > 0 && wait->count) {
        wait->found = wait->polled[0].revents;
    }
    return result;
}
#endif

static int make_pselect(struct waiting *wait, const struct timespec *limit) {
    int result = real_pselect(wait->bound, wait->reads, wait->writes, wait->errors, limit,
                              wait->mask);
    if (result > 0) {
        wait->found = (wait->reads && FD_ISSET(wait->fd, wait->reads) ? POLLIN : 0) |
                      (wait->writes && FD_ISSET(wait->fd, wait->writes) ? POLLOUT : 0);
    }
    return result;
}

static void record_wait(const struct waiting *wait, const struct timespec *limit) {
    if (wait->count == 0) {
        record("wait none %s", !limit ? "unlimited"
                               : limit->tv_sec || limit->tv_nsec ? "timed"
                                                                 : "zero");
    } else {
        record("wait fd %d %s", wait->fd, named(wait->events));
    }
}

static void put_input_on(int fd) {
    int ends[2];
    if (private_pipe(ends) != 0 || real_write(ends[1], "g", 1) != 1 ||
        dup2(ends[0], fd) != fd) {
        _exit(97);
    }
    close(ends[0]);
}

/* The wait that gets the raise, or the one that follows a raise before the block. */
static int chosen_wait(struct waiting *wait, const struct timespec *limit) {
    wait_block = last_block;
    record_wait(wait, limit);
    if (wanted.input) {
        if (wait->count != 1) {
            _exit(97);
        }
        put_input_on(wait->fd);
    }
    if (wanted.nonblock &&
        (wait->count != 1 ||
         fcntl(wait->fd, F_SETFL, fcntl(wait->fd, F_GETFL) | O_NONBLOCK) != 0)) {
        _exit(97);
    }
    int after = raise_is("after");
    struct timespec rescue = {10, 0};
    int capped = !after && (!limit || limit->tv_sec >= rescue.tv_sec);
    if (raise_is("before")) {
        raise_the_signal();
    }
    int result = wait->make(wait, capped ? &rescue : limit);
    int error = errno;
    if (result < 0) {
        record(error == EINTR ? "interrupted" : "failed");
    } else if (result == 0) {
        record(capped ? "stalled" : "expired");
    } else {
        record("ready %s", wait->count ? named(wait->found) : "");
    }
    if (after && result >= 0) {
        raise_the_signal();
    }
    errno = error;
    return result;
}

static int intercept(struct waiting *wait, const struct timespec *limit) {
    int waits = wait->mask || !limit || limit->tv_sec || limit->tv_nsec;
    int chosen = waits &&
                 (raised_at_block || raise_is("before") || raise_is("after") || wanted.nonblock) &&
                 !__atomic_exchange_n(&waited, 1, __ATOMIC_SEQ_CST);
    if (chosen) {
        raised_at_block = 0;
    }
    return chosen ? chosen_wait(wait, limit) : wait->make(wait, limit);
}

/* Records the first descriptor found closed, and gives up on one that is asked again and again. */
static void found_closed(int fd) {
    static int closed;
    int times = __atomic_add_fetch(&closed, 1, __ATOMIC_SEQ_CST);
    if (times == 1) {
        record("invalid fd %d", fd);
    } else if (times == 100) {
        static const char line[] = "shim: spinning on a closed descriptor\n";
        print(line, (int)sizeof line - 1);
        _exit(96);
    }
}

#ifdef __linux__
int REPLACEMENT(ppoll)(struct pollfd *fds, nfds_t count, const struct timespec *limit,
                       const sigset_t *mask) {
    prepare();
    if (count > 1) {
        _exit(97);
    }
    struct waiting wait = {
        .count = count,
        .fd = count ? fds[0].fd : -1,
        .events = count ? fds[0].events : 0,
        .mask = mask,
        .polled = fds,
        .make = make_ppoll,
    };
    int result = intercept(&wait, limit);
    if (result > 0 && count && (wait.found & POLLNVAL)) {
        found_closed(wait.fd);
    }
    return result;
}
#endif

int REPLACEMENT(pselect)(int bound, fd_set *reads, fd_set *writes, fd_set *errors,
                         const struct timespec *limit, const sigset_t *mask) {
    prepare();
    struct waiting wait = {
        .fd = -1,
        .mask = mask,
        .bound = bound,
        .reads = reads,
        .writes = writes,
        .errors = errors,
        .make = make_pselect,
    };
    for (int fd = 0; fd < bound; fd++) {
        short events = (reads && FD_ISSET(fd, reads) ? POLLIN : 0) |
                       (writes && FD_ISSET(fd, writes) ? POLLOUT : 0);
        if (events) {
            if (++wait.count > 1) {
                _exit(97);
            }
            wait.fd = fd;
            wait.events = events;
        }
    }
    return intercept(&wait, limit);
}
REPLACE(pselect);

int REPLACEMENT(fcntl)(int fd, int command, ...) {
    prepare();
    va_list rest;
    va_start(rest, command);
    void *argument = va_arg(rest, void *);
    va_end(rest);
    int result = real_fcntl(fd, command, argument);
    if (command == F_GETFD && result < 0) {
        int error = errno;
        found_closed(fd);
        errno = error;
    }
    return result;
}
REPLACE(fcntl);

static int returned;
static int stopped_terminal;

/* Starts the terminal's output again if the write has not returned. */
static void *rescue(void *unused) {
    struct timespec step = {0, 5 * 1000 * 1000};
    for (int waited = 0; waited < 2000; waited++) {
        nanosleep(&step, NULL);
        if (__atomic_load_n(&returned, __ATOMIC_SEQ_CST)) {
            return unused;
        }
    }
    record("write-stalled");
    if (tcflow(stopped_terminal, TCOON) != 0) {
        _exit(97);
    }
    return unused;
}

/* Stops a terminal's output and leaves it no room. */
static void stop_output(int terminal) {
#ifdef __APPLE__
    /* What the terminal still holds would never reach its reader. */
    if (tcdrain(terminal) != 0 || tcflow(terminal, TCOOFF) != 0) {
        _exit(97);
    }
    int flags = fcntl(terminal, F_GETFL);
    if (flags < 0 || fcntl(terminal, F_SETFL, flags | O_NONBLOCK) != 0) {
        _exit(97);
    }
    while (real_write(terminal, ".", 1) == 1) {
    }
    if (errno != EAGAIN || fcntl(terminal, F_SETFL, flags) != 0) {
        _exit(97);
    }
#else
    if (tcflow(terminal, TCOOFF) != 0) {
        _exit(97);
    }
#endif
}

static int refused(const char *what) {
    const char *asked = getenv("WAIT_WINDOW_REFUSE");
    return asked && strcmp(asked, what) == 0;
}

int REPLACEMENT(pipe)(int ends[2]) {
    static int (*real)(int[2]);
    if (refused("pipe")) {
        errno = EMFILE;
        return -1;
    }
    if (!real) {
        real = (int (*)(int[2]))SYSTEMS(pipe);
    }
    return real(ends);
}
REPLACE(pipe);

int REPLACEMENT(pthread_create)(pthread_t *thread, const pthread_attr_t *attributes,
                                void *(*run)(void *), void *argument) {
    static int (*real)(pthread_t *, const pthread_attr_t *, void *(*)(void *), void *);
    if (refused("thread")) {
        return EAGAIN;
    }
    if (!real) {
        real = (int (*)(pthread_t *, const pthread_attr_t *, void *(*)(void *),
                        void *))SYSTEMS(pthread_create);
    }
    return real(thread, attributes, run, argument);
}
REPLACE(pthread_create);

ssize_t REPLACEMENT(write)(int fd, const void *bytes, size_t length) {
    prepare();
    static int stopped;
    if (!wanted.stop || length < 4 || memcmp(bytes, "MARK", 4) != 0 || !isatty(fd) ||
        __atomic_exchange_n(&stopped, 1, __ATOMIC_SEQ_CST)) {
        return real_write(fd, bytes, length);
    }
    stopped_terminal = fd;
    stop_output(fd);
    record("stopped");
    /* The helper takes no signal meant for the program. */
    sigset_t all, before;
    pthread_t helper;
    sigfillset(&all);
    pthread_sigmask(SIG_SETMASK, &all, &before);
    if (pthread_create(&helper, NULL, rescue, NULL) != 0) {
        _exit(97);
    }
    pthread_sigmask(SIG_SETMASK, &before, NULL);
    raise_the_signal();
    ssize_t result = real_write(fd, bytes, length);
    int error = errno;
    __atomic_store_n(&returned, 1, __ATOMIC_SEQ_CST);
    pthread_join(helper, NULL);
    if (result < 0) {
        record(error == EINTR ? "write-interrupted" : "write-failed");
    } else {
        record("wrote %zd", result);
    }
    errno = error;
    return result;
}
REPLACE(write);

int REPLACEMENT(access)(const char *path, int mode) {
    static int (*real_access)(const char *, int);
    static int raised;
    if (!real_access) {
        real_access = (int (*)(const char *, int))SYSTEMS(access);
    }
    prepare();
    if (wanted.mark && strcmp(path, "MARK") == 0 &&
        !__atomic_exchange_n(&raised, 1, __ATOMIC_SEQ_CST)) {
        raise_the_signal();
    }
    return real_access(path, mode);
}
REPLACE(access);

#ifdef __linux__
/* Whether `fd` is a socket bound to `address`. */
static int bound_to(int fd, const struct sockaddr_storage *address, socklen_t length) {
    struct sockaddr_storage local = {0};
    socklen_t size = sizeof local;
    return getsockname(fd, (struct sockaddr *)&local, &size) == 0 && size == length &&
           memcmp(&local, address, size) == 0;
}

/* The socket of this process at the other end of `fd`. */
static int other_end(int fd) {
    struct sockaddr_storage far = {0}, near = {0}, theirs = {0};
    socklen_t far_length = sizeof far, near_length = sizeof near;
    if (getpeername(fd, (struct sockaddr *)&far, &far_length) != 0 ||
        getsockname(fd, (struct sockaddr *)&near, &near_length) != 0) {
        _exit(94);
    }
    for (int other = 3; other < 256; other++) {
        socklen_t length = sizeof theirs;
        if (other != fd && bound_to(other, &far, far_length) &&
            getpeername(other, (struct sockaddr *)&theirs, &length) == 0 &&
            length == near_length && memcmp(&theirs, &near, length) == 0) {
            return other;
        }
    }
    _exit(94);
}

static int ready_for(int fd, short events, int millis) {
    struct pollfd polled = {.fd = fd, .events = events};
    return poll(&polled, 1, millis) == 1;
}

static int feeds(const char *call) { return wanted.feed && strcmp(wanted.feed, call) == 0; }

ssize_t recv(int fd, void *buffer, size_t length, int flags) {
    prepare();
    ssize_t got = real_recv(fd, buffer, length, flags);
    if (got < 0 && errno == EAGAIN && feeds("recv")) {
        if (real_send(other_end(fd), "g", 1, 0) != 1 || !ready_for(fd, POLLIN, 10000)) {
            _exit(94);
        }
        record("fed recv");
        errno = EAGAIN;
    }
    return got;
}

int accept4(int fd, struct sockaddr *address, socklen_t *length, int flags) {
    prepare();
    int got = real_accept4(fd, address, length, flags);
    if (got < 0 && errno == EAGAIN && feeds("accept4")) {
        struct sockaddr_storage listener = {0};
        socklen_t size = sizeof listener;
        if (getsockname(fd, (struct sockaddr *)&listener, &size) != 0) {
            _exit(94);
        }
        int client = socket(listener.ss_family, SOCK_STREAM | SOCK_CLOEXEC, 0);
        if (connect(client, (struct sockaddr *)&listener, size) != 0 ||
            !ready_for(fd, POLLIN, 10000)) {
            _exit(94);
        }
        record("fed accept4");
        errno = EAGAIN;
    }
    return got;
}

ssize_t send(int fd, const void *bytes, size_t length, int flags) {
    prepare();
    ssize_t sent = real_send(fd, bytes, length, flags);
    if (sent < 0 && errno == EAGAIN && feeds("send")) {
        int other = other_end(fd);
        static char drained[1 << 16];
        while (!ready_for(fd, POLLOUT, 0)) {
            if (real_recv(other, drained, sizeof drained, MSG_DONTWAIT) < 0 &&
                (errno != EAGAIN || !ready_for(other, POLLIN, 10000))) {
                _exit(94);
            }
        }
        /* The first is enough to show the order. */
        static int fed;
        if (!__atomic_exchange_n(&fed, 1, __ATOMIC_SEQ_CST)) {
            record("fed send");
        }
        errno = EAGAIN;
    }
    return sent;
}
#endif
