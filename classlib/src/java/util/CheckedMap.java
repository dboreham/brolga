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
 *  Changed by the brolgac project: renamed from TeaVM's TCheckedMap to java.util.CheckedMap,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

class CheckedMap<K, V> implements Map<K, V> {
    private Map<K, V> innerMap;
    private Class<K> keyType;
    private Class<V> valueType;

    public CheckedMap(Map<K, V> innerMap, Class<K> keyType, Class<V> valueType) {
        // brolgac: null is refused here, as on the JVM.
        this.innerMap = Objects.requireNonNull(innerMap);
        this.keyType = Objects.requireNonNull(keyType);
        this.valueType = Objects.requireNonNull(valueType);
    }

    @Override
    public int size() {
        return innerMap.size();
    }

    @Override
    public boolean isEmpty() {
        return innerMap.isEmpty();
    }

    @Override
    public boolean containsKey(Object key) {
        return innerMap.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return innerMap.containsValue(value);
    }

    @Override
    public V get(Object key) {
        return innerMap.get(key);
    }

    @Override
    public V put(K key, V value) {
        return innerMap.put(checkKey(key), checkValue(value));
    }

    @Override
    public V remove(Object key) {
        return innerMap.remove(key);
    }

    @Override
    public boolean remove(Object key, Object value) {
        return innerMap.remove(key, value);
    }

