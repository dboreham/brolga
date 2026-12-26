package java.util.concurrent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.StringJoiner;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The elements of a {@link ConcurrentLinkedQueue} or a {@link ConcurrentLinkedDeque}: a doubly
 * linked list that code it calls may change while it is being walked.
 *
 * <p>Threads switch only where one waits, and nothing here waits, so each method runs whole
 * except where it calls code of the program: an element's {@code equals} or {@code toString}, a
 * predicate, a consumer, or a collection given as an argument. Such code may change this list,
 * let another thread change it, or throw. Every link is therefore in place before such a call
 * and nothing read before the call is trusted after it, apart from the node the walk stands on.
 *
 * <p>Each node has a number, and the numbers rise from the first node to the last. A node that
 * is removed loses its element and both links at once and keeps only its number. A walk that
 * finds its node removed goes on at the nearest node left on the far side of that number, so it
 * passes every element that was there throughout exactly once and holds no removed node's
 * neighbours alive. Finding that node reads links only and calls nothing, so it ends.
 *
 * <p>No element is null: a node without an element is a removed one.
 */
final class LinkedElements<E> {
    static final int CHARACTERISTICS = Spliterator.ORDERED | Spliterator.NONNULL | Spliterator.CONCURRENT;

    static final class Node<E> {
        /** Null once the node is removed. */
        E item;
        Node<E> prev;
        Node<E> next;
        long number;

        Node(E item) {
            this.item = item;
        }
    }

    private Node<E> first;
    private Node<E> last;
    private long count;
    /** The number of the next node added in front, and of the next one added at the end. */
    private long front = -1;
    private long back;

