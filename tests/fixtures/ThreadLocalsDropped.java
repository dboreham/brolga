/**
 * A program that starts no thread makes and drops thread locals, each with a value, far past what
 * its maximum heap could hold at once. The long-lived ones keep their values throughout.
 */
public class ThreadLocalsDropped {
    private static final int DROPPED = 4000;
    private static final int BYTES = 32 * 1024;

    static final ThreadLocal<String> KEPT = new ThreadLocal<>();
    static final ThreadLocal<int[]> COUNTED = ThreadLocal.withInitial(() -> new int[1]);
    static final InheritableThreadLocal<String> INHERITABLE = new InheritableThreadLocal<>();

    private static byte[] value(int i) {
        byte[] bytes = new byte[BYTES];
        bytes[i % BYTES] = 1;
        return bytes;
    }

    public static void main(String[] args) {
        KEPT.set("kept");
        INHERITABLE.set("inheritable");
        long set = 0;
        long initial = 0;
        long removed = 0;
        for (int i = 0; i < DROPPED; i++) {
            ThreadLocal<byte[]> local = new ThreadLocal<>();
            local.set(value(i));
            set += local.get()[i % BYTES];

            int n = i;
            ThreadLocal<byte[]> supplied = ThreadLocal.withInitial(() -> value(n));
            initial += supplied.get()[i % BYTES];

            supplied.remove();
            removed += supplied.get()[i % BYTES];
            COUNTED.get()[0]++;

            ThreadLocal<byte[]> inherited = new InheritableThreadLocal<>();
            inherited.set(value(i));
            removed += inherited.get()[i % BYTES];
        }
        System.out.println("set " + set + " initial " + initial + " after remove " + removed);
        System.out.println(KEPT.get() + " " + COUNTED.get()[0] + " " + INHERITABLE.get());
    }
}
