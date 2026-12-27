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
 *  Changed by the brolgac project: renamed from TeaVM's TAbstractMap to java.util.AbstractMap,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;

public abstract class AbstractMap<K, V> extends Object implements Map<K, V> {
    public static class SimpleEntry<K, V> implements Map.Entry<K, V>, Serializable {
        private K key;
        private V value;

        public SimpleEntry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public SimpleEntry(Map.Entry<? extends K, ? extends V> entry) {
            this(entry.getKey(), entry.getValue());
        }

        @Override
        public V getValue() {
            return value;
        }

        @Override
        public V setValue(V value) {
            V old = this.value;
            this.value = value;
            return old;
        }

        @Override
        public K getKey() {
            return key;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (obj instanceof Map.Entry) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) obj;
                return (key == null ? entry.getKey() == null : key.equals(entry.getKey()))
                        && (value == null ? entry.getValue() == null : value.equals(entry.getValue()));
            }
            return false;
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(key) ^ Objects.hashCode(value);
        }

        @Override
        public String toString() {
            return getKey() + "=" + getValue();
        }
    }

    public static class SimpleImmutableEntry<K, V> implements Map.Entry<K, V>, Serializable {
        private K key;
        private V value;

        public SimpleImmutableEntry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public SimpleImmutableEntry(Map.Entry<? extends K, ? extends V> entry) {
            this(entry.getKey(), entry.getValue());
        }

        @Override
        public V getValue() {
            return value;
        }

        @Override
        public V setValue(V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public K getKey() {
            return key;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (obj instanceof Map.Entry) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) obj;
                return (key == null ? entry.getKey() == null : key.equals(entry.getKey()))
                        && (value == null ? entry.getValue() == null : value.equals(entry.getValue()));
            }
            return false;
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(key) ^ Objects.hashCode(value);
        }

        @Override
        public String toString() {
            return getKey() + "=" + getValue();
        }
    }

    transient Set<K> cachedKeySet;
    transient Collection<V> cachedValues;

    protected AbstractMap() {
    }

    @Override
    public int size() {
        return entrySet().size();
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public boolean containsValue(Object value) {
        for (Iterator<Map.Entry<K, V>> iter = entrySet().iterator(); iter.hasNext();) {
            V knownValue = iter.next().getValue();
            if (value == null ? knownValue == null : value.equals(knownValue)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean containsKey(Object key) {
        for (Iterator<Map.Entry<K, V>> iter = entrySet().iterator(); iter.hasNext();) {
            K knownKey = iter.next().getKey();
            if (key == null ? knownKey == null : key.equals(knownKey)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public V get(Object key) {
        for (Iterator<Map.Entry<K, V>> iter = entrySet().iterator(); iter.hasNext();) {
            Map.Entry<K, V> entry = iter.next();
            K knownKey = entry.getKey();
            if (key == null ? knownKey == null : key.equals(knownKey)) {
                return entry.getValue();
            }
        }
        return null;
    }

    @Override
    public V put(K key, V value) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void putAll(Map<? extends K, ? extends V> m) {
        for (Iterator<? extends Map.Entry<? extends K, ? extends V>> iter = m.entrySet().iterator();
                iter.hasNext();) {
            Map.Entry<? extends K, ? extends V> entry = iter.next();
            put(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public V remove(Object key) {
        for (Iterator<Map.Entry<K, V>> iter = entrySet().iterator(); iter.hasNext();) {
            Map.Entry<K, V> entry = iter.next();
            K knownKey = entry.getKey();
            if (key == null ? knownKey == null : key.equals(knownKey)) {
                iter.remove();
                return entry.getValue();
            }
        }
        return null;
    }

    @Override
    public abstract Set<Map.Entry<K, V>> entrySet();

    @Override
    public void clear() {
        entrySet().clear();
    }

    /** The set keySet() takes its spliterator and characteristics from, or null for its own. */
    Set<K> __jrtKeySource() {
        return null;
    }

    @Override
    public Set<K> keySet() {
        if (cachedKeySet == null) {
            cachedKeySet = new KeySet();
        }
        return cachedKeySet;
    }

    /** Whether removeIf on the key and value views refuses even a filter that removes nothing. */
    boolean __jrtRefusesRemoveIf() {
        return false;
    }

    /** Whether removing from keySet() looks the key up instead of walking entrySet(). */
    boolean __jrtRemovesByKey() {
        return false;
    }

    /** Like __jrtKeySource, for values(). */
    Collection<V> __jrtValueSource() {
        return null;
    }

    @Override
    public Collection<V> values() {
        if (cachedValues == null) {
            cachedValues = new Values();
        }
        return cachedValues;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof Map)) {
            return false;
        }
        @SuppressWarnings("unchecked")
        Map<Object, Object> other = (Map<Object, Object>) obj;
        if (size() != other.size()) {
            return false;
        }
        try {
            for (var it = entrySet().iterator(); it.hasNext();) {
                Map.Entry<K, V> entry = it.next();
                if (!other.containsKey(entry.getKey())) {
                    return false;
                }
                if (!Objects.equals(entry.getValue(), other.get(entry.getKey()))) {
                    return false;
                }
            }
        } catch (ClassCastException | NullPointerException e) {
            return false;
        }
        return true;
    }

    @Override
    public int hashCode() {
        int result = 0;
        for (Iterator<? extends Map.Entry<K, V>> iter = entrySet().iterator(); iter.hasNext();) {
            Map.Entry<K, V> entry = iter.next();
            result += entry.hashCode();
        }
        return result;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        Iterator<Map.Entry<K, V>> iter = entrySet().iterator();
        if (iter.hasNext()) {
            Map.Entry<K, V> e = iter.next();
            sb.append(e.getKey() == this ? "(this Map)" : e.getKey());
            sb.append('=');
            sb.append(e.getValue() == this ? "(this Map)" : e.getValue());
        }
        while (iter.hasNext()) {
            sb.append(", ");
            Map.Entry<K, V> e = iter.next();
            sb.append(e.getKey() == this ? "(this Map)" : e.getKey());
            sb.append('=');
            sb.append(e.getValue() == this ? "(this Map)" : e.getValue());
        }
        sb.append('}');
        return sb.toString();
    }

    @Override
    protected Object clone() throws CloneNotSupportedException {
        AbstractMap<?, ?> copy = (AbstractMap<?, ?>) super.clone();
        copy.cachedKeySet = null;
        copy.cachedValues = null;
        return copy;
    }

    private class KeySet extends AbstractSet<K> {
        @Override
        public boolean removeIf(java.util.function.Predicate<? super K> filter) {
            if (__jrtRefusesRemoveIf()) {
                throw new UnsupportedOperationException();
            }
            return super.removeIf(filter);
        }

        @Override
        public Spliterator<K> spliterator() {
            Set<K> keys = __jrtKeySource();
            return keys == null ? super.spliterator() : keys.spliterator();
        }

        @Override
        public int __jrtCharacteristics() {
            Set<K> keys = __jrtKeySource();
            return keys == null ? super.__jrtCharacteristics() : keys.__jrtCharacteristics();
        }

        @Override
        public Comparator<? super K> __jrtComparator() {
            Set<K> keys = __jrtKeySource();
            return keys == null ? null : keys.__jrtComparator();
        }

        @Override
        public Iterator<K> iterator() {
            final Iterator<Map.Entry<K, V>> it = entrySet().iterator();
            return new Iterator<>() {
                @Override public boolean hasNext() {
                    return it.hasNext();
                }
                @Override public K next() {
                    return it.next().getKey();
                }
                @Override public void remove() {
                    it.remove();
                }
            };
        }

        @Override
        public int size() {
            return AbstractMap.this.size();
        }

        @Override
        public boolean contains(Object o) {
            return AbstractMap.this.containsKey(o);
        }

        /** A key mapped to null is still present, so presence decides the result, not the old value. */
        @Override
        public boolean remove(Object o) {
            if (!__jrtRemovesByKey()) {
                return super.remove(o);
            }
            if (!containsKey(o)) {
                return false;
            }
            AbstractMap.this.remove(o);
            return true;
        }

        @Override
        public void clear() {
            AbstractMap.this.clear();
        }
    }

    private class Values extends AbstractCollection<V> {
        @Override
        public boolean removeIf(java.util.function.Predicate<? super V> filter) {
            if (__jrtRefusesRemoveIf()) {
                throw new UnsupportedOperationException();
            }
            return super.removeIf(filter);
        }

        @Override
        public Spliterator<V> spliterator() {
            Collection<V> values = __jrtValueSource();
            return values == null ? super.spliterator() : values.spliterator();
        }

        @Override
        public int __jrtCharacteristics() {
            Collection<V> values = __jrtValueSource();
            return values == null ? super.__jrtCharacteristics() : values.__jrtCharacteristics();
        }

        @Override
        public int size() {
            return AbstractMap.this.size();
        }

        @Override
        public boolean contains(Object o) {
            return AbstractMap.this.containsValue(o);
        }

        @Override
        public void clear() {
            AbstractMap.this.clear();
        }

        @Override
        public Iterator<V> iterator() {
            final Iterator<Map.Entry<K, V>> it = entrySet().iterator();
            return new Iterator<>() {
                @Override public boolean hasNext() {
                    return it.hasNext();
                }
                @Override public V next() {
                    return it.next().getValue();
                }
                @Override public void remove() {
                    it.remove();
                }
            };
        }
    }
}
