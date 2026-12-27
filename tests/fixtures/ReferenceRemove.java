import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/**
 * {@code ReferenceQueue.remove} with threads: what ends a wait, and what it does with an
 * interrupt. No line depends on when a collection runs.
 */
public class ReferenceRemove {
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

    /** A reference whose referent nothing else holds. */
    static Reference<Object> dropped(ReferenceQueue<Object> queue) {
        return new WeakReference<>(new Object(), queue);
    }

    static Thread waiter(String label, ReferenceQueue<Object> queue, long time) throws InterruptedException {
        Thread thread = new Thread(() -> say(label, () -> queue.remove(time) != null));
        thread.start();
        // Until it waits, so that what follows finds it there.
        while (thread.getState() == Thread.State.RUNNABLE) {
            Thread.sleep(1);
        }
        System.out.println(label + " is " + thread.getState());
        return thread;
    }

    public static void main(String[] args) throws InterruptedException {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        say("negative", () -> queue.remove(-1));
        waiting(queue);
        say("negative with one waiting", () -> queue.remove(-1));
        say("taken", () -> queue.remove() != null);
        say("none in time", () -> queue.remove(5));

        waiting(queue);
        Thread.currentThread().interrupt();
        say("interrupted, one waiting, no time", () -> queue.remove() != null);
        System.out.println("status " + Thread.currentThread().isInterrupted());
        waiting(queue);
        say("interrupted, one waiting, zero", () -> queue.remove(0) != null);
        System.out.println("status " + Thread.currentThread().isInterrupted());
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

        for (long time : new long[] {0, 100_000, Long.MAX_VALUE}) {
            Thread thread = waiter("interrupt " + time, queue, time);
            thread.interrupt();
            thread.join();
            thread = waiter("enqueue " + time, queue, time);
            waiting(queue);
            thread.join();
            thread = waiter("collection " + time, queue, time);
            Reference<Object> reference = dropped(queue);
            System.gc();
            thread.join();
            Reference.reachabilityFence(reference);
        }

        // Another queue's poll moves the cleared reference to its queue, and the waiter still wakes.
        ReferenceQueue<Object> other = new ReferenceQueue<>();
        Thread thread = waiter("drained by another queue", queue, 0);
        Reference<Object> reference = dropped(queue);
        System.gc();
        Object polled = other.poll();
        thread.join();
        System.out.println("other " + polled);
        Reference.reachabilityFence(reference);

        // Two waiters on two queues, woken one at a time.
        Thread first = waiter("first queue", queue, 0);
        Thread second = waiter("second queue", other, 0);
        waiting(other);
        second.join();
        waiting(queue);
        first.join();

        // Two timed waiters on one queue, with a reference registered that is not cleared.
        Object held = new Object();
        Reference<Object> registered = new WeakReference<>(held, queue);
        Thread one = new Thread(() -> say("one of two", () -> queue.remove(30)));
        Thread two = new Thread(() -> say("one of two", () -> queue.remove(30)));
        one.start();
        two.start();
        one.join();
        two.join();
        Reference.reachabilityFence(held);
        Reference.reachabilityFence(registered);

        // The waiter is woken while main only yields.
        java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
        Thread yielding = new Thread(() -> say("woken while main yields", () -> {
            Object taken = queue.remove();
            done.set(true);
            return taken != null;
        }));
        yielding.start();
        Thread.yield();
        Reference<Object> yielded = dropped(queue);
        System.gc();
        long start = System.nanoTime();
        while (!done.get() && System.nanoTime() - start < 20_000_000_000L) {
            Thread.yield();
        }
        System.out.println("done " + done.get());
        Reference.reachabilityFence(yielded);
    }
}
