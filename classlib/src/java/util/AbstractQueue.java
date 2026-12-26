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
 *  Changed by the brolgac project: renamed from TeaVM's TAbstractQueue to java.util.AbstractQueue,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;


/**
 *
 * @author Alexey Andreev
 * @param <E>
 */
public abstract class AbstractQueue<E> extends AbstractCollection<E> implements Queue<E> {
    protected AbstractQueue() {
    }

    @Override
    public boolean add(E e) {
        if (offer(e)) {
            return true;
        }
        throw new IllegalStateException();
    }

    // brolgac: remove, element and clear go by what one poll or peek returns, as documented, and
    // do not ask isEmpty first: the queue may change between the two calls.
    @Override
    public E remove() {
        E e = poll();
        if (e == null) {
            throw new NoSuchElementException();
        }
        return e;
    }

    @Override
    public E element() {
        E e = peek();
        if (e == null) {
            throw new NoSuchElementException();
        }
        return e;
    }

    @Override
    public void clear() {
        while (poll() != null) {
            // Each poll removes one.
        }
    }

    @Override
    public boolean addAll(Collection<? extends E> c) {
        // brolgac: documented; a queue added to itself would never come to its end.
        if (c == this) {
            throw new IllegalArgumentException();
        }
        boolean oneAdded = false;
        for (Iterator<? extends E> iter = c.iterator(); iter.hasNext();) {
            oneAdded |= add(iter.next());
        }
        return oneAdded;
    }
}
