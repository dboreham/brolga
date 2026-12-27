package java.lang;

import java.time.Duration;
import java.util.Objects;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadFactory;
import brolga.internal.Scheduler;
import brolga.internal.ShutdownHooks;
import brolga.internal.ThreadAccess;
import brolga.internal.ThreadSlot;
import brolga.internal.Threads;

/**
 * A thread. A program that starts one runs its threads as tasks on one OS thread, which switch
 * only where a thread blocks, yields or contends for a monitor; a program that starts none has
 * {@code main} and, at the end, its shutdown hooks.
 *
 * <p>While a started thread is alive, the scheduler keeps its interrupt status; before the start
 * and after the end, the thread itself does. {@code main} is alive from the start of the program.
 */
public class Thread implements Runnable {
    public static final int MIN_PRIORITY = 1;
    public static final int NORM_PRIORITY = 5;
    public static final int MAX_PRIORITY = 10;

    public enum State {
        NEW,
        RUNNABLE,
        BLOCKED,
        WAITING,
        TIMED_WAITING,
        TERMINATED
    }

    @FunctionalInterface
    public interface UncaughtExceptionHandler {
        void uncaughtException(Thread t, Throwable e);
    }

    /** Where a thread is in its life. */
    private static final int UNSTARTED = 0;
    private static final int ALIVE = 1;
    private static final int ENDED = 2;

    /** The number in the next default name of a platform thread. */
    private static int threadNumber;

    /** How many ids threads other than {@code main}, which is 1, have taken. */
    private static long idsTaken;

    /** The main thread, made when a program first asks for it. */
    private static Thread main;

    private static UncaughtExceptionHandler defaultHandler;

    private final long tid;
    private volatile String name;
    private final boolean virtual;
    private boolean daemon;
    private int priority;
    private final Runnable task;
    private ThreadGroup group;
    /** Whether a null {@code group} resolves to {@code VirtualThreads} rather than {@code main}. */
    private boolean virtualGroup;
    private int life;
    /** The task's handle while it is alive; see {@link Scheduler}. */
    private long handle;
    private boolean interruptStatus;
    private UncaughtExceptionHandler handler;
    /** The inheritable thread locals this thread has a value in; null until it has one. */
    ThreadLocal.Inheritance inheritance;
    /** What {@code LockSupport.getBlocker} returns. */
    private volatile Object parkBlocker;

    public Thread() {
        this((Runnable) null);
    }

    public Thread(Runnable task) {
        this(task, nextName());
    }

    public Thread(String name) {
        this((Runnable) null, name);
    }

    public Thread(Runnable task, String name) {
        Objects.requireNonNull(name, "'name' is null");
        Thread parent = currentThread();
        this(task, name, false, parent.isDaemon(), parent.getPriority(), nextId(), parent.group);
        virtualGroup = parent.virtualGroup;
        inheritLocals(parent);
    }

    public Thread(ThreadGroup group, Runnable task) {
        this(group, task, nextName());
    }

    public Thread(ThreadGroup group, String name) {
        this(group, null, name);
    }

    public Thread(ThreadGroup group, Runnable task, String name) {
        this(group, task, name, 0);
    }

    public Thread(ThreadGroup group, Runnable task, String name, long stackSize) {
        this(group, task, name, stackSize, true);
    }

    public Thread(ThreadGroup group, Runnable task, String name, long stackSize,
            boolean inheritThreadLocals) {
        Objects.requireNonNull(name, "'name' is null");
        Thread parent = currentThread();
        this(task, name, false, parent.isDaemon(), parent.getPriority(), nextId(),
                group != null ? group : parent.group);
        if (group == null) {
            virtualGroup = parent.virtualGroup;
        }
        if (inheritThreadLocals) {
            inheritLocals(parent);
        }
    }

