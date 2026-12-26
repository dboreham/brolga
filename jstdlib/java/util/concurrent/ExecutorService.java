package java.util.concurrent;

import java.util.Collection;
import java.util.List;

public interface ExecutorService extends Executor, AutoCloseable {
    void shutdown();

    List<Runnable> shutdownNow();

    boolean isShutdown();

    boolean isTerminated();

    boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException;

    <T> Future<T> submit(Callable<T> task);

    <T> Future<T> submit(Runnable task, T result);

    Future<?> submit(Runnable task);

    <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks)
            throws InterruptedException;

    <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout,
            TimeUnit unit) throws InterruptedException;

    <T> T invokeAny(Collection<? extends Callable<T>> tasks)
            throws InterruptedException, ExecutionException;

    <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit)
            throws InterruptedException, ExecutionException, TimeoutException;

    /**
     * Shuts down and waits for the tasks to end. An interrupt while waiting calls
     * {@link #shutdownNow}, and the status is set again on return.
     */
    @Override
    default void close() {
        // "If already terminated, invoking this method has no effect."
        if (isTerminated()) {
            return;
        }
        shutdown();
        if (!awaitedTermination()) {
            // "It then continues to wait": a further interrupt stops nothing again.
            shutdownNow();
            while (!awaitedTermination()) {
                // Interrupted once more.
            }
            // Only a return sets the status again: by probe, an exception leaves it clear.
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Waits for this executor to terminate, and returns false when an interrupt ends the wait
     * first. By probe of {@code close} (tests/fixtures/ExecutorClose.java), each wait is for one
     * day and its answer alone says whether another follows; {@link #isTerminated} is not asked
     * again.
     */
    private boolean awaitedTermination() {
        try {
            while (!awaitTermination(1, TimeUnit.DAYS)) {
                // Not yet.
            }
            return true;
        } catch (InterruptedException e) {
            return false;
        }
    }
}
