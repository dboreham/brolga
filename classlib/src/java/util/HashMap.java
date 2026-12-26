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
 *  Changed by the brolgac project: renamed from TeaVM's THashMap to java.util.HashMap,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import java.io.Serializable;

/**
 * Iterates in OpenJDK's order: bucket by bucket, and within a bucket in link order. {@code put}
 * links a new entry at the tail of its bucket, while {@code computeIfAbsent}, {@code compute} and
 * {@code merge} link it at the head. Capacities and growth points follow OpenJDK.
 *
 * <p>OpenJDK turns a bucket of nine or more entries into a tree once the table has 64 buckets,
 * which changes the order within that bucket. This class keeps every bucket as a list, and puts a
 * {@link BucketIndex} beside a long one to search it.
 *
 * <p>A map without an index pays one test of {@code indexes} for that. The paths it takes stay
 * short enough to be inlined, so work for long buckets is in methods of their own.
 */
public class HashMap<K, V> extends AbstractMap<K, V> implements Map<K, V>, Cloneable, Serializable {
    // The order of the fields leaves no gap in the object.
    transient HashEntry<K, V>[] elementData;
    transient int elementCount;
    transient int modCount;
    private static final int DEFAULT_SIZE = 16;
    private static final int MAX_CAPACITY = 1 << 30;
    private static final float DEFAULT_LOAD_FACTOR = 0.75f;
    // The searches findAfterChange() makes before it gives up. One addition by equals() needs two.
    private static final int MAX_WALKS = 16;
    final float loadFactor;
    // The size at which the table grows. While there is no table it is the capacity of the first
    // one, or 0 for the default.
    int threshold;

    // The table of a map that has never held an entry. Its one bucket stays empty.
    private static final HashEntry<?, ?>[] NO_TABLE = new HashEntry<?, ?>[1];

    // By bucket, the index of each long one. Null in a map that never had one.
    transient BucketIndex<K, V>[] indexes;

    private transient Set<Map.Entry<K, V>> cachedEntrySet;

    // OpenJDK first grows a table smaller than LONG_BUCKET_TABLE when a bucket gets this long.
    private static final int LONG_BUCKET = 8;
    private static final int LONG_BUCKET_TABLE = 64;

    static class HashEntry<K, V> extends MapEntry<K, V> {
        final int origKeyHash;

        HashEntry<K, V> next;

        HashEntry(K theKey, int hash) {
            super(theKey, null);
            this.origKeyHash = hash;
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

        final HashMap<K, V> associatedMap;

        AbstractMapIterator(HashMap<K, V> hm) {
            associatedMap = hm;
            expectedModCount = hm.modCount;
            futureEntry = nextBucketHead();
        }

        public boolean hasNext() {
            return futureEntry != null;
        }

        // The head of the next bucket that holds anything, or null past the last one.
        private HashEntry<K, V> nextBucketHead() {
            HashEntry<K, V>[] table = associatedMap.elementData;
            while (position < table.length) {
                HashEntry<K, V> head = table[position++];
                if (head != null) {
                    return head;
                }
            }
            return null;
        }

        final void checkConcurrentMod() throws ConcurrentModificationException {
            if (expectedModCount != associatedMap.modCount) {
                throw new ConcurrentModificationException();
            }
        }

        final void makeNext() {
            checkConcurrentMod();
            if (futureEntry == null) {
                throw new NoSuchElementException();
            }
            currentEntry = futureEntry;
            futureEntry = currentEntry.next;
            if (futureEntry == null) {
                futureEntry = nextBucketHead();
            }
        }

        public final void remove() {
            if (currentEntry == null) {
                throw new IllegalStateException();
            }
            checkConcurrentMod();
            associatedMap.removeEntry(currentEntry);
            currentEntry = null;
            expectedModCount++;
        }
    }


    private static class EntryIterator<K, V> extends AbstractMapIterator<K, V>
            implements Iterator<Map.Entry<K, V>> {
        EntryIterator(HashMap<K, V> map) {
            super(map);
        }

        @Override
        public Map.Entry<K, V> next() {
            makeNext();
            return currentEntry;
        }
    }

    private static class KeyIterator<K, V> extends AbstractMapIterator<K, V> implements Iterator<K> {
        KeyIterator(HashMap<K, V> map) {
            super(map);
        }

        @Override
        public K next() {
            makeNext();
            return currentEntry.key;
        }
    }

    private static class ValueIterator<K, V> extends AbstractMapIterator<K, V> implements Iterator<V> {
        ValueIterator(HashMap<K, V> map) {
            super(map);
        }

        @Override
        public V next() {
            makeNext();
            return currentEntry.value;
        }
    }