    @Override
    public void putAll(Map<? extends K, ? extends V> m) {
        // Every entry of one toArray() is read and checked before the first put (CheckedMapEntries,
        // "putAll asked").
        Object[] entries = m.entrySet().toArray();
        List<K> keys = new ArrayList<>(entries.length);
        List<V> values = new ArrayList<>(entries.length);
        for (Object element : entries) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) element;
            Object key = entry.getKey();
            Object value = entry.getValue();
            keys.add(checkKey(key));
            values.add(checkValue(value));
        }
        for (int i = 0; i < keys.size(); i++) {
            innerMap.put(keys.get(i), values.get(i));
        }
    }

    @Override
    public void clear() {
        innerMap.clear();
    }

    // brolgac: the methods from here to forEach hand the call to the inner map's method of the same
    // name, after the same checks as the JVM, where TeaVM took Map's defaults. replaceAll and the
    // compute methods check the key and the function's result once the function has returned.
    // getOrDefault keeps the default, as the JVM's wrapper does.
    @Override
    public V putIfAbsent(K key, V value) {
        return innerMap.putIfAbsent(checkKey(key), checkValue(value));
    }

    @Override
    public V replace(K key, V value) {
        return innerMap.replace(checkKey(key), checkValue(value));
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        return innerMap.replace(checkKey(key), oldValue, checkValue(newValue));
    }

    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        innerMap.replaceAll(checked(function));
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        return innerMap.merge(checkKey(key), checkValue(value), (a, b) -> checkValue(function.apply(a, b)));
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        return innerMap.compute(key, checked(function));
    }

    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> function) {
        Objects.requireNonNull(function);
        return innerMap.computeIfAbsent(key, k -> {
            V value = function.apply(k);
            checkKey(k);
            return checkValue(value);
        });
    }

    @Override
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        return innerMap.computeIfPresent(key, checked(function));
    }

    private BiFunction<K, V, V> checked(BiFunction<? super K, ? super V, ? extends V> function) {
        return (k, v) -> {
            V value = function.apply(k, v);
            checkKey(k);
            return checkValue(value);
        };
    }

    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        innerMap.forEach(action);
    }

    // brolgac: the key set and the values are the inner map's own, as on the JVM.
    @Override
    public Set<K> keySet() {
        return innerMap.keySet();
    }

    @Override
    public Collection<V> values() {
        return innerMap.values();
    }

    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        return new CheckedEntrySet();
    }

    /** The inner map's entry set, whose entries type-check the values given to setValue. */
    private final class CheckedEntrySet extends AbstractSet<Map.Entry<K, V>> {
        private final Set<Map.Entry<K, V>> inner = innerMap.entrySet();

        // Unlike the other sets' equals, this one lets an element's exception out
        // (CollectionEqualsForeign).
        @Override
        public boolean equals(Object o) {
            return o == this || o instanceof Set<?> other && other.size() == size() && containsAll(other);
        }

        // The view walks itself and asks the argument, which may be a view of the map (BulkSelf).
        @Override
        public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return removeIf(c::contains);
        }

        @Override
        public int size() {
            return inner.size();
        }

        // brolgac: these reach the inner set too, as probed (fixture CheckedForwarding).
        @Override
        public boolean isEmpty() {
            return inner.isEmpty();
        }

        @Override
        public int hashCode() {
            return inner.hashCode();
        }

        @Override
        public String toString() {
            return inner.toString();
        }

        // brolgac: additions are refused whatever is given, an empty collection included. The
        // parameter type of add makes an argument that is no entry a ClassCastException.
        @Override
        public boolean add(Map.Entry<K, V> entry) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean addAll(Collection<? extends Map.Entry<K, V>> c) {
            throw new UnsupportedOperationException();
        }

        // brolgac: contains and remove give the inner set a read-only copy of the argument, so no
        // code of the caller's is handed an entry of the map that it could write to unchecked.
        // Neither asks the map itself: some maps throw for a null that their entry set answers.
        @Override
        public boolean contains(Object o) {
            return o instanceof Map.Entry<?, ?> entry && inner.contains(new AbstractMap.SimpleImmutableEntry<>(entry));
        }

        @Override
        public boolean remove(Object o) {
            return o instanceof Map.Entry<?, ?> entry && inner.remove(new AbstractMap.SimpleImmutableEntry<>(entry));
        }

        @Override
        public void clear() {
            inner.clear();
        }

        @Override
        public Iterator<Map.Entry<K, V>> iterator() {
            Iterator<Map.Entry<K, V>> it = inner.iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return it.hasNext();
                }

                @Override
                public Map.Entry<K, V> next() {
                    return new CheckedEntry(it.next());
                }

                @Override
                public void remove() {
                    it.remove();
                }

                // brolgac: the inner iterator walks, each entry checked (fixture CheckedForwarding).
                @Override
                public void forEachRemaining(Consumer<? super Map.Entry<K, V>> action) {
                    Objects.requireNonNull(action);
                    it.forEachRemaining(entry -> action.accept(new CheckedEntry(entry)));
                }
            };
        }
    }

    private final class CheckedEntry implements Map.Entry<K, V> {
        private final Map.Entry<K, V> entry;

        CheckedEntry(Map.Entry<K, V> entry) {
            this.entry = entry;
        }

        @Override
        public K getKey() {
            return entry.getKey();
        }

        @Override
        public V getValue() {
            return entry.getValue();
        }

        @Override
        public V setValue(V value) {
            return entry.setValue(checkValue(value));
        }

        @Override
        public boolean equals(Object o) {
            return entry.equals(o);
        }

        @Override
        public int hashCode() {
            return entry.hashCode();
        }

        @Override
        public String toString() {
            return entry.toString();
        }
    }

    @Override
    public boolean equals(Object o) {
        return o == this || innerMap.equals(o);
    }

    @Override
    public int hashCode() {
        return innerMap.hashCode();
    }

    @Override
    public String toString() {
        return innerMap.toString();
    }

    private K checkKey(Object key) {
        try {
            return keyType.cast(key);
        } catch (ClassCastException e) {
            throw new ClassCastException("Attempt to insert " + key.getClass()
                    + " key into map with key type " + keyType);
        }
    }

    private V checkValue(Object value) {
        try {
            return valueType.cast(value);
        } catch (ClassCastException e) {
            throw new ClassCastException("Attempt to insert " + value.getClass()
                    + " value into map with value type " + valueType);
        }
    }
}
