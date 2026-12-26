package java.util.concurrent;

import java.util.Comparator;

/**
 * The mappings of a {@link ConcurrentSkipListMap}, and through it the elements of a
 * {@link ConcurrentSkipListSet}, in key order: a search tree that code it calls may change
 * while it is being searched or walked.
 *
 * <p>Threads switch only where one waits, and nothing here waits, so each method runs whole
 * except where it compares two keys, which calls the program's comparator or a key's
 * {@code compareTo}. Such code may change this tree, let another thread change it, or throw.
 * Every link is therefore in place before a comparison, and a search that finds the tree
 * changed after one finds its place in the changed tree again from the two nearest keys it has
 * met, without comparing ({@link #floor}). So a search ends also when every comparison changes
 * the tree, unless the changes keep adding keys between those two or removing them. A node is
 * put in or taken out with no comparison in between.
 *
 * <p>A node that is removed loses its value and its links at once and keeps only its key. A walk
 * that finds its node removed goes on at the nearest key left beyond that one, so it passes every
 * mapping that was there throughout exactly once, in order, and holds no removed node's
 * neighbours alive.
 *
 * <p>The tree is kept shallow by a priority drawn for each node: a node's priority is no lower
 * than its children's. The priorities come from a generator that starts the same in every tree,
 * so one sequence of calls builds one shape and makes the same comparisons in every run.
 *
 * <p>No value is null: a node without a value is a removed one.
 */
final class SortedEntries<K, V> {
    static final class Node<K, V> {
        final K key;
        /** Null once the node is removed. */
        V value;
        private Node<K, V> left;
        private Node<K, V> right;
        private Node<K, V> parent;
        private final int priority;

        Node(K key, V value, int priority) {
            this.key = key;
            this.value = value;
            this.priority = priority;
        }
    }

    /** Null for the keys' own order. */
    final Comparator<? super K> comparator;
    private Node<K, V> root;
    private long count;
    /** Rises whenever a node is put in or taken out. */
    private long changes;
    /**
     * What the last {@link #floor} found: the key itself, or a lesser one. Read at once by its
     * caller, before anything else can search.
     */
    private boolean exact;
    private int drawn = 0x9E3779B9;

    SortedEntries(Comparator<? super K> comparator) {
        this.comparator = comparator;
    }

