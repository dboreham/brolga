package java.util.concurrent;

import java.io.Serializable;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.NavigableSet;
import java.util.SortedSet;
import java.util.Spliterator;
import java.util.stream.Stream;

/**
 * A set in the order of its elements whose iterators follow it and never throw
 * {@code ConcurrentModificationException}; no element is null. The elements are the keys of a
 * {@link SortedRange}, which with {@link SortedEntries} says how the set stays whole across the
 * code it calls. A range of this set and its descending view are sets of this class over a
 * narrower or reversed range of the same elements.
 *
 * <p>Of the methods declared here only {@link #equals} calls methods that a subclass can override,
 * so no other runs a program's override unless the program calls it. The methods this class does
 * not declare are those of {@link AbstractSet} and of the interfaces, which document what they
 * call.
 */
public class ConcurrentSkipListSet<E> extends AbstractSet<E> implements NavigableSet<E>, Cloneable, Serializable {
    private SortedRange<E, Object> map;

    public ConcurrentSkipListSet() {
        map = new SortedRange<>(new SortedEntries<>(null));
    }

    public ConcurrentSkipListSet(Comparator<? super E> comparator) {
        map = new SortedRange<>(new SortedEntries<>(comparator));
    }

    // Through addAll(), which a subclass may override (fixture CollectionConstructorCalls).
    @SuppressWarnings("this-escape")
    public ConcurrentSkipListSet(Collection<? extends E> c) {
        map = new SortedRange<>(new SortedEntries<>(null));
        addAll(c);
    }

    public ConcurrentSkipListSet(SortedSet<E> s) {
        map = new SortedRange<>(new SortedEntries<>(s.comparator()));
        for (E e : s) {
            map.putIfAbsent(e, Boolean.TRUE);
        }
    }

    /** A view: the set of a range's keys. */
    private ConcurrentSkipListSet(SortedRange<E, Object> map) {
        this.map = map;
    }

    /**
     * A set of its own with these elements in this order. The copy of a range or of a descending
     * view holds what the view holds, in the view's order, and has no bounds.
     */
    @Override
    public ConcurrentSkipListSet<E> clone() {
        try {
            @SuppressWarnings("unchecked")
            ConcurrentSkipListSet<E> copy = (ConcurrentSkipListSet<E>) super.clone();
            copy.map = new SortedRange<>(map.copy());
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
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
    public boolean contains(Object o) {
        return map.containsKey(o);
    }

    @Override
    public boolean add(E e) {
        return map.putIfAbsent(e, Boolean.TRUE) == null;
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
    public Iterator<E> iterator() {
        return map.keyIterator(false);
    }

    @Override
    public Iterator<E> descendingIterator() {
        return map.keyIterator(true);
    }

    /**
     * Whether the object is this set, or a set that this set holds all of and that holds all of
     * this set. Both are asked by {@code containsAll}, so a subclass's overrides take part.
     */
    @Override
    public boolean equals(Object o) {
        return SortedRange.sameElements(this, o);
    }

    /** Removes each element of the collection that is here, whichever of the two is larger. */
    @Override
    public boolean removeAll(Collection<?> c) {
        boolean changed = false;
        for (Object e : c) {
            if (map.remove(e) != null) {
                changed = true;
            }
        }
        return changed;
    }

    @Override
    public E lower(E e) {
        return map.lowerKey(e);
    }

    @Override
    public E floor(E e) {
        return map.floorKey(e);
    }

    @Override
    public E ceiling(E e) {
        return map.ceilingKey(e);
    }

    @Override
    public E higher(E e) {
        return map.higherKey(e);
    }

    @Override
    public E pollFirst() {
        return map.keySet().pollFirst();
    }

    @Override
    public E pollLast() {
        return map.keySet().pollLast();
    }

    /** One poll decides, so no change between a test for emptiness and the removal can show. */
    @Override
    public E removeFirst() {
        return map.keySet().removeFirst();
    }

    @Override
    public E removeLast() {
        return map.keySet().removeLast();
    }

    @Override
    public Comparator<? super E> comparator() {
        return map.comparator();
    }

    @Override
    public E first() {
        return map.firstKey();
    }

    @Override
    public E last() {
        return map.lastKey();
    }

    /** An element's place is its order, so none can be added first. */
    @Override
    public void addFirst(E e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void addLast(E e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public NavigableSet<E> subSet(E fromElement, boolean fromInclusive, E toElement, boolean toInclusive) {
        return new ConcurrentSkipListSet<>(map.subMap(fromElement, fromInclusive, toElement, toInclusive));
    }

    @Override
    public NavigableSet<E> headSet(E toElement, boolean inclusive) {
        return new ConcurrentSkipListSet<>(map.headMap(toElement, inclusive));
    }

    @Override
    public NavigableSet<E> tailSet(E fromElement, boolean inclusive) {
        return new ConcurrentSkipListSet<>(map.tailMap(fromElement, inclusive));
    }

    @Override
    public NavigableSet<E> subSet(E fromElement, E toElement) {
        return new ConcurrentSkipListSet<>(map.subMap(fromElement, true, toElement, false));
    }

    @Override
    public NavigableSet<E> headSet(E toElement) {
        return new ConcurrentSkipListSet<>(map.headMap(toElement, false));
    }

    @Override
    public NavigableSet<E> tailSet(E fromElement) {
        return new ConcurrentSkipListSet<>(map.tailMap(fromElement, true));
    }

    @Override
    public NavigableSet<E> descendingSet() {
        return new ConcurrentSkipListSet<>(map.descendingMap());
    }

    @Override
    public Spliterator<E> spliterator() {
        return map.keySpliterator();
    }

    /** What a stream over this set reports, as its spliterator does. */
    @Override
    public int __jrtCharacteristics() {
        return map.keySet().__jrtCharacteristics();
    }

    @Override
    public Comparator<? super E> __jrtComparator() {
        return map.comparator();
    }

    /** The stream reads the elements as the spliterator does, past a subclass's iterator. */
    @Override
    public Stream<E> __jrtStream() {
        return map.keySet().__jrtStream();
    }
}
