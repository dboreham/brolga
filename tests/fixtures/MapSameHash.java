import java.util.*;
import java.util.function.IntFunction;

/**
 * Hash maps and sets with many keys in one bucket, long enough to be indexed. Every line is one the
 * JVM's map answers alike: what it prints in iteration order comes from a LinkedHashMap or from a
 * bucket of a few keys, and the other results are counts and sums.
 */
public class MapSameHash {
    static final int N = 400;

    // "Aa" and "BB" have the same hash code, so all strings of one length built from them do too.
    static String text(int i) {
        StringBuilder s = new StringBuilder();
        for (int b = 9; b >= 0; b--) {
            s.append((i >> b & 1) == 0 ? "Aa" : "BB");
        }
        return s.toString();
    }

    static final int HASH = text(0).hashCode();

    static Long longKey(int i) {
        long high = i + 1;
        return high << 32 | ((high ^ HASH) & 0xffffffffL);
    }

    static Double doubleKey(int i) {
        return Double.longBitsToDouble(longKey(i));
    }

    static UUID uuidKey(int i) {
        return new UUID(longKey(i), 0);
    }

    record Plain(int id) {
        @Override
        public int hashCode() {
            return HASH;
        }
    }

    record Ordered(int id) implements Comparable<Ordered> {
        @Override
        public int hashCode() {
            return HASH;
        }

        @Override
        public int compareTo(Ordered other) {
            return Integer.compare(id, other.id);
        }
    }

    /** compareTo answers 0 for keys that are not equal. */
    record Tied(int id) implements Comparable<Tied> {
        @Override
        public int hashCode() {
            return HASH;
        }

        @Override
        public int compareTo(Tied other) {
            return Integer.compare(id % 3, other.id % 3);
        }
    }

    // Integers with different hash codes that share bucket 0 of any table up to 65536 buckets.
    static Integer spread(int i) {
        return i << 16 | i;
    }

    static Object mixed(int i) {
        return switch (i % 8) {
            case 0 -> text(i);
            case 1 -> longKey(i);
            case 2 -> doubleKey(i);
            case 3 -> uuidKey(i);
            case 4 -> new Plain(i);
            case 5 -> new Ordered(i);
            case 6 -> new Tied(i);
            default -> spread(i);
        };
    }

    static String sums(Map<?, Integer> map) {
        long values = 0;
        long weighted = 0;
        int walked = 0;
        for (Map.Entry<?, Integer> entry : map.entrySet()) {
            walked++;
            if (entry.getValue() != null) {
                values += entry.getValue();
                weighted += (long) entry.getValue() * entry.getValue();
            }
        }
        return "size " + map.size() + " walked " + walked + " sum " + values + " squares " + weighted;
    }

    static <K> int found(Map<K, Integer> map, IntFunction<K> key, int n) {
        int found = 0;
        for (int i = 0; i < n; i++) {
            Integer value = map.get(key.apply(i));
            if (value != null && value == i) {
                found++;
            }
        }
        return found;
    }

    static <K> void exercise(String name, Map<K, Integer> map, IntFunction<K> key) {
        for (int i = 0; i < N; i++) {
            map.put(key.apply(i), i);
        }
        int absent = 0;
        for (int i = N; i < N + 100; i++) {
            if (!map.containsKey(key.apply(i)) && map.remove(key.apply(i)) == null) {
                absent++;
            }
        }
        System.out.println(name + " put: found " + found(map, key, N) + " absent " + absent + " " + sums(map));

        int same = 0;
        for (int i = 0; i < N; i += 2) {
            if (map.put(key.apply(i), i) == i && map.putIfAbsent(key.apply(i), -1) == i) {
                same++;
            }
        }
        System.out.println(name + " put again: " + same + " " + sums(map));

        for (int i = 0; i < N; i += 3) {
            map.remove(key.apply(i));
        }
        for (int i = 1; i < N; i += 3) {
            map.remove(key.apply(i), -1);
            map.remove(key.apply(i), i);
        }
        System.out.println(name + " removed: found " + found(map, key, N) + " " + sums(map));

        for (int i = 0; i < N; i++) {
            switch (i % 6) {
                case 0 -> map.compute(key.apply(i), (k, v) -> v == null ? 1 : v + 1);
                case 1 -> map.computeIfAbsent(key.apply(i), k -> 2);
                case 2 -> map.computeIfPresent(key.apply(i), (k, v) -> v % 4 == 0 ? null : v + 3);
                case 3 -> map.merge(key.apply(i), 4, Integer::sum);
                case 4 -> map.replace(key.apply(i), 5);
                default -> map.compute(key.apply(i), (k, v) -> null);
            }
        }
        System.out.println(name + " computed: " + sums(map));

        for (Iterator<Integer> it = map.values().iterator(); it.hasNext();) {
            Integer value = it.next();
            if (value != null && value % 5 < 2) {
                it.remove();
            }
        }
        for (int i = 0; i < N; i += 7) {
            map.keySet().remove(key.apply(i));
        }
        for (int i = 3; i < N; i += 7) {
            Integer value = map.get(key.apply(i));
            if (value != null) {
                map.entrySet().remove(Map.entry(key.apply(i), value));
            }
        }
        System.out.println(name + " through views: " + sums(map));

        Map<K, Integer> copy = new HashMap<>(map);
        Map<K, Integer> more = new HashMap<>();
        more.put(key.apply(N), N);
        more.putAll(map);
        System.out.println(name + " copies: " + copy.equals(map) + " " + map.equals(copy) + " " + sums(more));

        // Keys of other buckets make the table grow around the long one.
        Map<Object, Integer> plain = new HashMap<>();
        for (int i = 0; i < N; i++) {
            plain.put(key.apply(i), i);
        }
        for (int i = 0; i < 4000; i++) {
            plain.put("other" + i, 1);
        }
        int still = 0;
        for (int i = 0; i < N; i++) {
            still += plain.get(key.apply(i)) == i ? 1 : 0;
        }
        System.out.println(name + " grown: " + still + " " + sums(plain));

        for (int i = 0; i < N; i++) {
            map.remove(key.apply(i));
        }
        System.out.println(name + " emptied: " + sums(map));
        for (int i = 0; i < 60; i++) {
            map.put(key.apply(i), i);
        }
        map.clear();
        for (int i = 0; i < 60; i++) {
            map.put(key.apply(i), i);
        }
        System.out.println(name + " refilled: found " + found(map, key, 60) + " " + sums(map));
    }

