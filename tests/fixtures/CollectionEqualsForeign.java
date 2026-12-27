import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * equals and hashCode of every Set, Map and List in the library against one that holds null or an
 * element of another type, in both directions. T and F are answers, N and C a
 * NullPointerException and a ClassCastException.
 */
public class CollectionEqualsForeign {
    enum E { A, B }

    static final StringBuilder line = new StringBuilder();

    static void answer(Supplier<Boolean> call) {
        try {
            line.append(call.get() ? 'T' : 'F');
        } catch (NullPointerException e) {
            line.append('N');
        } catch (ClassCastException e) {
            line.append('C');
        } catch (RuntimeException e) {
            line.append(e.getClass().getSimpleName());
        }
    }

    static String hash(Object o) {
        try {
            return String.valueOf(o.hashCode());
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    /** The hash code of an enum constant differs between runs. */
    static void walk(String name, Object subject, List<?> others, boolean stable) {
        line.setLength(0);
        for (Object other : others) {
            answer(() -> subject.equals(other));
            answer(() -> other.equals(subject));
            line.append(' ');
        }
        System.out.println(name + ": " + line + (stable ? "# " + hash(subject) : ""));
    }

    @SafeVarargs
    static <T> Set<T> hashed(T... elements) {
        return new HashSet<>(Arrays.asList(elements));
    }

    static <K, V> Map.Entry<K, V> entry(K key, V value) {
        return new AbstractMap.SimpleEntry<>(key, value);
    }

    static <K, V> Map<K, V> mapOf(K key, V value) {
        Map<K, V> map = new HashMap<>();
        map.put(key, value);
        return map;
    }

    static <K, V> Map<K, V> mapOf(K key, V value, K second, V other) {
        Map<K, V> map = mapOf(key, value);
        map.put(second, other);
        return map;
    }

    static <T extends Set<String>> T fill(T set) {
        set.add("a");
        set.add("b");
        return set;
    }

    static <T extends Map<String, String>> T fill(T map) {
        map.put("a", "x");
        map.put("b", "y");
        return map;
    }

    static List<Object> otherSets() {
        List<Object> others = new ArrayList<>();
        others.add(hashed("a", "b"));
        others.add(hashed((Object) null));
        others.add(hashed(5));
        others.add(hashed("a", null));
        others.add(hashed("a", 5));
        others.add(hashed(null, "c"));
        others.add(Collections.singleton(null));
        others.add(new TreeSet<>(List.of(5)));
        others.add(new TreeSet<>(List.of(5, 6)));
        others.add(Set.of(5, 6));
        others.add(EnumSet.of(E.A));
        return others;
    }

    static List<Object> otherEntrySets() {
        List<Object> others = new ArrayList<>();
        others.add(hashed(entry("a", "x"), entry("b", "y")));
        others.add(hashed((Object) null));
        others.add(hashed("a"));
        others.add(hashed(entry("a", "x"), null));
        others.add(hashed(entry("a", "x"), entry((String) null, "y")));
        others.add(hashed(entry("a", "x"), entry("b", (String) null)));
        others.add(hashed(entry("a", "x"), entry(5, "y")));
        others.add(hashed(entry("a", "x"), entry("b", 5)));
        others.add(hashed(entry((Object) null, (Object) null)));
        others.add(hashed(entry(5, 5)));
        return others;
    }

    static void sets() {
        Map<String, Set<?>> sets = new LinkedHashMap<>();
        sets.put("HashSet", fill(new HashSet<>()));
        sets.put("LinkedHashSet", fill(new LinkedHashSet<>()));
        sets.put("LinkedHashSet.reversed", fill(new LinkedHashSet<>()).reversed());
        sets.put("TreeSet", fill(new TreeSet<>()));
        sets.put("TreeSet.reverseOrder", fill(new TreeSet<String>(Comparator.reverseOrder())));
        sets.put("TreeSet.nullsFirst", fill(new TreeSet<String>(Comparator.nullsFirst(Comparator.naturalOrder()))));
        sets.put("TreeSet.subSet", fill(new TreeSet<>()).subSet("a", true, "z", true));
        sets.put("TreeSet.headSet", fill(new TreeSet<>()).headSet("z"));
        sets.put("TreeSet.tailSet", fill(new TreeSet<>()).tailSet("a"));
        sets.put("TreeSet.descendingSet", fill(new TreeSet<>()).descendingSet());
        sets.put("TreeSet.reversed", fill(new TreeSet<>()).reversed());
        sets.put("SkipListSet", fill(new ConcurrentSkipListSet<>()));
        sets.put("SkipListSet.subSet", fill(new ConcurrentSkipListSet<>()).subSet("a", true, "z", true));
        sets.put("SkipListSet.descendingSet", fill(new ConcurrentSkipListSet<>()).descendingSet());
        sets.put("CopyOnWriteArraySet", fill(new CopyOnWriteArraySet<>()));
        sets.put("newKeySet", fill(ConcurrentHashMap.newKeySet()));
        sets.put("ConcurrentHashMap.keySet(v)", fill(new ConcurrentHashMap<String, String>().keySet("v")));
        sets.put("Set.of", Set.of("a", "b"));
        sets.put("Set.of 3", Set.of("a", "b", "c"));
        sets.put("Set.copyOf", Set.copyOf(List.of("a", "b")));
        sets.put("toSet", Stream.of("a", "b").collect(Collectors.toSet()));
        sets.put("toUnmodifiableSet", Stream.of("a", "b").collect(Collectors.toUnmodifiableSet()));
        sets.put("emptySet", Collections.emptySet());
        sets.put("Set.of 0", Set.of());
        sets.put("emptySortedSet", Collections.emptySortedSet());
        sets.put("emptyNavigableSet", Collections.emptyNavigableSet());
        sets.put("singleton", Collections.singleton("a"));
        sets.put("Set.of 1", Set.of("a"));
        sets.put("unmodifiableSet", Collections.unmodifiableSet(fill(new HashSet<>())));
        sets.put("unmodifiableSet of TreeSet", Collections.unmodifiableSet(fill(new TreeSet<>())));
        sets.put("unmodifiableSortedSet", Collections.unmodifiableSortedSet(fill(new TreeSet<>())));
        sets.put("unmodifiableNavigableSet", Collections.unmodifiableNavigableSet(fill(new TreeSet<>())));
        sets.put("unmodifiableSequencedSet", Collections.unmodifiableSequencedSet(fill(new LinkedHashSet<>())));
        sets.put("synchronizedSet", Collections.synchronizedSet(fill(new TreeSet<>())));
        sets.put("synchronizedSortedSet", Collections.synchronizedSortedSet(fill(new TreeSet<>())));
        sets.put("synchronizedNavigableSet", Collections.synchronizedNavigableSet(fill(new TreeSet<>())));
        sets.put("checkedSet", Collections.checkedSet(fill(new TreeSet<>()), String.class));
        sets.put("checkedSortedSet", Collections.checkedSortedSet(fill(new TreeSet<>()), String.class));
        sets.put("checkedNavigableSet", Collections.checkedNavigableSet(fill(new TreeSet<>()), String.class));
        sets.put("setFromMap Hash", fill(Collections.newSetFromMap(new HashMap<>())));
        sets.put("setFromMap Tree", fill(Collections.newSetFromMap(new TreeMap<>())));
        sets.put("setFromMap Identity", fill(Collections.newSetFromMap(new IdentityHashMap<>())));
        sets.put("setFromMap Weak", fill(Collections.newSetFromMap(new WeakHashMap<>())));
        sets.put("setFromMap Concurrent", fill(Collections.newSetFromMap(new ConcurrentHashMap<>())));
        sets.put("setFromMap SkipList", fill(Collections.newSetFromMap(new ConcurrentSkipListMap<>())));
        sets.put("sequencedSetFromMap", fill(Collections.newSequencedSetFromMap(new LinkedHashMap<>())));
        List<Object> others = otherSets();
        sets.forEach((name, set) -> walk(name, set, others, !name.contains("Identity")));
        walk("EnumSet", EnumSet.of(E.A, E.B), others, false);
        walk("EnumSet empty", EnumSet.noneOf(E.class), others, false);
    }

    static Map<String, Map<String, String>> maps() {
        Map<String, Map<String, String>> maps = new LinkedHashMap<>();
        maps.put("HashMap", fill(new HashMap<>()));
        maps.put("LinkedHashMap", fill(new LinkedHashMap<>()));
        maps.put("LinkedHashMap.reversed", fill(new LinkedHashMap<>()).reversed());
        maps.put("TreeMap", fill(new TreeMap<>()));
        maps.put("TreeMap.nullsFirst", fill(new TreeMap<String, String>(Comparator.nullsFirst(Comparator.naturalOrder()))));
        maps.put("TreeMap.subMap", fill(new TreeMap<>()).subMap("a", true, "z", true));
        maps.put("TreeMap.descendingMap", fill(new TreeMap<>()).descendingMap());
        maps.put("TreeMap.reversed", fill(new TreeMap<>()).reversed());
        maps.put("Hashtable", fill(new Hashtable<>()));
        Properties properties = new Properties();
        properties.put("a", "x");
        properties.put("b", "y");
        @SuppressWarnings({"unchecked", "rawtypes"})
        Map<String, String> asStrings = (Map) properties;
        maps.put("Properties", asStrings);
        maps.put("IdentityHashMap", fill(new IdentityHashMap<>()));
        maps.put("WeakHashMap", fill(new WeakHashMap<>()));
        maps.put("ConcurrentHashMap", fill(new ConcurrentHashMap<>()));
        maps.put("SkipListMap", fill(new ConcurrentSkipListMap<>()));
        maps.put("SkipListMap.subMap", fill(new ConcurrentSkipListMap<>()).subMap("a", true, "z", true));
        maps.put("SkipListMap.descendingMap", fill(new ConcurrentSkipListMap<>()).descendingMap());
        maps.put("Map.of", Map.of("a", "x", "b", "y"));
        maps.put("Map.of 1", Map.of("a", "x"));
        maps.put("Map.of 0", Map.of());
        maps.put("emptyMap", Collections.emptyMap());
        maps.put("emptySortedMap", Collections.emptySortedMap());
        maps.put("emptyNavigableMap", Collections.emptyNavigableMap());
        maps.put("singletonMap", Collections.singletonMap("a", "x"));
        maps.put("unmodifiableMap", Collections.unmodifiableMap(fill(new TreeMap<>())));
        maps.put("unmodifiableSortedMap", Collections.unmodifiableSortedMap(fill(new TreeMap<>())));
        maps.put("unmodifiableNavigableMap", Collections.unmodifiableNavigableMap(fill(new TreeMap<>())));
        maps.put("unmodifiableSequencedMap", Collections.unmodifiableSequencedMap(fill(new LinkedHashMap<>())));
        maps.put("synchronizedMap", Collections.synchronizedMap(fill(new TreeMap<>())));
        maps.put("synchronizedSortedMap", Collections.synchronizedSortedMap(fill(new TreeMap<>())));
        maps.put("synchronizedNavigableMap", Collections.synchronizedNavigableMap(fill(new TreeMap<>())));
        maps.put("checkedMap", Collections.checkedMap(fill(new TreeMap<>()), String.class, String.class));
        maps.put("checkedSortedMap", Collections.checkedSortedMap(fill(new TreeMap<>()), String.class, String.class));
        maps.put("checkedNavigableMap",
                Collections.checkedNavigableMap(fill(new TreeMap<>()), String.class, String.class));
        maps.put("AbstractMap", new AbstractMap<String, String>() {
            private final Map<String, String> held = fill(new TreeMap<>());

            @Override
            public Set<Map.Entry<String, String>> entrySet() {
                return held.entrySet();
            }
        });
        return maps;
    }

    static void mapsAndViews() {
        List<Object> others = new ArrayList<>();
        others.add(mapOf("a", "x", "b", "y"));
        others.add(mapOf(null, "x"));
        others.add(mapOf(5, "x"));
        others.add(mapOf("a", "x", null, "y"));
        others.add(mapOf("a", "x", "b", null));
        others.add(mapOf("a", "x", "c", null));
        others.add(mapOf("a", "x", 5, "y"));
        others.add(mapOf("a", "x", "b", 5));
        others.add(new TreeMap<>(Map.of(5, "x", 6, "y")));
        List<Object> sets = otherSets();
        List<Object> entrySets = otherEntrySets();
        maps().forEach((name, map) -> {
            // Identity hash codes differ between runs.
            boolean stable = !name.startsWith("Identity");
            walk(name, map, others, stable);
            walk(name + ".keySet", map.keySet(), sets, stable);
            walk(name + ".entrySet", map.entrySet(), entrySets, stable);
            // A collection's equals is its identity, so this only shows that nothing is thrown.
            walk(name + ".values", map.values(), List.of(List.of("x", "y")), false);
            if (map instanceof SequencedMap<String, String> sequenced) {
                walk(name + ".sequencedKeySet", sequenced.sequencedKeySet(), sets, true);
                walk(name + ".sequencedEntrySet", sequenced.sequencedEntrySet(), entrySets, true);
            }
            if (map instanceof NavigableMap<String, String> navigable) {
                walk(name + ".navigableKeySet", navigable.navigableKeySet(), sets, true);
                walk(name + ".descendingKeySet", navigable.descendingKeySet(), sets, true);
            }
        });
        EnumMap<E, String> enums = new EnumMap<>(E.class);
        enums.put(E.A, "x");
        enums.put(E.B, "y");
        // Without the last of the others, a TreeMap with Integer keys: the JVM's EnumMap.equals
        // lets its ClassCastException out, where Map's documentation has false.
        walk("EnumMap", enums, others.subList(0, others.size() - 1), false);
        walk("EnumMap.keySet", enums.keySet(), sets, false);
        walk("EnumMap.entrySet", enums.entrySet(), entrySets, false);
    }

    static <T extends Collection<String>> T add(T list) {
        list.add("a");
        list.add("b");
        return list;
    }

    static void lists() {
        Map<String, List<?>> lists = new LinkedHashMap<>();
        lists.put("ArrayList", add(new ArrayList<>()));
        lists.put("LinkedList", add(new LinkedList<>()));
        lists.put("LinkedList.reversed", add(new LinkedList<>()).reversed());
        lists.put("ArrayList.reversed", add(new ArrayList<>()).reversed());
        lists.put("subList", add(new ArrayList<>()).subList(0, 2));
        lists.put("Vector", add(new Vector<>()));
        lists.put("Vector.subList", add(new Vector<>()).subList(0, 2));
        lists.put("Stack", add(new Stack<>()));
        lists.put("CopyOnWriteArrayList", add(new CopyOnWriteArrayList<>()));
        lists.put("CopyOnWriteArrayList.subList", add(new CopyOnWriteArrayList<>()).subList(0, 2));
        lists.put("asList", Arrays.asList("a", "b"));
        lists.put("List.of", List.of("a", "b"));
        lists.put("List.of 1", List.of("a"));
        lists.put("emptyList", Collections.emptyList());
        lists.put("singletonList", Collections.singletonList("a"));
        lists.put("nCopies", Collections.nCopies(2, "a"));
        lists.put("unmodifiableList", Collections.unmodifiableList(add(new ArrayList<>())));
        lists.put("unmodifiableSequencedCollection",
                List.copyOf(Collections.unmodifiableSequencedCollection(add(new ArrayList<>()))));
        lists.put("synchronizedList", Collections.synchronizedList(add(new ArrayList<>())));
        lists.put("checkedList", Collections.checkedList(add(new ArrayList<>()), String.class));
        lists.put("toList", Stream.of("a", "b").toList());
        List<Object> others = new ArrayList<>();
        others.add(Arrays.asList("a", "b"));
        others.add(Arrays.asList((Object) null));
        others.add(Arrays.asList(5));
        others.add(Arrays.asList("a", null));
        others.add(Arrays.asList(null, "b"));
        others.add(Arrays.asList("a", 5));
        others.add(new LinkedList<>(Arrays.asList(null, null)));
        lists.forEach((name, list) -> walk(name, list, others, true));
    }

    static void nullsHeld() {
        List<Object> holders = new ArrayList<>();
        holders.add(hashed("a", null));
        holders.add(new LinkedHashSet<>(Arrays.asList("a", null)));
        holders.add(new CopyOnWriteArraySet<>(Arrays.asList("a", null)));
        holders.add(Collections.singleton(null));
        holders.add(Arrays.asList("a", null));
        holders.add(new ArrayList<>(Arrays.asList(null, "a")));
        holders.add(new LinkedList<>(Arrays.asList(null, "a")));
        holders.add(new Vector<>(Arrays.asList(null, "a")));
        holders.add(new CopyOnWriteArrayList<>(Arrays.asList(null, "a")));
        holders.add(Collections.singletonList(null));
        holders.add(mapOf(null, "x", "a", null));
        holders.add(mapOf(null, "x", "a", null).entrySet());
        holders.add(mapOf(null, "x", "a", null).keySet());
        holders.add(new LinkedHashMap<>(mapOf(null, "x", "a", null)));
        holders.add(Collections.singletonMap(null, null));
        holders.add(Collections.singletonMap(null, null).entrySet());
        holders.add(new IdentityHashMap<>(Collections.singletonMap(null, null)).keySet());
        for (int i = 0; i < holders.size(); i++) {
            Object held = holders.get(i);
            walk("null held " + i, held, List.of(held, hashed("a", null), Arrays.asList("a", null),
                    mapOf(null, "x", "a", null)), true);
        }
    }

    public static void main(String[] args) {
        sets();
        mapsAndViews();
        lists();
        nullsHeld();
    }
}