    /** Every thread is made here, so {@link ThreadAccess#threads} is set before any exists. */
    private Thread(Runnable task, String name, boolean virtual, boolean daemon, int priority,
            long tid, ThreadGroup group) {
        if (ThreadAccess.threads == null) {
            ThreadAccess.threads = new Access();
        }
        this.task = task;
        this.name = name;
        this.virtual = virtual;
        this.daemon = daemon;
        this.priority = priority;
        this.tid = tid;
        this.group = group;
        this.virtualGroup = virtual;
    }

    /**
     * Takes the constructing thread's inheritable {@code ThreadLocal} values, each through its
     * {@code childValue}, when the thread is made and not when it starts. It is not part of the
     * constructor above, which {@link #main} calls, so that {@link #currentThread} reaches no call
     * of itself.
     */
    private void inheritLocals() {
        inheritLocals(currentThread());
    }

    private void inheritLocals(Thread parent) {
        ThreadLocal.Inheritance listed = parent.inheritance;
        if (listed != null) {
            inheritance = listed.child(parent);
        }
    }

    private static String nextName() {
        return "Thread-" + threadNumber++;
    }

    private static long nextId() {
        return 2 + idsTaken++;
    }

    /** A platform thread is a daemon when the thread that makes it is one. */
    private static boolean inheritedDaemon() {
        return currentThread().isDaemon();
    }

    private static int inheritedPriority() {
        return currentThread().getPriority();
    }

    /** {@code main}'s thread, made on first use. In a program with tasks only main's task asks. */
    private static Thread main() {
        if (main == null) {
            Thread made = new Thread(null, "main", false, false, NORM_PRIORITY, 1, null);
            made.life = ALIVE;
            if (Threads.cooperative()) {
                made.handle = Scheduler.current();
            }
            main = made;
        }
        return main;
    }

    /**
     * The running thread: in a program with tasks, the one its task runs, or the hook the hooks'
     * task is running; otherwise "main", or the hook that is running.
     */
    public static Thread currentThread() {
        if (Threads.cooperative()) {
            Thread current = ThreadSlot.get();
            if (current == null) {
                current = main();
                ThreadSlot.set(current);
            }
            return current;
        }
        Thread hook = ShutdownHooks.running;
        return hook != null ? hook : main();
    }

    public static Builder.OfPlatform ofPlatform() {
        return new PlatformBuilder();
    }

    public static Builder.OfVirtual ofVirtual() {
        return new VirtualBuilder();
    }

    public static Thread startVirtualThread(Runnable task) {
        Objects.requireNonNull(task);
        Thread thread = new Thread(task, "", true, true, NORM_PRIORITY, nextId(), null);
        thread.inheritLocals();
        thread.start();
        return thread;
    }

    @Override
    public void run() {
        if (task != null) {
            task.run();
        }
    }

    public void start() {
        if (life != UNSTARTED) {
            throw virtual ? new IllegalThreadStateException("Already started")
                    : new IllegalThreadStateException();
        }
        start0();
    }

    /**
     * Starts this thread's task: the only start that reaches the task runner, so a program that
     * calls it runs its threads as tasks. The interrupt status moves to the scheduler. A start
     * the system refuses throws and changes nothing.
     */
    private void start0() {
        handle = Scheduler.start(this, isDaemon(), interruptStatus);
        interruptStatus = false;
        life = ALIVE;
    }

    /**
     * Starts this registered shutdown hook as a task that the end of the process waits for. A
     * hook that was already started does not run again, without a word, as on the JVM.
     */
    private void startHook() {
        if (life == UNSTARTED) {
            handle = Scheduler.startHook(this, isDaemon(), interruptStatus);
            interruptStatus = false;
            life = ALIVE;
        }
    }

    /**
     * Ends {@code main}'s thread as {@code main} returns or its exception has been handled, in a
     * program with tasks. A {@code main} that never asked for its {@code Thread} has no one
     * joining it.
     */
    private static void __jrtMainEnded() {
        if (main != null) {
            main.exit();
        }
    }

    /** Runs a started thread. The runtime calls it on the thread's own task. */
    private static void __jrtRun(Thread thread) {
        try {
            thread.startInheritance();
            thread.run();
        } catch (Throwable thrown) {
            thread.dispatchUncaught(thrown);
        }
        thread.exit();
    }

