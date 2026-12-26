import java.util.Arrays;
import java.util.Random;

/**
 * Time of Arrays.sort on int and long ranges of the shapes PrimitiveSort looks for, and on random
 * values. Every timed sort has its own input; the figure is the best round's mean.
 */
public class NearlyOrderedSortBench {
    static final String[] SHAPES = {"ascending", "descending", "ten swaps", "up and down", "random", "swaps every 50", "random last quarter"};
    static final Random random = new Random(691);
    static long sink;

    static long[] make(int shape, int n) {
        long[] a = new long[n];
        int start = random.nextInt(1000);
        for (int i = 0; i < n; i++) {
            a[i] = switch (shape) {
                case 1 -> start + n - i;
                case 3 -> start + (i < n / 2 ? 2 * i : 2 * (n - i) + 1);
                case 4 -> random.nextInt();
                case 6 -> i < n - n / 4 ? start + i : random.nextInt();
                default -> start + i;
            };
        }
        if (shape == 2 || shape == 5) {
            for (int s = 0; s < (shape == 2 ? 10 : n / 50); s++) {
                int i = random.nextInt(n);
                int j = random.nextInt(n);
                long value = a[i];
                a[i] = a[j];
                a[j] = value;
            }
        }
        return a;
    }

    public static void main(String[] args) {
        for (int type = 0; type < 2; type++) {
            for (int n : new int[] {129, 256, 513, 1000, 4096, 1000000}) {
                for (int shape = 0; shape < SHAPES.length; shape++) {
                    int batch = Math.max(4, 500000 / n);
                    long[][] inputs = new long[batch][];
                    for (int b = 0; b < batch; b++) {
                        inputs[b] = make(shape, n);
                    }
                    long best = Long.MAX_VALUE;
                    for (int round = 0; round < 15; round++) {
                        long time = type == 0 ? timeInts(inputs) : timeLongs(inputs);
                        best = Math.min(best, time);
                    }
                    System.out.println((type == 0 ? "int " : "long ") + n + " " + SHAPES[shape] + " "
                            + best / batch / 1000.0 + " us");
                }
            }
        }
        System.out.println(sink == 42 ? "" : "done");
    }

    static long timeInts(long[][] inputs) {
        int[][] copies = new int[inputs.length][];
        for (int b = 0; b < inputs.length; b++) {
            copies[b] = new int[inputs[b].length];
            for (int i = 0; i < copies[b].length; i++) {
                copies[b][i] = (int) inputs[b][i];
            }
        }
        long start = System.nanoTime();
        for (int[] a : copies) {
            Arrays.sort(a);
        }
        long time = System.nanoTime() - start;
        sink += copies[0][0];
        return time;
    }

    static long timeLongs(long[][] inputs) {
        long[][] copies = new long[inputs.length][];
        for (int b = 0; b < inputs.length; b++) {
            copies[b] = inputs[b].clone();
        }
        long start = System.nanoTime();
        for (long[] a : copies) {
            Arrays.sort(a);
        }
        long time = System.nanoTime() - start;
        sink += copies[0][0];
        return time;
    }
}
