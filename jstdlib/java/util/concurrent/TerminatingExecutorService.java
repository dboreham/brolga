package java.util.concurrent;

import java.util.Objects;

/** The executors this library makes: they know when they have terminated, and wake who waits. */
abstract class TerminatingExecutorService extends AbstractExecutorService {
    /** Made by the first thread that waits for termination. */
    private Completions termination;

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        Objects.requireNonNull(unit);
        if (!isTerminated()) {
            termination().await(this, true, unit.toNanos(timeout));
        }
        return isTerminated();
    }

    /** As {@link ExecutorService#close}, with a wait that the deadlock report covers. */
    @Override
    public void close() {
        if (isTerminated()) {
            return;
        }
        shutdown();
        if (isTerminated()) {
            return;
        }
        try {
            termination().await(this, false, 0);
        } catch (InterruptedException e) {
            shutdownNow();
            termination().awaitUninterruptibly(this);
            Thread.currentThread().interrupt();
        }
    }

    /** Called after every change that may have terminated the executor. */
    final void terminationChanged() {
        if (termination != null && isTerminated()) {
            termination.fireAll();
        }
    }

    private Completions termination() {
        if (termination == null) {
            termination = new Completions();
        }
        return termination;
    }
}
