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
 *  Changed by the brolgac project: renamed from TeaVM's TCheckedCollection to java.util.CheckedCollection,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.IntFunction;
import java.util.function.Consumer;
import java.util.stream.Stream;
class CheckedCollection<E> implements Collection<E> {
    Collection<E> innerCollection;
    Class<E> type;

    public CheckedCollection(Collection<E> innerCollection, Class<E> type) {
        // brolgac: null is refused, forEach and toArray(IntFunction) reach the inner collection,
        // and messages name the argument, all as probed (fixture CheckedForwarding).
        this.innerCollection = Objects.requireNonNull(innerCollection, "c");
        this.type = Objects.requireNonNull(type, "type");
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        innerCollection.forEach(action);
    }

    @Override
    public <T> T[] toArray(IntFunction<T[]> generator) {
        return innerCollection.toArray(generator);
    }

    @Override
    public Iterator<E> iterator() {
        return new Elements<>(innerCollection.iterator());
    }

    // brolgac: the inner iterator may be a ListIterator, whose add and set check nothing, so it is
    // never handed out (fixture CheckedIterators).
    static final class Elements<E> implements Iterator<E> {
        private final Iterator<E> inner;

        Elements(Iterator<E> inner) {
            this.inner = inner;
        }

        @Override
        public boolean hasNext() {
            return inner.hasNext();
        }

        @Override
        public E next() {
            return inner.next();
        }

        @Override
        public void remove() {
            inner.remove();
        }

        @Override
        public void forEachRemaining(Consumer<? super E> action) {
            inner.forEachRemaining(action);
        }
    }

    @Override
    public Spliterator<E> spliterator() {
        return innerCollection.spliterator();
    }

    @Override
    public Stream<E> stream() {
        return innerCollection.stream();
    }

    @Override
    public Stream<E> parallelStream() {
        return innerCollection.parallelStream();
    }

    @Override
    public int __jrtCharacteristics() {
        return innerCollection.__jrtCharacteristics();
    }

    @Override
    public Comparator<? super E> __jrtComparator() {
        return innerCollection.__jrtComparator();
    }

    @Override
    public int size() {
        return innerCollection.size();
    }

    @Override
    public boolean isEmpty() {
        return innerCollection.isEmpty();
    }

    @Override
    public boolean contains(Object o) {
        return innerCollection.contains(o);
    }

    @Override
    public Object[] toArray() {
        return innerCollection.toArray();
    }

    @Override
    public <T> T[] toArray(T[] a) {
        return innerCollection.toArray(a);
    }

    @Override
    public boolean add(E e) {
        return innerCollection.add(check(type, e));
    }

    @Override
    public boolean remove(Object o) {
        return innerCollection.remove(o);
    }

    @Override
    public boolean containsAll(Collection<?> c) {
        return innerCollection.containsAll(c);
    }

    @SuppressWarnings("unchecked")
    @Override
    public boolean addAll(Collection<? extends E> c) {
        // brolgac: the argument is asked as on the JVM, with an Object[] for its E[] (fixture CollectionsCheckedQueues).
        Object[] items = c.toArray(new Object[0]);
        for (int i = 0; i < items.length; ++i) {
            items[i] = check(type, items[i]);
        }
        return innerCollection.addAll(Arrays.asList((E[]) items));
    }

    // The collection removes in its own way, which may not use its iterator (fixture BulkSelf).
    @Override
    public boolean removeIf(java.util.function.Predicate<? super E> filter) {
        return innerCollection.removeIf(filter);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        return innerCollection.removeAll(c);
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        return innerCollection.retainAll(c);
    }

    @Override
    public void clear() {
        innerCollection.clear();
    }

    @Override
    public String toString() {
        return innerCollection.toString();
    }

    /** Returns {@code o}, or throws the JDK's exception when it is not an instance of {@code type}. */
    static <T> T check(Class<T> type, Object o) {
        try {
            return type.cast(o);
        } catch (ClassCastException e) {
            throw new ClassCastException("Attempt to insert " + o.getClass()
                    + " element into collection with element type " + type);
        }
    }
}
