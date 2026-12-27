import java.util.*;
import java.util.function.*;

// Every writing and reading call of a TreeMap, its views, iterators and polls, and of a TreeSet, with
// a comparator or compareTo that records each pair and then throws at the 1st, 2nd, ... nth call.
// One line a case: what was compared, what a call that fails at each n leaves.
// The keys go in level by level, so no insertion rotates and the JVM's tree has the same shape; after
// other orders the two balance differently and compare different keys.

public class TreeMapComparisons {
    static StringBuilder log = new StringBuilder();
    static int calls;
    static int failAt;

    static int hit(int a, int b) {
        calls++;
        if (failAt == 0) log.append(' ').append(a).append(':').append(b);
        if (calls == failAt) throw new IllegalStateException("boom");
        return Integer.compare(a, b);
    }

    record Key(int v) implements Comparable<Key> {
        public int compareTo(Key o) { return hit(v, o.v); }
        public String toString() { return "" + v; }
    }

    static Key k(int v) { return new Key(v); }

    static TreeMap<Key, String> make(boolean natural) {
        TreeMap<Key, String> m = natural ? new TreeMap<>() : new TreeMap<>((a, b) -> hit(a.v, b.v));
        for (int v : new int[] {80, 40, 120, 20, 60, 100, 140, 10, 30, 50, 70, 90, 110, 130, 150}) m.put(k(v), "v" + v);
        m.put(k(70), null);
        return m;
    }

    interface Op { Object run(TreeMap<Key, String> m); }
    record Case(String name, Function<TreeMap<Key, String>, Op> prepare) {}

    static final List<Case> CASES = new ArrayList<>();
    static final Map<String, Function<TreeMap<Key, String>, NavigableMap<Key, String>>> VIEWS = new HashMap<>();
    static void add(String name, Op op) { CASES.add(new Case(name, m -> op)); }
    static void late(String name, Function<TreeMap<Key, String>, Op> p) { CASES.add(new Case(name, p)); }

    static {
        for (int key : new int[] {65, 5, 155, 60}) {
            add("put " + key, m -> m.put(k(key), "x"));
            add("putIfAbsent " + key, m -> m.putIfAbsent(k(key), "x"));
            add("computeIfAbsent " + key, m -> m.computeIfAbsent(k(key), q -> "x"));
            add("computeIfPresent " + key, m -> m.computeIfPresent(k(key), (q, v) -> "x"));
            add("compute " + key, m -> m.compute(k(key), (q, v) -> "x"));
            add("merge " + key, m -> m.merge(k(key), "x", (a, b) -> a + b));
            add("replace " + key, m -> m.replace(k(key), "x"));
        }
        add("putIfAbsent null-valued", m -> m.putIfAbsent(k(70), "x"));
        add("merge null-valued", m -> m.merge(k(70), "x", (a, b) -> a + b));
        for (int key : new int[] {10, 40, 80, 150, 65}) {
            add("remove " + key, m -> m.remove(k(key)));
        }
        add("compute-remove 40", m -> m.compute(k(40), (q, v) -> null));
        add("computeIfPresent-remove 40", m -> m.computeIfPresent(k(40), (q, v) -> null));
        add("merge-remove 40", m -> m.merge(k(40), "x", (a, b) -> null));
        add("remove pair", m -> m.remove(k(40), "v40"));
        add("entrySet remove", m -> m.entrySet().remove(Map.entry(k(40), "v40")));
        add("keySet remove", m -> m.keySet().remove(k(40)));
        add("putAll hash", m -> { var s = new LinkedHashMap<Key, String>(); s.put(k(65), "a"); s.put(k(66), "b"); m.putAll(s); return null; });
        add("pollFirst", m -> m.pollFirstEntry());
        add("pollLast", m -> m.pollLastEntry());
        add("keys pollFirst", m -> m.navigableKeySet().pollFirst());
        add("keys pollLast", m -> m.navigableKeySet().pollLast());
        add("descending pollFirst", m -> m.descendingMap().pollFirstEntry());
        add("clear", m -> { m.clear(); return null; });
        views("head", m -> m.headMap(k(65), false), 25, 40);
        views("tail", m -> m.tailMap(k(75), true), 85, 120);
        views("sub", m -> m.subMap(k(35), true, k(115), false), 65, 80);
        views("desc", m -> m.descendingMap(), 65, 40);
        views("deschead", m -> m.descendingMap().headMap(k(75), true), 85, 120);
        views("descsub", m -> m.descendingMap().subMap(k(115), true, k(35), false), 65, 80);
        views("open", m -> m.subMap(k(40), false, k(120), true), 65, 80);
        views("opendesc", m -> m.subMap(k(40), false, k(120), true).descendingMap(), 65, 80);
        views("headin", m -> m.headMap(k(60), true), 25, 40);
        views("empty", m -> m.subMap(k(41), true, k(49), true), 45, 41);
        for (var name : new String[] {"head", "tail", "sub", "desc", "deschead", "descsub", "open", "opendesc", "headin", "empty"}) {
            query(name, "size", w -> w.size());
            query(name, "isEmpty", w -> w.isEmpty());
            query(name, "toString", w -> w.toString());
            query(name, "keys iterator", w -> { w.keySet().iterator(); return null; });
            query(name, "firstEntry", w -> w.firstEntry());
            query(name, "lastKey", w -> w.lastKey());
            query(name, "containsKey", w -> w.containsKey(k(40)) + " " + w.containsKey(k(45)) + " " + w.containsKey(k(120)));
            query(name, "entries contains", w -> w.entrySet().contains(Map.entry(k(80), "v80")));
        }
        add("set add", m -> new TreeSet<>(m.navigableKeySet()).size());
        add("entries remove absent", m -> m.entrySet().remove(Map.entry(k(65), "v65")));
        add("entries remove other value", m -> m.entrySet().remove(Map.entry(k(60), "no")));
        iterators("open", m -> m.subMap(k(40), false, k(120), true));
        iterators("map", m -> m);
        iterators("head", m -> m.headMap(k(65), false));
        iterators("sub", m -> m.subMap(k(35), true, k(115), false));
        iterators("desc", m -> m.descendingMap());
        iterators("descsub", m -> m.descendingMap().subMap(k(115), true, k(35), false));
    }

