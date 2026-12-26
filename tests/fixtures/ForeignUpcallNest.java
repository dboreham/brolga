import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

// A thousand callbacks, each inside the one before it, with a collection at the bottom. It runs
// on a thread that asks for the stack: a JVM's default one overflows first.
public class ForeignUpcallNest {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());

    static MethodHandle apply;
    static MemorySegment stub;

    record Item(long key) {}

    static long chain(long n) {
        if (n == 0) {
            System.gc();
            return 0;
        }
        Item own = new Item(n);
        try {
            long below = (long) apply.invokeExact(stub, n - 1);
            return below + own.key();
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws Throwable {
        apply = LINKER.downcallHandle(LIB.find("apply").orElseThrow(), FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
        MethodHandle target = MethodHandles.lookup()
                .findStatic(ForeignUpcallNest.class, "chain", MethodType.methodType(long.class, long.class));
        stub = LINKER.upcallStub(target, FunctionDescriptor.of(JAVA_LONG, JAVA_LONG), Arena.global());
        Thread thread = new Thread(null, () -> System.out.println("chain " + chain(1000)), "deep", 64L << 20);
        thread.start();
        thread.join();
    }
}
