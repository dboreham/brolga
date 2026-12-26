/*
 *  Copyright 2015 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TVector to java.util.Vector,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.stream.Stream;
import java.util.Arrays;
import java.util.Objects;
import java.io.Serializable;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

public class Vector<E> extends AbstractList<E> implements List<E>, RandomAccess, Cloneable, Serializable {
    protected int elementCount;
    protected Object[] elementData;
    protected int capacityIncrement;
    private static final int DEFAULT_SIZE = 10;

    public Vector() {
        this(DEFAULT_SIZE, 0);
    }

    public Vector(int capacity) {
        this(capacity, 0);
    }

    public Vector(int capacity, int capacityIncrement) {
        if (capacity < 0) {
            throw new IllegalArgumentException("Illegal Capacity: " + capacity);
        }
        startWith(new Object[capacity], 0);
        this.capacityIncrement = capacityIncrement;
    }

    // Gives the vector an array of its own, holding count elements, with no modification counted.
    private void startWith(Object[] storage, int count) {
        elementData = storage;
        elementCount = count;
        modCount = 0;
    }

    public Vector(Collection<? extends E> collection) {
        this(collection.size(), 0);
        Iterator<? extends E> it = collection.iterator();
        while (it.hasNext()) {
            elementData[elementCount++] = it.next();
        }
    }

    // brolgac: the stream reads the fields, as spliterator() does.
    @Override
    public Stream<E> __jrtStream() {
        StreamElements<E> elements = new StreamElements<E>(this) {
            @Override
            public int size() {
                return elementCount;
            }

            @Override
            public Iterator<E> iterator() {
                return new Iterator<E>() {
                    private final int expected = Vector.this.modCount;
                    private int next;

                    @Override
                    public boolean hasNext() {
                        return next < elementCount;
                    }

                    @Override
                    @SuppressWarnings("unchecked")
                    public E next() {
                        if (Vector.this.modCount != expected) {
                            throw new ConcurrentModificationException();
                        }
                        return (E) elementData[next++];
                    }
                };
            }
        };
        // The whole traversal is the spliterator's, which checks for a change once, at the end.
        return Stream.__jrtFromTraversal(elements, action -> spliterator().forEachRemaining(action));
    }

    @Override
    public Spliterator<E> spliterator() {
        return new IndexSpliterator<>(new IndexSpliterator.Source<E>() {
            @Override
            public int size() {
                return elementCount;
            }

            @Override
            public int modCount() {
                return Vector.this.modCount;
            }

            @Override
            @SuppressWarnings("unchecked")
            public E get(int index) {
                return (E) elementData[index];
            }
        }, __jrtCharacteristics());
    }

    @Override
    public void add(int location, E object) {
        insertElementAt(object, location);
    }

    @Override
    public synchronized boolean add(E object) {
        if (elementCount == elementData.length) {
            growTo(elementCount + 1);
        }
        elementData[elementCount++] = object;
        modCount++;
        return true;
    }

    @Override
    public synchronized boolean addAll(int location, Collection<? extends E> collection) {
        if (0 <= location && location <= elementCount) {
            // A snapshot first, so a vector can add itself.
            return insertAll(location, collection.toArray());
        }
        throw new ArrayIndexOutOfBoundsException(location);
    }

    // brolgac: the JVM asks the collection for its array before it locks the vector (the lock
    // map's callback column).
    @Override
    public boolean addAll(Collection<? extends E> collection) {
        Object[] added = collection.toArray();
        synchronized (this) {
            return insertAll(elementCount, added);
        }
    }

    /** Inserts {@code added} at {@code location}, under the lock. */
    private boolean insertAll(int location, Object[] added) {
        // Counts as a modification even when there is nothing to add.
        modCount++;
        openGap(location, added.length);
        System.arraycopy(added, 0, elementData, location, added.length);
        return added.length != 0;
    }

    // Frees count slots at location, growing the array as needed, and adds them to the count.
    private void openGap(int location, int count) {
        // The sum may not fit an int, which growTo() refuses.
        if (count > elementData.length - elementCount) {
            growTo(elementCount + count);
        }
        // An append moves nothing. arraycopy refuses a negative location.
        if (location != elementCount) {
            System.arraycopy(elementData, location, elementData, location + count, elementCount - location);
        }
        elementCount += count;
    }

    public synchronized void addElement(E object) {
        if (elementCount == elementData.length) {
            growTo(elementCount + 1);
        }
        elementData[elementCount++] = object;
        modCount++;
    }

    public synchronized int capacity() {
        return elementData.length;
    }

    @Override
    public void clear() {
        removeAllElements();
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized Object clone() {
        try {
            Vector<E> copy = (Vector<E>) super.clone();
            copy.startWith(Arrays.copyOf(elementData, elementCount), elementCount);
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    @Override
    public boolean contains(Object object) {
        return indexOf(object, 0) != -1;
    }

    @Override
    public synchronized boolean containsAll(Collection<?> collection) {
        return super.containsAll(collection);
    }

    public synchronized void copyInto(Object[] elements) {
        System.arraycopy(elementData, 0, elements, 0, elementCount);
    }

    @SuppressWarnings("unchecked")
    public synchronized E elementAt(int location) {
        if (location < elementCount) {
            return (E) elementData[location];
        }
        throw new ArrayIndexOutOfBoundsException(location + " >= " + elementCount);
    }

    public Enumeration<E> elements() {
        return new Enumeration<E>() {
            private int next;

            @Override
            public boolean hasMoreElements() {
                return next < elementCount;
            }

            @Override
            @SuppressWarnings("unchecked")
            public E nextElement() {
                synchronized (Vector.this) {
                    if (next < elementCount) {
                        return (E) elementData[next++];
                    }
                }
                throw new NoSuchElementException("Vector Enumeration");
            }
        };
    }

    public synchronized void ensureCapacity(int minimumCapacity) {
        if (minimumCapacity > 0) {
            modCount++;
            if (minimumCapacity > elementData.length) {
                growTo(minimumCapacity);
            }
        }
    }

    @Override
    public synchronized boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (object instanceof List) {
            List<?> list = (List<?>) object;
            if (list.size() != elementCount) {
                return false;
            }

            int index = 0;
            Iterator<?> it = list.iterator();
            while (it.hasNext()) {
                Object e1 = elementData[index++];
                Object e2 = it.next();
                if (!Objects.equals(e1, e2)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public synchronized E firstElement() {
        if (elementCount > 0) {
            return (E) elementData[0];
        }
        throw new NoSuchElementException();
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized E get(int location) {
        if (location >= elementCount) {
            throw new ArrayIndexOutOfBoundsException(location);
        }
        return (E) elementData[location];
    }

    private void grow(int newCapacity) {
        Object[] newData = new Object[newCapacity];
        System.arraycopy(elementData, 0, newData, 0, elementCount);
        elementData = newData;
    }

    /** Moves to an array of at least {@code minimum} slots, and of at least one increment more. */
    private void growTo(int minimum) {
        // A sum that no int holds has wrapped to a negative number.
        if (minimum < 0) {
            throw new OutOfMemoryError("Requested array size exceeds VM limit");
        }
        int step = capacityIncrement > 0 ? capacityIncrement : elementData.length;
        int stepped = elementData.length + step;
        grow(Math.max(minimum, stepped < 0 ? Integer.MAX_VALUE - 8 : stepped));
    }

    @Override
    public synchronized int hashCode() {
        int result = 1;
        for (int i = 0; i < elementCount; i++) {
            result = 31 * result + Objects.hashCode(elementData[i]);
        }
        return result;
    }

    @Override
    public int indexOf(Object object) {
        return indexOf(object, 0);
    }

    public synchronized int indexOf(Object object, int location) {
        if (object != null) {
            for (int i = location; i < elementCount; i++) {
                if (object.equals(elementData[i])) {
                    return i;
                }
            }
        } else {
            for (int i = location; i < elementCount; i++) {
                if (elementData[i] == null) {
                    return i;
                }
            }
        }
        return -1;
    }

    public synchronized void insertElementAt(E object, int location) {
        if (location > elementCount) {
            throw new ArrayIndexOutOfBoundsException(location + " > " + elementCount);
        }
        // brolgac: counted before the gap is opened, so by probe a negative location is a change
        // although the call fails (the fixture ListCapacityAndReplace).
        modCount++;
        openGap(location, 1);
        elementData[location] = object;
    }

    @Override
    public synchronized boolean isEmpty() {
        return elementCount == 0;
    }

    @SuppressWarnings("unchecked")
    public synchronized E lastElement() {
        if (isEmpty()) {
            throw new NoSuchElementException();
        }
        return (E) elementData[elementCount - 1];
    }

    @Override
    public synchronized int lastIndexOf(Object object) {
        return lastIndexOf(object, elementCount - 1);
    }

    public synchronized int lastIndexOf(Object object, int location) {
        if (location < 0) {
            return -1;
        } else if (location < elementCount) {
            if (object != null) {
                for (int i = location; i >= 0; i--) {
                    if (object.equals(elementData[i])) {
                        return i;
                    }
                }
            } else {
                for (int i = location; i >= 0; i--) {
                    if (elementData[i] == null) {
                        return i;
                    }
                }
            }
            return -1;
        }
        throw new IndexOutOfBoundsException(location + " >= " + elementCount);
    }

    @SuppressWarnings("unchecked")
    @Override
    public synchronized E remove(int location) {
        if (location < elementCount) {
            E result = (E) elementData[location];
            elementCount--;
            int size = elementCount - location;
            if (size > 0) {
                System.arraycopy(elementData, location + 1, elementData, location, size);
            }
            elementData[elementCount] = null;
            modCount++;
            return result;
        }
        throw new ArrayIndexOutOfBoundsException(location);
    }

    @Override
    public boolean remove(Object object) {
        return removeElement(object);
    }

    @Override
    public synchronized boolean removeAll(Collection<?> collection) {
        return super.removeAll(collection);
    }

    public synchronized void removeAllElements() {
        for (int i = 0; i < elementCount; i++) {
            elementData[i] = null;
        }
        modCount++;
        elementCount = 0;
    }

    public synchronized boolean removeElement(Object object) {
        int index = indexOf(object, 0);
        if (index == -1) {
            return false;
        }
        removeElementAt(index);
        return true;
    }

    public synchronized void removeElementAt(int location) {
        if (location >= elementCount) {
            throw new ArrayIndexOutOfBoundsException(location + " >= " + elementCount);
        }
        if (location < 0) {
            throw new ArrayIndexOutOfBoundsException(location);
        }
        elementCount--;
        if (location != elementCount) {
            System.arraycopy(elementData, location + 1, elementData, location, elementCount - location);
        }
        elementData[elementCount] = null;
        modCount++;
    }

    @Override
    protected void removeRange(int start, int end) {
        if (start >= 0 && start <= end && end <= elementCount) {
            if (start == end) {
                // Counted as a change, as ArrayList does and as the JVM does (fixture MembersCollections).
                modCount++;
                return;
            }
            if (end != elementCount) {
                System.arraycopy(elementData, end, elementData, start, elementCount - end);
                int newCount = elementCount - (end - start);
                Arrays.fill(elementData, newCount, elementCount, null);
                elementCount = newCount;
            } else {
                Arrays.fill(elementData, start, elementCount, null);
                elementCount = start;
            }
            modCount++;
        } else {
            throw new IndexOutOfBoundsException();
        }
    }

    @Override
    public synchronized boolean retainAll(Collection<?> collection) {
        return super.retainAll(collection);
    }

    @SuppressWarnings("unchecked")
    @Override
    public synchronized E set(int location, E object) {
        if (location < elementCount) {
            E result = (E) elementData[location];
            elementData[location] = object;
            return result;
        }
        throw new ArrayIndexOutOfBoundsException(location);
    }

    public synchronized void setElementAt(E object, int location) {
        if (location < elementCount) {
            elementData[location] = object;
        } else {
            throw new ArrayIndexOutOfBoundsException(location + " >= " + elementCount);
        }
    }

    public synchronized void setSize(int length) {
        // One change for every call on the JVM, also for the present size and for a rejected one.
        modCount++;
        if (length < 0) {
            // brolgac: the message a probe prints names the capacity, not the size.
            throw new ArrayIndexOutOfBoundsException(
                    "Index " + length + " out of bounds for length " + elementData.length);
        }
        if (length > elementData.length) {
            growTo(length);
        } else if (length < elementCount) {
            Arrays.fill(elementData, length, elementCount, null);
        }
        elementCount = length;
    }

    @Override
    public synchronized int size() {
        return elementCount;
    }

    @Override
    public synchronized Object[] toArray() {
        Object[] result = new Object[elementCount];
        System.arraycopy(elementData, 0, result, 0, elementCount);
        return result;
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized <T> T[] toArray(T[] contents) {
        if (elementCount > contents.length) {
            return (T[]) Arrays.copyOf(elementData, elementCount, contents.getClass());
        }
        System.arraycopy(elementData, 0, contents, 0, elementCount);
        if (elementCount < contents.length) {
            contents[elementCount] = null;
        }
        return contents;
    }

    @Override
    public synchronized String toString() {
        if (elementCount == 0) {
            return "[]";
        }
        int length = elementCount - 1;
        StringBuilder buffer = new StringBuilder();
        buffer.append('[');
        for (int i = 0; i < length; i++) {
            if (elementData[i] == this) {
                buffer.append("(this Collection)");
            } else {
                buffer.append(elementData[i]);
            }
            buffer.append(", ");
        }
        if (elementData[length] == this) {
            buffer.append("(this Collection)");
        } else {
            buffer.append(elementData[length]);
        }
        buffer.append(']');
        return buffer.toString();
    }

    // brolgac: the iterators lock the vector in the calls that read or change it, and not in
    // hasNext, hasPrevious and the index queries, as the JVM's lock map shows.

    @Override
    public synchronized Iterator<E> iterator() {
        return new Itr(0);
    }

    @Override
    public synchronized ListIterator<E> listIterator() {
        return new Itr(0);
    }

    @Override
    public synchronized ListIterator<E> listIterator(int index) {
        if (index < 0 || index > elementCount) {
            throw new IndexOutOfBoundsException("Index: " + index);
        }
        return new Itr(index);
    }

    /** A sublist that locks this vector, as a synchronized list's sublist does. */
    @Override
    public synchronized List<E> subList(int fromIndex, int toIndex) {
        return SynchronizedCollections.OfList.of(super.subList(fromIndex, toIndex), this);
    }

    @SuppressWarnings("unchecked")
    private final class Itr implements ListIterator<E> {
        private int cursor;
        private int last = -1;
        private int expectedModCount = modCount;

        Itr(int cursor) {
            this.cursor = cursor;
        }

        @Override
        public boolean hasNext() {
            return cursor != elementCount;
        }

        @Override
        public boolean hasPrevious() {
            return cursor != 0;
        }

        @Override
        public int nextIndex() {
            return cursor;
        }

        @Override
        public int previousIndex() {
            return cursor - 1;
        }

        @Override
        public E next() {
            synchronized (Vector.this) {
                checkModification();
                if (cursor >= elementCount) {
                    throw new NoSuchElementException();
                }
                last = cursor;
                return (E) elementData[cursor++];
            }
        }

        @Override
        public E previous() {
            synchronized (Vector.this) {
                checkModification();
                if (cursor <= 0) {
                    throw new NoSuchElementException();
                }
                last = --cursor;
                return (E) elementData[cursor];
            }
        }

        @Override
        public void remove() {
            // A call with no element to act on is refused before the vector is locked.
            if (last == -1) {
                throw new IllegalStateException();
            }
            synchronized (Vector.this) {
                checkModification();
                Vector.this.remove(last);
                if (last < cursor) {
                    --cursor;
                }
                expectedModCount = modCount;
                last = -1;
            }
        }

        @Override
        public void set(E e) {
            if (last == -1) {
                throw new IllegalStateException();
            }
            synchronized (Vector.this) {
                checkModification();
                Vector.this.set(last, e);
            }
        }

        @Override
        public void add(E e) {
            synchronized (Vector.this) {
                checkModification();
                Vector.this.add(cursor, e);
                ++cursor;
                expectedModCount = modCount;
                last = -1;
            }
        }

        @Override
        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            synchronized (Vector.this) {
                while (cursor < elementCount) {
                    checkModification();
                    last = cursor;
                    action.accept((E) elementData[cursor++]);
                }
                checkModification();
            }
        }

        private void checkModification() {
            if (modCount != expectedModCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized void forEach(Consumer<? super E> action) {
        // An empty vector refuses null too (LibWalkProbe).
        Objects.requireNonNull(action);
        int expected = modCount;
        // The JVM walks the array and count it starts with, though a subclass can replace both
        // (LibWalkProbe, "swap array", "cut count").
        Object[] elements = elementData;
        int count = elementCount;
        for (int i = 0; i < count; i++) {
            action.accept((E) elements[i]);
            // No element follows a change, and a change at the last one is reported too
            // (LibWalkProbe, "add at a", "add at c").
            if (modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }
    }

    // Tests every element before removing any, so a failing filter leaves the vector unchanged.
    @Override
    @SuppressWarnings("unchecked")
    public synchronized boolean removeIf(Predicate<? super E> filter) {
        Objects.requireNonNull(filter);
        int expected = modCount;
        int count = elementCount;
        int[] rejected = Arrays.matchingIndexes(elementData, count, filter);
        if (modCount != expected) {
            throw new ConcurrentModificationException();
        }
        if (rejected == null) {
            return false;
        }
        elementCount = Arrays.closeGaps(elementData, count, rejected);
        modCount++;
        return true;
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized void replaceAll(UnaryOperator<E> operator) {
        Objects.requireNonNull(operator);
        int expected = modCount;
        for (int i = 0; i < elementCount; i++) {
            // The result goes into the array as it was before the call, which the operator may replace.
            elementData[i] = operator.apply((E) elementData[i]);
            if (modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }
        modCount++;
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized void sort(Comparator<? super E> c) {
        int expected = modCount;
        Arrays.sort((E[]) elementData, 0, elementCount, c);
        endBulkEdit(expected);
    }

    public synchronized void trimToSize() {
        modCount++;
        if (elementData.length != elementCount) {
            grow(elementCount);
        }
    }
}
