import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** A handle bound to its function by bindTo, in a program whose C calls run Java callbacks. */
public class ForeignBoundCallback {
    static final Linker LINKER = Linker.nativeLinker();
    static Arena closing;
    static int callbacks;

    static void callback() {
        callbacks++;
        if (closing != null) {
            try {
                closing.close();
                System.out.println("closed");
            } catch (IllegalStateException e) {
                System.out.println("callback: " + e.getMessage());
            }
        }
    }

    static void run(String name, MethodHandle bound, MemorySegment stub) throws Throwable {
        try {
            bound.invokeExact(stub);
            System.out.println(name + ": " + callbacks);
        } catch (IllegalStateException e) {
            System.out.println(name + ": " + e.getMessage());
        } catch (NullPointerException e) {
            System.out.println(name + ": NullPointerException");
        }
    }

    public static void main(String[] args) throws Throwable {
        MethodHandle target = MethodHandles.lookup()
                .findStatic(ForeignBoundCallback.class, "callback", MethodType.methodType(void.class));
        MethodHandle unbound = LINKER.downcallHandle(FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment stub = LINKER.upcallStub(target, FunctionDescriptor.ofVoid(), arena);
            Arena library = Arena.ofShared();
            MemorySegment function =
                    SymbolLookup.libraryLookup(System.getenv("UPCALL_LIB"), library).findOrThrow("run");
            MethodHandle bound = unbound.bindTo(function);
            run("open", bound, stub);
            // The library stays loaded while a call to its function runs.
            closing = library;
            run("closing", bound, stub);
            closing = null;
            library.close();
            run("after close", bound, stub);
            run("null function", unbound.bindTo(null), stub);
        }
    }
}
