package java.util;

import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * The wrapper of {@code Collections.checkedSortedMap}. Keys and values are checked when they are
 * put, when a function gives a value to store and through its entries; its ranges check in the same
 * way, and its key set and values are the map's own (fixture {@code CollectionsCheckedSorted}).
 */
final class CheckedSortedMap<K, V> extends CheckedMap<K, V> implements SortedMap<K, V> {
    private final SortedMap<K, V> map;
    private final Class<K> keyType;
    private final Class<V> valueType;
    private Set<Entry<K, V>> entries;

    CheckedSortedMap(SortedMap<K, V> map, Class<K> keyType, Class<V> valueType) {
        super(Objects.requireNonNull(map), Objects.requireNonNull(keyType), Objects.requireNonNull(valueType));
        this.map = map;
        this.keyType = keyType;
        this.valueType = valueType;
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

    private SortedMap<K, V> view(SortedMap<K, V> inner) {
        return new CheckedSortedMap<>(inner, keyType, valueType);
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
    public SortedMap<K, V> subMap(K fromKey, K toKey) {
        return view(map.subMap(fromKey, toKey));
    }

    @Override
    public SortedMap<K, V> headMap(K toKey) {
        return view(map.headMap(toKey));
    }

    @Override
    public SortedMap<K, V> tailMap(K fromKey) {
        return view(map.tailMap(fromKey));
    }

    @Override
    public Set<K> keySet() {
        return map.keySet();
    }

    @Override
    public Collection<V> values() {
        return map.values();
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        Set<Entry<K, V>> set = entries;
        if (set == null) {
            set = entries = new Entries(map.entrySet());
        }
        return set;
    }

    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        map.forEach(action);
    }

    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        map.replaceAll((k, v) -> checkValue(function.apply(k, v)));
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
    public V computeIfAbsent(K key, Function<? super K, ? extends V> function) {
        Objects.requireNonNull(function);
        return map.computeIfAbsent(key, k -> checkValue(function.apply(k)));
    }

    @Override
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        return map.computeIfPresent(key, (k, v) -> checkValue(function.apply(k, v)));
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        return map.compute(key, (k, v) -> checkValue(function.apply(k, v)));
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        return map.merge(checkKey(key), checkValue(value), (a, b) -> checkValue(function.apply(a, b)));
    }

    /**
     * The map's entry set. Its entries check {@code setValue}, and no entry of a caller's reaches
     * the map's set unwrapped (probes in {@code CollectionsCheckedSorted}).
     */
    private final class Entries extends AbstractSet<Entry<K, V>> {
        private final Set<Entry<K, V>> set;

        Entries(Set<Entry<K, V>> set) {
            this.set = set;
        }

        @Override
        public int size() {
            return set.size();
        }

        @Override
        public boolean isEmpty() {
            return set.isEmpty();
        }

        @Override
        public void clear() {
            set.clear();
        }

        @Override
        public Iterator<Entry<K, V>> iterator() {
            Iterator<Entry<K, V>> iterator = set.iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return iterator.hasNext();
                }

                @Override
                public Entry<K, V> next() {
                    return new Checked(iterator.next());
                }

                @Override
                public void remove() {
                    iterator.remove();
                }

                @Override
                public void forEachRemaining(Consumer<? super Entry<K, V>> action) {
                    Objects.requireNonNull(action);
                    iterator.forEachRemaining(entry -> action.accept(new Checked(entry)));
                }
            };
        }

        // Read through the spliterator, which hands the walk to the set's forEachRemaining.
        @Override
        public Stream<Entry<K, V>> stream() {
            return StreamSupport.stream(spliterator(), false);
        }

        // The map's set gets a copy, so no unchecked entry of the map behind reaches the argument.
        @Override
        public boolean contains(Object o) {
            return o instanceof Entry<?, ?> entry && set.contains(new AbstractMap.SimpleImmutableEntry<>(entry));
        }

        // The map behind may be any sorted map, and its set may ask the argument whether it equals
        // an entry of the set: asked itself, an argument stores an Integer among Strings ("scanned
        // plain argument.equals writer", tests/probes/CheckedEntryRemove.java).
        @Override
        @SuppressWarnings("unchecked")
        public boolean remove(Object o) {
            return o instanceof Entry && set.remove(new Checked((Entry<K, V>) o));
        }

        // Each entry of this set is asked of the collection, whichever of the two is larger.
        @Override
        public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return removeIf(c::contains);
        }

        @Override
        public boolean add(Entry<K, V> entry) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean addAll(Collection<? extends Entry<K, V>> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Object[] toArray() {
            Object[] entries = set.toArray();
            Object[] checked = new Object[entries.length];
            for (int i = 0; i < entries.length; i++) {
                checked[i] = wrap(entries[i]);
            }
            return checked;
        }

        // The map's set never gets the caller's array, so no unchecked entry can be in it: the
        // checked entries of toArray() are copied over ("es array" in CollectionsCheckedSorted).
        @Override
        public <T> T[] toArray(T[] a) {
            Object[] checked = toArray();
            T[] result = a.length < checked.length ? Arrays.copyOf(a, checked.length) : a;
            System.arraycopy(checked, 0, result, 0, checked.length);
            if (result.length > checked.length) {
                result[checked.length] = null;
            }
            return result;
        }

        @SuppressWarnings("unchecked")
        private Checked wrap(Object entry) {
            return new Checked((Entry<K, V>) entry);
        }

        // The inherited equals answers the same but asks this set's size before the other's, where
        // the JVM asks the other's first (fixture CollectionsCheckedSorted, "es equals").
        @Override
        public boolean equals(Object o) {
            if (o == this) {
                return true;
            }
            return o instanceof Set<?> other && other.size() == size() && containsAll(other);
        }

        @Override
        public int hashCode() {
            return set.hashCode();
        }

        @Override
        public String toString() {
            return set.toString();
        }
    }

    /** An entry of the map whose {@code setValue} checks the value. */
    private final class Checked implements Entry<K, V> {
        private final Entry<K, V> entry;

        Checked(Entry<K, V> entry) {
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

        // The formula of Map.Entry.equals. The other entry is only read, so the entry of the map
        // behind never reaches its code.
        @Override
        public boolean equals(Object o) {
            return o instanceof Entry<?, ?> other
                    && Objects.equals(getKey(), other.getKey())
                    && Objects.equals(getValue(), other.getValue());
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
}
