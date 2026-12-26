import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;

/**
 * What a program can see of how the maps work: which hashCode, equals, compareTo and entry methods
 * they call and in what order, when a ConcurrentModificationException comes, and the iteration order
 * a map has after it grows. Each line is a result, then the calls made in brackets.
 */
public class MapUserCalls {
    static final StringBuilder log = new StringBuilder();

    static void note(String s) {
        log.append(s).append(' ');
    }

    static void t(String name, Supplier<Object> body) {
        log.setLength(0);
        String out;
        try {
            out = String.valueOf(body.get());
        } catch (RuntimeException e) {
            out = e.getClass().getSimpleName();
        }
        System.out.println(name + ": " + out + (log.length() > 0 ? "  [" + log.toString().trim() + "]" : ""));
    }

    /** A key that logs hashCode, equals and compareTo. */
    static final class K implements Comparable<K> {
        final int id;
        final int hash;

        K(int id, int hash) {
            this.id = id;
            this.hash = hash;
        }

        K(int id) {
            this(id, id);
        }

        @Override
        public int hashCode() {
            note("h" + id);
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            note("e" + id + "?" + o);
            return o instanceof K k && k.id == id;
        }

        @Override
        public int compareTo(K o) {
            note("c" + id + "?" + o);
            return Integer.compare(id, o.id);
        }

        @Override
        public String toString() {
            return "k" + id;
        }
    }

    /** A value that logs equals. */
    static final class V {
        final int id;

        V(int id) {
            this.id = id;
        }

        @Override
        public boolean equals(Object o) {
            note("E" + id + "?" + o);
            return o instanceof V v && v.id == id;
        }

        @Override
        public int hashCode() {
            return id;
        }

        @Override
        public String toString() {
            return "v" + id;
        }
    }

    /** An entry that logs reads of its key and value. */
    static Map.Entry<Object, Object> entry(Object key, Object value) {
        return new Map.Entry<>() {
            @Override
            public Object getKey() {
                note("key:" + key);
                return key;
            }

            @Override
            public Object getValue() {
                note("value:" + value);
                return value;
            }

            @Override
            public Object setValue(Object v) {
                throw new UnsupportedOperationException();
            }
        };
    }

    /** A map that logs size and entrySet. */
    static final class Source extends AbstractMap<String, Integer> {
        final Map<String, Integer> inner = new LinkedHashMap<>();

        Source(String... keys) {
            for (String k : keys) {
                inner.put(k, 1);
            }
        }

        @Override
        public int size() {
            note("size");
            return inner.size();
        }

        @Override
        public Set<Map.Entry<String, Integer>> entrySet() {
            note("entrySet");
            return inner.entrySet();
        }
    }

    static final class Eldest extends LinkedHashMap<String, Integer> {
        Eldest(boolean accessOrder) {
            super(16, .75f, accessOrder);
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Integer> e) {
            note("eldest:" + e + "/" + size());
            return size() > 2;
        }
    }

    enum Color {
        RED, GREEN, BLUE
    }

    public static void main(String[] args) {
        copies();
        linkedOrder();
        factories();
        treeMaps();
        enumEntries();
        hashCalls();
        failFast();
        growth();
        entryRemoval();
        entryQuestions();
    }

    /** What an entry set asks the entry it is to remove, whether or not the map has its key. */
    static void entryRemoval() {
        for (boolean linked : new boolean[] {false, true}) {
            HashMap<Integer, Integer> m = linked ? new LinkedHashMap<>() : new HashMap<>();
            t("remove from no entries, " + linked, () -> m.entrySet().remove(asked(m, 1, 2)) + " " + m);
            m.put(5, 6);
            t("remove a missing key that getValue adds, " + linked, () -> m.entrySet().remove(asked(m, 1, 2)) + " " + m);
            t("remove a missing key, " + linked, () -> m.entrySet().remove(asked(null, 8, 2)) + " " + m);
            t("remove a null key, " + linked, () -> m.entrySet().remove(asked(m, null, 2)) + " " + m);
            t("remove another value, " + linked, () -> m.entrySet().remove(asked(null, 5, 7)) + " " + m);
            t("remove it, " + linked, () -> m.entrySet().remove(asked(null, 5, 6)) + " " + m);
            if (m instanceof LinkedHashMap<Integer, Integer> ordered) {
                t("remove through a reversed view",
                        () -> ordered.reversed().entrySet().remove(asked(ordered, 3, 4)) + " " + ordered);
            }
        }
    }

