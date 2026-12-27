import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;

/**
 * Random operation sequences on a WeakHashMap whose keys all stay held. Run it on a JVM and as a
 * compiled program and compare the output. It also checks each step against a HashMap, and prints
 * nothing that depends on the iteration order.
 */
public class WeakHashMapRandom {
    static final class Key {
        final int number;
        final int hash;

        Key(int number, int hash) {
            this.number = number;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && key.number == number;
        }

        @Override
        public String toString() {
            return "k" + number;
        }
    }

    static final Key[] KEYS = new Key[97];
    static long digest;
    static int mismatches;

    static void mix(Object result) {
        digest = digest * 1_000_003 + String.valueOf(result).hashCode();
    }

    static void same(Object weak, Object plain) {
        if (weak == null ? plain != null : !weak.equals(plain)) {
            mismatches++;
        }
        mix(weak);
    }

    static void sequence(int seed) {
        Random random = new Random(seed);
        int range = 1 + random.nextInt(KEYS.length);
        WeakHashMap<Key, Integer> weak = random.nextBoolean() ? new WeakHashMap<>()
                : new WeakHashMap<>(random.nextInt(5), 0.3f + random.nextFloat() * 3);
        Map<Key, Integer> plain = new HashMap<>();
        int steps = 20 + random.nextInt(200);
        for (int step = 0; step < steps; step++) {
            Key key = random.nextInt(20) == 0 ? null : KEYS[random.nextInt(range)];
            if (key != null && random.nextBoolean()) {
                key = new Key(key.number, key.hash);
                key = KEYS[key.number];
            }
            Integer value = random.nextInt(8) == 0 ? null : random.nextInt(50);
            int operation = random.nextInt(24);
            switch (operation) {
                case 0, 1, 2, 3 -> same(weak.put(key, value), plain.put(key, value));
                case 4 -> same(weak.get(key), plain.get(key));
                case 5 -> same(weak.remove(key), plain.remove(key));
                case 6 -> same(weak.containsKey(key), plain.containsKey(key));
                case 7 -> same(weak.containsValue(value), plain.containsValue(value));
                case 8 -> {
                    if (random.nextInt(10) == 0) {
                        weak.clear();
                        plain.clear();
                    }
                    same(weak.isEmpty(), plain.isEmpty());
                }
                case 9 -> same(weak.keySet().remove(key), plain.keySet().remove(key));
                case 10 -> {
                    var entry = new java.util.AbstractMap.SimpleEntry<>(key, value);
                    same(weak.entrySet().contains(entry), plain.entrySet().contains(entry));
                    same(weak.entrySet().remove(entry), plain.entrySet().remove(entry));
                }
                case 11 -> {
                    int divisor = 2 + random.nextInt(5);
                    for (Iterator<Map.Entry<Key, Integer>> it = weak.entrySet().iterator(); it.hasNext();) {
                        var entry = it.next();
                        Key k = entry.getKey();
                        if (k != null && k.number % divisor == 0) {
                            it.remove();
                        } else if (k != null && k.number % divisor == 1) {
                            entry.setValue(k.number);
                        }
                    }
                    plain.keySet().removeIf(k -> k != null && k.number % divisor == 0);
                    plain.entrySet().forEach(e -> {
                        if (e.getKey() != null && e.getKey().number % divisor == 1) {
                            e.setValue(e.getKey().number);
                        }
                    });
                }
                case 12 -> same(weak.merge(key, step, (a, b) -> a % 3 == 0 ? null : a + b),
                        plain.merge(key, step, (a, b) -> a % 3 == 0 ? null : a + b));
                case 13 -> same(weak.compute(key, (k, v) -> value), plain.compute(key, (k, v) -> value));
                case 14 -> same(weak.computeIfAbsent(key, k -> value), plain.computeIfAbsent(key, k -> value));
                case 15 -> same(weak.putIfAbsent(key, value), plain.putIfAbsent(key, value));
                case 16 -> {
                    Map<Key, Integer> more = new HashMap<>();
                    for (int i = random.nextInt(30); i > 0; i--) {
                        more.put(KEYS[random.nextInt(range)], i);
                    }
                    weak.putAll(more);
                    plain.putAll(more);
                }
                case 17 -> {
                    weak.replaceAll((k, v) -> v == null ? 1 : v + 1);
                    plain.replaceAll((k, v) -> v == null ? 1 : v + 1);
                }
                case 18 -> {
                    List<Key> some = new ArrayList<>();
                    for (int i = random.nextInt(range); i > 0; i--) {
                        some.add(KEYS[random.nextInt(range)]);
                    }
                    if (random.nextInt(4) == 0) {
                        same(weak.keySet().retainAll(some), plain.keySet().retainAll(some));
                    } else {
                        same(weak.keySet().removeAll(some), plain.keySet().removeAll(some));
                    }
                }
                case 19 -> {
                    int low = random.nextInt(50);
                    same(weak.values().removeIf(v -> v != null && v == low),
                            plain.values().removeIf(v -> v != null && v == low));
                }
                case 20 -> {
                    same(weak.equals(plain), true);
                    same(plain.equals(weak), true);
                    same(weak.hashCode(), plain.hashCode());
                }
                case 21 -> {
                    same(weak.keySet().stream().mapToInt(k -> k == null ? 1000 : k.number).sum(),
                            plain.keySet().stream().mapToInt(k -> k == null ? 1000 : k.number).sum());
                    same(weak.values().stream().mapToInt(v -> v == null ? -1 : v).sum(),
                            plain.values().stream().mapToInt(v -> v == null ? -1 : v).sum());
                }
                case 22 -> same(weak.getOrDefault(key, -5), plain.getOrDefault(key, -5));
                default -> same(weak.size(), plain.size());
            }
            same(weak.size(), plain.size());
        }
        same(weak.equals(plain), true);
    }

    public static void main(String[] args) {
        for (int i = 0; i < KEYS.length; i++) {
            // Few distinct hashes, multiples of a large power of two among them.
            KEYS[i] = new Key(i, i % 3 == 0 ? i % 7 : i << (i % 3 == 1 ? 20 : 0));
        }
        for (int seed = 0; seed < 4000; seed++) {
            sequence(seed);
            if (seed % 500 == 499) {
                System.out.println("after " + (seed + 1) + " digest " + digest + " mismatches " + mismatches);
            }
        }
    }
}
