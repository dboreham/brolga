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
 *  Changed by the brolgac project: renamed from TeaVM's TArrayList to java.util.ArrayList,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.Arrays;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.Consumer;
import java.io.Serializable;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

public class ArrayList<E> extends AbstractList<E> implements List<E>, RandomAccess, Cloneable, Serializable {
    private E[] array;
    private int size;

    public ArrayList() {
        this(10);
    }

    @SuppressWarnings("unchecked")
    public ArrayList(int initialCapacity) {
        if (initialCapacity < 0) {
            throw new IllegalArgumentException("Illegal Capacity: " + initialCapacity);
        }
        array = (E[]) new Object[initialCapacity];
    }

    @SuppressWarnings("unchecked")
    public ArrayList(Collection<? extends E> c) {
        // Always a copy, since the elements must end up in an Object[] that no one else holds.
        Object[] elements = c.toArray();
        size = elements.length;
        array = (E[]) new Object[size];
        System.arraycopy(elements, 0, array, 0, size);
    }

    /** Reads the backing array, so an overridden get does not show. */
    @Override
    public Spliterator<E> spliterator() {
        return new IndexSpliterator<>(new IndexSpliterator.Source<E>() {
            @Override
            public int size() {
                return size;
            }

            @Override
            public int modCount() {
                return modCount;
            }

            @Override
            public E get(int index) {
                return array[index];
            }

            @Override
            public int readable() {
                return array.length;
            }
        }, __jrtCharacteristics());
    }

    // brolgac: a class's own stream() lets the compiler call the hook directly where nothing
    // overrides it.
    @Override
    public Stream<E> stream() {
        return __jrtStream();
    }

    /** Walks the backing array, with the JVM's modification checks; no Spliterator on this path. */
    @Override
    public Stream<E> __jrtStream() {
        return Stream.__jrtFromArrayList(this);
    }

    /** The backing array, for the stream source. */
    public Object[] __jrtArray() {
        return array;
    }

    /** The size, for the stream source, whatever a subclass's size() says. */
    public int __jrtSize() {
        return size;
    }

    /** The modification count, for the stream source's checks. */
    public int __jrtModCount() {
        return modCount;
    }

    public void trimToSize() {
        modCount++;
        if (size < array.length) {
            array = copyArray(size);
        }
    }

    // Growing the array on request is a structural change, as the class documentation says.
    public void ensureCapacity(int minCapacity) {
        if (minCapacity > array.length) {
            modCount++;
            reserve(minCapacity);
        }
    }

    // The list's own edits grow it here, past any override of ensureCapacity, as on the JVM.
    private void reserve(int minCapacity) {
        if (array.length < minCapacity) {
            int newLength = array.length < Integer.MAX_VALUE / 2
                    ? Math.max(minCapacity, Math.max(array.length * 2, 5))
                    : Integer.MAX_VALUE;
            array = copyArray(newLength);
        }
    }

    // A new Object[] of the list's elements, null after them. Where the copy takes exactly size
    // elements of the array, it is filled without being zeroed first.
    @SuppressWarnings("unchecked")
    private E[] copyArray(int length) {
        if (length == size || size == array.length) {
            return Arrays.copyOf(array, length);
        }
        E[] copy = (E[]) new Object[length];
        System.arraycopy(array, 0, copy, 0, size);
        return copy;
    }

    @Override
    public E get(int index) {
        checkIndex(index);
        return array[index];
    }

    // AbstractCollection's would ask size(), which the JVM's does not (ArrayListOverrides).
    @Override
    public boolean isEmpty() {
        return size == 0;
    }

    @Override
    public E getFirst() {
        checkIfNotEmpty();
        return array[0];
    }

    @Override
    public E getLast() {
        checkIfNotEmpty();
        return array[size - 1];
    }

    @Override
    public int size() {
        return size;
    }

