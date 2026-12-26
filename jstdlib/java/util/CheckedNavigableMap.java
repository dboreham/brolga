package java.util;

import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The wrapper of {@code Collections.checkedNavigableMap}. Keys and values are checked when they
 * are put, when a function gives a value to store, and through the entries it hands out; its
 * sub-range and descending views, its key sets and its entries are checked in the same way.
 */
final class CheckedNavigableMap<K, V> implements NavigableMap<K, V> {
    private final NavigableMap<K, V> map;
    private final Class<K> keyType;
    private final Class<V> valueType;
    private final CheckedMap<K, V> checked;
    private Set<Entry<K, V>> entries;

    CheckedNavigableMap(NavigableMap<K, V> map, Class<K> keyType, Class<V> valueType) {
        this.map = Objects.requireNonNull(map);
        this.keyType = Objects.requireNonNull(keyType);
        this.valueType = Objects.requireNonNull(valueType);
        this.checked = new CheckedMap<>(map, keyType, valueType);
    }

    private K checkKey(Object key) {
        if (key != null && !keyType.isInstance(key)) {
            throw new ClassCastException("Attempt to insert " + key.getClass()
                    + " key into map with key type " + keyType);
        }
        return keyType.cast(key);
    }

    private V checkValue(Object value) {
        if (value != null && !valueType.isInstance(value)) {
            throw new ClassCastException("Attempt to insert " + value.getClass()
                    + " value into map with value type " + valueType);
        }
        return valueType.cast(value);
    }

    private Entry<K, V> checkedEntry(Entry<K, V> entry) {
        return entry == null ? null : new CheckedEntry(entry);
    }

    private CheckedNavigableMap<K, V> view(NavigableMap<K, V> inner) {
        return new CheckedNavigableMap<>(inner, keyType, valueType);
    }

    /** An entry of the map whose setValue checks the value. */
    private final class CheckedEntry implements Entry<K, V> {
        private final Entry<K, V> entry;

        CheckedEntry(Entry<K, V> entry) {
            this.entry = entry;
        }

        @Override
        public K getKey() {
            return entry.getKey();
        }

        @Override
        public V getValue() {
            return entry.getValue();
        }

        @Override
        public V setValue(V value) {
            return entry.setValue(checkValue(value));
        }

        @Override
        public boolean equals(Object o) {
            return entry.equals(o);
        }

        @Override
        public int hashCode() {
            return entry.hashCode();
        }

        @Override
        public String toString() {
            return entry.toString();
        }
    }

    @Override
    public int size() {
        return map.size();
    }

    @Override
    public boolean isEmpty() {
        return map.isEmpty();
    }

    @Override
    public boolean containsKey(Object key) {
        return map.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return map.containsValue(value);
    }

    @Override
    public V get(Object key) {
        return map.get(key);
    }

    @Override
    public V put(K key, V value) {
        return map.put(checkKey(key), checkValue(value));
    }

    @Override
    public V remove(Object key) {
        return map.remove(key);
    }

    @Override
    public boolean remove(Object key, Object value) {
        return map.remove(key, value);
    }

    @Override
    public void putAll(Map<? extends K, ? extends V> m) {
        checked.putAll(m);
    }

    @Override
    public void clear() {
        map.clear();
    }

    @Override
    public V putIfAbsent(K key, V value) {
        return map.putIfAbsent(checkKey(key), checkValue(value));
    }

    @Override
    public V replace(K key, V value) {
        return map.replace(checkKey(key), checkValue(value));
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        return map.replace(checkKey(key), oldValue, checkValue(newValue));
    }

    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        checked.replaceAll(function);
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        return map.merge(checkKey(key), checkValue(value), (a, b) -> checkValue(function.apply(a, b)));
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        return checked.compute(key, function);
    }

    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> function) {
        return checked.computeIfAbsent(key, function);
    }

    @Override
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        return checked.computeIfPresent(key, function);
    }

    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        map.forEach(action);
    }

    @Override
    public Comparator<? super K> comparator() {
        return map.comparator();
    }

    @Override
    public K firstKey() {
        return map.firstKey();
    }

    @Override
    public K lastKey() {
        return map.lastKey();
    }

    @Override
    public Entry<K, V> firstEntry() {
        return checkedEntry(map.firstEntry());
    }

    @Override
    public Entry<K, V> lastEntry() {
        return checkedEntry(map.lastEntry());
    }

    @Override
    public Entry<K, V> pollFirstEntry() {
        return checkedEntry(map.pollFirstEntry());
    }

    @Override
    public Entry<K, V> pollLastEntry() {
        return checkedEntry(map.pollLastEntry());
    }

    @Override
    public Entry<K, V> lowerEntry(K key) {
        return checkedEntry(map.lowerEntry(key));
    }

    @Override
    public K lowerKey(K key) {
        return map.lowerKey(key);
    }

    @Override
    public Entry<K, V> floorEntry(K key) {
        return checkedEntry(map.floorEntry(key));
    }

    @Override
    public K floorKey(K key) {
        return map.floorKey(key);
    }

    @Override
    public Entry<K, V> ceilingEntry(K key) {
        return checkedEntry(map.ceilingEntry(key));
    }

    @Override
    public K ceilingKey(K key) {
        return map.ceilingKey(key);
    }

    @Override
    public Entry<K, V> higherEntry(K key) {
        return checkedEntry(map.higherEntry(key));
    }

    @Override
    public K higherKey(K key) {
        return map.higherKey(key);
    }

    @Override
    public NavigableMap<K, V> descendingMap() {
        return view(map.descendingMap());
    }

    @Override
    public NavigableMap<K, V> reversed() {
        return descendingMap();
    }

    @Override
    public NavigableSet<K> navigableKeySet() {
        return new CheckedNavigableSet<>(map.navigableKeySet(), keyType);
    }

    @Override
    public NavigableSet<K> descendingKeySet() {
        return new CheckedNavigableSet<>(map.descendingKeySet(), keyType);
    }

    @Override
    public NavigableSet<K> keySet() {
        return navigableKeySet();
    }

    @Override
    public Collection<V> values() {
        return map.values();
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        Set<Entry<K, V>> set = entries;
        if (set == null) {
            set = entries = checked.entrySet();
        }
        return set;
    }

    @Override
    public NavigableMap<K, V> subMap(K fromKey, boolean fromInclusive, K toKey, boolean toInclusive) {
        return view(map.subMap(fromKey, fromInclusive, toKey, toInclusive));
    }

    @Override
    public NavigableMap<K, V> headMap(K toKey, boolean inclusive) {
        return view(map.headMap(toKey, inclusive));
    }

    @Override
    public NavigableMap<K, V> tailMap(K fromKey, boolean inclusive) {
        return view(map.tailMap(fromKey, inclusive));
    }

    @Override
    public SortedMap<K, V> subMap(K fromKey, K toKey) {
        return view(map.subMap(fromKey, true, toKey, false));
    }

    @Override
    public SortedMap<K, V> headMap(K toKey) {
        return view(map.headMap(toKey, false));
    }

    @Override
    public SortedMap<K, V> tailMap(K fromKey) {
        return view(map.tailMap(fromKey, true));
    }

    @Override
    public boolean equals(Object o) {
        return o == this || map.equals(o);
    }

    @Override
    public int hashCode() {
        return map.hashCode();
    }

    @Override
    public String toString() {
        return map.toString();
    }
}
