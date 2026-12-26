import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What a collection does with weak and phantom references and their queues. No line depends on
 * when a collection runs: each waits, within a bound, for what it prints.
 */
public class ReferenceClearing {
    static final ReferenceQueue<Object> QUEUE = new ReferenceQueue<>();

    static final class Named extends WeakReference<Object> {
        final String name;

        Named(Object referent, ReferenceQueue<Object> queue, String name) {
            super(referent, queue);
            this.name = name;
        }

        @Override
        public void clear() {
            System.out.println("clear() called on " + name);
            super.clear();
        }

        Object copy() throws CloneNotSupportedException {
            return clone();
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class Failing extends WeakReference<Object> {
        static Failing last;

        Failing(Object referent) {
            super(referent, QUEUE);
            last = this;
            throw new IllegalStateException("after super");
        }

        @Override
        public String toString() {
            return "failing";
        }
    }

    static Named weak(String name) {
        return new Named(new int[] {1}, QUEUE, name);
    }

    static boolean cleared(Reference<?> reference) throws InterruptedException {
        for (int i = 0; i < 100 && !reference.refersTo(null); i++) {
            System.gc();
            Thread.sleep(1);
        }
        return reference.refersTo(null);
    }

    static Reference<?> next(ReferenceQueue<?> queue) throws InterruptedException {
        Reference<?> taken = queue.poll();
        for (int i = 0; i < 100 && taken == null; i++) {
            System.gc();
            Thread.sleep(1);
            taken = queue.poll();
        }
        return taken;
    }

    /** The names of the next {@code count} references of the queue, in no particular order. */
    static List<String> names(int count) throws InterruptedException {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            names.add(String.valueOf(next(QUEUE)));
        }
        Collections.sort(names);
        return names;
    }

    static void drop() {
        weak("dropped");
    }

    public static void main(String[] args) throws Exception {
        Named one = weak("one");
        Named two = weak("two");
        System.out.println("cleared " + cleared(one) + " " + cleared(two) + " " + one.get());
        System.out.println("queued " + names(2) + " then " + QUEUE.poll());
        System.out.println("again " + one.enqueue() + " " + one.isEnqueued());

        drop();
        Named sentinel = weak("sentinel");
        System.out.println("dead reference never queued " + names(1) + " " + QUEUE.poll());
        Reference.reachabilityFence(sentinel);

        PhantomReference<Object> phantom = new PhantomReference<>(new int[] {2}, QUEUE);
        System.out.println("phantom " + phantom.get() + " " + cleared(phantom));
        System.out.println("phantom queued " + (next(QUEUE) == phantom) + " " + QUEUE.poll());

        Object held = new Object();
        Named explicit = new Named(held, QUEUE, "explicit");
        System.out.println("refersTo " + explicit.refersTo(held) + " " + explicit.refersTo(null)
                + " " + explicit.refersTo(new Object()));
        System.out.println("enqueue " + explicit.isEnqueued() + " " + explicit.enqueue() + " "
                + explicit.isEnqueued() + " " + explicit.get() + " " + explicit.enqueue());
        System.out.println("polled " + (QUEUE.poll() == explicit) + " " + explicit.isEnqueued()
                + " " + explicit.enqueue());

        Named byHand = new Named(held, QUEUE, "by hand");
        byHand.clear();
        System.out.println("after clear " + byHand.refersTo(null) + " " + byHand.refersTo(held)
                + " " + QUEUE.poll());
        System.out.println("clear does not stop enqueue() " + byHand.enqueue() + " " + QUEUE.poll());

        // Held until it is cleared by hand, so that no collection queues it first.
        Object until = new int[] {4};
        Named erased = new Named(until, QUEUE, "erased");
        erased.clear();
        Reference.reachabilityFence(until);
        Named after = weak("after");
        System.out.println("a cleared reference is not queued " + names(1) + " " + QUEUE.poll());
        Reference.reachabilityFence(erased);
        Reference.reachabilityFence(after);

        Named unqueued = new Named(held, null, "unqueued");
        System.out.println("no queue " + unqueued.enqueue() + " " + unqueued.refersTo(null) + " "
                + unqueued.isEnqueued());
        Named empty = new Named(null, QUEUE, "empty");
        System.out.println("null referent " + empty.refersTo(null) + " " + empty.enqueue() + " "
                + QUEUE.poll());

        PhantomReference<Object> other = new PhantomReference<>(held, QUEUE);
        System.out.println("phantom of a live object " + other.get() + " " + other.refersTo(held)
                + " " + other.enqueue() + " " + other.refersTo(null) + " " + (QUEUE.poll() == other));
        Reference.reachabilityFence(held);

        // Cleared by the collector and not yet taken out: enqueue() and isEnqueued() see it
        // as queued.
        Named collected = weak("collected");
        System.out.println("collected " + cleared(collected));
        for (int i = 0; i < 1000 && !collected.isEnqueued(); i++) {
            Thread.sleep(1);
        }
        System.out.println("collected " + collected.enqueue() + " " + QUEUE.poll() + " "
                + QUEUE.poll());

        try {
            new Failing(new int[] {3});
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage() + " " + cleared(Failing.last) + " " + names(1));
        }

        try {
            after.copy();
        } catch (CloneNotSupportedException e) {
            System.out.println("clone " + e.getMessage());
        }
        Reference.reachabilityFence(null);
    }
}
