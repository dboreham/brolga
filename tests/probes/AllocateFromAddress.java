import java.lang.foreign.*;
import java.nio.ByteOrder;
import static java.lang.foreign.ValueLayout.*;

// What SegmentAllocator.allocateFrom(AddressLayout, MemorySegment) asks of an allocator, and what
// it throws, with allocateFrom(ValueLayout.OfInt, int) beside it. Run with
// "java tests/probes/AllocateFromAddress.java".
public class AllocateFromAddress {
    /** Writes down every call of an allocate method, and hands out what {@code give} makes. */
    static class Logging implements SegmentAllocator {
        final Arena arena = Arena.ofConfined();
        MemorySegment last;

        MemorySegment give(long size, long alignment) {
            return arena.allocate(size, alignment);
        }

        @Override
        public MemorySegment allocate(long size, long alignment) {
            System.out.println("    allocate(long " + size + ", long " + alignment + ")");
            return last = give(size, alignment);
        }

        @Override
        public MemorySegment allocate(long size) {
            System.out.println("    allocate(long " + size + ")");
            return SegmentAllocator.super.allocate(size);
        }

        @Override
        public MemorySegment allocate(MemoryLayout layout) {
            System.out.println("    allocate(MemoryLayout " + layout + ")");
            return SegmentAllocator.super.allocate(layout);
        }

        @Override
        public MemorySegment allocate(MemoryLayout layout, long count) {
            System.out.println("    allocate(MemoryLayout " + layout + ", long " + count + ")");
            return SegmentAllocator.super.allocate(layout, count);
        }
    }

    interface Call { MemorySegment run(Logging a); }

    static void t(String name, Logging a, Call call) {
        System.out.println(name);
        try {
            MemorySegment s = call.run(a);
            System.out.println("  returns the segment of allocate: " + (s == a.last)
                    + ", byteSize " + s.byteSize() + ", bytes " + bytes(s));
        } catch (Throwable e) {
            System.out.println("  throws " + e.getClass().getName() + ": " + e.getMessage());
            if (a.last != null && a.last.scope().isAlive() && a.last.isAccessibleBy(Thread.currentThread())) {
                System.out.println("  the allocated segment holds " + bytes(a.last));
            }
        }
    }

    static void t(String name, Call call) {
        t(name, new Logging(), call);
    }

    static String bytes(MemorySegment s) {
        StringBuilder out = new StringBuilder();
        for (long i = 0; i < Math.min(s.byteSize(), 24); i++) {
            out.append(String.format("%02x", s.get(JAVA_BYTE, i)));
        }
        return out.toString();
    }

    public static void main(String[] args) {
        MemorySegment value = MemorySegment.ofAddress(0x0102030405060708L);
        AddressLayout noLayout = null;
        MemorySegment noValue = null;
        MemorySegment heap = MemorySegment.ofArray(new byte[8]);
        Arena closed = Arena.ofConfined();
        MemorySegment stale = closed.allocate(8);
        long staleAddress = stale.address();
        closed.close();

        t("plain", a -> a.allocateFrom(ADDRESS, value));
        t("null layout", a -> a.allocateFrom(noLayout, value));
        t("null value", a -> a.allocateFrom(ADDRESS, noValue));
        t("both null", a -> a.allocateFrom(noLayout, noValue));
        t("heap value", a -> a.allocateFrom(ADDRESS, heap));
        t("heap value, null layout", a -> a.allocateFrom(noLayout, heap));
        Logging closedOk = new Logging();
        System.out.println("closed value");
        MemorySegment s = closedOk.allocateFrom(ADDRESS, stale);
        System.out.println("  holds the address: " + (s.get(ADDRESS, 0).address() == staleAddress));
        t("big endian, alignment 16",
                a -> a.allocateFrom(ADDRESS.withOrder(ByteOrder.BIG_ENDIAN).withByteAlignment(16), value));
        t("alignment 1", a -> a.allocateFrom(ADDRESS.withByteAlignment(1), value));
        t("target layout, value not aligned for it",
                a -> a.allocateFrom(ADDRESS.withTargetLayout(JAVA_LONG), MemorySegment.ofAddress(1)));

        t("allocate returns null", new Logging() {
            @Override MemorySegment give(long size, long alignment) { return null; }
        }, a -> a.allocateFrom(ADDRESS, value));
        t("allocate returns more", new Logging() {
            @Override MemorySegment give(long size, long alignment) { return arena.allocate(24, 8); }
        }, a -> a.allocateFrom(ADDRESS, value));
        t("allocate returns less", new Logging() {
            @Override MemorySegment give(long size, long alignment) { return arena.allocate(4, 8); }
        }, a -> a.allocateFrom(ADDRESS, value));
        t("allocate returns a misaligned segment", new Logging() {
            @Override MemorySegment give(long size, long alignment) { return arena.allocate(16, 16).asSlice(1, 8); }
        }, a -> a.allocateFrom(ADDRESS, value));
        t("allocate returns a read-only segment", new Logging() {
            @Override MemorySegment give(long size, long alignment) { return arena.allocate(8, 8).asReadOnly(); }
        }, a -> a.allocateFrom(ADDRESS, value));
        t("allocate returns a closed segment", new Logging() {
            @Override MemorySegment give(long size, long alignment) { return stale; }
        }, a -> a.allocateFrom(ADDRESS, value));
        t("allocate throws", new Logging() {
            @Override MemorySegment give(long size, long alignment) { throw new IllegalStateException("mine"); }
        }, a -> a.allocateFrom(ADDRESS, value));

        t("int: plain", a -> a.allocateFrom(JAVA_INT, 0x01020304));
        t("int: null layout", a -> a.allocateFrom((ValueLayout.OfInt) null, 1));
        t("int: big endian, alignment 16",
                a -> a.allocateFrom(JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN).withByteAlignment(16), 0x01020304));
    }
}
