package java.util.concurrent.locks;

import java.io.Serializable;
import java.util.concurrent.TimeUnit;
import brolga.internal.OneThreadWaits;
import brolga.internal.Threads;
import brolga.internal.WaitQueue;

/**
 * A reentrant lock. In a program whose threads run as tasks, a thread that cannot take it waits
 * in a first-come queue ({@link WaitQueue}) and parks with this lock as its blocker. A release
 * readies the first waiter. A fair lock lets waiters go first, except to an untimed
 * {@code tryLock}; a nonfair one goes to whichever thread asks while it is free.
 *
 * <p>In a program with one thread, only a shutdown hook can be another thread, and it sees a lock
 * the main thread still holds as held by someone else. There a call that would wait for good
 * throws an {@link Error} (see {@link OneThreadWaits}), and one with a time limit sleeps and then
 * gives up.
 */
public class ReentrantLock implements Lock, Serializable {
    private final boolean fair;
    private Thread owner;
    private int holds;
    /** The threads waiting for this lock, made by the first one; only a cooperative program has any. */
    private WaitQueue queue;

    public ReentrantLock() {
        this(false);
    }

    public ReentrantLock(boolean fair) {
        this.fair = fair;
    }

    /** The {@link Error} the API documents for a hold past the largest {@code int}. */
    static Error tooManyHolds() {
        return new Error("Maximum lock count exceeded");
    }

    /** Takes the lock if it is free or already held by the running thread. */
    private boolean acquire() {
        Thread current = Thread.currentThread();
        if (owner == current) {
            if (holds == Integer.MAX_VALUE) {
                throw tooManyHolds();
            }
            holds++;
            return true;
        }
        if (owner != null) {
            return false;
        }
        owner = current;
        holds = 1;
        return true;
    }

    /**
     * Takes the lock for a thread that is not queued: a hold more if it has the lock, or the lock
     * if it is free and nobody waits, or if the lock is nonfair or {@code barge} is set.
     */
    private boolean enter(boolean barge) {
        Thread current = Thread.currentThread();
        if (owner == current) {
            if (holds == Integer.MAX_VALUE) {
                throw tooManyHolds();
            }
            holds++;
            return true;
        }
        if (owner != null || !(barge || !fair || queue == null || queue.isEmpty())) {
            return false;
        }
        owner = current;
        holds = 1;
        return true;
    }

    /** Takes the lock for the first waiter, if it is free. */
    private boolean takeFree() {
        if (owner != null) {
            return false;
        }
        owner = Thread.currentThread();
        holds = 1;
        return true;
    }

    private WaitQueue queue() {
        if (queue == null) {
            queue = new WaitQueue();
        }
        return queue;
    }

    @Override
    public void lock() {
        if (Threads.cooperative()) {
            if (!enter(false)) {
                queue().awaitUninterruptibly(false, this::takeFree, this);
            }
            return;
        }
        lockAlone();
    }

    /** {@link #lock} in a program with one thread, which no override of the program's runs. */
    private void lockAlone() {
        if (!acquire()) {
            throw OneThreadWaits.forever("ReentrantLock.lock");
        }
    }

    @Override
    public void lockInterruptibly() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (Threads.cooperative()) {
            if (!enter(false)) {
                queue().await(false, this::takeFree, this, true, false, 0);
            }
            return;
        }
        lockAlone();
    }

    @Override
    public boolean tryLock() {
        if (Threads.cooperative()) {
            return enter(true);
        }
        return acquire();
    }

    @Override
    public boolean tryLock(long timeout, TimeUnit unit) throws InterruptedException {
        long nanos = unit.toNanos(timeout);
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        if (Threads.cooperative()) {
            return enter(false) || queue().await(false, this::takeFree, this, true, true, nanos);
        }
        if (acquire()) {
            return true;
        }
        OneThreadWaits.pause(nanos);
        return false;
    }

    @Override
    public void unlock() {
        if (owner != Thread.currentThread()) {
            throw new IllegalMonitorStateException();
        }
        if (--holds == 0) {
            owner = null;
            if (Threads.cooperative()) {
                wakeFirst();
            }
        }
    }

    /**
     * Readies the first waiter once the lock is free. The store that frees it stays in each
     * caller, so a program with one thread inlines it as before.
     */
    private void wakeFirst() {
        if (queue != null) {
            queue.wakeFirst();
        }
    }

    @Override
    public Condition newCondition() {
        return new LockCondition(this, ReentrantLock.class, new LockCondition.Holder() {
            @Override
            public boolean heldByCurrentThread() {
                return owner == Thread.currentThread();
            }

            @Override
            public int releaseAll() {
                int held = holds;
                owner = null;
                holds = 0;
                if (Threads.cooperative()) {
                    wakeFirst();
                }
                return held;
            }

            @Override
            public WaitQueue.Node transfer(Thread thread) {
                return queue().add(thread, false);
            }

            @Override
            public void reacquire(int count, WaitQueue.Node node) {
                if (Threads.cooperative()) {
                    if (node != null) {
                        queue.awaitUninterruptibly(node, ReentrantLock.this::takeFree, ReentrantLock.this);
                    } else if (!enter(false)) {
                        queue().awaitUninterruptibly(false, ReentrantLock.this::takeFree, ReentrantLock.this);
                    }
                }
                owner = Thread.currentThread();
                holds = count;
            }
        });
    }

    public int getHoldCount() {
        return owner == Thread.currentThread() ? holds : 0;
    }

    public boolean isHeldByCurrentThread() {
        return owner == Thread.currentThread();
    }

    public boolean isLocked() {
        return owner != null;
    }

    public final boolean isFair() {
        return fair;
    }

    protected Thread getOwner() {
        return owner;
    }

    public final boolean hasQueuedThreads() {
        return getQueueLength() > 0;
    }

    public final boolean hasQueuedThread(Thread thread) {
        if (thread == null) {
            throw new NullPointerException();
        }
        if (Threads.cooperative()) {
            return queue != null && queue.contains(thread);
        }
        return false;
    }

    public final int getQueueLength() {
        if (Threads.cooperative()) {
            return queue == null ? 0 : queue.size();
        }
        return 0;
    }

    public boolean hasWaiters(Condition condition) {
        return LockCondition.checkWaiting(this, ReentrantLock.class, condition).waiting() > 0;
    }

    public int getWaitQueueLength(Condition condition) {
        return LockCondition.checkWaiting(this, ReentrantLock.class, condition).waiting();
    }

    @Override
    public String toString() {
        // super.toString calls hashCode, so it runs before the owner is read.
        String identity = super.toString();
        Thread holder = owner;
        return identity + (holder == null ? "[Unlocked]" : "[Locked by thread " + holder.getName() + "]");
    }
}
