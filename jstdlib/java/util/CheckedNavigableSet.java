package java.util;

/**
 * The wrapper of {@code Collections.checkedNavigableSet}. Every navigable view of it, whatever
 * its bounds or direction, checks the elements it is given against the same type.
 */
final class CheckedNavigableSet<E> extends CheckedSortedSet<E> implements NavigableSet<E> {
    private final NavigableSet<E> set;

    CheckedNavigableSet(NavigableSet<E> set, Class<E> type) {
        super(set, type);
        this.set = set;
    }

    @Override
    public E lower(E e) {
        return set.lower(e);
    }

    @Override
    public E floor(E e) {
        return set.floor(e);
    }

    @Override
    public E ceiling(E e) {
        return set.ceiling(e);
    }

    @Override
    public E higher(E e) {
        return set.higher(e);
    }

    @Override
    public E pollFirst() {
        return set.pollFirst();
    }

    @Override
    public E pollLast() {
        return set.pollLast();
    }

    @Override
    public NavigableSet<E> descendingSet() {
        return new CheckedNavigableSet<>(set.descendingSet(), type);
    }

    @Override
    public NavigableSet<E> reversed() {
        return descendingSet();
    }

    @Override
    public Iterator<E> descendingIterator() {
        return new Elements<>(set.descendingIterator());
    }

    @Override
    public NavigableSet<E> subSet(E fromElement, boolean fromInclusive, E toElement, boolean toInclusive) {
        return new CheckedNavigableSet<>(set.subSet(fromElement, fromInclusive, toElement, toInclusive), type);
    }

    @Override
    public NavigableSet<E> headSet(E toElement, boolean inclusive) {
        return new CheckedNavigableSet<>(set.headSet(toElement, inclusive), type);
    }

    @Override
    public NavigableSet<E> tailSet(E fromElement, boolean inclusive) {
        return new CheckedNavigableSet<>(set.tailSet(fromElement, inclusive), type);
    }

    @Override
    public SortedSet<E> subSet(E fromElement, E toElement) {
        return new CheckedNavigableSet<>(set.subSet(fromElement, true, toElement, false), type);
    }

    @Override
    public SortedSet<E> headSet(E toElement) {
        return new CheckedNavigableSet<>(set.headSet(toElement, false), type);
    }

    @Override
    public SortedSet<E> tailSet(E fromElement) {
        return new CheckedNavigableSet<>(set.tailSet(fromElement, true), type);
    }
}
