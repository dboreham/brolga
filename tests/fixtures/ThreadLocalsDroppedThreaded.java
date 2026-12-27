/**
 * A program with threads makes and drops thread locals, each with a value, far past what its
 * maximum heap could hold at once. Main drops them, then a second thread drops them while main
 * waits. The long-lived ones keep their values throughout.
 */
public class ThreadLocalsDroppedThreaded {
    private static final int DROPPED = 3000;
    private static final int BYTES = 32 * 1024;

    static final ThreadLocal<String> KEPT = new ThreadLocal<>();
    static final ThreadLocal<int[]> COUNTED = ThreadLocal.withInitial(() -> new int[1]);

    static final InheritableThreadLocal<byte[]> COPIED = new InheritableThreadLocal<>() {
        @Override
        protected byte[] childValue(byte[] parent) {
            return parent.clone();
        }
    };

    private static byte[] value(int i) {
        byte[] bytes = new byte[BYTES];
        bytes[i % BYTES] = 1;
        return bytes;
    }

    /** Makes and drops instances on the running thread and returns what it read back. */
    private static long churn(int rounds) {
        long sum = 0;
        for (int i = 0; i < rounds; i++) {
            ThreadLocal<byte[]> local = new ThreadLocal<>();
            local.set(value(i));
            sum += local.get()[i % BYTES];

            int n = i;
            ThreadLocal<byte[]> supplied = ThreadLocal.withInitial(() -> value(n));
            sum += supplied.get()[i % BYTES];
            supplied.remove();
            sum += supplied.get()[i % BYTES];
            COUNTED.get()[0]++;

            ThreadLocal<byte[]> inherited = new InheritableThreadLocal<>();
            inherited.set(value(i));
            sum += inherited.get()[i % BYTES];
        }
        return sum;
    }

    public static void main(String[] args) throws Exception {
        KEPT.set("kept");
        long[] sums = new long[2];

        sums[0] = churn(DROPPED);

        Thread worker = new Thread(() -> {
            KEPT.set("worker");
            sums[1] = churn(DROPPED);
            System.out.println("worker " + KEPT.get() + " " + COUNTED.get()[0]);
        });
        worker.start();
        worker.join();

        // A thread that never starts takes its copy with it.
        COPIED.set(value(0));
        for (int i = 0; i < DROPPED; i++) {
            new Thread(() -> { });
        }
        System.out.println("never started " + COPIED.get()[0]);

        System.out.println("main " + sums[0] + " worker " + sums[1]);
        System.out.println(KEPT.get() + " " + COUNTED.get()[0]);
    }
}
