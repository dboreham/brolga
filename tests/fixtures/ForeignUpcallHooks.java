import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

// C calls Java back while the program shuts down. Another hook is ready all the while, and prints
// nothing, since a JVM runs the two at once.
public class ForeignUpcallHooks {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());
    static final FunctionDescriptor UNARY = FunctionDescriptor.of(JAVA_LONG, JAVA_LONG);

    record Item(int key, String name) {}

    static MethodHandle down(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIB.find(name).orElseThrow(), descriptor);
    }

    static long apply(Arena arena, String name, long value) {
        try {
            MethodHandle target = MethodHandles.lookup()
                    .findStatic(ForeignUpcallHooks.class, name, MethodType.methodType(long.class, long.class));
            return (long) down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG))
                    .invokeExact(LINKER.upcallStub(target, UNARY, arena), value);
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static long twice(long x) {
        return 2 * x;
    }

    static long slow(long x) {
        Item kept = new Item((int) x, "kept");
        // Longer than a time slice, in Java that polls.
        long end = System.nanoTime() + 40_000_000;
        long turns = 0;
        while (System.nanoTime() < end) {
            turns += new Item(1, "turn").key();
        }
        try {
            Thread.sleep(20);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        Thread.yield();
        System.gc();
        try (Arena arena = Arena.ofConfined()) {
            long nested = apply(arena, "twice", x);
            System.out.println("in the hook's callback: " + kept + " " + nested + " " + (turns > 0));
        }
        return x + 1;
    }

    public static void main(String[] args) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            Item own = new Item(8, "hook");
            try (Arena arena = Arena.ofConfined()) {
                System.out.println("returned " + apply(arena, "slow", 5));
            }
            System.out.println(own);
        }));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }));
        try (Arena arena = Arena.ofConfined()) {
            System.out.println("main " + apply(arena, "twice", 21));
        }
    }
}
