import java.util.*;
import java.util.concurrent.*;

/** Where invokeAll's time limit starts, and what it does with a future once the time is gone. */
public class AllTimeProbe {
    static void log(String s) {
        System.out.println("    " + s);
    }

    static void nap(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static final class Spy<T> extends FutureTask<T> {
        final String name;

        Spy(Callable<T> c, String name) {
            super(c);
            this.name = name;
        }

        @Override public boolean cancel(boolean b) { log("cancel " + name); return super.cancel(b); }
        @Override public boolean isDone() { log("isDone " + name); return super.isDone(); }

        @Override public T get(long t, TimeUnit u) throws InterruptedException, ExecutionException, TimeoutException {
            log("get " + name + " timed " + (t <= 0 ? "<=0" : ">0"));
            return super.get(t, u);
        }
    }

    static final class Exec extends AbstractExecutorService {
        final Set<Integer> drop = new HashSet<>();
        int slowNew, slowNewAt = -1;
        int executed, made;

        public void execute(Runnable r) {
            log("execute " + ((Spy<?>) r).name);
            if (!drop.contains(executed++)) {
                r.run();
            }
        }

        @Override protected <T> RunnableFuture<T> newTaskFor(Callable<T> c) {
            log("newTaskFor f" + made);
            if (made == slowNewAt) {
                nap(slowNew);
            }
            return new Spy<>(c, "f" + made++);
        }

        public void shutdown() { }
        public List<Runnable> shutdownNow() { return List.of(); }
        public boolean isShutdown() { return false; }
        public boolean isTerminated() { return false; }
        public boolean awaitTermination(long t, TimeUnit u) { return false; }
    }

    static Callable<String> task(String n, long ms) {
        return () -> {
            log("run " + n);
            nap(ms);
            return n;
        };
    }

    static void run(String label, Exec e, Collection<Callable<String>> tasks, long ms) {
        System.out.println(label);
        try {
            StringBuilder sb = new StringBuilder("  returned");
            for (Future<String> f : e.invokeAll(tasks, ms, TimeUnit.MILLISECONDS)) {
                sb.append(' ').append(f.state());
            }
            System.out.println(sb);
        } catch (Exception x) {
            System.out.println("  threw " + x);
        }
    }

    static Exec exec(Integer... drop) {
        Exec e = new Exec();
        e.drop.addAll(Arrays.asList(drop));
        return e;
    }

    public static void main(String[] args) {
        run("dropped first, slow last", exec(0), List.of(task("a", 0), task("b", 300)), 100);
        run("dropped second, slow last", exec(1), List.of(task("a", 0), task("b", 0), task("c", 300)), 100);
        Exec e = exec();
        e.slowNewAt = 1;
        e.slowNew = 300;
        run("slow newTaskFor", e, List.of(task("a", 0), task("b", 0)), 100);
        run("slow iterator", exec(), new AbstractCollection<>() {
            final List<Callable<String>> list = List.of(task("a", 0), task("b", 0));

            public int size() {
                return 2;
            }

            public Iterator<Callable<String>> iterator() {
                nap(300);
                return list.iterator();
            }
        }, 100);
        run("slow size", exec(), new AbstractCollection<>() {
            final List<Callable<String>> list = List.of(task("a", 0), task("b", 0));

            public int size() {
                nap(300);
                return 2;
            }

            public Iterator<Callable<String>> iterator() {
                return list.iterator();
            }
        }, 100);
    }
}
