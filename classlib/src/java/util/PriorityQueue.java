/*
 *  Copyright 2014 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TPriorityQueue to java.util.PriorityQueue,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.stream.Stream;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.io.Serializable;

/**
 *
 * @author Alexey Andreev
 * @param <E>
 */
public class PriorityQueue<E> extends AbstractQueue<E> implements Serializable {
    private Object[] data;
    private Comparator<Object> comparator;
    private Comparator<? super E> originalComparator;
    private int size;
    private int version;

    public PriorityQueue() {
        this(1);
    }

    public PriorityQueue(int initialCapacity) {
        this(initialCapacity, null);
    }

    @SuppressWarnings("unchecked")
    public PriorityQueue(Collection<? extends E> c) {
        // The instanceof spares other sources getClass(), which costs a lookup here.
        if (c instanceof PriorityQueue && c.getClass() == PriorityQueue.class) {
            initFromPriorityQueue((PriorityQueue<? extends E>) c);
        } else if (c instanceof PriorityQueue) {
            // A subclass's toArray() may give any order, so only its comparator is taken on trust.
            initUnordered(c, ((PriorityQueue<E>) c).comparator());
        } else if (c instanceof SortedSet) {
            initFromSortedSet((SortedSet<? extends E>) c);
        } else {
            initUnordered(c, null);
        }
    }

    public PriorityQueue(PriorityQueue<? extends E> c) {
        this((Collection<? extends E>) c);
    }

    public PriorityQueue(SortedSet<? extends E> c) {
        initFromSortedSet(c);
    }

    @SuppressWarnings("unchecked")
    private void initFromSortedSet(SortedSet<? extends E> sortedSet) {
        setComparator((Comparator<? super E>) sortedSet.comparator());
        fillFromCollection(sortedSet);
    }

    @SuppressWarnings("unchecked")
    private void initFromPriorityQueue(PriorityQueue<? extends E> source) {
        // The source is of this very class, so its array is a heap in its comparator's order.
        setComparator((Comparator<? super E>) source.comparator());
        size = source.size;
        data = new Object[size];
        System.arraycopy(source.data, 0, data, 0, size);
    }

    private void initUnordered(Collection<? extends E> c, Comparator<? super E> order) {
        setComparator(order);
        fillFromCollection(c);
        restoreHeap();
    }

    // Copies the elements of toArray() and refuses a null. The caller restores the heap if needed.
    private void fillFromCollection(Collection<? extends E> c) {
        Object[] elements = c.toArray();
        Object[] slots = new Object[elements.length];
        for (int i = 0; i < slots.length; i++) {
            Object element = elements[i];
            if (element == null) {
                throw new NullPointerException();
            }
            slots[i] = element;
        }
        data = slots;
        size = slots.length;
    }

    public PriorityQueue(Comparator<? super E> comparator) {
        this(16, comparator);
    }

    public PriorityQueue(int initialCapacity, Comparator<? super E> comparator) {
        if (initialCapacity < 1) {
            throw new IllegalArgumentException();
        }
        data = new Object[initialCapacity];
        setComparator(comparator);
    }

