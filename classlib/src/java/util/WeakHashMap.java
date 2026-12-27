/*
 *  Copyright 2024 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TWeakHashMap to java.util.WeakHashMap,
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

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/*
 * Behaviour the documentation leaves open is pinned by fixture WeakHashMapContract and probe
 * WeakHashMapRandom. Entries the collector cleared leave at the next operation that calls
 * removeDead(), which is not a change that iterators report.
 */
public class WeakHashMap<K, V> extends AbstractMap<K, V> implements Map<K, V> {
    private static final int DEFAULT_SIZE = 16;
    private static final int MAX_SIZE = 1 << 30;

    private final ReferenceQueue<K> referenceQueue = new ReferenceQueue<>();
    private final float loadFactor;
    /** A power of two long. */
    private Entry<K, V>[] elementData;
    private int elementCount;
    private int threshold;
    private int modCount;
    private Set<Map.Entry<K, V>> cachedEntrySet;

    private static final class Entry<K, V> extends WeakReference<K> implements Map.Entry<K, V> {
        final int hash;
        final boolean isNull;
        V value;
        Entry<K, V> next;

        Entry(K key, int hash, V value, ReferenceQueue<K> queue) {
            super(key, queue);
            this.isNull = key == null;
            this.hash = hash;
            this.value = value;
        }

        @Override
        public K getKey() {
            return get();
        }

        @Override
        public V getValue() {
            return value;
        }

