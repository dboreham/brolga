/*
 *  Copyright 2024 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TCopyOnWriteArrayList to java.util.concurrent.CopyOnWriteArrayList,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with this
 * work for additional information regarding copyright ownership. The ASF
 * licenses this file to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License.
 */
package java.util.concurrent;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * A list that puts a new array in place of the old one at every change, and never writes to an
 * array that is in place. A read takes the array once and works on it, so it sees one state of the
 * list whatever its callbacks do, and an iterator keeps the array it was made with.
 *
 * <p>Threads switch only where one waits, so a change that calls no program code is whole by
 * itself. The changes hold one monitor all the same, because some of them call program code while
 * they work: {@code removeIf}, {@code removeAll}, {@code retainAll}, {@code replaceAll},
 * {@code sort} and {@code addAllAbsent} hold it across their callbacks, so that another thread's
 * change waits for them. {@code addIfAbsent} and {@code remove(Object)} search without it, and
 * search once more with it if the list holds other elements by the time they write.
 *
 * <p>No method here calls another that a subclass can override.
 */
public class CopyOnWriteArrayList<E> implements List<E>, RandomAccess, Cloneable, Serializable {
    private static final int SNAPSHOT = Spliterator.IMMUTABLE | Spliterator.ORDERED;

    /** The elements. Nothing writes to an array once it is here. */
    private transient volatile Object[] array;

    /**
     * The view of the whole list, which carries out the changes. It is also the monitor that every
     * change of this list and of its views holds, and nothing outside this file can reach it.
     */
    private transient View<E> whole = new View<>(this, new Range(), false, null);

    public CopyOnWriteArrayList() {
        array = new Object[0];
    }

    public CopyOnWriteArrayList(Collection<? extends E> c) {
        array = copyOf(c);
    }

    public CopyOnWriteArrayList(E[] toCopyIn) {
        array = Arrays.copyOf(toCopyIn, toCopyIn.length, Object[].class);
    }

    /** The collection's elements in an array that nothing else holds. */
    private static Object[] copyOf(Collection<?> c) {
        Object[] elements = c.toArray();
        return Arrays.copyOf(elements, elements.length, Object[].class);
    }

    /** The array in place, for the set built on this list. It must not be written to. */
    final Object[] elements() {
        return array;
    }

    @Override
    public int size() {
        return array.length;
    }

    @Override
    public boolean isEmpty() {
        return array.length == 0;
    }

    @Override
    public boolean contains(Object o) {
        Object[] a = array;
        return indexOf(o, a) >= 0;
    }

    @Override
    public int indexOf(Object o) {
        Object[] a = array;
        return find(o, a, 0, a.length);
    }

    public int indexOf(E e, int index) {
        if (index < 0) {
            throw new ArrayIndexOutOfBoundsException(index);
        }
        Object[] a = array;
        return find(e, a, index, a.length);
    }

    @Override
    public int lastIndexOf(Object o) {
        Object[] a = array;
        return findLast(o, a, a.length - 1);
    }

