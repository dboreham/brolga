import java.util.Arrays;
import java.util.Random;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

/**
 * Arrays.sort of every primitive type, checked without sorting: the result is in order, holds the
 * same bit patterns as the input, and nothing outside the range moved.
 */
public class UtilPrimitiveSort {
    static final int INT = 0;
    static final int LONG = 1;
    static final int SHORT = 2;
    static final int CHAR = 3;
    static final int BYTE = 4;
    static final int FLOAT = 5;
    static final int DOUBLE = 6;
    static final String[] TYPES = {"int", "long", "short", "char", "byte", "float", "double"};

    static final int RANDOM = 0;
    static final int SORTED = 1;
    static final int REVERSED = 2;
    static final int FEW = 3;
    static final int SWAPS = 4;
    static final int ORGAN = 5;
    static final int EQUAL = 6;
    static final int OUTLIER = 7;
    static final int SHAPES = 8;

    static final int WHOLE = Integer.MIN_VALUE;
    static final int BEFORE = 3;
    static final int AFTER = 5;

    static final Random random = new Random(691);
    static int cases;
    static int failures;

    // Ascending with the index, from the lowest to the highest 16-bit value.
    static long sixteen(int index, int length) {
        return length < 2 ? 0 : (long) index * 65535 / (length - 1) - 32768;
    }

    static final float[] FLOATS = {
        Float.NEGATIVE_INFINITY, -Float.MAX_VALUE, -2.5f, -1f, -Float.MIN_VALUE, -0.0f, 0.0f,
        Float.MIN_VALUE, 1f, 2.5f, Float.MAX_VALUE, Float.POSITIVE_INFINITY, Float.NaN,
        Float.intBitsToFloat(0x7fc00005), Float.intBitsToFloat(0xffc00001),
        Float.intBitsToFloat(0x7f800001)
    };

    static final double[] DOUBLES = {
        Double.NEGATIVE_INFINITY, -Double.MAX_VALUE, -2.5, -1, -Double.MIN_VALUE, -0.0, 0.0,
        Double.MIN_VALUE, 1, 2.5, Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NaN,
        Double.longBitsToDouble(0x7ff8000000000005L), Double.longBitsToDouble(0xfff8000000000001L),
        Double.longBitsToDouble(0x7ff0000000000001L)
    };

    // The value of a random number as the type holds it, as bits.
    static long bits(int type, long value) {
        switch (type) {
            case INT:
                return (int) value;
            case LONG:
                return value;
            case SHORT:
                return (short) value;
            case CHAR:
                return (char) value;
            case BYTE:
                return (byte) value;
            case FLOAT:
                return Float.floatToRawIntBits(Float.intBitsToFloat((int) value));
            default:
                return value;
        }
    }

    static long anyBits(int type) {
        if (type == FLOAT && random.nextInt(4) == 0) {
            return Float.floatToRawIntBits(FLOATS[random.nextInt(FLOATS.length)]);
        }
        if (type == DOUBLE && random.nextInt(4) == 0) {
            return Double.doubleToRawLongBits(DOUBLES[random.nextInt(DOUBLES.length)]);
        }
        return bits(type, random.nextLong());
    }

    // The bits of the value at a rank, so that a higher rank is never a lower value.
    static long ranked(int type, int rank, int length) {
        long spread = length < 2 ? 0 : (long) rank * 240 / (length - 1);
        switch (type) {
            case INT:
                return (rank - length / 2) * 30011;
            case LONG:
                return (rank - length / 2) * 3000000019L;
            case SHORT:
                return (short) sixteen(rank, length);
            case CHAR:
                return (char) (sixteen(rank, length) + 32768);
            case BYTE:
                return (byte) (spread - 120);
            case FLOAT:
                return Float.floatToRawIntBits((rank - length / 2) * 1.5f);
            default:
                return Double.doubleToRawLongBits((rank - length / 2) * 1.5);
        }
    }

    static long[] input(int type, int shape, int length) {
        long[] values = new long[length];
        long one = anyBits(type);
        long[] few = {anyBits(type), anyBits(type), anyBits(type), anyBits(type)};
        for (int i = 0; i < length; i++) {
            switch (shape) {
                case RANDOM:
                    values[i] = anyBits(type);
                    break;
                case SORTED:
                case SWAPS:
                    values[i] = ranked(type, i, length);
                    break;
                case REVERSED:
                    values[i] = ranked(type, length - 1 - i, length);
                    break;
                case FEW:
                    values[i] = few[random.nextInt(4)];
                    break;
                case ORGAN:
                    values[i] = ranked(type, i < length / 2 ? 2 * i : 2 * (length - 1 - i) + 1, length);
                    break;
                case OUTLIER:
                    values[i] = bits(type, random.nextInt(100));
                    break;
                default:
                    values[i] = one;
                    break;
            }
        }
        // All but one value agree in every byte above the lowest.
        if (shape == OUTLIER && length > 0) {
            values[random.nextInt(length)] = anyBits(type);
        }
        if (shape == SWAPS && length > 1) {
            for (int s = 0; s < 10; s++) {
                swap(values, random.nextInt(length), random.nextInt(length));
            }
        }
        return values;
    }

