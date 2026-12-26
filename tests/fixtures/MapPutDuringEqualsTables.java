import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The calls of a {@code ConcurrentHashMap} and a {@code Hashtable} that may add a key, when
 * equals() changes the map while the key is looked for. All keys share a bucket.
 *
 * <p>Where a change takes the node being compared out of the map, or grows the table, the JVM's
 * {@code ConcurrentHashMap} may drop what the call writes or count a mapping it does not list, so
 * only that no key is listed twice is printed for it. The JVM's {@code Hashtable} lists a key twice
 * after a change that adds the key or grows the table, and here no call does, so nothing is printed
 * for a {@code Hashtable} and those changes. With COUNT_BROKEN_TABLES set, the program counts the
 * calls that leave a {@code Hashtable} with a key listed twice or with a wrong size instead.
 */
public class MapPutDuringEqualsTables {
    static Runnable during;
    static boolean everyTime;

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
            Runnable action = during;
            if (action != null) {
                during = null;
                action.run();
                if (everyTime) {
                    during = action;
                }
            }
            return other instanceof Key key && key.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** A key in another bucket. */
    static final class Aside {
        @Override
        public int hashCode() {
            return 1;
        }

        @Override
        public String toString() {
            return "aside";
        }
    }

    static final String[] CALLS = {"put", "putIfAbsent", "merge", "compute", "computeIfAbsent"};

    /** Changes after which the JVM's map stays whole. */
    static final String[] WHOLE = {
        "nothing", "puts another", "removes another", "removes one and puts another", "puts it", "puts its equal",
        "puts it every time", "reads", "reads every time", "replaces one", "computes it if absent", "computes it",
        "merges it", "adds elsewhere", "computes its equal"
    };

    static final String[] OTHERS = {
        "removes the one compared", "clears", "grows", "removes all and puts it", "clears and puts it",
        "grows and puts it", "removes it", "puts the first again", "clears and fills again",
        "removes one and computes it", "clears and computes it"
    };

    static Object call(Map<Object, Integer> map, String call, Key key) {
        return switch (call) {
            case "put" -> map.put(key, 9);
            case "putIfAbsent" -> map.putIfAbsent(key, 9);
            case "merge" -> map.merge(key, 9, (old, added) -> old * 100 + added);
            case "compute" -> map.compute(key, (k, v) -> v == null ? 9 : v * 100 + 9);
            default -> map.computeIfAbsent(key, k -> 9);
        };
    }

    static void change(Map<Object, Integer> map, String change, String target) {
        switch (change) {
            case "puts another" -> map.put(new Key("x"), 2);
            case "removes another" -> map.remove(new Key("c"));
            case "removes one and puts another" -> {
                map.remove(new Key("c"));
                map.put(new Key("y"), 3);
            }
            case "puts it", "puts it every time" -> map.put(new Key(target), 5);
            case "puts its equal" -> map.put(new Key("z"), 5);
            case "reads", "reads every time" -> map.get(new Key("q"));
            case "replaces one" -> map.replace(new Key("a"), 8);
            case "computes it if absent" -> map.computeIfAbsent(new Key(target), k -> 5);
            case "computes it" -> map.compute(new Key(target), (k, v) -> 5);
            case "merges it" -> map.merge(new Key(target), 5, (old, added) -> added);
            case "adds elsewhere" -> map.put(new Aside(), 2);
            case "computes its equal" -> map.computeIfAbsent(new Key("z"), k -> 5);
            case "removes the one compared" -> map.remove(new Key("a"));
            case "clears" -> map.clear();
            case "grows" -> grow(map);
            case "removes all and puts it" -> {
                for (String name : new String[] {"a", "b", "c"}) {
                    map.remove(new Key(name));
                }
                map.put(new Key(target), 5);
            }
            case "clears and puts it" -> {
                map.clear();
                map.put(new Key(target), 5);
            }
            case "grows and puts it" -> {
                grow(map);
                map.put(new Key(target), 5);
            }
            case "removes it" -> map.remove(new Key(target));
            case "puts the first again" -> {
                map.remove(new Key("a"));
                map.put(new Key("a"), 4);
            }
            case "clears and fills again" -> {
                map.clear();
                for (String name : new String[] {"a", "b", "c"}) {
                    map.put(new Key(name), 6);
                }
                map.put(new Key(target), 5);
            }
            case "removes one and computes it" -> {
                map.remove(new Key("a"));
                map.computeIfAbsent(new Key(target), k -> 5);
            }
            case "clears and computes it" -> {
                map.clear();
                map.computeIfAbsent(new Key(target), k -> 5);
            }
            default -> {
            }
        }
    }

