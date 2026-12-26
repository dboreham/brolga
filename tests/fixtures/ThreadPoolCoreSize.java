import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * ThreadPoolExecutor.setCorePoolSize: the errors, how many threads a larger core size starts for
 * queued tasks, and when the threads a smaller one leaves over end. Only what does not depend on
 * how threads are scheduled is printed.
 */
public class ThreadPoolCoreSize {
    static int asked;
    static String factoryMode = "ok";
    static CountDownLatch gate;

    static final ThreadFactory FACTORY = r -> {
        asked++;
        if (factoryMode.equals("null")) {
            return null;
        }
        if (factoryMode.equals("throw")) {
            throw new IllegalStateException("factory");
        }
        Thread t = new Thread(r);
        t.setDaemon(true);
        return t;
    };

    static final Runnable BLOCK = () -> {
        CountDownLatch g = gate;
        try {
            g.await();
        } catch (InterruptedException e) {
            // shutdownNow at the end of a case.
        }
    };

    static ThreadPoolExecutor pool(int core, int max, long keepMillis, BlockingQueue<Runnable> queue) {
        asked = 0;
        factoryMode = "ok";
        gate = new CountDownLatch(1);
        return new ThreadPoolExecutor(core, max, keepMillis, TimeUnit.MILLISECONDS, queue, FACTORY);
    }

    static ThreadPoolExecutor pool(int core, int max, long keepMillis) {
        return pool(core, max, keepMillis, new LinkedBlockingQueue<>());
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void show(String label, ThreadPoolExecutor p) {
        System.out.println("  " + label + ": core " + p.getCorePoolSize() + " pool " + p.getPoolSize() + " asked "
                + asked + " largest " + p.getLargestPoolSize());
    }

    static void set(ThreadPoolExecutor p, int core) {
        try {
            p.setCorePoolSize(core);
            show("set " + core, p);
        } catch (RuntimeException e) {
            System.out.println("  set " + core + " threw " + e.getClass().getName() + ": " + e.getMessage());
            show("after", p);
        }
    }

    static void finish(ThreadPoolExecutor p) {
        factoryMode = "ok";
        p.shutdownNow();
        gate.countDown();
    }

    static ThreadPoolExecutor busy(int core, int max, int tasks) {
        ThreadPoolExecutor p = pool(core, max, 0);
        for (int i = 0; i < tasks; i++) {
            p.execute(BLOCK);
        }
        sleep(50);
        return p;
    }

    public static void main(String[] args) {
        System.out.println("errors");
        ThreadPoolExecutor p = pool(1, 3, 0);
        for (int core : new int[] {-1, 4, Integer.MIN_VALUE, Integer.MAX_VALUE, 3, 0}) {
            set(p, core);
        }
        p.shutdown();
        for (int core : new int[] {-1, 4, 2}) {
            set(p, core);
        }

        System.out.println("empty queue");
        p = pool(1, 10, 0);
        set(p, 4);
        p.execute(BLOCK);
        set(p, 6);
        finish(p);

        for (int core : new int[] {1, 2, 4, 6, 10}) {
            System.out.println("one busy, 5 queued, core 1 to " + core);
            p = busy(1, 10, 6);
            set(p, core);
            finish(p);
        }

        int[][] sizes = {{2, 5}, {2, 2}, {4, 2}, {0, 1}, {0, 0}, {0, 7}, {9, 10}};
        for (int[] size : sizes) {
            System.out.println("no threads, 4 queued, core " + size[0] + " to " + size[1]);
            p = pool(size[0], 10, 0);
            for (int i = 0; i < 4; i++) {
                p.getQueue().add(BLOCK);
            }
            set(p, size[1]);
            finish(p);
        }

        System.out.println("pool above the core size");
        p = pool(1, 3, 3_600_000, new ArrayBlockingQueue<>(2));
        for (int i = 0; i < 5; i++) {
            p.execute(BLOCK);
        }
        sleep(50);
        set(p, 3);
        p.setMaximumPoolSize(8);
        set(p, 4);
        finish(p);

        for (String mode : new String[] {"null", "throw"}) {
            System.out.println("factory " + mode);
            p = busy(1, 10, 6);
            factoryMode = mode;
            set(p, 5);
            factoryMode = "ok";
            set(p, 5);
            set(p, 6);
            finish(p);
        }

        System.out.println("a factory that empties the queue");
        LinkedBlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        gate = new CountDownLatch(1);
        ThreadPoolExecutor drained = new ThreadPoolExecutor(0, 10, 0, TimeUnit.MILLISECONDS, queue, r -> {
            asked++;
            queue.clear();
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        asked = 0;
        for (int i = 0; i < 4; i++) {
            queue.add(BLOCK);
        }
        set(drained, 4);
        finish(drained);

        System.out.println("shut down");
        p = busy(1, 10, 6);
        p.shutdown();
        set(p, 4);
        finish(p);
        p = pool(0, 10, 0);
        p.getQueue().add(BLOCK);
        p.getQueue().add(BLOCK);
        p.shutdown();
        set(p, 4);
        finish(p);
        p = busy(1, 10, 6);
        p.shutdownNow();
        // The interrupted thread ends at a time of its own.
        while (!p.isTerminated()) {
            sleep(1);
        }
        set(p, 4);
        finish(p);

        for (long keep : new long[] {0, 3_600_000}) {
            System.out.println("smaller, idle, keep " + keep);
            p = pool(3, 3, keep);
            p.prestartAllCoreThreads();
            sleep(50);
            // The idle threads end at a time of their own, so the size is read later.
            p.setCorePoolSize(1);
            sleep(300);
            show("later", p);
            finish(p);
        }
        System.out.println("smaller, idle, keep 1000");
        p = pool(3, 3, 1000);
        p.prestartAllCoreThreads();
        sleep(1500);
        set(p, 1);
        sleep(100);
        show("within the keep-alive time", p);
        sleep(1900);
        show("past it", p);
        finish(p);

        System.out.println("smaller, busy");
        p = busy(3, 3, 3);
        set(p, 1);
        gate.countDown();
        sleep(300);
        show("released", p);
        finish(p);
    }
}
