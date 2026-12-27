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
 *  Changed by the brolgac project: renamed from TeaVM's TArrayDeque to java.util.ArrayDeque,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.stream.Stream;
import java.util.Arrays;
import java.io.Serializable;

public class ArrayDeque<E> extends AbstractCollection<E> implements Deque<E>, Cloneable, Serializable {
    private int version;
    private Object[] array;
    private int head;
    private int tail;

    public ArrayDeque() {
        this(8);
    }

    public ArrayDeque(int numElements) {
        if (numElements >= Integer.MAX_VALUE - 1) {
            throw new OutOfMemoryError("Requested array size exceeds VM limit");
        }
        array = new Object[Math.max(numElements, 0) + 1];
    }

    // Through addLast(), which a subclass may override (CollectionCalls).
    @SuppressWarnings("this-escape")
    public ArrayDeque(Collection<? extends E> c) {
        // The other constructor refuses a size that has no array (fixture ArrayDequeCopies).
        this(c.size());
        c.forEach(this::addLast);
    }

    @Override
    public void addFirst(E e) {
        Objects.requireNonNull(e);
        ensureCapacity(count() + 1);
        head = modDec(head, array.length);
        array[head] = e;
        ++version;
    }

    @Override
    public void addLast(E e) {
        Objects.requireNonNull(e);
        ensureCapacity(count() + 1);
        array[tail] = e;
        tail = modInc(tail, array.length);
        ++version;
    }

    @Override
    public boolean offerFirst(E e) {
        addFirst(e);
        return true;
    }

    @Override
    public boolean offerLast(E e) {
        addLast(e);
        return true;
    }

    @Override
    public E removeFirst() {
        E value = pollFirst();
        if (value == null) {
            throw new NoSuchElementException();
        }
        return value;
    }

    @Override
    public E removeLast() {
        E value = pollLast();
        if (value == null) {
            throw new NoSuchElementException();
        }
        return value;
    }

    @Override
    public E pollFirst() {
        if (head == tail) {
            return null;
        }
        @SuppressWarnings("unchecked")
        E result = (E) array[head];
        array[head] = null;
        head = modInc(head, array.length);
        ++version;
        return result;
    }

    @Override
    public E pollLast() {
        if (head == tail) {
            return null;
        }
        tail = modDec(tail, array.length);
        @SuppressWarnings("unchecked")
        E result = (E) array[tail];
        array[tail] = null;
        ++version;
        return result;
    }

    @Override
    public E getFirst() {
        E result = peekFirst();
        if (result == null) {
            throw new NoSuchElementException();
        }
        return result;
    }

    @Override
    public E getLast() {
        E result = peekLast();
        if (result == null) {
            throw new NoSuchElementException();
        }
        return result;
    }

