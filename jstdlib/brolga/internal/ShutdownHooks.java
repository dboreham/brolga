package brolga.internal;

import java.util.Objects;

/**
 * The shutdown hooks behind {@code Runtime.addShutdownHook}. The JVM starts them all as threads,
 * in an order it leaves open. In a program with threads each hook starts as a thread too, in the
 * order they were registered, and the process ends when every hook has ended. In a program
 * without, each runs to its end on one stack before the next starts.
 *
 * <p>A signal can stop the program inside any method here, so the list of hooks changes with one
 * store.
 */
public final class ShutdownHooks {
    /** How many hooks have started. */
    private static int started;

    /**
     * The hook that is running, which {@code Thread.currentThread} returns, in a program without
     * threads; null before any.
     */
    public static Thread running;

    /** The registered hooks, in order; null before the first registration. */
    private static Thread[] hooks;

    /**
     * Logging's closing of its handlers, which runs as one more hook after the registered ones;
     * null without one. It runs as a task beside them, as on the JVM.
     */
    private static Runnable last;

    /** Whether a program with threads has started every hook it was going to. */
    private static boolean allStarted;

    private ShutdownHooks() {
    }

    /** Has {@code task} run at the end of the program. Called once. */
    public static void atEnd(Runnable task) {
        // A hook can ask after the others were started, and then the task starts at once: the JVM
        // closes a handler that a hook adds first (test a_handler_first_added_by_a_hook_is_closed).
        if (allStarted) {
            ThreadAccess.threads.startHook(new Thread(task, "Logging-Cleaner"));
            return;
        }
        last = task;
        setCount((hooks == null ? 0 : hooks.length) + 1);
    }

    /** How many hooks have started: the running thread's number in a program without threads. */
    public static int startedCount() {
        return started;
    }

    public static void add(Thread hook) {
        checkNotBegun();
        Objects.requireNonNull(hook, "hook");
        if (hook.isAlive()) {
            throw new IllegalArgumentException("Hook already running");
        }
        if (indexOf(hook) >= 0) {
            throw new IllegalArgumentException("Hook previously registered");
        }
        int length = hooks == null ? 0 : hooks.length;
        Thread[] next = new Thread[length + 1];
        if (length > 0) {
            System.arraycopy(hooks, 0, next, 0, length);
        }
        next[length] = hook;
        replace(next);
    }

    public static boolean remove(Thread hook) {
        checkNotBegun();
        Objects.requireNonNull(hook);
        int at = indexOf(hook);
        if (at < 0) {
            return false;
        }
        Thread[] next = new Thread[hooks.length - 1];
        System.arraycopy(hooks, 0, next, 0, at);
        System.arraycopy(hooks, at + 1, next, at, next.length - at);
        replace(next);
        return true;
    }

    /** {@code Runtime.halt}. */
    public static native void halt(int status);

    private static void checkNotBegun() {
        if (begun()) {
            throw new IllegalStateException("Shutdown in progress");
        }
    }

    private static int indexOf(Thread hook) {
        for (int i = 0; hooks != null && i < hooks.length; i++) {
            if (hooks[i] == hook) {
                return i;
            }
        }
        return -1;
    }

    private static void replace(Thread[] next) {
        hooks = next;
        setCount(next.length + (last == null ? 0 : 1));
    }

    /** Tells the runtime how many hooks there are. With none, a signal ends the process at once. */
    private static native void setCount(int count);

    /**
     * Whether the shutdown has begun. The runtime decides it, because in a program with tasks the
     * tasks that were ready then run before the hooks.
     */
    private static native boolean begun();

    /** Whether {@code main} returned, in a program without threads. */
    private static native boolean mainReturned();

    /**
     * Ends the program with the deadlock report, in a program without threads, when the hook
     * {@code hook} joins {@code stopped} for good: the thread a signal or {@code exit} stopped,
     * which never runs again. The JVM waits for good. Status 1 and no further hooks, as for any
     * deadlock. The hook runs on the stopped thread's stack below the runtime's frames, so only
     * the hook's own location is known.
     */
    public static void joinsStopped(Thread hook, Thread stopped) {
        StringBuilder report = new StringBuilder("Deadlock: no runnable threads\n");
        report.append("  ").append(describe(stopped)).append(" terminated (exit or signal)\n");
        report.append("  ").append(describe(hook)).append(" waiting to join ")
                .append(describe(stopped)).append('\n');
        endDeadlocked(report);
    }

    /**
     * Ends a program without threads with the deadlock report, when {@code current} waits for
     * what only another thread could bring about.
     */
    public static void waitsForever(Thread current, String waiting) {
        StringBuilder report = new StringBuilder("Deadlock: no runnable threads\n");
        report.append("  ").append(describe(current)).append(' ').append(waiting).append('\n');
        endDeadlocked(report);
    }

    /** Adds the program's frame that waits to {@code report}, prints it and halts. */
    private static void endDeadlocked(StringBuilder report) {
        StackTraceElement[] frames = new Throwable().getStackTrace();
        int at = 0;
        while (at < frames.length && !isProgram(frames[at])) {
            at++;
        }
        if (at < frames.length) {
            report.append("      at ").append(frames[at]).append('\n');
        }
        System.err.print(report);
        System.err.flush();
        halt(1);
    }

    private static boolean isProgram(StackTraceElement frame) {
        String name = frame.getClassName();
        return !name.startsWith("java.") && !name.startsWith("brolga.internal.");
    }

    /** {@code thread} as a thread dump names it. */
    private static String describe(Thread thread) {
        String name = thread.getName();
        return name.isEmpty() ? "#" + thread.threadId()
                : "\"" + name + "\" #" + thread.threadId();
    }

    /**
     * Starts or runs the hooks that have not started. The runtime calls it as the program ends.
     * In a program without threads it calls it again when a hook calls {@code System.exit}, to
     * run the rest.
     */
    private static void __jrtRun() {
        if (!Threads.cooperative() && mainReturned()) {
            ThreadAccess.threads.endMain();
        }
        while (hooks != null && started < hooks.length || last != null) {
            Thread hook;
            if (hooks != null && started < hooks.length) {
                hook = hooks[started++];
            } else {
                // The JVM's name for the thread, which a handler's close can read.
                hook = new Thread(last, "Logging-Cleaner");
                last = null;
            }
            if (Threads.cooperative()) {
                ThreadAccess.threads.startHook(hook);
                continue;
            }
            running = hook;
            RunningThread.name = hook.getName();
            try {
                ThreadAccess.threads.startInheritance(hook);
                hook.run();
            } catch (Throwable thrown) {
                report(hook, thrown);
            }
        }
        if (Threads.cooperative()) {
            allStarted = true;
        }
    }

    /** Hands what a hook threw to its handler, or prints it, as for any thread. */
    private static void report(Thread hook, Throwable thrown) {
        ThreadAccess.threads.dispatchUncaught(hook, thrown);
    }
}
