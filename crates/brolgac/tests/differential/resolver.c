/* A name resolver in front of the system's, for names under .invalid and for chosen addresses,
   so that a test decides what a lookup answers and when. Every other request goes on to the
   system.

   NAME.invalid is answered by what its first label says:
     two          127.0.0.2, then 127.0.0.1
     mixed        ::1, then 127.0.0.2, then 127.0.0.1
     one          127.0.0.1
     dup          127.0.0.1 twice
     hold-X       waits until the FIFO $RESOLVER_DIR/X is opened for writing and then closed,
                  and answers 127.0.0.1
     holdfail-X   waits the same way and fails
     err-N        fails with the EAI code -N, with errno ENOENT
     change-X     127.0.0.1 the first time, 127.0.0.2 afterwards
     flaky-X      fails the first time, 127.0.0.1 afterwards
     once-X       127.0.0.1 the first time, fails afterwards
   and any other name under .invalid fails with EAI_NONAME.

   A reverse lookup of 127.0.0.N, N from 2 to 9, answers:
     2 two.invalid      3 one.invalid (which does not lead back)      4 nothing
     5 hold-reverse.invalid, after waiting on the FIFO $RESOLVER_DIR/reverse

   RESOLVER_HOSTNAME is the machine's name, when set.

   With RESOLVER_LOG set, each call for such a name or address prints a line on standard error,
   and a call that is about to wait prints one that says so. */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/socket.h>
#include <unistd.h>

/* The function of the same name that comes after this library. */
#define NEXT(name) __typeof__(&name) next = (__typeof__(&name))dlsym(RTLD_NEXT, #name)

static void say(const char *what, const char *about) {
    if (getenv("RESOLVER_LOG")) {
        char line[512];
        int length = snprintf(line, sizeof line, "resolver: %s %.400s\n", what, about);
        if (write(2, line, (size_t)length) < 0) {
        }
    }
}

/* Waits for a writer of the FIFO to come and go. */
static void hold(const char *name) {
    const char *dir = getenv("RESOLVER_DIR");
    char path[4096];
    say("waiting", name);
    if (dir) {
        snprintf(path, sizeof path, "%s/%s", dir, name);
        int fd;
        do {
            fd = open(path, O_RDONLY | O_CLOEXEC);
        } while (fd < 0 && errno == EINTR);
        if (fd >= 0) {
            char byte;
            while (read(fd, &byte, 1) != 0) {
            }
            close(fd);
            say("released", name);
            return;
        }
    }
    for (;;) {
        pause();
    }
}

/* How often a name was asked for before this time. */
static int seen(const char *name) {
    static char names[16][128];
    static int counts[16];
    for (int i = 0; i < 16; i++) {
        if (!names[i][0]) {
            snprintf(names[i], sizeof names[i], "%s", name);
        }
        if (!strcmp(names[i], name)) {
            return counts[i]++;
        }
    }
    return 0;
}

/* The answers are made by the system's own lookup of literals, so that its freeaddrinfo takes
   them. */
static int answer(int (*next)(const char *, const char *, const struct addrinfo *,
                              struct addrinfo **),
                  const char *const *literals, const struct addrinfo *hints,
                  struct addrinfo **result) {
    struct addrinfo numeric = {0};
    numeric.ai_socktype = SOCK_STREAM;
    numeric.ai_flags = AI_NUMERICHOST;
    struct addrinfo *first = NULL, **end = &first;
    for (; *literals; literals++) {
        numeric.ai_family = strchr(*literals, ':') ? AF_INET6 : AF_INET;
        if (hints && hints->ai_family != AF_UNSPEC && hints->ai_family != numeric.ai_family) {
            continue;
        }
        if (next(*literals, NULL, &numeric, end) == 0) {
            while (*end) {
                end = &(*end)->ai_next;
            }
        }
    }
    *result = first;
    return first ? 0 : EAI_NONAME;
}