    /**
     * What the entry sets of a sorted, an identity and a concurrent map ask an entry, above all one
     * whose key they lack. TreeMap's own set asks for the value first, its views for the key.
     * A removal that finds its key in a TreeMap asks more here than on the JVM and is left out.
     */
    static void entryQuestions() {
        TreeMap<Integer, Integer> tree = new TreeMap<>((x, y) -> {
            note(x + "~" + y);
            return x.compareTo(y);
        });
        tree.put(5, 6);
        Map<String, Set<Map.Entry<Integer, Integer>>> sets = new LinkedHashMap<>();
        sets.put("tree", tree.entrySet());
        sets.put("tree head", tree.headMap(7, true).entrySet());
        sets.put("tree descending", tree.descendingMap().entrySet());
        IdentityHashMap<Integer, Integer> identity = new IdentityHashMap<>();
        identity.put(5, 6);
        sets.put("identity", identity.entrySet());
        ConcurrentHashMap<Integer, Integer> concurrent = new ConcurrentHashMap<>();
        concurrent.put(5, 6);
        sets.put("concurrent", concurrent.entrySet());
        sets.forEach((name, set) -> {
            t(name + " contains a missing key", () -> set.contains(asked(null, 8, 6)));
            t(name + " remove a missing key", () -> set.remove(asked(null, 8, 6)));
            t(name + " contains a key past the view", () -> set.contains(asked(null, 9, 6)));
            t(name + " contains a null key", () -> set.contains(asked(null, null, 6)));
            t(name + " remove a null key", () -> set.remove(asked(null, null, 6)));
            t(name + " contains another value", () -> set.contains(asked(null, 5, 7)));
            t(name + " remove another value", () -> set.remove(asked(null, 5, 7)));
            t(name + " contains a null value", () -> set.contains(asked(null, 5, null)));
            t(name + " remove a null value", () -> set.remove(asked(null, 5, null)));
            t(name + " contains it", () -> set.contains(asked(null, 5, 6)));
        });
        t("identity remove it", () -> identity.entrySet().remove(asked(null, 5, 6)) + " " + identity);
        t("concurrent remove it", () -> concurrent.entrySet().remove(asked(null, 5, 6)) + " " + concurrent);
    }

    // An entry that notes each question, and whose getValue() first puts the mapping into a map.
    static Map.Entry<Integer, Integer> asked(Map<Integer, Integer> into, Integer key, Integer value) {
        return new AbstractMap.SimpleEntry<>(key, value) {
            @Override
            public Integer getKey() {
                note("getKey");
                return super.getKey();
            }

            @Override
            public Integer getValue() {
                note("getValue");
                if (into != null) {
                    into.put(key, value);
                }
                return super.getValue();
            }
        };
    }

    static void copies() {
        t("putAll of nothing", () -> {
            new HashMap<String, Integer>().putAll(new Source());
            note("|");
            new HashMap<>(new Source());
            note("|");
            new LinkedHashMap<>(new Source());
            return "";
        });
        t("putAll of one", () -> {
            new HashMap<String, Integer>().putAll(new Source("a"));
            note("|");
            new HashMap<>(new Source("a"));
            return "";
        });
        t("clone", () -> {
            var m = new HashMap<K, Integer>() {
                @Override
                public Integer put(K k, Integer v) {
                    note("put");
                    return super.put(k, v);
                }
            };
            m.put(new K(1), 1);
            log.setLength(0);
            return m.clone();
        });
        t("HashSet of a collection", () -> {
            new HashSet<String>(List.of("a", "b")) {
                @Override
                public boolean addAll(Collection<? extends String> c) {
                    note("addAll");
                    return super.addAll(c);
                }

                @Override
                public boolean add(String s) {
                    note("add:" + s);
                    return super.add(s);
                }
            };
            return "";
        });
    }

