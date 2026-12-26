/* A library whose constructor never returns. */
#include <unistd.h>

__attribute__((constructor)) static void hang(void) {
    if (write(1, "in C\n", 5) != 5) {
        return;
    }
    for (;;) {
        pause();
    }
}
