import java.util.*;
import java.util.concurrent.*;

/** What invokeAll of AbstractExecutorService does that a program can see. */
public class AllProbe {
    static void log(String s) {
        System.out.println("    " + s + (Thread.currentThread().isInterrupted() ? " [flag]" : ""));
    }

    static final List<Future<?>> made = new ArrayList<>();
    static String futureFault = "";
    static boolean spyFutures = true;

    static final class Spy<T> implements RunnableFuture<T> {
        final FutureTask<T> inner;
        final String name;

        Spy(Callable<T> c, String name) {
            this.inner = new FutureTask<>(c);
            this.name = name;
        }

        public void run() { inner.run(); }

        public boolean cancel(boolean b) {
            log("cancel " + name + " " + b);
            boolean r = inner.cancel(b);
            if (futureFault.equals("cancel " + name)) {
                throw new IllegalStateException("cancel " + name);
            }
            return r;
        }

        public boolean isCancelled() { log("isCancelled " + name); return inner.isCancelled(); }

        public boolean isDone() {
            log("isDone " + name);
            if (futureFault.equals("isDone " + name)) {
                throw new IllegalStateException("isDone " + name);
            }
            return inner.isDone();
        }

        public T get() throws InterruptedException, ExecutionException {
            log("get " + name);
            if (futureFault.equals("get " + name)) {
                throw new IllegalStateException("get " + name);
            }
            return inner.get();
        }

        public T get(long t, TimeUnit u) throws InterruptedException, ExecutionException, TimeoutException {
            log("get " + name + " timed " + (t <= 0 ? "<=0 " : t > 1_000_000_000_000L ? "huge " : ">0 ") + u);
            if (futureFault.equals("get " + name)) {
                throw new IllegalStateException("get " + name);
            }
            if (futureFault.equals("timeout " + name)) {
                throw new TimeoutException();
            }
            return inner.get(t, u);
        }

        @Override public Future.State state() { return inner.state(); }
    }

    static final class Exec extends AbstractExecutorService {
        final String mode;
        int executed;
        int rejectAt = -1;
        final List<Thread> threads = new ArrayList<>();

        Exec(String mode) {
            this.mode = mode;
        }

        public void execute(Runnable r) {
            log("execute " + (r instanceof Spy<?> s ? s.name : r.getClass().getSimpleName()));
            if (executed++ == rejectAt) {
                throw new RejectedExecutionException("full");
            }
            switch (mode) {
                case "direct" -> r.run();
                case "drop" -> { }
                case "thread" -> {
                    Thread t = new Thread(r);
                    t.setDaemon(true);
                    threads.add(t);
                    t.start();
                }
                case "cancel" -> ((Future<?>) r).cancel(false);
                default -> throw new AssertionError();
            }
        }

        int count;

        @Override protected <T> RunnableFuture<T> newTaskFor(Callable<T> c) {
            String name = "f" + count++;
            log("newTaskFor " + name);
            if (futureFault.equals("newTaskFor " + name)) {
                throw new IllegalStateException("newTaskFor " + name);
            }
            Spy<T> s = new Spy<>(c, name);
            made.add(s);
            return s;
        }

        public void shutdown() { }
        public List<Runnable> shutdownNow() { return List.of(); }
        public boolean isShutdown() { return false; }
        public boolean isTerminated() { return false; }
        public boolean awaitTermination(long t, TimeUnit u) { return false; }
    }

    static Callable<String> ok(String n) {
        return () -> {
            log("run " + n);
            return n;
        };
    }

