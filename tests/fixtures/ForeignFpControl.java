import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.concurrent.locks.LockSupport;

/** Each thread keeps the rounding mode and flush-to-zero setting that C gave it. */
public class ForeignFpControl {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIBRARY =
            SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_FP")), Arena.global());
    static final MethodHandle ROUND = taking("fp_round");
    static final MethodHandle FLUSH = taking("fp_flush");
    static final MethodHandle TRAP = taking("fp_trap_invalid");
    static final MethodHandle GET_ROUND = giving("fp_get_round");
    static final MethodHandle TRAPS = giving("fp_traps_invalid");
    static final MethodHandle X87_ADD = giving("fp_x87_add");
    static final MethodHandle X87_INVALID = plain("fp_x87_invalid");
    static final MethodHandle HANDLER = plain("fp_change_in_a_handler");

    // Written at run time, so nothing below is computed during the build.
    static double one;
    static double three;
    static double four;
    static double ten;
    static double zero;

    static MethodHandle taking(String name) {
        return LINKER.downcallHandle(LIBRARY.findOrThrow(name), FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT));
    }

    static MethodHandle giving(String name) {
        return LINKER.downcallHandle(LIBRARY.findOrThrow(name), FunctionDescriptor.of(ValueLayout.JAVA_INT));
    }

    static MethodHandle plain(String name) {
        return LINKER.downcallHandle(LIBRARY.findOrThrow(name), FunctionDescriptor.ofVoid());
    }

    static void call(MethodHandle handle) {
        try {
            handle.invokeExact();
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static void call(MethodHandle handle, int argument) {
        try {
            handle.invokeExact(argument);
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static int ask(MethodHandle handle) {
        try {
            return (int) handle.invokeExact();
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    static String bits(double value) {
        return Long.toHexString(Double.doubleToRawLongBits(value));
    }

    /** A result for each rounding mode that differs, and one that flush-to-zero loses. */
    static String arithmetic() {
        return bits(one / three) + " " + bits(-one / three) + " " + bits(one / ten) + " "
                + bits(one * Double.MIN_NORMAL / four);
    }

    static void say(String who) {
        System.out.println(who + ": " + arithmetic());
    }

    static void run(Thread thread) throws InterruptedException {
        thread.start();
        thread.join();
    }

    static final Object LOCK = new Object();

    static final class Meeting {
        private int arrived;

        synchronized void arrive(int expected) throws InterruptedException {
            if (++arrived == expected) {
                notifyAll();
            }
            while (arrived < expected) {
                wait();
            }
        }
    }

    static final Meeting MEETING = new Meeting();

    /** Its initialization sleeps, so the other threads wait for it. */
    static final class Slow {
        static final int VALUE;

        static {
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            VALUE = 7;
        }
    }

    /**
     * A thread that sets its mode, or none when {@code mode} is -1, and computes after each way of
     * giving way to another. It reads the x87 control word only when it set it, because a JVM hands
     * that word from a thread to the threads it starts.
     */
    static Thread worker(String name, int mode, boolean flush, int count, StringBuilder log) {
        Runnable body = () -> {
            try {
                check(log, name, "starts", -1);
                if (mode >= 0) {
                    call(ROUND, mode);
                }
                if (flush) {
                    call(FLUSH, 1);
                }
                check(log, name, "set", mode);
                Thread.yield();
                check(log, name, "yield", mode);
                Thread.sleep(2);
                check(log, name, "sleep", mode);
                synchronized (LOCK) {
                    Thread.sleep(1);
                    check(log, name, "holding", mode);
                }
                check(log, name, "monitor", mode);
                MEETING.arrive(count);
                check(log, name, "wait", mode);
                LockSupport.parkNanos(1_000_000);
                check(log, name, "park", mode);
                run(new Thread(() -> check(log, name, "child", -1)));
                check(log, name, "join", mode);
                log.append(name).append(" class ").append(Slow.VALUE).append('\n');
                check(log, name, "class", mode);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        };
        return new Thread(body);
    }

    static void check(StringBuilder log, String name, String step, int mode) {
        log.append(name).append(' ').append(step).append(' ').append(arithmetic());
        if (mode >= 0) {
            log.append(" round ").append(ask(GET_ROUND));
        }
        log.append('\n');
    }

    static void workers() throws InterruptedException {
        String[] names = {"keeps", "down", "zero", "flush", "up"};
        int[] modes = {-1, 1, 3, -1, 2};
        StringBuilder[] logs = new StringBuilder[names.length];
        Thread[] threads = new Thread[names.length];
        for (int i = 0; i < names.length; i++) {
            logs[i] = new StringBuilder();
            threads[i] = worker(names[i], modes[i], names[i].equals("flush"), names.length, logs[i]);
        }
        for (Thread thread : threads) {
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        for (StringBuilder log : logs) {
            System.out.print(log);
        }
    }

    /**
     * One thread makes invalid operations trap, and another raises the flags for them meanwhile.
     * The first then computes again: a flag another thread set must not trap in it.
     */
    static void traps() throws InterruptedException {
        // A log for each, because a JVM runs the two at once.
        StringBuilder trapped = new StringBuilder();
        StringBuilder raised = new StringBuilder();
        Thread trapping = new Thread(() -> {
            call(TRAP, 1);
            int before = ask(X87_ADD);
            Thread.yield();
            int traps = ask(TRAPS);
            int after = ask(X87_ADD);
            double sum = one + three;
            call(TRAP, 0);
            trapped.append("trapping " + before + " " + traps + " " + after + " " + sum + "\n");
        });
        Thread raising = new Thread(() -> {
            double invalid = zero / zero;
            call(X87_INVALID);
            int traps = ask(TRAPS);
            Thread.yield();
            raised.append("raising " + Double.isNaN(invalid) + " " + traps + " " + ask(X87_ADD) + "\n");
        });
        trapping.start();
        raising.start();
        trapping.join();
        raising.join();
        System.out.print(trapped);
        System.out.print(raised);
    }

    /** Sets the mode, loads the library that {@code action} names, and reports what is left. */
    static void load(int action, int mode, boolean flush) {
        call(ROUND, mode);
        call(FLUSH, flush ? 1 : 0);
        System.load(System.getenv("FOREIGN_FP_LOADED") + action + ".so");
        System.out.println("loaded " + action + " in mode " + mode + ": " + arithmetic() + " round "
                + ask(GET_ROUND));
        call(ROUND, 0);
        call(FLUSH, 0);
    }

    public static void main(String[] args) throws Exception {
        one = args.length + 1;
        three = args.length + 3;
        four = args.length + 4;
        ten = args.length + 10;
        zero = args.length;
        say("main at the start");

        Thread made = new Thread(() -> say("made before the change, started after"));
        call(ROUND, 2);
        say("main after the change");
        run(made);
        run(new Thread(() -> say("made after the change")));
        run(new Thread(() -> {
            call(ROUND, 1);
            call(FLUSH, 1);
            say("a thread that changes and ends");
        }));
        run(new Thread(() -> say("a thread after it")));
        say("main after its threads");

        // More threads than the runtime keeps stacks of, one after another.
        StringBuilder reused = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            run(new Thread(() -> {
                reused.append(arithmetic()).append(';');
                call(ROUND, 3);
                call(FLUSH, 1);
            }));
        }
        System.out.println("forty threads " + reused.toString().split(";").length + " "
                + java.util.Arrays.stream(reused.toString().split(";")).distinct().toList());

        workers();
        say("main after the workers");
        System.out.println("main reads " + ask(GET_ROUND));
        traps();

        call(HANDLER);
        System.out.println("main after a handler: " + arithmetic() + " round " + ask(GET_ROUND));

        for (int action = 1; action <= 4; action++) {
            load(action, 0, false);
        }
        // A library that leaves the start's settings keeps them, whatever it found.
        load(5, 1, false);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            say("hook");
            call(ROUND, 1);
            Thread.yield();
            System.out.println("hook after its own change: " + arithmetic() + " round " + ask(GET_ROUND));
            try {
                run(new Thread(() -> say("a thread of the hook")));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            say("hook at the end");
        }));
        call(ROUND, 2);
        call(FLUSH, 1);
        say("main at exit");
        System.exit(0);
    }
}