    /** Stores what this thread inherited, on the thread itself before anything else runs on it. */
    private void startInheritance() {
        if (inheritance != null) {
            inheritance.start(this);
        }
    }

    /**
     * Ends this thread: its interrupt status moves back from the scheduler, it stops being
     * alive, and a platform thread notifies those that join it, as the JDK documents
     * {@link #join}.
     */
    private void exit() {
        interruptStatus = Scheduler.isInterrupted(handle);
        life = ENDED;
        group = null;
        if (!virtual) {
            synchronized (this) {
                notifyAll();
            }
        }
    }

    /**
     * Hands what escaped this thread to its handler, else its group, else the default handler
     * or printed report. A failure in a handler gets the JVM's one-line report on a platform
     * thread. In a program with no handlers or groups, the compiler drops that arm.
     */
    void dispatchUncaught(Throwable thrown) {
        try {
            if (Threads.uncaughtNeedsThread()) {
                UncaughtExceptionHandler chosen = handler != null ? handler : group;
                if (chosen != null) {
                    chosen.uncaughtException(this, thrown);
                    return;
                }
                if (defaultHandler != null) {
                    defaultHandler.uncaughtException(this, thrown);
                    return;
                }
            }
            System.err.print("Exception in thread \"" + name + "\" ");
            thrown.printStackTrace(System.err);
        } catch (Throwable failure) {
            // The JVM reports a platform thread's failure here and drops a virtual thread's.
            if (!virtual) {
                System.handlerFailed(failure, name);
            }
        }
    }

    public final boolean isAlive() {
        return life == ALIVE;
    }

    public State getState() {
        if (Threads.cooperative()) {
            if (life == ALIVE) {
                return State.values()[Scheduler.state(handle)];
            }
        } else if (this == currentThread()) {
            return State.RUNNABLE;
        } else if (life == ALIVE) {
            // Only "main" can be alive and not running: `exit` or a signal stopped it for the hooks.
            return State.WAITING;
        }
        return life == UNSTARTED ? State.NEW : State.TERMINATED;
    }

    public final String getName() {
        return name;
    }

    public final ThreadGroup getThreadGroup() {
        if (life == ENDED) {
            return null;
        }
        return group != null ? group : virtualGroup ? ThreadGroup.virtualGroup()
                : ThreadGroup.mainGroup();
    }

    public static Map<Thread, StackTraceElement[]> getAllStackTraces() {
        Thread current = currentThread();
        Map<Thread, StackTraceElement[]> traces = new HashMap<>();
        long slots = Scheduler.liveThreadSlots();
        for (long i = 0; i < slots; i++) {
            Thread thread = Scheduler.liveThreadSlot(i);
            if (thread != null && thread.isAlive() && !thread.isVirtual()) {
                traces.put(thread, thread.__jrtStackTrace(current));
            }
        }
        if (!current.isVirtual() && !traces.containsKey(current)) {
            traces.put(current, current.__jrtStackTrace(current));
        }
        return traces;
    }

    public final void setName(String name) {
        this.name = Objects.requireNonNull(name, "name cannot be null");
    }

    public final boolean isVirtual() {
        return virtual;
    }

    public final boolean isDaemon() {
        return virtual || daemon;
    }

    public final void setDaemon(boolean on) {
        if (virtual && !on) {
            throw new IllegalArgumentException("'false' not legal for virtual threads");
        }
        if (isAlive()) {
            throw new IllegalThreadStateException();
        }
        if (!virtual) {
            daemon = on;
        }
    }

    public final int getPriority() {
        return virtual ? NORM_PRIORITY : priority;
    }

    /** Stored, and otherwise ignored: the scheduler runs ready threads in turn. */
    public final void setPriority(int newPriority) {
        if (newPriority < MIN_PRIORITY || newPriority > MAX_PRIORITY) {
            throw new IllegalArgumentException();
        }
        if (!virtual) {
            priority = newPriority;
        }
    }

    public final long threadId() {
        return tid;
    }

