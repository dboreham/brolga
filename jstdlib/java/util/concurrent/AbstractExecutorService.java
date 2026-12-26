package java.util.concurrent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.LockSupport;

public abstract class AbstractExecutorService implements ExecutorService {
    public AbstractExecutorService() {
    }

    protected <T> RunnableFuture<T> newTaskFor(Runnable runnable, T value) {
        return new FutureTask<>(runnable, value);
    }

    protected <T> RunnableFuture<T> newTaskFor(Callable<T> callable) {
        return new FutureTask<>(callable);
    }

    @Override
    public Future<?> submit(Runnable task) {
        Objects.requireNonNull(task, "task");
        RunnableFuture<Void> future = newTaskFor(task, null);
        execute(future);
        return future;
    }

    @Override
    public <T> Future<T> submit(Runnable task, T result) {
        Objects.requireNonNull(task, "task");
        RunnableFuture<T> future = newTaskFor(task, result);
        execute(future);
        return future;
    }

    @Override
    public <T> Future<T> submit(Callable<T> task) {
        Objects.requireNonNull(task, "task");
        RunnableFuture<T> future = newTaskFor(task);
        execute(future);
        return future;
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks)
            throws InterruptedException {
        return all(tasks, false, 0);
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout,
            TimeUnit unit) throws InterruptedException {
        return all(tasks, true, unit.toNanos(timeout));
    }

    /** Runs every task and waits for each; what has not ended at the time limit is cancelled. */
    private <T> List<Future<T>> all(Collection<? extends Callable<T>> tasks, boolean timed,
            long nanos) throws InterruptedException {
        // The probes named here are in tests/fixtures/ExecutorInvokeAll.java. By probe, the limit
        // counts from before tasks is asked for its size and iterated once.
        long end = timed ? deadline(nanos) : 0;
        List<Future<T>> futures = new ArrayList<>(tasks.size());
        // How many futures, from the front, are left alone. It stays 0 when anything throws.
        int settled = 0;
        try {
            for (Callable<T> task : tasks) {
                RunnableFuture<T> future = newTaskFor(task);
                futures.add(future);
                // By probe, with no time limit each task is executed before the next future is
                // made. With one, every future is made first.
                if (!timed) {
                    execute(future);
                }
            }
            if (!timed || executeInTime(futures, nanos, end)) {
                int ended = 0;
                while (ended < futures.size() && endsInTime(futures.get(ended), timed, end)) {
                    ended++;
                }
                settled = ended;
            }
        } finally {
            // "Tasks that have not completed are cancelled". By probe, out of time that is every
            // future from the first one not waited for, done or not.
            cancelAll(futures.subList(settled, futures.size()));
        }
        return futures;
    }

    /**
     * Executes the futures in order while time is left, and returns whether all were. The clock
     * is read between two of them: by probe, a limit above zero gets the first executed however
     * long making the futures took.
     */
    private <T> boolean executeInTime(List<Future<T>> futures, long nanos, long end) {
        boolean left = nanos > 0;
        for (Future<T> future : futures) {
            if (!left) {
                return false;
            }
            execute((Runnable) future);
            left = end - System.nanoTime() > 0;
        }
        return true;
    }

    /** Waits for a future to end; false when a time limit passes first. */
    private static boolean endsInTime(Future<?> future, boolean timed, long end)
            throws InterruptedException {
        if (!future.isDone()) {
            try {
                if (timed) {
                    future.get(end - System.nanoTime(), TimeUnit.NANOSECONDS);
                } else {
                    future.get();
                }
            } catch (CancellationException | ExecutionException e) {
                // It has ended, which is all that is asked.
            } catch (TimeoutException e) {
                return false;
            }
        }
        return true;
    }

    /** The {@code nanoTime} at which a wait of {@code nanos} ends. */
    private static long deadline(long nanos) {
        // A limit far below zero would wrap to one far ahead.
        return System.nanoTime() + Math.max(0, nanos);
    }

