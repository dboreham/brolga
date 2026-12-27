/*
 *  Copyright 2023 ihromant.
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
 *  Changed by the brolgac project: renamed from TeaVM's TReversedList to java.util.ReversedList,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

class ReversedList<E> extends AbstractList<E> {
    final List<E> base;

    ReversedList(List<E> base) {
        this.base = base;
    }

    // A bad index is refused as the view's own, in the view's terms (fixture ListIndexErrors). The
    // list is asked for its size once in each call, and only its get, set, add and remove are used
    // for the ends (ArrayListOverrides).
    @Override
    public E get(int index) {
        int size = size();
        Objects.checkIndex(index, size);
        return base.get(size - index - 1);
    }

    @Override
    public int size() {
        return base.size();
    }

    @Override
    public boolean isEmpty() {
        return base.isEmpty();
    }

    @Override
    public E set(int index, E element) {
        // An unmodifiable list refuses the change before it looks at the index.
        int size = size();
        if (!isUnmodifiable(base)) {
            Objects.checkIndex(index, size);
        }
        return base.set(size - index - 1, element);
    }

    @Override
    public void add(int index, E element) {
        int size = size();
        if (!isUnmodifiable(base)) {
            checkInsertIndex(index, size);
        }
        base.add(size - index, element);
    }

    @Override
    public E remove(int index) {
        int size = size();
        if (!isUnmodifiable(base)) {
            Objects.checkIndex(index, size);
        }
        return base.remove(size - index - 1);
    }

    @Override
    public boolean add(E element) {
        base.add(0, element);
        return true;
    }

    // The source is asked once, for its array, before the list changes, and the list gets one
    // insert, and none for nothing, as the JVM does over an unmodifiable wrapper (fixture BulkSelf).
    @Override
    public boolean addAll(Collection<? extends E> c) {
        Object[] added = c.toArray();
        return added.length != 0 && base.addAll(0, turned(added));
    }

    @Override
    public boolean addAll(int index, Collection<? extends E> c) {
        if (isUnmodifiable(base)) {
            throw new UnsupportedOperationException();
        }
        int size = size();
        checkInsertIndex(index, size);
        Object[] added = c.toArray();
        return added.length != 0 && base.addAll(size - index, turned(added));
    }

    // A range of this view is the reversed view of the same elements' range in the base, so two
    // reversals cancel (fixture ListIndexErrors). The List documentation gives a range in the wrong
    // order IndexOutOfBoundsException, as the JVM does here.
    @Override
    public List<E> subList(int fromIndex, int toIndex) {
        int size = size();
        Objects.checkFromToIndex(fromIndex, toIndex, size);
        return base.subList(size - toIndex, size - fromIndex).reversed();
    }

    // The base sorts, with the order turned, so a list that refuses or needs no sort decides that
    // itself (fixtures ListIndexErrors, UnmodifiableListViews).
    @Override
    public void sort(Comparator<? super E> c) {
        base.sort(Collections.reverseOrder(c));
    }

    @Override
    public void addFirst(E element) {
        base.add(base.size(), element);
    }

    @Override
    public void addLast(E element) {
        base.add(0, element);
    }

    @Override
    public boolean containsAll(Collection<?> c) {
        return base.containsAll(c);
    }

    // The list's own array, turned in place.
    @Override
    public Object[] toArray() {
        Object[] elements = base.toArray();
        Collections.reverse(Arrays.asList(elements));
        return elements;
    }

    // The list runs the generator, and what it returns is turned, nulls and all (CollectionCalls).
    @Override
    public <T> T[] toArray(IntFunction<T[]> generator) {
        T[] elements = base.toArray(generator);
        Collections.reverse(Arrays.asList(elements));
        return elements;
    }

    @Override
    // The list is asked for an array of its own, which is turned whole and then copied into a
    // where it fits (JudgeQuestions, "reversed toArray").
    public <T> T[] toArray(T[] a) {
        @SuppressWarnings("unchecked")
        T[] turned = base.toArray((T[]) Arrays.newArray(a.getClass(), 0));
        Collections.reverse(Arrays.asList(turned));
        if (turned.length > a.length) {
            return turned;
        }
        System.arraycopy(turned, 0, a, 0, turned.length);
        if (turned.length < a.length) {
            a[turned.length] = null;
        }
        return a;
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        return base.removeIf(filter);
    }

    @Override
    public void replaceAll(UnaryOperator<E> operator) {
        base.replaceAll(operator);
    }

    @Override
    public Iterator<E> iterator() {
        ListIterator<E> lit = base.listIterator(size());
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return lit.hasPrevious();
            }

            @Override
            public E next() {
                return lit.previous();
            }

            @Override
            public void remove() {
                lit.remove();
            }
        };
    }

    @Override
    public ListIterator<E> listIterator() {
        return new ReversedListIterator<>(this, base.listIterator(base.size()));
    }

    @Override
    public ListIterator<E> listIterator(int idx) {
        int size = size();
        checkInsertIndex(idx, size);
        return new ReversedListIterator<>(this, base.listIterator(size - idx));
    }

    @Override
    public void clear() {
        base.clear();
    }

    @Override
    public boolean contains(Object o) {
        return base.contains(o);
    }

    // The base's search from the other end, turned by its size afterwards (ListCallbackChanges).
    @Override
    public int indexOf(Object o) {
        int found = base.lastIndexOf(o);
        return found < 0 ? -1 : base.size() - found - 1;
    }

    @Override
    public int lastIndexOf(Object o) {
        int found = base.indexOf(o);
        return found < 0 ? -1 : base.size() - found - 1;
    }

    @Override
    public List<E> reversed() {
        return base;
    }

    /** The JVM splits a reversed view in batches even when the list has random access. */
    @Override
    public Spliterator<E> spliterator() {
        return Spliterators.__jrtOver(this, __jrtCharacteristics(), null);
    }

    // Through spliterator(), so a stream over a view of a random access list fails where the
    // JVM's does (fixture ListEndChanges), rather than reading by position, and asks what it asks.
    @Override
    public Stream<E> __jrtStream() {
        return Collection.__jrtStream(this);
    }

    static class RandomAccess<E> extends ReversedList<E> implements java.util.RandomAccess {
        RandomAccess(List<E> base) {
            super(base);
        }
    }

    private static class ReversedListIterator<E> implements ListIterator<E> {
        private final List<E> list;
        private final ListIterator<E> lit;

        private ReversedListIterator(List<E> list, ListIterator<E> lit) {
            this.list = list;
            this.lit = lit;
        }

        @Override
        public boolean hasPrevious() {
            return lit.hasNext();
        }

        @Override
        public E previous() {
            return lit.next();
        }

        @Override
        public int nextIndex() {
            return list.size() - lit.previousIndex() - 1;
        }

        @Override
        public int previousIndex() {
            return list.size() - lit.nextIndex() - 1;
        }

        @Override
        public void set(E e) {
            lit.set(e);
        }

        @Override
        public void add(E e) {
            // The base iterator adds before its cursor, which is after this one's.
            lit.add(e);
            lit.previous();
        }

        @Override
        public boolean hasNext() {
            return lit.hasPrevious();
        }

        @Override
        public E next() {
            return lit.previous();
        }

        @Override
        public void remove() {
            lit.remove();
        }
    }

    // Turns the array round and gives it as a list whose every toArray() is a copy (fixture
    // HandedOverCollections).
    @SuppressWarnings("unchecked")
    private static <E> List<E> turned(Object[] items) {
        Collections.reverse(Arrays.asList(items));
        return (List<E>) Arrays.asList(items);
    }
}
