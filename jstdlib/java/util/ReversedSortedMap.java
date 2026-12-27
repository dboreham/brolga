package java.util;

/**
 * The view {@link SortedMap#reversed()} returns: the map's entries in the opposite order, read and
 * written through the map's own public methods, so a wrapper's locks and checks apply to every call.
 * Making the view asks the map for its comparator once. A range of the view, made by its
 * {@code headMap}, {@code tailMap} or {@code subMap}, keeps its bounds in the view's order: the low
 * bound included, the high bound excluded. A bound of a range made from a range lies inside it, so
 * the excluded high bound is refused. The view of the whole map takes any bound, because the map may
 * itself be a range whose bounds the view cannot see.
 */
final class ReversedSortedMap<K, V> extends AbstractMap<K, V> implements SortedMap<K, V> {
    /** Stands for no key, since a key may be null. */
    private static final Object NONE = new Object();

    private final SortedMap<K, V> base;
    private final Comparator<? super K> order;
    private final boolean hasLow;
    private final K low;
    private final boolean hasHigh;
    private final K high;

    ReversedSortedMap(SortedMap<K, V> base) {
        this(base, Collections.reverseOrder(base.comparator()), false, null, false, null);
    }

    private ReversedSortedMap(SortedMap<K, V> base, Comparator<? super K> order, boolean hasLow, K low,
            boolean hasHigh, K high) {
        this.base = base;
        this.order = order;
        this.hasLow = hasLow;
        this.low = low;
        this.hasHigh = hasHigh;
        this.high = high;
    }

    private boolean ranged() {
        return hasLow || hasHigh;
    }

    @SuppressWarnings("unchecked")
    private boolean inRange(Object key) {
        K k = (K) key;
        return (!hasLow || order.compare(k, low) >= 0) && (!hasHigh || order.compare(k, high) < 0);
    }

    /**
     * The view's first key, or NONE: the map's greatest key not after the low bound. The map is asked
     * for a range only when the low bound lies between two of its keys, since it may be a range
     * itself and refuse a bound outside its own.
     */
    private Object first() {
        if (base.isEmpty()) {
            return NONE;
        }
        K key = base.lastKey();
        if (hasLow && order.compare(low, key) > 0) {
            if (order.compare(low, base.firstKey()) > 0) {
                return NONE;
            }
            if (!base.containsKey(low)) {
                return withinHigh(below(low));
            }
            key = low;
        }
        return withinHigh(key);
    }

    /** The view's key after this one, or NONE: the map's greatest key before it, if still in range. */
    @SuppressWarnings("unchecked")
    private Object after(Object key) {
        return withinHigh(below((K) key));
    }

    /** The map's greatest key before this one, or NONE. The key is one the map's range holds. */
    private Object below(K key) {
        SortedMap<K, V> head = base.headMap(key);
        return head.isEmpty() ? NONE : head.lastKey();
    }

    @SuppressWarnings("unchecked")
    private Object withinHigh(Object key) {
        return key != NONE && hasHigh && order.compare((K) key, high) >= 0 ? NONE : key;
    }

    @SuppressWarnings("unchecked")
    private static <K> K orThrow(Object key) {
        if (key == NONE) {
            throw new NoSuchElementException();
        }
        return (K) key;
    }

    @Override
    public Comparator<? super K> comparator() {
        return order;
    }

    @Override
    public SortedMap<K, V> reversed() {
        return ranged() ? SortedMap.super.reversed() : base;
    }

    @Override
    public K firstKey() {
        if (!ranged()) {
            return base.lastKey();
        }
        return orThrow(first());
    }

    @Override
    public K lastKey() {
        if (!ranged()) {
            return base.firstKey();
        }
        K last = orThrow(first());
        for (Object key = after(last); key != NONE; key = after(key)) {
            last = orThrow(key);
        }
        return last;
    }

    @Override
    public SortedMap<K, V> subMap(K fromKey, K toKey) {
        if (!inRange(fromKey) || !inRange(toKey) || order.compare(fromKey, toKey) > 0) {
            throw new IllegalArgumentException();
        }
        return new ReversedSortedMap<>(base, order, true, fromKey, true, toKey);
    }

    @Override
    public SortedMap<K, V> headMap(K toKey) {
        if (!inRange(toKey)) {
            throw new IllegalArgumentException();
        }
        return new ReversedSortedMap<>(base, order, hasLow, low, true, toKey);
    }

    @Override
    public SortedMap<K, V> tailMap(K fromKey) {
        if (!inRange(fromKey)) {
            throw new IllegalArgumentException();
        }
        return new ReversedSortedMap<>(base, order, true, fromKey, hasHigh, high);
    }

    @Override
    public int size() {
        if (!ranged()) {
            return base.size();
        }
        int size = 0;
        for (Object key = first(); key != NONE; key = after(key)) {
            size++;
        }
        return size;
    }

    @Override
    public boolean isEmpty() {
        return ranged() ? first() == NONE : base.isEmpty();
    }

    @Override
    public boolean containsKey(Object key) {
        return (!ranged() || inRange(key)) && base.containsKey(key);
    }

    @Override
    public V get(Object key) {
        return !ranged() || inRange(key) ? base.get(key) : null;
    }

    @Override
    public V put(K key, V value) {
        if (ranged() && !inRange(key)) {
            throw new IllegalArgumentException();
        }
        return base.put(key, value);
    }

    // The view of the whole map hands the argument to the map, so a checked map refuses it whole
    // (fixture CheckedMapEntries, "putAll").
    @Override
    public void putAll(Map<? extends K, ? extends V> m) {
        if (ranged()) {
            super.putAll(m);
        } else {
            base.putAll(m);
        }
    }

    @Override
    public V remove(Object key) {
        return !ranged() || inRange(key) ? base.remove(key) : null;
    }

    @Override
    public void clear() {
        if (!ranged()) {
            base.clear();
        } else {
            super.clear();
        }
    }

    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<Map.Entry<K, V>> iterator() {
                return new Iterator<>() {
                    private Object last = NONE;
                    private boolean removable;

                    /** The key after the last one returned, read from the map as it is now. */
                    private Object upcoming() {
                        return last == NONE ? first() : after(last);
                    }

                    @Override
                    public boolean hasNext() {
                        return upcoming() != NONE;
                    }

                    @Override
                    public Map.Entry<K, V> next() {
                        K key = orThrow(upcoming());
                        last = key;
                        removable = true;
                        return new Entry(key);
                    }

                    @Override
                    public void remove() {
                        if (!removable) {
                            throw new IllegalStateException();
                        }
                        removable = false;
                        base.remove(last);
                    }
                };
            }

            @Override
            public int size() {
                return ReversedSortedMap.this.size();
            }

            @Override
            public boolean isEmpty() {
                return ReversedSortedMap.this.isEmpty();
            }
        };
    }

    /** An entry of the view: its value is read from and written to the map. */
    private final class Entry implements Map.Entry<K, V> {
        private final K key;

        Entry(K key) {
            this.key = key;
        }

        @Override
        public K getKey() {
            return key;
        }

        @Override
        public V getValue() {
            return base.get(key);
        }

        @Override
        public V setValue(V value) {
            return base.put(key, value);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Map.Entry<?, ?> e && Objects.equals(key, e.getKey())
                    && Objects.equals(getValue(), e.getValue());
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(key) ^ Objects.hashCode(getValue());
        }

        @Override
        public String toString() {
            return key + "=" + getValue();
        }
    }

    @Override
    boolean __jrtRemovesByKey() {
        return true;
    }
}
