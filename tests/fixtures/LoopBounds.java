import java.util.Arrays;
import java.util.BitSet;

// Loops over arrays whose bounds can be tested once before them. Each shape runs with ranges
// that fit, that end past either array, that start below zero and that are empty, and prints
// what was thrown and what the arrays hold afterwards, so every element written before an
// exception shows.
public class LoopBounds {
    static long hash(long[] a) {
        return a == null ? -1 : Arrays.hashCode(a) * 31L + a.length;
    }

    static long[] longs(int n, int seed) {
        long[] a = new long[n];
        for (int i = 0; i < a.length; i++) {
            a[i] = i * 31L + seed;
        }
        return a;
    }

    interface Body {
        void run();
    }

    static void attempt(String name, long[] a, long[] b, Body body) {
        String out = "done";
        try {
            body.run();
        } catch (RuntimeException e) {
            out = e.getClass().getSimpleName()
                    + (e instanceof ArrayIndexOutOfBoundsException ? " " + e.getMessage() : "");
        }
        System.out.println(name + " " + out + " a=" + hash(a) + " b=" + hash(b));
    }

    static void andNot(long[] a, long[] b, int n) {
        for (int i = 0; i < n; i++) {
            a[i] &= ~b[i];
        }
    }

    static void range(long[] a, long[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            a[i] += b[i];
        }
    }

    static void through(long[] a, long[] b, int from, int last) {
        for (int i = from; i <= last; i++) {
            a[i] ^= b[i];
        }
    }

    static void byStep(long[] a, long[] b, int from, int to, int unused) {
        for (int i = from; i < to; i += 3) {
            a[i] += b[i];
        }
    }

    static void down(long[] a, long[] b, int from) {
        for (int i = from; i >= 0; i--) {
            a[i] += b[i] + 1;
        }
    }

    static void downTo(long[] a, long[] b, int from, int to) {
        for (int i = from - 1; i >= to; i--) {
            a[i] -= b[i];
        }
    }

    static void downAbove(long[] a, long[] b, int from) {
        for (int i = from; i > -1; i -= 2) {
            a[i] += b[i];
        }
    }

    /** `to` below -1 lets the index go negative. */
    static void downPast(long[] a, int from, int to) {
        for (int i = from; i > to; i--) {
            a[i] += 1;
        }
    }

    static void ofFirst(long[] a, long[] b) {
        for (int i = 0; i < a.length; i++) {
            a[i] += b[i];
        }
    }

    /** The array changes inside the loop, so no test before it says anything about it. */
    static void swapping(long[] a, long[] b, int n) {
        long[] target = a;
        for (int i = 0; i < n; i++) {
            target[i] += 7;
            if (i == 2) {
                target = b;
            }
        }
    }

    /** So does the bound. */
    static void shrinking(long[] a, int n) {
        for (int i = 0; i < n; i++) {
            a[i] += 1;
            if (i == 2) {
                n = n + 3;
            }
        }
    }

    static long[] field;

    static void replaced(long[] b, int n) {
        for (int i = 0; i < n; i++) {
            field[i] += b[i];
        }
    }

    static void twice(long[] a, int n) {
        for (int i = 0; i < n; i++) {
            a[i] += a[i] * 2;
        }
    }

    /** A division by zero in the middle leaves the elements before it written. */
    static void divide(long[] a, long[] b, int n) {
        for (int i = 0; i < n; i++) {
            a[i] = 1000 / (b[i] - 94);
        }
    }

    static int firstDifference(long[] a, long[] b, int n) {
        int i;
        for (i = 0; i < n; i++) {
            if (a[i] != b[i]) {
                break;
            }
        }
        return i;
    }

    static int counted(long[] a, int n) {
        int seen = 0;
        int i = 0;
        while (i < n) {
            if ((a[i] & 1) == 0) {
                seen++;
            }
            i++;
        }
        return seen * 1000 + i;
    }

    static void nested(long[][] rows, int height, int width) {
        for (int i = 0; i < height; i++) {
            long[] row = rows[i];
            for (int j = 0; j < width; j++) {
                row[j] += i + j;
            }
        }
    }

    static void caught(long[] a, long[] b, int n) {
        for (int i = 0; i < n; i++) {
            try {
                a[i] += b[i];
            } catch (ArrayIndexOutOfBoundsException e) {
                System.out.println("  caught at " + i);
            }
        }
    }

    /** The first load passes on the normal path only; the handler's path reads again. */
    static long afterHandler(long[] a, int i) {
        long x = 0;
        try {
            x = a[i];
        } catch (ArrayIndexOutOfBoundsException e) {
            x = -1;
        }
        return x + a[i];
    }

    /** A step that would wrap past the largest `int`. */
    static int wrapping(long[] a, int from, int to) {
        int rounds = 0;
        for (int i = from; i < to; i += 0x40000000) {
            rounds++;
            a[i] += 1;
        }
        return rounds;
    }

