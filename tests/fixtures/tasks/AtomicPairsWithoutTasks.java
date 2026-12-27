import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicMarkableReference;
import java.util.concurrent.atomic.AtomicStampedReference;
import java.util.concurrent.locks.AbstractOwnableSynchronizer;

/**
 * The markable and stamped references, an ownable synchronizer and an unconfigurable executor in a
 * program that starts no thread: none of it links the scheduler, a completion service or a pool.
 */
public class AtomicPairsWithoutTasks {
    static final class Inline extends AbstractExecutorService {
        boolean down;

        @Override
        public void execute(Runnable command) {
            command.run();
        }

        @Override
        public void shutdown() {
            down = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            down = true;
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return down;
        }

        @Override
        public boolean isTerminated() {
            return down;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return down;
        }
    }

    static final class Owned extends AbstractOwnableSynchronizer {
        Thread owner() {
            return getExclusiveOwnerThread();
        }

        void own(Thread thread) {
            setExclusiveOwnerThread(thread);
        }
    }

    public static void main(String[] args) throws Exception {
        AtomicMarkableReference<String> marked = new AtomicMarkableReference<>("a", false);
        boolean[] mark = new boolean[1];
        System.out.println(marked.attemptMark("a", true) + " " + marked.get(mark) + " " + mark[0]);
        AtomicStampedReference<String> stamped = new AtomicStampedReference<>("a", 1);
        int[] stamp = new int[1];
        System.out.println(stamped.compareAndSet("a", "b", 1, 2) + " " + stamped.get(stamp) + " " + stamp[0]);
        Owned owned = new Owned();
        // Keep the abstract base's record even when its accessors are inlined.
        System.out.println(owned.getClass().getSuperclass() == AbstractOwnableSynchronizer.class);
        owned.own(Thread.currentThread());
        System.out.println(owned.owner() == Thread.currentThread());
        ExecutorService wrapped = Executors.unconfigurableExecutorService(new Inline());
        System.out.println(wrapped.submit(() -> "ran").get());
        wrapped.shutdown();
        System.out.println(wrapped.isTerminated() + " " + wrapped.awaitTermination(1, TimeUnit.DAYS));
    }
}