    public int lastIndexOf(E e, int index) {
        Object[] a = array;
        if (index >= a.length) {
            throw new ArrayIndexOutOfBoundsException(index);
        }
        return findLast(e, a, index);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object clone() {
        try {
            CopyOnWriteArrayList<E> copy = (CopyOnWriteArrayList<E>) super.clone();
            copy.whole = new View<>(copy, new Range(), false, null);
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    @Override
    public Object[] toArray() {
        return array.clone();
    }

    @Override
    public <T> T[] toArray(T[] a) {
        return copyInto(a, array);
    }

    @Override
    @SuppressWarnings("unchecked")
    public E get(int index) {
        return (E) array[index];
    }

    @Override
    public E getFirst() {
        return first(array);
    }

    @Override
    public E getLast() {
        return last(array);
    }

    @Override
    public E set(int index, E element) {
        return whole.set(index, element);
    }

    @Override
    public boolean add(E e) {
        synchronized (whole) {
            Object[] a = array;
            Object[] next = Arrays.copyOf(a, a.length + 1);
            next[a.length] = e;
            array = next;
            return true;
        }
    }

    @Override
    public void add(int index, E element) {
        whole.add(index, element);
    }

    @Override
    public void addFirst(E e) {
        whole.add(0, e);
    }

    @Override
    public void addLast(E e) {
        whole.add(e);
    }

    @Override
    public E remove(int index) {
        return whole.remove(index);
    }

    @Override
    public E removeFirst() {
        return whole.removeFirst();
    }

    @Override
    public E removeLast() {
        return whole.removeLast();
    }

    @Override
    public boolean remove(Object o) {
        return whole.remove(o);
    }

    /**
     * Adds the element unless the list holds an equal one. The first search holds no monitor. If
     * the list holds other elements by the time of the write, because an {@code equals} changed it
     * or another thread did while one waited, there is one more search, with the monitor held, and
     * its answer is final: what its own callbacks do to the list is written over, as in
     * {@link #addAllAbsent}. So no {@code equals} can keep the call going.
     */
    public boolean addIfAbsent(E e) {
        Object[] a = array;
        if (find(e, a, 0, a.length) >= 0) {
            return false;
        }
        synchronized (whole) {
            Object[] now = array;
            if (!sameElements(a, now) && find(e, now, 0, now.length) >= 0) {
                return false;
            }
            Object[] next = Arrays.copyOf(now, now.length + 1);
            next[now.length] = e;
            array = next;
            return true;
        }
    }

    @Override
    public boolean containsAll(Collection<?> c) {
        return holdsAll(array, c);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        return whole.removeAll(c);
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        return whole.retainAll(c);
    }

    /**
     * Appends each element of the collection's array that equals none in the list and none appended
     * before it, and returns how many it appended. The collection is read with no monitor held, and
     * an empty one is done with then, so it never waits for another thread's change. Otherwise the
     * monitor is held across the searches, also when there turns out to be nothing to append. The
     * searches are of the list as it was when they began, so what an {@code equals} does to the list
     * is written over if anything is appended, and stays if nothing is.
     */
    public int addAllAbsent(Collection<? extends E> c) {
        Object[] items = copyOf(c);
        if (items.length == 0) {
            return 0;
        }
        synchronized (whole) {
            Object[] a = array;
            Object[] next = Arrays.copyOf(a, a.length + items.length);
            int size = a.length;
            for (Object e : items) {
                if (find(e, next, 0, size) < 0) {
                    next[size++] = e;
                }
            }
            int added = size - a.length;
            // With nothing to append the array stays, and so do the sublists made from it.
            if (added > 0) {
                array = Arrays.copyOf(next, size);
            }
            return added;
        }
    }

    @Override
    public void clear() {
        whole.clear();
    }

    @Override
    public boolean addAll(Collection<? extends E> c) {
        return whole.addAll(c);
    }

    @Override
    public boolean addAll(int index, Collection<? extends E> c) {
        return whole.addAll(index, c);
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        runOnEach(array, action);
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        return whole.removeIf(filter);
    }

    @Override
    public void replaceAll(UnaryOperator<E> operator) {
        whole.replaceAll(operator);
    }

    @Override
    public void sort(Comparator<? super E> c) {
        whole.sort(c);
    }

    @Override
    public String toString() {
        return listString(array);
    }

    @Override
    public boolean equals(Object o) {
        return o == this || listEquals(array, o);
    }

    @Override
    public int hashCode() {
        return listHash(array);
    }

    @Override
    public Iterator<E> iterator() {
        return new Snapshot<>(array, 0);
    }

    @Override
    public ListIterator<E> listIterator() {
        return new Snapshot<>(array, 0);
    }

    @Override
    public ListIterator<E> listIterator(int index) {
        Object[] a = array;
        checkPosition(index, a.length);
        return new Snapshot<>(a, index);
    }

    @Override
    public Spliterator<E> spliterator() {
        return Spliterators.spliterator(array, SNAPSHOT);
    }

    /** The stream reads the array in place now, as the spliterator does. */
    @Override
    @SuppressWarnings("unchecked")
    public Stream<E> __jrtStream() {
        Object[] a = array;
        return Stream.__jrtFromArray((E[]) a, 0, a.length, SNAPSHOT | Spliterator.SUBSIZED);
    }

    @Override
    public List<E> subList(int fromIndex, int toIndex) {
        return whole.subList(fromIndex, toIndex);
    }

    @Override
    public List<E> reversed() {
        return new View<>(this, new Range(), true, null);
    }

    /** Puts {@code items} where {@code a} has positions {@code from} up to {@code to}, and puts the result in place. */
    private void splice(Object[] a, int from, int to, Object[] items) {
        Object[] next = new Object[a.length - (to - from) + items.length];
        System.arraycopy(a, 0, next, 0, from);
        System.arraycopy(items, 0, next, from, items.length);
        System.arraycopy(a, to, next, from + items.length, a.length - to);
        array = next;
    }

    /** Whether the two arrays hold the very same elements in the same order. */
    private static boolean sameElements(Object[] a, Object[] b) {
        if (a == b) {
            return true;
        }
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    private static void checkPosition(int index, int size) {
        if (index < 0 || index > size) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
        }
    }

    private static void reverse(Object[] a) {
        for (int i = 0, j = a.length - 1; i < j; i++, j--) {
            Object e = a[i];
            a[i] = a[j];
            a[j] = e;
        }
    }

    @SuppressWarnings("unchecked")
    private static <E> E first(Object[] a) {
        if (a.length == 0) {
            throw new NoSuchElementException();
        }
        return (E) a[0];
    }

    @SuppressWarnings("unchecked")
    private static <E> E last(Object[] a) {
        if (a.length == 0) {
            throw new NoSuchElementException();
        }
        return (E) a[a.length - 1];
    }

    @SuppressWarnings("unchecked")
    private static <T> T[] copyInto(T[] to, Object[] a) {
        if (to.length < a.length) {
            return (T[]) Arrays.copyOf(a, a.length, to.getClass());
        }
        System.arraycopy(a, 0, to, 0, a.length);
        if (to.length > a.length) {
            to[a.length] = null;
        }
        return to;
    }

    private static boolean holdsAll(Object[] a, Collection<?> c) {
        for (Object o : c) {
            if (find(o, a, 0, a.length) < 0) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static <E> void runOnEach(Object[] a, Consumer<? super E> action) {
        Objects.requireNonNull(action);
        for (Object e : a) {
            action.accept((E) e);
        }
    }

    private static boolean listEquals(Object[] a, Object o) {
        if (!(o instanceof List<?> other)) {
            return false;
        }
        int i = 0;
        for (Object theirs : other) {
            if (i == a.length || !Objects.equals(a[i++], theirs)) {
                return false;
            }
        }
        return i == a.length;
    }

    private static int listHash(Object[] a) {
        int hashCode = 1;
        for (Object e : a) {
            hashCode = 31 * hashCode + (e == null ? 0 : e.hashCode());
        }
        return hashCode;
    }

    private static String listString(Object[] a) {
        var sb = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(a[i]);
        }
        return sb.append(']').toString();
    }

    /** {@link #find} in all of {@code data}; a trace on the JVM has a frame of this name. */
    private static int indexOf(Object o, Object[] data) {
        return find(o, data, 0, data.length);
    }

    /** The last position at or below {@code index} that holds an element equal to {@code o}. */
    private static int findLast(Object o, Object[] data, int index) {
        if (o != null) {
            while (index >= 0) {
                if (o.equals(data[index])) {
                    return index;
                }
                --index;
            }
        } else {
            while (index >= 0) {
                if (data[index] == null) {
                    return index;
                }
                --index;
            }
        }
        return -1;
    }

    /** The first position from {@code start} and below {@code end} that holds an element equal to {@code o}. */
    private static int find(Object o, Object[] data, int start, int end) {
        if (o == null) {
            for (int i = start; i < end; i++) {
                if (data[i] == null) {
                    return i;
                }
            }
        } else {
            for (int i = start; i < end; i++) {
                if (o.equals(data[i])) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** An iterator over one array, which nothing writes to. */
    private static final class Snapshot<E> implements ListIterator<E> {
        private final Object[] arr;
        private int current;

        Snapshot(Object[] data, int current) {
            this.current = current;
            arr = data;
        }

        @Override
        public void add(E e) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean hasNext() {
            return current < arr.length;
        }

        @Override
        public boolean hasPrevious() {
            return current > 0;
        }

        @Override
        @SuppressWarnings("unchecked")
        public E next() {
            if (hasNext()) {
                return (E) arr[current++];
            }
            throw new NoSuchElementException();
        }

        @Override
        public int nextIndex() {
            return current;
        }

        @Override
        @SuppressWarnings("unchecked")
        public E previous() {
            if (hasPrevious()) {
                return (E) arr[--current];
            }
            throw new NoSuchElementException();
        }

        @Override
        public int previousIndex() {
            return current - 1;
        }

        @Override
        public void remove() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void set(E e) {
            throw new UnsupportedOperationException();
        }

        @Override
        @SuppressWarnings("unchecked")
        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            while (current < arr.length) {
                action.accept((E) arr[current++]);
            }
        }
    }

    /**
     * What a view covers: the whole list, whatever it grows or shrinks to, or the range a sublist
     * was made with. A sublist and the reversed views of it share one, so a change through any of
     * them is known to the others.
     */
    private static final class Range {
        final boolean whole;
        /** A sublist's first position in the list. */
        final int offset;
        /** How many positions a sublist covers. */
        int size;
        /** The array a sublist expects to find in place. */
        Object[] expected;

        Range() {
            whole = true;
            offset = 0;
        }

        Range(Object[] expected, int offset, int size) {
            this.whole = false;
            this.expected = expected;
            this.offset = offset;
            this.size = size;
        }
    }

    /**
     * A range of the list in one of the two directions. Every call on a sublist throws
     * ConcurrentModificationException once an array is in place that neither it nor a view sharing
     * its range put there.
     *
     * <p>A read copies its range into an array of its own, in the view's order, and works on that.
     * A change holds the list's monitor from its look at the array to its write.
     */
    private static final class View<E> implements List<E>, RandomAccess {
        private static final Object[] NOTHING = {};

        private final CopyOnWriteArrayList<E> root;
        private final Range range;
        private final boolean reversed;
        /** The view this one was made from by reversing it, which reversing this one gives back. */
        private final List<E> origin;

        View(CopyOnWriteArrayList<E> root, Range range, boolean reversed, List<E> origin) {
            this.root = root;
            this.range = range;
            this.reversed = reversed;
            this.origin = origin;
        }

        /** The array in place, once a sublist has seen that it is the one it expects. */
        private Object[] array() {
            Object[] a = root.array;
            if (!range.whole && a != range.expected) {
                throw new ConcurrentModificationException();
            }
            return a;
        }

        private int size(Object[] a) {
            return range.whole ? a.length : range.size;
        }

        /** The view's elements in its order, in an array of their own. */
        private Object[] elements() {
            return ordered(array());
        }

        /** This view's part of {@code a} in its order, to read only: the list's own view takes no copy. */
        private Object[] searched(Object[] a) {
            return range.whole && !reversed ? a : ordered(a);
        }

        /** This view's part of {@code a}, in its order, in an array of its own. */
        private Object[] ordered(Object[] a) {
            Object[] own = Arrays.copyOfRange(a, range.offset, range.offset + size(a));
            if (reversed) {
                reverse(own);
            }
            return own;
        }

        /**
         * Where the list holds this view's element {@code index}. A sublist checks the index
         * against its range; the range.whole list leaves that to the array.
         */
        private int slot(int index, int size) {
            if (!range.whole && (index < 0 || index >= size)) {
                throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
            }
            return reversed ? range.offset + size - 1 - index : range.offset + index;
        }

        /** Notes a change this view made: a sublist now expects the new array, at this size. */
        private void wrote(int size) {
            if (!range.whole) {
                range.expected = root.array;
                range.size = size;
            }
        }

        /** Puts {@code items}, which are in this view's order, in before its element {@code index}. */
        private boolean insert(int index, Object[] items) {
            synchronized (root.whole) {
                Object[] a = array();
                int size = size(a);
                checkPosition(index, size);
                if (items.length == 0) {
                    return false;
                }
                if (reversed) {
                    reverse(items);
                }
                int at = reversed ? range.offset + size - index : range.offset + index;
                root.splice(a, at, at, items);
                wrote(size + items.length);
                return true;
            }
        }

        /**
         * Removes the elements the test picks. The monitor is held across the test, so another
         * thread's change waits; a change the test makes itself is kept, and reported.
         */
        private boolean prune(Predicate<Object> drop) {
            synchronized (root.whole) {
                Object[] a = array();
                int size = size(a);
                Object[] kept = new Object[size];
                int count = 0;
                for (int i = range.offset; i < range.offset + size; i++) {
                    if (!drop.test(a[i])) {
                        kept[count++] = a[i];
                    }
                }
                if (root.array != a) {
                    throw new ConcurrentModificationException();
                }
                if (count == size) {
                    return false;
                }
                root.splice(a, range.offset, range.offset + size, Arrays.copyOf(kept, count));
                wrote(count);
                return true;
            }
        }

        @Override
        public int size() {
            return size(array());
        }

        @Override
        public boolean isEmpty() {
            return size() == 0;
        }

        @Override
        public boolean contains(Object o) {
            Object[] own = elements();
            return CopyOnWriteArrayList.indexOf(o, own) >= 0;
        }

        @Override
        public int indexOf(Object o) {
            Object[] own = elements();
            return CopyOnWriteArrayList.find(o, own, 0, own.length);
        }

        @Override
        public int lastIndexOf(Object o) {
            Object[] own = elements();
            return CopyOnWriteArrayList.findLast(o, own, own.length - 1);
        }

        @Override
        public Object[] toArray() {
            return elements();
        }

        @Override
        public <T> T[] toArray(T[] a) {
            return CopyOnWriteArrayList.copyInto(a, elements());
        }

        @Override
        @SuppressWarnings("unchecked")
        public E get(int index) {
            Object[] a = array();
            return (E) a[slot(index, size(a))];
        }

        @Override
        public E getFirst() {
            return end(0);
        }

        @Override
        public E getLast() {
            return end(1);
        }

        /** The view's first element, or with {@code last} set to 1 its last. */
        @SuppressWarnings("unchecked")
        private E end(int last) {
            Object[] a = array();
            int size = size(a);
            if (size == 0) {
                throw new NoSuchElementException();
            }
            return (E) a[slot(last * (size - 1), size)];
        }

        @Override
        @SuppressWarnings("unchecked")
        public E set(int index, E element) {
            synchronized (root.whole) {
                Object[] a = array();
                int size = size(a);
                int at = slot(index, size);
                Object old = a[at];
                if (old != element) {
                    root.splice(a, at, at + 1, new Object[] {element});
                    wrote(size);
                }
                return (E) old;
            }
        }

        @Override
        public boolean add(E e) {
            synchronized (root.whole) {
                return insert(size(array()), new Object[] {e});
            }
        }

        @Override
        public void add(int index, E element) {
            insert(index, new Object[] {element});
        }

        @Override
        public void addFirst(E e) {
            insert(0, new Object[] {e});
        }

        @Override
        public void addLast(E e) {
            add(e);
        }

        @Override
        @SuppressWarnings("unchecked")
        public E remove(int index) {
            synchronized (root.whole) {
                Object[] a = array();
                int size = size(a);
                int at = slot(index, size);
                Object old = a[at];
                root.splice(a, at, at + 1, NOTHING);
                wrote(size - 1);
                return (E) old;
            }
        }

        @Override
        public E removeFirst() {
            synchronized (root.whole) {
                if (size(array()) == 0) {
                    throw new NoSuchElementException();
                }
                return remove(0);
            }
        }

        @Override
        public E removeLast() {
            synchronized (root.whole) {
                int size = size(array());
                if (size == 0) {
                    throw new NoSuchElementException();
                }
                return remove(size - 1);
            }
        }

        /**
         * Removes the view's first element equal to {@code o}. The first search holds no monitor.
         * If the list holds other elements by the time of the write, a sublist has failed, unless
         * the change came through its own range; otherwise there is one more search, with the
         * monitor held, and its answer is final: what its own callbacks do to the list is written
         * over. So no {@code equals} can keep the call going.
         */
        @Override
        public boolean remove(Object o) {
            Object[] a = array();
            Object[] own = searched(a);
            // A trace on the JVM names a search of a sublist, and not of the list, indexOf.
            int index = range.whole
                    ? CopyOnWriteArrayList.find(o, own, 0, own.length)
                    : CopyOnWriteArrayList.indexOf(o, own);
            if (index < 0) {
                return false;
            }
            synchronized (root.whole) {
                Object[] now = array();
                if (!sameElements(a, now)) {
                    own = searched(now);
                    index = CopyOnWriteArrayList.find(o, own, 0, own.length);
                    if (index < 0) {
                        return false;
                    }
                }
                int at = reversed ? range.offset + own.length - 1 - index : range.offset + index;
                root.splice(now, at, at + 1, NOTHING);
                wrote(own.length - 1);
                return true;
            }
        }

        @Override
        public boolean containsAll(Collection<?> c) {
            return CopyOnWriteArrayList.holdsAll(elements(), c);
        }

        @Override
        public boolean addAll(Collection<? extends E> c) {
            Object[] items = copyOf(c);
            synchronized (root.whole) {
                return insert(size(array()), items);
            }
        }

        @Override
        public boolean addAll(int index, Collection<? extends E> c) {
            return insert(index, copyOf(c));
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return prune(c::contains);
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return prune(e -> !c.contains(e));
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean removeIf(Predicate<? super E> filter) {
            Objects.requireNonNull(filter);
            return prune((Predicate<Object>) filter);
        }

        /**
         * Puts each element's replacement in its place. The monitor is held across the function, and
         * the outcome is worked out from the array that was in place at the start, so a change the
         * function makes to this list is written over. A sublist is then the size it began with,
         * whatever the function did through it.
         */
        @Override
        @SuppressWarnings("unchecked")
        public void replaceAll(UnaryOperator<E> operator) {
            Objects.requireNonNull(operator);
            synchronized (root.whole) {
                Object[] a = array();
                int size = size(a);
                Object[] replaced = new Object[size];
                for (int i = 0; i < size; i++) {
                    replaced[i] = operator.apply((E) a[range.offset + i]);
                }
                root.splice(a, range.offset, range.offset + size, replaced);
                wrote(size);
            }
        }

        /** Sorts a copy in this view's order and puts it in place, as replaceAll does its outcome. */
        @Override
        @SuppressWarnings("unchecked")
        public void sort(Comparator<? super E> c) {
            synchronized (root.whole) {
                Object[] a = array();
                Object[] sorted = elements();
                Arrays.sort(sorted, (Comparator<Object>) c);
                if (reversed) {
                    reverse(sorted);
                }
                root.splice(a, range.offset, range.offset + sorted.length, sorted);
                wrote(sorted.length);
            }
        }

        @Override
        public void clear() {
            synchronized (root.whole) {
                Object[] a = array();
                int size = size(a);
                if (size > 0) {
                    root.splice(a, range.offset, range.offset + size, NOTHING);
                    wrote(0);
                }
            }
        }

        @Override
        public void forEach(Consumer<? super E> action) {
            CopyOnWriteArrayList.runOnEach(elements(), action);
        }

        @Override
        public String toString() {
            return CopyOnWriteArrayList.listString(elements());
        }

        @Override
        public boolean equals(Object o) {
            Object[] own = elements();
            return o == this || CopyOnWriteArrayList.listEquals(own, o);
        }

        @Override
        public int hashCode() {
            return CopyOnWriteArrayList.listHash(elements());
        }

        @Override
        public Iterator<E> iterator() {
            return new Snapshot<>(elements(), 0);
        }

        @Override
        public ListIterator<E> listIterator() {
            return new Snapshot<>(elements(), 0);
        }

        @Override
        public ListIterator<E> listIterator(int index) {
            Object[] own = elements();
            checkPosition(index, own.length);
            return new Snapshot<>(own, index);
        }

        /**
         * A view in the list's direction reads its elements now, as the list's spliterator does. A
         * reversed view has the spliterator and the stream of any collection, over its iterator,
         * which they take when first used: that is what the JVM's reports and does.
         */
        @Override
        public Spliterator<E> spliterator() {
            return reversed
                    ? Spliterators.spliterator(this, Spliterator.ORDERED)
                    : Spliterators.spliterator(elements(), SNAPSHOT);
        }

        @Override
        @SuppressWarnings("unchecked")
        public Stream<E> __jrtStream() {
            if (reversed) {
                return List.super.__jrtStream();
            }
            Object[] own = elements();
            return Stream.__jrtFromArray((E[]) own, 0, own.length, SNAPSHOT | Spliterator.SUBSIZED);
        }

        @Override
        public List<E> subList(int fromIndex, int toIndex) {
            Object[] a = array();
            int size = size(a);
            if (fromIndex < 0 || toIndex > size || fromIndex > toIndex) {
                throw new IndexOutOfBoundsException("fromIndex: " + fromIndex + ", toIndex: " + toIndex
                        + ", size: " + size);
            }
            int from = reversed ? range.offset + size - toIndex : range.offset + fromIndex;
            return new View<>(root, new Range(a, from, toIndex - fromIndex), reversed, null);
        }

        /**
         * The same range in the other direction. Reversing that gives this view back, and the list
         * itself for a view of the whole list.
         */
        @Override
        public List<E> reversed() {
            array();
            if (origin != null) {
                return origin;
            }
            return range.whole && reversed ? root : new View<>(root, range, !reversed, this);
        }
    }
}
