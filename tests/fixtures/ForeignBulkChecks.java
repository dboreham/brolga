import java.lang.foreign.*;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import static java.lang.foreign.ValueLayout.*;

// What each method that moves many bytes checks, and which of two failures it reports. Every
// method is called with a valid set of arguments, with each fault alone and with each pair of
// faults. A call that fails must leave every byte and element as it was.
public class ForeignBulkChecks {
    static final int SIZE = 16;

    static MemorySegment source;
    static MemorySegment target;
    static MemorySegment closed;
    static MemorySegment foreign;
    static MemorySegment foreignClosed;

    /** The arguments of one call. Each method reads the ones it has. */
    static class Call {
        MemorySegment src = source;
        MemorySegment dst = target;
        ValueLayout from = JAVA_INT;
        ValueLayout to = JAVA_INT;
        long at = 4;
        long into = 8;
        long count = 2;
        long end = 12;
        long intoEnd = 16;
        Object array = new int[] {11, 12, 13, 14};
        int index = 1;
        int elements = 2;
    }

    record Fault(String name, Consumer<Call> apply) {}

    interface Method {
        Object run(Call call);
    }

    static Fault f(String name, Consumer<Call> apply) {
        return new Fault(name, apply);
    }

    static List<Fault> sourceFaults() {
        return new ArrayList<>(List.of(
                f("src null", c -> c.src = null),
                f("src closed", c -> c.src = closed),
                f("src foreign", c -> c.src = foreign),
                f("src foreign closed", c -> c.src = foreignClosed),
                f("src empty", c -> c.src = MemorySegment.ofAddress(1)),
                f("src read-only", c -> c.src = source.asReadOnly())));
    }

    static List<Fault> targetFaults() {
        return new ArrayList<>(List.of(
                f("dst null", c -> c.dst = null),
                f("dst closed", c -> c.dst = closed),
                f("dst foreign", c -> c.dst = foreign),
                f("dst foreign closed", c -> c.dst = foreignClosed),
                f("dst empty", c -> c.dst = MemorySegment.ofAddress(-1)),
                f("dst read-only", c -> c.dst = target.asReadOnly()),
                f("dst read-only closed", c -> c.dst = closed.asReadOnly())));
    }

    static List<Fault> offsetFaults(boolean from, boolean into) {
        List<Fault> faults = new ArrayList<>();
        long[] offsets = {1, -1, -4, 16, 20, Long.MAX_VALUE, Long.MAX_VALUE - 3, Long.MIN_VALUE};
        for (long offset : offsets) {
            if (from) {
                faults.add(f("at " + offset, c -> c.at = offset));
            }
            if (into) {
                faults.add(f("into " + offset, c -> c.into = offset));
            }
        }
        return faults;
    }

    static void sweep(String name, Method method, List<Fault> faults) {
        one(name, method, null, null);
        for (int i = 0; i < faults.size(); i++) {
            one(name, method, faults.get(i), null);
            for (int j = i + 1; j < faults.size(); j++) {
                one(name, method, faults.get(i), faults.get(j));
            }
        }
    }

    static void one(String name, Method method, Fault first, Fault second) {
        String label = name;
        Call call = new Call();
        for (Fault fault : new Fault[] {first, second}) {
            if (fault != null) {
                fault.apply().accept(call);
                label += " [" + fault.name() + "]";
            }
        }
        for (int i = 0; i < SIZE; i++) {
            source.set(JAVA_BYTE, i, (byte) (0x10 + i));
            target.set(JAVA_BYTE, i, (byte) (0x40 + i));
        }
        String arrayBefore = show(call.array);
        String result;
        boolean failed = false;
        try {
            result = "= " + method.run(call);
        } catch (NullPointerException e) {
            failed = true;
            result = "! NullPointerException";
        } catch (RuntimeException e) {
            failed = true;
            result = "! " + e.getClass().getName() + ": " + mask(e.getMessage());
        }
        StringBuilder changed = new StringBuilder();
        for (int i = 0; i < SIZE; i++) {
            if (target.get(JAVA_BYTE, i) != (byte) (0x40 + i)) {
                changed.append(' ').append(i).append(':').append(target.get(JAVA_BYTE, i));
            }
            if (source.get(JAVA_BYTE, i) != (byte) (0x10 + i)) {
                changed.append(" source ").append(i).append(':').append(source.get(JAVA_BYTE, i));
            }
        }
        if (!arrayBefore.equals(show(call.array))) {
            changed.append(" array ").append(show(call.array));
        }
        if (failed && changed.length() != 0) {
            result += " AFTER CHANGING";
        }
        System.out.println(label + " " + result + changed);
    }

