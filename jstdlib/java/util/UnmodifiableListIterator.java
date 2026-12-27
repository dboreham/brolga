package java.util;

final class UnmodifiableListIterator<E> extends UnmodifiableIterator<E> implements ListIterator<E> {
    private final ListIterator<? extends E> walk;

    UnmodifiableListIterator(ListIterator<? extends E> walk) {
        super(walk);
        this.walk = walk;
    }

    @Override
    public boolean hasPrevious() {
        return walk.hasPrevious();
    }

    @Override
    public E previous() {
        return walk.previous();
    }

    @Override
    public int nextIndex() {
        return walk.nextIndex();
    }

    @Override
    public int previousIndex() {
        return walk.previousIndex();
    }

    @Override
    public void set(E e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void add(E e) {
        throw new UnsupportedOperationException();
    }
}
