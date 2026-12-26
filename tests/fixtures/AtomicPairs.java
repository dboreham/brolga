import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicMarkableReference;
import java.util.concurrent.atomic.AtomicStampedReference;
import java.util.concurrent.locks.AbstractOwnableSynchronizer;

/**
 * AtomicMarkableReference and AtomicStampedReference compare references with ==, not equals;
 * AbstractOwnableSynchronizer keeps an owner for its subclass; and the executor that
 * Executors.unconfigurableExecutorService returns passes each call on and nothing else.
 */
public class AtomicPairs {
    static String run(Callable<?> call) {
        try {
            return String.valueOf(call.call());
        } catch (Throwable thrown) {
            return "threw " + thrown.getClass().getSimpleName();
        }
    }

    static void markable() {
        String a = new String("a");
        String same = new String("a");
        AtomicMarkableReference<String> m = new AtomicMarkableReference<>(a, false);
        boolean[] holder = {true};
        System.out.println(m.get(holder) + " " + holder[0] + " " + m.getReference() + " " + m.isMarked());
        System.out.println("equal copy " + m.compareAndSet(same, "b", false, true));
        System.out.println("wrong mark " + m.compareAndSet(a, "b", true, true));
        System.out.println("weak wrong mark " + m.weakCompareAndSet(a, "b", true, true));
        System.out.println("same " + m.compareAndSet(a, "b", false, true) + " " + m.getReference() + " " + m.isMarked());
        System.out.println("same values " + m.compareAndSet("b", "b", true, true));
        System.out.println("attempt equal copy " + m.attemptMark(new String("b"), false));
        System.out.println("attempt " + m.attemptMark(m.getReference(), false) + " " + m.isMarked());
        System.out.println("attempt same mark " + m.attemptMark(m.getReference(), false) + " " + m.isMarked());
        System.out.println("weak " + m.weakCompareAndSet(m.getReference(), "c", false, true) + " " + m.get(holder) + " " + holder[0]);
        m.set(null, false);
        System.out.println(m.get(holder) + " " + holder[0]);
        System.out.println("null expected " + m.compareAndSet(null, "d", false, true) + " " + m.getReference());
        System.out.println("attempt null " + m.attemptMark(null, false) + " " + m.attemptMark("d", false));
        Integer big = 1000;
        AtomicMarkableReference<Integer> boxed = new AtomicMarkableReference<>(big, false);
        System.out.println("boxed copy " + boxed.compareAndSet(Integer.valueOf(1000), 1, false, true)
                + " small " + new AtomicMarkableReference<>(5, false).compareAndSet(5, 6, false, true));
        System.out.println(run(() -> m.get(null)));
        System.out.println(run(() -> m.get(new boolean[0])));
        System.out.println(m.get(new boolean[3]) + " "
                + new AtomicMarkableReference<>(null, true).isMarked());
    }

    static void stamped() {
        String a = new String("a");
        String same = new String("a");
        AtomicStampedReference<String> s = new AtomicStampedReference<>(a, 7);
        int[] holder = {-1};
        System.out.println(s.get(holder) + " " + holder[0] + " " + s.getReference() + " " + s.getStamp());
        System.out.println("equal copy " + s.compareAndSet(same, "b", 7, 8));
        System.out.println("wrong stamp " + s.compareAndSet(a, "b", 6, 8));
        System.out.println("weak wrong stamp " + s.weakCompareAndSet(a, "b", 6, 8));
        System.out.println("same " + s.compareAndSet(a, "b", 7, 8) + " " + s.getReference() + " " + s.getStamp());
        System.out.println("same values " + s.compareAndSet("b", "b", 8, 8));
        System.out.println("attempt equal copy " + s.attemptStamp(new String("b"), 9));
        System.out.println("attempt " + s.attemptStamp(s.getReference(), 9) + " " + s.getStamp());
        System.out.println("attempt same stamp " + s.attemptStamp(s.getReference(), 9) + " " + s.getStamp());
        System.out.println("weak " + s.weakCompareAndSet(s.getReference(), "c", 9, Integer.MIN_VALUE)
                + " " + s.get(holder) + " " + holder[0]);
        s.set(null, Integer.MAX_VALUE);
        System.out.println(s.get(holder) + " " + holder[0]);
        System.out.println("null expected " + s.compareAndSet(null, "d", Integer.MAX_VALUE, -1) + " " + s.getStamp());
        System.out.println("attempt null " + s.attemptStamp(null, 0) + " " + s.attemptStamp("d", 0));
        Integer big = 1000;
        AtomicStampedReference<Integer> boxed = new AtomicStampedReference<>(big, 1);
        System.out.println("boxed copy " + boxed.compareAndSet(Integer.valueOf(1000), 1, 1, 2)
                + " small " + new AtomicStampedReference<>(5, 1).compareAndSet(5, 6, 1, 2));
        System.out.println(run(() -> s.get(null)));
        System.out.println(run(() -> s.get(new int[0])));
        System.out.println(s.get(new int[3]));
    }

