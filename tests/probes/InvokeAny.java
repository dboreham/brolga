// What a program sees of AbstractExecutorService.invokeAny: the calls it makes on the collection,
// the executor and the futures, what it does with a collection, an iterator, a newTaskFor, an
// execute, a get or a cancel that misbehaves, and how a time limit and an interrupt count.
//
// Run: java tests/probes/InvokeAny.java
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.*;

public class InvokeAny {
    static final StringBuilder LOG = new StringBuilder();

    static synchronized void log(String s) {
        LOG.append(s).append(' ');
    }

    /** A future whose get or cancel can be told to throw. */
    static final class Task<T> extends FutureTask<T> {
        final String name;
        final Exec exec;

        Task(Callable<T> c, Exec exec) {
            super(c);
            this.name = c.toString();
            this.exec = exec;
        }

        public T get() throws InterruptedException, ExecutionException {
            log(name + ".get");
            if (exec.slowGets.contains(name)) {
                Thread.sleep(400);
            }
            if (name.equals(exec.getThrows)) {
                Throwable t = exec.thrown;
                if (t instanceof ExecutionException e) {
                    throw e;
                }
                if (t instanceof InterruptedException e) {
                    throw e;
                }
                if (t instanceof Error e) {
                    throw e;
                }
                throw (RuntimeException) t;
            }
            return super.get();
        }

        public T get(long t, TimeUnit u) throws InterruptedException, ExecutionException, TimeoutException {
            log(name + ".timedGet");
            return super.get(t, u);
        }

        public boolean isDone() {
            log(name + ".isDone");
            return super.isDone();
        }

        public boolean cancel(boolean interrupt) {
            log(name + ".cancel(" + interrupt + ")");
            if (name.equals(exec.cancelThrows)) {
                throw new IllegalStateException("cancel " + name);
            }
            return super.cancel(interrupt);
        }
    }

    static class Exec extends AbstractExecutorService {
        boolean runs = true;
        int rejectAt = -1;
        boolean runThenReject;
        boolean backwards;
        String getThrows;
        Throwable thrown;
        String cancelThrows;
        String newTaskThrows;
        String newTaskNull;
        List<String> slowGets = List.of();
        int executed;
        final List<Runnable> held = new ArrayList<>();

        protected <T> RunnableFuture<T> newTaskFor(Callable<T> c) {
            log("newTaskFor(" + c + ")");
            if (c.toString().equals(newTaskThrows)) {
                throw new IllegalStateException("newTaskFor " + c);
            }
            return c.toString().equals(newTaskNull) ? null : new Task<>(c, this);
        }

        public void execute(Runnable r) {
            int n = executed++;
            log("execute" + n);
            if (n == rejectAt) {
                if (runThenReject) {
                    r.run();
                }
                throw new RejectedExecutionException("no");
            }
            if (backwards) {
                // Holds each task and runs the last first once three are in.
                held.add(r);
                if (held.size() == 3) {
                    for (int i = 2; i >= 0; i--) {
                        held.get(i).run();
                    }
                }
            } else if (runs) {
                r.run();
            }
        }

        public void shutdown() {}
        public List<Runnable> shutdownNow() { return List.of(); }
        public boolean isShutdown() { return false; }
        public boolean isTerminated() { return false; }
        public boolean awaitTermination(long t, TimeUnit u) { return true; }
    }

    static Callable<String> call(String name, boolean fails) {
        return new Callable<>() {
            public String call() {
                log(name + ".call");
                if (fails) {
                    throw new IllegalStateException(name);
                }
                return name;
            }

            public String toString() {
                return name;
            }
        };
    }

    /** A collection whose size, iterator, hasNext or next can lie or throw. */
    static final class Tasks extends AbstractCollection<Callable<String>> {
        final List<Callable<String>> list;
        Integer size;
        boolean sizeThrows;
        boolean iteratorThrows;
        boolean hasNextThrows;
        int nextThrowsAt = -1;

        @SafeVarargs
        Tasks(Callable<String>... c) {
            list = Arrays.asList(c);
        }

