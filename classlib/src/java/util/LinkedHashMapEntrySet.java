/*
 *  Copyright 2023 ihromant.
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
 *  Changed by the brolgac project: renamed from TeaVM's TLinkedHashMapEntrySet to java.util.LinkedHashMapEntrySet,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Consumer;

class LinkedHashMapEntrySet<K, V> extends AbstractSet<Map.Entry<K, V>>
        implements SequencedSet<Map.Entry<K, V>> {
    private final LinkedHashMap<K, V> base;
    private final boolean reversed;

    LinkedHashMapEntrySet(LinkedHashMap<K, V> base, boolean reversed) {
        this.base = base;
        this.reversed = reversed;
    }

    @Override
    public final int size() {
        return base.elementCount;
    }

    @Override
    public final void clear() {
        base.clear();
    }

    @Override
    public final Iterator<Map.Entry<K, V>> iterator() {
        return new LinkedHashMapIterator.EntryIterator<>(base, reversed);
    }

    @Override
    public final boolean contains(Object o) {
        if (o instanceof Map.Entry) {
            Map.Entry<?, ?> oEntry = (Map.Entry<?, ?>) o;
            Map.Entry<K, V> entry = base.entryByKey(oEntry.getKey());
            return entry != null && Objects.equals(entry.getValue(), oEntry.getValue());
        }
        return false;
    }

    @Override
    public boolean remove(Object object) {
        if (object instanceof Map.Entry) {
            Map.Entry<?, ?> oEntry = (Map.Entry<?, ?>) object;
            // As in HashMap's entry set, both are asked before the look-up.
            Object key = oEntry.getKey();
            Object value = oEntry.getValue();
            var entry = base.entryByKey(key);
            if (entry == null || !Objects.equals(value, entry.getValue())) {
                return false;
            }
            // As in HashMap.remove(key, value).
            base.removeEntry(entry);
            return true;
        }
        return false;
    }

    @Override
    public final void forEach(Consumer<? super Map.Entry<K, V>> action) {
        Objects.requireNonNull(action);
        if (base.elementCount > 0) {
            int prevModCount = base.modCount;
            LinkedHashMap.LinkedHashMapEntry<K, V> entry = reversed ? base.tail : base.head;
            do {
                action.accept(entry);
                entry = reversed ? entry.chainBackward : entry.chainForward;
            } while (entry != null);
            if (base.modCount != prevModCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    @Override
    public final void addFirst(Map.Entry<K, V> e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public final void addLast(Map.Entry<K, V> e) {
        throw new UnsupportedOperationException();
    }

    @Override
    public final Map.Entry<K, V> getFirst() {
        return LinkedHashMap.checkNotNull(reversed ? base.tail : base.head);
    }

    @Override
    public final Map.Entry<K, V> getLast() {
        return LinkedHashMap.checkNotNull(reversed ? base.head : base.tail);
    }

    @Override
    public final Map.Entry<K, V> removeFirst() {
        var e = LinkedHashMap.checkNotNull(reversed ? base.tail : base.head);
        base.removeByKey(e.key);
        return e;
    }

    @Override
    public final Map.Entry<K, V> removeLast() {
        var e = LinkedHashMap.checkNotNull(reversed ? base.head : base.tail);
        base.removeByKey(e.key);
        return e;
    }

    @Override
    public SequencedSet<Map.Entry<K, V>> reversed() {
        return new LinkedHashMapEntrySet<>(base, !reversed);
    }
    @Override
    public int __jrtCharacteristics() {
        return Spliterator.DISTINCT | Spliterator.ORDERED | Spliterator.SIZED | Spliterator.SUBSIZED;
    }
}
