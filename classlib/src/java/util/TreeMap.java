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
 *  Changed by the brolgac project: renamed from TeaVM's TTreeMap to java.util.TreeMap,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

public class TreeMap<K, V> extends AbstractMap<K, V> implements NavigableMap<K, V>, Cloneable, Serializable {
    static class TreeNode<K, V> extends SimpleEntry<K, V> {
        TreeNode<K, V> left;
        TreeNode<K, V> right;
        int height = 1;
        int size = 1;

        TreeNode(K key) {
            super(key, null);
        }

        public TreeNode<K, V> balance() {
            int factor = factor();
            if (factor == 2) {
                if (right.factor() < 0) {
                    right = right.rotateRight();
                }
                return rotateLeft();
            } else if (factor == -2) {
                if (left.factor() > 0) {
                    left = left.rotateLeft();
                }
                return rotateRight();
            } else {
                return this;
            }
        }

        public int factor() {
            return (right != null ? right.height : 0) - (left != null ? left.height : 0);
        }

        public TreeNode<K, V> rotateRight() {
            TreeNode<K, V> left = this.left;
            this.left = left.right;
            left.right = this;
            fix();
            left.fix();
            return left;
        }

        public TreeNode<K, V> rotateLeft() {
            TreeNode<K, V> right = this.right;
            this.right = right.left;
            right.left = this;
            fix();
            right.fix();
            return right;
        }

        public void fix() {
            height = Math.max(right != null ? right.height : 0, left != null ? left.height : 0) + 1;
            size = 1;
            if (left != null) {
                size += left.size;
            }
            if (right != null) {
                size += right.size;
            }
        }

        public TreeNode<K, V> forward(boolean reverse) {
            return !reverse ? left : right;
        }

        public TreeNode<K, V> down(boolean reverse) {
            return !reverse ? right : left;
        }
    }

    private static <K, V> Map.Entry<K, V> clone(Map.Entry<K, V> entry) {
        return entry == null ? null : new AbstractMap.SimpleImmutableEntry<>(entry);
    }

    TreeNode<K, V> root;
    private Comparator<? super K> comparator;
    private Comparator<? super K> originalComparator;
    private Comparator<? super K> revertedComparator;
    private int modCount;
    private EntrySet<K, V> cachedEntrySet;
    private NavigableKeySet<K, V> cachedNavigableKeySet;

    public TreeMap() {
        this((Comparator<? super K>) null);
    }

    public TreeMap(Comparator<? super K> comparator) {
        this.originalComparator = comparator;
        if (comparator == null) {
            comparator = NaturalOrder.instance();
        }
        this.comparator = comparator;
    }

    /** Inserts each entry, so every key is checked against natural ordering and equal keys collapse. */
    public TreeMap(Map<? extends K, ? extends V> m) {
        this((Comparator<? super K>) null);
        for (Map.Entry<? extends K, ? extends V> entry : m.entrySet()) {
            insert(entry.getKey(), entry.getValue());
        }
    }

    public TreeMap(SortedMap<K, ? extends V> m) {
        this(m.comparator());
        @SuppressWarnings("unchecked")
        Entry<K, V>[] entries = (Entry<K, V>[]) new Entry<?, ?>[m.size()];
        entries = m.entrySet().toArray(entries);
        fillMap(entries);
    }

    private void ensureRevertedComparator() {
        if (revertedComparator == null) {
            revertedComparator = Collections.reverseOrder(originalComparator);
        }
    }

    private void fillMap(Entry<? extends K, ? extends V>[] entries) {
        root = createNode(entries, 0, entries.length - 1);
    }

    private TreeNode<K, V> createNode(Entry<? extends K, ? extends V>[] entries, int l, int u) {
        if (l > u) {
            return null;
        }
        int mid = (l + u) >>> 1;
        Entry<? extends K, ? extends V> entry = entries[mid];
        TreeNode<K, V> node = new TreeNode<>(entry.getKey());
        node.setValue(entry.getValue());
        node.left = createNode(entries, l, mid - 1);
        node.right = createNode(entries, mid + 1, u);
        node.fix();
        return node;
    }

    @Override
    public V get(Object key) {
        TreeNode<?, V> node = findExact(key);
        return node != null ? node.getValue() : null;
    }

    @Override
    public V put(K key, V value) {
        return insert(key, value);
    }

    private V insert(K key, V value) {
        // The first key is compared with itself, so a key the ordering rejects throws before it is stored.
        if (root == null) {
            comparator.compare(key, key);
        }
        int sizeBefore = root != null ? root.size : 0;
        root = getOrCreateNode(root, key);
        TreeNode<?, V> node = findExact(key);
        V old = node.setValue(value);
        // Replacing the value of a present key is not a structural change.
        if (root.size != sizeBefore) {
            modCount++;
        }
        return old;
    }

    @Override
    public V remove(Object key) {
        TreeNode<?, V> node = findExact(key);
        if (node == null) {
            return null;
        }
        delete(key);
        return node.getValue();
    }

    private void delete(Object key) {
        root = deleteNode(root, key);
        modCount++;
    }

    @Override
    public void clear() {
        root = null;
        modCount++;
    }

    @Override
    public boolean containsKey(Object key) {
        return findExact(key) != null;
    }

