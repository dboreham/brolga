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
 *  Changed by the brolgac project: renamed from TeaVM's TLinkedHashMapValues to java.util.LinkedHashMapValues,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Consumer;

class LinkedHashMapValues<V> extends AbstractCollection<V> implements SequencedCollection<V> {
    private final LinkedHashMap<?, V> base;
    private final boolean reversed;

    LinkedHashMapValues(LinkedHashMap<?, V> base, boolean reversed) {
        this.base = base;
        this.reversed = reversed;
    }

    @Override
    public final int size() {
        return base.size();
    }

    @Override
    public final void clear() {
        base.clear();
    }

    @Override
    public final Iterator<V> iterator() {
        return new LinkedHashMapIterator.ValueIterator<>(base, reversed);
    }

    @Override
    public final boolean contains(Object o) {
        return base.containsValue(o);
    }

    @Override
    public final void forEach(Consumer<? super V> action) {
        Objects.requireNonNull(action);
        if (base.elementCount > 0) {
            int prevModCount = base.modCount;
            LinkedHashMap.LinkedHashMapEntry<?, V> entry = reversed ? base.tail : base.head;
            do {
                action.accept(entry.value);
                entry = reversed ? entry.chainBackward : entry.chainForward;
            } while (entry != null);
            if (base.modCount != prevModCount) {
                throw new ConcurrentModificationException();
            }
        }
    }

    @Override
    public final V getFirst() {
        return LinkedHashMap.checkNotNull(reversed ? base.tail : base.head).value;
    }

    @Override
    public final V getLast() {
        return LinkedHashMap.checkNotNull(reversed ? base.head : base.tail).value;
    }

    @Override
    public final V removeFirst() {
        HashMap.HashEntry<?, V> e = LinkedHashMap.checkNotNull(reversed ? base.tail : base.head);
        var value = e.value;
        base.removeByKey(e.key);
        return value;
    }

    @Override
    public final V removeLast() {
        HashMap.HashEntry<?, V> e = LinkedHashMap.checkNotNull(reversed ? base.head : base.tail);
        var value = e.value;
        base.removeByKey(e.key);
        return value;
    }

    @Override
    public SequencedCollection<V> reversed() {
        if (reversed) {
            return base.sequencedValues();
        } else {
            return new LinkedHashMapValues<>(base, true);
        }
    }
    @Override
    public int __jrtCharacteristics() {
        return Spliterator.ORDERED | Spliterator.SIZED | Spliterator.SUBSIZED;
    }
}
