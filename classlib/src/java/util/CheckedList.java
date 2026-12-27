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
 *  Changed by the brolgac project: renamed from TeaVM's TCheckedList to java.util.CheckedList,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.UnaryOperator;
class CheckedList<E> extends CheckedCollection<E> implements List<E> {
    private List<E> innerList;

    public CheckedList(List<E> innerList, Class<E> type) {
        super(innerList, type);
        this.innerList = innerList;
    }

    static <E> CheckedList<E> of(List<E> list, Class<E> type) {
        return list instanceof RandomAccess ? new RandomAccessList<>(list, type) : new CheckedList<>(list, type);
    }

    private static final class RandomAccessList<E> extends CheckedList<E> implements RandomAccess {
        RandomAccessList(List<E> list, Class<E> type) {
            super(list, type);
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    public boolean addAll(int index, Collection<? extends E> c) {
        // brolgac: the argument is asked as on the JVM, with an Object[] for its E[] (fixture CollectionsCheckedQueues).
        Object[] items = c.toArray(new Object[0]);
        for (int i = 0; i < items.length; ++i) {
            items[i] = check(type, items[i]);
        }
        return innerList.addAll(index, Arrays.asList((E[]) items));
    }

    // brolgac: both reach the inner list; each replacement is checked before it is stored.
    @Override
    public void replaceAll(UnaryOperator<E> operator) {
        Objects.requireNonNull(operator);
        innerList.replaceAll(element -> check(type, operator.apply(element)));
    }

    @Override
    public void sort(Comparator<? super E> comparator) {
        innerList.sort(comparator);
    }

    @Override
    public E get(int index) {
        return innerList.get(index);
    }

    @Override
    public E set(int index, E element) {
        return innerList.set(index, check(type, element));
    }

    @Override
    public void add(int index, E element) {
        innerList.add(index, check(type, element));
    }

    @Override
    public E remove(int index) {
        return innerList.remove(index);
    }

    @Override
    public int indexOf(Object o) {
        return innerList.indexOf(o);
    }

    @Override
    public int lastIndexOf(Object o) {
        return innerList.lastIndexOf(o);
    }

    @Override
    public ListIterator<E> listIterator() {
        return new CheckedListIterator<>(innerList.listIterator(), type);
    }

    @Override
    public ListIterator<E> listIterator(int index) {
        return new CheckedListIterator<>(innerList.listIterator(index), type);
    }

    @Override
    public List<E> subList(int fromIndex, int toIndex) {
        return of(innerList.subList(fromIndex, toIndex), type);
    }

    @Override
    public boolean equals(Object o) {
        return o == this || innerList.equals(o);
    }

    @Override
    public int hashCode() {
        return innerList.hashCode();
    }
}
