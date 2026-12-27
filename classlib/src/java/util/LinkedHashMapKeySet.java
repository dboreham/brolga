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
 *  Changed by the brolgac project: renamed from TeaVM's TLinkedHashMapKeySet to java.util.LinkedHashMapKeySet,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Consumer;

class LinkedHashMapKeySet<K> extends AbstractSet<K> implements SequencedSet<K> {
    private final LinkedHashMap<K, ?> base;
    private final boolean reversed;

    LinkedHashMapKeySet(LinkedHashMap<K, ?> base, boolean reversed) {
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
    public final Iterator<K> iterator() {
        return new LinkedHashMapIterator.KeyIterator<>(base, reversed);
    }

    @Override
    public final boolean contains(Object o) {
        return base.containsKey(o);
    }

    @Override
    public final boolean remove(Object key) {
        // Not base.remove(key): a subclass may override it, and the JVM does not call it from here.
        // The count is no answer either where equals() changes the map.
        return base.removeByKey(key) != null;
    }

    @Override
    public final void forEach(Consumer<? super K> action) {
        Objects.requireNonNull(action);
        if (base.elementCount > 0) {
            int prevModCount = base.modCount;
            LinkedHashMap.LinkedHashMapEntry<K, ?> entry = reversed ? base.tail : base.head;
            do {
                action.accept(entry.key);
                entry = reversed ? entry.chainBackward : entry.chainForward;
            } while (entry != null);
            if (base.modCount != prevModCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    @Override
    public final K getFirst() {
        return LinkedHashMap.checkNotNull(reversed ? base.tail : base.head).key;
    }

    @Override
    public final K getLast() {
        return LinkedHashMap.checkNotNull(reversed ? base.head : base.tail).key;
    }

    @Override
    public final K removeFirst() {
        var e = LinkedHashMap.checkNotNull(reversed ? base.tail : base.head);
        base.removeByKey(e.key);
        return e.key;
    }

    @Override
    public final K removeLast() {
        var e = LinkedHashMap.checkNotNull(reversed ? base.head : base.tail);
        base.removeByKey(e.key);
        return e.key;
    }

    @Override
    public SequencedSet<K> reversed() {
        if (reversed) {
            return base.sequencedKeySet();
        } else {
            return new LinkedHashMapKeySet<>(base, true);
        }
    }
    @Override
    public int __jrtCharacteristics() {
        return Spliterator.DISTINCT | Spliterator.ORDERED | Spliterator.SIZED | Spliterator.SUBSIZED;
    }
}
