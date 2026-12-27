package java.util;

import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;


/**
 * The views that {@link SequencedMap}'s default methods return. Each reads and removes through
 * the map's plain views and its first and last entries, so a view that removes with more care
 * than an iterator can is asked to; adding through a view is unsupported.
 */
final class SequencedMapViews {
    private SequencedMapViews() {}

    static <T> T orThrow(T entry) {
        if (entry == null) {
            throw new NoSuchElementException();
        }
        return entry;
    }

    static final class KeySet<K, V> extends AbstractSet<K> implements SequencedSet<K> {
        // Over an unsized view the spliterator binds when it is made, so the stream reads it.
        @Override
        public Stream<K> __jrtStream() {
            return (__jrtCharacteristics() & Spliterator.SIZED) != 0
                    ? Stream.__jrtFromCollection(this)
                    : StreamSupport.stream(spliterator(), false);
        }

        private final SequencedMap<K, V> map;

        KeySet(SequencedMap<K, V> map) {
            this.map = map;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Comparator<? super K> __jrtComparator() {
            return (Comparator<? super K>) map.keySet().__jrtComparator();
        }

        @Override
        public Iterator<K> iterator() {
            return map.keySet().iterator();
        }

        @Override
        public Spliterator<K> spliterator() {
            return map.keySet().spliterator();
        }

        @Override
        public int __jrtCharacteristics() {
            return map.keySet().__jrtCharacteristics();
        }

        @Override
        public int size() {
            return map.size();
        }

        @Override
        public boolean contains(Object o) {
            return map.containsKey(o);
        }

        @Override
        public boolean remove(Object o) {
            return map.keySet().remove(o);
        }

        @Override
        public boolean removeIf(Predicate<? super K> filter) {
            return map.keySet().removeIf(filter);
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            return map.keySet().removeAll(c);
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            return map.keySet().retainAll(c);
        }

        @Override
        public void clear() {
            map.clear();
        }

        @Override
        public boolean addAll(Collection<? extends K> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SequencedSet<K> reversed() {
            return map.reversed().sequencedKeySet();
        }

        @Override
        public K getFirst() {
            return orThrow(map.firstEntry()).getKey();
        }

        @Override
        public K getLast() {
            return orThrow(map.lastEntry()).getKey();
        }

        @Override
        public K removeFirst() {
            return orThrow(map.pollFirstEntry()).getKey();
        }

        @Override
        public K removeLast() {
            return orThrow(map.pollLastEntry()).getKey();
        }
    }

    static final class Values<K, V> extends AbstractCollection<V> implements SequencedCollection<V> {
        private final SequencedMap<K, V> map;

        Values(SequencedMap<K, V> map) {
            this.map = map;
        }

        @Override
        public Spliterator<V> spliterator() {
            return map.values().spliterator();
        }

        @Override
        public int __jrtCharacteristics() {
            return map.values().__jrtCharacteristics();
        }

        @Override
        public Iterator<V> iterator() {
            return map.values().iterator();
        }

        @Override
        public int size() {
            return map.size();
        }

        @Override
        public boolean contains(Object o) {
            return map.containsValue(o);
        }

        @Override
        public boolean remove(Object o) {
            return map.values().remove(o);
        }

        @Override
        public boolean removeIf(Predicate<? super V> filter) {
            return map.values().removeIf(filter);
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            return map.values().removeAll(c);
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            return map.values().retainAll(c);
        }

        @Override
        public void clear() {
            map.clear();
        }

        @Override
        public boolean addAll(Collection<? extends V> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SequencedCollection<V> reversed() {
            return map.reversed().sequencedValues();
        }

        @Override
        public V getFirst() {
            return orThrow(map.firstEntry()).getValue();
        }

        @Override
        public V getLast() {
            return orThrow(map.lastEntry()).getValue();
        }

        @Override
        public V removeFirst() {
            return orThrow(map.pollFirstEntry()).getValue();
        }

        @Override
        public V removeLast() {
            return orThrow(map.pollLastEntry()).getValue();
        }
    }

    static final class EntrySet<K, V> extends AbstractSet<Map.Entry<K, V>> implements SequencedSet<Map.Entry<K, V>> {
        private final SequencedMap<K, V> map;

        EntrySet(SequencedMap<K, V> map) {
            this.map = map;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Comparator<? super Map.Entry<K, V>> __jrtComparator() {
            return (Comparator<? super Map.Entry<K, V>>) map.entrySet().__jrtComparator();
        }

        @Override
        public Spliterator<Map.Entry<K, V>> spliterator() {
            return map.entrySet().spliterator();
        }

        @Override
        public int __jrtCharacteristics() {
            return map.entrySet().__jrtCharacteristics();
        }

        @Override
        public Iterator<Map.Entry<K, V>> iterator() {
            return map.entrySet().iterator();
        }

        // The view is equal to what the map's own entry set is (CollectionEqualsForeign).
        @Override
        public boolean equals(Object o) {
            return map.entrySet().equals(o);
        }

        @Override
        public int hashCode() {
            return map.entrySet().hashCode();
        }

        @Override
        public int size() {
            return map.size();
        }

        @Override
        public boolean contains(Object o) {
            return map.entrySet().contains(o);
        }

        @Override
        public boolean remove(Object o) {
            return map.entrySet().remove(o);
        }

        @Override
        public boolean removeIf(Predicate<? super Map.Entry<K, V>> filter) {
            return map.entrySet().removeIf(filter);
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            return map.entrySet().removeAll(c);
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            return map.entrySet().retainAll(c);
        }

        @Override
        public void clear() {
            map.clear();
        }

        @Override
        public boolean addAll(Collection<? extends Map.Entry<K, V>> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SequencedSet<Map.Entry<K, V>> reversed() {
            return map.reversed().sequencedEntrySet();
        }

        @Override
        public Map.Entry<K, V> getFirst() {
            return orThrow(map.firstEntry());
        }

        @Override
        public Map.Entry<K, V> getLast() {
            return orThrow(map.lastEntry());
        }

        @Override
        public Map.Entry<K, V> removeFirst() {
            return orThrow(map.pollFirstEntry());
        }

        @Override
        public Map.Entry<K, V> removeLast() {
            return orThrow(map.pollLastEntry());
        }
    }
}