    @Deprecated(since = "19")
    public long getId() {
        return tid;
    }

    /** Null once the thread has ended, as the JDK documents. */
    public UncaughtExceptionHandler getUncaughtExceptionHandler() {
        return life == ENDED ? null : handler != null ? handler : getThreadGroup();
    }

    public void setUncaughtExceptionHandler(UncaughtExceptionHandler ueh) {
        handler = ueh;
    }

    public static UncaughtExceptionHandler getDefaultUncaughtExceptionHandler() {
        return defaultHandler;
    }

    public static void setDefaultUncaughtExceptionHandler(UncaughtExceptionHandler ueh) {
        defaultHandler = ueh;
    }

    /** The system class loader, the context loader of every thread here. */
    public ClassLoader getContextClassLoader() {
        return ClassLoader.getSystemClassLoader();
    }

    /** The running thread's stack, or an empty array when its stack is unavailable. */
    public StackTraceElement[] getStackTrace() {
        return __jrtStackTrace(currentThread());
    }

    private StackTraceElement[] __jrtStackTrace(Thread current) {
        if (this == current) {
            return new Throwable().getStackTrace();
        }
        return new StackTraceElement[0];
    }

    public void interrupt() {
        if (Threads.cooperative()) {
            if (life == ALIVE) {
                Scheduler.interrupt(handle);
                return;
            }
        }
        interruptStatus = true;
    }

    public boolean isInterrupted() {
        if (Threads.cooperative()) {
            if (life == ALIVE) {
                return Scheduler.isInterrupted(handle);
            }
        }
        return interruptStatus;
    }

    /** Whether the current thread was interrupted, clearing the status. */
    public static boolean interrupted() {
        Thread current = currentThread();
        if (Threads.cooperative()) {
            if (current.life == ALIVE) {
                return Scheduler.takeInterrupt();
            }
        }
        boolean was = current.interruptStatus;
        current.interruptStatus = false;
        return was;
    }

    /** Whether the current thread holds the monitor of {@code obj}. */
    public static boolean holdsLock(Object obj) {
        return brolga.internal.Monitors.holdsLock(obj);
    }

    /** Lets the other ready threads run. */
    public static void yield() {
        if (Threads.cooperative()) {
            Scheduler.yieldNow();
        }
    }

    /**
     * Lets the other ready threads run, so that a loop waiting for another thread's write lets
     * that thread run.
     */
    public static void onSpinWait() {
        if (Threads.cooperative()) {
            Scheduler.yieldNow();
        }
    }

    public static void sleep(long millis) throws InterruptedException {
        sleep(millis, 0);
    }

    public static void sleep(long millis, int nanos) throws InterruptedException {
        checkTimeout(millis, nanos);
        sleepNanos(toNanos(millis, nanos));
    }

    private static void checkTimeout(long millis, int nanos) {
        if (millis < 0) {
            throw new IllegalArgumentException("timeout value is negative");
        }
        if (nanos < 0 || nanos > 999_999) {
            throw new IllegalArgumentException("nanosecond timeout value out of range");
        }
    }

    /** A negative duration returns at once, interrupted or not. */
    public static void sleep(Duration duration) throws InterruptedException {
        long nanos = toNanos(duration);
        if (nanos < 0) {
            return;
        }
        sleepNanos(nanos);
    }

    /** A virtual thread's interrupted sleep throws with no message, as on the JVM. */
    private static void sleepNanos(long nanos) throws InterruptedException {
        Thread current = currentThread();
        if (Threads.cooperative()) {
            if (current.life == ALIVE) {
                if (Scheduler.sleep(nanos) == Scheduler.INTERRUPTED) {
                    throw new InterruptedException(current.virtual ? null : "sleep interrupted");
                }
                return;
            }
        }
        if (interrupted()) {
            throw new InterruptedException("sleep interrupted");
        }
        pause(nanos / 1_000_000_000L, (int) (nanos % 1_000_000_000L));
    }

    private static native void pause(long seconds, int nanos);

