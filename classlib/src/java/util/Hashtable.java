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

    // The walks find() makes of a bucket before it gives up. One addition by equals() needs two.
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
        @SuppressWarnings("unchecked")
        public Object clone() {
            Entry<K, V> entry = (Entry<K, V>) super.clone();
            if (next != null) {
                entry.next = (Entry<K, V>) next.clone();
            }
            return entry;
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

        // brolgac: the key and value are asked even about themselves.
        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (object instanceof Map.Entry<?, ?> other) {
                return key.equals(other.getKey()) && value.equals(other.getValue());
            }
            return false;
        }

        // The hash code is the one stored with the key (probe: HashtableCalls).
        @Override
        public int hashCode() {
            return hashcode ^ Objects.hashCode(value);
        }

        @Override
        public String toString() {
            return key + "=" + value;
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
                        removingByIterator(lastEntry);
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
            Entry<K, V> entry;
            for (int i = elementData.length; --i >= 0;) {
                entry = elementData[i];
                if (entry != null) {
                    hashtable.elementData[i] = (Entry<K, V>) entry.clone();
                }
            }
            return hashtable;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }

    private void computeMaxSize() {
        threshold = (int) (elementData.length * loadFactor);
    }

    public synchronized boolean contains(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }

        for (int i = elementData.length; --i >= 0;) {
            Entry<K, V> entry = elementData[i];
            while (entry != null) {
                if (entry.value.equals(value)) {
                    return true;
                }
                entry = entry.next;
            }
        }
        return false;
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
        return new HashEnumIterator<>(entry -> entry.value, true);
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
                Hashtable.this.clear();
            }

            @Override
            public boolean remove(Object object) {
                Entry<K, V> entry = findMapping(object, true);
                if (entry == null) {
                    return false;
                }
                unlink(entry);
                return true;
            }

            @Override
            public boolean contains(Object object) {
                return findMapping(object, false) != null;
            }

            @Override
            public Iterator<Map.Entry<K, V>> iterator() {
                return new HashIterator<>(entry -> entry);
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

    // The entry of the key, and of the value unless that is ANY, or null. A miss walks again when
    // equals() gave the bucket a new head or the table was replaced: a key may have joined unseen.
    final Entry<K, V> find(Object key, int hash, boolean identity, Object value) {
        for (int walk = 0; walk < MAX_WALKS; walk++) {
            Entry<K, V>[] table = elementData;
            Entry<K, V> head = table[indexOf(hash, table)];
            Entry<K, V> entry = walk(head, key, hash, identity, value);
            if (entry != null || table == elementData && table[indexOf(hash, table)] == head) {
                return entry;
            }
        }
        throw new ConcurrentModificationException();
    }

    private static int indexOf(int hash, Entry<?, ?>[] table) {
        return (hash & 0x7FFFFFFF) % table.length;
    }

    // The stored key and value are the ones asked. With identity, the key itself is not asked.
    Entry<K, V> walk(Entry<K, V> entry, Object key, int hash, boolean identity, Object value) {
        for (; entry != null; entry = entry.next) {
            if (entry.hashcode == hash && (identity && entry.key == key || entry.key.equals(key))) {
                V held = entry.value;
                // A value that differs does not end the walk. An entry removed meanwhile has none.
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

    // The entry that entrySet() is asked about, or is asked to remove.
    Entry<K, V> findMapping(Object object, boolean removing) {
        if (!(object instanceof Map.Entry<?, ?> other)) {
            return null;
        }
        Object key = other.getKey();
        return find(key, key.hashCode(), false, other.getValue());
    }

    // Called before an iterator removes an entry.
    void removingByIterator(Entry<K, V> entry) {
    }

    /**
     * Finds the entry for {@code key} without the lock. When another task changes the table while
     * a key's {@code equals} has switched away, the walk starts again, so the answer is one the table
     * held at some point.
     */
    Entry<K, V> readEntry(Object key) {
        if (!Threads.cooperative()) {
            return getEntry(key);
        }
        int hash = key.hashCode();
        while (true) {
            int seen = modCount;
            Entry<K, V>[] table = elementData;
            Entry<K, V> entry = walk(table[indexOf(hash, table)], key, hash, false, ANY);
            if (seen == modCount && table == elementData) {
                return entry;
            }
        }
    }

    /**
     * Whether some entry holds {@code value}, read without the lock as {@link #readEntry} reads. It
     * asks the argument's {@code equals}, as the JVM's Properties does.
     */
    boolean readContains(Object value) {
        Objects.requireNonNull(value);
        while (true) {
            int seen = modCount;
            boolean found = holds(value);
            if (!Threads.cooperative() || seen == modCount) {
                return found;
            }
        }
    }

    private boolean holds(Object value) {
        for (int i = elementData.length; --i >= 0;) {
            for (Entry<K, V> entry = elementData[i]; entry != null; entry = entry.next) {
                // An entry that holds the argument itself is found without asking equals.
                if (entry.value == value || value.equals(entry.value)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public synchronized int hashCode() {
        int result = 0;
        Iterator<Map.Entry<K, V>> it = entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<K, V> entry = it.next();
            Object key = entry.getKey();
            if (key == this) {
                continue;
            }
            if (entry.getValue() == this) {
                continue;
            }
            result += entry.hashCode();
        }
        return result;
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
                Hashtable.this.clear();
            }

            @Override
            public boolean remove(Object key) {
                return Hashtable.this.remove(key) != null;
            }

            @SuppressWarnings("unchecked")
            @Override
            public Iterator<K> iterator() {
                if (this.size() == 0) {
                    return (Iterator<K>) EMPTY_ITERATOR;
                }
                return new HashEnumIterator<>(entry -> entry.key);
            }
        }, this);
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
            Entry<K, V> entry = find(key, hash, false, ANY);
            if (entry == null) {
                add(key, value, hash);
                return null;
            }
            V result = entry.value;
            entry.value = value;
            return result;
        }
        throw new NullPointerException();
    }

    // Adds a key just missed. Growth asks for its hash code again and keeps that (HashtableCalls).
    private void add(K key, V value, int hash) {
        if (elementCount >= threshold) {
            modCount++;
            rehash();
            int seen = modCount;
            hash = key.hashCode();
            if (seen != modCount) {
                // hashCode() changed the table, and may have added the key.
                Entry<K, V> entry = find(key, hash, false, ANY);
                if (entry != null) {
                    entry.value = value;
                    return;
                }
            }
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
    }

    // Takes an entry out of the table, unless equals() or a function already has.
    private void unlink(Entry<K, V> removed) {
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
                entry.value = null;
                return;
            }
        }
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
        Entry<K, V> entry = findToAdd(key, hash);
        if (entry != null) {
            return entry.value;
        }
        add(key, value, hash);
        return null;
    }

    @Override
    public synchronized boolean remove(Object key, Object value) {
        Objects.requireNonNull(value);
        Entry<K, V> entry = find(key, key.hashCode(), false, value);
        if (entry == null) {
            return false;
        }
        unlink(entry);
        return true;
    }

    @Override
    public synchronized boolean replace(K key, V oldValue, V newValue) {
        Objects.requireNonNull(oldValue);
        Objects.requireNonNull(newValue);
        Entry<K, V> entry = getEntry(key);
        if (entry != null && valueMatches(entry.value, oldValue)) {
            entry.value = newValue;
            return true;
        }
        return false;
    }

    boolean valueMatches(V held, Object value) {
        return held != null && held.equals(value);
    }

    @Override
    public synchronized V replace(K key, V value) {
        Objects.requireNonNull(value);
        Entry<K, V> entry = getEntry(key);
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
        Entry<K, V> entry = findToAdd(key, hash);
        if (entry != null) {
            return entry.value;
        }
        int seen = modCount;
        V value = mappingFunction.apply(key);
        checkModification(seen);
        if (value != null) {
            add(key, value, hash);
        }
        return value;
    }

    @Override
    public synchronized V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        Entry<K, V> entry = getEntry(key);
        if (entry == null) {
            return null;
        }
        int seen = modCount;
        V value = remappingFunction.apply(key, entry.value);
        checkModification(seen);
        if (value == null) {
            unlink(entry);
        } else {
            entry.value = value;
        }
        return value;
    }

    @Override
    public synchronized V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        int hash = key.hashCode();
        Entry<K, V> entry = find(key, hash, true, ANY);
        int seen = modCount;
        V value = remappingFunction.apply(key, entry == null ? null : entry.value);
        checkModification(seen);
        if (value == null) {
            if (entry != null) {
                unlink(entry);
            }
        } else if (entry != null) {
            entry.value = value;
        } else {
            add(key, value, hash);
        }
        return value;
    }

    // brolgac: unlike Map's default, a null value is accepted.
    @Override
    public synchronized V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        int hash = key.hashCode();
        Entry<K, V> entry = find(key, hash, false, ANY);
        V newValue;
        if (entry == null) {
            newValue = value;
        } else {
            int seen = modCount;
            newValue = remappingFunction.apply(entry.value, value);
            checkModification(seen);
        }
        if (newValue == null) {
            if (entry != null) {
                unlink(entry);
            }
        } else if (entry != null) {
            entry.value = newValue;
        } else {
            add(key, newValue, hash);
        }
        return newValue;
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

    private void checkModification(int seen) {
        if (modCount != seen) {
            throw new ConcurrentModificationException();
        }
    }

    @Override
    public synchronized V remove(Object key) {
        Entry<K, V> entry = getEntry(key);
        if (entry == null) {
            return null;
        }
        V result = entry.value;
        unlink(entry);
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

    @Override
    public Collection<V> values() {
        return new SynchronizedCollections.OfCollection<>(new AbstractCollection<V>() {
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
                Hashtable.this.clear();
            }

            @Override
            public Iterator<V> iterator() {
                return new HashIterator<>(entry -> entry.value);
            }
        }, this);
    }
}
