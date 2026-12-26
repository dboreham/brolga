/** Comparisons whose result is used twice, and conversions of values at the ends of each type. */
public class CompareAndConvertValues {
    static double state;
    static int touch(double x) { state = x; return 0; }
    static void conversions(double d, float f) {
        int di = (int)d; long dl = (long)d;
        int fi = (int)f; long fl = (long)f;
        System.out.println(di); System.out.println(dl);
        System.out.println(fi); System.out.println(fl);
        // Keep both floating sources live after all four conversions.
        System.out.println(Double.doubleToRawLongBits(d));
        System.out.println(Float.floatToRawIntBits(f));
    }
    static void comparisons(double a, double b) {
        boolean saved = a < b;
        double old = a;
        a = b + 1;
        touch(a);
        System.out.println(saved);
        System.out.println(saved ? 7 : 9);
        System.out.println(old >= b);
        System.out.println(0 == (old == b ? 0 : 1));
        System.out.println(old != b);
        System.out.println(old <= b);
        System.out.println(old > b);
        System.out.println(state == a);
    }
    public static void main(String[] args) {
        double[] ds = {Double.NaN, Double.longBitsToDouble(0x7ff0000000000001L),
            Double.longBitsToDouble(0xfff8000000000001L), Double.NEGATIVE_INFINITY,
            Double.POSITIVE_INFINITY, -0.0, 0.0, -Double.MIN_VALUE, Double.MIN_VALUE,
            -1.9, 1.9, -0x1p31, 0x1p31, -0x1p63, 0x1p63, 2147483647.0};
        for (double d : ds) {
            conversions(d, (float)d);
            for (double b : ds) comparisons(d,b);
        }
        double[] limits = {-0x1p31, 0x1p31, -0x1p63, 0x1p63, 2147483647.0};
        for (double d : limits) {
            conversions(Math.nextDown(d), Math.nextDown((float)d));
            conversions(d, (float)d);
            conversions(Math.nextUp(d), Math.nextUp((float)d));
        }
        // Runtime arithmetic leaves casts for the optimizer to handle.
        double d = ds[ds.length - 1] + 0.75;
        conversions(d, (float)d);
    }
}
