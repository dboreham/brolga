package java.util.concurrent;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * An executor that runs each task on one of its own threads, made by a {@link ThreadFactory},
 * and keeps the tasks no thread is free for in a {@link BlockingQueue} the program supplies.
 * {@code Executors.newFixedThreadPool}, {@code newSingleThreadExecutor} and
 * {@code newCachedThreadPool} make one.
 *
 * <p><b>What the API documentation fixes.</b> {@code execute} starts a thread for the task while
 * the pool has fewer than the core size; otherwise it offers the task to the queue; when the
 * queue refuses, it starts a thread while the pool has fewer than the maximum; otherwise the
 * {@link RejectedExecutionHandler} gets the task, as it does once the pool is shut down. A queue
 * that hands over only to a waiting taker, such as {@link SynchronousQueue}, is documented to
 * accept a task only when a thread is free. So a thread with no task waits inside the queue's
 * own {@code take}, or its timed {@code poll} when the keep-alive time applies to it, and the
 * only way to bring it back out of a queue of the program's is {@code Thread.interrupt}:
 * {@code shutdown} and the setters that leave the pool with threads to spare interrupt the
 * waiting threads, which then look at the pool again. A thread a task's throwable ended is
 * replaced. {@code beforeExecute}, {@code afterExecute} and {@code terminated} are called as
 * documented, and {@code submit}, {@code invokeAll} and {@code invokeAny} are those of
 * {@link AbstractExecutorService}, which go through {@code newTaskFor} and {@code execute}. No
 * other method here calls a method of this object that a subclass can override, except that
 * {@code close} calls {@code shutdown} and {@code shutdownNow}.
 *
 * <p><b>How the pool stays whole.</b> Threads switch only where one waits, so a method here runs
 * whole except where it calls code of the program: the queue, the factory, the handler, a
 * thread's {@code start} and {@code interrupt}, the three hooks and the task. Such code may call
 * back into this pool, let other threads run, or throw. Before every such call the fields are
 * what the getters report, and after it nothing read before is trusted: a size is compared
 * after the last such call and before the pool acts on it, and what the pool takes back out of
 * the queue is that very task, never one that {@code equals} it: {@code purge} asks the queue's
 * {@code removeIf}, and the others its iterator. Only
 * {@code remove(Runnable)} is the queue's own {@code remove}, as documented. One number is not
 * reported: {@code starting} counts the threads the factory is making. They count towards the
 * core and maximum sizes, so a factory that submits a task cannot take the pool past them, and
 * they hold off termination, but they are not in {@code getPoolSize} until they have a thread.
 *
 * <p>The pool terminates when it is shut down, has no thread and none being made, and either was
 * stopped by {@code shutdownNow} or finds its queue empty. That is looked at again whenever a
 * thread leaves, a thread could not be made, and {@code shutdown}, {@code shutdownNow},
 * {@code remove} or {@code purge} is called. A shut-down pool whose queue one of the last two,
 * or {@code execute} taking a rejected task back, leaves empty has waiting threads that no
 * task will reach, so they are interrupted to leave. {@code terminated} runs once; the pool
 * reports itself terminated after it, also when it throws.
 *
 * <p>In a program that can start no thread, {@code awaitTermination} sleeps for its time and
 * {@code close} on a pool that cannot terminate ends with the deadlock report.
 */
public class ThreadPoolExecutor extends AbstractExecutorService {
    private static final int RUNNING = 0;
    /** Takes no new task and runs the queued ones. */
    private static final int SHUTDOWN = 1;
    /** Runs no task that a thread has not taken yet. */
    private static final int STOPPED = 2;
    /** {@code terminated} is running. */
    private static final int ENDING = 3;
    private static final int TERMINATED = 4;

    /** Limits for {@link #start}: the core size or the maximum, as they are when it reserves. */
    private static final int TO_CORE = -1;
    private static final int TO_MAX = -2;

