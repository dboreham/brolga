package java.util;

import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/**
 * The wrapper of {@code Collections.checkedQueue}: elements are checked as they are offered, and
 * every call, {@code equals} and {@code hashCode} too, goes to the queue (fixture
 * {@code CollectionsCheckedQueues}).
 */
final class CheckedQueue<E> extends CheckedCollection<E> implements Queue<E> {
    private final Queue<E> queue;

    CheckedQueue(Queue<E> queue, Class<E> type) {
        super(Objects.requireNonNull(queue, "c"), Objects.requireNonNull(type, "type"));
        this.queue = queue;
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        queue.forEach(action);
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        return queue.removeIf(filter);
    }

    @Override
    public <T> T[] toArray(IntFunction<T[]> generator) {
        return queue.toArray(generator);
    }

    @Override
    public boolean offer(E e) {
        return queue.offer(check(type, e));
    }

    @Override
    public E remove() {
        return queue.remove();
    }

    @Override
    public E poll() {
        return queue.poll();
    }

    @Override
    public E element() {
        return queue.element();
    }

    @Override
    public E peek() {
        return queue.peek();
    }

    @Override
    public boolean equals(Object o) {
        return o == this || queue.equals(o);
    }

    @Override
    public int hashCode() {
        return queue.hashCode();
    }
}
