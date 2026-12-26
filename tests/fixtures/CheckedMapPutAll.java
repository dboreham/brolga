import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * putAll on a checkedMap and a checkedNavigableMap: a bad entry leaves the map as it was, every
 * mapping of the argument is put in its order, and no argument gets a wrong type into the map.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class CheckedMapPutAll {
    static Map checked(Map inner) {
        return Collections.checkedMap(inner, String.class, Integer.class);
    }

    static Map checkedNavigable(TreeMap inner) {
        return Collections.checkedNavigableMap(inner, String.class, Integer.class);
    }

    /** Prints how putAll ended, and the inner map afterwards. */
    static void run(String label, Map view, Map inner, Map argument) {
        try {
            view.putAll(argument);
            System.out.println(label + ": returned " + inner);
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e.getClass().getName() + " " + inner);
        }
    }

    static Map ordered(Object... keysAndValues) {
        Map m = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            m.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return m;
    }

    static Map.Entry entry(Object key, Object value) {
        return new AbstractMap.SimpleEntry<>(key, value);
    }

    /** A map that gives the listed entries in order, whether or not their keys are equal. */
    static final class Listed extends AbstractMap<Object, Object> {
        private final List<Map.Entry<Object, Object>>[] walks;
        private int walk;

        /** Each walk gives the next list, and the last list once they run out. */
        Listed(List<Map.Entry<Object, Object>>... walks) {
            this.walks = walks;
        }

        @Override
        public Set<Map.Entry<Object, Object>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<Object, Object>> iterator() {
                    List<Map.Entry<Object, Object>> list = walks[Math.min(walk++, walks.length - 1)];
                    return list.iterator();
                }

                @Override
                public int size() {
                    return walks[0].size();
                }
            };
        }
    }

    /** An entry whose key or value is of the wrong type from the given call of its getter on. */
    static final class Turning implements Map.Entry<Object, Object> {
        private int keyCalls;
        private int valueCalls;

        Turning(int keyFrom, int valueFrom) {
            this.keyCalls = -keyFrom;
            this.valueCalls = -valueFrom;
        }

        @Override
        public Object getKey() {
            return ++keyCalls >= 0 ? (Object) 7 : "t";
        }

        @Override
        public Object getValue() {
            return ++valueCalls >= 0 ? (Object) "seven" : 7;
        }

        @Override
        public Object setValue(Object value) {
            throw new UnsupportedOperationException();
        }
    }

    static final class Unhashable implements Comparable<Unhashable> {
        private final String name;

        Unhashable(String name) {
            this.name = name;
        }

        @Override
        public int compareTo(Unhashable o) {
            return name.compareTo(o.name);
        }

        @Override
        public int hashCode() {
            throw new IllegalStateException("hashCode");
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static void unchanged() {
        Map[] arguments = {
            ordered("a", 1, "b", "two", "c", 3),
            ordered("a", 1, "b", 2, "c", "three"),
            ordered("a", 1, 2, 2),
            ordered("a", 1, null, "x"),
            ordered("a", 1, 2, null),
        };
        for (Map argument : arguments) {
            Map hash = new HashMap<>(Map.of("z", 0));
            run("hash", checked(hash), hash, argument);
            Map linked = new LinkedHashMap<>();
            run("linked", checked(linked), linked, argument);
            TreeMap tree = new TreeMap<>(Map.of("a", 0));
            run("tree", checked(tree), tree, argument);
            TreeMap navigable = new TreeMap<>(Map.of("a", 0));
            run("navigable", checkedNavigable(navigable), navigable, argument);
        }
    }

    static void accepted() {
        Map linked = new LinkedHashMap<>(Map.of("b", 0));
        run("order", checked(linked), linked, ordered("c", 3, "b", 2, "a", 1));
        Map nulls = new LinkedHashMap<>();
        run("nulls", checked(nulls), nulls, ordered("a", null, null, 2));
        TreeMap tree = new TreeMap<>();
        run("null key into tree", checked(tree), tree, ordered("a", 1, null, 2, "b", 3));
        Map empty = new HashMap<>();
        run("empty", checked(empty), empty, new HashMap<>());
        run("null argument", checked(empty), empty, null);
        TreeMap navigable = new TreeMap<>();
        run("navigable null argument", checkedNavigable(navigable), navigable, null);
        Map filled = new LinkedHashMap<>(Map.of("a", 1));
        run("unmodifiable", checked(Collections.unmodifiableMap(filled)), filled, ordered("b", 2));
        Map target = new LinkedHashMap<>();
        run("checked argument", checked(target), target, checked(ordered("b", 2, "a", 1)));
    }

    static void everyMapping() {
        List<Map.Entry<Object, Object>> repeated = List.of(entry("a", 1), entry("b", 2), entry("a", 3));
        Map linked = new LinkedHashMap<>();
        run("equal keys", checked(linked), linked, new Listed(repeated));
        TreeMap navigable = new TreeMap<>();
        run("navigable equal keys", checkedNavigable(navigable), navigable, new Listed(repeated));

        Map identities = new IdentityHashMap<>();
        identities.put(new String("same"), 1);
        identities.put(new String("same"), 1);
        Map merged = new HashMap<>();
        run("identity argument", checked(merged), merged, identities);
        Map kept = new IdentityHashMap<>();
        checked(kept).putAll(identities);
        System.out.println("identity into identity: " + kept.size());

        TreeMap tree = new TreeMap<>();
        Map view = Collections.checkedMap(tree, Unhashable.class, Integer.class);
        run("unhashable", view, tree,
                new Listed(List.of(entry(new Unhashable("b"), 2), entry(new Unhashable("a"), 1))));
    }

    /** Whatever putAll does with such an argument, only the right types may be in the map. */
    static void clean(String label, Map argument) {
        Map<Object, Object> inner = new LinkedHashMap<>();
        try {
            checked(inner).putAll(argument);
        } catch (ClassCastException refused) {
            // A refusal is fine; the types in the map are what is printed.
        }
        boolean right = true;
        for (Map.Entry<Object, Object> e : inner.entrySet()) {
            right &= e.getKey() instanceof String && e.getValue() instanceof Integer;
        }
        System.out.println(label + ": right types " + right);
    }

    static void changing() {
        List<Map.Entry<Object, Object>> good = List.of(entry("a", 1), entry("b", 2));
        List<Map.Entry<Object, Object>> badKey = List.of(entry("a", 1), entry(2, 2));
        List<Map.Entry<Object, Object>> badValue = List.of(entry("a", 1), entry("b", "two"));
        List<Map.Entry<Object, Object>> longer = List.of(entry("a", 1), entry("b", 2), entry(3, "c"));
        clean("bad key on a later walk", new Listed(good, badKey));
        clean("bad value on a later walk", new Listed(good, badValue));
        clean("more entries on a later walk", new Listed(good, longer));
        for (int from = 1; from <= 4; from++) {
            clean("key turns at call " + from, new Listed(List.of(new Turning(from, 100))));
            clean("value turns at call " + from, new Listed(List.of(new Turning(100, from))));
        }
    }

    public static void main(String[] args) {
        unchanged();
        accepted();
        everyMapping();
        changing();
    }
}