    /** One thread of the pool. The factory's thread runs it. */
    private final class Worker implements Runnable {
        /** The task the thread was made for, until it starts. */
        Runnable firstTask;
        Thread thread;
        /** In the pool's list: from before the thread starts until its loop ends. */
        boolean listed;
        /** Inside the queue's {@code take} or timed {@code poll}. */
        boolean waiting;
        boolean ran;
        Worker prev;
        Worker next;

        Worker(Runnable firstTask) {
            this.firstTask = firstTask;
        }

        @Override
        public void run() {
            // A worker the pool did not start, or one run a second time, has no place in it.
            if (!listed || ran) {
                return;
            }
            ran = true;
            work(this);
        }
    }

    private final BlockingQueue<Runnable> queue;
    private ThreadFactory factory;
    private RejectedExecutionHandler handler;
    private int core;
    private int max;
    private long keepAliveNanos;
    private boolean coreTimesOut;

    private int state;
    /** The listed workers, oldest first. */
    private Worker oldest;
    private Worker newest;
    /** How many workers are listed. */
    private int size;
    /** The threads the factory is making now. */
    private int starting;
    /** How often the queue of the shut-down pool was found empty after a task was taken out. */
    private int drained;
    /** The threads between {@code beforeExecute} and the end of {@code afterExecute}. */
    private int active;
    private int largest;
    private long completed;
    /** Made by the first thread that waits for termination. */
    private Completions termination;

    public ThreadPoolExecutor(int corePoolSize, int maximumPoolSize, long keepAliveTime, TimeUnit unit,
            BlockingQueue<Runnable> workQueue) {
        this(corePoolSize, maximumPoolSize, keepAliveTime, unit, workQueue, Executors.defaultThreadFactory(),
                new AbortPolicy());
    }

    public ThreadPoolExecutor(int corePoolSize, int maximumPoolSize, long keepAliveTime, TimeUnit unit,
            BlockingQueue<Runnable> workQueue, ThreadFactory threadFactory) {
        this(corePoolSize, maximumPoolSize, keepAliveTime, unit, workQueue, threadFactory, new AbortPolicy());
    }

    public ThreadPoolExecutor(int corePoolSize, int maximumPoolSize, long keepAliveTime, TimeUnit unit,
            BlockingQueue<Runnable> workQueue, RejectedExecutionHandler handler) {
        this(corePoolSize, maximumPoolSize, keepAliveTime, unit, workQueue, Executors.defaultThreadFactory(),
                handler);
    }

