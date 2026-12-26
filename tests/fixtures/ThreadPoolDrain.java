import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A shut-down {@code ThreadPoolExecutor} whose last queued task is taken out by other means than
 * a thread's wait, with queues that hold their tasks back. First one case for each way, then
 * rounds of random calls that account for every task.
 */
public class ThreadPoolDrain {
    /** Whether the calls on the queue and the threads are noted. */
    static volatile boolean noting;
    static final StringBuilder log = new StringBuilder();

    static void note(String s) {
        if (noting && Thread.currentThread().getName().equals("main")) {
            log.append(' ').append(s);
        }
    }

    /** Hands nothing over, like a queue whose tasks are not due yet. */
    @SuppressWarnings("serial")
    static class Held extends LinkedBlockingQueue<Runnable> {
        @Override
        public Runnable take() throws InterruptedException {
            new CountDownLatch(1).await();
            return null;
        }

        @Override
        public Runnable poll(long time, TimeUnit unit) throws InterruptedException {
            new CountDownLatch(1).await(time, unit);
            return null;
        }

        @Override
        public boolean isEmpty() {
            note("isEmpty");
            return super.isEmpty();
        }

        @Override
        public boolean remove(Object task) {
            note("remove");
            return super.remove(task);
        }
    }

    /** The threads of every pool so far. */
    static final Queue<Thread> started = new ConcurrentLinkedQueue<>();

    static final ThreadFactory THREADS = work -> {
        Thread thread = new Thread(work) {
            @Override
            public void interrupt() {
                note("interrupt");
                super.interrupt();
            }
        };
        thread.setDaemon(true);
        started.add(thread);
        thread.setUncaughtExceptionHandler((t, thrown) -> {
            if (!(thrown instanceof Failure)) {
                System.out.println("uncaught " + thrown);
            }
        });
        return thread;
    };

    @SuppressWarnings("serial")
    static final class Failure extends RuntimeException {
    }

    static ThreadPoolExecutor pool(int core, Held queue) {
        return new ThreadPoolExecutor(core, Math.max(core, 1), 1, TimeUnit.HOURS, queue, THREADS);
    }

    /**
     * Lets every pool thread get to where it waits. A slow machine can need longer than any fixed
     * time, above all for the first exception of the program.
     */
    static void pause() throws InterruptedException {
        do {
            Thread.sleep(20);
            started.removeIf(thread -> thread.getState() == Thread.State.TERMINATED);
        } while (started.stream().anyMatch(thread -> thread != Thread.currentThread()
                && thread.getState() != Thread.State.WAITING && thread.getState() != Thread.State.TIMED_WAITING));
    }

    /** A pool whose threads all wait, with {@code tasks} queued. */
    static ThreadPoolExecutor waiting(int core, Held queue, Runnable... tasks) throws InterruptedException {
        ThreadPoolExecutor pool = pool(core, queue);
        pool.prestartAllCoreThreads();
        if (core == 0) {
            // The thread a pool without core threads starts for a queued task.
            Runnable first = () -> {};
            pool.execute(first);
            pause();
            queue.clear();
        }
        for (Runnable task : tasks) {
            queue.add(task);
        }
        pause();
        return pool;
    }

    static void start() {
        log.setLength(0);
        noting = true;
    }

    static void report(String label, ThreadPoolExecutor pool, Object result) throws InterruptedException {
        noting = false;
        String calls = log.toString().trim();
        // How many threads the caller interrupts is left out: the JVM wakes one, which wakes the
        // next as it leaves.
        calls = calls.replaceAll("interrupt( interrupt)*", "interrupt");
        boolean terminated = pool.awaitTermination(200, TimeUnit.MILLISECONDS);
        System.out.println(label + ": " + result + " [" + calls + "] terminated " + terminated + " queued "
                + pool.getQueue().size());
        pool.shutdownNow();
    }

