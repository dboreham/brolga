package java.lang.ref;

/**
 * The references handed over by the collector or by {@link Reference#enqueue}, until the program
 * polls them. The collector calls no Java code: it sets cleared references aside, and each
 * method that could observe a queue first moves them into their queues.
 */
public class ReferenceQueue<T> {
    /**
     * What the last waiting reference holds as its next, so that a waiting reference never holds
     * null, which means it was taken out, or a queue, which means it has not been added.
     */
    static final Object END = new Object();

    /** The reference added last and not yet polled, or null. */
    private Reference<?> newest;

    public ReferenceQueue() {
    }

    @SuppressWarnings("unchecked")
    public Reference<? extends T> poll() {
        drain();
        Reference<?> taken = newest;
        if (taken != null) {
            Object next = taken.queue;
            newest = next == END ? null : (Reference<?>) next;
            taken.queue = null;
        }
        return (Reference<? extends T>) taken;
    }

    /**
     * Links {@code reference}, unless it is no longer waiting to be added to this queue. No call
     * and no loop, so nothing runs between the test and the link.
     */
    final boolean add(Reference<?> reference) {
        if (reference.queue != this) {
            return false;
        }
        reference.queue = newest == null ? END : newest;
        newest = reference;
        return true;
    }

    /** Moves every reference the collector has cleared into its queue. */
    static void drain() {
        for (Reference<?> next = takeCleared(); next != null; next = takeCleared()) {
            if (next.queue instanceof ReferenceQueue<?> registered) {
                registered.add(next);
            }
        }
    }

    private static native Reference<?> takeCleared();
}
