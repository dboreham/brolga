/**
 * Comparisons of long values under every operator, on both signs and at the ends of the range. Java
 * compiles each to {@code lcmp} and an {@code if}, which the compiler emits as one comparison.
 */
public class LongCompares {
    static int less(long a, long b) {
        return a < b ? 1 : 0;
    }

    static int most(long a, long b) {
        return a <= b ? 1 : 0;
    }

    static int more(long a, long b) {
        return a > b ? 1 : 0;
    }

    static int least(long a, long b) {
        return a >= b ? 1 : 0;
    }

    static int same(long a, long b) {
        return a == b ? 1 : 0;
    }

    static int differ(long a, long b) {
        return a != b ? 1 : 0;
    }

    /** The result of the comparison is kept and compared again. */
    static int ordered(long a, long b, long c) {
        boolean first = a < b;
        boolean second = b < c;
        return first && second ? 1 : first || second ? 2 : 3;
    }

    static int counted(long from, long to) {
        int steps = 0;
        for (long i = from; i < to; i++) {
            steps++;
        }
        return steps;
    }

    public static void main(String[] args) {
        long[] values = {
            Long.MIN_VALUE,
            Long.MIN_VALUE + 1,
            Integer.MIN_VALUE,
            -1,
            0,
            1,
            Integer.MAX_VALUE,
            1L << 32,
            Long.MAX_VALUE - 1,
            Long.MAX_VALUE
        };
        for (long a : values) {
            StringBuilder line = new StringBuilder();
            for (long b : values) {
                line.append(less(a, b))
                        .append(most(a, b))
                        .append(more(a, b))
                        .append(least(a, b))
                        .append(same(a, b))
                        .append(differ(a, b))
                        .append(ordered(a, b, 0))
                        .append(' ');
            }
            System.out.println(line);
        }
        System.out.println(counted(-3, 4) + " " + counted(Long.MAX_VALUE - 2, Long.MAX_VALUE));
    }
}
