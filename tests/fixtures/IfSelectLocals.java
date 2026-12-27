/** Small ifs whose locals and value types are less plain. */
public class IfSelectLocals {
    /** `v` and `w` have the same slot number. */
    static long reused(int[] a, long[] b, int k) {
        long sum = 0;
        for (int i = 0; i < a.length; i++) {
            int v = a[i];
            if (v > k) {
                v = k;
            }
            sum = sum * 31 + v;
        }
        for (int i = 0; i < b.length; i++) {
            long w = b[i];
            if (w > k) {
                w = k;
            }
            sum = sum * 31 + w;
        }
        return sum;
    }

    /** Each side has a temporary of its own in one slot, an `int` and a `long`. */
    static long temporaries(int[] a, int k) {
        long sum = 0;
        for (int x : a) {
            if (x < k) {
                int t = x + 1;
                sum += t;
            } else {
                long t = x - 1L;
                sum += t;
            }
        }
        return sum;
    }

    /** `t` is read before the second if, and not after the side that writes it. */
    static int unread(int[] a, int k) {
        int n = 0;
        for (int x : a) {
            int t = x;
            if (x > 0) {
                n += t;
            }
            if (x < k) {
                t = x + 1;
            }
            n ^= x;
        }
        return n;
    }

    /** The side writes a slot that nothing has set, and that a later `u` shares. */
    static int unset(int[] a, int k) {
        int n = 0;
        for (int x : a) {
            if (x < k) {
                int w = x + 1;
            }
            int u = x;
            if (x > 0) {
                n += u;
            }
        }
        return n;
    }

    static int booleans(int[] a, int k) {
        int h = 0;
        for (int x : a) {
            boolean p = (x & 1) != 0;
            boolean q = (x & 2) != 0;
            boolean z = x < k ? p : q;
            h = h * 31 + (z ? 1 : 2);
        }
        return h;
    }

    static int bytes(int[] a, int k) {
        int h = 0;
        for (int x : a) {
            byte v;
            if (x < k) {
                v = (byte) x;
            } else {
                v = (byte) (x >> 8);
            }
            h = h * 31 + v;
        }
        return h;
    }

    static int chars(int[] a, int k) {
        int h = 0;
        for (int x : a) {
            char low = (char) x;
            char high = (char) (x >>> 16);
            char v = x < k ? low : high;
            h = h * 31 + v;
        }
        return h;
    }

    static int shorts(int[] a, int k) {
        int h = 0;
        for (int x : a) {
            short v = x < k ? (short) x : (short) (x >> 16);
            h = h * 31 + v;
        }
        return h;
    }

    static int equalValues(int[] a, int k, int same) {
        int h = 0;
        for (int x : a) {
            h = h * 31 + (x < k ? same : same);
            h = h * 31 + (x < k ? 7 : 7);
            int v;
            if (x < k) {
                v = same;
            } else {
                v = same;
            }
            h = h * 31 + v;
        }
        return h;
    }

    public static void main(String[] args) {
        int[] a = new int[200];
        long[] b = new long[200];
        int seed = 7;
        for (int i = 0; i < a.length; i++) {
            seed = seed * 1103515245 + 12345;
            a[i] = seed;
            b[i] = seed * 1_000_003L;
        }
        for (int k : new int[] {Integer.MIN_VALUE, -1000, 0, 1000, Integer.MAX_VALUE}) {
            System.out.println(reused(a, b, k) + " " + temporaries(a, k) + " " + unread(a, k) + " " + unset(a, k)
                    + " "
                    + booleans(a, k) + " " + bytes(a, k) + " " + chars(a, k) + " " + shorts(a, k)
                    + " " + equalValues(a, k, k ^ 5));
        }
    }
}
