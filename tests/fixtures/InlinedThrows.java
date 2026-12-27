import java.util.Objects;

// Exceptions thrown by small callees that the optimizer inlines into callers outside any `try`:
// the exception must reach the same handler further up, with the same class, message and side
// effects, through callers of every return kind, `finally` blocks and loops. `fail` never returns,
// so it stays a call.
public class InlinedThrows {
    static int writes;
    static final StringBuilder log = new StringBuilder();

    static int checked(int x) {
        if (x < 0) {
            throw new IllegalArgumentException("negative: " + x);
        }
        return x * 2;
    }

    static int twice(int x) {
        writes++;
        int r = checked(x);
        writes += 10;
        return r + checked(x - 1);
    }

    static int fail(int x) {
        throw new IllegalStateException("fail " + x);
    }

    static int maybeFail(int x) {
        int y = x > 0 ? fail(x) : -x;
        return y + 1;
    }

    static long asLong(int x) {
        return checked(x) * 3L;
    }

    static double asDouble(int x) {
        return checked(x) * 1.5;
    }

    static String asString(Object o) {
        return Objects.requireNonNull(o).toString();
    }

    static String withMessage(Object o) {
        return Objects.requireNonNull(o, "o is required").toString();
    }

    static void asVoid(int x) {
        log.append(checked(x)).append(';');
    }

    static int withFinally(int x) {
        try {
            return twice(x);
        } finally {
            log.append("finally(").append(x).append(");");
        }
    }

    static int loop(int[] xs) {
        int t = 0;
        for (int x : xs) {
            t += checked(x);
            log.append(t).append(',');
        }
        return t;
    }

    static void report(String label, Runnable r) {
        writes = 0;
        log.setLength(0);
        try {
            r.run();
            System.out.println(label + ": ok writes=" + writes + " log=" + log);
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e.getClass().getName() + " " + e.getMessage()
                    + " writes=" + writes + " log=" + log);
        }
    }

    public static void main(String[] args) {
        report("twice 3", () -> log.append(twice(3)));
        report("twice 0", () -> log.append(twice(0)));
        report("twice -2", () -> log.append(twice(-2)));
        report("long", () -> log.append(asLong(4)).append(' ').append(asLong(-4)));
        report("double", () -> log.append(asDouble(5)).append(' ').append(asDouble(-5)));
        report("string", () -> log.append(asString("s")).append(' ').append(asString(null)));
        report("message", () -> log.append(withMessage(7)).append(' ').append(withMessage(null)));
        report("void", () -> {
            asVoid(1);
            asVoid(-1);
        });
        report("finally ok", () -> log.append(withFinally(2)));
        report("finally throws", () -> log.append(withFinally(0)));
        report("never returns", () -> log.append(maybeFail(-2)).append(' ').append(maybeFail(2)));
        report("loop", () -> log.append(loop(new int[] {1, 2, -3, 4})));

        int caught = 0;
        for (int i = 2; i >= -2; i--) {
            try {
                caught += twice(i);
            } catch (IllegalArgumentException e) {
                caught += 1000;
            }
        }
        System.out.println("caught " + caught);

        System.out.println(twice(args.length - 1));
    }
}

// Ends with an uncaught exception.
