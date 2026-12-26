import java.util.*;
import java.util.function.Supplier;

/**
 * Removal from a hash map when equals() changes the map during the call. The keys share one
 * bucket, and the change is made by the comparison that matches. Where the change takes entries
 * out, only the answer is printed: the JVM then unlinks by a predecessor that may be gone, and
 * what it leaves in the map is another matter than here.
 */
public class MapRemoveDuringEquals {
    static Runnable during;

    static void matched(boolean same) {
        if (same && during != null) {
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

    static HashMap<Key, Value> fresh(String kind) {
        HashMap<Key, Value> map = switch (kind) {
            case "hash" -> new HashMap<>();
            case "linked" -> new LinkedHashMap<>();
            default -> new LinkedHashMap<>(16, 0.75f, true);
        };
        for (String name : new String[] {"a", "b", "c"}) {
            map.put(new Key(name), new Value(name.toUpperCase()));
        }
        return map;
    }

    // What a walk and lookups find, and the size.
    static String state(HashMap<Key, Value> map) {
        StringBuilder out = new StringBuilder();
        map.forEach((k, v) -> out.append(' ').append(k).append('=').append(v));
        out.append(" size ").append(map.size()).append(" has");
        for (String name : new String[] {"a", "b", "c", "x"}) {
            if (map.containsKey(new Key(name))) {
                out.append(' ').append(name);
            }
        }
        return out.toString();
    }

    public static void main(String[] args) {
        String[] changes = {"nothing", "clear", "remove it", "remove first", "remove last", "put", "replace it"};
        String[] calls = {"remove", "remove pair", "remove other value", "keySet", "entrySet", "keySet removeAll",
            "sequenced keySet", "reversed", "reversed keySet", "compute", "merge", "computeIfPresent"};
        for (String kind : new String[] {"hash", "linked", "access"}) {
            for (String call : calls) {
                if (kind.equals("hash") && (call.startsWith("reversed") || call.startsWith("sequenced"))) {
                    continue;
                }
                for (String target : new String[] {"a", "b", "c"}) {
                    for (String change : changes) {
                        // These report the change, which is another matter than the removal.
                        if ((call.startsWith("compute") || call.equals("merge")) && !change.equals("nothing")) {
                            continue;
                        }
                        HashMap<Key, Value> map = fresh(kind);
                        Key key = new Key(target);
                        Value value = new Value(target.toUpperCase());
                        during = () -> {
                            switch (change) {
                                case "clear" -> map.clear();
                                case "remove it" -> map.remove(new Key(target));
                                case "remove first" -> map.remove(new Key("a"));
                                case "remove last" -> map.remove(new Key("c"));
                                case "put" -> map.put(new Key("x"), new Value("X"));
                                case "replace it" -> {
                                    map.remove(new Key(target));
                                    map.put(new Key(target), new Value("new"));
                                }
                                default -> {
                                }
                            }
                        };
                        Supplier<Object> body = () -> switch (call) {
                            case "remove" -> map.remove(key);
                            case "remove pair" -> map.remove(key, value);
                            case "remove other value" -> map.remove(key, new Value("none"));
                            case "keySet" -> map.keySet().remove(key);
                            case "entrySet" -> map.entrySet().remove(Map.entry(key, value));
                            case "keySet removeAll" -> map.keySet().removeAll(List.of(key));
                            case "sequenced keySet" -> ((LinkedHashMap<Key, Value>) map).sequencedKeySet().remove(key);
                            case "reversed" -> ((LinkedHashMap<Key, Value>) map).reversed().remove(key);
                            case "reversed keySet" -> ((LinkedHashMap<Key, Value>) map).reversed().keySet().remove(key);
                            case "compute" -> map.compute(key, (k, v) -> null);
                            case "merge" -> map.merge(key, value, (a, b) -> null);
                            default -> map.computeIfPresent(key, (k, v) -> null);
                        };
                        Object result = body.get();
                        during = null;
                        boolean kept = change.equals("nothing") || change.equals("put");
                        System.out.println(kind + " " + call + " " + target + " " + change + ": " + result
                                + (kept ? " |" + state(map) : ""));
                    }
                }
            }
        }
    }
}
