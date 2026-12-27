/*
 *  Copyright 2020 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TTemplateCollections to java.util.TemplateCollections,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

public final class TemplateCollections {
    // What the JVM reports for a collection made to hold exactly one element.
    private static final int SINGLE_ELEMENT = Spliterator.DISTINCT | Spliterator.ORDERED | Spliterator.SIZED
            | Spliterator.SUBSIZED | Spliterator.NONNULL | Spliterator.IMMUTABLE;


    private TemplateCollections() {
    }

    /** Where probing for the key starts. One slot needs no hash code, and the JVM asks for none. */
    private static int home(Object key, int slots) {
        return slots == 1 ? 0 : Math.floorMod(key.hashCode(), slots);
    }

    /**
     * Marks the collections that List, Set and Map make in of, ofEntries and copyOf, which the
     * API docs call value-based. copyOf returns one of these as it is instead of copying it.
     */
    interface ValueBased {
    }

    public static class ImmutableArrayList<T> extends AbstractUnmodifiableList<T> implements RandomAccess, ValueBased {
        static final ImmutableArrayList<Object> EMPTY = new ImmutableArrayList<>();

        private final T[] list;

        @SafeVarargs
        @SuppressWarnings("varargs")
        public ImmutableArrayList(T... list) {
            this.list = list;
        }

        // Takes the collection's array, as the JVM does (ArrayListOverrides), and keeps a copy.
        @SuppressWarnings("unchecked")
        ImmutableArrayList(Collection<? extends T> collection) {
            Object[] source = collection.toArray();
            Object[] elements = Arrays.copyOf(source, source.length, Object[].class);
            for (Object element : elements) {
                Objects.requireNonNull(element);
            }
            list = (T[]) elements;
        }

        @Override
        public T get(int index) {
            // By probe, one element refuses as a list does, and other sizes as the array does.
            if (list.length == 1) {
                Objects.checkIndex(index, 1);
            }
            return list[index];
        }

        @Override
        public int size() {
            return list.length;
        }

        @Override
        public Stream<T> stream() {
            return Stream.__jrtFromArray(list, 0, list.length, __jrtCharacteristics());
        }

        @Override
        public int __jrtCharacteristics() {
            return size() == 1 ? SINGLE_ELEMENT : super.__jrtCharacteristics();
        }
    }

    static class SingleElementList<T> extends AbstractImmutableList<T> implements RandomAccess {
        private T value;

        SingleElementList(T value) {
            this.value = value;
        }

        @Override
        boolean __jrtKeepsCause(boolean listIterator) {
            return listIterator;
        }

        @Override
        public int __jrtCharacteristics() {
            return SINGLE_ELEMENT;
        }

        @Override
        public int size() {
            return 1;
        }

        @Override
        public T get(int index) {
            if (index != 0) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: 1");
            }
            return value;
        }

        @Override
        public void sort(Comparator<? super T> c) {
        }

        // brolgac: a call that would change nothing is accepted, except removeIf and replaceAll.
        @Override
        public boolean removeAll(Collection<?> c) {
            if (c.contains(value)) {
                throw new UnsupportedOperationException();
            }
            return false;
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            if (!c.contains(value)) {
                throw new UnsupportedOperationException();
            }
            return false;
        }

        @Override
        public void replaceAll(UnaryOperator<T> operator) {
            throw new UnsupportedOperationException();
        }
    }

    static class TwoElementsList<T> extends AbstractUnmodifiableList<T> implements RandomAccess, ValueBased {
        private T first;
        private T second;

        TwoElementsList(T first, T second) {
            this.first = first;
            this.second = second;
        }

        @Override
        public int size() {
            return 2;
        }

        @Override
        public T get(int index) {
            if (index == 0) {
                return first;
            } else if (index == 1) {
                return second;
            }
            throw new IndexOutOfBoundsException("Index: " + index + " Size: 2");
        }

        @Override
        @SuppressWarnings("unchecked")
        public Stream<T> stream() {
            return Stream.__jrtFromArray((T[]) new Object[] {first, second}, 0, 2, __jrtCharacteristics());
        }
    }

    static class SingleElementSet<T> extends AbstractImmutableSet<T> {
        private T element;

        SingleElementSet(T element) {
            this.element = element;
        }

        @Override
        public int __jrtCharacteristics() {
            return SINGLE_ELEMENT;
        }

        @Override
        public Iterator<T> iterator() {
            return new Iterator<>() {
                private boolean more = true;

                @Override
                public boolean hasNext() {
                    return more;
                }

                @Override
                public T next() {
                    if (!more) {
                        throw new NoSuchElementException();
                    }
                    more = false;
                    return element;
                }

                @Override
                public void remove() {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public int size() {
            return 1;
        }

        @Override
        public boolean contains(Object o) {
            return o == null ? element == null : o.equals(element);
        }

        // brolgac: a call that would change nothing is accepted, except removeIf.
        @Override
        public boolean remove(Object o) {
            if (contains(o)) {
                throw new UnsupportedOperationException();
            }
            return false;
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            if (c.contains(element)) {
                throw new UnsupportedOperationException();
            }
            return false;
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            if (!c.contains(element)) {
                throw new UnsupportedOperationException();
            }
            return false;
        }
    }

    static class TwoElementsSet<T> extends AbstractUnmodifiableSet<T> implements ValueBased {
        private T first;
        private T second;

        TwoElementsSet(T first, T second) {
            this.first = first;
            this.second = second;
        }

        @Override
        public boolean contains(Object o) {
            Objects.requireNonNull(o);
            // brolgac: the JVM asks the argument about the first element, then the second element
            // about the argument.
            return o.equals(first) || second.equals(o);
        }

        @Override
        public Iterator<T> iterator() {
            return new Iterator<>() {
                private int index;

                @Override
                public boolean hasNext() {
                    return index < 2;
                }

                @Override
                public T next() {
                    switch (index++) {
                        case 0:
                            return first;
                        case 1:
                            return second;
                        default:
                            throw new NoSuchElementException();
                    }
                }
            };
        }

        @Override
        public int size() {
            return 2;
        }
    }

    static class NElementSet<T> extends AbstractUnmodifiableSet<T> implements ValueBased {
        static final NElementSet<Object> EMPTY = new NElementSet<>();

        private T[] data;

        /**
         * Throws an exception on duplicate elements.
         */
        @SafeVarargs
        @SuppressWarnings({"unchecked", "varargs"})
        NElementSet(T... data) {
            T[] table = (T[]) new Object[data.length];
            for (T element : data) {
                int index = home(Objects.requireNonNull(element), table.length);
                while (table[index] != null) {
                    if (element.equals(table[index])) {
                        throw new IllegalArgumentException("duplicate element: " + element);
                    }
                    index = (index + 1) % table.length;
                }
                table[index] = element;
            }
            this.data = table;
        }

        /**
         * Duplicate elements will be ignored (does NOT throw an exception).
         */
        @SuppressWarnings("unchecked")
        NElementSet(Collection<? extends T> collection) {
            T[] temp = (T[]) new Object[collection.size()];

            int index = 0;
            outerLoop:
            for (T element : (T[]) collection.toArray()) {
                Objects.requireNonNull(element);

                int indexTemp = Math.floorMod(element.hashCode(), temp.length);
                while (temp[indexTemp] != null) {
                    if (Objects.equals(element, temp[indexTemp])) {
                        continue outerLoop;
                    }
                    indexTemp = (indexTemp + 1) % temp.length;
                }
                temp[indexTemp] = element;
                index++;
            }

            T[] result = (T[]) new Object[index];
            index = 0;
            for (T element : temp) {
                if (element != null) {
                    result[index++] = element;
                }
            }

            this.data = result;
        }

        @Override
        public Iterator<T> iterator() {
            return new Iterator<>() {
                private int index;

                @Override
                public boolean hasNext() {
                    return index < data.length;
                }

                @Override
                public T next() {
                    if (index >= data.length) {
                        throw new NoSuchElementException();
                    }
                    return data[index++];
                }
            };
        }

        @Override
        public int size() {
            return data.length;
        }

        @Override
        public boolean contains(Object o) {
            Objects.requireNonNull(o);
            if (data.length == 0) {
                return false;
            }
            if (data.length == 1) {
                return o.equals(data[0]);
            }

            int suggestedIndex = Math.floorMod(o.hashCode(), data.length);
            for (int i = suggestedIndex; i < data.length; ++i) {
                if (o.equals(data[i])) {
                    return true;
                }
            }
            for (int i = 0; i < suggestedIndex; ++i) {
                if (o.equals(data[i])) {
                    return true;
                }
            }

            return false;
        }

        @Override
        public int __jrtCharacteristics() {
            return size() == 1 ? SINGLE_ELEMENT : super.__jrtCharacteristics();
        }
    }

    static class SingleEntryMap<K, V> extends AbstractImmutableMap<K, V> implements ValueBased {
        private Entry<K, V> entry;
        private AbstractImmutableSet<Entry<K, V>> entrySet;
        private Set<K> keySet;
        private Collection<V> values;

        SingleEntryMap(K key, V value) {
            this.entry = new ImmutableEntry<>(Objects.requireNonNull(key), Objects.requireNonNull(value));
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            if (entrySet == null) {
                entrySet = new NElementSet<>(entry);
            }
            return entrySet;
        }

        @Override
        public V get(Object key) {
            Objects.requireNonNull(key);
            return key.equals(entry.getKey()) ? entry.getValue() : null;
        }

        @Override
        public int size() {
            return 1;
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public boolean containsValue(Object value) {
            Objects.requireNonNull(value);
            return value.equals(entry.getValue());
        }

        @Override
        public boolean containsKey(Object key) {
            Objects.requireNonNull(key);
            return key.equals(entry.getKey());
        }

        @Override
        public Set<K> keySet() {
            if (keySet == null) {
                keySet = new MapKeys<>(this);
            }
            return keySet;
        }

        @Override
        public Collection<V> values() {
            if (values == null) {
                values = new MapValues<>(this);
            }
            return values;
        }
    }

    static class TwoEntriesMap<K, V> extends AbstractImmutableMap<K, V> implements ValueBased {
        private Entry<K, V> first;
        private Entry<K, V> second;
        private Set<Entry<K, V>> entrySet;
        private Set<K> keySet;
        private Collection<V> values;

        TwoEntriesMap(K k1, V v1, K k2, V v2) {
            this.first = new ImmutableEntry<>(Objects.requireNonNull(k1), Objects.requireNonNull(v1));
            this.second = new ImmutableEntry<>(Objects.requireNonNull(k2), Objects.requireNonNull(v2));
            if (k2.equals(k1)) {
                throw new IllegalArgumentException("duplicate key: " + k2);
            }
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            if (entrySet == null) {
                entrySet = new MapEntries<>(this, first, second);
            }
            return entrySet;
        }

        @Override
        public V get(Object key) {
            Objects.requireNonNull(key);
            return key.equals(first.getKey())
                    ? first.getValue()
                    : key.equals(second.getKey()) ? second.getValue() : null;
        }

        @Override
        public int size() {
            return 2;
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public boolean containsValue(Object value) {
            Objects.requireNonNull(value);
            return value.equals(first.getValue()) || value.equals(second.getValue());
        }

        @Override
        public boolean containsKey(Object key) {
            Objects.requireNonNull(key);
            return key.equals(first.getKey()) || key.equals(second.getKey());
        }

        @Override
        public Set<K> keySet() {
            if (keySet == null) {
                keySet = new MapKeys<>(this);
            }
            return keySet;
        }


        @Override
        public Collection<V> values() {
            if (values == null) {
                values = new MapValues<>(this);
            }
            return values;
        }
    }

    static class NEtriesMap<K, V> extends AbstractImmutableMap<K, V> implements ValueBased {
        static final NEtriesMap<Object, Object> EMPTY = new NEtriesMap<>();

        private Entry<K, V>[] data;
        private Set<Entry<K, V>> entrySet;
        private Set<K> keySet;
        private Collection<V> values;

        @SafeVarargs
        @SuppressWarnings("varargs")
        NEtriesMap(Entry<K, V>... data) {
            this.data = toEntryArray(data);
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        NEtriesMap(Map<? extends K, ? extends V> map) {
            this.data = toEntryArray(map.entrySet().toArray(new Map.Entry[0]));
        }

        /**
         * Creates an array where the {@code Entry} elements are positioned in such a way they
         * are compatible with the contract of {@link java.util.Map}.
         */
        @SuppressWarnings({"unchecked", "rawtypes"})
        private Entry<K, V>[] toEntryArray(Entry<K, V>[] entries) {
            Entry<K, V>[] table = new Entry[entries.length];
            for (Entry<K, V> entry : entries) {
                K key = Objects.requireNonNull(entry.getKey());
                V value = Objects.requireNonNull(entry.getValue());
                int index = home(key, table.length);
                while (table[index] != null) {
                    if (key.equals(table[index].getKey())) {
                        throw new IllegalArgumentException("duplicate key: " + key);
                    }
                    index = (index + 1) % table.length;
                }
                table[index] = new ImmutableEntry<>(key, value);
            }
            return table;
        }

        @Override
        public int size() {
            return data.length;
        }

        @Override
        public boolean isEmpty() {
            return data.length == 0;
        }

        @Override
        public boolean containsValue(Object value) {
            Objects.requireNonNull(value);
            if (value == null) {
                return false;
            }
            for (Entry<K, V> entry : data) {
                if (value.equals(entry.getValue())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean containsKey(Object key) {
            Objects.requireNonNull(key);
            if (key == null || data.length == 0) {
                return false;
            }
            int suggestedIndex = Math.floorMod(key.hashCode(), data.length);
            for (int i = suggestedIndex; i < data.length; ++i) {
                if (key.equals(data[i].getKey())) {
                    return true;
                }
            }
            for (int i = 0; i < suggestedIndex; ++i) {
                if (key.equals(data[i].getKey())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public V get(Object key) {
            Objects.requireNonNull(key);
            if (key == null || data.length == 0) {
                return null;
            }
            int suggestedIndex = Math.floorMod(key.hashCode(), data.length);
            for (int i = suggestedIndex; i < data.length; ++i) {
                Entry<K, V> entry = data[i];
                if (key.equals(entry.getKey())) {
                    return entry.getValue();
                }
            }
            for (int i = 0; i < suggestedIndex; ++i) {
                Entry<K, V> entry = data[i];
                if (key.equals(entry.getKey())) {
                    return entry.getValue();
                }
            }
            return null;
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            if (entrySet == null) {
                entrySet = new MapEntries<>(this, data);
            }
            return entrySet;
        }

        @Override
        public Set<K> keySet() {
            if (keySet == null) {
                keySet = new MapKeys<>(this);
            }
            return keySet;
        }

        @Override
        public Collection<V> values() {
            if (values == null) {
                values = new MapValues<>(this);
            }
            return values;
        }
    }

    // brolgac: the key, value and entry views of Map.of, Map.ofEntries and Map.copyOf, matched to
    // OpenJDK 25 by tests/probes/MapOfViews.java. Lookups go through the map, so a null argument
    // throws where the map's own lookup does. Every other call iterates, and a mutator throws only
    // when it reaches an element to remove. The entry set of a one-entry map is not one of these:
    // it refuses every mutator, as Set.of does.

    /** The key view of an unmodifiable map. */
    static final class MapKeys<K> extends AbstractSet<K> {
        private final Map<K, ?> map;

        MapKeys(Map<K, ?> map) {
            this.map = map;
        }

        @Override
        public Iterator<K> iterator() {
            Iterator<? extends Map.Entry<K, ?>> entries = map.entrySet().iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return entries.hasNext();
                }

                @Override
                public K next() {
                    return entries.next().getKey();
                }
            };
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
        public void clear() {
            throw new UnsupportedOperationException();
        }
    }

    /** The value view of an unmodifiable map. */
    static final class MapValues<V> extends AbstractCollection<V> {
        private final Map<?, V> map;

        MapValues(Map<?, V> map) {
            this.map = map;
        }

        @Override
        public Iterator<V> iterator() {
            Iterator<? extends Map.Entry<?, V>> entries = map.entrySet().iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return entries.hasNext();
                }

                @Override
                public V next() {
                    return entries.next().getValue();
                }
            };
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
        public void clear() {
            throw new UnsupportedOperationException();
        }
    }

    /** The entry view of an unmodifiable map with no entries or more than one. */
    static final class MapEntries<K, V> extends AbstractSet<Map.Entry<K, V>> {
        private final Map<K, V> map;
        private final Map.Entry<K, V>[] entries;

        @SafeVarargs
        @SuppressWarnings("varargs")
        MapEntries(Map<K, V> map, Map.Entry<K, V>... entries) {
            this.map = map;
            this.entries = entries;
        }

        @Override
        public Iterator<Map.Entry<K, V>> iterator() {
            return new Iterator<>() {
                private int index;

                @Override
                public boolean hasNext() {
                    return index < entries.length;
                }

                @Override
                public Map.Entry<K, V> next() {
                    if (index >= entries.length) {
                        throw new NoSuchElementException();
                    }
                    return entries[index++];
                }
            };
        }

        @Override
        public int size() {
            return entries.length;
        }

        @Override
        public boolean contains(Object o) {
            if (!(o instanceof Map.Entry<?, ?> e) || e.getKey() == null || !map.containsKey(e.getKey())) {
                return false;
            }
            Object value = e.getValue();
            return value != null && value.equals(map.get(e.getKey()));
        }
    }

    static abstract class AbstractImmutableList<T> extends AbstractList<T> implements RandomAccess {
        @Override
        boolean __jrtKeepsCause(boolean listIterator) {
            return false;
        }

        @Override
        public Object[] toArray() {
            Object[] array = new Object[size()];
            for (int i = 0; i < array.length; i++) {
                array[i] = get(i);
            }
            return array;
        }

        @Override
        public boolean contains(Object o) {
            return indexOf(o) >= 0;
        }

        @Override
        public void clear() {
            throw new UnsupportedOperationException();
        }

        @Override
        public T remove(int index) {
            throw new UnsupportedOperationException();
        }

        @Override
        protected void removeRange(int start, int end) {
            // An empty range changes nothing: by probe, an empty sublist takes a clear.
            if (start != end) {
                throw new UnsupportedOperationException();
            }
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean removeIf(Predicate<? super T> filter) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            throw new UnsupportedOperationException();
        }
    }

    /**
     * The lists of List.of, copyOf and Stream.toList. They refuse every mutator, even a sort or
     * replaceAll that would change nothing, and reject a null search argument, except
     * ListAllowingNulls. Collections.emptyList and singletonList do neither.
     */
    static abstract class AbstractUnmodifiableList<T> extends AbstractImmutableList<T> {
        @Override
        public int indexOf(Object o) {
            Objects.requireNonNull(o);
            return super.indexOf(o);
        }

        @Override
        public int lastIndexOf(Object o) {
            Objects.requireNonNull(o);
            return super.lastIndexOf(o);
        }

        @Override
        public void sort(Comparator<? super T> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void replaceAll(UnaryOperator<T> operator) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean remove(Object o) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean addAll(Collection<? extends T> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean addAll(int index, Collection<? extends T> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public T removeFirst() {
            throw new UnsupportedOperationException();
        }

        @Override
        public T removeLast() {
            throw new UnsupportedOperationException();
        }

        // The JVM's sublists and reversed views of these lists refuse every mutator too, also one
        // that would change nothing (fixture BulkSelf).
        @Override
        public List<T> subList(int fromIndex, int toIndex) {
            return new UnmodifiableView<>(super.subList(fromIndex, toIndex), null);
        }

        @Override
        public List<T> reversed() {
            return new UnmodifiableView<>(super.reversed(), this);
        }
    }

    /** A sublist or reversed view that reads and searches as {@code items} does. */
    private static final class UnmodifiableView<T> extends AbstractUnmodifiableList<T> {
        private final List<T> items;
        private final List<T> turned;

        UnmodifiableView(List<T> items, List<T> turned) {
            this.items = items;
            this.turned = turned;
        }

        @Override
        public T get(int index) {
            return items.get(index);
        }

        @Override
        public int size() {
            return items.size();
        }

        @Override
        public boolean contains(Object o) {
            return items.contains(o);
        }

        @Override
        public int indexOf(Object o) {
            return items.indexOf(o);
        }

        @Override
        public int lastIndexOf(Object o) {
            return items.lastIndexOf(o);
        }

        @Override
        public List<T> reversed() {
            return turned != null ? turned : super.reversed();
        }

        // Where this reads backwards: a range is the reversed view of the source's range, and an
        // empty one has no first or last element (fixtures ListIndexErrors, UnmodifiableListViews).
        @Override
        public List<T> subList(int fromIndex, int toIndex) {
            if (turned == null) {
                return super.subList(fromIndex, toIndex);
            }
            int size = size();
            Objects.checkFromToIndex(fromIndex, toIndex, size);
            return turned.subList(size - toIndex, size - fromIndex).reversed();
        }

        @Override
        public T removeFirst() {
            if (turned != null && isEmpty()) {
                throw new NoSuchElementException();
            }
            return super.removeFirst();
        }

        @Override
        public T removeLast() {
            if (turned != null && isEmpty()) {
                throw new NoSuchElementException();
            }
            return super.removeLast();
        }

        @Override
        public Spliterator<T> spliterator() {
            return items.spliterator();
        }

        @Override
        public int __jrtCharacteristics() {
            return items.__jrtCharacteristics();
        }
    }

    /**
     * Stream.toList's result: unmodifiable, but it holds nulls, so it is not value-based and
     * List.copyOf copies it.
     */
    public static final class ListAllowingNulls<T> extends AbstractUnmodifiableList<T> {
        private final Object[] elements;

        public ListAllowingNulls(Collection<? extends T> collection) {
            this.elements = collection.toArray();
        }

        /** Takes the array over; the caller must not change it afterwards. */
        public ListAllowingNulls(Object[] elements) {
            this.elements = elements;
        }

        @Override
        @SuppressWarnings("unchecked")
        public T get(int index) {
            // By probe, ArrayIndexOutOfBoundsException, as the array access gives (ListIndexErrors).
            return (T) elements[index];
        }

        @Override
        public int size() {
            return elements.length;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Stream<T> stream() {
            return Stream.__jrtFromArray((T[]) elements, 0, elements.length, __jrtCharacteristics());
        }

        @Override
        public int indexOf(Object o) {
            for (int i = 0; i < elements.length; i++) {
                if (Objects.equals(o, elements[i])) {
                    return i;
                }
            }
            return -1;
        }

        @Override
        public int lastIndexOf(Object o) {
            for (int i = elements.length - 1; i >= 0; i--) {
                if (Objects.equals(o, elements[i])) {
                    return i;
                }
            }
            return -1;
        }
    }

    static abstract class AbstractImmutableSet<T> extends AbstractSet<T> {
        @Override
        public void clear() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean remove(Object o) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean removeIf(Predicate<? super T> filter) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            throw new UnsupportedOperationException();
        }
    }

    /** The sets of Set.of and copyOf, which refuse even a call that would change nothing. */
    static abstract class AbstractUnmodifiableSet<T> extends AbstractImmutableSet<T> {
        @Override
        public boolean add(T e) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean addAll(Collection<? extends T> c) {
            throw new UnsupportedOperationException();
        }
    }

    static abstract class AbstractImmutableMap<K, V> extends AbstractMap<K, V> {
        @Override
        public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V put(K key, V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void putAll(Map<? extends K, ? extends V> m) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V remove(Object key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void clear() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean remove(Object key, Object value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean replace(K key, V value, V newValue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V replace(K key, V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V putIfAbsent(K key, V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
            throw new UnsupportedOperationException();
        }

        @Override
        public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
            throw new UnsupportedOperationException();
        }
    }

    static class ImmutableEntry<K, V> implements Map.Entry<K, V>, Cloneable {
        K key;
        V value;

        ImmutableEntry(K theKey, V theValue) {
            key = theKey;
            value = theValue;
        }

        @Override
        public Object clone() {
            try {
                return super.clone();
            } catch (CloneNotSupportedException e) {
                return null;
            }
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (object instanceof Map.Entry<?, ?> entry) {
                return key.equals(entry.getKey()) && value.equals(entry.getValue());
            }
            return false;
        }

        @Override
        public K getKey() {
            return key;
        }

        @Override
        public V getValue() {
            return value;
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(key) ^ Objects.hashCode(value);
        }

        @Override
        public V setValue(V object) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String toString() {
            return key + "=" + value;
        }
    }
}
