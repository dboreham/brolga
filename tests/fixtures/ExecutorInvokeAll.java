import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.RunnableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * AbstractExecutorService.invokeAll: the calls it makes on the tasks, on an executor of the
 * program's and on its futures, and what it leaves behind when a time limit passes, when it is
 * interrupted and when something throws. Every task runs on the calling thread or not at all.
 */
public class ExecutorInvokeAll {
    static void log(String s) {
        System.out.println("    " + s + (Thread.currentThread().isInterrupted() ? " [flag]" : ""));
    }

    static final List<Spy<?>> made = new ArrayList<>();
    /** The limit of the cases that run out of time, and how long what makes them do so takes. */
    static final long LIMIT_MILLIS = 500;
    static final long SLOW_MILLIS = 800;

    static void nap(long ms) {
        boolean interrupted = Thread.interrupted();
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    static final class Spy<T> extends FutureTask<T> {
        final String name;
        final String fault;

        Spy(Callable<T> c, String name, String fault) {
            super(c);
            this.name = name;
            this.fault = fault;
        }

        private void fail(String call) {
            if (fault.equals(call + " " + name)) {
                throw new IllegalStateException(fault);
            }
        }

        @Override
        public boolean cancel(boolean interrupt) {
            log("cancel " + name + " " + interrupt);
            boolean cancelled = super.cancel(interrupt);
            fail("cancel");
            return cancelled;
        }

        @Override
        public boolean isDone() {
            log("isDone " + name);
            fail("isDone");
            return super.isDone();
        }

        @Override
        public T get() throws InterruptedException, ExecutionException {
            log("get " + name);
            fail("get");
            return super.get();
        }

        @Override
        public T get(long time, TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
            log("get " + name + " timed " + (time <= 0 ? "<=0 " : ">0 ") + unit);
            fail("get");
            if (fault.equals("timeout " + name)) {
                throw new TimeoutException();
            }
            return super.get(time, unit);
        }
    }

    static final class Exec extends AbstractExecutorService {
        final Set<Integer> dropped = new HashSet<>();
        int rejected = -1;
        int slowAt = -1;
        String fault = "";
        boolean cancels;
        private int executed;
        private int count;

        @Override
        public void execute(Runnable r) {
            log("execute " + ((Spy<?>) r).name);
            int at = executed++;
            if (at == rejected) {
                throw new RejectedExecutionException("full");
            }
            if (cancels) {
                ((Future<?>) r).cancel(false);
            } else if (!dropped.contains(at)) {
                r.run();
            }
        }

        @Override
        protected <T> RunnableFuture<T> newTaskFor(Callable<T> task) {
            String name = "f" + count;
            log("newTaskFor " + name);
            if (fault.equals("newTaskFor " + name)) {
                throw new IllegalStateException(fault);
            }
            if (count == slowAt) {
                nap(SLOW_MILLIS);
            }
            count++;
            Spy<T> spy = new Spy<>(task, name, fault);
            made.add(spy);
            return spy;
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long time, TimeUnit unit) {
            return false;
        }
    }

    static final class Spied extends AbstractCollection<Callable<String>> {
        final List<Callable<String>> list;
        int throwAt = -1;

        Spied(List<Callable<String>> list) {
            this.list = list;
        }

        @Override
        public Iterator<Callable<String>> iterator() {
            log("tasks.iterator");
            Iterator<Callable<String>> it = list.iterator();
            return new Iterator<>() {
                private int at;

                @Override
                public boolean hasNext() {
                    log("hasNext");
                    return it.hasNext();
                }

                @Override
                public Callable<String> next() {
                    log("next");
                    if (at++ == throwAt) {
                        throw new ConcurrentModificationException("iterator");
                    }
                    return it.next();
                }
            };
        }

        @Override
        public int size() {
            log("tasks.size");
            return list.size();
        }
    }

    static Callable<String> ok(String n) {
        return () -> {
            log("run " + n);
            return n;
        };
    }

    static Callable<String> slow(String n) {
        return () -> {
            log("run " + n);
            nap(SLOW_MILLIS);
            return n;
        };
    }

    static Callable<String> bad(String n) {
        return () -> {
            log("run " + n);
            throw new Exception(n);
        };
    }

    static List<Callable<String>> three() {
        return List.of(ok("a"), ok("b"), ok("c"));
    }

    interface Call {
        List<Future<String>> run() throws Exception;
    }

    static void run(String label, Call call) {
        run(label, false, call);
    }

    static void run(String label, boolean interrupted, Call call) {
        System.out.println(label + (interrupted ? " (interrupted before)" : ""));
        made.clear();
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        try {
            List<Future<String>> futures = call.run();
            boolean flag = Thread.interrupted();
            StringBuilder out = new StringBuilder("  returned " + futures.getClass().getName() + " flag " + flag + ":");
            for (Future<String> future : futures) {
                out.append(' ').append(((Spy<String>) future).name).append('=').append(future.state());
            }
            System.out.println(out);
        } catch (Exception e) {
            boolean flag = Thread.interrupted();
            StringBuilder out = new StringBuilder("  threw " + e.getClass().getName()
                    + (e instanceof NullPointerException ? "" : " " + e.getMessage()) + " flag " + flag + " made:");
            for (Spy<?> spy : made) {
                out.append(' ').append(spy.name).append('=').append(spy.state());
            }
            System.out.println(out);
        }
    }

    static Exec exec(Integer... dropped) {
        Exec e = new Exec();
        e.dropped.addAll(Arrays.asList(dropped));
        return e;
    }

    static Exec faulty(String fault, Integer... dropped) {
        Exec e = exec(dropped);
        e.fault = fault;
        return e;
    }

    static Exec rejecting(int at) {
        Exec e = exec();
        e.rejected = at;
        return e;
    }

    static Spied throwing(int at) {
        Spied s = new Spied(three());
        s.throwAt = at;
        return s;
    }

    public static void main(String[] args) {
        TimeUnit ms = TimeUnit.MILLISECONDS;
        run("untimed", () -> exec().invokeAll(new Spied(three())));
        run("timed", () -> exec().invokeAll(new Spied(three()), 60_000, ms));
        run("failing task", () -> exec().invokeAll(List.of(bad("a"), ok("b"))));
        run("failing task, timed", () -> exec().invokeAll(List.of(bad("a"), ok("b")), 60_000, ms));
        Exec cancelling = exec();
        cancelling.cancels = true;
        run("executor cancels", () -> cancelling.invokeAll(three()));
        Exec cancellingTimed = exec();
        cancellingTimed.cancels = true;
        run("executor cancels, timed", () -> cancellingTimed.invokeAll(three(), 60_000, ms));
        run("empty", () -> exec().invokeAll(new Spied(List.of())));
        run("empty", true, () -> exec().invokeAll(new Spied(List.of()), 0, ms));
        for (long time : new long[] {0, -1, Long.MIN_VALUE, Long.MAX_VALUE}) {
            run("limit " + time, () -> exec().invokeAll(three(), time, TimeUnit.DAYS));
        }
        run("limit passes while the second runs",
                () -> exec().invokeAll(List.of(ok("a"), slow("b"), ok("c")), LIMIT_MILLIS, ms));
        run("limit passes while the last runs",
                () -> exec().invokeAll(List.of(ok("a"), ok("b"), slow("c")), LIMIT_MILLIS, ms));
        run("first dropped, limit passes while the last runs",
                () -> exec(0).invokeAll(List.of(ok("a"), slow("b")), LIMIT_MILLIS, ms));
        run("second dropped, limit passes while the last runs",
                () -> exec(1).invokeAll(List.of(ok("a"), ok("b"), slow("c")), LIMIT_MILLIS, ms));
        run("second dropped", () -> exec(1).invokeAll(three(), LIMIT_MILLIS, ms));
        Exec late = exec();
        late.slowAt = 1;
        run("slow newTaskFor", () -> late.invokeAll(three(), LIMIT_MILLIS, ms));
        run("untimed", true, () -> exec().invokeAll(three()));
        run("timed", true, () -> exec().invokeAll(three(), 60_000, ms));
        run("dropped, untimed", true, () -> exec(1).invokeAll(three()));
        run("dropped, timed", true, () -> exec(1).invokeAll(three(), 60_000, ms));
        run("null task", () -> exec().invokeAll(Arrays.asList(ok("a"), null, ok("c"))));
        run("null task, timed", () -> exec().invokeAll(Arrays.asList(ok("a"), null, ok("c")), 60_000, ms));
        run("null tasks", () -> exec().invokeAll((Collection<Callable<String>>) null));
        run("null tasks, timed", () -> exec().invokeAll((Collection<Callable<String>>) null, 1, ms));
        run("null unit", () -> exec().invokeAll(new Spied(three()), 1, null));
        for (int at = 0; at < 3; at++) {
            int rejected = at;
            run("rejects " + at, () -> rejecting(rejected).invokeAll(three()));
            run("rejects " + at + ", timed", () -> rejecting(rejected).invokeAll(three(), 60_000, ms));
        }
        run("iterator throws", () -> exec().invokeAll(throwing(1)));
        run("iterator throws, timed", () -> exec().invokeAll(throwing(1), 60_000, ms));
        for (String fault : new String[] {"newTaskFor f1", "isDone f1", "cancel f0"}) {
            run("fault " + fault, () -> faulty(fault).invokeAll(three()));
            run("fault " + fault + ", timed", () -> faulty(fault).invokeAll(three(), 60_000, ms));
        }
        run("get throws", () -> faulty("get f1", 1).invokeAll(three()));
        run("get throws, timed", () -> faulty("get f1", 1).invokeAll(three(), 60_000, ms));
        run("get times out", () -> faulty("timeout f1", 1, 2).invokeAll(three(), 60_000, ms));
        run("cancel throws after the limit", () -> faulty("cancel f1", 0, 1, 2).invokeAll(three(), LIMIT_MILLIS, ms));
        run("cancel throws at limit 0", () -> faulty("cancel f1").invokeAll(three(), 0, ms));
    }
}