    int size() {
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    boolean isEmpty() {
        return first == null;
    }

    void addFirst(E e) {
        Node<E> node = new Node<>(Objects.requireNonNull(e));
        node.number = front--;
        node.next = first;
        if (first == null) {
            last = node;
        } else {
            first.prev = node;
        }
        first = node;
        count++;
    }

    void addLast(E e) {
        Node<E> node = new Node<>(Objects.requireNonNull(e));
        node.number = back++;
        node.prev = last;
        if (last == null) {
            first = node;
        } else {
            last.next = node;
        }
        last = node;
        count++;
    }

    /**
     * Appends the collection's elements in its iterator's order. They are all read first, so a
     * collection that throws or holds a null adds nothing; then each is added, with nothing of the
     * program's called in between.
     */
    boolean addAll(Object owner, Collection<? extends E> c) {
        if (c == owner) {
            throw new IllegalArgumentException();
        }
        ArrayList<E> gathered = new ArrayList<>();
        for (E e : c) {
            gathered.add(Objects.requireNonNull(e));
        }
        for (E e : gathered) {
            addLast(e);
        }
        return !gathered.isEmpty();
    }

    E peekFirst() {
        return first == null ? null : first.item;
    }

    E peekLast() {
        return last == null ? null : last.item;
    }

    E pollFirst() {
        return first == null ? null : unlink(first);
    }

    E pollLast() {
        return last == null ? null : unlink(last);
    }

    /** The element, or NoSuchElementException for the null an empty list gave. */
    static <E> E present(E e) {
        if (e == null) {
            throw new NoSuchElementException();
        }
        return e;
    }

    /** Makes two nodes neighbours, where null stands for the end of the list on that side. */
    private void join(Node<E> earlier, Node<E> later) {
        if (earlier == null) {
            first = later;
        } else {
            earlier.next = later;
        }
        if (later == null) {
            last = earlier;
        } else {
            later.prev = earlier;
        }
    }

    /** Removes a node that is in the list and returns its element. */
    private E unlink(Node<E> node) {
        join(node.prev, node.next);
        count--;
        E item = node.item;
        node.item = null;
        node.prev = node.next = null;
        return item;
    }

    /** The node that follows this one, also when this one has been removed. */
    private Node<E> after(Node<E> node) {
        if (node.item != null) {
            return node.next;
        }
        if (last == null || last.number < node.number) {
            return null;
        }
        Node<E> found = first;
        while (found.number < node.number) {
            found = found.next;
        }
        return found;
    }

    /** The node before this one, also when this one has been removed. */
    private Node<E> before(Node<E> node) {
        if (node.item != null) {
            return node.prev;
        }
        if (first == null || first.number > node.number) {
            return null;
        }
        Node<E> found = last;
        while (found.number > node.number) {
            found = found.prev;
        }
        return found;
    }

    private Node<E> step(Node<E> node, boolean forward) {
        return forward ? after(node) : before(node);
    }

    boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        for (Node<E> node = first; node != null; node = after(node)) {
            if (o.equals(node.item)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes the first element equal to the object, or the last one when not forward. An
     * element that was removed while it was being compared is not there to remove, so the
     * search goes on past it.
     */
    boolean remove(Object o, boolean forward) {
        for (Node<E> node = forward ? first : last; node != null; node = step(node, forward)) {
            if (o.equals(node.item) && node.item != null) {
                unlink(node);
                return true;
            }
        }
        return false;
    }

    /**
     * Removes each element the predicate accepts, as it goes. The next node is found after the
     * predicate returns and before this one is removed, so neither a change the predicate made
     * nor the removal moves the walk.
     */
    boolean removeIf(Predicate<? super E> filter) {
        Objects.requireNonNull(filter);
        boolean changed = false;
        Node<E> node = first;
        while (node != null) {
            boolean accepted = filter.test(node.item);
            Node<E> next = after(node);
            if (accepted && node.item != null) {
                unlink(node);
                changed = true;
            }
            node = next;
        }
        return changed;
    }

    boolean removeAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeIf(e -> c.contains(e));
    }

    boolean retainAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeIf(e -> !c.contains(e));
    }

    void forEach(Consumer<? super E> action) {
        Objects.requireNonNull(action);
        for (Node<E> node = first; node != null; node = after(node)) {
            action.accept(node.item);
        }
    }

    void clear() {
        // Each node must lose its element and links, which unlink does.
        while (first != null) {
            unlink(first);
        }
    }

    Object[] toArray() {
        Object[] a = new Object[size()];
        int i = 0;
        for (Node<E> node = first; i < a.length; node = node.next) {
            a[i++] = node.item;
        }
        return a;
    }

    /**
     * Storing an element may throw ArrayStoreException; nothing of this list is in the making then.
     * As on a JVM, an array that turns out too small has received the elements that fit.
     */
    @SuppressWarnings("unchecked")
    <T> T[] toArray(T[] a) {
        T[] result = a;
        int i = 0;
        for (Node<E> node = first; node != null; node = node.next) {
            if (i == result.length) {
                result = Arrays.copyOf(result, size());
            }
            result[i++] = (T) node.item;
        }
        if (i < result.length) {
            result[i] = null;
        }
        return result;
    }

    /**
     * The text {@code AbstractCollection.toString} documents. An element's own text may change the
     * list, and {@link #after} then finds the next node. The JVM's queue gives the same text for
     * each such change of tests/probes/rewrite/LinkedAddAllProbe.java.
     */
    String describe() {
        StringJoiner text = new StringJoiner(", ", "[", "]");
        for (Node<E> node = first; node != null; node = after(node)) {
            text.add(String.valueOf(node.item));
        }
        return text.toString();
    }

    Iterator<E> iterator(boolean forward) {
        return new Walk(forward);
    }

    Spliterator<E> spliterator() {
        return new Split<>(this);
    }

    /**
     * An iterator that holds the element it gives next, so a true {@code hasNext} is always
     * followed by an element, also when that element has been removed in between. It follows the
     * list from the node of that element and so reflects later changes beyond it.
     */
    private final class Walk implements Iterator<E> {
        private final boolean forward;
        private Node<E> next;
        private E nextItem;
        /** The node of the element given last, until remove is called. */
        private Node<E> given;

        Walk(boolean forward) {
            this.forward = forward;
            next = forward ? first : last;
            nextItem = next == null ? null : next.item;
        }

        @Override
        public boolean hasNext() {
            return next != null;
        }

        @Override
        public E next() {
            Node<E> node = next;
            if (node == null) {
                throw new NoSuchElementException();
            }
            E e = nextItem;
            given = node;
            next = step(node, forward);
            nextItem = next == null ? null : next.item;
            return e;
        }

        /** Removes the element given last, unless it has been removed already. */
        @Override
        public void remove() {
            Node<E> node = given;
            if (node == null) {
                throw new IllegalStateException();
            }
            given = null;
            if (node.item != null) {
                unlink(node);
            }
        }
    }

    /**
     * A spliterator that binds to the list at its first use and then follows it as an iterator
     * does. A split hands out some of the next elements as an array of their own.
     */
    private static final class Split<E> implements Spliterator<E> {
        private static final int BATCH_STEP = 1024;
        private static final int MAX_BATCH = 1 << 20;

        private final LinkedElements<E> elements;
        /** The node of the element handed out last, null before the first. */
        private Node<E> at;
        private boolean exhausted;
        private int batch;

        Split(LinkedElements<E> elements) {
            this.elements = elements;
        }

        private Node<E> advance() {
            if (exhausted) {
                return null;
            }
            Node<E> node = at == null ? elements.first : elements.after(at);
            if (node == null) {
                exhausted = true;
            } else {
                at = node;
            }
            return node;
        }

        @Override
        public boolean tryAdvance(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            Node<E> node = advance();
            if (node == null) {
                return false;
            }
            action.accept(node.item);
            return true;
        }

        @Override
        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            for (Node<E> node = advance(); node != null; node = advance()) {
                action.accept(node.item);
            }
        }

        /**
         * Hands out the next elements, always leaving at least the last one here: an ordered
         * spliterator splits off a strict prefix. Nothing is called while they are gathered, so
         * each node is in the list when its successor is read.
         */
        @Override
        public Spliterator<E> trySplit() {
            if (exhausted) {
                return null;
            }
            Node<E> node = at == null ? elements.first : elements.after(at);
            if (node == null || node.next == null) {
                return null;
            }
            if (batch < MAX_BATCH) {
                batch += BATCH_STEP;
            }
            Object[] items = new Object[Math.min(batch, elements.size() - 1)];
            int n = 0;
            while (n < items.length && node.next != null) {
                items[n++] = node.item;
                at = node;
                node = node.next;
            }
            return Spliterators.spliterator(items, 0, n, CHARACTERISTICS);
        }

        @Override
        public long estimateSize() {
            return Long.MAX_VALUE;
        }

        @Override
        public int characteristics() {
            return CHARACTERISTICS;
        }
    }
}
