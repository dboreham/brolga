import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/**
 * {@code ReferenceQueue.remove} calls no override of {@code poll}, so one that lets another thread
 * run loses no wake-up. The forms of {@code remove} call each other only as on the JVM.
 */
public class ReferenceRemoveIgnoresPoll {
    static int polls;

    /** Its {@code poll} lets another thread run after finding nothing. */
    static class Yielding extends ReferenceQueue<Object> {
        @Override
        public Reference<?> poll() {
            polls++;
            Reference<?> found = super.poll();
            if (found == null) {
                Thread.yield();
            }
            return found;
        }
    }

    interface Wait {
        Reference<?> from(ReferenceQueue<Object> queue) throws InterruptedException;
    }

    static void enqueuedByAnother(String label, Wait wait) throws InterruptedException {
        ReferenceQueue<Object> queue = new Yielding();
        Reference<Object> reference = new WeakReference<>(null, queue);
        Thread producer = new Thread(() -> reference.enqueue());
        producer.start();
        long start = System.nanoTime();
        boolean taken = wait.from(queue) == reference;
        // A timed wait that lost its wake-up finds the reference only when its time has passed.
        boolean soon = System.nanoTime() - start < 20_000_000_000L;
        producer.join();
        System.out.println(label + ": taken " + taken + ", soon " + soon + ", polls " + polls);
    }

    public static void main(String[] args) throws InterruptedException {
        enqueuedByAnother("remove()", queue -> queue.remove());
        enqueuedByAnother("remove(0)", queue -> queue.remove(0));
        enqueuedByAnother("remove(30000)", queue -> queue.remove(30_000));

        Object kept = new Object();
        ReferenceQueue<Object> hiding = new ReferenceQueue<>() {
            @Override
            public Reference<?> poll() {
                throw new AssertionError("poll");
            }
        };
        new WeakReference<>(kept, hiding).enqueue();
        System.out.println("throwing poll, remove(): " + (hiding.remove() != null));
        new WeakReference<>(kept, hiding).enqueue();
        System.out.println("throwing poll, remove(20): " + (hiding.remove(20) != null));
        System.out.println("throwing poll, empty: " + hiding.remove(20));

        ReferenceQueue<Object> timed = new ReferenceQueue<>() {
            @Override
            public Reference<?> remove(long timeout) {
                System.out.println("overridden remove(" + timeout + ")");
                return null;
            }
        };
        new WeakReference<>(kept, timed).enqueue();
        System.out.println("remove() past remove(long): " + (timed.remove() != null));

        ReferenceQueue<Object> untimed = new ReferenceQueue<>() {
            @Override
            public Reference<?> remove() {
                System.out.println("overridden remove()");
                return null;
            }
        };
        new WeakReference<>(kept, untimed).enqueue();
        System.out.println("remove(0) through remove(): " + untimed.remove(0));
        Reference.reachabilityFence(kept);
    }
}
