/* A library that says each time the loader runs its constructor or its destructor. */
#include <stdlib.h>
#include <unistd.h>

static void say(const char *line, size_t length) {
    if (write(1, line, length) < 0) {
        abort();
    }
}

__attribute__((constructor)) static void loaded(void) { say("constructed\n", 12); }
__attribute__((destructor)) static void unloaded(void) { say("destroyed\n", 10); }

int counted_answer(void) { return 42; }