        public int size() {
            log("size");
            if (sizeThrows) {
                throw new IllegalStateException("size");
            }
            return size == null ? list.size() : size;
        }

        public Iterator<Callable<String>> iterator() {
            log("iterator");
            if (iteratorThrows) {
                throw new IllegalStateException("iterator");
            }
            Iterator<Callable<String>> it = list.iterator();
            return new Iterator<>() {
                int at;

                public boolean hasNext() {
                    log("hasNext");
                    if (hasNextThrows) {
                        throw new IllegalStateException("hasNext");
                    }
                    return it.hasNext();
                }

                public Callable<String> next() {
                    log("next");
                    if (at++ == nextThrowsAt) {
                        throw new IllegalStateException("next");
                    }
                    return it.next();
                }
            };
        }
    }

    static void show(String label, Exec exec, Collection<Callable<String>> tasks, long millis, boolean interrupt) {
        LOG.setLength(0);
        String result;
        if (interrupt) {
            Thread.currentThread().interrupt();
        }
        long start = System.nanoTime();
        try {
            result = "= " + (millis == Long.MIN_VALUE ? exec.invokeAny(tasks) : exec.invokeAny(tasks, millis, TimeUnit.MILLISECONDS));
        } catch (Throwable e) {
            result = e.getClass().getSimpleName() + ": " + e.getMessage()
                    + (e.getCause() == null ? "" : " cause " + e.getCause())
                    + (e == exec.thrown ? " (the very one get threw)" : "");
        }
        long took = (System.nanoTime() - start) / 1_000_000;
        System.out.println(label + ": " + result + (Thread.interrupted() ? " [still interrupted]" : "")
                + (took >= 150 ? " [took " + (took / 100) + "00ms]" : "") + "\n    " + LOG);
    }

    static final long NONE = Long.MIN_VALUE;

    static Exec threaded() {
        return new Exec() {
            public void execute(Runnable r) {
                Thread thread = new Thread(r);
                thread.setDaemon(true);
                thread.start();
            }
        };
    }

    static Callable<String> after(String name, long millis) {
        return new Callable<>() {
            public String call() throws InterruptedException {
                Thread.sleep(millis);
                throw new IllegalStateException(name);
            }

            public String toString() {
                return name;
            }
        };
    }