    @Override
    @SuppressWarnings("unchecked")
    public E peekFirst() {
        return !isEmpty() ? (E) array[head] : null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public E peekLast() {
        return !isEmpty() ? (E) array[modDec(tail, array.length)] : null;
    }

    @Override
    public boolean removeFirstOccurrence(Object o) {
        if (o == null) {
            return false;
        }
        for (var it = walk(); it.hasNext();) {
            if (o.equals(it.next())) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean removeLastOccurrence(Object o) {
        if (o == null) {
            return false;
        }
        for (var it = descendingIterator(); it.hasNext();) {
            if (o.equals(it.next())) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    // The JVM takes its own reversed view, also as a LIFO queue, whose walk here would refuse the
    // additions (fixtures AddAllItself, BulkSelf).
    @Override
    public boolean addAll(Collection<? extends E> c) {
        Collection<?> source = c instanceof LifoQueue<?> lifo ? lifo.deque : c;
        boolean reversedSelf = source instanceof ReversedDeque<?> view && view.base == this;
        int before = size();
        (reversedSelf ? new ArrayList<E>(c) : c).forEach(this::addLast);
        return size() != before;
    }

    @Override
    public boolean remove(Object o) {
        return removeFirstOccurrence(o);
    }

    @Override
    public boolean add(E e) {
        addLast(e);
        return true;
    }

    @Override
    public boolean offer(E e) {
        return offerLast(e);
    }

    @Override
    public E remove() {
        return removeFirst();
    }

    @Override
    public E poll() {
        return pollFirst();
    }

    @Override
    public E element() {
        return getFirst();
    }

    @Override
    public E peek() {
        return peekFirst();
    }

    @Override
    public void push(E e) {
        addFirst(e);
    }

    @Override
    public E pop() {
        return removeFirst();
    }

    @Override
    public int size() {
        return count();
    }

    private int count() {
        return tail >= head ? tail - head : array.length - head + tail;
    }

    @Override
    public boolean isEmpty() {
        return head == tail;
    }

    private boolean removeAt(int index) {
        if (head < tail) {
            if (tail - index < index - head) {
                System.arraycopy(array, index + 1, array, index, tail - index - 1);
                array[--tail] = null;
                return true;
            } else {
                System.arraycopy(array, head, array, head + 1, index - head);
                array[head++] = null;
                return false;
            }
        } else {
            if (index >= head) {
                System.arraycopy(array, head, array, head + 1, index - head);
                array[head] = null;
                head = modInc(head, array.length);
                return false;
            } else {
                System.arraycopy(array, index + 1, array, index, tail - index - 1);
                tail = modDec(tail, array.length);
                array[tail] = null;
                return true;
            }
        }
    }

    private static int modInc(int i, int mod) {
        return ++i == mod ? 0 : i;
    }

    private static int modDec(int i, int mod) {
        return --i == -1 ? mod - 1 : i;
    }

    @Override
    public Iterator<E> iterator() {
        return walk();
    }

    private Iterator<E> walk() {
        return new Iterator<>() {
            private int refVersion = version;
            private int index = head;
            private int lastIndex = -1;
            private int left = count();

            @Override
            public boolean hasNext() {
                return left > 0;
            }

            @Override
            public E next() {
                if (--left < 0) {
                    throw new NoSuchElementException();
                }
                if (version > refVersion) {
                    throw new ConcurrentModificationException();
                }
                lastIndex = index;
                @SuppressWarnings("unchecked")
                E result = (E) array[index];
                index = modInc(index, array.length);
                return result;
            }

            @Override
            public void remove() {
                if (lastIndex < 0) {
                    throw new IllegalStateException();
                }
                boolean toLeft = removeAt(lastIndex);

                // The elements after the removed one moved down a slot, so the next one is now
                // where the removed one was.
                if (toLeft) {
                    index = lastIndex;
                }
                lastIndex = -1;
            }
        };
    }

    @Override
    public Iterator<E> descendingIterator() {
        return new Iterator<>() {
            private int refVersion = version;
            private int index = tail;
            private int lastIndex = -1;
            private int left = size();

            @Override
            public boolean hasNext() {
                return left > 0;
            }

            @Override
            public E next() {
                if (--left < 0) {
                    throw new NoSuchElementException();
                }
                if (version > refVersion) {
                    throw new ConcurrentModificationException();
                }
                index = modDec(index, array.length);
                lastIndex = index;
                @SuppressWarnings("unchecked")
                E result = (E) array[index];
                return result;
            }

            @Override
            public void remove() {
                if (lastIndex < 0) {
                    throw new IllegalStateException();
                }
                boolean toLeft = removeAt(lastIndex);
                if (!toLeft) {
                    index = modInc(index, array.length);
                }
                lastIndex = -1;
            }
        };
    }

    private void ensureCapacity(int capacity) {
        if (capacity < array.length) {
            return;
        }
        int newArraySize = Math.max(array.length * 2, capacity * 3 / 2 + 1);
        if (newArraySize < 1) {
            newArraySize = Integer.MAX_VALUE;
        }
        Object[] newArray = new Object[newArraySize];
        int j = 0;
        if (head <= tail) {
            for (int i = head; i < tail; ++i) {
                newArray[j++] = array[i];
            }
        } else {
            for (int i = head; i < array.length; ++i) {
                newArray[j++] = array[i];
            }
            for (int i = 0; i < tail; ++i) {
                newArray[j++] = array[i];
            }
        }
        head = 0;
        tail = j;
        array = newArray;
    }

    @Override
    public void clear() {
        Arrays.fill(array, null);
        head = tail;
        ++version;
    }

    @Override
    @SuppressWarnings("unchecked")
    public ArrayDeque<E> clone() {
        try {
            // Of the same class, with its own array and no call to a subclass.
            var copy = (ArrayDeque<E>) super.clone();
            copy.array = array.clone();
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
    @Override
    public Spliterator<E> spliterator() {
        return new IndexSpliterator<>(new IndexSpliterator.Source<E>() {
            @Override
            public int size() {
                return count();
            }

            @Override
            public int modCount() {
                return version;
            }

            @Override
            public boolean checksBeforeRemaining() {
                return true;
            }

            @Override
            @SuppressWarnings("unchecked")
            public E get(int index) {
                return (E) array[(head + index) % array.length];
            }
        }, __jrtCharacteristics());
    }

    @Override
    public int __jrtCharacteristics() {
        return Spliterator.ORDERED | Spliterator.NONNULL | Spliterator.SIZED | Spliterator.SUBSIZED;
    }

    // brolgac: the stream reads the fields, as spliterator() does, whatever iterator() and
    // size() give.
    @Override
    public Stream<E> __jrtStream() {
        return Stream.__jrtFromCollection(new StreamElements<E>(this) {
            @Override
            public int size() {
                return count();
            }

            @Override
            public Iterator<E> iterator() {
                return walk();
            }
        });
    }
}
