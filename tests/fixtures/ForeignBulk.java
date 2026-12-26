import java.lang.foreign.*;
import java.nio.ByteOrder;
import java.util.Arrays;
import static java.lang.foreign.ValueLayout.*;

// What the methods that move many values leave behind, and that the optimizer sees what they
// write.
public class ForeignBulk {
    static final ValueLayout.OfInt BIG_INT = JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN);

    static class Holder {
        int[] array = new int[4];
        int field;
    }

    static String dump(MemorySegment segment) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < segment.byteSize(); i++) {
            int b = segment.get(JAVA_BYTE, i) & 0xff;
            out.append(Character.forDigit(b >> 4, 16)).append(Character.forDigit(b & 15, 16));
        }
        return out.toString();
    }

    static void issue() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment vertices = arena.allocate(ValueLayout.JAVA_FLOAT, 4);
            vertices.fill((byte) 0);
            float[] data = {1f, 2f, 3f, 4f};
            MemorySegment.copy(data, 0, vertices, ValueLayout.JAVA_FLOAT, 0, data.length);
            float[] back = vertices.toArray(ValueLayout.JAVA_FLOAT);
            MemorySegment again = MemorySegment.ofAddress(vertices.address()).reinterpret(vertices.byteSize());
            System.out.println(back[3] + " " + again.get(ValueLayout.JAVA_FLOAT, 4) + " " + vertices.mismatch(again));
        }
    }

    static void addresses() {
        for (long address : new long[] {0, 1, 4096, -1, Long.MIN_VALUE, Long.MAX_VALUE}) {
            MemorySegment s = MemorySegment.ofAddress(address);
            System.out.println(s.address() + " " + s.byteSize() + " " + s.isNative() + " " + s.isReadOnly() + " "
                    + (s.scope() == Arena.global().scope()) + " " + s.scope().isAlive() + " "
                    + s.equals(MemorySegment.NULL) + " " + (s.hashCode() == MemorySegment.ofAddress(address).hashCode()));
            // No byte, so nothing is touched wherever the address is.
            System.out.println(s.fill((byte) 1) == s);
            System.out.println(s.copyFrom(s).byteSize() + " " + s.mismatch(s) + " " + s.toArray(JAVA_BYTE).length);
            MemorySegment.copy(s, 0, s, 0, 0);
            MemorySegment.copy(s, JAVA_BYTE, 0, s, JAVA_BYTE, 0, 0);
            MemorySegment.copy(s, JAVA_BYTE, 0, new byte[0], 0, 0);
            MemorySegment.copy(new byte[0], 0, s, JAVA_BYTE, 0, 0);
        }
        System.out.println(MemorySegment.ofAddress(8).toArray(JAVA_LONG).length);
    }

    static void values(Arena arena) {
        MemorySegment m = arena.allocate(32, 8);
        byte[] bytes = {1, -2, 3, -4};
        char[] chars = {'a', '\uffee'};
        short[] shorts = {-2, 259};
        int[] ints = {0x01020304, -2};
        float[] floats = {1.5f, Float.intBitsToFloat(0x7fc00001)};
        long[] longs = {0x0102030405060708L, -2};
        double[] doubles = {-2.5, Double.longBitsToDouble(0x7ff8000000000001L)};
        Object[] arrays = {bytes, chars, shorts, ints, floats, longs, doubles};
        ValueLayout[] layouts = {JAVA_BYTE, JAVA_CHAR, JAVA_SHORT, JAVA_INT, JAVA_FLOAT, JAVA_LONG, JAVA_DOUBLE};
        int[] lengths = {4, 2, 2, 2, 2, 2, 2};
        for (ByteOrder order : new ByteOrder[] {ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
            for (int i = 0; i < arrays.length; i++) {
                ValueLayout layout = layouts[i].withOrder(order);
                m.fill((byte) 0);
                MemorySegment.copy(arrays[i], 0, m, layout, 0, lengths[i]);
                System.out.println(layout + " " + dump(m.asSlice(0, 16)));
            }
        }
        for (int i = 0; i < 32; i++) {
            m.set(JAVA_BYTE, i, (byte) (i * 9 + 128));
        }
        ByteOrder[] orders = {ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN};
        for (ByteOrder order : orders) {
            System.out.println(Arrays.toString(m.toArray(JAVA_BYTE.withOrder(order))));
            System.out.println(Arrays.toString(m.toArray(JAVA_SHORT.withOrder(order))));
            System.out.println((int) m.toArray(JAVA_CHAR.withOrder(order))[5]);
            System.out.println(Arrays.toString(m.toArray(JAVA_INT.withOrder(order))));
            float[] f = m.toArray(JAVA_FLOAT.withOrder(order));
            System.out.println(Float.floatToRawIntBits(f[0]) + " " + Float.floatToRawIntBits(f[7]));
            System.out.println(Arrays.toString(m.toArray(JAVA_LONG.withOrder(order))));
            double[] d = m.toArray(JAVA_DOUBLE.withOrder(order));
            System.out.println(Double.doubleToRawLongBits(d[0]) + " " + Double.doubleToRawLongBits(d[3]));
        }

        // Overlapping, both ways, plain and swapped.
        record Move(long from, long to) {}
        for (Move move : new Move[] {new Move(0, 3), new Move(3, 0), new Move(0, 4), new Move(4, 0), new Move(8, 8)}) {
            for (int i = 0; i < 32; i++) {
                m.set(JAVA_BYTE, i, (byte) i);
            }
            MemorySegment.copy(m, move.from(), m, move.to(), 12);
            System.out.println(move + " " + dump(m));
            for (int i = 0; i < 32; i++) {
                m.set(JAVA_BYTE, i, (byte) i);
            }
            MemorySegment.copy(m, JAVA_INT_UNALIGNED, move.from(), m, BIG_INT.withByteAlignment(1), move.to(), 3);
            System.out.println(move + " swapped " + dump(m));
        }

        // Layouts of other kinds, and slices.
        MemorySegment a = arena.allocate(32, 8);
        for (int i = 0; i < 32; i++) {
            m.set(JAVA_BYTE, i, (byte) (i + 1));
        }
        MemorySegment.copy(m, JAVA_BOOLEAN, 0, a, JAVA_BYTE, 0, 4);
        MemorySegment.copy(m, ADDRESS, 8, a, JAVA_LONG.withOrder(ByteOrder.BIG_ENDIAN), 8, 1);
        MemorySegment.copy(m, ADDRESS.withTargetLayout(JAVA_LONG), 16, a, JAVA_DOUBLE, 16, 1);
        MemorySegment.copy(m, JAVA_FLOAT, 24, a, BIG_INT, 24, 1);
        System.out.println(dump(a));
        MemorySegment slice = a.asSlice(4, 24);
        System.out.println(slice.mismatch(m.asSlice(4, 24)) + " " + slice.mismatch(a.asSlice(4)) + " "
                + a.asSlice(4).mismatch(slice) + " " + MemorySegment.mismatch(a, 0, 4, m, 0, 4) + " "
                + MemorySegment.mismatch(a, 0, 4, m, 0, 6) + " " + MemorySegment.mismatch(a, 8, 16, m, 8, 16));
        System.out.println(dump(slice.fill((byte) -1)));
        System.out.println(dump(a));
    }

    /** A copy into an array changes elements the method has read, so it reads them again. */
    static int reread(MemorySegment segment, Holder holder, int rounds) {
        int sum = 0;
        for (int i = 0; i < rounds; i++) {
            segment.set(JAVA_INT, 0, i);
            int before = holder.array[0];
            MemorySegment.copy(segment, JAVA_INT, 0, holder.array, 0, 1);
            sum = sum * 31 + before * 7 + holder.array[0];
        }
        return sum;
    }

    /** A bulk write changes what the next load from native memory finds. */
    static int afterWrite(MemorySegment segment, MemorySegment other, Holder holder, int rounds) {
        int sum = 0;
        for (int i = 0; i < rounds; i++) {
            segment.set(JAVA_INT, 0, 5);
            int before = segment.get(JAVA_INT, 0);
            segment.fill((byte) i);
            sum = sum * 31 + before + segment.get(JAVA_INT, 0);
            other.set(JAVA_INT, 0, i * 3);
            before = segment.get(JAVA_INT, 0);
            segment.copyFrom(other);
            sum = sum * 31 + before + segment.get(JAVA_INT, 0);
            holder.field = i;
            holder.array[1] = i + 1;
            MemorySegment.copy(holder.array, 1, segment, JAVA_INT, 0, 1);
            sum = sum * 31 + holder.field + holder.array[1] + segment.get(JAVA_INT, 0);
        }
        return sum;
    }

    /** A refused array of a nested class, in a program that also reports class names itself. */
    static void named(Arena arena) {
        Object[] array = new Holder[0];
        try {
            MemorySegment.copy(array, 0, arena.allocate(4, 4), JAVA_INT, 0, 0);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage() + " " + array.getClass().getSimpleName() + " "
                    + Holder.class.getCanonicalName());
        }
    }

    public static void main(String[] args) {
        issue();
        addresses();
        try (Arena arena = Arena.ofConfined()) {
            values(arena);
            named(arena);
            System.out.println(reread(arena.allocate(JAVA_INT, 4), new Holder(), 1000));
            System.out.println(afterWrite(arena.allocate(JAVA_INT, 4), arena.allocate(JAVA_INT, 4), new Holder(), 1000));
        }
    }
}
