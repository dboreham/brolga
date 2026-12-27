import java.util.Date;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.CountDownLatch;

/** A timer that only the running call still refers to takes the task. Its thread is a daemon:
 * a dropped one may never end without a later collection. */
public class TimerReach {
    /** Its time is read inside `schedule`: collects, and lets the timer's thread look. */
    static class Slow extends Date {
        @Override
        public long getTime() {
            try {
                for (int i = 0; i < 6; i++) {
                    System.gc();
                    Thread.sleep(100);
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return 0;
        }
    }

    interface Call {
        void schedule(TimerTask task);
    }

    static void attempt(String label, Call call) throws InterruptedException {
        CountDownLatch ran = new CountDownLatch(1);
        TimerTask task = new TimerTask() {
            @Override
            public void run() {
                cancel();
                ran.countDown();
            }
        };
        try {
            call.schedule(task);
            ran.await();
            System.out.println(label + ": ran");
        } catch (IllegalStateException e) {
            System.out.println(label + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) throws InterruptedException {
        attempt("once", task -> new Timer(true).schedule(task, new Slow()));
        attempt("fixed delay", task -> new Timer(true).schedule(task, new Slow(), 10));
        attempt("fixed rate", task -> new Timer(true).scheduleAtFixedRate(task, new Slow(), 10));
    }
}
