import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Whether a ranged stream gives the values of the matching method, and whether an iterator over one
 * draws in hasNext.
 */
public class SplittableStreamValues {
    public static void main(String[] args) {
        boolean ints = true, longs = true, doubles = true;
        for (long seed = 0; seed < 2000; seed++) {
            for (int[] p : new int[][] {{0, 8}, {-5, 17}, {0, (1 << 30) + 1}, {Integer.MIN_VALUE, Integer.MAX_VALUE}}) {
                SplittableRandom t = new SplittableRandom(seed);
                ints &= Arrays.equals(new SplittableRandom(seed).ints(p[0], p[1]).limit(20).toArray(),
                        java.util.stream.IntStream.range(0, 20).map(i -> t.nextInt(p[0], p[1])).toArray());
            }
            for (long[] p : new long[][] {{0, 8}, {-5, 17}, {0, (1L << 62) + 1}, {Long.MIN_VALUE, Long.MAX_VALUE}}) {
                SplittableRandom t = new SplittableRandom(seed);
                longs &= Arrays.equals(new SplittableRandom(seed).longs(p[0], p[1]).limit(20).toArray(),
                        java.util.stream.LongStream.range(0, 20).map(i -> t.nextLong(p[0], p[1])).toArray());
            }
            for (double[] p : new double[][] {{0, 8}, {2.5, 9.75}, {-Double.MAX_VALUE, Double.MAX_VALUE}, {1, Math.nextUp(1.0)}}) {
                SplittableRandom t = new SplittableRandom(seed);
                doubles &= Arrays.equals(new SplittableRandom(seed).doubles(p[0], p[1]).limit(20).toArray(),
                        java.util.stream.IntStream.range(0, 20).mapToDouble(i -> t.nextDouble(p[0], p[1])).toArray());
            }
        }
        System.out.println("ranged streams give the method's values: ints " + ints + ", longs " + longs + ", doubles " + doubles);
        SplittableRandom r = new SplittableRandom(7), t = new SplittableRandom(7);
        var it = r.ints(0, 1000).iterator();
        it.hasNext();
        int first = t.nextInt(0, 1000);
        boolean atHasNext = r.nextLong() == t.nextLong() && it.nextInt() == first;
        System.out.println("hasNext draws the value that next returns: " + atHasNext);
    }
}
