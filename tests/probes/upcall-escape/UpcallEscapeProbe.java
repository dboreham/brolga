import java.io.*;
import java.lang.foreign.*;
import java.lang.invoke.*;
import java.nio.file.Path;

// What a JVM does when an exception leaves a callback. The case is the first argument.
public class UpcallEscapeProbe {
    static String which;
    static MethodHandle apply;
    static MemorySegment stub;

    static final class Odd extends RuntimeException {
        Odd() { super("odd"); }
        @Override public void printStackTrace() {
            System.out.println("printStackTrace()");
            switch (which) {
                case "pst0-throws" -> throw new IllegalArgumentException("from printStackTrace()");
                case "pst0-exit" -> System.exit(5);
                default -> super.printStackTrace();
            }
        }
        @Override public void printStackTrace(PrintStream s) {
            System.out.println("printStackTrace(PrintStream) same=" + (s == System.err));
            switch (which) {
                case "pstS-throws" -> throw new IllegalArgumentException("from printStackTrace(PrintStream)");
                case "pstS-throws-odd" -> throw new Odd();
                case "pstS-exit" -> System.exit(5);
                case "pstS-halt" -> Runtime.getRuntime().halt(6);
                case "pstS-recurses" -> printStackTrace(s);
                case "pstS-nested" -> { which = "plain"; call(); System.out.println("nested returned"); }
                case "pstS-silent" -> { }
                default -> super.printStackTrace(s);
            }
        }
        @Override public String toString() {
            if (which.equals("tostring-throws")) throw new IllegalArgumentException("from toString");
            if (which.equals("tostring-exit")) System.exit(5);
            return super.toString();
        }
        @Override public String getMessage() {
            if (which.equals("message-throws")) throw new IllegalArgumentException("from getMessage");
            return super.getMessage();
        }
        @Override public synchronized Throwable getCause() {
            if (which.equals("cause-throws")) throw new IllegalArgumentException("from getCause");
            return super.getCause();
        }
    }

    static long fail(long x) {
        try {
            switch (which) {
                case "plain", "thread", "virtual", "handlers" -> throw new IllegalStateException("plain");
                case "cause" -> {
                    var e = new IllegalStateException("outer", new RuntimeException("inner"));
                    e.addSuppressed(new Error("aside"));
                    throw e;
                }
                case "checked" -> UpcallEscapeProbe.<RuntimeException>sneak(new IOException("checked"));
                case "oom" -> throw new OutOfMemoryError("made up");
                case "soe" -> fail(x);
                default -> { if (which.startsWith("err-") || which.equals("out-buffered")) throw new IllegalStateException("plain"); throw new Odd(); }
            }
            return x;
        } finally {
            if (!which.equals("soe")) System.out.println("target finally");
        }
    }

    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneak(Throwable t) throws T { throw (T) t; }

    static void call() {
        try {
            System.out.println("returned " + (long) apply.invokeExact(stub, 1L));
        } catch (Throwable t) {
            System.out.println("caught " + t);
        }
    }

    public static void main(String[] args) throws Throwable {
        which = args[0];
        Linker linker = Linker.nativeLinker();
        SymbolLookup lib = SymbolLookup.libraryLookup(Path.of(args[1]), Arena.global());
        apply = linker.downcallHandle(lib.find("apply").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
        var target = MethodHandles.lookup().findStatic(UpcallEscapeProbe.class, "fail",
                MethodType.methodType(long.class, long.class));
        stub = linker.upcallStub(target,
                FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), Arena.global());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
        PrintStream real = System.out;
        switch (which) {
            case "err-replaced" -> System.setErr(new PrintStream(new OutputStream() {
                @Override public void write(int b) { real.write(b); }
                @Override public void flush() { real.print("<flush>"); }
            }) {
                @Override public void println(Object o) { real.println("[err.println] " + o); }
                @Override public void print(String o) { real.println("[err.print] " + o); }
            });
            case "err-buffered" -> System.setErr(new PrintStream(new BufferedOutputStream(
                    new FileOutputStream(FileDescriptor.err), 1 << 16), false));
            case "err-throws" -> System.setErr(new PrintStream(OutputStream.nullOutputStream()) {
                @Override public void println(Object o) { throw new IllegalArgumentException("err throws"); }
                @Override public void println(String o) { throw new IllegalArgumentException("err throws"); }
            });
            case "err-closed" -> System.err.close();
            case "err-null" -> System.setErr(null);
            case "out-buffered" -> {
                System.setOut(new PrintStream(new BufferedOutputStream(new FileOutputStream(FileDescriptor.out), 1 << 16), false));
                System.out.println("buffered");
            }
            case "handlers" -> {
                Thread.setDefaultUncaughtExceptionHandler((t, e) -> System.out.println("default handler"));
                Thread.currentThread().setUncaughtExceptionHandler((t, e) -> System.out.println("thread handler"));
            }
            default -> { }
        }
        try {
            if (which.equals("thread") || which.equals("virtual")) {
                Thread t = which.equals("thread") ? new Thread(UpcallEscapeProbe::call, "worker")
                        : Thread.ofVirtual().unstarted(UpcallEscapeProbe::call);
                t.start();
                t.join();
            } else {
                call();
            }
        } finally {
            System.out.println("finally");
        }
        System.out.println("end");
    }
}
