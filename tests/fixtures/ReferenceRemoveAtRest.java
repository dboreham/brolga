import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/** Waits in {@code remove}, in a program with threads, that only a collection of its own ends. */
public class ReferenceRemoveAtRest {
    static byte[] sink;

    static Reference<Object> dropped(ReferenceQueue<Object> queue) {
        return new WeakReference<>(new Object(), queue);
    }

    public static void main(String[] args) throws InterruptedException {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Thread other = new Thread(() -> { });
        other.start();
        other.join();
        Reference<Object> alone = dropped(queue);
        System.out.println("nothing else runs: " + (queue.remove() == alone));

        Object[] held = {new Object()};
        Reference<Object> late = new WeakReference<>(held[0], queue);
        System.gc();
        held[0] = null;
        System.out.println("dropped after the last collection: " + (queue.remove() == late));

        Thread sleeper = new Thread(() -> {
            try {
                Thread.sleep(600_000);
            } catch (InterruptedException e) {
                return;
            }
        });
        sleeper.start();
        Reference<Object> little = dropped(queue);
        // A collection at each allocation (JRT_GC_STRESS) clears it early, so what was taken is kept.
        Reference<?> early = queue.remove(50);
        System.out.println("beside a sleeper, after little: " + (early == null));
        // Enough for a collection to pay, which is at least 256 KiB.
        sink = new byte[2 << 20];
        System.out.println("beside a sleeper, after much: " + ((early != null ? early : queue.remove()) == little));
        sleeper.interrupt();
    }
}
