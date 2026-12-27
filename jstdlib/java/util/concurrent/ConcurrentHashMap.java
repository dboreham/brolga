package java.util.concurrent;

import java.io.Serializable;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.DoubleBinaryOperator;
import java.util.function.Function;
import java.util.function.IntBinaryOperator;
import java.util.function.LongBinaryOperator;
import java.util.function.ToDoubleBiFunction;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntBiFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongBiFunction;
import java.util.function.ToLongFunction;
import java.util.concurrent.locks.LockSupport;
import brolga.internal.Threads;

/**
 * A chained hash table that iterates in insertion order. Threads take turns and switch only inside
 * a callback such as a key's {@code equals} or a compute function, so each operation is atomic
 * between its callbacks. In a program whose threads run as tasks, a lookup or the search before a
 * write answers from what the map holds after its callbacks, a write to a key another thread is
 * computing waits for that computation to end, and so does {@code clear}.
 *
 * <p>Every node sits in two lists: its bin's chain, for lookup, and one list of all nodes in
 * insertion order, for iteration. Growth relinks the chains and leaves the order list alone, so
 * iteration order depends only on the sequence of operations, never on hash codes or table size.
 * Replacing a value keeps a key's place; removing a key and putting it again moves it to the end.
 * A long chain has a {@link BinIndex} beside it, so that keys of four classes of the library are
 * found without walking it.
 *
 * <p>Iterators never throw {@code ConcurrentModificationException}. Each finds its next node ahead
 * of time and visits only nodes inserted before it was created, so it always ends and sees each
 * key at most once, even when the loop removes and puts keys again. A removed node keeps its link
 * to the node after it, so an iterator holding one walks on to the next node still present. The bulk {@code forEach}, {@code search} and {@code reduce}
 * methods run sequentially in iteration order whatever the parallelism threshold.
 *
 * <p>A compute function may change other keys, but calling a method that writes the key it is
 * computing throws {@code IllegalStateException("Recursive update")}, because the outer call could
 * no longer apply its result atomically.
 */
public class ConcurrentHashMap<K, V> extends AbstractMap<K, V> implements ConcurrentMap<K, V>, Serializable {
    private static final int DEFAULT_LENGTH = 16;
    private static final int MAX_LENGTH = 1 << 30;
    private static final float DEFAULT_LOAD_FACTOR = 0.75f;

    private static final int VIEW_CHARACTERISTICS = Spliterator.CONCURRENT | Spliterator.NONNULL;

    /** A mapping. Bulk operations pass nodes as entries; their {@code setValue} is unsupported. */
    static final class Node<K, V> implements Map.Entry<K, V> {
        // Fields fill 48 bytes, so a node takes the 64-byte size class.
        final int hash;

        // Position among all insertions into the map, compared modulo 2^32.
        final int serial;

        final K key;
        V value;

        // Next node in the same bin.
        Node<K, V> next;

        // Neighbours in insertion order. A removed node keeps its after link and points before at
        // itself.
        Node<K, V> before;
        Node<K, V> after;

        Node(int hash, K key, V value, int serial) {
            this.hash = hash;
            this.key = key;
            this.value = value;
            this.serial = serial;
        }

        @Override
        public K getKey() {
            return key;
        }

        @Override
        public V getValue() {
            return value;
        }

        @Override
        public V setValue(V newValue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean equals(Object o) {
            return sameMapping(key, value, o);
        }

        @Override
        public int hashCode() {
            return key.hashCode() ^ value.hashCode();
        }

        @Override
        public String toString() {
            return key + "=" + value;
        }
    }

    /** An entry's equality. The other entry's key and value are asked about this one's. */
    private static boolean sameMapping(Object key, Object value, Object o) {
        if (!(o instanceof Map.Entry<?, ?> entry)) {
            return false;
        }
        // No mapping here holds a null, so a null on the other side ends it before any equals.
        Object otherKey = entry.getKey();
        if (otherKey == null) {
            return false;
        }
        Object otherValue = entry.getValue();
        return otherValue != null && (otherKey == key || otherKey.equals(key))
                && (otherValue == value || otherValue.equals(value));
    }

    /**
     * A key whose compute function, or whose value's {@code equals} in a conditional write, is
     * running. Another thread's write to the key waits for it to end. Its own thread's write throws
     * "Recursive update", unless it only {@code guard}s a conditional write.
     */
    private static final class Computation {
        final int hash;
        final Object key;
        final Thread owner;
        final boolean guard;
        /** Position among all computations begun on the map. */
        final int serial;
        Computation next;
        boolean done;
        /** The threads waiting for it to end; only a cooperative program has any. */
        ArrayList<Thread> waiters;

        Computation(int hash, Object key, Thread owner, boolean guard, int serial) {
            this.hash = hash;
            this.key = key;
            this.owner = owner;
            this.guard = guard;
            this.serial = serial;
        }
    }

    private Node<K, V>[] bins;
    // By bin, the index of each long one, as long as bins. Null in a map that has none.
    private BinIndex<K, V>[] indexes;
    private final int firstLength;
    private Node<K, V> head;
    private Node<K, V> tail;
    private int size;
    private int insertions;
    private Computation computations;
    /** How many computations have begun; numbers them. */
    private int begun;

    private KeySetView<K, V> keySet;
    private Collection<V> values;
    private Set<Map.Entry<K, V>> entrySet;

    public ConcurrentHashMap() {
        firstLength = DEFAULT_LENGTH;
    }

    public ConcurrentHashMap(int initialCapacity) {
        this(initialCapacity, DEFAULT_LOAD_FACTOR, 1);
    }

