import java.io.FileInputStream;
import java.io.IOException;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

// Stop signals that find a callback running. MODE picks the case. Every mode but "unhooked"
// registers a hook. A callback that waits for input does so outside C, in Java.
public class ForeignUpcallSignals {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());
    static final String MODE = System.getenv("MODE");

    static final MethodHandle RUN = handle("run");
    static final MethodHandle FOR_GOOD = handle("call_for_good");
    static final MethodHandle THEN_WAIT = handle("call_then_wait");

    record Item(int key, String name) {}

    static MethodHandle handle(String name) {
        return LINKER.downcallHandle(LIB.find(name).orElseThrow(), FunctionDescriptor.ofVoid(ADDRESS));
    }

    static MemorySegment stub(String name) {
        try {
            MethodHandle target = MethodHandles.lookup()
                    .findStatic(ForeignUpcallSignals.class, name, MethodType.methodType(void.class));
            return LINKER.upcallStub(target, FunctionDescriptor.ofVoid(), Arena.global());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static void say(String line) {
        System.out.println(line);
    }

    // Java that polls, allocates and keeps what it made, until input arrives.
    static void spin() {
        Item kept = new Item(7, "kept");
        say("in the callback");
        try {
            while (System.in.available() == 0) {
                new Item(1, "turn");
            }
            System.in.read();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        say("callback done " + kept);
    }

    static void read() {
        say("in the callback");
        try {
            System.in.read();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        say("callback done");
    }

    // After the signal: a file is opened and read, and a hook is refused, as on a JVM, whose
    // shutdown has begun by then.
    static void late() {
        read();
        try (FileInputStream file = new FileInputStream("/proc/self/stat")) {
            say("read " + (file.read() >= 0));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> say("late hook")));
            say("added");
        } catch (IllegalStateException e) {
            say("refused: " + e.getMessage());
        }
    }

    static int calls;

    // Each call is short: C is what keeps calling.
    static void quick() {
        if (calls++ == 0) {
            say("in the callback");
        }
        new Item(calls, "quick");
    }

    static void sleeps() {
        say("in the callback");
        while (true) {
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    static void nothing() {
        say("in the callback");
    }

    // A callback that calls C, which calls back into the one that spins.
    static void nested() {
        try {
            RUN.invokeExact(stub("spin")); // stuck in the callback
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static void call(MethodHandle function, String name) {
        try {
            function.invokeExact(stub(name)); // through call
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws Throwable {
        if (!MODE.equals("unhooked")) {
            Runtime.getRuntime().addShutdownHook(new Thread(ForeignUpcallSignals::hook));
        }
        switch (MODE) {
            case "spin", "unhooked" -> RUN.invokeExact(stub("spin")); // stuck spinning
            case "read" -> RUN.invokeExact(stub("read")); // stuck reading
            case "late" -> RUN.invokeExact(stub("late"));
            case "quick" -> FOR_GOOD.invokeExact(stub("quick")); // stuck between callbacks
            case "sleeps" -> RUN.invokeExact(stub("sleeps")); // stuck asleep
            case "after" -> THEN_WAIT.invokeExact(stub("nothing")); // stuck after the callback
            case "nested" -> RUN.invokeExact(stub("nested"));
            case "thread", "virtual" -> {
                Runnable spins = () -> call(RUN, "spin");
                Thread thread = MODE.equals("virtual")
                        ? Thread.ofVirtual().unstarted(spins)
                        : new Thread(spins);
                thread.start();
                thread.join();
            }
            case "exit" -> System.exit(3);
            default -> throw new AssertionError(MODE);
        }
        say("returned");
        while (true) {
            Thread.sleep(10);
        }
    }

    static void hook() {
        say("hook");
        if (MODE.equals("exit")) {
            call(RUN, "spin");
        }
        say("hook done");
    }
}
