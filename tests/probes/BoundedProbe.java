import java.util.random.RandomGenerator;
import java.util.*;

public class BoundedProbe {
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
    public static void main(String[] args) {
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
        var sr = new SplittableRandom(42); var sb = new StringBuilder();
        for (int k = 0; k < 6; k++) sb.append(sr.nextInt(10)).append(' ').append(sr.nextInt(-5, 100)).append(' ').append(sr.nextLong(1000)).append(' ').append(sr.nextInt(Integer.MIN_VALUE, Integer.MAX_VALUE)).append(' ');
        System.out.println(sb);
    }
}
