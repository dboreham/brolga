/* A read and writes that C meets half way during a callback: it moves a part, is interrupted, or
   finds the descriptor changed to one that doesn't block. Named in LD_PRELOAD as well, so that its
   read and write come before the C library's. */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdlib.h>
#include <sys/socket.h>
#include <unistd.h>

enum { FULL_AT_4096, INTERRUPTED_FIRST, CHANGED_BETWEEN, SMALL_BUFFER };

static ssize_t (*real_write)(int, const void *, size_t);
static ssize_t (*real_read)(int, void *, size_t);

static void must(int ok) {
    if (!ok) abort();
}

static void find_real(void) {
    if (!real_write) real_write = (ssize_t (*)(int, const void *, size_t))dlsym(RTLD_NEXT, "write");
    if (!real_read) real_read = (ssize_t (*)(int, void *, size_t))dlsym(RTLD_NEXT, "read");
}

static void set_blocking(int fd, int blocking) {
    int flags = fcntl(fd, F_GETFL);
    must(flags >= 0);
    must(fcntl(fd, F_SETFL, blocking ? flags & ~O_NONBLOCK : flags | O_NONBLOCK) == 0);
}

static void pair(int sock, int ends[2]) {
    must((sock ? socketpair(AF_UNIX, SOCK_STREAM, 0, ends) : pipe(ends)) == 0);
}

void run(void (*callback)(void)) { callback(); }

static int writing, write_calls, write_kind, target, target_saved, reader;

void prepare_write(int fd, int kind, int sock) {
    int ends[2];
    find_real();
    pair(sock, ends);
    must((target_saved = dup(fd)) >= 0);
    must(dup2(ends[1], fd) >= 0);
    must(close(ends[1]) == 0);
    reader = ends[0];
    target = fd;
    write_kind = kind;
    write_calls = 0;
    if (kind == SMALL_BUFFER) {
        int small = 2048;
        must(sock ? setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &small, sizeof small) == 0
                  : fcntl(fd, F_SETPIPE_SZ, 4096) > 0);
    }
    if (kind == FULL_AT_4096 || kind == SMALL_BUFFER) set_blocking(fd, 0);
    writing = 1;
}

ssize_t write(int fd, const void *from, size_t count) {
    find_real();
    if (!writing || fd != target || write_kind == SMALL_BUFFER) return real_write(fd, from, count);
    int call = write_calls++;
    if (write_kind == INTERRUPTED_FIRST && call == 0) {
        raise(SIGTERM);
        errno = EINTR;
        return -1;
    }
    if (call == (write_kind == INTERRUPTED_FIRST ? 1 : 0)) {
        return real_write(fd, from, count > 4096 ? 4096 : count);
    }
    set_blocking(fd, 0);
    errno = EAGAIN;
    return -1;
}

/* How many bytes came, or -1 when one of them isn't the one written there. */
long finish_write(void) {
    unsigned char got[30000];
    long total = 0;
    ssize_t n;
    writing = 0;
    must(dup2(target_saved, target) >= 0);
    must(close(target_saved) == 0);
    set_blocking(reader, 0);
    while ((n = real_read(reader, got, sizeof got)) > 0) {
        for (ssize_t i = 0; i < n; i++) {
            if (got[i] != (unsigned char)((total + i) % 251)) return -1;
        }
        total += n;
    }
    must(close(reader) == 0);
    return total;
}

static int reading, read_calls, input_saved, writer;

void prepare_read(int sock) {
    int ends[2];
    find_real();
    pair(sock, ends);
    must((input_saved = dup(0)) >= 0);
    must(dup2(ends[0], 0) >= 0);
    must(close(ends[0]) == 0);
    writer = ends[1];
    must(real_write(writer, "x", 1) == 1);
    read_calls = 0;
    reading = 1;
}

/* The first read finds the byte gone and the descriptor changed after the check that it was ready. */
ssize_t read(int fd, void *into, size_t count) {
    find_real();
    if (!reading || fd != 0) return real_read(fd, into, count);
    if (read_calls++ == 0) {
        char byte;
        must(real_read(0, &byte, 1) == 1);
        set_blocking(0, 0);
        raise(SIGTERM);
        errno = EINTR;
        return -1;
    }
    return real_read(fd, into, count);
}

void finish_read(void) {
    reading = 0;
    must(dup2(input_saved, 0) >= 0);
    must(close(input_saved) == 0);
    must(close(writer) == 0);
}
