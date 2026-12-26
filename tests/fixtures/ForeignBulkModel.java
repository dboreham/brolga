import java.lang.foreign.*;
import java.nio.ByteOrder;
import java.util.Random;
import static java.lang.foreign.ValueLayout.*;

// Random copies, fills and comparisons, each checked against a byte[] and loops: overlapping
// ranges, every alignment of a start, every element size and both byte orders.
public class ForeignBulkModel {
    static final int SIZE = 96;

    static final ValueLayout[] LAYOUTS = {
        JAVA_BYTE,
        JAVA_SHORT_UNALIGNED, JAVA_CHAR_UNALIGNED, JAVA_INT_UNALIGNED, JAVA_FLOAT_UNALIGNED,
        JAVA_LONG_UNALIGNED, JAVA_DOUBLE_UNALIGNED,
        JAVA_SHORT, JAVA_CHAR, JAVA_INT, JAVA_FLOAT, JAVA_LONG, JAVA_DOUBLE,
        JAVA_INT.withByteAlignment(2), JAVA_LONG.withByteAlignment(4),
    };

    static final Random random = new Random(607);
    static final byte[] model = new byte[SIZE];
    static MemorySegment memory;
    static long digest;

    /** A layout known only at run time, in either byte order. */
    static ValueLayout layout() {
        ValueLayout layout = LAYOUTS[random.nextInt(LAYOUTS.length)];
        return random.nextBoolean() ? layout.withOrder(ByteOrder.BIG_ENDIAN) : layout;
    }

    static ValueLayout ofSize(long size) {
        while (true) {
            ValueLayout layout = layout();
            if (layout.byteSize() == size) {
                return layout;
            }
        }
    }

    /** An offset for {@code bytes} bytes that {@code layout} may be read at. */
    static int offset(ValueLayout layout, int bytes) {
        int offset = random.nextInt(SIZE - bytes + 1);
        return (int) (offset - offset % layout.byteAlignment());
    }

    static boolean little(ValueLayout layout) {
        return layout.order() == ByteOrder.LITTLE_ENDIAN;
    }

    static void bytes() {
        int count = random.nextInt(SIZE + 1);
        int from = random.nextInt(SIZE - count + 1);
        int to = random.nextInt(SIZE - count + 1);
        if (random.nextBoolean()) {
            MemorySegment.copy(memory, from, memory, to, count);
        } else {
            memory.asSlice(to, count).copyFrom(memory.asSlice(from, count));
        }
        byte[] held = new byte[count];
        for (int i = 0; i < count; i++) {
            held[i] = model[from + i];
        }
        for (int i = 0; i < count; i++) {
            model[to + i] = held[i];
        }
    }

    static void elements() {
        ValueLayout from = layout();
        int size = (int) from.byteSize();
        if (from.byteAlignment() > size) {
            return;
        }
        ValueLayout to = ofSize(size);
        int count = random.nextInt(SIZE / size + 1);
        int at = offset(from, count * size);
        int into = offset(to, count * size);
        // Often close to each other, to overlap.
        if (random.nextBoolean()) {
            int near = at + (random.nextInt(9) - 4) * (int) to.byteAlignment();
            if (near >= 0 && near <= SIZE - count * size && near % to.byteAlignment() == 0) {
                into = near;
            }
        }
        MemorySegment.copy(memory, from, at, memory, to, into, count);
        byte[] held = new byte[count * size];
        for (int i = 0; i < held.length; i++) {
            held[i] = model[at + i];
        }
        for (int e = 0; e < count; e++) {
            for (int b = 0; b < size; b++) {
                model[into + e * size + b] = held[e * size + (little(from) == little(to) ? b : size - 1 - b)];
            }
        }
    }

    static Object array(ValueLayout layout, int length) {
        Class<?> carrier = layout.carrier();
        if (carrier == byte.class) {
            return new byte[length];
        } else if (carrier == short.class) {
            return new short[length];
        } else if (carrier == char.class) {
            return new char[length];
        } else if (carrier == int.class) {
            return new int[length];
        } else if (carrier == float.class) {
            return new float[length];
        } else if (carrier == long.class) {
            return new long[length];
        }
        return new double[length];
    }

