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
 *  Changed by the brolgac project: renamed from TeaVM's TUnmodifiableEntrySet to java.util.UnmodifiableEntrySet,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.stream.StreamSupport;
import java.util.stream.Stream;
import java.util.function.Consumer;

class UnmodifiableEntrySet<K, V> extends UnmodifiableSet<Map.Entry<K, V>> {
    UnmodifiableEntrySet(Set<? extends Map.Entry<? extends K, ? extends V>> underlyingSet) {
        super(cast(underlyingSet));
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Set<? extends Map.Entry<K, V>> cast(
            Set<? extends Map.Entry<? extends K, ? extends V>> set) {
        return (Set<? extends Map.Entry<K, V>>) (Set<?>) set;
    }

    /** A copy, for the methods that return a single entry. */
    static <K, V> Map.Entry<K, V> wrap(Map.Entry<? extends K, ? extends V> entry) {
        return new AbstractMap.SimpleImmutableEntry<>(entry);
    }

    // brolgac: iteration hands out views, so a retained entry follows the map's own.
    private static final class ReadOnly<K, V> implements Map.Entry<K, V> {
        private final Map.Entry<K, V> entry;

        ReadOnly(Map.Entry<K, V> entry) {
            this.entry = entry;
        }

        @Override
        public K getKey() {
            return entry.getKey();
        }

        @Override
        public V getValue() {
            return entry.getValue();
        }

        @Override
        public V setValue(V value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean equals(Object o) {
            if (o == this) {
                return true;
            }
            if (!(o instanceof Map.Entry<?, ?> other)) {
                return false;
            }
            Object key = entry.getKey();
            if (!(key == null ? other.getKey() == null : key.equals(other.getKey()))) {
                return false;
            }
            Object value = entry.getValue();
            return value == null ? other.getValue() == null : value.equals(other.getValue());
        }

        @Override
        public int hashCode() {
            return entry.hashCode();
        }

        @Override
        public String toString() {
            return entry.toString();
        }
    }

    // brolgac: the underlying set is asked only contains, of a read-only view, so a caller's equals
    // gets no entry it could write to (fixture UnmodifiableMapViews).
    @SuppressWarnings("unchecked")
    @Override
    public boolean contains(Object o) {
        return o instanceof Map.Entry<?, ?> entry
                && underlyingCollection.contains(new ReadOnly<>((Map.Entry<K, V>) entry));
    }

    @Override
    public boolean containsAll(Collection<?> c) {
        for (Object o : c) {
            if (!contains(o)) {
                return false;
            }
        }
        return true;
    }

    // brolgac: unlike the other sets' equals, this one lets an element's exception out
    // (CollectionEqualsForeign).
    @Override
    public boolean equals(Object o) {
        return o == this || o instanceof Set<?> other && other.size() == size() && containsAll(other);
    }

    @Override
    public int hashCode() {
        return super.hashCode();
    }

    // brolgac: the underlying spliterator, handing out read-only entries.
    @Override
    public Spliterator<Map.Entry<K, V>> spliterator() {
        return new Wrapping<>(super.spliterator());
    }

    @Override
    public Stream<Map.Entry<K, V>> stream() {
        return StreamSupport.stream(spliterator(), false);
    }

    @Override
    public Stream<Map.Entry<K, V>> parallelStream() {
        return StreamSupport.stream(spliterator(), true);
    }

    private static final class Wrapping<K, V> implements Spliterator<Map.Entry<K, V>> {
        private final Spliterator<Map.Entry<K, V>> base;

        Wrapping(Spliterator<Map.Entry<K, V>> base) {
            this.base = base;
        }

        @Override
        public boolean tryAdvance(Consumer<? super Map.Entry<K, V>> action) {
            Objects.requireNonNull(action);
            return base.tryAdvance(entry -> action.accept(new ReadOnly<>(entry)));
        }

        @Override
        public void forEachRemaining(Consumer<? super Map.Entry<K, V>> action) {
            Objects.requireNonNull(action);
            base.forEachRemaining(entry -> action.accept(new ReadOnly<>(entry)));
        }

        @Override
        public Spliterator<Map.Entry<K, V>> trySplit() {
            Spliterator<Map.Entry<K, V>> part = base.trySplit();
            return part == null ? null : new Wrapping<>(part);
        }

        @Override
        public long estimateSize() {
            return base.estimateSize();
        }

        @Override
        public int characteristics() {
            return base.characteristics();
        }

        @Override
        public Comparator<? super Map.Entry<K, V>> getComparator() {
            return base.getComparator();
        }
    }

    @Override
    public Iterator<Map.Entry<K, V>> iterator() {
        var it = underlyingCollection.iterator();
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return it.hasNext();
            }

            @Override
            public Map.Entry<K, V> next() {
                return new ReadOnly<>(it.next());
            }

            @Override
            public void remove() {
                throw new UnsupportedOperationException();
            }
        };
    }
}
