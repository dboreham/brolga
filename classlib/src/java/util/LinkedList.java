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
 *  Changed by the brolgac project: renamed from TeaVM's TLinkedList to java.util.LinkedList,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

public class LinkedList<E> extends AbstractSequentialList<E> implements List<E>, Deque<E>, Cloneable, Serializable {
    static class Entry<E> {
        E item;
        Entry<E> next;
        Entry<E> previous;

        /** Forgets the element and both neighbours, and returns the one that came next. */
        Entry<E> empty() {
            Entry<E> follower = next;
            item = null;
            next = null;
            previous = null;
            return follower;
        }
    }
    private Entry<E> firstEntry;
    private Entry<E> lastEntry;
    private int size;

    public LinkedList() {
    }

    // Through addAll(), which a subclass may override (fixture CollectionConstructorCalls).
    @SuppressWarnings("this-escape")
    public LinkedList(Collection<? extends E> coll) {
        addAll(coll);
    }

    @Override
    public int size() {
        return size;
    }

    // The searches follow the links and report no change: an emptied or removed last entry ends
    // the walk (fixture ListCallbackChanges).
    @Override
    public int indexOf(Object o) {
        int index = 0;
        for (Entry<E> entry = firstEntry; entry != null; entry = entry.next, index++) {
            if (o == null ? entry.item == null : o.equals(entry.item)) {
                return index;
            }
        }
        return -1;
    }

    @Override
    public int lastIndexOf(Object o) {
        int index = size;
        for (Entry<E> entry = lastEntry; entry != null; entry = entry.previous) {
            index--;
            if (o == null ? entry.item == null : o.equals(entry.item)) {
                return index;
            }
        }
        return -1;
    }

    @Override
    public boolean contains(Object o) {
        return indexOf(o) >= 0;
    }

    @Override
    public void clear() {
        Entry<E> entry = firstEntry;
        firstEntry = null;
        lastEntry = null;
        size = 0;
        modCount++;
        // Empties each entry. The collector does not need that, but a stream that has read one
        // link ahead does: it hands over null and ends there, as on the JVM.
        while (entry != null) {
            entry = entry.empty();
        }
    }

    @Override
    public Spliterator<E> spliterator() {
        return Spliterators.__jrtCountingDown(this, __jrtCharacteristics(), Walk::new);
    }

    /**
     * Walks at most the size the list had at the start, reading each link before handing over its
     * element, and checks for modification only when asked. That is what the JVM's spliterator
     * visits.
     */
    private final class Walk implements Spliterators.CheckedAfterwards<E> {
        private final int expected = modCount;
        private Entry<E> next = firstEntry;
        private int left = size;

        @Override
        public int size() {
            return LinkedList.this.size;
        }

        @Override
        public boolean hasNext() {
            return left > 0 && next != null;
        }

        @Override
        public E next() {
            Entry<E> entry = next;
            next = entry.next;
            left--;
            return entry.item;
        }

        @Override
        public void check() {
            if (modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }
    }

    // brolgac: a class's own stream() lets the compiler call the hook directly where nothing
    // overrides it.
    @Override
    public Stream<E> stream() {
        return __jrtStream();
    }

    /** The walk the spliterator takes, without allocating one. */
    @Override
    public Stream<E> __jrtStream() {
        Fields fields = new Fields();
        return Stream.__jrtFromTraversal(fields, fields);
    }

    /** The list's elements for its stream, and the whole traversal of them. */
    private final class Fields extends StreamElements<E> implements Consumer<Consumer<E>> {
        Fields() {
            super(LinkedList.this);
        }

        @Override
        public int size() {
            return LinkedList.this.size;
        }

        // Read one element at a time, the stream visits at most the size it started with and fails
        // after reading an element of a changed list (fixture ListEndChanges).
        @Override
        public Iterator<E> iterator() {
            Walk walk = new Walk();
            return new Iterator<E>() {
                @Override
                public boolean hasNext() {
                    return walk.hasNext();
                }

                @Override
                public E next() {
                    if (!walk.hasNext()) {
                        throw new NoSuchElementException();
                    }
                    E element = walk.next();
                    walk.check();
                    return element;
                }
            };
        }

