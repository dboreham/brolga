/* The C side of Calls.java: mixed arguments in registers and on the stack, both ways. */
#ifdef _WIN32
#define EXPORT __declspec(dllexport)
#else
#define EXPORT
#endif

typedef double (*mixed)(long long, double, long long, double, long long, double, long long);
typedef long long (*step)(long long);

EXPORT double mix(long long a, double b, long long c, double d, long long e, double f, long long g) {
    return (double)a + b * 2 + (double)c * 3 + d * 4 + (double)e * 5 + f * 6 + (double)g * 7;
}

EXPORT double pass(mixed callback) {
    return callback(1, 2.5, 3, 4.5, 5, 6.5, 7);
}

/* Calls back `depth` times, each from inside the one before. */
EXPORT long long nest(step callback, long long depth) {
    return depth == 0 ? 0 : callback(depth) + 1;
}

/* Calls back `count` times and adds up what it gets. */
EXPORT long long each(step callback, long long count) {
    long long sum = 0;
    for (long long i = 0; i < count; i++) {
        sum += callback(i);
    }
    return sum;
}