    static void swap(long[] values, int i, int j) {
        long value = values[i];
        values[i] = values[j];
        values[j] = value;
    }

    // Ascending runs of one width each, every run starting below where the one before it ended.
    static long[] runs(int type, int count, int width, int tail) {
        long[] values = new long[count * width + tail];
        for (int i = 0; i < values.length; i++) {
            int inRun = i < count * width ? i % width : i - count * width;
            int run = i < count * width ? i / width : count;
            values[i] = ranked(type, inRun * (count + 1) + run, (count + 1) * Math.max(width, tail + 1));
        }
        return values;
    }

    // The borders of the orders found by one reading, and of the pairs set aside: ranges that turn
    // at any place, values set aside beside the start, the end and each other, more of them than
    // insertion sort takes, and so many that the radix sort gets the range after all.
    static void nearlyOrdered(int type) {
        for (int length : new int[] {129, 130, 400, 5000}) {
            for (int turn : new int[] {1, 2, 3, length / 2, length - 2, length - 1}) {
                long[] peak = new long[length];
                long[] valley = new long[length];
                long[] flat = new long[length];
                for (int i = 0; i < length; i++) {
                    int rank = i < turn ? 2 * i * length / (2 * turn + 1) : (length - 1 - i) * length / (length - turn);
                    peak[i] = ranked(type, rank, length);
                    valley[i] = ranked(type, length - 1 - rank, length);
                    flat[i] = ranked(type, i < turn ? length / 2 : length - 1 - i, length);
                }
                check(type, "peak " + turn, peak, true);
                check(type, "valley " + turn, valley, true);
                check(type, "level then other " + turn, flat, true);
            }
            for (int at : new int[] {0, 1, length / 2, length - 2, length - 1}) {
                for (int rank : new int[] {0, length - 1}) {
                    long[] one = input(type, SORTED, length);
                    one[at] = ranked(type, rank, length);
                    check(type, "one at " + at + " of rank " + rank, one, true);
                }
            }
        }
        // Each step of the count of swaps passes another of the limits.
        for (int length : new int[] {129, 385, 512, 513, 600, 4096, 40000}) {
            for (int swaps = 1; swaps < length / 4; swaps += 1 + swaps / 8) {
                long[] values = input(type, SORTED, length);
                for (int s = 0; s < swaps; s++) {
                    swap(values, random.nextInt(length), random.nextInt(length));
                }
                check(type, swaps + " swaps", values, true);
            }
        }
        // Disorder only at one end of a long range.
        for (int tail : new int[] {10, 100, 1000, 9000}) {
            long[] last = input(type, SORTED, 20000);
            long[] first = input(type, SORTED, 20000);
            for (int i = 0; i < tail; i++) {
                last[20000 - 1 - i] = anyBits(type);
                first[i] = anyBits(type);
            }
            check(type, "random tail " + tail, last, true);
            check(type, "random head " + tail, first, true);
        }
    }

    static int compare(int type, long a, long b) {
        if (type == FLOAT) {
            return Float.compare(Float.intBitsToFloat((int) a), Float.intBitsToFloat((int) b));
        }
        if (type == DOUBLE) {
            return Double.compare(Double.longBitsToDouble(a), Double.longBitsToDouble(b));
        }
        return Long.compare(a, b);
    }

    // Whether both hold each bit pattern equally often, counted in an open hash table.
    static boolean sameElements(long[] a, long[] b) {
        int size = 16;
        while (size < 2 * a.length) {
            size *= 2;
        }
        long[] keys = new long[size];
        int[] counts = new int[size];
        boolean[] used = new boolean[size];
        for (int side = 0; side < 2; side++) {
            for (long value : side == 0 ? a : b) {
                int slot = (int) ((value * 0x9E3779B97F4A7C15L) >>> 40) & (size - 1);
                while (used[slot] && keys[slot] != value) {
                    slot = (slot + 1) & (size - 1);
                }
                used[slot] = true;
                keys[slot] = value;
                counts[slot] += side == 0 ? 1 : -1;
            }
        }
        for (int count : counts) {
            if (count != 0) {
                return false;
            }
        }
        return a.length == b.length;
    }

