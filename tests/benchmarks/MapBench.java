import java.util.*;

/**
 * One map or set operation repeated over 100,000 random keys. The argument is the mode: put,
 * putString, smallMaps, get, computeIfAbsent, merge, iterate, forEach, linkedForEach, remove, copy,
 * hashSet, lru, treeGet, treeView, immutable or enumMap. Prints a checksum only, so builds can be
 * compared with hyperfine.
 */
public class MapBench {
    enum Color { RED, GREEN, BLUE, BLACK, WHITE }

    public static void main(String[] args) {
        String mode = args[0];
        int n = 100_000;
        Integer[] keys = new Integer[n];
        String[] names = new String[n];
        var random = new Random(1);
        for (int i = 0; i < n; i++) {
            keys[i] = random.nextInt(1 << 24);
            names[i] = "k" + keys[i];
        }
        var full = new HashMap<Integer, Integer>();
        for (int i = 0; i < n; i++) {
            full.put(keys[i], i);
        }
        var linked = new LinkedHashMap<Integer, Integer>(full);
        long sum = 0;
        switch (mode) {
            case "put" -> {
                for (int r = 0; r < 60; r++) {
                    var m = new HashMap<Integer, Integer>();
                    for (int i = 0; i < n; i++) {
                        m.put(keys[i], i);
                    }
                    sum += m.size();
                }
            }
            case "putString" -> {
                for (int r = 0; r < 40; r++) {
                    var m = new HashMap<String, Integer>();
                    for (int i = 0; i < n; i++) {
                        m.put(names[i], i);
                    }
                    for (int i = 0; i < n; i++) {
                        sum += m.get(names[i]);
                    }
                }
            }
            case "smallMaps" -> {
                for (int r = 0; r < 3_000_000; r++) {
                    var m = new HashMap<Integer, Integer>();
                    m.put(keys[r % n], 1);
                    m.put(keys[(r + 1) % n], 2);
                    sum += m.size() + m.get(keys[r % n]);
                }
            }
            case "get" -> {
                for (int r = 0; r < 200; r++) {
                    for (int i = 0; i < n; i++) {
                        sum += full.get(keys[i]);
                    }
                }
            }
            case "computeIfAbsent" -> {
                for (int r = 0; r < 40; r++) {
                    var m = new HashMap<Integer, Integer>();
                    for (int i = 0; i < n; i++) {
                        sum += m.computeIfAbsent(keys[i] & 0xffff, k -> k + 1);
                    }
                }
            }
            case "merge" -> {
                for (int r = 0; r < 60; r++) {
                    var m = new HashMap<Integer, Integer>();
                    for (int i = 0; i < n; i++) {
                        m.merge(keys[i] & 0x3ff, 1, Integer::sum);
                    }
                    sum += m.size();
                }
            }
            case "iterate" -> {
                for (int r = 0; r < 100; r++) {
                    for (var e : full.entrySet()) {
                        sum += e.getKey() + e.getValue();
                    }
                    for (int k : full.keySet()) {
                        sum += k;
                    }
                }
            }
            case "forEach" -> {
                long[] total = {0};
                for (int r = 0; r < 100; r++) {
                    full.forEach((k, v) -> total[0] += k + v);
                    full.values().forEach(v -> total[0] += v);
                }
                sum = total[0];
            }
            case "linkedForEach" -> {
                long[] total = {0};
                for (int r = 0; r < 100; r++) {
                    linked.forEach((k, v) -> total[0] += k + v);
                    linked.keySet().forEach(k -> total[0] += k);
                }
                sum = total[0];
            }
            case "remove" -> {
                for (int r = 0; r < 40; r++) {
                    var m = new HashMap<Integer, Integer>(full);
                    for (int i = 0; i < n; i += 2) {
                        m.remove(keys[i]);
                    }
                    var it = m.keySet().iterator();
                    while (it.hasNext()) {
                        if ((it.next() & 1) == 0) {
                            it.remove();
                        }
                    }
                    sum += m.size();
                }
            }
            case "copy" -> {
                for (int r = 0; r < 100; r++) {
                    sum += new HashMap<>(full).size() + ((HashMap<?, ?>) full.clone()).size();
                }
            }
            case "hashSet" -> {
                for (int r = 0; r < 40; r++) {
                    var s = new HashSet<Integer>();
                    for (int i = 0; i < n; i++) {
                        s.add(keys[i]);
                    }
                    for (int i = 0; i < n; i++) {
                        sum += s.contains(keys[i] + 1) ? 1 : 0;
                    }
                }
            }
            case "lru" -> {
                var m = new LinkedHashMap<Integer, Integer>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<Integer, Integer> e) {
                        return size() > 1000;
                    }
                };
                for (int i = 0; i < 20_000_000; i++) {
                    int k = keys[i % n] & 0x7ff;
                    var v = m.get(k);
                    if (v == null) {
                        m.put(k, i);
                    } else {
                        sum += v;
                    }
                }
            }
            case "treeGet" -> {
                var m = new TreeMap<>(full);
                for (int r = 0; r < 10; r++) {
                    for (int i = 0; i < n; i++) {
                        sum += m.get(keys[i]);
                    }
                }
            }
            case "treeView" -> {
                var m = new TreeMap<>(full).subMap(1 << 20, true, 1 << 23, false);
                for (int r = 0; r < 10; r++) {
                    for (int i = 0; i < n; i++) {
                        var k = m.floorKey(keys[i]);
                        sum += k == null ? 0 : k;
                        sum += m.containsKey(keys[i]) ? 1 : 0;
                    }
                }
            }
            case "immutable" -> {
                for (int r = 0; r < 1_000_000; r++) {
                    var s = Set.of(keys[r % n], keys[r % n] + 1, keys[r % n] + 2);
                    var m = Map.of(1, r, 2, r + 1, 3, r + 2);
                    sum += (s.contains(keys[r % n]) ? 1 : 0) + m.get(2) + List.of(1, 2, 3).toArray().length;
                    for (var e : m.entrySet()) {
                        sum += e.getValue();
                    }
                }
            }
            case "enumMap" -> {
                var m = new EnumMap<Color, Integer>(Color.class);
                for (var c : Color.values()) {
                    m.put(c, c.ordinal());
                }
                for (int r = 0; r < 3_000_000; r++) {
                    for (var e : m.entrySet()) {
                        sum += e.getValue();
                    }
                }
            }
            default -> throw new IllegalArgumentException(mode);
        }
        System.out.println(sum);
    }
}
