/** An uncaught exception whose toString throws. */
public class IoUncaughtToString {
    static class Broken extends RuntimeException {
        @Override
        public String toString() {
            throw new IllegalStateException("toString failed");
        }
    }

    public static void main(String[] args) {
        System.out.println("before");
        throw new Broken();
    }
}

// Ends with an uncaught exception.
