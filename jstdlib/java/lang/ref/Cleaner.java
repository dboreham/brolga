package java.lang.ref;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadFactory;

/**
 * Runs an action once an object is phantom reachable, on a daemon thread of this cleaner, or when
 * {@link Cleanable#clean} is called, whichever comes first.
 *
 * <p>The cleaner's thread gets a turn only where the running thread blocks or yields, and
 * {@link #register} yields when the thread has something to take.
 */
public final class Cleaner {
    /** One registered action. */
    public interface Cleanable {
        /** Runs the action on the calling thread, unless it has run or is running. */
        void clean();
    }

    /** The number in the name of the next thread {@link #create()} makes. */
    private static int threads;

    /** What the thread works on. It holds no reference to the cleaner, which must be able to go. */
    private final Keeper keeper = new Keeper();

    private Cleaner() {
    }

    /** The thread's name and priority are those the probe CleanerContract prints on the JVM. */
    public static Cleaner create() {
        return create(task -> {
            // It takes no inheritable thread locals (fixture CleanerContract).
            Thread thread = new Thread(null, task, "Cleaner-" + threads++, 0, false);
            thread.setPriority(8);
            return thread;
        });
    }

    public static Cleaner create(ThreadFactory threadFactory) {
        Objects.requireNonNull(threadFactory, "threadFactory");
        Cleaner cleaner = new Cleaner();
        cleaner.keeper.owner = new PhantomReference<>(cleaner, cleaner.keeper.queue);
        Thread thread = threadFactory.newThread(cleaner.keeper);
        // A started thread refuses one of these two with IllegalThreadStateException.
        thread.setDaemon(true);
        thread.start();
        return cleaner;
    }

    public Cleanable register(Object obj, Runnable action) {
        Objects.requireNonNull(obj, "obj");
        Objects.requireNonNull(action, "action");
        // A loop that registers and never blocks would otherwise pile actions up for good. Nothing
        // of this cleaner is half changed here (fixture CleanerNeverBlocks).
        if (keeper.queue.hasWaiting()) {
            Thread.yield();
        }
        Cleanable cleanable = keeper.add(obj, action);
        // The documentation keeps obj reachable until register returns, hence the fence.
        Reference.reachabilityFence(obj);
        return cleanable;
    }

    /**
     * The thread's two reasons to stay, as the class documentation gives them: the cleaner is
     * reachable, or an action has yet to complete. The entries not yet cleaned are held here,
     * since a reference that is itself unreachable is never queued. Nothing that blocks or yields
     * comes between the writes of one change, so no other thread sees it half made.
     */
    private static final class Keeper implements Runnable {
        private final ReferenceQueue<Object> queue = new ReferenceQueue<>();
        /** Queued once the cleaner is phantom reachable. */
        private PhantomReference<Cleaner> owner;
        private boolean ownerGone;
        /**
         * Queued to wake the thread when the last action completes after the cleaner has gone. It
         * is made in advance, so that {@code clean} need allocate nothing for it.
         */
        private final PhantomReference<Object> emptied = new PhantomReference<>(null, queue);

        /** The registrations that no call has cleaned. */
        private final Set<Pending> held = new HashSet<>();
        /** The registrations whose action has not completed: those held and those running. */
        private int unfinished;

        Pending add(Object obj, Runnable action) {
            Pending pending = new Pending(this, obj, action);
            held.add(pending);
            unfinished++;
            return pending;
        }

        @Override
        public void run() {
            while (!ownerGone || unfinished > 0) {
                handle(awaitNext());
            }
        }

        /** The next queued reference. An interrupt does not end the wait (fixture CleanerCollected). */
        private Reference<?> awaitNext() {
            while (true) {
                try {
                    return queue.remove();
                } catch (InterruptedException ignored) {
                    // Only the two reasons above end the thread.
                }
            }
        }

        /** Takes note that the cleaner has gone, or runs an entry's action. */
        private void handle(Reference<?> taken) {
            if (taken == owner) {
                ownerGone = true;
            } else if (taken instanceof Pending pending) {
                try {
                    pending.clean();
                } catch (Throwable ignored) {
                    // The documentation has every exception of an action ignored.
                }
            }
        }
    }

    /**
     * One registered action. What the reference methods do on one is what the fixture CleanerContract
     * prints on the JVM: only {@code refersTo} answers.
     */
    private static final class Pending extends PhantomReference<Object> implements Cleanable {
        private final Keeper keeper;
        private final Runnable action;

        Pending(Keeper keeper, Object obj, Runnable action) {
            super(obj, keeper.queue);
            this.keeper = keeper;
            this.action = action;
        }

        @Override
        public void clean() {
            if (!keeper.held.remove(this)) {
                return;
            }
            // The JVM's refers to nothing from here on, during the action too (fixture CleanerContract).
            super.clear();
            try {
                action.run();
            } finally {
                // The documentation keeps the thread until the actions have completed.
                if (--keeper.unfinished == 0 && keeper.ownerGone) {
                    keeper.emptied.enqueue();
                }
            }
        }

        @Override
        public Object get() {
            throw new UnsupportedOperationException("get");
        }

        @Override
        public boolean isEnqueued() {
            throw new UnsupportedOperationException("isEnqueued");
        }

        @Override
        public boolean enqueue() {
            throw new UnsupportedOperationException("enqueue");
        }

        @Override
        public void clear() {
            throw new UnsupportedOperationException("clear");
        }
    }
}
