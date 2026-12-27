/*
 *  Copyright 2017 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TEnumMap to java.util.EnumMap,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;
import java.util.Arrays;

public class EnumMap<K extends Enum<K>, V> extends AbstractMap<K, V> implements Serializable, Cloneable {
    private Class<K> keyType;
    private Object[] data;
    private boolean[] provided;
    private int size;
    private Set<Entry<K, V>> entrySet;

    public EnumMap(Class<K> keyType) {
        initFromKeyType(keyType);
    }

    public EnumMap(EnumMap<K, V> m) {
        initFromOtherEnumMap(m);
    }

    public EnumMap(Map<K, V> m) {
        if (m instanceof EnumMap) {
            initFromOtherEnumMap((EnumMap<K, V>) m);
        } else {
            if (m.isEmpty()) {
                throw new IllegalArgumentException("Specified map is empty");
            }
            for (Iterator<? extends Map.Entry<K, V>> it = m.entrySet().iterator(); it.hasNext();) {
                Map.Entry<K, V> entry = it.next();
                K key = entry.getKey();
                if (keyType == null) {
                    initFromKeyType(key.getDeclaringClass());
                }
                Class<?> cls = key.getClass();
                if (cls != keyType && cls.getSuperclass() != keyType) {
                    throw new ClassCastException();
                }
                int index = key.ordinal();
                provided[index] = true;
                data[index] = entry.getValue();
            }
            size = m.size();
        }
    }

    private void initFromKeyType(Class<K> keyType) {
        this.keyType = keyType;
        this.data = new Object[GenericEnumSet.getConstants(keyType).length];
        this.provided = new boolean[data.length];
    }

    private void initFromOtherEnumMap(EnumMap<K, V> m) {
        this.keyType = m.keyType;
        this.data = Arrays.copyOf(m.data, m.data.length);
        this.provided = Arrays.copyOf(m.provided, m.provided.length);
        this.size = m.size;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public boolean containsValue(Object value) {
        for (int i = 0; i < data.length; ++i) {
            if (provided[i] && Objects.equals(value, data[i])) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean containsKey(Object key) {
        if (!keyType.isInstance(key)) {
            return false;
        }
        int index = ((Enum<?>) key).ordinal();
        return provided[index];
    }

    @Override
    public V get(Object key) {
        if (!keyType.isInstance(key)) {
            return null;
        }
        int index = ((Enum<?>) key).ordinal();
        @SuppressWarnings("unchecked")
        V value = (V) data[index];
        return value;
    }

    @Override
    public V put(K key, V value) {
        Class<?> cls = key.getClass();
        if (cls != keyType && cls.getSuperclass() != keyType) {
            throw new ClassCastException();
        }
        int index = key.ordinal();
        @SuppressWarnings("unchecked")
        V old = (V) data[index];
        if (!provided[index]) {
            provided[index] = true;
            size++;
        }
        data[index] = value;
        return old;
    }

    @Override
    public V remove(Object key) {
        if (!keyType.isInstance(key)) {
            return null;
        }
        int index = ((Enum<?>) key).ordinal();
        @SuppressWarnings("unchecked")
        V old = (V) data[index];
        if (provided[index]) {
            provided[index] = false;
            data[index] = null;
            size--;
        }
        return old;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void putAll(Map<? extends K, ? extends V> m) {
        if (m instanceof EnumMap) {
            EnumMap<K, V> em = (EnumMap<K, V>) m;
            if (em.isEmpty()) {
                return;
            }
            if (this.keyType != em.keyType) {
                throw new ClassCastException(em.keyType + " != " + keyType);
            }
            for (int i = 0; i < data.length; i++) {
                if (em.provided[i]) {
                    this.data[i] = em.data[i];
                    if (!this.provided[i]) {
                        this.provided[i] = true;
                        size++;
                    }
                }
            }
        } else {
            super.putAll(m);
        }
    }

    @Override
    public void clear() {
        if (size > 0) {
            size = 0;
            Arrays.fill(provided, false);
            Arrays.fill(data, null);
        }
    }

    @SuppressWarnings("unchecked")
    public EnumMap<K, V> clone() {
        try {
            EnumMap<K, V> map = (EnumMap<K, V>) super.clone();
            map.keyType = this.keyType;
            map.provided = this.provided.clone();
            map.data = this.data.clone();
            map.size = this.size;
            map.entrySet = null;

            return map;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        if (entrySet == null) {
            entrySet = new AbstractSet<>() {
                @Override
                public Iterator<Entry<K, V>> iterator() {
                    return new Iterator<>() {
                        int index;
                        int removeIndex = -1;

                        {
                            find();
                        }

                        @Override
                        public boolean hasNext() {
                            return index < data.length;
                        }

                        @Override
                        public Entry<K, V> next() {
                            if (index >= data.length) {
                                throw new NoSuchElementException();
                            }
                            removeIndex = index;
                            EntryImpl result = new EntryImpl(index++);
                            find();
                            return result;
                        }

                        private void find() {
                            while (index < provided.length && !provided[index]) {
                                index++;
                            }
                        }

                        @Override
                        public void remove() {
                            if (removeIndex < 0) {
                                throw new IllegalStateException();
                            }
                            if (provided[removeIndex]) {
                                data[removeIndex] = null;
                                provided[removeIndex] = false;
                                size--;
                            }
                            removeIndex = -1;
                        }
                    };
                }

                @Override
                public int size() {
                    return size;
                }

                @Override
                public boolean contains(Object o) {
                    return slotOf(o) >= 0;
                }

                @Override
                public boolean remove(Object o) {
                    int index = slotOf(o);
                    if (index < 0) {
                        return false;
                    }
                    provided[index] = false;
                    data[index] = null;
                    size--;
                    return true;
                }

                // Where the mapping o names is held, or -1. It reads o's key and value once each
                // before looking, since either read may change the map.
                private int slotOf(Object o) {
                    if (!(o instanceof Map.Entry<?, ?> entry)) {
                        return -1;
                    }
                    Object key = entry.getKey();
                    Object value = entry.getValue();
                    if (!keyType.isInstance(key)) {
                        return -1;
                    }
                    int index = ((Enum<?>) key).ordinal();
                    boolean held = provided[index]
                            && (value == null ? data[index] == null : value.equals(data[index]));
                    return held ? index : -1;
                }

                @Override
                public void clear() {
                    EnumMap.this.clear();
                }

                class EntryImpl implements Entry<K, V> {
                    int index;

                    EntryImpl(int index) {
                        this.index = index;
                    }

                    @SuppressWarnings("unchecked")
                    private K key() {
                        return (K) GenericEnumSet.getConstants(keyType)[index];
                    }

                    @SuppressWarnings("unchecked")
                    private V value() {
                        return (V) data[index];
                    }

                    @Override
                    public K getKey() {
                        if (!provided[index]) {
                            throw new IllegalStateException();
                        }
                        return key();
                    }

                    @Override
                    public V getValue() {
                        if (!provided[index]) {
                            throw new IllegalStateException();
                        }
                        return value();
                    }

                    @Override
                    public V setValue(V value) {
                        if (!provided[index]) {
                            throw new IllegalStateException();
                        }
                        @SuppressWarnings("unchecked")
                        V old = (V) data[index];
                        data[index] = value;
                        return old;
                    }

                    @Override
                    public boolean equals(Object obj) {
                        if (this == obj) {
                            return true;
                        }
                        if (obj instanceof Map.Entry) {
                            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) obj;
                            return Objects.equals(key(), entry.getKey()) && Objects.equals(value(), entry.getValue());
                        }
                        return false;
                    }

                    @Override
                    public int hashCode() {
                        return Objects.hashCode(key()) ^ Objects.hashCode(value());
                    }

                    @Override
                    public String toString() {
                        return key() + "=" + value();
                    }
                }
            };
        }
        return entrySet;
    }

    @Override
    public Collection<V> values() {
        if (cachedValues == null) {
            cachedValues = new AbstractCollection<>() {
                @Override
                public int size() {
                    return size;
                }

                @Override
                public boolean contains(Object o) {
                    return containsValue(o);
                }

                @Override
                public boolean remove(Object o) {
                    for (int i = 0; i < data.length; i++) {
                        if (provided[i] && Objects.equals(o, data[i])) {
                            data[i] = null;
                            provided[i] = false;
                            size--;
                            return true;
                        }
                    }
                    return false;
                }

                @Override
                public void clear() {
                    EnumMap.this.clear();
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
            };
        }
        return cachedValues;
    }

    @Override
    boolean __jrtRemovesByKey() {
        return true;
    }
}
