import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/**
 * A waiter whose queue is filled by the collection that runs between its look at the queue and
 * its wait, which {@code JRT_GC_STRESS} puts there. {@code main} only yields, so it is never at
 * rest and no collection that {@code remove} makes for that can stand in for the wake.
 */
public class ReferenceRemoveWake {
    static volatile int taken;

    public static void main(String[] args) throws InterruptedException {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Reference<?>[] references = new Reference<?>[20];
        for (int i = 0; i < references.length; i++) {
            references[i] = new WeakReference<>(new Object(), queue);
        }
        Thread waiter = new Thread(() -> {
            try {
                while (true) {
                    queue.remove();
                    taken++;
                }
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        waiter.setDaemon(true);
        waiter.start();
        long start = System.nanoTime();
        // The first collection asked for comes long after the waiter waits; a JVM needs one.
        for (int i = 1; taken < references.length && System.nanoTime() - start < 10_000_000_000L; i++) {
            Thread.yield();
            if (i % 1000 == 0) {
                System.gc();
            }
        }
        System.out.println("taken " + taken);
        Reference.reachabilityFence(references);
    }
}
