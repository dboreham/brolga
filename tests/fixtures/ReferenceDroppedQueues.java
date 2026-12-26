import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/**
 * Queues dropped with references the collector has already handed over. Nothing can poll them,
 * so they and what their references hold must go: the program allocates far more than its heap
 * maximum this way.
 */
public class ReferenceDroppedQueues {
    static final class Heavy extends WeakReference<Object> {
        final byte[] payload = new byte[1 << 16];

        Heavy(ReferenceQueue<Object> queue) {
            super(new int[1], queue);
        }
    }

    public static void main(String[] args) {
        long total = 0;
        for (int i = 0; i < 1000; i++) {
            Heavy heavy = new Heavy(new ReferenceQueue<>());
            System.gc();
            // The JVM hands references over in a thread of its own, which can fall behind.
            while (!heavy.isEnqueued()) {
                Thread.yield();
            }
            total += heavy.payload.length;
        }
        System.out.println("held in turn " + total);
    }
}
