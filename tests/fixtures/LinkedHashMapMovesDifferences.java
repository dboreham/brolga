import java.util.*;

/**
 * Where calls that move an entry part from OpenJDK 25 on purpose. An entry that equals() takes out
 * of the map during the call is not linked back into the order, so the size, a walk either way and
 * the lookups agree. What equals() adds during putFirst goes to the end, as at any other time. A
 * get() whose hashCode() grows the table searches the grown one.
 */
public class LinkedHashMapMovesDifferences {
    static Runnable during;
    static int skip;

    static void matched(boolean same) {
        if (same && during != null) {
            if (skip > 0) {
                skip--;
                return;
            }
            Runnable action = during;
            during = null;
            action.run();
        }
    }

    record Key(String name) {
        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public boolean equals(Object other) {
            boolean same = other instanceof Key key && key.name.equals(name);
            matched(same);
            return same;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    record Value(String name) {
        @Override
        public boolean equals(Object other) {
            boolean same = other instanceof Value value && value.name.equals(name);
            matched(same);
            return same;
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final String[] CALLS = {"get", "getOrDefault", "put", "putIfAbsent", "computeIfAbsent",
        "computeIfPresent", "compute", "merge", "replace", "replace pair", "putFirst", "putLast", "putAll"};
    static final String[] CHANGES = {"clear", "remove it", "replace it", "clear and put"};

    static LinkedHashMap<Key, Value> fresh(boolean access) {
        LinkedHashMap<Key, Value> map = new LinkedHashMap<>(16, 0.75f, access);
        for (String name : new String[] {"a", "b", "c"}) {
            map.put(new Key(name), new Value(name.toUpperCase()));
        }
        return map;
    }

    static Runnable change(LinkedHashMap<Key, Value> map, String change, String target) {
        return () -> {
            switch (change) {
                case "clear" -> map.clear();
                case "remove it" -> map.remove(new Key(target));
                case "replace it" -> {
                    map.remove(new Key(target));
                    map.put(new Key(target), new Value("again"));
                }
                default -> {
                    map.clear();
                    map.put(new Key("x"), new Value("X"));
                }
            }
        };
    }

    static Object call(LinkedHashMap<Key, Value> map, String call, String target) {
        Key key = new Key(target);
        Value value = new Value("new");
        return switch (call) {
            case "get" -> map.get(key);
            case "getOrDefault" -> map.getOrDefault(key, value);
            case "put" -> map.put(key, value);
            case "putIfAbsent" -> map.putIfAbsent(key, value);
            case "computeIfAbsent" -> map.computeIfAbsent(key, k -> value);
            case "computeIfPresent" -> map.computeIfPresent(key, (k, v) -> value);
            case "compute" -> map.compute(key, (k, v) -> value);
            case "merge" -> map.merge(key, value, (a, b) -> b);
            case "replace" -> map.replace(key, value);
            case "replace pair" -> map.replace(key, new Value(target.toUpperCase()), value);
            case "putFirst" -> map.putFirst(key, value);
            case "putLast" -> map.putLast(key, value);
            default -> {
                map.putAll(Map.of(key, value));
                yield "done";
            }
        };
    }

    static List<String> walk(Map<Key, Value> map) {
        List<String> out = new ArrayList<>();
        map.forEach((k, v) -> out.add(k + "=" + v));
        return out;
    }

    static boolean whole(LinkedHashMap<Key, Value> map) {
        List<String> forward = walk(map);
        List<String> backward = walk(map.reversed());
        Collections.reverse(backward);
        int found = 0;
        for (String name : new String[] {"a", "b", "c", "x"}) {
            if (map.containsKey(new Key(name))) {
                found++;
            }
        }
        return forward.equals(backward) && map.size() == forward.size() && found == forward.size();
    }

    static void sweep() {
        int calls = 0;
        int broken = 0;
        for (boolean access : new boolean[] {true, false}) {
            for (String call : CALLS) {
                if (!access && !call.equals("putFirst") && !call.equals("putLast")) {
                    continue;
                }
                for (String target : new String[] {"a", "b", "c"}) {
                    for (String change : CHANGES) {
                        // The second match is a value's, where the call compares one.
                        for (int later = 0; later < (call.equals("replace pair") ? 2 : 1); later++) {
                            LinkedHashMap<Key, Value> map = fresh(access);
                            skip = later;
                            during = change(map, change, target);
                            call(map, call, target);
                            during = null;
                            calls++;
                            if (!whole(map)) {
                                broken++;
                                System.out.println("broken: " + access + " " + call + " " + target + " " + change);
                            }
                        }
                    }
                }
            }
        }
        System.out.println(broken + " of " + calls + " calls left the map broken");
    }

    static void show(String call, String change, boolean access) {
        LinkedHashMap<Key, Value> map = fresh(access);
        skip = 0;
        during = change(map, change, "b");
        Object result = call(map, call, "b");
        during = null;
        System.out.println(call + ", " + change + ": " + result + " size " + map.size() + " " + walk(map)
                + " backward " + walk(map.reversed()));
    }

    public static void main(String[] args) {
        sweep();
        show("get", "clear", true);
        show("get", "remove it", true);
        show("put", "replace it", true);
        show("compute", "remove it", true);
        show("putFirst", "remove it", false);
        show("putLast", "clear and put", false);

        LinkedHashSet<Key> set = new LinkedHashSet<>(List.of(new Key("a"), new Key("b")));
        skip = 0;
        during = () -> set.remove(new Key("b"));
        set.addLast(new Key("b"));
        System.out.println("set addLast, remove it: " + set.size() + " " + set + " " + set.reversed());

        LinkedHashMap<Key, Value> front = fresh(false);
        skip = 0;
        during = () -> front.put(new Key("x"), new Value("X"));
        Value previous = front.putFirst(new Key("b"), new Value("new"));
        System.out.println("putFirst, put: " + previous + " " + walk(front));

        LinkedHashMap<Growing, String> growing = new LinkedHashMap<>(16, 0.75f, true);
        Growing sought = new Growing(1, null);
        growing.put(sought, "found");
        Runnable grow = () -> {
            for (int i = 100; i < 140; i++) {
                growing.put(new Growing(i, null), "m");
            }
        };
        System.out.println("get, hashCode grows: " + growing.get(new Growing(1, grow)));
    }

    // A key whose hashCode() runs an action once.
    static final class Growing {
        final int id;
        private Runnable action;

        Growing(int id, Runnable action) {
            this.id = id;
            this.action = action;
        }

        @Override
        public int hashCode() {
            Runnable run = action;
            action = null;
            if (run != null) {
                run.run();
            }
            return id;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Growing key && key.id == id;
        }
    }
}
