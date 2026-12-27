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
 *  Changed by the brolgac project: renamed from TeaVM's THashtable to java.util.Hashtable,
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
import java.io.Serializable;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import brolga.internal.Threads;

public class Hashtable<K, V> extends Dictionary<K, V> implements Map<K, V>,
        Cloneable, Serializable {

    transient int elementCount;

    transient Entry<K, V>[] elementData;

    private float loadFactor;

    private int threshold;

    transient int firstSlot;

    transient int lastSlot = -1;

    transient int modCount;

    // Set while hashCode() runs, so that a table reached again through a value counts as 0.
    private transient boolean hashing;

    private static final Enumeration<?> EMPTY_ENUMERATION = new Enumeration<Object>() {
        @Override
        public boolean hasMoreElements() {
            return false;
        }

        @Override
        public Object nextElement() {
            throw new NoSuchElementException();
        }
    };

    private static final Iterator<?> EMPTY_ITERATOR = new Iterator<Object>() {

        @Override
        public boolean hasNext() {
            return false;
        }

        @Override
        public Object next() {
            throw new NoSuchElementException();
        }

        @Override
        public void remove() {
            throw new IllegalStateException();
        }
    };

    // Stands for "whatever the value" in a search.
    static final Object ANY = new Object();

    // The walks a search makes before it gives up. One change by equals() needs two.
    private static final int MAX_WALKS = 16;

    Entry<K, V> newEntry(K key, V value, int hash) {
        return new Entry<>(key, value, hash);
    }

    static class Entry<K, V> extends MapEntry<K, V> {
        Entry<K, V> next;

        final int hashcode;

        Entry(K theKey, V theValue, int hash) {
            super(theKey, theValue);
            hashcode = hash;
        }

        @Override
        public V setValue(V object) {
            if (object == null) {
                throw new NullPointerException();
            }
            V result = value;
            value = object;
            return result;
        }

        // brolgac: the key and value are asked even about themselves. A removed entry may have no
        // value, which equals only no value (fixture HashtableRemovedEntry).
        @Override
        public boolean equals(Object object) {
            return object instanceof Map.Entry<?, ?> other && key.equals(other.getKey())
                    && (value == null ? other.getValue() == null : value.equals(other.getValue()));
        }

        // The hash code is the one stored with the key (probe: HashtableCalls).
        @Override
        public int hashCode() {
            return hashcode ^ Objects.hashCode(value);
        }

        @Override
        public String toString() {
            return key.toString() + "=" + value.toString();
        }
    }

    private class HashIterator<E> implements Iterator<E> {
        int position;
        int expectedModCount;

        final MapEntry.Type<E, K, V> type;

        Entry<K, V> lastEntry;

        int lastPosition;

        boolean canRemove;

        HashIterator(MapEntry.Type<E, K, V> value) {
            type = value;
            position = lastSlot;
            expectedModCount = modCount;
        }

        @Override
        public boolean hasNext() {
            if (lastEntry != null && lastEntry.next != null) {
                return true;
            }
            while (position >= firstSlot) {
                if (elementData[position] == null) {
                    position--;
                } else {
                    return true;
                }
            }
            return false;
        }

        @Override
        public E next() {
            if (expectedModCount == modCount) {
                if (lastEntry != null) {
                    lastEntry = lastEntry.next;
                }
                if (lastEntry == null) {
                    while (position >= firstSlot) {
                        lastEntry = elementData[position];
                        if (lastEntry != null) {
                            break;
                        }
                        position--;
                    }
                    if (lastEntry != null) {
                        lastPosition = position;
                        // decrement the position so we don't find the same slot
                        // next time
                        position--;
                    }
                }
                if (lastEntry != null) {
                    canRemove = true;
                    return type.get(lastEntry);
                }
                throw new NoSuchElementException();
            }
            throw new ConcurrentModificationException();
        }

        @Override
        public void remove() {
            if (expectedModCount == modCount) {
                if (canRemove) {
                    canRemove = false;
                    synchronized (Hashtable.this) {
                        boolean removed = false;
                        Entry<K, V> entry = elementData[lastPosition];
                        if (entry == lastEntry) {
                            elementData[lastPosition] = entry.next;
                            removed = true;
                        } else {
                            while (entry != null && entry.next != lastEntry) {
                                entry = entry.next;
                            }
                            if (entry != null) {
                                entry.next = lastEntry.next;
                                removed = true;
                            }
                        }
                        if (removed) {
                            modCount++;
                            elementCount--;
                            expectedModCount++;
                            return;
                        }
                        // the entry must have been (re)moved outside of the
                        // iterator
                        // but this condition wasn't caught by the modCount
                        // check
                        // throw ConcurrentModificationException() outside of
                        // synchronized block
                    }
                } else {
                    throw new IllegalStateException();
                }
            }
            throw new ConcurrentModificationException();
        }
    }

    public Hashtable() {
        this(11);
    }

    public Hashtable(int capacity) {
        if (capacity >= 0) {
            elementCount = 0;
            elementData = newElementArray(capacity == 0 ? 1 : capacity);
            firstSlot = elementData.length;
            loadFactor = 0.75f;
            computeMaxSize();
        } else {
            throw new IllegalArgumentException();
        }
    }

    public Hashtable(int capacity, float loadFactor) {
        if (capacity >= 0 && loadFactor > 0) {
            elementCount = 0;
            firstSlot = capacity;
            elementData = newElementArray(capacity == 0 ? 1 : capacity);
            this.loadFactor = loadFactor;
            computeMaxSize();
        } else {
            throw new IllegalArgumentException();
        }
    }

    @SuppressWarnings("this-escape")
    public Hashtable(Map<? extends K, ? extends V> map) {
        this(map.size() < 6 ? 11 : (map.size() * 4 / 3) + 11);
        putAll(map);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private Entry<K, V>[] newElementArray(int size) {
        return new Entry[size];
    }

    @Override
    public synchronized void clear() {
        elementCount = 0;
        Arrays.fill(elementData, null);
        modCount++;
    }

    @Override
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public synchronized Object clone() {
        try {
            Hashtable<K, V> hashtable = (Hashtable<K, V>) super.clone();
            hashtable.elementData = new Entry[elementData.length];
            hashtable.hashing = false;
            hashtable.cachedValues = null;
            Entry<K, V> entry;
            for (int i = elementData.length; --i >= 0;) {
                entry = elementData[i];
                if (entry != null) {
                    hashtable.elementData[i] = copyChain(entry);
                }
            }
            return hashtable;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }

    // A loop, so that a long chain needs no stack.
    @SuppressWarnings("unchecked")
    private Entry<K, V> copyChain(Entry<K, V> head) {
        Entry<K, V> copy = (Entry<K, V>) head.clone();
        for (Entry<K, V> last = copy; last.next != null; last = last.next) {
            last.next = (Entry<K, V>) last.next.clone();
        }
        return copy;
    }

    private void computeMaxSize() {
        threshold = (int) (elementData.length * loadFactor);
    }

    public synchronized boolean contains(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
        Boolean found = holds(value, true);
        if (found == null) {
            throw new ConcurrentModificationException();
        }
        return found;
    }

    @Override
    public synchronized boolean containsKey(Object key) {
        return getEntry(key) != null;
    }

    @Override
    public boolean containsValue(Object value) {
        return contains(value);
    }

    @Override
    public synchronized Enumeration<V> elements() {
        return elementCount == 0 ? Collections.emptyEnumeration() : valueEnumeration();
    }

    @SuppressWarnings("unchecked")
    Enumeration<V> valueEnumeration() {
        if (elementCount == 0) {
            return (Enumeration<V>) EMPTY_ENUMERATION;
        }
        return new HashEnumIterator<>(entry -> entry.getValue(), true);
    }

    // brolgac: the views lock the table in every method but iterator, stream and spliterator, as
    // the JVM's lock map shows.
    @Override
    public Set<Map.Entry<K, V>> entrySet() {
       return new SynchronizedCollections.OfSet<>(new AbstractSet<Map.Entry<K, V>>() {
            @Override
            public int size() {
                return elementCount;
            }

            @Override
            public void clear() {
                viewClear();
            }

            @Override
            public boolean remove(Object object) {
                Entry<K, V> entry = findMapping(object, true);
                if (entry == null) {
                    return false;
                }
                drop(entry);
                return true;
            }

            @Override
            public boolean contains(Object object) {
                return findMapping(object, false) != null;
            }

            @Override
            public Iterator<Map.Entry<K, V>> iterator() {
                return viewIterator(entry -> entry);
            }
       }, this);
    }

    @Override
    public synchronized boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (object instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) object;
            if (size() != map.size()) {
                return false;
            }

            // brolgac: this table's values are asked about the other map's.
            try {
                for (Map.Entry<K, V> e : entrySet()) {
                    if (!e.getValue().equals(map.get(e.getKey()))) {
                        return false;
                    }
                }
            } catch (ClassCastException | NullPointerException e) {
                return false;
            }
            return true;
        }
        return false;
    }

    @Override
    public synchronized V get(Object key) {
        Entry<K, V> entry = getEntry(key);
        return entry == null ? null : entry.value;
    }

    // brolgac: a keyed operation hashes the key once and walks its bucket once (HashtableCalls).
    Entry<K, V> getEntry(Object key) {
        return find(key, key.hashCode(), false, ANY);
    }

    // The entry of the key, and of the value unless that is ANY, or null (HashtableEqualsChanges).
    final Entry<K, V> find(Object key, int hash, boolean identity, Object value) {
        for (int walk = 0; walk < MAX_WALKS; walk++) {
            Entry<K, V>[] table = elementData;
            Entry<K, V> head = table[indexOf(hash, table)];
            int seen = modCount;
            Entry<K, V> entry = walk(head, key, hash, identity, value);
            if (settled(entry, table, head, hash, seen)) {
                return entry;
            }
        }
        throw new ConcurrentModificationException();
    }

    // Whether a walk's answer stands. A miss walks again when the bucket got a new head or the
    // table was replaced: a key may have joined unseen.
    private boolean settled(Entry<K, V> found, Entry<K, V>[] table, Entry<K, V> head, int hash, int seen) {
        if (found != null) {
            return stands(found, seen);
        }
        return table == elementData && table[indexOf(hash, table)] == head;
    }

    // A Hashtable answers with a found entry also when its comparison took it out, and a value
    // written to it is gone, as on the JVM (MapPutDuringEqualsTables).
    boolean stands(Entry<K, V> found, int seen) {
        return true;
    }

    // Whether the entry is still in the table, found without calling into the program.
    boolean isLinked(Entry<K, V> wanted) {
        for (Entry<K, V> entry = elementData[indexOf(wanted.hashcode, elementData)]; entry != null; entry = entry.next) {
            if (entry == wanted) {
                return true;
            }
        }
        return false;
    }

    private static int indexOf(int hash, Entry<?, ?>[] table) {
        return (hash & 0x7FFFFFFF) % table.length;
    }

    // The stored key and value are the ones asked. With identity, the key itself is not asked.
    Entry<K, V> walk(Entry<K, V> entry, Object key, int hash, boolean identity, Object value) {
        // Growth turns the chains around, so a walk that went on could come by without end.
        Entry<K, V>[] table = elementData;
        for (; entry != null && table == elementData; entry = entry.next) {
            if (entry.hashcode == hash && (identity && entry.key == key || entry.key.equals(key))) {
                V held = entry.value;
                // A value that differs does not end the walk. remove() leaves no value in what it takes out.
                if (value == ANY || held != null && held.equals(value)) {
                    return entry;
                }
            }
        }
        return null;
    }

    // The search of a call that adds the key only when it is absent.
    Entry<K, V> findToAdd(Object key, int hash) {
        return find(key, hash, false, ANY);
    }

    // The hash code of a key that a call may write, asked after the call has checked for nulls.
    int writeHash(Object key) {
        int hash = key.hashCode();
        refuseComputed(key, hash);
        return hash;
    }

    // Refuses a write of a key whose value is being computed.
    void refuseComputed(Object key, int hash) {
    }

    // Taken before a search that may end in adding the key, and given to overtaken() directly
    // before the key is linked: whether the search is to be made again (PropertiesWriteOverlap).
    long mark() {
        return 0;
    }

    boolean overtaken(int hash, long mark) {
        return false;
    }

    // Growth asks a Hashtable's key for its hash code again (HashtableCalls).
    int hashAfterGrowth(K key, int hash) {
        return key.hashCode();
    }

    // Around the function that computes the value of an absent key.
    void guard(Object key, int hash) {
    }

    void release(int hash) {
    }

    private Entry<K, V> findForWrite(Object key) {
        return find(key, writeHash(key), false, ANY);
    }

    // The entry that entrySet() is asked about, or is asked to remove.
    Entry<K, V> findMapping(Object object, boolean removing) {
        if (!(object instanceof Map.Entry<?, ?> other)) {
            return null;
        }
        Object key = other.getKey();
        int hash = removing ? writeHash(key) : key.hashCode();
        return find(key, hash, false, other.getValue());
    }

    // find() without the lock. A search that other tasks keep unsettling is finished under the lock.
    Entry<K, V> readEntry(Object key) {
        int hash = key.hashCode();
        for (int walk = 0; walk < MAX_WALKS; walk++) {
            Entry<K, V>[] table = elementData;
            Entry<K, V> head = table[indexOf(hash, table)];
            int seen = modCount;
            Entry<K, V> entry = walk(head, key, hash, false, ANY);
            if (settled(entry, table, head, hash, seen)) {
                return entry;
            }
        }
        synchronized (this) {
            return find(key, hash, false, ANY);
        }
    }

    // Whether some entry holds the value, read without the lock as readEntry() reads. It asks the
    // argument's equals, as the JVM's Properties does.
    boolean readContains(Object value) {
        Objects.requireNonNull(value);
        Boolean found = holds(value, false);
        if (found == null) {
            synchronized (this) {
                found = holds(value, false);
            }
        }
        if (found == null) {
            throw new ConcurrentModificationException();
        }
        return found;
    }

    // Asks the held values, or else the argument. An entry removed before its turn is not asked. A
    // miss walks again when the table was replaced, and null says that no walk settled.
    private Boolean holds(Object value, boolean askHeld) {
        for (int walk = 0; walk < MAX_WALKS; walk++) {
            Entry<K, V>[] table = elementData;
            int seen = modCount;
            slots:
            for (int i = table.length; --i >= 0;) {
                for (Entry<K, V> entry = table[i]; entry != null; entry = entry.next) {
                    if (seen != modCount && !isLinked(entry)) {
                        continue;
                    }
                    V held = entry.value;
                    // An entry that holds the argument itself is found without asking it.
                    if (askHeld ? held.equals(value) : held == value || value.equals(held)) {
                        return true;
                    }
                    if (table != elementData) {
                        break slots;
                    }
                }
            }
            if (table == elementData) {
                return false;
            }
        }
        return null;
    }

    // The entries held at the start, slots upward, without those removed before their turn. No key
    // is hashed, and a table met again inside counts as 0 (HashtableCallbackChanges).
    @Override
    public synchronized int hashCode() {
        if (elementCount == 0 || hashing) {
            return 0;
        }
        hashing = true;
        try {
            return sumHashes(held(true));
        } finally {
            hashing = false;
        }
    }

    final int sumHashes(List<Entry<K, V>> entries) {
        int seen = modCount;
        int result = 0;
        for (Entry<K, V> entry : entries) {
            // Nothing is searched for while the table stays as it was.
            if (seen == modCount || isLinked(entry)) {
                result += entry.hashCode();
            }
        }
        return result;
    }

    // The entries held now, in the order of the iterators, or in that of forEach.
    final List<Entry<K, V>> held(boolean upward) {
        while (true) {
            int seen = modCount;
            Entry<K, V>[] table = elementData;
            List<Entry<K, V>> entries = new ArrayList<>(elementCount);
            for (int i = 0; i < table.length; i++) {
                for (Entry<K, V> entry = table[upward ? i : table.length - 1 - i]; entry != null; entry = entry.next) {
                    entries.add(entry);
                }
            }
            if (!Threads.cooperative() || seen == modCount) {
                return entries;
            }
        }
    }

    @Override
    public synchronized boolean isEmpty() {
        return elementCount == 0;
    }

    @Override
    public synchronized Enumeration<K> keys() {
        return elementCount == 0 ? Collections.emptyEnumeration() : keyEnumeration();
    }

    @SuppressWarnings("unchecked")
    Enumeration<K> keyEnumeration() {
        if (elementCount == 0) {
            return (Enumeration<K>) EMPTY_ENUMERATION;
        }
        return new HashEnumIterator<>(entry -> entry.key, true);
    }

    @Override
    public Set<K> keySet() {
        return new SynchronizedCollections.OfSet<>(new AbstractSet<K>() {
            @Override
            public boolean contains(Object object) {
                return containsKey(object);
            }

            @Override
            public int size() {
                return elementCount;
            }

            @Override
            public void clear() {
                viewClear();
            }

            @Override
            public boolean remove(Object key) {
                return viewRemove(key) != null;
            }

            @SuppressWarnings("unchecked")
            @Override
            public Iterator<K> iterator() {
                if (this.size() == 0) {
                    return (Iterator<K>) EMPTY_ITERATOR;
                }
                return viewIterator(entry -> entry.key);
            }
        }, this);
    }

    // The iterator of the three views.
    <E> Iterator<E> viewIterator(MapEntry.Type<E, K, V> type) {
        return new HashEnumIterator<>(type);
    }

    class HashEnumIterator<E> extends HashIterator<E> implements Enumeration<E> {

        private boolean isEnumeration;

        int start;

        Entry<K, V> entry;

        HashEnumIterator(MapEntry.Type<E, K, V> value) {
            super(value);
        }

        HashEnumIterator(MapEntry.Type<E, K, V> value, boolean isEnumeration) {
            super(value);
            this.isEnumeration = isEnumeration;
            start = lastSlot + 1;
        }

        @Override
        public boolean hasMoreElements() {
            if (isEnumeration) {
                if (entry != null) {
                    return true;
                }
                while (start > firstSlot) {
                    if (elementData[--start] != null) {
                        entry = elementData[start];
                        return true;
                    }
                }
                return false;
            }
            // iterator
            return super.hasNext();
        }

        @Override
        public boolean hasNext() {
            if (isEnumeration) {
                return hasMoreElements();
            }
            // iterator
            return super.hasNext();
        }

        @Override
        public E next() {
            if (isEnumeration) {
                if (expectedModCount == modCount) {
                    return nextElement();
                } else {
                    throw new ConcurrentModificationException();
                }
            }
            // iterator
            return super.next();
        }

        @Override
        @SuppressWarnings("unchecked")
        public E nextElement() {
            if (isEnumeration) {
                if (hasMoreElements()) {
                    Object result = type.get(entry);
                    entry = entry.next;
                    return (E) result;
                }
                throw new NoSuchElementException();
            }
            // iterator
            return super.next();
        }

        @Override
        public void remove() {
            if (isEnumeration) {
                throw new UnsupportedOperationException();
            } else {
                super.remove();
            }
        }
    }

    @Override
    public synchronized V put(K key, V value) {
        if (key != null && value != null) {
            int hash = key.hashCode();
            for (int search = 0; search < MAX_WALKS; search++) {
                long mark = mark();
                refuseComputed(key, hash);
                Entry<K, V> entry = find(key, hash, false, ANY);
                if (entry != null) {
                    V result = entry.value;
                    entry.value = value;
                    return result;
                }
                if (add(key, value, hash, mark)) {
                    return null;
                }
            }
            throw new ConcurrentModificationException();
        }
        throw new NullPointerException();
    }

    // Adds a key just missed, or answers false if the search is to be made again. A key that
    // rehash() or hashAfterGrowth() added is written, not added twice (HashtableRehashPuts).
    private boolean add(K key, V value, int hash, long mark) {
        if (elementCount >= threshold) {
            modCount++;
            int seen = modCount;
            rehash();
            hash = hashAfterGrowth(key, hash);
            if (seen != modCount) {
                Entry<K, V> entry = find(key, hash, false, ANY);
                if (entry != null) {
                    entry.value = value;
                    return true;
                }
            }
        }
        // No call into the program from here until the entry is linked.
        if (overtaken(hash, mark)) {
            return false;
        }
        modCount++;
        elementCount++;
        int index = indexOf(hash, elementData);
        if (index < firstSlot) {
            firstSlot = index;
        }
        if (index > lastSlot) {
            lastSlot = index;
        }
        Entry<K, V> entry = newEntry(key, value, hash);
        entry.next = elementData[index];
        elementData[index] = entry;
        return true;
    }

    // Adds what a function computed for an absent key.
    private void addComputed(K key, V value, int hash) {
        for (int search = 0; search < MAX_WALKS; search++) {
            long mark = mark();
            if (search > 0) {
                refuseComputed(key, hash);
                Entry<K, V> entry = find(key, hash, false, ANY);
                if (entry != null) {
                    entry.value = value;
                    return;
                }
            }
            if (add(key, value, hash, mark)) {
                return;
            }
        }
        throw new ConcurrentModificationException();
    }

    // Takes out an entry a remove method named. The compute methods and merge leave the value in the
    // entry they take out (fixture HashtableRemovedEntry).
    void drop(Entry<K, V> entry) {
        if (unlink(entry)) {
            forget(entry);
        }
    }

    // Takes an entry out of the table, unless equals() or a function already has.
    private boolean unlink(Entry<K, V> removed) {
        int index = indexOf(removed.hashcode, elementData);
        Entry<K, V> previous = null;
        for (Entry<K, V> entry = elementData[index]; entry != null; previous = entry, entry = entry.next) {
            if (entry == removed) {
                modCount++;
                if (previous == null) {
                    elementData[index] = entry.next;
                } else {
                    previous.next = entry.next;
                }
                elementCount--;
                return true;
            }
        }
        return false;
    }

    // What an entry holds after drop().
    void forget(Entry<K, V> entry) {
        entry.value = null;
    }

    // How the views take mappings out. A Hashtable's call its methods and a Properties' do not.
    void viewClear() {
        clear();
    }

    V viewRemove(Object key) {
        return remove(key);
    }

    @Override
    public synchronized void putAll(Map<? extends K, ? extends V> map) {
        for (Iterator<? extends Map.Entry<? extends K, ? extends V>> iter = map.entrySet().iterator();
                iter.hasNext();) {
            Map.Entry<? extends K, ? extends V> entry = iter.next();
            put(entry.getKey(), entry.getValue());
        }
    }

    protected void rehash() {
        int length = (elementData.length << 1) + 1;
        if (length == 0) {
            length = 1;
        }
        int newFirst = length;
        int newLast = -1;
        Entry<K, V>[] newData = newElementArray(length);
        for (int i = lastSlot + 1; --i >= firstSlot;) {
            Entry<K, V> entry = elementData[i];
            while (entry != null) {
                int index = indexOf(entry.hashcode, newData);
                if (index < newFirst) {
                    newFirst = index;
                }
                if (index > newLast) {
                    newLast = index;
                }
                Entry<K, V> next = entry.next;
                entry.next = newData[index];
                newData[index] = entry;
                entry = next;
            }
        }
        firstSlot = newFirst;
        lastSlot = newLast;
        elementData = newData;
        computeMaxSize();
    }

    // brolgac: Map's defaults run under the table's lock, so each is one step to another thread. A
    // function that changes the table's structure gets ConcurrentModificationException after it
    // returns, and its result is dropped; the probe HashtableCompute settled both.

    @Override
    public synchronized V getOrDefault(Object key, V defaultValue) {
        V value = get(key);
        return value == null ? defaultValue : value;
    }

    @Override
    public synchronized V putIfAbsent(K key, V value) {
        Objects.requireNonNull(value);
        int hash = key.hashCode();
        for (int search = 0; search < MAX_WALKS; search++) {
            long mark = mark();
            refuseComputed(key, hash);
            Entry<K, V> entry = findToAdd(key, hash);
            if (entry != null) {
                return entry.value;
            }
            if (add(key, value, hash, mark)) {
                return null;
            }
        }
        throw new ConcurrentModificationException();
    }

    @Override
    public synchronized boolean remove(Object key, Object value) {
        Objects.requireNonNull(value);
        Entry<K, V> entry = find(key, writeHash(key), false, value);
        if (entry == null) {
            return false;
        }
        drop(entry);
        return true;
    }

    @Override
    public synchronized boolean replace(K key, V oldValue, V newValue) {
        Objects.requireNonNull(oldValue);
        Objects.requireNonNull(newValue);
        int hash = writeHash(key);
        for (int walk = 0; walk < MAX_WALKS; walk++) {
            Entry<K, V> entry = find(key, hash, false, ANY);
            if (entry == null) {
                return false;
            }
            int seen = modCount;
            boolean matches = valueMatches(entry.value, oldValue);
            // The value's equals may have taken the entry out.
            if (stands(entry, seen)) {
                if (matches) {
                    entry.value = newValue;
                }
                return matches;
            }
        }
        throw new ConcurrentModificationException();
    }

    boolean valueMatches(V held, Object value) {
        return held != null && held.equals(value);
    }

    @Override
    public synchronized V replace(K key, V value) {
        Objects.requireNonNull(value);
        Entry<K, V> entry = findForWrite(key);
        if (entry == null) {
            return null;
        }
        V old = entry.value;
        entry.value = value;
        return old;
    }

    // brolgac: no compute method or merge goes through put or remove, which a subclass may override.

    @Override
    public synchronized V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
        Objects.requireNonNull(mappingFunction);
        int hash = key.hashCode();
        for (int search = 0; search < MAX_WALKS; search++) {
            long mark = mark();
            refuseComputed(key, hash);
            Entry<K, V> entry = findToAdd(key, hash);
            if (entry != null) {
                return entry.value;
            }
            if (overtaken(hash, mark)) {
                continue;
            }
            int seen = modCount;
            V value;
            guard(key, hash);
            try {
                value = mappingFunction.apply(key);
            } finally {
                release(hash);
            }
            if (mayStore(null, seen) && value != null) {
                addComputed(key, value, hash);
            }
            return value;
        }
        throw new ConcurrentModificationException();
    }

    @Override
    public synchronized V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        Entry<K, V> entry = findForWrite(key);
        if (entry == null) {
            return null;
        }
        int seen = modCount;
        V value = remappingFunction.apply(key, entry.value);
        boolean kept = mayStore(entry, seen);
        if (value == null) {
            removeComputed(entry, key);
        } else if (kept) {
            entry.value = value;
        }
        return value;
    }

    @Override
    public synchronized V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        int hash = key.hashCode();
        Entry<K, V> entry = null;
        boolean settled = false;
        for (int search = 0; !settled && search < MAX_WALKS; search++) {
            long mark = mark();
            refuseComputed(key, hash);
            entry = find(key, hash, true, ANY);
            settled = entry != null || !overtaken(hash, mark);
        }
        if (!settled) {
            throw new ConcurrentModificationException();
        }
        int seen = modCount;
        V value;
        if (entry == null) {
            guard(key, hash);
            try {
                value = remappingFunction.apply(key, null);
            } finally {
                release(hash);
            }
        } else {
            value = remappingFunction.apply(key, entry.value);
        }
        boolean kept = mayStore(entry, seen);
        if (value == null) {
            if (entry != null) {
                removeComputed(entry, key);
            }
        } else if (kept) {
            if (entry != null) {
                entry.value = value;
            } else {
                addComputed(key, value, hash);
            }
        }
        return value;
    }

    // brolgac: unlike Map's default, a null value is accepted.
    @Override
    public synchronized V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        int hash = key.hashCode();
        for (int search = 0; search < MAX_WALKS; search++) {
            long mark = mark();
            refuseComputed(key, hash);
            Entry<K, V> entry = find(key, hash, false, ANY);
            if (entry == null) {
                if (value == null || add(key, value, hash, mark)) {
                    return value;
                }
                continue;
            }
            int seen = modCount;
            V newValue = remappingFunction.apply(entry.value, value);
            boolean kept = mayStore(entry, seen);
            if (newValue == null) {
                removeComputed(entry, key);
            } else if (kept) {
                entry.value = newValue;
            }
            return newValue;
        }
        throw new ConcurrentModificationException();
    }

    // brolgac: forEach and replaceAll visit the slots upward, the reverse of the iterator, as the
    // probe HashtableOrder shows.

    @Override
    public synchronized void forEach(BiConsumer<? super K, ? super V> action) {
        Objects.requireNonNull(action);
        int seen = modCount;
        for (int i = firstSlot; i <= lastSlot; i++) {
            for (Entry<K, V> entry = elementData[i]; entry != null; entry = entry.next) {
                action.accept(entry.key, entry.value);
                checkModification(seen);
            }
        }
    }

    @Override
    public synchronized void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        int seen = modCount;
        for (int i = firstSlot; i <= lastSlot; i++) {
            for (Entry<K, V> entry = elementData[i]; entry != null; entry = entry.next) {
                entry.value = Objects.requireNonNull(function.apply(entry.key, entry.value));
                checkModification(seen);
            }
        }
    }

    // Whether the result of a compute method or merge is still to be stored, asked after its
    // function. The entry is the one the function was given the value of, or null.
    boolean mayStore(Entry<K, V> entry, int seen) {
        checkModification(seen);
        return true;
    }

    // The function of a compute method or merge returned null for this entry's key.
    void removeComputed(Entry<K, V> entry, K key) {
        unlink(entry);
    }

    private void checkModification(int seen) {
        if (modCount != seen) {
            throw new ConcurrentModificationException();
        }
    }

    @Override
    public synchronized V remove(Object key) {
        Entry<K, V> entry = findForWrite(key);
        if (entry == null) {
            return null;
        }
        V result = entry.value;
        drop(entry);
        return result;
    }

    @Override
    public synchronized int size() {
        return elementCount;
    }

    @Override
    public synchronized String toString() {
        if (isEmpty()) {
            return "{}";
        }

        StringBuilder buffer = new StringBuilder(size() * 28);
        buffer.append('{');
        for (int i = lastSlot; i >= firstSlot; i--) {
            Entry<K, V> entry = elementData[i];
            while (entry != null) {
                if (entry.key != this) {
                    buffer.append(entry.key);
                } else {
                    buffer.append("(this Map)");
                }
                buffer.append('=');
                if (entry.value != this) {
                    buffer.append(entry.value);
                } else {
                    buffer.append("(this Map)");
                }
                buffer.append(", "); //$NON-NLS-1$
                entry = entry.next;
            }
        }
        // Remove the last ", "
        if (elementCount > 0) {
            buffer.setLength(buffer.length() - 2);
        }
        buffer.append('}');
        return buffer.toString();
    }

    private transient Collection<V> cachedValues;

    @Override
    public Collection<V> values() {
        // One object for every call, as a JVM probe shows.
        if (cachedValues == null) {
            cachedValues = new SynchronizedCollections.OfCollection<>(new AbstractCollection<V>() {
                @Override
                public boolean contains(Object object) {
                    return Hashtable.this.contains(object);
                }

                @Override
                public int size() {
                    return elementCount;
                }

                @Override
                public void clear() {
                    viewClear();
                }

                @Override
                public Iterator<V> iterator() {
                    return viewIterator(entry -> entry.getValue());
                }
            }, this);
        }
        return cachedValues;
    }
}
