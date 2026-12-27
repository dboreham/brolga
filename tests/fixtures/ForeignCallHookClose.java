import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import static java.lang.foreign.ValueLayout.*;

// A stop signal arrives during a loop of calls, and its hook closes the shared arena the loop
// passes. A later call of the same loop throws.
public class ForeignCallHookClose {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIBRARY =
            SymbolLookup.libraryLookup(System.getenv("FOREIGN_LIB"), Arena.global());
    static final MethodHandle STOP = LINKER.downcallHandle(
            LIBRARY.findOrThrow("ask_to_stop"), FunctionDescriptor.ofVoid());
    static final MethodHandle BUMP = LINKER.downcallHandle(
            LIBRARY.findOrThrow("bump"), FunctionDescriptor.ofVoid(ADDRESS));

    static volatile boolean seen;

    static void loop(MemorySegment cell) throws Throwable {
        for (int i = 0; ; i++) {
            BUMP.invokeExact(cell);
            if (i == 1000) {
                STOP.invokeExact();
            }
        }
    }

    public static void main(String[] args) throws Throwable {
        Arena arena = Arena.ofShared();
        MemorySegment cell = arena.allocate(JAVA_INT);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            // A JVM refuses while a call uses the arena.
            while (true) {
                try {
                    arena.close();
                    break;
                } catch (IllegalStateException e) {
                    Thread.onSpinWait();
                }
            }
            while (!seen) {
                try {
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            System.out.println("hook done");
        }));
        try {
            loop(cell);
        } catch (IllegalStateException e) {
            System.out.println("loop ! " + e.getMessage());
        }
        seen = true;
    }
}
