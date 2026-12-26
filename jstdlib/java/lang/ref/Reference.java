package java.lang.ref;

/**
 * A reference to an object that the collector does not follow. The collector clears it once
 * nothing else reaches the object, and hands it to its queue if it was registered with one.
 */
public abstract sealed class Reference<T> permits PhantomReference, WeakReference {
    /** Only the runtime reads or writes this field, which the collector does not trace. */
    private Object referent;

    /**
     * The queue this reference is registered with, or null. While it waits in that queue, the
     * next reference there, or {@code ReferenceQueue.END}. Null once it is taken out.
     */
    Object queue;

    Reference(T referent) {
        this(referent, null);
    }

    @SuppressWarnings("this-escape")
    Reference(T referent, ReferenceQueue<? super T> queue) {
        this.queue = queue;
        attach(this, referent);
    }

    @SuppressWarnings("unchecked")
    public T get() {
        return (T) load(this);
    }

    public final boolean refersTo(T obj) {
        return holds(this, obj);
    }

    public void clear() {
        erase(this);
    }

    public boolean isEnqueued() {
        ReferenceQueue.drain();
        return queue instanceof Reference || queue == ReferenceQueue.END;
    }

    public boolean enqueue() {
        ReferenceQueue.drain();
        // Cleared before it is linked, so a collection cannot hand it over a second time.
        erase(this);
        return queue instanceof ReferenceQueue<?> registered && registered.add(this);
    }

    @Override
    protected Object clone() throws CloneNotSupportedException {
        throw new CloneNotSupportedException();
    }

    public static void reachabilityFence(Object ref) {
        fence(ref);
    }

    private static native void attach(Reference<?> reference, Object referent);

    private static native Object load(Reference<?> reference);

    private static native boolean holds(Reference<?> reference, Object obj);

    private static native void erase(Reference<?> reference);

    private static native void fence(Object ref);
}