    // Puts the values between guards, sorts them with Arrays.sort, and returns the whole array as
    // bits. WHOLE as `from` sorts the whole array.
    static long[] sortAs(int type, long[] all, int from, int to) {
        long[] out = new long[all.length];
        switch (type) {
            case INT: {
                int[] a = new int[all.length];
                for (int i = 0; i < a.length; i++) {
                    a[i] = (int) all[i];
                }
                if (from == WHOLE) {
                    Arrays.sort(a);
                } else {
                    Arrays.sort(a, from, to);
                }
                for (int i = 0; i < a.length; i++) {
                    out[i] = a[i];
                }
                break;
            }
            case LONG: {
                long[] a = all.clone();
                if (from == WHOLE) {
                    Arrays.sort(a);
                } else {
                    Arrays.sort(a, from, to);
                }
                return a;
            }
            case SHORT: {
                short[] a = new short[all.length];
                for (int i = 0; i < a.length; i++) {
                    a[i] = (short) all[i];
                }
                if (from == WHOLE) {
                    Arrays.sort(a);
                } else {
                    Arrays.sort(a, from, to);
                }
                for (int i = 0; i < a.length; i++) {
                    out[i] = a[i];
                }
                break;
            }
            case CHAR: {
                char[] a = new char[all.length];
                for (int i = 0; i < a.length; i++) {
                    a[i] = (char) all[i];
                }
                if (from == WHOLE) {
                    Arrays.sort(a);
                } else {
                    Arrays.sort(a, from, to);
                }
                for (int i = 0; i < a.length; i++) {
                    out[i] = a[i];
                }
                break;
            }
            case BYTE: {
                byte[] a = new byte[all.length];
                for (int i = 0; i < a.length; i++) {
                    a[i] = (byte) all[i];
                }
                if (from == WHOLE) {
                    Arrays.sort(a);
                } else {
                    Arrays.sort(a, from, to);
                }
                for (int i = 0; i < a.length; i++) {
                    out[i] = a[i];
                }
                break;
            }
            case FLOAT: {
                float[] a = new float[all.length];
                for (int i = 0; i < a.length; i++) {
                    a[i] = Float.intBitsToFloat((int) all[i]);
                }
                if (from == WHOLE) {
                    Arrays.sort(a);
                } else {
                    Arrays.sort(a, from, to);
                }
                for (int i = 0; i < a.length; i++) {
                    out[i] = Float.floatToRawIntBits(a[i]);
                }
                break;
            }
            default: {
                double[] a = new double[all.length];
                for (int i = 0; i < a.length; i++) {
                    a[i] = Double.longBitsToDouble(all[i]);
                }
                if (from == WHOLE) {
                    Arrays.sort(a);
                } else {
                    Arrays.sort(a, from, to);
                }
                for (int i = 0; i < a.length; i++) {
                    out[i] = Double.doubleToRawLongBits(a[i]);
                }
                break;
            }
        }
        return out;
    }

    static void check(int type, String what, long[] values, boolean inRange) {
        int length = values.length;
        int before = inRange ? BEFORE : 0;
        long[] all = new long[before + length + (inRange ? AFTER : 0)];
        for (int i = 0; i < all.length; i++) {
            all[i] = anyBits(type);
        }
        System.arraycopy(values, 0, all, before, length);
        cases++;
        String wrong = null;
        try {
            long[] out = sortAs(type, all, inRange ? before : WHOLE, before + length);
            for (int i = 0; i < all.length; i++) {
                if ((i < before || i >= before + length) && out[i] != all[i]) {
                    wrong = "moved outside the range at " + i;
                }
            }
            for (int i = before + 1; i < before + length; i++) {
                if (compare(type, out[i - 1], out[i]) > 0) {
                    wrong = "out of order at " + (i - before);
                }
            }
            if (!sameElements(all, out)) {
                wrong = "other elements";
            }
        } catch (RuntimeException e) {
            wrong = e.getClass().getSimpleName();
        }
        if (wrong != null && failures++ < 20) {
            System.out.println(TYPES[type] + " " + what + " " + length + (inRange ? " in range: " : ": ") + wrong);
        }
    }

    static void shapes(int type, int length) {
        for (int shape = 0; shape < SHAPES; shape++) {
            check(type, "shape " + shape, input(type, shape, length), false);
            check(type, "shape " + shape, input(type, shape, length), true);
        }
    }

