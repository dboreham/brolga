import java.util.*;

/**
 * Where the calls that add a key part from OpenJDK 25 on purpose. equals() empties or refills the
 * map while the key is looked for, and the map still ends with each key once, as many mappings as
 * its size, and every one of them found. An equals() that rebuilds the map on every call makes the
 * call give up. All keys share a bucket.
 */
public class MapPutDuringEqualsDifferences {
    /** What equals() does on its next calls, one action for each. */
    static final Deque<Runnable> during = new ArrayDeque<>();
    static Runnable everyTime;
    static boolean running;

    static final class Key {
        final String name;

        Key(String name) {
            this.name = name;
        }

        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public boolean equals(Object other) {
            if (!running) {
                Runnable action = everyTime != null ? everyTime : during.poll();
                if (action != null) {
                    running = true;
                    action.run();
                    running = false;
                }
            }
            return other instanceof Key key && key.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final Key a = new Key("a");
    static final Key b = new Key("b");
    static final Key c = new Key("c");

    static final String[] CALLS = {"put", "putIfAbsent", "computeIfAbsent", "compute", "merge", "putFirst",
        "putLast"};
    static final String[] CHANGES = {"clear and put it", "clear", "clear and refill", "remove one",
        "clear and put its equal", "put its equal during the second search", "clear and refill every time",
        "compute its equal in front", "swap the last for its equal"};

    static void arrange(HashMap<Key, Integer> map, String change) {
        Runnable putIt = () -> {
            map.clear();
            map.put(b, 2);
        };
        Runnable refill = () -> {
            map.clear();
            map.put(a, 1);
            map.put(b, 2);
        };
        switch (change) {
            case "clear and put it" -> during.add(putIt);
            case "clear" -> during.add(map::clear);
            case "clear and refill" -> during.add(refill);
            case "remove one" -> during.add(() -> map.remove(a));
            case "clear and put its equal" -> during.add(() -> {
                map.clear();
                map.put(new Key("b"), 7);
            });
            case "put its equal during the second search" -> {
                during.add(() -> {
                    map.clear();
                    map.put(c, 4);
                });
                // The first search goes on to the entry it had ahead of it.
                during.add(() -> { });
                during.add(() -> {
                    map.clear();
                    map.put(new Key("b"), 7);
                });
            }
            // compute-style insertions go to the head of the bucket, behind the search.
            case "compute its equal in front" -> during.add(() -> map.computeIfAbsent(new Key("b"), k -> 7));
            case "swap the last for its equal" -> {
                during.add(() -> { });
                // The search is on the last entry, so it never reaches the one added here.
                during.add(() -> {
                    map.remove(c);
                    map.put(new Key("b"), 7);
                });
            }
            default -> everyTime = () -> {
                map.clear();
                map.put(a, 1);
                map.put(c, 4);
            };
        }
    }

    static Object call(HashMap<Key, Integer> map, String call, Key key) {
        try {
            return apply(map, call, key);
        } catch (ConcurrentModificationException e) {
            return "gave up";
        }
    }

    static Object apply(HashMap<Key, Integer> map, String call, Key key) {
        return switch (call) {
            case "put" -> map.put(key, 3);
            case "putIfAbsent" -> map.putIfAbsent(key, 3);
            case "computeIfAbsent" -> map.computeIfAbsent(key, k -> 3);
            case "compute" -> map.compute(key, (k, v) -> v == null ? 3 : v + 10);
            case "merge" -> map.merge(key, 3, Integer::sum);
            case "putFirst" -> ((LinkedHashMap<Key, Integer>) map).putFirst(key, 3);
            default -> ((LinkedHashMap<Key, Integer>) map).putLast(key, 3);
        };
    }

    /** The size is the number of mappings, no key is listed twice, and one removal takes each. */
    static boolean whole(HashMap<Key, Integer> map) {
        List<Key> keys = new ArrayList<>();
        map.forEach((k, v) -> keys.add(k));
        Set<String> names = new HashSet<>();
        for (Key key : keys) {
            names.add(key.name);
        }
        boolean ok = keys.size() == map.size() && names.size() == keys.size();
        for (Key key : keys) {
            ok &= map.remove(new Key(key.name)) != null && !map.containsKey(key);
        }
        return ok && map.isEmpty() && !map.entrySet().iterator().hasNext();
    }

    static HashMap<Key, Integer> fresh(int kind) {
        HashMap<Key, Integer> map = kind == 0 ? new HashMap<>() : new LinkedHashMap<>(16, .75f, kind == 2);
        map.put(a, 1);
        map.put(c, 4);
        return map;
    }

    static void reset() {
        during.clear();
        everyTime = null;
    }

    public static void main(String[] args) {
        int calls = 0;
        int broken = 0;
        for (String change : CHANGES) {
            for (String call : CALLS) {
                for (int kind = 0; kind < 3; kind++) {
                    if (kind == 0 && (call.equals("putFirst") || call.equals("putLast"))) {
                        continue;
                    }
                    HashMap<Key, Integer> map = fresh(kind);
                    arrange(map, change);
                    call(map, call, b);
                    reset();
                    calls++;
                    if (!whole(map)) {
                        broken++;
                        System.out.println("broken: " + change + ", " + call + " " + kind);
                    }
                }
            }
        }
        System.out.println(broken + " of " + calls + " calls left the map broken");

        for (String change : CHANGES) {
            for (String call : CALLS) {
                HashMap<Key, Integer> map = fresh(1);
                arrange(map, change);
                Object result = call(map, call, b);
                reset();
                System.out.println(change + ", " + call + ": " + result + " " + map);
            }
        }

        LinkedHashSet<Key> set = new LinkedHashSet<>(List.of(a));
        during.add(() -> {
            set.clear();
            set.add(b);
        });
        boolean added = set.add(b);
        reset();
        System.out.println("set add: " + added + " " + set.size() + " " + set);
    }
}
