import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/** Waits in {@code ReferenceQueue.remove} that nothing can end. */
public class ReferenceRemoveDeadlock {
    static final Object KEPT = new Object();
    static final ReferenceQueue<Object> QUEUE = new ReferenceQueue<>();
    static WeakReference<Object> reference;

    static void forever() {
        try {
            QUEUE.remove();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        reference = new WeakReference<>(KEPT, QUEUE);
        System.out.println("waiting");
        forever();
    }
}
