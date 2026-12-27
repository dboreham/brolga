import java.lang.ref.Reference;
import java.util.Map;
import java.util.WeakHashMap;

/** Allocates 64 MiB of dropped values under a 16 MiB heap, keeping one entry throughout. */
public class WeakHashMapBounded {
    static final int VALUES = 4096;
    static final int INTS = 4096;
    static final int BATCH = 32;

    static void put(Map<Object, int[]> map, int number) {
        int[] value = new int[INTS];
        value[0] = number;
        map.put(new Object(), value);
    }

    public static void main(String[] args) throws InterruptedException {
        WeakHashMap<Object, int[]> map = new WeakHashMap<>();
        Object kept = new Object();
        int[] value = new int[INTS];
        value[0] = -1;
        map.put(kept, value);
        for (int i = 0; i < VALUES; i++) {
            put(map, i);
            if ((i + 1) % BATCH == 0) {
                System.gc();
                // Enqueueing may follow clearing later, on the JVM's reference-handler thread.
                // No new batch is allocated until the map has expunged the previous one.
                while (map.size() > BATCH / 2) {
                    Thread.sleep(1);
                    System.gc();
                }
            }
        }
        System.out.println("done " + (map.size() < BATCH && map.get(kept)[0] == -1));
        Reference.reachabilityFence(kept);
    }
}
