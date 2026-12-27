import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/** Waits in {@code remove}, in a program without threads, that only a collection of its own ends. */
public class ReferenceRemoveAtRestAlone {
    static Reference<Object> dropped(ReferenceQueue<Object> queue) {
        return new WeakReference<>(new Object(), queue);
    }

    public static void main(String[] args) throws InterruptedException {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Reference<Object> untimed = dropped(queue);
        System.out.println("dropped: " + (queue.remove() == untimed));
        Reference<Object> timed = dropped(queue);
        System.out.println("dropped, timed: " + (queue.remove(100_000) == timed));
        Object[] held = {new Object()};
        Reference<Object> late = new WeakReference<>(held[0], queue);
        System.gc();
        held[0] = null;
        System.out.println("dropped after the last collection: " + (queue.remove() == late));
    }
}
