import java.util.*;

/**
 * hashCode() or equals() changes the map during a call on it, so that the map gets its first index
 * of a long bucket, loses its last one or is emptied. It prints the calls that answer as on the JVM,
 * or, with PART=differences, those that do not: a read during whose hashCode() the table grows finds
 * the key, and a map whose equals() removes the entry it then matches stays whole.
 */
public class MapHashChanges {
    static final String[] OPS = {"get", "getOrDefault", "containsKey", "remove", "removeMatch", "keyRemove",
        "entryContains", "entryRemove", "replace", "replaceMatch", "computeIfPresent", "compute",
        "computeIfAbsent", "merge", "put", "putIfAbsent", "putLast", "putFirst"};
    static final String[] CHANGES = {"clear", "split", "first", "drop"};

    /** A key with hash code 0, the bucket of every multiple of 64 in a table of 64 or fewer. */
    static final class Query {
        Map<Object, Integer> map;
        String change;
        int hashes;
        boolean armed;

        @Override
        public int hashCode() {
            hashes++;
            if (armed) {
                armed = false;
                change(map, change, this);
            }
            return 0;
        }
    }

    static void change(Map<Object, Integer> map, String change, Object query) {
        switch (change) {
            case "clear" -> {
                map.clear();
                map.put(query, 77);
            }
            case "split" -> {
                for (int i = 1; i <= 24; i++) {
                    map.put(i, i);
                }
            }
            case "first" -> {
                for (int i = 1; i <= 30; i++) {
                    map.put(i * 64, i);
                }
            }
            default -> {
                for (int i = 0; i < 25; i++) {
                    map.remove(i * 64);
                }
            }
        }
    }

    /** The stored key that the first equals() of an armed map removes before it says yes. */
    static final class Stored {
        Map<Object, Integer> map;
        boolean armed;

        @Override
        public int hashCode() {
            return 0;
        }

        @Override
        public boolean equals(Object other) {
            return this == other || other instanceof Alias alias && alias.stored == this && removeAndGrow();
        }

        boolean removeAndGrow() {
            if (armed) {
                armed = false;
                map.remove(this);
                change(map, "first", this);
            }
            return true;
        }
    }

    record Alias(Stored stored) {
        @Override
        public int hashCode() {
            return 0;
        }

        @Override
        public boolean equals(Object other) {
            return other == stored && stored.removeAndGrow();
        }
    }

    static Object run(Map<Object, Integer> map, String op, Object key) {
        return switch (op) {
            case "get" -> map.get(key);
            case "getOrDefault" -> map.getOrDefault(key, -1);
            case "containsKey" -> map.containsKey(key);
            case "remove" -> map.remove(key);
            case "removeMatch" -> map.remove(key, 77);
            case "keyRemove" -> map.keySet().remove(key);
            case "entryContains" -> map.entrySet().contains(new AbstractMap.SimpleEntry<>(key, 77));
            case "entryRemove" -> map.entrySet().remove(new AbstractMap.SimpleEntry<>(key, 77));
            case "replace" -> map.replace(key, 5);
            case "replaceMatch" -> map.replace(key, 77, 5);
            case "computeIfPresent" -> map.computeIfPresent(key, (k, v) -> v + 1);
            case "compute" -> map.compute(key, (k, v) -> v == null ? 1 : v + 1);
            case "computeIfAbsent" -> map.computeIfAbsent(key, k -> 3);
            case "merge" -> map.merge(key, 4, Integer::sum);
            case "put" -> map.put(key, 8);
            case "putIfAbsent" -> map.putIfAbsent(key, 9);
            case "putLast" -> ((LinkedHashMap<Object, Integer>) map).putLast(key, 10);
            default -> ((LinkedHashMap<Object, Integer>) map).putFirst(key, 11);
        };
    }

    static String state(Map<Object, Integer> map, Object key) {
        int walked = 0;
        int sum = 0;
        for (Map.Entry<Object, Integer> entry : map.entrySet()) {
            walked++;
            sum += entry.getValue();
        }
        int found = 0;
        for (int i = 0; i <= 30; i++) {
            found += map.containsKey(i * 64) ? 1 : 0;
            found += i > 0 && map.containsKey(i) ? 1 : 0;
        }
        return "has " + map.containsKey(key) + " size " + map.size() + " walked " + walked + " sum " + sum
                + " found " + found;
    }

    static List<Map<Object, Integer>> maps(String op) {
        List<Map<Object, Integer>> maps = new ArrayList<>();
        if (!op.startsWith("putL") && !op.startsWith("putF")) {
            maps.add(new HashMap<>(64));
        }
        maps.add(new LinkedHashMap<>(64));
        maps.add(new LinkedHashMap<>(64, 0.75f, true));
        return maps;
    }

    static boolean differences;

    static boolean reads(String op) {
        return switch (op) {
            case "get", "getOrDefault", "containsKey", "entryContains", "replace", "replaceMatch",
                    "computeIfPresent" -> true;
            default -> false;
        };
    }

    static boolean removes(String op) {
        return switch (op) {
            case "remove", "removeMatch", "keyRemove", "entryRemove" -> true;
            default -> false;
        };
    }

    static void hashCodes() {
        for (String change : CHANGES) {
            for (String op : OPS) {
                for (Map<Object, Integer> map : maps(op)) {
                    if (differences != (change.equals("split") && reads(op))) {
                        continue;
                    }
                    Query query = new Query();
                    query.map = map;
                    query.change = change;
                    // "first" starts without an index, and the others with one.
                    for (int i = 0; i < (change.equals("first") ? 3 : 25); i++) {
                        map.put(i * 64, i);
                    }
                    map.put(query, 77);
                    query.hashes = 0;
                    query.armed = true;
                    String result;
                    try {
                        result = String.valueOf(run(map, op, query));
                    } catch (RuntimeException e) {
                        result = e.getClass().getSimpleName();
                    }
                    int hashes = query.hashes;
                    System.out.println("hashCode " + change + " " + op + " " + map.getClass().getSimpleName() + ": "
                            + result + " calls " + hashes + " " + state(map, query));
                }
            }
        }
    }

    static void equalsCalls() {
        for (String op : OPS) {
            List<Map<Object, Integer>> maps = maps(op);
            for (Map<Object, Integer> map : maps) {
                // The last map is the access-ordered one, where a use moves the entry.
                boolean differs = removes(op) || op.equals("putLast") || op.equals("putFirst")
                        || map == maps.get(maps.size() - 1) && !op.equals("containsKey")
                                && !op.equals("entryContains");
                if (differences != differs) {
                    continue;
                }
                Stored stored = new Stored();
                stored.map = map;
                map.put(stored, 77);
                map.put(1, 1);
                stored.armed = true;
                String result;
                try {
                    result = String.valueOf(run(map, op, new Alias(stored)));
                } catch (RuntimeException e) {
                    result = e.getClass().getSimpleName();
                }
                System.out.println("equals " + op + " " + map.getClass().getSimpleName() + ": " + result + " "
                        + state(map, stored));
            }
        }
    }

    public static void main(String[] args) {
        differences = "differences".equals(System.getenv("PART"));
        hashCodes();
        equalsCalls();
    }
}
