import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/** {@code ReferenceQueue.remove} calls no override of {@code poll} in a program without threads. */
public class ReferenceRemoveIgnoresPollAlone {
    public static void main(String[] args) throws InterruptedException {
        ReferenceQueue<Object> queue = new ReferenceQueue<>() {
            @Override
            public Reference<?> poll() {
                System.out.println("poll");
                return null;
            }
        };
        Object kept = new Object();
        Reference<Object> waiting = new WeakReference<>(kept, queue);
        waiting.enqueue();
        System.out.println("waiting: " + (queue.remove() == waiting));
        System.out.println("empty: " + queue.remove(20));
        Reference<Object> collected = new WeakReference<>(new Object(), queue);
        System.gc();
        System.out.println("collected: " + (queue.remove() == collected));
        Reference<Object> timed = new WeakReference<>(new Object(), queue);
        System.gc();
        System.out.println("collected, timed: " + (queue.remove(30_000) == timed));
        Reference.reachabilityFence(kept);
    }
}
