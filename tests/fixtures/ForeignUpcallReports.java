import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.concurrent.locks.LockSupport;
import static java.lang.foreign.ValueLayout.*;

// Each case, named by UPCALL_CASE, breaks a rule of callbacks and ends the program.
public class ForeignUpcallReports {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());
    static final FunctionDescriptor UNARY = FunctionDescriptor.of(JAVA_LONG, JAVA_LONG);
    static final FunctionDescriptor ACTION = FunctionDescriptor.ofVoid();

    static MethodHandle down(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIB.find(name).orElseThrow(), descriptor);
    }

    static MemorySegment stub(String name, FunctionDescriptor descriptor, Arena arena) throws Exception {
        MethodHandle target = MethodHandles.lookup()
                .findStatic(ForeignUpcallReports.class, name, descriptor.toMethodType());
        return LINKER.upcallStub(target, descriptor, arena);
    }

    static void say() {
        System.out.println("called");
    }

    static void leave() {
        System.exit(3);
    }

    static void stop() {
        Runtime.getRuntime().halt(4);
    }

    static void hook() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
    }

    // A hook that calls C, which calls back into `target`.
    static void inHook(String target) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("hook");
            try {
                down("run", FunctionDescriptor.ofVoid(ADDRESS))
                        .invokeExact(stub(target, ACTION, Arena.global()));
            } catch (Throwable e) {
                throw new AssertionError(e);
            }
            System.out.println("hook done");
        }));
    }

    static void onThread(String target, boolean virtual) throws Throwable {
        MemorySegment up = stub(target, ACTION, Arena.global());
        Runnable call = () -> ownStack("run", up);
        Thread thread = virtual ? Thread.ofVirtual().unstarted(call) : new Thread(call);
        thread.start();
        thread.join();
    }

    static long same(long x) {
        return x;
    }

    static long jumpOut(long x) {
        try {
            down("jump_out", ACTION).invokeExact();
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
        return x;
    }

    static long fail(long x) {
        throw new IllegalStateException("from the callback");
    }

    static void aligned(MemorySegment at) {
        say();
    }

    static MemorySegment noSegment() {
        return null;
    }

    // Each reports by failing in one of the ways its name says.
    static long failOddly(long x) {
        throw new RuntimeException("odd") {
            @Override
            public void printStackTrace() {
                switch (System.getenv("UPCALL_CASE")) {
                    case "print-throws" -> throw new IllegalArgumentException();
                    case "print-exits" -> System.exit(5);
                    default -> super.printStackTrace();
                }
            }

            @Override
            public String toString() {
                if (System.getenv("UPCALL_CASE").equals("string-throws")) {
                    throw new IllegalArgumentException();
                }
                return super.toString();
            }

            @Override
            public String getMessage() {
                if (System.getenv("UPCALL_CASE").equals("message-throws")) {
                    throw new IllegalArgumentException();
                }
                return super.getMessage();
            }
        };
    }

    static void apply(String target) throws Throwable {
        System.out.println((long) down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG))
                .invokeExact(stub(target, UNARY, Arena.global()), 1L));
    }

    static long recurse(long x) {
        try (Arena arena = Arena.ofConfined()) {
            return (long) down("apply", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG))
                    .invokeExact(stub("recurse", UNARY, arena), x + 1) + 1;
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            if (e instanceof Error error) {
                throw error;
            }
            throw new AssertionError(e);
        }
    }

    static final Object HELD = new Object();

    static void waitForHolder() {
        synchronized (HELD) {
            System.out.println("entered");
        }
    }

    static void join() throws InterruptedException {
        Thread other = new Thread(() -> {});
        other.start();
        other.join();
    }

    // Another thread is there to end each of these two, and can't run.
    static void await() throws InterruptedException {
        synchronized (HELD) {
            new Thread(() -> {
                synchronized (HELD) {
                    HELD.notify();
                }
            }).start();
            HELD.wait();
        }
    }

    static void park() {
        Thread parked = Thread.currentThread();
        new Thread(() -> LockSupport.unpark(parked)).start();
        LockSupport.park();
    }

    static class Slow {
        static {
            // Another thread asks for the class while this one is in its initializer.
            Thread.yield();
        }

        static void touch() {
        }
    }

    static void touchSlow() {
        Slow.touch();
    }

    // A handle of each of these, without the `throws` that upcallStub refuses.
    static void joins() {
        try {
            join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void waits() {
        try {
            await();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void ownStack(String function, MemorySegment stub) {
        try {
            down(function, FunctionDescriptor.ofVoid(ADDRESS)).invokeExact(stub);
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws Throwable {
        Arena arena = Arena.ofShared();
        var take = FunctionDescriptor.ofVoid(ADDRESS);
        System.out.println("start");
        try {
            switch (System.getenv("UPCALL_CASE")) {
                case "jumped-and-called" -> System.out.println((long) down("jump_then_call",
                                FunctionDescriptor.of(JAVA_LONG, ADDRESS, ADDRESS))
                        .invokeExact(stub("jumpOut", UNARY, arena), stub("same", UNARY, arena)));
                case "jumped-and-returned" -> System.out.println((long) down("jump_then_return",
                                FunctionDescriptor.of(JAVA_LONG, ADDRESS))
                        .invokeExact(stub("jumpOut", UNARY, arena)));
                case "own-stack" -> down("call_on_own_stack", take).invokeExact(stub("say", ACTION, arena));
                case "static-stack" -> down("call_on_static_stack", take).invokeExact(stub("say", ACTION, arena));
                case "own-stack-on-thread", "static-stack-on-thread", "own-stack-on-virtual", "static-stack-on-virtual",
                        "below-on-thread", "below-on-virtual" -> {
                    String which = System.getenv("UPCALL_CASE");
                    String function = which.startsWith("own") ? "call_on_own_stack"
                            : which.startsWith("below") ? "call_on_stack_below" : "call_on_static_stack";
                    MemorySegment say = stub("say", ACTION, arena);
                    Runnable call = () -> ownStack(function, say);
                    Thread thread = which.endsWith("virtual")
                            ? Thread.ofVirtual().unstarted(call)
                            : new Thread(call);
                    thread.start();
                    thread.join();
                }
                case "join" -> down("run", take).invokeExact(stub("joins", ACTION, arena));
                case "wait" -> down("run", take).invokeExact(stub("waits", ACTION, arena));
                case "park" -> down("run", take).invokeExact(stub("park", ACTION, arena));
                case "class-init" -> {
                    Thread first = new Thread(Slow::touch);
                    first.start();
                    Thread.yield();
                    down("run", take).invokeExact(stub("touchSlow", ACTION, arena));
                }
                case "exit-with-hook" -> {
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
                    down("run", take).invokeExact(stub("leave", ACTION, arena));
                }
                case "at-exit" -> down("call_at_exit", take).invokeExact(stub("say", ACTION, arena));
                case "thread" -> down("call_on_thread", take).invokeExact(stub("say", ACTION, arena));
                case "closed" -> {
                    down("keep", take).invokeExact(stub("say", ACTION, arena));
                    down("call_kept", ACTION).invokeExact();
                    arena.close();
                    down("call_kept", ACTION).invokeExact();
                }
                case "exit" -> down("run", take).invokeExact(stub("leave", ACTION, arena));
                case "exit-on-thread" -> onThread("leave", false);
                case "exit-on-thread-with-hook" -> {
                    hook();
                    onThread("leave", false);
                }
                // Neither a file to delete nor a hook that was removed again counts.
                case "exit-with-a-deletion" -> {
                    new java.io.File(System.getenv("UPCALL_FILE")).deleteOnExit();
                    Thread removed = new Thread(() -> System.out.println("removed"));
                    Runtime.getRuntime().addShutdownHook(removed);
                    Runtime.getRuntime().removeShutdownHook(removed);
                    down("run", take).invokeExact(stub("leave", ACTION, arena));
                }
                case "halt" -> down("run", take).invokeExact(stub("stop", ACTION, arena));
                case "halt-with-hook" -> {
                    hook();
                    down("run", take).invokeExact(stub("stop", ACTION, arena));
                }
                case "halt-on-virtual-with-hook" -> {
                    hook();
                    onThread("stop", true);
                }
                case "halt-in-hook" -> inHook("stop");
                case "exit-in-hook" -> inHook("leave");
                case "uncaught" -> System.out.println((long) down("apply",
                                FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG))
                        .invokeExact(stub("fail", UNARY, arena), 1L));
                case "overflow" -> System.out.println(recurse(0));
                case "uncaught-on-thread", "uncaught-on-virtual" -> {
                    Runnable call = () -> {
                        try {
                            apply("fail");
                        } catch (Throwable e) {
                            throw new AssertionError(e);
                        }
                    };
                    Thread thread = System.getenv("UPCALL_CASE").endsWith("virtual")
                            ? Thread.ofVirtual().unstarted(call)
                            : new Thread(call);
                    thread.start();
                    thread.join();
                }
                case "misaligned-argument" -> down("apply", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG))
                        .invokeExact(stub("aligned",
                                FunctionDescriptor.ofVoid(ADDRESS.withTargetLayout(JAVA_LONG)), arena), 1L);
                case "null-result" -> down("run", take).invokeExact(
                        stub("noSegment", FunctionDescriptor.of(ADDRESS), arena));
                case "print-throws", "print-exits", "string-throws", "message-throws" -> apply("failOddly");
                case "err-replaced" -> {
                    var console = System.out;
                    System.setErr(new java.io.PrintStream(console) {
                        @Override
                        public void println(Object line) {
                            println(String.valueOf(line));
                        }

                        @Override
                        public void println(String line) {
                            if (!line.startsWith("\tat ")) {
                                console.println("replaced: " + line);
                            }
                        }
                    });
                    apply("fail");
                }
                case "uncaught-with-hook" -> {
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
                    apply("fail");
                }
                case "err-closed" -> {
                    System.err.close();
                    apply("fail");
                }
                case "held-monitor" -> {
                    Thread holder = new Thread(() -> {
                        synchronized (HELD) {
                            Thread.yield();
                        }
                    });
                    synchronized (ForeignUpcallReports.class) {
                        holder.start();
                        // The holder takes the monitor and gives way while it holds it.
                        Thread.yield();
                    }
                    down("run", take).invokeExact(stub("waitForHolder", ACTION, arena));
                }
                default -> throw new AssertionError();
            }
        } finally {
            System.out.println("finally");
        }
        System.out.println("end");
    }
}
