import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Long bins of a ConcurrentHashMap: thousands of keys with one hash code are added, found,
 * replaced and removed, through growth and clear, and a thread writes a key another is computing.
 */
public class ConcurrentMapSameHash {
    // "Aa" and "BB" have the same hash code, so all strings of one length built from them do too.
    static String text(int i) {
        StringBuilder s = new StringBuilder();
        for (int b = 12; b >= 0; b--) {
            s.append((i >> b & 1) == 0 ? "Aa" : "BB");
        }
        return s.toString();
    }

    record Plain(int id, int hash) {
        @Override
        public int hashCode() {
            return hash;
        }
    }

    static Object key(int kind, int i) {
        long bits = (long) i << 32 | i;
        return switch (kind) {
            case 0 -> text(i);
            case 1 -> Long.valueOf(bits);
            case 2 -> Double.longBitsToDouble(bits);
            case 3 -> new UUID(bits, 0);
            default -> new Plain(i, 0);
        };
    }

    static void run(String label, int kinds, int count) {
        ConcurrentHashMap<Object, Integer> map = new ConcurrentHashMap<>();
        for (int i = 0; i < count; i++) {
            map.put(key(i % kinds, i), i);
        }
        long found = 0;
        for (int i = 0; i < count; i++) {
            found += map.get(key(i % kinds, i));
        }
        int absent = 0;
        for (int i = count; i < count + 100; i++) {
            absent += map.containsKey(key(i % kinds, i)) ? 1 : 0;
        }
        System.out.println(label + ": size " + map.size() + " sum " + found + " absent found " + absent);
        // Removal from the middle, the head and the tail of the chain, down past the index.
        for (int step : new int[] {3, 2, 1}) {
            long removed = 0;
            for (int i = 0; i < count - 8; i += step) {
                Integer value = map.remove(key(i % kinds, i));
                removed += value == null ? 0 : value;
            }
            long left = 0;
            for (int i = 0; i < count; i++) {
                Integer value = map.get(key(i % kinds, i));
                left += value == null ? 0 : value;
            }
            System.out.println(label + " step " + step + ": size " + map.size() + " removed " + removed + " left " + left);
        }
        for (int i = 0; i < count; i++) {
            map.merge(key(i % kinds, i), 1, Integer::sum);
            map.computeIfAbsent(key(i % kinds, i), k -> -1);
            map.compute(key(i % kinds, i), (k, v) -> v % 5 == 0 ? null : v + 1);
            map.computeIfPresent(key(i % kinds, i), (k, v) -> v % 7 == 0 ? null : v);
            map.replace(key(i % kinds, i), -5);
        }
        System.out.println(label + " after computes: size " + map.size());
        map.clear();
        System.out.println(label + " after clear: " + map.size() + " " + map.get(key(0, 0)) + " " + map.put(key(0, 0), 1) + " " + map.get(key(0, 0)));
    }

    static void threads() throws InterruptedException {
        ConcurrentHashMap<String, String> map = new ConcurrentHashMap<>();
        for (int i = 0; i < 100; i++) {
            map.put(text(i), "old");
        }
        String key = text(4000);
        Thread[] writer = new Thread[1];
        map.computeIfAbsent(key, k -> {
            writer[0] = new Thread(() -> System.out.println("writer found " + map.putIfAbsent(k, "writer")));
            writer[0].start();
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            return "computed";
        });
        writer[0].join();
        System.out.println(map.size() + " " + map.get(key));
    }

    public static void main(String[] args) throws InterruptedException {
        run("strings", 1, 4000);
        run("longs", 2, 1000);
        run("five kinds", 5, 1500);
        threads();
    }
}
