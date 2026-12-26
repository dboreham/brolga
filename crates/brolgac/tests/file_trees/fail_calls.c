/* Makes chosen calls of renameat2, statx, unlinkat, fchmod, opendir and fdopendir fail, to test what a program says when an
   undo step, a look at a file or a listing fails. FAIL_RENAMEAT2="4,5" fails the fourth and fifth
   renameat2 call with EACCES, FAIL_STATX="6" fails the sixth statx call with EIO, and
   FAIL_HELD_LISTING fails every listing of a held folder with EIO, FAIL_LISTING fails every listing
   of the path it names with EIO, FAIL_ASIDE_LISTING every listing of a temporary name, FAIL_STATX_ASIDE="2" fails the second statx call on a temporary
   name with EIO, and FAIL_UNLINK_ASIDE fails every
   removal of a file under a temporary name with EIO. WAIT_RENAMEAT2_MISSING delays
   a chosen rename failure until that path has been removed. WAIT_RENAMEAT2_SOURCE names a source
   whose rename to a temporary name is held until a file exists: WAIT_RENAMEAT2_READY holds it
   before the rename, and WAIT_RENAMEAT2_DONE after the rename and before the program goes on.
   WAIT_RENAMEAT2_REACHED names a file that is created when the held rename is reached, and
   WAIT_RENAMEAT2_SKIP the number of such renames to let through first. WAIT_UNLINK_ASIDE_REACHED and
   WAIT_UNLINK_ASIDE_READY do the same for the removal of a temporary name. FAIL_FCHMOD fails the
   first fchmod call with EPERM, and WAIT_FCHMOD_REACHED and WAIT_FCHMOD_READY hold that call first.
   WAIT_MKDIRAT_REACHED and WAIT_MKDIRAT_READY hold the first mkdir or mkdirat call.
   SAME_STAT_AS names a file holding an inode number, a creation time and a modification time, each
   time as seconds and nanoseconds. Once it exists, statx reports them for every temporary name, as
   for a file that a volume like FAT32 cannot tell from an earlier one.
   FAIL_STATX_OF fails with EIO every statx of an open file whose path contains it. AWAY_AFTER_RESTORE names a
   file that is moved to "<name>-away" as soon as it is renamed back from a temporary name.
   BIRTH_FOLLOWS_MODIFIED makes statx report no creation time later than the modification time,
   as on APFS, where setting an earlier time moves the creation time back. NUMBER_TAKEN names a file
   of two inode numbers: once it is there, statx reports the second for the file that has the first,
   as for a file that got a freed number. NUMBER_CHANGES_WITH_CONTENT reports another inode number for
   a file that is not empty than for an empty one. SWAP_AFTER_FCHMOD moves the first folder that fchmod
   restricts to "<name>-away" and makes another of mode 0750 in its place. SAVE_OVER_SOURCE names a path
   over which the file SAVE_OVER_WITH is renamed before the third statx of it, and that file is then
   reported with the inode number the path had. */
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int wait_until_missing(const char *path) {
    if (!path) {
        return 1;
    }
    for (int i = 0; i < 10000; i++) {
        if (access(path, F_OK) < 0 && errno == ENOENT) {
            return 1;
        }
        usleep(1000);
    }
    return 0;
}

static int wait_until_present(const char *path) {
    for (int i = 0; i < 10000; i++) {
        if (access(path, F_OK) == 0) {
            return 1;
        }
        usleep(1000);
    }
    return 0;
}

static void plant(struct statx *out) {
    if (getenv("BIRTH_FOLLOWS_MODIFIED") && (out->stx_mask & STATX_BTIME)
        && (out->stx_mtime.tv_sec < out->stx_btime.tv_sec
            || (out->stx_mtime.tv_sec == out->stx_btime.tv_sec
                && out->stx_mtime.tv_nsec < out->stx_btime.tv_nsec))) {
        out->stx_btime = out->stx_mtime;
    }
    if (getenv("NUMBER_CHANGES_WITH_CONTENT") && S_ISREG(out->stx_mode) && out->stx_size > 0) {
        out->stx_ino |= 1ULL << 62;
    }
    const char *taken = getenv("NUMBER_TAKEN");
    FILE *numbers = taken ? fopen(taken, "r") : NULL;
    if (numbers) {
        unsigned long long has, reported;
        if (fscanf(numbers, "%llu %llu", &has, &reported) == 2 && out->stx_ino == has) {
            out->stx_ino = reported;
        }
        fclose(numbers);
    }
}

static int listed(const char *list, int n) {
    while (list && *list) {
        char *end;
        long value = strtol(list, &end, 10);
        if (value == n) {
            return 1;
        }
        list = *end == ',' ? end + 1 : end;
        if (end == list && *end != ',') {
            break;
        }
    }
    return 0;
}

