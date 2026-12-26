import java.util.random.RandomGenerator;
import java.util.*;

/** The draws the default bounded nextInt and nextLong take, and what they return. */
public class BoundedRandomDraws {
    static final class Script implements RandomGenerator {
        final long[] values; int at; final StringBuilder calls = new StringBuilder();
        Script(long... v) { values = v; }
        long take(String who) { calls.append(who); if (at >= values.length) throw new IllegalStateException("out"); return values[at++]; }
        @Override public long nextLong() { return take("L"); }
        @Override public int nextInt() { return (int) take("I"); }
    }
    static void i(int origin, int bound, long... draws) {
        var s = new Script(draws); String r;
        try { r = "" + (origin == 0 ? s.nextInt(bound) : s.nextInt(origin, bound)); } catch (IllegalStateException e) { r = "ran out"; }
        System.out.println("int [" + origin + "," + bound + ") draws " + Arrays.toString(draws) + " -> " + r + " calls " + s.calls);
    }
    static void l(long origin, long bound, long... draws) {
        var s = new Script(draws); String r;
        try { r = "" + (origin == 0 ? s.nextLong(bound) : s.nextLong(origin, bound)); } catch (IllegalStateException e) { r = "ran out"; }
        System.out.println("long [" + origin + "," + bound + ") draws " + Arrays.toString(draws) + " -> " + r + " calls " + s.calls);
    }
    static void limits() {
        for (int w : new int[] {3, (1 << 30) + 1, Integer.MAX_VALUE, 100}) {
            int limit = Integer.MAX_VALUE / w * w;
            for (long u : new long[] {limit - 1, limit, limit + 1L}) {
                if (u > Integer.MAX_VALUE) continue;
                for (int low = 0; low < 2; low++) {
                    var s = new Script((u << 1 | low) & 0xFFFFFFFFL, 10);
                    int got = s.nextInt(w);
                    var t = new Script((u << 1 | low) & 0xFFFFFFFFL, 10);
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
                    var s = new Script(u << 1 | low, 10);
                    long got = s.nextLong(w);
                    var t = new Script(u << 1 | low, 10);
                    long shifted = t.nextLong(-7, w - 7);
                    System.out.println("long " + w + " u " + u + " low " + low + " -> " + got + " draws " + s.at + " | " + shifted + " draws " + t.at);
                }
            }
        }
        // Widths that do not fit: each side of both ends.
        var s = new Script(-2000000001, 2000000000, -2000000000);
        System.out.println("wide " + s.nextInt(-2000000000, 2000000000) + " draws " + s.at);
        var l = new Script(Long.MAX_VALUE, Long.MIN_VALUE, -5);
        System.out.println("wide long " + l.nextLong(Long.MIN_VALUE + 1, Long.MAX_VALUE) + " draws " + l.at);
    }
    public static void main(String[] args) {
        limits();
        i(0, 8, 0x12345677); i(0, 8, -1); i(0, 1, 12345); i(5, 13, 0x12345672); i(-4, 4, -3);
        i(0, 10, 7); i(0, 10, 100); i(0, 10, -1, 6); i(0, 10, 0xFFFFFFF0L, 6); i(0, 10, 0xFFFFFFEEL, 6); i(0, 10, 0xFFFFFFEFL, 6); i(3, 13, -1, -1, 9);
        i(0, Integer.MAX_VALUE, -1, -3, 8); i(0, Integer.MAX_VALUE, -3); i(0, Integer.MAX_VALUE, -5);
        i(0, 1 << 30, -1); i(0, (1 << 30) + 1, -1, 4); i(0, 3, -2, 8); i(0, 3, -4, 8); i(0, 3, -6, 8);
        i(Integer.MIN_VALUE, 0, 5, -7); i(Integer.MIN_VALUE, 0, -7); i(-1, Integer.MAX_VALUE, -2, 6); i(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, 4);
        i(-2000000000, 2000000000, 2100000000, -2100000000, -2000000000); i(-2000000000, 2000000000, 2000000000, 1999999999);
        l(0, 8, 0x1234567712345677L); l(0, 8, -1); l(5, 13, 0x12345672L); l(0, 10, 7); l(0, 10, -1, 6); l(0, 10, -16, 6); l(0, 10, -18, 6); l(3, 13, -1, -1, 9);
        l(0, Long.MAX_VALUE, -1, -3, 8); l(0, Long.MAX_VALUE, -3); l(0, 1L << 62, -1);
        l(Long.MIN_VALUE, 0, 5, -7); l(Long.MIN_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, 4); l(-1, Long.MAX_VALUE, -2, 6);
        // the default int draw comes from the high half of a long
        RandomGenerator g = () -> 0x0000000700000001L; System.out.println("lambda " + g.nextInt(8) + " " + g.nextInt(10) + " " + g.nextLong(8) + " " + g.nextLong(10));
    }
}
