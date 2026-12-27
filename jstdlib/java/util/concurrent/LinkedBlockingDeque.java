package java.util.concurrent;

import java.io.Serializable;
import java.util.AbstractQueue;
import java.util.Collection;
import java.util.Iterator;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A blocking deque whose capacity is {@code Integer.MAX_VALUE} unless one is given.
 * {@link BlockingElements} holds the elements and the waiting threads, and says how the deque
 * stays whole across a wait and across the code it calls. Threads waiting to add are served
 * first come first whichever end each adds at, and so are threads waiting to take. An untimed
 * {@code put} or {@code take} that need not wait does not look at the thread's interrupt, as on
 * the JVM. {@code addAll} reads the whole collection before it adds any of it.
 *
 * <p>{@code isEmpty} and {@code containsAll} call {@code size} and {@code contains} of this
 * object, as {@code AbstractCollection} documents for a class that inherits them. No other
 * method here calls another method of this class, so a program's override of any other method
 * runs only when the program calls it.
 */
public class LinkedBlockingDeque<E> extends AbstractQueue<E> implements BlockingDeque<E>, Serializable {
    private final BlockingElements<E> elements;

    public LinkedBlockingDeque() {
        this(Integer.MAX_VALUE);
    }

    @SuppressWarnings("this-escape")
    public LinkedBlockingDeque(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException();
        }
        elements = new BlockingElements<>(this, capacity);
    }

    // Through addAll(), which a subclass may override (fixture CollectionConstructorCalls).
    @SuppressWarnings("this-escape")
    public LinkedBlockingDeque(Collection<? extends E> c) {
        this(Integer.MAX_VALUE);
        addAll(c);
    }

    @Override
    public void addFirst(E e) {
        elements.add(e, true, "Deque full");
    }

    @Override
    public void addLast(E e) {
        elements.add(e, false, "Deque full");
    }

    @Override
    public boolean offerFirst(E e) {
        return elements.offer(e, true);
    }

    @Override
    public boolean offerLast(E e) {
        return elements.offer(e, false);
    }

    @Override
    public void putFirst(E e) throws InterruptedException {
        elements.put(e, true, false);
    }

    @Override
    public void putLast(E e) throws InterruptedException {
        elements.put(e, false, false);
    }

    @Override
    public boolean offerFirst(E e, long timeout, TimeUnit unit) throws InterruptedException {
        return elements.offerWithin(e, true, timeout, unit);
    }

    @Override
    public boolean offerLast(E e, long timeout, TimeUnit unit) throws InterruptedException {
        return elements.offerWithin(e, false, timeout, unit);
    }

    @Override
    public E removeFirst() {
        return BlockingElements.present(elements.poll(true));
    }

    @Override
    public E removeLast() {
        return BlockingElements.present(elements.poll(false));
    }

    @Override
    public E pollFirst() {
        return elements.poll(true);
    }

    @Override
    public E pollLast() {
        return elements.poll(false);
    }

    @Override
    public E takeFirst() throws InterruptedException {
        return elements.take(true, false);
    }

    @Override
    public E takeLast() throws InterruptedException {
        return elements.take(false, false);
    }

    @Override
    public E pollFirst(long timeout, TimeUnit unit) throws InterruptedException {
        return elements.pollWithin(true, timeout, unit);
    }

    @Override
    public E pollLast(long timeout, TimeUnit unit) throws InterruptedException {
        return elements.pollWithin(false, timeout, unit);
    }

    @Override
    public E getFirst() {
        return BlockingElements.present(elements.peek(true));
    }

    @Override
    public E getLast() {
        return BlockingElements.present(elements.peek(false));
    }

    @Override
    public E peekFirst() {
        return elements.peek(true);
    }

    @Override
    public E peekLast() {
        return elements.peek(false);
    }

    @Override
    public boolean removeFirstOccurrence(Object o) {
        return elements.remove(o, true);
    }

    @Override
    public boolean removeLastOccurrence(Object o) {
        return elements.remove(o, false);
    }

    @Override
    public void push(E e) {
        elements.add(e, true, "Deque full");
    }

    @Override
    public E pop() {
        return BlockingElements.present(elements.poll(true));
    }

    @Override
    public Iterator<E> descendingIterator() {
        return elements.iterator(false);
    }

    @Override
    public boolean add(E e) {
        elements.add(e, false, "Deque full");
        return true;
    }

    @Override
    public boolean offer(E e) {
        return elements.offer(e, false);
    }

    @Override
    public void put(E e) throws InterruptedException {
        elements.put(e, false, false);
    }

    @Override
    public boolean offer(E e, long timeout, TimeUnit unit) throws InterruptedException {
        return elements.offerWithin(e, false, timeout, unit);
    }

    @Override
    public E poll() {
        return elements.poll(true);
    }

    @Override
    public E take() throws InterruptedException {
        return elements.take(true, false);
    }

    @Override
    public E poll(long timeout, TimeUnit unit) throws InterruptedException {
        return elements.pollWithin(true, timeout, unit);
    }

    @Override
    public E peek() {
        return elements.peek(true);
    }

    @Override
    public E remove() {
        return BlockingElements.present(elements.poll(true));
    }

    @Override
    public E element() {
        return BlockingElements.present(elements.peek(true));
    }

    @Override
    public int size() {
        return elements.size();
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public int remainingCapacity() {
        return elements.remainingCapacity();
    }

    @Override
    public boolean remove(Object o) {
        return elements.remove(o, true);
    }

    @Override
    public boolean contains(Object o) {
        return elements.contains(o);
    }

    @Override
    public boolean containsAll(Collection<?> c) {
        for (Object o : c) {
            if (!contains(o)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean addAll(Collection<? extends E> c) {
        return elements.addAll(c, "Deque full");
    }

    @Override
    public Object[] toArray() {
        return elements.toArray();
    }

    @Override
    public <T> T[] toArray(T[] a) {
        return elements.toArray(a);
    }

    @Override
    public String toString() {
        return elements.describe();
    }

    @Override
    public void clear() {
        elements.clear();
    }

    @Override
    public int drainTo(Collection<? super E> c) {
        return elements.drainTo(c, Integer.MAX_VALUE);
    }

    @Override
    public int drainTo(Collection<? super E> c, int maxElements) {
        return elements.drainTo(c, maxElements);
    }

    @Override
    public Iterator<E> iterator() {
        return elements.iterator(true);
    }

    @Override
    public Spliterator<E> spliterator() {
        return elements.spliterator();
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        elements.forEach(action);
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        return elements.removeIf(filter);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        return elements.removeAll(c);
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        return elements.retainAll(c);
    }
}
