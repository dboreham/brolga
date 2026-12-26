package java.util;

/**
 * A search tree beside one long bucket of a {@link HashMap}, so that a key is found without walking
 * the bucket's chain. The chain stays as it is and gives the iteration order. The map links a new
 * entry into the chain and then tells the index with {@link #joined}; an entry of an indexed bucket
 * leaves the chain through {@link #unlink}, which takes it out of both.
 *
 * <p>Nodes are ordered by hash code, then by the kind of the key, then by {@code compareTo} for the
 * kinds that are sorted. A sorted kind is a final class of the library whose values never change,
 * whose {@code compareTo} returns 0 exactly when {@code equals} is true, and whose {@code equals} is
 * false for every object of another class. So nothing here runs a method of the program, and a
 * search for such a key is final. Keys of other classes are ordered by their hash code alone, and
 * {@code HashMap} compares them with {@code equals} along the chain as it does without an index.
 *
 * <p>The tree is an AVL tree. A node also knows the entry before its own in the chain, which lets an
 * entry leave the chain without a walk to it.
 */
final class BucketIndex<K, V> {
    /** A bucket that grows longer than this gets an index. */
    static final int INDEX_ABOVE = 24;

    /** An index left with this many entries or fewer is dropped. */
    static final int DROP_AT = 12;

    private static final int UNSORTED = 0;
    private static final int LONG = 2;

    static final class Node<K, V> {
        final HashMap.HashEntry<K, V> entry;
        final int kind;
        HashMap.HashEntry<K, V> previous;
        Node<K, V> left;
        Node<K, V> right;
        int height = 1;

        Node(HashMap.HashEntry<K, V> entry, HashMap.HashEntry<K, V> previous) {
            this.entry = entry;
            this.kind = kindOf(entry.key);
            this.previous = previous;
        }
    }

    Node<K, V> root; // read by BucketIndexShape
    private int size;
    private HashMap.HashEntry<K, V> last;
    // The node that without() took out of the tree.
    private Node<K, V> taken;

    /** Indexes the chain that starts at {@code head}. */
    BucketIndex(HashMap.HashEntry<K, V> head) {
        for (HashMap.HashEntry<K, V> entry = head; entry != null; entry = entry.next) {
            add(new Node<>(entry, last));
            last = entry;
        }
    }

    private static int kindOf(Object key) {
        if (key instanceof String) {
            return 1;
        }
        if (key instanceof Long) {
            return LONG;
        }
        if (key instanceof Double) {
            return 3;
        }
        if (key instanceof UUID) {
            return 4;
        }
        // A map holds one null key at most.
        return key == null ? 5 : UNSORTED;
    }

    private static int compare(Object key, Object other, int kind) {
        return switch (kind) {
            case 1 -> ((String) key).compareTo((String) other);
            case LONG -> ((Long) key).compareTo((Long) other);
            case 3 -> ((Double) key).compareTo((Double) other);
            case 4 -> ((UUID) key).compareTo((UUID) other);
            default -> 0;
        };
    }

    /**
     * Whether an index can tell this entry from another one of its bucket. A bucket whose keys share
     * one hash code and have no sorted kind gains nothing from one.
     */
    static boolean separates(HashMap.HashEntry<?, ?> entry, HashMap.HashEntry<?, ?> other) {
        return entry.origKeyHash != other.origKeyHash || kindOf(entry.key) != UNSORTED;
    }

    int size() {
        return size;
    }

    /**
     * Where the walk along the chain for this key starts. It is null when the bucket cannot hold the
     * key. For a key of a sorted kind it is the key's own entry. For another key it is the one entry
     * with its hash code, or the head when there are several.
     */
    HashMap.HashEntry<K, V> startFor(Object key, int hash, HashMap.HashEntry<K, V> head) {
        int kind = kindOf(key);
        if (kind == LONG) {
            return longEntry(((Long) key).longValue(), hash);
        }
        if (kind != UNSORTED) {
            Node<K, V> node = root;
            while (node != null) {
                int side = order(hash, kind, key, node);
                if (side == 0) {
                    return node.entry;
                }
                node = side < 0 ? node.left : node.right;
            }
            return null;
        }
        Node<K, V> lowest = outermost(hash, true);
        if (lowest == null) {
            return null;
        }
        return lowest == outermost(hash, false) ? lowest.entry : head;
    }

    // The search of startFor() for a long key, without a call for each node.
    private HashMap.HashEntry<K, V> longEntry(long wanted, int hash) {
        Node<K, V> node = root;
        while (node != null) {
            int other = node.entry.origKeyHash;
            if (hash != other) {
                node = hash < other ? node.left : node.right;
            } else if (node.kind != LONG) {
                node = LONG < node.kind ? node.left : node.right;
            } else {
                long found = ((Long) node.entry.key).longValue();
                if (wanted == found) {
                    return node.entry;
                }
                node = wanted < found ? node.left : node.right;
            }
        }
        return null;
    }

    private static int order(int hash, int kind, Object key, Node<?, ?> node) {
        int other = node.entry.origKeyHash;
        if (hash != other) {
            return hash < other ? -1 : 1;
        }
        if (kind != node.kind) {
            return kind - node.kind;
        }
        return compare(key, node.entry.key, kind);
    }

