package java.lang.ref;

import brolga.internal.Scheduler;
import brolga.internal.ShutdownHooks;
import brolga.internal.Threads;

/**
 * The references handed over by the collector or by {@link Reference#enqueue}, until the program
 * polls them. The collector calls no Java code: it sets cleared references aside, and each
 * method that could observe a queue first moves them into their queues.
 */
public class ReferenceQueue<T> {
    /**
     * What the last waiting reference holds as its next, so that a waiting reference never holds
     * null, which means it was taken out, or a queue, which means it has not been added.
     */
    static final Object END = new Object();

    /** The reference added last and not yet polled, or null. */
    private Reference<?> newest;

    public ReferenceQueue() {
    }

    public Reference<? extends T> poll() {
        return take();
    }

    /**
     * {@link #poll} for the waits, which call no override of it (fixture ReferenceRemoveIgnoresPoll):
     * one could let another thread fill the queue between this look and the wait.
     */
    @SuppressWarnings("unchecked")
    private Reference<? extends T> take() {
        drain();
        Reference<?> taken = newest;
        if (taken != null) {
            Object next = taken.queue;
            newest = next == END ? null : (Reference<?>) next;
            taken.queue = null;
        }
        return (Reference<? extends T>) taken;
    }

    /**
     * Links {@code reference}, unless it is no longer waiting to be added to this queue. No call
     * and no loop before the link, so nothing runs between the test and the link.
     */
    final boolean add(Reference<?> reference) {
        if (reference.queue != this) {
            return false;
        }
        reference.queue = newest == null ? END : newest;
        newest = reference;
        if (Threads.cooperative()) {
            Scheduler.queueFilled(this);
        }
        return true;
    }

    /**
     * Waits for a reference. A queue that holds one gives it even to an interrupted thread, whose
     * status stays, here and with a time (fixture ReferenceRemove).
     */
    public Reference<? extends T> remove() throws InterruptedException {
        if (!Threads.cooperative()) {
            return removeAlone(0);
        }
        while (true) {
            Reference<? extends T> taken = take();
            if (taken != null) {
                return taken;
            }
            if (Scheduler.awaitQueue(this, 0) == Scheduler.INTERRUPTED) {
                throw new InterruptedException();
            }
        }
    }

    /**
     * Waits up to {@code timeout} milliseconds, or as {@link #remove()} when it is 0, and gives
     * null when they pass. A negative time is refused before the queue or the interrupt is looked
     * at (fixture ReferenceRemove).
     */
    public Reference<? extends T> remove(long timeout) throws InterruptedException {
        if (timeout < 0) {
            throw new IllegalArgumentException("Negative timeout value");
        }
        if (timeout == 0) {
            return remove();
        }
        if (!Threads.cooperative()) {
            return removeAlone(timeout);
        }
        long start = System.nanoTime();
        long length = timeout > Long.MAX_VALUE / 1_000_000 ? Long.MAX_VALUE : timeout * 1_000_000;
        while (true) {
            Reference<? extends T> taken = take();
            if (taken != null) {
                return taken;
            }
            long left = length - (System.nanoTime() - start);
            if (left <= 0) {
                return null;
            }
            if (Scheduler.awaitQueue(this, left) == Scheduler.INTERRUPTED) {
                throw new InterruptedException();
            }
        }
    }

    /**
     * {@link #remove(long)} in a program without threads, where only a collection can fill the
     * queue while the caller waits, and nothing can once it has run.
     */
    private Reference<? extends T> removeAlone(long timeout) throws InterruptedException {
        Reference<? extends T> taken = take();
        if (taken != null) {
            return taken;
        }
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        System.gc();
        taken = take();
        if (taken != null) {
            return taken;
        }
        if (timeout == 0) {
            ShutdownHooks.waitsForever(Thread.currentThread(), "waiting in ReferenceQueue.remove");
        }
        Thread.sleep(timeout);
        return take();
    }

    /** Whether a reference is here to be taken, the collector's cleared ones moved in first. */
    final boolean hasWaiting() {
        drain();
        return newest != null;
    }

    /** Moves every reference the collector has cleared into its queue. */
    static void drain() {
        for (Reference<?> next = takeCleared(); next != null; next = takeCleared()) {
            if (next.queue instanceof ReferenceQueue<?> registered) {
                registered.add(next);
            }
        }
    }

    private static native Reference<?> takeCleared();
}
