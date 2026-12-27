/** Traces of exceptions thrown by static initializers, and of the errors that report them. */
public class StackTraceInitializers {
    static class Fails {
        static int value = compute();

        static int compute() {
            throw new IllegalStateException("in clinit");
        }
    }

    static class Catches {
        static final Throwable caught;

        static {
            Throwable t = null;
            try {
                helper();
            } catch (RuntimeException e) {
                t = e;
            }
            caught = t;
        }

        static void helper() {
            throw new UnsupportedOperationException("caught in clinit");
        }

        static void touch() {
        }
    }

    static class Divides {
        static int zero = 0;
        static int q = 1 / zero;
    }

    static class Later {
        static int x = Integer.parseInt("nope");
    }

    static void trigger() {
        System.out.println(Fails.value);
    }

    public static void main(String[] args) {
        try {
            trigger();
        } catch (ExceptionInInitializerError e) {
            e.printStackTrace(System.out);
            System.out.println("cause " + e.getCause() + " exception " + e.getException());
        }
        try {
            trigger();
        } catch (NoClassDefFoundError e) {
            e.printStackTrace(System.out);
        }
        Catches.touch();
        Catches.caught.printStackTrace(System.out);
        try {
            System.out.println(Divides.q);
        } catch (ExceptionInInitializerError e) {
            e.printStackTrace(System.out);
        }
        System.out.println(Later.x);
    }
}

// Ends with an uncaught exception.