    int size() {
        return count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) count;
    }

    /** The order of a key the program gave and a key of its own or a bound. Calls the program. */
    @SuppressWarnings("unchecked")
    int compare(Object a, Object b) {
        return comparator == null
                ? ((Comparable<Object>) a).compareTo(b)
                : ((Comparator<Object>) comparator).compare(a, b);
    }

    /**
     * The node of the key, or else the node with the greatest key below it, or null when no key
     * is below it; {@link #exact} says which. Calls the program.
     *
     * <p>The search keeps the nearest nodes it has found on either side of the key. While the
     * tree stays as it was, it goes down from the root. After a comparison that changed the
     * tree, the node to compare next is found from those two by their places in the tree, with
     * no comparison, so what it has learned stands whatever was changed elsewhere, and each
     * comparison still leaves fewer nodes between the two. One of the two that was removed is
     * forgotten.
     */
    private Node<K, V> floor(Object key) {
        Node<K, V> lo = null;
        Node<K, V> hi = null;
        Node<K, V> node = root;
        long seen = changes;
        boolean unchanged = true;
        long steps = 0;
        while (node != null) {
            int order = compare(key, node.key);
            if (changes != seen) {
                seen = changes;
                unchanged = false;
                steps = 0;
            }
            if (node.value != null) {
                if (order == 0) {
                    exact = true;
                    return node;
                }
                if (order < 0) {
                    hi = node;
                } else {
                    lo = node;
                }
            }
            if (unchanged) {
                node = order < 0 ? node.left : node.right;
            } else if (++steps > count) {
                // More comparisons than there are nodes: the order is not one. Go down plainly.
                lo = null;
                hi = null;
                node = root;
                unchanged = true;
            } else {
                if (lo != null && lo.value == null) {
                    lo = null;
                }
                if (hi != null && hi.value == null) {
                    hi = null;
                }
                node = between(lo, hi);
            }
        }
        exact = false;
        return lo;
    }

    /**
     * The uppermost node whose key lies between those of two nodes of the tree, the first before
     * the second, where null is no bound; null when no node lies between. Calls nothing.
     */
    private Node<K, V> between(Node<K, V> lo, Node<K, V> hi) {
        if (lo == null) {
            return hi == null ? root : inside(hi, null, true);
        }
        if (hi == null) {
            return inside(lo, null, false);
        }
        Node<K, V> a = lo;
        Node<K, V> b = hi;
        int da = depth(a);
        int db = depth(b);
        for (; da > db; da--) {
            a = a.parent;
        }
        for (; db > da; db--) {
            b = b.parent;
        }
        while (a != b) {
            a = a.parent;
            b = b.parent;
        }
        if (a == lo) {
            return inside(hi, lo, true);
        }
        return a == hi ? inside(lo, hi, false) : a;
    }

    private static int depth(Node<?, ?> node) {
        int depth = 0;
        for (Node<?, ?> above = node.parent; above != null; above = above.parent) {
            depth++;
        }
        return depth;
    }

    /**
     * The uppermost node between a node and one above it, null for above the root: of the nodes
     * on the way up, the last one on the far side of the lower node, or else the lower node's
     * child on that side. The lower node is the later of the two in key order when {@code last}.
     */
    private static <K, V> Node<K, V> inside(Node<K, V> lower, Node<K, V> upper, boolean last) {
        Node<K, V> best = last ? lower.left : lower.right;
        Node<K, V> below = lower;
        for (Node<K, V> above = below.parent; above != upper; above = above.parent) {
            if ((last ? above.right : above.left) == below) {
                best = above;
            }
            below = above;
        }
        return best;
    }

    /** The node of the key, or null. */
    Node<K, V> find(Object key) {
        Node<K, V> node = floor(key);
        return exact ? node : null;
    }

    /**
     * The node with the least key above the given one, or with the greatest key below it; with
     * {@code orEqual} a node of the key itself comes first. Null when there is none.
     */
    Node<K, V> near(Object key, boolean above, boolean orEqual) {
        Node<K, V> node = floor(key);
        if (exact) {
            return orEqual ? node : neighbour(node, above);
        }
        if (!above) {
            return node;
        }
        return node == null ? end(true) : neighbour(node, true);
    }

    /** The node of the least key, or of the greatest; null when empty. */
    Node<K, V> end(boolean low) {
        return root == null ? null : end(root, low);
    }

    private static <K, V> Node<K, V> end(Node<K, V> node, boolean low) {
        while (true) {
            Node<K, V> next = low ? node.left : node.right;
            if (next == null) {
                return node;
            }
            node = next;
        }
    }

    /**
     * The node that follows this one in key order, or the one before it when not {@code up}; also
     * when this one has been removed, which takes a search and so calls the program.
     */
    Node<K, V> step(Node<K, V> node, boolean up) {
        return node.value == null ? near(node.key, up, false) : neighbour(node, up);
    }

    /** The node next to one that is in the tree. Calls nothing. */
    private static <K, V> Node<K, V> neighbour(Node<K, V> node, boolean up) {
        Node<K, V> below = up ? node.right : node.left;
        if (below != null) {
            return end(below, up);
        }
        // Otherwise it is the first node on the way up that is reached from its other side.
        for (Node<K, V> above = node.parent; above != null; node = above, above = above.parent) {
            if (node == (up ? above.left : above.right)) {
                return above;
            }
        }
        return null;
    }

    /**
     * Maps the key to the value and returns the value it had, or null. With {@code onlyIfAbsent}
     * a key that has a value keeps it. A key that met no other is compared with itself, so a key
     * that cannot be ordered is refused by an empty tree too.
     */
    V put(K key, V value, boolean onlyIfAbsent) {
        if (root == null) {
            compare(key, key);
        }
        Node<K, V> node = floor(key);
        if (exact) {
            V old = node.value;
            if (!onlyIfAbsent) {
                node.value = value;
            }
            return old;
        }
        Node<K, V> added = new Node<>(key, value, draw());
        if (node == null) {
            link(added, end(true), true);
        } else if (node.right == null) {
            link(added, node, false);
        } else {
            link(added, end(node.right, true), true);
        }
        return null;
    }

    /** Adds a mapping whose key comes after every key here, without comparing. */
    void append(K key, V value) {
        link(new Node<>(key, value, draw()), end(false), false);
    }

    private int draw() {
        int x = drawn;
        x ^= x << 13;
        x ^= x >>> 17;
        x ^= x << 5;
        drawn = x;
        return x;
    }

    private void link(Node<K, V> node, Node<K, V> above, boolean before) {
        node.parent = above;
        if (above == null) {
            root = node;
        } else if (before) {
            above.left = node;
        } else {
            above.right = node;
        }
        while (node.parent != null && node.priority > node.parent.priority) {
            raise(node);
        }
        count++;
        changes++;
    }

    /** Turns the node and the one above it, so that the node is the upper of the two. */
    private void raise(Node<K, V> node) {
        Node<K, V> lowered = node.parent;
        Node<K, V> top = lowered.parent;
        // The subtree whose keys lie between the two changes hands.
        if (lowered.left == node) {
            lowered.left = node.right;
            if (node.right != null) {
                node.right.parent = lowered;
            }
            node.right = lowered;
        } else {
            lowered.right = node.left;
            if (node.left != null) {
                node.left.parent = lowered;
            }
            node.left = lowered;
        }
        lowered.parent = node;
        node.parent = top;
        if (top == null) {
            root = node;
        } else if (top.left == lowered) {
            top.left = node;
        } else {
            top.right = node;
        }
    }

    /** Removes a node that is in the tree and returns the value it had. */
    V unlink(Node<K, V> node) {
        while (node.left != null && node.right != null) {
            raise(node.left.priority > node.right.priority ? node.left : node.right);
        }
        Node<K, V> below = node.left != null ? node.left : node.right;
        Node<K, V> above = node.parent;
        if (below != null) {
            below.parent = above;
        }
        if (above == null) {
            root = below;
        } else if (above.left == node) {
            above.left = below;
        } else {
            above.right = below;
        }
        V old = node.value;
        node.value = null;
        node.left = null;
        node.right = null;
        node.parent = null;
        count--;
        changes++;
        return old;
    }

    /** Removes every node, each as {@link #unlink} leaves one. */
    void clear() {
        Node<K, V> node = root;
        root = null;
        count = 0;
        changes++;
        while (node != null) {
            Node<K, V> next = node.left;
            if (next != null) {
                node.left = null;
            } else {
                next = node.right;
                if (next != null) {
                    node.right = null;
                } else {
                    next = node.parent;
                    node.parent = null;
                    node.value = null;
                }
            }
            node = next;
        }
    }
}