int renameat2(int old_dir, const char *old_name, int new_dir, const char *new_name, unsigned flags) {
    static int calls;
    static int (*real)(int, const char *, int, const char *, unsigned);
    if (!real) {
        real = (int (*)(int, const char *, int, const char *, unsigned))dlsym(RTLD_NEXT, "renameat2");
    }
    const char *source = getenv("WAIT_RENAMEAT2_SOURCE");
    const char *ready = getenv("WAIT_RENAMEAT2_READY");
    const char *done = getenv("WAIT_RENAMEAT2_DONE");
    int held = source && strcmp(old_name, source) == 0 && strncmp(new_name, ".brolga-tmp-", 12) == 0;
    const char *skip = getenv("WAIT_RENAMEAT2_SKIP");
    static int let_through;
    if (held && skip && let_through < atoi(skip)) {
        let_through++;
        held = 0;
    }
    const char *reached = getenv("WAIT_RENAMEAT2_REACHED");
    if (held && reached) {
        close(open(reached, O_WRONLY | O_CREAT, 0600));
    }
    if (held && ready && !wait_until_present(ready)) {
        errno = ETIMEDOUT;
        return -1;
    }
    if (listed(getenv("FAIL_RENAMEAT2"), ++calls)) {
        errno = wait_until_missing(getenv("WAIT_RENAMEAT2_MISSING")) ? EACCES : ETIMEDOUT;
        return -1;
    }
    int result = real(old_dir, old_name, new_dir, new_name, flags);
    const char *restored = getenv("AWAY_AFTER_RESTORE");
    if (result == 0 && restored && strcmp(new_name, restored) == 0
        && strncmp(old_name, ".brolga-tmp-", 12) == 0) {
        char away[256];
        snprintf(away, sizeof away, "%s-away", new_name);
        renameat(new_dir, new_name, new_dir, away);
    }
    if (held && done && result == 0 && !wait_until_present(done)) {
        errno = ETIMEDOUT;
        return -1;
    }
    return result;
}

static void report_as(const char *path, struct statx *out) {
    FILE *file = fopen(path, "r");
    if (!file) {
        return;
    }
    unsigned long long inode;
    long long born, modified;
    unsigned born_nanos, modified_nanos;
    if (fscanf(file, "%llu %lld %u %lld %u", &inode, &born, &born_nanos, &modified,
               &modified_nanos) == 5) {
        out->stx_ino = inode;
        out->stx_btime.tv_sec = born;
        out->stx_btime.tv_nsec = born_nanos;
        out->stx_mtime.tv_sec = modified;
        out->stx_mtime.tv_nsec = modified_nanos;
    }
    fclose(file);
}

int statx(int dir, const char *restrict name, int flags, unsigned mask,
          struct statx *restrict out) {
    static int calls;
    static int (*real)(int, const char *, int, unsigned, struct statx *);
    if (!real) {
        real = (int (*)(int, const char *, int, unsigned, struct statx *))dlsym(RTLD_NEXT, "statx");
    }
    static int aside_calls;
    const char *open_file = getenv("FAIL_STATX_OF");
    if (open_file && !name[0]) {
        char link[64], path[4096];
        snprintf(link, sizeof link, "/proc/self/fd/%d", dir);
        ssize_t n = readlink(link, path, sizeof path - 1);
        path[n < 0 ? 0 : n] = 0;
        if (strstr(path, open_file)) {
            errno = EIO;
            return -1;
        }
    }
    if (strncmp(name, ".brolga-tmp-", 12) == 0 && listed(getenv("FAIL_STATX_ASIDE"), ++aside_calls)) {
        errno = EIO;
        return -1;
    }
    if (listed(getenv("FAIL_STATX"), ++calls)) {
        errno = EIO;
        return -1;
    }
    static int looks;
    static unsigned long long had, saved;
    const char *over = getenv("SAVE_OVER_SOURCE");
    int look = over && strcmp(name, over) == 0 ? ++looks : 0;
    if (look == 3 && rename(getenv("SAVE_OVER_WITH"), over) != 0) {
        return -1;
    }
    int result = real(dir, name, flags, mask, out);
    if (result == 0) {
        if (look == 1) {
            had = out->stx_ino;
        } else if (look == 3) {
            saved = out->stx_ino;
        }
        if (saved && out->stx_ino == saved) {
            out->stx_ino = had;
        }
        plant(out);
        const char *earlier = getenv("SAME_STAT_AS");
        if (earlier && strncmp(name, ".brolga-tmp-", 12) == 0) {
            report_as(earlier, out);
        }
    }
    return result;
}

