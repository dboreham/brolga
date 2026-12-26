import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.RunnableFuture;
import java.util.concurrent.TimeUnit;

/**
 * ExecutorCompletionService on executors that hold their tasks until the program runs them: a task
 * that finishes, fails, is cancelled before or while it runs, is run twice, or is rejected; the
 * futures the executor makes for itself; a queue the program gives; null arguments; and an
 * interrupt that arrives before take or poll. No thread waits, so nothing depends on timing.
 */
public class CompletionServiceMethods {
    /** Keeps every runnable it is handed. */
    static class Holding implements Executor {
        final List<Runnable> held = new ArrayList<>();
        boolean reject;

        @Override
        public void execute(Runnable command) {
            if (reject) {
                throw new RejectedExecutionException("rejected");
            }
            held.add(command);
        }

        void run(int index) {
            held.get(index).run();
        }
    }

    /** An executor service whose futures are its own. */
    static final class Making extends AbstractExecutorService {
        final Holding holding = new Holding();
        final List<String> made = new ArrayList<>();

        @Override
        protected <T> RunnableFuture<T> newTaskFor(Callable<T> callable) {
            made.add("callable");
            return super.newTaskFor(callable);
        }

        @Override
        protected <T> RunnableFuture<T> newTaskFor(Runnable runnable, T value) {
            made.add("runnable " + value);
            return super.newTaskFor(runnable, value);
        }

        @Override
        public void execute(Runnable command) {
            holding.execute(command);
        }

        @Override
        public void shutdown() {
        }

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

    interface Call {
        Object call() throws Exception;
    }

    static String show(Call call) {
        try {
            return String.valueOf(call.call());
        } catch (ExecutionException e) {
            return "execution " + e.getCause();
        } catch (Throwable thrown) {
            return "threw " + thrown.getClass().getSimpleName();
        }
    }

    static String outcome(Future<?> future) {
        if (!future.isDone()) {
            return "pending";
        }
        return show(future::get);
    }

    static void finishing() throws Exception {
        System.out.println("-- finishing");
        Holding executor = new Holding();
        CompletionService<String> service = new ExecutorCompletionService<>(executor);
        System.out.println("empty " + service.poll());
        System.out.println("empty timed " + service.poll(0, TimeUnit.SECONDS));
        Future<String> first = service.submit(() -> "one");
        Future<String> second = service.submit(() -> {
            throw new IllegalStateException("two failed");
        });
        Future<String> third = service.submit(() -> { }, "three");
        Future<String> fourth = service.submit(() -> {
            throw new Error("four failed");
        });
        System.out.println("held " + executor.held.size() + " queued " + (service.poll() != null));
        executor.run(2);
        executor.run(0);
        executor.run(3);
        executor.run(1);
        for (Future<String> expected : List.of(third, first, fourth, second)) {
            Future<String> got = service.take();
            System.out.println((got == expected) + " " + outcome(got));
        }
        System.out.println("drained " + service.poll());
        // The executor may run what it was handed more than once.
        Future<String> again = service.submit(() -> "again");
        executor.run(4);
        executor.run(4);
        System.out.println((service.take() == again) + " " + service.poll());
    }

    static void cancelling() throws Exception {
        System.out.println("-- cancelling");
        Holding executor = new Holding();
        CompletionService<String> service = new ExecutorCompletionService<>(executor);
        Future<String> before = service.submit(() -> "never");
        System.out.println("cancel " + before.cancel(false));
        System.out.println("queued before run " + service.poll());
        executor.run(0);
        Future<String> got = service.take();
        System.out.println((got == before) + " " + got.isCancelled() + " " + outcome(got));

        // A task that cancels itself while it runs through the queue's own view.
        Future<?>[] self = new Future<?>[1];
        Future<String> during = service.submit(() -> {
            System.out.println("running, cancel " + self[0].cancel(true));
            return "late";
        });
        self[0] = during;
        executor.run(1);
        System.out.println("interrupt cleared " + Thread.interrupted());
        got = service.take();
        System.out.println((got == during) + " " + got.isCancelled() + " " + outcome(got));

        // A task that is never run is never queued, however it ends.
        Future<String> dropped = service.submit(() -> "dropped");
        dropped.cancel(true);
        System.out.println("never run " + service.poll());
    }

    static void rejecting() throws Exception {
        System.out.println("-- rejecting");
        Holding executor = new Holding();
        CompletionService<String> service = new ExecutorCompletionService<>(executor);
        executor.reject = true;
        System.out.println(show(() -> service.submit(() -> "x")));
        System.out.println(show(() -> service.submit(() -> { }, "x")));
        System.out.println("queue " + service.poll());
        executor.reject = false;
        Future<String> ok = service.submit(() -> "ok");
        executor.run(0);
        System.out.println((service.take() == ok) + " " + executor.held.size());
    }

