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

    // Whether what a cursor throws past an end keeps what get() threw, for iterator() or a list
    // iterator. JVM probes settle it for each list (fixture CollectionCalls).
    boolean __jrtKeepsCause(boolean listIterator) {
        return true;
    }

    private NoSuchElementException pastEnd(IndexOutOfBoundsException e, boolean listIterator) {
        return __jrtKeepsCause(listIterator) ? new NoSuchElementException(e) : new NoSuchElementException();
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
                try {
                    E element = get(index);
                    removeIndex = index++;
                    return element;
                } catch (IndexOutOfBoundsException e) {
                    checkConcurrentModification();
                    throw pastEnd(e, false);
                }
            }
            @Override public void remove() {
                // By probe, these two refuse before they look for a current element.
                if (AbstractList.this instanceof Arrays.ArrayAsList) {
                    throw new UnsupportedOperationException();
                }
                refuseCursorChange();
                if (removeIndex < 0) {
                    throw new IllegalStateException();
                }
                checkConcurrentModification();
                try {
                    AbstractList.this.remove(removeIndex);
                } catch (IndexOutOfBoundsException refused) {
                    throw new ConcurrentModificationException();
                }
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

    // An iterator of a list of List.of or toList refuses a change in any state (fixture
    // UnmodifiableListViews).
    private void refuseCursorChange() {
        if (this instanceof TemplateCollections.AbstractUnmodifiableList) {
            throw new UnsupportedOperationException();
        }
    }

    @Override
    public boolean addAll(int index, Collection<? extends E> c) {
        checkPosition(index);
        boolean changed = false;
        for (E element : c) {
            add(index++, element);
            changed = true;
        }
        return changed;
    }

    // The message asks for the size again (CollectionCalls).
    private void checkPosition(int index) {
        if (index < 0 || index > size()) {
            throw positionError(index, size());
        }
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

    // A walk of the list iterator, as the documentation says, so a callback that changes the list
    // is reported (fixture ListCallbackChanges).
    @Override
    public int indexOf(Object o) {
        ListIterator<E> walk = listIterator();
        while (walk.hasNext()) {
            E element = walk.next();
            if (o == null ? element == null : o.equals(element)) {
                return walk.previousIndex();
            }
        }
        return -1;
    }

    @Override
    public int lastIndexOf(Object o) {
        ListIterator<E> walk = listIterator(size());
        while (walk.hasPrevious()) {
            E element = walk.previous();
            if (o == null ? element == null : o.equals(element)) {
                return walk.nextIndex();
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
        checkPosition(index);
        return new TListIteratorImpl(index, modCount);
    }

    // Ends an edit that ran user code. It fails if that code changed the list, and otherwise counts the edit.
    final void endBulkEdit(int expected) {
        if (modCount != expected) {
            throw new ConcurrentModificationException();
        }
        modCount++;
    }

    /** Whether {@code list} is one that refuses every change, or a view of one. */
    static boolean isUnmodifiable(List<?> list) {
        while (true) {
            if (list instanceof SubAbstractList<?> view) {
                list = view.fullList;
            } else if (list instanceof ReversedList<?> view) {
                list = view.base;
            } else {
                return list instanceof TemplateCollections.AbstractUnmodifiableList<?>;
            }
        }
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

    // Both lists are walked in step and neither is asked for its size. A list is equal to itself
    // without a call, and an element is asked about itself, as JVM probes show (fixture
    // ListCallbackChanges).
    @Override
    public boolean equals(Object other) {
        if (other == this) {
            return true;
        }
        if (!(other instanceof List<?> list)) {
            return false;
        }
        ListIterator<E> mine = listIterator();
        ListIterator<?> theirs = list.listIterator();
        while (mine.hasNext() && theirs.hasNext()) {
            E element = mine.next();
            Object matching = theirs.next();
            if (element == null ? matching != null : !element.equals(matching)) {
                return false;
            }
        }
        return !mine.hasNext() && !theirs.hasNext();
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
            try {
                E element = get(i);
                j = i++;
                return element;
            } catch (IndexOutOfBoundsException e) {
                checkConcurrentModification();
                throw pastEnd(e, true);
            }
        }
        @Override public void remove() {
            refuseCursorChange();
            if (j == -1) {
                throw new IllegalStateException();
            }
            checkConcurrentModification();
            try {
                AbstractList.this.remove(j);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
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
            try {
                var next = i - 1;
                E element = get(next);
                i = next;
                j = next;
                return element;
            } catch (IndexOutOfBoundsException e) {
                checkConcurrentModification();
                throw pastEnd(e, true);
            }
        }
        @Override public int nextIndex() {
            return i;
        }
        @Override public int previousIndex() {
            return i - 1;
        }
        @Override public void set(E e) {
            refuseCursorChange();
            if (j == -1) {
                throw new IllegalStateException();
            }
            checkConcurrentModification();
            try {
                AbstractList.this.set(j, e);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
            lastModCount = modCount;
        }
        @Override public void add(E e) {
            checkConcurrentModification();
            try {
                AbstractList.this.add(i, e);
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
            i++;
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
            private final int start;

            SubAbstractListIterator(ListIterator<E> it, SubAbstractList<E> list, int offset) {
                super();
                iterator = it;
                subList = list;
                start = offset;
            }

            @Override
            public void add(E object) {
                iterator.add(object);
                subList.sizeChanged(true);
            }

            // The view's size now: a removal before the last element ends the loop, and an addition
            // at it makes next() fail, as on the JVM (fixture ListEndChanges).
            @Override
            public boolean hasNext() {
                return iterator.nextIndex() - start < subList.size;
            }

            @Override
            public boolean hasPrevious() {
                return iterator.previousIndex() >= start;
            }

            @Override
            public E next() {
                if (hasNext()) {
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

        // A view of an unmodifiable list refuses a change before it looks at the arguments.
        private void refuseIfUnmodifiable() {
            if (isUnmodifiable(fullList)) {
                throw new UnsupportedOperationException();
            }
        }

        // By probe, an empty view of an unmodifiable list refuses these (fixture ListIndexErrors).
        @Override
        public E removeFirst() {
            refuseIfViewOfUnmodifiable();
            return super.removeFirst();
        }

        @Override
        public E removeLast() {
            refuseIfViewOfUnmodifiable();
            return super.removeLast();
        }

        private void refuseIfViewOfUnmodifiable() {
            AbstractList<E> root = fullList;
            while (root instanceof SubAbstractList<E> view) {
                root = view.fullList;
            }
            if (root instanceof TemplateCollections.AbstractUnmodifiableList) {
                throw new UnsupportedOperationException();
            }
        }

        @Override
        public void add(int location, E object) {
            refuseIfUnmodifiable();
            checkInsertIndex(location, size);
            checkModCount();
            fullList.add(offset + location, object);
            sizeChanged(true);
        }

        @Override
        public boolean addAll(int location, Collection<? extends E> collection) {
            refuseIfUnmodifiable();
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

        @Override
        public Iterator<E> iterator() {
            return listIterator(0);
        }

        @Override
        public ListIterator<E> listIterator(int location) {
            checkModCount();
            checkInsertIndex(location, size);
            return new SubAbstractListIterator<>(fullList.listIterator(offset + location), this, offset);
        }

        @Override
        public E remove(int location) {
            refuseIfUnmodifiable();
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
            refuseIfUnmodifiable();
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
            } catch (IndexOutOfBoundsException refused) {
                throw new ConcurrentModificationException();
            }
        }
    }
}
