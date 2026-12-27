import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.Arrays;
import static java.lang.foreign.ValueLayout.*;

// Loops of calls to C, in a program without callbacks, where the compiler checks once what a call
// cannot change. Each check still throws at the call it belongs to, after the calls before it.
public class ForeignCallLoop {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIBRARY =
            SymbolLookup.libraryLookup(System.getenv("FOREIGN_LIB"), Arena.global());

    static final MethodHandle BUMP = handle("bump", FunctionDescriptor.ofVoid(ADDRESS));
    static final MethodHandle ADDRESS_OF =
            handle("address_of", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
    static final MethodHandle COUNT = handle("count", FunctionDescriptor.ofVoid());
    static final MethodHandle COUNTER = handle("counter", FunctionDescriptor.of(JAVA_LONG));
    static final MethodHandle INT_OF =
            handle("see_int", FunctionDescriptor.of(JAVA_LONG, JAVA_INT));
    static final MethodHandle LONG_OF =
            handle("whole", FunctionDescriptor.of(JAVA_LONG, JAVA_LONG));
    static final MethodHandle NONE = null;

    static MethodHandle kept = COUNT;

    MethodHandle held;

    static MethodHandle handle(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIBRARY.findOrThrow(name), descriptor);
    }

    // The number of the calls C has counted, this one among them.
    static long counted() throws Throwable {
        return (long) COUNTER.invokeExact();
    }

    static void report(String name, Throwable e) {
        System.out.println(name + " ! " + e.getClass().getName() + ": "
                + (e instanceof NullPointerException ? "" : e.getMessage()));
    }

    static int done;

    // The loop closes its own arena, then calls once more. It has no handler, so that its checks
    // are inlined.
    static void closesAt(Arena arena, MemorySegment cell, int calls, int closeAt, MemorySegment tally)
            throws Throwable {
        for (int i = 0; i < calls; i++) {
            if (i == closeAt) {
                tally.set(JAVA_INT, 0, cell.get(JAVA_INT, 0));
                arena.close();
            }
            BUMP.invokeExact(cell);
            done++;
        }
    }

    static void closesItself(Arena arena, int calls, int closeAt, MemorySegment tally) throws Throwable {
        MemorySegment cell = arena.allocate(JAVA_INT);
        done = 0;
        try {
            closesAt(arena, cell, calls, closeAt, tally);
        } catch (IllegalStateException e) {
            report("closed", e);
        }
        System.out.println("calls " + done + ", cell " + tally.get(JAVA_INT, 0));
    }

    // The same without a handler, so that the exception leaves the loop's method.
    static void unguarded(Arena arena, MemorySegment cell, int calls) throws Throwable {
        for (int i = 0; i < calls; i++) {
            BUMP.invokeExact(cell);
            if (i == 2) {
                arena.close();
            }
        }
    }

    static long addresses(MemorySegment cell, int calls) throws Throwable {
        long sum = 0;
        for (int i = 0; i < calls; i++) {
            sum += (long) ADDRESS_OF.invokeExact(cell);
        }
        return sum;
    }

    static void nullHandle(MethodHandle handle, int calls) throws Throwable {
        for (int i = 0; i < calls; i++) {
            handle.invokeExact();
        }
    }

    static void staticNull(int calls) throws Throwable {
        for (int i = 0; i < calls; i++) {
            NONE.invokeExact();
        }
    }

    // The fourth call has no handle.
    static void handleGoes(int calls) throws Throwable {
        MethodHandle handle = COUNT;
        for (int i = 0; i < calls; i++) {
            handle.invokeExact();
            if (i == 2) {
                handle = null;
            }
        }
    }

    // The loop stores the handle it calls: another function, then another type.
    static void reassigns(int calls) throws Throwable {
        ForeignCallLoop box = new ForeignCallLoop();
        MethodHandle narrow = handle("narrow", FunctionDescriptor.of(JAVA_LONG, JAVA_INT));
        box.held = INT_OF;
        long[] results = new long[calls];
        try {
            stores(box, narrow, results);
        } finally {
            System.out.println("results " + Arrays.toString(results));
        }
    }

    static void stores(ForeignCallLoop box, MethodHandle narrow, long[] results) throws Throwable {
        for (int i = 0; i < results.length; i++) {
            results[i] = (long) box.held.invokeExact(-i);
            if (i == 1) {
                box.held = narrow;
            }
            if (i == 3) {
                box.held = COUNT;
            }
        }
    }

