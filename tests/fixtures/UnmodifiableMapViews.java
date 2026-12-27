import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.SequencedCollection;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Writes through the sequenced views of unmodifiable sorted, navigable and sequenced maps, and through
 * the arguments of an unmodifiable entry set's queries.
 */
public class UnmodifiableMapViews {
    static void attempt(String label, Runnable action) {
        try {
            action.run();
            System.out.println(label + " allowed");
        } catch (RuntimeException e) {
            System.out.println(label + " " + e.getClass().getName() + " " + e.getMessage());
        }
    }

    static void view(String label, Supplier<SequencedCollection<?>> view) {
        attempt(label + " removeFirst", () -> view.get().removeFirst());
        attempt(label + " removeLast", () -> view.get().removeLast());
        attempt(label + " reversed removeFirst", () -> view.get().reversed().removeFirst());
        attempt(label + " reversed removeLast", () -> view.get().reversed().removeLast());
        attempt(label + " getFirst", () -> System.out.println(view.get().getFirst()));
        attempt(label + " getLast", () -> System.out.println(view.get().getLast()));
        attempt(label + " reversed getFirst", () -> System.out.println(view.get().reversed().getFirst()));
        attempt(label + " clear", () -> view.get().clear());
        attempt(label + " removeIf", () -> view.get().removeIf(x -> true));
    }

    static void views(String label, SequencedMap<Integer, String> map) {
        view(label + " keys", map::sequencedKeySet);
        view(label + " entries", map::sequencedEntrySet);
        view(label + " values", map::sequencedValues);
        attempt(label + " reversed keys removeFirst", () -> map.reversed().sequencedKeySet().removeFirst());
        attempt(label + " reversed entries removeLast", () -> map.reversed().sequencedEntrySet().removeLast());
        attempt(label + " reversed values removeFirst", () -> map.reversed().sequencedValues().removeFirst());
        attempt(label + " putFirst", () -> map.putFirst(1, "a"));
    }

    static TreeMap<Integer, String> source(boolean full) {
        TreeMap<Integer, String> map = new TreeMap<>();
        if (full) {
            map.put(1, "a");
            map.put(2, "b");
            map.put(3, "c");
        }
        return map;
    }

    /** A map whose entry set is a plain AbstractSet, which asks the argument of contains whether it equals an entry. */
    static final class PlainEntries extends AbstractMap<String, Integer> {
        final Map<String, Integer> items = new LinkedHashMap<>(Map.of("a", 1));

        @Override
        public Set<Map.Entry<String, Integer>> entrySet() {
            return new AbstractSet<>() {
                public Iterator<Map.Entry<String, Integer>> iterator() {
                    return items.entrySet().iterator();
                }

                public int size() {
                    return items.size();
                }
            };
        }
    }

    /** An entry whose equals writes to whatever entry it is handed. */
    static final class Writer implements Map.Entry<String, Integer> {
        public String getKey() {
            return "a";
        }

        public Integer getValue() {
            return 1;
        }

        public Integer setValue(Integer value) {
            return null;
        }

        @SuppressWarnings("unchecked")
        @Override
        public boolean equals(Object o) {
            if (o instanceof Map.Entry<?, ?> entry) {
                attempt("write through equals", () -> ((Map.Entry<String, Integer>) entry).setValue(99));
            }
            return false;
        }

        @Override
        public int hashCode() {
            return 0;
        }
    }

    /** No argument of an entry set's contains, containsAll or equals is handed an entry it can write to. */
    static void entryArguments() {
        PlainEntries map = new PlainEntries();
        Set<Map.Entry<String, Integer>> entries = Collections.unmodifiableMap(map).entrySet();
        System.out.println("contains " + entries.contains(new Writer()) + " " + entries.contains(null)
                + " " + entries.contains("a"));
        System.out.println("containsAll " + entries.containsAll(List.of(new Writer())) + " "
                + entries.containsAll(List.of("a")) + " " + entries.containsAll(List.of()));
        try {
            entries.containsAll(null);
        } catch (NullPointerException e) {
            System.out.println("containsAll null NullPointerException");
        }
        System.out.println("equals " + entries.equals(new HashSet<>(List.of(Map.entry("a", 1)))) + " "
                + entries.equals(entries) + " " + entries.equals(null) + " " + entries.equals(List.of())
                + " " + entries.equals(Set.of()));
        System.out.println("equals writer " + entries.equals(new AbstractSet<Object>() {
            public Iterator<Object> iterator() {
                return List.<Object>of(new Writer()).iterator();
            }

            public int size() {
                return 1;
            }
        }));
        System.out.println(map.items);
    }

    public static void main(String[] args) {
        entryArguments();
        for (boolean full : new boolean[] {false, true}) {
            String name = full ? "full" : "empty";
            SortedMap<Integer, String> sorted = Collections.unmodifiableSortedMap(source(full));
            views(name + " sorted", sorted);
            views(name + " sorted headMap(0)", (SequencedMap<Integer, String>) sorted.headMap(0));
            views(name + " sorted headMap(2)", (SequencedMap<Integer, String>) sorted.headMap(2));
            views(name + " sorted tailMap(99)", (SequencedMap<Integer, String>) sorted.tailMap(99));
            views(name + " sorted tailMap(2)", (SequencedMap<Integer, String>) sorted.tailMap(2));
            views(name + " sorted subMap(5, 6)", (SequencedMap<Integer, String>) sorted.subMap(5, 6));
            views(name + " sorted subMap(1, 3)", (SequencedMap<Integer, String>) sorted.subMap(1, 3));
            views(name + " sorted reversed", sorted.reversed());
            NavigableMap<Integer, String> navigable = Collections.unmodifiableNavigableMap(source(full));
            views(name + " navigable", navigable);
            views(name + " navigable headMap(0, true)", navigable.headMap(0, true));
            views(name + " navigable tailMap(99, true)", navigable.tailMap(99, true));
            views(name + " navigable subMap(5, true, 6, true)", navigable.subMap(5, true, 6, true));
            views(name + " navigable subMap(5, 6)", navigable.subMap(5, 6));
            views(name + " navigable descendingMap", navigable.descendingMap());
            SequencedMap<Integer, String> sequenced = Collections.unmodifiableSequencedMap(source(full));
            views(name + " sequenced", sequenced);
            views(name + " sequenced reversed", sequenced.reversed());
        }
    }
}
