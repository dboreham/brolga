import java.util.*;
import java.util.function.*;

/** What remove(Object) of a checkedSortedMap's entry set gives, and what code of the program sees. */
public class CheckedEntryRemove {
    static final List<String> SEEN = new ArrayList<>();

    static void t(String label, Supplier<Object> action) {
        SEEN.clear();
        String result;
        try {
            result = String.valueOf(action.get());
        } catch (RuntimeException e) {
            result = "!! " + e.getClass().getSimpleName();
        }
        System.out.println(label + " -> " + result + " " + SEEN);
    }

    static Map.Entry<Object, Object> e(Object k, Object v) {
        return new AbstractMap.SimpleEntry<>(k, v);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void arguments(String name, Comparator<String> order, boolean empty) {
        Object[][] cases = {
            {"null", null}, {"string", "a"}, {"match", e("a", "1")}, {"other value", e("a", "2")},
            {"absent", e("z", "1")}, {"upper key", e("A", "1")}, {"null key", e(null, "1")},
            {"null value", e("a", null)}, {"null value held", e("n", null)}, {"wrong key", e(5, "1")},
            {"wrong value", e("a", 5)}, {"both null", e(null, null)}};
        for (Object[] c : cases) {
            for (boolean checked : new boolean[] {false, true}) {
                t(name + (empty ? " empty " : " ") + (checked ? "checked " : "plain ") + c[0], () -> {
                    TreeMap<String, String> tree = new TreeMap<>(order);
                    if (!empty) {
                        tree.put("a", "1");
                        tree.put("n", null);
                    }
                    Map<String, String> map = checked
                            ? Collections.checkedSortedMap(tree, String.class, String.class) : tree;
                    boolean answer = ((Set) map.entrySet()).remove(c[1]);
                    return answer + " " + tree;
                });
            }
        }
    }

    /** A sorted map whose entry set scans, asking the argument, or its own entry, whether equal. */
    static final class Scanned extends TreeMap<Integer, String> {
        final boolean argumentFirst;
        Scanned(boolean argumentFirst) { this.argumentFirst = argumentFirst; }
        @Override
        public Set<Map.Entry<Integer, String>> entrySet() {
            Set<Map.Entry<Integer, String>> in = super.entrySet();
            return new AbstractSet<>() {
                public int size() { return in.size(); }
                public Iterator<Map.Entry<Integer, String>> iterator() { return in.iterator(); }
                @Override
                public boolean remove(Object o) {
                    for (Iterator<Map.Entry<Integer, String>> i = in.iterator(); i.hasNext();) {
                        Map.Entry<Integer, String> own = i.next();
                        if (argumentFirst ? o.equals(own) : own.equals(o)) {
                            i.remove();
                            return true;
                        }
                    }
                    return false;
                }
            };
        }
    }

    /** An entry that stores an Integer through whatever its equals is given. */
    static final class Writer extends AbstractMap.SimpleEntry<Object, Object> {
        Writer() { super(1, "v1"); }
        @SuppressWarnings("unchecked")
        @Override
        public boolean equals(Object o) {
            try {
                ((Map.Entry<Object, Object>) o).setValue(2);
                SEEN.add("stored");
            } catch (RuntimeException x) {
                SEEN.add(x.getClass().getSimpleName());
            }
            return false;
        }
        @Override public int hashCode() { return 0; }
    }

    static final class Counted implements Map.Entry<Object, Object> {
        public Object getKey() { SEEN.add("getKey"); return 1; }
        public Object getValue() { SEEN.add("getValue"); return "v1"; }
        public Object setValue(Object v) { SEEN.add("setValue " + v); return null; }
    }

    record Value(String text) {
        @Override
        public boolean equals(Object o) {
            SEEN.add(text + ".equals(" + (o instanceof Value v ? v.text : "other") + ")");
            return o instanceof Value v && v.text.equals(text);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] args) {
        for (boolean empty : new boolean[] {false, true}) {
            arguments("natural", null, empty);
            arguments("ignoring case", String.CASE_INSENSITIVE_ORDER, empty);
            arguments("nulls first", Comparator.nullsFirst(Comparator.<String>naturalOrder()), empty);
        }
        for (boolean argumentFirst : new boolean[] {false, true}) {
            for (boolean checked : new boolean[] {false, true}) {
                String name = (checked ? "checked " : "plain ") + (argumentFirst ? "argument.equals" : "own.equals");
                Supplier<Scanned> make = () -> {
                    Scanned s = new Scanned(argumentFirst);
                    s.put(1, "v1");
                    s.put(3, "v3");
                    return s;
                };
                for (String which : new String[] {"writer", "match", "absent"}) {
                    t("scanned " + name + " " + which, () -> {
                        Scanned s = make.get();
                        Map<Integer, String> m = checked
                                ? Collections.checkedSortedMap(s, Integer.class, String.class) : s;
                        Object o = which.equals("writer") ? new Writer() : which.equals("match") ? e(3, "v3") : e(3, "x");
                        return ((Set) m.entrySet()).remove(o) + " " + s;
                    });
                }
            }
        }
        for (boolean empty : new boolean[] {false, true}) {
            t("tree writer" + (empty ? " empty" : ""), () -> {
                var tree = new TreeMap<Integer, String>();
                if (!empty) {
                    tree.put(1, "v1");
                }
                return Collections.checkedSortedMap(tree, Integer.class, String.class).entrySet().remove(new Writer()) + " " + tree;
            });
            t("counted" + (empty ? " empty" : ""), () -> {
                var tree = new TreeMap<Integer, String>();
                if (!empty) {
                    tree.put(1, "v1");
                }
                Set set = Collections.checkedSortedMap(tree, Integer.class, String.class).entrySet();
                return set.remove(new Counted()) + " " + tree;
            });
        }
        t("value equals", () -> {
            var tree = new TreeMap<Integer, Value>();
            tree.put(1, new Value("held"));
            return Collections.checkedSortedMap(tree, Integer.class, Value.class).entrySet()
                    .remove(Map.entry(1, new Value("asked"))) + " " + tree.size();
        });
        for (int key = 1; key <= 7; key++) {
            int k = key;
            t("own entry " + k, () -> {
                var tree = new TreeMap<Integer, String>();
                for (int i : new int[] {4, 2, 6, 1, 3, 5, 7}) {
                    tree.put(i, "v" + i);
                }
                var set = Collections.checkedSortedMap(tree, Integer.class, String.class).entrySet();
                for (var entry : set) {
                    if (entry.getKey() == k) {
                        return set.remove(entry) + " " + tree;
                    }
                }
                return "none";
            });
        }
    }
}
