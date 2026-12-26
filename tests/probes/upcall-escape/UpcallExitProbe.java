import java.io.*;
import java.lang.foreign.*;
import java.lang.invoke.*;
import java.nio.file.*;

// How the JVM ends after an exception left a callback: hooks, and the call that writes the line.
public class UpcallExitProbe {
    static String which;
    static MethodHandle run;
    static MemorySegment stub;

    static final class Swaps extends RuntimeException {
        @Override public void printStackTrace() {
            System.setErr(System.out);
            System.out.println("swapped");
        }
    }

    static void fail() {
        if (which.equals("swaps")) throw new Swaps();
        throw new IllegalStateException("thrown");
    }

    static void call() {
        try {
            run.invokeExact(stub);
        } catch (Throwable t) {
            System.out.println("caught " + t);
        } finally {
            System.out.println("finally");
        }
    }

    public static void main(String[] args) throws Throwable {
        which = args[0];
        Linker linker = Linker.nativeLinker();
        SymbolLookup lib = SymbolLookup.libraryLookup(Path.of(args[1]), Arena.global());
        run = linker.downcallHandle(lib.find("run").orElseThrow(),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        var target = MethodHandles.lookup().findStatic(UpcallExitProbe.class, "fail",
                MethodType.methodType(void.class));
        stub = linker.upcallStub(target, FunctionDescriptor.ofVoid(), Arena.global());
        Path mark = Path.of(args[2]);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                Thread.sleep(200);
                Files.writeString(mark, "hook ran to its end");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            if (which.equals("in-hook")) {
                System.out.println("in hook");
                call();
                System.out.println("hook end");
            }
        }));
        PrintStream real = System.out;
        if (which.equals("line")) {
            System.setErr(new PrintStream(OutputStream.nullOutputStream()) {
                @Override public void println(String s) { real.println("println(String) [" + s + "]"); }
                @Override public void print(String s) { real.println("print(String) [" + s + "]"); }
                @Override public void flush() { real.println("flush"); }
            });
        }
        if (which.equals("in-hook")) return;
        call();
        System.out.println("end");
    }
}