    static void cases(int core) throws InterruptedException {
        Runnable task = () -> {};
        Runnable other = () -> {};
        ThreadPoolExecutor pool;

        pool = waiting(core, new Held(), task);
        pool.shutdown();
        pause();
        start();
        report(core + " remove the last task", pool, pool.remove(task));

        pool = waiting(core, new Held(), task, other);
        pool.shutdown();
        pause();
        start();
        report(core + " remove one of two", pool, pool.remove(task));
        pool = waiting(core, new Held(), task, other);
        pool.shutdown();
        pause();
        System.out.println(core + " remove both: " + pool.remove(task) + " " + pool.remove(other) + " terminated "
                + pool.awaitTermination(200, TimeUnit.MILLISECONDS));

        pool = waiting(core, new Held(), task);
        pool.shutdown();
        pause();
        pool.getQueue().remove(task);
        start();
        report(core + " remove behind the pool's back", pool, "-");
        pool = waiting(core, new Held(), task);
        pool.shutdown();
        pause();
        pool.getQueue().remove(task);
        start();
        report(core + " then remove a missing task", pool, pool.remove(other));
        pool = waiting(core, new Held(), task);
        pool.shutdown();
        pause();
        pool.getQueue().clear();
        start();
        pool.purge();
        report(core + " then purge", pool, "-");

        FutureTask<Void> future = new FutureTask<>(task, null);
        pool = waiting(core, new Held(), future);
        pool.shutdown();
        pause();
        future.cancel(false);
        start();
        pool.purge();
        report(core + " purge the last task", pool, "-");

        pool = waiting(core, new Held(), task);
        start();
        report(core + " remove from a running pool", pool, pool.remove(task));
    }

    /** The pool is shut down while the queue takes the task, which execute then takes back. */
    static void takenBack(int core) throws InterruptedException {
        ThreadPoolExecutor[] self = new ThreadPoolExecutor[1];
        @SuppressWarnings("serial")
        Held queue = new Held() {
            @Override
            public boolean offer(Runnable task) {
                boolean taken = super.offer(task);
                self[0].shutdown();
                try {
                    pause();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return taken;
            }
        };
        ThreadPoolExecutor pool = pool(core, queue);
        self[0] = pool;
        pool.prestartAllCoreThreads();
        pool.setRejectedExecutionHandler((task, from) -> System.out.println("rejected"));
        pause();
        pool.execute(() -> {});
        System.out.println(core + " taken back: terminated " + pool.awaitTermination(200, TimeUnit.MILLISECONDS)
                + " queued " + queue.size());
    }

    /**
     * The task is removed while a thread that is about to wait asks the queue whether it is empty,
     * and has been told that it is not.
     */
    static void removedWhileAsked() throws InterruptedException {
        ThreadPoolExecutor[] self = new ThreadPoolExecutor[1];
        Runnable task = () -> {};
        @SuppressWarnings("serial")
        Held queue = new Held() {
            boolean done;

            @Override
            public boolean isEmpty() {
                boolean empty = super.isEmpty();
                if (!done && self[0].isShutdown() && !Thread.currentThread().getName().equals("main")) {
                    done = true;
                    self[0].remove(task);
                }
                return empty;
            }
        };
        ThreadPoolExecutor pool = pool(1, queue);
        self[0] = pool;
        pool.prestartCoreThread();
        queue.add(task);
        pool.shutdown();
        System.out.println("removed while asked: terminated " + pool.awaitTermination(2, TimeUnit.SECONDS)
                + " queued " + queue.size() + " pool " + pool.getPoolSize());
        pool.shutdownNow();
    }

    /** A queue that hands tasks over only while it is open. */
    @SuppressWarnings("serial")
    static final class Gated extends LinkedBlockingQueue<Runnable> {
        volatile boolean open = true;

        private Runnable await(long nanos) throws InterruptedException {
            long start = System.nanoTime();
            do {
                Runnable task = open ? super.poll() : null;
                if (task != null) {
                    return task;
                }
                Thread.sleep(1);
            } while (System.nanoTime() - start < nanos);
            return null;
        }

        @Override
        public Runnable take() throws InterruptedException {
            return await(Long.MAX_VALUE);
        }

        @Override
        public Runnable poll(long time, TimeUnit unit) throws InterruptedException {
            return await(unit.toNanos(time));
        }
    }

    /** What happened to one task. */
    static final class Task implements Runnable {
        final boolean fails;
        final AtomicInteger runs = new AtomicInteger();
        final AtomicInteger dropped = new AtomicInteger();
        /** The future that runs this task, or null when the pool is given the task itself. */
        FutureTask<Void> future;
        boolean cancelled;

        Task(boolean fails) {
            this.fails = fails;
        }

        Runnable given() {
            return future == null ? this : future;
        }

        @Override
        public void run() {
            runs.incrementAndGet();
            if (fails) {
                throw new Failure();
            }
        }
    }

    static int lost;
    static int twice;
    static int stuck;
    static int endedWrong;
    static int ran;
    static int removed;
    static int purged;
    static int rejected;
    static int drainedWhileWaiting;

    static void round(Random random) throws InterruptedException {
        Gated queue = new Gated();
        List<Task> tasks = new ArrayList<>();
        AtomicInteger ended = new AtomicInteger();
        int max = 1 + random.nextInt(3);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(random.nextInt(max + 1), max, 1, TimeUnit.HOURS, queue,
                THREADS) {
            @Override
            protected void terminated() {
                ended.incrementAndGet();
            }
        };
        pool.setRejectedExecutionHandler((given, from) -> {
            for (Task task : tasks) {
                if (task.given() == given) {
                    task.dropped.incrementAndGet();
                    rejected++;
                }
            }
        });
        for (int step = 0; step < 24; step++) {
            switch (random.nextInt(10)) {
                case 0, 1, 2 -> {
                    Task task = new Task(random.nextInt(5) == 0);
                    if (random.nextInt(3) == 0) {
                        task.future = new FutureTask<>(task, null);
                    }
                    tasks.add(task);
                    pool.execute(task.given());
                }
                case 3 -> remove(pool, tasks, random);
                case 4 -> purge(pool, tasks, random);
                case 5 -> {
                    if (random.nextInt(3) == 0) {
                        pool.shutdown();
                    }
                }
                case 6 -> pool.setCorePoolSize(random.nextInt(max + 1));
                case 7 -> queue.open = !queue.open;
                default -> Thread.sleep(random.nextInt(2));
            }
        }
        pool.shutdown();
        Thread.sleep(1);
        if (random.nextBoolean()) {
            // The queue stays shut, and the calls take every task out of it.
            queue.open = false;
            Thread.sleep(2);
            if (!queue.isEmpty() && pool.getPoolSize() > 0) {
                drainedWhileWaiting++;
            }
            while (!queue.isEmpty()) {
                if (random.nextBoolean()) {
                    remove(pool, tasks, random);
                } else {
                    purge(pool, tasks, random);
                }
            }
        } else {
            queue.open = true;
        }
        if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
            stuck++;
            pool.shutdownNow();
        }
        if (ended.get() != 1) {
            endedWrong++;
        }
        for (Task task : tasks) {
            int outcomes = task.runs.get() + task.dropped.get();
            if (outcomes == 0 && !task.cancelled) {
                lost++;
            }
            if (task.runs.get() > 1 || outcomes > 1 && !task.cancelled) {
                twice++;
            }
            ran += task.runs.get();
        }
    }

