import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** The threads of a ThreadPoolExecutor around setCorePoolSize. */
public class SetCoreProbe {
    static final AtomicInteger asked = new AtomicInteger();
    static volatile String factoryMode = "ok";
    static CountDownLatch gate = new CountDownLatch(1);

    static final ThreadFactory factory = r -> {
        asked.incrementAndGet();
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

    static final Runnable block = () -> {
        CountDownLatch g = gate;
        while (true) {
            try {
                g.await();
                return;
            } catch (InterruptedException e) {
                System.out.println("    task interrupted");
            }
        }
    };

    static ThreadPoolExecutor pool(int core, int max, long keepMillis, BlockingQueue<Runnable> q) {
        asked.set(0);
        factoryMode = "ok";
        gate = new CountDownLatch(1);
        return new ThreadPoolExecutor(core, max, keepMillis, TimeUnit.MILLISECONDS, q, factory);
    }

    static BlockingQueue<Runnable> unbounded() {
        return new LinkedBlockingQueue<>();
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void show(String label, ThreadPoolExecutor p) {
        System.out.println("  " + label + ": core " + p.getCorePoolSize() + " pool " + p.getPoolSize() + " active "
                + p.getActiveCount() + " queued " + p.getQueue().size() + " asked " + asked.get() + " largest "
                + p.getLargestPoolSize() + " done " + p.getCompletedTaskCount());
    }

    static void set(ThreadPoolExecutor p, int core) {
        try {
            p.setCorePoolSize(core);
            show("set " + core, p);
        } catch (Throwable t) {
            System.out.println("  set " + core + " threw " + t.getClass().getName() + ": " + t.getMessage());
            show("after", p);
        }
    }

    static void finish(ThreadPoolExecutor p) {
        gate.countDown();
        factoryMode = "ok";
        p.shutdownNow();
    }

    public static void main(String[] args) {
        System.out.println("errors");
        ThreadPoolExecutor p = pool(1, 3, 0, unbounded());
        set(p, -1);
        set(p, 4);
        set(p, Integer.MIN_VALUE);
        set(p, Integer.MAX_VALUE);
        set(p, 3);
        set(p, 0);
        p.shutdown();
        set(p, -1);
        set(p, 4);
        set(p, 2);

        for (long keep : new long[] {0, 400, 3_600_000}) {
            System.out.println("shrink idle, keep " + keep);
            p = pool(3, 3, keep, unbounded());
            p.prestartAllCoreThreads();
            sleep(100);
            show("before", p);
            set(p, 1);
            sleep(100);
            show("100 ms", p);
            sleep(600);
            show("700 ms", p);
            set(p, 0);
            sleep(600);
            show("600 ms later", p);
            finish(p);
        }

        System.out.println("shrink idle after they have been idle longer than keep");
        p = pool(3, 3, 400, unbounded());
        p.prestartAllCoreThreads();
        sleep(800);
        set(p, 1);
        sleep(100);
        show("100 ms", p);
        sleep(600);
        show("700 ms", p);
        finish(p);

        for (long keep : new long[] {0, 400}) {
            System.out.println("shrink busy, keep " + keep);
            p = pool(3, 3, keep, unbounded());
            for (int i = 0; i < 3; i++) {
                p.execute(block);
            }
            sleep(100);
            set(p, 1);
            sleep(100);
            show("100 ms", p);
            gate.countDown();
            sleep(100);
            show("released 100 ms", p);
            sleep(600);
            show("released 700 ms", p);
            finish(p);
        }

        System.out.println("grow, empty queue");
        p = pool(1, 10, 0, unbounded());
        set(p, 4);
        p.execute(block);
        set(p, 6);
        finish(p);

        int[][] grows = {{1, 2}, {1, 4}, {1, 6}, {1, 10}};
        for (int[] g : grows) {
            System.out.println("grow " + g[0] + " to " + g[1] + ", one busy, 5 queued");
            p = pool(g[0], 10, 0, unbounded());
            for (int i = 0; i < 6; i++) {
                p.execute(block);
            }
            show("before", p);
            set(p, g[1]);
            sleep(100);
            show("100 ms", p);
            finish(p);
        }

        int[][] none = {{2, 5}, {2, 2}, {4, 2}, {0, 1}, {0, 0}, {0, 7}, {9, 10}};
        for (int[] g : none) {
            System.out.println("no threads, 4 queued, " + g[0] + " to " + g[1]);
            p = pool(g[0], 10, 0, unbounded());
            for (int i = 0; i < 4; i++) {
                p.getQueue().add(block);
            }
            set(p, g[1]);
            sleep(100);
            show("100 ms", p);
            finish(p);
        }

        System.out.println("pool above the core");
        p = pool(1, 3, 3_600_000, new ArrayBlockingQueue<>(2));
        for (int i = 0; i < 5; i++) {
            p.execute(block);
        }
        show("before", p);
        set(p, 3);
        p.setMaximumPoolSize(8);
        set(p, 4);
        finish(p);
        p = pool(1, 3, 3_600_000, new ArrayBlockingQueue<>(2));
        for (int i = 0; i < 5; i++) {
            p.execute(block);
        }
        p.setMaximumPoolSize(8);
        set(p, 2);
        set(p, 8);
        finish(p);

        for (String mode : new String[] {"null", "throw"}) {
            System.out.println("factory " + mode);
            p = pool(1, 10, 0, unbounded());
            for (int i = 0; i < 6; i++) {
                p.execute(block);
            }
            factoryMode = mode;
            set(p, 5);
            factoryMode = "ok";
            set(p, 5);
            set(p, 6);
            finish(p);
        }

        System.out.println("shut down with tasks queued");
        p = pool(1, 10, 0, unbounded());
        for (int i = 0; i < 6; i++) {
            p.execute(block);
        }
        p.shutdown();
        set(p, 4);
        sleep(100);
        show("100 ms", p);
        finish(p);

        System.out.println("shut down, no threads, tasks queued");
        p = pool(0, 10, 0, unbounded());
        p.getQueue().add(block);
        p.getQueue().add(block);
        p.shutdown();
        show("shutdown", p);
        set(p, 4);
        finish(p);

        System.out.println("after shutdownNow");
        p = pool(1, 10, 0, unbounded());
        for (int i = 0; i < 6; i++) {
            p.execute(block);
        }
        p.shutdownNow();
        set(p, 4);
        finish(p);

        System.out.println("quick tasks");
        p = pool(1, 10, 0, unbounded());
        p.execute(block);
        for (int i = 0; i < 20; i++) {
            p.execute(() -> { });
        }
        set(p, 5);
        sleep(100);
        show("100 ms", p);
        finish(p);

        System.out.println("what the queue is asked");
        LinkedBlockingQueue<Runnable> spy = new LinkedBlockingQueue<>() {
            public int size() {
                System.out.println("    queue.size");
                return super.size();
            }

            public boolean isEmpty() {
                System.out.println("    queue.isEmpty");
                return super.size() == 0;
            }
        };
        p = pool(1, 10, 0, spy);
        for (int i = 0; i < 3; i++) {
            p.execute(block);
        }
        System.out.println("   set 4");
        p.setCorePoolSize(4);
        sleep(100);
        System.out.println("   set 1");
        p.setCorePoolSize(1);
        System.out.println("   set 1");
        p.setCorePoolSize(1);
        finish(p);
    }
}
