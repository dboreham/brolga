import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

// The calls of TreeMapComparisons on a ConcurrentSkipListMap and Set. How often they compare differs
// from the JVM, so a line says only whether each failed call left the map as before or as after it
// (a bulk call: somewhere between), sorted and with every key found. size() is not asked after a
// failure: the JVM's can drift by one there.

public class SkipListFailures {
    static int calls;
    static int failAt;

    static int hit(int a, int b) {
        if (++calls == failAt) throw new IllegalStateException("boom");
        return Integer.compare(a, b);
    }

    record Key(int v) implements Comparable<Key> {
        public int compareTo(Key o) { return hit(v, o.v); }
        public String toString() { return "" + v; }
    }

    static Key k(int v) { return new Key(v); }

    static ConcurrentSkipListMap<Key, String> make(boolean natural) {
        ConcurrentSkipListMap<Key, String> m =
                natural ? new ConcurrentSkipListMap<>() : new ConcurrentSkipListMap<>((a, b) -> hit(a.v, b.v));
        for (int v : new int[] {80, 40, 120, 20, 60, 100, 140, 10, 30, 50, 70, 90, 110, 130, 150}) m.put(k(v), "v" + v);
        return m;
    }

    static final Map<String, Consumer<ConcurrentSkipListMap<Key, String>>> ONE = new LinkedHashMap<>();
    static final Map<String, Consumer<ConcurrentSkipListMap<Key, String>>> MANY = new LinkedHashMap<>();

    static {
        for (int key : new int[] {65, 5, 155, 60}) {
            ONE.put("put " + key, m -> m.put(k(key), "x"));
            ONE.put("putIfAbsent " + key, m -> m.putIfAbsent(k(key), "x"));
            ONE.put("computeIfAbsent " + key, m -> m.computeIfAbsent(k(key), q -> "x"));
            ONE.put("computeIfPresent " + key, m -> m.computeIfPresent(k(key), (q, v) -> "x"));
            ONE.put("compute " + key, m -> m.compute(k(key), (q, v) -> "x"));
            ONE.put("merge " + key, m -> m.merge(k(key), "x", (a, b) -> a + b));
            ONE.put("replace " + key, m -> m.replace(k(key), "x"));
        }
        for (int key : new int[] {10, 40, 80, 150, 65}) ONE.put("remove " + key, m -> m.remove(k(key)));
        ONE.put("compute-remove", m -> m.compute(k(40), (q, v) -> null));
        ONE.put("merge-remove", m -> m.merge(k(40), "x", (a, b) -> null));
        ONE.put("remove pair", m -> m.remove(k(40), "v40"));
        ONE.put("replace pair", m -> m.replace(k(40), "v40", "x"));
        ONE.put("keySet remove", m -> m.keySet().remove(k(40)));
        ONE.put("entrySet remove", m -> m.entrySet().remove(Map.entry(k(40), "v40")));
        ONE.put("pollFirst", m -> m.pollFirstEntry());
        ONE.put("pollLast", m -> m.pollLastEntry());
        ONE.put("set add", m -> m.keySet().remove(k(70)));
        ONE.put("iterator remove", m -> { var it = m.keySet().iterator(); it.next(); it.next(); it.remove(); });
        MANY.put("putAll", m -> { var s = new LinkedHashMap<Key, String>(); s.put(k(65), "x"); s.put(k(66), "x"); m.putAll(s); });
        views("head", m -> m.headMap(k(65), false), 25, 40);
        views("tail", m -> m.tailMap(k(75), true), 85, 120);
        views("sub", m -> m.subMap(k(35), true, k(115), false), 65, 80);
        views("desc", m -> m.descendingMap(), 65, 40);
        views("descsub", m -> m.descendingMap().subMap(k(115), true, k(35), false), 65, 80);
    }