    static String show(Object array) {
        if (array instanceof int[] ints) {
            return Arrays.toString(ints);
        }
        if (array instanceof long[] longs) {
            return Arrays.toString(longs);
        }
        return "";
    }

    /** Addresses differ from run to run. */
    static String mask(String s) {
        int hex = s.indexOf("address: 0x");
        if (hex < 0) {
            return s;
        }
        return s.substring(0, hex) + "address: A" + s.substring(s.indexOf(',', hex));
    }

    static List<Fault> join(List<Fault> first, List<Fault> second) {
        first.addAll(second);
        return first;
    }

    static void bytes() {
        List<Fault> faults = join(join(sourceFaults(), targetFaults()), offsetFaults(true, true));
        for (long count : new long[] {0, -1, Long.MIN_VALUE, 9, 17, Long.MAX_VALUE}) {
            faults.add(f("bytes " + count, c -> c.count = count));
        }
        sweep("copy bytes", c -> {
            MemorySegment.copy(c.src, c.at, c.dst, c.into, c.count);
            return "ok";
        }, faults);
    }

    static void elements() {
        List<Fault> faults = join(join(sourceFaults(), targetFaults()), offsetFaults(true, true));
        for (long count : new long[] {0, -1, 3, 100, 1L << 29, 1L << 61, 1L << 62, (1L << 62) + 1, (1L << 62) + 2,
                Long.MAX_VALUE, Long.MIN_VALUE}) {
            faults.add(f("count " + count, c -> c.count = count));
        }
        faults.add(f("from null", c -> c.from = null));
        faults.add(f("to null", c -> c.to = null));
        faults.add(f("from long", c -> c.from = JAVA_LONG));
        faults.add(f("to short", c -> c.to = JAVA_SHORT));
        faults.add(f("from coarse", c -> c.from = JAVA_INT.withByteAlignment(8)));
        faults.add(f("to coarse", c -> c.to = JAVA_INT.withByteAlignment(16)));
        faults.add(f("to swapped", c -> c.to = JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN)));
        faults.add(f("from unaligned", c -> c.from = JAVA_INT_UNALIGNED));
        sweep("copy elements", c -> {
            MemorySegment.copy(c.src, c.from, c.at, c.dst, c.to, c.into, c.count);
            return "ok";
        }, faults);
    }

    static List<Fault> arrayFaults() {
        List<Fault> faults = new ArrayList<>();
        faults.add(f("array null", c -> c.array = null));
        faults.add(f("array Object[]", c -> c.array = new Object[4]));
        faults.add(f("array boolean[]", c -> c.array = new boolean[4]));
        faults.add(f("array int[][]", c -> c.array = new int[4][1]));
        faults.add(f("array string", c -> c.array = "text"));
        faults.add(f("array long[]", c -> c.array = new long[4]));
        faults.add(f("array empty", c -> c.array = new int[0]));
        for (int index : new int[] {-1, 3, 4, 5, Integer.MAX_VALUE}) {
            faults.add(f("index " + index, c -> c.index = index));
        }
        for (int count : new int[] {0, -1, 4, 5, 1 << 29, 1 << 30, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            faults.add(f("elements " + count, c -> c.elements = count));
        }
        return faults;
    }

    static void toArrayCopy() {
        List<Fault> faults = join(join(sourceFaults(), offsetFaults(true, false)), arrayFaults());
        faults.add(f("from null", c -> c.from = null));
        faults.add(f("from long", c -> c.from = JAVA_LONG));
        faults.add(f("from coarse", c -> c.from = JAVA_INT.withByteAlignment(8)));
        faults.add(f("from float", c -> c.from = JAVA_FLOAT));
        faults.add(f("from boolean", c -> c.from = JAVA_BOOLEAN));
        faults.add(f("from address", c -> c.from = ADDRESS));
        faults.add(f("from swapped", c -> c.from = JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN)));
        sweep("copy to array", c -> {
            MemorySegment.copy(c.src, c.from, c.at, c.array, c.index, c.elements);
            return "ok";
        }, faults);
    }

    static void fromArrayCopy() {
        List<Fault> faults = join(join(targetFaults(), offsetFaults(false, true)), arrayFaults());
        faults.add(f("to null", c -> c.to = null));
        faults.add(f("to long", c -> c.to = JAVA_LONG));
        faults.add(f("to coarse", c -> c.to = JAVA_INT.withByteAlignment(8)));
        faults.add(f("to float", c -> c.to = JAVA_FLOAT));
        faults.add(f("to boolean", c -> c.to = JAVA_BOOLEAN));
        faults.add(f("to address", c -> c.to = ADDRESS));
        faults.add(f("to swapped", c -> c.to = JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN)));
        sweep("copy from array", c -> {
            MemorySegment.copy(c.array, c.index, c.dst, c.to, c.into, c.elements);
            return "ok";
        }, faults);
    }

    static void fill() {
        List<Fault> faults = targetFaults();
        faults.add(f("dst slice", c -> c.dst = target.asSlice(3, 5)));
        faults.add(f("dst nothing", c -> c.dst = target.asSlice(16, 0)));
        faults.add(f("dst closed nothing", c -> c.dst = closed.asSlice(0, 0)));
        faults.add(f("dst foreign nothing", c -> c.dst = foreign.asSlice(0, 0)));
        faults.add(f("dst read-only nothing", c -> c.dst = target.asReadOnly().asSlice(0, 0)));
        sweep("fill", c -> c.dst.fill((byte) -2) == c.dst, faults);
    }

    static void copyFrom() {
        List<Fault> faults = join(sourceFaults(), targetFaults());
        faults.add(f("src short", c -> c.src = source.asSlice(0, 3)));
        faults.add(f("dst short", c -> c.dst = target.asSlice(0, 3)));
        faults.add(f("src closed nothing", c -> c.src = closed.asSlice(0, 0)));
        faults.add(f("dst closed nothing", c -> c.dst = closed.asSlice(0, 0)));
        faults.add(f("dst read-only nothing", c -> c.dst = target.asReadOnly().asSlice(0, 0)));
        sweep("copyFrom", c -> c.dst.copyFrom(c.src) == c.dst, faults);
    }

    static void mismatch() {
        List<Fault> faults = join(sourceFaults(), targetFaults());
        faults.add(f("src nothing", c -> c.src = source.asSlice(4, 0)));
        faults.add(f("dst nothing", c -> c.dst = target.asSlice(4, 0)));
        faults.add(f("src closed nothing", c -> c.src = closed.asSlice(0, 0)));
        faults.add(f("dst foreign nothing", c -> c.dst = foreign.asSlice(0, 0)));
        sweep("mismatch", c -> c.src.mismatch(c.dst), faults);

        List<Fault> ranges = join(sourceFaults(), targetFaults());
        for (long bound : new long[] {-1, 0, 4, 8, 17, Long.MAX_VALUE, Long.MIN_VALUE}) {
            ranges.add(f("at " + bound, c -> c.at = bound));
            ranges.add(f("end " + bound, c -> c.end = bound));
            ranges.add(f("into " + bound, c -> c.into = bound));
            ranges.add(f("intoEnd " + bound, c -> c.intoEnd = bound));
        }
        sweep("mismatch ranges", c -> MemorySegment.mismatch(c.src, c.at, c.end, c.dst, c.into, c.intoEnd), ranges);
    }

    /** A segment for {@code toArray}, put together from the faults' choices. */
    static class Shape {
        MemorySegment of = source;
        long start = 0;
        long length = 8;
        boolean large;
    }

    static void toArray() {
        record Bend(String name, Consumer<Shape> apply) {}
        List<Bend> bends = List.of(
                new Bend("closed", s -> s.of = closed),
                new Bend("foreign", s -> s.of = foreign),
                new Bend("foreign closed", s -> s.of = foreignClosed),
                new Bend("read-only", s -> s.of = source.asReadOnly()),
                new Bend("start 1", s -> s.start = 1),
                new Bend("start 2", s -> s.start = 2),
                new Bend("length 0", s -> s.length = 0),
                new Bend("length 7", s -> s.length = 7),
                new Bend("large", s -> s.large = true));
        ValueLayout[] layouts = {
            JAVA_BYTE, JAVA_SHORT, JAVA_CHAR, JAVA_INT, JAVA_FLOAT, JAVA_LONG, JAVA_DOUBLE,
            JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN), JAVA_LONG.withOrder(ByteOrder.BIG_ENDIAN),
            JAVA_SHORT_UNALIGNED, JAVA_INT.withByteAlignment(8), JAVA_BYTE.withByteAlignment(2),
            null,
        };
        for (ValueLayout layout : layouts) {
            for (int i = -1; i < bends.size(); i++) {
                for (int j = i + 1; j <= bends.size(); j++) {
                    Shape shape = new Shape();
                    String label = "toArray " + (layout == null ? "null" : layout.toString());
                    for (int k : new int[] {i, j}) {
                        if (k >= 0 && k < bends.size()) {
                            bends.get(k).apply().accept(shape);
                            label += " [" + bends.get(k).name() + "]";
                        }
                    }
                    System.out.println(label + " " + toArray(shape, layout));
                }
            }
        }
    }

    static String toArray(Shape shape, ValueLayout layout) {
        for (int i = 0; i < SIZE; i++) {
            source.set(JAVA_BYTE, i, (byte) (0x10 + i));
        }
        try {
            // A large segment is only ever refused for its size, so nothing reads it.
            MemorySegment segment = shape.large
                    ? MemorySegment.ofAddress(1).reinterpret((1L << 35) + shape.length + shape.start)
                    : shape.of.asSlice(shape.start, shape.length);
            return "= " + switch (layout) {
                case ValueLayout.OfByte l -> Arrays.toString(segment.toArray(l));
                case ValueLayout.OfShort l -> Arrays.toString(segment.toArray(l));
                case ValueLayout.OfChar l -> Arrays.toString((chars(segment.toArray(l))));
                case ValueLayout.OfInt l -> Arrays.toString(segment.toArray(l));
                case ValueLayout.OfFloat l -> Arrays.toString(segment.toArray(l));
                case ValueLayout.OfLong l -> Arrays.toString(segment.toArray(l));
                case ValueLayout.OfDouble l -> Arrays.toString(segment.toArray(l));
                case null -> Arrays.toString(segment.toArray((ValueLayout.OfInt) null));
                default -> "no toArray";
            };
        } catch (NullPointerException e) {
            return "! NullPointerException";
        } catch (RuntimeException e) {
            return "! " + e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static int[] chars(char[] chars) {
        int[] codes = new int[chars.length];
        for (int i = 0; i < chars.length; i++) {
            codes[i] = chars[i];
        }
        return codes;
    }

    public static void main(String[] args) throws InterruptedException {
        Arena arena = Arena.ofConfined();
        source = arena.allocate(SIZE, 8);
        target = arena.allocate(SIZE, 8);
        Arena gone = Arena.ofConfined();
        closed = gone.allocate(SIZE, 8);
        gone.close();
        Thread other = new Thread(() -> {
            // Nothing can close this arena once its thread has ended, so it owns no memory.
            foreign = Arena.global().allocate(SIZE, 8).reinterpret(Arena.ofConfined(), null);
            Arena over = Arena.ofConfined();
            foreignClosed = over.allocate(SIZE, 8);
            over.close();
        });
        other.start();
        other.join();

        bytes();
        elements();
        toArrayCopy();
        fromArrayCopy();
        fill();
        copyFrom();
        mismatch();
        toArray();
        arena.close();
    }
}
