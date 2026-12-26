import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

/** A C function that uses a megabyte of stack, called where the least of it is left. */
public class ForeignCallStack {
    static final MethodHandle DEEP = Linker.nativeLinker().downcallHandle(
            SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_LIB")), Arena.global())
                    .findOrThrow("deep"),
            FunctionDescriptor.of(JAVA_LONG, JAVA_LONG));

    static long deep() {
        try {
            return (long) DEEP.invokeExact(1L << 20);
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static int levels;

    /** Calls C from the deepest frame that the Java stack has room for. */
    static long atTheBottom(int level) {
        try {
            long pages = atTheBottom(level + 1);
            levels++;
            return pages;
        } catch (StackOverflowError e) {
            return deep();
        }
    }

    static void report(String where) {
        levels = 0;
        long first = deep();
        long last = atTheBottom(0);
        System.out.println(where + " " + first + " " + last + " " + (levels > 100));
    }

    static void on(Thread thread) throws InterruptedException {
        thread.start();
        thread.join();
    }

    public static void main(String[] args) throws Throwable {
        report("main");
        on(new Thread(() -> report("thread")));
        on(new Thread(null, () -> report("small thread"), "small", 64 * 1024));
        on(Thread.ofVirtual().unstarted(() -> report("virtual thread")));
        on(new Thread(() -> {
            try {
                on(new Thread(() -> report("thread of a thread")));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }));
        report("main again");
    }
}