    /** A list of this class with the same fields, an array of its own and no modification counted. */
    @Override
    @SuppressWarnings("unchecked")
    public Object clone() {
        ArrayList<E> copy;
        try {
            copy = (ArrayList<E>) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
        copy.array = copyArray(size);
        copy.modCount = 0;
        return copy;
    }

    @Override
    public Object[] toArray() {
        return copyArray(size);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T[] toArray(T[] a) {
        T[] target = a.length >= size ? a : (T[]) Arrays.newArray(a.getClass(), size);
        System.arraycopy(array, 0, target, 0, size);
        if (target.length > size) {
            target[size] = null;
        }
        return target;
    }

    @Override
    public E set(int index, E element) {
        checkIndex(index);
        E old = array[index];
        array[index] = element;
        return old;
    }

    @Override
    public boolean add(E element) {
        reserve(size + 1);
        array[size++] = element;
        ++modCount;
        return true;
    }

    @Override
    public void add(int index, E element) {
        checkInsertIndex(index, size);
        openGap(index, 1);
        array[index] = element;
        ++modCount;
    }

    // Frees count slots at index by moving the elements from there up, and adds them to the size.
    private void openGap(int index, int count) {
        if (count > Integer.MAX_VALUE - size) {
            throw new OutOfMemoryError("Requested array size exceeds VM limit");
        }
        reserve(size + count);
        System.arraycopy(array, index, array, index + count, size - index);
        size += count;
    }

    @Override
    public void addFirst(E element) {
        add(0, element);
    }

    @Override
    public void addLast(E element) {
        add(element);
    }

    @Override
    public E removeFirst() {
        checkIfNotEmpty();
        return removeAt(0);
    }

    @Override
    public E removeLast() {
        checkIfNotEmpty();
        return removeAt(size - 1);
    }

    private void checkIfNotEmpty() {
        if (size == 0) {
            throw new NoSuchElementException();
        }
    }

    @Override
    public E remove(int index) {
        checkIndex(index);
        return removeAt(index);
    }

    // The list's own removals go here, past any override of remove(int) (ArrayListOverrides).
    private E removeAt(int index) {
        E old = array[index];
        --size;
        System.arraycopy(array, index + 1, array, index, size - index);
        array[size] = null;
        ++modCount;
        return old;
    }

    @Override
    public boolean remove(Object o) {
        // Past any override of indexOf, which contains() asks and this does not
        // (ArrayListSearchProbe, "override").
        int index = indexWithin(o, 0, size);
        if (index >= 0) {
            removeAt(index);
            return true;
        } else {
            return false;
        }
    }

    @Override
    public void clear() {
        Arrays.fill(array, 0, size, null);
        size = 0;
        ++modCount;
    }

    @Override
    public boolean addAll(Collection<? extends E> c) {
        Object[] added = c.toArray();
        return insert(size, added);
    }

    @Override
    public boolean addAll(int index, Collection<? extends E> c) {
        checkInsertIndex(index, size);
        return insert(index, c.toArray());
    }

    private boolean insert(int index, Object[] added) {
        // Counts as a modification even when there is nothing to add.
        modCount++;
        openGap(index, added.length);
        System.arraycopy(added, 0, array, index, added.length);
        return added.length != 0;
    }

    @Override
    protected void removeRange(int start, int end) {
        if (start > end) {
            throw new IndexOutOfBoundsException("From Index: " + start + " > To Index: " + end);
        }
        // arraycopy refuses a range that leaves the list, after the change is counted (fixture
        // VectorRemoveRange). An empty one inside it has nothing to move.
        modCount++;
        if (start != end || start < 0 || start > size) {
            System.arraycopy(array, end, array, start, size - end);
        }
        int kept = size - (end - start);
        Arrays.fill(array, kept, size, null);
        size = kept;
    }

    private void checkIndex(int index) {
        Objects.checkIndex(index, size);
    }

    @Override
    public void replaceAll(UnaryOperator<E> operator) {
        Objects.requireNonNull(operator);
        int expected = modCount;
        for (int i = 0; i < size; ++i) {
            // The result goes into the array as it was before the call, which the operator may replace.
            array[i] = operator.apply(array[i]);
            if (modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }
        modCount++;
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        // An empty list refuses null too (LibWalkProbe).
        Objects.requireNonNull(action);
        int expected = modCount;
        // The JVM walks the array and size it starts with, which shows when a subclass writes the
        // old modCount back after a change (ArrayListWalkCountProbe, "add", "grow then set").
        E[] elements = array;
        int count = size;
        for (int i = 0; i < count; i++) {
            action.accept(elements[i]);
            // No element follows a change, and a change at the last one is reported too
            // (LibWalkProbe, "add at a", "add at c").
            if (modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        Objects.requireNonNull(filter);
        return removeMatching(filter, 0, size) != 0;
    }

    // Removes the elements from from to to that filter accepts, for the list and its sublists, and
    // returns their number. Tests them all before removing any, so a failing filter leaves the list
    // unchanged.
    private int removeMatching(Predicate<? super E> filter, int from, int to) {
        int expected = modCount;
        int count = size;
        int[] rejected = Arrays.matchingIndexes(array, from, to, count, filter);
        reportChangeSince(expected);
        if (rejected == null) {
            return 0;
        }
        size = Arrays.closeGaps(array, count, rejected);
        modCount++;
        return count - size;
    }

    @Override
    public boolean contains(Object o) {
        return indexOf(o) >= 0;
    }

    // The searches report no change: they finish on what they started with. A sublist checks for
    // one afterwards (ArrayListSearchProbe).
    @Override
    public int indexOf(Object o) {
        return indexWithin(o, 0, size);
    }

    @Override
    public int lastIndexOf(Object o) {
        return lastIndexWithin(o, 0, size);
    }

    // The methods on a range serve the list and its sublists. Each reads the array the list had on
    // entry, so an element set in place shows and a replaced array does not. A stale sublist's range
    // may end past the array, which a search meets as an array access does.

    // The index of the first element in the range that matches o, or -1. A match is what
    // List.indexOf documents, except that o is asked about itself too (ArrayListSearches).
    final int indexWithin(Object o, int from, int to) {
        E[] items = array;
        for (int i = from; i < to; i++) {
            E element = items[i];
            if (o == null ? element == null : o.equals(element)) {
                return i;
            }
        }
        return -1;
    }

    final int lastIndexWithin(Object o, int from, int to) {
        E[] items = array;
        for (int i = to - 1; i >= from; i--) {
            E element = items[i];
            if (o == null ? element == null : o.equals(element)) {
                return i;
            }
        }
        return -1;
    }

    @Override

    public boolean removeAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeByContains(c, true, 0, size) != 0;
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        Objects.requireNonNull(c);
        return removeByContains(c, false, 0, size) != 0;
    }

    // Asks c about each element from from to to, and removes those for which it answers unwanted,
    // returning their number. Nothing moves until the last answer. If c changed the list and an
    // element is to go, that is what is thrown, even over an exception of c, and the list stays as
    // the change made it (fixture ArrayListKeepChanged). Otherwise a throw by c removes those
    // already refused and keeps the rest (fixture ArrayListBulkByContains).
    int removeByContains(Collection<?> c, boolean unwanted, int from, int to) {
        Object[] elements = array;
        int expected = modCount;
        // The elements to stay that follow the first unwanted one, in their order. Each is held as
        // it was when asked about, whatever c sets there meanwhile.
        Object[] staying = null;
        int stayingCount = 0;
        int first = 0;
        int next = from;
        int removed = 0;
        try {
            for (; next < to; next++) {
                Object element = elements[next];
                if (c.contains(element) == unwanted) {
                    if (staying == null) {
                        first = next;
                        staying = new Object[to - next - 1];
                    }
                } else if (staying != null) {
                    staying[stayingCount++] = element;
                }
            }
        } finally {
            // next is the first element without an answer.
            if (staying != null) {
                if (modCount != expected) {
                    throw new ConcurrentModificationException();
                }
                removed = next - first - stayingCount;
                System.arraycopy(staying, 0, array, first, stayingCount);
                System.arraycopy(array, next, array, first + stayingCount, size - next);
                Arrays.fill(array, size - removed, size, null);
                size -= removed;
                modCount += removed;
            }
        }
        return removed;
    }

    @Override
    public int hashCode() {
        int expected = modCount;
        int result = hashWithin(0, size);
        reportChangeSince(expected);
        return result;
    }

    // The calculation List.hashCode documents. A range past the array is refused before any call,
    // here and in equals (ArrayListSearches, "stale").
    final int hashWithin(int from, int to) {
        E[] items = array;
        if (to > items.length) {
            throw new ConcurrentModificationException();
        }
        int result = 1;
        for (int i = from; i < to; i++) {
            result = 31 * result + Objects.hashCode(items[i]);
        }
        return result;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) {
            return true;
        }
        if (!(o instanceof List<?> other)) {
            return false;
        }
        int expected = modCount;
        boolean equal;
        // Only an argument that is no subclass has its array read. Arrays.equals then answers sizes
        // that differ without a call, as the JVM does (ArrayListSearches, "equals").
        if (other.getClass() == ArrayList.class) {
            ArrayList<?> that = (ArrayList<?>) other;
            int theirs = that.modCount;
            equal = Arrays.equals(array, 0, size, that.array, 0, that.size);
            that.reportChangeSince(theirs);
        } else {
            equal = walkMatches(other, 0, size);
        }
        reportChangeSince(expected);
        return equal;
    }

    private void reportChangeSince(int count) {
        if (modCount != count) {
            throw new ConcurrentModificationException();
        }
    }

    // Whether other has the elements of the range from from to to, for equals of the list and of its sublists.
    // Walks other's iterator beside the array held before iterator() ran (ArrayListSearches).
    final boolean walkMatches(List<?> other, int from, int to) {
        E[] items = array;
        if (to > items.length) {
            throw new ConcurrentModificationException();
        }
        Iterator<?> theirs = other.iterator();
        int i = from;
        while (theirs.hasNext()) {
            if (i == to || !Objects.equals(items[i], theirs.next())) {
                return false;
            }
            i++;
        }
        return i == to;
    }

    @Override
    public void sort(Comparator<? super E> comp) {
        int expected = modCount;
        Arrays.sort(array, 0, size, comp);
        endBulkEdit(expected);
    }

    // The cursors read the array, so an overridden get or size does not show. Their changes go
    // through the list's public methods, as on the JVM (ArrayListOverrides).
    @Override
    public Iterator<E> iterator() {
        return new Cursor();
    }

    @Override
    public ListIterator<E> listIterator() {
        return new ListCursor(0);
    }

    @Override
    public ListIterator<E> listIterator(int index) {
        checkInsertIndex(index, size);
        return new ListCursor(index);
    }

    @Override
    public List<E> subList(int fromIndex, int toIndex) {
        checkSubListRange(fromIndex, toIndex, size);
        return new Range<>(this, this, fromIndex, fromIndex, toIndex - fromIndex);
    }

    /**
     * A view of part of an ArrayList. It reads and writes the list's array directly, at any depth.
     * A change of the structure goes to the list the view was taken from, which is the ArrayList or
     * another view, and the view then brings itself up to date. So the ArrayList's methods, which a
     * subclass may override, do the insertions and removals (ArrayListOverrides), and no view has to
     * know about those further out than the one it was taken from.
     */
    private static final class Range<E> extends AbstractList<E> implements RandomAccess {
        private final ArrayList<E> list;
        // The list this view was taken from, and where the view starts in it.
        private final AbstractList<E> parent;
        private final int start;
        // Where the view starts in the list's array.
        private final int offset;
        private int size;

        // A view of an out-of-date view is out of date too (SublistChanges).
        private Range(ArrayList<E> list, AbstractList<E> parent, int start, int offset, int size) {
            this.list = list;
            this.parent = parent;
            this.start = start;
            this.offset = offset;
            this.size = size;
            modCount = parent.modCount;
        }

        private void check() {
            if (modCount != list.modCount) {
                throw new ConcurrentModificationException();
            }
        }

        // Brings the view up to date after a change made through it.
        private void resized(int difference) {
            size += difference;
            modCount = list.modCount;
        }

        @Override
        public int size() {
            check();
            return size;
        }

        // A bad index is reported before a stale view (JudgeQuestions).
        @Override
        public E get(int index) {
            Objects.checkIndex(index, size);
            check();
            return list.array[offset + index];
        }

        @Override
        public E set(int index, E element) {
            Objects.checkIndex(index, size);
            check();
            E[] items = list.array;
            E old = items[offset + index];
            items[offset + index] = element;
            return old;
        }

        @Override
        public void add(int index, E element) {
            checkInsertIndex(index, size);
            check();
            parent.add(start + index, element);
            resized(1);
        }

        @Override
        public E remove(int index) {
            Objects.checkIndex(index, size);
            check();
            E removed = parent.remove(start + index);
            resized(-1);
            return removed;
        }

        @Override
        protected void removeRange(int from, int to) {
            check();
            parent.removeRange(start + from, start + to);
            resized(from - to);
        }

        @Override
        public boolean addAll(Collection<? extends E> c) {
            return addAll(size, c);
        }

        // Nothing to add is answered even by a stale view, without asking the list. Each view grows
        // by what c said its size was (ArrayListOverrides, "sub.addAll").
        @Override
        public boolean addAll(int index, Collection<? extends E> c) {
            checkInsertIndex(index, size);
            int count = c.size();
            if (count == 0) {
                return false;
            }
            check();
            insert(index, c, count);
            return true;
        }

        // addAll() without the question for c's size, which is asked once at any depth.
        private void insert(int index, Collection<? extends E> c, int count) {
            if (parent instanceof Range<E> outer) {
                outer.insert(start + index, c, count);
            } else {
                list.addAll(start + index, c);
            }
            resized(count);
        }

        // A search finishes before a change is reported (ArrayListSearches).
        @Override
        public int indexOf(Object o) {
            int found = list.indexWithin(o, offset, offset + size);
            check();
            return found < 0 ? -1 : found - offset;
        }

        @Override
        public int lastIndexOf(Object o) {
            int found = list.lastIndexWithin(o, offset, offset + size);
            check();
            return found < 0 ? -1 : found - offset;
        }

        @Override
        public boolean contains(Object o) {
            return indexOf(o) >= 0;
        }

        @Override
        public int hashCode() {
            int result = list.hashWithin(offset, offset + size);
            check();
            return result;
        }

        @Override
        public boolean equals(Object o) {
            if (o == this) {
                return true;
            }
            if (!(o instanceof List<?> other)) {
                return false;
            }
            boolean equal = list.walkMatches(other, offset, offset + size);
            check();
            return equal;
        }

        @Override
        public Object[] toArray() {
            check();
            return Arrays.copyOfRange(list.array, offset, offset + size);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T[] toArray(T[] a) {
            check();
            T[] target = a.length >= size ? a : (T[]) Arrays.newArray(a.getClass(), size);
            System.arraycopy(list.array, offset, target, 0, size);
            if (target.length > size) {
                target[size] = null;
            }
            return target;
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            return removeByContains(c, true);
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            return removeByContains(c, false);
        }

        // The two removals below change the array themselves, so no public method of the list the
        // view was taken from can carry them. They take the same route, as ranges of the array: down
        // to the ArrayList, and each view brings itself up to date on the way back. Where nothing
        // goes, a change that c made is not noticed and the views stay stale. A throw leaves them
        // stale too (ArrayListBulkByContains).
        private boolean removeByContains(Collection<?> c, boolean unwanted) {
            check();
            Objects.requireNonNull(c);
            return removeByContains(c, unwanted, offset, offset + size) != 0;
        }

        private int removeByContains(Collection<?> c, boolean unwanted, int from, int to) {
            int removed = parent instanceof Range<E> outer
                    ? outer.removeByContains(c, unwanted, from, to)
                    : list.removeByContains(c, unwanted, from, to);
            if (removed != 0) {
                resized(-removed);
            }
            return removed;
        }

        @Override
        public boolean removeIf(Predicate<? super E> filter) {
            check();
            Objects.requireNonNull(filter);
            return removeMatching(filter, offset, offset + size) != 0;
        }

        private int removeMatching(Predicate<? super E> filter, int from, int to) {
            int removed = parent instanceof Range<E> outer
                    ? outer.removeMatching(filter, from, to)
                    : list.removeMatching(filter, from, to);
            if (removed != 0) {
                resized(-removed);
            }
            return removed;
        }

        // No check on entry: a stale view replaces what lies in its range, and only a change
        // during the call is reported. It is no modification (JudgeQuestions).
        @Override
        public void replaceAll(UnaryOperator<E> operator) {
            Objects.requireNonNull(operator);
            int expected = list.modCount;
            for (int i = offset; i < offset + size; i++) {
                list.array[i] = operator.apply(list.array[i]);
                list.reportChangeSince(expected);
            }
        }

        // Sorts a copy, which goes back only if the comparator left the list's structure alone, so
        // that no neighbour of the view is overwritten (ListBulkChanges). It is no modification.
        @Override
        public void sort(Comparator<? super E> comparator) {
            check();
            int expected = list.modCount;
            E[] sorted = Arrays.copyOfRange(list.array, offset, offset + size);
            Arrays.sort(sorted, comparator);
            list.reportChangeSince(expected);
            System.arraycopy(sorted, 0, list.array, offset, size);
        }

        // Visits and reports what a loop over iterator() does, without one: a change is reported
        // only where an element would follow it by the view's size then (ListEndChanges).
        @Override
        public void forEach(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            check();
            int expected = modCount;
            E[] items = list.array;
            int end = offset + size;
            for (int i = offset; i < end; i++) {
                action.accept(items[i]);
                if (list.modCount != expected) {
                    if (i + 1 - offset != size) {
                        throw new ConcurrentModificationException();
                    }
                    return;
                }
            }
        }

        @Override
        public Iterator<E> iterator() {
            return listIterator(0);
        }

        // A stale view is reported before a bad position (JudgeQuestions).
        @Override
        public ListIterator<E> listIterator(int index) {
            check();
            checkInsertIndex(index, size);
            return new RangeCursor<>(this, index);
        }

        @Override
        public List<E> subList(int fromIndex, int toIndex) {
            checkSubListRange(fromIndex, toIndex, size);
            return new Range<>(list, this, fromIndex, offset + fromIndex, toIndex - fromIndex);
        }

        @Override
        public Spliterator<E> spliterator() {
            check();
            return traversal();
        }

        // Binds size and count when first used, and reads the list's array.
        private Spliterator<E> traversal() {
            return new IndexSpliterator<>(new IndexSpliterator.Source<E>() {
                @Override
                public int size() {
                    return Range.this.size;
                }

                @Override
                public int modCount() {
                    return list.modCount;
                }

                @Override
                public int boundModCount() {
                    return Range.this.modCount;
                }

                @Override
                public E get(int index) {
                    return list.array[offset + index];
                }

                @Override
                public int readable() {
                    return list.array.length - offset;
                }
            }, __jrtCharacteristics());
        }

        @Override
        public Stream<E> stream() {
            return __jrtStream();
        }

        // A view already stale has no stream. One that goes stale later still gives its
        // spliterator, and fails when traversed (StreamLateBinding).
        @Override
        public Stream<E> __jrtStream() {
            check();
            return Stream.__jrtFromArrayList(list, this::traversal, offset, () -> size, () -> modCount);
        }
    }

    /** The cursor of a view, which works like the list's within the view's range. */
    private static final class RangeCursor<E> implements ListIterator<E> {
        private final Range<E> view;
        // The view's list and offset, which never change, kept here for the loop's sake.
        private final ArrayList<E> list;
        private final int offset;
        private int cursor;
        // The position of the element last returned, or -1.
        private int last = -1;
        private int expected;

        RangeCursor(Range<E> view, int index) {
            this.view = view;
            list = view.list;
            offset = view.offset;
            cursor = index;
            expected = view.modCount;
        }

        // Its own method: a call to the list's was not inlined into next(), which a loop pays for.
        private void checkChange() {
            if (list.modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }

        @Override
        public boolean hasNext() {
            return cursor != view.size;
        }

        @Override
        public E next() {
            checkChange();
            if (cursor >= view.size) {
                throw new NoSuchElementException();
            }
            last = cursor;
            return list.array[offset + cursor++];
        }

        @Override
        public boolean hasPrevious() {
            return cursor != 0;
        }

        @Override
        public E previous() {
            checkChange();
            if (cursor <= 0) {
                throw new NoSuchElementException();
            }
            last = --cursor;
            return list.array[offset + cursor];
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
        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            if (cursor >= view.size) {
                return;
            }
            while (hasNext()) {
                action.accept(next());
            }
            checkChange();
        }

        @Override
        public void remove() {
            if (last < 0) {
                throw new IllegalStateException();
            }
            checkChange();
            try {
                view.remove(last);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
            expected = view.modCount;
            if (last < cursor) {
                cursor--;
            }
            last = -1;
        }

        // Through the list's set(), as the list's cursor does. The count is not read again.
        @Override
        public void set(E element) {
            if (last < 0) {
                throw new IllegalStateException();
            }
            checkChange();
            try {
                list.set(offset + last, element);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
        }

        @Override
        public void add(E element) {
            checkChange();
            try {
                view.add(cursor, element);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
            cursor++;
            expected = view.modCount;
            last = -1;
        }
    }

    // In every cursor here and of AbstractList, an index that the list's add, set or remove refuses
    // is reported as a change (CursorAndStack).
    private class Cursor implements Iterator<E> {
        int cursor;
        // The position of the element last returned, or -1.
        int last = -1;
        int expected = modCount;

        @Override
        public boolean hasNext() {
            return cursor != size;
        }

        @Override
        public E next() {
            checkChange();
            if (cursor >= size) {
                throw new NoSuchElementException();
            }
            last = cursor;
            return array[cursor++];
        }

        // A cursor at or past the size walks nothing and reports nothing (ListCursorEdges). A
        // change at the last element is reported (ListEndChanges).
        @Override
        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            if (cursor >= size) {
                return;
            }
            while (hasNext()) {
                action.accept(next());
            }
            checkChange();
        }

        @Override
        public void remove() {
            if (last < 0) {
                throw new IllegalStateException();
            }
            checkChange();
            try {
                ArrayList.this.remove(last);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
            expected = modCount;
            if (last < cursor) {
                cursor--;
            }
            last = -1;
        }

        final void checkChange() {
            if (expected != modCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    private final class ListCursor extends Cursor implements ListIterator<E> {
        ListCursor(int index) {
            cursor = index;
        }

        @Override
        public boolean hasPrevious() {
            return cursor != 0;
        }

        @Override
        public E previous() {
            checkChange();
            int previous = cursor - 1;
            if (previous < 0) {
                throw new NoSuchElementException();
            }
            cursor = previous;
            last = previous;
            checkIndex(previous);
            return array[previous];
        }

        @Override
        public int nextIndex() {
            return cursor;
        }

        @Override
        public int previousIndex() {
            return cursor - 1;
        }

        // The count is not read again, so a set() that changes the list's structure is reported.
        @Override
        public void set(E element) {
            if (last < 0) {
                throw new IllegalStateException();
            }
            checkChange();
            try {
                ArrayList.this.set(last, element);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
        }

        @Override
        public void add(E element) {
            checkChange();
            try {
                ArrayList.this.add(cursor, element);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
            cursor++;
            expected = modCount;
            last = -1;
        }
    }
}
