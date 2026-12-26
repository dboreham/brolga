import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * What a program sees of {@code purge} when its own queue or future throws: what comes out, what
 * is still queued, and whether a shut-down pool that the call emptied terminates.
 */
public class PoolPurgeProbe {
    /** The calls that may still throw, in each place. */
    static int iterators;
    static int nexts;
    static int removes;
    static int removeIfs;
    static int cancelled;
    /** A removeIf that empties the queue and then throws. */
    static boolean emptied;
    static java.util.function.Supplier<Throwable> thrown;
    /** A queue that {@code isCancelled} empties before it throws. */
    static Queue emptying;
    static boolean clears;

    @SuppressWarnings("unchecked")
    static <T extends Throwable> void raise() throws T {
        throw (T) thrown.get();
    }

    @SuppressWarnings("serial")
    static final class Queue extends LinkedBlockingQueue<Runnable> {
        @Override
        public Runnable take() throws InterruptedException {
            new CountDownLatch(1).await();
            return null;
        }

        @Override
        public Iterator<Runnable> iterator() {
            if (iterators-- > 0) {
                PoolPurgeProbe.<RuntimeException>raise();
            }
            Iterator<Runnable> real = super.iterator();
            return new Iterator<Runnable>() {
                @Override
                public boolean hasNext() {
                    return real.hasNext();
                }

                @Override
                public Runnable next() {
                    if (nexts-- > 0) {
                        PoolPurgeProbe.<RuntimeException>raise();
                    }
                    return real.next();
                }

                @Override
                public void remove() {
                    if (removes-- > 0) {
                        PoolPurgeProbe.<RuntimeException>raise();
                    }
                    real.remove();
                }
            };
        }

        @Override
        public boolean removeIf(Predicate<? super Runnable> filter) {
            if (removeIfs-- > 0) {
                if (emptied) {
                    super.clear();
                }
                PoolPurgeProbe.<RuntimeException>raise();
            }
            return super.removeIf(filter);
        }
    }

    static final class Task extends FutureTask<Void> {
        final String name;

        Task(String name) {
            super(() -> {}, null);
            this.name = name;
        }

        @Override
        public boolean isCancelled() {
            if (name.equals("c2") && PoolPurgeProbe.cancelled-- > 0) {
                if (emptying != null) {
                    emptying.clear();
                }
                PoolPurgeProbe.<RuntimeException>raise();
            }
            return super.isCancelled();
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static void run(String label, boolean shutDown, boolean all, Runnable arrange) throws Exception {
        iterators = nexts = removes = removeIfs = cancelled = 0;
        emptied = false;
        Queue queue = new Queue();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, queue, work -> {
            Thread thread = new Thread(work);
            thread.setDaemon(true);
            return thread;
        });
        pool.prestartCoreThread();
        Thread.sleep(20);
        List<Task> tasks = new ArrayList<>();
        for (String name : new String[] {"c1", "k1", "c2", "k2", "c3"}) {
            if (all && name.startsWith("k")) {
                continue;
            }
            Task task = new Task(name);
            tasks.add(task);
            queue.add(task);
        }
        for (Task task : tasks) {
            if (task.name.startsWith("c")) {
                task.cancel(false);
            }
        }
        if (shutDown) {
            pool.shutdown();
            Thread.sleep(20);
        }
        arrange.run();
        emptying = clears ? queue : null;
        clears = false;
        String out = "returns";
        try {
            pool.purge();
        } catch (Throwable t) {
            out = "throws " + t.getClass().getSimpleName() + " " + t.getMessage();
        }
        iterators = nexts = removes = removeIfs = cancelled = 0;
        System.out.println(label + (shutDown ? " (shut down" + (all ? ", all cancelled" : "") + ")" : "") + ": " + out
                + "; queued " + java.util.Arrays.toString(queue.toArray())
                + "; terminated " + pool.awaitTermination(100, TimeUnit.MILLISECONDS));
        pool.shutdownNow();
    }

    public static void main(String[] args) throws Exception {
        List<java.util.function.Supplier<Throwable>> kinds = List.of(
                () -> new ConcurrentModificationException("cme"),
                () -> new IllegalStateException("ise"),
                () -> new AssertionError("error"));
        for (java.util.function.Supplier<Throwable> kind : kinds) {
            thrown = kind;
            System.out.println("== " + kind.get().getClass().getSimpleName());
            for (boolean shut : new boolean[] {false, true}) {
                for (boolean all : shut ? new boolean[] {false, true} : new boolean[] {false}) {
                    run("nothing thrown", shut, all, () -> {});
                    for (int times : new int[] {1, 1000}) {
                        run("iterator() x" + times, shut, all, () -> iterators = times);
                        run("next() x" + times, shut, all, () -> nexts = times);
                        run("Iterator.remove() x" + times, shut, all, () -> removes = times);
                        run("isCancelled of c2 x" + times, shut, all, () -> cancelled = times);
                        run("removeIf x" + times, shut, all, () -> removeIfs = times);
                    }
                    run("isCancelled of c2 empties the queue, then", shut, all, () -> {
                        cancelled = 1000;
                        clears = true;
                    });
                    run("removeIf empties, then", shut, all, () -> {
                        removeIfs = 1;
                        emptied = true;
                    });
                }
            }
        }
    }
}