    public final void join() throws InterruptedException {
        joinNanos(0, true);
    }

    public final void join(long millis) throws InterruptedException {
        if (millis < 0) {
            throw new IllegalArgumentException("timeout value is negative");
        }
        joinNanos(toNanos(millis, 0), millis == 0);
    }

    public final void join(long millis, int nanos) throws InterruptedException {
        checkTimeout(millis, nanos);
        joinNanos(toNanos(millis, nanos), millis == 0 && nanos == 0);
    }

    /**
     * Waits up to {@code duration} for this thread to end and returns whether it has. A duration
     * that is zero or negative does not wait.
     */
    public final boolean join(Duration duration) throws InterruptedException {
        long nanos = toNanos(duration);
        if (life == UNSTARTED) {
            throw new IllegalThreadStateException("Thread not started");
        }
        if (nanos > 0) {
            joinNanos(nanos, false);
        }
        return life == ENDED;
    }

    /**
     * Waits for this thread to end, for good when {@code forever}, else up to {@code nanos}. A
     * thread that is not alive returns at once, interrupted or not. A platform thread's join
     * waits on the thread's monitor, as the JDK documents; a virtual thread's waits in the
     * scheduler.
     */
    private void joinNanos(long nanos, boolean forever) throws InterruptedException {
        if (life != ALIVE) {
            return;
        }
        if (Threads.cooperative()) {
            if (virtual) {
                if (Scheduler.join(handle, forever ? 0 : nanos) == Scheduler.INTERRUPTED) {
                    throw new InterruptedException();
                }
                return;
            }
            long deadline = System.nanoTime() + nanos;
            synchronized (this) {
                while (life == ALIVE) {
                    if (forever) {
                        brolga.internal.Monitors.join(this, 0);
                    } else {
                        long left = deadline - System.nanoTime();
                        if (left <= 0) {
                            return;
                        }
                        // A part of a millisecond still bounds the wait.
                        long millis = left / 1_000_000 + (left % 1_000_000 > 0 ? 1 : 0);
                        brolga.internal.Monitors.join(this, millis);
                    }
                }
            }
            return;
        }
        // With one thread, only the running thread is alive and this joins itself: it waits out
        // its time, or for good. A hook runs on top of "main", which a signal or `exit` stopped
        // and which never runs again, so a hook that joins it for good ends the program with the
        // deadlock report.
        if (interrupted()) {
            throw new InterruptedException();
        }
        if (forever) {
            Thread current = currentThread();
            if (current != this) {
                ShutdownHooks.joinsStopped(current, this);
            }
            for (;;) {
                pause(Long.MAX_VALUE / 1_000_000_000L, 0);
            }
        }
        pause(nanos / 1_000_000_000L, (int) (nanos % 1_000_000_000L));
    }

    /** {@code millis} and {@code nanos} in nanoseconds, at most {@code Long.MAX_VALUE}. */
    private static long toNanos(long millis, int nanos) {
        if (millis >= (Long.MAX_VALUE - nanos) / 1_000_000) {
            return Long.MAX_VALUE;
        }
        return millis * 1_000_000 + nanos;
    }

    /** {@code duration} in nanoseconds, at most {@code Long.MAX_VALUE}; -1 when negative. */
    private static long toNanos(Duration duration) {
        long seconds = duration.getSeconds();
        if (seconds < 0) {
            return -1;
        }
        if (seconds >= Long.MAX_VALUE / 1_000_000_000L) {
            return Long.MAX_VALUE;
        }
        return seconds * 1_000_000_000L + duration.getNano();
    }

    public static void dumpStack() {
        new Exception("Stack trace").printStackTrace();
    }

    /**
     * Platform threads show the JVM's form, with their group's name while they live. Virtual
     * threads show their state but no carrier, because there is none.
     */
    @Override
    public String toString() {
        if (!virtual) {
            String groupName = life == ENDED ? "" : group != null ? group.getName()
                    : virtualGroup ? "VirtualThreads" : "main";
            return "Thread[#" + tid + "," + name + "," + priority + "," + groupName + "]";
        }
        String named = name.isEmpty() ? "" : "," + name;
        return "VirtualThread[#" + tid + named + "]/" + stateName(getState());
    }