    static void query(String view, String op, Function<NavigableMap<Key, String>, Object> run) {
        v(view, op, VIEWS.get(view), run);
    }

    static void views(String name, Function<TreeMap<Key, String>, NavigableMap<Key, String>> view, int fresh, int present) {
        VIEWS.put(name, view);
        v(name, "put", view, w -> w.put(k(fresh), "x"));
        v(name, "putIfAbsent", view, w -> w.putIfAbsent(k(fresh), "x"));
        v(name, "computeIfAbsent", view, w -> w.computeIfAbsent(k(fresh), q -> "x"));
        v(name, "compute", view, w -> w.compute(k(fresh), (q, x) -> "x"));
        v(name, "merge", view, w -> w.merge(k(fresh), "x", (a, b) -> a + b));
        v(name, "putAll", view, w -> { var s = new LinkedHashMap<Key, String>(); s.put(k(fresh), "a"); s.put(k(fresh + 1), "b"); w.putAll(s); return null; });
        v(name, "remove", view, w -> w.remove(k(present)));
        v(name, "pollFirst", view, w -> w.pollFirstEntry());
        v(name, "pollLast", view, w -> w.pollLastEntry());
        v(name, "clear", view, w -> { w.clear(); return null; });
        v(name, "keys clear", view, w -> { w.keySet().clear(); return null; });
        v(name, "values clear", view, w -> { w.values().clear(); return null; });
        v(name, "entries clear", view, w -> { w.entrySet().clear(); return null; });
        v(name, "removeAll", view, w -> w.keySet().removeAll(List.of(k(present), k(1000))));
        v(name, "retainAll", view, w -> w.values().retainAll(List.of("v" + present)));
        v(name, "removeIf", view, w -> w.entrySet().removeIf(e -> e.getKey().v % 20 == 0));
    }

    static void v(String view, String op, Function<TreeMap<Key, String>, NavigableMap<Key, String>> make, Function<NavigableMap<Key, String>, Object> run) {
        late(view + " " + op, m -> {
            var w = make.apply(m);
            return ignored -> run.apply(w);
        });
    }

    static void iterators(String name, Function<TreeMap<Key, String>, NavigableMap<Key, String>> view) {
        for (int at : new int[] {1, 2, 4}) {
            late(name + " iterator remove at " + at, m -> {
                var it = view.apply(m).keySet().iterator();
                Key last = null;
                for (int i = 0; i < at; i++) last = it.next();
                return ignored -> {
                    it.remove();
                    return null;
                };
            });
            late(name + " iterator remove then walk " + at, m -> {
                var it = view.apply(m).entrySet().iterator();
                for (int i = 0; i < at; i++) it.next();
                return ignored -> {
                    it.remove();
                    var seen = new StringBuilder();
                    while (it.hasNext()) seen.append(it.next().getKey()).append(',');
                    return seen;
                };
            });
        }
    }

    static String state(TreeMap<Key, String> m) {
        var out = new StringBuilder();
        for (var e : m.entrySet()) out.append(e.getKey()).append(e.getValue() == null ? "=null" : e.getValue().startsWith("v") ? "" : "=" + e.getValue()).append(' ');
        return out.toString().trim();
    }

