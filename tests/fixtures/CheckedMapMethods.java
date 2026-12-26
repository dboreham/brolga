import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * checkedMap and checkedNavigableMap: what their entry sets refuse and hand out, the key set and
 * values, the methods that have defaults on Map, and which of the inner map's methods they call.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class CheckedMapMethods {
    static void t(String label, Supplier<Object> action) {
        try {
            System.out.println(label + " -> " + action.get());
        } catch (Throwable e) {
            System.out.println(label + " !! " + e.getClass().getName()
                    + (e instanceof NullPointerException ? "" : ": " + e.getMessage()));
        }
    }

    static Map checked(Map inner) {
        return Collections.checkedMap(inner, Integer.class, String.class);
    }

    static Map filledHash() {
        Map<Integer, String> m = new HashMap<>();
        m.put(1, "a");
        m.put(3, null);
        return m;
    }

    /** Runs the operation on each kind of checked map, and prints the map afterwards. */
    static void each(String label, Function<Map, Object> op) {
        one("hash " + label, checked(filledHash()), op);
        one("emptyHash " + label, checked(new HashMap<>()), op);
        one("tree " + label, checked(new TreeMap<>(Map.of(1, "a"))), op);
        one("emptyTree " + label, checked(new TreeMap<>()), op);
        one("mapOf " + label, checked(Map.of(1, "a")), op);
        one("unmodifiable " + label, checked(Collections.unmodifiableMap(filledHash())), op);
        one("navigable " + label, navigable(new TreeMap<>(Map.of(1, "a"))), op);
        one("emptyNavigable " + label, navigable(new TreeMap<>()), op);
    }

    static NavigableMap navigable(NavigableMap inner) {
        return Collections.checkedNavigableMap(inner, Integer.class, String.class);
    }

    static void one(String label, Map map, Function<Map, Object> op) {
        t(label, () -> op.apply(map));
        System.out.println("  " + map);
    }

    static BiFunction gives(Object result) {
        return (a, b) -> {
            System.out.print("(function " + a + " " + b + ") ");
            return result;
        };
    }

    static Function givesFor(Object result) {
        return a -> {
            System.out.print("(function " + a + ") ");
            return result;
        };
    }

    static void entrySets() {
        each("addAll empty", m -> m.entrySet().addAll(List.of()));
        each("addAll entry", m -> m.entrySet().addAll(List.of(Map.entry(2, "b"))));
        each("addAll bad value", m -> m.entrySet().addAll(List.of(Map.entry(2, 5))));
        each("addAll no entry", m -> m.entrySet().addAll(List.of("z")));
        each("addAll null", m -> m.entrySet().addAll(null));
        each("add entry", m -> m.entrySet().add(Map.entry(2, "b")));
        each("add null", m -> m.entrySet().add(null));
        each("add no entry", m -> m.entrySet().add("z"));
        each("contains", m -> m.entrySet().contains(Map.entry(1, "a")));
        each("contains null", m -> m.entrySet().contains(null));
        each("contains no entry", m -> m.entrySet().contains("z"));
        each("contains null key", m -> m.entrySet().contains(new AbstractMap.SimpleEntry<>(null, "a")));
        each("contains null key and value", m -> m.entrySet().contains(new AbstractMap.SimpleEntry<>(null, null)));
        each("remove", m -> m.entrySet().remove(Map.entry(1, "a")));
        each("remove null", m -> m.entrySet().remove(null));
        each("remove null key", m -> m.entrySet().remove(new AbstractMap.SimpleEntry<>(null, "a")));
        each("remove null key and value", m -> m.entrySet().remove(new AbstractMap.SimpleEntry<>(null, null)));
        each("remove no entry", m -> m.entrySet().remove("z"));
        each("removeAll none", m -> m.entrySet().removeAll(List.of()));
        each("removeAll null", m -> m.entrySet().removeAll(null));
        Function<Map, Object> removeAll = m -> m.entrySet().removeAll(List.of(Map.entry(1, "a")));
        one("hash removeAll", checked(filledHash()), removeAll);
        one("tree removeAll", checked(new TreeMap<>(Map.of(1, "a"))), removeAll);
        one("unmodifiable removeAll", checked(Collections.unmodifiableMap(filledHash())), removeAll);
        one("navigable removeAll", navigable(new TreeMap<>(Map.of(1, "a"))), removeAll);
    }

    static void write(Object entry) {
        try {
            ((Map.Entry) entry).setValue(5);
            System.out.print("(wrote) ");
        } catch (ClassCastException | UnsupportedOperationException refused) {
            // Refused either way; the map printed afterwards shows that nothing was written.
        }
    }

    /** An entry that tries to write to each entry it is compared with. */
    static final class Writer extends AbstractMap.SimpleEntry<Object, Object> {
        private final boolean answer;

        Writer(int key, boolean answer) {
            super(key, "a");
            this.answer = answer;
        }

        @Override
        public boolean equals(Object o) {
            write(o);
            return answer;
        }

        @Override
        public int hashCode() {
            return Integer.hashCode((Integer) getKey()) ^ "a".hashCode();
        }
    }

    /** A map whose views are collections of its own, which take additions. */
    static final class Loose extends AbstractMap<Object, Object> {
        final Set<Object> keys = new java.util.HashSet<>(List.of(1));
        final List<Object> values = new ArrayList<>(List.of("a"));
        final Set<Map.Entry<Object, Object>> entries = new java.util.HashSet<>();

        Loose() {
            entries.add(new AbstractMap.SimpleEntry<>(1, "a"));
            entries.add(new AbstractMap.SimpleEntry<>(2, "b"));
        }

        @Override
        public Set<Object> keySet() {
            return keys;
        }

        @Override
        public Collection<Object> values() {
            return values;
        }

        @Override
        public Set<Map.Entry<Object, Object>> entrySet() {
            return entries;
        }
    }

    static void views() {
        Loose loose = new Loose();
        Map map = checked(loose);
        t("own key set", () -> map.keySet() == loose.keys);
        t("own values", () -> map.values() == loose.values);
        t("loose keySet add", () -> map.keySet().add("s") + " " + loose.keys.size());
        t("loose values add", () -> map.values().add(5) + " " + loose.values);
        t("loose entrySet add", () -> map.entrySet().add(Map.entry(3, "c")));
        t("loose entrySet addAll empty", () -> map.entrySet().addAll(List.of()));
        each("keySet add", m -> m.keySet().add("s"));
        each("keySet addAll empty", m -> m.keySet().addAll(List.of()));
        each("values add", m -> m.values().add(5));
        each("values addAll empty", m -> m.values().addAll(List.of()));

        for (boolean answer : new boolean[] {false, true}) {
            Supplier<Set> set = () -> checked(new Loose()).entrySet();
            for (int key : new int[] {1, 9}) {
                String label = " " + key + " " + answer;
                // Whether contains runs the argument's equals is not compared, so the answer
                // here is the one plain entry equality gives.
                if (answer == (key == 1)) {
                    Set contains = set.get();
                    t("writer contains" + label,
                            () -> contains.contains(new Writer(key, answer)) + " " + contains);
                }
                Set remove = set.get();
                t("writer remove" + label, () -> remove.remove(new Writer(key, answer)) + " " + remove.size());
            }
        }
    }

    static void mapMethods() {
        Object[] keys = {1, 2, 3, "k", null};
        Object[] values = {"v", 5, null};
        for (Object k : keys) {
            for (Object v : values) {
                String label = " " + k + "," + v;
                // A TreeMap given a null key is not what is under test here.
                Function<Function<Map, Object>, Object> run = op -> {
                    one("hash" + label, checked(filledHash()), op);
                    one("mapOf" + label, checked(Map.of(1, "a")), op);
                    if (k != null) {
                        one("tree" + label, checked(new TreeMap<>(Map.of(1, "a"))), op);
                        one("navigable" + label, navigable(new TreeMap<>(Map.of(1, "a"))), op);
                    }
                    return null;
                };
                System.out.println("== putIfAbsent" + label);
                run.apply(m -> m.putIfAbsent(k, v));
                System.out.println("== replace" + label);
                run.apply(m -> m.replace(k, v));
                System.out.println("== replace a" + label);
                run.apply(m -> m.replace(k, "a", v));
                System.out.println("== replace zz" + label);
                run.apply(m -> m.replace(k, "zz", v));
                System.out.println("== merge" + label);
                run.apply(m -> m.merge(k, v, gives("m")));
                System.out.println("== merge, function gives 7" + label);
                run.apply(m -> m.merge(k, v, gives(7)));
                System.out.println("== getOrDefault" + label);
                run.apply(m -> m.getOrDefault(k, v));
                System.out.println("== remove" + label);
                run.apply(m -> m.remove(k, v));
                System.out.println("== compute" + label);
                run.apply(m -> m.compute(k, gives(v)));
                System.out.println("== computeIfAbsent" + label);
                run.apply(m -> m.computeIfAbsent(k, givesFor(v)));
                System.out.println("== computeIfPresent" + label);
                run.apply(m -> m.computeIfPresent(k, gives(v)));
            }
        }
        each("merge null function", m -> m.merge(2, "v", null));
        each("compute null function", m -> m.compute(2, null));
        each("computeIfAbsent null function", m -> m.computeIfAbsent(1, null));
        each("computeIfPresent null function", m -> m.computeIfPresent(2, null));
        each("replace wrong old", m -> m.replace(1, 5, "v"));
        each("merge wrong key, null function", m -> m.merge("k", "v", null));
        each("forEach entry setValue bad value", m -> {
            m.entrySet().forEach(e -> ((Map.Entry) e).setValue(5));
            return "done";
        });
        each("stream entry setValue bad value", m -> {
            m.entrySet().stream().forEach(e -> ((Map.Entry) e).setValue(5));
            return "done";
        });
        each("replaceAll", m -> {
            m.replaceAll(gives("r"));
            return "done";
        });
        each("replaceAll bad value", m -> {
            m.replaceAll(gives(5));
            return "done";
        });
        each("replaceAll null function", m -> {
            m.replaceAll(null);
            return "done";
        });
        each("forEach", m -> {
            m.forEach((a, b) -> System.out.print(a + "=" + b + " "));
            return "done";
        });
        each("forEach null action", m -> {
            m.forEach(null);
            return "done";
        });
    }

    /** A map that holds a key of the wrong type before it is wrapped. */
    static void wrongKeyInside() {
        Supplier<Map> hash = () -> checked(new HashMap<>(Map.of("k", "a")));
        Supplier<Map> navigable = () -> navigable(new TreeMap(Map.of("k", "a")));
        for (var kind : List.of(hash, navigable)) {
            one("wrong key compute", kind.get(), m -> m.compute("k", gives("z")));
            one("wrong key computeIfPresent", kind.get(), m -> m.computeIfPresent("k", gives("z")));
            one("wrong key computeIfPresent to null", kind.get(), m -> m.computeIfPresent("k", gives(null)));
            one("wrong key computeIfAbsent", kind.get(), m -> m.computeIfAbsent("k", givesFor("z")));
            one("wrong key replaceAll", kind.get(), m -> {
                m.replaceAll(gives("z"));
                return "done";
            });
            one("wrong key setValue", kind.get(), m -> ((Map.Entry) m.entrySet().iterator().next()).setValue("z"));
        }
    }

    /** An empty TreeMap has no key to compare a new one with, so only the wrapper can refuse it. */
    static void wrongKeyIntoEmpty() {
        one("emptyNavigable wrong key compute", navigable(new TreeMap<>()), m -> m.compute("k", gives("z")));
        one("emptyNavigable wrong key computeIfAbsent", navigable(new TreeMap<>()),
                m -> m.computeIfAbsent("k", givesFor("z")));
    }

    static void wrongKeyThroughViews() {
        Function<Function<NavigableMap, Object>, Function<Map, Object>> on = op -> m -> op.apply((NavigableMap) m);
        one("subMap wrong key put", navigable(new TreeMap<>(Map.of(1, "a"))),
                on.apply(m -> m.subMap(0, true, 9, true).put("k", "z")));
        one("descendingMap wrong key put", navigable(new TreeMap<>(Map.of(1, "a"))),
                on.apply(m -> m.descendingMap().put("k", "z")));
        one("emptyNavigable descendingMap wrong key compute", navigable(new TreeMap<>()),
                on.apply(m -> m.descendingMap().compute("k", gives("z"))));
    }

    /** Says which of its methods was called, and changes nothing. */
    static final class Recording extends AbstractMap<Object, Object> {
        @Override
        public Set<Map.Entry<Object, Object>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<Object, Object>> iterator() {
                    return Collections.emptyIterator();
                }

                @Override
                public int size() {
                    return 0;
                }
            };
        }

        private Object called(String method) {
            System.out.print("(" + method + ") ");
            return null;
        }

        @Override
        public Object getOrDefault(Object k, Object d) {
            return called("getOrDefault");
        }

        @Override
        public Object putIfAbsent(Object k, Object v) {
            return called("putIfAbsent");
        }

        @Override
        public boolean remove(Object k, Object v) {
            called("remove");
            return true;
        }

        @Override
        public Object replace(Object k, Object v) {
            return called("replace");
        }

        @Override
        public boolean replace(Object k, Object old, Object v) {
            called("replace, three arguments");
            return true;
        }

        @Override
        public void replaceAll(BiFunction<? super Object, ? super Object, ?> f) {
            called("replaceAll");
        }

        @Override
        public Object merge(Object k, Object v, BiFunction<? super Object, ? super Object, ?> f) {
            return called("merge");
        }

        @Override
        public Object compute(Object k, BiFunction<? super Object, ? super Object, ?> f) {
            return called("compute");
        }

        @Override
        public Object computeIfAbsent(Object k, Function<? super Object, ?> f) {
            return called("computeIfAbsent");
        }

        @Override
        public Object computeIfPresent(Object k, BiFunction<? super Object, ? super Object, ?> f) {
            return called("computeIfPresent");
        }

        @Override
        public void forEach(BiConsumer<? super Object, ? super Object> action) {
            called("forEach");
        }
    }

    static void delegation() {
        Map m = checked(new Recording());
        t("inner getOrDefault", () -> m.getOrDefault(1, "v"));
        t("inner putIfAbsent", () -> m.putIfAbsent(1, "v"));
        t("inner remove", () -> m.remove(1, "v"));
        t("inner replace", () -> m.replace(1, "v"));
        t("inner replace old", () -> m.replace(1, "a", "v"));
        t("inner merge", () -> m.merge(1, "v", gives("m")));
        t("inner compute", () -> m.compute(1, gives("m")));
        t("inner computeIfAbsent", () -> m.computeIfAbsent(1, givesFor("m")));
        t("inner computeIfPresent", () -> m.computeIfPresent(1, gives("m")));
        t("inner replaceAll", () -> {
            m.replaceAll(gives("m"));
            return "done";
        });
        t("inner forEach", () -> {
            m.forEach((a, b) -> {});
            return "done";
        });
        t("null map", () -> checked(null));
        t("null key type", () -> Collections.checkedMap(new HashMap<>(), null, String.class));
        t("null value type", () -> Collections.checkedMap(new HashMap<>(), Integer.class, null));
    }

    /**
     * Entries with a null key or value, on inner maps that refuse null in their own methods. Their
     * entry sets answer false for each, and so must the checked map's.
     */
    static void nullEntries() {
        Object[][] entries = {{null, "a"}, {null, null}, {1, null}, {2, null}};
        for (Object[] pair : entries) {
            String label = " (" + pair[0] + ", " + pair[1] + ")";
            Map.Entry entry = new AbstractMap.SimpleEntry<>(pair[0], pair[1]);
            one("concurrent contains" + label, checked(new ConcurrentHashMap<>(Map.of(1, "a"))),
                    m -> m.entrySet().contains(entry));
            one("concurrent remove" + label, checked(new ConcurrentHashMap<>(Map.of(1, "a"))),
                    m -> m.entrySet().remove(entry));
            one("hashtable contains" + label, checked(new Hashtable<>(Map.of(1, "a"))),
                    m -> m.entrySet().contains(entry));
            one("hashtable remove" + label, checked(new Hashtable<>(Map.of(1, "a"))),
                    m -> m.entrySet().remove(entry));
        }
    }

    public static void main(String[] args) {
        entrySets();
        views();
        mapMethods();
        wrongKeyInside();
        wrongKeyIntoEmpty();
        wrongKeyThroughViews();
        delegation();
        nullEntries();
    }
}
