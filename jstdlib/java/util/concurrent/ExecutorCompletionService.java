package java.util.concurrent;

import java.util.Objects;

/**
 * A completion service that runs its tasks on an executor and queues each task's future when the
 * task has finished.
 *
 * <p>The executor is handed a small runnable that runs the task's future and then queues it. A
 * task that is cancelled or that fails is therefore queued when the executor runs the runnable,
 * and a task the executor never runs is never queued. A task the executor rejects makes
 * {@code submit} throw and queues nothing.
 */
public class ExecutorCompletionService<V> implements CompletionService<V> {
    /** Runs one future, once, and queues it however it ended. */
    private final class Queueing implements Runnable {
        private final RunnableFuture<V> future;
        private boolean started;

        Queueing(RunnableFuture<V> future) {
            this.future = future;
        }

        @Override
        public void run() {
            if (started) {
                return;
            }
            started = true;
            try {
                future.run();
            } catch (Throwable ignored) {
                // The outcome is the future's; the executor's thread does not see it.
            }
            completionQueue.add(future);
        }
    }

    private final Executor executor;
    /** Set when the executor can make the futures itself. */
    private final AbstractExecutorService maker;
    private final BlockingQueue<Future<V>> completionQueue;

    public ExecutorCompletionService(Executor executor) {
        this(executor, new LinkedBlockingQueue<>());
    }

    public ExecutorCompletionService(Executor executor,
            BlockingQueue<Future<V>> completionQueue) {
        this.executor = Objects.requireNonNull(executor, "executor");
        this.completionQueue = Objects.requireNonNull(completionQueue, "completionQueue");
        this.maker = executor instanceof AbstractExecutorService made ? made : null;
    }

    @Override
    public Future<V> submit(Callable<V> task) {
        Objects.requireNonNull(task, "task");
        RunnableFuture<V> future = maker == null ? new FutureTask<>(task) : maker.newTaskFor(task);
        executor.execute(new Queueing(future));
        return future;
    }

    @Override
    public Future<V> submit(Runnable task, V result) {
        Objects.requireNonNull(task, "task");
        RunnableFuture<V> future =
                maker == null ? new FutureTask<>(task, result) : maker.newTaskFor(task, result);
        executor.execute(new Queueing(future));
        return future;
    }

    @Override
    public Future<V> take() throws InterruptedException {
        return completionQueue.take();
    }

    @Override
    public Future<V> poll() {
        return completionQueue.poll();
    }

    @Override
    public Future<V> poll(long timeout, TimeUnit unit) throws InterruptedException {
        return completionQueue.poll(timeout, unit);
    }
}
