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
 *  Changed by the brolgac project: renamed from TeaVM's TTreeSet to java.util.TreeSet,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.Objects;

import java.util.stream.Stream;
import java.io.Serializable;

/**
 *
 * @author Alexey Andreev
 * @param <E>
 */
public class TreeSet<E> extends AbstractSet<E> implements NavigableSet<E>, Cloneable, Serializable {
    // brolgac: the backing map's keys, so a subclass's iterator() or size() does not change the stream.
    @Override
    public Stream<E> __jrtStream() {
        return map.navigableKeySet().__jrtStream();
    }

    private static final Object VALUE = new Object();
    private NavigableMap<E, Object> map;

    private TreeSet(NavigableMap<E, Object> map) {
        this.map = map;
    }

    public TreeSet() {
        map = new TreeMap<>();
    }

    public TreeSet(Comparator<? super E> comparator) {
        map = new TreeMap<>(comparator);
    }

    @SuppressWarnings("this-escape")
    public TreeSet(Collection<? extends E> coll) {
        this();
        addAll(coll);
    }

    @SuppressWarnings("this-escape")
    public TreeSet(SortedSet<E> s) {
        this(s.comparator());
        addAll(s);
    }

    @Override
    public boolean contains(Object o) {
        return map.containsKey(o);
    }

    @Override
    public boolean isEmpty() {
        return map.isEmpty();
    }

    @Override
    public int size() {
        return map.size();
    }

    @Override
    public Iterator<E> iterator() {
        return map.navigableKeySet().iterator();
    }

    @Override
    public Spliterator<E> spliterator() {
        return map.navigableKeySet().spliterator();
    }

    @Override
    public int __jrtCharacteristics() {
        return map.navigableKeySet().__jrtCharacteristics();
    }

    /**
     * Returns a new {@code TreeSet} with the same elements and size as this
     * {@code TreeSet}.
     *
     * @return a shallow copy of this {@code TreeSet}.
     * @see java.lang.Cloneable
     */
    @SuppressWarnings("unchecked")
    public Object clone() {
        try {
            TreeSet<E> clone = (TreeSet<E>) super.clone();
            clone.map = new TreeMap<>(map);
            return clone;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }

    @Override
    public void clear() {
        map.clear();
    }

    @Override
    public boolean add(E e) {
        return map.put(e, VALUE) == null;
    }

    // An empty set takes a sorted source of the same ordering as it comes, with no add, as the
    // map's putAll does (fixture TreeMapPutAllSorted).
    @Override
    public boolean addAll(Collection<? extends E> c) {
        if (map instanceof TreeMap<E, Object> tree && tree.isEmpty() && c instanceof SortedSet<?> sorted
                && sorted.size() != 0 && Objects.equals(tree.comparator(), sorted.comparator())) {
            int count = sorted.size();
            tree.fillSorted(c.iterator(), count, VALUE);
            return true;
        }
        return super.addAll(c);
    }

    @Override
    public boolean remove(Object o) {
        return map.remove(o) == VALUE;
    }

    @Override
    public Comparator<? super E> comparator() {
        return map.comparator();
    }

    @Override
    public SortedSet<E> subSet(E fromElement, E toElement) {
        return subSet(fromElement, true, toElement, false);
    }

    @Override
    public SortedSet<E> headSet(E toElement) {
        return headSet(toElement, false);
    }

    @Override
    public SortedSet<E> tailSet(E fromElement) {
        return tailSet(fromElement, true);
    }

    @Override
    public E first() {
        return map.firstKey();
    }

    @Override
    public E last() {
        return map.lastKey();
    }

    @Override
    public E lower(E e) {
        return map.lowerKey(e);
    }

    @Override
    public E floor(E e) {
        return map.floorKey(e);
    }

    @Override
    public E ceiling(E e) {
        return map.ceilingKey(e);
    }

    @Override
    public E higher(E e) {
        return map.higherKey(e);
    }

    @Override
    public E pollFirst() {
        Map.Entry<E, Object> entry = map.pollFirstEntry();
        return entry != null ? entry.getKey() : null;
    }

    @Override
    public E pollLast() {
        Map.Entry<E, Object> entry = map.pollLastEntry();
        return entry != null ? entry.getKey() : null;
    }

    @Override
    public NavigableSet<E> descendingSet() {
        return new TreeSet<>(map.descendingMap());
    }

    @Override
    public Iterator<E> descendingIterator() {
        return map.descendingKeySet().iterator();
    }

    @Override
    public NavigableSet<E> subSet(E fromElement, boolean fromInclusive, E toElement, boolean toInclusive) {
        return new TreeSet<>(map.subMap(fromElement, fromInclusive, toElement, toInclusive));
    }

    @Override
    public NavigableSet<E> headSet(E toElement, boolean inclusive) {
        return new TreeSet<>(map.headMap(toElement, inclusive));
    }

    @Override
    public NavigableSet<E> tailSet(E fromElement, boolean inclusive) {
        return new TreeSet<>(map.tailMap(fromElement, inclusive));
    }
}
