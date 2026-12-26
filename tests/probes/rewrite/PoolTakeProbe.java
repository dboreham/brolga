import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * What a ThreadPoolExecutor asks its queue, from which thread, and when a thread ends. The queue
 * logs every call; a script decides what its take, poll and isEmpty answer.
 */
public class PoolTakeProbe {
    static final List<String> LOG = new ArrayList<>();
    static volatile ThreadPoolExecutor pool;
    static int made;

    static synchronized void log(String text) {
        if (LOG.size() < 80) {
            LOG.add("    " + Thread.currentThread().getName() + " " + text);
        }
    }

    interface Wait {
        Runnable answer() throws InterruptedException;
    }

    interface Empty {
        boolean answer(boolean real);
    }

    @SuppressWarnings("serial")
    static class Queue extends LinkedBlockingQueue<Runnable> {
        final ConcurrentLinkedQueue<Wait> waits = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<Empty> empties = new ConcurrentLinkedQueue<>();

        private Runnable answer(String call, Wait real) throws InterruptedException {
            log(call + " int=" + Thread.currentThread().isInterrupted() + " size=" + pool.getPoolSize());
            Wait step = waits.poll();
            try {
                Runnable got = step == null ? real.answer() : step.answer();
                log("  " + call.substring(0, 4) + " -> " + (got == null ? "null" : got)
                        + (step == null ? "" : " (scripted)"));
                return got;
            } catch (InterruptedException e) {
                log("  " + call.substring(0, 4) + " -> InterruptedException" + (step == null ? "" : " (scripted)"));
                throw e;
            }
        }

        @Override
        public Runnable take() throws InterruptedException {
            return answer("take()", super::take);
        }

        @Override
        public Runnable poll(long timeout, TimeUnit unit) throws InterruptedException {
            return answer("poll(" + timeout + " " + unit + ")", () -> super.poll(timeout, unit));
        }

        @Override
        public Runnable poll() {
            log("poll()");
            return super.poll();
        }

        @Override
        public Runnable peek() {
            log("peek()");
            return super.peek();
        }

        @Override
        public boolean isEmpty() {
            boolean real = super.size() == 0;
            Empty step = empties.poll();
            boolean got = step == null ? real : step.answer(real);
            log("isEmpty() -> " + got + " size=" + pool.getPoolSize());
            return got;
        }

        @Override
        public int size() {
            log("size()");
            return super.size();
        }

        @Override
        public boolean remove(Object o) {
            log("remove()");
            return super.remove(o);
        }
    }

    static final ThreadFactory FACTORY = r -> {
        Thread t = new Thread(r, "w" + ++made) {
            @Override
            public void interrupt() {
                log("interrupt of " + getName());
                super.interrupt();
            }

            @Override
            public void run() {
                try {
                    super.run();
                } catch (Throwable thrown) {
                    log("dies of " + thrown.getMessage());
                } finally {
                    log("ends");
                }
            }
        };
        t.setDaemon(true);
        log("factory makes " + t.getName());
        return t;
    };

    static Runnable task(String name) {
        return new Runnable() {
            @Override
            public void run() {
                log("runs " + name + " int=" + Thread.currentThread().isInterrupted());
            }

            @Override
            public String toString() {
                return name;
            }
        };
    }

