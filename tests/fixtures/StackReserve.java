// Runs the runtime's deep paths at every level of an unbounded recursion, so some level runs
// each of them right above the stack limit: allocation and collection, number formatting,
// string building, interning, exception objects, a call from the runtime into Java, and a class
// initializer that overflows, and a use of a class whose initializer failed, whose
// `NoClassDefFoundError` is built by Java code inside a reserve scope. The innermost level also
// turns the overflow's trace into
// `StackTraceElement`s, at most 1,024 of them, right above the limit. The reserve test measures
// how far below the limit these paths reach.
public class StackReserve {
    static class Named {
        final int n;

        Named(int n) {
            this.n = n;
        }

        @Override
        public String toString() {
            return "named" + n;
        }
    }

    static class DeepInit {
        static final int X = deep(0);

        static int deep(int n) {
            return deep(n + 1) + 1;
        }
    }

    static class Broken {
        static int x = fail();

        static int fail() {
            throw new IllegalStateException("broken");
        }
    }

    static boolean traced;
    static int traceLength;

    static int level(int n, Object keep) {
        String text = "v" + n + ":" + (n * 0.5) + ":" + (long) n * 1000003L + new Named(n);
        String longer = n + "," + (n * 0.25) + "," + (n * 0.75f) + "," + n + "," + (n * 1.5) + "," + text;
        Object error = new IllegalStateException(longer);
        String shared = String.valueOf(n % 16).intern();
        try {
            Broken.x++;
        } catch (NoClassDefFoundError e) {
            shared = e.getMessage().substring(0, 1) + shared;
        }
        try {
            return level(n + 1, new Object[] {keep, error, shared}) + text.length();
        } catch (StackOverflowError e) {
            if (!traced) {
                traced = true;
                traceLength = e.getStackTrace().length;
            }
            throw e;
        }
    }

    public static void main(String[] args) {
        try {
            System.out.println(Broken.x);
        } catch (ExceptionInInitializerError e) {
            System.out.println("Broken: " + e.getCause());
        }
        try {
            System.out.println(level(0, null));
        } catch (StackOverflowError e) {
            System.out.println("level overflowed, trace " + traceLength);
        }
        for (int i = 0; i < 2; i++) {
            try {
                System.out.println(DeepInit.X);
            } catch (Throwable t) {
                System.out.println("DeepInit: " + t);
            }
        }
        System.out.println("done");
    }
}
