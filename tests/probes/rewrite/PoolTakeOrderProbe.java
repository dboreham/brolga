import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Which questions a ThreadPoolExecutor's thread puts to its queue, and in what order, where more
 * than one reason to end or to wait meets. Uses PoolTakeProbe's queue and log.
 */
public class PoolTakeOrderProbe {
    static Runnable block(CountDownLatch gate) {
        return () -> {
            try {
                gate.await();
            } catch (InterruptedException e) {
                PoolTakeProbe.log("block interrupted");
            }
        };
    }

    static void sleep(long ms) {
        PoolTakeProbe.sleep(ms);
    }

    static void clear() {
        synchronized (PoolTakeProbe.class) {
            PoolTakeProbe.LOG.clear();
        }
    }

    static void end() {
        PoolTakeProbe.dump("later");
        PoolTakeProbe.finish();
    }

    public static void main(String[] args) {
        shutDownAndOverMaximum(true);
        shutDownAndOverMaximum(false);
        maximumLoweredByIsEmpty();
        shutDownInsideAWait(1, false);
        shutDownInsideAWait(1, true);
        shutDownInsideAWait(2, false);
        shutDownInsideAWait(2, true);
        shutDownInsideTake();
        stoppedByIsEmpty();
        removeInsideIsEmpty();
        ranOutWhileAThreadIsMade();
        maximumLoweredWhileAThreadIsMade();
        ranOutWhileQueuedAndAThreadIsMade();
        takeAnswersNullWhileAThreadAboveTheCoreIsMade();
        stoppedBeforeTheThreadRuns();
        aboutToWaitWhileAThreadAboveTheCoreIsMade();
    }

