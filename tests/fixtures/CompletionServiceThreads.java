import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * ExecutorCompletionService with threads: a thread waiting in take or in a timed poll is served by
 * the task that finishes, in the order the threads came; a thread interrupted there leaves with
 * InterruptedException and loses nothing; and a cancelled task, a failed task and a rejected task
 * each reach, or stay out of, the queue as documented. Each step waits for the state it needs, and
 * every timed wait has a time limit no step can reach, so the output depends on no elapsed time.
 */
public class CompletionServiceThreads {
    /** A thread that takes or polls once and keeps what came of it. */
    static final class Taker extends Thread {
        final CompletionService<String> service;
        final boolean timed;
        volatile Future<String> got;
        volatile String ended = "running";

        Taker(String name, CompletionService<String> service, boolean timed) {
            super(name);
            this.service = service;
            this.timed = timed;
        }

        @Override
        public void run() {
            try {
                got = timed ? service.poll(1, TimeUnit.DAYS) : service.take();
                ended = "served" + (Thread.currentThread().isInterrupted() ? " interrupted" : "");
            } catch (InterruptedException e) {
                ended = "interrupted flag=" + Thread.currentThread().isInterrupted();
            }
        }
    }

    static void waiting(Thread t) {
        while (t.getState() != Thread.State.WAITING && t.getState() != Thread.State.TIMED_WAITING) {
            Thread.yield();
        }
    }

    static void settle() {
        for (int i = 0; i < 50; i++) {
            Thread.yield();
        }
    }

    static String value(Future<String> future) throws InterruptedException {
        try {
            return future.get();
        } catch (ExecutionException e) {
            return "failed " + e.getCause().getMessage();
        } catch (java.util.concurrent.CancellationException e) {
            return "cancelled";
        }
    }

    static Callable<String> gated(CountDownLatch gate, String result) {
        return () -> {
            gate.await();
            return result;
        };
    }

    static void served() throws Exception {
        System.out.println("-- served");
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CompletionService<String> service = new ExecutorCompletionService<>(pool);
        CountDownLatch gateA = new CountDownLatch(1);
        CountDownLatch gateB = new CountDownLatch(1);
        CountDownLatch gateC = new CountDownLatch(1);
        Future<String> a = service.submit(gated(gateA, "a"));
        Future<String> b = service.submit(gated(gateB, "b"));
        Future<String> c = service.submit(gated(gateC, "c"));

        Taker first = new Taker("first", service, false);
        Taker second = new Taker("second", service, true);
        first.start();
        waiting(first);
        second.start();
        waiting(second);

        gateB.countDown();
        first.join();
        System.out.println(first.ended + " " + (first.got == b) + " " + value(first.got));
        System.out.println("second still waits " + second.isAlive());
        gateC.countDown();
        second.join();
        System.out.println(second.ended + " " + (second.got == c) + " " + value(second.got));
        gateA.countDown();
        System.out.println((service.take() == a) + " " + service.poll());
        pool.shutdown();
    }

    static void interrupted() throws Exception {
        System.out.println("-- interrupted");
        ExecutorService pool = Executors.newFixedThreadPool(1);
        CompletionService<String> service = new ExecutorCompletionService<>(pool);
        Taker taking = new Taker("taking", service, false);
        Taker polling = new Taker("polling", service, true);
        taking.start();
        waiting(taking);
        polling.start();
        waiting(polling);
        taking.interrupt();
        taking.join();
        System.out.println("taking " + taking.ended + " " + taking.got);
        polling.interrupt();
        polling.join();
        System.out.println("polling " + polling.ended + " " + polling.got);

        // Nothing was lost: the next completion goes to the next taker.
        Taker next = new Taker("next", service, false);
        next.start();
        waiting(next);
        Future<String> f = service.submit(() -> "after");
        next.join();
        System.out.println(next.ended + " " + (next.got == f) + " " + value(next.got));
        pool.shutdown();
    }

    static void cancelled() throws Exception {
        System.out.println("-- cancelled");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CompletionService<String> service = new ExecutorCompletionService<>(pool);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        AtomicReference<String> inTask = new AtomicReference<>("not interrupted");
        Future<String> running = service.submit(() -> {
            started.countDown();
            try {
                never.await();
            } catch (InterruptedException e) {
                inTask.set("interrupted");
            }
            return "late";
        });
        started.await();
        Taker taker = new Taker("taker", service, false);
        taker.start();
        waiting(taker);
        System.out.println("cancel " + running.cancel(true));
        taker.join();
        System.out.println(taker.ended + " " + (taker.got == running) + " " + value(taker.got)
                + " " + running.isCancelled() + " " + inTask.get());

        // A task cancelled while it waits for a thread is queued when the pool gets to it.
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch busy = new CountDownLatch(2);
        Future<String> hold1 = service.submit(() -> {
            busy.countDown();
            release.await();
            return "hold1";
        });
        Future<String> hold2 = service.submit(() -> {
            busy.countDown();
            release.await();
            return "hold2";
        });
        busy.await();
        Future<String> queued = service.submit(() -> "queued");
        System.out.println("cancel queued " + queued.cancel(false));
        settle();
        System.out.println("nothing yet " + service.poll());
        release.countDown();
        int cancelled = 0;
        int normal = 0;
        for (int i = 0; i < 3; i++) {
            Future<String> done = service.take();
            if (done == queued) {
                cancelled++;
            } else if (done == hold1 || done == hold2) {
                normal++;
            }
        }
        System.out.println("cancelled " + cancelled + " normal " + normal + " " + service.poll());
        pool.shutdown();
    }

    static void failed() throws Exception {
        System.out.println("-- failed");
        ExecutorService pool = Executors.newFixedThreadPool(1);
        CompletionService<String> service = new ExecutorCompletionService<>(pool);
        Taker taker = new Taker("taker", service, false);
        taker.start();
        waiting(taker);
        Future<String> f = service.submit(() -> {
            throw new IllegalStateException("task failed");
        });
        taker.join();
        System.out.println(taker.ended + " " + (taker.got == f) + " " + value(taker.got));
        // The pool's thread went on to the next task.
        Future<String> g = service.submit(() -> "after");
        System.out.println((service.take() == g) + " " + value(g));
        pool.shutdown();
    }

    static void rejected() throws Exception {
        System.out.println("-- rejected");
        ExecutorService pool = Executors.newFixedThreadPool(1);
        CompletionService<String> service = new ExecutorCompletionService<>(pool);
        Taker taker = new Taker("taker", service, false);
        taker.start();
        waiting(taker);
        pool.shutdown();
        try {
            service.submit(() -> "late");
            System.out.println("accepted");
        } catch (RejectedExecutionException e) {
            System.out.println("rejected");
        }
        settle();
        System.out.println("taker waits " + taker.isAlive() + " " + taker.getState());
        taker.interrupt();
        taker.join();
        System.out.println(taker.ended + " " + service.poll());
    }

    public static void main(String[] args) throws Exception {
        served();
        interrupted();
        cancelled();
        failed();
        rejected();
    }
}
