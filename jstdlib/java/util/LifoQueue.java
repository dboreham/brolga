package java.util;

import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * The view of {@code Collections.asLifoQueue}: the head of the queue is the front of the deque.
 * Each call makes one call on the deque, except {@code addAll}, which adds one element at a time
 * through {@code add} (fixture {@code CollectionsLifoQueue}).
 */
final class LifoQueue<E> extends AbstractQueue<E> {
    private final Deque<E> deque;

    LifoQueue(Deque<E> deque) {
        this.deque = Objects.requireNonNull(deque);
    }

    @Override
    public boolean add(E e) {
        deque.addFirst(e);
        return true;
    }

    @Override
    public boolean offer(E e) {
        return deque.offerFirst(e);
    }

    @Override
    public E remove() {
        return deque.removeFirst();
    }

    @Override
    public E poll() {
        return deque.pollFirst();
    }

    @Override
    public E element() {
        return deque.getFirst();
    }

    @Override
    public E peek() {
        return deque.peekFirst();
    }

    @Override
    public int size() {
        return deque.size();
    }

    @Override
    public boolean isEmpty() {
        return deque.isEmpty();
    }

    @Override
    public boolean contains(Object o) {
        return deque.contains(o);
    }

    @Override
    public boolean remove(Object o) {
        return deque.remove(o);
    }

    @Override
    public boolean containsAll(Collection<?> c) {
        return deque.containsAll(c);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        return deque.removeAll(c);
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        return deque.retainAll(c);
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        return deque.removeIf(filter);
    }

    @Override
    public void clear() {
        deque.clear();
    }

    @Override
    public Iterator<E> iterator() {
        return deque.iterator();
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        deque.forEach(action);
    }

    @Override
    public Spliterator<E> spliterator() {
        return deque.spliterator();
    }

    @Override
    public Stream<E> stream() {
        return deque.stream();
    }

    @Override
    public Stream<E> parallelStream() {
        return deque.parallelStream();
    }

    @Override
    public int __jrtCharacteristics() {
        return deque.__jrtCharacteristics();
    }

    @Override
    public Object[] toArray() {
        return deque.toArray();
    }

    @Override
    public <T> T[] toArray(T[] a) {
        return deque.toArray(a);
    }

    @Override
    public <T> T[] toArray(IntFunction<T[]> generator) {
        return deque.toArray(generator);
    }

    @Override
    public String toString() {
        return deque.toString();
    }
}
