import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Spliterator;
import java.util.WeakHashMap;

/**
 * What {@code WeakHashMap} does when keys die. No line depends on when a collection runs: a key
 * that should die is waited for within a bound, and one that should stay is held by the map or an
 * iterator. Keys are made in other methods, so that no local of a running method holds one.
 */
public class WeakHashMapCollected {
    static final class Key {
        final int number;

        Key(int number) {
            this.number = number;
        }

        @Override
        public int hashCode() {
            return number % 4;
        }

        @Override
        public String toString() {
            return "k" + number;
        }
    }

    /** The only strong references to the keys. */
    static List<Key> held;

    static WeakHashMap<Object, Object> filled(int count) {
        WeakHashMap<Object, Object> map = new WeakHashMap<>();
        held = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Key key = new Key(i);
            held.add(key);
            map.put(key, i);
        }
        return map;
    }

    static void collect() {
        for (int i = 0; i < 5; i++) {
            System.gc();
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    /** The size once it is at most {@code wanted}, or after the bound. */
    static int settled(Map<?, ?> map, int wanted) {
        for (int i = 0; i < 100 && map.size() > wanted; i++) {
            collect();
        }
        collect();
        return map.size();
    }

    static boolean dies(Reference<?> reference) {
        for (int i = 0; i < 100 && !reference.refersTo(null); i++) {
            collect();
        }
        return reference.refersTo(null);
    }

    static void sizes() {
        WeakHashMap<Object, Object> map = filled(10);
        held.subList(5, 10).clear();
        System.out.println("half dropped " + settled(map, 5) + " " + map.isEmpty() + " " + map.containsValue(2)
                + " " + map.containsValue(7));
        held = null;
        System.out.println("all dropped " + settled(map, 0) + " " + map.isEmpty() + " " + map);
        WeakHashMap<Object, Object> empty = filled(1);
        held = null;
        for (int i = 0; i < 100 && !empty.isEmpty(); i++) {
            collect();
        }
        System.out.println("empty " + empty.isEmpty() + " " + empty.keySet().isEmpty() + " "
                + empty.values().toArray().length);
    }

    /** Fault 2: entries leave while the program iterates, which is no change of its own. */
    static void iterationWhileKeysDie() {
        for (int view = 0; view < 3; view++) {
            WeakHashMap<Object, Object> map = filled(20);
            Iterator<?> it = view == 0 ? map.keySet().iterator()
                    : view == 1 ? map.values().iterator() : map.entrySet().iterator();
            it.next();
            held = null;
            int size = settled(map, 1);
            int seen = 1;
            while (it.hasNext()) {
                it.next();
                seen++;
                map.size();
            }
            System.out.println("view " + view + " size " + size + " visited " + seen);
        }
        int[] seen = {0};
        WeakHashMap<Object, Object> visited = filled(20);
        visited.forEach((k, v) -> {
            held = null;
            seen[0] += settled(visited, 1);
        });
        System.out.println("forEach " + seen[0]);
        WeakHashMap<Object, Object> replaced = filled(20);
        seen[0] = 0;
        replaced.replaceAll((k, v) -> {
            held = null;
            seen[0] += settled(replaced, 1);
            return v;
        });
        System.out.println("replaceAll " + seen[0]);
        WeakHashMap<Object, Object> streamed = filled(20);
        System.out.println("stream " + streamed.keySet().stream().map(k -> {
            held = null;
            return settled(streamed, 1);
        }).toList());
    }

    static boolean isKey(Object key) {
        return key instanceof Key;
    }

    /** Fault 3: what hasNext() promised is there, whatever is collected before next(). */
    static void promised() {
        for (int view = 0; view < 3; view++) {
            WeakHashMap<Object, Object> map = filled(3);
            Iterator<?> it = view == 0 ? map.keySet().iterator()
                    : view == 1 ? map.values().iterator() : map.entrySet().iterator();
            boolean more = it.hasNext();
            held = null;
            int size = settled(map, 1);
            System.out.println("promised " + view + " " + more + " " + size + " " + given(it) + " " + it.hasNext()
                    + " " + settled(map, 0));
        }
    }

    static String given(Iterator<?> it) {
        Object next = it.next();
        if (next instanceof Map.Entry<?, ?> entry) {
            return "entry " + isKey(entry.getKey()) + " " + (entry.getValue() != null);
        }
        return next instanceof Integer ? "value" : "key " + isKey(next);
    }

    /** Fault 4: an iterator holds the key it returned last until it moves on, and no other. */
    static void released() {
        for (int view = 0; view < 3; view++) {
            WeakHashMap<Object, Object> map = filled(3);
            Iterator<?> it = view == 0 ? map.keySet().iterator()
                    : view == 1 ? map.values().iterator() : map.entrySet().iterator();
            it.next();
            it.next();
            held = null;
            int between = settled(map, 1);
            while (it.hasNext()) {
                it.next();
            }
            System.out.println("released " + view + " " + between + " " + settled(map, 0));
            Reference.reachabilityFence(it);
        }
        WeakHashMap<Object, Object> map = filled(3);
        Iterator<Object> it = map.keySet().iterator();
        List<WeakReference<Object>> removed = new ArrayList<>();
        watchNext(it, removed);
        it.remove();
        System.out.println("after remove " + dies(removed.get(0)) + " " + map.size());
        Reference.reachabilityFence(it);
        held = null;

        map = filled(3);
        drop(map);
        held = null;
        System.out.println("dropped iterator " + settled(map, 0));
    }

    /** Removing a last key that has died and left changes nothing, so other iterators go on. */
    static void removeAfterDeath() {
        WeakHashMap<Object, Object> map = filled(1);
        Iterator<Object> it = map.keySet().iterator();
        while (it.hasNext()) {
            it.next();
        }
        held = null;
        int size = settled(map, 0);
        Iterator<Object> other = map.values().iterator();
        it.remove();
        System.out.println("removed a dead key " + size + " " + other.hasNext() + " " + map.size());
    }

    static void watchNext(Iterator<Object> it, List<WeakReference<Object>> into) {
        Object key = it.next();
        into.add(new WeakReference<>(key));
        held.remove(key);
    }

    static void drop(WeakHashMap<Object, Object> map) {
        Iterator<Object> it = map.keySet().iterator();
        it.next();
        it.hasNext();
    }

    /**
     * The entry a loop is on keeps its key, also where the compiler can see the whole iterator
     * and keeps its fields in registers.
     */
    static void currentKeyStays() {
        WeakHashMap<Object, Object> map = filled(3);
        boolean first = true;
        for (Map.Entry<Object, Object> entry : map.entrySet()) {
            if (first) {
                held = null;
                int size = settled(map, 1);
                System.out.println("current key " + size + " " + isKey(entry.getKey()));
                first = false;
            }
        }
        map = filled(1);
        for (Map.Entry<Object, Object> entry : map.entrySet()) {
            held = null;
            collect();
            System.out.println("only key " + isKey(entry.getKey()) + " " + map.size());
        }
        System.out.println("after the loop " + settled(map, 0));
    }

    static void lookups() {
        WeakHashMap<Object, Object> map = filled(4);
        look(map);
        held = null;
        System.out.println("after lookups " + settled(map, 0));

        map = filled(1);
        WeakReference<Object> removed = new WeakReference<>(held.get(0));
        remove(map);
        held = null;
        System.out.println("removed key " + dies(removed) + " " + map.size());

        map = filled(1);
        removed = new WeakReference<>(held.get(0));
        map.clear();
        held = null;
        System.out.println("cleared key " + dies(removed));
    }

    static void look(WeakHashMap<Object, Object> map) {
        for (Key key : held) {
            map.get(key);
            map.containsKey(key);
            map.put(key, key.number);
            map.entrySet().contains(Map.entry(key, key.number));
        }
        map.containsValue(3);
        map.keySet().toArray();
        map.toString();
        map.hashCode();
        map.forEach((k, v) -> {});
    }

    static void remove(WeakHashMap<Object, Object> map) {
        map.remove(held.get(0));
    }

    static void spliterators() {
        WeakHashMap<Object, Object> map = filled(3);
        Spliterator<Object> split = map.keySet().spliterator();
        split.tryAdvance(k -> {});
        held = null;
        System.out.println("after tryAdvance " + settled(map, 0) + " " + split.estimateSize() + " "
                + split.tryAdvance(k -> {}));
        Reference.reachabilityFence(split);
        map = filled(3);
        Spliterator<Map.Entry<Object, Object>> entries = map.entrySet().spliterator();
        entries.estimateSize();
        held = null;
        System.out.println("bound " + settled(map, 0) + " " + entries.tryAdvance(e -> {}));
    }

    static void heldEntry() {
        WeakHashMap<Object, Object> map = filled(3);
        Map.Entry<Object, Object> first = first(map);
        held = null;
        System.out.println("held entry " + settled(map, 0) + " " + first.getKey() + " " + first.getValue() + " "
                + first.hashCode() + " " + first + " " + map.entrySet().contains(first));
    }

    /** The entry of the first key, with the iterator left behind. */
    static Map.Entry<Object, Object> first(WeakHashMap<Object, Object> map) {
        Iterator<Map.Entry<Object, Object>> it = map.entrySet().iterator();
        Map.Entry<Object, Object> first = it.next();
        it.next();
        return first;
    }

    /** AbstractMap reads an entry's key again after calling the other map, which drops the key. */
    static void keyReadTwice() {
        WeakHashMap<Object, Object> map = filled(1);
        Map<Object, Object> other = new AbstractMap<>() {
            @Override
            public int size() {
                return 1;
            }

            @Override
            public Set<Map.Entry<Object, Object>> entrySet() {
                return Collections.emptySet();
            }

            @Override
            public boolean containsKey(Object key) {
                held = null;
                collect();
                return true;
            }

            @Override
            public Object get(Object key) {
                return isKey(key) ? 0 : 1;
            }
        };
        System.out.println("key read twice " + map.equals(other));
    }

    static void keptByValue() {
        WeakHashMap<Object, Object> map = new WeakHashMap<>();
        putSelf(map);
        collect();
        System.out.println("value holds its key " + map.size());
    }

    static void putSelf(Map<Object, Object> map) {
        Key key = new Key(1);
        map.put(key, key);
    }

    static void setAndCopy() {
        Set<Object> set = Collections.newSetFromMap(new WeakHashMap<>());
        Key kept = new Key(100);
        set.add(kept);
        add(set);
        for (int i = 0; i < 100 && set.size() > 1; i++) {
            collect();
        }
        System.out.println("set " + set);
        Reference.reachabilityFence(kept);
        WeakHashMap<Object, Object> map = filled(5);
        WeakHashMap<Object, Object> copy = new WeakHashMap<>(map);
        held = null;
        System.out.println("copy " + settled(map, 0) + " " + settled(copy, 0));
    }

    static void add(Set<Object> set) {
        set.add(new Key(101));
    }

    public static void main(String[] args) {
        sizes();
        iterationWhileKeysDie();
        promised();
        released();
        currentKeyStays();
        removeAfterDeath();
        lookups();
        spliterators();
        heldEntry();
        keyReadTwice();
        keptByValue();
        setAndCopy();
    }
}
