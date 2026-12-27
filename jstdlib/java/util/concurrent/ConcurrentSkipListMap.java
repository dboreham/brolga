package java.util.concurrent;

import java.io.Serializable;
import java.util.AbstractMap;
import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.concurrent.SortedEntries.Node;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A map in key order whose iterators follow it and never throw
 * {@code ConcurrentModificationException}. Keys and values are never null.
 * {@link SortedEntries} holds the mappings, in a search tree and not a skip list, and says how
 * the map stays whole across the code it calls; {@link SortedRange} is the map between two
 * bounds and in either order, and this map is the range without bounds.
 *
 * <p>No method here calls another method of this class, so a program's override runs only when
 * the program calls it. {@code putAll} is {@link AbstractMap}'s, which documents that it calls
 * {@code put}.
 *
 * <p>A method that applies a function applies it to what the key has then. When the function
 * returns and the key has something else, the function's own doing or another thread's, it is
 * applied again to that.
 */
public class ConcurrentSkipListMap<K, V> extends AbstractMap<K, V>
        implements ConcurrentNavigableMap<K, V>, Cloneable, Serializable {
    private SortedRange<K, V> whole;

    public ConcurrentSkipListMap() {
        whole = new SortedRange<>(new SortedEntries<>(null));
    }

    public ConcurrentSkipListMap(Comparator<? super K> comparator) {
        whole = new SortedRange<>(new SortedEntries<>(comparator));
    }

    // Through putAll(), which a subclass may override (fixture CollectionConstructorCalls).
    @SuppressWarnings("this-escape")
    public ConcurrentSkipListMap(Map<? extends K, ? extends V> m) {
        whole = new SortedRange<>(new SortedEntries<>(null));
        putAll(m);
    }

    public ConcurrentSkipListMap(SortedMap<K, ? extends V> m) {
        whole = new SortedRange<>(new SortedEntries<>(m.comparator()));
        for (Map.Entry<K, ? extends V> e : m.entrySet()) {
            whole.put(e.getKey(), e.getValue());
        }
    }

    /** A map of its own with these mappings and this order; the keys and values are the same objects. */
    @Override
    public ConcurrentSkipListMap<K, V> clone() {
        try {
            @SuppressWarnings("unchecked")
            ConcurrentSkipListMap<K, V> copy = (ConcurrentSkipListMap<K, V>) super.clone();
            // From entrySet(), which a subclass may override, appended without comparing (fixture
            // CloneCalls).
            var entries = new SortedEntries<K, V>(whole.comparator());
            for (Map.Entry<K, V> entry : entrySet()) {
                entries.append(Objects.requireNonNull(entry.getKey()), Objects.requireNonNull(entry.getValue()));
            }
            copy.whole = new SortedRange<>(entries);
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    @Override
    public boolean containsKey(Object key) {
        return whole.containsKey(key);
    }

    @Override
    public V get(Object key) {
        return whole.get(key);
    }

    @Override
    public V getOrDefault(Object key, V defaultValue) {
        V value = whole.get(key);
        return value == null ? defaultValue : value;
    }

    @Override
    public V put(K key, V value) {
        return whole.put(key, value);
    }

    @Override
    public V remove(Object key) {
        return whole.remove(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return whole.containsValue(value);
    }

    @Override
    public int size() {
        return whole.size();
    }

    @Override
    public boolean isEmpty() {
        return whole.isEmpty();
    }

    @Override
    public void clear() {
        whole.clear();
    }

    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(mappingFunction);
        SortedEntries<K, V> entries = whole.entries;
        Node<K, V> node = entries.find(key);
        if (node != null) {
            return node.value;
        }
        V value = mappingFunction.apply(key);
        if (value == null) {
            return null;
        }
        V mapped = entries.put(key, value, true);
        return mapped == null ? value : mapped;
    }

    @Override
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(remappingFunction);
        SortedEntries<K, V> entries = whole.entries;
        while (true) {
            Node<K, V> node = entries.find(key);
            if (node == null) {
                return null;
            }
            V mapped = node.value;
            V value = remappingFunction.apply(key, mapped);
            if (node.value == mapped) {
                return set(entries, node, value);
            }
        }
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(remappingFunction);
        SortedEntries<K, V> entries = whole.entries;
        while (true) {
            Node<K, V> node = entries.find(key);
            if (node == null) {
                V value = remappingFunction.apply(key, null);
                if (value == null) {
                    return null;
                }
                if (entries.put(key, value, true) == null) {
                    return value;
                }
            } else {
                V mapped = node.value;
                V value = remappingFunction.apply(key, mapped);
                if (node.value == mapped) {
                    return set(entries, node, value);
                }
            }
        }
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(value);
        Objects.requireNonNull(remappingFunction);
        SortedEntries<K, V> entries = whole.entries;
        while (true) {
            Node<K, V> node = entries.find(key);
            if (node == null) {
                if (entries.put(key, value, true) == null) {
                    return value;
                }
            } else {
                V mapped = node.value;
                V merged = remappingFunction.apply(mapped, value);
                if (node.value == mapped) {
                    return set(entries, node, merged);
                }
            }
        }
    }

    /** Gives a node in the tree the value a function returned, or removes it for a null. */
    private static <K, V> V set(SortedEntries<K, V> entries, Node<K, V> node, V value) {
        if (value == null) {
            entries.unlink(node);
        } else {
            node.value = value;
        }
        return value;
    }

    @Override
    public NavigableSet<K> keySet() {
        return whole.keySet();
    }

    @Override
    public NavigableSet<K> navigableKeySet() {
        return whole.keySet();
    }

    @Override
    public Collection<V> values() {
        return whole.values();
    }

    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        return whole.entrySet();
    }

    @Override
    public ConcurrentNavigableMap<K, V> descendingMap() {
        return whole.descendingMap();
    }

    @Override
    public NavigableSet<K> descendingKeySet() {
        return whole.descendingKeySet();
    }

    /**
     * Whether the object is a map with these mappings: every one of its mappings is here and
     * every one here is there. A key that cannot be compared with these has no mapping here.
     *
     * <p>Both directions are needed where the other map does not hold the same keys to be one:
     * the JVM then answers false here, though a range view answers by one direction and the sizes
     * (tests/probes/rewrite/SkipListKeysProbe.java). Theirs are looked up first and no size is
     * asked (SkipListEqualsProbe.java). Neither map's null is a value. A
     * {@code ClassCastException} or {@code NullPointerException} from anywhere in the comparison
     * means unequal (SkipListThrowsProbe.java).
     */
    @Override
    public boolean equals(Object o) {
        if (o == this) {
            return true;
        }
        if (!(o instanceof Map<?, ?> other)) {
            return false;
        }
        try {
            for (Map.Entry<?, ?> theirs : other.entrySet()) {
                Object key = theirs.getKey();
                Object value = theirs.getValue();
                if (value == null) {
                    return false;
                }
                V mine = whole.get(key);
                if (mine == null || !mine.equals(value)) {
                    return false;
                }
            }
            SortedEntries<K, V> entries = whole.entries;
            for (Node<K, V> node = entries.end(true); node != null; node = entries.step(node, true)) {
                V mine = node.value;
                Object value = other.get(node.key);
                if (value == null || !mine.equals(value)) {
                    return false;
                }
            }
        } catch (ClassCastException | NullPointerException e) {
            return false;
        }
        return true;
    }

    @Override
    public V putIfAbsent(K key, V value) {
        return whole.putIfAbsent(key, value);
    }

    @Override
    public boolean remove(Object key, Object value) {
        return whole.remove(key, value);
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        return whole.replace(key, oldValue, newValue);
    }

    @Override
    public V replace(K key, V value) {
        return whole.replace(key, value);
    }

    @Override
    public Comparator<? super K> comparator() {
        return whole.entries.comparator;
    }

    @Override
    public K firstKey() {
        return whole.firstKey();
    }

    @Override
    public K lastKey() {
        return whole.lastKey();
    }

    /** A key's place is its order, so none can be put first. */
    @Override
    public V putFirst(K k, V v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public V putLast(K k, V v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public ConcurrentNavigableMap<K, V> subMap(K fromKey, boolean fromInclusive, K toKey, boolean toInclusive) {
        return whole.subMap(fromKey, fromInclusive, toKey, toInclusive);
    }

    @Override
    public ConcurrentNavigableMap<K, V> headMap(K toKey, boolean inclusive) {
        return whole.headMap(toKey, inclusive);
    }

    @Override
    public ConcurrentNavigableMap<K, V> tailMap(K fromKey, boolean inclusive) {
        return whole.tailMap(fromKey, inclusive);
    }

    @Override
    public ConcurrentNavigableMap<K, V> subMap(K fromKey, K toKey) {
        return whole.subMap(fromKey, true, toKey, false);
    }

    @Override
    public ConcurrentNavigableMap<K, V> headMap(K toKey) {
        return whole.headMap(toKey, false);
    }

    @Override
    public ConcurrentNavigableMap<K, V> tailMap(K fromKey) {
        return whole.tailMap(fromKey, true);
    }

    @Override
    public Map.Entry<K, V> lowerEntry(K key) {
        return whole.lowerEntry(key);
    }

    @Override
    public K lowerKey(K key) {
        return whole.lowerKey(key);
    }

    @Override
    public Map.Entry<K, V> floorEntry(K key) {
        return whole.floorEntry(key);
    }

    @Override
    public K floorKey(K key) {
        return whole.floorKey(key);
    }

    @Override
    public Map.Entry<K, V> ceilingEntry(K key) {
        return whole.ceilingEntry(key);
    }

    @Override
    public K ceilingKey(K key) {
        return whole.ceilingKey(key);
    }

    @Override
    public Map.Entry<K, V> higherEntry(K key) {
        return whole.higherEntry(key);
    }

    @Override
    public K higherKey(K key) {
        return whole.higherKey(key);
    }

    @Override
    public Map.Entry<K, V> firstEntry() {
        return whole.firstEntry();
    }

    @Override
    public Map.Entry<K, V> lastEntry() {
        return whole.lastEntry();
    }

    @Override
    public Map.Entry<K, V> pollFirstEntry() {
        return whole.pollFirstEntry();
    }

    @Override
    public Map.Entry<K, V> pollLastEntry() {
        return whole.pollLastEntry();
    }

    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        Objects.requireNonNull(action);
        SortedEntries<K, V> entries = whole.entries;
        for (Node<K, V> node = entries.end(true); node != null; node = entries.step(node, true)) {
            action.accept(node.key, node.value);
        }
    }

    /** A mapping that the function removed keeps no value; one it changed is given to it again. */
    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        SortedEntries<K, V> entries = whole.entries;
        for (Node<K, V> node = entries.end(true); node != null; node = entries.step(node, true)) {
            for (V mapped = node.value; mapped != null; mapped = node.value) {
                V value = Objects.requireNonNull(function.apply(node.key, mapped));
                if (node.value == mapped) {
                    node.value = value;
                    break;
                }
            }
        }
    }
}
