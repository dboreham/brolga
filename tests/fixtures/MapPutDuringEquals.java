import java.util.*;

/**
 * The calls that add a key, when equals() changes the map while the key is looked for and the JVM's
 * map stays whole: what each returns, and what the map holds afterwards. All keys share a bucket.
 * A call that the change interrupted asks some keys again, so no change here depends on how often
 * equals() runs.
 */
public class MapPutDuringEquals {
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

    static final String[] CALLS = {"put", "putIfAbsent", "computeIfAbsent", "compute", "merge", "putFirst",
        "putLast"};
    static final String[] CHANGES = {"puts it", "puts its equal", "removes one and puts it", "adds elsewhere",
        "removes one", "grows and puts it", "reads", "reads every time"};

    static Object call(HashMap<Object, Integer> map, String call, Key key) {
        return switch (call) {
            case "put" -> map.put(key, 3);
            case "putIfAbsent" -> map.putIfAbsent(key, 3);
            case "computeIfAbsent" -> map.computeIfAbsent(key, k -> 3);
            case "compute" -> map.compute(key, (k, v) -> v == null ? 3 : v + 10);
            case "merge" -> map.merge(key, 3, Integer::sum);
            case "putFirst" -> ((LinkedHashMap<Object, Integer>) map).putFirst(key, 3);
            default -> ((LinkedHashMap<Object, Integer>) map).putLast(key, 3);
        };
    }

    public static void main(String[] args) {
        Key a = new Key("a");
        Key b = new Key("b");
        Key c = new Key("c");
        String[] kinds = {"hash", "linked", "access"};
        for (String change : CHANGES) {
            for (String call : CALLS) {
                for (int kind = 0; kind < 3; kind++) {
                    if (kind == 0 && (call.equals("putFirst") || call.equals("putLast"))) {
                        continue;
                    }
                    // The JVM's plain map breaks in these three.
                    if (kind == 0 && change.equals("removes one")
                            && (call.equals("computeIfAbsent") || call.equals("compute") || call.equals("merge"))) {
                        continue;
                    }
                    // putFirst() orders what equals() adds or moves differently here, on purpose
                    // (LinkedHashMapMovesDifferences).
                    if (call.equals("putFirst") && (change.equals("adds elsewhere")
                            || kind == 2 && change.startsWith("reads"))) {
                        continue;
                    }
                    HashMap<Object, Integer> map =
                            kind == 0 ? new HashMap<>() : new LinkedHashMap<>(16, .75f, kind == 2);
                    map.put(a, 1);
                    map.put(c, 4);
                    everyTime = change.endsWith("every time");
                    during = () -> {
                        switch (change) {
                            case "puts it" -> map.put(b, 2);
                            case "puts its equal" -> map.put(new Key("b"), 2);
                            case "removes one and puts it" -> {
                                map.remove(a);
                                map.put(b, 2);
                            }
                            case "adds elsewhere" -> map.put(new Aside(), 8);
                            case "removes one" -> map.remove(a);
                            case "grows and puts it" -> {
                                for (int i = 100; i < 140; i++) {
                                    map.put(i, 0);
                                }
                                for (int i = 100; i < 140; i++) {
                                    map.remove(i);
                                }
                                map.put(b, 2);
                            }
                            default -> map.get(a);
                        }
                    };
                    Object result = call(map, call, b);
                    during = null;
                    System.out.println(change + ", " + call + ", " + kinds[kind] + ": " + result + " size "
                            + map.size() + " " + map);
                }
            }
        }
    }
}
