import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/** {@code ReferenceQueue.remove} in a program that starts no thread. */
public class ReferenceRemoveAlone {
    interface Body {
        Object run() throws InterruptedException;
    }

    static void say(String label, Body body) {
        try {
            System.out.println(label + ": " + body.run());
        } catch (InterruptedException e) {
            System.out.println(label + ": interrupted, status " + Thread.currentThread().isInterrupted());
        } catch (IllegalArgumentException e) {
            System.out.println(label + ": " + e.getMessage() + ", status "
                    + Thread.currentThread().isInterrupted());
        }
    }

    static Reference<Object> waiting(ReferenceQueue<Object> queue) {
        Reference<Object> reference = new WeakReference<>(new Object(), queue);
        reference.enqueue();
        return reference;
    }

    static Reference<Object> dropped(ReferenceQueue<Object> queue) {
        return new WeakReference<>(new Object(), queue);
    }

    public static void main(String[] args) throws InterruptedException {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        say("negative", () -> queue.remove(-1));
        waiting(queue);
        say("taken", () -> queue.remove() != null);
        say("none in time", () -> queue.remove(5));
        waiting(queue);
        Thread.currentThread().interrupt();
        say("interrupted, one waiting, no time", () -> queue.remove() != null);
        waiting(queue);
        say("interrupted, one waiting, timed", () -> queue.remove(5) != null);
        say("left behind", () -> queue.poll() != null);
        Thread.currentThread().interrupt();
        say("interrupted, empty", () -> queue.remove());
        Thread.currentThread().interrupt();
        say("interrupted, empty, timed", () -> queue.remove(5));
        Thread.currentThread().interrupt();
        say("interrupted, negative", () -> queue.remove(-5));
        System.out.println("status " + Thread.interrupted());

        Reference<Object> collected = dropped(queue);
        System.gc();
        say("collected", () -> queue.remove() == collected);
        Reference<Object> timed = dropped(queue);
        System.gc();
        say("collected, timed", () -> queue.remove(100_000) == timed);
        Object kept = new Object();
        Reference<Object> strong = new WeakReference<>(kept, queue);
        long start = System.nanoTime();
        say("kept", () -> queue.remove(30));
        System.out.println("waited " + (System.nanoTime() - start >= 30_000_000));
        Reference.reachabilityFence(kept);
        Reference.reachabilityFence(strong);
    }
}
