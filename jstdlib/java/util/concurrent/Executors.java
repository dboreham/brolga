package java.util.concurrent;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

public class Executors {
    private Executors() {
    }

    public static ExecutorService newFixedThreadPool(int nThreads) {
        return newFixedThreadPool(nThreads, defaultThreadFactory());
    }

    public static ExecutorService newFixedThreadPool(int nThreads, ThreadFactory threadFactory) {
        return new ThreadPoolExecutor(nThreads, nThreads, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
                threadFactory);
    }

    public static ExecutorService newSingleThreadExecutor() {
        return newSingleThreadExecutor(defaultThreadFactory());
    }

    public static ExecutorService newSingleThreadExecutor(ThreadFactory threadFactory) {
        return new SingleThread(newFixedThreadPool(1, threadFactory));
    }

    public static ExecutorService newCachedThreadPool() {
        return newCachedThreadPool(defaultThreadFactory());
    }

    public static ExecutorService newCachedThreadPool(ThreadFactory threadFactory) {
        // A task is handed straight to an idle thread, or a new thread is made for it.
        return new ThreadPoolExecutor(0, Integer.MAX_VALUE, 60, TimeUnit.SECONDS, new SynchronousQueue<>(),
                threadFactory);
    }

    public static ExecutorService newThreadPerTaskExecutor(ThreadFactory threadFactory) {
        return new ThreadPerTaskExecutor(threadFactory);
    }

    public static ExecutorService newVirtualThreadPerTaskExecutor() {
        return newThreadPerTaskExecutor(Thread.ofVirtual().factory());
    }

    public static ExecutorService unconfigurableExecutorService(ExecutorService executor) {
        return new Delegated(Objects.requireNonNull(executor));
    }

    public static ThreadFactory defaultThreadFactory() {
        return new PoolThreadFactory();
    }

    public static <T> Callable<T> callable(Runnable task, T result) {
        Runnable checkedTask = Objects.requireNonNull(task);
        return new Callable<T>() {
            public T call() {
                checkedTask.run();
                return result;
            }

            public String toString() {
                return "[Wrapped task = " + checkedTask + "]";
            }
        };
    }

    public static Callable<Object> callable(Runnable task) {
        return callable(task, null);
    }

    /**
     * An executor service behind the methods of {@code ExecutorService} alone, so that a program
     * cannot cast it and change the executor. {@code close} is the interface's default, which
     * acts through the other methods.
     */
    private static class Delegated implements ExecutorService {
        final ExecutorService pool;

        Delegated(ExecutorService pool) {
            this.pool = pool;
        }

        @Override
        public void execute(Runnable command) {
            pool.execute(command);
        }

        @Override
        public void shutdown() {
            pool.shutdown();
        }

        @Override
        public List<Runnable> shutdownNow() {
            return pool.shutdownNow();
        }

        @Override
        public boolean isShutdown() {
            return pool.isShutdown();
        }

        @Override
        public boolean isTerminated() {
            return pool.isTerminated();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
            return pool.awaitTermination(timeout, unit);
        }

        @Override
        public <T> Future<T> submit(Callable<T> task) {
            return pool.submit(task);
        }

        @Override
        public <T> Future<T> submit(Runnable task, T result) {
            return pool.submit(task, result);
        }

        @Override
        public Future<?> submit(Runnable task) {
            return pool.submit(task);
        }

        @Override
        public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks)
                throws InterruptedException {
            return pool.invokeAll(tasks);
        }

        @Override
        public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout,
                TimeUnit unit) throws InterruptedException {
            return pool.invokeAll(tasks, timeout, unit);
        }

        @Override
        public <T> T invokeAny(Collection<? extends Callable<T>> tasks)
                throws InterruptedException, ExecutionException {
            return pool.invokeAny(tasks);
        }

        @Override
        public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit)
                throws InterruptedException, ExecutionException, TimeoutException {
            return pool.invokeAny(tasks, timeout, unit);
        }
    }

    /** The single-thread executor: a pool of one thread, whose {@code close} is the pool's. */
    private static final class SingleThread extends Delegated {
        SingleThread(ExecutorService pool) {
            super(pool);
        }

        @Override
        public void close() {
            pool.close();
        }
    }

    /** Makes the threads {@code pool-N-thread-M}: not daemons, at the normal priority. */
    private static final class PoolThreadFactory implements ThreadFactory {
        private static int pools;

        private final String prefix = "pool-" + ++pools + "-thread-";
        private int threads;

        @Override
        public Thread newThread(Runnable task) {
            Thread thread = new Thread(task, prefix + ++threads);
            thread.setDaemon(false);
            thread.setPriority(Thread.NORM_PRIORITY);
            return thread;
        }
    }
}