    /** No setter is called, so no interrupt comes between: the first wait asked is the answer. */
    static void aboutToWaitWhileAThreadAboveTheCoreIsMade() {
        PoolTakeProbe.scenario("a task ends while the factory makes a thread above the core size");
        PoolTakeProbe.made = 0;
        CountDownLatch gate = new CountDownLatch(1);
        PoolTakeProbe.queue = new PoolTakeProbe.Queue() {
            @Override
            public boolean offer(Runnable task) {
                return false;
            }
        };
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 2, 3_600_000, TimeUnit.MILLISECONDS,
                PoolTakeProbe.queue, slow(gate::countDown));
        PoolTakeProbe.pool = pool;
        pool.execute(PoolTakeProbe.task("x", block(gate)));
        sleep(40);
        pool.execute(PoolTakeProbe.task("y"));
        sleep(100);
        end();
    }

    static void stoppedBeforeTheThreadRuns() {
        PoolTakeProbe.scenario("stopped before the thread runs, which was made for a task");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(1, 1, 100);
        CountDownLatch go = new CountDownLatch(1);
        pool.setThreadFactory(work -> PoolTakeProbe.FACTORY.newThread(() -> {
            while (go.getCount() > 0) {
                Thread.onSpinWait();
                Thread.yield();
            }
            work.run();
        }));
        pool.execute(PoolTakeProbe.task("a"));
        pool.shutdownNow();
        go.countDown();
        sleep(100);
        end();
    }

    static void ranOutWhileQueuedAndAThreadIsMade() {
        PoolTakeProbe.scenario("a poll runs out, a task queued, while the factory makes another thread");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(2, 2, 50);
        pool.allowCoreThreadTimeOut(true);
        pool.setThreadFactory(slow(() -> { }));
        PoolTakeProbe.queue.waits.add(() -> {
            sleep(60);
            PoolTakeProbe.queue.add(PoolTakeProbe.task("late"));
            return null;
        });
        pool.prestartCoreThread();
        sleep(10);
        pool.prestartCoreThread();
        sleep(200);
        end();
    }

    static void takeAnswersNullWhileAThreadAboveTheCoreIsMade() {
        PoolTakeProbe.scenario("take answers null while the factory makes a thread above the core size");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(1, 2, 3_600_000);
        pool.setThreadFactory(slow(() -> pool.setCorePoolSize(1)));
        PoolTakeProbe.queue.waits.add(() -> {
            sleep(60);
            Thread.interrupted();
            return null;
        });
        pool.prestartCoreThread();
        sleep(20);
        pool.setCorePoolSize(2);
        pool.prestartCoreThread();
        sleep(200);
        end();
    }

    static void shutDownAndOverMaximum(boolean queued) {
        PoolTakeProbe.scenario("shut down and over the maximum, tasks queued " + queued);
        ThreadPoolExecutor pool = PoolTakeProbe.pool(2, 2, 3_600_000);
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1);
        pool.execute(PoolTakeProbe.task("x", block(first)));
        pool.execute(PoolTakeProbe.task("y", block(second)));
        if (queued) {
            pool.execute(PoolTakeProbe.task("a"));
            pool.execute(PoolTakeProbe.task("b"));
        }
        sleep(40);
        pool.shutdown();
        pool.setCorePoolSize(1);
        pool.setMaximumPoolSize(1);
        clear();
        first.countDown();
        sleep(60);
        second.countDown();
        sleep(60);
        end();
    }

    static void maximumLoweredByIsEmpty() {
        PoolTakeProbe.scenario("shut down, isEmpty lowers the maximum and says not empty");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(2, 2, 3_600_000);
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1);
        pool.execute(PoolTakeProbe.task("x", block(first)));
        pool.execute(PoolTakeProbe.task("y", block(second)));
        pool.execute(PoolTakeProbe.task("a"));
        sleep(40);
        pool.shutdown();
        clear();
        PoolTakeProbe.queue.empties.add(real -> {
            pool.setCorePoolSize(1);
            pool.setMaximumPoolSize(1);
            return false;
        });
        first.countDown();
        sleep(60);
        second.countDown();
        sleep(60);
        end();
    }

    static void shutDownInsideAWait(int threads, boolean queued) {
        PoolTakeProbe.scenario("shut down inside a poll that answers null, threads " + threads + ", queued " + queued);
        ThreadPoolExecutor pool = PoolTakeProbe.pool(threads, threads, 3_600_000);
        pool.allowCoreThreadTimeOut(true);
        PoolTakeProbe.queue.waits.add(() -> {
            sleep(40);
            clear();
            if (queued) {
                PoolTakeProbe.queue.add(PoolTakeProbe.task("late"));
            }
            pool.shutdown();
            Thread.interrupted();
            return null;
        });
        pool.prestartAllCoreThreads();
        sleep(200);
        end();
    }

    static void shutDownInsideTake() {
        PoolTakeProbe.scenario("shut down inside a take that answers null, a task queued");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(1, 1, 100);
        PoolTakeProbe.queue.waits.add(() -> {
            PoolTakeProbe.queue.add(PoolTakeProbe.task("late"));
            pool.shutdown();
            Thread.interrupted();
            return null;
        });
        pool.prestartCoreThread();
        sleep(200);
        end();
    }

    /** Answers the first isEmpty that a pool thread asks, not one that main asks. */
    static void onAThread(Runnable action) {
        PoolTakeProbe.queue.empties.add(new PoolTakeProbe.Empty() {
            @Override
            public boolean answer(boolean real) {
                if (Thread.currentThread().getName().equals("main")) {
                    PoolTakeProbe.queue.empties.add(this);
                    return real;
                }
                action.run();
                return false;
            }
        });
    }

    static void stoppedByIsEmpty() {
        PoolTakeProbe.scenario("shut down, a thread's isEmpty calls shutdownNow and says not empty");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(1, 1, 100);
        pool.prestartCoreThread();
        sleep(40);
        clear();
        onAThread(pool::shutdownNow);
        pool.shutdown();
        sleep(100);
        end();
    }

    static void removeInsideIsEmpty() {
        PoolTakeProbe.scenario("shut down, a thread's isEmpty calls remove and says not empty");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(1, 1, 100);
        pool.prestartCoreThread();
        sleep(40);
        clear();
        onAThread(() -> pool.remove(PoolTakeProbe.task("none")));
        pool.shutdown();
        sleep(100);
        end();
    }

    /** Makes threads as PoolTakeProbe does; the second one only after {@code during}. */
    static ThreadFactory slow(Runnable during) {
        int[] calls = new int[1];
        return work -> {
            if (++calls[0] == 2) {
                during.run();
                sleep(200);
                PoolTakeProbe.log("factory returns");
            }
            return PoolTakeProbe.FACTORY.newThread(work);
        };
    }

    static void ranOutWhileAThreadIsMade() {
        PoolTakeProbe.scenario("a poll runs out while the factory makes another thread, a task queued");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(2, 2, 50);
        pool.allowCoreThreadTimeOut(true);
        pool.setThreadFactory(slow(() -> PoolTakeProbe.queue.waits.add(() -> null)));
        pool.prestartCoreThread();
        sleep(10);
        pool.prestartCoreThread();
        sleep(200);
        end();
    }

    static void maximumLoweredWhileAThreadIsMade() {
        PoolTakeProbe.scenario("the maximum is lowered while the factory makes a second thread");
        ThreadPoolExecutor pool = PoolTakeProbe.pool(2, 2, 3_600_000);
        pool.setThreadFactory(slow(() -> {
            pool.setCorePoolSize(1);
            pool.setMaximumPoolSize(1);
        }));
        pool.prestartCoreThread();
        sleep(40);
        pool.prestartCoreThread();
        sleep(100);
        end();
    }
}