        @Override
        public V setValue(V object) {
            V result = value;
            value = object;
            return result;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Map.Entry)) {
                return false;
            }
            var entry = (Map.Entry<?, ?>) other;
            return Objects.equals(get(), entry.getKey()) && Objects.equals(value, entry.getValue());
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(get()) ^ Objects.hashCode(value);
        }

        @Override
        public String toString() {
            return get() + "=" + value;
        }
    }

    /**
     * Holds the key of the entry it will return from the moment hasNext() finds it, and the key of
     * the entry returned last until it moves on. Neither keeps any other key alive.
     */
    private final class HashIterator<R> implements Iterator<R> {
        private final Entry<K, V>[] table = elementData;
        private final Function<Entry<K, V>, R> element;
        private final boolean failFast;
        private int position;
        private int expectedModCount = modCount;
        /** Where the search for the next entry continues. */
        private Entry<K, V> cursor;
        private Entry<K, V> nextEntry;
        private K nextKey;
        private Entry<K, V> currentEntry;
        private K currentKey;

        HashIterator(Function<Entry<K, V>, R> element, boolean failFast) {
            this.element = element;
            this.failFast = failFast;
        }

        @Override
        public boolean hasNext() {
            if (nextEntry != null) {
                return true;
            }
            release();
            while (true) {
                while (cursor == null) {
                    if (position == table.length) {
                        return false;
                    }
                    cursor = table[position++];
                }
                Entry<K, V> entry = cursor;
                cursor = entry.next;
                K key = entry.get();
                if (key != null || entry.isNull) {
                    nextEntry = entry;
                    nextKey = key;
                    return true;
                }
            }
        }

        @Override
        public R next() {
            if (failFast) {
                check();
            }
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            release();
            currentEntry = nextEntry;
            currentKey = nextKey;
            nextEntry = null;
            nextKey = null;
            return element.apply(currentEntry);
        }

        @Override
        public void remove() {
            if (currentEntry == null) {
                throw new IllegalStateException();
            }
            check();
            // An entry whose key has died since may be gone already, which changes nothing.
            if (removeEntry(currentEntry)) {
                modCount++;
                expectedModCount = modCount;
            }
            currentEntry = null;
            release();
        }

        void check() {
            if (modCount != expectedModCount) {
                throw new ConcurrentModificationException();
            }
        }

        /** The fence keeps the key alive up to here, also where the field itself is optimized away. */
        void release() {
            Reference.reachabilityFence(currentKey);
            currentKey = null;
        }
    }

    /** Binds when first used, never splits, and reports a change after the action that made it. */
    private final class ViewSpliterator<R> implements Spliterator<R> {
        private final Function<Entry<K, V>, R> element;
        private final int characteristics;
        private HashIterator<R> iterator;
        private int estimate;

        ViewSpliterator(Function<Entry<K, V>, R> element, int characteristics) {
            this.element = element;
            this.characteristics = characteristics;
        }

        private HashIterator<R> bind() {
            if (iterator == null) {
                estimate = WeakHashMap.this.size();
                iterator = new HashIterator<>(element, false);
            }
            return iterator;
        }

        @Override
        public boolean tryAdvance(Consumer<? super R> action) {
            Objects.requireNonNull(action);
            HashIterator<R> it = bind();
            if (!it.hasNext()) {
                return false;
            }
            action.accept(it.next());
            it.release();
            it.check();
            return true;
        }

        @Override
        public void forEachRemaining(Consumer<? super R> action) {
            Objects.requireNonNull(action);
            HashIterator<R> it = bind();
            while (it.hasNext()) {
                action.accept(it.next());
            }
            it.check();
        }

        @Override
        public Spliterator<R> trySplit() {
            return null;
        }

        @Override
        public long estimateSize() {
            bind();
            return estimate;
        }

        @Override
        public int characteristics() {
            return characteristics;
        }
    }

    public WeakHashMap() {
        this(DEFAULT_SIZE);
    }

    public WeakHashMap(int capacity) {
        this(capacity, 0.75f);
    }

    public WeakHashMap(int capacity, float loadFactor) {
        if (capacity < 0) {
            throw new IllegalArgumentException("Illegal Initial Capacity: " + capacity);
        }
        if (!(loadFactor > 0)) {
            throw new IllegalArgumentException("Illegal Load factor: " + loadFactor);
        }
        this.loadFactor = loadFactor;
        int length = 1;
        while (length < capacity && length < MAX_SIZE) {
            length <<= 1;
        }
        allocate(length);
    }

    @SuppressWarnings("this-escape")
    public WeakHashMap(Map<? extends K, ? extends V> map) {
        this(Math.max(capacityFor(map.size()), DEFAULT_SIZE));
        putAll(map);
    }

    public static <K, V> WeakHashMap<K, V> newWeakHashMap(int numMappings) {
        if (numMappings < 0) {
            throw new IllegalArgumentException("Negative number of mappings: " + numMappings);
        }
        return new WeakHashMap<>(capacityFor(numMappings));
    }

    /** The capacity that holds this many entries at the default load factor. */
    private static int capacityFor(int count) {
        return (int) Math.min((count * 4L + 2) / 3, MAX_SIZE);
    }

    @SuppressWarnings("unchecked")
    private void allocate(int length) {
        elementData = (Entry<K, V>[]) new Entry<?, ?>[length];
        threshold = (int) (length * loadFactor);
    }

    @SuppressWarnings("unchecked")
    private void removeDead() {
        Entry<K, V> entry;
        while ((entry = (Entry<K, V>) referenceQueue.poll()) != null) {
            if (removeEntry(entry)) {
                entry.value = null;
            }
        }
    }

    /** Unlinks the entry if it is in the table. Its next stays, for an iterator standing on it. */
    private boolean removeEntry(Entry<K, V> removed) {
        int index = removed.hash & (elementData.length - 1);
        Entry<K, V> last = null;
        for (Entry<K, V> entry = elementData[index]; entry != null; entry = entry.next) {
            if (entry == removed) {
                if (last == null) {
                    elementData[index] = entry.next;
                } else {
                    last.next = entry.next;
                }
                elementCount--;
                return true;
            }
            last = entry;
        }
        return false;
    }

    private Entry<K, V> find(Object key, int hash) {
        for (Entry<K, V> entry = elementData[hash & (elementData.length - 1)]; entry != null; entry = entry.next) {
            if (entry.hash != hash) {
                continue;
            }
            if (key == null) {
                if (entry.isNull) {
                    return entry;
                }
            } else {
                K present = entry.get();
                if (present != null && (present == key || key.equals(present))) {
                    return entry;
                }
            }
        }
        return null;
    }

    private Entry<K, V> getEntry(Object key) {
        removeDead();
        return find(key, HashMap.hashOf(key));
    }

    @Override
    public int size() {
        removeDead();
        return elementCount;
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public V get(Object key) {
        Entry<K, V> entry = getEntry(key);
        return entry == null ? null : entry.value;
    }

    @Override
    public boolean containsKey(Object key) {
        return getEntry(key) != null;
    }

    @Override
    public boolean containsValue(Object value) {
        removeDead();
        for (Entry<K, V> head : elementData) {
            for (Entry<K, V> entry = head; entry != null; entry = entry.next) {
                if ((entry.isNull || !entry.refersTo(null)) && Objects.equals(value, entry.value)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public V put(K key, V value) {
        removeDead();
        int hash = HashMap.hashOf(key);
        Entry<K, V> entry = find(key, hash);
        if (entry != null) {
            V old = entry.value;
            entry.value = value;
            return old;
        }
        entry = new Entry<>(key, hash, value, referenceQueue);
        int index = hash & (elementData.length - 1);
        entry.next = elementData[index];
        elementData[index] = entry;
        modCount++;
        if (++elementCount > threshold && elementData.length < MAX_SIZE) {
            rehash();
        }
        return null;
    }

    private void rehash() {
        Entry<K, V>[] old = elementData;
        allocate(old.length << 1);
        for (Entry<K, V> entry : old) {
            while (entry != null) {
                Entry<K, V> next = entry.next;
                int index = entry.hash & (elementData.length - 1);
                entry.next = elementData[index];
                elementData[index] = entry;
                entry = next;
            }
        }
    }

    @Override
    public V remove(Object key) {
        Entry<K, V> entry = getEntry(key);
        if (entry == null) {
            return null;
        }
        removeEntry(entry);
        modCount++;
        return entry.value;
    }

    /** A change for iterators even when the map is empty. */
    @Override
    public void clear() {
        modCount++;
        Arrays.fill(elementData, null);
        elementCount = 0;
        while (referenceQueue.poll() != null) {
            // Lets go of the entries that were waiting.
        }
    }

    /** Unlike Map's default, also reports a change made while visiting the last entry. */
    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        Objects.requireNonNull(action);
        HashIterator<Map.Entry<K, V>> it = new HashIterator<>(entry -> entry, true);
        while (it.hasNext()) {
            Map.Entry<K, V> entry = it.next();
            action.accept(entry.getKey(), entry.getValue());
            it.check();
        }
    }

    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        HashIterator<Map.Entry<K, V>> it = new HashIterator<>(entry -> entry, true);
        while (it.hasNext()) {
            Map.Entry<K, V> entry = it.next();
            entry.setValue(function.apply(entry.getKey(), entry.getValue()));
            it.check();
        }
    }

    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        if (cachedEntrySet == null) {
            cachedEntrySet = new EntrySet();
        }
        return cachedEntrySet;
    }

    @Override
    public Set<K> keySet() {
        if (cachedKeySet == null) {
            cachedKeySet = new KeySet();
        }
        return cachedKeySet;
    }

    @Override
    public Collection<V> values() {
        if (cachedValues == null) {
            cachedValues = new Values();
        }
        return cachedValues;
    }

    private final class EntrySet extends AbstractSet<Map.Entry<K, V>> {
        @Override
        public int size() {
            return WeakHashMap.this.size();
        }

        @Override
        public void clear() {
            WeakHashMap.this.clear();
        }

        /** The entry of this map that equals the object, or null. */
        private Entry<K, V> match(Object object) {
            if (object instanceof Map.Entry) {
                Entry<K, V> entry = getEntry(((Map.Entry<?, ?>) object).getKey());
                if (entry != null && object.equals(entry)) {
                    return entry;
                }
            }
            return null;
        }

        @Override
        public boolean contains(Object object) {
            return match(object) != null;
        }

        @Override
        public boolean remove(Object object) {
            Entry<K, V> entry = match(object);
            if (entry == null) {
                return false;
            }
            removeEntry(entry);
            modCount++;
            return true;
        }

        @Override
        public Iterator<Map.Entry<K, V>> iterator() {
            return new HashIterator<>(entry -> entry, true);
        }

        @Override
        public Spliterator<Map.Entry<K, V>> spliterator() {
            return new ViewSpliterator<>(entry -> entry, Spliterator.DISTINCT);
        }

        @Override
        public int __jrtCharacteristics() {
            return Spliterator.DISTINCT;
        }

        @Override
        public Stream<Map.Entry<K, V>> stream() {
            return StreamSupport.stream(spliterator(), false);
        }
    }

    private final class KeySet extends AbstractSet<K> {
        @Override
        public int size() {
            return WeakHashMap.this.size();
        }

        @Override
        public void clear() {
            WeakHashMap.this.clear();
        }

        @Override
        public boolean contains(Object object) {
            return containsKey(object);
        }

        @Override
        public boolean remove(Object key) {
            Entry<K, V> entry = getEntry(key);
            if (entry == null) {
                return false;
            }
            removeEntry(entry);
            modCount++;
            return true;
        }

        @Override
        public Iterator<K> iterator() {
            return new HashIterator<>(Entry::getKey, true);
        }

        @Override
        public Spliterator<K> spliterator() {
            return new ViewSpliterator<>(Entry::getKey, Spliterator.DISTINCT);
        }

        @Override
        public int __jrtCharacteristics() {
            return Spliterator.DISTINCT;
        }

        @Override
        public Stream<K> stream() {
            return StreamSupport.stream(spliterator(), false);
        }
    }

    private final class Values extends AbstractCollection<V> {
        @Override
        public int size() {
            return WeakHashMap.this.size();
        }

        @Override
        public void clear() {
            WeakHashMap.this.clear();
        }

        @Override
        public boolean contains(Object object) {
            return containsValue(object);
        }

        @Override
        public Iterator<V> iterator() {
            return new HashIterator<>(Entry::getValue, true);
        }

        @Override
        public Spliterator<V> spliterator() {
            return new ViewSpliterator<>(Entry::getValue, 0);
        }

        @Override
        public int __jrtCharacteristics() {
            return 0;
        }

        @Override
        public Stream<V> stream() {
            return StreamSupport.stream(spliterator(), false);
        }
    }
}
