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
 *  Changed by the brolgac project: renamed from TeaVM's TAbstractList to java.util.AbstractList,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.Objects;

public abstract class AbstractList<E> extends AbstractCollection<E> implements List<E> {
    protected transient int modCount;

    protected AbstractList() {
    }

    @Override
    public abstract E get(int index);

    @Override
    public boolean add(E e) {
        add(size(), e);
        return true;
    }

    @Override
    public Iterator<E> iterator() {
        return new Iterator<>() {
            private int index;
            private int modCount = AbstractList.this.modCount;
            private int removeIndex = -1;
            @Override public boolean hasNext() {
                return index != size();
            }
            @Override public E next() {
                checkConcurrentModification();
                if (index >= size()) {
                    throw new NoSuchElementException();
                }
                removeIndex = index;
                return get(index++);
            }
            @Override public void remove() {
                if (removeIndex < 0) {
                    throw new IllegalStateException();
                }
                checkConcurrentModification();
                AbstractList.this.remove(removeIndex);
                modCount = AbstractList.this.modCount;
                if (removeIndex < index) {
                    --index;
                }
                removeIndex = -1;
            }
            private void checkConcurrentModification() {
                if (modCount != AbstractList.this.modCount) {
                    throw new ConcurrentModificationException();
                }
            }
        };
    }

    @Override
    public boolean addAll(int index, Collection<? extends E> c) {
        checkInsertIndex(index, size());
        if (c.isEmpty()) {
            return false;
        }
        for (Iterator<? extends E> iter = c.iterator(); iter.hasNext();) {
            add(index++, iter.next());
        }
        return true;
    }

    @Override
    public E set(int index, E element) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void add(int index, E element) {
        throw new UnsupportedOperationException();
    }

