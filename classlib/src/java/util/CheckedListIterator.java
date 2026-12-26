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
 *  Changed by the brolgac project: renamed from TeaVM's TCheckedListIterator to java.util.CheckedListIterator,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Consumer;

class CheckedListIterator<E> implements ListIterator<E> {
    private ListIterator<E> innerIterator;
    private Class<E> type;

    CheckedListIterator(ListIterator<E> innerIterator, Class<E> type) {
        this.innerIterator = innerIterator;
        this.type = type;
    }

    @Override
    public boolean hasNext() {
        return innerIterator.hasNext();
    }

    @Override
    public E next() {
        return innerIterator.next();
    }

    @Override
    public void remove() {
        innerIterator.remove();
    }

    // brolgac: the inner iterator's own (fixture CheckedIterators).
    @Override
    public void forEachRemaining(Consumer<? super E> action) {
        innerIterator.forEachRemaining(action);
    }

    @Override
    public boolean hasPrevious() {
        return innerIterator.hasPrevious();
    }

    @Override
    public E previous() {
        return innerIterator.previous();
    }

    @Override
    public int nextIndex() {
        return innerIterator.nextIndex();
    }

    @Override
    public int previousIndex() {
        return innerIterator.previousIndex();
    }

    @Override
    public void set(E e) {
        innerIterator.set(CheckedCollection.check(type, e));
    }

    @Override
    public void add(E e) {
        innerIterator.add(CheckedCollection.check(type, e));
    }
}