    static void linkedOrder() {
        t("putFirst and putLast", () -> {
            var m = new LinkedHashMap<K, Integer>();
            m.put(new K(1, 0), 1);
            log.setLength(0);
            m.putFirst(new K(2, 0), 2);
            note("|");
            m.putFirst(new K(1, 0), 3);
            note("|");
            m.putLast(new K(1, 0), 4);
            note("|");
            m.putLast(new K(3, 0), 5);
            return m;
        });
        for (boolean access : new boolean[] {false, true}) {
            t("iterator after a move, access order " + access, () -> {
                var out = new StringBuilder();
                List<Consumer<LinkedHashMap<String, Integer>>> ops = List.of(m -> m.putFirst("a", 1),
                        m -> m.putFirst("b", 1), m -> m.putLast("b", 1), m -> m.putLast("a", 1), m -> m.put("a", 5),
                        m -> m.put("b", 5), m -> m.replace("a", 5), m -> m.replace("a", 0, 5), m -> m.remove("a", 9));
                for (var op : ops) {
                    var m = new LinkedHashMap<String, Integer>(16, .75f, access);
                    m.put("a", 0);
                    m.put("b", 0);
                    var it = m.keySet().iterator();
                    it.next();
                    op.accept(m);
                    try {
                        it.next();
                        out.append("ok").append(m);
                    } catch (ConcurrentModificationException e) {
                        out.append("CME").append(m);
                    } catch (NoSuchElementException e) {
                        out.append("NSEE").append(m);
                    }
                }
                return out;
            });
            t("eldest, access order " + access, () -> {
                var m = new Eldest(access);
                m.put("a", 1);
                m.put("b", 2);
                m.put("c", 3);
                note("|");
                m.putIfAbsent("d", 4);
                m.computeIfAbsent("e", k -> 5);
                m.merge("f", 6, Integer::sum);
                m.compute("g", (k, v) -> 7);
                m.putAll(Map.of("h", 8));
                note("|");
                m.put("h", 9);
                note("|");
                m.putFirst("i", 10);
                note("|");
                m.putLast("j", 11);
                note("|");
                m.putFirst("j", 12);
                return m;
            });
        }
    }

    static void factories() {
        t("ofEntries", () -> {
            var m = Map.ofEntries(entry("a", 1), entry("b", 2), entry("c", 3));
            return m.size();
        });
    }

    static void treeMaps() {
        t("natural ordering", () -> {
            var m = new TreeMap<K, Integer>();
            m.put(new K(2), 1);
            m.put(new K(1), 1);
            log.setLength(0);
            m.get(new K(1));
            note("|");
            m.containsKey(new K(5));
            note("|");
            m.remove(new K(5));
            return "";
        });
        t("empty, comparable key", () -> new TreeMap<K, Integer>().get(new K(1)));
        t("empty, null key", () -> new TreeMap<String, Integer>().get(null));
        t("empty, key with no order", () -> new TreeMap<Object, Integer>().containsKey(new Object()));
        t("entry set", () -> {
            var m = new TreeMap<String, V>(String.CASE_INSENSITIVE_ORDER);
            m.put("a", new V(1));
            var out = new StringBuilder().append(m.entrySet() == m.entrySet());
            out.append(m.entrySet().contains(Map.entry("A", new V(1))));
            note("|");
            out.append(m.entrySet().contains(Map.entry("a", new V(2))));
            note("|");
            out.append(m.entrySet().remove(Map.entry("A", new V(1))));
            return out.append(m);
        });
        for (boolean from : new boolean[] {false, true}) {
            for (boolean to : new boolean[] {false, true}) {
                t("range navigation " + from + " " + to, () -> {
                    var v = letters(null).subMap("b", from, "f", to);
                    var out = new StringBuilder();
                    for (var view : List.of(v, v.descendingMap())) {
                        for (String k : new String[] {"a", "b", "c", "e", "f", "g"}) {
                            out.append(k).append(':').append(view.lowerKey(k)).append(view.floorKey(k))
                                    .append(view.ceilingKey(k)).append(view.higherKey(k)).append(' ');
                        }
                    }
                    return out;
                });
            }
        }
        for (String k : new String[] {"a", "b", "d", "f", "g"}) {
            t("range navigation calls " + k, () -> {
                var v = letters((x, y) -> {
                    note(x + "~" + y);
                    return x.compareTo(y);
                }).subMap("b", false, "f", false);
                log.setLength(0);
                v.lowerKey(k);
                note("|");
                v.floorKey(k);
                note("|");
                v.ceilingKey(k);
                note("|");
                v.higherKey(k);
                return "";
            });
        }
    }

    static TreeMap<String, Integer> letters(Comparator<String> c) {
        var m = new TreeMap<String, Integer>(c);
        for (String s : new String[] {"d", "b", "f", "a", "c", "e", "g"}) {
            m.put(s, 0);
        }
        return m;
    }

    static void enumEntries() {
        t("EnumMap contains and remove", () -> {
            var m = new EnumMap<Color, Object>(Color.class);
            V red = new V(1);
            m.put(Color.RED, red);
            m.put(Color.BLUE, new V(3));
            Set<?> set = m.entrySet();
            var out = new StringBuilder();
            for (var probe : List.of(entry(Color.RED, red), entry(Color.RED, new V(2)), entry(null, red),
                    entry("RED", red))) {
                out.append(set.contains(probe)).append(' ');
                note("|");
            }
            for (var probe : List.of(entry(null, red), entry("RED", red), entry(Color.RED, new V(2)),
                    entry(Color.RED, red))) {
                out.append(set.remove(probe)).append(' ');
                note("|");
            }
            return out.append(set.contains(null)).append(set.remove("x")).append(m);
        });
    }

