import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/** Calls to C and callbacks from it, with a collection and a stack trace inside a callback. */
public class Calls {
    static final Linker LINKER = Linker.nativeLinker();
    static MethodHandle nest;
    static MemorySegment stepStub;
    static List<int[]> kept = new ArrayList<>();
    static int counted;

    static long count(long i) {
        counted++;
        // Garbage, so a collection runs while C is on the stack.
        kept.add(new int[1000]);
        if (kept.size() > 50) {
            kept.clear();
            System.gc();
        }
        return i * 3;
    }

    static double mixed(long a, double b, long c, double d, long e, double f, long g) {
        return a + b * 2 + c * 3 + d * 4 + e * 5 + f * 6 + g * 7;
    }

    static long step(long depth) {
        if (depth == 1) {
            int mine = 0;
            for (StackTraceElement frame : new Throwable().getStackTrace()) {
                if (frame.getMethodName().equals("step")) {
                    mine++;
                }
            }
            System.out.println("frames of step in the trace: " + mine);
            System.gc();
        }
        try {
            return (long) nest.invokeExact(stepStub, depth - 1) * 2;
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        try (Arena arena = Arena.ofConfined()) {
            MethodHandle strlen = LINKER.downcallHandle(
                    LINKER.defaultLookup().findOrThrow("strlen"), FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            System.out.println("strlen: " + (long) strlen.invokeExact(arena.allocateFrom("twelve bytes")));

            SymbolLookup probe = SymbolLookup.libraryLookup(Path.of(args[0]), arena);
            FunctionDescriptor seven = FunctionDescriptor.of(JAVA_DOUBLE, JAVA_LONG, JAVA_DOUBLE, JAVA_LONG,
                    JAVA_DOUBLE, JAVA_LONG, JAVA_DOUBLE, JAVA_LONG);
            MethodHandle mix = LINKER.downcallHandle(probe.findOrThrow("mix"), seven);
            System.out.println("mix: " + (double) mix.invokeExact(1L, 2.5, 3L, 4.5, 5L, 6.5, 7L));

            MethodHandle pass = LINKER.downcallHandle(probe.findOrThrow("pass"),
                    FunctionDescriptor.of(JAVA_DOUBLE, ADDRESS));
            MemorySegment mixedStub = LINKER.upcallStub(
                    lookup.findStatic(Calls.class, "mixed", MethodType.methodType(double.class, long.class,
                            double.class, long.class, double.class, long.class, double.class, long.class)),
                    seven, arena);
            System.out.println("pass: " + (double) pass.invokeExact(mixedStub));

            MethodHandle each = LINKER.downcallHandle(probe.findOrThrow("each"),
                    FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
            MemorySegment countStub = LINKER.upcallStub(
                    lookup.findStatic(Calls.class, "count", MethodType.methodType(long.class, long.class)),
                    FunctionDescriptor.of(JAVA_LONG, JAVA_LONG), arena);
            System.out.println("each: " + (long) each.invokeExact(countStub, 2000L) + ", counted: " + counted);

            nest = LINKER.downcallHandle(probe.findOrThrow("nest"),
                    FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
            stepStub = LINKER.upcallStub(
                    lookup.findStatic(Calls.class, "step", MethodType.methodType(long.class, long.class)),
                    FunctionDescriptor.of(JAVA_LONG, JAVA_LONG), arena);
            System.out.println("nest: " + (long) nest.invokeExact(stepStub, 6L));
        }
    }
}