int fchmod(int fd, mode_t mode) {
    static int calls;
    static int (*real)(int, mode_t);
    if (!real) {
        real = (int (*)(int, mode_t))dlsym(RTLD_NEXT, "fchmod");
    }
    if (getenv("FAIL_FCHMOD") && ++calls == 1) {
        const char *reached = getenv("WAIT_FCHMOD_REACHED");
        if (reached) {
            close(open(reached, O_WRONLY | O_CREAT, 0600));
            if (!wait_until_present(getenv("WAIT_FCHMOD_READY"))) {
                errno = ETIMEDOUT;
                return -1;
            }
        }
        errno = EPERM;
        return -1;
    }
    int result = real(fd, mode);
    static int swapped;
    struct stat there;
    if (result == 0 && getenv("SWAP_AFTER_FCHMOD") && !swapped && fstat(fd, &there) == 0
        && S_ISDIR(there.st_mode)) {
        char link[64], path[4096], away[4102];
        snprintf(link, sizeof link, "/proc/self/fd/%d", fd);
        ssize_t n = readlink(link, path, sizeof path - 1);
        path[n < 0 ? 0 : n] = 0;
        snprintf(away, sizeof away, "%s-away", path);
        swapped = 1;
        if (rename(path, away) != 0 || mkdir(path, 0750) != 0 || chmod(path, 0750) != 0) {
            return -1;
        }
    }
    return result;
}

/* Holds the first call that makes a folder, by either name. */
static int hold_creation(void) {
    static int calls;
    const char *reached = getenv("WAIT_MKDIRAT_REACHED");
    if (!reached || ++calls != 1) {
        return 1;
    }
    close(open(reached, O_WRONLY | O_CREAT, 0600));
    return wait_until_present(getenv("WAIT_MKDIRAT_READY"));
}

int mkdir(const char *name, mode_t mode) {
    static int (*real)(const char *, mode_t);
    if (!real) {
        real = (int (*)(const char *, mode_t))dlsym(RTLD_NEXT, "mkdir");
    }
    if (!hold_creation()) {
        errno = ETIMEDOUT;
        return -1;
    }
    return real(name, mode);
}

int mkdirat(int dir, const char *name, mode_t mode) {
    static int (*real)(int, const char *, mode_t);
    if (!real) {
        real = (int (*)(int, const char *, mode_t))dlsym(RTLD_NEXT, "mkdirat");
    }
    if (!hold_creation()) {
        errno = ETIMEDOUT;
        return -1;
    }
    return real(dir, name, mode);
}

int unlinkat(int dir, const char *name, int flags) {
    static int (*real)(int, const char *, int);
    if (!real) {
        real = (int (*)(int, const char *, int))dlsym(RTLD_NEXT, "unlinkat");
    }
    if (getenv("FAIL_UNLINK_ASIDE") && flags == 0 && strncmp(name, ".brolga-tmp-", 12) == 0) {
        errno = EIO;
        return -1;
    }
    const char *reached = getenv("WAIT_UNLINK_ASIDE_REACHED");
    if (reached && strncmp(name, ".brolga-tmp-", 12) == 0) {
        close(open(reached, O_WRONLY | O_CREAT, 0600));
        if (!wait_until_present(getenv("WAIT_UNLINK_ASIDE_READY"))) {
            errno = ETIMEDOUT;
            return -1;
        }
    }
    return real(dir, name, flags);
}

DIR *opendir(const char *name) {
    static DIR *(*real)(const char *);
    if (!real) {
        real = (DIR * (*)(const char *))dlsym(RTLD_NEXT, "opendir");
    }
    const char *failing = getenv("FAIL_LISTING");
    if ((getenv("FAIL_HELD_LISTING") && strncmp(name, "/proc/self/fd/", 14) == 0)
        || (failing && strcmp(name, failing) == 0)) {
        errno = EIO;
        return NULL;
    }
    return real(name);
}

/* A temporary name is opened in its held folder and listed from that descriptor. */
DIR *fdopendir(int fd) {
    static DIR *(*real)(int);
    if (!real) {
        real = (DIR * (*)(int))dlsym(RTLD_NEXT, "fdopendir");
    }
    if (getenv("FAIL_ASIDE_LISTING")) {
        char link[64], path[4096];
        snprintf(link, sizeof link, "/proc/self/fd/%d", fd);
        ssize_t n = readlink(link, path, sizeof path - 1);
        path[n < 0 ? 0 : n] = 0;
        if (strstr(path, "/.brolga-tmp-")) {
            errno = EIO;
            return NULL;
        }
    }
    return real(fd);
}
