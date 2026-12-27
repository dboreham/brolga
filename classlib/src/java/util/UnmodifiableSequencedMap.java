/*
 *  Copyright 2026 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TUnmodifiableSequencedMap to java.util.UnmodifiableSequencedMap,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;


class UnmodifiableSequencedMap<K, V> extends UnmodifiableMap<K, V> implements SequencedMap<K, V> {
    private SequencedSet<K> sequencedKeys;
    private SequencedCollection<V> sequencedValueView;
    private SequencedSet<Entry<K, V>> sequencedEntries;

    UnmodifiableSequencedMap(SequencedMap<? extends K, ? extends V> underlyingMap) {
        super(underlyingMap);
    }

    private SequencedMap<? extends K, ? extends V> underlyingSequencedMap() {
        return (SequencedMap<? extends K, ? extends V>) underlyingMap;
    }

    // brolgac: removeFirst and removeLast of the views of a sorted wrapper report an empty view with
    // NoSuchElementException before refusing. The navigable wrapper's views refuse at once.
    private boolean emptyViewReportsAbsence() {
        return this instanceof SortedMap && !(this instanceof NavigableMap);
    }

    @Override
    public SequencedMap<K, V> reversed() {
        return new UnmodifiableSequencedMap<>(underlyingSequencedMap().reversed());
    }

    // Views of their own: keySet(), values() and entrySet() stay plain, as on the JVM (fixture
    // SortedMapViewKinds).
    @Override
    public SequencedSet<K> sequencedKeySet() {
        if (sequencedKeys == null) {
            sequencedKeys = new UnmodifiableSequencedSet<>(underlyingSequencedMap().sequencedKeySet(),
                    emptyViewReportsAbsence());
        }
        return sequencedKeys;
    }

    @Override
    public SequencedCollection<V> sequencedValues() {
        if (sequencedValueView == null) {
            sequencedValueView = new UnmodifiableSequencedCollection<>(
                    underlyingSequencedMap().sequencedValues(), emptyViewReportsAbsence());
        }
        return sequencedValueView;
    }

    @Override
    public SequencedSet<Entry<K, V>> sequencedEntrySet() {
        if (sequencedEntries == null) {
            sequencedEntries = new UnmodifiableSequencedEntrySet<>(
                    underlyingSequencedMap().sequencedEntrySet(), emptyViewReportsAbsence());
        }
        return sequencedEntries;
    }

    @Override
    public Entry<K, V> firstEntry() {
        var entry = underlyingSequencedMap().firstEntry();
        return entry != null ? UnmodifiableEntrySet.wrap(entry) : null;
    }

    @Override
    public Entry<K, V> lastEntry() {
        var entry = underlyingSequencedMap().lastEntry();
        return entry != null ? UnmodifiableEntrySet.wrap(entry) : null;
    }

    @Override
    public Entry<K, V> pollFirstEntry() {
        throw new UnsupportedOperationException();
    }

    @Override
    public Entry<K, V> pollLastEntry() {
        throw new UnsupportedOperationException();
    }

    @Override
    public V putFirst(K k, V v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public V putLast(K k, V v) {
        throw new UnsupportedOperationException();
    }
}
