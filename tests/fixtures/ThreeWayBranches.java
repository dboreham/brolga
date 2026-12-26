/**
 * Every comparison of two longs, floats or doubles that a branch tests, with NaN, the infinities and
 * both zeros, and every conversion from floating point to an integer at the ends of its range.
 */
public class ThreeWayBranches {
    static final double[] DOUBLES = {
        Double.NaN, Double.NEGATIVE_INFINITY, -Double.MAX_VALUE, -9.3e18, -0x1p63, -2147483649.0,
        -2147483648.5, -2147483648.0, -65536.75, -1.5, -0.9, -Double.MIN_VALUE, -0.0, 0.0,
        Double.MIN_VALUE, 0.9, 1.5, 2147483646.5, 2147483647.0, 2147483648.0, 0x1p63, 9.3e18,
        Double.MAX_VALUE, Double.POSITIVE_INFINITY
    };

    static final long[] LONGS = {
        Long.MIN_VALUE, Long.MIN_VALUE + 1, -4294967296L, -1, 0, 1, 4294967296L, Long.MAX_VALUE
    };

    static String doubles(double a, double b) {
        StringBuilder s = new StringBuilder();
        if (a < b) { s.append('a'); }
        if (a <= b) { s.append('b'); }
        if (a > b) { s.append('c'); }
        if (a >= b) { s.append('d'); }
        if (a == b) { s.append('e'); }
        if (a != b) { s.append('f'); }
        if (!(a < b)) { s.append('g'); }
        if (!(a <= b)) { s.append('h'); }
        if (!(a > b)) { s.append('i'); }
        if (!(a >= b)) { s.append('j'); }
        return s.toString();
    }

    static String floats(float a, float b) {
        StringBuilder s = new StringBuilder();
        if (a < b) { s.append('a'); }
        if (a <= b) { s.append('b'); }
        if (a > b) { s.append('c'); }
        if (a >= b) { s.append('d'); }
        if (a == b) { s.append('e'); }
        if (a != b) { s.append('f'); }
        if (!(a < b)) { s.append('g'); }
        if (!(a <= b)) { s.append('h'); }
        if (!(a > b)) { s.append('i'); }
        if (!(a >= b)) { s.append('j'); }
        return s.toString();
    }

    static String longs(long a, long b) {
        StringBuilder s = new StringBuilder();
        if (a < b) { s.append('a'); }
        if (a <= b) { s.append('b'); }
        if (a > b) { s.append('c'); }
        if (a >= b) { s.append('d'); }
        if (a == b) { s.append('e'); }
        if (a != b) { s.append('f'); }
        return s.toString();
    }

    public static void main(String[] args) {
        for (double a : DOUBLES) {
            for (double b : DOUBLES) {
                System.out.println("d " + a + " " + b + " " + doubles(a, b));
                System.out.println("f " + (float) a + " " + (float) b + " " + floats((float) a, (float) b));
            }
            System.out.println("d2i " + a + " " + (int) a + " " + (long) a);
            float f = (float) a;
            System.out.println("f2i " + f + " " + (int) f + " " + (long) f);
        }
        // The two values on each side of every limit of int and long, as a double and as a float.
        double[] limits = {-0x1p63, -0x1p31, 0x1p31, 0x1p63, 0x1p31 - 1, -0x1p31 - 1};
        for (double limit : limits) {
            double[] near = {Math.nextDown(limit), limit, Math.nextUp(limit), limit - 1, limit + 1};
            for (double a : near) {
                System.out.println("d2x " + a + " " + (int) a + " " + (long) a);
            }
            float at = (float) limit;
            float[] nearFloat = {Math.nextDown(at), at, Math.nextUp(at)};
            for (float f : nearFloat) {
                System.out.println("f2x " + f + " " + (int) f + " " + (long) f);
            }
        }
        for (long a : LONGS) {
            for (long b : LONGS) {
                System.out.println("l " + a + " " + b + " " + longs(a, b));
            }
        }
    }
}
