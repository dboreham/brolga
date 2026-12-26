package java.util.concurrent;

import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Map;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.SortedEntries.Node;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * The mappings of a {@link SortedEntries} whose keys lie between two bounds, in rising or in
 * falling key order, as a map that writes through. With no bounds and in rising order it is all
 * of a {@link ConcurrentSkipListMap}; every range and descending view of that map, and of a
 * {@link ConcurrentSkipListSet}, is one of these too.
 *
 * <p>A comparison calls the program, which may change the mappings (see {@link SortedEntries}).
 * A node found here is therefore looked at again after its key was compared with a bound, and
 * one that was removed meanwhile is searched for anew; a node is read, changed or removed with
 * no comparison after the last look. An equality test of values calls the program as well, and
 * what it tested is acted on only when it is still the node's value afterwards.
 *
 * <p>The methods that apply a function are {@link ConcurrentMap}'s own, as they are for the
 * range views of the JDK's map; {@link ConcurrentSkipListMap} has its own for the whole map.
 */
final class SortedRange<K, V> extends AbstractMap<K, V> implements ConcurrentNavigableMap<K, V> {
    static final int KEYS = 0;
    static final int VALUES = 1;
    static final int ENTRIES = 2;

    private static final int IN_ORDER = Spliterator.CONCURRENT | Spliterator.NONNULL | Spliterator.ORDERED;
    private static final int BY_KEY = IN_ORDER | Spliterator.DISTINCT | Spliterator.SORTED;

    final SortedEntries<K, V> entries;
    /** The bounds in the order of the entries, null where there is none. */
    private final K lo;
    private final K hi;
    private final boolean loInclusive;
    private final boolean hiInclusive;
    private final boolean descending;

    private SortedKeys<K> keys;
    private Values values;
    private Entries entrySet;
    private SortedRange<K, V> reverse;

    SortedRange(SortedEntries<K, V> entries) {
        this(entries, null, false, null, false, false);
    }

    private SortedRange(SortedEntries<K, V> entries, K lo, boolean loInclusive, K hi, boolean hiInclusive,
            boolean descending) {
        this.entries = entries;
        this.lo = lo;
        this.loInclusive = loInclusive;
        this.hi = hi;
        this.hiInclusive = hiInclusive;
        this.descending = descending;
    }

    /** Whether the key lies past the upper bound, or before the lower one when not {@code above}. */
    private boolean beyond(Object key, boolean above) {
        K bound = above ? hi : lo;
        if (bound == null) {
            return false;
        }
        int order = entries.compare(key, bound);
        return above ? order > 0 || (order == 0 && !hiInclusive) : order < 0 || (order == 0 && !loInclusive);
    }

    private boolean holds(Object key) {
        return !beyond(key, false) && !beyond(key, true);
    }

    private void check(K key) {
        if (!holds(key)) {
            throw new IllegalArgumentException("key out of range");
        }
    }

    /** The node of the least key in the range, or of the greatest; null when the range is empty. */
    private Node<K, V> end(boolean low) {
        K bound = low ? lo : hi;
        while (true) {
            Node<K, V> node = bound == null
                    ? entries.end(low)
                    : entries.near(bound, low, low ? loInclusive : hiInclusive);
            if (node == null || beyond(node.key, low)) {
                return null;
            }
            if (node.value != null) {
                return node;
            }
        }
    }

    /** The node in the range nearest above the key, or below it, as {@link SortedEntries#near}. */
    private Node<K, V> near(Object key, boolean above, boolean orEqual) {
        Objects.requireNonNull(key);
        if (beyond(key, !above)) {
            return end(above);
        }
        while (true) {
            Node<K, V> node = entries.near(key, above, orEqual);
            if (node == null || beyond(node.key, above)) {
                return null;
            }
            if (node.value != null) {
                return node;
            }
        }
    }

    /** The node in the range that follows this one, which may have been removed, going up or down. */
    private Node<K, V> step(Node<K, V> node, boolean up) {
        while (true) {
            node = entries.step(node, up);
            if (node == null || beyond(node.key, up)) {
                return null;
            }
            if (node.value != null) {
                return node;
            }
        }
    }

    /** The node of a key, or null when the key has none or lies outside the range. */
    private Node<K, V> lookup(Object key) {
        Objects.requireNonNull(key);
        return holds(key) ? entries.find(key) : null;
    }