    static long element(Object array, int i) {
        return switch (array) {
            case byte[] a -> a[i];
            case short[] a -> a[i];
            case char[] a -> a[i];
            case int[] a -> a[i];
            case float[] a -> Float.floatToRawIntBits(a[i]);
            case long[] a -> a[i];
            case double[] a -> Double.doubleToRawLongBits(a[i]);
            default -> throw new AssertionError();
        };
    }

    static void element(Object array, int i, long bits) {
        switch (array) {
            case byte[] a -> a[i] = (byte) bits;
            case short[] a -> a[i] = (short) bits;
            case char[] a -> a[i] = (char) bits;
            case int[] a -> a[i] = (int) bits;
            // No signaling NaN, whose bits a call to intBitsToFloat may change.
            case float[] a -> a[i] = Float.intBitsToFloat((int) bits & 0xffbfffff);
            case long[] a -> a[i] = bits;
            case double[] a -> a[i] = Double.longBitsToDouble(bits & 0xfff7ffffffffffffL);
            default -> throw new AssertionError();
        }
    }

    /** The byte that stands {@code b} after an element's first, of bits in {@code layout}'s order. */
    static byte part(long bits, ValueLayout layout, int b) {
        int size = (int) layout.byteSize();
        return (byte) (bits >>> 8 * (little(layout) ? b : size - 1 - b));
    }

    static void fromArray() {
        ValueLayout layout = layout();
        int size = (int) layout.byteSize();
        if (layout.byteAlignment() > size) {
            return;
        }
        int length = random.nextInt(SIZE / size + 4);
        Object array = array(layout, length);
        for (int i = 0; i < length; i++) {
            element(array, i, random.nextLong());
        }
        int count = random.nextInt(Math.min(length, SIZE / size) + 1);
        int index = random.nextInt(length - count + 1);
        int into = offset(layout, count * size);
        MemorySegment.copy(array, index, memory, layout, into, count);
        for (int e = 0; e < count; e++) {
            for (int b = 0; b < size; b++) {
                model[into + e * size + b] = part(element(array, index + e), layout, b);
            }
        }
    }

    static void toArray() {
        ValueLayout layout = layout();
        int size = (int) layout.byteSize();
        if (layout.byteAlignment() > size) {
            return;
        }
        int count = random.nextInt(SIZE / size + 1);
        int at = offset(layout, count * size);
        int index = 0;
        Object array;
        if (random.nextBoolean()) {
            index = random.nextInt(4);
            array = array(layout, index + count + random.nextInt(4));
            MemorySegment.copy(memory, layout, at, array, index, count);
        } else {
            MemorySegment slice = memory.asSlice(at, count * size);
            array = switch (layout) {
                case ValueLayout.OfByte l -> slice.toArray(l);
                case ValueLayout.OfShort l -> slice.toArray(l);
                case ValueLayout.OfChar l -> slice.toArray(l);
                case ValueLayout.OfInt l -> slice.toArray(l);
                case ValueLayout.OfFloat l -> slice.toArray(l);
                case ValueLayout.OfLong l -> slice.toArray(l);
                case ValueLayout.OfDouble l -> slice.toArray(l);
                default -> throw new AssertionError();
            };
        }
        for (int e = 0; e < count; e++) {
            long bits = element(array, index + e);
            for (int b = 0; b < size; b++) {
                check(part(bits, layout, b) == model[at + e * size + b], "element " + e + " of " + layout);
            }
            digest = digest * 31 + bits;
        }
    }

    static void fill() {
        int count = random.nextInt(SIZE / 2);
        int at = random.nextInt(SIZE - count + 1);
        byte value = (byte) random.nextInt(4);
        memory.asSlice(at, count).fill(value);
        for (int i = 0; i < count; i++) {
            model[at + i] = value;
        }
    }