    // The loop closes the arena of the library that holds the function it calls.
    static void closesLibrary(int calls) throws Throwable {
        Arena arena = Arena.ofShared();
        SymbolLookup library = SymbolLookup.libraryLookup(System.getenv("FOREIGN_LIB"), arena);
        MethodHandle count = library.find("count")
                .map(symbol -> LINKER.downcallHandle(symbol, FunctionDescriptor.ofVoid()))
                .orElseThrow();
        for (int i = 0; i < calls; i++) {
            count.invokeExact();
            if (i == 2) {
                arena.close();
            }
        }
    }

    // A handle that takes its function as an argument, which is null or closed at the fourth call.
    static void passed(MethodHandle any, MemorySegment good, MemorySegment bad) throws Throwable {
        for (int i = 0; i < 10; i++) {
            any.invokeExact(i < 3 ? good : bad);
        }
    }

    static void staticField(int calls) throws Throwable {
        for (int i = 0; i < calls; i++) {
            kept.invokeExact();
            if (i == 2) {
                kept = BUMP;
            }
        }
    }

    // The fourth call passes a segment that may not be passed.
    static void fourth(MemorySegment good, MemorySegment bad) throws Throwable {
        for (int i = 0; i < 10; i++) {
            BUMP.invokeExact(i < 3 ? good : bad);
        }
    }

    interface Loop {
        void run() throws Throwable;
    }

    // The calls C made while `loop` ran, and what ended it.
    static void run(String name, Loop loop) throws Throwable {
        long before = counted();
        try {
            loop.run();
            System.out.println(name + " ran");
        } catch (RuntimeException e) {
            report(name, e);
        }
        System.out.println(name + " made " + (counted() - before - 1));
    }

    public static void main(String[] args) throws Throwable {
        Arena global = Arena.global();
        MemorySegment tally = global.allocate(JAVA_INT);
        for (int closeAt : new int[] {0, 1, 500, 999}) {
            closesItself(Arena.ofConfined(), 1000, closeAt, tally);
            closesItself(Arena.ofShared(), 1000, closeAt, tally);
        }
        for (Arena arena : new Arena[] {Arena.ofConfined(), Arena.ofShared()}) {
            MemorySegment cell = arena.allocate(JAVA_INT);
            MemorySegment seen = cell.reinterpret(global, null);
            try {
                unguarded(arena, cell, 10);
            } catch (IllegalStateException e) {
                report("unguarded", e);
            }
            System.out.println("cell " + seen.byteSize());
            // Nothing is checked in a loop that makes no call.
            System.out.println("no calls " + addresses(cell, 0));
            run("none of a closed arena", () -> fourth(cell, cell));
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cell = arena.allocate(JAVA_INT);
            System.out.println("addresses " + (addresses(cell, 1000) == cell.address() * 1000));
            MemorySegment bad = MemorySegment.ofAddress(16).asSlice(0, 0);
            Arena other = Arena.ofConfined();
            MemorySegment gone = other.allocate(JAVA_INT);
            other.close();
            run("fourth is closed", () -> fourth(cell, gone));
            run("fourth is null", () -> fourth(cell, null));
            System.out.println("cell " + cell.get(JAVA_INT, 0) + " " + bad.address());
        }
        run("null handle", () -> nullHandle(null, 5));
        run("null handle, no calls", () -> nullHandle(null, 0));
        run("static null", () -> staticNull(5));
        run("handle goes", () -> handleGoes(10));
        run("reassigns", () -> reassigns(5));
        run("static field", () -> staticField(10));
        run("closes library", () -> closesLibrary(10));
        MethodHandle any = LINKER.downcallHandle(FunctionDescriptor.ofVoid());
        MemorySegment count = LIBRARY.findOrThrow("count");
        run("passed null", () -> passed(any, count, MemorySegment.NULL));
        run("passed no segment", () -> passed(any, count, null));
        Arena closed = Arena.ofConfined();
        SymbolLookup library = SymbolLookup.libraryLookup(System.getenv("FOREIGN_LIB"), closed);
        MemorySegment stale = library.findOrThrow("count");
        closed.close();
        run("passed closed", () -> passed(any, count, stale));
    }
}
