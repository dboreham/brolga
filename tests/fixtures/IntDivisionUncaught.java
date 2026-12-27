/** An int division by a zero the compiler cannot see, not caught. */
public class IntDivisionUncaught {
    public static void main(String[] args) {
        int zero = args.length;
        System.out.println("before");
        System.out.println(7 / zero);
        System.out.println("unreached");
    }
}

// Ends with an uncaught exception.
