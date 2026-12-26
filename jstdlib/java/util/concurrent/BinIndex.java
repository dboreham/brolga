package java.util.concurrent;

import java.util.UUID;

/**
 * Beside a long chain of a {@link ConcurrentHashMap}: its length, and an AVL tree of its
 * {@code String}, {@code Long}, {@code Double} and {@code UUID} keys by hash code, class and
 * {@code compareTo}. Other keys are looked for along the chain.
 *
 * <p>Those classes are final and order consistently with {@code equals}, so no method of the program
 * runs here and no two branches compare equal. A branch knows its node's predecessor in the chain.
 */
final class BinIndex<K, V> {
    /** A chain that grows longer than this gets an index. */
    static final int INDEX_ABOVE = 24;

    /** An index left with this many nodes in its chain or fewer is dropped. */
    static final int DROP_AT = 12;

    private static final int UNSORTED = 0;

    private static final class Branch<K, V> {
        final ConcurrentHashMap.Node<K, V> node;
        final int kind;
        ConcurrentHashMap.Node<K, V> previous;
        Branch<K, V> left;
        Branch<K, V> right;
        int height = 1;

        Branch(ConcurrentHashMap.Node<K, V> node, ConcurrentHashMap.Node<K, V> previous) {
            this.node = node;
            this.kind = kindOf(node.key);
            this.previous = previous;
        }
    }

    private Branch<K, V> root;
    private int length;
    // The branch that without() took out of the tree.
    private Branch<K, V> taken;

    /** Indexes the chain that starts at {@code head}. */
    BinIndex(ConcurrentHashMap.Node<K, V> head) {
        ConcurrentHashMap.Node<K, V> previous = null;
        for (ConcurrentHashMap.Node<K, V> node = head; node != null; node = node.next) {
            if (sorts(node.key)) {
                root = with(root, new Branch<>(node, previous));
            }
            previous = node;
            length++;
        }
    }

    private static int kindOf(Object key) {
        if (key instanceof String) {
            return 1;
        }
        if (key instanceof Long) {
            return 2;
        }
        if (key instanceof Double) {
            return 3;
        }
        return key instanceof UUID ? 4 : UNSORTED;
    }

    /** Whether the tree answers for this key. */
    static boolean sorts(Object key) {
        return kindOf(key) != UNSORTED;
    }

    private static int order(int hash, int kind, Object key, Branch<?, ?> branch) {
        int other = branch.node.hash;
        if (hash != other) {
            return hash < other ? -1 : 1;
        }
        if (kind != branch.kind) {
            return kind - branch.kind;
        }
        return switch (kind) {
            case 1 -> ((String) key).compareTo((String) branch.node.key);
            case 2 -> ((Long) key).compareTo((Long) branch.node.key);
            case 3 -> ((Double) key).compareTo((Double) branch.node.key);
            default -> ((UUID) key).compareTo((UUID) branch.node.key);
        };
    }

    /** The number of nodes in the chain. */
    int length() {
        return length;
    }

    /** The node of a key that {@link #sorts}, or null. */
    ConcurrentHashMap.Node<K, V> find(Object key, int hash) {
        Branch<K, V> branch = branch(key, hash);
        return branch == null ? null : branch.node;
    }

    private Branch<K, V> branch(Object key, int hash) {
        int kind = kindOf(key);
        Branch<K, V> branch = root;
        while (branch != null) {
            int side = order(hash, kind, key, branch);
            if (side == 0) {
                break;
            }
            branch = side < 0 ? branch.left : branch.right;
        }
        return branch;
    }

    /** Takes in a node that has been linked at the head of the chain. */
    void joined(ConcurrentHashMap.Node<K, V> added) {
        length++;
        ConcurrentHashMap.Node<K, V> second = added.next;
        if (second != null && sorts(second.key)) {
            branch(second.key, second.hash).previous = added;
        }
        if (sorts(added.key)) {
            root = with(root, new Branch<>(added, null));
        }
    }

    /**
     * Takes a node out of the chain in {@code bins[slot]} and out of the tree. The node keeps its
     * link to the one after it.
     */
    void unlink(ConcurrentHashMap.Node<K, V> node, ConcurrentHashMap.Node<K, V>[] bins, int slot) {
        ConcurrentHashMap.Node<K, V> previous = null;
        if (sorts(node.key)) {
            root = without(root, node);
            previous = taken.previous;
            taken = null;
        } else {
            for (ConcurrentHashMap.Node<K, V> p = bins[slot]; p != node; p = p.next) {
                previous = p;
            }
        }
        length--;
        ConcurrentHashMap.Node<K, V> next = node.next;
        if (previous == null) {
            bins[slot] = next;
        } else {
            previous.next = next;
        }
        if (next != null && sorts(next.key)) {
            branch(next.key, next.hash).previous = previous;
        }
    }

    private static <K, V> Branch<K, V> with(Branch<K, V> top, Branch<K, V> added) {
        if (top == null) {
            return added;
        }
        if (order(added.node.hash, added.kind, added.node.key, top) < 0) {
            top.left = with(top.left, added);
        } else {
            top.right = with(top.right, added);
        }
        return balance(top);
    }

    // The subtree without the node's branch, which goes to `taken`. The node is in the subtree.
    private Branch<K, V> without(Branch<K, V> top, ConcurrentHashMap.Node<K, V> node) {
        if (top.node == node) {
            taken = top;
            if (top.right == null) {
                return top.left;
            }
            Branch<K, V> next = top.right;
            while (next.left != null) {
                next = next.left;
            }
            next.right = withoutFirst(top.right);
            next.left = top.left;
            return balance(next);
        }
        if (order(node.hash, kindOf(node.key), node.key, top) < 0) {
            top.left = without(top.left, node);
        } else {
            top.right = without(top.right, node);
        }
        return balance(top);
    }

    private static <K, V> Branch<K, V> withoutFirst(Branch<K, V> top) {
        if (top.left == null) {
            return top.right;
        }
        top.left = withoutFirst(top.left);
        return balance(top);
    }

    private static int height(Branch<?, ?> branch) {
        return branch == null ? 0 : branch.height;
    }

    private static void measure(Branch<?, ?> branch) {
        branch.height = 1 + Math.max(height(branch.left), height(branch.right));
    }

    // Restores a branch whose subtrees differ in height by two.
    private static <K, V> Branch<K, V> balance(Branch<K, V> top) {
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

    private static <K, V> Branch<K, V> raiseLeft(Branch<K, V> top) {
        Branch<K, V> raised = top.left;
        top.left = raised.right;
        raised.right = top;
        measure(top);
        measure(raised);
        return raised;
    }

    private static <K, V> Branch<K, V> raiseRight(Branch<K, V> top) {
        Branch<K, V> raised = top.right;
        top.right = raised.left;
        raised.left = top;
        measure(top);
        measure(raised);
        return raised;
    }
}