    /** Keeps its owner for the subclass, and is serializable. */
    static final class Gate extends AbstractOwnableSynchronizer {
        Thread owner() {
            return getExclusiveOwnerThread();
        }

        void own(Thread thread) {
            setExclusiveOwnerThread(thread);
        }
    }

    static void ownable() throws Exception {
        Gate gate = new Gate();
        System.out.println("fresh owner " + gate.owner());
        gate.own(Thread.currentThread());
        System.out.println("owned by main " + (gate.owner() == Thread.currentThread()));
        Thread other = new Thread(() -> { });
        gate.own(other);
        System.out.println("owned by other " + (gate.owner() == other));
        gate.own(null);
        System.out.println("released " + gate.owner());
        System.out.println(gate instanceof Serializable);
    }

    /** Records each call and answers with fixed values. */
    static final class Recording implements ExecutorService {
        final List<String> calls = new ArrayList<>();

        public void execute(Runnable command) {
            calls.add("execute");
        }

        public void shutdown() {
            calls.add("shutdown");
        }

        public List<Runnable> shutdownNow() {
            calls.add("shutdownNow");
            return List.of();
        }

        public boolean isShutdown() {
            calls.add("isShutdown");
            return true;
        }

        public boolean isTerminated() {
            calls.add("isTerminated");
            return true;
        }

        public boolean awaitTermination(long timeout, TimeUnit unit) {
            calls.add("awaitTermination " + timeout + " " + unit);
            return true;
        }

        public <T> Future<T> submit(Callable<T> task) {
            calls.add("submit callable");
            return null;
        }

        public <T> Future<T> submit(Runnable task, T result) {
            calls.add("submit runnable result");
            return null;
        }

        public Future<?> submit(Runnable task) {
            calls.add("submit runnable");
            return null;
        }

        public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) {
            calls.add("invokeAll");
            return null;
        }

        public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout,
                TimeUnit unit) {
            calls.add("invokeAll " + timeout + " " + unit);
            return null;
        }

        public <T> T invokeAny(Collection<? extends Callable<T>> tasks) {
            calls.add("invokeAny");
            return null;
        }

        public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
            calls.add("invokeAny " + timeout + " " + unit);
            return null;
        }
    }

    static void unconfigurable() throws Exception {
        Recording inner = new Recording();
        ExecutorService wrapped = Executors.unconfigurableExecutorService(inner);
        System.out.println("same object " + (wrapped == inner));
        wrapped.execute(null);
        wrapped.shutdown();
        wrapped.shutdownNow();
        wrapped.isShutdown();
        wrapped.isTerminated();
        wrapped.awaitTermination(3, TimeUnit.DAYS);
        wrapped.submit((Callable<String>) null);
        wrapped.submit((Runnable) null, 1);
        wrapped.submit((Runnable) null);
        wrapped.invokeAll(null);
        wrapped.invokeAll(null, 4, TimeUnit.HOURS);
        wrapped.invokeAny(null);
        wrapped.invokeAny(null, 5, TimeUnit.MINUTES);
        System.out.println(inner.calls);
        inner.calls.clear();
        wrapped.close();
        System.out.println("close: " + inner.calls);
        System.out.println(run(() -> Executors.unconfigurableExecutorService(null)));

        ExecutorService pool = Executors.unconfigurableExecutorService(Executors.newFixedThreadPool(2));
        System.out.println("a pool " + (pool instanceof ThreadPoolExecutor));
        System.out.println(pool.submit(() -> 5).get());
        System.out.println(pool.submit(() -> { }, "r").get());
        pool.shutdown();
        System.out.println(pool.awaitTermination(1, TimeUnit.DAYS) + " " + pool.isShutdown() + " " + pool.isTerminated());
        System.out.println(run(() -> pool.submit(() -> 1)));
    }

    public static void main(String[] args) throws Exception {
        markable();
        stamped();
        ownable();
        unconfigurable();
    }
}