int getaddrinfo(const char *node, const char *service,
                                const struct addrinfo *hints, struct addrinfo **result) {
    NEXT(getaddrinfo);
    size_t length = node ? strlen(node) : 0;
    if (length && node[length - 1] == '.') {
        length--;
    }
    if (length < 8 || strncasecmp(node + length - 8, ".invalid", 8)) {
        return next(node, service, hints, result);
    }
    say("lookup", node);
    char label[256];
    snprintf(label, sizeof label, "%.*s", (int)strcspn(node, "."), node);

    static const char *const two[] = {"127.0.0.2", "127.0.0.1", NULL};
    static const char *const mixed[] = {"::1", "127.0.0.2", "127.0.0.1", NULL};
    static const char *const one[] = {"127.0.0.1", NULL};
    static const char *const other[] = {"127.0.0.2", NULL};
    static const char *const dup[] = {"127.0.0.1", "127.0.0.1", NULL};

    if (!strcasecmp(label, "two")) {
        return answer(next, two, hints, result);
    }
    if (!strcasecmp(label, "mixed")) {
        return answer(next, mixed, hints, result);
    }
    if (!strcasecmp(label, "one")) {
        return answer(next, one, hints, result);
    }
    if (!strcasecmp(label, "dup")) {
        return answer(next, dup, hints, result);
    }
    if (!strncasecmp(label, "hold-", 5)) {
        hold(label + 5);
        return answer(next, one, hints, result);
    }
    if (!strncasecmp(label, "holdfail-", 9)) {
        hold(label + 9);
        return EAI_NONAME;
    }
    if (!strncasecmp(label, "err-", 4)) {
        errno = ENOENT;
        return -atoi(label + 4);
    }
    if (!strncasecmp(label, "change-", 7)) {
        return answer(next, seen(node) ? other : one, hints, result);
    }
    if (!strncasecmp(label, "flaky-", 6)) {
        return seen(node) ? answer(next, one, hints, result) : EAI_NONAME;
    }
    if (!strncasecmp(label, "once-", 5)) {
        return seen(node) ? EAI_NONAME : answer(next, one, hints, result);
    }
    return EAI_NONAME;
}

int getnameinfo(const struct sockaddr *address, socklen_t length, char *host,
                                socklen_t host_length, char *service, socklen_t service_length,
                                int flags) {
    NEXT(getnameinfo);
    unsigned char bytes[4] = {0};
    if (address->sa_family == AF_INET) {
        memcpy(bytes, &((const struct sockaddr_in *)address)->sin_addr, 4);
    } else if (address->sa_family == AF_INET6) {
        const struct in6_addr *six = &((const struct sockaddr_in6 *)address)->sin6_addr;
        if (IN6_IS_ADDR_V4MAPPED(six)) {
            memcpy(bytes, six->s6_addr + 12, 4);
        }
    }
    if (bytes[0] != 127 || bytes[1] || bytes[2] || bytes[3] < 2 || bytes[3] > 9 || !host) {
        return next(address, length, host, host_length, service, service_length, flags);
    }
    char literal[INET_ADDRSTRLEN];
    inet_ntop(AF_INET, bytes, literal, sizeof literal);
    say("reverse", literal);
    const char *name = NULL;
    if (bytes[3] == 2) {
        name = "two.invalid";
    } else if (bytes[3] == 3) {
        name = "one.invalid";
    } else if (bytes[3] == 5) {
        hold("reverse");
        name = "hold-reverse.invalid";
    }
    if (!name) {
        return EAI_NONAME;
    }
    if (strlen(name) >= host_length) {
        return EAI_OVERFLOW;
    }
    strcpy(host, name);
    return 0;
}

int gethostname(char *name, size_t length) {
    NEXT(gethostname);
    const char *set = getenv("RESOLVER_HOSTNAME");
    if (!set) {
        return next(name, length);
    }
    snprintf(name, length, "%s", set);
    return 0;
}
