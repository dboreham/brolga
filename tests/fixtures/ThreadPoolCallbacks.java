import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.RunnableFuture;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Code a {@code ThreadPoolExecutor} calls: the thread factory, the rejection handler, the three
 * hooks, the queue, a thread's {@code interrupt}, and the tasks. Each may call back into the
 * pool, shut it down, or throw; the case prints the pool's counts from inside the call and after
 * it. Every callback counts its calls and gives up past a limit.
 */
public class ThreadPoolCallbacks {
    static final int LIMIT = 60_000;
    /** The calls any one callback may get in one case. */
    static final int CALLS = 200;

    interface Call {
        Object call() throws Exception;
    }

    static String mask(String text) {
        return text.replaceAll("@[0-9a-f]+", "@#");
    }

    static String run(Call call) {
        try {
            return String.valueOf(call.call());
        } catch (Throwable thrown) {
            String message = thrown.getMessage();
            return "threw " + thrown.getClass().getSimpleName() + (message == null ? "" : ": " + mask(message));
        }
    }

    static String state(ThreadPoolExecutor pool) {
        return "pool " + pool.getPoolSize() + " active " + pool.getActiveCount() + " queued "
                + pool.getQueue().size() + " tasks " + pool.getTaskCount() + " completed "
                + pool.getCompletedTaskCount() + " largest " + pool.getLargestPoolSize() + " shutdown "
                + pool.isShutdown() + " terminating " + pool.isTerminating() + " terminated " + pool.isTerminated();
    }

    interface Condition {
        boolean holds();
    }

    static void until(String what, Condition condition) {
        for (int step = 0; !condition.holds(); step++) {
            if (step > LIMIT) {
                throw new AssertionError("still waiting for " + what);
            }
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    static void await(CountDownLatch latch) {
        try {
            if (!latch.await(1, TimeUnit.MINUTES)) {
                throw new AssertionError("latch not opened");
            }
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void counted(AtomicInteger calls) {
        if (calls.incrementAndGet() > CALLS) {
            throw new AssertionError("a callback is called without end");
        }
    }

    static void terminate(ThreadPoolExecutor pool) throws InterruptedException {
        if (!pool.awaitTermination(1, TimeUnit.MINUTES)) {
            throw new AssertionError("not terminated: " + state(pool));
        }
    }

    static void join(Thread thread) throws InterruptedException {
        thread.join(60_000);
        if (thread.isAlive()) {
            throw new AssertionError(thread.getName() + " still runs");
        }
    }

    static Runnable named(String name) {
        return new Runnable() {
            @Override
            public void run() {
                System.out.println(name + " ran on " + Thread.currentThread().getName());
            }

            @Override
            public String toString() {
                return name;
            }
        };
    }

    /** Makes named threads, keeps them, and prints what escapes one. */
    static final class Threads implements ThreadFactory {
        final String prefix;
        final List<Thread> made = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();

        Threads(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable work) {
            counted(calls);
            Thread thread = new Thread(work, prefix + (made.size() + 1));
            thread.setUncaughtExceptionHandler(
                    (t, e) -> System.out.println("uncaught in " + t.getName() + ": " + e.getMessage()));
            made.add(thread);
            return thread;
        }

        void joinAll() throws InterruptedException {
            for (Thread thread : new ArrayList<>(made)) {
                join(thread);
            }
        }
    }

    static void factories() throws Exception {
        ThreadPoolExecutor[] box = new ThreadPoolExecutor[1];
        Threads submitting = new Threads("submitting-");
        AtomicInteger asked = new AtomicInteger();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), work -> {
            System.out.println("in the factory: " + state(box[0]));
            if (asked.incrementAndGet() == 1) {
                box[0].execute(named("submitted by the factory"));
                System.out.println("the factory submitted: " + state(box[0]) + " prestart "
                        + box[0].prestartCoreThread());
            }
            return submitting.newThread(work);
        });
        box[0] = pool;
        pool.execute(named("outer"));
        pool.shutdown();
        terminate(pool);
        System.out.println("a factory that submits: asked " + asked + " " + state(pool));

        AtomicInteger nulls = new AtomicInteger();
        ThreadPoolExecutor none = new ThreadPoolExecutor(1, 2, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), work -> {
            counted(nulls);
            return null;
        });
        none.execute(named("never"));
        System.out.println("a factory that makes no thread: " + state(none) + " asked " + nulls);
        none.execute(named("never either"));
        System.out.println("again: " + state(none) + " asked " + nulls);
        System.out.println("prestart " + none.prestartCoreThread() + " " + none.prestartAllCoreThreads() + " asked "
                + nulls);
        none.setCorePoolSize(2);
        System.out.println("a larger core size: asked " + nulls + " " + state(none));
        none.shutdown();
        System.out.println("shutdown with tasks no thread can run: " + state(none) + " await "
                + none.awaitTermination(0, TimeUnit.SECONDS) + " asked " + nulls);
        for (Object task : none.getQueue().toArray()) {
            System.out.println("remove " + task + " " + none.remove((Runnable) task) + ": terminated "
                    + none.isTerminated());
        }
        System.out.println("asked " + nulls + " " + state(none));

        ThreadPoolExecutor handing = new ThreadPoolExecutor(0, 2, 1, TimeUnit.DAYS, new SynchronousQueue<>(), work -> {
            counted(nulls);
            return null;
        });
        nulls.set(0);
        System.out.println("no thread and a queue that holds nothing: " + run(() -> {
            handing.execute(named("refused"));
            return "taken";
        }) + " asked " + nulls + " " + state(handing));
        handing.shutdown();
        System.out.println("terminated " + handing.isTerminated());

        Threads later = new Threads("later-");
        AtomicInteger throwing = new AtomicInteger();
        ThreadPoolExecutor thrown = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), work -> {
            if (throwing.incrementAndGet() <= 2) {
                throw new IllegalStateException("factory " + throwing);
            }
            return later.newThread(work);
        });
        System.out.println("a factory that throws: " + run(() -> {
            thrown.execute(named("lost"));
            return "taken";
        }) + " " + state(thrown));
        System.out.println("prestart: " + run(thrown::prestartCoreThread) + " " + state(thrown));
        CountDownLatch ran = new CountDownLatch(1);
        thrown.execute(ran::countDown);
        await(ran);
        thrown.shutdown();
        terminate(thrown);
        System.out.println("then makes one: " + state(thrown) + " threads made " + later.made.size());