    // The first or the last node, in tree order, among those with this hash code.
    private Node<K, V> outermost(int hash, boolean first) {
        Node<K, V> found = null;
        Node<K, V> node = root;
        while (node != null) {
            int other = node.entry.origKeyHash;
            if (other == hash) {
                found = node;
                node = first ? node.left : node.right;
            } else {
                node = hash < other ? node.left : node.right;
            }
        }
        return found;
    }

    boolean holds(HashMap.HashEntry<K, V> entry) {
        return nodeOf(entry) != null;
    }

    private Node<K, V> nodeOf(HashMap.HashEntry<K, V> entry) {
        return search(root, entry, kindOf(entry.key));
    }

    // Entries that nothing orders can sit on both sides of one another.
    private static <K, V> Node<K, V> search(Node<K, V> node, HashMap.HashEntry<K, V> entry, int kind) {
        while (node != null && node.entry != entry) {
            int side = order(entry.origKeyHash, kind, entry.key, node);
            if (side == 0) {
                Node<K, V> found = search(node.left, entry, kind);
                if (found != null) {
                    return found;
                }
            }
            node = side < 0 ? node.left : node.right;
        }
        return node;
    }

    /** The entry at the end of the chain. */
    HashMap.HashEntry<K, V> last() {
        return last;
    }

    /** Takes in an entry that has been linked into the chain, at its head or at its end. */
    void joined(HashMap.HashEntry<K, V> added) {
        if (added.next == null) {
            add(new Node<>(added, last));
            last = added;
        } else {
            nodeOf(added.next).previous = added;
            add(new Node<>(added, null));
        }
    }

    /** Takes an entry out of the chain in {@code table[slot]}, and says whether it was there. */
    boolean unlink(HashMap.HashEntry<K, V> entry, HashMap.HashEntry<K, V>[] table, int slot) {
        taken = null;
        root = without(root, entry, kindOf(entry.key));
        Node<K, V> node = taken;
        if (node == null) {
            return false;
        }
        taken = null;
        size--;
        HashMap.HashEntry<K, V> previous = node.previous;
        HashMap.HashEntry<K, V> next = entry.next;
        if (previous == null) {
            table[slot] = next;
        } else {
            previous.next = next;
        }
        if (next == null) {
            last = previous;
        } else {
            nodeOf(next).previous = previous;
        }
        return true;
    }

    private void add(Node<K, V> node) {
        root = with(root, node);
        size++;
    }

    private static <K, V> Node<K, V> with(Node<K, V> top, Node<K, V> added) {
        if (top == null) {
            return added;
        }
        if (order(added.entry.origKeyHash, added.kind, added.entry.key, top) < 0) {
            top.left = with(top.left, added);
        } else {
            top.right = with(top.right, added);
        }
        return balance(top);
    }

    // The subtree without the entry's node, which goes to `taken`.
    private Node<K, V> without(Node<K, V> top, HashMap.HashEntry<K, V> entry, int kind) {
        if (top == null) {
            return null;
        }
        if (top.entry == entry) {
            taken = top;
            if (top.right == null) {
                return top.left;
            }
            Node<K, V> next = top.right;
            while (next.left != null) {
                next = next.left;
            }
            next.right = withoutFirst(top.right);
            next.left = top.left;
            return balance(next);
        }
        int side = order(entry.origKeyHash, kind, entry.key, top);
        if (side <= 0) {
            top.left = without(top.left, entry, kind);
        }
        if (side >= 0 && taken == null) {
            top.right = without(top.right, entry, kind);
        }
        return balance(top);
    }

    private static <K, V> Node<K, V> withoutFirst(Node<K, V> top) {
        if (top.left == null) {
            return top.right;
        }
        top.left = withoutFirst(top.left);
        return balance(top);
    }

    private static int height(Node<?, ?> node) {
        return node == null ? 0 : node.height;
    }

    private static void measure(Node<?, ?> node) {
        node.height = 1 + Math.max(height(node.left), height(node.right));
    }

    // Restores a node whose subtrees differ in height by two.
    private static <K, V> Node<K, V> balance(Node<K, V> top) {
        int lean = height(top.left) - height(top.right);
        if (lean > 1) {
            if (height(top.left.left) < height(top.left.right)) {
                top.left = raiseRight(top.left);
            }
            return raiseLeft(top);
        }
        if (lean < -1) {
            if (height(top.right.right) < height(top.right.left)) {
                top.right = raiseLeft(top.right);
            }
            return raiseRight(top);
        }
        measure(top);
        return top;
    }

    private static <K, V> Node<K, V> raiseLeft(Node<K, V> top) {
        Node<K, V> raised = top.left;
        top.left = raised.right;
        raised.right = top;
        measure(top);
        measure(raised);
        return raised;
    }

    private static <K, V> Node<K, V> raiseRight(Node<K, V> top) {
        Node<K, V> raised = top.right;
        top.right = raised.left;
        raised.left = top;
        measure(top);
        measure(raised);
        return raised;
    }
}
