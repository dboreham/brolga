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
 *  Changed by the brolgac project: renamed from TeaVM's TSetFromMap to java.util.SetFromMap,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 *
 * @author Alexey Andreev
 * @param <E>
 */
class SetFromMap<E> extends AbstractSet<E> {
    private Map<E, Boolean> map;

    SetFromMap(Map<E, Boolean> map) {
        this.map = map;
    }

    @Override
    public int size() {
        return map.size();
    }

    @Override
    public boolean isEmpty() {
        return map.isEmpty();
    }

    @Override
    public boolean contains(Object o) {
        return map.containsKey(o);
    }

    @Override
    public boolean add(E e) {
        return map.put(e, Boolean.TRUE) == null;
    }

    @Override
    public boolean remove(Object o) {
        return map.remove(o) != null;
    }

    // Each method is one call of the map or of its key set, as `Collections.newSetFromMap` says, so
    // the key set's own idea of equality and hash code holds here too.
    @Override
    public boolean containsAll(Collection<?> c) {
        return map.keySet().containsAll(c);
    }

    @Override
    public boolean equals(Object o) {
        return o == this || map.keySet().equals(o);
    }

    @Override
    public int hashCode() {
        return map.keySet().hashCode();
    }

    @Override
    public String toString() {
        return map.keySet().toString();
    }

    @Override
    public Object[] toArray() {
        return map.keySet().toArray();
    }

    @Override
    public <T> T[] toArray(T[] a) {
        return map.keySet().toArray(a);
    }

    @Override
    public void forEach(Consumer<? super E> action) {
        map.keySet().forEach(action);
    }

    @Override
    public boolean removeIf(Predicate<? super E> filter) {
        return map.keySet().removeIf(filter);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        return map.keySet().removeAll(c);
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        return map.keySet().retainAll(c);
    }

    @Override
    public void clear() {
        map.clear();
    }

    @Override
    public Iterator<E> iterator() {
        return map.keySet().iterator();
    }

    @Override
    public Stream<E> stream() {
        return map.keySet().stream();
    }

    @Override
    public Stream<E> parallelStream() {
        return map.keySet().parallelStream();
    }

    @Override
    public Spliterator<E> spliterator() {
        return map.keySet().spliterator();
    }

    @Override
    public int __jrtCharacteristics() {
        return map.keySet().__jrtCharacteristics();
    }

    @Override
    public Comparator<? super E> __jrtComparator() {
        return map.keySet().__jrtComparator();
    }

    static class SequencedSetFromMap<E> extends SetFromMap<E> implements SequencedSet<E> {
        SequencedSetFromMap(SequencedMap<E, Boolean> map) {
            super(map);
        }

        private SequencedMap<E, Boolean> map() {
            return (SequencedMap<E, Boolean>) super.map;
        }

        @Override
        public SequencedSet<E> reversed() {
            return new SequencedSetFromMap<>(map().reversed());
        }

        @Override
        public void addFirst(E e) {
            map().putFirst(e, Boolean.TRUE);
        }

        @Override
        public void addLast(E e) {
            map().putLast(e, Boolean.TRUE);
        }

        @Override
        public E getFirst() {
            return present(map().firstEntry()).getKey();
        }

        @Override
        public E getLast() {
            return present(map().lastEntry()).getKey();
        }

        @Override
        public E removeFirst() {
            return present(map().pollFirstEntry()).getKey();
        }

        @Override
        public E removeLast() {
            return present(map().pollLastEntry()).getKey();
        }
    }

    private static <T> T present(T entry) {
        if (entry == null) {
            throw new NoSuchElementException();
        }
        return entry;
    }
}
