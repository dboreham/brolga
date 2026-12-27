import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/** Two threads that wait for what nothing can end, one of them in {@code ReferenceQueue.remove}. */
public class ReferenceRemoveDeadlockThreads {
    static final Object KEPT = new Object();
    static final ReferenceQueue<Object> QUEUE = new ReferenceQueue<>();
    static WeakReference<Object> reference;

    public static void main(String[] args) throws InterruptedException {
        reference = new WeakReference<>(KEPT, QUEUE);
        Thread waiter = new Thread(() -> {
            try {
                QUEUE.remove();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }, "cleaner");
        waiter.start();
        System.out.println("waiting");
        waiter.join();
    }
}