    static void badRange(int type, int from, int to) {
        long[] all = {5, 4, 3, 2, 1};
        try {
            sortAs(type, all, from, to);
            System.out.println(TYPES[type] + " " + from + " " + to + " sorted");
        } catch (RuntimeException e) {
            System.out.println(TYPES[type] + " " + from + " " + to + " " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static void nullArrays() {
        Runnable[] calls = {
            () -> Arrays.sort((int[]) null), () -> Arrays.sort((long[]) null), () -> Arrays.sort((short[]) null),
            () -> Arrays.sort((char[]) null), () -> Arrays.sort((byte[]) null), () -> Arrays.sort((float[]) null),
            () -> Arrays.sort((double[]) null), () -> Arrays.sort((int[]) null, 0, 0),
            () -> Arrays.sort((double[]) null, 1, 0)
        };
        for (Runnable call : calls) {
            try {
                call.run();
                System.out.println("null sorted");
            } catch (NullPointerException e) {
                System.out.println("null refused");
            }
        }
    }

    static void specials() {
        float[] f = {Float.NaN, 1, -0.0f, 0.0f, Float.NEGATIVE_INFINITY, -0.0f, Float.POSITIVE_INFINITY, -1, 0.0f};
        Arrays.sort(f);
        System.out.println(Arrays.toString(f));
        double[] d = {Double.NaN, 1, -0.0, 0.0, Double.NEGATIVE_INFINITY, -0.0, Double.POSITIVE_INFINITY, -1, 0.0};
        Arrays.sort(d);
        System.out.println(Arrays.toString(d));
    }

    static void streams() {
        System.out.println(Arrays.toString(IntStream.range(0, 500).map(i -> i * 7919 % 500 - 250).sorted().limit(8).toArray()));
        System.out.println(Arrays.toString(LongStream.range(0, 500).map(i -> (i * 7919 % 500 - 250) << 33).sorted().limit(8).toArray()));
        System.out.println(Arrays.toString(DoubleStream.of(2, Double.NaN, 0.0, -0.0, -3).sorted().toArray()));
        System.out.println(IntStream.range(0, 3000).map(i -> 3000 - i).sorted().sum());
        System.out.println(IntStream.empty().sorted().count());
    }

    public static void main(String[] args) {
        for (int type = INT; type <= DOUBLE; type++) {
            for (int length = 0; length <= 70; length++) {
                shapes(type, length);
            }
            // On both sides of each longest length that insertion sort takes.
            for (int length : new int[] {95, 96, 97, 98, 127, 128, 129, 130, 1000}) {
                shapes(type, length);
            }
            check(type, "specials", input(type, RANDOM, 300), true);
        }
        // Values that differ in one bit only, so a pass that must not be skipped hangs on that bit.
        for (int type : new int[] {INT, LONG, FLOAT, DOUBLE}) {
            int width = type == INT || type == FLOAT ? 32 : 64;
            long one = type == FLOAT ? Float.floatToRawIntBits(1f) : type == DOUBLE ? Double.doubleToRawLongBits(1) : 0;
            for (int bit = 0; bit < width; bit++) {
                long[] values = new long[600];
                for (int i = 0; i < values.length; i++) {
                    values[i] = bits(type, one ^ ((long) random.nextInt(2) << bit));
                }
                check(type, "bit " + bit, values, bit % 2 == 0);
            }
        }
        // On both sides of the length from which every value of 16 bits gets a count.
        for (int type = SHORT; type <= CHAR; type++) {
            for (int length : new int[] {65535, 65536, 65537}) {
                check(type, "long", input(type, RANDOM, length), false);
                check(type, "long", input(type, RANDOM, length), true);
                check(type, "long sorted", input(type, SORTED, length), true);
            }
        }
        // Ascending stretches of many counts and widths.
        for (int type : new int[] {INT, LONG, FLOAT, DOUBLE}) {
            for (int count : new int[] {1, 2, 3, 15, 16, 17, 62, 63, 64, 65, 66, 200}) {
                for (int width : new int[] {4, 5, 6, 20}) {
                    check(type, count + " runs of " + width, runs(type, count, width, 0), false);
                    check(type, count + " runs of " + width, runs(type, count, width, 0), true);
                    check(type, count + " runs and a tail of " + width, runs(type, count, width, 3), true);
                }
            }
        }
        for (int type : new int[] {INT, LONG, FLOAT, DOUBLE}) {
            nearlyOrdered(type);
        }
        System.out.println(cases + " cases, " + failures + " failures");

        for (int type = INT; type <= DOUBLE; type++) {
            badRange(type, 3, 2);
            badRange(type, -1, 2);
            badRange(type, 0, 6);
            badRange(type, -1, -2);
            badRange(type, 6, 5);
            badRange(type, 6, 6);
            badRange(type, 5, 5);
            badRange(type, 1, 4);
        }
        nullArrays();
        specials();
        streams();
    }
}
