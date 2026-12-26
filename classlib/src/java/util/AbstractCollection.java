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
 *  Changed by the brolgac project: renamed from TeaVM's TAbstractCollection to java.util.AbstractCollection,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;


public abstract class AbstractCollection<E> extends Object implements Collection<E> {
    protected AbstractCollection() {
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public boolean contains(Object o) {
        for (Iterator<E> iter = iterator(); iter.hasNext();) {
            E e = iter.next();
            if (o == null ? e == null : o.equals(e)) {
                return true;
            }
        }
        return false;
    }

    /** size() only sizes the first array; the result holds exactly the elements the iterator returns. */
    @Override
    public Object[] toArray() {
        Object[] items = new Object[size()];
        Iterator<E> rest = iterator();
        int count = 0;
        while (count < items.length && rest.hasNext()) {
            items[count++] = rest.next();
        }
        // With the array full, a JVM asks whether there is more before it reads on.
        if (count == items.length && rest.hasNext()) {
            while (rest.hasNext()) {
                if (count == items.length) {
                    items = Arrays.copyOf(items, grownLength(count));
                }
                items[count++] = rest.next();
            }
        }
        return count == items.length ? items : Arrays.copyOf(items, count);
    }

    /**
     * Fills the given array when size() says the elements fit, otherwise a new one. More elements
     * than fit go on into a larger array; fewer that fit the given array end up there. The given
     * array has null after the last element when it has room.
     */
    @Override
    @SuppressWarnings("unchecked")
    public <T> T[] toArray(T[] a) {
        T[] result = a.length >= size() ? a : (T[]) Arrays.newArray(a.getClass(), size());
        int count = 0;
        for (Iterator<E> iter = iterator(); iter.hasNext();) {
            if (count == result.length) {
                result = Arrays.copyOf(result, grownLength(count));
            }
            result[count++] = (T) iter.next();
        }
        if (result != a && count > a.length) {
            return count == result.length ? result : Arrays.copyOf(result, count);
        }
        if (result != a) {
            System.arraycopy(result, 0, a, 0, count);
        }
        if (count < a.length) {
            a[count] = null;
        }
        return a;
    }

    private static int grownLength(int length) {
        return (int) Math.min(length + (length >> 1) + 1L, Integer.MAX_VALUE - 8);
    }

    @Override
    public boolean add(E e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean remove(Object o) {
        for (Iterator<E> iter = iterator(); iter.hasNext();) {
            E e = iter.next();
            if (o == null ? e == null : o.equals(e)) {
                iter.remove();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean containsAll(Collection<?> c) {
        for (Iterator<?> iter = c.iterator(); iter.hasNext();) {
            if (!contains(iter.next())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean addAll(Collection<? extends E> c) {
        boolean changed = false;
        for (Iterator<? extends E> iter = c.iterator(); iter.hasNext();) {
            if (add(iter.next())) {
                changed = true;
            }
        }
        return changed;
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        Objects.requireNonNull(c);
        boolean changed = false;
        for (Iterator<E> iter = iterator(); iter.hasNext();) {
            E e = iter.next();
            if (c.contains(e)) {
                iter.remove();
                changed = true;
            }
        }
        return changed;
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        Objects.requireNonNull(c);
        boolean changed = false;
        for (Iterator<E> iter = iterator(); iter.hasNext();) {
            E e = iter.next();
            if (!c.contains(e)) {
                iter.remove();
                changed = true;
            }
        }
        return changed;
    }

    @Override
    public void clear() {
        for (Iterator<E> iter = iterator(); iter.hasNext();) {
            iter.next();
            iter.remove();
        }
    }

    @Override
    public String toString() {
        return describe(this);
    }

    /** The text {@link #toString()} gives for any collection. */
    static String describe(Collection<?> collection) {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        Iterator<?> iter = collection.iterator();
        if (iter.hasNext()) {
            Object e = iter.next();
            sb.append(e == collection ? "(this Collection)" : e);
        }
        while (iter.hasNext()) {
            Object e = iter.next();
            sb.append(", ").append(e == collection ? "(this Collection)" : e);
        }
        sb.append(']');
        return sb.toString();
    }
}
