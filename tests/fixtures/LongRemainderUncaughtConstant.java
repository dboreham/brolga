/** A long remainder by the constant zero, not caught. */
public class LongRemainderUncaughtConstant {
    public static void main(String[] args) {
        long value = args.length + 9L;
        System.out.println("before");
        System.out.println(value % 0L);
        System.out.println("unreached");
    }
}

// Ends with an uncaught exception.
