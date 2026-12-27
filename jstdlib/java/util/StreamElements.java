package java.util;

/**
 * The elements a collection's stream reads, as the collection's spliterator() does: past a
 * subclass's overrides that the spliterator does not call. A subclass gives size() and iterator().
 */
abstract class StreamElements<E> extends AbstractCollection<E> {
    private final Collection<E> owner;

    StreamElements(Collection<E> owner) {
        this.owner = owner;
    }

    @Override
    public Spliterator<E> spliterator() {
        return owner.spliterator();
    }

    @Override
    public int __jrtCharacteristics() {
        return owner.__jrtCharacteristics();
    }

    @Override
    public Comparator<? super E> __jrtComparator() {
        return owner.__jrtComparator();
    }
}