    private static <T> void cancelAll(List<Future<T>> futures) {
        for (Future<T> future : futures) {
            future.cancel(true);
        }
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks)
            throws InterruptedException, ExecutionException {
        try {
            return any(tasks, false, 0);
        } catch (TimeoutException e) {
            throw new AssertionError("a wait with no time limit timed out", e);
        }
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit)
            throws InterruptedException, ExecutionException, TimeoutException {
        return any(tasks, true, unit.toNanos(timeout));
    }

    /**
     * What one {@code invokeAny} has heard from its tasks: those that ended and are not yet read,
     * in the order they ended, and what reading the others gave. The time limit is on waiting:
     * only the time parked in {@link #await} comes off it.
     */
    private static final class Ended<T> {
        private final ArrayDeque<Future<T>> unread = new ArrayDeque<>();
        private final Thread caller = Thread.currentThread();
        private final boolean timed;
        private long nanosLeft;
        boolean collecting = true;
        /** The result, once {@link #read} has returned true. */
        T result;
        /** How many tasks were read and had no result, and why the last of them had none. */
        int failures;
        ExecutionException failure;

        Ended(boolean timed, long nanos) {
            this.timed = timed;
            this.nanosLeft = nanos;
        }

        /** Reads the tasks that have ended, up to the first with a result; false when none has one. */
        boolean read() throws InterruptedException {
            Future<T> future;
            while ((future = unread.poll()) != null) {
                try {
                    result = future.get();
                    return true;
                } catch (ExecutionException e) {
                    failure = e;
                } catch (RuntimeException e) {
                    failure = new ExecutionException(e);
                }
                failures++;
            }
            return false;
        }

        /** Parks until there is a task to read, for no longer than the time left when timed. */
        void await() throws InterruptedException, TimeoutException {
            long end = deadline(nanosLeft);
            while (unread.isEmpty()) {
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                long wait = timed ? end - System.nanoTime() : 0;
                if (timed && wait <= 0) {
                    throw new TimeoutException();
                }
                Completions.park(this, wait);
            }
            nanosLeft = end - System.nanoTime();
        }

        /** Runs a future from {@code newTaskFor} and notes when its run has ended. */
        final class Task extends FutureTask<Void> {
            private final Future<T> future;

            Task(RunnableFuture<T> future) {
                super(future, null);
                this.future = future;
            }

            @Override
            protected void done() {
                // An executor that cancelled what it was given has ended the task unrun.
                if (isCancelled()) {
                    future.cancel(false);
                }
                if (collecting) {
                    unread.add(future);
                    LockSupport.unpark(caller);
                }
            }
        }
    }

    /**
     * The result of the first task to end with one. When none does, the failure of the last to end
     * is thrown. Every task that {@code execute} took is cancelled on the way out
     * (tests/probes/InvokeAny.java).
     */
    private <T> T any(Collection<? extends Callable<T>> tasks, boolean timed, long nanos)
            throws InterruptedException, ExecutionException, TimeoutException {
        Objects.requireNonNull(tasks, "tasks");
        // The size says how many tasks to take; the iterator is never asked whether it has more.
        int count = tasks.size();
        if (count == 0) {
            throw new IllegalArgumentException("tasks is empty");
        }
        List<Future<T>> started = new ArrayList<>(count);
        Iterator<? extends Callable<T>> rest = tasks.iterator();
        Ended<T> ended = new Ended<>(timed, nanos);
        try {
            // A task is started only when those started before have given no result so far.
            while (started.size() < count) {
                RunnableFuture<T> future = newTaskFor(Objects.requireNonNull(rest.next(), "task"));
                execute(ended.new Task(future));
                started.add(future);
                if (ended.read()) {
                    return ended.result;
                }
            }
            // All are started, so what is left is to wait for those still running.
            while (ended.failures < count) {
                ended.await();
                if (ended.read()) {
                    return ended.result;
                }
            }
            throw ended.failure;
        } finally {
            ended.collecting = false;
            cancelAll(started);
        }
    }
}