    public static void main(String[] args) throws Exception {
        Callable<String> a = call("a", false), b = call("b", false), x = call("x", true), y = call("y", true), z = call("z", true);
        Exec e;
        Tasks t;

        show("first succeeds", new Exec(), new Tasks(x, a, b), NONE, false);
        show("all fail", new Exec(), new Tasks(x, y, z), NONE, false);
        e = new Exec();
        e.backwards = true;
        show("all fail, ending backwards", e, new Tasks(x, y, z), NONE, false);
        e = new Exec();
        e.backwards = true;
        show("two succeed, ending backwards", e, new Tasks(a, b, x), NONE, false);

        t = new Tasks(x, a);
        t.size = 1;
        show("size too small", new Exec(), t, NONE, false);
        t = new Tasks(x, y);
        t.size = 3;
        show("size too large", new Exec(), t, NONE, false);
        t = new Tasks(a);
        t.size = 3;
        show("size too large, early success", new Exec(), t, NONE, false);
        t = new Tasks();
        t.size = -1;
        show("size negative", new Exec(), t, NONE, false);
        t = new Tasks(a);
        t.size = 0;
        show("size zero with a task", new Exec(), t, NONE, false);
        t = new Tasks(a);
        t.sizeThrows = true;
        show("size throws", new Exec(), t, NONE, false);
        t = new Tasks(a);
        t.iteratorThrows = true;
        show("iterator throws", new Exec(), t, NONE, false);
        t = new Tasks(x, a);
        t.hasNextThrows = true;
        show("hasNext throws", new Exec(), t, NONE, false);
        t = new Tasks(x, a);
        t.nextThrowsAt = 0;
        show("first next throws", new Exec(), t, NONE, false);
        t = new Tasks(x, a);
        t.nextThrowsAt = 1;
        show("second next throws", new Exec(), t, NONE, false);
        e = new Exec();
        e.runs = false;
        t = new Tasks(a, b);
        t.nextThrowsAt = 1;
        show("second next throws, first pending", e, t, NONE, false);

        e = new Exec();
        e.newTaskThrows = "a";
        show("newTaskFor throws", e, new Tasks(x, a), NONE, false);
        e = new Exec();
        e.runs = false;
        e.rejectAt = 1;
        show("second rejected, first pending", e, new Tasks(a, b), NONE, false);
        e = new Exec();
        e.rejectAt = 0;
        e.runThenReject = true;
        show("runs and then rejects", e, new Tasks(a, b), NONE, false);

        Throwable[] thrown = {new ExecutionException("mine", new Error("inner")), new CancellationException("gone"),
            new IllegalArgumentException("odd"), new AssertionError("error"), new InterruptedException("int")};
        for (Throwable failure : thrown) {
            e = new Exec();
            e.getThrows = "a";
            e.thrown = failure;
            show("get throws " + failure.getClass().getSimpleName() + ", then success", e, new Tasks(a, b), NONE, false);
            e = new Exec();
            e.getThrows = "a";
            e.thrown = failure;
            show("get throws " + failure.getClass().getSimpleName() + " alone", e, new Tasks(a), NONE, false);
        }

        e = new Exec();
        e.cancelThrows = "x";
        show("cancel throws on a success", e, new Tasks(x, a), NONE, false);
        e = new Exec();
        e.cancelThrows = "x";
        show("cancel throws on a failure", e, new Tasks(x, y), NONE, false);

        e = new Exec();
        e.runs = false;
        show("never runs, limit 0, interrupted", e, new Tasks(a, b), 0, true);
        e = new Exec();
        e.runs = false;
        show("never runs, limit 300", e, new Tasks(a, b), 300, false);
        show("all fail, limit 0, interrupted", new Exec(), new Tasks(x, y), 0, true);
        show("success, limit negative, interrupted", new Exec(), new Tasks(x, a), -5, true);
        show("all fail, huge limit", new Exec(), new Tasks(x, y), Long.MAX_VALUE, false);
        // The limit runs from the call: a slow first failure uses it up before the wait.
        Callable<String> slow = () -> {
            Thread.sleep(400);
            throw new IllegalStateException("slow");
        };
        e = new Exec() {
            public void execute(Runnable r) {
                if (executed++ == 0) {
                    r.run();
                }
            }
        };
        show("slow failure, then one that never runs, limit 300", e, new Tasks(slow, b), 300, false);

        // When the time limit runs. Each task has a thread of its own and fails after its delay,
        // and the last never ends.
        e = threaded();
        show("fail at 200, fail at 400, never, limit 300", e, new Tasks(after("f", 200), after("g", 400), after("n", 60_000)), 300, false);
        e = threaded();
        e.slowGets = List.of("f");
        show("fail at 100, its get takes 400, never, limit 300", e, new Tasks(after("f", 100), after("n", 60_000)), 300, false);
        // The last task's outcome is read after every task has started and before any wait.
        e = new Exec() {
            public void execute(Runnable r) {
                if (executed++ == 1) {
                    r.run();
                }
            }
        };
        e.slowGets = List.of("y");
        show("never, then a failure whose get takes 400, limit 300", e, new Tasks(a, y), 300, false);
        e = new Exec();
        e.newTaskNull = "a";
        show("newTaskFor returns null", e, new Tasks(x, a), NONE, false);

        // With a pool: how many tasks are started while none has ended.
        ExecutorService pool = Executors.newFixedThreadPool(1);
        final int[] started = {0};
        Callable<String> counted = () -> {
            synchronized (InvokeAny.class) {
                started[0]++;
            }
            Thread.sleep(100);
            return "r";
        };
        System.out.println("pool of one: " + pool.invokeAny(List.of(counted, counted, counted)));
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);
        System.out.println("started " + started[0]);
    }
}
