import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.CountDownLatch;

/** A timer's thread: its name and daemon status, how it ends, and what it keeps alive. */
public class TimerThread {
    interface Body {
        void run() throws Exception;
    }

    static TimerTask task(Body body) {
        return new TimerTask() {
            @Override
            public void run() {
                try {
                    body.run();
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }

    static Thread threadOf(Timer timer) throws InterruptedException {
        Thread[] found = new Thread[1];
        CountDownLatch ran = new CountDownLatch(1);
        timer.schedule(task(() -> {
            found[0] = Thread.currentThread();
            ran.countDown();
        }), 0);
        ran.await();
        return found[0];
    }

    static void show(Timer timer) throws InterruptedException {
        Thread thread = threadOf(timer);
        System.out.println(thread.getName() + " daemon " + thread.isDaemon() + " priority "
                + thread.getPriority() + " group " + thread.getThreadGroup().getName());
        timer.cancel();
        thread.join(5000);
        System.out.println("alive " + thread.isAlive());
    }

    public static void main(String[] args) throws InterruptedException {
        show(new Timer());
        show(new Timer("named"));
        show(new Timer(false));
        show(new Timer(true));
        show(new Timer("both", true));
        Thread maker = new Thread(() -> {
            try {
                Thread.currentThread().setPriority(3);
                show(new Timer());
            } catch (InterruptedException e) {
                System.out.println("interrupted");
            }
        });
        maker.setDaemon(true);
        maker.start();
        maker.join();
        interrupts();
        thrown();
        dropped();

        // A daemon timer with work left does not keep the program running; the other one does,
        // after main has ended, until its task cancels it.
        Timer daemon = new Timer(true);
        daemon.schedule(task(() -> System.out.println("never")), 100_000);
        daemon.schedule(task(() -> { }), 0, 1);
        Timer last = new Timer("last");
        last.schedule(task(() -> {
            System.out.println("after main");
            last.cancel();
        }), 50);
        System.out.println("main ends");
    }

    /** An interrupt of an idle timer is lost; one raised by a task reaches the next due task. */
    static void interrupts() throws InterruptedException {
        Timer timer = new Timer();
        Thread thread = threadOf(timer);
        Thread.sleep(20);
        thread.interrupt();
        Thread.sleep(20);
        timer.schedule(task(() -> System.out.println("after an idle interrupt "
                + Thread.currentThread().isInterrupted() + " " + thread.isAlive())), 0);
        Thread.sleep(20);
        CountDownLatch done = new CountDownLatch(1);
        timer.schedule(task(() -> {
            Thread.sleep(20);
            Thread.currentThread().interrupt();
        }), 0);
        timer.schedule(task(() -> {
            System.out.println("next task " + Thread.currentThread().isInterrupted());
            done.countDown();
        }), 1);
        done.await();
        timer.cancel();
    }

    static void thrown() throws InterruptedException {
        Timer timer = new Timer("boom");
        Thread thread = threadOf(timer);
        thread.setUncaughtExceptionHandler(
                (t, e) -> System.out.println(t.getName() + " ended: " + e.getMessage()));
        TimerTask later = task(() -> System.out.println("never"));
        timer.schedule(later, 100_000);
        TimerTask thrower = task(() -> {
            throw new IllegalArgumentException("oops");
        });
        timer.schedule(thrower, 0, 10);
        thread.join(5000);
        System.out.println("alive " + thread.isAlive());
        try {
            timer.schedule(task(() -> { }), 1);
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
        System.out.println(later.cancel() + " " + thrower.cancel() + " " + timer.purge());
    }

    /** A timer the program dropped runs what it has, then its thread ends. */
    static void dropped() throws InterruptedException {
        Thread[] found = new Thread[2];
        CountDownLatch ran = new CountDownLatch(3);
        start(found, ran);
        ran.await();
        for (int i = 0; i < 200 && (found[0].isAlive() || found[1].isAlive()); i++) {
            System.gc();
            Thread.sleep(20);
        }
        System.out.println("dropped alive " + found[0].isAlive() + " " + found[1].isAlive());
    }

    private static void start(Thread[] found, CountDownLatch ran) throws InterruptedException {
        Timer finishing = new Timer();
        found[0] = threadOf(finishing);
        finishing.schedule(task(() -> {
            System.out.println("outstanding task ran");
            ran.countDown();
        }), 60);
        finishing.schedule(task(() -> ran.countDown()), 1);
        Timer cancelled = new Timer();
        found[1] = threadOf(cancelled);
        TimerTask far = task(() -> System.out.println("never"));
        cancelled.schedule(far, 100_000);
        far.cancel();
        ran.countDown();
    }
}
