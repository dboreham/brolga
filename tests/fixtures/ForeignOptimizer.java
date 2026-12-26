import java.lang.foreign.*;
import static java.lang.foreign.ValueLayout.*;

// What the optimizer must not assume about native memory. A store through one segment changes what
// every segment over the same bytes reads, and a lifetime can end in the middle of a loop.
public class ForeignOptimizer {
    static int[] array = new int[4];
    static int field;
    static Arena closing;

    public static void main(String[] args) throws Exception {
        aliases();
        counter();
        besideHeap();
        closeInLoop();
        closeWithOnlyACallBetween();
        closeByThread();
    }

    // Each loop stands in a method with no handler, where the accesses are taken into the loop.
    static void aliases() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment whole = arena.allocate(64, 8);
            MemorySegment slice = whole.asSlice(8);
            MemorySegment raw = MemorySegment.NULL.reinterpret(Long.MAX_VALUE);
            System.out.println("aliases " + mix(whole, slice, raw, whole.address() + 8));
        }
    }

    static long mix(MemorySegment whole, MemorySegment slice, MemorySegment raw, long at) {
        long sum = 0;
        for (int i = 0; i < 1000; i++) {
            sum += whole.get(JAVA_INT, 8);
            slice.set(JAVA_INT, 0, i);
            sum += whole.get(JAVA_INT, 8);
            raw.set(JAVA_INT, at, i * 3);
            sum += whole.get(JAVA_INT, 8) + slice.get(JAVA_INT, 0);
            // The same bytes under another type.
            whole.set(JAVA_SHORT, 8, (short) 7);
            sum += slice.get(JAVA_INT, 0);
        }
        return sum;
    }

    static void counter() {
        try (Arena arena = Arena.ofShared()) {
            MemorySegment a = arena.allocate(JAVA_LONG);
            countUp(a, a.asSlice(0));
            System.out.println("counter " + a.get(JAVA_LONG, 0));
        }
    }

    static void countUp(MemorySegment a, MemorySegment b) {
        while (a.get(JAVA_LONG, 0) < 100_000) {
            b.set(JAVA_LONG, 0, b.get(JAVA_LONG, 0) + 1);
        }
    }

    static void besideHeap() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment s = arena.allocate(JAVA_INT, 4);
            long sum = 0;
            for (int i = 0; i < 1000; i++) {
                array[1] = i;
                field = i;
                s.setAtIndex(JAVA_INT, 1, i + 1);
                sum += array[1] + field + s.getAtIndex(JAVA_INT, 1);
                array[1] = i + 2;
                sum += s.getAtIndex(JAVA_INT, 1) + array[1];
            }
            System.out.println("beside heap " + sum);
        }
    }

    static void closeInLoop() {
        Arena arena = Arena.ofConfined();
        MemorySegment s = arena.allocate(JAVA_INT, 100);
        closing = arena;
        int read = 0;
        try {
            for (int i = 0; i < 100; i++) {
                s.setAtIndex(JAVA_INT, i, i);
                read += s.getAtIndex(JAVA_INT, i);
                if (i == 40) {
                    closing.close();
                }
            }
        } catch (IllegalStateException e) {
            System.out.println("closed in the loop after " + read + ": " + e.getMessage());
        }
        // A loop with no call in it, over a segment that is closed already.
        try {
            for (int i = 0; i < 100; i++) {
                read += s.getAtIndex(JAVA_INT, i);
            }
        } catch (IllegalStateException e) {
            System.out.println("closed before the loop " + read + ": " + e.getMessage());
        }
    }

    static void shut(Arena arena) {
        arena.close();
    }

    // The loop reads no static and writes no field, so only the call keeps the loads inside it.
    static void closeWithOnlyACallBetween() {
        Arena arena = Arena.ofConfined();
        MemorySegment s = arena.allocate(400, 4);
        int[] read = new int[1];
        try {
            readUntilShut(arena, s, JAVA_INT, read);
        } catch (IllegalStateException e) {
            System.out.println("closed by a call after " + read[0] + ": " + e.getMessage());
        }
    }

    static void readUntilShut(Arena arena, MemorySegment s, ValueLayout.OfInt layout, int[] read) {
        for (int i = 0; i < 100; i++) {
            s.setAtIndex(layout, i, i);
            read[0] += s.getAtIndex(layout, i);
            if (i == 40) {
                shut(arena);
            }
        }
    }

    static void closeByThread() throws InterruptedException {
        Arena arena = Arena.ofShared();
        MemorySegment s = arena.allocate(JAVA_INT);
        s.set(JAVA_INT, 0, 1);
        Thread other = new Thread(arena::close);
        long read = 0;
        try {
            for (int i = 0; ; i++) {
                read += s.get(JAVA_INT, 0);
                if (i == 10) {
                    other.start();
                    other.join();
                }
            }
        } catch (IllegalStateException e) {
            System.out.println("closed by a thread after " + read + ": " + e.getMessage());
        }
    }
}
