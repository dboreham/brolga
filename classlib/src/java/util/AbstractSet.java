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
 *  Changed by the brolgac project: renamed from TeaVM's TAbstractSet to java.util.AbstractSet,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

public abstract class AbstractSet<E> extends AbstractCollection<E> implements Set<E> {
    protected AbstractSet() {
        super();
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        boolean modified = false;
        // With equal sizes, which the documentation leaves open, the set is walked (RemoveAllNull).
        if (size() <= c.size()) {
            for (Iterator<E> iter = iterator(); iter.hasNext();) {
                E elem = iter.next();
                if (c.contains(elem)) {
                    modified = true;
                    iter.remove();
                }
            }
        } else {
            for (Iterator<?> iter = c.iterator(); iter.hasNext();) {
                if (remove(iter.next())) {
                    modified = true;
                }
            }
        }
        return modified;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Set)) {
            return false;
        }

        Set<?> other = (Set<?>) obj;
        if (size() != other.size()) {
            return false;
        }

        // An element this set cannot take is one it does not hold (CollectionEqualsForeign).
        try {
            return containsAll(other);
        } catch (ClassCastException | NullPointerException e) {
            return false;
        }
    }

    @Override
    public int hashCode() {
        int result = 0;
        for (Iterator<E> iter = iterator(); iter.hasNext();) {
            E e = iter.next();
            if (e != null) {
                result += e.hashCode();
            }
        }
        return result;
    }
}
