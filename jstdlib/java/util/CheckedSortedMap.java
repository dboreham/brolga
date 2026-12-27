package java.util;

import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * The wrapper of {@code Collections.checkedSortedMap}. Keys and values are checked as by
 * {@code checkedMap}; its ranges check in the same way, and its key set and values are the map's own
 * (fixtures {@code CollectionsCheckedSorted} and {@code CheckedMapEntries}).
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

        // The walk is this set's own, so the entries are checked. A null array is refused before it,
        // as Set.toArray documents (fixture CollectionsCheckedSorted, "es toArray null").
        @Override
        public <T> T[] toArray(T[] a) {
            Objects.requireNonNull(a);
            List<Entry<K, V>> list = new ArrayList<>();
            forEach(list::add);
            return list.toArray(a);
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

        // A null entry of the map's set is refused (fixture CollectionsCheckedSorted).
        Checked(Entry<K, V> entry) {
            this.entry = Objects.requireNonNull(entry);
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
