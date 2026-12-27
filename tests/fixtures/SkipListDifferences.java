import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Where this library's ConcurrentSkipListMap and ConcurrentSkipListSet differ from OpenJDK 25 on
 * purpose.
 *
 * <p>Two subclasses override every public method the classes declare and count the overridden
 * methods that run during a call, beyond the call itself. Here some run in two calls, as on the
 * JVM: the map's clone, which asks entrySet, and the set's equals, which asks containsAll and so
 * the subclass's iterator and contains. No other declared method calls another, and a view works
 * on the mappings and not through the map.
 * OpenJDK 25 counts 61 of the 182 calls. Of the map: equals (9 calls), clone, descendingKeySet, subMap(from, to),
 * headMap(to) and tailMap(from) (1 each). Of its key set, values and entry set: every call made
 * here but toString (1 each, the sets' equals 2 and 6). Of a range and of the descending map:
 * get, containsKey, put, putIfAbsent, both replace, both remove, the removals through their
 * views (1 each), compute and merge (2 each), replaceAll (3) and the descending map's clear (7).
 * Of the set: equals (10, as here), subSet(from, to), headSet(to) and tailSet(from) (1 each), removeAll
 * (2), and removeFirst and removeLast (2 each). The last two are NavigableSet's there, which
 * documents that it asks isEmpty and then pollFirst or pollLast; here one poll decides. The
 * documentation states none of the others.
 *
 * <p>The spliterators of a range's views, of a descending view's and of a set's range report
 * what the documentation gives for the map's and the set's own: they are as ordered, as free of
 * nulls and as safe beside changes. OpenJDK 25 prints "ORDERED DISTINCT SORTED" for the four key
 * sets, nothing for the two values and "DISTINCT" for the two entry sets, whose comparator it
 * then refuses with IllegalStateException.
 *
 * <p>A spliterator looks for its first element when it is first used. OpenJDK 25's looks when
 * it is made and gives [] here.
 *
 * <p>An iterator's next that a comparison ended with an exception has given nothing, so the next
 * call gives that element. OpenJDK 25 has passed it and gives 40.
 *
 * <p>values().remove reports an element only when it removed it: an equals that removed the
 * mapping itself is searched past. OpenJDK 25 prints true.
 *
 * <p>removeAll and retainAll of the values and of the entry set remove a mapping only if the key
 * still has the value the collection was asked about, as their removeIf does here and on the
 * JVM. OpenJDK 25 removes what the key has by then and prints "true {2=b}" four times.
 */
public class SkipListDifferences {
    static int inside;
    static int entered;

    static int steps;

    /** Counts a step of a walk, which fails once it has taken more than any here needs. */
    static void step() {
        if (++steps > 100) {
            throw new AssertionError("a walk took more than 100 steps");
        }
    }

    static void enter() {
        entered++;
        inside++;
    }

    static int calls;
    static int callers;

    /**
     * Makes a call and counts it when more overridden methods ran than the call itself is: one
     * for a method of the subclass, none for a method of a view.
     */
    static void count(String method, int own, Runnable call) {
        entered = 0;
        steps = 0;
        try {
            call.run();
        } catch (UnsupportedOperationException | NoSuchElementException e) {
            // What the call is documented to throw; the count is of what it called first.
        }
        calls++;
        if (entered != own) {
            callers++;
            System.out.println(method + " called " + (entered - own));
        }
    }

    static final class Mapped extends ConcurrentSkipListMap<Integer, String> {
        private static final long serialVersionUID = 1;

        @Override
        public Mapped clone() {
            enter();
            try {
                return (Mapped) super.clone();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean containsKey(Object key) {
            enter();
            try {
                return super.containsKey(key);
            } finally {
                inside--;
            }
        }

        @Override
        public String get(Object key) {
            enter();
            try {
                return super.get(key);
            } finally {
                inside--;
            }
        }

        @Override
        public String getOrDefault(Object key, String defaultValue) {
            enter();
            try {
                return super.getOrDefault(key, defaultValue);
            } finally {
                inside--;
            }
        }

        @Override
        public String put(Integer key, String value) {
            enter();
            try {
                return super.put(key, value);
            } finally {
                inside--;
            }
        }

        @Override
        public String remove(Object key) {
            enter();
            try {
                return super.remove(key);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean containsValue(Object value) {
            enter();
            try {
                return super.containsValue(value);
            } finally {
                inside--;
            }
        }

        @Override
        public int size() {
            enter();
            try {
                return super.size();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean isEmpty() {
            enter();
            try {
                return super.isEmpty();
            } finally {
                inside--;
            }
        }

        @Override
        public void clear() {
            enter();
            try {
                super.clear();
            } finally {
                inside--;
            }
        }

        @Override
        public String computeIfAbsent(Integer key, Function<? super Integer, ? extends String> f) {
            enter();
            try {
                return super.computeIfAbsent(key, f);
            } finally {
                inside--;
            }
        }

        @Override
        public String computeIfPresent(Integer key, BiFunction<? super Integer, ? super String, ? extends String> f) {
            enter();
            try {
                return super.computeIfPresent(key, f);
            } finally {
                inside--;
            }
        }

        @Override
        public String compute(Integer key, BiFunction<? super Integer, ? super String, ? extends String> f) {
            enter();
            try {
                return super.compute(key, f);
            } finally {
                inside--;
            }
        }

        @Override
        public String merge(Integer key, String value, BiFunction<? super String, ? super String, ? extends String> f) {
            enter();
            try {
                return super.merge(key, value, f);
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> keySet() {
            enter();
            try {
                return super.keySet();
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> navigableKeySet() {
            enter();
            try {
                return super.navigableKeySet();
            } finally {
                inside--;
            }
        }

        @Override
        public Collection<String> values() {
            enter();
            try {
                return super.values();
            } finally {
                inside--;
            }
        }

        @Override
        public Set<Map.Entry<Integer, String>> entrySet() {
            enter();
            try {
                return super.entrySet();
            } finally {
                inside--;
            }
        }

        @Override
        public ConcurrentNavigableMap<Integer, String> descendingMap() {
            enter();
            try {
                return super.descendingMap();
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> descendingKeySet() {
            enter();
            try {
                return super.descendingKeySet();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean equals(Object o) {
            enter();
            try {
                return super.equals(o);
            } finally {
                inside--;
            }
        }

        @Override
        public String putIfAbsent(Integer key, String value) {
            enter();
            try {
                return super.putIfAbsent(key, value);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean remove(Object key, Object value) {
            enter();
            try {
                return super.remove(key, value);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean replace(Integer key, String oldValue, String newValue) {
            enter();
            try {
                return super.replace(key, oldValue, newValue);
            } finally {
                inside--;
            }
        }

        @Override
        public String replace(Integer key, String value) {
            enter();
            try {
                return super.replace(key, value);
            } finally {
                inside--;
            }
        }

        @Override
        public Comparator<? super Integer> comparator() {
            enter();
            try {
                return super.comparator();
            } finally {
                inside--;
            }
        }

        @Override
        public Integer firstKey() {
            enter();
            try {
                return super.firstKey();
            } finally {
                inside--;
            }
        }

        @Override
        public Integer lastKey() {
            enter();
            try {
                return super.lastKey();
            } finally {
                inside--;
            }
        }

        @Override
        public String putFirst(Integer key, String value) {
            enter();
            try {
                return super.putFirst(key, value);
            } finally {
                inside--;
            }
        }

        @Override
        public String putLast(Integer key, String value) {
            enter();
            try {
                return super.putLast(key, value);
            } finally {
                inside--;
            }
        }

        @Override
        public ConcurrentNavigableMap<Integer, String> subMap(Integer from, boolean fromInclusive, Integer to, boolean toInclusive) {
            enter();
            try {
                return super.subMap(from, fromInclusive, to, toInclusive);
            } finally {
                inside--;
            }
        }

        @Override
        public ConcurrentNavigableMap<Integer, String> headMap(Integer to, boolean inclusive) {
            enter();
            try {
                return super.headMap(to, inclusive);
            } finally {
                inside--;
            }
        }

        @Override
        public ConcurrentNavigableMap<Integer, String> tailMap(Integer from, boolean inclusive) {
            enter();
            try {
                return super.tailMap(from, inclusive);
            } finally {
                inside--;
            }
        }

        @Override
        public ConcurrentNavigableMap<Integer, String> subMap(Integer from, Integer to) {
            enter();
            try {
                return super.subMap(from, to);
            } finally {
                inside--;
            }
        }

        @Override
        public ConcurrentNavigableMap<Integer, String> headMap(Integer to) {
            enter();
            try {
                return super.headMap(to);
            } finally {
                inside--;
            }
        }

        @Override
        public ConcurrentNavigableMap<Integer, String> tailMap(Integer from) {
            enter();
            try {
                return super.tailMap(from);
            } finally {
                inside--;
            }
        }

        @Override
        public Map.Entry<Integer, String> lowerEntry(Integer key) {
            enter();
            try {
                return super.lowerEntry(key);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer lowerKey(Integer key) {
            enter();
            try {
                return super.lowerKey(key);
            } finally {
                inside--;
            }
        }

        @Override
        public Map.Entry<Integer, String> floorEntry(Integer key) {
            enter();
            try {
                return super.floorEntry(key);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer floorKey(Integer key) {
            enter();
            try {
                return super.floorKey(key);
            } finally {
                inside--;
            }
        }

        @Override
        public Map.Entry<Integer, String> ceilingEntry(Integer key) {
            enter();
            try {
                return super.ceilingEntry(key);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer ceilingKey(Integer key) {
            enter();
            try {
                return super.ceilingKey(key);
            } finally {
                inside--;
            }
        }

        @Override
        public Map.Entry<Integer, String> higherEntry(Integer key) {
            enter();
            try {
                return super.higherEntry(key);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer higherKey(Integer key) {
            enter();
            try {
                return super.higherKey(key);
            } finally {
                inside--;
            }
        }

        @Override
        public Map.Entry<Integer, String> firstEntry() {
            enter();
            try {
                return super.firstEntry();
            } finally {
                inside--;
            }
        }

        @Override
        public Map.Entry<Integer, String> lastEntry() {
            enter();
            try {
                return super.lastEntry();
            } finally {
                inside--;
            }
        }

        @Override
        public Map.Entry<Integer, String> pollFirstEntry() {
            enter();
            try {
                return super.pollFirstEntry();
            } finally {
                inside--;
            }
        }

        @Override
        public Map.Entry<Integer, String> pollLastEntry() {
            enter();
            try {
                return super.pollLastEntry();
            } finally {
                inside--;
            }
        }

        @Override
        public void forEach(BiConsumer<? super Integer, ? super String> action) {
            enter();
            try {
                super.forEach(action);
            } finally {
                inside--;
            }
        }

        @Override
        public void replaceAll(BiFunction<? super Integer, ? super String, ? extends String> f) {
            enter();
            try {
                super.replaceAll(f);
            } finally {
                inside--;
            }
        }
    }

    static final class Sorted extends ConcurrentSkipListSet<Integer> {
        private static final long serialVersionUID = 1;

        @Override
        public Sorted clone() {
            enter();
            try {
                return (Sorted) super.clone();
            } finally {
                inside--;
            }
        }

        @Override
        public int size() {
            enter();
            try {
                return super.size();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean isEmpty() {
            enter();
            try {
                return super.isEmpty();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean contains(Object o) {
            enter();
            try {
                return super.contains(o);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean add(Integer e) {
            enter();
            try {
                return super.add(e);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean remove(Object o) {
            enter();
            try {
                return super.remove(o);
            } finally {
                inside--;
            }
        }

        @Override
        public void clear() {
            enter();
            try {
                super.clear();
            } finally {
                inside--;
            }
        }

        @Override
        public Iterator<Integer> iterator() {
            enter();
            try {
                return super.iterator();
            } finally {
                inside--;
            }
        }

        @Override
        public Iterator<Integer> descendingIterator() {
            enter();
            try {
                return super.descendingIterator();
            } finally {
                inside--;
            }
        }

        @Override
        public boolean equals(Object o) {
            enter();
            try {
                return super.equals(o);
            } finally {
                inside--;
            }
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            enter();
            try {
                return super.removeAll(c);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer lower(Integer e) {
            enter();
            try {
                return super.lower(e);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer floor(Integer e) {
            enter();
            try {
                return super.floor(e);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer ceiling(Integer e) {
            enter();
            try {
                return super.ceiling(e);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer higher(Integer e) {
            enter();
            try {
                return super.higher(e);
            } finally {
                inside--;
            }
        }

        @Override
        public Integer pollFirst() {
            enter();
            try {
                return super.pollFirst();
            } finally {
                inside--;
            }
        }

        @Override
        public Integer pollLast() {
            enter();
            try {
                return super.pollLast();
            } finally {
                inside--;
            }
        }

        @Override
        public Comparator<? super Integer> comparator() {
            enter();
            try {
                return super.comparator();
            } finally {
                inside--;
            }
        }

        @Override
        public Integer first() {
            enter();
            try {
                return super.first();
            } finally {
                inside--;
            }
        }

        @Override
        public Integer last() {
            enter();
            try {
                return super.last();
            } finally {
                inside--;
            }
        }

        @Override
        public void addFirst(Integer e) {
            enter();
            try {
                super.addFirst(e);
            } finally {
                inside--;
            }
        }

        @Override
        public void addLast(Integer e) {
            enter();
            try {
                super.addLast(e);
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> subSet(Integer from, boolean fromInclusive, Integer to, boolean toInclusive) {
            enter();
            try {
                return super.subSet(from, fromInclusive, to, toInclusive);
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> headSet(Integer to, boolean inclusive) {
            enter();
            try {
                return super.headSet(to, inclusive);
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> tailSet(Integer from, boolean inclusive) {
            enter();
            try {
                return super.tailSet(from, inclusive);
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> subSet(Integer from, Integer to) {
            enter();
            try {
                return super.subSet(from, to);
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> headSet(Integer to) {
            enter();
            try {
                return super.headSet(to);
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> tailSet(Integer from) {
            enter();
            try {
                return super.tailSet(from);
            } finally {
                inside--;
            }
        }

        @Override
        public NavigableSet<Integer> descendingSet() {
            enter();
            try {
                return super.descendingSet();
            } finally {
                inside--;
            }
        }

        @Override
        public Spliterator<Integer> spliterator() {
            enter();
            try {
                return super.spliterator();
            } finally {
                inside--;
            }
        }
    }

    static void mapCalls() {
        Mapped m = new Mapped();
        Map<Integer, String> other = new HashMap<>();
        for (int k = 10; k <= 90; k += 10) {
            other.put(k, "v" + k);
        }
        count("map put", 1, () -> m.put(10, "v10"));
        for (int k = 20; k <= 90; k += 10) {
            int key = k;
            count("map putIfAbsent", 1, () -> m.putIfAbsent(key, "v" + key));
        }
        count("map get", 1, () -> m.get(10));
        count("map getOrDefault", 1, () -> m.getOrDefault(15, "none"));
        count("map containsKey", 1, () -> m.containsKey(10));
        count("map containsValue", 1, () -> m.containsValue("v90"));
        count("map size", 1, m::size);
        count("map isEmpty", 1, m::isEmpty);
        count("map equals", 1, () -> m.equals(other));
        count("map clone", 1, m::clone);
        count("map comparator", 1, m::comparator);
        count("map replace(key, value)", 1, () -> m.replace(10, "w10"));
        count("map replace(key, old, new)", 1, () -> m.replace(10, "w10", "v10"));
        count("map computeIfAbsent", 1, () -> m.computeIfAbsent(15, k -> "v15"));
        count("map computeIfPresent", 1, () -> m.computeIfPresent(15, (k, v) -> v + "!"));
        count("map compute", 1, () -> m.compute(15, (k, v) -> null));
        count("map merge", 1, () -> m.merge(10, "+", String::concat));
        count("map firstKey", 1, m::firstKey);
        count("map lastKey", 1, m::lastKey);
        count("map firstEntry", 1, m::firstEntry);
        count("map lastEntry", 1, m::lastEntry);
        count("map lowerEntry", 1, () -> m.lowerEntry(50));
        count("map lowerKey", 1, () -> m.lowerKey(50));
        count("map floorEntry", 1, () -> m.floorEntry(50));
        count("map floorKey", 1, () -> m.floorKey(50));
        count("map ceilingEntry", 1, () -> m.ceilingEntry(50));
        count("map ceilingKey", 1, () -> m.ceilingKey(50));
        count("map higherEntry", 1, () -> m.higherEntry(50));
        count("map higherKey", 1, () -> m.higherKey(50));
        count("map forEach", 1, () -> m.forEach((k, v) -> step()));
        count("map replaceAll", 1, () -> m.replaceAll((k, v) -> {
            step();
            return v + "'";
        }));
        count("map putFirst", 1, () -> m.putFirst(1, "v1"));
        count("map putLast", 1, () -> m.putLast(99, "v99"));
        count("map keySet", 1, m::keySet);
        count("map navigableKeySet", 1, m::navigableKeySet);
        count("map values", 1, m::values);
        count("map entrySet", 1, m::entrySet);
        count("map descendingMap", 1, m::descendingMap);
        count("map descendingKeySet", 1, m::descendingKeySet);
        count("map subMap(from, to)", 1, () -> m.subMap(20, 80));
        count("map subMap(from, inclusive, to, inclusive)", 1, () -> m.subMap(20, true, 80, true));
        count("map headMap(to)", 1, () -> m.headMap(80));
        count("map headMap(to, inclusive)", 1, () -> m.headMap(80, true));
        count("map tailMap(from)", 1, () -> m.tailMap(20));
        count("map tailMap(from, inclusive)", 1, () -> m.tailMap(20, false));
        count("map remove(key)", 1, () -> m.remove(10));
        count("map remove(key, value)", 1, () -> m.remove(20, "v20'"));
        count("map pollFirstEntry", 1, m::pollFirstEntry);
        count("map pollLastEntry", 1, m::pollLastEntry);

        NavigableSet<Integer> keys = m.keySet();
        Collection<String> values = m.values();
        Set<Map.Entry<Integer, String>> entries = m.entrySet();
        ConcurrentNavigableMap<Integer, String> range = m.subMap(30, true, 80, true);
        ConcurrentNavigableMap<Integer, String> descending = m.descendingMap();
        count("key set size", 0, keys::size);
        count("key set isEmpty", 0, keys::isEmpty);
        count("key set contains", 0, () -> keys.contains(40));
        count("key set first", 0, keys::first);
        count("key set last", 0, keys::last);
        count("key set lower", 0, () -> keys.lower(50));
        count("key set ceiling", 0, () -> keys.ceiling(50));
        count("key set remove", 0, () -> keys.remove(40));
        count("key set pollFirst", 0, keys::pollFirst);
        count("key set pollLast", 0, keys::pollLast);
        count("key set iterator", 0, () -> {
            Iterator<Integer> it = keys.iterator();
            it.next();
            it.remove();
        });
        count("key set descendingIterator", 0, () -> keys.descendingIterator().next());
        count("key set subSet", 0, () -> keys.subSet(50, 70).size());
        count("key set descendingSet", 0, () -> keys.descendingSet().first());
        count("key set equals", 0, () -> keys.equals(new HashSet<>(keys)));
        count("key set toString", 0, keys::toString);
        m.putAll(other);
        count("values size", 0, values::size);
        count("values isEmpty", 0, values::isEmpty);
        count("values contains", 0, () -> values.contains("v40"));
        count("values remove", 0, () -> values.remove("v40"));
        count("values iterator", 0, () -> {
            Iterator<String> it = values.iterator();
            it.next();
            it.remove();
        });
        count("values toString", 0, values::toString);
        count("entry set size", 0, entries::size);
        count("entry set isEmpty", 0, entries::isEmpty);
        count("entry set contains", 0, () -> entries.contains(Map.entry(50, "v50")));
        count("entry set remove", 0, () -> entries.remove(Map.entry(50, "v50")));
        count("entry set iterator", 0, () -> {
            Iterator<Map.Entry<Integer, String>> it = entries.iterator();
            it.next();
            it.remove();
        });
        count("entry set equals", 0, () -> entries.equals(new HashSet<>(entries)));
        m.putAll(other);
        count("range get", 0, () -> range.get(40));
        count("range containsKey", 0, () -> range.containsKey(40));
        count("range containsValue", 0, () -> range.containsValue("v40"));
        count("range size", 0, range::size);
        count("range isEmpty", 0, range::isEmpty);
        count("range put", 0, () -> range.put(45, "v45"));
        count("range putIfAbsent", 0, () -> range.putIfAbsent(46, "v46"));
        count("range replace(key, value)", 0, () -> range.replace(45, "w45"));
        count("range replace(key, old, new)", 0, () -> range.replace(45, "w45", "v45"));
        count("range compute", 0, () -> range.compute(46, (k, v) -> null));
        count("range merge", 0, () -> range.merge(45, "+", String::concat));
        count("range remove(key)", 0, () -> range.remove(45));
        count("range remove(key, value)", 0, () -> range.remove(40, "v40"));
        count("range firstKey", 0, range::firstKey);
        count("range lastEntry", 0, range::lastEntry);
        count("range floorKey", 0, () -> range.floorKey(55));
        count("range higherEntry", 0, () -> range.higherEntry(55));
        count("range pollFirstEntry", 0, range::pollFirstEntry);
        count("range pollLastEntry", 0, range::pollLastEntry);
        count("range forEach", 0, () -> range.forEach((k, v) -> step()));
        count("range replaceAll", 0, () -> range.replaceAll((k, v) -> {
            step();
            return v + "'";
        }));
        count("range equals", 0, () -> range.equals(new HashMap<>(range)));
        count("range toString", 0, range::toString);
        count("range key set remove", 0, () -> range.keySet().remove(50));
        count("range values remove", 0, () -> range.values().remove("v60'"));
        count("range iterator", 0, () -> {
            Iterator<Integer> it = range.keySet().iterator();
            it.next();
            it.remove();
        });
        count("range of a range", 0, () -> range.subMap(40, 60).size());
        count("range clear", 0, range::clear);
        m.putAll(other);
        count("descending map get", 0, () -> descending.get(40));
        count("descending map put", 0, () -> descending.put(45, "v45"));
        count("descending map remove", 0, () -> descending.remove(45));
        count("descending map size", 0, descending::size);
        count("descending map firstKey", 0, descending::firstKey);
        count("descending map pollFirstEntry", 0, descending::pollFirstEntry);
        count("descending map headMap", 0, () -> descending.headMap(50).size());
        count("descending map of the descending map", 0, () -> descending.descendingMap().firstKey());
        count("descending map iterator", 0, () -> {
            Iterator<Integer> it = descending.keySet().iterator();
            it.next();
            it.remove();
        });
        count("descending map clear", 0, descending::clear);
        m.putAll(other);
        count("key set clear", 0, keys::clear);
        m.putAll(other);
        count("values clear", 0, values::clear);
        m.putAll(other);
        count("entry set clear", 0, entries::clear);
        m.putAll(other);
        count("map clear", 1, m::clear);
    }

    static void setCalls() {
        Sorted s = new Sorted();
        Set<Integer> other = new HashSet<>();
        for (int e = 10; e <= 90; e += 10) {
            int element = e;
            other.add(e);
            count("set add", 1, () -> s.add(element));
        }
        count("set contains", 1, () -> s.contains(10));
        count("set size", 1, s::size);
        count("set isEmpty", 1, s::isEmpty);
        count("set equals", 1, () -> s.equals(other));
        count("set clone", 1, s::clone);
        count("set comparator", 1, s::comparator);
        count("set first", 1, s::first);
        count("set last", 1, s::last);
        count("set lower", 1, () -> s.lower(50));
        count("set floor", 1, () -> s.floor(50));
        count("set ceiling", 1, () -> s.ceiling(50));
        count("set higher", 1, () -> s.higher(50));
        count("set iterator", 1, () -> {
            Iterator<Integer> it = s.iterator();
            it.next();
            it.remove();
        });
        count("set descendingIterator", 1, () -> {
            Iterator<Integer> it = s.descendingIterator();
            it.next();
            it.remove();
        });
        count("set spliterator", 1, () -> s.spliterator().tryAdvance(e -> step()));
        count("set addFirst", 1, () -> s.addFirst(1));
        count("set addLast", 1, () -> s.addLast(99));
        count("set subSet(from, to)", 1, () -> s.subSet(20, 80));
        count("set subSet(from, inclusive, to, inclusive)", 1, () -> s.subSet(20, true, 80, true));
        count("set headSet(to)", 1, () -> s.headSet(80));
        count("set headSet(to, inclusive)", 1, () -> s.headSet(80, true));
        count("set tailSet(from)", 1, () -> s.tailSet(20));
        count("set tailSet(from, inclusive)", 1, () -> s.tailSet(20, false));
        count("set descendingSet", 1, s::descendingSet);
        count("set remove", 1, () -> s.remove(20));
        count("set removeAll", 1, () -> s.removeAll(List.of(30, 40)));
        count("set pollFirst", 1, s::pollFirst);
        count("set pollLast", 1, s::pollLast);
        count("set removeFirst", 0, s::removeFirst);
        count("set removeLast", 0, s::removeLast);
        s.addAll(other);
        NavigableSet<Integer> range = s.subSet(30, true, 80, true);
        NavigableSet<Integer> descending = s.descendingSet();
        count("range add", 0, () -> range.add(45));
        count("range contains", 0, () -> range.contains(45));
        count("range remove", 0, () -> range.remove(45));
        count("range size", 0, range::size);
        count("range first", 0, range::first);
        count("range pollFirst", 0, range::pollFirst);
        count("range removeLast", 0, range::removeLast);
        count("range removeAll", 0, () -> range.removeAll(List.of(40)));
        count("range iterator", 0, () -> {
            Iterator<Integer> it = range.iterator();
            it.next();
            it.remove();
        });
        count("range clear", 0, range::clear);
        s.addAll(other);
        count("descending set add", 0, () -> descending.add(45));
        count("descending set remove", 0, () -> descending.remove(45));
        count("descending set first", 0, descending::first);
        count("descending set pollLast", 0, descending::pollLast);
        count("descending set equals", 0, () -> descending.equals(new HashSet<>(descending)));
        count("descending set clear", 0, descending::clear);
        s.addAll(other);
        count("set clear", 1, s::clear);
    }

    static String characteristics(Spliterator<?> s) {
        StringBuilder sb = new StringBuilder();
        String[] names = {"ORDERED", "DISTINCT", "SORTED", "SIZED", "NONNULL", "IMMUTABLE", "CONCURRENT", "SUBSIZED"};
        int[] bits = {Spliterator.ORDERED, Spliterator.DISTINCT, Spliterator.SORTED, Spliterator.SIZED,
                Spliterator.NONNULL, Spliterator.IMMUTABLE, Spliterator.CONCURRENT, Spliterator.SUBSIZED};
        for (int i = 0; i < bits.length; i++) {
            if (s.hasCharacteristics(bits[i])) {
                sb.append(names[i]).append(' ');
            }
        }
        return sb.toString().trim();
    }

    static ConcurrentSkipListMap<Integer, String> filled() {
        ConcurrentSkipListMap<Integer, String> m = new ConcurrentSkipListMap<>();
        for (int k = 10; k <= 90; k += 10) {
            m.put(k, "v" + k);
        }
        return m;
    }

    static void views() {
        ConcurrentSkipListMap<Integer, String> m = filled();
        ConcurrentNavigableMap<Integer, String> range = m.subMap(20, 80);
        ConcurrentNavigableMap<Integer, String> descending = m.descendingMap();
        System.out.println("a range's key set: " + characteristics(range.keySet().spliterator()));
        System.out.println("a range's values: " + characteristics(range.values().spliterator()));
        System.out.println("a range's entry set: " + characteristics(range.entrySet().spliterator()));
        System.out.println("the descending key set: " + characteristics(m.descendingKeySet().spliterator()));
        System.out.println("the descending map's values: " + characteristics(descending.values().spliterator()));
        System.out.println("the descending map's entry set: " + characteristics(descending.entrySet().spliterator()));
        ConcurrentSkipListSet<Integer> s = new ConcurrentSkipListSet<>(m.keySet());
        System.out.println("a set's range: " + characteristics(s.subSet(20, 80).spliterator()));
        System.out.println("a set's descending set: " + characteristics(s.descendingSet().spliterator()));
        System.out.println("the descending entry set's order: " + Integer.signum(
                descending.entrySet().spliterator().getComparator().compare(Map.entry(1, "a"), Map.entry(2, "a"))));

        ConcurrentSkipListSet<Integer> late = new ConcurrentSkipListSet<>();
        Spliterator<Integer> early = late.spliterator();
        late.addAll(List.of(1, 2, 3));
        List<Integer> seen = new ArrayList<>();
        early.forEachRemaining(e -> {
            step();
            seen.add(e);
        });
        System.out.println("a spliterator made before the elements gives " + seen);
    }

    static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1;
    }

    static void callbacks() {
        boolean[] refuse = {false};
        Comparator<Integer> order = (a, b) -> {
            step();
            if (refuse[0]) {
                refuse[0] = false;
                throw new Refusal();
            }
            return Integer.compare(a, b);
        };
        ConcurrentSkipListMap<Integer, String> m = new ConcurrentSkipListMap<>(order);
        for (int k = 10; k <= 90; k += 10) {
            m.put(k, "v" + k);
            steps = 0;
        }
        Iterator<Integer> it = m.subMap(30, 70).keySet().iterator();
        refuse[0] = true;
        String first;
        try {
            first = "gives " + it.next();
        } catch (Refusal e) {
            first = "throws";
        }
        refuse[0] = false;
        System.out.println("an iterator whose step met a comparison that throws " + first + ", and then gives " + it.next());
        steps = 0;

        Object[] removing = new Object[1];
        ConcurrentSkipListMap<Integer, Object> values = new ConcurrentSkipListMap<>();
        Object sought = new Object() {
            @Override
            public boolean equals(Object o) {
                step();
                if (o == removing[0]) {
                    values.remove(2);
                    return true;
                }
                return false;
            }

            @Override
            public int hashCode() {
                return 0;
            }
        };
        values.put(1, "one");
        values.put(2, "two");
        values.put(3, "three");
        removing[0] = values.get(2);
        System.out.println("values().remove of a value whose mapping its equals removed: " + values.values().remove(sought)
                + " " + values);
    }

    /**
     * values().removeAll and retainAll, and the entry set's, when the collection gives the key
     * another value while it is asked about the old one.
     */
    static void bulk() {
        for (int which = 0; which < 4; which++) {
            ConcurrentSkipListMap<Integer, String> m = new ConcurrentSkipListMap<>();
            m.put(1, "old");
            m.put(2, "b");
            boolean retain = which % 2 == 1;
            boolean[] changed = {false};
            Collection<Object> asked = new java.util.AbstractCollection<>() {
                @Override
                public Iterator<Object> iterator() {
                    return List.of().iterator();
                }

                @Override
                public int size() {
                    return 100;
                }

                @Override
                public boolean contains(Object o) {
                    step();
                    boolean first = o.equals("old") || o.equals(Map.entry(1, "old"));
                    if (first && !changed[0]) {
                        changed[0] = true;
                        m.put(1, "keep");
                    }
                    return first != retain;
                }
            };
            steps = 0;
            Collection<?> view = which < 2 ? m.values() : m.entrySet();
            boolean removed = retain ? view.retainAll(asked) : view.removeAll(asked);
            System.out.println((which < 2 ? "values()." : "entrySet().") + (retain ? "retainAll" : "removeAll")
                    + " when the collection gives the key another value: " + removed + " " + m);
        }
    }

    public static void main(String[] args) {
        mapCalls();
        setCalls();
        System.out.println(callers + " of " + calls + " calls reached a method of the subclass they are not");
        views();
        callbacks();
        bulk();
    }
}
