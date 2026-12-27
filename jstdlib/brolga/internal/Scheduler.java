package brolga.internal;

/**
 * The scheduler's entries that {@code Thread} uses in a program that runs its threads as tasks.
 * A live task is named by its handle, a number the runtime gives at the start that no later task
 * reuses.
 */
public final class Scheduler {
    /** What {@link #sleep} and {@link #join} report. */
    public static final int DONE = 0;
    public static final int TIMED_OUT = 1;
    public static final int INTERRUPTED = 2;

    private Scheduler() {
    }

    /**
     * Starts a task that runs {@code thread}, at the tail of the ready queue, and returns its
     * handle. The caller keeps running. Throws {@code OutOfMemoryError} when the system refuses
     * a stack, with nothing started.
     */
    public static native long start(Thread thread, boolean daemon, boolean interrupted);

    /**
     * Starts {@code hook} as a shutdown hook's task, which the end of the process waits for,
     * and returns its handle. Called only once the shutdown has begun.
     */
    public static native long startHook(Thread hook, boolean daemon, boolean interrupted);

    /** The running task's handle. */
    public static native long current();

    /** The task-table slots to inspect for live Java threads. */
    public static native long liveThreadSlots();

    /** The Java thread in a slot, or null for an empty or internal task slot. */
    public static native Thread liveThreadSlot(long slot);

    /** Lets the ready tasks run, then returns. Returns at once when none is ready. */
    public static native void yieldNow();

    /** What {@link #awaitQueue} reports besides {@link #TIMED_OUT} and {@link #INTERRUPTED}. */
    public static final int WOKEN = 0;

    /**
     * Waits for something to be added to the {@code ReferenceQueue} {@code queue}, or for
     * references the collector has cleared, for {@code nanos} or with no time limit when it is 0.
     * It may also wake for nothing: {@link #WOKEN}, {@link #TIMED_OUT}, or {@link #INTERRUPTED}
     * with the status cleared.
     */
    public static native int awaitQueue(Object queue, long nanos);

    /** Wakes the threads that wait on {@code queue}, after something was added to it. */
    public static native void queueFilled(Object queue);

    /** Sleeps for {@code nanos}: {@link #DONE}, or {@link #INTERRUPTED} with the status cleared. */
    public static native int sleep(long nanos);

    /**
     * Waits until the task {@code handle} ends, or for {@code nanos} when it is positive:
     * {@link #DONE}, {@link #TIMED_OUT}, or {@link #INTERRUPTED} with the status cleared.
     */
    public static native int join(long handle, long nanos);

    /**
     * Parks the running task for up to {@code nanos}, or with no time limit when it is 0. Returns
     * at once when it holds a permit, which it takes, or is interrupted, whose status it keeps.
     */
    public static native void park(long nanos);

    /** Ends the park of the task {@code handle}, or gives it a permit. */
    public static native void unpark(long handle);

    public static native void interrupt(long handle);

    public static native boolean isInterrupted(long handle);

    /** Returns the running task's interrupt status and clears it. */
    public static native boolean takeInterrupt();

    /** The ordinal of the {@code Thread.State} of the task {@code handle}. */
    public static native int state(long handle);
}
