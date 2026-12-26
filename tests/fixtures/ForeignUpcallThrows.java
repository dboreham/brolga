import java.io.*;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

// An exception leaves a callback. The case, the first argument, says what goes wrong while it is
// reported. Each prints and ends as on a JVM.
public class ForeignUpcallThrows {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());
    static final MethodHandle RUN = LINKER.downcallHandle(
            LIB.find("run").orElseThrow(), FunctionDescriptor.ofVoid(ADDRESS));
    static String which;
    static MemorySegment stub;

    static final class Odd extends RuntimeException {
        Odd() {
            super("odd");
        }

        @Override
        public void printStackTrace() {
            System.out.println("printStackTrace()");
            super.printStackTrace();
        }

        @Override
        public void printStackTrace(PrintStream s) {
            System.out.println("printStackTrace(PrintStream) " + (s == System.err));
            switch (which) {
                case "print-throws" -> throw new IllegalArgumentException("from printStackTrace");
                case "print-throws-again" -> throw new Odd();
                case "print-exits", "print-exits-on-thread" -> System.exit(5);
                case "print-halts", "print-halts-on-virtual" -> Runtime.getRuntime().halt(6);
                case "print-nothing", "print-nothing-on-thread", "print-nothing-on-virtual" -> { }
                case "print-calls-back" -> {
                    which = "plain";
                    call();
                    System.out.println("returned");
                }
                case "print-swaps-err" -> System.setErr(System.out);
                default -> super.printStackTrace(s);
            }
        }

        @Override
        public String toString() {
            if (which.equals("string-throws")) {
                throw new IllegalArgumentException("from toString");
            }
            if (which.equals("string-exits")) {
                System.exit(5);
            }
            return super.toString();
        }

        @Override
        public String getMessage() {
            if (which.equals("message-throws")) {
                throw new IllegalArgumentException("from getMessage");
            }
            return super.getMessage();
        }

        @Override
        public synchronized Throwable getCause() {
            if (which.equals("cause-throws")) {
                throw new IllegalArgumentException("from getCause");
            }
            return super.getCause();
        }
    }

    static <T extends Throwable> void sneak(Throwable t) throws T {
        @SuppressWarnings("unchecked")
        T thrown = (T) t;
        throw thrown;
    }

    static void fail() {
        try {
            switch (which) {
                case "plain", "err-closed", "err-null", "err-buffered", "err-replaced", "err-throws" ->
                        throw new IllegalStateException("plain");
                case "cause" -> {
                    var outer = new IllegalStateException("outer", new RuntimeException("inner"));
                    outer.addSuppressed(new Error("aside"));
                    throw outer;
                }
                case "checked" -> ForeignUpcallThrows.<RuntimeException>sneak(new IOException("checked"));
                case "error" -> throw new OutOfMemoryError("made up");
                default -> throw new Odd();
            }
        } finally {
            System.out.println("target finally");
        }
    }

    static void call() {
        try {
            RUN.invokeExact(stub);
        } catch (Throwable t) {
            System.out.println("caught");
        } finally {
            System.out.println("finally");
        }
    }

    public static void main(String[] args) throws Throwable {
        which = args[0];
        MethodHandle target = MethodHandles.lookup().findStatic(
                ForeignUpcallThrows.class, "fail", FunctionDescriptor.ofVoid().toMethodType());
        stub = LINKER.upcallStub(target, FunctionDescriptor.ofVoid(), Arena.global());
        PrintStream real = System.out;
        switch (which) {
            case "err-closed" -> System.err.close();
            case "err-null" -> System.setErr(null);
            case "err-buffered" -> System.setErr(new PrintStream(new BufferedOutputStream(
                    new FileOutputStream(FileDescriptor.err), 1 << 16), false));
            case "err-replaced" -> System.setErr(new PrintStream(OutputStream.nullOutputStream()) {
                @Override
                public void println(Object line) {
                    real.println("println(Object) " + line);
                }

                @Override
                public void println(String line) {
                    real.println("println(String) " + line);
                }
            });
            case "err-throws" -> System.setErr(new PrintStream(OutputStream.nullOutputStream()) {
                @Override
                public void println(Object line) {
                    throw new IllegalArgumentException("from System.err");
                }
            });
            default -> { }
        }
        System.out.println("start");
        if (which.endsWith("-on-thread")) {
            Thread.ofPlatform().start(ForeignUpcallThrows::call).join();
        } else if (which.endsWith("-on-virtual")) {
            Thread.ofVirtual().start(ForeignUpcallThrows::call).join();
        } else {
            call();
        }
        System.out.println("end");
    }
}
