import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;

/**
 * A callback that reads or writes while C moves a part, interrupts the call, or changes the
 * descriptor to one that doesn't block. Arguments: file, print or read, then the descriptor, the
 * kind in native/callback_io.c, and 1 for a socket or 0 for a pipe.
 */
public class ForeignUpcallPartialIo {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIBRARY =
            SymbolLookup.libraryLookup(Path.of(System.getenv("CALLBACK_IO_LIB")), Arena.global());
    static final MethodHandle RUN = handle("run", FunctionDescriptor.ofVoid(ADDRESS));
    static final MethodHandle PREPARE_WRITE =
            handle("prepare_write", FunctionDescriptor.ofVoid(JAVA_INT, JAVA_INT, JAVA_INT));
    static final MethodHandle FINISH_WRITE = handle("finish_write", FunctionDescriptor.of(JAVA_LONG));
    static final MethodHandle PREPARE_READ = handle("prepare_read", FunctionDescriptor.ofVoid(JAVA_INT));
    static final MethodHandle FINISH_READ = handle("finish_read", FunctionDescriptor.ofVoid());

    static String how;
    static int descriptor;
    static int kind;
    static int socket;

    static MethodHandle handle(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIBRARY.find(name).orElseThrow(), descriptor);
    }

    static String read() throws Throwable {
        PREPARE_READ.invokeExact(socket);
        String result;
        try {
            result = "read " + System.in.read();
        } catch (IOException e) {
            result = "refused";
        }
        FINISH_READ.invokeExact();
        return result;
    }

    static boolean refuses(byte[] bytes) {
        if (how.equals("print")) {
            PrintStream stream = descriptor == 1 ? System.out : System.err;
            stream.write(bytes, 0, bytes.length);
            return stream.checkError();
        }
        FileDescriptor to = switch (descriptor) {
            case 0 -> FileDescriptor.in;
            case 1 -> FileDescriptor.out;
            default -> FileDescriptor.err;
        };
        try {
            new FileOutputStream(to).write(bytes);
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    static String write() throws Throwable {
        byte[] bytes = new byte[20_000];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (i % 251);
        }
        PREPARE_WRITE.invokeExact(descriptor, kind, socket);
        boolean refused = refuses(bytes);
        long came = (long) FINISH_WRITE.invokeExact();
        String part = came == 4096 ? "4096" : came > 0 && came < bytes.length ? "a part" : "wrongly " + came;
        return (refused ? "refused after " : "accepted after ") + part;
    }

    static void callback() {
        try {
            // Printed after C has put the descriptor back.
            System.out.println(how.equals("read") ? read() : write());
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws Throwable {
        how = args[0];
        descriptor = Integer.parseInt(args[1]);
        kind = Integer.parseInt(args[2]);
        socket = Integer.parseInt(args[3]);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
        MethodHandle target = MethodHandles.lookup()
                .findStatic(ForeignUpcallPartialIo.class, "callback", MethodType.methodType(void.class));
        RUN.invokeExact(LINKER.upcallStub(target, FunctionDescriptor.ofVoid(), Arena.global()));
        System.out.println("returned");
    }
}
