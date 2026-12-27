import java.lang.ref.WeakReference;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.CountDownLatch;

/** Runs that are cancelled before they come due, and what a waiting timer lets go of. */
public class TimerCancels {
    static class Counted extends TimerTask {
        volatile int runs;

        @Override
        public void run() {
            runs++;
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Timer timer = new Timer();
        onceBeforeItsRun(timer);
        betweenRuns(timer, false);
        betweenRuns(timer, true);
        whileRunning(timer, false);
        whileRunning(timer, true);
        released(timer);
        timer.cancel();
    }

    /** The cancelled run comes due with its appointment still queued. */
    static void onceBeforeItsRun(Timer timer) throws InterruptedException {
        Counted task = new Counted();
        timer.schedule(task, 30);
        System.out.println("once cancel " + task.cancel());
        Thread.sleep(60);
        System.out.println("once runs " + task.runs + ", purge " + timer.purge());
    }

    static void betweenRuns(Timer timer, boolean fixedRate) throws InterruptedException {
        CountDownLatch first = new CountDownLatch(1);
        int[] runs = new int[1];
        TimerTask task = new TimerTask() {
            @Override
            public void run() {
                runs[0]++;
                first.countDown();
            }
        };
        if (fixedRate) {
            timer.scheduleAtFixedRate(task, 0, 100);
        } else {
            timer.schedule(task, 0, 100);
        }
        first.await();
        boolean cancelled = task.cancel();
        Thread.sleep(150);
        System.out.println("between runs, fixed rate " + fixedRate + ": " + cancelled + " "
                + task.cancel() + ", runs " + runs[0] + ", purge " + timer.purge());
    }

    /** Another thread cancels while the task runs: the run ends, and no other follows. */
    static void whileRunning(Timer timer, boolean repeating) throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        CountDownLatch ended = new CountDownLatch(1);
        int[] runs = new int[1];
        TimerTask task = new TimerTask() {
            @Override
            public void run() {
                runs[0]++;
                started.countDown();
                try {
                    cancelled.await();
                } catch (InterruptedException e) {
                    System.out.println("interrupted");
                }
                ended.countDown();
            }
        };
        if (repeating) {
            timer.schedule(task, 0, 10);
        } else {
            timer.schedule(task, 0);
        }
        started.await();
        boolean answer = task.cancel();
        cancelled.countDown();
        ended.await();
        Thread.sleep(50);
        System.out.println("while running, repeating " + repeating + ": " + answer + ", runs "
                + runs[0]);
    }

    /** A finished task and a purged one can be collected while the timer's thread waits. */
    static void released(Timer timer) throws InterruptedException {
        WeakReference<TimerTask> finished = finished(timer);
        // An earlier task stays queued: the JVM's thread can hold the one it waits for.
        timer.schedule(new Counted(), 50_000);
        WeakReference<TimerTask> purged = purged(timer);
        for (int i = 0; i < 100 && !(finished.refersTo(null) && purged.refersTo(null)); i++) {
            System.gc();
            Thread.sleep(10);
        }
        System.out.println("released " + finished.refersTo(null) + " " + purged.refersTo(null));
    }

    private static WeakReference<TimerTask> finished(Timer timer) throws InterruptedException {
        Counted task = new Counted();
        timer.schedule(task, 0);
        Thread.sleep(30);
        return new WeakReference<>(task);
    }

    private static WeakReference<TimerTask> purged(Timer timer) {
        Counted task = new Counted();
        timer.schedule(task, 100_000);
        task.cancel();
        timer.purge();
        return new WeakReference<>(task);
    }
}
