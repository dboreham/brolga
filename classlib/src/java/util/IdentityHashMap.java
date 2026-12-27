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
 *  Changed by the brolgac project: renamed from TeaVM's TIdentityHashMap to java.util.IdentityHashMap,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
/*
 *  Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  See the NOTICE file distributed with
 *  this work for additional information regarding copyright ownership.
 *  The ASF licenses this file to You under the Apache License, Version 2.0
 *  (the "License"); you may not use this file except in compliance with
 *  the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package java.util;

import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.io.Serializable;

public class IdentityHashMap<K, V> extends AbstractMap<K, V> implements Map<K, V>, Serializable, Cloneable {
    transient int elementCount;
    transient HashEntry<K, V>[] elementData;
    transient int modCount;
    private static final int DEFAULT_SIZE = 16;
    final float loadFactor;
    int threshold;

    static class HashEntry<K, V> extends MapEntry<K, V> {
        final int origKeyHash;

        HashEntry<K, V> next;

        HashEntry(K theKey, int hash) {
            super(theKey, null);
            this.origKeyHash = hash;
        }

        HashEntry(K theKey, V theValue) {
            super(theKey, theValue);
            origKeyHash = theKey == null ? 0 : computeHashCode(theKey);
        }

        // brolgac: an entry compares and hashes by identity, as the map does.
        @Override
        public boolean equals(Object o) {
            return o == this || o instanceof Map.Entry<?, ?> other && key == other.getKey() && value == other.getValue();
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(key) ^ System.identityHashCode(value);
        }

        @Override
        @SuppressWarnings("unchecked")
        public Object clone() {
            HashEntry<K, V> entry = (HashEntry<K, V>) super.clone();
            if (next != null) {
                entry.next = (HashEntry<K, V>) next.clone();
            }
            return entry;
        }
    }

    private static class AbstractMapIterator<K, V>  {
        private int position;
        int expectedModCount;
        HashEntry<K, V> futureEntry;
        HashEntry<K, V> currentEntry;
        HashEntry<K, V> prevEntry;

        final IdentityHashMap<K, V> associatedMap;

        AbstractMapIterator(IdentityHashMap<K, V> hm) {
            associatedMap = hm;
            expectedModCount = hm.modCount;
            futureEntry = null;
        }

        public boolean hasNext() {
            if (futureEntry != null) {
                return true;
            }
            while (position < associatedMap.elementData.length) {
                if (associatedMap.elementData[position] == null) {
                    position++;
                } else {
                    return true;
                }
            }
            return false;
        }

        final void checkConcurrentMod() throws ConcurrentModificationException {
            if (expectedModCount != associatedMap.modCount) {
                throw new ConcurrentModificationException();
            }
        }

        final void makeNext() {
            checkConcurrentMod();
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            if (futureEntry == null) {
                currentEntry = associatedMap.elementData[position++];
                futureEntry = currentEntry.next;
                prevEntry = null;
            } else {
                if (currentEntry != null) {
                    prevEntry = currentEntry;
                }
                currentEntry = futureEntry;
                futureEntry = futureEntry.next;
            }
        }

        public final void remove() {
            checkConcurrentMod();
            if (currentEntry == null) {
                throw new IllegalStateException();
            }
            if (prevEntry == null) {
                int index = currentEntry.origKeyHash & (associatedMap.elementData.length - 1);
                associatedMap.elementData[index] = associatedMap.elementData[index].next;
            } else {
                prevEntry.next = currentEntry.next;
            }
            currentEntry = null;
            expectedModCount++;
            associatedMap.modCount++;
            associatedMap.elementCount--;

        }
    }


    private static class EntryIterator<K, V> extends AbstractMapIterator<K, V>
            implements Iterator<Entry<K, V>> {
        EntryIterator(IdentityHashMap<K, V> map) {
            super(map);
        }

        @Override
        public Entry<K, V> next() {
            makeNext();
            return currentEntry;
        }
    }

    private static class KeyIterator<K, V> extends AbstractMapIterator<K, V> implements Iterator<K> {
        KeyIterator(IdentityHashMap<K, V> map) {
            super(map);
        }

        @Override
        public K next() {
            makeNext();
            return currentEntry.key;
        }
    }

    private static class ValueIterator<K, V> extends AbstractMapIterator<K, V> implements Iterator<V> {
        ValueIterator(IdentityHashMap<K, V> map) {
            super(map);
        }

        @Override
        public V next() {
            makeNext();
            return currentEntry.value;
        }
    }

    static class HashMapEntrySet<K, V> extends AbstractSet<Entry<K, V>> {
        private final IdentityHashMap<K, V> associatedMap;

        public HashMapEntrySet(IdentityHashMap<K, V> hm) {
            associatedMap = hm;
        }

        // The entry and key sets walk themselves whatever the sizes (RemoveAllNull, IdentityViews).
        @Override
        public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            return removeIf(c::contains);
        }

        IdentityHashMap<K, V> hashMap() {
            return associatedMap;
        }

        @Override
        public int __jrtCharacteristics() {
            return Spliterator.DISTINCT | Spliterator.SIZED;
        }

        @Override
        public int size() {
            return associatedMap.elementCount;
        }

        @Override
        public void clear() {
            associatedMap.clear();
        }

        @Override
        public boolean remove(Object object) {
            if (object instanceof Map.Entry) {
                Entry<?, ?> oEntry = (Entry<?, ?>) object;
                // brolgac: the key and the value are asked before the look-up, also for a key the
                // map lacks, as tests/fixtures/MapUserCalls.java shows of the JVM.
                Object key = oEntry.getKey();
                Object value = oEntry.getValue();
                // brolgac: the static type picks removeEntry(HashEntry) over removeEntry(Object key).
                HashEntry<K, V> entry = associatedMap.getEntry(key);
                if (entry != null && areSameValues(entry.getValue(), value)) {
                    associatedMap.removeEntry(entry);
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean contains(Object object) {
            if (object instanceof Map.Entry) {
                Entry<?, ?> oEntry = (Entry<?, ?>) object;
                // brolgac: as in remove.
                Object key = oEntry.getKey();
                Object value = oEntry.getValue();
                Entry<K, V> entry = associatedMap.getEntry(key);
                return entry != null && areSameValues(entry.getValue(), value);
            }
            return false;
        }

        @Override
        public Iterator<Entry<K, V>> iterator() {
            return new EntryIterator<>(associatedMap);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    HashEntry<K, V>[] newElementArray(int s) {
        return new HashEntry[s];
    }

    public IdentityHashMap() {
        this(DEFAULT_SIZE);
    }

    public IdentityHashMap(int capacity) {
        this(capacity, 0.75f);  // default load factor of 0.75
    }

    private static int calculateCapacity(int x) {
        if (x >= 1 << 30) {
            return 1 << 30;
        }
        if (x == 0) {
            return 16;
        }
        x = x - 1;
        x |= x >> 1;
        x |= x >> 2;
        x |= x >> 4;
        x |= x >> 8;
        x |= x >> 16;
        return x + 1;
    }

    /**
     * Constructs a new {@code HashMap} instance with the specified capacity and
     * load factor.
     *
     * @param capacity
     *            the initial capacity of this hash map.
     * @param loadFactor
     *            the initial load factor.
     * @throws IllegalArgumentException
     *                when the capacity is less than zero or the load factor is
     *                less or equal to zero.
     */
    @SuppressWarnings("this-escape")
    private IdentityHashMap(int capacity, float loadFactor) {
        if (capacity >= 0 && loadFactor > 0) {
            capacity = calculateCapacity(capacity);
            elementCount = 0;
            elementData = newElementArray(capacity);
            this.loadFactor = loadFactor;
            computeThreshold();
        } else {
            throw new IllegalArgumentException();
        }
    }

    @SuppressWarnings("this-escape")
    public IdentityHashMap(Map<? extends K, ? extends V> map) {
        this(calculateCapacity(map.size()));
        // Through putAll(), which a subclass may override (fixture CollectionConstructorCalls).
        putAll(map);
    }

    @Override
    public void clear() {
        if (elementCount > 0) {
            elementCount = 0;
            Arrays.fill(elementData, null);
            modCount++;
        }
    }

    @SuppressWarnings("unchecked")
    public Object clone() {
        try {
            IdentityHashMap<K, V> map = (IdentityHashMap<K, V>) super.clone();
            // The table is copied with no call a subclass can override (fixture CloneCalls).
            map.elementData = newElementArray(elementData.length);
            for (int i = 0; i < elementData.length; i++) {
                if (elementData[i] != null) {
                    map.elementData[i] = (HashEntry<K, V>) elementData[i].clone();
                }
            }
            map.modCount = 0;

            return map;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }

    private void computeThreshold() {
        threshold = (int) (elementData.length * loadFactor);
    }

    @Override
    public boolean containsKey(Object key) {
        HashEntry<K, V> m = getEntry(key);
        return m != null;
    }

    @Override
    public boolean containsValue(Object value) {
        if (value != null) {
            for (int i = 0; i < elementData.length; i++) {
                HashEntry<K, V> entry = elementData[i];
                while (entry != null) {
                    if (areSameValues(value, entry.value)) {
                        return true;
                    }
                    entry = entry.next;
                }
            }
        } else {
            for (int i = 0; i < elementData.length; i++) {
                HashEntry<K, V> entry = elementData[i];
                while (entry != null) {
                    if (entry.value == null) {
                        return true;
                    }
                    entry = entry.next;
                }
            }
        }
        return false;
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        return new HashMapEntrySet<>(this);
    }

    @Override
    public V get(Object key) {
        HashEntry<K, V> m = getEntry(key);
        if (m != null) {
            return m.value;
        }
        return null;
    }

    final HashEntry<K, V> getEntry(Object key) {
        HashEntry<K, V> m;
        if (key == null) {
            m = findNullKeyEntry();
        } else {
            int hash = computeHashCode(key);
            int index = hash & (elementData.length - 1);
            m = findNonNullKeyEntry(key, index, hash);
        }
        return m;
    }

    final HashEntry<K, V> findNonNullKeyEntry(Object key, int index, int keyHash) {
        HashEntry<K, V> m = elementData[index];
        while (m != null
                && (m.origKeyHash != keyHash || !areSameKeys(key, m.key))) {
            m = m.next;
        }
        return m;
    }

    final HashEntry<K, V> findNullKeyEntry() {
        HashEntry<K, V> m = elementData[0];
        while (m != null && m.key != null) {
            m = m.next;
        }
        return m;
    }

    @Override
    public boolean isEmpty() {
        return elementCount == 0;
    }

    @Override
    public Set<K> keySet() {
        if (cachedKeySet == null) {
            cachedKeySet = new AbstractSet<K>() {
                @Override
                public int __jrtCharacteristics() {
                    return Spliterator.DISTINCT | Spliterator.SIZED;
                }

                @Override public boolean removeAll(Collection<?> c) {
                    Objects.requireNonNull(c);
                    return removeIf(c::contains);
                }
                @Override public boolean contains(Object object) {
                    return containsKey(object);
                }
                @Override public int size() {
                    return IdentityHashMap.this.size();
                }
                @Override public void clear() {
                    IdentityHashMap.this.clear();
                }
                @Override public boolean remove(Object key) {
                    HashEntry<K, V> entry = IdentityHashMap.this.removeEntry(key);
                    return entry != null;
                }
                @Override public Iterator<K> iterator() {
                    return new KeyIterator<>(IdentityHashMap.this);
                }
                // The sum of the identity hash codes, as the documentation of this class says.
                @Override public int hashCode() {
                    int sum = 0;
                    for (K key : this) {
                        sum += System.identityHashCode(key);
                    }
                    return sum;
                }
            };
        }
        return cachedKeySet;
    }

    @Override
    public V put(K key, V value) {
        return putImpl(key, value);
    }

    V putImpl(K key, V value) {
        HashEntry<K, V> entry;
        if (key == null) {
            entry = findNullKeyEntry();
            if (entry == null) {
                modCount++;
                entry = createHashedEntry(null, 0, 0);
                if (++elementCount > threshold) {
                    rehash();
                }
            }
        } else {
            int hash = computeHashCode(key);
            int index = hash & (elementData.length - 1);
            entry = findNonNullKeyEntry(key, index, hash);
            if (entry == null) {
                modCount++;
                entry = createHashedEntry(key, index, hash);
                if (++elementCount > threshold) {
                    rehash();
                }
            }
        }

        V result = entry.value;
        entry.value = value;
        return result;
    }

    HashEntry<K, V> createEntry(K key, int index, V value) {
        HashEntry<K, V> entry = new HashEntry<>(key, value);
        entry.next = elementData[index];
        elementData[index] = entry;
        return entry;
    }

    HashEntry<K, V> createHashedEntry(K key, int index, int hash) {
        HashEntry<K, V> entry = new HashEntry<>(key, hash);
        entry.next = elementData[index];
        elementData[index] = entry;
        return entry;
    }

    // Each entry goes through put(), which a subclass may override (fixture
    // CollectionConstructorCalls).
    @Override
    public void putAll(Map<? extends K, ? extends V> map) {
        if (!map.isEmpty()) {
            super.putAll(map);
        }
    }

    void rehash(int capacity) {
        int length = calculateCapacity(capacity == 0 ? 1 : capacity << 1);

        HashEntry<K, V>[] newData = newElementArray(length);
        for (int i = 0; i < elementData.length; i++) {
            HashEntry<K, V> entry = elementData[i];
            elementData[i] = null;
            while (entry != null) {
                int index = entry.origKeyHash & (length - 1);
                HashEntry<K, V> next = entry.next;
                entry.next = newData[index];
                newData[index] = entry;
                entry = next;
            }
        }
        elementData = newData;
        computeThreshold();
    }

    void rehash() {
        rehash(elementData.length);
    }

    @Override
    public V remove(Object key) {
        HashEntry<K, V> entry = removeEntry(key);
        if (entry != null) {
            return entry.value;
        }
        return null;
    }

    final void removeEntry(HashEntry<K, V> entry) {
        int index = entry.origKeyHash & (elementData.length - 1);
        HashEntry<K, V> m = elementData[index];
        if (m == entry) {
            elementData[index] = entry.next;
        } else {
            while (m.next != entry) {
                m = m.next;
            }
            m.next = entry.next;

        }
        modCount++;
        elementCount--;
    }

    final HashEntry<K, V> removeEntry(Object key) {
        int index = 0;
        HashEntry<K, V> entry;
        HashEntry<K, V> last = null;
        if (key != null) {
            int hash = computeHashCode(key);
            index = hash & (elementData.length - 1);
            entry = elementData[index];
            while (entry != null && !(entry.origKeyHash == hash && areSameKeys(key, entry.key))) {
                last = entry;
                entry = entry.next;
            }
        } else {
            entry = elementData[0];
            while (entry != null && entry.key != null) {
                last = entry;
                entry = entry.next;
            }
        }
        if (entry == null) {
            return null;
        }
        if (last == null) {
            elementData[index] = entry.next;
        } else {
            last.next = entry.next;
        }
        modCount++;
        elementCount--;
        return entry;
    }

    @Override
    public int size() {
        return elementCount;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        // The documented definition, which compares by identity through this map's entry set.
        return o instanceof Map<?, ?> other && entrySet().equals(other.entrySet());
    }

    @Override
    public boolean remove(Object key, Object value) {
        HashEntry<K, V> entry = getEntry(key);
        if (entry == null || !areSameValues(value, entry.value)) {
            return false;
        }
        removeEntry(entry);
        return true;
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        HashEntry<K, V> entry = getEntry(key);
        if (entry == null || !areSameValues(oldValue, entry.value)) {
            return false;
        }
        entry.value = newValue;
        return true;
    }

    @Override
    public Collection<V> values() {
        if (cachedValues == null) {
            cachedValues = new AbstractCollection<V>() {
                @Override
                public int __jrtCharacteristics() {
                    return Spliterator.SIZED;
                }

                @Override public boolean contains(Object object) {
                    return containsValue(object);
                }
                // brolgac: removal matches by identity, as contains does.
                @Override public boolean remove(Object object) {
                    for (Iterator<V> it = iterator(); it.hasNext();) {
                        if (areSameValues(it.next(), object)) {
                            it.remove();
                            return true;
                        }
                    }
                    return false;
                }
                @Override public int size() {
                    return IdentityHashMap.this.size();
                }
                @Override public void clear() {
                    IdentityHashMap.this.clear();
                }
                @Override public Iterator<V> iterator() {
                    return new ValueIterator<>(IdentityHashMap.this);
                }
            };
        }
        return cachedValues;
    }

    static int computeHashCode(Object key) {
        return System.identityHashCode(key);
    }

    static boolean areSameKeys(Object key1, Object key2) {
        return key1 == key2;
    }

    static boolean areSameValues(Object value1, Object value2) {
        return value1 == value2;
    }
}
