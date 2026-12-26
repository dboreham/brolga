package java.util.concurrent.locks;

import java.io.Serializable;
import java.util.IdentityHashMap;
import java.util.concurrent.TimeUnit;
import brolga.internal.OneThreadWaits;
import brolga.internal.Threads;
import brolga.internal.WaitQueue;

/**
 * A reentrant read-write lock. In a program whose threads run as tasks, a thread that cannot take
 * a lock waits in one first-come queue ({@link WaitQueue}) with this lock as its blocker, and
 * readers at the front go in together. A reader that holds no read lock waits behind a queued
 * writer in both modes, so writers do not starve; a fair writer also waits behind every queued
 * thread. An untimed {@code tryLock} takes a free lock whoever waits. Taking the write lock while
 * holding a read lock waits for good, as on the JVM.
 *
 * <p>In a program with one thread, only a shutdown hook can be another thread, and it sees the
 * main thread's holds as held by someone else. There a call that would wait for good throws an
 * {@link Error} (see {@link OneThreadWaits}), and one with a time limit sleeps and then gives up.
 */
public class ReentrantReadWriteLock implements ReadWriteLock, Serializable {
    private final boolean fair;
    private final ReadLock readerLock;
    private final WriteLock writerLock;

    private Thread writer;
    private int writeHolds;
    private int readers;
    /**
     * How many read locks each thread holds, as one-element arrays. A thread is found by its
     * identity, so no {@code hashCode} or {@code equals} of the program's runs.
     */
    private final IdentityHashMap<Thread, int[]> readHolds = new IdentityHashMap<>();
    /** The threads waiting for a lock, made by the first one; only a cooperative program has any. */
    private WaitQueue queue;

    public ReentrantReadWriteLock() {
        this(false);
    }

    public ReentrantReadWriteLock(boolean fair) {
        this.fair = fair;
        this.readerLock = new ReadLock(this);
        this.writerLock = new WriteLock(this);
    }

    @Override
    public WriteLock writeLock() {
        return writerLock;
    }

    @Override
    public ReadLock readLock() {
        return readerLock;
    }

    /** Takes a read lock unless another thread holds the write lock. */
    private boolean acquireRead() {
        Thread current = Thread.currentThread();
        if (writer != null && writer != current) {
            return false;
        }
        if (readers == Integer.MAX_VALUE) {
            throw ReentrantLock.tooManyHolds();
        }
        readers++;
        int[] count = readHolds.get(current);
        if (count == null) {
            readHolds.put(current, new int[] {1});
        } else {
            count[0]++;
        }
        return true;
    }

    /** Takes the write lock if nobody holds a lock, or the running thread holds the write lock. */
    private boolean acquireWrite() {
        Thread current = Thread.currentThread();
        if (writer == current) {
            if (writeHolds == Integer.MAX_VALUE) {
                throw ReentrantLock.tooManyHolds();
            }
            writeHolds++;
            return true;
        }
        if (writer != null || readers > 0) {
            return false;
        }
        writer = current;
        writeHolds = 1;
        return true;
    }

    private WaitQueue queue() {
        if (queue == null) {
            queue = new WaitQueue();
        }
        return queue;
    }

    /**
     * Takes a read lock for a thread that is not queued. One that holds a read or the write lock
     * goes in whenever no other thread writes; another also waits behind a queued writer, unless
     * {@code barge} is set.
     */
    private boolean enterRead(boolean barge) {
        Thread current = Thread.currentThread();
        boolean holds = writer == current || readHolds.containsKey(current);
        if (writer != null && writer != current) {
            return false;
        }
        if (!holds && !barge && queue != null && queue.hasExclusive()) {
            return false;
        }
        return acquireRead();
    }

    /** Takes the write lock for a thread that is not queued; a fair one lets waiters go first. */
    private boolean enterWrite(boolean barge) {
        if (writer != Thread.currentThread() && fair && !barge && queue != null && !queue.isEmpty()) {
            return false;
        }
        return acquireWrite();
    }

    /** Readies the first waiter once a lock it may want comes free. */
    private void released() {
        if (Threads.cooperative()) {
            if (queue != null) {
                queue.wakeFirst();
            }
        }
    }

    public final boolean isFair() {
        return fair;
    }

    protected Thread getOwner() {
        return writer;
    }

    public int getReadLockCount() {
        return readers;
    }

    public boolean isWriteLocked() {
        return writer != null;
    }

    public boolean isWriteLockedByCurrentThread() {
        return writer == Thread.currentThread();
    }

    public int getWriteHoldCount() {
        return writer == Thread.currentThread() ? writeHolds : 0;
    }

    public int getReadHoldCount() {
        int[] count = readHolds.get(Thread.currentThread());
        return count == null ? 0 : count[0];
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
        return LockCondition.checkWaiting(this, ReentrantReadWriteLock.class, condition).waiting() > 0;
    }

    public int getWaitQueueLength(Condition condition) {
        return LockCondition.checkWaiting(this, ReentrantReadWriteLock.class, condition).waiting();
    }

    @Override
    public String toString() {
        return super.toString() + "[Write locks = " + writeHolds + ", Read locks = " + readers + "]";
    }

    public static class ReadLock implements Lock, Serializable {
        private final ReentrantReadWriteLock lock;

        protected ReadLock(ReentrantReadWriteLock lock) {
            if (lock == null) {
                throw new NullPointerException();
            }
            this.lock = lock;
        }