    static Runnable task(String name, Runnable body) {
        return new Runnable() {
            @Override
            public void run() {
                log("runs " + name + " int=" + Thread.currentThread().isInterrupted());
                body.run();
                log("done " + name);
            }

            @Override
            public String toString() {
                return name;
            }
        };
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            log("sleep interrupted");
            Thread.currentThread().interrupt();
        }
    }

    static Queue queue;

    static ThreadPoolExecutor pool(int core, int max, long keepMillis) {
        made = 0;
        queue = new Queue();
        pool = new ThreadPoolExecutor(core, max, keepMillis, TimeUnit.MILLISECONDS, queue, FACTORY);
        return pool;
    }

    static synchronized void dump(String label) {
        System.out.println("  -- " + label + " (pool " + pool.getPoolSize() + ")");
        LOG.forEach(System.out::println);
        LOG.clear();
    }

    static void scenario(String name) {
        System.out.println("== " + name);
    }

    static void finish() {
        queue.waits.clear();
        queue.empties.clear();
        pool.shutdownNow();
        sleep(60);
        synchronized (PoolTakeProbe.class) {
            LOG.clear();
        }
    }

    static Wait nothing() {
        return () -> null;
    }

    static Wait interrupted() {
        return () -> {
            Thread.interrupted();
            throw new InterruptedException();
        };
    }

    public static void main(String[] args) {
        core();
        excess();
        zeroKeepAlive();
        atOnce();
        lastThread();
        sizes();
        keepAlive();
        shutdowns();
        flags();
        callbacks();
        failures();
    }

    static void core() {
        scenario("core thread, then shutdown");
        pool(1, 1, 100);
        pool.execute(task("a"));
        sleep(60);
        dump("after one task");
        pool.shutdown();
        sleep(60);
        dump("after shutdown");
        finish();
    }

    static void excess() {
        scenario("two threads, core lowered to 1, keep 100");
        pool(2, 2, 100);
        pool.prestartAllCoreThreads();
        sleep(60);
        dump("prestarted");
        pool.setCorePoolSize(1);
        sleep(40);
        dump("lowered, within keep-alive");
        sleep(200);
        dump("past keep-alive");
        finish();

        scenario("allowCoreThreadTimeOut(true) while waiting, then all leave");
        pool(2, 2, 100);
        pool.prestartAllCoreThreads();
        sleep(60);
        dump("prestarted");
        pool.allowCoreThreadTimeOut(true);
        sleep(300);
        dump("later");
        finish();

        scenario("allowCoreThreadTimeOut(false) while in timed poll");
        pool(1, 1, 150);
        pool.allowCoreThreadTimeOut(true);
        pool.prestartCoreThread();
        sleep(40);
        pool.allowCoreThreadTimeOut(false);
        sleep(250);
        dump("later");
        finish();

        scenario("core raised while the excess thread is in timed poll");
        pool(1, 2, 150);
        pool.setCorePoolSize(2);
        pool.prestartAllCoreThreads();
        sleep(40);
        pool.setCorePoolSize(1);
        sleep(40);
        pool.setCorePoolSize(2);
        sleep(300);
        dump("later");
        finish();
    }

    static void zeroKeepAlive() {
        scenario("core 0, keep 0, one task");
        pool(0, 1, 0);
        pool.execute(task("a"));
        sleep(60);
        dump("later");
        finish();

        scenario("core 1 max 2 keep 0, two threads, three queued tasks");
        pool(2, 2, 0);
        java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        Runnable block = () -> {
            try {
                gate.await();
            } catch (InterruptedException e) {
                log("block interrupted");
            }
        };
        pool.execute(task("x", block));
        pool.execute(task("y", block));
        pool.execute(task("a"));
        pool.execute(task("b"));
        pool.execute(task("c"));
        sleep(40);
        pool.setCorePoolSize(1);
        dump("busy");
        gate.countDown();
        sleep(100);
        dump("released");
        finish();
    }

    static void atOnce() {
        scenario("timed poll answers null at once, long keep-alive");
        pool(0, 1, 3_600_000);
        queue.waits.add(nothing());
        pool.execute(task("a"));
        sleep(60);
        dump("later");
        finish();

        scenario("take answers null at once, five times");
        pool(1, 1, 100);
        for (int i = 0; i < 5; i++) {
            queue.waits.add(nothing());
        }
        pool.prestartCoreThread();
        sleep(60);
        dump("later");
        finish();

        scenario("take lowers the core size to 0 and answers null");
        pool(1, 1, 100);
        queue.waits.add(() -> {
            pool.setCorePoolSize(0);
            Thread.interrupted();
            return null;
        });
        pool.prestartCoreThread();
        sleep(250);
        dump("later");
        finish();

        scenario("take allows the core timeout and answers null");
        pool(1, 1, 100);
        queue.waits.add(() -> {
            pool.allowCoreThreadTimeOut(true);
            Thread.interrupted();
            return null;
        });
        pool.prestartCoreThread();
        sleep(250);
        dump("later");
        finish();

        scenario("timed poll throws InterruptedException, then take over");
        pool(0, 1, 100);
        queue.waits.add(interrupted());
        queue.waits.add(interrupted());
        pool.execute(task("a"));
        sleep(300);
        dump("later");
        finish();

        scenario("take throws InterruptedException three times");
        pool(1, 1, 100);
        queue.waits.add(interrupted());
        queue.waits.add(interrupted());
        queue.waits.add(interrupted());
        pool.prestartCoreThread();
        sleep(60);
        dump("later");
        finish();
    }

    static void lastThread() {
        scenario("last thread, poll answers null while the queue is not empty");
        pool(0, 1, 50);
        queue.waits.add(() -> {
            queue.add(task("late"));
            return null;
        });
        queue.waits.add(nothing());
        queue.waits.add(nothing());
        pool.execute(task("a"));
        sleep(400);
        dump("later");
        finish();

        scenario("last thread ran out while queued, then the queue empties before the next look");
        pool(0, 1, 50);
        queue.waits.add(nothing());
        queue.empties.add(real -> false);
        queue.waits.add(() -> {
            queue.clear();
            return null;
        });
        pool.execute(task("a"));
        sleep(300);
        dump("later");
        finish();

        scenario("ran out while queued, then interrupted, then the queue is empty");
        pool(0, 1, 50);
        queue.waits.add(nothing());
        queue.waits.add(() -> {
            queue.clear();
            throw new InterruptedException();
        });
        pool.execute(task("a"));
        sleep(400);
        dump("later");
        finish();

        scenario("poll raises the core size and answers null; take lowers it and is interrupted");
        pool(0, 1, 50);
        queue.waits.add(() -> {
            pool.setCorePoolSize(1);
            Thread.interrupted();
            queue.clear();
            return null;
        });
        queue.waits.add(() -> {
            pool.setCorePoolSize(0);
            Thread.interrupted();
            throw new InterruptedException();
        });
        pool.execute(task("a"));
        sleep(400);
        dump("later");
        finish();

        scenario("poll raises the core size and answers null; take lowers it and answers a task");
        pool(0, 1, 50);
        queue.waits.add(() -> {
            pool.setCorePoolSize(1);
            Thread.interrupted();
            queue.clear();
            return null;
        });
        queue.waits.add(() -> {
            pool.setCorePoolSize(0);
            Thread.interrupted();
            return task("t");
        });
        pool.execute(task("a"));
        sleep(400);
        dump("later");
        finish();

        scenario("ran out, and the core size is raised meanwhile, queue empty");
        pool(0, 1, 50);
        queue.waits.add(() -> {
            queue.clear();
            pool.setCorePoolSize(1);
            Thread.interrupted();
            return null;
        });
        pool.execute(task("a"));
        sleep(200);
        dump("later");
        finish();
    }

    static void sizes() {
        scenario("maximum lowered while three wait, long keep-alive");
        pool(3, 3, 3_600_000);
        pool.prestartAllCoreThreads();
        sleep(60);
        dump("prestarted");
        pool.setCorePoolSize(1);
        sleep(60);
        dump("core 1");
        pool.setMaximumPoolSize(1);
        sleep(60);
        dump("max 1");
        finish();

        scenario("maximum lowered while busy with queued tasks");
        pool(3, 3, 3_600_000);
        java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        Runnable block = () -> {
            try {
                gate.await();
            } catch (InterruptedException e) {
                log("block interrupted");
            }
        };
        for (String n : new String[] {"x", "y", "z"}) {
            pool.execute(task(n, block));
        }
        pool.execute(task("a"));
        pool.execute(task("b"));
        sleep(40);
        pool.setCorePoolSize(1);
        pool.setMaximumPoolSize(1);
        dump("lowered");
        gate.countDown();
        sleep(100);
        dump("released");
        finish();

        scenario("maximum lowered inside take, which answers a task");
        pool(2, 2, 3_600_000);
        pool.prestartCoreThread();
        sleep(40);
        queue.waits.add(() -> {
            pool.setCorePoolSize(1);
            pool.setMaximumPoolSize(1);
            Thread.interrupted();
            return task("t");
        });
        pool.prestartCoreThread();
        sleep(100);
        dump("later");
        finish();
    }

    static void keepAlive() {
        scenario("keep-alive shortened while waiting");
        pool(0, 1, 3_600_000);
        pool.execute(task("a"));
        sleep(60);
        dump("waiting");
        pool.setKeepAliveTime(100, TimeUnit.MILLISECONDS);
        sleep(40);
        dump("shortened");
        sleep(200);
        dump("past it");
        finish();

        scenario("keep-alive lengthened while waiting");
        pool(0, 1, 100);
        pool.execute(task("a"));
        sleep(40);
        pool.setKeepAliveTime(3_600_000, TimeUnit.MILLISECONDS);
        sleep(250);
        dump("past the old time");
        finish();
    }

    static void shutdowns() {
        for (int core : new int[] {1, 0}) {
            scenario("shutdown with two queued, core " + core);
            pool(core, 1, 3_600_000);
            java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
            pool.execute(task("x", () -> {
                while (gate.getCount() > 0) {
                    Thread.onSpinWait();
                }
            }));
            sleep(40);
            pool.execute(task("a"));
            pool.execute(task("b"));
            pool.shutdown();
            dump("shut down");
            gate.countDown();
            sleep(100);
            dump("released");
            finish();
        }

        scenario("shutdownNow while one waits");
        pool(1, 1, 100);
        pool.prestartCoreThread();
        sleep(40);
        dump("waiting");
        pool.shutdownNow();
        sleep(60);
        dump("after");
        finish();

        scenario("take calls shutdownNow and answers a task");
        pool(1, 1, 100);
        queue.waits.add(() -> {
            pool.shutdownNow();
            return task("t");
        });
        pool.prestartCoreThread();
        sleep(100);
        dump("later");
        finish();

        scenario("take calls shutdownNow, clears the flag and answers a task");
        pool(1, 1, 100);
        queue.waits.add(() -> {
            pool.shutdownNow();
            Thread.interrupted();
            return task("t");
        });
        pool.prestartCoreThread();
        sleep(100);
        dump("later");
        finish();

        scenario("take calls shutdown and answers null");
        pool(1, 1, 100);
        queue.waits.add(() -> {
            pool.shutdown();
            return null;
        });
        pool.prestartCoreThread();
        sleep(100);
        dump("later");
        finish();

        scenario("shut down, isEmpty says not empty once, the queue is empty");
        pool(1, 1, 100);
        pool.prestartCoreThread();
        sleep(40);
        synchronized (PoolTakeProbe.class) {
            LOG.clear();
        }
        queue.waits.add(interrupted());
        queue.empties.add(real -> false);
        queue.empties.add(real -> false);
        queue.empties.add(real -> false);
        pool.shutdown();
        sleep(100);
        dump("later");
        finish();
    }

    static void flags() {
        scenario("a task interrupts its own thread");
        pool(1, 1, 100);
        pool.execute(task("a", () -> {
            sleep(30);
            Thread.currentThread().interrupt();
        }));
        sleep(100);
        dump("later");
        pool.execute(task("b"));
        sleep(60);
        dump("next task");
        finish();

        scenario("poll leaves the flag set and answers a task");
        pool(0, 1, 100);
        queue.waits.add(() -> {
            Thread.currentThread().interrupt();
            return task("t");
        });
        pool.execute(task("a"));
        sleep(300);
        dump("later");
        finish();
    }

    static void callbacks() {
        scenario("isEmpty of a ran-out last thread calls shutdown and says not empty");
        pool(0, 1, 50);
        queue.waits.add(nothing());
        queue.empties.add(real -> {
            pool.shutdown();
            return false;
        });
        pool.execute(task("a"));
        sleep(300);
        dump("later");
        finish();

        scenario("isEmpty of a ran-out last thread raises the core size and says empty");
        pool(0, 1, 50);
        queue.waits.add(nothing());
        queue.empties.add(real -> {
            pool.setCorePoolSize(1);
            return true;
        });
        pool.execute(task("a"));
        sleep(300);
        dump("later");
        finish();

        scenario("isEmpty of a ran-out last thread starts another thread and says empty");
        pool(0, 2, 50);
        queue.waits.add(nothing());
        queue.empties.add(real -> {
            pool.setCorePoolSize(1);
            pool.prestartCoreThread();
            pool.setCorePoolSize(0);
            sleep(20);
            return true;
        });
        pool.execute(task("a"));
        sleep(400);
        dump("later");
        finish();

        scenario("isEmpty of a ran-out last thread calls shutdownNow");
        pool(0, 1, 50);
        queue.waits.add(nothing());
        queue.empties.add(real -> {
            pool.shutdownNow();
            return false;
        });
        pool.execute(task("a"));
        sleep(300);
        dump("later");
        finish();
    }

    static void failures() {
        scenario("take throws a RuntimeException");
        pool(1, 1, 100);
        queue.waits.add(() -> {
            throw new IllegalStateException("take");
        });
        pool.prestartCoreThread();
        sleep(100);
        dump("later");
        finish();

        scenario("isEmpty throws for a ran-out last thread");
        pool(0, 1, 50);
        queue.waits.add(nothing());
        queue.empties.add(real -> {
            throw new IllegalStateException("isEmpty");
        });
        pool.execute(task("a"));
        sleep(300);
        dump("later");
        finish();

        scenario("a thread whose start throws once it waits");
        made = 0;
        queue = new Queue();
        pool = new ThreadPoolExecutor(1, 1, 100, TimeUnit.MILLISECONDS, queue, r -> {
            Thread t = new Thread(r, "s") {
                @Override
                public void start() {
                    super.start();
                    PoolTakeProbe.sleep(40);
                    throw new IllegalStateException("start");
                }
            };
            t.setDaemon(true);
            return t;
        });
        try {
            pool.prestartCoreThread();
        } catch (IllegalStateException e) {
            log("start threw");
        }
        sleep(40);
        queue.offer(task("a"));
        sleep(100);
        dump("later");
        finish();
    }
}
