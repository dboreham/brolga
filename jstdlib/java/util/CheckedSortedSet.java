package java.util;

import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/**
 * The wrapper of {@code Collections.checkedSortedSet}. Its ranges check the elements they are given
 * against the same type; the sequenced methods are those of {@link SortedSet} over the wrapper.
 */
class CheckedSortedSet<E> extends CheckedSet<E> implements SortedSet<E> {
    private final SortedSet<E> sorted;

    CheckedSortedSet(SortedSet<E> set, Class<E> type) {
        super(Objects.requireNonNull(set, "c"), Objects.requireNonNull(type, "type"));
        this.sorted = set;
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        sorted.forEach(action);
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        return sorted.removeIf(filter);
    }

    @Override
    public <T> T[] toArray(IntFunction<T[]> generator) {
        return sorted.toArray(generator);
    }

    @Override
    public Comparator<? super E> comparator() {
        return sorted.comparator();
    }

    @Override
    public E first() {
        return sorted.first();
    }

    @Override
    public E last() {
        return sorted.last();
    }

    @Override
    public SortedSet<E> subSet(E fromElement, E toElement) {
        return new CheckedSortedSet<>(sorted.subSet(fromElement, toElement), type);
    }

    @Override
    public SortedSet<E> headSet(E toElement) {
        return new CheckedSortedSet<>(sorted.headSet(toElement), type);
    }

    @Override
    public SortedSet<E> tailSet(E fromElement) {
        return new CheckedSortedSet<>(sorted.tailSet(fromElement), type);
    }
}