    static void mismatch() {
        int first = random.nextInt(SIZE + 1);
        int second = random.nextInt(SIZE + 1);
        int at = random.nextInt(SIZE - first + 1);
        int into = random.nextBoolean() ? at : random.nextInt(SIZE - second + 1);
        into = Math.min(into, SIZE - second);
        long got = random.nextBoolean()
                ? MemorySegment.mismatch(memory, at, at + first, memory, into, into + second)
                : memory.asSlice(at, first).mismatch(memory.asSlice(into, second));
        long want = -1;
        int common = Math.min(first, second);
        for (int i = 0; i < common; i++) {
            if (model[at + i] != model[into + i]) {
                want = i;
                break;
            }
        }
        if (want == -1 && first != second) {
            want = common;
        }
        check(got == want, "mismatch " + got + " for " + want);
        digest = digest * 31 + got;
    }

    static int failures;

    static void check(boolean holds, String what) {
        if (!holds && failures++ < 20) {
            System.out.println("WRONG: " + what);
        }
    }

    /** Ranges longer than the pieces a comparison may work in. */
    static void large(Arena arena) {
        int size = 70_000;
        MemorySegment a = arena.allocate(size, 8);
        MemorySegment b = arena.allocate(size, 8);
        for (int i = 0; i < size; i++) {
            a.set(JAVA_BYTE, i, (byte) (i * 31));
        }
        b.copyFrom(a);
        System.out.println("large equal " + a.mismatch(b));
        for (int i = 0; i < 40; i++) {
            int at = i < 8 ? new int[] {0, 4095, 4096, 4097, 8191, 8192, size - 2, size - 1}[i] : random.nextInt(size);
            byte was = b.get(JAVA_BYTE, at);
            b.set(JAVA_BYTE, at, (byte) (was + 1));
            check(a.mismatch(b) == at, "large mismatch at " + at + ": " + a.mismatch(b));
            b.set(JAVA_BYTE, at, was);
        }
        // An overlapping copy of swapped elements, both ways.
        ValueLayout big = JAVA_INT_UNALIGNED.withOrder(ByteOrder.BIG_ENDIAN);
        for (int shift : new int[] {1, 3, 4, 4096}) {
            for (boolean up : new boolean[] {true, false}) {
                b.copyFrom(a);
                int from = up ? 0 : shift;
                int to = up ? shift : 0;
                int count = (size - shift) / 4;
                MemorySegment.copy(b, JAVA_INT_UNALIGNED, from, b, big, to, count);
                for (int e = 0; e < count; e++) {
                    int want = Integer.reverseBytes(a.get(JAVA_INT_UNALIGNED, from + e * 4));
                    check(b.get(JAVA_INT_UNALIGNED, to + e * 4) == want, "swap by " + shift + " at " + e);
                }
                System.out.println("swapped " + shift + (up ? " up " : " down ") + a.mismatch(b));
            }
        }
        float[] floats = new float[size / 4];
        for (int i = 0; i < floats.length; i++) {
            floats[i] = i;
        }
        MemorySegment.copy(floats, 0, b, JAVA_FLOAT, 0, floats.length);
        float[] back = b.toArray(JAVA_FLOAT);
        double sum = 0;
        for (float x : back) {
            sum += x;
        }
        System.out.println("large floats " + back.length + " " + sum);
    }

    public static void main(String[] args) {
        try (Arena arena = Arena.ofConfined()) {
            memory = arena.allocate(SIZE, 8);
            for (int step = 0; step < 6000; step++) {
                int what = random.nextInt(6);
                switch (what) {
                    case 0 -> bytes();
                    case 1 -> elements();
                    case 2 -> fromArray();
                    case 3 -> toArray();
                    case 4 -> fill();
                    default -> mismatch();
                }
                for (int i = 0; i < SIZE; i++) {
                    check(memory.get(JAVA_BYTE, i) == model[i], "step " + step + " kind " + what + " byte " + i);
                    digest = digest * 31 + model[i];
                }
                // Keep the content varied, or the copies soon move only zeros.
                if (step % 40 == 0) {
                    for (int i = 0; i < SIZE; i++) {
                        model[i] = (byte) random.nextInt();
                        memory.set(JAVA_BYTE, i, model[i]);
                    }
                }
            }
            large(arena);
        }
        System.out.println("failures " + failures + " digest " + digest);
    }
}