    // Through putAll(), which a subclass may override (fixture CollectionConstructorCalls).
    @SuppressWarnings("this-escape")
    public ConcurrentHashMap(Map<? extends K, ? extends V> m) {
        firstLength = lengthFor(m.size());
        putAll(m);
    }

    public ConcurrentHashMap(int initialCapacity, float loadFactor) {
        this(initialCapacity, loadFactor, 1);
    }

    public ConcurrentHashMap(int initialCapacity, float loadFactor, int concurrencyLevel) {
        if (initialCapacity < 0 || !(loadFactor > 0) || concurrencyLevel <= 0) {
            throw new IllegalArgumentException();
        }
        firstLength = lengthFor(Math.max(initialCapacity, concurrencyLevel));
    }

    /** The smallest power of two that holds {@code capacity} keys without growing. */
    private static int lengthFor(int capacity) {
        int length = DEFAULT_LENGTH;
        while (threshold(length) < capacity && length < MAX_LENGTH) {
            length <<= 1;
        }
        return length;
    }

    private static int threshold(int length) {
        return length - (length >>> 2);
    }

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    /**
     * The node of the key, or null. The key's {@code equals} may write to the map. Null means
     * that no mapping the map now holds is left to ask, so the key may be inserted. In a
     * cooperative program a node returned is in the map. With one thread it may have been removed
     * by the call that answered yes: {@link #unlink} leaves such a node alone, and a value
     * written to it does not reach the map.
     */
    private Node<K, V> find(Object key, int hash) {
        int seen = insertions;
        Node<K, V> p = bins == null ? null : bins[hash & (bins.length - 1)];
        for (; p != null; p = p.next) {
            if (p.hash == hash) {
                if ((p.key == key || key.equals(p.key)) && (!Threads.cooperative() || p.before != p)) {
                    break;
                }
                // An added node is not ahead of this walk, and may have grown the table, which
                // moves the chains. Without one, even a removed node links on to every older one.
                if (seen != insertions) {
                    return findChanged(key, hash, p.serial, seen);
                }
            }
            // Asked only past a node that is not the key's, so a lookup that meets none pays nothing.
            if (indexes != null) {
                BinIndex<K, V> index = indexFor(key, hash);
                if (index != null) {
                    return index.find(key, hash);
                }
            }
        }
        return p;
    }

    /** The index that answers for the key, or null. There are indexes. */
    private BinIndex<K, V> indexFor(Object key, int hash) {
        BinIndex<K, V> index = indexes[hash & (indexes.length - 1)];
        return index != null && BinIndex.sorts(key) ? index : null;
    }

    /**
     * Goes on with a search after a call of {@code equals} added a node. The nodes of this hash
     * asked so far have serials from {@code low} up to, not including, {@code high}, and each
     * further one extends that range: first the older ones, then the added ones from the oldest.
     * So no node is asked twice, and the search ends unless the calls keep adding keys of this
     * hash.
     */
    private Node<K, V> findChanged(Object key, int hash, int low, int high) {
        Node<K, V> p = null;
        while ((p = unasked(p, hash, low, high)) != null) {
            if (between(p.serial, high, insertions)) {
                high = p.serial + 1;
            } else {
                low = p.serial;
            }
            if ((p.key == key || key.equals(p.key)) && (!Threads.cooperative() || p.before != p)) {
                return p;
            }
        }
        return null;
    }

    /**
     * The node to ask after {@code last}, or null: the newest one older than the range asked, or
     * else the oldest one added above it. {@code last} is the node asked before, or null.
     */
    private Node<K, V> unasked(Node<K, V> last, int hash, int low, int high) {
        if (bins == null) {
            return null;
        }
        // A node in the map links to every older node of its hash, whatever else has changed. So
        // after the oldest one asked, the older ones need no walk from the head.
        if (last != null && last.before != last && last.serial == low) {
            for (Node<K, V> p = last.next; p != null; p = p.next) {
                if (p.hash == hash) {
                    return p;
                }
            }
            if (high == insertions) {
                return null;
            }
        }
        Node<K, V> found = null;
        // A chain has its newest node first.
        for (Node<K, V> p = bins[hash & (bins.length - 1)]; p != null; p = p.next) {
            if (p.hash == hash && !between(p.serial, low, high)) {
                found = p;
                if (!between(p.serial, high, insertions)) {
                    break;
                }
            }
        }
        return found;
    }

    /** Whether a serial is one of those from {@code from} up to, not including, {@code to}. */
    private static boolean between(int serial, int from, int to) {
        return Integer.compareUnsigned(serial - from, to - from) < 0;
    }

    /**
     * Throws "Recursive update" for a computation of the key, in a program with one thread. Kept
     * out of {@link #findForWrite}, which then inlines.
     */
    private void checkNotComputing(Object key, int hash) {
        for (Computation c = computations; c != null; c = c.next) {
            if (c.hash == hash && (c.key == key || key.equals(c.key))) {
                throw new IllegalStateException("Recursive update");
            }
        }
    }

    /** Finds a key's node for a read. */
    private Node<K, V> read(Object key) {
        return find(key, spread(key.hashCode()));
    }

