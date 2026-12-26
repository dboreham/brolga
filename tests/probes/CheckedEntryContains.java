import java.util.*;

/** What contains(Object) of a checkedSortedMap's entry set answers, and what the map holds after. */
public class CheckedEntryContains {
    static Map.Entry<Object, Object> e(Object k, Object v) {
        return new AbstractMap.SimpleEntry<>(k, v);
    }

    static String answer(Set<?> set, Object argument) {
        try {
            return String.valueOf(set.contains(argument));
        } catch (RuntimeException x) {
            return "!! " + x.getClass().getSimpleName();
        }
    }

    @SuppressWarnings("unchecked")
    static void arguments(String name, Comparator<String> order, boolean empty) {
        Object[] cases = {
            null, "a", e("a", "1"), e("a", "2"), e("z", "1"), e("A", "1"), e(null, "1"), e("a", null),
            e("n", null), e(5, "1"), e("a", 5), e(null, null)};
        TreeMap<String, String> tree = new TreeMap<>(order);
        if (!empty) {
            tree.put("a", "1");
            tree.put("n", null);
        }
        var checked = Collections.checkedSortedMap(tree, String.class, String.class);
        for (Object c : cases) {
            System.out.println(name + (empty ? " empty " : " ") + c + ": plain " + answer(tree.entrySet(), c)
                    + ", checked " + answer(checked.entrySet(), c)
                    + ", plain head " + answer(tree.headMap("m").entrySet(), c)
                    + ", checked head " + answer(checked.headMap("m").entrySet(), c));
        }
    }

    /** A sorted map whose entry set walks, asking the argument, or its own entry, whether equal. */
    static final class Walked extends TreeMap<Integer, Object> {
        final boolean argumentFirst;
        Walked(boolean argumentFirst) {
            this.argumentFirst = argumentFirst;
            put(1, "v1");
            put(3, "v3");
        }
        @Override
        public Set<Map.Entry<Integer, Object>> entrySet() {
            Set<Map.Entry<Integer, Object>> in = super.entrySet();
            return new AbstractSet<>() {
                public int size() { return in.size(); }
                public Iterator<Map.Entry<Integer, Object>> iterator() { return in.iterator(); }
                @Override
                public boolean contains(Object o) {
                    for (Map.Entry<Integer, Object> own : in) {
                        if (argumentFirst ? o.equals(own) : own.equals(o)) {
                            return true;
                        }
                    }
                    return false;
                }
            };
        }
    }

    /** An entry whose equals stores an Integer in what it is given, then answers as documented. */
    static final class Writer extends AbstractMap.SimpleEntry<Object, Object> {
        Writer(Object key, Object value) {
            super(key, value);
        }
        @SuppressWarnings("unchecked")
        @Override
        public boolean equals(Object o) {
            try {
                ((Map.Entry<Object, Object>) o).setValue(2);
            } catch (UnsupportedOperationException | ClassCastException x) {
                // Refused.
            }
            return super.equals(o);
        }
        @Override
        public int hashCode() {
            return super.hashCode();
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
            for (String value : new String[] {"v3", "x"}) {
                for (boolean checked : new boolean[] {false, true}) {
                    Walked walked = new Walked(argumentFirst);
                    Map<?, ?> map = checked
                            ? Collections.checkedSortedMap((SortedMap) walked, Integer.class, String.class) : walked;
                    String answer = answer(map.entrySet(), new Writer(3, value));
                    boolean typed = walked.values().stream().allMatch(v -> v instanceof String);
                    System.out.println((checked ? "checked" : "plain")
                            + (argumentFirst ? " argument first" : " own first")
                            + " " + value + " -> " + answer + ", typed " + typed);
                }
            }
        }
    }
}