        @Override
        public void lock() {
            if (Threads.cooperative()) {
                if (!lock.enterRead(false)) {
                    lock.queue().awaitUninterruptibly(true, lock::acquireRead, lock);
                }
                return;
            }
            lockAlone();
        }

        /** {@link #lock} in a program with one thread, which no override of the program's runs. */
        private void lockAlone() {
            if (!lock.acquireRead()) {
                throw OneThreadWaits.forever("ReentrantReadWriteLock.ReadLock.lock");
            }
        }

        @Override
        public void lockInterruptibly() throws InterruptedException {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (Threads.cooperative()) {
                if (!lock.enterRead(false)) {
                    lock.queue().await(true, lock::acquireRead, lock, true, false, 0);
                }
                return;
            }
            lockAlone();
        }

        @Override
        public boolean tryLock() {
            if (Threads.cooperative()) {
                return lock.enterRead(true);
            }
            return lock.acquireRead();
        }

        @Override
        public boolean tryLock(long timeout, TimeUnit unit) throws InterruptedException {
            long nanos = unit.toNanos(timeout);
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (Threads.cooperative()) {
                return lock.enterRead(false)
                        || lock.queue().await(true, lock::acquireRead, lock, true, true, nanos);
            }
            if (lock.acquireRead()) {
                return true;
            }
            OneThreadWaits.pause(nanos);
            return false;
        }

        @Override
        public void unlock() {
            int[] count = lock.readHolds.get(Thread.currentThread());
            if (count == null) {
                throw new IllegalMonitorStateException(
                        "attempt to unlock read lock, not locked by current thread");
            }
            lock.readers--;
            if (--count[0] == 0) {
                lock.readHolds.remove(Thread.currentThread());
            }
            if (lock.readers == 0) {
                lock.released();
            }
        }

        @Override
        public Condition newCondition() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String toString() {
            return super.toString() + "[Read locks = " + lock.readers + "]";
        }
    }

    public static class WriteLock implements Lock, Serializable {
        private final ReentrantReadWriteLock lock;

        protected WriteLock(ReentrantReadWriteLock lock) {
            if (lock == null) {
                throw new NullPointerException();
            }
            this.lock = lock;
        }

        @Override
        public void lock() {
            if (Threads.cooperative()) {
                if (!lock.enterWrite(false)) {
                    lock.queue().awaitUninterruptibly(false, lock::acquireWrite, lock);
                }
                return;
            }
            lockAlone();
        }

        /** {@link #lock} in a program with one thread, which no override of the program's runs. */
        private void lockAlone() {
            if (!lock.acquireWrite()) {
                throw OneThreadWaits.forever("ReentrantReadWriteLock.WriteLock.lock");
            }
        }

        @Override
        public void lockInterruptibly() throws InterruptedException {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (Threads.cooperative()) {
                if (!lock.enterWrite(false)) {
                    lock.queue().await(false, lock::acquireWrite, lock, true, false, 0);
                }
                return;
            }
            lockAlone();
        }

        @Override
        public boolean tryLock() {
            if (Threads.cooperative()) {
                return lock.enterWrite(true);
            }
            return lock.acquireWrite();
        }

        @Override
        public boolean tryLock(long timeout, TimeUnit unit) throws InterruptedException {
            long nanos = unit.toNanos(timeout);
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (Threads.cooperative()) {
                return lock.enterWrite(false)
                        || lock.queue().await(false, lock::acquireWrite, lock, true, true, nanos);
            }
            if (lock.acquireWrite()) {
                return true;
            }
            OneThreadWaits.pause(nanos);
            return false;
        }

        @Override
        public void unlock() {
            if (lock.writer != Thread.currentThread()) {
                throw new IllegalMonitorStateException();
            }
            if (--lock.writeHolds == 0) {
                lock.writer = null;
                lock.released();
            }
        }

        @Override
        public Condition newCondition() {
            return new LockCondition(lock, ReentrantReadWriteLock.class, new LockCondition.Holder() {
                @Override
                public boolean heldByCurrentThread() {
                    return lock.writer == Thread.currentThread();
                }

                @Override
                public int releaseAll() {
                    int held = lock.writeHolds;
                    lock.writer = null;
                    lock.writeHolds = 0;
                    lock.released();
                    return held;
                }

                @Override
                public WaitQueue.Node transfer(Thread thread) {
                    return lock.queue().add(thread, false);
                }

                @Override
                public void reacquire(int count, WaitQueue.Node node) {
                    if (Threads.cooperative()) {
                        if (node != null) {
                            lock.queue.awaitUninterruptibly(node, lock::acquireWrite, lock);
                        } else if (!lock.enterWrite(false)) {
                            lock.queue().awaitUninterruptibly(false, lock::acquireWrite, lock);
                        }
                    }
                    lock.writer = Thread.currentThread();
                    lock.writeHolds = count;
                }
            });
        }

        public boolean isHeldByCurrentThread() {
            return lock.isWriteLockedByCurrentThread();
        }

        public int getHoldCount() {
            return lock.getWriteHoldCount();
        }

        @Override
        public String toString() {
            // super.toString calls hashCode, so it runs before the writer is read.
            String identity = super.toString();
            Thread holder = lock.writer;
            return identity + (holder == null ? "[Unlocked]" : "[Locked by thread " + holder.getName() + "]");
        }
    }
}