    static void making() throws Exception {
        System.out.println("-- making");
        Making executor = new Making();
        CompletionService<String> service = new ExecutorCompletionService<>(executor);
        Future<String> a = service.submit(() -> "a");
        Future<String> b = service.submit(() -> { }, "b");
        System.out.println(executor.made);
        // The future that comes back is the one the executor made, and the queue holds it.
        executor.holding.run(1);
        executor.holding.run(0);
        System.out.println((service.take() == b) + " " + (service.take() == a));

        // An executor that is not an AbstractExecutorService gets a plain FutureTask.
        Holding holding = new Holding();
        CompletionService<String> other = new ExecutorCompletionService<>(holding);
        Future<String> f = other.submit(() -> "f");
        System.out.println(f.getClass().getSimpleName());
        holding.run(0);
        System.out.println(other.poll() == f);
    }

    /** A future that throws from run. */
    static final class Thrower extends AbstractExecutorService {
        final List<Runnable> held = new ArrayList<>();

        @Override
        protected <T> RunnableFuture<T> newTaskFor(Callable<T> callable) {
            return new FutureTask<T>(callable) {
                @Override
                public void run() {
                    throw new IllegalStateException("run threw");
                }
            };
        }

        @Override
        public void execute(Runnable command) {
            held.add(command);
        }

        @Override
        public void shutdown() {
        }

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

    static void throwingRun() throws Exception {
        System.out.println("-- throwing run");
        Thrower executor = new Thrower();
        CompletionService<String> service = new ExecutorCompletionService<>(executor);
        Future<String> f = service.submit(() -> "f");
        try {
            executor.held.get(0).run();
            System.out.println("the executor sees nothing");
        } catch (Throwable thrown) {
            System.out.println("the executor sees " + thrown);
        }
        System.out.println(service.poll() == f);
    }

    static void givenQueue() throws Exception {
        System.out.println("-- given queue");
        Holding executor = new Holding();
        BlockingQueue<Future<String>> queue = new ArrayBlockingQueue<>(1);
        CompletionService<String> service = new ExecutorCompletionService<>(executor, queue);
        Future<String> a = service.submit(() -> "a");
        Future<String> b = service.submit(() -> "b");
        executor.run(0);
        System.out.println("queue holds " + queue.size() + " " + (queue.peek() == a));
        System.out.println(show(() -> {
            executor.run(1);
            return "second queued";
        }));
        System.out.println("b done " + b.isDone() + " queue holds " + queue.size());
        System.out.println((service.poll() == a) + " " + service.poll());
        // A future taken straight from the program's queue is the service's.
        Future<String> c = service.submit(() -> "c");
        executor.run(2);
        System.out.println((queue.take() == c) + " " + queue.size());
    }

    static void nulls() throws Exception {
        System.out.println("-- nulls");
        Holding executor = new Holding();
        System.out.println(show(() -> new ExecutorCompletionService<String>(null)));
        System.out.println(show(() -> new ExecutorCompletionService<String>(null, new LinkedBlockingQueue<>())));
        System.out.println(show(() -> new ExecutorCompletionService<String>(executor, null)));
        CompletionService<String> service = new ExecutorCompletionService<>(executor);
        System.out.println(show(() -> service.submit((Callable<String>) null)));
        System.out.println(show(() -> service.submit(null, "x")));
        System.out.println(show(() -> service.poll(1, null)));
        System.out.println("nothing held " + executor.held.size());
    }

    static void interrupts() throws Exception {
        System.out.println("-- interrupts");
        Holding executor = new Holding();
        CompletionService<String> service = new ExecutorCompletionService<>(executor);
        Future<String> f = service.submit(() -> "f");
        executor.run(0);
        Thread.currentThread().interrupt();
        System.out.println("take " + show(service::take) + " interrupted " + Thread.currentThread().isInterrupted());
        Thread.currentThread().interrupt();
        System.out.println("poll " + show(() -> service.poll(1, TimeUnit.DAYS)) + " interrupted "
                + Thread.currentThread().isInterrupted());
        Thread.currentThread().interrupt();
        System.out.println("plain poll " + (service.poll() == f) + " interrupted "
                + Thread.interrupted());
        // Nothing was lost to the interrupts.
        System.out.println(service.poll());
    }

    public static void main(String[] args) throws Exception {
        finishing();
        cancelling();
        rejecting();
        making();
        throwingRun();
        givenQueue();
        nulls();
        interrupts();
    }
}