        @Override
        public void accept(Consumer<E> action) {
            int expected = modCount;
            Entry<E> next = firstEntry;
            for (int left = LinkedList.this.size; left > 0 && next != null; left--) {
                Entry<E> entry = next;
                next = entry.next;
                action.accept(entry.item);
            }
            if (modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }
    }

    @Override
    public E get(int index) {
        checkExistingIndex(index);
        return super.get(index);
    }

    @Override
    public E set(int index, E element) {
        checkExistingIndex(index);
        return super.set(index, element);
    }

    @Override
    public void add(int index, E element) {
        checkInsertIndex(index, size);
        super.add(index, element);
    }

    @Override
    public E remove(int index) {
        checkExistingIndex(index);
        return super.remove(index);
    }

    @Override
    public boolean addAll(Collection<? extends E> c) {
        return addAll(size, c);
    }

    // The source is asked once, for its array, before the list changes, so it may be this list or
    // a view of it, and no add method is called (fixture AddAllItself).
    @Override
    @SuppressWarnings("unchecked")
    public boolean addAll(int index, Collection<? extends E> c) {
        checkInsertIndex(index, size);
        Object[] added = c.toArray();
        if (added.length == 0) {
            return false;
        }
        Entry<E> after = null;
        if (index < size) {
            after = firstEntry;
            for (int i = 0; i < index; i++) {
                after = after.next;
            }
        }
        Entry<E> before = after == null ? lastEntry : after.previous;
        for (Object item : added) {
            Entry<E> entry = new Entry<>();
            entry.item = (E) item;
            entry.previous = before;
            if (before == null) {
                firstEntry = entry;
            } else {
                before.next = entry;
            }
            before = entry;
        }
        before.next = after;
        if (after == null) {
            lastEntry = before;
        } else {
            after.previous = before;
        }
        size += added.length;
        modCount++;
        return true;
    }

    private void checkExistingIndex(int index) {
        if (index < 0 || index >= size) {
            throw positionError(index, size);
        }
    }

    @Override
    public ListIterator<E> listIterator(int index) {
        checkInsertIndex(index, size);
        if (index <= size / 2) {
            Entry<E> next = firstEntry;
            for (int i = 0; i < index; ++i) {
                next = next.next;
            }
            return new SequentialListIterator(next, next != null ? next.previous : null, index);
        } else {
            Entry<E> prev = lastEntry;
            for (int i = index; i < size; ++i) {
                prev = prev.previous;
            }
            return new SequentialListIterator(prev != null ? prev.next : null, prev, index);
        }
    }

    @Override
    public boolean offer(E e) {
        return add(e);
    }

    @Override
    public E remove() {
        return removeFirst();
    }

    @Override
    public E poll() {
        if (firstEntry == null) {
            return null;
        }
        return removeEntry(firstEntry);
    }

    @Override
    public E element() {
        return getFirst();
    }

    @Override
    public E peek() {
        return firstEntry != null ? firstEntry.item : null;
    }

    @Override
    public void addFirst(E e) {
        Entry<E> entry = new Entry<>();
        entry.item = e;
        entry.next = firstEntry;
        if (firstEntry != null) {
            firstEntry.previous = entry;
        } else {
            lastEntry = entry;
        }
        firstEntry = entry;
        ++modCount;
        ++size;
    }

    // add(e) and addLast(e) are separate to a subclass: on the JVM neither calls the other, nor
    // anything else that it may override.
    @Override
    public boolean add(E e) {
        append(e);
        return true;
    }

    @Override
    public void addLast(E e) {
        append(e);
    }

    private void append(E e) {
        Entry<E> entry = new Entry<>();
        entry.item = e;
        entry.previous = lastEntry;
        if (lastEntry != null) {
            lastEntry.next = entry;
        } else {
            firstEntry = entry;
        }
        lastEntry = entry;
        ++modCount;
        ++size;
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
        if (firstEntry == null) {
            throw new NoSuchElementException();
        }
        return removeEntry(firstEntry);
    }

    @Override
    public E removeLast() {
        if (lastEntry == null) {
            throw new NoSuchElementException();
        }
        return removeEntry(lastEntry);
    }

    @Override
    public E pollFirst() {
        return firstEntry == null ? null : removeEntry(firstEntry);
    }

    @Override
    public E pollLast() {
        if (lastEntry == null) {
            return null;
        }
        return removeEntry(lastEntry);
    }

