import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

// What a call to C may change and that it always runs.
public class ForeignCallOptimizer {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_LIB")), Arena.global());

    static MethodHandle handle(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIB.findOrThrow(name), descriptor);
    }

    static final MethodHandle BUMP = handle("bump", FunctionDescriptor.ofVoid(ADDRESS));
    static final MethodHandle COUNT = handle("count", FunctionDescriptor.ofVoid());
    static final MethodHandle COUNTER = handle("counter", FunctionDescriptor.of(JAVA_LONG));
    static final MethodHandle EMPTY = handle("empty", FunctionDescriptor.ofVoid());

    static int field;

    /** C writes the cell that was just stored to and is read right after. */
    static long written(MemorySegment cell, int rounds) throws Throwable {
        long sum = 0;
        for (int i = 0; i < rounds; i++) {
            cell.set(JAVA_INT, 0, i);
            int before = cell.get(JAVA_INT, 0);
            BUMP.invokeExact(cell);
            sum = sum * 31 + cell.get(JAVA_INT, 0) * 1000L + before;
        }
        return sum;
    }

    /** Nothing uses these calls' results, and each of them still counts. */
    static long unused(int rounds) throws Throwable {
        long before = (long) COUNTER.invokeExact();
        for (int i = 0; i < rounds; i++) {
            long ignored = (long) COUNTER.invokeExact();
            COUNT.invokeExact();
        }
        return (long) COUNTER.invokeExact() - before;
    }

    /** The same function with the same arguments gives another value each time. */
    static long twice() throws Throwable {
        long first = (long) COUNTER.invokeExact();
        long second = (long) COUNTER.invokeExact();
        return second - first;
    }

    /** A field stored before a call and read after it. */
    static int fields(int rounds) throws Throwable {
        int sum = 0;
        for (int i = 0; i < rounds; i++) {
            field = i;
            EMPTY.invokeExact();
            sum += field;
        }
        return sum;
    }

    static class Counts {
        static final long FIRST;
        static {
            try {
                COUNT.invokeExact();
                FIRST = (long) COUNTER.invokeExact();
            } catch (Throwable e) {
                throw new AssertionError(e);
            }
        }
        static void touch() {}
    }

    public static void main(String[] args) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            System.out.println("written " + written(arena.allocate(JAVA_INT), 100));
        }
        System.out.println("unused " + unused(100));
        System.out.println("twice " + twice());
        System.out.println("fields " + fields(100));
        // The initializer calls C when the class is first used, which is after this line's calls.
        long before = (long) COUNTER.invokeExact();
        Counts.touch();
        System.out.println("initialized " + (Counts.FIRST - before));
        System.out.println("counter " + (long) COUNTER.invokeExact());
    }
}