    static void remove(ThreadPoolExecutor pool, List<Task> tasks, Random random) {
        if (tasks.isEmpty()) {
            return;
        }
        // Mostly a task that is still queued.
        Runnable head = pool.getQueue().peek();
        Runnable given = head != null && random.nextBoolean() ? head
                : tasks.get(random.nextInt(tasks.size())).given();
        if (pool.remove(given)) {
            for (Task task : tasks) {
                if (task.given() == given) {
                    task.dropped.incrementAndGet();
                    removed++;
                }
            }
        }
    }

    static void purge(ThreadPoolExecutor pool, List<Task> tasks, Random random) {
        for (Task task : tasks) {
            if (task.future != null && pool.getQueue().contains(task.future) && random.nextInt(3) > 0) {
                task.cancelled = task.future.cancel(false);
                purged++;
            }
        }
        pool.purge();
    }

    public static void main(String[] args) throws InterruptedException {
        for (int core : new int[] {0, 1, 3}) {
            cases(core);
        }
        takenBack(1);
        takenBack(3);
        removedWhileAsked();
        Random random = new Random(622);
        for (int i = 0; i < 120; i++) {
            round(random);
        }
        System.out.println("lost " + lost + ", run or dropped twice " + twice + ", not terminated " + stuck
                + ", terminated() not once " + endedWrong);
        System.out.println("tasks ran " + (ran > 100) + ", removed " + (removed > 20) + ", cancelled "
                + (purged > 20) + ", rejected " + (rejected > 20) + ", drained under waiting threads "
                + (drainedWhileWaiting > 10));
    }
}
