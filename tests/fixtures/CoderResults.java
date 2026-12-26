import java.nio.charset.CoderResult;
import java.util.function.IntFunction;

/** The two factories of CoderResult: one object for each kind and length. */
public class CoderResults {
    private static final int[] LENGTHS = {
        3, 1, 4, 2, 5, 8, 16, 7, 6, 9, 255, 256, 257, 1 << 20, (1 << 20) + 1, 1 << 30,
        (1 << 30) + 1, Integer.MAX_VALUE - 1, Integer.MAX_VALUE
    };

    public static void main(String[] args) throws InterruptedException {
        check("malformed", CoderResult::malformedForLength);
        check("unmappable", CoderResult::unmappableForLength);
        System.out.println(CoderResult.malformedForLength(1) == CoderResult.unmappableForLength(1));
        many();
        threads();
    }

    private static void check(String name, IntFunction<CoderResult> factory) {
        CoderResult[] first = new CoderResult[LENGTHS.length];
        for (int i = 0; i < LENGTHS.length; i++) {
            first[i] = factory.apply(LENGTHS[i]);
        }
        System.gc();
        for (int i = 0; i < LENGTHS.length; i++) {
            CoderResult r = factory.apply(LENGTHS[i]);
            System.out.println(name + " " + r + " " + r.length() + " " + (r == first[i]) + " "
                    + r.isError() + r.isMalformed() + r.isUnmappable() + r.isOverflow() + r.isUnderflow());
            try {
                r.throwException();
            } catch (Exception e) {
                System.out.println(e);
            }
        }
        for (int length : new int[] {0, -1, Integer.MIN_VALUE}) {
            try {
                factory.apply(length);
            } catch (IllegalArgumentException e) {
                System.out.println(e);
            }
        }
    }

    /** Enough lengths, ascending and spread over the whole range, to fill many places. */
    private static void many() {
        CoderResult[] first = new CoderResult[20000];
        for (int i = 0; i < first.length; i++) {
            first[i] = CoderResult.malformedForLength(length(i));
        }
        System.gc();
        int same = 0;
        long sum = 0;
        for (int i = first.length - 1; i >= 0; i--) {
            CoderResult r = CoderResult.malformedForLength(length(i));
            same += r == first[i] ? 1 : 0;
            sum += r.length();
        }
        System.out.println(same + " " + sum);
    }

    private static int length(int i) {
        return i < 10000 ? i + 1 : (i - 9999) * 214007;
    }

    /** Threads that ask for new lengths in turn get the same objects. */
    private static void threads() throws InterruptedException {
        CoderResult[][] seen = new CoderResult[3][500];
        Thread[] workers = new Thread[seen.length];
        for (int t = 0; t < workers.length; t++) {
            CoderResult[] mine = seen[t];
            workers[t] = new Thread(() -> {
                for (int i = 0; i < mine.length; i++) {
                    mine[i] = CoderResult.unmappableForLength(1000000 + i);
                    Thread.yield();
                }
            });
            workers[t].start();
        }
        for (Thread worker : workers) {
            worker.join();
        }
        int same = 0;
        for (int i = 0; i < seen[0].length; i++) {
            same += seen[0][i] == seen[1][i] && seen[1][i] == seen[2][i] ? 1 : 0;
        }
        System.out.println(same);
    }
}