        Threads closing = new Threads("closing-");
        ThreadPoolExecutor shut = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), work -> {
            box[0].shutdown();
            System.out.println("the factory shut the pool down: " + state(box[0]));
            return closing.newThread(work);
        });
        box[0] = shut;
        System.out.println("a factory that shuts down: " + run(() -> {
            shut.execute(named("refused"));
            return "taken";
        }) + "; " + state(shut) + " thread started " + closing.made.get(0).getState());

        Threads stopping = new Threads("stopping-");
        ThreadPoolExecutor stop = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), work -> {
            System.out.println("the factory stops the pool: " + box[0].shutdownNow());
            return stopping.newThread(work);
        });
        box[0] = stop;
        System.out.println("a factory that calls shutdownNow: " + run(() -> {
            stop.execute(named("refused"));
            return "taken";
        }) + "; " + state(stop));

        Thread used = new Thread(() -> {});
        used.start();
        join(used);
        ThreadPoolExecutor reusing =
                new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), work -> used);
        System.out.println("a factory that hands out a used thread: " + run(() -> {
            reusing.execute(named("lost"));
            return "taken";
        }) + " " + state(reusing));
        reusing.shutdown();
        System.out.println("terminated " + reusing.isTerminated());
    }

    static void handlers() throws Exception {
        Threads threads = new Threads("handler-");
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        List<String> ran = new ArrayList<>();
        RejectedExecutionHandler dropping = (task, pool) -> {
            counted(calls);
            Runnable dropped = pool.getQueue().poll();
            System.out.println("the handler drops " + dropped + " for " + task + ": " + state(pool));
            pool.execute(task);
            System.out.println("and has submitted again: " + state(pool));
        };
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(1), threads, dropping);
        pool.execute(() -> {
            started.countDown();
            await(release);
        });
        await(started);
        for (String name : new String[] {"a", "b", "c"}) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    synchronized (ran) {
                        ran.add(name);
                    }
                }

                @Override
                public String toString() {
                    return name;
                }
            });
        }
        pool.setRejectedExecutionHandler((task, same) -> {
            counted(calls);
            if (same.isShutdown()) {
                System.out.println("the handler is given " + task + " again: " + state(same));
                return;
            }
            same.shutdown();
            System.out.println("the handler shut the pool down: " + state(same));
            same.execute(task);
        });
        System.out.println("a handler that shuts down and submits again: " + run(() -> {
            pool.execute(named("d"));
            return "returned";
        }) + ", calls " + calls);
        pool.setRejectedExecutionHandler((task, same) -> {
            throw new IllegalStateException("handler: " + task);
        });
        System.out.println("a handler that throws: " + run(() -> {
            pool.execute(named("e"));
            return "returned";
        }) + " " + state(pool));
        release.countDown();
        terminate(pool);
        threads.joinAll();
        System.out.println("ran " + ran + " " + state(pool));
    }

    /** A pool whose hooks throw when told to. */
    static final class Failing extends ThreadPoolExecutor {
        String failIn = "";
        final AtomicInteger calls = new AtomicInteger();

        Failing(BlockingQueue<Runnable> queue, ThreadFactory factory) {
            super(1, 1, 1, TimeUnit.DAYS, queue, factory);
        }

        @Override
        protected void beforeExecute(Thread thread, Runnable task) {
            counted(calls);
            System.out.println("before " + task + ": " + state(this));
            if (failIn.contains("before")) {
                throw new IllegalStateException("before " + task);
            }
        }

        @Override
        protected void afterExecute(Runnable task, Throwable thrown) {
            counted(calls);
            System.out.println("after " + task + " " + thrown + ": " + state(this));
            if (failIn.contains("after")) {
                throw new IllegalStateException("after " + task);
            }
        }

        @Override
        protected void terminated() {
            counted(calls);
            System.out.println("terminated: " + state(this) + " await " + run(() -> awaitTermination(0, TimeUnit.DAYS))
                    + " execute " + run(() -> {
                        execute(named("too late"));
                        return "taken";
                    }).startsWith("threw RejectedExecutionException: Task too late rejected from"));
            if (failIn.contains("terminated")) {
                throw new IllegalStateException("terminated");
            }
        }
    }

    static void hooks() throws Exception {
        Threads threads = new Threads("hook-");
        Failing pool = new Failing(new LinkedBlockingQueue<>(), threads);
        String[] cases = {"before", "after", "before after"};
        for (int i = 0; i < cases.length; i++) {
            pool.failIn = cases[i];
            boolean fails = i == 1;
            String name = "task " + i;
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    System.out.println(name + " runs");
                    if (fails) {
                        throw new Error(name + " failed");
                    }
                }

                @Override
                public String toString() {
                    return name;
                }
            });
            join(threads.made.get(i));
            int made = i + 2;
            until("the replacement", () -> threads.made.size() == made && pool.getActiveCount() == 0);
            System.out.println("hooks failing in '" + cases[i] + "': " + state(pool) + " threads made "
                    + threads.made.size());
        }
        pool.failIn = "terminated";
        Thread last = threads.made.get(cases.length);
        pool.execute(new Runnable() {
            @Override
            public void run() {
                pool.shutdown();
            }

            @Override
            public String toString() {
                return "the task that shuts down";
            }
        });
        join(last);
        System.out.println("terminated threw on the last thread: " + state(pool) + " await "
                + pool.awaitTermination(1, TimeUnit.MINUTES));

        Failing stopped = new Failing(new LinkedBlockingQueue<>(), new Threads("unused-"));
        stopped.failIn = "terminated";
        System.out.println("terminated throws in shutdown: " + run(() -> {
            stopped.shutdown();
            return "returned";
        }) + " " + state(stopped) + " calls " + stopped.calls);
        stopped.shutdown();
        System.out.println("it is called once: " + stopped.shutdownNow() + " calls " + stopped.calls);

        Threads again = new Threads("resubmit-");
        AtomicInteger afters = new AtomicInteger();
        CountDownLatch twice = new CountDownLatch(2);
        ThreadPoolExecutor resubmitting =
                new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), again) {
                    @Override
                    protected void afterExecute(Runnable task, Throwable thrown) {
                        counted(afters);
                        if (afters.get() == 1) {
                            execute(task);
                            System.out.println("afterExecute submitted the task again: " + state(this));
                        }
                    }
                };
        resubmitting.execute(twice::countDown);
        await(twice);
        resubmitting.shutdown();
        terminate(resubmitting);
        System.out.println("it ran twice: " + state(resubmitting) + " threads made " + again.made.size());
    }

    /** A queue that does one thing out of the ordinary, once it is armed. */
    static final class Odd extends LinkedBlockingQueue<Runnable> {
        private static final long serialVersionUID = 1;
        transient String mode = "";
        transient ThreadPoolExecutor pool;
        final transient AtomicInteger calls = new AtomicInteger();

        @Override
        public boolean offer(Runnable task) {
            counted(calls);
            String now = mode;
            switch (now) {
                case "refuse":
                    return false;
                case "throw":
                    throw new IllegalStateException("offer " + task);
                case "shutdown after":
                    mode = "";
                    boolean taken = super.offer(task);
                    pool.shutdown();
                    System.out.println("offer took " + task + " and shut the pool down: " + state(pool));
                    return taken;
                case "shutdown before":
                    mode = "";
                    pool.shutdown();
                    return super.offer(task);
                case "stop after":
                    mode = "";
                    boolean kept = super.offer(task);
                    System.out.println("offer took " + task + " and stopped the pool: " + pool.shutdownNow());
                    return kept;
                case "submit":
                    mode = "";
                    pool.execute(named("submitted by offer"));
                    System.out.println("offer submitted another: " + state(pool));
                    return super.offer(task);
                default:
                    return super.offer(task);
            }
        }

        @Override
        public Runnable take() throws InterruptedException {
            counted(calls);
            if (mode.equals("throw from take")) {
                mode = "";
                throw new IllegalStateException("take");
            }
            return super.take();
        }
    }

    static void queues() throws Exception {
        Threads threads = new Threads("refuse-");
        Odd refusing = new Odd();
        refusing.mode = "refuse";
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 3, 1, TimeUnit.DAYS, refusing, threads);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(3);
        for (int i = 0; i < 3; i++) {
            pool.execute(() -> {
                started.countDown();
                await(release);
            });
        }
        await(started);
        System.out.println("a queue that refuses: " + state(pool) + "; a fourth: " + run(() -> {
            pool.execute(named("fourth"));
            return "taken";
        }));
        refusing.mode = "throw";
        System.out.println("a queue that throws: " + run(() -> {
            pool.execute(named("fifth"));
            return "taken";
        }) + " " + state(pool));
        refusing.mode = "";
        release.countDown();
        pool.shutdown();
        terminate(pool);
        threads.joinAll();

        for (String mode : new String[] {"shutdown after", "shutdown before", "stop after", "submit"}) {
            Threads made = new Threads(mode.replace(' ', '-') + "-");
            Odd odd = new Odd();
            ThreadPoolExecutor own = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, odd, made);
            odd.pool = own;
            CountDownLatch open = new CountDownLatch(1);
            CountDownLatch running = new CountDownLatch(1);
            AtomicInteger interrupted = new AtomicInteger();
            own.execute(() -> {
                running.countDown();
                try {
                    if (!open.await(1, TimeUnit.MINUTES)) {
                        throw new AssertionError("never released");
                    }
                } catch (InterruptedException e) {
                    interrupted.incrementAndGet();
                }
            });
            await(running);
            odd.mode = mode;
            String offered = run(() -> {
                own.execute(named("offered"));
                return "taken";
            });
            if (mode.equals("stop after")) {
                terminate(own);
            }
            System.out.println("offer, " + mode + ": " + offered + "; " + state(own) + " " + own.getQueue());
            open.countDown();
            own.shutdown();
            terminate(own);
            made.joinAll();
            System.out.println("offer, " + mode + ": " + state(own) + " running task interrupted " + interrupted);
        }

        Threads idle = new Threads("idle-shutdown-");
        Odd last = new Odd();
        ThreadPoolExecutor empty = new ThreadPoolExecutor(0, 1, 1, TimeUnit.DAYS, last, idle);
        last.pool = empty;
        last.mode = "shutdown after";
        System.out.println("offer shuts down a pool with no thread: " + run(() -> {
            empty.execute(named("offered"));
            return "taken";
        }) + "; " + state(empty) + " threads made " + idle.made.size());

        Threads taking = new Threads("take-");
        Odd broken = new Odd();
        ThreadPoolExecutor failing = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, broken, taking);
        broken.mode = "throw from take";
        CountDownLatch first = new CountDownLatch(1);
        failing.execute(first::countDown);
        await(first);
        join(taking.made.get(0));
        until("the replacement", () -> taking.made.size() == 2 && failing.getActiveCount() == 0);
        System.out.println("a queue whose take throws ends its thread: " + state(failing) + " threads made "
                + taking.made.size());
        CountDownLatch second = new CountDownLatch(1);
        failing.execute(second::countDown);
        await(second);
        failing.shutdown();
        terminate(failing);
        taking.joinAll();
        System.out.println("and the replacement runs the next task: " + state(failing));
    }

    static void tasks() throws Exception {
        Threads threads = new Threads("task-");
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 2, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), threads);
        CountDownLatch done = new CountDownLatch(1);
        pool.execute(() -> {
            System.out.println("in a task: " + state(pool));
            Runnable removed = named("removed by the task");
            pool.execute(removed);
            System.out.println("the task submitted one: " + state(pool) + " remove " + pool.remove(removed));
            pool.setCorePoolSize(2);
            pool.setCorePoolSize(1);
            pool.purge();
            pool.execute(named("submitted by a task"));
            pool.shutdown();
            System.out.println("the task shut the pool down: " + state(pool) + " await "
                    + run(() -> pool.awaitTermination(0, TimeUnit.DAYS)) + " execute " + run(() -> {
                        pool.execute(named("late"));
                        return "taken";
                    }).startsWith("threw RejectedExecutionException"));
            done.countDown();
        });
        await(done);
        terminate(pool);
        threads.joinAll();
        System.out.println("after: " + state(pool) + " threads made " + threads.made.size());

        Threads stopping = new Threads("stop-");
        ThreadPoolExecutor stopped =
                new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), stopping);
        Runnable queued = named("queued");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch mayStop = new CountDownLatch(1);
        stopped.execute(() -> {
            entered.countDown();
            await(mayStop);
            List<Runnable> left = stopped.shutdownNow();
            System.out.println("a task stops its own pool: " + (left.size() == 1 && left.get(0) == queued) + " "
                    + state(stopped) + " interrupted " + Thread.currentThread().isInterrupted());
        });
        await(entered);
        stopped.execute(queued);
        mayStop.countDown();
        terminate(stopped);
        stopping.joinAll();
        System.out.println("after: " + state(stopped));

        Threads closing = new Threads("close-");
        ThreadPoolExecutor closed = new ThreadPoolExecutor(2, 2, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), closing);
        CountDownLatch inner = new CountDownLatch(1);
        CountDownLatch submitted = new CountDownLatch(1);
        closed.execute(() -> {
            closed.execute(inner::countDown);
            submitted.countDown();
            await(inner);
            System.out.println("a task waits for a task of its own pool: " + inner.getCount());
        });
        await(submitted);
        closed.close();
        System.out.println("closed: " + state(closed));
    }

    /** A thread whose {@code interrupt} throws while armed. */
    static final class Armed extends Thread {
        static volatile boolean armed;
        static final AtomicInteger interrupts = new AtomicInteger();

        Armed(Runnable work, String name) {
            super(work, name);
        }

        @Override
        public void interrupt() {
            counted(interrupts);
            if (armed) {
                throw new IllegalStateException("interrupt");
            }
            super.interrupt();
        }
    }

    static void interrupts() throws Exception {
        List<Thread> made = new ArrayList<>();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), work -> {
            Thread thread = new Armed(work, "armed-" + (made.size() + 1));
            made.add(thread);
            return thread;
        });
        pool.prestartAllCoreThreads();
        until("an idle thread", () -> made.get(0).getState() == Thread.State.WAITING);
        Armed.armed = true;
        System.out.println("shutdown when interrupt throws: " + run(() -> {
            pool.shutdown();
            return "returned";
        }) + " " + state(pool) + " interrupts " + Armed.interrupts);
        System.out.println("the pool is shut down: " + run(() -> {
            pool.execute(named("late"));
            return "taken";
        }).startsWith("threw RejectedExecutionException") + " " + pool.awaitTermination(0, TimeUnit.DAYS));
        Armed.armed = false;
        pool.shutdown();
        terminate(pool);
        join(made.get(0));
        // How often the JVM interrupts an idle thread on its way out is not fixed.
        System.out.println("a second shutdown ends the idle thread: " + state(pool) + " interrupted again "
                + (Armed.interrupts.get() > 1));

        made.clear();
        Armed.interrupts.set(0);
        ThreadPoolExecutor sized = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), work -> {
            Thread thread = new Armed(work, "sized-" + (made.size() + 1));
            made.add(thread);
            return thread;
        });
        sized.prestartAllCoreThreads();
        until("an idle thread", () -> made.get(0).getState() == Thread.State.WAITING);
        Armed.armed = true;
        System.out.println("setCorePoolSize when interrupt throws: " + run(() -> {
            sized.setCorePoolSize(0);
            return "returned";
        }) + " core " + sized.getCorePoolSize() + " " + state(sized));
        Armed.armed = false;
        CountDownLatch ran = new CountDownLatch(1);
        sized.execute(ran::countDown);
        await(ran);
        sized.shutdown();
        terminate(sized);
        join(made.get(0));
        System.out.println("the pool still runs tasks: " + state(sized) + " threads made " + made.size());
    }

    /** A future equal to every other of its class. */
    static final class Alike extends FutureTask<String> {
        Alike(String value) {
            super(() -> value);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Alike;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    /** A queue that does one thing out of the ordinary while the pool asks it a question. */
    static final class Busy extends LinkedBlockingQueue<Runnable> {
        private static final long serialVersionUID = 1;
        transient String mode = "";
        transient ThreadPoolExecutor pool;
        transient Runnable refill;
        transient String noted = "";
        final transient AtomicInteger calls = new AtomicInteger();

        @Override
        public boolean isEmpty() {
            counted(calls);
            if (mode.equals("prestart in isEmpty")) {
                mode = "";
                noted = "isEmpty prestarted " + pool.prestartCoreThread();
            }
            return super.isEmpty();
        }

        @Override
        public Runnable poll(long timeout, TimeUnit unit) throws InterruptedException {
            counted(calls);
            if (mode.equals("refill in poll")) {
                mode = "";
                super.offer(refill);
                return null;
            }
            return super.poll(timeout, unit);
        }
    }

    /** Runs each task where it is submitted, and counts the futures it is asked to make. */
    static final class Inline extends AbstractExecutorService {
        int made;
        int failAt;

        @Override
        protected <T> RunnableFuture<T> newTaskFor(Callable<T> callable) {
            if (++made == failAt) {
                throw new IllegalStateException("newTaskFor " + made);
            }
            return super.newTaskFor(callable);
        }

        @Override
        public void execute(Runnable task) {
            task.run();
        }

        @Override
        public void shutdown() {}

        @Override
        public List<Runnable> shutdownNow() {
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return false;
        }
    }

    /**
     * What a program sees of {@code purge} when a future's {@code isCancelled} empties the queue of
     * a shut-down pool and then throws (tests/probes/rewrite/PoolPurgeProbe.java).
     */
    static void purgesThatThrow() throws Exception {
        for (RuntimeException thrown : new RuntimeException[] {
            new java.util.ConcurrentModificationException("interference"), new IllegalStateException("broken")}) {
            Threads threads = new Threads("purge-throws-");
            Scripted queue = new Scripted();
            queue.script.add(() -> {
                new CountDownLatch(1).await();
                return null;
            });
            ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, queue, threads);
            pool.prestartCoreThread();
            pause();
            boolean[] armed = new boolean[1];
            FutureTask<Void> emptying = new FutureTask<>(() -> {}, null) {
                @Override
                public boolean isCancelled() {
                    if (armed[0]) {
                        armed[0] = false;
                        queue.clear();
                        throw thrown;
                    }
                    return super.isCancelled();
                }
            };
            queue.add(emptying);
            pool.shutdown();
            pause();
            armed[0] = true;
            String purged = run(() -> {
                pool.purge();
                return "returns";
            });
            System.out.println("purge of a queue emptied by a " + thrown.getClass().getSimpleName() + ": " + purged
                    + "; terminated " + pool.awaitTermination(200, TimeUnit.MILLISECONDS));
            finish(pool, threads);
        }
    }

    /** What the pool decided before it called the program must still hold when it acts. */
    static void decisionsAcrossCalls() throws Exception {
        Threads threads = new Threads("purge-");
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(), threads);
        pool.execute(() -> {
            started.countDown();
            await(release);
        });
        await(started);
        Alike kept = new Alike("kept");
        Alike cancelled = new Alike("cancelled");
        pool.execute(kept);
        pool.execute(cancelled);
        cancelled.cancel(false);
        pool.purge();
        System.out.println("purge removes the cancelled one of two equal futures: " + pool.getQueue().size()
                + " kept " + (pool.getQueue().peek() == kept));
        release.countDown();
        System.out.println("and the other runs: " + kept.get(1, TimeUnit.MINUTES));
        pool.shutdown();
        terminate(pool);
        threads.joinAll();

        Threads asked = new Threads("asked-");
        boolean[] makes = new boolean[1];
        Busy busy = new Busy();
        ThreadPoolExecutor one = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, busy,
                work -> makes[0] ? asked.newThread(work) : null);
        busy.pool = one;
        CountDownLatch ran = new CountDownLatch(1);
        one.execute(ran::countDown);
        one.shutdown();
        System.out.println("shut down with a task and no thread: " + state(one));
        makes[0] = true;
        busy.mode = "prestart in isEmpty";
        boolean outer = one.prestartCoreThread();
        System.out.println("a queue that starts a thread when asked whether it is empty: " + busy.noted
                + ", the call that asked " + outer);
        await(ran);
        terminate(one);
        asked.joinAll();
        System.out.println("one thread for a maximum of one: threads made " + asked.made.size() + " "
                + state(one));

        Threads lasting = new Threads("refill-");
        Busy refilled = new Busy();
        ThreadPoolExecutor none = new ThreadPoolExecutor(0, 1, 1, TimeUnit.DAYS, refilled, lasting);
        CountDownLatch both = new CountDownLatch(2);
        refilled.refill = both::countDown;
        refilled.mode = "refill in poll";
        none.execute(both::countDown);
        await(both);
        none.shutdown();
        terminate(none);
        lasting.joinAll();
        System.out.println("a timed poll that refills the queue and returns nothing: threads made "
                + lasting.made.size() + " " + state(none));

        Inline inline = new Inline();
        System.out.println("invokeAny makes a future as it submits: "
                + inline.invokeAny(List.<Callable<String>>of(() -> "first", () -> "second", () -> "third"))
                + " made " + inline.made);
        Inline failing = new Inline();
        failing.failAt = 2;
        System.out.println("so a newTaskFor that throws later does not matter: "
                + run(() -> failing.invokeAny(List.<Callable<String>>of(() -> "first", () -> "second"), 1,
                        TimeUnit.MINUTES))
                + " made " + failing.made);
        Inline second = new Inline();
        second.failAt = 2;
        System.out.println("unless it is reached: " + run(() -> second.invokeAny(List.<Callable<String>>of(() -> {
            throw new IllegalStateException("first failed");
        }, () -> "second"))) + " made " + second.made);
    }

    /** What a queue of {@link Scripted} does in one wait. */
    interface Answer {
        Runnable answer() throws InterruptedException;
    }

    /**
     * A queue whose waits follow a script, and then are its own. It notes each wait it is asked
     * for. What a pool's thread does between them is what
     * tests/probes/rewrite/PoolTakeProbe.java shows.
     */
    static class Scripted extends LinkedBlockingQueue<Runnable> {
        private static final long serialVersionUID = 1;
        final transient ArrayDeque<Answer> script = new ArrayDeque<>();
        /** Answers every wait, unnoted, when set. */
        transient Answer always;
        /** Answers the next {@code isEmpty}, once. */
        transient BooleanSupplier empty;
        private final transient StringBuilder asked = new StringBuilder();
        private final transient AtomicInteger waits = new AtomicInteger();

        private synchronized Answer note(String call) {
            asked.append(' ').append(call);
            waits.incrementAndGet();
            return script.poll();
        }

        synchronized String asked() {
            return asked.toString();
        }

        int count(String call) {
            int n = 0;
            for (String one : asked().split(" ")) {
                n += one.equals(call) ? 1 : 0;
            }
            return n;
        }

        @Override
        public Runnable take() throws InterruptedException {
            if (always != null) {
                return always.answer();
            }
            Answer step = note("take");
            return step != null ? step.answer() : super.take();
        }

        @Override
        public Runnable poll(long timeout, TimeUnit unit) throws InterruptedException {
            if (always != null) {
                return always.answer();
            }
            Answer step = note("poll");
            return step != null ? step.answer() : super.poll(timeout, unit);
        }

        @Override
        public boolean isEmpty() {
            BooleanSupplier once = empty;
            if (once != null) {
                empty = null;
                return once.getAsBoolean();
            }
            return super.isEmpty();
        }
    }

    static void pause() {
        try {
            Thread.sleep(30);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void finish(ThreadPoolExecutor pool, Threads threads) throws InterruptedException {
        pool.shutdown();
        terminate(pool);
        threads.joinAll();
    }

    /** A wait that answers at once, every time, must not keep the other threads from running. */
    static void waitsThatDoNotWait() throws Exception {
        InterruptedException woken = new InterruptedException();
        for (String mode : new String[] {"null from take", "null from poll", "interrupted take"}) {
            Threads threads = new Threads("at-once-");
            Scripted queue = new Scripted();
            boolean[] answered = new boolean[1];
            queue.always = () -> {
                answered[0] = true;
                if (mode.startsWith("interrupted")) {
                    throw woken;
                }
                return null;
            };
            ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, queue, threads);
            pool.allowCoreThreadTimeOut(mode.endsWith("poll"));
            if (mode.endsWith("poll")) {
                // The last thread, with a task queued that no wait hands over.
                queue.add(named("held back"));
            }
            pool.prestartCoreThread();
            pause();
            System.out.println(mode + " every time: asked " + answered[0] + " pool " + pool.getPoolSize()
                    + " stopped with " + pool.shutdownNow());
            terminate(pool);
            threads.joinAll();
        }

        Threads threads = new Threads("held-");
        Scripted queue = new Scripted();
        AtomicBoolean closed = new AtomicBoolean(true);
        queue.always = () -> closed.get() ? null : queue.poll();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(0, 1, 1, TimeUnit.DAYS, queue, threads);
        CountDownLatch done = new CountDownLatch(1);
        pool.execute(done::countDown);
        pause();
        closed.set(false);
        await(done);
        System.out.println("the last thread stays while a task is queued: threads made " + threads.made.size());
        finish(pool, threads);
    }

    /** When a thread ends and when it waits again, by what the queue is asked. */
    static void endsOfWaits() throws Exception {
        for (String mode : new String[] {"core size 0", "core time-out"}) {
            Threads threads = new Threads("null-take-");
            Scripted queue = new Scripted();
            ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, queue, threads);
            queue.script.add(() -> {
                if (mode.equals("core size 0")) {
                    pool.setCorePoolSize(0);
                } else {
                    pool.allowCoreThreadTimeOut(true);
                }
                Thread.interrupted();
                return null;
            });
            pool.prestartCoreThread();
            until("the thread to leave", () -> pool.getPoolSize() == 0);
            System.out.println("take sets the " + mode + " and answers null:" + queue.asked() + "; threads made "
                    + threads.made.size());
            finish(pool, threads);
        }

        for (String then : new String[] {"nothing", "an interrupt", "a larger core size"}) {
            Threads threads = new Threads("ran-out-");
            Scripted queue = new Scripted();
            ThreadPoolExecutor pool = new ThreadPoolExecutor(0, 1, 20, TimeUnit.MILLISECONDS, queue, threads);
            if (then.equals("a larger core size")) {
                queue.script.add(() -> {
                    queue.clear();
                    pool.setCorePoolSize(1);
                    Thread.interrupted();
                    return null;
                });
            } else {
                queue.script.add(() -> null);
                queue.script.add(() -> {
                    queue.clear();
                    if (then.equals("an interrupt")) {
                        throw new InterruptedException();
                    }
                    return null;
                });
            }
            pool.execute(named("never"));
            until("the waits", () -> then.equals("a larger core size")
                    ? queue.count("take") == 1
                    : pool.getPoolSize() == 0);
            pause();
            System.out.println("ran out, then " + then + ":" + queue.asked() + "; pool " + pool.getPoolSize());
            finish(pool, threads);
        }

        Threads lowered = new Threads("maximum-");
        Scripted three = new Scripted();
        ThreadPoolExecutor wide = new ThreadPoolExecutor(3, 3, 1, TimeUnit.DAYS, three, lowered);
        wide.prestartAllCoreThreads();
        until("three waits", () -> three.count("take") == 3);
        wide.setCorePoolSize(1);
        until("three timed waits", () -> three.count("poll") == 3);
        pause();
        wide.setMaximumPoolSize(1);
        until("one thread", () -> wide.getPoolSize() == 1 && three.count("take") == 4);
        pause();
        System.out.println("a smaller maximum: takes " + three.count("take") + " polls " + three.count("poll"));
        finish(wide, lowered);

        Threads raised = new Threads("raised-");
        Scripted late = new Scripted();
        ThreadPoolExecutor none = new ThreadPoolExecutor(0, 1, 20, TimeUnit.MILLISECONDS, late, raised);
        late.script.add(() -> {
            late.empty = () -> {
                none.setCorePoolSize(1);
                return true;
            };
            return null;
        });
        CountDownLatch kept = new CountDownLatch(1);
        none.execute(() -> {
            System.out.println("kept ran on " + Thread.currentThread().getName());
            kept.countDown();
        });
        await(kept);
        System.out.println("a core size raised while the queue says it is empty: threads made "
                + raised.made.size() + " pool " + none.getPoolSize());
        finish(none, raised);

        Threads stale = new Threads("stale-");
        Scripted emptied = new Scripted();
        ThreadPoolExecutor shut = new ThreadPoolExecutor(0, 1, 1, TimeUnit.DAYS, emptied, stale);
        emptied.script.add(() -> {
            emptied.empty = () -> {
                emptied.clear();
                shut.shutdown();
                return false;
            };
            return null;
        });
        shut.execute(named("dropped"));
        terminate(shut);
        stale.joinAll();
        System.out.println("shut down while the queue says it is not empty: " + state(shut));
    }

    /** A thread the factory is still making counts towards the pool's sizes. */
    static void threadsBeingMade() throws Exception {
        for (String mode : new String[] {"core size", "maximum"}) {
            Threads threads = new Threads("being-made-");
            Scripted queue = new Scripted();
            boolean[] making = new boolean[1];
            ThreadPoolExecutor[] box = new ThreadPoolExecutor[1];
            ThreadPoolExecutor pool = new ThreadPoolExecutor(mode.equals("maximum") ? 2 : 1, 2, 1, TimeUnit.DAYS,
                    queue, work -> {
                        if (threads.made.size() == 1) {
                            box[0].setCorePoolSize(1);
                            if (mode.equals("maximum")) {
                                box[0].setMaximumPoolSize(1);
                            }
                            making[0] = true;
                            until("the first thread to leave", () -> box[0].getPoolSize() == 0);
                        }
                        return threads.newThread(work);
                    });
            box[0] = pool;
            if (mode.equals("core size")) {
                queue.script.add(() -> {
                    while (!making[0]) {
                        try {
                            Thread.sleep(1);
                        } catch (InterruptedException e) {
                            // The JVM's pool interrupts this wait, as the factory lowers the core size.
                        }
                    }
                    Thread.interrupted();
                    return null;
                });
            }
            pool.prestartCoreThread();
            pause();
            pool.setCorePoolSize(2);
            pool.prestartCoreThread();
            pause();
            // The first thread may wake between the two setters, and then it asks with a time limit once.
            String asked = mode.equals("maximum") ? queue.asked().replace(" poll", "") : queue.asked();
            System.out.println("the " + mode + " lowered while a thread is made:" + asked + "; pool "
                    + pool.getPoolSize() + " threads made " + threads.made.size());
            finish(pool, threads);
        }
    }

    /** A thread that comes to wait while another is made above the core size has a time limit. */
    static void aWaitWhileAThreadIsMade() throws Exception {
        Threads threads = new Threads("above-core-");
        Scripted queue = new Scripted() {
            private static final long serialVersionUID = 1;

            @Override
            public boolean offer(Runnable task) {
                return false;
            }
        };
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 2, 1, TimeUnit.DAYS, queue, work -> {
            if (threads.made.size() == 1) {
                release.countDown();
                until("the first thread's wait", () -> !queue.asked().isEmpty());
                System.out.println("a wait while a thread is made:" + queue.asked());
            }
            return threads.newThread(work);
        });
        pool.execute(() -> await(release));
        pool.execute(named("handed to the second thread"));
        pause();
        finish(pool, threads);
    }

    /** A thread made for a task runs it, though the pool stops before the thread begins. */
    static void stoppedBeforeTheFirstTask() throws Exception {
        Threads threads = new Threads("late-start-");
        CountDownLatch go = new CountDownLatch(1);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, new LinkedBlockingQueue<>(),
                work -> threads.newThread(() -> {
                    while (go.getCount() > 0) {
                        Thread.yield();
                    }
                    work.run();
                }));
        pool.execute(() -> System.out.println("the first task of a stopped pool: interrupted "
                + Thread.currentThread().isInterrupted()));
        System.out.println("stopped before it ran: " + pool.shutdownNow());
        go.countDown();
        terminate(pool);
        threads.joinAll();
    }

    /** The waits of a thread whose pool shuts down, and the interrupt flag of the tasks. */
    static void waitsAndFlags() throws Exception {
        Threads threads = new Threads("drain-");
        Scripted queue = new Scripted();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, queue, threads);
        CountDownLatch release = new CountDownLatch(1);
        pool.execute(() -> await(release));
        pool.execute(named("first queued"));
        pool.execute(named("second queued"));
        pool.shutdown();
        release.countDown();
        terminate(pool);
        threads.joinAll();
        System.out.println("shut down with two queued:" + queue.asked());

        Threads own = new Threads("own-");
        Scripted flagged = new Scripted();
        ThreadPoolExecutor one = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, flagged, own);
        one.execute(() -> Thread.currentThread().interrupt());
        until("a second wait", () -> flagged.count("take") == 2);
        CountDownLatch next = new CountDownLatch(1);
        one.execute(() -> {
            System.out.println("the task after one that interrupted itself: interrupted "
                    + Thread.currentThread().isInterrupted());
            next.countDown();
        });
        await(next);
        until("a third wait", () -> flagged.count("take") == 3);
        System.out.println("its thread asked:" + flagged.asked());
        finish(one, own);

        Threads stops = new Threads("stops-");
        Scripted stopping = new Scripted();
        ThreadPoolExecutor stopped = new ThreadPoolExecutor(1, 1, 1, TimeUnit.DAYS, stopping, stops);
        stopping.script.add(() -> {
            stopped.shutdownNow();
            Thread.interrupted();
            return () -> System.out.println(
                    "a task taken as the pool stops: interrupted " + Thread.currentThread().isInterrupted());
        });
        stopped.prestartCoreThread();
        terminate(stopped);
        stops.joinAll();
        System.out.println("then:" + stopping.asked() + "; " + state(stopped));
    }

    public static void main(String[] args) throws Exception {
        decisionsAcrossCalls();
        purgesThatThrow();
        factories();
        handlers();
        hooks();
        queues();
        tasks();
        interrupts();
        waitsThatDoNotWait();
        endsOfWaits();
        waitsAndFlags();
        coreTimeOutSetTwice();
        threadsBeingMade();
        aWaitWhileAThreadIsMade();
        stoppedBeforeTheFirstTask();
    }

    /** Only turning the core time-out on wakes the threads that wait. */
    static void coreTimeOutSetTwice() throws Exception {
        AtomicInteger interrupts = new AtomicInteger();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 1, TimeUnit.HOURS, new LinkedBlockingQueue<>(),
                task -> new Thread(task) {
                    @Override
                    public void interrupt() {
                        interrupts.incrementAndGet();
                        super.interrupt();
                    }
                });
        pool.prestartAllCoreThreads();
        pause();
        for (boolean value : new boolean[] {false, true, true, false, false}) {
            pool.allowCoreThreadTimeOut(value);
            pause();
            System.out.println("core time-out " + value + ": interrupts " + interrupts.get() + " pool "
                    + pool.getPoolSize());
        }
        pool.shutdownNow();
        terminate(pool);
    }
}
