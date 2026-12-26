/* Makes reads of an open folder fail with EIO, when the folder's last name is FAIL_READDIR. */
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int failing(DIR *folder) {
    const char *name = getenv("FAIL_READDIR");
    if (!name) {
        return 0;
    }
    char link[64], path[4096];
    snprintf(link, sizeof link, "/proc/self/fd/%d", dirfd(folder));
    ssize_t n = readlink(link, path, sizeof path - 1);
    if (n < 0) {
        return 0;
    }
    path[n] = 0;
    const char *last = strrchr(path, '/');
    return last && strcmp(last + 1, name) == 0;
}

struct dirent *readdir(DIR *folder) {
    static struct dirent *(*real)(DIR *);
    if (!real) {
        real = (struct dirent * (*)(DIR *))dlsym(RTLD_NEXT, "readdir");
    }
    if (failing(folder)) {
        errno = EIO;
        return NULL;
    }
    return real(folder);
}

struct dirent64 *readdir64(DIR *folder) {
    static struct dirent64 *(*real)(DIR *);
    if (!real) {
        real = (struct dirent64 * (*)(DIR *))dlsym(RTLD_NEXT, "readdir64");
    }
    if (failing(folder)) {
        errno = EIO;
        return NULL;
    }
    return real(folder);
}