    // brolgac: asks the expected value about the stored one, where Map's default asks the stored.
    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        @SuppressWarnings("unchecked")
        TreeNode<K, V> node = (TreeNode<K, V>) findExact(key);
        if (node == null || !Objects.equals(oldValue, node.getValue())) {
            return false;
        }
        node.setValue(newValue);
        return true;
    }

    // brolgac: the operations below act on the tree and call no method a subclass can override, as
    // on the JVM. A callback that adds or removes a key makes them throw before they store anything,
    // except replaceAll, which has stored by then (tests/fixtures/TreeMapCallbackCompare.java).

    // An empty map compares nothing before the callback runs, so a key its ordering rejects throws
    // only if there is a value to store (tests/fixtures/TreeMapCallbackCompare.java).
    @SuppressWarnings("unchecked")
    private TreeNode<K, V> lookup(K key) {
        return root == null ? null : (TreeNode<K, V>) findExact(key);
    }

    private void checkUnchanged(int expected) {
        if (modCount != expected) {
            throw new ConcurrentModificationException();
        }
    }

    private void store(TreeNode<K, V> node, K key, V value) {
        if (node != null) {
            node.setValue(value);
        } else {
            insert(key, value);
        }
    }

    @Override
    public V putIfAbsent(K key, V value) {
        TreeNode<K, V> node = lookup(key);
        V old = node == null ? null : node.getValue();
        if (old == null) {
            store(node, key, value);
        }
        return old;
    }

    @Override
    @SuppressWarnings("unchecked")
    public V replace(K key, V value) {
        TreeNode<K, V> node = (TreeNode<K, V>) findExact(key);
        return node == null ? null : node.setValue(value);
    }

    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
        Objects.requireNonNull(mappingFunction);
        TreeNode<K, V> node = lookup(key);
        if (node != null && node.getValue() != null) {
            return node.getValue();
        }
        int expected = modCount;
        V value = mappingFunction.apply(key);
        checkUnchanged(expected);
        if (value != null) {
            store(node, key, value);
        }
        return value;
    }

    @Override
    @SuppressWarnings("unchecked")
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        TreeNode<K, V> node = (TreeNode<K, V>) findExact(key);
        if (node == null || node.getValue() == null) {
            return null;
        }
        int expected = modCount;
        V value = remappingFunction.apply(key, node.getValue());
        checkUnchanged(expected);
        if (value != null) {
            node.setValue(value);
        } else {
            delete(key);
        }
        return value;
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        TreeNode<K, V> node = lookup(key);
        int expected = modCount;
        V value = remappingFunction.apply(key, node == null ? null : node.getValue());
        checkUnchanged(expected);
        if (value != null) {
            store(node, key, value);
        } else if (node != null) {
            delete(key);
        }
        return value;
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        Objects.requireNonNull(remappingFunction);
        Objects.requireNonNull(value);
        TreeNode<K, V> node = lookup(key);
        V result = value;
        if (node != null && node.getValue() != null) {
            int expected = modCount;
            result = remappingFunction.apply(node.getValue(), value);
            checkUnchanged(expected);
        }
        if (result != null) {
            store(node, key, result);
        } else {
            delete(key);
        }
        return result;
    }

    @Override
    public void forEach(BiConsumer<? super K, ? super V> action) {
        Objects.requireNonNull(action);
        int expected = modCount;
        for (Iterator<Entry<K, V>> it = inOrder(); it.hasNext();) {
            Entry<K, V> entry = it.next();
            action.accept(entry.getKey(), entry.getValue());
            checkUnchanged(expected);
        }
    }

    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        int expected = modCount;
        for (Iterator<Entry<K, V>> it = inOrder(); it.hasNext();) {
            Entry<K, V> entry = it.next();
            entry.setValue(function.apply(entry.getKey(), entry.getValue()));
            checkUnchanged(expected);
        }
    }

    private Iterator<Entry<K, V>> inOrder() {
        return new EntryIterator<>(this, pathToFirst(false), null, false, false, false);
    }

    @SuppressWarnings("unchecked")
    final TreeNode<?, V> findExact(Object key) {
        // Natural ordering refuses a null or incomparable key even when there is nothing to compare.
        if (originalComparator == null) {
            Objects.requireNonNull((Comparable<?>) key);
        }
        TreeNode<K, V> node = root;
        while (node != null) {
            int order = comparator.compare((K) key, node.getKey());
            if (order == 0) {
                return node;
            }
            node = order < 0 ? node.left : node.right;
        }
        return null;
    }

    /** Whether key is outside a range at the end given, which is its upper one or its lower one. */
    @SuppressWarnings("unchecked")
    final boolean isOutside(Object key, K end, boolean included, boolean upper) {
        int order = comparator.compare((K) key, end);
        if (order == 0) {
            return !included;
        }
        return order > 0 == upper;
    }

    TreeNode<K, V> findExactOrNext(Object key, boolean reverse) {
        TreeNode<K, V> node = root;
        TreeNode<K, V> lastForward = null;
        while (node != null) {
            @SuppressWarnings("unchecked")
            int cmp = comparator.compare((K) key, node.getKey());
            if (reverse) {
                cmp = -Integer.signum(cmp);
            }
            if (cmp == 0) {
                return node;
            } else if (cmp < 0) {
                lastForward = node;
                node = node.forward(reverse);
            } else {
                node = node.down(reverse);
            }
        }
        return lastForward;
    }

    TreeNode<K, V>[] pathToExactOrNext(Object key, boolean reverse) {
        @SuppressWarnings("unchecked")
        TreeNode<K, V>[] path = (TreeNode<K, V>[]) new TreeNode<?, ?>[height()];
        int depth = 0;
        TreeNode<K, V> node = root;
        while (node != null) {
            @SuppressWarnings("unchecked")
            int cmp = comparator.compare((K) key, node.getKey());
            if (reverse) {
                cmp = -Integer.signum(cmp);
            }
            if (cmp == 0) {
                path[depth++] = node;
                break;
            } else if (cmp < 0) {
                path[depth++] = node;
                node = node.forward(reverse);
            } else {
                node = node.down(reverse);
            }
        }
        return Arrays.copyOf(path, depth);
    }

    TreeNode<K, V> findNext(Object key, boolean reverse) {
        TreeNode<K, V> node = root;
        TreeNode<K, V> lastForward = null;
        while (node != null) {
            @SuppressWarnings("unchecked")
            int cmp = comparator.compare((K) key, node.getKey());
            if (reverse) {
                cmp = -Integer.signum(cmp);
            }
            if (cmp < 0) {
                lastForward = node;
                node = node.forward(reverse);
            } else {
                node = node.down(reverse);
            }
        }
        return lastForward;
    }

    TreeNode<K, V>[] pathToNext(Object key, boolean reverse) {
        @SuppressWarnings("unchecked")
        TreeNode<K, V>[] path = (TreeNode<K, V>[]) new TreeNode<?, ?>[height()];
        int depth = 0;
        TreeNode<K, V> node = root;
        while (node != null) {
            @SuppressWarnings("unchecked")
            int cmp = comparator.compare((K) key, node.getKey());
            if (reverse) {
                cmp = -Integer.signum(cmp);
            }
            if (cmp < 0) {
                path[depth++] = node;
                node = node.forward(reverse);
            } else {
                node = node.down(reverse);
            }
        }
        return Arrays.copyOf(path, depth);
    }

    TreeNode<K, V>[] pathToFirst(boolean reverse) {
        @SuppressWarnings("unchecked")
        TreeNode<K, V>[] path = (TreeNode<K, V>[]) new TreeNode<?, ?>[height()];
        int depth = 0;
        TreeNode<K, V> node = root;
        while (node != null) {
            path[depth++] = node;
            node = node.forward(reverse);
        }
        return Arrays.copyOf(path, depth);
    }

    private TreeNode<K, V> getOrCreateNode(TreeNode<K, V> root, K key) {
        if (root == null) {
            return new TreeNode<>(key);
        }
        int cmp = comparator.compare(key, root.getKey());
        if (cmp == 0) {
            return root;
        } else if (cmp < 0) {
            root.left = getOrCreateNode(root.left, key);
        } else {
            root.right = getOrCreateNode(root.right, key);
        }
        root.fix();
        return root.balance();
    }

    private TreeNode<K, V> deleteNode(TreeNode<K, V> root, Object key) {
        if (root == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        int cmp = comparator.compare((K) key, root.getKey());
        if (cmp < 0) {
            root.left = deleteNode(root.left, key);
        } else if (cmp > 0) {
            root.right = deleteNode(root.right, key);
        } else if (root.right == null) {
            return root.left;
        } else {
            TreeNode<K, V> left = root.left;
            TreeNode<K, V> right = root.right;
            TreeNode<K, V> min = right;
            @SuppressWarnings("unchecked")
            TreeNode<K, V>[] pathToMin = (TreeNode<K, V>[]) new TreeNode<?, ?>[right.height];
            int minDepth = 0;
            while (min.left != null) {
                pathToMin[minDepth++] = min;
                min = min.left;
            }
            right = min.right;
            while (minDepth > 0) {
                TreeNode<K, V> node = pathToMin[--minDepth];
                node.left = right;
                node.fix();
                node = node.balance();
                right = node;
            }
            min.right = right;
            min.left = left;
            root = min;
            root.fix();
        }
        root.fix();
        return root.balance();
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        if (cachedEntrySet == null) {
            cachedEntrySet = new EntrySet<>(this, null, true, false, null, true, false, false);
        }
        return cachedEntrySet;
    }

    @Override
    public Comparator<? super K> comparator() {
        return originalComparator;
    }

    @Override
    public SortedMap<K, V> subMap(K fromKey, K toKey) {
        return subMap(fromKey, true, toKey, false);
    }

    @Override
    public SortedMap<K, V> headMap(K toKey) {
        return headMap(toKey, false);
    }

    @Override
    public SortedMap<K, V> tailMap(K fromKey) {
        return tailMap(fromKey, true);
    }

    @Override
    public K firstKey() {
        TreeNode<K, V> node = firstNode(false);
        if (node == null) {
            throw new NoSuchElementException();
        }
        return node.getKey();
    }

    @Override
    public K lastKey() {
        TreeNode<K, V> node = firstNode(true);
        if (node == null) {
            throw new NoSuchElementException();
        }
        return node.getKey();
    }

    @Override
    public Entry<K, V> lowerEntry(K key) {
        return clone(findNext(key, true));
    }

    @Override
    public K lowerKey(K key) {
        TreeNode<K, V> node = findNext(key, true);
        return node != null ? node.getKey() : null;
    }

    @Override
    public Entry<K, V> floorEntry(K key) {
        return clone(findExactOrNext(key, true));
    }

    @Override
    public K floorKey(K key) {
        TreeNode<K, V> node = findExactOrNext(key, true);
        return node != null ? node.getKey() : null;
    }

    @Override
    public Entry<K, V> ceilingEntry(K key) {
        return clone(findExactOrNext(key, false));
    }

    @Override
    public K ceilingKey(K key) {
        TreeNode<K, V> node = findExactOrNext(key, false);
        return node != null ? node.getKey() : null;
    }

    @Override
    public Entry<K, V> higherEntry(K key) {
        return clone(findNext(key, false));
    }

    @Override
    public K higherKey(K key) {
        TreeNode<K, V> node = findNext(key, false);
        return node != null ? node.getKey() : null;
    }

    @Override
    public Entry<K, V> firstEntry() {
        return clone(firstNode(false));
    }

    @Override
    public Entry<K, V> lastEntry() {
        return clone(firstNode(true));
    }

    @Override
    public Entry<K, V> pollFirstEntry() {
        TreeNode<K, V> node = firstNode(false);
        if (node != null) {
            root = deleteNode(root, node.getKey());
            modCount++;
        }
        return clone(node);
    }

    @Override
    public Entry<K, V> pollLastEntry() {
        TreeNode<K, V> node = firstNode(true);
        if (node != null) {
            root = deleteNode(root, node.getKey());
            modCount++;
        }
        return clone(node);
    }

    @Override
    public Collection<V> values() {
        if (cachedValues == null) {
            cachedValues = new OwnValues<>(this);
        }
        return cachedValues;
    }

    // brolgac: the map's own values() asks each stored value about the argument, and a view's
    // asks the argument.
    private static final class OwnValues<K, V> extends NavigableMapValues<K, V> {
        OwnValues(TreeMap<K, V> map) {
            super(map);
        }

        @Override
        public boolean remove(Object o) {
            for (Iterator<V> it = iterator(); it.hasNext();) {
                V value = it.next();
                if (value == null ? o == null : value.equals(o)) {
                    it.remove();
                    return true;
                }
            }
            return false;
        }
    }

    @Override
    public NavigableMap<K, V> descendingMap() {
        MapView<K, V> view = new MapView<>(this, null, false, false, null, false, false, true);
        view.sizedKeys = true;
        return view;
    }

    @Override
    public NavigableSet<K> navigableKeySet() {
        if (cachedNavigableKeySet == null) {
            cachedNavigableKeySet = new NavigableKeySet<>(this);
        }
        return cachedNavigableKeySet;
    }

    @Override
    public Set<K> keySet() {
        return navigableKeySet();
    }

    @Override
    public NavigableSet<K> descendingKeySet() {
        return descendingMap().navigableKeySet();
    }

    @Override
    public NavigableMap<K, V> subMap(K fromKey, boolean fromInclusive, K toKey, boolean toInclusive) {
        return new MapView<>(this, fromKey, fromInclusive, true, toKey, toInclusive, true, false);
    }

    @Override
    public NavigableMap<K, V> headMap(K toKey, boolean inclusive) {
        return new MapView<>(this, null, false, false, toKey, inclusive, true, false);
    }

    @Override
    public NavigableMap<K, V> tailMap(K fromKey, boolean inclusive) {
        return new MapView<>(this, fromKey, inclusive, true, null, false, false, false);
    }

    private TreeNode<K, V> firstNode(boolean reverse) {
        TreeNode<K, V> node = root;
        TreeNode<K, V> prev = null;
        while (node != null) {
            prev = node;
            node = node.forward(reverse);
        }
        return prev;
    }

    @Override
    public int size() {
        return root != null ? root.size : 0;
    }

    int height() {
        return root != null ? root.height : 0;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object clone() {
        try {
            TreeMap<K, V> map = (TreeMap<K, V>) super.clone();
            map.root = null;
            map.modCount = 0;
            map.cachedEntrySet = null;
            map.cachedNavigableKeySet = null;
            map.putAll(this);

            return map;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }

    static class EntrySet<K, V> extends AbstractSet<Entry<K, V>> implements SequencedSet<Entry<K, V>> {
        private int modCount = -1;
        private TreeMap<K, V> owner;
        private K from;
        private boolean fromIncluded;
        private boolean fromChecked;
        private K to;
        private boolean toIncluded;
        private boolean toChecked;
        private int cachedSize;
        private boolean reverse;

        // The map's own entry set is sorted by key. A view's is a plain set.
        @Override
        public int __jrtCharacteristics() {
            return this == owner.cachedEntrySet
                    ? Spliterator.DISTINCT | Spliterator.SORTED | Spliterator.ORDERED | Spliterator.SIZED
                    : super.__jrtCharacteristics();
        }

        @Override
        @SuppressWarnings("unchecked")
        public Comparator<? super Entry<K, V>> __jrtComparator() {
            if (this != owner.cachedEntrySet) {
                return null;
            }
            Comparator<? super K> keys = owner.comparator();
            Comparator<Object> order = keys == null
                    ? (Comparator<Object>) (Comparator<?>) Comparator.naturalOrder()
                    : (Comparator<Object>) keys;
            return (a, b) -> order.compare(a.getKey(), b.getKey());
        }

         EntrySet(TreeMap<K, V> owner, K from, boolean fromIncluded, boolean fromChecked,
                K to, boolean toIncluded, boolean toChecked, boolean reverse) {
            this.owner = owner;
            this.from = from;
            this.fromIncluded = fromIncluded;
            this.fromChecked = fromChecked;
            this.to = to;
            this.toIncluded = toIncluded;
            this.toChecked = toChecked;
            this.reverse = reverse;
        }

        @Override
        public boolean isEmpty() {
            return !iterator().hasNext();
        }

        @Override
        public int size() {
            if (modCount != owner.modCount) {
                modCount = owner.modCount;
                int size = owner.size();
                TreeNode<K, V>[] fromPath = null;
                if (fromChecked) {
                    fromPath = fromIncluded ? owner.pathToNext(from, true)
                            : owner.pathToExactOrNext(from, true);
                    for (TreeNode<K, V> node : fromPath) {
                        if (node.left != null) {
                            size -= node.left.size;
                        }
                    }
                    size -= fromPath.length;
                }
                if (toChecked) {
                    TreeNode<K, V>[] path = toIncluded ? owner.pathToNext(to, false)
                            : owner.pathToExactOrNext(to, false);
                    for (TreeNode<K, V> node : path) {
                        if (node.right != null) {
                            size -= node.right.size;
                        }
                    }
                    size -= path.length;
                    if (fromPath != null && fromPath.length > 0 && path.length > 0
                            && fromPath[fromPath.length - 1] == path[path.length - 1]) {
                        size++;
                    }
                }
                cachedSize = size;
            }
            return cachedSize;
        }

        @Override
        public Iterator<Entry<K, V>> iterator() {
            return !reverse ? ascendingIterator() : descendingIterator();
        }

        private Iterator<Entry<K, V>> ascendingIterator() {
            TreeNode<K, V>[] fromPath;
            if (fromChecked) {
                fromPath = fromIncluded ? owner.pathToExactOrNext(from, false) : owner.pathToNext(from, false);
            } else {
                fromPath = owner.pathToFirst(false);
            }
            return new EntryIterator<>(owner, fromPath, to, toChecked, toIncluded, false);
        }

        private Iterator<Entry<K, V>> descendingIterator() {
            TreeNode<K, V>[] toPath;
            if (toChecked) {
                toPath = toIncluded ? owner.pathToExactOrNext(to, true) : owner.pathToNext(to, true);
            } else {
                toPath = owner.pathToFirst(true);
            }
            return new EntryIterator<>(owner, toPath, from, fromChecked, fromIncluded, true);
        }

        @Override
        public boolean contains(Object o) {
            if (!(o instanceof Entry<?, ?> entry)) {
                return false;
            }
            // brolgac: the map's own set asks for the value first, also for a key the map lacks; a
            // view asks for the key first, and for the value only of a key it holds. So does the
            // JVM, by tests/fixtures/MapUserCalls.java.
            boolean own = this == owner.cachedEntrySet;
            Object value = own ? entry.getValue() : null;
            Object key = entry.getKey();
            if (fromChecked && owner.isOutside(key, from, fromIncluded, false)
                    || toChecked && owner.isOutside(key, to, toIncluded, true)) {
                return false;
            }
            TreeNode<?, V> node = owner.findExact(key);
            return node != null && Objects.equals(node.getValue(), own ? value : entry.getValue());
        }

        /** Looks the key up as contains does, so a key the ordering rejects throws instead of returning false. */
        @Override
        public boolean remove(Object o) {
            if (!contains(o)) {
                return false;
            }
            owner.delete(((Entry<?, ?>) o).getKey());
            return true;
        }

        @Override
        public SequencedSet<Entry<K, V>> reversed() {
            return new EntrySet<>(owner, from, fromIncluded, fromChecked, to, toIncluded, toChecked, !reverse);
        }
    }

    static class EntryIterator<K, V> implements Iterator<Entry<K, V>> {
        private int modCount;
        private TreeMap<K, V> owner;
        private TreeNode<K, V>[] path;
        private TreeNode<K, V> last;
        private K to;
        private boolean toChecked;
        private boolean toIncluded;
        private int depth;
        private boolean reverse;

        EntryIterator(TreeMap<K, V> owner, TreeNode<K, V>[] path, K to, boolean toChecked, boolean toIncluded,
                boolean reverse) {
            this.owner = owner;
            modCount = owner.modCount;
            this.path = Arrays.copyOf(path, owner.root == null ? 0 : owner.root.height);
            depth = path.length;
            this.to = to;
            this.toChecked = toChecked;
            this.toIncluded = toIncluded;
            this.reverse = reverse;
            checkFinished();
        }

        @Override
        public boolean hasNext() {
            return depth > 0;
        }

        @Override
        public Entry<K, V> next() {
            if (modCount != owner.modCount) {
                throw new ConcurrentModificationException();
            }
            if (depth == 0) {
                throw new NoSuchElementException();
            }
            TreeNode<K, V> node = path[--depth];
            last = node;
            TreeNode<K, V> down = node.down(reverse);
            if (down != null) {
                node = down;
                while (node != null) {
                    path[depth++] = node;
                    node = node.forward(reverse);
                }
            }

            checkFinished();
            return last;
        }

        private void checkFinished() {
            if (!toChecked || depth == 0) {
                return;
            }
            int cmp = owner.comparator.compare(path[depth - 1].getKey(), to);
            if (reverse) {
                cmp = -Integer.signum(cmp);
            }
            if (toIncluded) {
                if (cmp > 0) {
                    depth = 0;
                }
            } else {
                if (cmp >= 0) {
                    depth = 0;
                }
            }
        }

        @Override
        public void remove() {
            if (modCount != owner.modCount) {
                throw new ConcurrentModificationException();
            }
            if (last == null) {
                throw new IllegalStateException();
            }
            owner.root = owner.deleteNode(owner.root, last.getKey());
            var newPath = owner.pathToNext(last.getKey(), reverse);
            System.arraycopy(newPath, 0, path, 0, newPath.length);
            depth = newPath.length;
            modCount = ++owner.modCount;
            last = null;
            checkFinished();
        }
    }

    static class MapView<K, V> extends AbstractMap<K, V> implements NavigableMap<K, V>, Serializable {
        private TreeMap<K, V> owner;
        private K from;
        private boolean fromIncluded;
        private boolean fromChecked;
        private K to;
        private boolean toIncluded;
        private boolean toChecked;
        private EntrySet<K, V> entrySetCache;
        private boolean reverse;
        private NavigableKeySet<K, V> cachedNavigableKeySet;

        /** Whether a spliterator or stream of the keys knows its size. */
        private boolean sizedKeys;

        MapView(TreeMap<K, V> owner, K from, boolean fromIncluded, boolean fromChecked,
                K to, boolean toIncluded, boolean toChecked, boolean reverse) {
            check(owner, from, fromChecked, to, toChecked);
            this.owner = owner;
            this.from = from;
            this.fromIncluded = fromIncluded;
            this.fromChecked = fromChecked;
            this.to = to;
            this.toIncluded = toIncluded;
            this.toChecked = toChecked;
            this.reverse = reverse;
            if (reverse) {
                owner.ensureRevertedComparator();
            }
        }

        private void check(TreeMap<K, V> owner, K from, boolean fromChecked, K to, boolean toChecked) {
            if (fromChecked) {
                if (toChecked) {
                    if (owner.comparator.compare(from, to) > 0) {
                        throw new IllegalArgumentException("fromKey > toKey");
                    }
                } else {
                    owner.comparator.compare(from, from);
                }
            } else {
                if (toChecked) {
                    owner.comparator.compare(to, to);
                }
            }
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            return sequencedEntrySet();
        }

        @Override
        public Comparator<? super K> comparator() {
            return !reverse ? owner.originalComparator : owner.revertedComparator;
        }

        private void checkKey(K key, boolean inclusive, String name) {
            boolean inRange = inclusive ? keyInRange(key) : keyInClosedRange(key);
            if (!inRange) {
                throw new IllegalArgumentException(name + " out of range");
            }
        }

        // brolgac: a new exclusive bound asks the key about the low bound and the high bound about the
        // key, as on the JVM.
        private boolean keyInClosedRange(K key) {
            if (fromChecked) {
                if (owner.comparator.compare(key, from) < 0) {
                    return false;
                }
            }
            if (toChecked) {
                if (owner.comparator.compare(to, key) < 0) {
                    return false;
                }
            }
            return true;
        }

        // Whether key is outside the view at its upper end, or else at its lower one.
        private boolean beyond(Object key, boolean upper) {
            return upper ? toChecked && owner.isOutside(key, to, toIncluded, true)
                    : fromChecked && owner.isOutside(key, from, fromIncluded, false);
        }

        private boolean keyInRange(K key) {
            return !beyond(key, false) && !beyond(key, true);
        }

        @SuppressWarnings("unchecked")
        @Override
        public V get(Object key) {
            if (!keyInRange((K) key)) {
                return null;
            }
            return owner.get(key);
        }

        @SuppressWarnings("unchecked")
        @Override
        public V remove(Object key) {
            if (!keyInRange((K) key)) {
                return null;
            }
            return owner.remove(key);
        }

        @Override
        public V put(K key, V value) {
            checkKey(key, true, "key");
            return owner.put(key, value);
        }

        // brolgac: the operations below check the range once and then act on the owner, so a key's
        // compareTo meets the bounds once per call, as on the JVM. Outside the range the key is
        // absent, and a value that would be stored throws.

        @Override
        public V putIfAbsent(K key, V value) {
            checkKey(key, true, "key");
            return owner.putIfAbsent(key, value);
        }

        @Override
        public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
            checkKey(key, true, "key");
            return owner.merge(key, value, remappingFunction);
        }

        @Override
        public V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
            Objects.requireNonNull(mappingFunction);
            if (!keyInRange(key)) {
                return outOfRange(mappingFunction.apply(key));
            }
            return owner.computeIfAbsent(key, mappingFunction);
        }

        @Override
        public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
            Objects.requireNonNull(remappingFunction);
            if (!keyInRange(key)) {
                return null;
            }
            return owner.computeIfPresent(key, remappingFunction);
        }

        @Override
        public V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
            Objects.requireNonNull(remappingFunction);
            if (!keyInRange(key)) {
                return outOfRange(remappingFunction.apply(key, null));
            }
            return owner.compute(key, remappingFunction);
        }

        private static <V> V outOfRange(V value) {
            if (value != null) {
                throw new IllegalArgumentException("key out of range");
            }
            return null;
        }

        @Override
        public void clear() {
            if (fromChecked || toChecked) {
                entrySet().clear();
            } else {
                owner.clear();
            }
        }

        @Override
        public boolean isEmpty() {
            return fromChecked || toChecked ? entrySet().isEmpty() : owner.isEmpty();
        }

        @Override
        public int size() {
            return fromChecked || toChecked ? entrySet().size() : owner.size();
        }

        @SuppressWarnings("unchecked")
        @Override
        public boolean containsKey(Object key) {
            return keyInRange((K) key) && owner.containsKey(key);
        }

        @Override
        public K firstKey() {
            TreeNode<K, V> node = !reverse ? firstNode() : lastNode();
            if (node == null) {
                throw new NoSuchElementException();
            }
            return node.getKey();
        }

        @Override
        public K lastKey() {
            TreeNode<K, V> node = !reverse ? lastNode() : firstNode();
            if (node == null) {
                throw new NoSuchElementException();
            }
            return node.getKey();
        }

        private TreeNode<K, V> firstNode() {
            TreeNode<K, V> node;
            if (fromChecked) {
                node = fromIncluded ? owner.findExactOrNext(from, false) : owner.findNext(from, false);
            } else {
                node = owner.firstNode(false);
            }
            return node == null || beyond(node.getKey(), true) ? null : node;
        }

        private TreeNode<K, V> lastNode() {
            TreeNode<K, V> node;
            if (toChecked) {
                node = toIncluded ? owner.findExactOrNext(to, true) : owner.findNext(to, true);
            } else {
                node = owner.firstNode(true);
            }
            return node == null || beyond(node.getKey(), false) ? null : node;
        }

        // brolgac: searches the view's range upward or downward from key in the owner's order, which a
        // descending view asks for the other way round. A key already outside at the end the search
        // starts from gets the view's own node at that end.
        private TreeNode<K, V> nearest(K key, boolean inclusive, boolean upward) {
            if (beyond(key, !upward)) {
                return upward ? firstNode() : lastNode();
            }
            TreeNode<K, V> node = inclusive ? owner.findExactOrNext(key, !upward) : owner.findNext(key, !upward);
            return node == null || beyond(node.getKey(), upward) ? null : node;
        }

        private static <K, V> K keyOf(TreeNode<K, V> node) {
            return node != null ? node.getKey() : null;
        }

        @Override
        public Entry<K, V> lowerEntry(K key) {
            return TreeMap.clone(nearest(key, false, reverse));
        }

        @Override
        public K lowerKey(K key) {
            return keyOf(nearest(key, false, reverse));
        }

        @Override
        public Entry<K, V> floorEntry(K key) {
            return TreeMap.clone(nearest(key, true, reverse));
        }

        @Override
        public K floorKey(K key) {
            return keyOf(nearest(key, true, reverse));
        }

        @Override
        public Entry<K, V> ceilingEntry(K key) {
            return TreeMap.clone(nearest(key, true, !reverse));
        }

        @Override
        public K ceilingKey(K key) {
            return keyOf(nearest(key, true, !reverse));
        }

        @Override
        public Entry<K, V> higherEntry(K key) {
            return TreeMap.clone(nearest(key, false, !reverse));
        }

        @Override
        public K higherKey(K key) {
            return keyOf(nearest(key, false, !reverse));
        }

        @Override
        public Entry<K, V> firstEntry() {
            return TreeMap.clone(!reverse ? firstNode() : lastNode());
        }

        @Override
        public Entry<K, V> lastEntry() {
            return TreeMap.clone(!reverse ? lastNode() : firstNode());
        }

        @Override
        public Entry<K, V> pollFirstEntry() {
            TreeNode<K, V> node = !reverse ? firstNode() : lastNode();
            if (node != null) {
                owner.root = owner.deleteNode(owner.root, node.getKey());
                owner.modCount++;
            }
            return TreeMap.clone(node);
        }

        @Override
        public Entry<K, V> pollLastEntry() {
            TreeNode<K, V> node = !reverse ? lastNode() : firstNode();
            if (node != null) {
                owner.root = owner.deleteNode(owner.root, node.getKey());
                owner.modCount++;
            }
            return TreeMap.clone(node);
        }

        @Override
        public Collection<V> values() {
            return sequencedValues();
        }

        @Override
        public SequencedCollection<V> sequencedValues() {
            if (cachedValues == null) {
                cachedValues = new NavigableMapValues<>(this);
            }
            return (SequencedCollection<V>) cachedValues;
        }

        @Override
        public SequencedSet<Entry<K, V>> sequencedEntrySet() {
            if (entrySetCache == null) {
                entrySetCache = new EntrySet<>(owner, from, fromIncluded,
                        fromChecked, to, toIncluded, toChecked, reverse);
            }
            return entrySetCache;
        }

        @Override
        public NavigableMap<K, V> descendingMap() {
            return new MapView<>(owner, from, fromIncluded, fromChecked, to, toIncluded, toChecked, !reverse);
        }

        @Override
        public Set<K> keySet() {
            return navigableKeySet();
        }

        @Override
        public NavigableSet<K> navigableKeySet() {
            if (cachedNavigableKeySet == null) {
                cachedNavigableKeySet = new NavigableKeySet<>(this);
            }
            return cachedNavigableKeySet;
        }

        @Override
        public NavigableSet<K> descendingKeySet() {
            return descendingMap().navigableKeySet();
        }


        @Override
        public SortedMap<K, V> subMap(K fromKey, K toKey) {
            return subMap(fromKey, true, toKey, false);
        }

        @Override
        public NavigableMap<K, V> subMap(K fromKey, boolean fromInclusive, K toKey, boolean toInclusive) {
            checkKey(fromKey, fromInclusive, "fromKey");
            checkKey(toKey, toInclusive, "toKey");
            if (!reverse) {
                return new MapView<>(owner, fromKey, fromInclusive, true, toKey, toInclusive, true, false);
            } else {
                return new MapView<>(owner, toKey, toInclusive, true, fromKey, fromInclusive, true, true);
            }
        }

        @Override
        public SortedMap<K, V> headMap(K toKey) {
            return headMap(toKey, false);
        }

        @Override
        public NavigableMap<K, V> headMap(K toKey, boolean inclusive) {
            checkKey(toKey, inclusive, "toKey");
            if (!reverse) {
                return new MapView<>(owner, from, fromIncluded, fromChecked, toKey, inclusive, true, false);
            } else {
                return new MapView<>(owner, toKey, inclusive, true, to, toIncluded, toChecked, true);
            }
        }

        @Override
        public SortedMap<K, V> tailMap(K fromKey) {
            return tailMap(fromKey, true);
        }

        @Override
        public NavigableMap<K, V> tailMap(K fromKey, boolean inclusive) {
            checkKey(fromKey, inclusive, "fromKey");
            if (!reverse) {
                return new MapView<>(owner, fromKey, inclusive, true, to, toIncluded, toChecked, false);
            } else {
                return new MapView<>(owner, from, fromIncluded, fromChecked, fromKey, inclusive, true, true);
            }
        }
    }

    static class NavigableKeySet<K, V> extends AbstractSet<K> implements NavigableSet<K> {
        // An unsized view's spliterator binds when it is made, so its stream reads it.
        @Override
        public Stream<K> __jrtStream() {
            return (__jrtCharacteristics() & Spliterator.SIZED) != 0
                    ? Stream.__jrtFromCollection(this)
                    : StreamSupport.stream(spliterator(), false);
        }

        private final NavigableMap<K, V> map;

        NavigableKeySet(NavigableMap<K, V> map) {
            this.map = map;
        }

        @Override
        public Comparator<? super K> comparator() {
            return map.comparator();
        }

        @Override
        public SortedSet<K> subSet(K fromElement, K toElement) {
            return map.subMap(fromElement, true, toElement, false).navigableKeySet();
        }

        @Override
        public SortedSet<K> headSet(K toElement) {
            return map.headMap(toElement, false).navigableKeySet();
        }

        @Override
        public SortedSet<K> tailSet(K fromElement) {
            return map.tailMap(fromElement, true).navigableKeySet();
        }

        @Override
        public K first() {
            return map.firstKey();
        }

        @Override
        public K last() {
            return map.lastKey();
        }

        @Override
        public boolean isEmpty() {
            return map.isEmpty();
        }

        @Override
        public boolean contains(Object o) {
            return map.containsKey(o);
        }

        @Override
        public int size() {
            return map.size();
        }

        @Override
        public void clear() {
            map.clear();
        }

        @Override
        public boolean remove(Object o) {
            int old = map.size();
            map.remove(o);
            return map.size() != old;
        }

        @Override
        public Iterator<K> iterator() {
            return keys(map.entrySet().iterator());
        }

        // A descending walk of a view's keys checks no bounds; descendingSet() makes a view, which does.
        @Override
        public Iterator<K> descendingIterator() {
            return keys(((EntrySet<K, V>) map.entrySet()).reversed().iterator());
        }

        private static <K, V> Iterator<K> keys(Iterator<Map.Entry<K, V>> entries) {
            return new Iterator<K>() {
                @Override
                public boolean hasNext() {
                    return entries.hasNext();
                }

                @Override
                public K next() {
                    return entries.next().getKey();
                }

                @Override
                public void remove() {
                    entries.remove();
                }
            };
        }

        // A view reports its size only when it is what the map's own descendingMap() returned, and
        // is SORTED only when it runs in the map's own direction.
        @Override
        public int __jrtCharacteristics() {
            int ordered = Spliterator.DISTINCT | Spliterator.ORDERED;
            if (map instanceof MapView<K, V> view) {
                return ordered | (view.reverse ? 0 : Spliterator.SORTED) | (view.sizedKeys ? Spliterator.SIZED : 0);
            }
            return ordered | Spliterator.SORTED | Spliterator.SIZED;
        }

        /** An unsized view takes its iterator now and never splits. */
        @Override
        public Spliterator<K> spliterator() {
            int characteristics = __jrtCharacteristics();
            return (characteristics & Spliterator.SIZED) != 0
                    ? super.spliterator()
                    : Spliterators.__jrtWhole(iterator(), characteristics, comparator());
        }

        @Override
        public K lower(K e) {
            return map.lowerKey(e);
        }

        @Override
        public K floor(K e) {
            return map.floorKey(e);
        }

        @Override
        public K ceiling(K e) {
            return map.ceilingKey(e);
        }

        @Override
        public K higher(K e) {
            return map.higherKey(e);
        }

        @Override
        public K pollFirst() {
            Map.Entry<K, V> entry = map.pollFirstEntry();
            return entry != null ? entry.getKey() : null;
        }

        @Override
        public K pollLast() {
            Map.Entry<K, V> entry = map.pollLastEntry();
            return entry != null ? entry.getKey() : null;
        }

        @Override
        public NavigableSet<K> descendingSet() {
            return map.descendingMap().navigableKeySet();
        }


        @Override
        public NavigableSet<K> subSet(K fromElement, boolean fromInclusive, K toElement, boolean toInclusive) {
            return map.subMap(fromElement, fromInclusive, toElement, toInclusive).navigableKeySet();
        }

        @Override
        public NavigableSet<K> headSet(K toElement, boolean inclusive) {
            return map.headMap(toElement, inclusive).navigableKeySet();
        }

        @Override
        public NavigableSet<K> tailSet(K fromElement, boolean inclusive) {
            return map.tailMap(fromElement, inclusive).navigableKeySet();
        }
    }

    static class NavigableMapValues<K, V> extends AbstractCollection<V> implements SequencedCollection<V> {
        private final NavigableMap<K, V> map;

        NavigableMapValues(NavigableMap<K, V> map) {
            this.map = map;
        }

        // The map's own values are ordered. A view's are a plain collection.
        @Override
        public int __jrtCharacteristics() {
            return map instanceof TreeMap ? Spliterator.ORDERED | Spliterator.SIZED : super.__jrtCharacteristics();
        }

        @Override
        public boolean isEmpty() {
            return map.isEmpty();
        }

        @Override
        public int size() {
            return map.size();
        }

        @Override
        public Iterator<V> iterator() {
            final Iterator<Map.Entry<K, V>> it = map.entrySet().iterator();
            return new Iterator<>() {
                @Override public boolean hasNext() {
                    return it.hasNext();
                }
                @Override public V next() {
                    return it.next().getValue();
                }
                @Override public void remove() {
                    it.remove();
                }
            };
        }

        @Override
        public boolean remove(Object o) {
            for (Iterator<Map.Entry<K, V>> it = map.entrySet().iterator(); it.hasNext();) {
                Map.Entry<K, V> e = it.next();
                V value = e.getValue();
                if (o == null ? value == null : o.equals(value)) {
                    it.remove();
                    return true;
                }
            }
            return false;
        }

        @Override
        public SequencedCollection<V> reversed() {
            return new NavigableMapValues<>(map.reversed());
        }
    }
}
