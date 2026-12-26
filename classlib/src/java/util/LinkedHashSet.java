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
 *  Changed by the brolgac project: renamed from TeaVM's TLinkedHashSet to java.util.LinkedHashSet,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;
import java.util.stream.Stream;

public class LinkedHashSet<E> extends HashSet<E> implements SequencedSet<E>, Cloneable, Serializable {
    public LinkedHashSet() {
        super(new LinkedHashMap<>());
    }

    public LinkedHashSet(int capacity) {
        super(new LinkedHashMap<>(capacity));
    }

    public LinkedHashSet(int capacity, float loadFactor) {
        super(new LinkedHashMap<>(capacity, loadFactor));
    }

    @SuppressWarnings("this-escape")
    public LinkedHashSet(Collection<? extends E> collection) {
        super(new LinkedHashMap<>(Math.max(HashMap.capacity(collection.size()), 16)));
        addAll(collection);
    }

    private LinkedHashMap<E, HashSet<E>> map() {
        return (LinkedHashMap<E, HashSet<E>>) backingMap;
    }

    @Override
    public void addFirst(E e) {
        map().putFirst(e, this);
    }

    @Override
    public void addLast(E e) {
        map().putLast(e, this);
    }

    @Override
    public E getFirst() {
        return map().sequencedKeySet().getFirst();
    }

    @Override
    public E getLast() {
        return map().sequencedKeySet().getLast();
    }

    @Override
    public E removeFirst() {
        return map().sequencedKeySet().removeFirst();
    }

    @Override
    public E removeLast() {
        return map().sequencedKeySet().removeLast();
    }

    @Override
    public SequencedSet<E> reversed() {
        return new ReversedLinkedHashSet<>(this);
    }

    static class ReversedLinkedHashSet<E> extends AbstractSet<E> implements SequencedSet<E> {
        private final LinkedHashSet<E> base;

        ReversedLinkedHashSet(LinkedHashSet<E> base) {
            this.base = base;
        }

        @Override
        public int size() {
            return base.size();
        }

        @Override
        public Iterator<E> iterator() {
            return base.map().sequencedKeySet().reversed().iterator();
        }

        @Override
        public boolean add(E e) {
            return base.add(e);
        }

        @Override
        public void addFirst(E e) {
            base.addLast(e);
        }

        @Override
        public void addLast(E e) {
            base.addFirst(e);
        }

        @Override
        public E getFirst() {
            return base.getLast();
        }

        @Override
        public E getLast() {
            return base.getFirst();
        }

        @Override
        public E removeFirst() {
            return base.removeLast();
        }

        @Override
        public E removeLast() {
            return base.removeFirst();
        }

        @Override
        public SequencedSet<E> reversed() {
            return base;
        }
    }

    // brolgac: a class's own stream() lets the compiler call the hook directly where nothing
    // overrides it.
    @Override
    public Stream<E> stream() {
        return __jrtStream();
    }

    @Override
    public Spliterator<E> spliterator() {
        return Spliterators.__jrtOver(this, __jrtCharacteristics(), null);
    }

    /** The JVM streams a linked set through its iterator, which throws at the next element after a change. */
    @Override
    public Stream<E> __jrtStream() {
        return Stream.__jrtFromCollection(this);
    }

    public static <T> LinkedHashSet<T> newLinkedHashSet(int size) {
        if (size < 0) {
            throw new IllegalArgumentException("Negative number of elements: " + size);
        }
        return new LinkedHashSet<>(HashMap.capacity(size));
    }
}
