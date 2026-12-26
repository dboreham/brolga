import java.util.Arrays;
import java.util.Random;

/**
 * What a JVM does with the shapes that PrimitiveSort orders without a radix sort: the order of the
 * result, the values it holds, and the elements outside the range.
 */
public class NearlyOrderedSortProbe {
    static final int GUARD = 4;

    public static void main(String[] args) {
        int[] extremes = {0, Integer.MAX_VALUE, -1, Integer.MIN_VALUE, 1};
        Arrays.sort(extremes);
        System.out.println("int order " + Arrays.toString(extremes));
        long[] wide = {0, Long.MAX_VALUE, -1, Long.MIN_VALUE, 1L << 32};
        Arrays.sort(wide);
        System.out.println("long order " + Arrays.toString(wide));

        Random random = new Random(1);
        String[] shapes = {"ascending", "descending", "equal", "up and down", "ten swaps", "far ends", "random"};
        for (int shape = 0; shape < shapes.length; shape++) {
            int bad = 0;
            for (int length : new int[] {0, 1, 2, 97, 129, 1000, 100000}) {
                int[] a = make(shape, length, random);
                int[] before = a.clone();
                Arrays.sort(a, GUARD, GUARD + length);
                for (int i = 0; i < a.length; i++) {
                    boolean inside = i >= GUARD && i < GUARD + length;
                    if (!inside && a[i] != before[i]) {
                        bad++;
                    }
                    if (inside && i > GUARD && a[i - 1] > a[i]) {
                        bad++;
                    }
                }
                if (hash(a) != hash(before)) {
                    bad++;
                }
            }
            System.out.println(shapes[shape] + ": " + bad + " wrong");
        }
    }

    static long hash(int[] a) {
        long sum = 0;
        for (int value : a) {
            sum += (value * 0x9E3779B97F4A7C15L) ^ ((long) value * value * 31);
        }
        return sum;
    }

    static int[] make(int shape, int length, Random random) {
        int[] a = new int[length + 2 * GUARD];
        for (int i = 0; i < a.length; i++) {
            a[i] = random.nextInt();
        }
        for (int i = 0; i < length; i++) {
            int value = switch (shape) {
                case 1 -> length - i;
                case 2 -> 7;
                case 3 -> i < length / 2 ? 2 * i : 2 * (length - i) + 1;
                case 6 -> random.nextInt();
                default -> i;
            };
            a[GUARD + i] = value;
        }
        if (shape == 4 && length > 1) {
            for (int s = 0; s < 10; s++) {
                int i = GUARD + random.nextInt(length);
                int j = GUARD + random.nextInt(length);
                int value = a[i];
                a[i] = a[j];
                a[j] = value;
            }
        }
        if (shape == 5 && length > 1) {
            a[GUARD] = Integer.MAX_VALUE;
            a[GUARD + length - 1] = Integer.MIN_VALUE;
        }
        return a;
    }
}