    static Callable<String> slow(String n, long ms) {
        return () -> {
            log("run " + n);
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                log(n + " interrupted");
                throw e;
            }
            log("end " + n);
            return n;
        };
    }

    static Callable<String> bad(String n) {
        return () -> {
            log("run " + n);
            throw new Exception(n);
        };
    }

    static final class Spied extends AbstractCollection<Callable<String>> {
        final List<Callable<String>> list;
        int throwAt = -1;

        Spied(List<Callable<String>> list) {
            this.list = list;
        }

        public Iterator<Callable<String>> iterator() {
            log("tasks.iterator");
            Iterator<Callable<String>> it = list.iterator();
            return new Iterator<>() {
                int i;

                public boolean hasNext() {
                    log("hasNext");
                    return it.hasNext();
                }

                public Callable<String> next() {
                    log("next");
                    if (i++ == throwAt) {
                        throw new ConcurrentModificationException("iterator");
                    }
                    return it.next();
                }
            };
        }

        public int size() {
            log("tasks.size");
            return list.size();
        }

        @Override public Object[] toArray() {
            log("tasks.toArray");
            return list.toArray();
        }

        @Override public boolean isEmpty() {
            log("tasks.isEmpty");
            return list.isEmpty();
        }
    }

    static List<Callable<String>> three() {
        return List.of(ok("a"), ok("b"), ok("c"));
    }

    interface Call {
        List<Future<String>> run() throws Exception;
    }

    static void run(String label, boolean flag, Call call) {
        System.out.println(label + (flag ? " (interrupted before)" : ""));
        made.clear();
        if (flag) {
            Thread.currentThread().interrupt();
        }
        try {
            List<Future<String>> r = call.run();
            boolean after = Thread.interrupted();
            StringBuilder sb = new StringBuilder("  returned " + r.getClass().getName() + " flag " + after + ":");
            for (Future<String> f : r) {
                sb.append(' ').append(((Spy<String>) f).name).append('=').append(f.state());
            }
            System.out.println(sb);
        } catch (Throwable t) {
            boolean after = Thread.interrupted();
            StringBuilder sb = new StringBuilder("  threw " + t.getClass().getName() + " "
                    + (t instanceof NullPointerException ? "" : t.getMessage()) + " flag " + after + " made:");
            for (Future<?> f : made) {
                sb.append(' ').append(((Spy<?>) f).name).append('=').append(((Spy<?>) f).inner.state());
            }
            System.out.println(sb);
        }
        futureFault = "";
    }

    static void interruptSoon(long ms) {
        Thread me = Thread.currentThread();
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                return;
            }
            me.interrupt();
        });
        t.setDaemon(true);
        t.start();
    }

    public static void main(String[] args) {
        TimeUnit MS = TimeUnit.MILLISECONDS;
        run("direct", false, () -> new Exec("direct").invokeAll(new Spied(three())));
        run("direct timed", false, () -> new Exec("direct").invokeAll(new Spied(three()), 10_000, MS));
        run("thread", false, () -> new Exec("thread").invokeAll(List.of(slow("a", 200), ok("b"), slow("c", 50))));
        run("thread timed", false, () -> new Exec("thread").invokeAll(List.of(slow("a", 200), ok("b"), slow("c", 50)), 10_000, MS));
        run("failing tasks", false, () -> new Exec("direct").invokeAll(List.of(bad("a"), ok("b"))));
        run("failing tasks timed", false, () -> new Exec("direct").invokeAll(List.of(bad("a"), ok("b")), 10_000, MS));
        run("executor cancels", false, () -> new Exec("cancel").invokeAll(three()));
        run("executor cancels timed", false, () -> new Exec("cancel").invokeAll(three(), 1000, MS));
        run("empty", false, () -> new Exec("direct").invokeAll(new Spied(List.of())));
        run("empty timed 0", false, () -> new Exec("direct").invokeAll(new Spied(List.of()), 0, MS));
        run("empty", true, () -> new Exec("direct").invokeAll(List.<Callable<String>>of()));
        for (long t : new long[] {0, -1, Long.MIN_VALUE, Long.MAX_VALUE}) {
            run("direct timeout " + t, false, () -> new Exec("direct").invokeAll(new Spied(three()), t, TimeUnit.DAYS));
        }
        run("timeout 0 drop", false, () -> new Exec("drop").invokeAll(three(), 0, MS));
        run("short timeout, slow second in caller", false,
                () -> new Exec("direct").invokeAll(List.of(ok("a"), slow("b", 300), ok("c")), 100, MS));
        run("short timeout, slow last in caller", false,
                () -> new Exec("direct").invokeAll(List.of(ok("a"), ok("b"), slow("c", 300)), 100, MS));
        run("short timeout, slow first in threads", false,
                () -> new Exec("thread").invokeAll(List.of(slow("a", 2000), ok("b"), slow("c", 2000)), 200, MS));
        run("short timeout, slow second in threads", false,
                () -> new Exec("thread").invokeAll(List.of(ok("a"), slow("b", 2000), ok("c")), 200, MS));
        run("direct", true, () -> new Exec("direct").invokeAll(three()));
        run("direct timed", true, () -> new Exec("direct").invokeAll(three(), 10_000, MS));
        run("direct timed 0", true, () -> new Exec("direct").invokeAll(three(), 0, MS));
        run("thread", true, () -> new Exec("thread").invokeAll(List.of(slow("a", 2000), ok("b"))));
        run("thread timed", true, () -> new Exec("thread").invokeAll(List.of(slow("a", 2000), ok("b")), 10_000, MS));
        run("interrupted while waiting", false, () -> {
            interruptSoon(200);
            return new Exec("thread").invokeAll(List.of(ok("a"), slow("b", 2000), slow("c", 2000)));
        });
        run("interrupted while waiting, timed", false, () -> {
            interruptSoon(200);
            return new Exec("thread").invokeAll(List.of(ok("a"), slow("b", 2000), ok("c")), 10_000, MS);
        });
        run("null in the middle", false, () -> new Exec("direct").invokeAll(Arrays.asList(ok("a"), null, ok("c"))));
        run("null in the middle timed", false, () -> new Exec("direct").invokeAll(Arrays.asList(ok("a"), null, ok("c")), 1000, MS));
        run("null in the middle timed 0", false, () -> new Exec("direct").invokeAll(Arrays.asList(ok("a"), null, ok("c")), 0, MS));
        run("null tasks", false, () -> new Exec("direct").invokeAll(null));
        run("null tasks timed", false, () -> new Exec("direct").invokeAll(null, 1, MS));
        run("null unit", false, () -> new Exec("direct").invokeAll(new Spied(three()), 1, null));
        for (int at : new int[] {0, 1, 2}) {
            run("rejects at " + at, false, () -> {
                Exec e = new Exec("direct");
                e.rejectAt = at;
                return e.invokeAll(new Spied(three()));
            });
            run("rejects at " + at + " timed", false, () -> {
                Exec e = new Exec("direct");
                e.rejectAt = at;
                return e.invokeAll(new Spied(three()), 1000, MS);
            });
        }
        run("iterator throws", false, () -> {
            Spied s = new Spied(three());
            s.throwAt = 1;
            return new Exec("direct").invokeAll(s);
        });
        run("iterator throws timed", false, () -> {
            Spied s = new Spied(three());
            s.throwAt = 1;
            return new Exec("direct").invokeAll(s, 1000, MS);
        });
        for (String fault : new String[] {"newTaskFor f1", "isDone f1", "get f1", "cancel f1", "cancel f0"}) {
            run("fault " + fault, false, () -> {
                futureFault = fault;
                return new Exec("drop".equals(fault) ? "drop" : "direct").invokeAll(three());
            });
            run("fault " + fault + " timed", false, () -> {
                futureFault = fault;
                return new Exec("direct").invokeAll(three(), 1000, MS);
            });
        }
        for (String fault : new String[] {"get f1", "cancel f1", "timeout f1", "timeout f0"}) {
            run("fault " + fault + ", nothing runs", false, () -> {
                futureFault = fault;
                return new Exec("drop").invokeAll(three(), 200, MS);
            });
        }
        run("cancel throws at timeout 0", false, () -> {
            futureFault = "cancel f1";
            return new Exec("drop").invokeAll(three(), 0, MS);
        });
        run("done future answers timeout", false, () -> {
            futureFault = "timeout f1";
            return new Exec("direct").invokeAll(three(), 1000, MS);
        });
    }
}
