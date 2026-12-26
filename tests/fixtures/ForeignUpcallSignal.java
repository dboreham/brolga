import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

// A stop signal arrives in a callback, which then opens files, reads, prints, and writes to a
// terminal. The signal waits for C to return, and nothing in the callback may wait for the
// signal.
public class ForeignUpcallSignal {
    static final Linker LINKER = Linker.nativeLinker();

    static void stopAndRead() {
        try {
            int raised = (int) LINKER.downcallHandle(LINKER.defaultLookup().find("raise").orElseThrow(),
                    FunctionDescriptor.of(JAVA_INT, JAVA_INT)).invokeExact(15);
            try (FileInputStream in = new FileInputStream("/dev/null")) {
                System.out.println("raised " + raised + ", read " + in.read());
            }
            try (FileOutputStream terminal = new FileOutputStream("/dev/ptmx")) {
                terminal.write(new byte[100]);
            }
            System.out.println("wrote");
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws Throwable {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup library = SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), arena);
            MethodHandle target = MethodHandles.lookup().findStatic(ForeignUpcallSignal.class, "stopAndRead",
                    MethodType.methodType(void.class));
            LINKER.downcallHandle(library.find("run").orElseThrow(), FunctionDescriptor.ofVoid(ADDRESS))
                    .invokeExact(LINKER.upcallStub(target, FunctionDescriptor.ofVoid(), arena));
        }
        Thread.sleep(60_000);
        System.out.println("not reached");
    }
}