    static class HashMapEntrySet<K, V> extends AbstractSet<Map.Entry<K, V>> {
        private final HashMap<K, V> associatedMap;

        public HashMapEntrySet(HashMap<K, V> hm) {
            associatedMap = hm;
        }

        HashMap<K, V> hashMap() {
            return associatedMap;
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
                var oEntry = (Map.Entry<?, ?>) object;
                // Both are asked before the look-up, also for a key the map lacks, as on the JVM.
                Object key = oEntry.getKey();
                Object value = oEntry.getValue();
                var entry = associatedMap.entryByKey(key);
                if (entry == null || !Objects.equals(value, entry.getValue())) {
                    return false;
                }
                // brolgac: as in remove(key, value).
                associatedMap.removeEntry(entry);
                return true;
            }
            return false;
        }

        @Override
        public boolean contains(Object object) {
            if (object instanceof Map.Entry) {
                Map.Entry<?, ?> oEntry = (Map.Entry<?, ?>) object;
                Map.Entry<K, V> entry = associatedMap.entryByKey(oEntry.getKey());
                return entry != null && Objects.equals(entry.getValue(), oEntry.getValue());
            }
            return false;
        }

        @Override
        public Iterator<Map.Entry<K, V>> iterator() {
            return new EntryIterator<>(associatedMap);
        }

        @Override
        public Spliterator<Map.Entry<K, V>> spliterator() {
            return new TableSpliterator<K, V, Map.Entry<K, V>>(associatedMap, entry -> entry, __jrtCharacteristics());
        }

        @Override
        public int __jrtCharacteristics() {
            return Spliterator.DISTINCT | Spliterator.SIZED;
        }

        /** forEach walks the table as the JVM's spliterator does, so a stream that cannot stop early uses it. */
        @Override
        public Stream<Map.Entry<K, V>> stream() {
            return Stream.__jrtFromTraversal(this, this::forEach);
        }

        @Override
        public void forEach(Consumer<? super Entry<K, V>> action) {
            Objects.requireNonNull(action);
            if (associatedMap.elementCount > 0) {
                HashEntry<K, V>[] table = associatedMap.elementData;
                int prevModCount = associatedMap.modCount;
                for (int i = 0, slots = table.length; i < slots; i++) {
                    HashEntry<K, V> entry = table[i];
                    while (entry != null) {
                        action.accept(entry);
                        entry = entry.next;
                    }
                }
                if (prevModCount != associatedMap.modCount) {
                    throw new ConcurrentModificationException();
                }
            }
        }
    }

    /**
     * A range of the table. It takes the table when first used and splits the range in half. Only
     * the whole table reports SIZED; a part reports half of what its source estimated.
     */
    private static final class TableSpliterator<K, V, T> implements Spliterator<T> {
        private final HashMap<K, V> map;
        private final Function<HashEntry<K, V>, T> element;
        private int characteristics;
        private HashEntry<K, V>[] table;
        private HashEntry<K, V> current;
        private int index;
        private int fence;
        private int estimate;
        private int expected;

        TableSpliterator(HashMap<K, V> map, Function<HashEntry<K, V>, T> element, int characteristics) {
            this.map = map;
            this.element = element;
            this.characteristics = characteristics;
        }

        private void bind() {
            if (table == null) {
                table = map.elementData;
                fence = table.length;
                estimate = map.elementCount;
                expected = map.modCount;
            }
        }

        /** The next entry of the range, or null at its end. */
        private HashEntry<K, V> next() {
            while (current == null && index < fence) {
                current = table[index++];
            }
            HashEntry<K, V> entry = current;
            if (entry != null) {
                current = entry.next;
            }
            return entry;
        }

        private void check() {
            if (map.modCount != expected) {
                throw new ConcurrentModificationException();
            }
        }

        @Override
        public boolean tryAdvance(Consumer<? super T> action) {
            Objects.requireNonNull(action);
            bind();
            HashEntry<K, V> entry = next();
            if (entry == null) {
                return false;
            }
            action.accept(element.apply(entry));
            check();
            return true;
        }

        @Override
        public void forEachRemaining(Consumer<? super T> action) {
            Objects.requireNonNull(action);
            bind();
            for (HashEntry<K, V> entry = next(); entry != null; entry = next()) {
                action.accept(element.apply(entry));
            }
            check();
        }

