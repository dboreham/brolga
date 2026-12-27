package java.util;

import java.util.function.Consumer;

/**
 * The spliterator of a collection that reaches its elements by position. It takes the size and the
 * modification count when first used, and splits in half. tryAdvance throws
 * ConcurrentModificationException when the count changed, and forEachRemaining does so once it has
 * finished. Fixtures CollectionSpliterators, SpliteratorBinding and SpliteratorTiming hold the JVM's
 * answers.
 */
final class IndexSpliterator<E> implements Spliterator<E> {
    /** What the spliterator reads. */
    interface Source<E> {
        int size();

        int modCount();

        E get(int index);

        /** The count of changes to bind to. */
        default int boundModCount() {
            return modCount();
        }

        /** How many positions get can read; an array still holds what its list has removed. */
        default int readable() {
            return size();
        }

        /** Whether forEachRemaining also notices a change before it hands out anything. */
        default boolean checksBeforeRemaining() {
            return false;
        }

        /** Whether tryAdvance checks before its action, so a change throws at the next call (PriorityQueue). */
        default boolean checksBeforeAdvance() {
            return false;
        }
    }

    private final Source<E> source;
    private final int characteristics;
    private int index;
    private int fence;
    private int expected;

    IndexSpliterator(Source<E> source, int characteristics) {
        this(source, characteristics, 0, -1, 0);
    }

    private IndexSpliterator(Source<E> source, int characteristics, int index, int fence, int expected) {
        this.source = source;
        this.characteristics = characteristics;
        this.index = index;
        this.fence = fence;
        this.expected = expected;
    }

    /** A list read through get(int), as the List documentation describes for a RandomAccess list. */
    static <E> Spliterator<E> of(List<E> list) {
        return new IndexSpliterator<>(new Source<E>() {
            @Override
            public int size() {
                return list.size();
            }

            @Override
            public int modCount() {
                return list instanceof AbstractList<E> abstractList ? abstractList.modCount : 0;
            }

            @Override
            public E get(int index) {
                return list.get(index);
            }
        }, list.__jrtCharacteristics());
    }

    private int fence() {
        if (fence < 0) {
            expected = source.boundModCount();
            fence = source.size();
        }
        return fence;
    }

    private E next() {
        if (index >= source.readable()) {
            throw new ConcurrentModificationException();
        }
        return source.get(index++);
    }

    private void check() {
        if (source.modCount() != expected) {
            throw new ConcurrentModificationException();
        }
    }

    @Override
    public boolean tryAdvance(Consumer<? super E> action) {
        Objects.requireNonNull(action);
        if (index >= fence()) {
            return false;
        }
        if (source.checksBeforeAdvance()) {
            check();
            action.accept(next());
        } else {
            action.accept(next());
            check();
        }
        return true;
    }

    @Override
    public void forEachRemaining(Consumer<? super E> action) {
        Objects.requireNonNull(action);
        int end = fence();
        if (source.checksBeforeRemaining()) {
            check();
        }
        while (index < end) {
            action.accept(next());
        }
        check();
    }

    @Override
    public Spliterator<E> trySplit() {
        int from = index;
        int mid = (from + fence()) >>> 1;
        if (from >= mid) {
            return null;
        }
        index = mid;
        return new IndexSpliterator<>(source, characteristics, from, mid, expected);
    }

    @Override
    public long estimateSize() {
        return fence() - index;
    }

    @Override
    public int characteristics() {
        return characteristics;
    }
}
