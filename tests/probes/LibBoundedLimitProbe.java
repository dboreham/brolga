import java.util.*;
import java.util.random.RandomGenerator;

/** The draws nextInt and nextLong take at the two sides of the last complete block of a width. */
public class LibBoundedLimitProbe {
    static final class Script implements RandomGenerator {
        final long[] values; int at;
        Script(long... v) { values = v; }
        @Override public long nextLong() { return values[at++]; }
        @Override public int nextInt() { return (int) values[at++]; }
    }
    public static void main(String[] args) {
        for (int w : new int[] {3, (1 << 30) + 1, Integer.MAX_VALUE, 100}) {
            int limit = Integer.MAX_VALUE / w * w;
            for (long u : new long[] {limit - 1, limit, limit + 1L}) {
                if (u > Integer.MAX_VALUE) continue;
                for (int low = 0; low < 2; low++) {
                    Script s = new Script((u << 1 | low) & 0xFFFFFFFFL, 10);
                    int got = s.nextInt(w);
                    Script t = new Script((u << 1 | low) & 0xFFFFFFFFL, 10);
                    int shifted = t.nextInt(-7, w - 7);
                    System.out.println("int " + w + " u " + u + " low " + low + " -> " + got + " draws " + s.at + " | " + shifted + " draws " + t.at);
                }
            }
        }
        for (long w : new long[] {3, (1L << 30) + 1, (1L << 62) + 1, Long.MAX_VALUE}) {
            long limit = Long.MAX_VALUE / w * w;
            for (long u : new long[] {limit - 1, limit, limit + 1}) {
                if (u < 0) continue;
                for (int low = 0; low < 2; low++) {
                    Script s = new Script(u << 1 | low, 10);
                    long got = s.nextLong(w);
                    Script t = new Script(u << 1 | low, 10);
                    long shifted = t.nextLong(-7, w - 7);
                    System.out.println("long " + w + " u " + u + " low " + low + " -> " + got + " draws " + s.at + " | " + shifted + " draws " + t.at);
                }
            }
        }
        // Widths that do not fit: each side of both ends.
        Script s = new Script(-2000000001, 2000000000, -2000000000);
        System.out.println("wide " + s.nextInt(-2000000000, 2000000000) + " draws " + s.at);
        Script l = new Script(Long.MAX_VALUE, Long.MIN_VALUE, -5);
        System.out.println("wide long " + l.nextLong(Long.MIN_VALUE + 1, Long.MAX_VALUE) + " draws " + l.at);
    }
}