    static void grow(Map<Object, Integer> map) {
        for (int i = 0; i < 200; i++) {
            map.put(new Key("m" + i), 0);
        }
        map.keySet().removeIf(k -> k.toString().startsWith("m"));
    }

    static List<String> listed(Map<Object, Integer> map) {
        List<String> mappings = new ArrayList<>();
        map.forEach((k, v) -> mappings.add(k + "=" + v));
        Collections.sort(mappings);
        return mappings;
    }

    static boolean once(Map<Object, Integer> map) {
        Set<String> names = new HashSet<>();
        for (Object key : map.keySet()) {
            if (!names.add(key.toString())) {
                return false;
            }
        }
        return true;
    }

    /** Runs one call on a map of the first {@code held} keys, and returns its result. */
    static String run(Map<Object, Integer> map, String change, int held, String target, String call) {
        String[] names = {"a", "b", "c"};
        for (int i = 0; i < held; i++) {
            map.put(new Key(names[i]), 1);
        }
        everyTime = change.endsWith("every time");
        during = () -> change(map, change, target);
        String result;
        try {
            result = String.valueOf(call(map, call, new Key(target)));
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        during = null;
        return result;
    }

    static void countBrokenTables() {
        int calls = 0;
        int broken = 0;
        List<String> changes = new ArrayList<>(List.of(WHOLE));
        changes.addAll(List.of(OTHERS));
        for (String change : changes) {
            for (int held = 1; held <= 3; held++) {
                for (String target : new String[] {"z", "a"}) {
                    for (String call : CALLS) {
                        Map<Object, Integer> map = new Hashtable<>();
                        run(map, change, held, target, call);
                        calls++;
                        if (!once(map) || listed(map).size() != map.size()) {
                            broken++;
                            System.out.println(change + ", " + held + " held, " + call + " " + target);
                        }
                    }
                }
            }
        }
        System.out.println(broken + " of " + calls + " calls left the table broken");
    }

    public static void main(String[] args) {
        if (System.getenv("COUNT_BROKEN_TABLES") != null) {
            countBrokenTables();
            return;
        }
        for (String change : WHOLE) {
            for (int held : new int[] {1, 3}) {
                // A key the map lacks, and the one put first.
                for (String target : new String[] {"z", "a"}) {
                    for (String call : CALLS) {
                        Map<Object, Integer> map = new ConcurrentHashMap<>();
                        String result = run(map, change, held, target, call);
                        System.out.println(change + ", " + held + " held, " + call + " " + target + " -> " + result
                                + ", size " + map.size() + " " + listed(map));
                    }
                }
            }
        }
        for (String change : OTHERS) {
            boolean once = true;
            for (int capacity : new int[] {16, 128}) {
                for (int held = 1; held <= 3; held++) {
                    for (String target : new String[] {"z", "a"}) {
                        for (String call : CALLS) {
                            Map<Object, Integer> map = new ConcurrentHashMap<>(capacity);
                            run(map, change, held, target, call);
                            once &= once(map);
                        }
                    }
                }
            }
            System.out.println(change + ": no key listed twice " + once);
        }
        for (String change : WHOLE) {
            boolean addsIt = change.contains("puts it") || change.contains("puts its equal")
                    || change.startsWith("computes") || change.startsWith("merges");
            if (!addsIt) {
                table(change);
            }
        }
        for (String change : OTHERS) {
            // A table that grows during the search is one of these too.
            boolean addsIt = !change.equals("removes the one compared") && !change.equals("clears")
                    && !change.equals("removes it");
            if (!addsIt) {
                table(change);
            }
        }
    }

    static void table(String change) {
        for (int held : new int[] {1, 3}) {
            for (String target : new String[] {"z", "a"}) {
                for (String call : CALLS) {
                    Map<Object, Integer> map = new Hashtable<>();
                    String result = run(map, change, held, target, call);
                    System.out.println("table " + change + ", " + held + " held, " + call + " " + target + " -> "
                            + result + ", size " + map.size() + " " + listed(map));
                }
            }
        }
    }
}
