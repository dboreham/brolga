package java.util;

/**
 * Looks inside a map's long bucket, which no program can: the tree beside it stays an AVL tree of
 * the bucket's entries, and a lookup goes through it. Compiled into java.base.
 */
public class BucketIndexShape {
    static final int N = 1000;

    // The height of the subtree, or a throw where a node is out of balance or miscounts its height.
    static int height(BucketIndex.Node<?, ?> node, int[] nodes) {
        if (node == null) {
            return 0;
        }
        nodes[0]++;
        int left = height(node.left, nodes);
        int right = height(node.right, nodes);
        int height = 1 + Math.max(left, right);
        if (Math.abs(left - right) > 1 || node.height != height) {
            throw new AssertionError("unbalanced: " + left + " " + right + " " + node.height);
        }
        return height;
    }

    // A lookup finds its key with the bucket's chain taken away only if it searches the index.
    static void check(HashMap<Object, Integer> map, List<Object> held) {
        int slot = HashMap.hashOf(held.get(0)) & (map.elementData.length - 1);
        BucketIndex<Object, Integer> index = map.indexes == null ? null : map.indexes[slot];
        if (index == null) {
            throw new AssertionError("no index over " + held.size() + " keys");
        }
        int[] nodes = {0};
        height(index.root, nodes);
        if (nodes[0] != held.size() || index.size() != held.size()) {
            throw new AssertionError(nodes[0] + " nodes, " + index.size() + " counted, " + held.size() + " held");
        }
        HashMap.HashEntry<Object, Integer> head = map.elementData[slot];
        map.elementData[slot] = null;
        for (Object key : held) {
            if (!map.containsKey(key)) {
                throw new AssertionError("not found through the index: " + key);
            }
        }
        map.elementData[slot] = head;
    }

    static void run(String name, List<Object> keys) {
        HashMap<Object, Integer> map = new HashMap<>(64);
        for (Object key : keys) {
            map.put(key, 0);
        }
        List<Object> held = new ArrayList<>(keys);
        check(map, held);
        // From one end, then every other key: each unbalances the tree in its own way.
        while (held.size() > N / 2) {
            map.remove(held.remove(0));
            check(map, held);
        }
        for (int i = 0; i < held.size() && held.size() > BucketIndex.DROP_AT + 1; i++) {
            map.remove(held.remove(i));
            check(map, held);
        }
        while (held.size() > BucketIndex.DROP_AT + 1) {
            map.remove(held.remove(held.size() - 1));
            check(map, held);
        }
        map.remove(held.remove(0));
        int slot = HashMap.hashOf(held.get(0)) & (map.elementData.length - 1);
        System.out.println(name + " ok, dropped " + (map.indexes[slot] == null));
    }

    // "Aa" and "BB" have the same hash code, so all strings of one length built from them do too.
    static String text(int i) {
        StringBuilder s = new StringBuilder();
        for (int b = 9; b >= 0; b--) {
            s.append((i >> b & 1) == 0 ? "Aa" : "BB");
        }
        return s.toString();
    }

    public static void main(String[] args) {
        List<Object> strings = new ArrayList<>();
        List<Object> longs = new ArrayList<>();
        List<Object> doubles = new ArrayList<>();
        List<Object> uuids = new ArrayList<>();
        // Different hash codes, all in bucket 0 of any table up to 65536 buckets.
        List<Object> integers = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            strings.add(text(i));
            long low = (long) i << 32 | i;
            longs.add(low);
            doubles.add(Double.longBitsToDouble(low));
            uuids.add(new UUID(low, 0));
            integers.add(i << 16 | i);
        }
        run("strings", strings);
        run("longs", longs);
        run("doubles", doubles);
        run("uuids", uuids);
        run("integers", integers);
    }
}