    // Both forms copy the array the queue keeps and, as by probe, ask neither iterator() nor size()
    // (fixture PriorityQueueAfterThrow).
    @Override
    public Object[] toArray() {
        return Arrays.copyOf(data, size);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T[] toArray(T[] a) {
        T[] result = a.length >= size ? a : (T[]) Arrays.newArray(a.getClass(), size);
        System.arraycopy(data, 0, result, 0, size);
        if (result.length > size) {
            result[size] = null;
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private void setComparator(Comparator<? super E> comparator) {
        this.originalComparator = comparator;
        if (comparator == null) {
            comparator = NaturalOrder.instance();
        }
        this.comparator = (Comparator<Object>) comparator;
    }

    public Comparator<? super E> comparator() {
        return originalComparator;
    }

    @Override
    @SuppressWarnings({"unchecked", "unused"})
    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException();
        }
        if (size == 0 && originalComparator == null) {
            // The first element is compared with nothing, so the cast is what refuses its type.
            Comparable<?> comparable = (Comparable<?>) e;
        }
        ensureCapacity(size + 1);
        ++version;
        moveUp(size, e);
        ++size;
        return true;
    }

    // Moves item up from index until its parent is not greater, and stores it there.
    private int moveUp(int current, Object item) {
        Object[] heap = data;
        Comparator<Object> order = comparator;
        while (current > 0) {
            int parent = (current - 1) / 2;
            if (order.compare(item, heap[parent]) >= 0) {
                break;
            }
            heap[current] = heap[parent];
            current = parent;
        }
        heap[current] = item;
        return current;
    }

    // Moves item down from index past smaller children, preferring the left child on ties.
    private int moveDown(int index, Object item) {
        int child;
        while ((child = firstChild(index)) >= 0 && comparator.compare(item, data[child]) > 0) {
            data[index] = data[child];
            index = child;
        }
        data[index] = item;
        return index;
    }

    // The child of index that goes first, the left one on a tie, or -1 where index has no child.
    private int firstChild(int index) {
        if (index >= size / 2) {
            return -1;
        }
        int child = index * 2 + 1;
        if (child + 1 < size && comparator.compare(data[child], data[child + 1]) > 0) {
            child++;
        }
        return child;
    }

    // Rebuilds the heap property over data[0, size), bottom-up.
    private void restoreHeap() {
        for (int i = size / 2 - 1; i >= 0; i--) {
            moveDown(i, data[i]);
        }
    }

    @Override
    public E poll() {
        if (size == 0) {
            return null;
        }
        @SuppressWarnings("unchecked")
        E elem = (E) data[0];
        removeAt(0);
        return elem;
    }

    @SuppressWarnings("unchecked")
    @Override
    public E peek() {
        if (size == 0) {
            return null;
        }
        return (E) data[0];
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public Iterator<E> iterator() {
        return walk();
    }

    private Iterator<E> walk() {
        return new Iterator<E>() {
            private static final int NONE = Integer.MIN_VALUE;

            private int expected = version;

            // The elements come from the slots of data in turn, and then from the records of those
            // that a removal moved to a slot already passed.
            private int next;
            private Object[] displaced;
            private int recorded;
            private int given;

            // What remove() would take: a slot of data, ~i for displaced[i], or NONE.
            private int handle = NONE;

            @Override
            public boolean hasNext() {
                return next < size || given < recorded;
            }

            @Override
            @SuppressWarnings("unchecked")
            public E next() {
                checkModification();
                if (next < size) {
                    handle = next;
                    return (E) data[next++];
                }
                return nextDisplaced();
            }

            @SuppressWarnings("unchecked")
            private E nextDisplaced() {
                if (given < recorded) {
                    handle = ~given;
                    return (E) displaced[given++];
                }

                // A displaced element can no longer be removed once the iterator has run out.
                if (handle < 0) {
                    handle = NONE;
                }
                throw new NoSuchElementException();
            }

            @Override
            public void remove() {
                checkModification();
                if (handle == NONE) {
                    throw new IllegalStateException();
                }
                if (handle < 0) {
                    removeIdentical(displaced[~handle]);
                } else {
                    int landed = removeAt(handle);
                    if (landed >= 0 && landed < handle) {
                        if (displaced == null) {
                            displaced = new Object[size + 1];
                        }
                        displaced[recorded++] = data[landed];
                    } else {
                        // The slot now holds an element that has not been given out.
                        next--;
                    }
                }
                handle = NONE;
                expected = version;
            }

            private void checkModification() {
                if (version != expected) {
                    throw new ConcurrentModificationException();
                }
            }
        };
    }

    @Override
    public void clear() {
        for (int i = 0; i < size; ++i) {
            data[i] = null;
        }
        size = 0;
        ++version;
    }

    /**
     * Removes the element at index and refills the hole with the last element. Returns the slot
     * that element ends up in, or -1 if it was the one removed.
     */
    private int removeAt(int index) {
        ++version;
        int last = --size;
        Object item = data[last];
        data[last] = null;
        return index == last ? -1 : repair(index, item);
    }

    // Stores item in the hole at index, moves it to where the heap wants it, and returns that slot.
    // It can belong above the hole when the two come from different subtrees.
    private int repair(int index, Object item) {
        int slot = moveDown(index, item);
        return slot == index ? moveUp(index, item) : slot;
    }

    // The element is one that the queue holds.
    private void removeIdentical(Object element) {
        int index = 0;
        while (data[index] != element) {
            index++;
        }
        removeAt(index);
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        Objects.requireNonNull(filter);
        return removeMatching(filter);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeMatching(c::contains);
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeMatching(e -> !c.contains(e));
    }

    /**
     * Tests every element first, then keeps the survivors in order and rebuilds the heap. It counts
     * as a modification even when nothing matches.
     */
    @SuppressWarnings("unchecked")
    private boolean removeMatching(Predicate<? super E> filter) {
        int expected = version;
        int count = size;
        int[] rejected = Arrays.matchingIndexes(data, count, filter);
        if (version != expected) {
            throw new ConcurrentModificationException();
        }
        ++version;
        // An unchanged queue is a heap already, and the comparator is not called for it.
        if (rejected == null) {
            return false;
        }
        size = Arrays.closeGaps(data, count, rejected);
        restoreHeap();
        return true;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void forEach(Consumer<? super E> action) {
        Objects.requireNonNull(action);
        int expected = version;
        int left = size;
        // The loop keeps the array and the count it starts with, so the calls all happen whatever
        // the action does to the queue, and a change is reported after the last one.
        for (Object element : data) {
            if (left-- == 0) {
                break;
            }
            action.accept((E) element);
        }
        if (version != expected) {
            throw new ConcurrentModificationException();
        }
    }

    private void ensureCapacity(int capacity) {
        if (data.length >= capacity) {
            return;
        }
        capacity = (int) Math.max(capacity, Math.min(data.length * 3L / 2, Integer.MAX_VALUE - 8));
        data = Arrays.copyOf(data, capacity);
    }

    @Override
    public Spliterator<E> spliterator() {
        return new IndexSpliterator<>(new IndexSpliterator.Source<E>() {
            @Override
            public int size() {
                return size;
            }

            @Override
            public int modCount() {
                return version;
            }

            @Override
            public boolean checksBeforeAdvance() {
                return true;
            }

            @Override
            @SuppressWarnings("unchecked")
            public E get(int index) {
                return (E) data[index];
            }
        }, __jrtCharacteristics());
    }

    @Override
    public int __jrtCharacteristics() {
        return Spliterator.NONNULL | Spliterator.SIZED | Spliterator.SUBSIZED;
    }

    // brolgac: the stream reads the fields, as spliterator() does.
    @Override
    public Stream<E> __jrtStream() {
        StreamElements<E> elements = new StreamElements<E>(this) {
            @Override
            public int size() {
                return PriorityQueue.this.size;
            }

            @Override
            public Iterator<E> iterator() {
                return walk();
            }
        };
        // The whole traversal is the spliterator's, which checks for a change once, at the end.
        return Stream.__jrtFromTraversal(elements, action -> spliterator().forEachRemaining(action));
    }
}