    /**
     * Finds the node of a key the running thread is about to write. Its own computation of the key
     * throws "Recursive update". In a cooperative program another thread's computation of the key
     * is waited for, and nothing switches between the answer and the write.
     */
    private Node<K, V> findForWrite(Object key, int hash) {
        if (!Threads.cooperative()) {
            if (computations != null) {
                checkNotComputing(key, hash);
            }
            return find(key, hash);
        }
        // Only a computation of this hash needs a question; looking for one asks none.
        if (computations != null && unaskedComputation(hash, begun, begun) != null) {
            return findUncomputed(key, hash, begun, insertions, insertions, null, false);
        }
        // The walk of find, which is also left when a computation has begun.
        int first = begun;
        int seen = insertions;
        Node<K, V> p = bins == null ? null : bins[hash & (bins.length - 1)];
        for (; p != null; p = p.next) {
            if (p.hash == hash) {
                boolean same = p.key == key;
                if (!same) {
                    same = key.equals(p.key);
                    if (begun != first || seen != insertions) {
                        return findUncomputed(key, hash, first, p.serial, seen, p, same);
                    }
                }
                // The walk may have gone on from a removed node to another one.
                if (same && p.before != p) {
                    break;
                }
            }
            if (indexes != null) {
                BinIndex<K, V> index = indexFor(key, hash);
                if (index != null) {
                    return index.find(key, hash);
                }
            }
        }
        return p;
    }

    /**
     * Goes on with {@link #findForWrite} in a cooperative program, where the key's {@code equals}
     * and a wait may let other threads write and begin computations. It takes one question or wait
     * at a time and then looks again for a computation not yet asked. Computations and nodes are
     * each asked once, in the order of {@link #findChanged}.
     *
     * <p>No computation has been asked: the range of those asked starts empty at {@code first}.
     * The nodes asked are those from {@code low} up to, not including, {@code high}. {@code last}
     * is the node asked last, or null, and {@code same} whether it is the key's.
     */
    private Node<K, V> findUncomputed(Object key, int hash, int first, int low, int high,
            Node<K, V> last, boolean same) {
        int from = first;
        int to = first;
        Node<K, V> found = same ? last : null;
        while (true) {
            Computation c = computations == null ? null : unaskedComputation(hash, from, to);
            if (c != null) {
                if (between(c.serial, to, begun)) {
                    to = c.serial + 1;
                } else {
                    from = c.serial;
                }
                if (c.key == key || key.equals(c.key)) {
                    if (c.owner != Thread.currentThread()) {
                        waitFor(c);
                    } else if (!c.guard) {
                        throw new IllegalStateException("Recursive update");
                    }
                }
            } else if (found != null && found.before != found) {
                return found;
            } else {
                // No computation is left to ask, and the index answers without a call.
                if (indexes != null) {
                    BinIndex<K, V> index = indexFor(key, hash);
                    if (index != null) {
                        return index.find(key, hash);
                    }
                }
                last = unasked(last, hash, low, high);
                if (last == null) {
                    return null;
                }
                if (between(last.serial, high, insertions)) {
                    high = last.serial + 1;
                } else {
                    low = last.serial;
                }
                if (last.key == key || key.equals(last.key)) {
                    found = last;
                }
            }
        }
    }

    /** The computation to ask next, or null, chosen as {@link #unasked} chooses a node. */
    private Computation unaskedComputation(int hash, int from, int to) {
        Computation found = null;
        for (Computation c = computations; c != null; c = c.next) {
            if (c.hash == hash && !between(c.serial, from, to)) {
                found = c;
                if (!between(c.serial, to, begun)) {
                    break;
                }
            }
        }
        return found;
    }