    static void hashCalls() {
        t("put", () -> {
            var m = new HashMap<K, Integer>();
            K c = new K(3, 0);
            m.put(new K(1, 0), 1);
            note("|");
            m.put(new K(2, 0), 1);
            note("|");
            m.put(c, 1);
            note("|");
            m.put(new K(3, 0), 2);
            note("|");
            m.put(c, 3);
            note("|");
            m.putIfAbsent(new K(2, 0), 4);
            return m;
        });
        t("compute family", () -> {
            var m = new HashMap<K, V>();
            K b = new K(2, 0);
            m.put(new K(1, 0), new V(1));
            m.put(b, new V(2));
            log.setLength(0);
            m.computeIfAbsent(new K(2, 0), k -> null);
            note("|");
            m.computeIfAbsent(new K(3, 0), k -> null);
            note("|");
            m.computeIfPresent(b, (k, v) -> v);
            note("|");
            m.compute(new K(2, 0), (k, v) -> v);
            note("|");
            m.merge(new K(2, 0), new V(5), (x, y) -> x);
            note("|");
            m.replace(new K(2, 0), new V(5));
            return m;
        });
        t("conditional replace and remove", () -> {
            var m = new HashMap<String, V>();
            m.put("a", new V(1));
            var out = new StringBuilder();
            out.append(m.replace("a", new V(7), new V(8)));
            note("|");
            out.append(m.remove("a", new V(9)));
            return out.append(m);
        });
        t("key passed to a function", () -> {
            var m = new HashMap<String, Integer>();
            m.put("key", 1);
            String other = new String("key");
            var out = new StringBuilder();
            m.computeIfPresent(other, (k, v) -> {
                out.append(k == other);
                return v;
            });
            m.compute(other, (k, v) -> {
                out.append(k == other);
                return v;
            });
            return out;
        });
    }

    /** Puts an entry while the map is small enough, so that a walk that grows the map ends. */
    static void grow(Map<String, Integer> m, String key) {
        if (m.size() < 7) {
            m.put(key, 0);
        }
    }

    static <T> T changing(Map<String, Integer> m, T result) {
        m.put("q" + m.size(), 0);
        return result;
    }

    static Map<String, Integer> abc(Map<String, Integer> m) {
        m.put("a", 1);
        m.put("b", 2);
        m.put("c", 3);
        return m;
    }

    static void walk(String name, Supplier<Map<String, Integer>> make, BiConsumer<Map<String, Integer>, StringBuilder> run) {
        t(name, () -> {
            var m = make.get();
            var seen = new StringBuilder();
            try {
                run.accept(m, seen);
                return seen + " " + m;
            } catch (ConcurrentModificationException e) {
                return seen + " CME " + m.size();
            }
        });
    }

