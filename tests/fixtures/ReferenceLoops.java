import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;

/**
 * Loops the optimizer must not spoil: {@code get()} is read again after each allocation, and a
 * reference that no code reads is still registered. The arrays are kept in a field, because a JVM
 * leaves out the allocation of one that nothing uses.
 */
public class ReferenceLoops {
    static final class Mine extends WeakReference<Object> {
        int tag;

        Mine(Object referent, ReferenceQueue<Object> queue) {
            super(referent, queue);
            tag = 7;
        }
    }

    static byte[] latest;

    static WeakReference<Object> make() {
        return new WeakReference<>(new int[] {1});
    }

    public static void main(String[] args) {
        WeakReference<Object> reference = make();
        int rounds = 0;
        while (reference.get() != null && rounds < 5_000_000) {
            latest = new byte[4096];
            rounds++;
        }
        System.out.println("cleared by allocating " + (rounds < 5_000_000));

        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Mine mine = new Mine(new int[] {2}, queue);
        Object taken = null;
        for (int i = 0; i < 5_000_000 && taken == null; i++) {
            latest = new byte[4096];
            taken = queue.poll();
        }
        System.out.println("queued by allocating " + (taken == mine) + " " + mine.tag);
    }
}