        @Override
        public Spliterator<T> trySplit() {
            bind();
            int mid = (index + fence) >>> 1;
            if (index >= mid || current != null) {
                return null;
            }
            estimate >>>= 1;
            characteristics &= ~Spliterator.SIZED;
            TableSpliterator<K, V, T> part = new TableSpliterator<>(map, element, characteristics);
            part.table = table;
            part.index = index;
            part.fence = mid;
            part.estimate = estimate;
            part.expected = expected;
            index = mid;
            return part;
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

    @SuppressWarnings({"unchecked", "rawtypes"})
    HashEntry<K, V>[] newElementArray(int s) {
        return new HashEntry[s];
    }

    @SuppressWarnings("unchecked")
    public HashMap() {
        loadFactor = DEFAULT_LOAD_FACTOR;
        elementData = (HashEntry<K, V>[]) NO_TABLE;
    }

    public HashMap(int capacity) {
        this(capacity, DEFAULT_LOAD_FACTOR);
    }

    private static int calculateCapacity(int x) {
        if (x >= MAX_CAPACITY) {
            return MAX_CAPACITY;
        }
        if (x == 0) {
            return 1;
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
    @SuppressWarnings("unchecked")
    public HashMap(int capacity, float loadFactor) {
        if (capacity < 0) {
            throw new IllegalArgumentException("Illegal initial capacity: " + capacity);
        }
        if (!(loadFactor > 0)) {
            throw new IllegalArgumentException("Illegal load factor: " + loadFactor);
        }
        this.loadFactor = loadFactor;
        threshold = calculateCapacity(capacity);
        elementData = (HashEntry<K, V>[]) NO_TABLE;
    }

    @SuppressWarnings("this-escape")
    public HashMap(Map<? extends K, ? extends V> map) {
        this();
        putAllImpl(map);
    }

    @Override
    public void clear() {
        modCount++;
        if (elementCount > 0) {
            elementCount = 0;
            Arrays.fill(elementData, null);
            indexes = null;
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object clone() {
        try {
            HashMap<K, V> copy = (HashMap<K, V>) super.clone();
            copy.elementData = (HashEntry<K, V>[]) NO_TABLE;
            copy.elementCount = 0;
            copy.modCount = 0;
            copy.threshold = 0;
            copy.indexes = null;
            copy.cachedEntrySet = null;
            copy.putAllImpl(this);
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    // The table of a map that has never held an entry is created on first insertion.
    final void ensureTable() {
        if (elementData == NO_TABLE) {
            elementData = newElementArray(threshold == 0 ? DEFAULT_SIZE : threshold);
            computeThreshold();
        }
    }

    private void computeThreshold() {
        threshold = (int) (elementData.length * loadFactor);
    }

    // Folds the high half of the hash code into the low half, which picks the bucket.
    static int hashOf(Object key) {
        int hash = Objects.hashCode(key);
        return hash ^ (hash >>> 16);
    }

    @Override
    public boolean containsKey(Object key) {
        HashEntry<K, V> m = entryByKey(key);
        return m != null;
    }

    @Override
    public boolean containsValue(Object value) {
        if (value != null) {
            for (int i = 0; i < elementData.length; i++) {
                HashEntry<K, V> entry = elementData[i];
                while (entry != null) {
                    if (value.equals(entry.value)) {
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
    public Set<Map.Entry<K, V>> entrySet() {
        if (cachedEntrySet == null) {
            cachedEntrySet = new HashMapEntrySet<>(this);
        }
        return cachedEntrySet;
    }

    @Override
    public V get(Object key) {
        HashEntry<K, V> m = entryByKey(key);
        if (m != null) {
            return m.value;
        }
        return null;
    }

    @Override
    public V getOrDefault(Object key, V defaultValue) {
        HashEntry<K, V> m = entryByKey(key);
        return m != null ? m.value : defaultValue;
    }

    // Here and in every other lookup, hashCode() is called before the map's state is read, since it
    // may change the map (MapHashChanges).
    final HashEntry<K, V> entryByKey(Object key) {
        return find(key, hashOf(key));
    }

    final HashEntry<K, V> findNonNullKeyEntry(Object key, int index, int keyHash) {
        HashEntry<K, V> m = elementData[index];
        while (m != null && (m.origKeyHash != keyHash || !areEqualKeys(key, m.key))) {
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

    // The lookup of a map that has an index somewhere. The walk starts at the head of the bucket,
    // or where the bucket's index says.
    private HashEntry<K, V> indexedEntry(Object key, int hash) {
        int index = hash & (elementData.length - 1);
        BucketIndex<K, V> bucketIndex = indexes[index];
        HashEntry<K, V> m = elementData[index];
        if (bucketIndex != null) {
            m = bucketIndex.startFor(key, hash, m);
        } else if (key instanceof Long) {
            return longInChain((Long) key, hash, m);
        }
        if (key == null) {
            while (m != null && m.key != null) {
                m = m.next;
            }
        } else {
            while (m != null && (m.origKeyHash != hash || !areEqualKeys(key, m.key))) {
                m = m.next;
            }
        }
        return m;
    }

    // Keys such as packed coordinates share hash codes, so this walk calls Long.equals() directly.
    private static <K, V> HashEntry<K, V> longInChain(Long key, int hash, HashEntry<K, V> m) {
        while (m != null && (m.origKeyHash != hash || !key.equals(m.key))) {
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
                public boolean contains(Object object) {
                    return containsKey(object);
                }

                @Override
                public int size() {
                    return HashMap.this.size();
                }

                @Override
                public void clear() {
                    HashMap.this.clear();
                }

                @Override
                public boolean remove(Object key) {
                    return removeByKey(key) != null;
                }

                @Override
                public Iterator<K> iterator() {
                    return new KeyIterator<>(HashMap.this);
                }

                @Override
                public Spliterator<K> spliterator() {
                    return new TableSpliterator<K, V, K>(HashMap.this, entry -> entry.key, __jrtCharacteristics());
                }

                @Override
                public int __jrtCharacteristics() {
                    return Spliterator.DISTINCT | Spliterator.SIZED;
                }

                @Override
                public void forEach(Consumer<? super K> action) {
                    Objects.requireNonNull(action);
                    if (elementCount > 0) {
                        HashEntry<K, V>[] table = elementData;
                        int prevModCount = modCount;
                        for (int i = 0, slots = table.length; i < slots; i++) {
                            HashEntry<K, V> entry = table[i];
                            while (entry != null) {
                                action.accept(entry.key);
                                entry = entry.next;
                            }
                        }
                        if (prevModCount != modCount) {
                            throw new ConcurrentModificationException();
                        }
                    }
                }

                @Override
                public Stream<K> stream() {
                    return Stream.__jrtFromTraversal(this, this::forEach);
                }
            };
        }
        return cachedKeySet;
    }

    @Override
    public V put(K key, V value) {
        return putImpl(key, value, false);
    }

    @Override
    public V putIfAbsent(K key, V value) {
        return putImpl(key, value, true);
    }

    final V putImpl(K key, V value, boolean ifAbsent) {
        ensureTable();
        int hash = hashOf(key);
        if (indexes != null) {
            return putIndexed(key, value, hash, ifAbsent);
        }
        HashEntry<K, V>[] table = elementData;
        int changes = modCount;
        // A search that misses ends at the bucket's last entry, which the new one is linked to.
        HashEntry<K, V> tail = null;
        int length = 0;
        HashEntry<K, V> entry;
        if (key == null) {
            entry = findNullKeyEntry();
        } else {
            entry = table[hash & (table.length - 1)];
            while (entry != null && (entry.origKeyHash != hash || !areEqualKeys(key, entry.key))) {
                tail = entry;
                length++;
                entry = entry.next;
            }
        }
        if (entry == null) {
            // equals() may have changed the map, and then the search says nothing about what is in it.
            if (table != elementData || changes != modCount) {
                return putAfterChange(key, value, hash, ifAbsent);
            }
            append(key, hash, tail, length).value = value;
            entryAdded();
            return null;
        }
        V old = entry.value;
        if (!ifAbsent || old == null) {
            entry.value = value;
        }
        entryUsed(entry);
        return old;
    }

    // putImpl() for a map that has an index somewhere.
    private V putIndexed(K key, V value, int hash, boolean ifAbsent) {
        HashEntry<K, V>[] table = elementData;
        int changes = modCount;
        HashEntry<K, V> entry = indexedEntry(key, hash);
        if (entry == null) {
            if (table != elementData || changes != modCount) {
                return putAfterChange(key, value, hash, ifAbsent);
            }
            appendAfterMiss(key, hash).value = value;
            entryAdded();
            return null;
        }
        V old = entry.value;
        if (!ifAbsent || old == null) {
            entry.value = value;
        }
        entryUsed(entry);
        return old;
    }

    // putImpl() for a search that missed while equals() changed the map.
    private V putAfterChange(K key, V value, int hash, boolean ifAbsent) {
        HashEntry<K, V> entry = findAfterChange(key, hash);
        if (entry == null) {
            append(key, hash, null, 0).value = value;
            entryAdded();
            return null;
        }
        V old = entry.value;
        if (!ifAbsent || old == null) {
            entry.value = value;
        }
        entryUsed(entry);
        return old;
    }

    /**
     * Looks up a non-null key after a search that missed while equals() changed the map, for a
     * caller that adds it on a miss. equals() can change the map again here. Short of a new table,
     * an entry joins a bucket only at its head or at its end, so a search has passed all that the
     * bucket holds when the table, the head and the last entry are the same after it as before.
     * equals() that prevents this on every search ends the call in ConcurrentModificationException,
     * with nothing added by the caller.
     */
    final HashEntry<K, V> findAfterChange(Object key, int hash) {
        for (int walk = 0; walk < MAX_WALKS; walk++) {
            HashEntry<K, V>[] table = elementData;
            int index = hash & (table.length - 1);
            HashEntry<K, V> head = table[index];
            HashEntry<K, V> last = lastOf(head);
            HashEntry<K, V> entry = findNonNullKeyEntry(key, index, hash);
            if (entry != null || table == elementData && table[index] == head && lastOf(head) == last) {
                return entry;
            }
        }
        throw new ConcurrentModificationException();
    }

    private static <K, V> HashEntry<K, V> lastOf(HashEntry<K, V> entry) {
        while (entry != null && entry.next != null) {
            entry = entry.next;
        }
        return entry;
    }

    /** The key's entry, appended to its bucket with no value when the map has none. */
    final HashEntry<K, V> entryFor(K key) {
        ensureTable();
        int hash = hashOf(key);
        HashEntry<K, V> entry = find(key, hash);
        return entry != null ? entry : appendAfterMiss(key, hash);
    }

    /**
     * Appends an entry for a key that a search did not find. An indexed bucket knows its last
     * entry, so nothing walks to it.
     */
    final HashEntry<K, V> appendAfterMiss(K key, int hash) {
        if (indexes != null) {
            BucketIndex<K, V> bucketIndex = indexes[hash & (elementData.length - 1)];
            if (bucketIndex != null) {
                return append(key, hash, bucketIndex.last(), bucketIndex.size());
            }
        }
        return append(key, hash, null, 0);
    }

    // A caller whose search ended at the bucket's last entry passes it with the bucket's length, and any other
    // passes null and 0.
    final HashEntry<K, V> append(K key, int hash, HashEntry<K, V> tail, int before) {
        HashEntry<K, V> added = newEntry(key, hash);
        int length;
        if (tail == null) {
            length = linkLast(added);
        } else {
            tail.next = added;
            length = before + 1;
        }
        modCount++;
        growIfBucketLong(added, length);
        if (++elementCount > threshold) {
            rehash();
        }
        return added;
    }

    final HashEntry<K, V> find(Object key, int hash) {
        if (indexes != null) {
            return indexedEntry(key, hash);
        }
        return key == null ? findNullKeyEntry() : findNonNullKeyEntry(key, hash & (elementData.length - 1), hash);
    }

    // Appends the entry to its bucket and returns the bucket's new length.
    private int linkLast(HashEntry<K, V> added) {
        int index = added.origKeyHash & (elementData.length - 1);
        HashEntry<K, V> last = elementData[index];
        if (last == null) {
            elementData[index] = added;
            return 1;
        }
        int length = 2;
        for (; last.next != null; last = last.next) {
            length++;
        }
        last.next = added;
        return length;
    }

    /** Creates the entry for a new key. LinkedHashMap also chains it into its order. */
    HashEntry<K, V> newEntry(K key, int hash) {
        return new HashEntry<>(key, hash);
    }

    /** Called when a lookup or update uses an existing entry. LinkedHashMap may move it. */
    void entryUsed(HashEntry<K, V> entry) {
    }

    /**
     * Called after a public operation adds an entry, but not while a constructor or clone copies
     * entries in. LinkedHashMap offers its eldest entry for removal here.
     */
    void entryAdded() {
    }

    /** Called after an entry leaves its bucket. LinkedHashMap unchains it from its order. */
    void entryRemoved(HashEntry<K, V> entry) {
    }

    private void growIfBucketLong(HashEntry<K, V> added, int length) {
        if (length > LONG_BUCKET) {
            joinedLongBucket(added);
        }
    }

    // An entry has joined a long bucket, at its head or at its end. A table smaller than
    // LONG_BUCKET_TABLE grows. In a larger one the bucket's index learns of the entry, or the bucket
    // gets an index. Every indexed bucket is long enough to come here.
    private void joinedLongBucket(HashEntry<K, V> added) {
        if (elementData.length < LONG_BUCKET_TABLE) {
            rehash();
            return;
        }
        int index = added.origKeyHash & (elementData.length - 1);
        BucketIndex<K, V> bucketIndex = indexes == null ? null : indexes[index];
        if (bucketIndex != null) {
            // Without its index while that changes, so that an error there leaves only the chain,
            // which holds every entry.
            indexes[index] = null;
            bucketIndex.joined(added);
            indexes[index] = bucketIndex;
            return;
        }
        HashEntry<K, V> head = elementData[index];
        if (BucketIndex.separates(added, head == added ? added.next : head)
                && hasAtLeast(head, BucketIndex.INDEX_ABOVE + 1)) {
            addIndex(index);
        }
    }

    // Whether the chain from this entry is that long. It walks no further than it has to.
    private static boolean hasAtLeast(HashEntry<?, ?> entry, int count) {
        while (entry != null && --count > 0) {
            entry = entry.next;
        }
        return entry != null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void addIndex(int index) {
        if (indexes == null) {
            indexes = new BucketIndex[elementData.length];
        }
        indexes[index] = new BucketIndex<>(elementData[index]);
    }

    // Compute-style insertions create or grow the table before they look for the key.
    private void prepareForCompute() {
        ensureTable();
        if (elementCount > threshold) {
            rehash();
        }
    }

    // Links a new entry at the head of its bucket for a compute-style insertion.
    private void linkFirst(K key, int hash, V value) {
        HashEntry<K, V> added = newEntry(key, hash);
        added.value = value;
        int index = hash & (elementData.length - 1);
        added.next = elementData[index];
        elementData[index] = added;
        modCount++;
        elementCount++;
        if (hasAtLeast(added, LONG_BUCKET)) {
            joinedLongBucket(added);
        }
        entryAdded();
    }

    // Gives an existing entry the result of a remapping, where null removes it.
    private V update(HashEntry<K, V> entry, V value) {
        if (value == null) {
            removeEntry(entry);
        } else {
            entry.value = value;
            entryUsed(entry);
        }
        return value;
    }

    final void checkModCount(int expected) {
        if (modCount != expected) {
            throw new ConcurrentModificationException();
        }
    }

    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
        Objects.requireNonNull(mappingFunction);
        prepareForCompute();
        int hash = hashOf(key);
        HashEntry<K, V>[] table = elementData;
        int changes = modCount;
        HashEntry<K, V> entry = find(key, hash);
        // As in putImpl(), a miss counts only if equals() left the map alone.
        if (entry == null && (table != elementData || changes != modCount)) {
            entry = findAfterChange(key, hash);
        }
        if (entry != null && entry.value != null) {
            entryUsed(entry);
            return entry.value;
        }
        int expected = modCount;
        V value = mappingFunction.apply(key);
        checkModCount(expected);
        if (value != null) {
            if (entry == null) {
                linkFirst(key, hash, value);
            } else {
                entry.value = value;
                entryUsed(entry);
            }
        }
        return value;
    }

    @Override
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        HashEntry<K, V> entry = entryByKey(key);
        if (entry == null || entry.value == null) {
            return null;
        }
        int expected = modCount;
        V value = remappingFunction.apply(key, entry.value);
        checkModCount(expected);
        return update(entry, value);
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        prepareForCompute();
        int hash = hashOf(key);
        HashEntry<K, V>[] table = elementData;
        int changes = modCount;
        HashEntry<K, V> entry = find(key, hash);
        // As in putImpl(), a miss counts only if equals() left the map alone.
        if (entry == null && (table != elementData || changes != modCount)) {
            entry = findAfterChange(key, hash);
        }
        int expected = modCount;
        V value = remappingFunction.apply(key, entry == null ? null : entry.value);
        checkModCount(expected);
        if (entry != null) {
            return update(entry, value);
        }
        if (value != null) {
            linkFirst(key, hash, value);
        }
        return value;
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(value);
        Objects.requireNonNull(remappingFunction);
        prepareForCompute();
        int hash = hashOf(key);
        HashEntry<K, V>[] table = elementData;
        int changes = modCount;
        HashEntry<K, V> entry = find(key, hash);
        // As in putImpl(), a miss counts only if equals() left the map alone.
        if (entry == null && (table != elementData || changes != modCount)) {
            entry = findAfterChange(key, hash);
        }
        if (entry == null) {
            linkFirst(key, hash, value);
            return value;
        }
        V merged = value;
        if (entry.value != null) {
            int expected = modCount;
            merged = remappingFunction.apply(entry.value, value);
            checkModCount(expected);
        }
        return update(entry, merged);
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        HashEntry<K, V> entry = entryByKey(key);
        if (entry == null || !Objects.equals(entry.value, oldValue)) {
            return false;
        }
        entry.value = newValue;
        entryUsed(entry);
        return true;
    }

    @Override
    public V replace(K key, V value) {
        HashEntry<K, V> entry = entryByKey(key);
        if (entry == null) {
            return null;
        }
        V old = entry.value;
        entry.value = value;
        entryUsed(entry);
        return old;
    }

    @Override
    public boolean remove(Object key, Object value) {
        HashEntry<K, V> entry = entryByKey(key);
        if (entry == null || !Objects.equals(value, entry.value)) {
            return false;
        }
        // equals() may have changed the map. removeEntry takes out this entry only if the map still
        // holds it, and the answer is that it matched either way, as on the JVM.
        removeEntry(entry);
        return true;
    }

    @Override
    public void putAll(Map<? extends K, ? extends V> map) {
        int count = map.size();
        if (count > 0) {
            reserve(count);
            for (Map.Entry<? extends K, ? extends V> entry : map.entrySet()) {
                putImpl(entry.getKey(), entry.getValue(), false);
            }
        }
    }

    // Copies entries in for a constructor or clone, without entryAdded.
    void putAllImpl(Map<? extends K, ? extends V> map) {
        int count = map.size();
        if (count > 0) {
            reserve(count);
            for (Map.Entry<? extends K, ? extends V> entry : map.entrySet()) {
                K key = entry.getKey();
                V value = entry.getValue();
                entryFor(key).value = value;
            }
        }
    }

    /**
     * Sizes the table for {@code count} incoming entries: a map that has never held an entry
     * picks a first capacity that holds them all, while an existing table doubles until the
     * incoming count alone fits under its threshold.
     */
    final void reserve(int count) {
        if (elementData == NO_TABLE) {
            threshold = Math.max(threshold, calculateCapacity((int) Math.ceil(count / loadFactor)));
        } else {
            while (count > threshold) {
                rehash();
            }
        }
    }

    /** Doubles a table below MAX_CAPACITY. Entries that share a bucket keep their relative order. */
    void rehash() {
        HashEntry<K, V>[] old = elementData;
        if (old.length >= MAX_CAPACITY) {
            threshold = Integer.MAX_VALUE;
            return;
        }
        elementData = newElementArray(old.length << 1);
        // The serialized form of a JVM's map shows its threshold: from a table of the default size
        // or more it doubles, and otherwise, or from zero, it follows from the new length.
        if (old.length >= DEFAULT_SIZE && threshold > 0) {
            threshold = (int) Math.min(2L * threshold, Integer.MAX_VALUE);
        } else {
            computeThreshold();
        }
        if (indexes != null) {
            moveIndexedBuckets(old);
        }
        for (int i = 0; i < old.length; i++) {
            HashEntry<K, V> entry = old[i];
            // A walk still holding the old table ends early.
            old[i] = null;
            while (entry != null) {
                HashEntry<K, V> follower = entry.next;
                entry.next = null;
                linkLast(entry);
                entry = follower;
            }
        }
        if (indexes != null) {
            indexMovedBuckets(old.length);
        }
    }

    // Moves the indexed buckets of a resize and leaves their old slots empty. linkLast() walks to
    // the end, which a long chain can't afford for every entry, so a chain is reversed first, and
    // linking each entry at the head of its new bucket keeps their order.
    private void moveIndexedBuckets(HashEntry<K, V>[] old) {
        for (int i = 0; i < old.length; i++) {
            if (indexes[i] != null) {
                HashEntry<K, V> entry = reversed(old[i]);
                old[i] = null;
                while (entry != null) {
                    HashEntry<K, V> follower = entry.next;
                    int index = entry.origKeyHash & (elementData.length - 1);
                    entry.next = elementData[index];
                    elementData[index] = entry;
                    entry = follower;
                }
            }
        }
    }

    // Replaces the indexes of the table before a resize, once every chain has moved: building one
    // allocates, and a move must not stop half way.
    private void indexMovedBuckets(int oldLength) {
        BucketIndex<K, V>[] before = indexes;
        indexes = null;
        for (int i = 0; i < oldLength; i++) {
            if (before[i] != null) {
                indexIfLong(i);
                indexIfLong(i + oldLength);
            }
        }
    }

    private static <K, V> HashEntry<K, V> reversed(HashEntry<K, V> head) {
        HashEntry<K, V> done = null;
        while (head != null) {
            HashEntry<K, V> follower = head.next;
            head.next = done;
            done = head;
            head = follower;
        }
        return done;
    }

    private void indexIfLong(int index) {
        HashEntry<K, V> head = elementData[index];
        if (!hasAtLeast(head, BucketIndex.INDEX_ABOVE + 1)) {
            return;
        }
        for (HashEntry<K, V> entry = head; entry != null; entry = entry.next) {
            if (BucketIndex.separates(entry, head)) {
                addIndex(index);
                return;
            }
        }
    }

    @Override
    public V remove(Object key) {
        HashEntry<K, V> entry = removeByKey(key);
        if (entry != null) {
            return entry.value;
        }
        return null;
    }

    /** Unlinks the entry if its bucket still holds it, and says whether it did. */
    final boolean removeEntry(HashEntry<K, V> entry) {
        int index = entry.origKeyHash & (elementData.length - 1);
        if (indexes != null && indexes[index] != null) {
            return removeIndexed(entry, index);
        }
        HashEntry<K, V> before = null;
        for (var m = elementData[index]; m != null; before = m, m = m.next) {
            if (m == entry) {
                if (before == null) {
                    elementData[index] = entry.next;
                } else {
                    before.next = entry.next;
                }
                modCount++;
                elementCount--;
                entryRemoved(entry);
                return true;
            }
        }
        return false;
    }

    private boolean removeIndexed(HashEntry<K, V> entry, int index) {
        BucketIndex<K, V> bucketIndex = indexes[index];
        // As in joinedLongBucket(), the slot is empty while the index changes.
        indexes[index] = null;
        boolean held = bucketIndex.unlink(entry, elementData, index);
        if (bucketIndex.size() > BucketIndex.DROP_AT) {
            indexes[index] = bucketIndex;
        }
        if (!held) {
            return false;
        }
        modCount++;
        elementCount--;
        entryRemoved(entry);
        return true;
    }

    // Whether the entry's bucket still holds it, in a map that has an index somewhere.
    final boolean holds(HashEntry<K, V> entry) {
        int index = entry.origKeyHash & (elementData.length - 1);
        BucketIndex<K, V> bucketIndex = indexes[index];
        if (bucketIndex != null) {
            return bucketIndex.holds(entry);
        }
        HashEntry<K, V> held = elementData[index];
        while (held != null && held != entry) {
            held = held.next;
        }
        return held != null;
    }

    // removeEntry() looks the entry up again, so nothing read before equals() is acted on here.
    final HashEntry<K, V> removeByKey(Object key) {
        HashEntry<K, V> entry = find(key, hashOf(key));
        if (entry != null) {
            removeEntry(entry);
        }
        return entry;
    }

    @Override
    public int size() {
        return elementCount;
    }

    @Override
    public Collection<V> values() {
        if (cachedValues == null) {
            cachedValues = new AbstractCollection<V>() {
                @Override
                public boolean contains(Object object) {
                    return containsValue(object);
                }

                @Override
                public int size() {
                    return HashMap.this.size();
                }

                @Override
                public void clear() {
                    HashMap.this.clear();
                }

                @Override
                public Iterator<V> iterator() {
                    return new ValueIterator<>(HashMap.this);
                }

                @Override
                public Spliterator<V> spliterator() {
                    return new TableSpliterator<K, V, V>(HashMap.this, entry -> entry.value, __jrtCharacteristics());
                }

                @Override
                public int __jrtCharacteristics() {
                    return Spliterator.SIZED;
                }

                @Override
                public void forEach(Consumer<? super V> action) {
                    Objects.requireNonNull(action);
                    if (elementCount > 0) {
                        HashEntry<K, V>[] table = elementData;
                        int prevModCount = modCount;
                        for (int i = 0, slots = table.length; i < slots; i++) {
                            HashEntry<K, V> entry = table[i];
                            while (entry != null) {
                                action.accept(entry.value);
                                entry = entry.next;
                            }
                        }
                        if (prevModCount != modCount) {
                            throw new ConcurrentModificationException();
                        }
                    }
                }

                @Override
                public Stream<V> stream() {
                    return Stream.__jrtFromTraversal(this, this::forEach);
                }
            };
        }
        return cachedValues;
    }

    // The walks over the table hold on to it and report a structural change only after the last
    // entry. A resize empties the old table, which ends a walk early.

    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        Objects.requireNonNull(action);
        if (elementCount > 0) {
            HashEntry<K, V>[] table = elementData;
            int prevModCount = modCount;
            for (int i = 0, slots = table.length; i < slots; i++) {
                HashEntry<K, V> entry = table[i];
                while (entry != null) {
                    action.accept(entry.key, entry.value);
                    entry = entry.next;
                }
            }
            if (prevModCount != modCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        if (elementCount > 0) {
            HashEntry<K, V>[] table = elementData;
            int prevModCount = modCount;
            for (int i = 0, slots = table.length; i < slots; i++) {
                HashEntry<K, V> entry = table[i];
                while (entry != null) {
                    entry.value = function.apply(entry.key, entry.value);
                    entry = entry.next;
                }
            }
            if (prevModCount != modCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    static boolean areEqualKeys(Object key1, Object key2) {
        return (key1 == key2) || key1.equals(key2);
    }

    static int capacity(int size) {
        return (int) Math.ceil(size / DEFAULT_LOAD_FACTOR);
    }

    public static <K, V> HashMap<K, V> newHashMap(int size) {
        if (size < 0) {
            throw new IllegalArgumentException("Negative number of mappings: " + size);
        }
        return new HashMap<>(capacity(size));
    }
}
