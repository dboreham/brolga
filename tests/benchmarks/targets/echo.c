/*
 * Answers each line of standard input with the same bytes, and nothing else: what starting a static
 * program and a round trip through its pipes cost by themselves, under scripts/target_bench.py.
 */
#include <unistd.h>

int main(void) {
    char buffer[1 << 16];
    ssize_t got;
    while ((got = read(0, buffer, sizeof buffer)) > 0) {
        for (ssize_t done = 0, wrote; done < got; done += wrote) {
            wrote = write(1, buffer + done, got - done);
            if (wrote < 0) {
                return 1;
            }
        }
    }
    return got < 0;
}