    static void failFast() {
        List<Supplier<Map<String, Integer>>> maps = List.of(() -> abc(new HashMap<>()), () -> abc(new LinkedHashMap<>()),
                () -> ((LinkedHashMap<String, Integer>) abc(new LinkedHashMap<>())).reversed());
        String[] names = {"HashMap", "LinkedHashMap", "reversed"};
        for (int i = 0; i < names.length; i++) {
            var make = maps.get(i);
            walk(names[i] + " forEach", make, (m, seen) -> m.forEach((k, v) -> {
                seen.append(k);
                grow(m, "x" + k);
            }));
            walk(names[i] + " replaceAll", make, (m, seen) -> m.replaceAll((k, v) -> {
                seen.append(k);
                grow(m, "x" + k);
                return v * 10;
            }));
            walk(names[i] + " keys", make, (m, seen) -> m.keySet().forEach(k -> {
                seen.append(k);
                grow(m, "x" + k);
            }));
            walk(names[i] + " values", make, (m, seen) -> m.values().forEach(v -> {
                seen.append(v);
                grow(m, "x" + v);
            }));
            walk(names[i] + " entries", make, (m, seen) -> m.entrySet().forEach(e -> {
                seen.append(e.getKey());
                grow(m, "x" + e.getKey());
            }));
        }
        t("null actions on empty maps", () -> {
            var out = new StringBuilder();
            for (Map<String, Integer> m : List.<Map<String, Integer>>of(new HashMap<>(), new LinkedHashMap<>(),
                    new LinkedHashMap<String, Integer>().reversed())) {
                List<Runnable> calls = List.of(() -> m.forEach(null), () -> m.replaceAll(null),
                        () -> m.keySet().forEach(null), () -> m.values().forEach(null),
                        () -> m.entrySet().forEach(null));
                for (Runnable call : calls) {
                    try {
                        call.run();
                        out.append("ok ");
                    } catch (NullPointerException e) {
                        out.append("NPE ");
                    }
                }
            }
            return out;
        });
        t("iterator at the end after a change", () -> {
            var it = new HashMap<Integer, Integer>(Map.of(1, 1)).keySet().iterator();
            it.next();
            var m = new HashMap<Integer, Integer>();
            var stale = m.keySet().iterator();
            m.put(1, 1);
            note("has=" + it.hasNext() + "," + stale.hasNext());
            return stale.next();
        });
        t("iterator remove before next, after a change", () -> {
            var m = new HashMap<Integer, Integer>();
            var it = m.keySet().iterator();
            m.put(1, 1);
            it.remove();
            return "ok";
        });
        t("iterator remove after a change", () -> {
            var m = new HashMap<Integer, Integer>(Map.of(1, 1));
            var it = m.keySet().iterator();
            it.next();
            m.put(2, 1);
            it.remove();
            return "ok";
        });
        t("changes inside compute functions", () -> {
            var out = new StringBuilder();
            List<Consumer<Map<String, Integer>>> ops = List.of(
                    m -> m.computeIfAbsent("z", k -> changing(m, 1)),
                    m -> m.computeIfAbsent("z", k -> changing(m, null)),
                    m -> m.computeIfPresent("a", (k, v) -> changing(m, 1)),
                    m -> m.computeIfPresent("a", (k, v) -> changing(m, null)),
                    m -> m.compute("a", (k, v) -> changing(m, 1)),
                    m -> m.compute("z", (k, v) -> changing(m, null)),
                    m -> m.merge("a", 1, (x, y) -> changing(m, 1)),
                    m -> m.merge("a", 1, (x, y) -> changing(m, null)));
            for (var make : maps.subList(0, 2)) {
                for (var op : ops) {
                    var m = make.get();
                    try {
                        op.accept(m);
                        out.append("ok").append(m).append(' ');
                    } catch (ConcurrentModificationException e) {
                        out.append("CME").append(m).append(' ');
                    }
                }
            }
            return out;
        });
    }

    static void add(Map<Integer, Integer> m, String op, int key) {
        switch (op) {
            case "put" -> m.put(key, 0);
            case "putIfAbsent" -> m.putIfAbsent(key, 0);
            case "computeIfAbsent" -> m.computeIfAbsent(key, x -> 0);
            case "compute" -> m.compute(key, (x, y) -> 0);
            default -> m.merge(key, 0, Integer::sum);
        }
    }

    /**
     * The order of the keys shows where a map put each entry and when it grew. Keys that share a
     * bucket grow the table early, and at a different length for put and for the compute methods,
     * which also resize before they look for the key rather than after they add it.
     */
    static void growth() {
        for (String op : new String[] {"put", "putIfAbsent", "computeIfAbsent", "compute", "merge"}) {
            for (int size : new int[] {16, 64}) {
                t("shared bucket " + op + " from " + size, () -> {
                    var m = new HashMap<Integer, Integer>(size);
                    var out = new StringBuilder();
                    for (int i = 0; i < 12; i++) {
                        add(m, op, i * 16);
                        out.append(m.keySet());
                    }
                    return out;
                });
            }
            t("threshold " + op, () -> {
                var m = new HashMap<Integer, Integer>();
                for (int i = 0; i < 12; i++) {
                    add(m, op, i);
                }
                add(m, op, 16);
                var out = new StringBuilder().append(m.keySet());
                m.computeIfPresent(3, (k, v) -> v);
                out.append(m.keySet());
                m.computeIfAbsent(3, k -> 0);
                return out.append(m.keySet());
            });
        }
        for (String op : new String[] {"computeIfAbsent", "compute", "merge"}) {
            t("grow before finding a key, " + op, () -> {
                var m = new HashMap<Integer, Integer>();
                for (int i = 0; i < 12; i++) {
                    m.computeIfAbsent(i, k -> 0);
                }
                m.computeIfAbsent(16, k -> 0);
                add(m, op, 3);
                return m.keySet();
            });
        }
    }
}