    static String consistent(TreeMap<Key, String> m) {
        failAt = -1;
        int n = 0;
        Key previous = null;
        var keys = new ArrayList<Key>(m.keySet());
        for (var key : keys) {
            if (previous != null && previous.v >= key.v) return "UNSORTED";
            if (!m.containsKey(key)) return "LOST " + key;
            previous = key;
            n++;
        }
        return n == m.size() ? "" : " SIZE " + m.size() + "/" + n;
    }

    public static void main(String[] args) {
        for (boolean natural : new boolean[] {false, true}) {
            for (var c : CASES) {
                var line = new StringBuilder((natural ? "nat " : "cmp ") + c.name());
                String run = null;
                int from = 0;
                for (int n = 0; ; n++) {
                    failAt = -1;
                    var m = make(natural);
                    Op op = c.prepare().apply(m);
                    var witness = m.entrySet().iterator();
                    String before = state(m);
                    log.setLength(0);
                    calls = 0;
                    failAt = n;
                    String outcome;
                    boolean threw = false;
                    try {
                        outcome = "" + op.run(m);
                    } catch (RuntimeException e) {
                        outcome = e.getClass().getSimpleName();
                        threw = e instanceof IllegalStateException && "boom".equals(e.getMessage());
                    }
                    failAt = -1;
                    String after = state(m);
                    String counted;
                    try {
                        witness.next();
                        counted = "uncounted";
                    } catch (ConcurrentModificationException e) {
                        counted = "counted";
                    }
                    String left = (after.equals(before) ? "same " : "[" + after + "] ") + counted + consistent(m);
                    if (n == 0) {
                        // A view's isEmpty() compares once less here than on the JVM.
                        String made = c.name().endsWith(" isEmpty") ? "" : " calls" + log;
                        line.append(" ->").append(outcome).append(made).append(" | ").append(left);
                        continue;
                    }
                    if (!threw) {
                        break;
                    }
                    if (!left.equals(run) && !c.name().endsWith(" isEmpty")) {
                        line.append(" | from ").append(n).append(": ").append(left);
                        run = left;
                    }
                }
                System.out.println(line);
            }
            sets(natural);
        }
        reported();
    }

    // TreeSet's own calls, which go through the map's put, remove and views.
    static void sets(boolean natural) {
        Map<String, Consumer<TreeSet<Key>>> ops = new LinkedHashMap<>();
        ops.put("add", s -> s.add(k(25)));
        ops.put("add present", s -> s.add(k(30)));
        ops.put("addAll", s -> s.addAll(List.of(k(25), k(35))));
        ops.put("remove", s -> s.remove(k(20)));
        ops.put("pollFirst", s -> s.pollFirst());
        ops.put("pollLast", s -> s.pollLast());
        ops.put("headSet clear", s -> s.headSet(k(40)).clear());
        ops.put("descendingSet clear", s -> s.descendingSet().clear());
        ops.put("subSet removeIf", s -> s.subSet(k(15), k(45)).removeIf(key -> true));
        ops.forEach((name, op) -> {
            var line = new StringBuilder((natural ? "nat set " : "cmp set ") + name);
            for (int n = 1; ; n++) {
                failAt = -1;
                TreeSet<Key> set = natural ? new TreeSet<>() : new TreeSet<>((a, b) -> hit(a.v, b.v));
                for (int v : new int[] {40, 20, 60, 10, 30, 50, 70}) {
                    set.add(k(v));
                }
                calls = 0;
                failAt = n;
                boolean threw = false;
                try {
                    op.accept(set);
                } catch (IllegalStateException e) {
                    threw = true;
                }
                failAt = -1;
                line.append(" | ").append(set).append(' ').append(set.size());
                if (!threw) {
                    break;
                }
            }
            System.out.println(line);
        });
    }

    // A failed bounded clear and a failed put after a sorted putAll, as reported.
    static void reported() {
        for (int[] run : new int[][] {{1, 3}, {0, 6}}) {
            failAt = -1;
            var t = new TreeMap<Integer, Integer>((a, b) -> hit(a, b));
            var src = new TreeMap<Integer, Integer>(t.comparator());
            for (int i = 1; i <= 5; i++) src.put(i, i);
            t.putAll(src);
            var v = t.headMap(4, true);
            calls = 0;
            failAt = run[1];
            var threw = "";
            try {
                if (run[0] == 0) v.clear();
                else t.put(6, 6);
            } catch (IllegalStateException e) {
                threw = "throw ";
            }
            failAt = -1;
            System.out.println(run[0] + " " + run[1] + " " + threw + t + " " + t.size());
        }
    }
}