    @Override
    public E remove(int index) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int indexOf(Object o) {
        int sz = size();
        for (int i = 0; i < sz; ++i) {
            if (o == null ? get(i) == null : o.equals(get(i))) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public int lastIndexOf(Object o) {
        int sz = size();
        for (int i = sz - 1; i >= 0; --i) {
            if (o == null ? get(i) == null : o.equals(get(i))) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public void clear() {
        removeRange(0, size());
    }

    @Override
    public ListIterator<E> listIterator() {
        return listIterator(0);
    }

    @Override
    public ListIterator<E> listIterator(int index) {
        checkInsertIndex(index, size());
        return new TListIteratorImpl(index, modCount);
    }

    // Ends an edit that ran user code. It fails if that code changed the list, and otherwise counts the edit.
    final void endBulkEdit(int expected) {
        if (modCount != expected) {
            throw new ConcurrentModificationException();
        }
        modCount++;
    }

    static void checkInsertIndex(int index, int size) {
        if (index < 0 || index > size) {
            throw positionError(index, size);
        }
    }

    static IndexOutOfBoundsException positionError(int index, int size) {
        return new IndexOutOfBoundsException("Index: " + index + ", Size: " + size);
    }

    static void checkSubListRange(int fromIndex, int toIndex, int size) {
        if (fromIndex < 0 || toIndex > size || fromIndex > toIndex) {
            throw subListError(fromIndex, toIndex, size);
        }
    }

    // An end outside the list is reported before ends in the wrong order, and the lower one first.
    private static RuntimeException subListError(int fromIndex, int toIndex, int size) {
        if (fromIndex >= 0 && toIndex <= size) {
            return new IllegalArgumentException("fromIndex(" + fromIndex + ") > toIndex(" + toIndex + ")");
        }
        return new IndexOutOfBoundsException(fromIndex < 0 ? "fromIndex = " + fromIndex : "toIndex = " + toIndex);
    }

    @Override
    public List<E> subList(int fromIndex, int toIndex) {
        checkSubListRange(fromIndex, toIndex, size());
        if (this instanceof RandomAccess) {
            return new SubAbstractListRandomAccess<>(this, fromIndex, toIndex);
        }
        return new SubAbstractList<>(this, fromIndex, toIndex);

    }

    protected void removeRange(int start, int end) {
        ListIterator<E> iterator = listIterator(start);
        int sz = end - start;
        for (int i = 0; i < sz; i++) {
            iterator.next();
            iterator.remove();
        }
    }

    @Override
    public int hashCode() {
        int hashCode = 1;
        for (Iterator<? extends E> iter = iterator(); iter.hasNext();) {
            E elem = iter.next();
            hashCode = 31 * hashCode + Objects.hashCode(elem);
        }
        return hashCode;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof List)) {
            return false;
        }
        @SuppressWarnings("unchecked")
        List<Object> list = (List<Object>) other;
        if (size() != list.size()) {
            return false;
        }
        for (int i = 0; i < list.size(); ++i) {
            if (!Objects.equals(get(i), list.get(i))) {
                return false;
            }
        }
        return true;
    }

    private class TListIteratorImpl implements ListIterator<E> {
        private int i;
        private int j;
        private int lastModCount;
        public TListIteratorImpl(int i, int lastModCount) {
            this.i = i;
            this.j = -1;
            this.lastModCount = lastModCount;
        }
        @Override public boolean hasNext() {
            return i != size();
        }
        @Override public E next() {
            checkConcurrentModification();
            if (i >= size()) {
                throw new NoSuchElementException();
            }
            j = i;
            return get(i++);
        }
        @Override public void remove() {
            if (j == -1) {
                throw new IllegalStateException();
            }
            checkConcurrentModification();
            AbstractList.this.remove(j);
            if (j < i) {
                --i;
            }
            lastModCount = modCount;
            j = -1;
        }
        @Override public boolean hasPrevious() {
            return i != 0;
        }
        @Override public E previous() {
            checkConcurrentModification();
            var next = i - 1;
            if (next < 0) {
                throw new NoSuchElementException();
            }
            i = next;
            j = next;
            return get(next);
        }
        @Override public int nextIndex() {
            return i;
        }
        @Override public int previousIndex() {
            return i - 1;
        }
        @Override public void set(E e) {
            if (j == -1) {
                throw new IllegalStateException();
            }
            checkConcurrentModification();
            AbstractList.this.set(j, e);
            lastModCount = modCount;
        }
        @Override public void add(E e) {
            checkConcurrentModification();
            AbstractList.this.add(i++, e);
            lastModCount = modCount;
            j = -1;
        }
        private void checkConcurrentModification() {
            if (lastModCount != modCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    private static final class SubAbstractListRandomAccess<E> extends SubAbstractList<E> implements RandomAccess {
        SubAbstractListRandomAccess(AbstractList<E> list, int start, int end) {
            super(list, start, end);
        }
    }

    private static class SubAbstractList<E> extends AbstractList<E> {
        private final AbstractList<E> fullList;

        // fullList where that is a view too, and null otherwise.
        private final SubAbstractList<E> outer;
        private int offset;
        private int size;

        private static final class SubAbstractListIterator<E> implements ListIterator<E> {
            private final SubAbstractList<E> subList;
            private final ListIterator<E> iterator;
            private int start;
            private int end;

            SubAbstractListIterator(ListIterator<E> it, SubAbstractList<E> list, int offset, int length) {
                super();
                iterator = it;
                subList = list;
                start = offset;
                end = start + length;
            }

            @Override
            public void add(E object) {
                iterator.add(object);
                subList.sizeChanged(true);
                end++;
            }

            @Override
            public boolean hasNext() {
                return iterator.nextIndex() < end;
            }

            @Override
            public boolean hasPrevious() {
                return iterator.previousIndex() >= start;
            }

            @Override
            public E next() {
                if (iterator.nextIndex() < end) {
                    return iterator.next();
                }
                throw new NoSuchElementException();
            }

            @Override
            public int nextIndex() {
                return iterator.nextIndex() - start;
            }

            @Override
            public E previous() {
                if (iterator.previousIndex() >= start) {
                    return iterator.previous();
                }
                throw new NoSuchElementException();
            }

            @Override
            public int previousIndex() {
                int previous = iterator.previousIndex();
                if (previous >= start) {
                    return previous - start;
                }
                return -1;
            }

            @Override
            public void remove() {
                iterator.remove();
                subList.sizeChanged(false);
                end--;
            }

            @Override
            public void set(E object) {
                iterator.set(object);
            }
        }

        SubAbstractList(AbstractList<E> list, int start, int end) {
            super();
            fullList = list;
            outer = list instanceof SubAbstractList<E> sub ? sub : null;
            modCount = fullList.modCount;
            offset = start;
            size = end - start;
        }

        // Fails if this list or any list it was taken from no longer matches the list below it.
        void checkModCount() {
            if (modCount != fullList.modCount) {
                throw new ConcurrentModificationException();
            }
            if (outer != null) {
                outer.checkModCount();
            }
        }

        @Override
        public void add(int location, E object) {
            checkInsertIndex(location, size);
            checkModCount();
            fullList.add(offset + location, object);
            sizeChanged(true);
        }

        @Override
        public boolean addAll(int location, Collection<? extends E> collection) {
            checkInsertIndex(location, size);
            int added = collection.size();
            if (added == 0) {
                return false;
            }
            checkModCount();
            fullList.addAll(offset + location, collection);
            size += added;
            modCount = fullList.modCount;
            return true;
        }

        @Override
        public boolean addAll(Collection<? extends E> collection) {
            return addAll(size, collection);
        }

        @Override
        public E get(int location) {
            Objects.checkIndex(location, size);
            checkModCount();
            return fullList.get(offset + location);
        }

        // A view of an ArrayList reads its array, and so checks for a change once after a traversal.
        @Override
        public Spliterator<E> spliterator() {
            AbstractList<E> root = fullList;
            int start = offset;
            while (root instanceof SubAbstractList<E> sub) {
                start += sub.offset;
                root = sub.fullList;
            }
            if (!(root instanceof ArrayList<E> array)) {
                return super.spliterator();
            }
            int from = start;
            return new IndexSpliterator<>(new IndexSpliterator.Source<E>() {
                // The array the traversal began on, so a list that grows under it is read as before.
                private Object[] items;

                @Override
                public int size() {
                    return SubAbstractList.this.size;
                }

                @Override
                public int modCount() {
                    checkModCount();
                    return SubAbstractList.this.modCount;
                }

                @Override
                @SuppressWarnings("unchecked")
                public E get(int index) {
                    if (items == null) {
                        items = array.__jrtArray();
                    }
                    if (from + index >= items.length) {
                        throw new ConcurrentModificationException();
                    }
                    return (E) items[from + index];
                }
            }, __jrtCharacteristics());
        }

        @Override
        public Stream<E> __jrtStream() {
            AbstractList<E> root = fullList;
            while (root instanceof SubAbstractList<E> sub) {
                root = sub.fullList;
            }
            return root instanceof ArrayList
                    ? Stream.__jrtFromTraversal(this, action -> spliterator().forEachRemaining(action))
                    : super.__jrtStream();
        }

        @Override
        public Iterator<E> iterator() {
            return listIterator(0);
        }

        @Override
        public ListIterator<E> listIterator(int location) {
            checkModCount();
            checkInsertIndex(location, size);
            return new SubAbstractListIterator<>(fullList.listIterator(offset + location), this, offset, size);
        }

        @Override
        public E remove(int location) {
            Objects.checkIndex(location, size);
            checkModCount();
            E removed = fullList.remove(offset + location);
            sizeChanged(false);
            return removed;
        }

        @Override
        protected void removeRange(int start, int end) {
            checkModCount();
            fullList.removeRange(offset + start, offset + end);
            size -= end - start;
            modCount = fullList.modCount;
        }

        @Override
        public E set(int location, E object) {
            Objects.checkIndex(location, size);
            checkModCount();
            return fullList.set(offset + location, object);
        }

        @Override
        public int size() {
            checkModCount();
            return size;
        }

        @Override
        public List<E> subList(int fromIndex, int toIndex) {
            // The size field, so that a view which is out of date can still be divided, as on the JVM.
            checkSubListRange(fromIndex, toIndex, size);
            if (this instanceof RandomAccess) {
                return new SubAbstractListRandomAccess<>(this, fromIndex, toIndex);
            }
            return new SubAbstractList<>(this, fromIndex, toIndex);
        }

        void sizeChanged(boolean increment) {
            if (increment) {
                size++;
            } else {
                size--;
            }
            modCount = fullList.modCount;
        }
    }

    // brolgac: a RandomAccess list's spliterator reads by position, so its stream does too,
    // whatever its iterator() gives.
    @Override
    public Stream<E> __jrtStream() {
        if (!(this instanceof RandomAccess)) {
            return super.__jrtStream();
        }
        Positions positions = new Positions();
        return Stream.__jrtFromTraversal(positions, positions);
    }

    /** The list's elements for its stream, read by position, and the whole traversal of them. */
    private final class Positions extends StreamElements<E> implements Consumer<Consumer<E>> {
        // What size() last answered, or -1.
        private int asked = -1;

        Positions() {
            super(AbstractList.this);
        }

        @Override
        public int size() {
            return asked = AbstractList.this.size();
        }

        // Where a traversal ends. The stream may have asked already, and the list is asked once.
        private int end() {
            return asked >= 0 ? asked : size();
        }

        @Override
        public Iterator<E> iterator() {
            return new Iterator<E>() {
                private final int expected = AbstractList.this.modCount;
                private final int count = end();
                private int next;

                @Override
                public boolean hasNext() {
                    return next < count;
                }

                @Override
                public E next() {
                    if (next >= count) {
                        throw new NoSuchElementException();
                    }
                    E element = at(next++);
                    if (AbstractList.this.modCount != expected) {
                        throw new ConcurrentModificationException();
                    }
                    return element;
                }
            };
        }

        @Override
        public void accept(Consumer<E> action) {
            int expected = AbstractList.this.modCount;
            int count = end();

            // A change is reported after the traversal, unless it takes a position away first.
            for (int i = 0; i < count; i++) {
                action.accept(at(i));
            }
            if (AbstractList.this.modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }

        // A position the list had on entry and now refuses means that the list has changed.
        private E at(int index) {
            try {
                return AbstractList.this.get(index);
            } catch (IndexOutOfBoundsException e) {
                throw new ConcurrentModificationException();
            }
        }
    }
}
