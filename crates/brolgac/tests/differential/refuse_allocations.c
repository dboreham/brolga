/* Refuses malloc calls of 1 KiB and more between a stat of the path "refuse-allocations" and one of
   "allow-allocations". */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#include "replace.h"

extern void *__libc_malloc(size_t);
static int refusing;

void *REPLACEMENT(malloc)(size_t size) {
    return refusing && size >= 1024 ? NULL : __libc_malloc(size);
}

int REPLACEMENT(stat)(const char *path, struct stat *out) {
    static int (*real)(const char *, struct stat *);
    if (real == NULL)
        real = (int (*)(const char *, struct stat *))SYSTEMS(stat);
    if (strcmp(path, "refuse-allocations") == 0)
        refusing = 1;
    if (strcmp(path, "allow-allocations") == 0)
        refusing = 0;
    return real(path, out);
}
