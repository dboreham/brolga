#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <stdlib.h>
#include <sys/socket.h>

/* With REFUSE_OPTIONS set, the system refuses the options a program sets through java.net. It
   leaves SO_REUSEPORT: a JVM that cannot set it takes the option to be unsupported. */
int setsockopt(int fd, int level, int name, const void *value, socklen_t length) {
    static int (*next)(int, int, int, const void *, socklen_t);
    if (!next) {
        next = (int (*)(int, int, int, const void *, socklen_t))dlsym(RTLD_NEXT, "setsockopt");
    }
    int refused = (level == SOL_SOCKET && (name == SO_KEEPALIVE || name == SO_SNDBUF || name == SO_RCVBUF
                      || name == SO_OOBINLINE || name == SO_LINGER))
            || (level == IPPROTO_TCP && name == TCP_NODELAY)
            || (level == IPPROTO_IP && name == IP_TOS)
            || (level == IPPROTO_IPV6 && name == IPV6_TCLASS);
    if (refused && getenv("REFUSE_OPTIONS")) {
        errno = EPERM;
        return -1;
    }
    return next(fd, level, name, value, length);
}
