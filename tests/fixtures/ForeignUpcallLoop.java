import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import static java.lang.foreign.ValueLayout.*;

// Loops of calls to a C function that calls back into Java, which may close an arena, write a
// field or give a field another handle. The next call sees what the callback did.
public class ForeignUpcallLoop {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIBRARY =
            SymbolLookup.libraryLookup(System.getenv("FOREIGN_LIB"), Arena.global());
    static final SymbolLookup CALLING =
            SymbolLookup.libraryLookup(System.getenv("UPCALL_LIB"), Arena.global());

    static final MethodHandle RUN = handle(CALLING, "run", FunctionDescriptor.ofVoid(ADDRESS));
    static final MethodHandle BUMP = handle(LIBRARY, "bump", FunctionDescriptor.ofVoid(ADDRESS));
    static final MethodHandle ADD =
            handle(LIBRARY, "add_to", FunctionDescriptor.ofVoid(JAVA_INT, ADDRESS));
    static final MethodHandle INT_OF =
            handle(LIBRARY, "see_int", FunctionDescriptor.of(JAVA_LONG, JAVA_INT));
    static final MethodHandle NARROW =
            handle(LIBRARY, "narrow", FunctionDescriptor.of(JAVA_LONG, JAVA_INT));
    static final MethodHandle LONG_OF =
            handle(LIBRARY, "whole", FunctionDescriptor.of(JAVA_LONG, JAVA_LONG));

    static Arena closing;
    static MethodHandle kept;
    static MethodHandle field = INT_OF;
    static int at;
    static int callbacks;

    static MethodHandle handle(SymbolLookup library, String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(library.findOrThrow(name), descriptor);
    }

    static void report(String name, Throwable e) {
        System.out.println(name + " ! " + e.getClass().getName() + ": "
                + (e instanceof NullPointerException ? "" : e.getMessage()));
    }

    static void callback() {
        callbacks++;
        if (callbacks != at) {
            return;
        }
        if (closing != null) {
            try {
                closing.close();
                System.out.println("closed in callback " + callbacks);
            } catch (IllegalStateException e) {
                report("callback", e);
            }
        }
        field = kept;
    }

    static void arm(Arena arena, MethodHandle next, int when) {
        closing = arena;
        kept = next;
        at = when;
        callbacks = 0;
    }

    // The loops stand in methods of their own, without a handler, so that their checks are
    // inlined. This counts the passes that got as far as the callback.
    static int done;

    static void bumpThenRun(MemorySegment cell, MemorySegment stub) throws Throwable {
        for (int i = 0; i < 10; i++) {
            BUMP.invokeExact(cell);
            done++;
            RUN.invokeExact(stub);
        }
    }

    static void sumThenRun(MemorySegment cell, MemorySegment stub) throws Throwable {
        for (int i = 0; i < 10; i++) {
            ADD.invokeExact(i, cell);
            done++;
            RUN.invokeExact(stub);
        }
    }

    static void runOnly(MemorySegment stub) throws Throwable {
        for (int i = 0; i < 5; i++) {
            RUN.invokeExact(stub);
        }
    }

    static void fieldThenRun(MemorySegment stub, long[] results) throws Throwable {
        for (int i = 0; i < results.length; i++) {
            results[i] = (long) field.invokeExact(-i);
            done++;
            RUN.invokeExact(stub);
        }
    }

    static void countThenRun(MethodHandle count, MemorySegment stub) throws Throwable {
        for (int i = 0; i < 10; i++) {
            count.invokeExact();
            done++;
            RUN.invokeExact(stub);
        }
    }

    // The callback closes the arena of a segment that only the call after it passes.
    static void closesAnother(Arena arena, MemorySegment stub, boolean first) throws Throwable {
        MemorySegment cell = arena.allocate(JAVA_INT);
        arm(arena, INT_OF, 3);
        done = 0;
        try {
            if (first) {
                bumpThenRun(cell, stub);
            } else {
                sumThenRun(cell, stub);
            }
        } catch (IllegalStateException e) {
            report("closes another", e);
        }
        System.out.println("closes another made " + done);
    }

    // The callback tries to close the arena of the stub that the call passes, which it cannot.
    static void closesOwn() throws Throwable {
        Arena arena = Arena.ofShared();
        MemorySegment stub = LINKER.upcallStub(callbackHandle(), FunctionDescriptor.ofVoid(), arena);
        arm(arena, INT_OF, 3);
        runOnly(stub);
        arena.close();
        System.out.println("closes own made " + callbacks);
    }

    // The callback gives a field another handle, and the next call takes that one.
    static void reassigns(MemorySegment stub, MethodHandle next) throws Throwable {
        arm(null, next, 3);
        field = INT_OF;
        long[] results = new long[6];
        done = 0;
        try {
            fieldThenRun(stub, results);
        } catch (RuntimeException e) {
            report("reassigns", e);
        }
        System.out.println("reassigns made " + done + " " + Arrays.toString(results));
    }

    static void boundRun(MethodHandle bound, MemorySegment stub) throws Throwable {
        for (int i = 0; i < 5; i++) {
            bound.invokeExact(stub);
            done++;
        }
    }

    // The callback tries to close the arena of the library whose function the handle was bound
    // to, which it cannot while the call to that function runs.
    static void closesBound(MemorySegment stub) throws Throwable {
        Arena arena = Arena.ofShared();
        SymbolLookup library = SymbolLookup.libraryLookup(System.getenv("UPCALL_LIB"), arena);
        MethodHandle bound = LINKER.downcallHandle(FunctionDescriptor.ofVoid(ADDRESS))
                .bindTo(library.findOrThrow("run"));
        arm(arena, INT_OF, 3);
        done = 0;
        boundRun(bound, stub);
        arena.close();
        System.out.println("closes bound made " + done);
        try {
            boundRun(bound, stub);
        } catch (IllegalStateException e) {
            report("bound after close", e);
        }
    }

    // The callback closes the arena of the library that holds the function each pass calls.
    static void closesLibrary(MemorySegment stub) throws Throwable {
        Arena arena = Arena.ofConfined();
        SymbolLookup library = SymbolLookup.libraryLookup(System.getenv("FOREIGN_LIB"), arena);
        MethodHandle count = handle(library, "count", FunctionDescriptor.ofVoid());
        arm(arena, INT_OF, 3);
        done = 0;
        try {
            countThenRun(count, stub);
        } catch (IllegalStateException e) {
            report("closes library", e);
        }
        System.out.println("closes library made " + done);
    }

    static MethodHandle callbackHandle() throws Exception {
        return MethodHandles.lookup().findStatic(
                ForeignUpcallLoop.class, "callback", MethodType.methodType(void.class));
    }

    public static void main(String[] args) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment stub =
                    LINKER.upcallStub(callbackHandle(), FunctionDescriptor.ofVoid(), arena);
            for (boolean first : new boolean[] {true, false}) {
                closesAnother(Arena.ofConfined(), stub, first);
                closesAnother(Arena.ofShared(), stub, first);
            }
            closesOwn();
            reassigns(stub, NARROW);
            reassigns(stub, LONG_OF);
            reassigns(stub, null);
            closesLibrary(stub);
            closesBound(stub);
        }
    }
}
