import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * {@code put}, {@code putIfAbsent} and {@code putAll} of a ConcurrentHashMap: which null or failing
 * key is noticed first, what they ask of keys, values and the source, what they return, and calls
 * from inside a compute function. ConcurrentHashMapContract has the plain null cases.
 */
public class ConcurrentMapPuts {
    static final List<String> log = new ArrayList<>();

    interface Step {
        Object run();
    }

    static void show(String label, Step step) {
        log.clear();
        String result;
        try {
            result = String.valueOf(step.run());
        } catch (NullPointerException e) {
            result = "NullPointerException";
        } catch (IllegalStateException e) {
            result = "IllegalStateException " + e.getMessage();
        }
        System.out.println(label + ": " + result + " " + log);
    }

    /** Keys with the same first letter are equal. */
    static final class Key {
        final String name;
        final int hash;
        boolean failing;

        Key(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            log.add("hash " + name);
            if (failing) {
                throw new IllegalStateException("hash");
            }
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            log.add(name + "=" + o);
            return o instanceof Key k && k.name.charAt(0) == name.charAt(0);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class Value {
        @Override
        public boolean equals(Object o) {
            log.add("value equals");
            return o instanceof Value;
        }

        @Override
        public int hashCode() {
            log.add("value hash");
            return 1;
        }

        @Override
        public String toString() {
            return "value";
        }
    }

    /** A source of putAll that records what is asked of it, apart from its size (status page). */
    static final class Source extends AbstractMap<String, String> {
        final String[] pairs;
        /** The number of the pair at which the iterator throws. */
        int failAt = -1;

        Source(String... pairs) {
            this.pairs = pairs;
        }

        @Override
        public int size() {
            return pairs.length / 2;
        }

        @Override
        public Set<Map.Entry<String, String>> entrySet() {
            log.add("entrySet");
            return new AbstractSet<>() {
                @Override
                public int size() {
                    log.add("entry set size");
                    return pairs.length / 2;
                }

                @Override
                public Iterator<Map.Entry<String, String>> iterator() {
                    log.add("iterator");
                    return new Iterator<>() {
                        int at;

                        @Override
                        public boolean hasNext() {
                            log.add("hasNext");
                            return at < pairs.length;
                        }

                        @Override
                        public Map.Entry<String, String> next() {
                            log.add("next");
                            if (at == 2 * failAt) {
                                throw new IllegalStateException("half way");
                            }
                            String key = pairs[at++];
                            String value = pairs[at++];
                            return new Map.Entry<>() {
                                @Override
                                public String getKey() {
                                    log.add("getKey");
                                    return key;
                                }

                                @Override
                                public String getValue() {
                                    log.add("getValue");
                                    return value;
                                }

                                @Override
                                public String setValue(String v) {
                                    throw new UnsupportedOperationException();
                                }
                            };
                        }
                    };
                }
            };
        }
    }

    static final class Overriding extends ConcurrentHashMap<String, String> {
        Overriding() {
        }

        Overriding(Map<String, String> source) {
            super(source);
        }

        @Override
        public String put(String key, String value) {
            log.add("put " + key);
            return super.put(key, value);
        }

        @Override
        public String putIfAbsent(String key, String value) {
            log.add("putIfAbsent " + key);
            return super.putIfAbsent(key, value);
        }
    }

    static ConcurrentHashMap<Key, String> holding(String... names) {
        var map = new ConcurrentHashMap<Key, String>();
        for (String name : names) {
            map.put(new Key(name, 1), name + " old");
        }
        return map;
    }

    static void keys(String op, BiFunction<ConcurrentHashMap<Key, String>, Key, String> call) {
        show(op + " null key and value", () -> call.apply(holding(), null));
        for (boolean failing : new boolean[] {false, true}) {
            var key = new Key("a", 1);
            key.failing = failing;
            var map = new ConcurrentHashMap<Key, String>();
            if (op.equals("put")) {
                show(op + " null value, hashCode throws " + failing, () -> map.put(key, null));
            } else {
                show(op + " null value, hashCode throws " + failing, () -> map.putIfAbsent(key, null));
            }
        }
        show(op + " hashCode throws", () -> {
            var key = new Key("a", 1);
            key.failing = true;
            return call.apply(holding(), key);
        });
        show(op + " on empty", () -> {
            var map = holding();
            return call.apply(map, new Key("a", 1)) + " " + map;
        });
        show(op + " one equal key", () -> {
            var map = holding("a0");
            log.clear();
            return call.apply(map, new Key("a1", 1)) + " " + map;
        });
        show(op + " the same key", () -> {
            var key = new Key("a", 1);
            var map = new ConcurrentHashMap<Key, String>();
            map.put(key, "old");
            log.clear();
            return call.apply(map, key) + " " + map;
        });
        // How often one stored key is asked, and in which order, is not compared.
        for (String[] held : new String[][] {{"b"}, {"b", "c", "d"}}) {
            show(op + " other keys of the hash " + held.length, () -> {
                var map = holding(held);
                log.clear();
                String result = call.apply(map, new Key("a", 1));
                var asked = new TreeSet<>(log);
                log.clear();
                log.addAll(asked);
                return result + " " + map.size();
            });
        }
    }

    static void values() {
        var first = new Value();
        var second = new Value();
        var map = new ConcurrentHashMap<String, Value>();
        show("put returns", () -> map.put("k", first));
        show("put the same value again", () -> map.put("k", first) == first);
        show("put an equal value", () -> (map.put("k", second) == first) + " " + (map.get("k") == second));
        show("putIfAbsent on present", () -> (map.putIfAbsent("k", first) == second) + " " + (map.get("k") == second));
        show("putIfAbsent on absent", () -> map.putIfAbsent("j", first) + " " + map.size());
        show("putIfAbsent null value on present", () -> map.putIfAbsent("k", null));
    }

    static void sources() {
        show("putAll", () -> {
            var map = new ConcurrentHashMap<>(Map.of("a", "0"));
            map.putAll(new Source("a", "1", "b", "2"));
            return new TreeMap<>(map);
        });
        var target = new ConcurrentHashMap<String, String>();
        show("putAll into a new map", () -> {
            target.putAll(new Source("a", "1"));
            return target;
        });
        show("putAll into a cleared map", () -> {
            target.clear();
            target.putAll(new Source("a", "1"));
            return target;
        });
        show("copy", () -> new TreeMap<>(new ConcurrentHashMap<>(new Source("a", "1", "b", "2"))));
        show("putAll of nothing", () -> {
            var map = new ConcurrentHashMap<String, String>();
            map.putAll(new Source());
            return map;
        });
        String[][] withNull = {{"a", "1", null, "2", "c", "3"}, {"a", "1", "b", null, "c", "3"}};
        for (String[] pairs : withNull) {
            var map = new ConcurrentHashMap<String, String>();
            show("putAll with a null", () -> {
                map.putAll(new Source(pairs));
                return map;
            });
            System.out.println("left " + map);
        }
        var half = new ConcurrentHashMap<String, String>();
        show("putAll of a failing iterator", () -> {
            var source = new Source("a", "1", "b", "2");
            source.failAt = 1;
            half.putAll(source);
            return half;
        });
        System.out.println("left " + half);
        show("putAll of itself", () -> {
            var map = new ConcurrentHashMap<Key, String>();
            for (int i = 0; i < 40; i++) {
                map.put(new Key("k" + i, i), "v" + i);
            }
            log.clear();
            map.putAll(map);
            int asked = log.size();
            log.clear();
            return map.size() + ", asked " + asked;
        });
        show("putAll of null", () -> {
            new ConcurrentHashMap<String, String>().putAll(null);
            return "returned";
        });
        show("overrides", () -> {
            var map = new Overriding();
            map.putIfAbsent("a", "1");
            map.putAll(Map.of("b", "2"));
            var copy = new Overriding(Map.of("c", "3"));
            return new TreeMap<>(map) + " " + copy;
        });
    }

    /** Calls on another key and on the computed one, which is absent: a present one differs. */
    static void insideComputations() {
        String[] calls = {"put", "putIfAbsent", "putAll"};
        for (String outer : new String[] {"computeIfAbsent", "compute"}) {
            for (String call : calls) {
                for (String key : new String[] {"other", "computed"}) {
                    var map = new ConcurrentHashMap<String, String>();
                    Supplier<String> inner = () -> {
                        String result = switch (call) {
                            case "put" -> map.put(key, "in");
                            case "putIfAbsent" -> map.putIfAbsent(key, "in");
                            default -> {
                                map.putAll(Map.of(key, "in"));
                                yield null;
                            }
                        };
                        return "out after " + result;
                    };
                    show(call + " of the " + key + " key in " + outer, () -> outer.equals("compute")
                            ? map.compute("computed", (k, v) -> inner.get())
                            : map.computeIfAbsent("computed", k -> inner.get()));
                    System.out.println("left " + new TreeMap<>(map));
                }
            }
        }
    }

    public static void main(String[] args) {
        keys("put", (map, key) -> map.put(key, key == null ? null : "new"));
        keys("putIfAbsent", (map, key) -> map.putIfAbsent(key, key == null ? null : "new"));
        values();
        sources();
        insideComputations();
    }
}
