import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/**
 * A stop signal while {@code main} waits in {@code ReferenceQueue.remove}: the hook runs, and
 * what it enqueues ends the wait. In the mode {@code timed} the wait has a time, and otherwise a
 * sleeping daemon keeps it from being a deadlock.
 */
public class ReferenceRemoveSignal {
    public static void main(String[] args) throws InterruptedException {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Object kept = new Object();
        Reference<Object> reference = new WeakReference<>(kept, queue);
        Thread main = Thread.currentThread();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("hook");
            reference.enqueue();
            try {
                main.join();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            System.out.println("main ended");
        }));
        Thread daemon = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
        });
        daemon.setDaemon(true);
        daemon.start();
        System.out.println("ready");
        Object taken = args[0].equals("timed") ? queue.remove(1_000_000) : queue.remove();
        System.out.println("taken " + (taken == reference));
        Reference.reachabilityFence(kept);
    }
}
