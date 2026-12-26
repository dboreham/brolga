import java.util.function.DoubleToLongFunction;
import java.util.function.IntFunction;

/**
 * The raw bit casts of {@code Float} and {@code Double}, on the values whose bits a conversion
 * could change: NaNs with a payload, signalling ones, the zeros and the denormals. Each value
 * goes through a local, a field, an array and a loop, so it stays in a register, on the stack and
 * on the heap.
 */
public class RawBitCasts {
    static float heldFloat;
    static double heldDouble;

    static final int[] FLOATS = {
        0, 0x80000000, 1, 0x007fffff, 0x3f800000, 0x7f7fffff, 0x7f800000, 0xff800000,
        0x7fc00000, 0x7fc00001, 0x7f800001, 0xffbfffff, 0xffffffff,
    };

    static final long[] DOUBLES = {
        0L, 0x8000000000000000L, 1L, 0x000fffffffffffffL, 0x3ff0000000000000L, 0x7fefffffffffffffL,
        0x7ff0000000000000L, 0xfff0000000000000L, 0x7ff8000000000000L, 0x7ff8000000000001L,
        0x7ff0000000000001L, 0xfff7ffffffffffffL, 0xffffffffffffffffL,
    };

    static int through(int bits, float[] array) {
        float local = Float.intBitsToFloat(bits);
        heldFloat = local;
        array[0] = heldFloat;
        return Float.floatToRawIntBits(array[0]);
    }

    static long through(long bits, double[] array) {
        double local = Double.longBitsToDouble(bits);
        heldDouble = local;
        array[0] = heldDouble;
        return Double.doubleToRawLongBits(array[0]);
    }

    public static void main(String[] args) {
        float[] floats = new float[1];
        for (int bits : FLOATS) {
            float value = Float.intBitsToFloat(bits);
            System.out.println(Integer.toHexString(Float.floatToRawIntBits(value)) + " "
                    + Integer.toHexString(through(bits, floats)) + " "
                    + Integer.toHexString(Float.floatToIntBits(value)) + " " + value);
        }
        double[] doubles = new double[1];
        for (long bits : DOUBLES) {
            double value = Double.longBitsToDouble(bits);
            System.out.println(Long.toHexString(Double.doubleToRawLongBits(value)) + " "
                    + Long.toHexString(through(bits, doubles)) + " "
                    + Long.toHexString(Double.doubleToLongBits(value)) + " " + value);
        }
        // Constants, which the compiler may fold.
        System.out.println(Float.floatToRawIntBits(Float.intBitsToFloat(0x7f800001)));
        System.out.println(Double.doubleToRawLongBits(Double.longBitsToDouble(0x7ff0000000000001L)));
        System.out.println(Float.floatToRawIntBits(-0.0f) + " " + Double.doubleToRawLongBits(-0.0));
        // Through method references, which call the methods themselves.
        IntFunction<Float> toFloat = Float::intBitsToFloat;
        DoubleToLongFunction toBits = Double::doubleToRawLongBits;
        System.out.println(Float.floatToRawIntBits(toFloat.apply(0x7fc00123)));
        System.out.println(toBits.applyAsLong(Double.longBitsToDouble(0x7ff8000000000123L)));
        long sum = 0;
        for (int i = 0; i < 100_000; i++) {
            float f = Float.intBitsToFloat(i * 0x9e3779b9);
            double d = Double.longBitsToDouble(i * 0x9e3779b97f4a7c15L);
            sum = 31 * sum + Float.floatToRawIntBits(f) + Double.doubleToRawLongBits(d);
        }
        System.out.println(sum);
    }
}
