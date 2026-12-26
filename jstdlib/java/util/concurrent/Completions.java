package java.util.concurrent;

import java.util.concurrent.locks.LockSupport;
import brolga.internal.OneThreadWaits;
import brolga.internal.Threads;

/**
 * One future's completions, newest first, and the waits for it. No thread is preempted, so a
 * method here holds together up to its next call that can switch.
 */
final class Completions {
    /** A thread parked until the future completes. */
    private static final class Waiter extends Completion {
        private final Thread thread = Thread.currentThread();

        @Override
        Completions fire() {
            LockSupport.unpark(thread);
            return null;
        }
    }

    /** A thread whose pool starts another worker while it is parked here. */
    interface PoolThread {
        void parking();

        void parked();
    }

    /** The pool the running thread belongs to; null until a pool that needs to know exists. */
    static ThreadLocal<PoolThread> poolThread;

    /** The next to fire. */
    private Completion head;
    private boolean fired;

    void add(Completion completion) {
        completion.next = head;
        if (head != null) {
            head.prev = completion;
        }
        head = completion;
    }

    private void remove(Completion completion) {
        if (completion.prev == null) {
            head = completion.next;
        } else {
            completion.prev.next = completion.next;
        }
        if (completion.next != null) {
            completion.next.prev = completion.prev;
        }
        completion.prev = null;
        completion.next = null;
    }

    /** How many stages and waiting threads depend on the future. */
    int size() {
        int count = 0;
        for (Completion c = head; c != null; c = c.next) {
            count++;
        }
        return count;
    }

    /**
     * Readies the waiting threads, then runs the other completions, the last added first. A future
     * completed by one of them hands its own back: they run next, the first added first. That is
     * the order the JDK's futures are seen to run in, and it takes no stack for a long chain.
     *
     * <p>A second call while one is running takes the next completions from the same list.
     */
    void fireAll() {
        fired = true;
        wakeWaiters();
        Completion next;
        while ((next = head) != null) {
            remove(next);
            Completions then = next.fire();
            if (then != null) {
                then.fired = true;
                then.wakeWaiters();
                takeOver(then);
            }
        }
    }

    /** Readies the waiting threads in the order they came. */
    private void wakeWaiters() {
        Completion c = head;
        if (c == null) {
            return;
        }
        while (c.next != null) {
            c = c.next;
        }
        while (c != null) {
            Completion newer = c.prev;
            if (c instanceof Waiter) {
                remove(c);
                c.fire();
            }
            c = newer;
        }
    }

    /** Moves all of {@code other} to the front of this list, which reverses it. */
    private void takeOver(Completions other) {
        Completion c;
        while ((c = other.head) != null) {
            other.remove(c);
            add(c);
        }
    }

    /**
     * Parks until {@link #fireAll}, or for at most {@code nanos} when {@code timed}, and returns
     * whether it was called. An interrupt throws. In a program with one thread nothing else can
     * complete the future: a timed wait sleeps, and an untimed one is a deadlock.
     */
    boolean await(Object blocker, boolean timed, long nanos) throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (timed && nanos <= 0) {
            return fired;
        }
        if (Threads.cooperative()) {
            long end = timed ? System.nanoTime() + nanos : 0;
            Waiter waiter = new Waiter();
            add(waiter);
            while (!fired) {
                long left = timed ? end - System.nanoTime() : 0;
                if (timed && left <= 0) {
                    remove(waiter);
                    return false;
                }
                park(blocker, left);
                if (Thread.interrupted()) {
                    if (fired) {
                        Thread.currentThread().interrupt();
                        return true;
                    }
                    remove(waiter);
                    throw new InterruptedException();
                }
            }
            return true;
        }
        if (timed) {
            OneThreadWaits.pause(nanos);
            return false;
        }
        throw OneThreadWaits.deadlock();
    }

    /** Waits as {@link #await} does with no time limit, and keeps an interrupt for the caller. */
    void awaitUninterruptibly(Object blocker) {
        boolean interrupted = false;
        while (!fired) {
            try {
                await(blocker, false, 0);
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Parks for {@code nanos}, or with no time limit when it is 0. */
    static void park(Object blocker, long nanos) {
        PoolThread pooled = poolThread == null ? null : poolThread.get();
        if (pooled != null) {
            pooled.parking();
        }
        try {
            if (nanos == 0) {
                LockSupport.park(blocker);
            } else {
                LockSupport.parkNanos(blocker, nanos);
            }
        } finally {
            if (pooled != null) {
                pooled.parked();
            }
        }
    }
}
