package java.util.concurrent;

/**
 * Starts tasks and hands their futures back in the order the tasks finish.
 *
 * @param <V> the type of the tasks' results
 */
public interface CompletionService<V> {
    Future<V> submit(Callable<V> task);

    Future<V> submit(Runnable task, V result);

    Future<V> take() throws InterruptedException;

    Future<V> poll();

    Future<V> poll(long timeout, TimeUnit unit) throws InterruptedException;
}