    /**
     * Parks, with the computation as blocker, until another thread's computation ends. An
     * interrupt is kept, as for a monitor.
     */
    private void waitFor(Computation c) {
        if (c.waiters == null) {
            c.waiters = new ArrayList<>();
        }
        c.waiters.add(Thread.currentThread());
        boolean interrupted = false;
        while (!c.done) {
            LockSupport.park(c);
            if (Thread.interrupted()) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private Computation begin(Object key, int hash, boolean guard) {
        Computation c = new Computation(hash, key, Thread.currentThread(), guard, begun++);
        c.next = computations;
        computations = c;
        return c;
    }

    /** Ends a computation, which need not be the latest begun, and readies its waiters. */
    private void end(Computation c) {
        if (computations == c) {
            computations = c.next;
        } else {
            Computation p = computations;
            while (p.next != c) {
                p = p.next;
            }
            p.next = c.next;
        }
        c.done = true;
        if (Threads.cooperative()) {
            if (c.waiters != null) {
                for (Thread t : c.waiters) {
                    LockSupport.unpark(t);
                }
            }
        }
    }

    /** Whether {@code p}'s value is {@code value}, asked with the key guarded from other threads. */
    private boolean holds(Object key, int hash, Node<K, V> p, Object value) {
        if (p.value == value) {
            return true;
        }
        if (Threads.cooperative()) {
            Computation guard = begin(key, hash, true);
            try {
                return value.equals(p.value);
            } finally {
                end(guard);
            }
        }
        return value.equals(p.value);
    }

    // Insertion, removal and growth.

    /** Links a node for a key that is absent, at the end of the order. */
    private void insert(int hash, K key, V value) {
        if (bins == null) {
            bins = newBins(firstLength);
        } else if (size >= threshold(bins.length) && bins.length < MAX_LENGTH) {
            grow();
        }
        Node<K, V> node = new Node<>(hash, key, value, insertions++);
        int index = hash & (bins.length - 1);
        node.next = bins[index];
        bins[index] = node;
        node.before = tail;
        if (tail == null) {
            head = node;
        } else {
            tail.after = node;
        }
        tail = node;
        size++;
        // A chain this short needs no index, and most are.
        if (indexes != null || node.next != null && node.next.next != null) {
            addToIndex(node, index);
        }
    }

    // An index is out of its slot while it changes: a failure then leaves a bin without one.
    private void addToIndex(Node<K, V> node, int slot) {
        BinIndex<K, V> index = indexes == null ? null : indexes[slot];
        if (index == null) {
            indexIfLong(slot);
        } else {
            indexes[slot] = null;
            index.joined(node);
            indexes[slot] = index;
        }
    }

    @SuppressWarnings("unchecked")
    private void indexIfLong(int slot) {
        int length = 0;
        for (Node<K, V> p = bins[slot]; p != null; p = p.next) {
            if (++length > BinIndex.INDEX_ABOVE) {
                if (indexes == null) {
                    indexes = (BinIndex<K, V>[]) new BinIndex<?, ?>[bins.length];
                }
                indexes[slot] = new BinIndex<>(bins[slot]);
                return;
            }
        }
    }

    // Growth splits a chain in two and lengthens none, so only an indexed bin can need an index after.
    private void grow() {
        int length = bins.length;
        Node<K, V>[] grown = newBins(length << 1);
        BinIndex<K, V>[] old = indexes;
        indexes = null;
        bins = rehash(grown);
        if (old != null) {
            for (int i = 0; i < length; i++) {
                if (old[i] != null) {
                    indexIfLong(i);
                    indexIfLong(i + length);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Node<K, V>[] newBins(int length) {
        return (Node<K, V>[]) new Node<?, ?>[length];
    }

    private Node<K, V>[] rehash(Node<K, V>[] grown) {
        int mask = grown.length - 1;
        for (Node<K, V> p = head; p != null; p = p.after) {
            int index = p.hash & mask;
            p.next = grown[index];
            grown[index] = p;
        }
        return grown;
    }

    /** Unlinks a node, unless it was removed already. */
    private void unlink(Node<K, V> node) {
        // A removed node points before at itself.
        if (node.before == node) {
            return;
        }
        int slot = node.hash & (bins.length - 1);
        BinIndex<K, V> index = indexes == null ? null : indexes[slot];
        if (index == null) {
            Node<K, V> p = bins[slot];
            if (p == node) {
                bins[slot] = node.next;
            } else {
                while (p.next != node) {
                    p = p.next;
                }
                p.next = node.next;
            }
        } else {
            indexes[slot] = null;
            index.unlink(node, bins, slot);
            if (index.length() > BinIndex.DROP_AT) {
                indexes[slot] = index;
            }
        }
        unlinkOrder(node);
        size--;
    }

    private void unlinkOrder(Node<K, V> node) {
        if (node.before == null) {
            head = node.after;
        } else {
            node.before.after = node.after;
        }
        if (node.after == null) {
            tail = node.before;
        } else {
            node.after.before = node.before;
        }
        node.before = node;
    }

    // Map operations.

    @Override
    public int size() {
        return size;
    }

    @Override
    public boolean isEmpty() {
        return size == 0;
    }

    public long mappingCount() {
        return size;
    }

    @Override
    public V get(Object key) {
        Node<K, V> p = read(key);
        return p == null ? null : p.value;
    }

    @Override
    public boolean containsKey(Object key) {
        return read(key) != null;
    }

    @Override
    public boolean containsValue(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
        for (Node<K, V> p = head; p != null; p = p.after) {
            if (p.value == value || value.equals(p.value)) {
                return true;
            }
        }
        return false;
    }

    public boolean contains(Object value) {
        return containsValue(value);
    }

    /** Checks each map's entries against the other, asking the other map's values. */
    @Override
    public boolean equals(Object o) {
        if (o == this) {
            return true;
        }
        if (!(o instanceof Map<?, ?> other)) {
            return false;
        }
        for (Traversal<Node<K, V>> own = new Traversal<>(node -> node); own.hasNext();) {
            Node<K, V> node = own.next();
            if (!agrees(other.get(node.key), node.value)) {
                return false;
            }
        }
        for (Map.Entry<?, ?> entry : other.entrySet()) {
            Object key = entry.getKey();
            Object theirs = entry.getValue();
            if (key == null || theirs == null || !agrees(theirs, get(key))) {
                return false;
            }
        }
        return true;
    }

    /** Whether both maps have a value for a key and the other map's value equals this one's. */
    private static boolean agrees(Object theirs, Object mine) {
        return theirs != null && mine != null && (theirs == mine || theirs.equals(mine));
    }

    @Override
    public V put(K key, V value) {
        // Both are refused before the key is asked for its hash code.
        if (key == null || value == null) {
            throw new NullPointerException();
        }
        int hash = spread(key.hashCode());
        Node<K, V> p = findForWrite(key, hash);
        if (p == null) {
            insert(hash, key, value);
            return null;
        }
        // The mapping keeps its key and its place.
        V old = p.value;
        p.value = value;
        return old;
    }

    @Override
    public V putIfAbsent(K key, V value) {
        return putAbsent(key, value);
    }

    // What a key set adds by: a subclass's putIfAbsent() is not called, as on the JVM.
    private V putAbsent(K key, V value) {
        if (key == null || value == null) {
            throw new NullPointerException();
        }
        int hash = spread(key.hashCode());
        // As a write, also when the key turns out present: a computation of it is waited for.
        Node<K, V> p = findForWrite(key, hash);
        if (p != null) {
            return p.value;
        }
        insert(hash, key, value);
        return null;
    }

    @Override
    public void putAll(Map<? extends K, ? extends V> m) {
        putEach(m);
    }

    // Stores without calling put, so that a subclass's override is not run by putAll or by the
    // constructor, as a JVM probe shows. What was stored before a failure stays.
    private void putEach(Map<? extends K, ? extends V> m) {
        for (var entry : m.entrySet()) {
            K key = entry.getKey();
            V value = entry.getValue();
            if (key == null || value == null) {
                throw new NullPointerException();
            }
            int hash = spread(key.hashCode());
            Node<K, V> p = findForWrite(key, hash);
            if (p == null) {
                insert(hash, key, value);
            } else {
                p.value = value;
            }
        }
    }

    @Override
    public V remove(Object key) {
        return removeKey(key);
    }

    // What iterators remove by: a subclass's remove() is not called, as on the JVM.
    private V removeKey(Object key) {
        Node<K, V> p = findForWrite(key, spread(key.hashCode()));
        if (p == null) {
            return null;
        }
        unlink(p);
        return p.value;
    }

    @Override
    public boolean remove(Object key, Object value) {
        if (key == null) {
            throw new NullPointerException();
        }
        if (value == null) {
            return false;
        }
        int hash = spread(key.hashCode());
        Node<K, V> p = findForWrite(key, hash);
        if (p == null || !holds(key, hash, p, value)) {
            return false;
        }
        unlink(p);
        return true;
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        return replaceHeld(key, oldValue, newValue);
    }

    // As ConcurrentMap's default, without the calls a subclass could see.
    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        Objects.requireNonNull(function);
        var entries = new Traversal<Node<K, V>>(n -> n);
        while (entries.hasNext()) {
            Node<K, V> entry = entries.next();
            K key = entry.key;
            V value = entry.value;
            while (!replaceHeld(key, value, function.apply(key, value))) {
                Node<K, V> current = find(key, spread(key.hashCode()));
                if (current == null) {
                    break;
                }
                value = current.value;
            }
        }
    }

    private boolean replaceHeld(K key, V oldValue, V newValue) {
        if (key == null || oldValue == null || newValue == null) {
            throw new NullPointerException();
        }
        int hash = spread(key.hashCode());
        Node<K, V> p = findForWrite(key, hash);
        if (p == null || !holds(key, hash, p, oldValue)) {
            return false;
        }
        p.value = newValue;
        return true;
    }

    @Override
    public V replace(K key, V value) {
        if (key == null || value == null) {
            throw new NullPointerException();
        }
        Node<K, V> p = findForWrite(key, spread(key.hashCode()));
        if (p == null) {
            return null;
        }
        V old = p.value;
        p.value = value;
        return old;
    }

    @Override
    public void clear() {
        if (!Threads.cooperative()) {
            for (Computation c = computations; c != null; c = c.next) {
                if (find(c.key, c.hash) != null) {
                    throw new IllegalStateException("Recursive update");
                }
            }
        }
        if (Threads.cooperative()) {
            while (true) {
                Computation other = null;
                for (Computation c = computations; c != null; c = c.next) {
                    if (c.owner != Thread.currentThread()) {
                        other = c;
                    } else if (!c.guard && find(c.key, c.hash) != null) {
                        throw new IllegalStateException("Recursive update");
                    }
                }
                if (other == null) {
                    break;
                }
                waitFor(other);
            }
        }
        for (Node<K, V> p = head; p != null; p = p.after) {
            p.before = p;
        }
        indexes = null;
        if (bins != null) {
            Arrays.fill(bins, null);
        }
        head = null;
        tail = null;
        size = 0;
    }

    // Compute methods. The function runs with its key marked as computing, so it cannot write that
    // key; the result is then applied to the map as it is after the function returns.

    private interface Mapping<V> {
        V compute();
    }

    private V computing(Object key, int hash, Mapping<V> mapping) {
        Computation c = begin(key, hash, false);
        try {
            return mapping.compute();
        } finally {
            end(c);
        }
    }

    /** Stores a computed result into a node that stayed present while the function ran. */
    private void store(Node<K, V> p, V value) {
        if (value != null) {
            p.value = value;
        } else {
            unlink(p);
        }
    }

    @Override
    public V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
        if (key == null || mappingFunction == null) {
            throw new NullPointerException();
        }
        int hash = spread(key.hashCode());
        Node<K, V> p = findForWrite(key, hash);
        if (p != null) {
            return p.value;
        }
        V value = computing(key, hash, () -> mappingFunction.apply(key));
        if (value != null) {
            insert(hash, key, value);
        }
        return value;
    }

    @Override
    public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        if (key == null || remappingFunction == null) {
            throw new NullPointerException();
        }
        int hash = spread(key.hashCode());
        Node<K, V> p = findForWrite(key, hash);
        if (p == null) {
            return null;
        }
        V old = p.value;
        V value = computing(key, hash, () -> remappingFunction.apply(key, old));
        store(p, value);
        return value;
    }

    @Override
    public V compute(K key, BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        if (key == null || remappingFunction == null) {
            throw new NullPointerException();
        }
        int hash = spread(key.hashCode());
        Node<K, V> p = findForWrite(key, hash);
        V old = p == null ? null : p.value;
        V value = computing(key, hash, () -> remappingFunction.apply(key, old));
        if (p != null) {
            store(p, value);
        } else if (value != null) {
            insert(hash, key, value);
        }
        return value;
    }

    @Override
    public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        if (key == null || value == null || remappingFunction == null) {
            throw new NullPointerException();
        }
        int hash = spread(key.hashCode());
        Node<K, V> p = findForWrite(key, hash);
        if (p == null) {
            insert(hash, key, value);
            return value;
        }
        V old = p.value;
        V merged = computing(key, hash, () -> remappingFunction.apply(old, value));
        store(p, merged);
        return merged;
    }


    @Override
    public KeySetView<K, V> keySet() {
        if (keySet == null) {
            keySet = new KeySetView<>(this, null);
        }
        return keySet;
    }

    public KeySetView<K, V> keySet(V mappedValue) {
        if (mappedValue == null) {
            throw new NullPointerException();
        }
        return new KeySetView<>(this, mappedValue);
    }

    public static <K> KeySetView<K, Boolean> newKeySet() {
        return new KeySetView<>(new ConcurrentHashMap<>(), Boolean.TRUE);
    }

    public static <K> KeySetView<K, Boolean> newKeySet(int initialCapacity) {
        return new KeySetView<>(new ConcurrentHashMap<>(initialCapacity), Boolean.TRUE);
    }

    @Override
    public Collection<V> values() {
        if (values == null) {
            values = new Values();
        }
        return values;
    }

    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        if (entrySet == null) {
            entrySet = new Entries();
        }
        return entrySet;
    }

    public Enumeration<K> keys() {
        return new Traversal<>(n -> n.key);
    }

    public Enumeration<V> elements() {
        return new Traversal<>(n -> n.value);
    }

    /** A set of the keys, which can add keys when it has a value to map them to. */
    public static final class KeySetView<K, V> extends AbstractSet<K> implements Set<K>, Serializable {
        private final ConcurrentHashMap<K, V> map;
        private final V mappedValue;

        KeySetView(ConcurrentHashMap<K, V> map, V mappedValue) {
            this.map = map;
            this.mappedValue = mappedValue;
        }

        public ConcurrentHashMap<K, V> getMap() {
            return map;
        }

        public V getMappedValue() {
            return mappedValue;
        }

        @Override
        public int size() {
            return map.size();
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
        public boolean remove(Object o) {
            return map.remove(o) != null;
        }

        // This set is walked only for a larger set. Otherwise the argument is, and a null in it is
        // refused (RemoveAllNull).
        @Override
        public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            if (map.size == 0) {
                return false;
            }
            if (c instanceof Set<?> && c.size() > size()) {
                return super.removeAll(c);
            }
            boolean changed = false;
            for (Object key : c) {
                if (map.remove(key) != null) {
                    changed = true;
                }
            }
            return changed;
        }

        @Override
        public void clear() {
            map.clear();
        }

        @Override
        public Iterator<K> iterator() {
            return map.new Traversal<>(n -> n.key);
        }

        @Override
        public boolean add(K k) {
            if (mappedValue == null) {
                throw new UnsupportedOperationException();
            }
            return map.putAbsent(k, mappedValue) == null;
        }

        @Override
        public boolean addAll(Collection<? extends K> c) {
            if (mappedValue == null) {
                throw new UnsupportedOperationException();
            }
            boolean added = false;
            for (K k : c) {
                if (add(k)) {
                    added = true;
                }
            }
            return added;
        }

        @Override
        public int __jrtCharacteristics() {
            return VIEW_CHARACTERISTICS | Spliterator.DISTINCT;
        }
    }

    private final class Values extends AbstractCollection<V> {
        // Refused even with nothing to add, as a JVM probe shows.
        @Override
        public boolean addAll(Collection<? extends V> c) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public boolean contains(Object o) {
            return containsValue(o);
        }

        @Override
        public void clear() {
            ConcurrentHashMap.this.clear();
        }

        @Override
        public Iterator<V> iterator() {
            return new Traversal<>(n -> n.value);
        }

        @Override
        public int __jrtCharacteristics() {
            return VIEW_CHARACTERISTICS;
        }
    }

    private final class Entries extends AbstractSet<Map.Entry<K, V>> {
        // The sides are chosen as in the key set (EqualsReceiver, RemoveAllNull).
        @Override
        public boolean removeAll(Collection<?> c) {
            Objects.requireNonNull(c);
            if (ConcurrentHashMap.this.size == 0) {
                return false;
            }
            if (c instanceof Set<?> && c.size() > size()) {
                return super.removeAll(c);
            }
            boolean changed = false;
            for (Object entry : c) {
                if (remove(entry)) {
                    changed = true;
                }
            }
            return changed;
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public boolean contains(Object o) {
            if (!(o instanceof Map.Entry<?, ?> e)) {
                return false;
            }
            Object key = e.getKey();
            if (key == null) {
                return false;
            }
            V v = get(key);
            Object expected = v == null ? null : e.getValue();
            return expected != null && (expected == v || expected.equals(v));
        }

        @Override
        public boolean remove(Object o) {
            if (!(o instanceof Map.Entry<?, ?> e)) {
                return false;
            }
            // The key and the value are each asked once (tests/fixtures/MapUserCalls.java).
            Object key = e.getKey();
            return key != null && ConcurrentHashMap.this.remove(key, e.getValue());
        }

        @Override
        public boolean add(Map.Entry<K, V> e) {
            return put(e.getKey(), e.getValue()) == null;
        }

        @Override
        public void clear() {
            ConcurrentHashMap.this.clear();
        }

        @Override
        public Iterator<Map.Entry<K, V>> iterator() {
            return new Traversal<>(IteratorEntry::new);
        }

        @Override
        public int __jrtCharacteristics() {
            return VIEW_CHARACTERISTICS | Spliterator.DISTINCT;
        }
    }

    /** An entry from the entry set's iterator: the value as read by {@code next}, written through by {@code setValue}. */
    private final class IteratorEntry implements Map.Entry<K, V> {
        private final K key;
        private V value;

        IteratorEntry(Node<K, V> node) {
            key = node.key;
            value = node.value;
        }

        @Override
        public K getKey() {
            return key;
        }

        @Override
        public V getValue() {
            return value;
        }

        @Override
        public V setValue(V newValue) {
            if (newValue == null) {
                throw new NullPointerException();
            }
            V old = value;
            value = newValue;
            put(key, newValue);
            return old;
        }

        @Override
        public boolean equals(Object o) {
            return sameMapping(key, value, o);
        }

        @Override
        public int hashCode() {
            return key.hashCode() ^ value.hashCode();
        }

        @Override
        public String toString() {
            return key + "=" + value;
        }
    }

    /**
     * Walks the order list one node ahead, skipping removed nodes and stopping at the first node
     * inserted after construction. Serials compare by difference, which holds while fewer than
     * 2^31 insertions happen during one traversal.
     */
    private final class Traversal<E> implements Iterator<E>, Enumeration<E> {
        private final Function<Node<K, V>, E> project;
        private final int limit = insertions;
        private Node<K, V> upcoming;
        private Node<K, V> returned;

        Traversal(Function<Node<K, V>, E> project) {
            this.project = project;
            upcoming = head;
        }

        @Override
        public boolean hasNext() {
            return upcoming != null;
        }

        @Override
        public E next() {
            Node<K, V> node = upcoming;
            if (node == null) {
                throw new NoSuchElementException();
            }
            Node<K, V> p = node.after;
            while (p != null && p.before == p) {
                p = p.after;
            }
            upcoming = p != null && p.serial - limit < 0 ? p : null;
            returned = node;
            return project.apply(node);
        }

        @Override
        public void remove() {
            if (returned == null) {
                throw new IllegalStateException();
            }
            ConcurrentHashMap.this.removeKey(returned.key);
            returned = null;
        }

        @Override
        public boolean hasMoreElements() {
            return hasNext();
        }

        @Override
        public E nextElement() {
            return next();
        }
    }

    private Traversal<Node<K, V>> nodes() {
        return new Traversal<>(n -> n);
    }

    // Bulk operations: sequential, in iteration order, for every parallelism threshold.

    public void forEach(long parallelismThreshold, BiConsumer<? super K, ? super V> action) {
        Objects.requireNonNull(action);
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            Node<K, V> n = it.next();
            action.accept(n.key, n.value);
        }
    }

    public <U> void forEach(long parallelismThreshold, BiFunction<? super K, ? super V, ? extends U> transformer,
            Consumer<? super U> action) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(action);
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            Node<K, V> n = it.next();
            U u = transformer.apply(n.key, n.value);
            if (u != null) {
                action.accept(u);
            }
        }
    }