    static void orders() {
        LinkedHashMap<String, Integer> inserted = new LinkedHashMap<>();
        LinkedHashMap<String, Integer> accessed = new LinkedHashMap<>(16, 0.75f, true);
        for (int i = 0; i < 60; i++) {
            inserted.put(text(i), i);
            accessed.put(text(i), i);
        }
        for (int i = 0; i < 60; i += 7) {
            accessed.get(text(i));
            inserted.remove(text(i));
        }
        accessed.getOrDefault(text(3), 0);
        accessed.putFirst(text(20), 200);
        accessed.putLast(text(1), 100);
        accessed.computeIfAbsent(text(70), k -> 70);
        accessed.merge(text(9), 1, Integer::sum);
        inserted.putFirst(text(59), 1);
        inserted.putLast(text(2), 2);
        System.out.println("inserted " + inserted.values());
        System.out.println("accessed " + accessed.values());
        System.out.println("reversed " + accessed.sequencedKeySet().reversed().iterator().next().equals(text(9)));

        LinkedHashMap<String, Integer> cache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                return size() > 50;
            }
        };
        for (int i = 0; i < 200; i++) {
            cache.put(text(i), i);
            cache.get(text(i / 2));
        }
        System.out.println("cache " + cache.values());

        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (int i = 0; i < 80; i++) {
            set.add(text(i % 50));
        }
        set.remove(text(10));
        set.addFirst(text(30));
        set.addLast(text(0));
        StringBuilder positions = new StringBuilder("set");
        for (String s : set) {
            for (int i = 0; i < 50; i++) {
                if (s.equals(text(i))) {
                    positions.append(' ').append(i);
                }
            }
        }
        System.out.println(positions);

        // A bucket of eight keys iterates in chain order on the JVM too.
        HashMap<String, Integer> few = new HashMap<>();
        for (int i = 0; i < 6; i++) {
            few.put(text(i), i);
        }
        few.computeIfAbsent(text(6), k -> 6);
        few.remove(text(2));
        few.put(text(7), 7);
        System.out.println("few " + few.values());
    }

    static void sets() {
        HashSet<String> set = new HashSet<>();
        int added = 0;
        for (int i = 0; i < 2 * N; i++) {
            added += set.add(text(i % N)) ? 1 : 0;
        }
        @SuppressWarnings("unchecked")
        HashSet<String> copy = (HashSet<String>) set.clone();
        for (int i = 0; i < N; i += 2) {
            copy.remove(text(i));
        }
        int in = 0;
        for (int i = 0; i < N; i++) {
            in += set.contains(text(i)) ? 1 : 0;
            in += copy.contains(text(i)) ? 1000 : 0;
        }
        set.removeIf(s -> s.startsWith("BB"));
        System.out.println("set " + added + " " + in + " " + set.size() + " " + copy.size());
    }

    static void clones() {
        HashMap<String, Integer> map = new HashMap<>();
        for (int i = 0; i < N; i++) {
            map.put(text(i), i);
        }
        @SuppressWarnings("unchecked")
        HashMap<String, Integer> copy = (HashMap<String, Integer>) map.clone();
        for (int i = 0; i < N; i += 2) {
            copy.remove(text(i));
            map.remove(text(i + 1));
        }
        copy.put(text(N), N);
        System.out.println("clone " + sums(map) + " and " + sums(copy) + " found " + found(map, MapSameHash::text, N)
                + " " + found(copy, MapSameHash::text, N + 1));
    }

    static void nulls() {
        // A string whose hash code is 0 shares the null key's bucket.
        String zero = "f5a5a608";
        System.out.println("zero " + zero.hashCode());
        Map<Object, Integer> map = new HashMap<>();
        for (int i = 0; i < 40; i++) {
            map.put(spread(i + 1), i);
        }
        map.put(zero, 100);
        map.put(null, 200);
        map.put("", 300);
        System.out.println("null " + map.get(null) + " " + map.get(zero) + " " + map.get("") + " " + map.get(spread(7))
                + " " + map.containsKey(spread(41)) + " " + sums(map));
        map.put(null, 201);
        System.out.println("null again " + map.get(null) + " " + map.remove(null) + " " + map.get(null) + " "
                + map.containsKey(null) + " " + map.remove(zero) + " " + sums(map));
        map.computeIfAbsent(null, k -> 7);
        map.merge(null, 1, Integer::sum);
        System.out.println("null computed " + map.get(null) + " " + sums(map));
    }

    // A double whose hash code is `hash`; a `high` with its top bit set makes it negative.
    static Double hashed(int high, int hash) {
        return Double.longBitsToDouble((long) high << 32 | ((high ^ hash) & 0xffffffffL));
    }

    // Equal to NaN whatever its payload, and different from the other zero.
    static void doubles() {
        double[] nans = {Double.NaN, Double.longBitsToDouble(0x7ff8000000000001L),
            Double.longBitsToDouble(0xfff8000000000000L), Double.longBitsToDouble(0x7ff0000000000123L)};
        Map<Double, Integer> map = new HashMap<>(64);
        for (int i = 1; i <= 30; i++) {
            map.put(hashed(i, Double.hashCode(Double.NaN)), i);
            map.put(hashed(Integer.MIN_VALUE + i, Double.hashCode(Double.NaN)), -i);
        }
        for (int i = 0; i < nans.length; i++) {
            map.put(nans[i], 1000 + i);
        }
        System.out.print("nan " + map.size());
        for (double nan : nans) {
            System.out.print(" " + map.get(nan));
        }
        System.out.println(" " + map.remove(nans[2]) + " " + map.containsKey(nans[0]) + " " + map.size());

        map.clear();
        for (int i = 1; i <= 30; i++) {
            map.put(hashed(i, 0), i);
            map.put(hashed(Integer.MIN_VALUE + i, 0), -i);
            map.put(hashed(i, Integer.MIN_VALUE), 100 + i);
        }
        System.out.print("zeros " + map.get(0.0) + " " + map.get(-0.0));
        map.put(0.0, 500);
        System.out.print(" " + map.get(-0.0));
        map.put(-0.0, 600);
        System.out.print(" " + map.get(0.0) + " " + map.get(-0.0) + " " + map.size());
        System.out.println(" " + map.remove(0.0) + " " + map.get(-0.0) + " " + map.get(0.0) + " " + sums(map));
    }

    // One hash code, equal high halves, and low halves on both sides of zero.
    static void signedUuids() {
        Map<UUID, Integer> map = new HashMap<>(64);
        for (int i = -40; i <= 40; i++) {
            map.put(new UUID(7, (long) i << 32 | (i & 0xffffffffL)), i);
        }
        int found = 0;
        for (int i = -40; i <= 40; i++) {
            UUID key = new UUID(7, (long) i << 32 | (i & 0xffffffffL));
            found += map.get(key) == i ? 1 : 0;
            if (i % 3 == 0) {
                map.remove(key);
            }
        }
        System.out.println("uuids " + new UUID(7, 0).hashCode() + " " + new UUID(7, -1).hashCode() + " found " + found
                + " " + sums(map));
    }

    public static void main(String[] args) {
        doubles();
        signedUuids();
        exercise("strings", new HashMap<>(), MapSameHash::text);
        exercise("linked strings", new LinkedHashMap<>(), MapSameHash::text);
        exercise("accessed strings", new LinkedHashMap<>(16, 0.75f, true), MapSameHash::text);
        exercise("longs", new HashMap<>(), MapSameHash::longKey);
        exercise("doubles", new HashMap<>(), MapSameHash::doubleKey);
        exercise("uuids", new HashMap<>(), MapSameHash::uuidKey);
        exercise("plain", new HashMap<>(), Plain::new);
        exercise("ordered", new HashMap<>(), Ordered::new);
        exercise("tied", new HashMap<>(), Tied::new);
        exercise("spread", new HashMap<>(), MapSameHash::spread);
        exercise("mixed", new HashMap<>(), MapSameHash::mixed);
        exercise("linked mixed", new LinkedHashMap<>(), MapSameHash::mixed);
        orders();
        sets();
        clones();
        nulls();
    }
}