    private static String stateName(State state) {
        switch (state) {
            case NEW:
                return "new";
            case RUNNABLE:
                return "runnable";
            case BLOCKED:
                return "blocked";
            case WAITING:
                return "waiting";
            case TIMED_WAITING:
                return "timed_waiting";
            default:
                return "terminated";
        }
    }

    private static final class Access extends ThreadAccess {
        @Override
        public long task(Thread thread) {
            return thread.life == ALIVE ? thread.handle : -1;
        }

        @Override
        public Object blocker(Thread thread) {
            return thread.parkBlocker;
        }

        @Override
        public void setBlocker(Thread thread, Object blocker) {
            thread.parkBlocker = blocker;
        }

        @Override
        public void dispatchUncaught(Thread thread, Throwable thrown) {
            thread.dispatchUncaught(thrown);
        }

        @Override
        public void startInheritance(Thread hook) {
            hook.startInheritance();
        }

        @Override
        public void startHook(Thread hook) {
            hook.startHook();
        }

        @Override
        public void endMain() {
            if (main != null) {
                main.life = ENDED;
                main.group = null;
            }
        }
    }

    /** Builds threads, {@link #ofPlatform} or {@link #ofVirtual}. */
    public interface Builder {
        Builder name(String name);

        Builder name(String prefix, long start);

        Builder inheritInheritableThreadLocals(boolean inherit);

        Builder uncaughtExceptionHandler(UncaughtExceptionHandler ueh);

        Thread unstarted(Runnable task);

        Thread start(Runnable task);

        ThreadFactory factory();

        interface OfPlatform extends Builder {
            @Override
            OfPlatform name(String name);

            @Override
            OfPlatform name(String prefix, long start);

            @Override
            OfPlatform inheritInheritableThreadLocals(boolean inherit);

            @Override
            OfPlatform uncaughtExceptionHandler(UncaughtExceptionHandler ueh);

            OfPlatform daemon(boolean on);

            default OfPlatform daemon() {
                return daemon(true);
            }

            OfPlatform priority(int priority);

            /** Accepted and ignored: every task's stack has the program's size. */
            OfPlatform stackSize(long stackSize);
        }

        interface OfVirtual extends Builder {
            @Override
            OfVirtual name(String name);

            @Override
            OfVirtual name(String prefix, long start);

            @Override
            OfVirtual inheritInheritableThreadLocals(boolean inherit);

            @Override
            OfVirtual uncaughtExceptionHandler(UncaughtExceptionHandler ueh);
        }
    }

    /**
     * What the next thread is called. A value never changes: whoever names a thread moves on to
     * {@link #after}, so a builder and its factories can start from the same one.
     */
    private static class Naming {
        final String text;

        Naming(String text) {
            this.text = text;
        }

        String name() {
            return text;
        }

        Naming after() {
            return this;
        }
    }

    /** The default names of platform threads, numbered across the whole program. */
    private static final class DefaultNaming extends Naming {
        DefaultNaming() {
            super("Thread-");
        }

        @Override
        String name() {
            return Thread.nextName();
        }
    }

    /** A prefix and a number. After the largest number the prefix stands alone. */
    private static final class NumberedNaming extends Naming {
        private final long number;

        NumberedNaming(String prefix, long number) {
            super(prefix);
            this.number = number;
        }

        @Override
        String name() {
            return text + number;
        }

        @Override
        Naming after() {
            return number == Long.MAX_VALUE ? new Naming(text) : new NumberedNaming(text, number + 1);
        }
    }

    /**
     * What the two builders share: the naming, inheritance and the handler. A factory is a copy
     * of its builder that nothing sets again, so only its naming moves (probe
     * tests/probes/ThreadNames).
     */
    private abstract static class Common implements Cloneable {
        private Naming naming;
        boolean inherit = true;
        UncaughtExceptionHandler ueh;

