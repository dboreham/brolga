import java.util.*;

/**
 * Calls that move an entry to an end of a LinkedHashMap, while equals(), hashCode() or the
 * function changes the map. Every answer is printed. What the map then holds is printed where the
 * entry the call found is still in it, or was never found: the JVM leaves its map broken where
 * that entry was taken out. During a call that puts first, the JVM also sends to the front what
 * the change adds or reads, so the order after those is not printed either.
 */
public class LinkedHashMapMoves {
    static Runnable during;
    static int skip;
    // Which user method makes the change: "key", "value", "hash" or "function".
    static String from;

    static void run(String who) {
        if (during == null || !who.equals(from)) {
            return;
        }
        if (skip > 0) {
            skip--;
            return;
        }
        Runnable action = during;
        during = null;
        action.run();
    }

    record Key(String name) {
        @Override
        public int hashCode() {
            run("hash");
            return name.startsWith("m") ? name.hashCode() : 7;
        }

        @Override
        public boolean equals(Object other) {
            run("key");
            return other instanceof Key key && key.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    record Value(String name) {
        @Override
        public boolean equals(Object other) {
            run("value");
            return other instanceof Value value && value.name.equals(name);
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

    static String state(LinkedHashMap<Key, Value> map) {
        StringBuilder out = new StringBuilder("size " + map.size() + " walk");
        map.forEach((k, v) -> out.append(' ').append(k).append('=').append(v));
        out.append(" back");
        map.reversed().forEach((k, v) -> out.append(' ').append(k));
        out.append(" has");
        for (String name : new String[] {"a", "b", "c", "x", "z"}) {
            if (map.containsKey(new Key(name))) {
                out.append(' ').append(name);
            }
        }
        return out.toString();
    }

    // Whether the JVM's map is whole afterwards, and this one is to match it.
    static boolean keeps(String call, String source, String target, String change) {
        boolean putsFirst = call.equals("putFirst") || call.equals("reversed putLast");
        if (putsFirst && (change.equals("put") || change.equals("move first"))) {
            return false;
        }
        return switch (source) {
            // The function's own change is reported instead of being acted on.
            case "function" -> true;
            // The search comes after the change.
            case "hash" -> !(putsFirst && change.equals("clear and put"));
            default -> switch (change) {
                case "nothing" -> true;
                // A remapping to null removes the entry, and the JVM then calls equals() again.
                case "clear", "remove it", "replace it", "clear and put" -> false;
                case "remove first" -> !target.equals("a") && !call.endsWith("null");
                case "remove last" -> !target.equals("c") && !call.endsWith("null");
                default -> !call.endsWith("null");
            };
        };
    }

    static Object call(LinkedHashMap<Key, Value> map, String call, Key key, Value value, Value old) {
        return switch (call) {
            case "get" -> map.get(key);
            case "getOrDefault" -> map.getOrDefault(key, value);
            case "put" -> map.put(key, value);
            case "putIfAbsent" -> map.putIfAbsent(key, value);
            case "computeIfAbsent" -> map.computeIfAbsent(key, k -> {
                run("function");
                return value;
            });
            case "computeIfPresent" -> map.computeIfPresent(key, (k, v) -> {
                run("function");
                return value;
            });
            case "compute" -> map.compute(key, (k, v) -> {
                run("function");
                return value;
            });
            case "compute null" -> map.compute(key, (k, v) -> {
                run("function");
                return null;
            });
            case "merge" -> map.merge(key, value, (a, b) -> {
                run("function");
                return b;
            });
            case "merge null" -> map.merge(key, value, (a, b) -> {
                run("function");
                return null;
            });
            case "replace" -> map.replace(key, value);
            case "replace pair" -> map.replace(key, old, value);
            case "replace pair refused" -> map.replace(key, new Value("none"), value);
            case "putFirst" -> map.putFirst(key, value);
            case "putLast" -> map.putLast(key, value);
            case "reversed get" -> map.reversed().get(key);
            case "reversed put" -> map.reversed().put(key, value);
            case "reversed putFirst" -> map.reversed().putFirst(key, value);
            case "reversed putLast" -> map.reversed().putLast(key, value);
            default -> {
                map.putAll(Map.of(key, value));
                yield "done";
            }
        };
    }

    static void one(boolean access, String call, String source, String target, String change, int later) {
        LinkedHashMap<Key, Value> map = new LinkedHashMap<>(16, 0.75f, access);
        for (String name : new String[] {"a", "b", "c"}) {
            map.put(new Key(name), new Value(name.toUpperCase()));
        }
        Key key = new Key(target);
        Value value = new Value("new");
        Value old = new Value(target.toUpperCase());
        from = source;
        skip = later;
        during = () -> {
            switch (change) {
                case "clear" -> map.clear();
                case "remove it" -> map.remove(new Key(target));
                case "remove first" -> map.remove(new Key("a"));
                case "remove last" -> map.remove(new Key("c"));
                case "replace it" -> {
                    map.remove(new Key(target));
                    map.put(new Key(target), new Value("again"));
                }
                case "put" -> map.put(new Key("x"), new Value("X"));
                case "grow" -> {
                    for (int i = 0; i < 40; i++) {
                        map.put(new Key("m" + i), new Value("m"));
                    }
                    map.keySet().removeIf(k -> k.name.startsWith("m"));
                }
                case "move it" -> map.get(new Key(target));
                case "move first" -> map.get(new Key("a"));
                case "clear and put" -> {
                    map.clear();
                    map.put(new Key("x"), new Value("X"));
                    map.put(new Key("z"), new Value("Z"));
                }
                default -> {
                }
            }
        };
        String result;
        try {
            result = String.valueOf(call(map, call, key, value, old));
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        during = null;
        // hashCode() that grows the table: the JVM's search misses what is there.
        if (source.equals("hash") && change.equals("grow")) {
            return;
        }
        System.out.println((access ? "access " : "insertion ") + call + " " + source + " " + target + " " + change
                + " " + later + ": " + result
                + (keeps(call, source, target, change) ? " | " + state(map) : ""));
    }

    // What removeEldestEntry is offered: nothing where the key was there, whatever equals() did.
    static void eldest() {
        for (String call : new String[] {"put", "putFirst", "putLast", "compute", "merge", "putFirst new"}) {
            for (String change : new String[] {"nothing", "clear", "remove it", "put", "replace it"}) for (int later = 0; later < 2; later++) {
                List<Object> offered = new ArrayList<>();
                LinkedHashMap<Key, Value> map = new LinkedHashMap<>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<Key, Value> eldest) {
                        offered.add(eldest.getKey());
                        return false;
                    }
                };
                map.put(new Key("a"), new Value("A"));
                map.put(new Key("b"), new Value("B"));
                Key key = new Key(call.endsWith("new") ? "n" : "b");
                Value value = new Value("new");
                from = "key";
                skip = later;
                during = () -> {
                    switch (change) {
                        case "clear" -> map.clear();
                        case "remove it" -> map.remove(new Key("b"));
                        case "put" -> map.put(new Key("x"), new Value("X"));
                        case "replace it" -> {
                            map.remove(new Key("b"));
                            map.put(new Key("b"), new Value("again"));
                        }
                        default -> {
                        }
                    }
                    // Only what the call itself offers counts.
                    offered.clear();
                };
                offered.clear();
                Object result = switch (call) {
                    case "put" -> map.put(key, value);
                    case "compute" -> map.compute(key, (k, v) -> value);
                    case "merge" -> map.merge(key, value, (a, b) -> b);
                    case "putLast" -> map.putLast(key, value);
                    default -> map.putFirst(key, value);
                };
                during = null;
                System.out.println("eldest " + call + " " + change + " " + later + ": " + result + " offered " + offered);
            }
        }
    }

    public static void main(String[] args) {
        String[] changes = {"nothing", "clear", "remove it", "remove first", "remove last", "replace it", "put",
            "grow", "move it", "move first", "clear and put"};
        String[] calls = {"get", "getOrDefault", "put", "putIfAbsent", "computeIfAbsent", "computeIfPresent",
            "compute", "compute null", "merge", "merge null", "replace", "replace pair", "replace pair refused",
            "putFirst", "putLast", "reversed get", "reversed put", "reversed putFirst", "reversed putLast",
            "putAll"};
        for (boolean access : new boolean[] {true, false}) {
            for (String call : calls) {
                if (!access && !call.contains("First") && !call.contains("Last")) {
                    continue;
                }
                for (String source : new String[] {"key", "value", "hash", "function"}) {
                    if (source.equals("value") && !call.startsWith("replace pair")) {
                        continue;
                    }
                    if (source.equals("function") && !call.startsWith("compute") && !call.startsWith("merge")) {
                        continue;
                    }
                    for (String target : new String[] {"a", "b", "c"}) {
                        for (String change : changes) {
                            for (int later = 0; later < (source.equals("key") ? 3 : 1); later++) {
                                one(access, call, source, target, change, later);
                            }
                        }
                    }
                }
            }
        }
        eldest();
        // The collection views move nothing.
        LinkedHashMap<String, String> map = new LinkedHashMap<>(16, 0.75f, true);
        map.put("a", "A");
        map.put("b", "B");
        map.entrySet().iterator().next().setValue("set");
        map.sequencedEntrySet().getFirst().setValue("set again");
        System.out.println(map.entrySet().contains(Map.entry("a", "set again")) + " "
                + map.keySet().contains("a") + " " + map.values().contains("set again") + " "
                + map.containsKey("a") + " " + map);
    }
}
