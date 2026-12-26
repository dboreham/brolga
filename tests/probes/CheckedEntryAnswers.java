import java.util.*;

/** The answers of equals of a checkedSortedMap's entry, and whether hashCode agrees. */
public class CheckedEntryAnswers {
    static Map.Entry<Object, Object> e(Object k, Object v) {
        return new AbstractMap.SimpleEntry<>(k, v);
    }

    public static void main(String[] args) {
        var tree = new TreeMap<String, String>(Comparator.nullsFirst(Comparator.<String>naturalOrder()));
        tree.put(null, "0");
        tree.put("a", "1");
        tree.put("n", null);
        var map = Collections.checkedSortedMap(tree, String.class, String.class);
        Object[] arguments = {
            null, "a=1", e(null, "0"), e(null, null), e("a", "1"), e("a", "2"), e("A", "1"),
            e("a", null), e("n", null), e("n", "1"), e(5, "1"), e("a", 5)};
        for (var entry : map.entrySet()) {
            for (Object argument : arguments) {
                boolean answer = entry.equals(argument);
                System.out.println(entry + " | " + argument + " -> " + answer
                        + (answer ? " hash " + (entry.hashCode() == argument.hashCode()) : ""));
            }
            System.out.println(entry + " | itself -> " + entry.equals(entry));
        }
        System.out.println(tree);
    }
}