        Common(Naming naming) {
            this.naming = naming;
        }

        void setName(String name) {
            naming = new Naming(Objects.requireNonNull(name));
        }

        void setName(String prefix, long start) {
            Objects.requireNonNull(prefix);
            if (start < 0) {
                throw new IllegalArgumentException("'start' is negative");
            }
            naming = new NumberedNaming(prefix, start);
        }

        void setHandler(UncaughtExceptionHandler ueh) {
            this.ueh = Objects.requireNonNull(ueh);
        }

        /**
         * The name the next thread takes. Threads that share a factory need no lock: tasks do not
         * switch between reading the naming and replacing it.
         */
        String nextName() {
            Naming taken = naming;
            naming = taken.after();
            return taken.name();
        }

        abstract Thread make(Runnable task);

        /** Gives a thread just made what the builder holds. */
        Thread configure(Thread thread) {
            if (inherit) {
                thread.inheritLocals();
            }
            thread.handler = ueh;
            return thread;
        }

        public Thread unstarted(Runnable task) {
            return make(Objects.requireNonNull(task));
        }

        public Thread start(Runnable task) {
            Thread thread = unstarted(task);
            thread.start();
            return thread;
        }

        public ThreadFactory factory() {
            try {
                Common kept = (Common) super.clone();
                return kept::unstarted;
            } catch (CloneNotSupportedException e) {
                throw new InternalError(e);
            }
        }
    }

    private static final class PlatformBuilder extends Common implements Builder.OfPlatform {
        /** -1 until set: the thread then inherits it from the one that makes it. */
        int daemon = -1;
        /** 0 until set: the thread then inherits it. */
        int priority;

        PlatformBuilder() {
            super(new DefaultNaming());
        }

        @Override
        public OfPlatform name(String name) {
            setName(name);
            return this;
        }

        @Override
        public OfPlatform name(String prefix, long start) {
            setName(prefix, start);
            return this;
        }

        @Override
        public OfPlatform inheritInheritableThreadLocals(boolean inherit) {
            this.inherit = inherit;
            return this;
        }

        @Override
        public OfPlatform uncaughtExceptionHandler(UncaughtExceptionHandler ueh) {
            setHandler(ueh);
            return this;
        }

        @Override
        public OfPlatform daemon(boolean on) {
            daemon = on ? 1 : 0;
            return this;
        }

        @Override
        public OfPlatform priority(int priority) {
            if (priority < MIN_PRIORITY || priority > MAX_PRIORITY) {
                throw new IllegalArgumentException();
            }
            this.priority = priority;
            return this;
        }

        @Override
        public OfPlatform stackSize(long stackSize) {
            if (stackSize < 0) {
                throw new IllegalArgumentException();
            }
            return this;
        }

        @Override
        Thread make(Runnable task) {
            String chosen = nextName();
            boolean isDaemon = daemon < 0 ? inheritedDaemon() : daemon == 1;
            int chosenPriority = priority != 0 ? priority : inheritedPriority();
            Thread parent = Thread.currentThread();
            Thread thread = new Thread(task, chosen, false, isDaemon, chosenPriority, nextId(),
                    parent.group);
            thread.virtualGroup = parent.virtualGroup;
            return configure(thread);
        }
    }

    private static final class VirtualBuilder extends Common implements Builder.OfVirtual {
        VirtualBuilder() {
            super(new Naming(""));
        }

        @Override
        public OfVirtual name(String name) {
            setName(name);
            return this;
        }

        @Override
        public OfVirtual name(String prefix, long start) {
            setName(prefix, start);
            return this;
        }

        @Override
        public OfVirtual inheritInheritableThreadLocals(boolean inherit) {
            this.inherit = inherit;
            return this;
        }

        @Override
        public OfVirtual uncaughtExceptionHandler(UncaughtExceptionHandler ueh) {
            setHandler(ueh);
            return this;
        }

        @Override
        Thread make(Runnable task) {
            return configure(new Thread(task, nextName(), true, true, NORM_PRIORITY, nextId(), null));
        }
    }
}
