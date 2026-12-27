/*
 *  Copyright 2014 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TCollections to java.util.Collections,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;
import java.util.stream.Stream;
import java.util.RandomAccess;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.random.RandomGenerator;
import java.util.Map.Entry;

public final class Collections {
    private Collections() {
    }

    @SuppressWarnings("rawtypes")
    public static final Set EMPTY_SET = new TemplateCollections.AbstractImmutableSet<>() {
        @Override public int size() {
            return 0;
        }
        @Override public Iterator<Object> iterator() {
            return emptyIterator();
        }
        @Override public int __jrtCharacteristics() {
            return Spliterator.SIZED | Spliterator.SUBSIZED;
        }
        @Override public boolean isEmpty() {
            return true;
        }
        @Override public boolean contains(Object o) {
            return false;
        }
        @Override public boolean containsAll(Collection<?> c) {
            return c.isEmpty();
        }
        @Override public boolean remove(Object o) {
            return false;
        }
        @Override public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return false;
        }
        @Override public boolean retainAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return false;
        }
        @Override public boolean removeIf(Predicate<? super Object> filter) {
            Objects.requireNonNull(filter);
            return false;
        }
        @Override public void clear() {
        }
    };

    @SuppressWarnings("rawtypes")
    public static final Map EMPTY_MAP = new TemplateCollections.AbstractImmutableMap<>() {
        @Override public Set<Entry<Object, Object>> entrySet() {
            return emptySet();
        }
        @Override Set<Object> __jrtKeySource() {
            return emptySet();
        }
        @Override
        public int size() {
            return 0;
        }
        @Override public Object get(Object key) {
            return null;
        }
        @Override public boolean isEmpty() {
            return true;
        }
        @Override public boolean containsKey(Object key) {
            return false;
        }
        @Override public boolean containsValue(Object value) {
            return false;
        }
        @Override public Object remove(Object key) {
            return null;
        }
        @Override public void putAll(Map<?, ?> m) {
            if (!m.isEmpty()) {
                throw new UnsupportedOperationException();
            }
        }
        @Override public void clear() {
        }
        @Override public void replaceAll(BiFunction<? super Object, ? super Object, ?> function) {
            Objects.requireNonNull(function);
        }
    };

    @SuppressWarnings("rawtypes")
    public static final List EMPTY_LIST = new TemplateCollections.AbstractImmutableList<>() {
        @Override public Object get(int index) {
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        @Override public int __jrtCharacteristics() {
            return Spliterator.SIZED | Spliterator.SUBSIZED;
        }
        @Override public int size() {
            return 0;
        }
        @Override
        public Iterator<Object> iterator() {
            return emptyIterator();
        }
        @Override
        public ListIterator<Object> listIterator() {
            return emptyListIterator();
        }
        // Unlike listIterator(), a cursor of its own, whose exceptions past an end keep what
        // get() threw (fixture CollectionCalls).
        @Override
        public ListIterator<Object> listIterator(int index) {
            return super.listIterator(index);
        }
        @Override boolean __jrtKeepsCause(boolean listIterator) {
            return true;
        }
        @Override public boolean isEmpty() {
            return true;
        }
        @Override public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return false;
        }
        @Override public boolean retainAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return false;
        }
        @Override public boolean removeIf(Predicate<? super Object> filter) {
            Objects.requireNonNull(filter);
            return false;
        }
        @Override public void clear() {
        }
    };

    private static final Iterator<?> EMPTY_ITERATOR = new Iterator<>() {
        @Override public boolean hasNext() {
            return false;
        }
        @Override public Object next() {
            throw new NoSuchElementException();
        }
        @Override public void remove() {
            throw new IllegalStateException();
        }
    };

    private static final ListIterator<?> EMPTY_LIST_ITERATOR = new ListIterator<>() {
        @Override public boolean hasNext() {
            return false;
        }
        @Override public Object next() {
            throw new NoSuchElementException();
        }
        @Override public void remove() {
            throw new IllegalStateException();
        }
        @Override public boolean hasPrevious() {
            return false;
        }
        @Override public Object previous() {
            throw new NoSuchElementException();
        }
        @Override public int nextIndex() {
            return 0;
        }
        @Override public int previousIndex() {
            return -1;
        }
        @Override public void set(Object e) {
            throw new IllegalStateException();
        }
        @Override public void add(Object e) {
            throw new UnsupportedOperationException();
        }
    };

    @SuppressWarnings("unchecked")
    public static <T> Iterator<T> emptyIterator() {
        return (Iterator<T>) EMPTY_ITERATOR;
    }

    @SuppressWarnings("unchecked")
    public static <T> ListIterator<T> emptyListIterator() {
        return (ListIterator<T>) EMPTY_LIST_ITERATOR;
    }

    @SuppressWarnings("unchecked")
    public static final <T> List<T> emptyList() {
        return (List<T>) EMPTY_LIST;
    }

    public static <T> Enumeration<T> emptyEnumeration() {
        return new Enumeration<>() {
            @Override public boolean hasMoreElements() {
                return false;
            }
            @Override public T nextElement() {
                throw new NoSuchElementException();
            }
            @Override public Iterator<T> asIterator() {
                return emptyIterator();
            }
        };
    }

    @SuppressWarnings("unchecked")
    public static final <T> Set<T> emptySet() {
        return (Set<T>) EMPTY_SET;
    }

    @SuppressWarnings("unchecked")
    public static final <K, V> Map<K, V> emptyMap() {
        return (Map<K, V>) EMPTY_MAP;
    }

    @SuppressWarnings("unchecked")
    public static <E> SortedSet<E> emptySortedSet() {
        return (SortedSet<E>) EmptySortedCollections.SET;
    }

    @SuppressWarnings("unchecked")
    public static <E> NavigableSet<E> emptyNavigableSet() {
        return (NavigableSet<E>) EmptySortedCollections.SET;
    }

    @SuppressWarnings("unchecked")
    public static final <K, V> SortedMap<K, V> emptySortedMap() {
        return (SortedMap<K, V>) EmptySortedCollections.MAP;
    }

    @SuppressWarnings("unchecked")
    public static final <K, V> NavigableMap<K, V> emptyNavigableMap() {
        return (NavigableMap<K, V>) EmptySortedCollections.MAP;
    }

    public static <T> List<T> singletonList(T o) {
        return new TemplateCollections.SingleElementList<>(o);
    }

    public static <T> Set<T> singleton(T o) {
        return new TemplateCollections.SingleElementSet<>(o);
    }

    public static <K, V> Map<K, V> singletonMap(final K key, final V value) {
        final Set<Entry<K, V>> entries = singleton(new AbstractMap.SimpleImmutableEntry<>(key, value));
        return new TemplateCollections.AbstractImmutableMap<>() {
            @Override public Set<Entry<K, V>> entrySet() {
                return entries;
            }
            @Override Set<K> __jrtKeySource() {
                return singleton(entries.iterator().next().getKey());
            }
            @Override Collection<V> __jrtValueSource() {
                return singleton(entries.iterator().next().getValue());
            }
            // By probe, as the entry set does (fixture UnmodifiableListViews).
            @Override boolean __jrtRefusesRemoveIf() {
                return true;
            }
            @Override public V remove(Object k) {
                if (containsKey(k)) {
                    throw new UnsupportedOperationException();
                }
                return null;
            }
            @Override public void putAll(Map<? extends K, ? extends V> m) {
                if (!m.isEmpty()) {
                    throw new UnsupportedOperationException();
                }
            }
        };
    }

    public static <T> List<T> nCopies(final int n, final T o) {
        if (n < 0) {
            throw new IllegalArgumentException("List length = " + n);
        }
        class Copies extends AbstractList<T> implements RandomAccess, Serializable {
            @Override public T get(int index) {
                Objects.checkIndex(index, n);
                return o;
            }
            @Override public int size() {
                return n;
            }
            // A part of it is immutable as it is (fixture ListIndexErrors).
            @Override public List<T> subList(int fromIndex, int toIndex) {
                checkSubListRange(fromIndex, toIndex, n);
                return nCopies(toIndex - fromIndex, o);
            }
            // As on the JVM, no size of it splits and an empty one reports no order.
            @Override public Spliterator<T> spliterator() {
                return Spliterators.__jrtWhole(this, __jrtCharacteristics());
            }
            @Override public int __jrtCharacteristics() {
                return n == 0 ? Spliterator.SIZED | Spliterator.SUBSIZED : super.__jrtCharacteristics();
            }
        }
        return new Copies();
    }

    // brolgac: reads i, then writes j and i, using the value set returns; the order shows when
    // an index is out of range.
    public static void swap(List<?> list, int i, int j) {
        @SuppressWarnings("unchecked")
        List<Object> objList = (List<Object>) list;
        objList.set(i, objList.set(j, objList.get(i)));
    }

    public static void shuffle(List<?> list) {
        shuffle(list, new Random());
    }

    public static void shuffle(List<?> list, Random rnd) {
        shuffle(list, (RandomGenerator) rnd);
    }

    // brolgac: a list without random access is shuffled in an array and written back in place
    // through its iterator, as the JDK documents, rather than cleared and refilled.
    @SuppressWarnings("unchecked")
    public static void shuffle(List<?> list, RandomGenerator rnd) {
        Objects.requireNonNull(rnd);
        int size = list.size();
        if (size < SHUFFLE_IN_PLACE_BELOW || list instanceof RandomAccess) {
            for (int i = size - 1; i > 0; --i) {
                swap(list, i, rnd.nextInt(i + 1));
            }
            return;
        }
        Object[] array = list.toArray();
        for (int i = array.length - 1; i > 0; --i) {
            int j = rnd.nextInt(i + 1);
            Object tmp = array[i];
            array[i] = array[j];
            array[j] = tmp;
        }
        ListIterator<Object> it = ((List<Object>) list).listIterator();
        for (Object element : array) {
            it.next();
            it.set(element);
        }
    }

    public static <T> void sort(List<T> list, Comparator<? super T> c) {
        list.sort(c);
    }

    public static <T extends Comparable<? super T>> void sort(List<T> list) {
        list.sort(null);
    }

    // Below these sizes a sequential list is reached by index, as on the JDK; from them up, by iterators.
    private static final int REVERSE_BY_INDEX_BELOW = 18;
    private static final int ROTATE_BY_CYCLES_BELOW = 100;
    private static final int SEARCH_BY_INDEX_BELOW = 5000;
    private static final int SUBLIST_BY_INDEX_BELOW = 35;
    private static final int SHUFFLE_IN_PLACE_BELOW = 5;
    private static final int FILL_BY_INDEX_BELOW = 25;

    /** Needs only set: a random-access or short list swaps by index, a long sequential one through two iterators. */
    @SuppressWarnings("unchecked")
    public static void reverse(List<?> list) {
        List<Object> objects = (List<Object>) list;
        int size = list.size();
        if (size < REVERSE_BY_INDEX_BELOW || list instanceof RandomAccess) {
            for (int i = 0, j = size - 1; i < j; i++, j--) {
                objects.set(i, objects.set(j, objects.get(i)));
            }
            return;
        }
        ListIterator<Object> front = objects.listIterator();
        ListIterator<Object> back = objects.listIterator(size);
        for (int i = size / 2; i > 0; i--) {
            Object first = front.next();
            front.set(back.previous());
            back.set(first);
        }
    }

    public static <T> int binarySearch(List<? extends Comparable<? super T>> list, T key) {
        return binarySearch(list, key, NaturalOrder.instance());
    }

    /**
     * A random-access or short list is probed by index; a long sequential one walks a single list
     * iterator to each probe, so it costs O(n) steps and O(log n) comparisons, as documented.
     */
    public static <T> int binarySearch(List<? extends T> list, T key, Comparator<? super T> c) {
        Comparator<? super T> order = c != null ? c : NaturalOrder.instance();
        if (!(list instanceof RandomAccess) && list.size() >= SEARCH_BY_INDEX_BELOW) {
            int size = list.size();
            return searchAlong(list.listIterator(), 0, size, key, order);
        }
        int low = 0;
        for (int span = list.size(); span > 0;) {
            // The middle of the span, or the lower of its two middles.
            int half = (span - 1) >>> 1;
            int found = order.compare(list.get(low + half), key);
            if (found < 0) {
                low += half + 1;
                span -= half + 1;
            } else if (found > 0) {
                span = half;
            } else {
                return low + half;
            }
        }
        return -low - 1;
    }

    /** The same search of the {@code span} elements from {@code low}, moving one iterator to each middle. */
    private static <T> int searchAlong(ListIterator<? extends T> cursor, int low, int span, T key,
            Comparator<? super T> order) {
        if (span <= 0) {
            return -low - 1;
        }
        int half = (span - 1) >>> 1;
        int found = order.compare(elementAt(cursor, low + half), key);
        if (found < 0) {
            return searchAlong(cursor, low + half + 1, span - half - 1, key, order);
        }
        return found > 0 ? searchAlong(cursor, low, half, key, order) : low + half;
    }

    /** The element at {@code index}, reached by single steps from where the iterator stands. */
    private static <T> T elementAt(ListIterator<? extends T> it, int index) {
        int next = it.nextIndex();
        boolean forward = index >= next;
        int steps = forward ? index - next + 1 : next - index;
        T element;
        do {
            element = forward ? it.next() : it.previous();
        } while (--steps > 0);
        return element;
    }

    public static <T> void fill(List<? super T> list, T obj) {
        int size = list.size();
        if (size < FILL_BY_INDEX_BELOW || list instanceof RandomAccess) {
            for (int i = 0; i < size; ++i) {
                list.set(i, obj);
            }
        } else {
            for (ListIterator<? super T> iter = list.listIterator(); iter.hasNext();) {
                iter.next();
                iter.set(obj);
            }
        }
    }

    public static <T> void copy(List<? super T> dest, List<? extends T> src) {
        if (src.size() > dest.size()) {
            throw new IndexOutOfBoundsException("Source does not fit in dest");
        }
        if (src instanceof RandomAccess && dest instanceof RandomAccess) {
            for (int i = 0; i < src.size(); ++i) {
                dest.set(i, src.get(i));
            }
        } else {
            ListIterator<? extends T> srcIter = src.listIterator();
            ListIterator<? super T> destIter = dest.listIterator();
            while (srcIter.hasNext()) {
                destIter.next();
                destIter.set(srcIter.next());
            }
        }
    }

    public static <T extends Object & Comparable<? super T>> T min(Collection<? extends T> coll) {
        return min(coll, NaturalOrder.instance());
    }

    public static <T> T min(Collection<? extends T> coll, Comparator<? super T> comp) {
        if (comp == null) {
            comp = NaturalOrder.instance();
        }
        Iterator<? extends T> iter = coll.iterator();
        T min = iter.next();
        while (iter.hasNext()) {
            T elem = iter.next();
            if (comp.compare(elem, min) < 0) {
                min = elem;
            }
        }
        return min;
    }

    public static <T extends Object & Comparable<? super T>> T max(Collection<? extends T> coll) {
        return max(coll, NaturalOrder.instance());
    }

    public static <T> T max(Collection<? extends T> coll, Comparator<? super T> comp) {
        if (comp == null) {
            comp = NaturalOrder.instance();
        }
        Iterator<? extends T> iter = coll.iterator();
        T max = iter.next();
        while (iter.hasNext()) {
            T elem = iter.next();
            if (comp.compare(elem, max) > 0) {
                max = elem;
            }
        }
        return max;
    }

    /**
     * A random-access or short list moves each element once along its cycle, carrying the value set
     * returns; a long sequential list reverses its two parts and then the whole. Only set is needed,
     * and a distance that is a multiple of the size touches nothing.
     */
    // A long sequential list is asked for its size three times, and others once or twice
    // (CollectionCalls).
    @SuppressWarnings("unchecked")
    public static void rotate(List<?> list, int distance) {
        if (list instanceof RandomAccess || list.size() < ROTATE_BY_CYCLES_BELOW) {
            rotateByCycles(list, distance);
            return;
        }
        int size = list.size();
        distance = Math.floorMod(distance, size);
        if (distance == 0) {
            return;
        }
        int split = size - distance;
        reverse(list.subList(0, split));
        reverse(list.subList(split, size));
        reverse(list);
    }

    // One get starts each cycle, and set hands on the element it displaced (CollectionCalls).
    private static <T> void rotateByCycles(List<T> list, int distance) {
        int size = list.size();
        if (size == 0) {
            return;
        }
        int shift = Math.floorMod(distance, size);
        if (shift == 0) {
            return;
        }
        int moved = 0;
        for (int start = 0; moved < size; start++) {
            T carried = list.get(start);
            int i = start;
            do {
                // (i + shift) mod size, without a sum that can overflow.
                i = i < size - shift ? i + shift : i - (size - shift);
                carried = list.set(i, carried);
                moved++;
            } while (i != start);
        }
    }

    public static <T> boolean replaceAll(List<T> list, T oldVal, T newVal) {
        ListIterator<T> iter = list.listIterator();
        boolean hasValue = false;
        while (iter.hasNext()) {
            T e = iter.next();
            if (oldVal == null ? e == null : oldVal.equals(e)) {
                iter.set(newVal);
                hasValue = true;
            }
        }
        return hasValue;
    }

    // brolgac: scans the source in place, by index when it has random access or is short and
    // through a list iterator otherwise. A target element that is null matches null; any other is
    // asked whether it equals the source element.
    public static int indexOfSubList(List<?> source, List<?> target) {
        boolean byIndex = byIndex(source);
        int last = source.size() - target.size();
        for (int i = 0; i <= last; i++) {
            if (matchesAt(source, target, i, byIndex)) {
                return i;
            }
        }
        return -1;
    }

    public static int lastIndexOfSubList(List<?> source, List<?> target) {
        boolean byIndex = byIndex(source);
        for (int i = source.size() - target.size(); i >= 0; i--) {
            if (matchesAt(source, target, i, byIndex)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean byIndex(List<?> source) {
        return source instanceof RandomAccess || source.size() < SUBLIST_BY_INDEX_BELOW;
    }

    private static boolean matchesAt(List<?> source, List<?> target, int start, boolean byIndex) {
        if (byIndex) {
            int j = start;
            for (Object t : target) {
                if (!matches(t, source.get(j++))) {
                    return false;
                }
            }
            return true;
        }
        ListIterator<?> s = source.listIterator(start);
        for (Object t : target) {
            if (!matches(t, s.next())) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(Object t, Object s) {
        return t == null ? s == null : t.equals(s);
    }

    public static <T> List<T> unmodifiableList(final List<? extends T> list) {
        Objects.requireNonNull(list);
        return list instanceof RandomAccess ? new UnmodifiableRandomAccessList<>(list) : new UnmodifiableList<>(list);
    }

    // brolgac: every mutator throws, including a call that would change nothing, and the view keeps
    // the list's random access.
    private static class UnmodifiableList<T> extends AbstractList<T> {
        private final List<? extends T> list;

        UnmodifiableList(List<? extends T> list) {
            this.list = list;
        }

        @Override public T get(int index) {
            return list.get(index);
        }
        @Override public int size() {
            return list.size();
        }
        @Override public String toString() {
            return list.toString();
        }
        // The list's own iterators, so that the view fails as fast as the list and walks a
        // linked list once (fixture AddAllItself).
        @Override public Iterator<T> iterator() {
            return new UnmodifiableIterator<>(list.iterator());
        }
        @Override public ListIterator<T> listIterator() {
            return new UnmodifiableListIterator<>(list.listIterator());
        }
        @Override public ListIterator<T> listIterator(int index) {
            return new UnmodifiableListIterator<>(list.listIterator(index));
        }
        @Override
        @SuppressWarnings("unchecked")
        public Spliterator<T> spliterator() {
            return (Spliterator<T>) list.spliterator();
        }
        @Override
        @SuppressWarnings("unchecked")
        public Stream<T> stream() {
            return (Stream<T>) list.stream();
        }
        @Override
        @SuppressWarnings("unchecked")
        public Stream<T> parallelStream() {
            return (Stream<T>) list.parallelStream();
        }
        @Override public int __jrtCharacteristics() {
            return list.__jrtCharacteristics();
        }
        @Override public List<T> subList(int fromIndex, int toIndex) {
            return unmodifiableList(list.subList(fromIndex, toIndex));
        }
        @Override public boolean remove(Object o) {
            throw new UnsupportedOperationException();
        }
        @Override public boolean addAll(Collection<? extends T> c) {
            throw new UnsupportedOperationException();
        }
        @Override public boolean addAll(int index, Collection<? extends T> c) {
            throw new UnsupportedOperationException();
        }
        @Override public boolean removeAll(Collection<?> c) {
            throw new UnsupportedOperationException();
        }
        @Override public boolean retainAll(Collection<?> c) {
            throw new UnsupportedOperationException();
        }
        @Override public boolean removeIf(Predicate<? super T> filter) {
            throw new UnsupportedOperationException();
        }
        @Override public void replaceAll(UnaryOperator<T> operator) {
            throw new UnsupportedOperationException();
        }
        @Override public void sort(Comparator<? super T> c) {
            throw new UnsupportedOperationException();
        }
        @Override public void clear() {
            throw new UnsupportedOperationException();
        }
    }

    private static final class UnmodifiableRandomAccessList<T> extends UnmodifiableList<T> implements RandomAccess {
        UnmodifiableRandomAccessList(List<? extends T> list) {
            super(list);
        }
    }

    // brolgac: a wrapper from the same method is returned as it is, as on the JVM. A sorted map's view
    // that reports absence when empty is wrapped, so that the result refuses removals outright.
    @SuppressWarnings("unchecked")
    public static <T> SequencedCollection<T> unmodifiableSequencedCollection(SequencedCollection<? extends T> c) {
        Objects.requireNonNull(c);
        if (c.getClass() == UnmodifiableSequencedCollection.class
                && !((UnmodifiableSequencedCollection<?>) c).emptyReportsAbsence) {
            return (SequencedCollection<T>) c;
        }
        return new UnmodifiableSequencedCollection<>(c);
    }

    @SuppressWarnings("unchecked")
    public static <T> SequencedSet<T> unmodifiableSequencedSet(SequencedSet<? extends T> s) {
        Objects.requireNonNull(s);
        if (s.getClass() == UnmodifiableSequencedSet.class
                && !((UnmodifiableSequencedSet<?>) s).emptyReportsAbsence) {
            return (SequencedSet<T>) s;
        }
        return new UnmodifiableSequencedSet<>(s);
    }

    public static <T> Collection<T> unmodifiableCollection(final Collection<? extends T> c) {
        Objects.requireNonNull(c);
        return new UnmodifiableCollection<>(c);
    }

    public static <T> Set<T> unmodifiableSet(final Set<? extends T> s) {
        Objects.requireNonNull(s);
        return new UnmodifiableSet<>(s);
    }

    public static <T> SortedSet<T> unmodifiableSortedSet(SortedSet<T> s) {
        Objects.requireNonNull(s);
        return new UnmodifiableSortedSet<>(s);
    }

    public static <T> NavigableSet<T> unmodifiableNavigableSet(NavigableSet<T> s) {
        Objects.requireNonNull(s);
        return new UnmodifiableNavigableSet<>(s);
    }

    public static <K, V> NavigableMap<K, V> unmodifiableNavigableMap(NavigableMap<K, ? extends V> m) {
        Objects.requireNonNull(m);
        return new UnmodifiableNavigableMap<>(m);
    }

    public static <K, V> Map<K, V> unmodifiableMap(Map<? extends K, ? extends V> m) {
        Objects.requireNonNull(m);
        return new UnmodifiableMap<>(m);
    }

    public static <K, V> SequencedMap<K, V> unmodifiableSequencedMap(SequencedMap<? extends K, ? extends V> m) {
        Objects.requireNonNull(m);
        return new UnmodifiableSequencedMap<>(m);
    }

    public static <K, V> SortedMap<K, V> unmodifiableSortedMap(SortedMap<K, ? extends V> m) {
        Objects.requireNonNull(m);
        return new UnmodifiableSortedMap<>(m);
    }

    public static <T> Collection<T> synchronizedCollection(Collection<T> c) {
        return new SynchronizedCollections.OfCollection<>(c);
    }

    public static <T> Set<T> synchronizedSet(Set<T> s) {
        return new SynchronizedCollections.OfSet<>(s);
    }

    public static <T> SortedSet<T> synchronizedSortedSet(SortedSet<T> s) {
        return new SynchronizedCollections.OfSortedSet<>(s);
    }

    public static <T> List<T> synchronizedList(List<T> list) {
        return SynchronizedCollections.OfList.of(list);
    }

    public static <K, V> Map<K, V> synchronizedMap(Map<K, V> m) {
        return new SynchronizedCollections.OfMap<>(m);
    }

    public static <K, V> SortedMap<K, V> synchronizedSortedMap(SortedMap<K, V> m) {
        return new SynchronizedCollections.OfSortedMap<>(m);
    }

    public static <K, V> NavigableMap<K, V> synchronizedNavigableMap(NavigableMap<K, V> m) {
        return new SynchronizedCollections.OfNavigableMap<>(m);
    }

    public static <T> NavigableSet<T> synchronizedNavigableSet(NavigableSet<T> s) {
        return new SynchronizedCollections.OfNavigableSet<>(s);
    }

    @SuppressWarnings("unchecked")
    public static <T> Comparator<T> reverseOrder() {
        return (Comparator<T>) reverseOrder;
    }

    @SuppressWarnings("unchecked")
    private static Comparator<Object> reverseOrder = (o1, o2) -> ((Comparable<Object>) o2).compareTo(o1);

    public static <T> Comparator<T> reverseOrder(final Comparator<T> cmp) {
        if (cmp == null) {
            return reverseOrder();
        }
        return (o1, o2) -> cmp.compare(o2, o1);
    }

    public static <T> Enumeration<T> enumeration(Collection<T> c) {
        final Iterator<T> iter = c.iterator();
        return new Enumeration<>() {
            @Override public boolean hasMoreElements() {
                return iter.hasNext();
            }
            @Override public T nextElement() {
                return iter.next();
            }
        };
    }

    public static <T> ArrayList<T> list(Enumeration<T> e) {
        ArrayList<T> list = new ArrayList<>();
        while (e.hasMoreElements()) {
            list.add(e.nextElement());
        }
        return list;
    }

    public static <E> Collection<E> checkedCollection(Collection<E> c, Class<E> type) {
        return new CheckedCollection<>(c, type);
    }

    public static <E> Queue<E> checkedQueue(Queue<E> queue, Class<E> type) {
        return new CheckedQueue<>(queue, type);
    }

    public static <E> Set<E> checkedSet(Set<E> s, Class<E> type) {
        return new CheckedSet<>(s, type);
    }

    public static <E> List<E> checkedList(List<E> list, Class<E> type) {
        return CheckedList.of(list, type);
    }

    public static <K, V> Map<K, V> checkedMap(Map<K, V> m, Class<K> keyType, Class<V> valueType) {
        return new CheckedMap<>(m, keyType, valueType);
    }

    public static <E> SortedSet<E> checkedSortedSet(SortedSet<E> s, Class<E> type) {
        return new CheckedSortedSet<>(s, type);
    }

    public static <E> NavigableSet<E> checkedNavigableSet(NavigableSet<E> s, Class<E> type) {
        return new CheckedNavigableSet<>(s, type);
    }

    public static <K, V> SortedMap<K, V> checkedSortedMap(SortedMap<K, V> m, Class<K> keyType, Class<V> valueType) {
        return new CheckedSortedMap<>(m, keyType, valueType);
    }

    public static <K, V> NavigableMap<K, V> checkedNavigableMap(NavigableMap<K, V> m, Class<K> keyType,
            Class<V> valueType) {
        return new CheckedNavigableMap<>(m, keyType, valueType);
    }

    public static <T> Queue<T> asLifoQueue(Deque<T> deque) {
        return new LifoQueue<>(deque);
    }

    public static int frequency(Collection<?> c, Object o) {
        int freq = 0;
        for (Iterator<?> iter = c.iterator(); iter.hasNext();) {
            Object e = iter.next();
            if (o == null ? e == null : o.equals(e)) {
                ++freq;
            }
        }
        return freq;
    }

    // brolgac: a lone set is the side that is searched; otherwise the smaller side is walked.
    // An empty side asks nothing of the other's elements.
    public static boolean disjoint(Collection<?> c1, Collection<?> c2) {
        Objects.requireNonNull(c1);
        Objects.requireNonNull(c2);
        if (c1.isEmpty() || c2.isEmpty()) {
            return true;
        }
        boolean walkSecond;
        if (c1 instanceof Set != c2 instanceof Set) {
            walkSecond = c1 instanceof Set;
        } else if (c1 instanceof Set) {
            walkSecond = c2.size() <= c1.size();
        } else {
            walkSecond = c2.size() < c1.size();
        }
        Collection<?> walked = walkSecond ? c2 : c1;
        Collection<?> searched = walkSecond ? c1 : c2;
        for (Iterator<?> iter = walked.iterator(); iter.hasNext();) {
            if (searched.contains(iter.next())) {
                return false;
            }
        }
        return true;
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    public static <T> boolean addAll(Collection<? super T> c, T... elements) {
        // One add() for each element (CollectionCalls).
        boolean changed = false;
        for (T element : elements) {
            changed |= c.add(element);
        }
        return changed;
    }

    public static <E> Set<E> newSetFromMap(Map<E, Boolean> map) {
        if (!map.isEmpty()) {
            throw new IllegalArgumentException("Map is non-empty");
        }
        return new SetFromMap<>(map);
    }

    public static <E> SequencedSet<E> newSequencedSetFromMap(SequencedMap<E, Boolean> map) {
        if (!map.isEmpty()) {
            throw new IllegalArgumentException("Map is non-empty");
        }
        return new SetFromMap.SequencedSetFromMap<E>(map);
    }
}
