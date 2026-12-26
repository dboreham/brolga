package java.util.concurrent;

public interface Future<V> {
    enum State {
        RUNNING,
        SUCCESS,
        FAILED,
        CANCELLED
    }

    boolean cancel(boolean mayInterruptIfRunning);

    boolean isCancelled();

    boolean isDone();

    V get() throws InterruptedException, ExecutionException;

    V get(long timeout, TimeUnit unit)
            throws InterruptedException, ExecutionException, TimeoutException;

    default V resultNow() {
        if (!isDone()) {
            throw new IllegalStateException("Task has not completed");
        }
        try {
            return completedResult(this);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Task completed with exception");
        } catch (CancellationException e) {
            throw new IllegalStateException("Task was cancelled");
        }
    }

    default Throwable exceptionNow() {
        if (!isDone()) {
            throw new IllegalStateException("Task has not completed");
        }
        if (isCancelled()) {
            throw new IllegalStateException("Task was cancelled");
        }
        try {
            completedResult(this);
        } catch (ExecutionException e) {
            return e.getCause();
        }
        throw new IllegalStateException("Task completed with a result");
    }

    default State state() {
        if (!isDone()) {
            return State.RUNNING;
        }
        if (isCancelled()) {
            return State.CANCELLED;
        }
        try {
            completedResult(this);
            return State.SUCCESS;
        } catch (ExecutionException e) {
            return State.FAILED;
        }
    }

    private static <T> T completedResult(Future<T> future) throws ExecutionException {
        boolean interrupted = false;
        try {
            // A completed future has no wait to interrupt, so asking again answers.
            while (true) {
                try {
                    return future.get();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
