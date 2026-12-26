import java.util.*;
import java.util.concurrent.*;

/** What allowCoreThreadTimeOut does to threads that wait and threads that run. */
public class CoreTimeOutProbe {
    static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    static void say(String s) {
        LOG.add(s);
    }

    static class Queue_ extends LinkedBlockingQueue<Runnable> {
        @Override
        public Runnable take() throws InterruptedException {
            say("take");
            try {
                return super.take();
            } catch (InterruptedException e) {
                say("take interrupted");
                throw e;
            }
        }

        @Override
        public Runnable poll(long t, TimeUnit u) throws InterruptedException {
            say("poll " + u.toSeconds(t) + "s");
            try {
                return super.poll(t, u);
            } catch (InterruptedException e) {
                say("poll interrupted");
                throw e;
            }
        }

        @Override
        public boolean isEmpty() {
            say("isEmpty");
            return super.isEmpty();
        }
    }

    static void flush(String label) throws InterruptedException {
        Thread.sleep(100);
        synchronized (LOG) {
            System.out.println(label + ": " + LOG);
            LOG.clear();
        }
    }

    static ThreadPoolExecutor pool(int core, int max, long keep) {
        return new ThreadPoolExecutor(core, max, keep, TimeUnit.SECONDS, new Queue_(), r -> new Thread(r) {
            @Override
            public void interrupt() {
                say("interrupt()");
                super.interrupt();
            }
        });
    }

    public static void main(String[] args) throws Exception {
        ThreadPoolExecutor p = pool(2, 2, 100);
        p.prestartAllCoreThreads();
        flush("started");
        p.allowCoreThreadTimeOut(false);
        flush("false while false");
        p.allowCoreThreadTimeOut(true);
        flush("true");
        p.allowCoreThreadTimeOut(true);
        flush("true again");
        p.allowCoreThreadTimeOut(false);
        flush("false");
        p.allowCoreThreadTimeOut(false);
        flush("false again");
        System.out.println("size " + p.getPoolSize() + " allows " + p.allowsCoreThreadTimeOut());
        p.shutdownNow();
        p.awaitTermination(1, TimeUnit.SECONDS);
        flush("end");

        p = pool(1, 2, 100);
        CountDownLatch release = new CountDownLatch(1);
        p.execute(() -> {
            try {
                release.await();
                say("task undisturbed");
            } catch (InterruptedException e) {
                say("task interrupted");
            }
        });
        flush("busy");
        p.allowCoreThreadTimeOut(true);
        flush("true while busy");
        release.countDown();
        flush("released");
        p.shutdownNow();
        p.awaitTermination(1, TimeUnit.SECONDS);
        flush("end");

        p = pool(1, 1, 0);
        for (boolean v : new boolean[] {true, false}) {
            try {
                p.allowCoreThreadTimeOut(v);
                System.out.println("keep 0, " + v + " accepted");
            } catch (IllegalArgumentException e) {
                System.out.println("keep 0, " + v + ": " + e.getMessage() + " allows " + p.allowsCoreThreadTimeOut());
            }
        }
        p.shutdown();
        p.allowCoreThreadTimeOut(false);
        System.out.println("after shutdown accepted");
    }
}