    public <U> U search(long parallelismThreshold, BiFunction<? super K, ? super V, ? extends U> searchFunction) {
        Objects.requireNonNull(searchFunction);
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            Node<K, V> n = it.next();
            U u = searchFunction.apply(n.key, n.value);
            if (u != null) {
                return u;
            }
        }
        return null;
    }

    public <U> U reduce(long parallelismThreshold, BiFunction<? super K, ? super V, ? extends U> transformer,
            BiFunction<? super U, ? super U, ? extends U> reducer) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(reducer);
        U result = null;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            Node<K, V> n = it.next();
            U u = transformer.apply(n.key, n.value);
            if (u != null) {
                result = result == null ? u : reducer.apply(result, u);
            }
        }
        return result;
    }

    public double reduceToDouble(long parallelismThreshold, ToDoubleBiFunction<? super K, ? super V> transformer,
            double basis, DoubleBinaryOperator reducer) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(reducer);
        double result = basis;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            Node<K, V> n = it.next();
            result = reducer.applyAsDouble(result, transformer.applyAsDouble(n.key, n.value));
        }
        return result;
    }

    public long reduceToLong(long parallelismThreshold, ToLongBiFunction<? super K, ? super V> transformer,
            long basis, LongBinaryOperator reducer) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(reducer);
        long result = basis;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            Node<K, V> n = it.next();
            result = reducer.applyAsLong(result, transformer.applyAsLong(n.key, n.value));
        }
        return result;
    }

    public int reduceToInt(long parallelismThreshold, ToIntBiFunction<? super K, ? super V> transformer,
            int basis, IntBinaryOperator reducer) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(reducer);
        int result = basis;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            Node<K, V> n = it.next();
            result = reducer.applyAsInt(result, transformer.applyAsInt(n.key, n.value));
        }
        return result;
    }

    public void forEachKey(long parallelismThreshold, Consumer<? super K> action) {
        forEach(parallelismThreshold, (k, v) -> action.accept(k));
    }

    public <U> void forEachKey(long parallelismThreshold, Function<? super K, ? extends U> transformer,
            Consumer<? super U> action) {
        forEach(parallelismThreshold, (k, v) -> transformer.apply(k), action);
    }

    public <U> U searchKeys(long parallelismThreshold, Function<? super K, ? extends U> searchFunction) {
        return search(parallelismThreshold, (k, v) -> searchFunction.apply(k));
    }

    public K reduceKeys(long parallelismThreshold, BiFunction<? super K, ? super K, ? extends K> reducer) {
        return reduce(parallelismThreshold, (k, v) -> k, reducer);
    }

    public <U> U reduceKeys(long parallelismThreshold, Function<? super K, ? extends U> transformer,
            BiFunction<? super U, ? super U, ? extends U> reducer) {
        return reduce(parallelismThreshold, (k, v) -> transformer.apply(k), reducer);
    }

    public double reduceKeysToDouble(long parallelismThreshold, ToDoubleFunction<? super K> transformer,
            double basis, DoubleBinaryOperator reducer) {
        return reduceToDouble(parallelismThreshold, (k, v) -> transformer.applyAsDouble(k), basis, reducer);
    }

    public long reduceKeysToLong(long parallelismThreshold, ToLongFunction<? super K> transformer,
            long basis, LongBinaryOperator reducer) {
        return reduceToLong(parallelismThreshold, (k, v) -> transformer.applyAsLong(k), basis, reducer);
    }

    public int reduceKeysToInt(long parallelismThreshold, ToIntFunction<? super K> transformer,
            int basis, IntBinaryOperator reducer) {
        return reduceToInt(parallelismThreshold, (k, v) -> transformer.applyAsInt(k), basis, reducer);
    }

    public void forEachValue(long parallelismThreshold, Consumer<? super V> action) {
        forEach(parallelismThreshold, (k, v) -> action.accept(v));
    }

    public <U> void forEachValue(long parallelismThreshold, Function<? super V, ? extends U> transformer,
            Consumer<? super U> action) {
        forEach(parallelismThreshold, (k, v) -> transformer.apply(v), action);
    }

    public <U> U searchValues(long parallelismThreshold, Function<? super V, ? extends U> searchFunction) {
        return search(parallelismThreshold, (k, v) -> searchFunction.apply(v));
    }

    public V reduceValues(long parallelismThreshold, BiFunction<? super V, ? super V, ? extends V> reducer) {
        return reduce(parallelismThreshold, (k, v) -> v, reducer);
    }

    public <U> U reduceValues(long parallelismThreshold, Function<? super V, ? extends U> transformer,
            BiFunction<? super U, ? super U, ? extends U> reducer) {
        return reduce(parallelismThreshold, (k, v) -> transformer.apply(v), reducer);
    }

    public double reduceValuesToDouble(long parallelismThreshold, ToDoubleFunction<? super V> transformer,
            double basis, DoubleBinaryOperator reducer) {
        return reduceToDouble(parallelismThreshold, (k, v) -> transformer.applyAsDouble(v), basis, reducer);
    }

    public long reduceValuesToLong(long parallelismThreshold, ToLongFunction<? super V> transformer,
            long basis, LongBinaryOperator reducer) {
        return reduceToLong(parallelismThreshold, (k, v) -> transformer.applyAsLong(v), basis, reducer);
    }

    public int reduceValuesToInt(long parallelismThreshold, ToIntFunction<? super V> transformer,
            int basis, IntBinaryOperator reducer) {
        return reduceToInt(parallelismThreshold, (k, v) -> transformer.applyAsInt(v), basis, reducer);
    }

    public void forEachEntry(long parallelismThreshold, Consumer<? super Map.Entry<K, V>> action) {
        Objects.requireNonNull(action);
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            action.accept(it.next());
        }
    }

    public <U> void forEachEntry(long parallelismThreshold, Function<Map.Entry<K, V>, ? extends U> transformer,
            Consumer<? super U> action) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(action);
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            U u = transformer.apply(it.next());
            if (u != null) {
                action.accept(u);
            }
        }
    }

    public <U> U searchEntries(long parallelismThreshold, Function<Map.Entry<K, V>, ? extends U> searchFunction) {
        Objects.requireNonNull(searchFunction);
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            U u = searchFunction.apply(it.next());
            if (u != null) {
                return u;
            }
        }
        return null;
    }

    public Map.Entry<K, V> reduceEntries(long parallelismThreshold,
            BiFunction<Map.Entry<K, V>, Map.Entry<K, V>, ? extends Map.Entry<K, V>> reducer) {
        Objects.requireNonNull(reducer);
        Map.Entry<K, V> result = null;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            Map.Entry<K, V> e = it.next();
            result = result == null ? e : reducer.apply(result, e);
        }
        return result;
    }

    public <U> U reduceEntries(long parallelismThreshold, Function<Map.Entry<K, V>, ? extends U> transformer,
            BiFunction<? super U, ? super U, ? extends U> reducer) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(reducer);
        U result = null;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            U u = transformer.apply(it.next());
            if (u != null) {
                result = result == null ? u : reducer.apply(result, u);
            }
        }
        return result;
    }

    public double reduceEntriesToDouble(long parallelismThreshold, ToDoubleFunction<Map.Entry<K, V>> transformer,
            double basis, DoubleBinaryOperator reducer) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(reducer);
        double result = basis;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            result = reducer.applyAsDouble(result, transformer.applyAsDouble(it.next()));
        }
        return result;
    }

    public long reduceEntriesToLong(long parallelismThreshold, ToLongFunction<Map.Entry<K, V>> transformer,
            long basis, LongBinaryOperator reducer) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(reducer);
        long result = basis;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            result = reducer.applyAsLong(result, transformer.applyAsLong(it.next()));
        }
        return result;
    }

    public int reduceEntriesToInt(long parallelismThreshold, ToIntFunction<Map.Entry<K, V>> transformer,
            int basis, IntBinaryOperator reducer) {
        Objects.requireNonNull(transformer);
        Objects.requireNonNull(reducer);
        int result = basis;
        for (Traversal<Node<K, V>> it = nodes(); it.hasNext(); ) {
            result = reducer.applyAsInt(result, transformer.applyAsInt(it.next()));
        }
        return result;
    }
}