    static void views(String name, Function<ConcurrentSkipListMap<Key, String>, ConcurrentNavigableMap<Key, String>> view, int fresh, int present) {
        ONE.put(name + " put", m -> view.apply(m).put(k(fresh), "x"));
        ONE.put(name + " putIfAbsent", m -> view.apply(m).putIfAbsent(k(fresh), "x"));
        ONE.put(name + " computeIfAbsent", m -> view.apply(m).computeIfAbsent(k(fresh), q -> "x"));
        ONE.put(name + " compute", m -> view.apply(m).compute(k(fresh), (q, v) -> "x"));
        ONE.put(name + " merge", m -> view.apply(m).merge(k(fresh), "x", (a, b) -> a + b));
        ONE.put(name + " remove", m -> view.apply(m).remove(k(present)));
        ONE.put(name + " pollFirst", m -> view.apply(m).pollFirstEntry());
        ONE.put(name + " pollLast", m -> view.apply(m).pollLastEntry());
        MANY.put(name + " clear", m -> view.apply(m).clear());
        MANY.put(name + " keys clear", m -> view.apply(m).keySet().clear());
        MANY.put(name + " values clear", m -> view.apply(m).values().clear());
        MANY.put(name + " entries clear", m -> view.apply(m).entrySet().clear());
    }

    static Map<Integer, String> read(ConcurrentSkipListMap<Key, String> m) {
        failAt = 0;
        var out = new LinkedHashMap<Integer, String>();
        for (var e : m.entrySet()) out.put(e.getKey().v, e.getValue());
        return out;
    }

    static String broken(ConcurrentSkipListMap<Key, String> m) {
        var all = read(m);
        int previous = -1;
        for (var e : all.entrySet()) {
            if (e.getKey() <= previous) return "unsorted";
            if (e.getValue() == null || !e.getValue().equals(m.get(k(e.getKey())))) return "lost " + e.getKey();
            previous = e.getKey();
        }
        return null;
    }

    // Every entry of the result comes from before or after, and what both hold is still there.
    static boolean between(Map<Integer, String> now, Map<Integer, String> before, Map<Integer, String> after) {
        for (var e : now.entrySet()) {
            if (!e.getValue().equals(before.get(e.getKey())) && !e.getValue().equals(after.get(e.getKey()))) return false;
        }
        for (var e : before.entrySet()) {
            if (e.getValue().equals(after.get(e.getKey())) && !e.getValue().equals(now.get(e.getKey()))) return false;
        }
        return true;
    }

    static void check(boolean natural, String name, Consumer<ConcurrentSkipListMap<Key, String>> op, boolean bulk) {
        failAt = 0;
        var done = make(natural);
        op.accept(done);
        var after = read(done);
        var problems = new TreeSet<String>();
        for (int n = 1; n < 400; n++) {
            failAt = 0;
            var m = make(natural);
            var before = read(m);
            calls = 0;
            failAt = n;
            try {
                op.accept(m);
                break;
            } catch (IllegalStateException e) {
                failAt = 0;
                var now = read(m);
                String bad = broken(m);
                if (bad != null) problems.add(bad);
                if (!now.equals(before) && !now.equals(after) && !(bulk && between(now, before, after))) problems.add("half " + now);
            }
        }
        System.out.println((natural ? "nat " : "cmp ") + name + (problems.isEmpty() ? " holds" : " " + problems.first()));
    }

    public static void main(String[] args) {
        for (boolean natural : new boolean[] {false, true}) {
            ONE.forEach((name, op) -> check(natural, name, op, false));
            MANY.forEach((name, op) -> check(natural, name, op, true));
        }
        failAt = 0;
        var set = new ConcurrentSkipListSet<Key>();
        for (int v : new int[] {20, 10, 30}) set.add(k(v));
        var seen = new TreeSet<String>();
        for (int n = 1; n < 100; n++) {
            calls = 0;
            failAt = n;
            boolean threw = false;
            try {
                set.add(k(25));
                set.remove(k(25));
            } catch (IllegalStateException e) {
                threw = true;
            }
            failAt = 0;
            var held = set.toString();
            seen.add(held.equals("[10, 20, 30]") || held.equals("[10, 20, 25, 30]") ? "holds" : held);
            seen.add("" + set.contains(k(30)));
            set.remove(k(25));
            if (!threw) break;
        }
        System.out.println("set " + seen);
    }
}
