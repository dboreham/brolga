package java.util.concurrent;

import java.util.AbstractSet;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Map;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * The keys of a {@link SortedRange} as a set that writes through: the key set of a
 * {@link ConcurrentSkipListMap} and of its views, and what a {@link ConcurrentSkipListSet} is
 * made of. Every method is one call on the range, which says how it stays whole across the code
 * it calls. Nothing can be added through it.
 */
final class SortedKeys<K> extends AbstractSet<K> implements NavigableSet<K> {
    private static final int BY_KEY = Spliterator.CONCURRENT | Spliterator.NONNULL | Spliterator.ORDERED
            | Spliterator.DISTINCT | Spliterator.SORTED;

    private final SortedRange<K, ?> map;

    SortedKeys(SortedRange<K, ?> map) {
        this.map = map;
    }

    private static <K> K key(Map.Entry<K, ?> entry) {
        return entry == null ? null : entry.getKey();
    }

    /** The key, or NoSuchElementException for the null an empty set gave. */
    static <K> K present(K key) {
        if (key == null) {
            throw new NoSuchElementException();
        }
        return key;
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
    public boolean contains(Object o) {
        return map.containsKey(o);
    }

    @Override
    public boolean remove(Object o) {
        return map.remove(o) != null;
    }

    @Override
    public void clear() {
        map.clear();
    }

    @Override
    public Iterator<K> iterator() {
        return map.keyIterator(false);
    }

    @Override
    public Iterator<K> descendingIterator() {
        return map.keyIterator(true);
    }

    @Override
    public boolean equals(Object o) {
        return SortedRange.sameElements(this, o);
    }

    @Override
    public Comparator<? super K> comparator() {
        return map.comparator();
    }

    @Override
    public K first() {
        return map.firstKey();
    }

    @Override
    public K last() {
        return map.lastKey();
    }

    @Override
    public K lower(K e) {
        return map.lowerKey(e);
    }

    @Override
    public K floor(K e) {
        return map.floorKey(e);
    }

    @Override
    public K ceiling(K e) {
        return map.ceilingKey(e);
    }

    @Override
    public K higher(K e) {
        return map.higherKey(e);
    }

    @Override
    public K pollFirst() {
        return key(map.pollFirstEntry());
    }

    @Override
    public K pollLast() {
        return key(map.pollLastEntry());
    }

    /** One poll decides, so no change between a test for emptiness and the removal can show. */
    @Override
    public K removeFirst() {
        return present(key(map.pollFirstEntry()));
    }

    @Override
    public K removeLast() {
        return present(key(map.pollLastEntry()));
    }

    @Override
    public NavigableSet<K> subSet(K fromElement, boolean fromInclusive, K toElement, boolean toInclusive) {
        return map.subMap(fromElement, fromInclusive, toElement, toInclusive).keySet();
    }

    @Override
    public NavigableSet<K> headSet(K toElement, boolean inclusive) {
        return map.headMap(toElement, inclusive).keySet();
    }

    @Override
    public NavigableSet<K> tailSet(K fromElement, boolean inclusive) {
        return map.tailMap(fromElement, inclusive).keySet();
    }

    @Override
    public NavigableSet<K> subSet(K fromElement, K toElement) {
        return map.subMap(fromElement, true, toElement, false).keySet();
    }

    @Override
    public NavigableSet<K> headSet(K toElement) {
        return map.headMap(toElement, false).keySet();
    }

    @Override
    public NavigableSet<K> tailSet(K fromElement) {
        return map.tailMap(fromElement, true).keySet();
    }

    @Override
    public NavigableSet<K> descendingSet() {
        return map.descendingMap().keySet();
    }

    @Override
    public Spliterator<K> spliterator() {
        return map.keySpliterator();
    }

    @Override
    public int __jrtCharacteristics() {
        return BY_KEY;
    }

    @Override
    public Comparator<? super K> __jrtComparator() {
        return map.comparator();
    }

    /** The stream reads the spliterator, which looks at a key when it reaches it. */
    @Override
    public Stream<K> __jrtStream() {
        return StreamSupport.stream(spliterator(), false);
    }
}
