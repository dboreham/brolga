import java.io.Serializable;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Queue;
import java.util.RandomAccess;
import java.util.SequencedCollection;
import java.util.SequencedMap;
import java.util.SequencedSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.Supplier;

/** Which collection interfaces every view of a sorted map has, and what the views do. */
public class SortedMapViewKinds {
    static String kinds(Object o) {
        StringBuilder out = new StringBuilder();
        if (o instanceof Collection<?>) {
            out.append(" Collection");
        }
        if (o instanceof SequencedCollection<?>) {
            out.append(" SequencedCollection");
        }
        if (o instanceof Set<?>) {
            out.append(" Set");
        }
        if (o instanceof SequencedSet<?>) {
            out.append(" SequencedSet");
        }
        if (o instanceof SortedSet<?>) {
            out.append(" SortedSet");
        }
        if (o instanceof NavigableSet<?>) {
            out.append(" NavigableSet");
        }
        if (o instanceof List<?>) {
            out.append(" List");
        }
        if (o instanceof Queue<?>) {
            out.append(" Queue");
        }
        if (o instanceof Deque<?>) {
            out.append(" Deque");
        }
        if (o instanceof RandomAccess) {
            out.append(" RandomAccess");
        }
        return out.toString();
    }

    static void view(String name, Supplier<Object> get) {
        try {
            Object o = get.get();
            StringBuilder line = new StringBuilder(name).append(':').append(kinds(o));
            line.append(' ').append(o);
            if (o instanceof SequencedCollection<?> s && !s.isEmpty()) {
                line.append(" first ").append(s.getFirst()).append(" last ").append(s.getLast())
                        .append(" reversed").append(kinds(s.reversed())).append(' ')
                        .append(s.reversed());
            }
            System.out.println(line);
        } catch (RuntimeException e) {
            System.out.println(name + ": " + e.getClass().getSimpleName());
        }
    }

    static void map(String name, Supplier<Map<Integer, String>> make) {
        System.out.println("== " + name);
        Map<Integer, String> map = make.get();
        view("keySet", map::keySet);
        view("values", map::values);
        view("entrySet", map::entrySet);
        if (map instanceof SequencedMap<Integer, String> s) {
            view("sequencedKeySet", s::sequencedKeySet);
            view("sequencedValues", s::sequencedValues);
            view("sequencedEntrySet", s::sequencedEntrySet);
            // LinkedHashMap makes a new entry set for each sequencedEntrySet() here.
            if (!name.contains("LinkedHashMap")) {
                System.out.println("as plain " + ((Object) s.sequencedKeySet() == s.keySet()) + " "
                    + ((Object) s.sequencedValues() == s.values()) + " "
                    + ((Object) s.sequencedEntrySet() == s.entrySet()));
            }
        }
        if (map instanceof NavigableMap<Integer, String> n) {
            view("navigableKeySet", n::navigableKeySet);
            view("descendingKeySet", n::descendingKeySet);
        }
        System.out.println("same " + (map.keySet() == map.keySet()) + " "
                + map.values().equals(map.values()) + " " + map.entrySet().equals(map.entrySet()));
    }

    static void changes(String name, Supplier<Map<Integer, String>> make) {
        System.out.println("== changes " + name);
        for (String which : new String[] {"values", "entrySet", "sequencedValues",
                "sequencedEntrySet"}) {
            Map<Integer, String> map = make.get();
            SequencedMap<Integer, String> sequenced = (SequencedMap<Integer, String>) map;
            Collection<?> c = switch (which) {
                case "values" -> map.values();
                case "entrySet" -> map.entrySet();
                case "sequencedValues" -> sequenced.sequencedValues();
                default -> sequenced.sequencedEntrySet();
            };
            try {
                Object first = c.iterator().next();
                System.out.println(which + " contains " + c.contains(first) + " remove "
                        + c.remove(first) + " " + map);
                Iterator<?> it = c.iterator();
                it.next();
                it.remove();
                System.out.println(which + " iterator remove " + map + " size " + c.size());
                if (c instanceof SequencedCollection<?> s) {
                    System.out.println(which + " removeLast " + s.removeLast() + " " + map);
                }
                c.clear();
                System.out.println(which + " cleared " + map + " " + c.isEmpty());
            } catch (RuntimeException e) {
                System.out.println(which + " " + e.getClass().getSimpleName());
            }
        }
    }

    static <M extends Map<Integer, String>> M filled(M map) {
        for (int i = 1; i <= 6; i++) {
            map.put(i, "v" + i);
        }
        return map;
    }

    static TreeMap<Integer, String> tree() {
        return filled(new TreeMap<>());
    }

    public static void main(String[] args) {
        map("TreeMap", () -> tree());
        map("empty TreeMap", TreeMap::new);
        map("subMap", () -> tree().subMap(2, true, 5, true));
        map("subMap by two keys", () -> tree().subMap(2, 5));
        map("headMap", () -> tree().headMap(4));
        map("tailMap", () -> tree().tailMap(3));
        map("descendingMap", () -> tree().descendingMap());
        map("reversed", () -> tree().reversed());
        map("head of tail", () -> tree().tailMap(2, true).headMap(5, true));
        map("descending subMap", () -> tree().subMap(2, true, 5, true).descendingMap());
        map("unmodifiableSortedMap", () -> Collections.unmodifiableSortedMap(tree()));
        map("unmodifiableNavigableMap", () -> Collections.unmodifiableNavigableMap(tree()));
        map("unmodifiableSequencedMap", () -> Collections.unmodifiableSequencedMap(tree()));
        map("unmodifiableSequencedMap of a LinkedHashMap",
                () -> Collections.unmodifiableSequencedMap(filled(new LinkedHashMap<>())));
        map("unmodifiableMap", () -> Collections.unmodifiableMap(tree()));
        map("synchronizedSortedMap", () -> Collections.synchronizedSortedMap(tree()));
        map("synchronizedNavigableMap", () -> Collections.synchronizedNavigableMap(tree()));
        map("checkedSortedMap",
                () -> Collections.checkedSortedMap(tree(), Integer.class, String.class));
        map("checkedNavigableMap",
                () -> Collections.checkedNavigableMap(tree(), Integer.class, String.class));
        map("unmodifiable subMap",
                () -> Collections.unmodifiableSortedMap(tree().subMap(2, 5)));
        map("ConcurrentSkipListMap", () -> filled(new ConcurrentSkipListMap<>()));
        map("skip list subMap", () -> filled(new ConcurrentSkipListMap<Integer, String>())
                .subMap(2, 5));
        map("emptySortedMap", Collections::emptySortedMap);
        map("emptyNavigableMap", Collections::emptyNavigableMap);
        map("LinkedHashMap", () -> filled(new LinkedHashMap<>()));

        changes("TreeMap", () -> tree());
        changes("subMap", () -> tree().subMap(2, true, 5, true));
        changes("descendingMap", () -> tree().descendingMap());
        changes("unmodifiable", () -> Collections.unmodifiableSortedMap(tree()));
    }
}
