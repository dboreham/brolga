/** An uncaught exception with a cause and suppressed exceptions, after buffered output. */
public class IoUncaught {
    public static void main(String[] args) {
        System.out.print("pending out");
        System.err.write('E');
        RuntimeException failure = new IllegalStateException("boom", new IllegalArgumentException("inner",
                new UnsupportedOperationException()));
        RuntimeException suppressed = new ArithmeticException("suppressed one");
        suppressed.addSuppressed(new NullPointerException("nested suppressed"));
        failure.addSuppressed(suppressed);
        failure.addSuppressed(new RuntimeException((String) null));
        throw failure;
    }
}

// Ends with an uncaught exception.
