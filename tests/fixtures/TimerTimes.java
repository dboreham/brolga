import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.CountDownLatch;

/** Order and count of runs, fixed delay against fixed rate, and times in the past. */
public class TimerTimes {
    static final List<String> ran = new ArrayList<>();

    static TimerTask named(String name, CountDownLatch done) {
        return new TimerTask() {
            @Override
            public void run() {
                ran.add(name);
                done.countDown();
            }
        };
    }

    public static void main(String[] args) throws InterruptedException {
        order();
        repeats(false);
        repeats(true);
        past();
        hog();
    }

    /** Tasks run by the time they are due, a past date before a later past date. */
    static void order() throws InterruptedException {
        Timer timer = new Timer();
        CountDownLatch gate = new CountDownLatch(1);
        timer.schedule(new TimerTask() {
            @Override
            public void run() {
                try {
                    gate.await();
                } catch (InterruptedException e) {
                    ran.add("interrupted");
                }
            }
        }, 0);
        Thread.sleep(20);
        CountDownLatch done = new CountDownLatch(6);
        long now = System.currentTimeMillis();
        timer.schedule(named("in 90", done), 90);
        timer.schedule(named("in 30", done), 30);
        timer.schedule(named("in 60", done), 60);
        timer.schedule(named("now", done), 0);
        timer.schedule(named("2s ago", done), new Date(now - 2000));
        timer.schedule(named("5s ago", done), new Date(now - 5000));
        gate.countDown();
        done.await();
        System.out.println(ran);
        timer.cancel();
    }

    /** The first run takes longer than three periods. */
    static void repeats(boolean fixedRate) throws InterruptedException {
        Timer timer = new Timer();
        CountDownLatch done = new CountDownLatch(1);
        long[] times = new long[5];
        TimerTask task = new TimerTask() {
            int runs;

            @Override
            public void run() {
                times[runs] = scheduledExecutionTime();
                if (runs == 0) {
                    try {
                        Thread.sleep(130);
                    } catch (InterruptedException e) {
                        System.out.println("interrupted");
                    }
                }
                if (++runs == times.length) {
                    System.out.println("cancel " + cancel() + " " + cancel());
                    done.countDown();
                }
            }
        };
        if (fixedRate) {
            timer.scheduleAtFixedRate(task, 10, 40);
        } else {
            timer.schedule(task, 10, 40);
        }
        done.await();
        Thread.sleep(100);
        boolean exact = true;
        boolean apart = true;
        for (int i = 1; i < times.length; i++) {
            exact &= times[i] - times[i - 1] == 40;
            apart &= times[i] - times[i - 1] >= 40;
        }
        System.out.println("fixed rate " + fixedRate + ": exact " + exact + ", apart " + apart
                + ", waited for the slow run " + (times[1] - times[0] >= 130));
        timer.cancel();
    }

    static void past() throws InterruptedException {
        Timer timer = new Timer();
        long base = System.currentTimeMillis() - 1000;
        CountDownLatch caughtUp = new CountDownLatch(4);
        TimerTask rate = new TimerTask() {
            int runs;

            @Override
            public void run() {
                System.out.println("rate " + (scheduledExecutionTime() - base));
                caughtUp.countDown();
                if (++runs == 4) {
                    cancel();
                }
            }
        };
        timer.scheduleAtFixedRate(rate, new Date(base), 300);
        caughtUp.await();
        int[] runs = new int[1];
        TimerTask delay = new TimerTask() {
            @Override
            public void run() {
                runs[0]++;
                System.out.println("delay from now " + (scheduledExecutionTime() >= base + 1000));
            }
        };
        timer.schedule(delay, new Date(base), 100_000);
        Thread.sleep(50);
        System.out.println("delay runs " + runs[0] + ", cancel " + delay.cancel());

        int[] once = new int[1];
        TimerTask forever = new TimerTask() {
            @Override
            public void run() {
                once[0]++;
            }
        };
        TimerTask never = new TimerTask() {
            @Override
            public void run() {
                System.out.println("never");
            }
        };
        timer.schedule(forever, 0, Long.MAX_VALUE);
        timer.schedule(never, new Date(Long.MAX_VALUE));
        Thread.sleep(50);
        System.out.println("huge period runs " + once[0] + ", cancel " + forever.cancel() + " "
                + never.cancel());
        timer.cancel();
    }

    /** A task that is always due again leaves the other threads their turns. */
    static void hog() throws InterruptedException {
        Timer timer = new Timer();
        int[] runs = new int[1];
        timer.schedule(new TimerTask() {
            @Override
            public void run() {
                long end = System.currentTimeMillis() + 3;
                while (System.currentTimeMillis() < end) {
                    runs[0]++;
                }
            }
        }, 0, 1);
        Thread.sleep(50);
        timer.cancel();
        System.out.println("main got its turn " + (runs[0] > 0));
    }
}
