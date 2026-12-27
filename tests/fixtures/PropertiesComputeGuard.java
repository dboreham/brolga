import java.io.*;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * Every write during every kind of computation, to the key computed, to an equal one, and to other
 * keys of the same and of another hash code, with the calls on the keys printed. Then every write
 * after a computation threw, and many nested computations.
 */
public class PropertiesComputeGuard {
    static final class Key {
        final String name;
        final int hash;

        Key(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            System.out.print("h(" + name + ") ");
            return hash;
        }

        static boolean quiet;

        @Override
        public boolean equals(Object other) {
            if (!quiet) {
                System.out.print("eq(" + name + "," + other + ") ");
            }
            return other instanceof Key key && key.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final Map<String, BiFunction<Properties, Object, Object>> WRITES = new LinkedHashMap<>();

    static {
        WRITES.put("put", (p, k) -> p.put(k, "x"));
        WRITES.put("putIfAbsent", (p, k) -> p.putIfAbsent(k, "x"));
        WRITES.put("remove", (p, k) -> p.remove(k));
        WRITES.put("remove value", (p, k) -> p.remove(k, "x"));
        WRITES.put("replace", (p, k) -> p.replace(k, "x"));
        WRITES.put("replace value", (p, k) -> p.replace(k, "x", "y"));
        WRITES.put("compute", (p, k) -> p.compute(k, (a, b) -> null));
        WRITES.put("computeIfAbsent", (p, k) -> p.computeIfAbsent(k, a -> null));
        WRITES.put("computeIfPresent", (p, k) -> p.computeIfPresent(k, (a, b) -> "z"));
        WRITES.put("merge", (p, k) -> p.merge(k, "m", (a, b) -> "z"));
        WRITES.put("putAll", (p, k) -> {
            p.putAll(Collections.singletonMap(k, "x"));
            return "done";
        });
        WRITES.put("keySet remove", (p, k) -> p.keySet().remove(k));
        WRITES.put("entrySet remove", (p, k) -> p.entrySet().remove(new AbstractMap.SimpleEntry<>(k, "x")));
    }

    static void answer(Supplier<Object> call) {
        try {
            System.out.print("-> " + call.get() + " ");
        } catch (IllegalStateException e) {
            System.out.print(e.getMessage() + " ");
        } catch (IllegalArgumentException e) {
            System.out.print("thrown ");
        }
    }

    static Object compute(Properties p, String kind, Object key, Supplier<Object> body) {
        return switch (kind) {
            case "computeIfAbsent" -> p.computeIfAbsent(key, k -> body.get());
            case "compute absent", "compute present" -> p.compute(key, (k, v) -> body.get());
            case "computeIfPresent" -> p.computeIfPresent(key, (k, v) -> body.get());
            default -> p.merge(key, "n", (a, b) -> body.get());
        };
    }

    static void during() {
        String[] kinds = {"computeIfAbsent", "compute absent", "compute present", "computeIfPresent", "merge"};
        for (String kind : kinds) {
            for (String relation : new String[] {"same", "equal", "same hash", "other hash"}) {
                boolean absent = kind.equals("computeIfAbsent") || kind.equals("compute absent");
                // Another key of the computed key's hash code may be written here and not on the
                // JVM (decision 0227, probe PropertiesOtherKeys). To tell an equal key from such a
                // one takes an equals that the JVM does not call, which is not printed.
                if (absent && relation.equals("same hash")) {
                    continue;
                }
                Key.quiet = absent && relation.equals("equal");
                WRITES.forEach((name, write) -> {
                    Properties p = new Properties();
                    Key a = new Key("A", 1);
                    Key b = switch (relation) {
                        case "same" -> a;
                        case "equal" -> new Key("A", 1);
                        case "same hash" -> new Key("B", 1);
                        default -> new Key("B", 2);
                    };
                    System.out.print(kind + ", " + relation + ", " + name + ": ");
                    if (kind.endsWith("present") || kind.equals("computeIfPresent") || kind.equals("merge")) {
                        p.put(a, "a0");
                    }
                    answer(() -> compute(p, kind, a, () -> {
                        System.out.print("| ");
                        answer(() -> write.apply(p, b));
                        System.out.print("| ");
                        return "R";
                    }));
                    System.out.println(sorted(p));
                });
            }
        }
    }

    static String sorted(Properties p) {
        List<String> mappings = new ArrayList<>();
        p.forEach((k, v) -> mappings.add(k + "=" + v));
        Collections.sort(mappings);
        return mappings.toString();
    }

    static void afterThrow() {
        for (String kind : new String[] {"computeIfAbsent", "compute absent", "compute present", "computeIfPresent",
            "merge"}) {
            WRITES.forEach((name, write) -> {
                Properties p = new Properties();
                Key a = new Key("A", 1);
                System.out.print(kind + " threw, " + name + ": ");
                if (kind.endsWith("present") || kind.equals("computeIfPresent") || kind.equals("merge")) {
                    p.put(a, "a0");
                }
                answer(() -> compute(p, kind, a, () -> {
                    throw new IllegalArgumentException();
                }));
                answer(() -> write.apply(p, a));
                System.out.println(sorted(p));
            });
        }
    }

    interface Other {
        void write(Properties p, Iterator<Object> removed) throws IOException;
    }

    // The writes that are given no key object, during a computation of "q". The iterator stood at
    // "q" before its mapping was removed.
    static void others() {
        Key.quiet = false;
        Map<String, Other> writes = new LinkedHashMap<>();
        writes.put("setProperty", (p, it) -> p.setProperty("q", "x"));
        writes.put("load", (p, it) -> p.load(new StringReader("q=x")));
        writes.put("load stream", (p, it) -> p.load(new ByteArrayInputStream("q=x".getBytes())));
        writes.put("loadFromXML", (p, it) -> {
            var out = new ByteArrayOutputStream();
            Properties from = new Properties();
            from.setProperty("q", "x");
            from.storeToXML(out, null);
            p.loadFromXML(new ByteArrayInputStream(out.toByteArray()));
        });
        writes.put("iterator remove", (p, it) -> it.remove());
        writes.put("replaceAll", (p, it) -> p.replaceAll((k, v) -> v + "+"));
        writes.put("clear", (p, it) -> p.clear());
        writes.put("keySet removeIf", (p, it) -> p.keySet().removeIf(k -> true));
        writes.put("values removeIf", (p, it) -> p.values().removeIf(v -> true));
        writes.put("entrySet removeIf", (p, it) -> p.entrySet().removeIf(e -> true));
        writes.put("keySet removeAll", (p, it) -> p.keySet().removeAll(List.of("q")));
        writes.put("values removeAll", (p, it) -> p.values().removeAll(List.of("o")));
        writes.put("entrySet removeAll", (p, it) -> p.entrySet().removeAll(List.of(Map.entry("q", "x"))));
        writes.put("keySet retainAll", (p, it) -> p.keySet().retainAll(List.of()));
        writes.put("values remove", (p, it) -> p.values().remove("o"));
        for (String kind : new String[] {"computeIfAbsent", "compute absent"}) {
            writes.forEach((name, write) -> {
                Properties p = new Properties();
                p.put("q", "old");
                var removed = p.keySet().iterator();
                removed.next();
                p.remove("q");
                p.put("other", "o");
                System.out.print(kind + " q, " + name + ": ");
                answer(() -> compute(p, kind, "q", () -> {
                    answer(() -> {
                        try {
                            write.write(p, removed);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                        return "done";
                    });
                    return "R";
                }));
                System.out.println(sorted(p));
            });
        }
    }

    // A computation inside another, for a new key each time, then writes of the computed keys. The
    // keys are few, since on the JVM two computed keys may not share a place.
    static void nested(Properties p, int depth, int limit) {
        p.computeIfAbsent(depth, k -> {
            if (depth < limit) {
                nested(p, depth + 1, limit);
            } else {
                for (int key : new int[] {0, limit / 2, limit, limit + 2}) {
                    System.out.print(key + " ");
                    answer(() -> p.put(key, "w"));
                }
                System.out.println();
            }
            return "v";
        });
    }

    public static void main(String[] args) {
        during();
        others();
        afterThrow();
        Properties p = new Properties();
        nested(p, 0, 9);
        System.out.println(p.size() + " " + p.put(0, "again"));
    }
}
