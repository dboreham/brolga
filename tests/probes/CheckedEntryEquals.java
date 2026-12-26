import java.util.*;

/** What equals(Object) of a checkedSortedMap's entry answers, beside the answer of the map's own. */
public class CheckedEntryEquals {
    static Map.Entry<Object, Object> e(Object k, Object v) {
        return new AbstractMap.SimpleEntry<>(k, v);
    }

    /** An entry equal as documented, whose equals first tries to store an Integer in the other. */
    static final class Writing extends AbstractMap.SimpleEntry<Object, Object> {
        Writing(Object k, Object v) {
            super(k, v);
        }

        @SuppressWarnings("unchecked")
        @Override
        public boolean equals(Object o) {
            if (o instanceof Map.Entry) {
                try {
                    ((Map.Entry<Object, Object>) o).setValue(2);
                } catch (RuntimeException x) {
                    // A checked entry and an immutable one refuse.
                }
            }
            return super.equals(o);
        }
    }

    public static void main(String[] args) {
        var tree = new TreeMap<String, String>(Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER));
        tree.put(null, "0");
        tree.put("a", "1");
        tree.put("n", null);
        var plain = new ArrayList<>(tree.entrySet());
        var checked = new ArrayList<>(
                Collections.checkedSortedMap(tree, String.class, String.class).entrySet());
        var again = new ArrayList<>(
                Collections.checkedSortedMap(tree, String.class, String.class).entrySet());
        for (int i = 0; i < plain.size(); i++) {
            Object[] arguments = {
                null, "a=1", e(null, "0"), e(null, null), e("a", "1"), e("a", "2"), e("A", "1"),
                e("a", null), e("n", null), e("n", "1"), e(5, "1"), e("a", 5), Map.entry("a", "1"),
                plain.get(i), checked.get(i), again.get(i), checked.get((i + 1) % plain.size()),
                new Writing("a", "1")};
            for (int j = 0; j < arguments.length; j++) {
                Object argument = arguments[j];
                boolean answer = checked.get(i).equals(argument);
                System.out.println(plain.get(i) + " #" + j + " " + argument + ": plain "
                        + plain.get(i).equals(argument) + ", checked " + answer
                        + (answer ? ", same hash " + (checked.get(i).hashCode() == argument.hashCode()) : ""));
            }
        }
        System.out.println("map " + tree);
    }
}