    @Override
    public E getFirst() {
        if (firstEntry == null) {
            throw new NoSuchElementException();
        }
        return firstEntry.item;
    }

    @Override
    public E getLast() {
        if (lastEntry == null) {
            throw new NoSuchElementException();
        }
        return lastEntry.item;
    }

    @Override
    public E peekFirst() {
        return firstEntry != null ? firstEntry.item : null;
    }

    @Override
    public E peekLast() {
        return lastEntry != null ? lastEntry.item : null;
    }

    @Override
    public boolean remove(Object o) {
        Entry<E> entry = firstEntry;
        while (entry != null) {
            if (o == null ? entry.item == null : o.equals(entry.item)) {
                removeMatched(entry);
                return true;
            }
            entry = entry.next;
        }
        return false;
    }

    // Through remove(Object), which a subclass may override, as on the JVM.
    @Override
    public boolean removeFirstOccurrence(Object o) {
        return remove(o);
    }

    @Override
    public boolean removeLastOccurrence(Object o) {
        Entry<E> entry = lastEntry;
        while (entry != null) {
            if (o == null ? entry.item == null : o.equals(entry.item)) {
                removeMatched(entry);
                return true;
            }
            entry = entry.previous;
        }
        return false;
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
    public Iterator<E> descendingIterator() {
        return new DescendingIterator();
    }

    @Override
    public LinkedList<E> reversed() {
        return new ReversedLinkedList<>(this);
    }

    // Removes the entry that equals() matched, unless that call already has: a removed entry has no
    // predecessor and is not the first.
    private void removeMatched(Entry<E> entry) {
        if (entry.previous != null || entry == firstEntry) {
            removeEntry(entry);
        }
    }

    /** Unlinks the entry and clears it, so a traversal holding it stops there, as on the JVM. Returns its element. */
    private E removeEntry(Entry<E> entry) {
        E item = entry.item;
        if (entry.previous != null) {
            entry.previous.next = entry.next;
        } else {
            firstEntry = entry.next;
        }
        if (entry.next != null) {
            entry.next.previous = entry.previous;
        } else {
            lastEntry = entry.previous;
        }
        entry.empty();
        --size;
        ++modCount;
        return item;
    }

    private class SequentialListIterator implements ListIterator<E> {
        private Entry<E> nextEntry;
        private Entry<E> prevEntry;
        private Entry<E> currentEntry;
        private int index;
        private int version = modCount;

        public SequentialListIterator(Entry<E> nextEntry, Entry<E> prevEntry, int index) {
            this.nextEntry = nextEntry;
            this.prevEntry = prevEntry;
            this.index = index;
        }

        // The position against the size now: after a removal before the last element the loop ends,
        // and after an addition at it next() fails, as the JVM's does (fixture ListEndChanges).
        @Override
        public boolean hasNext() {
            return index < size;
        }

        // By probe, a change at the last element is reported too (fixture ListEndChanges).
        @Override
        public void forEachRemaining(Consumer<? super E> action) {
            Objects.requireNonNull(action);
            while (hasNext()) {
                action.accept(next());
            }
            checkConcurrentModification();
        }

        @Override
        public E next() {
            checkConcurrentModification();
            if (nextEntry == null) {
                throw new NoSuchElementException();
            }
            E result = nextEntry.item;
            currentEntry = nextEntry;
            prevEntry = nextEntry;
            nextEntry = nextEntry.next;
            ++index;
            return result;
        }

        // By probe, a change is reported before a missing current element (fixture ListCursorEdges).
        @Override
        public void remove() {
            checkConcurrentModification();
            if (currentEntry == null) {
                throw new IllegalStateException();
            }
            Entry<E> before = currentEntry.previous;
            Entry<E> after = currentEntry.next;
            removeEntry(currentEntry);
            if (currentEntry == prevEntry) {
                prevEntry = before;
                --index;
            } else {
                nextEntry = after;
            }
            version = modCount;
            currentEntry = null;
        }

        @Override
        public boolean hasPrevious() {
            return prevEntry != null;
        }

        @Override
        public E previous() {
            checkConcurrentModification();
            if (prevEntry == null) {
                throw new NoSuchElementException();
            }
            currentEntry = prevEntry;
            E result = prevEntry.item;
            nextEntry = prevEntry;
            prevEntry = prevEntry.previous;
            --index;
            return result;
        }

        @Override
        public int nextIndex() {
            return index;
        }

        @Override
        public int previousIndex() {
            return index - 1;
        }

        @Override
        public void set(E e) {
            if (currentEntry == null) {
                throw new IllegalStateException();
            }
            checkConcurrentModification();
            currentEntry.item = e;
        }

        @Override
        public void add(E e) {
            checkConcurrentModification();
            Entry<E> newEntry = new Entry<>();
            newEntry.item = e;
            newEntry.previous = prevEntry;
            newEntry.next = nextEntry;
            if (prevEntry != null) {
                prevEntry.next = newEntry;
            } else {
                firstEntry = newEntry;
            }
            if (nextEntry != null) {
                nextEntry.previous = newEntry;
            } else {
                lastEntry = newEntry;
            }
            prevEntry = newEntry;
            ++index;
            ++size;
            ++modCount;
            version = modCount;
            currentEntry = null;
        }

        private void checkConcurrentModification() {
            if (version != modCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    private class DescendingIterator implements Iterator<E> {
        private Entry<E> prevEntry = lastEntry;
        private Entry<E> currentEntry;
        private int version = modCount;

        @Override
        public boolean hasNext() {
            return prevEntry != null;
        }

        @Override
        public E next() {
            if (version != modCount) {
                throw new ConcurrentModificationException();
            }
            if (prevEntry == null) {
                throw new NoSuchElementException();
            }
            currentEntry = prevEntry;
            prevEntry = prevEntry.previous;
            return currentEntry.item;
        }

        @Override
        public void remove() {
            if (version != modCount) {
                throw new ConcurrentModificationException();
            }
            if (currentEntry == null) {
                throw new IllegalStateException();
            }
            removeEntry(currentEntry);
            version = modCount;
            currentEntry = null;
        }
    }

    @Override
    public Object clone() {
        if (getClass() == LinkedList.class) {
            // Nothing here can be overridden, so the nodes are copied without a call on the copy.
            LinkedList<E> copy = new LinkedList<>();
            for (Entry<E> entry = firstEntry; entry != null; entry = entry.next) {
                copy.append(entry.item);
            }
            return copy;
        }
        // A reversed view holds no entries of its own, so its clone is another view of the same
        // list, as on the JVM.
        LinkedList<E> copy = emptyCopy();
        copy.addFrom(firstEntry);
        return copy;
    }

    // A copy of this object, with its class and its fields, that holds no entries. It lets go of the
    // source's entries, leaving them as they are.
    @SuppressWarnings("unchecked")
    private LinkedList<E> emptyCopy() {
        try {
            LinkedList<E> copy = (LinkedList<E>) super.clone();
            copy.firstEntry = null;
            copy.lastEntry = null;
            copy.size = 0;
            copy.modCount = 0;
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    // Adds the source's elements through add(), which a subclass may override. Each link is read
    // once add() has returned, so the walk goes on through what that call left of the source.
    private void addFrom(Entry<E> first) {
        for (Entry<E> entry = first; entry != null; entry = entry.next) {
            add(entry.item);
        }
    }

    private static class ReversedLinkedList<E> extends LinkedList<E> {
        private final LinkedList<E> list;
        private final ReversedList<E> reversed;

        private ReversedLinkedList(LinkedList<E> list) {
            this.list = list;
            this.reversed = new ReversedList<>(list);
        }

        @Override
        public String toString() {
            return reversed.toString();
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            return reversed.retainAll(c);
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            return reversed.removeAll(c);
        }

        @Override
        public boolean containsAll(Collection<?> c) {
            return reversed.containsAll(c);
        }

        @Override
        public boolean isEmpty() {
            return list.isEmpty();
        }

        @Override
        public Stream<E> stream() {
            return reversed.stream();
        }

        @Override
        public Spliterator<E> spliterator() {
            return Spliterators.__jrtCountingDown(this, __jrtCharacteristics());
        }

        @Override
        public boolean removeIf(Predicate<? super E> filter) {
            return list.removeIf(filter);
        }

        @Override
        public <T> T[] toArray(IntFunction<T[]> generator) {
            return reversed.toArray(generator);
        }

        @Override
        public void forEach(Consumer<? super E> action) {
            reversed.forEach(action);
        }

        @Override
        public Iterator<E> iterator() {
            return reversed.iterator();
        }

        @Override
        public int hashCode() {
            return reversed.hashCode();
        }

        @Override
        public boolean equals(Object o) {
            return reversed.equals(o);
        }

        @Override
        public List<E> subList(int fromIndex, int toIndex) {
            return reversed.subList(fromIndex, toIndex);
        }

        @Override
        public ListIterator<E> listIterator() {
            return reversed.listIterator();
        }

        @Override
        public void sort(Comparator<? super E> c) {
            reversed.sort(c);
        }

        @Override
        public void replaceAll(UnaryOperator<E> operator) {
            list.replaceAll(operator);
        }

        @Override
        public LinkedList<E> reversed() {
            return list;
        }

        @Override
        public <T> T[] toArray(T[] a) {
            return reversed.toArray(a);
        }

        @Override
        public Object[] toArray() {
            return reversed.toArray();
        }

        @Override
        public Iterator<E> descendingIterator() {
            return list.iterator();
        }

        @Override
        public ListIterator<E> listIterator(int index) {
            return reversed.listIterator(index);
        }

        @Override
        public boolean removeLastOccurrence(Object o) {
            return list.removeFirstOccurrence(o);
        }

        @Override
        public boolean removeFirstOccurrence(Object o) {
            return list.removeLastOccurrence(o);
        }

        @Override
        public E pop() {
            return list.removeLast();
        }

        @Override
        public void push(E e) {
            list.addLast(e);
        }

        @Override
        public E pollLast() {
            return list.pollFirst();
        }

        @Override
        public E pollFirst() {
            return list.pollLast();
        }

        @Override
        public E peekLast() {
            return list.peekFirst();
        }

        @Override
        public E peekFirst() {
            return list.peekLast();
        }

        @Override
        public boolean offerLast(E e) {
            return list.offerFirst(e);
        }

        @Override
        public boolean offerFirst(E e) {
            return list.offerLast(e);
        }

        @Override
        public boolean offer(E e) {
            return list.offerFirst(e);
        }

        @Override
        public E remove() {
            return list.removeLast();
        }

        @Override
        public E poll() {
            return list.pollLast();
        }

        @Override
        public E element() {
            if (list.lastEntry == null) {
                throw new NoSuchElementException();
            }
            return list.lastEntry.item;
        }

        @Override
        public E peek() {
            return list.lastEntry != null ? list.lastEntry.item : null;
        }

        @Override
        public int lastIndexOf(Object o) {
            return reversedIndex(list.indexOf(o));
        }

        @Override
        public int indexOf(Object o) {
            return reversedIndex(list.lastIndexOf(o));
        }

        private int reversedIndex(int index) {
            return index < 0 ? -1 : list.size() - index - 1;
        }

        @Override
        public E remove(int index) {
            return reversed.remove(index);
        }

        @Override
        public void add(int index, E element) {
            reversed.add(index, element);
        }

        @Override
        public E set(int index, E element) {
            return reversed.set(index, element);
        }

        @Override
        public E get(int index) {
            return reversed.get(index);
        }

        @Override
        public void clear() {
            list.clear();
        }

        @Override
        public boolean addAll(int index, Collection<? extends E> c) {
            return reversed.addAll(index, c);
        }

        @Override
        public boolean addAll(Collection<? extends E> c) {
            return reversed.addAll(c);
        }

        @Override
        public boolean remove(Object o) {
            return reversed.remove(o);
        }

        @Override
        public boolean add(E e) {
            return reversed.add(e);
        }

        @Override
        public int size() {
            return list.size();
        }

        @Override
        public boolean contains(Object o) {
            return list.contains(o);
        }

        @Override
        public void addLast(E e) {
            list.addFirst(e);
        }

        @Override
        public void addFirst(E e) {
            list.addLast(e);
        }

        @Override
        public E removeLast() {
            return list.removeFirst();
        }

        @Override
        public E removeFirst() {
            return list.removeLast();
        }

        @Override
        public E getLast() {
            return list.getFirst();
        }

        @Override
        public E getFirst() {
            return list.getLast();
        }
    }
}