    public static void main(String[] args) {
        int[] sizes = {0, 1, 5, 8};
        int[] bounds = {Integer.MIN_VALUE, -2, -1, 0, 1, 4, 5, 6, 8, 9};
        for (int first : sizes) {
            for (int second : sizes) {
                for (int n : bounds) {
                    String at = first + "," + second + "," + n + " ";
                    long[] a = longs(first, 1), b = longs(second, 2);
                    attempt(at + "andNot", a, b, () -> andNot(a, b, n));
                    attempt(at + "down", a, b, () -> down(a, b, n == Integer.MIN_VALUE ? -1 : n));
                    attempt(at + "downAbove", a, b,
                            () -> downAbove(a, b, n == Integer.MIN_VALUE ? -1 : n));
                    attempt(at + "downPast", a, b, () -> downPast(a, n == 9 ? 4 : 2, Math.max(n, -5)));
                    attempt(at + "swapping", a, b, () -> swapping(a, b, n));
                    attempt(at + "shrinking", a, b, () -> shrinking(a, n));
                    field = b;
                    attempt(at + "replaced", a, b, () -> replaced(a, n));
                    attempt(at + "twice", a, b, () -> twice(a, n));
                    attempt(at + "divide", a, b, () -> divide(a, b, n));
                    attempt(at + "difference", a, b,
                            () -> System.out.println("  " + firstDifference(a, b, n)));
                    attempt(at + "counted", a, b, () -> System.out.println("  " + counted(a, n)));
                    attempt(at + "caught", a, b, () -> caught(a, b, Math.min(n, 10)));
                    attempt(at + "afterHandler", a, b,
                            () -> System.out.println("  " + afterHandler(a, n)));
                    for (int from : new int[] {Integer.MIN_VALUE, -1, 0, 3}) {
                        String range = at + "from " + from + " ";
                        if (from != Integer.MIN_VALUE || n < 0) {
                            attempt(range + "range", a, b, () -> range(a, b, from, n));
                            attempt(range + "through", a, b, () -> through(a, b, from, n));
                            attempt(range + "byStep", a, b, () -> byStep(a, b, from, n, 0));
                        }
                        attempt(range + "downTo", a, b,
                                () -> downTo(a, b, Math.min(n, 20), Math.max(from, -3)));
                    }
                }
                long[] a = longs(first, 3), b = longs(second, 4);
                attempt(first + "," + second + " ofFirst", a, b, () -> ofFirst(a, b));
                attempt(first + "," + second + " same", a, a, () -> andNot(a, a, first));
            }
        }
        long[] some = longs(8, 5);
        attempt("null b", some, null, () -> andNot(some, null, 3));
        attempt("null b, empty", some, null, () -> andNot(some, null, 0));
        attempt("null a", null, some, () -> ofFirst(null, some));
        attempt("largest bound", some, some, () -> andNot(some, some, Integer.MAX_VALUE));
        attempt("largest last", some, some, () -> through(some, some, 0, Integer.MAX_VALUE));
        attempt("largest step", some, some,
                () -> byStep(some, some, 6, Integer.MAX_VALUE, 0));
        attempt("wrap", some, null,
                () -> System.out.println("  " + wrapping(some, 1, Integer.MAX_VALUE)));
        attempt("wrap, short", some, null,
                () -> System.out.println("  " + wrapping(some, 1, 8)));

        long[][] rows = {longs(4, 1), longs(4, 2), longs(2, 3), longs(4, 4)};
        for (int height : new int[] {2, 3, 4, 5}) {
            for (int width : new int[] {0, 2, 4, 5}) {
                attempt("nested " + height + "x" + width, rows[0], rows[2],
                        () -> nested(rows, height, width));
            }
        }

        BitSet x = new BitSet(), y = new BitSet();
        for (int i = 0; i < 700; i += 3) {
            x.set(i);
        }
        for (int i = 0; i < 300; i += 2) {
            y.set(i);
        }
        for (BitSet other : new BitSet[] {y, new BitSet(), x, new BitSet(4000)}) {
            BitSet and = (BitSet) x.clone();
            and.and(other);
            BitSet or = (BitSet) x.clone();
            or.or(other);
            BitSet xor = (BitSet) x.clone();
            xor.xor(other);
            BitSet andNot = (BitSet) x.clone();
            andNot.andNot(other);
            System.out.println(and.cardinality() + " " + or.cardinality() + " " + xor.cardinality()
                    + " " + andNot.cardinality() + " " + x.intersects(other) + " " + x.equals(other)
                    + " " + or.hashCode() + " " + xor.length());
        }
        x.flip(5, 640);
        x.clear(70, 200);
        x.set(90, 130);
        System.out.println(x.cardinality() + " " + x.nextSetBit(71) + " " + x.previousSetBit(699));

        long[] c = longs(100, 9);
        long[] d = c.clone();
        System.out.println(Arrays.equals(c, d) + " " + Arrays.mismatch(c, d));
        d[77]++;
        System.out.println(Arrays.equals(c, d) + " " + Arrays.mismatch(c, d) + " "
                + Arrays.compare(c, d) + " " + Arrays.equals(c, 0, 77, d, 0, 77));
        Arrays.fill(d, 10, 90, 4L);
        System.out.println(Arrays.hashCode(d));
        attempt("fill past", c, null, () -> Arrays.fill(c, 90, 101, 1L));
    }
}
