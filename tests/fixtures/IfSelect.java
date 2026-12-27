/** Small ifs that may become conditional moves, and some that must not. */
public class IfSelect {
    static final class Box {
        int value = 41;
    }

    static int count(int[] a, int k) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            if (a[i] < k) {
                n++;
            }
        }
        return n;
    }

    static int choose(int[] a, int k) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            n = n * 3 + (a[i] < k ? 1 : 2);
        }
        return n;
    }

    static int clamp(int[] a, int k) {
        int sum = 0;
        for (int i = 0; i < a.length; i++) {
            int v = a[i];
            if (v > k) {
                v = k;
            }
            sum = sum * 31 + v;
        }
        return sum;
    }

    static int bothSides(int[] a, int k) {
        int p = 1;
        int q = 1;
        for (int x : a) {
            if (x < k) {
                p += x;
            } else {
                q ^= x;
            }
        }
        return p * 31 + q;
    }

    static int swapped(int[] a, int k) {
        int low = 0;
        int high = 0;
        for (int x : a) {
            int u = low;
            if (x > k) {
                low = high;
                high = u;
            }
            low += x;
        }
        return low * 31 + high;
    }

    static long longs(int[] a, long k) {
        long sum = 0;
        long n = 0;
        for (int x : a) {
            long v = x * 1_000_000_007L;
            if (v < k) {
                v = k - v;
            }
            n += v > 0 ? v : -v;
            sum = sum * 31 + v;
        }
        return sum ^ n;
    }

    static int nested(int[] a, int low, int high) {
        int inside = 0;
        int above = 0;
        for (int x : a) {
            if (x > low) {
                if (x < high) {
                    inside++;
                } else {
                    above++;
                }
            }
        }
        return inside * 1000 + above;
    }

    static int three(int x, int low, int high) {
        return x < low ? -1 : x > high ? 1 : 0;
    }

    static int scaled(int[] a, int k) {
        int h = 1;
        for (int x : a) {
            if (x < k) {
                h = h * 31;
            }
            h ^= x;
        }
        return h;
    }

    static int largest(int[] a) {
        int m = Integer.MIN_VALUE;
        int least = Integer.MAX_VALUE;
        for (int x : a) {
            m = Math.max(m, x);
            if (x < least) {
                least = x;
            }
        }
        return m * 31 + least;
    }

    static int search(int[] sorted, int key) {
        int low = 0;
        int high = sorted.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (sorted[mid] < key) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    static int bits(float[] a, float k) {
        int h = 0;
        for (float x : a) {
            float v = x;
            if (v < k) {
                v = k;
            }
            h = h * 31 + Float.floatToIntBits(v);
            h = h * 31 + Float.floatToIntBits(x > k ? x : -x);
            h = h * 31 + Float.floatToIntBits(Math.min(x, k));
            h = h * 31 + Float.floatToIntBits(Math.max(x, k));
            h = h * 31 + (x == x ? 1 : 2) + (x >= 0.0f ? 3 : 5);
        }
        return h;
    }

    static long doubleBits(double[] a, double k) {
        long h = 0;
        for (double x : a) {
            double v = x;
            if (!(v > k)) {
                v = k;
            }
            h = h * 31 + Double.doubleToLongBits(v) + (x < k ? 1 : 0);
        }
        return h;
    }

    static int divide(int[] a, int d) {
        int sum = 0;
        for (int x : a) {
            if (d != 0) {
                sum += x / d;
            }
            if (d != 0) {
                sum += x % d;
            }
        }
        return sum;
    }

    static int outside(int[] a, int upTo) {
        int sum = 0;
        for (int i = 0; i < upTo; i++) {
            if (i < a.length) {
                sum += a[i];
            }
        }
        return sum;
    }

    static int field(Box[] boxes) {
        int sum = 0;
        for (Box b : boxes) {
            if (b != null) {
                sum += b.value;
            }
        }
        return sum;
    }

    /** The side not taken would throw: inside a handler, which must not run. */
    static int guarded(int[] a, int d) {
        int n = 0;
        try {
            for (int x : a) {
                int v = x;
                if (d != 0) {
                    v = x / d;
                }
                if (v > 0) {
                    n++;
                }
                n += 100 / (x == 7 ? 0 : 1);
            }
        } catch (ArithmeticException e) {
            return -n;
        }
        return n;
    }

    public static void main(String[] args) {
        int[] random = new int[200];
        int seed = 1;
        for (int i = 0; i < random.length; i++) {
            seed = seed * 1103515245 + 12345;
            random[i] = seed >> 8;
        }
        int[] rising = random.clone();
        java.util.Arrays.sort(rising);
        int[] falling = new int[rising.length];
        for (int i = 0; i < rising.length; i++) {
            falling[i] = rising[rising.length - 1 - i];
        }
        int[] limits = {Integer.MIN_VALUE, -100_000, 0, 100_000, Integer.MAX_VALUE};
        for (int[] a : new int[][] {random, rising, falling, new int[0]}) {
            for (int k : limits) {
                System.out.println(count(a, k) + " " + choose(a, k) + " " + clamp(a, k) + " "
                        + bothSides(a, k) + " " + swapped(a, k) + " " + longs(a, k * 3_000_000L) + " "
                        + nested(a, k / 2, k / 2 + 1_000_000) + " " + search(rising, k) + " " + scaled(a, k));
            }
            System.out.println(largest(a) + " " + divide(a, 0) + " " + divide(a, 7) + " "
                    + divide(a, -1) + " " + outside(a, a.length + 5) + " " + guarded(a, 0));
        }
        for (int x = -3; x <= 3; x++) {
            System.out.print(three(x, -1, 1) + " ");
        }
        System.out.println();
        System.out.println(guarded(new int[] {1, 2, 7, 3}, 1));
        float[] floats = {1.5f, -1.5f, 0.0f, -0.0f, Float.NaN, Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY, Float.MIN_VALUE};
        for (float k : floats) {
            System.out.println(bits(floats, k));
        }
        double[] doubles = {1.5, -1.5, 0.0, -0.0, Double.NaN, Double.POSITIVE_INFINITY};
        for (double k : doubles) {
            System.out.println(doubleBits(doubles, k));
        }
        Box[] boxes = {new Box(), null, new Box()};
        System.out.println(field(boxes));
    }
}
