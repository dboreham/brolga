import java.util.Date;
import java.util.Timer;
import java.util.TimerTask;

/** The refusals, what `cancel` and `purge` return, and the state of a task. */
public class TimerErrors {
    static class Quiet extends TimerTask {
        @Override
        public void run() {
        }
    }

    interface Call {
        void run() throws Exception;
    }

    static void attempt(String label, Call call) {
        try {
            call.run();
            System.out.println(label + ": ok");
        } catch (NullPointerException e) {
            // The JVM's message describes its own code.
            System.out.println(label + ": NPE");
        } catch (Exception e) {
            System.out.println(label + ": " + e);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        attempt("null name", () -> new Timer((String) null));
        attempt("null name daemon", () -> new Timer(null, true));
        Timer timer = new Timer();
        TimerTask task = new Quiet();
        attempt("negative delay", () -> timer.schedule(task, -1));
        attempt("overflow", () -> timer.schedule(task, Long.MAX_VALUE));
        attempt("zero period", () -> timer.schedule(task, 1, 0));
        attempt("negative period", () -> timer.scheduleAtFixedRate(task, 1, -5));
        attempt("delay and period", () -> timer.schedule(task, -1, 0));
        attempt("overflow and period", () -> timer.schedule(task, Long.MAX_VALUE, 0));
        attempt("fixed rate, delay and period", () -> timer.scheduleAtFixedRate(task, -1, 0));
        attempt("fixed rate, overflow and period", () -> timer.scheduleAtFixedRate(task, Long.MAX_VALUE, 0));
        attempt("null task", () -> timer.schedule(null, 1));
        attempt("null task, negative", () -> timer.schedule(null, -1));
        attempt("null date", () -> timer.schedule(task, (Date) null));
        attempt("null date, period", () -> timer.schedule(task, (Date) null, 5));
        attempt("null date, zero", () -> timer.scheduleAtFixedRate(task, (Date) null, 0));
        attempt("negative date", () -> timer.schedule(task, new Date(-1)));
        attempt("negative date, period", () -> timer.scheduleAtFixedRate(task, new Date(-1), 4));
        attempt("negative date, zero", () -> timer.schedule(task, new Date(-1), 0));
        attempt("first", () -> timer.schedule(task, 100_000));
        attempt("second", () -> timer.schedule(task, 100_000));
        attempt("second, negative", () -> timer.schedule(task, -1));
        Timer other = new Timer();
        attempt("other timer", () -> other.schedule(task, 1));
        other.cancel();
        System.out.println("cancel " + task.cancel() + " " + task.cancel());
        attempt("after cancel", () -> timer.schedule(task, 1));
        TimerTask unused = new Quiet();
        System.out.println("unused " + unused.cancel() + " " + unused.scheduledExecutionTime());
        attempt("unused after cancel", () -> timer.schedule(unused, 1));
        System.out.println("purge " + timer.purge() + " " + timer.purge());

        TimerTask once = new Quiet();
        timer.schedule(once, 0);
        Thread.sleep(30);
        System.out.println("after its run " + once.cancel());
        attempt("run again", () -> timer.schedule(once, 0));

        TimerTask[] inside = new TimerTask[2];
        inside[0] = new TimerTask() {
            @Override
            public void run() {
                System.out.println("one-time inside: " + cancel() + " " + timer.purge());
                attempt("itself again", () -> timer.schedule(inside[0], 1));
            }
        };
        timer.schedule(inside[0], 0);
        Thread.sleep(30);
        inside[1] = new TimerTask() {
            @Override
            public void run() {
                System.out.println("repeating inside: " + cancel() + " " + timer.purge());
            }
        };
        timer.schedule(inside[1], 0, 5);
        Thread.sleep(30);

        TimerTask[] far = new TimerTask[5];
        for (int i = 0; i < far.length; i++) {
            far[i] = new Quiet();
            timer.schedule(far[i], 100_000 + i);
        }
        timer.schedule(new TimerTask() {
            @Override
            public void run() {
                far[1].cancel();
                far[3].cancel();
                far[4].cancel();
                System.out.println("purged " + timer.purge() + " " + timer.purge());
            }
        }, 0);
        Thread.sleep(30);

        timer.cancel();
        timer.cancel();
        System.out.println("left behind " + far[0].cancel() + " " + timer.purge());
        attempt("cancelled timer", () -> timer.schedule(new Quiet(), 1));
        attempt("cancelled timer, used task", () -> timer.schedule(task, 1));
        attempt("cancelled timer, null task", () -> timer.schedule(null, 1));
        attempt("cancelled timer, negative", () -> timer.schedule(new Quiet(), -1));
        attempt("cancelled timer, date", () -> timer.schedule(new Quiet(), new Date(-1)));

        Timer inRun = new Timer();
        inRun.schedule(new TimerTask() {
            @Override
            public void run() {
                System.out.println("last run");
                inRun.cancel();
                attempt("inside cancelled", () -> inRun.schedule(new Quiet(), 0));
                System.out.println("purge " + inRun.purge());
            }
        }, 0, 1);
        Thread.sleep(30);
    }
}