    private static <K, V> Map.Entry<K, V> entry(Node<K, V> node) {
        return node == null ? null : new SimpleImmutableEntry<>(node.key, node.value);
    }

    private static <K, V> K key(Node<K, V> node) {
        return node == null ? null : node.key;
    }

    private static <K, V> K present(Node<K, V> node) {
        if (node == null) {
            throw new NoSuchElementException();
        }
        return node.key;
    }

    private Map.Entry<K, V> poll(boolean low) {
        Node<K, V> node = end(low);
        if (node == null) {
            return null;
        }
        Map.Entry<K, V> entry = entry(node);
        entries.unlink(node);
        return entry;
    }

    /** A tree of its own with this view's mappings in this view's order. */
    SortedEntries<K, V> copy() {
        SortedEntries<K, V> copy = new SortedEntries<>(comparator());
        boolean up = !descending;
        for (Node<K, V> node = end(up); node != null; node = step(node, up)) {
            copy.append(node.key, node.value);
        }
        return copy;
    }

    @Override
    public int size() {
        if (lo == null && hi == null) {
            return entries.size();
        }
        long count = 0;
        for (Node<K, V> node = end(true); node != null; node = step(node, true)) {
            count++;
        }
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    @Override
    public boolean isEmpty() {
        return end(true) == null;
    }

    @Override
    public boolean containsKey(Object key) {
        return lookup(key) != null;
    }

    @Override
    public V get(Object key) {
        Node<K, V> node = lookup(key);
        return node == null ? null : node.value;
    }

    @Override
    public boolean containsValue(Object value) {
        Objects.requireNonNull(value);
        for (Node<K, V> node = end(true); node != null; node = step(node, true)) {
            if (value.equals(node.value)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public V put(K key, V value) {
        check(Objects.requireNonNull(key));
        Objects.requireNonNull(value);
        return entries.put(key, value, false);
    }

    @Override
    public V putIfAbsent(K key, V value) {
        check(Objects.requireNonNull(key));
        Objects.requireNonNull(value);
        return entries.put(key, value, true);
    }

    @Override
    public V remove(Object key) {
        Node<K, V> node = lookup(key);
        return node == null ? null : entries.unlink(node);
    }

    /** Removes the mapping when the value equals the one it has once the test has returned. */
    @Override
    public boolean remove(Object key, Object value) {
        Objects.requireNonNull(key);
        if (value == null) {
            return false;
        }
        while (true) {
            Node<K, V> node = lookup(key);
            if (node == null) {
                return false;
            }
            V mapped = node.value;
            if (!value.equals(mapped)) {
                return false;
            }
            if (node.value == mapped) {
                entries.unlink(node);
                return true;
            }
        }
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        check(Objects.requireNonNull(key));
        Objects.requireNonNull(oldValue);
        Objects.requireNonNull(newValue);
        while (true) {
            Node<K, V> node = entries.find(key);
            if (node == null) {
                return false;
            }
            V mapped = node.value;
            if (!oldValue.equals(mapped)) {
                return false;
            }
            if (node.value == mapped) {
                node.value = newValue;
                return true;
            }
        }
    }

    @Override
    public V replace(K key, V value) {
        check(Objects.requireNonNull(key));
        Objects.requireNonNull(value);
        Node<K, V> node = entries.find(key);
        if (node == null) {
            return null;
        }
        V old = node.value;
        node.value = value;
        return old;
    }

    /**
     * Whether the object is a map of this size that maps each key here to an equal value. A key
     * the other map cannot take is one it does not have.
     */
    @Override
    public boolean equals(Object o) {
        if (o == this) {
            return true;
        }
        if (!(o instanceof Map<?, ?> other) || other.size() != size()) {
            return false;
        }
        boolean up = !descending;
        try {
            for (Node<K, V> node = end(up); node != null; node = step(node, up)) {
                if (!node.value.equals(other.get(node.key))) {
                    return false;
                }
            }
        } catch (ClassCastException | NullPointerException e) {
            return false;
        }
        return true;
    }

    @Override
    public void clear() {
        if (lo == null && hi == null) {
            entries.clear();
            return;
        }
        Node<K, V> node = end(true);
        while (node != null) {
            Node<K, V> next = step(node, true);
            if (node.value != null) {
                entries.unlink(node);
            }
            node = next;
        }
    }

    @Override
    public Comparator<? super K> comparator() {
        return descending ? Collections.reverseOrder(entries.comparator) : entries.comparator;
    }

    @Override
    public K firstKey() {
        return present(end(!descending));
    }

    @Override
    public K lastKey() {
        return present(end(descending));
    }

    @Override
    public Map.Entry<K, V> firstEntry() {
        return entry(end(!descending));
    }

    @Override
    public Map.Entry<K, V> lastEntry() {
        return entry(end(descending));
    }

    @Override
    public Map.Entry<K, V> pollFirstEntry() {
        return poll(!descending);
    }

    @Override
    public Map.Entry<K, V> pollLastEntry() {
        return poll(descending);
    }

    @Override
    public Map.Entry<K, V> lowerEntry(K key) {
        return entry(near(key, descending, false));
    }

    @Override
    public K lowerKey(K key) {
        return key(near(key, descending, false));
    }

    @Override
    public Map.Entry<K, V> floorEntry(K key) {
        return entry(near(key, descending, true));
    }

    @Override
    public K floorKey(K key) {
        return key(near(key, descending, true));
    }

    @Override
    public Map.Entry<K, V> ceilingEntry(K key) {
        return entry(near(key, !descending, true));
    }

    @Override
    public K ceilingKey(K key) {
        return key(near(key, !descending, true));
    }

    @Override
    public Map.Entry<K, V> higherEntry(K key) {
        return entry(near(key, !descending, false));
    }

    @Override
    public K higherKey(K key) {
        return key(near(key, !descending, false));
    }

    /**
     * The part of this range between two more bounds, given in the order of the entries; null
     * leaves the bound this range has. A new bound may not lie outside the one it replaces, and
     * the lower may not come after the upper.
     */
    private SortedRange<K, V> narrow(K from, boolean fromInclusive, K to, boolean toInclusive) {
        if (from != null) {
            refuseOutside(from, fromInclusive, lo, loInclusive, 1);
        }
        if (to != null) {
            refuseOutside(to, toInclusive, hi, hiInclusive, -1);
        }
        K low = from != null ? from : lo;
        K high = to != null ? to : hi;
        if (low != null && high != null && entries.compare(low, high) > 0) {
            throw new IllegalArgumentException("inconsistent range");
        }
        return new SortedRange<>(entries, low, from != null ? fromInclusive : loInclusive,
                high, to != null ? toInclusive : hiInclusive, descending);
    }

    /**
     * Refuses a new bound outside the one it replaces, if there is one. {@code inward} is the
     * sign that a key inside the old bound compares to it with.
     */
    private void refuseOutside(K bound, boolean inclusive, K old, boolean oldInclusive, int inward) {
        if (old == null) {
            return;
        }
        int side = Integer.signum(entries.compare(bound, old)) * inward;
        if (side < 0 || (side == 0 && inclusive && !oldInclusive)) {
            throw new IllegalArgumentException("key out of range");
        }
    }

    @Override
    public SortedRange<K, V> subMap(K fromKey, boolean fromInclusive, K toKey, boolean toInclusive) {
        Objects.requireNonNull(fromKey);
        Objects.requireNonNull(toKey);
        return descending
                ? narrow(toKey, toInclusive, fromKey, fromInclusive)
                : narrow(fromKey, fromInclusive, toKey, toInclusive);
    }

    @Override
    public SortedRange<K, V> headMap(K toKey, boolean inclusive) {
        Objects.requireNonNull(toKey);
        return descending ? narrow(toKey, inclusive, null, false) : narrow(null, false, toKey, inclusive);
    }

    @Override
    public SortedRange<K, V> tailMap(K fromKey, boolean inclusive) {
        Objects.requireNonNull(fromKey);
        return descending ? narrow(null, false, fromKey, inclusive) : narrow(fromKey, inclusive, null, false);
    }

    @Override
    public SortedRange<K, V> subMap(K fromKey, K toKey) {
        return subMap(fromKey, true, toKey, false);
    }

    @Override
    public SortedRange<K, V> headMap(K toKey) {
        return headMap(toKey, false);
    }

    @Override
    public SortedRange<K, V> tailMap(K fromKey) {
        return tailMap(fromKey, true);
    }

    /** The same range in the opposite order; its own descending map is this one. */
    @Override
    public SortedRange<K, V> descendingMap() {
        SortedRange<K, V> view = reverse;
        if (view == null) {
            view = new SortedRange<>(entries, lo, loInclusive, hi, hiInclusive, !descending);
            view.reverse = this;
            reverse = view;
        }
        return view;
    }

    @Override
    public SortedKeys<K> keySet() {
        SortedKeys<K> view = keys;
        if (view == null) {
            view = new SortedKeys<>(this);
            keys = view;
        }
        return view;
    }

    @Override
    public SortedKeys<K> navigableKeySet() {
        return keySet();
    }

    @Override
    public NavigableSet<K> descendingKeySet() {
        return descendingMap().keySet();
    }

    @Override
    public Collection<V> values() {
        Values view = values;
        if (view == null) {
            view = new Values();
            values = view;
        }
        return view;
    }

    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        Entries view = entrySet;
        if (view == null) {
            view = new Entries();
            entrySet = view;
        }
        return view;
    }

    /** Over the keys in this view's order, or against it. */
    Iterator<K> keyIterator(boolean reversed) {
        return new Walk<>(KEYS, descending == reversed);
    }

    Spliterator<K> keySpliterator() {
        return new Split<>(KEYS);
    }

    /** The order SORTED refers to for the entries: this view's order of their keys. */
    Comparator<Map.Entry<K, V>> entryOrder() {
        Comparator<? super K> order = comparator();
        SortedEntries<K, V> natural = entries;
        return order == null
                ? (a, b) -> natural.compare(a.getKey(), b.getKey())
                : (a, b) -> order.compare(a.getKey(), b.getKey());
    }

    /**
     * The equality of this range's key set, its entry set and a set made of it: the object is the
     * set itself, or a set such that each of the two holds the other. They are asked by
     * {@code containsAll}, this one first, and no size is read.
     */
    static boolean sameElements(Set<?> set, Object o) {
        return o instanceof Set<?> other && (other == set || covers(set, other) && covers(other, set));
    }

    /**
     * What {@code all.containsAll(some)} answers, or false where it throws one of the two
     * exceptions {@code Collection} allows a search for an unfit element: an element that cannot
     * be compared, or a null that is not taken, is not held.
     */
    private static boolean covers(Set<?> all, Set<?> some) {
        try {
            return all.containsAll(some);
        } catch (ClassCastException | NullPointerException e) {
            return false;
        }
    }

    /**
     * Removes each mapping whose value, or whose entry, the test accepts. The test calls the
     * program, which may give the key another value meanwhile; that one was not tested, so the
     * mapping goes only if the key still has an equal value afterwards, as
     * {@link #remove(Object, Object)} decides. True when a mapping was removed.
     */
    private <T> boolean removeTested(int kind, Predicate<? super T> filter) {
        Objects.requireNonNull(filter);
        boolean up = !descending;
        boolean removed = false;
        for (Node<K, V> node = end(up); node != null; node = step(node, up)) {
            V value = node.value;
            if (filter.test(SortedRange.<K, V, T>item(kind, node.key, value)) && remove(node.key, value)) {
                removed = true;
            }
        }
        return removed;
    }

    @SuppressWarnings("unchecked")
    private static <K, V, T> T item(int kind, K key, V value) {
        return (T) (kind == KEYS ? key : kind == VALUES ? value : new SimpleImmutableEntry<>(key, value));
    }

    /**
     * The values in this view's order. Its stream, like the key set's and the entry set's, reads
     * the spliterator, which looks at a mapping when it reaches it; an iterator has looked at
     * the next one already.
     */
    private final class Values extends AbstractCollection<V> {
        @Override
        public Iterator<V> iterator() {
            return new Walk<>(VALUES, !descending);
        }

        @Override
        public int size() {
            return SortedRange.this.size();
        }

        @Override
        public boolean isEmpty() {
            return SortedRange.this.isEmpty();
        }

        @Override
        public boolean contains(Object o) {
            return containsValue(o);
        }

        /** Removes the first mapping whose value equals the object once the test has returned. */
        @Override
        public boolean remove(Object o) {
            if (o == null) {
                return false;
            }
            boolean up = !descending;
            for (Node<K, V> node = end(up); node != null; node = step(node, up)) {
                V mapped = node.value;
                if (o.equals(mapped) && node.value == mapped) {
                    entries.unlink(node);
                    return true;
                }
            }
            return false;
        }

        @Override
        public void clear() {
            SortedRange.this.clear();
        }

        @Override
        public boolean removeIf(Predicate<? super V> filter) {
            return removeTested(VALUES, filter);
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return SortedRange.this.<V>removeTested(VALUES, c::contains);
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return SortedRange.this.<V>removeTested(VALUES, e -> !c.contains(e));
        }

        @Override
        public Spliterator<V> spliterator() {
            return new Split<>(VALUES);
        }

        @Override
        public int __jrtCharacteristics() {
            return IN_ORDER;
        }

        @Override
        public Stream<V> __jrtStream() {
            return StreamSupport.stream(spliterator(), false);
        }
    }

    private final class Entries extends AbstractSet<Map.Entry<K, V>> {
        @Override
        public Iterator<Map.Entry<K, V>> iterator() {
            return new Walk<>(ENTRIES, !descending);
        }

        @Override
        public int size() {
            return SortedRange.this.size();
        }

        @Override
        public boolean isEmpty() {
            return SortedRange.this.isEmpty();
        }

        @Override
        public boolean contains(Object o) {
            if (!(o instanceof Map.Entry<?, ?> e)) {
                return false;
            }
            V mapped = get(e.getKey());
            return mapped != null && mapped.equals(e.getValue());
        }

        @Override
        public boolean remove(Object o) {
            return o instanceof Map.Entry<?, ?> e && SortedRange.this.remove(e.getKey(), e.getValue());
        }

        @Override
        public void clear() {
            SortedRange.this.clear();
        }

        @Override
        public boolean removeIf(Predicate<? super Map.Entry<K, V>> filter) {
            return removeTested(ENTRIES, filter);
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return SortedRange.this.<Map.Entry<K, V>>removeTested(ENTRIES, c::contains);
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return SortedRange.this.<Map.Entry<K, V>>removeTested(ENTRIES, e -> !c.contains(e));
        }

        @Override
        public boolean equals(Object o) {
            return sameElements(this, o);
        }

        @Override
        public Spliterator<Map.Entry<K, V>> spliterator() {
            return new Split<>(ENTRIES);
        }

        @Override
        public int __jrtCharacteristics() {
            return BY_KEY;
        }

        @Override
        public Comparator<? super Map.Entry<K, V>> __jrtComparator() {
            return entryOrder();
        }

        @Override
        public Stream<Map.Entry<K, V>> __jrtStream() {
            return StreamSupport.stream(spliterator(), false);
        }
    }

    /**
     * An iterator that holds the mapping it gives next, so a true {@code hasNext} is always
     * followed by that mapping, also when it has been removed in between. It follows the tree
     * from that mapping's node and so reflects later changes beyond it.
     */
    private final class Walk<T> implements Iterator<T> {
        private final int kind;
        private final boolean up;
        private Node<K, V> next;
        private V nextValue;
        /** The node given last, until remove is called. */
        private Node<K, V> given;

        Walk(int kind, boolean up) {
            this.kind = kind;
            this.up = up;
            next = end(up);
            nextValue = next == null ? null : next.value;
        }

        @Override
        public boolean hasNext() {
            return next != null;
        }

        /** Finds the node after the one given before it changes anything, since finding may throw. */
        @Override
        public T next() {
            Node<K, V> node = next;
            if (node == null) {
                throw new NoSuchElementException();
            }
            V value = nextValue;
            Node<K, V> following = step(node, up);
            next = following;
            nextValue = following == null ? null : following.value;
            given = node;
            return item(kind, node.key, value);
        }

        /** Removes the mapping the key given last has now, if it has one. */
        @Override
        public void remove() {
            Node<K, V> node = given;
            if (node == null) {
                throw new IllegalStateException();
            }
            given = null;
            if (node.value == null) {
                node = entries.find(node.key);
            }
            if (node != null) {
                entries.unlink(node);
            }
        }
    }

    /**
     * A spliterator that binds to the tree at its first use and then follows it as an iterator
     * does. A split hands out some of the next mappings as an array of their own.
     */
    private final class Split<T> implements Spliterator<T> {
        private static final int BATCH_STEP = 1024;
        private static final int MAX_BATCH = 1 << 20;

        private final int kind;
        private final boolean up = !descending;
        /** The node handed out last, null before the first. */
        private Node<K, V> at;
        private boolean exhausted;
        private int batch;

        Split(int kind) {
            this.kind = kind;
        }

        private Node<K, V> advance() {
            if (exhausted) {
                return null;
            }
            Node<K, V> node = at == null ? end(up) : step(at, up);
            if (node == null) {
                exhausted = true;
            } else {
                at = node;
            }
            return node;
        }

        @Override
        public boolean tryAdvance(Consumer<? super T> action) {
            Objects.requireNonNull(action);
            Node<K, V> node = advance();
            if (node == null) {
                return false;
            }
            action.accept(item(kind, node.key, node.value));
            return true;
        }

        @Override
        public void forEachRemaining(Consumer<? super T> action) {
            Objects.requireNonNull(action);
            for (Node<K, V> node = advance(); node != null; node = advance()) {
                action.accept(item(kind, node.key, node.value));
            }
        }

        /**
         * Hands out the next mappings, always leaving at least the last one here: an ordered
         * spliterator splits off a strict prefix. A mapping is handed out as it was when its
         * successor was looked for.
         */
        @Override
        public Spliterator<T> trySplit() {
            if (exhausted) {
                return null;
            }
            if (batch < MAX_BATCH) {
                batch += BATCH_STEP;
            }
            int room = Math.min(batch, entries.size() - 1);
            if (room <= 0) {
                return null;
            }
            Node<K, V> node = at == null ? end(up) : step(at, up);
            if (node == null) {
                return null;
            }
            Object[] items = new Object[room];
            int n = 0;
            while (n < room) {
                V value = node.value;
                Node<K, V> following = step(node, up);
                if (following == null) {
                    break;
                }
                items[n++] = item(kind, node.key, value);
                at = node;
                node = following;
            }
            if (n == 0) {
                return null;
            }
            return new Prefix<>(items, 0, n, characteristics(), kind == VALUES ? null : order());
        }

        /**
         * The size of the whole map now, which nothing left to give can exceed, so what a split
         * hands out and what it leaves are both within the estimate before it; unknown for a
         * part of the map.
         */
        @Override
        public long estimateSize() {
            if (exhausted) {
                return 0;
            }
            return lo != null || hi != null ? Long.MAX_VALUE : entries.size();
        }

        @Override
        public int characteristics() {
            return kind == VALUES ? IN_ORDER : BY_KEY;
        }

        @SuppressWarnings("unchecked")
        private Comparator<? super T> order() {
            return (Comparator<? super T>) (kind == KEYS ? comparator() : entryOrder());
        }

        @Override
        public Comparator<? super T> getComparator() {
            if (kind == VALUES) {
                throw new IllegalStateException();
            }
            return order();
        }
    }

    /** What a split handed out: elements in an array, with the characteristics of their source. */
    private static final class Prefix<T> implements Spliterator<T> {
        private final Object[] items;
        private int index;
        private final int fence;
        private final int characteristics;
        private final Comparator<? super T> order;

        Prefix(Object[] items, int index, int fence, int characteristics, Comparator<? super T> order) {
            this.items = items;
            this.index = index;
            this.fence = fence;
            this.characteristics = characteristics;
            this.order = order;
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean tryAdvance(Consumer<? super T> action) {
            Objects.requireNonNull(action);
            if (index == fence) {
                return false;
            }
            action.accept((T) items[index++]);
            return true;
        }

        @Override
        @SuppressWarnings("unchecked")
        public void forEachRemaining(Consumer<? super T> action) {
            Objects.requireNonNull(action);
            while (index < fence) {
                action.accept((T) items[index++]);
            }
        }

        @Override
        public Spliterator<T> trySplit() {
            int middle = (index + fence) >>> 1;
            if (middle == index) {
                return null;
            }
            Prefix<T> prefix = new Prefix<>(items, index, middle, characteristics, order);
            index = middle;
            return prefix;
        }

        @Override
        public long estimateSize() {
            return fence - index;
        }

        @Override
        public int characteristics() {
            return characteristics;
        }

        @Override
        public Comparator<? super T> getComparator() {
            if ((characteristics & Spliterator.SORTED) == 0) {
                throw new IllegalStateException();
            }
            return order;
        }
    }
}