    public ThreadPoolExecutor(int corePoolSize, int maximumPoolSize, long keepAliveTime, TimeUnit unit,
            BlockingQueue<Runnable> workQueue, ThreadFactory threadFactory, RejectedExecutionHandler handler) {
        if (corePoolSize < 0) {
            throw new IllegalArgumentException("corePoolSize must be non-negative");
        }
        if (maximumPoolSize <= 0) {
            throw new IllegalArgumentException("maximumPoolSize must be positive");
        }
        if (maximumPoolSize < corePoolSize) {
            throw new IllegalArgumentException(
                    "maximumPoolSize must be greater than or equal to corePoolSize");
        }
        if (keepAliveTime < 0) {
            throw new IllegalArgumentException("keepAliveTime must be non-negative");
        }
        this.core = corePoolSize;
        this.max = maximumPoolSize;
        this.keepAliveNanos = Objects.requireNonNull(unit, "unit").toNanos(keepAliveTime);
        this.queue = Objects.requireNonNull(workQueue, "workQueue");
        this.factory = Objects.requireNonNull(threadFactory, "threadFactory");
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    // Tasks and threads.

    @Override
    public void execute(Runnable command) {
        Objects.requireNonNull(command, "command");
        if (start(command, TO_CORE)) {
            return;
        }
        if (state == RUNNING && queue.offer(command)) {
            if (state != RUNNING) {
                // The pool was shut down while the queue took the task. It may have no thread
                // left to run it, so the task is rejected if it is still there.
                if (takeBack(command)) {
                    leaveIfDrained();
                    handler.rejectedExecution(command, this);
                }
            } else if (size + starting == 0) {
                start(null, TO_MAX);
            }
            return;
        }
        if (!start(command, TO_MAX)) {
            handler.rejectedExecution(command, this);
        }
    }

    /** Removes this very task from the queue, whatever its {@code equals} says. */
    private boolean takeBack(Runnable task) {
        for (Iterator<Runnable> queued = queue.iterator(); queued.hasNext();) {
            if (queued.next() == task) {
                queued.remove();
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the pool may start a thread: always while it runs, and after {@code shutdown} only
     * a thread with no task of its own, for a task that is queued.
     */
    private boolean mayStart(Runnable firstTask) {
        if (state == RUNNING) {
            return true;
        }
        if (firstTask != null || state != SHUTDOWN) {
            return false;
        }
        boolean queued = !queue.isEmpty();
        return queued && state == SHUTDOWN;
    }

    /**
     * Makes and starts a thread that runs {@code firstTask}, or takes from the queue when that
     * is null, and returns whether the thread has the task. False when the pool has its limit
     * of threads ({@link #TO_CORE}, {@link #TO_MAX}, or a number of threads), may start none, or
     * the factory made none; then the pool is as it was. A factory that shut the pool down
     * while tasks are queued has its thread started without the task, to run them.
     */
    private boolean start(Runnable firstTask, int limit) {
        // The size is compared after the queue was asked: the queue is the program's.
        if (!mayStart(firstTask) || size + starting >= bound(limit)) {
            return false;
        }
        Worker worker = new Worker(firstTask);
        boolean started = false;
        boolean accepted = false;
        int largestBefore = largest;
        boolean reserved = true;
        starting++;
        try {
            Thread thread = factory.newThread(worker);
            if (thread != null) {
                accepted = mayStart(firstTask);
                if (accepted || (firstTask != null && mayStart(null))) {
                    if (!accepted) {
                        worker.firstTask = null;
                    }
                    starting--;
                    reserved = false;
                    worker.thread = thread;
                    list(worker);
                    thread.start();
                    started = true;
                }
            }
        } finally {
            if (!started) {
                accepted = false;
                // Given back once: a thread that ran and left before its start threw has
                // taken itself off the list already.
                if (reserved) {
                    starting--;
                } else if (worker.listed) {
                    // A thread that did not start was never in the pool.
                    if (largest == size) {
                        largest = Math.max(largestBefore, size - 1);
                    }
                    unlist(worker);
                }
                tryTerminate();
            }
        }
        return accepted;
    }

    private int bound(int limit) {
        return limit == TO_CORE ? core : limit == TO_MAX ? max : Math.min(limit, max);
    }

    private void list(Worker worker) {
        worker.prev = newest;
        if (newest == null) {
            oldest = worker;
        } else {
            newest.next = worker;
        }
        newest = worker;
        worker.listed = true;
        size++;
        if (size > largest) {
            largest = size;
        }
    }

    private void unlist(Worker worker) {
        if (worker.prev == null) {
            oldest = worker.next;
        } else {
            worker.prev.next = worker.next;
        }
        if (worker.next == null) {
            newest = worker.prev;
        } else {
            worker.next.prev = worker.prev;
        }
        worker.prev = null;
        worker.next = null;
        worker.listed = false;
        size--;
    }

    /** The listed workers; a caller that calls the program for each walks this copy. */
    private Worker[] workers() {
        Worker[] all = new Worker[size];
        int n = 0;
        for (Worker worker = oldest; worker != null; worker = worker.next) {
            all[n++] = worker;
        }
        return all;
    }

    /**
     * A worker's thread: runs what {@link #take} gives it, and leaves the pool when there is
     * nothing more or something throws.
     */
    private void work(Worker worker) {
        try {
            for (Runnable task; (task = take(worker)) != null; ) {
                active++;
                try {
                    run(worker.thread, task);
                } finally {
                    active--;
                    completed++;
                }
            }
        } catch (Throwable thrown) {
            left(worker, true);
            throw thrown;
        }
        left(worker, false);
    }

    private void run(Thread thread, Runnable task) {
        try {
            // A task starts with no interrupt from an earlier task or from a wake-up, and with
            // one once the pool is stopped.
            if (state < STOPPED) {
                Thread.interrupted();
            } else if (!thread.isInterrupted()) {
                thread.interrupt();
            }
        } finally {
            // The task has left the queue, so it runs even if the thread's class throws.
            beforeExecute(thread, task);
            Throwable thrown = null;
            try {
                task.run();
            } catch (Throwable t) {
                thrown = t;
                throw t;
            } finally {
                afterExecute(task, thrown);
            }
        }
    }

    /**
     * The next task for a worker, or null when its thread is to end. Before each wait the thread
     * asks whether it is to end instead, and after a wait that ran out whether the pool can do
     * without it. Neither answer is carried to the next wait.
     */
    private Runnable take(Worker worker) {
        Runnable first = worker.firstTask;
        if (first != null) {
            // "A new thread is created to handle the request" ("Core and maximum pool sizes").
            // PoolTakeOrderProbe "stopped before the thread runs": also in a stopped pool.
            worker.firstTask = null;
            return first;
        }
        while (true) {
            int stateBefore = state;
            int drainedBefore = drained;
            if (endsInsteadOfWaiting()) {
                return null;
            }
            // The queue may have been asked just now, when wake() finds no waiting thread. After
            // news from it the thread does not wait but looks again, as after an interrupt: by
            // PoolTakeOrderProbe "a thread's isEmpty calls shutdownNow" and "calls remove" the
            // JVM's next wait throws at once.
            if (state == stateBefore && drained == drainedBefore) {
                try {
                    Runnable task = nextQueued(worker);
                    if (task != null) {
                        // Run whatever became of the pool: PoolTakeProbe "take calls shutdownNow
                        // and answers a task", "maximum lowered inside take".
                        return task;
                    }
                    // Null counts as run out however soon it came: PoolTakeProbe "take lowers
                    // the core size to 0 and answers null".
                    if (canDoWithoutAfterRunOut()) {
                        return null;
                    }
                } catch (InterruptedException lookAgain) {
                    // PoolTakeProbe "ran out while queued, then interrupted, then the queue is
                    // empty": an earlier run-out no longer counts.
                }
            }
            // PoolTakeAgainProbe "take answers null at once for good": the others still run.
            Thread.yield();
        }
    }

    /** Before a wait: whether the thread is to end instead. */
    private boolean endsInsteadOfWaiting() {
        // PoolTakeProbe "shutdownNow while one waits": the queue is not asked.
        if (state >= STOPPED) {
            return true;
        }
        // PoolTakeProbe "core thread, then shutdown" and "shutdown with two queued".
        if (state == SHUTDOWN && queue.isEmpty()) {
            return true;
        }
        // Compared after the queue was asked (PoolTakeOrderProbe "isEmpty lowers the maximum"),
        // with a thread being made counted, as the class documentation says. PoolTakeProbe
        // "maximum lowered while three wait": each leaves only while there are still too many.
        return size + starting > max;
    }

    /** After a wait that ran out: whether the pool can do without this thread. */
    private boolean canDoWithoutAfterRunOut() {
        // PoolTakeAgainProbe "stopped inside a poll that answers null": the queue is not asked.
        if (state >= STOPPED) {
            return true;
        }
        // PoolTakeProbe "ran out, and the core size is raised meanwhile": the thread stays.
        // PoolTakeOrderProbe "take answers null while the factory makes a thread above the core
        // size": it does not.
        if (!keepAliveApplies()) {
            return false;
        }
        // With another thread, also one being made, the queue is not asked: PoolTakeProbe "two
        // threads, core lowered", PoolTakeOrderProbe "a poll runs out, a task queued". The last
        // one stays for a queued task ("last thread, poll answers null while the queue is not
        // empty"); told the queue is empty it ends, whatever isEmpty did to the sizes ("raises
        // the core size and says empty").
        return size + starting > 1 || queue.isEmpty();
    }

    /** The queue's answer to this worker's wait, which {@link #wake} can interrupt. */
    private Runnable nextQueued(Worker worker) throws InterruptedException {
        worker.waiting = true;
        try {
            // "Keep-alive times". A time of 0 is polled too: PoolTakeProbe "core 0, keep 0".
            return keepAliveApplies() ? queue.poll(keepAliveNanos, TimeUnit.NANOSECONDS) : queue.take();
        } finally {
            worker.waiting = false;
        }
    }

    /**
     * Whether an idle thread waits no longer than the keep-alive time ("Keep-alive times"). A
     * thread being made counts: PoolTakeOrderProbe "a task ends while the factory makes a thread
     * above the core size" shows the JVM's thread poll.
     */
    private boolean keepAliveApplies() {
        return coreTimesOut || size + starting > core;
    }

    /**
     * A worker's loop has ended. A thread that a throwable ended is replaced, and so is one the
     * pool would otherwise be short of: below the core size, or the last one while a task is
     * queued.
     */
    private void left(Worker worker, boolean failed) {
        if (!worker.listed) {
            return;
        }
        unlist(worker);
        try {
            if (state < STOPPED) {
                if (failed) {
                    start(null, TO_MAX);
                } else if (!start(null, coreTimesOut ? 0 : TO_CORE) && size + starting == 0) {
                    boolean queued = !queue.isEmpty();
                    if (queued) {
                        start(null, 1);
                    }
                }
            }
            if (state == SHUTDOWN) {
                wake();
            }
        } finally {
            tryTerminate();
        }
    }

    /** Interrupts the threads that wait in the queue, so that each looks at the pool again. */
    private void wake() {
        for (Worker worker : workers()) {
            if (worker.listed && worker.waiting) {
                worker.thread.interrupt();
            }
        }
    }

    /**
     * A task was to be taken out of the queue by other means than a thread's wait. If that leaves
     * a shut-down pool with an empty queue, the waiting threads are woken, so that they leave and
     * the pool can terminate. By probe (tests/fixtures/ThreadPoolDrain.java) the JVM asks the
     * queue only of a shut-down pool, and does not mind whether anything was taken out.
     */
    private void leaveIfDrained() {
        if (state == SHUTDOWN && size > 0 && queue.isEmpty()) {
            drained++;
            wake();
        }
        tryTerminate();
    }

    private void tryTerminate() {
        if (!mayTerminate()) {
            return;
        }
        if (state == SHUTDOWN) {
            boolean queued = !queue.isEmpty();
            if (queued || !mayTerminate()) {
                return;
            }
        }
        state = ENDING;
        try {
            terminated();
        } finally {
            state = TERMINATED;
            if (termination != null) {
                termination.fireAll();
            }
        }
    }

    private boolean mayTerminate() {
        return (state == SHUTDOWN || state == STOPPED) && size + starting == 0;
    }

    // Shutting down.

    @Override
    public void shutdown() {
        if (state == RUNNING) {
            state = SHUTDOWN;
        }
        try {
            wake();
        } finally {
            tryTerminate();
        }
    }

    @Override
    public List<Runnable> shutdownNow() {
        if (state < STOPPED) {
            state = STOPPED;
        }
        ArrayList<Runnable> waiting = new ArrayList<>();
        try {
            for (Worker worker : workers()) {
                // A thread that has not begun gets its interrupt when it begins.
                if (worker.listed && worker.ran) {
                    worker.thread.interrupt();
                }
            }
            // Drained after the interrupts, so one that throws leaves the tasks for the next call.
            queue.drainTo(waiting);
            // A queue may hold what its drainTo does not hand over.
            for (Iterator<Runnable> left = queue.iterator(); left.hasNext();) {
                Runnable task = left.next();
                left.remove();
                waiting.add(task);
            }
        } finally {
            tryTerminate();
        }
        return waiting;
    }

    @Override
    public boolean isShutdown() {
        return state != RUNNING;
    }

    public boolean isTerminating() {
        return state != RUNNING && state != TERMINATED;
    }

    @Override
    public boolean isTerminated() {
        return state == TERMINATED;
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        long nanos = unit.toNanos(timeout);
        if (state != TERMINATED && nanos > 0) {
            termination().await(this, true, nanos);
        }
        return state == TERMINATED;
    }

    /**
     * As {@link ExecutorService#close}, with a wait that has no time limit, so that a pool that
     * cannot terminate gets the deadlock report.
     */
    @Override
    public void close() {
        if (state == TERMINATED) {
            return;
        }
        shutdown();
        if (state == TERMINATED) {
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

    private Completions termination() {
        if (termination == null) {
            termination = new Completions();
        }
        return termination;
    }

    @Deprecated(since = "9")
    @SuppressWarnings("removal")
    protected void finalize() {
    }

    // Settings.

    public void setThreadFactory(ThreadFactory threadFactory) {
        this.factory = Objects.requireNonNull(threadFactory, "threadFactory");
    }

    public ThreadFactory getThreadFactory() {
        return factory;
    }

    public void setRejectedExecutionHandler(RejectedExecutionHandler handler) {
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    public RejectedExecutionHandler getRejectedExecutionHandler() {
        return handler;
    }

    public void setCorePoolSize(int corePoolSize) {
        if (corePoolSize < 0) {
            throw new IllegalArgumentException("corePoolSize must be non-negative");
        }
        if (corePoolSize > max) {
            throw new IllegalArgumentException("corePoolSize must be less than or equal to maximumPoolSize");
        }
        int added = corePoolSize - core;
        core = corePoolSize;
        // "Terminated when they next become idle": as for the maximum, the threads in the queue
        // look at the sizes again, and one that is now too many waits with a time limit.
        if (size + starting > core) {
            wake();
        }
        startForQueued(added);
    }

    /**
     * "Started to execute any queued tasks", after the core size grew by {@code added}. By probe
     * (tests/fixtures/ThreadPoolCoreSize.java) that is one thread for each queued task, no more
     * than {@code added}, and none once the queue is empty; {@link #start} keeps to the core size.
     */
    private void startForQueued(int added) {
        if (added <= 0) {
            return;
        }
        int due = Math.min(added, queue.size());
        while (due > 0 && start(null, TO_CORE)) {
            due = queue.isEmpty() ? 0 : due - 1;
        }
    }

    public int getCorePoolSize() {
        return core;
    }

    public boolean prestartCoreThread() {
        return start(null, TO_CORE);
    }

    public int prestartAllCoreThreads() {
        int started = 0;
        while (start(null, TO_CORE)) {
            started++;
        }
        return started;
    }

    public boolean allowsCoreThreadTimeOut() {
        return coreTimesOut;
    }

    /**
     * Turning it on wakes the waiting threads, so that each waits again with the time limit.
     * Setting it on again or turning it off interrupts none: a thread in a timed wait finds out
     * when that ends. By the probe tests/probes/rewrite/CoreTimeOutProbe.java.
     */
    public void allowCoreThreadTimeOut(boolean value) {
        if (value && keepAliveNanos == 0) {
            throw new IllegalArgumentException("Core threads must have nonzero keep alive times");
        }
        boolean turnedOn = value && !coreTimesOut;
        coreTimesOut = value;
        if (turnedOn) {
            wake();
        }
    }

    public void setMaximumPoolSize(int maximumPoolSize) {
        if (maximumPoolSize <= 0) {
            throw new IllegalArgumentException("maximumPoolSize must be positive");
        }
        if (maximumPoolSize < core) {
            throw new IllegalArgumentException(
                    "maximumPoolSize must be greater than or equal to corePoolSize");
        }
        max = maximumPoolSize;
        if (size + starting > max) {
            wake();
        }
    }

    public int getMaximumPoolSize() {
        return max;
    }

    public void setKeepAliveTime(long time, TimeUnit unit) {
        if (time < 0) {
            throw new IllegalArgumentException("time must be non-negative");
        }
        long nanos = Objects.requireNonNull(unit, "unit").toNanos(time);
        if (nanos == 0 && coreTimesOut) {
            throw new IllegalArgumentException("Core threads must have nonzero keep alive times");
        }
        boolean shorter = nanos < keepAliveNanos;
        keepAliveNanos = nanos;
        if (shorter) {
            wake();
        }
    }

    public long getKeepAliveTime(TimeUnit unit) {
        return unit.convert(keepAliveNanos, TimeUnit.NANOSECONDS);
    }

    // The queue and the counts.

    public BlockingQueue<Runnable> getQueue() {
        return queue;
    }

    public boolean remove(Runnable task) {
        boolean removed = queue.remove(task);
        leaveIfDrained();
        return removed;
    }

    public void purge() {
        try {
            queue.removeIf(task -> task instanceof Future<?> future && future.isCancelled());
        } catch (ConcurrentModificationException interference) {
            // Documented: purge may fail to remove tasks when other threads interfere. By
            // PoolPurgeProbe the JVM lets none out of a queue's iterator, and goes on.
        }
        // Not reached by any other throwable: by PoolPurgeProbe "isCancelled of c2 empties the
        // queue, then", the JVM's pool does not terminate then.
        leaveIfDrained();
    }

    public int getPoolSize() {
        return size;
    }

    public int getActiveCount() {
        return active;
    }

    public int getLargestPoolSize() {
        return largest;
    }

    public long getTaskCount() {
        // The queue is asked first: it is the program's, and the counts are read after it.
        long queued = queue.size();
        return completed + active + queued;
    }

    public long getCompletedTaskCount() {
        return completed;
    }

    @Override
    public String toString() {
        // The queue and hashCode are asked first, and the pool's own state is read after them.
        int queued = queue.size();
        String name = super.toString();
        String run = state == RUNNING ? "Running" : state == TERMINATED ? "Terminated" : "Shutting down";
        return name + "[" + run + ", pool size = " + size + ", active threads = " + active + ", queued tasks = "
                + queued + ", completed tasks = " + completed + "]";
    }

    protected void beforeExecute(Thread t, Runnable r) {
    }

    protected void afterExecute(Runnable r, Throwable t) {
    }

    protected void terminated() {
    }

    /** Runs a rejected task on the thread that submitted it, unless the pool is shut down. */
    public static class CallerRunsPolicy implements RejectedExecutionHandler {
        public CallerRunsPolicy() {
        }

        @Override
        public void rejectedExecution(Runnable r, ThreadPoolExecutor e) {
            if (!e.isShutdown()) {
                r.run();
            }
        }
    }

    /** Throws {@link RejectedExecutionException} for a rejected task. */
    public static class AbortPolicy implements RejectedExecutionHandler {
        public AbortPolicy() {
        }

        @Override
        public void rejectedExecution(Runnable r, ThreadPoolExecutor e) {
            // toString is called, so that a null task or pool is a NullPointerException.
            throw new RejectedExecutionException("Task " + r.toString() + " rejected from " + e.toString());
        }
    }

    /** Drops a rejected task. */
    public static class DiscardPolicy implements RejectedExecutionHandler {
        public DiscardPolicy() {
        }

        @Override
        public void rejectedExecution(Runnable r, ThreadPoolExecutor e) {
        }
    }

    /**
     * Drops the task at the head of the queue and submits the rejected one again, unless the
     * pool is shut down.
     */
    public static class DiscardOldestPolicy implements RejectedExecutionHandler {
        public DiscardOldestPolicy() {
        }

        @Override
        public void rejectedExecution(Runnable r, ThreadPoolExecutor e) {
            if (!e.isShutdown()) {
                e.getQueue().poll();
                e.execute(r);
            }
        }
    }
}
