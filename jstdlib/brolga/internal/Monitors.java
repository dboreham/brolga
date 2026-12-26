package brolga.internal;

/**
 * {@code Object.wait}, {@code notify} and {@code notifyAll}, and {@code Thread.holdsLock}. Each
 * takes the receiver first. A program that reaches any of them runs its code as tasks, so the
 * runtime tracks who holds each monitor.
 *
 * <p>The order of the checks follows what the JVM prints: the timeout arguments, then
 * ownership, then a pending interrupt.
 */
public final class Monitors {
    private static final int DONE = 0;
    private static final int NOT_OWNER = 1;
    private static final int INTERRUPTED = 2;

    private Monitors() {
    }

    public static void wait(Object monitor) throws InterruptedException {
        waitMillis(monitor, 0, false);
    }

    public static void wait(Object monitor, long timeoutMillis) throws InterruptedException {
        if (timeoutMillis < 0) {
            throw new IllegalArgumentException("timeout value is negative");
        }
        waitMillis(monitor, timeoutMillis, false);
    }

    public static void wait(Object monitor, long timeoutMillis, int nanos)
            throws InterruptedException {
        if (timeoutMillis < 0) {
            throw new IllegalArgumentException("timeoutMillis value is negative");
        }
        if (nanos < 0 || nanos > 999_999) {
            throw new IllegalArgumentException("nanosecond timeout value out of range");
        }
        // The runtime waits in whole milliseconds, so a part of one counts as one.
        long roundedUp = timeoutMillis + (nanos > 0 ? 1 : 0);
        // The sum turns negative past the largest long, which then stands for it.
        waitMillis(monitor, roundedUp < 0 ? Long.MAX_VALUE : roundedUp, false);
    }

    /**
     * The wait of a platform {@code Thread.join} on {@code thread}'s monitor: {@code wait} on
     * it, which the deadlock report names as a join.
     */
    public static void join(Object thread, long timeoutMillis) throws InterruptedException {
        waitMillis(thread, timeoutMillis, true);
    }

    public static void notify(Object monitor) {
        if (notify0(monitor) == NOT_OWNER) {
            throw notOwner();
        }
    }

    public static void notifyAll(Object monitor) {
        if (notifyAll0(monitor) == NOT_OWNER) {
            throw notOwner();
        }
    }

    public static boolean holdsLock(Object monitor) {
        if (monitor == null) {
            throw new NullPointerException();
        }
        return holdsLock0(monitor) != 0;
    }

    /**
     * Waits up to {@code timeoutMillis}, or until notified when it is 0. An interrupt that came
     * before the call ends it at once, after the ownership check.
     */
    private static void waitMillis(Object monitor, long timeoutMillis, boolean joining)
            throws InterruptedException {
        if (holdsLock0(monitor) == 0) {
            throw notOwner();
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        int result = joining ? join0(monitor, timeoutMillis) : wait0(monitor, timeoutMillis);
        if (result == NOT_OWNER) {
            throw notOwner();
        }
        if (result == INTERRUPTED) {
            throw new InterruptedException();
        }
    }

    private static IllegalMonitorStateException notOwner() {
        return new IllegalMonitorStateException("current thread is not owner");
    }

    private static native int wait0(Object monitor, long timeoutMillis);

    private static native int join0(Object thread, long timeoutMillis);

    private static native int notify0(Object monitor);

    private static native int notifyAll0(Object monitor);

    private static native int holdsLock0(Object monitor);
}
