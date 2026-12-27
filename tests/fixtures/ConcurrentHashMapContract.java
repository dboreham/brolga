import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiConsumer;

/**
 * ConcurrentHashMap's documented contract on one thread: null rules, weakly consistent iterators,
 * compute functions that change other keys or recurse on their own key, views and bulk operations.
 * Iteration order is unspecified, so nothing printed depends on it: maps and views print sorted,
 * and iteration that races with changes prints only facts the documentation promises. An implicit
 * NullPointerException prints without its message.
 */
public class ConcurrentHashMapContract {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            System.out.println(label + ": " + step.run());
        } catch (Exception e) {
            boolean implicit = e instanceof NullPointerException && (e.getMessage() == null || e.getMessage().startsWith("Cannot "));
            System.out.println(label + ": " + e.getClass().getName() + (implicit ? "" : ": " + e.getMessage()));
        }
    }

    static String sorted(Map<?, ?> m) {
        return new TreeMap<>(m).toString();
    }

    static String sorted(Collection<?> c) {
        List<String> strings = new ArrayList<>();
        for (Object o : c) {
            strings.add(String.valueOf(o));
        }
        Collections.sort(strings);
        return strings.toString();
    }

    static String sorted(CharSequence spaced) {
        return sorted(List.of(spaced.toString().trim().split(" ")));
    }

    /** A non-empty map's or collection's toString with its items sorted, keeping the brackets. */
    static String sortedText(Object o) {
        String t = o.toString();
        List<String> items = new ArrayList<>(List.of(t.substring(1, t.length() - 1).split(", ")));
        Collections.sort(items);
        return t.charAt(0) + String.join(", ", items) + t.charAt(t.length() - 1);
    }

    /** Facts about one pass that raced with changes: no key twice, and every key in {@code kept} seen. */
    static String facts(List<?> seen, Collection<?> kept) {
        Set<Object> distinct = new HashSet<>(seen);
        return "no key twice " + (distinct.size() == seen.size()) + ", every key present throughout seen " + distinct.containsAll(kept);
    }

    static ConcurrentHashMap<Integer, Integer> of(int... keyValues) {
        ConcurrentHashMap<Integer, Integer> m = new ConcurrentHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put(keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    /** A key of one hash whose next equals runs an action first. Keys of a group are equal. */
    static final class Writing {
        final String name;
        final String group;
        final int hash;
        Runnable action;
        /** When set, the names of the keys equals is asked about. */
        List<String> asks;

        Writing(String name, String group, int hash) {
            this.name = name;
            this.group = group;
            this.hash = hash;
        }

        @Override
        public boolean equals(Object o) {
            Runnable run = action;
            action = null;
            if (run != null) {
                run.run();
            }
            if (asks != null) {
                asks.add(String.valueOf(o));
            }
            return o instanceof Writing w && w.group.equals(group);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    interface Write {
        Object run(ConcurrentHashMap<Writing, String> map, Writing key);
    }

    static final String[] WRITE_NAMES = {
        "get", "containsKey", "put", "putIfAbsent", "replace", "replace old", "computeIfAbsent", "computeIfPresent",
        "compute", "merge", "remove", "remove value", "computeIfPresent to null", "compute to null", "merge to null",
        "key set remove", "entry set remove"
    };

    /** The operations before this one only read. */
    static final int FIRST_WRITE = 2;

    /** The operations from this one on remove the mapping they find. */
    static final int FIRST_REMOVAL = 10;

    static final Write[] WRITES = {
        (m, k) -> m.get(k),
        (m, k) -> m.containsKey(k),
        (m, k) -> m.put(k, "new"),
        (m, k) -> m.putIfAbsent(k, "new"),
        (m, k) -> m.replace(k, "new"),
        (m, k) -> m.replace(k, "old", "new"),
        (m, k) -> m.computeIfAbsent(k, x -> "new"),
        (m, k) -> m.computeIfPresent(k, (x, v) -> v + "+"),
        (m, k) -> m.compute(k, (x, v) -> v + "+"),
        (m, k) -> m.merge(k, "new", (a, b) -> a + b),
        (m, k) -> m.remove(k),
        (m, k) -> m.remove(k, "old"),
        (m, k) -> m.computeIfPresent(k, (x, v) -> null),
        (m, k) -> m.compute(k, (x, v) -> null),
        (m, k) -> m.merge(k, "new", (a, b) -> null),
        (m, k) -> m.keySet().remove(k),
        (m, k) -> m.entrySet().remove(Map.entry(k, "old")),
    };

    static String byName(Map<Writing, String> map) {
        Map<String, String> names = new TreeMap<>();
        map.forEach((k, v) -> names.merge(k.name, v, (a, b) -> a + " and " + b));
        return names + " " + map.size();
    }

    /**
     * Asks for a key equal to the one mapped, or with {@code other} for the key equal to the one
     * that its equals then adds. The first {@code count} operations are run.
     */
    static void writing(String label, boolean other, int count, BiConsumer<ConcurrentHashMap<Writing, String>, Writing> action) {
        for (int i = 0; i < count; i++) {
            ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
            Writing held = new Writing("held", "g", 7);
            Writing asked = new Writing("asked", "g", 7);
            map.put(other ? new Writing("other", "o", 7) : held, other ? "x" : "old");
            asked.action = () -> action.accept(map, held);
            Write write = WRITES[i];
            show(label + " " + WRITE_NAMES[i], () -> write.run(map, asked) + " " + byName(map));
        }
    }

    static void equalsThatWrites() {
        writing("equals removes", false, WRITES.length, (m, held) -> m.entrySet().removeIf(e -> e.getKey() == held));
        writing("equals clears", false, WRITES.length, (m, held) -> m.clear());
        writing("equals adds another", false, WRITES.length, (m, held) -> m.put(new Writing("added", "a", 7), "y"));
        // The adds grow the table. The JVM's map then keeps what a write or a removal should have
        // changed, so only the reads are compared.
        writing("equals adds many", false, FIRST_WRITE, (m, held) -> {
            for (int i = 0; i < 40; i++) {
                m.put(new Writing("z", "z" + i, 100 + i), "z");
            }
        });
        writing("equals adds the key", true, WRITES.length, (m, held) -> m.put(held, "old"));
        // What a removal leaves of a mapping put back is not compared.
        writing("equals puts back", false, FIRST_REMOVAL, (m, held) -> {
            m.clear();
            m.put(held, "old");
        });
    }

    /**
     * The mappings of group g by iteration, then whether a key of the group is still found once
     * one removal of it has been made.
     */
    static String unique(ConcurrentHashMap<Writing, String> map) {
        int mappings = 0;
        for (Writing k : map.keySet()) {
            if (k.group.equals("g")) {
                mappings++;
            }
        }
        Writing probe = new Writing("probe", "g", 7);
        map.remove(probe);
        return "at most one " + (mappings <= 1) + ", left after removing " + map.containsKey(probe);
    }

    /** Whether size, iteration and lookups agree. */
    static boolean whole(ConcurrentHashMap<Writing, String> map) {
        int seen = 0;
        for (Map.Entry<Writing, String> e : map.entrySet()) {
            seen++;
            if (map.get(e.getKey()) != e.getValue()) {
                return false;
            }
        }
        return seen == map.size();
    }

    /**
     * The first comparison adds a key and arms a second, which adds the key that is equal to the
     * one asked for: it is added during the search for what the first one added.
     */
    static void addsInTwoSteps() {
        for (int i = 0; i < WRITES.length; i++) {
            ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
            map.put(new Writing("a", "a", 7), "1");
            Writing asked = new Writing("asked", "g", 7);
            asked.action = () -> {
                map.put(new Writing("b", "b", 7), "2");
                asked.action = () -> map.put(new Writing("t", "g", 7), "old");
            };
            Write write = WRITES[i];
            show("adds in two steps " + WRITE_NAMES[i], () -> write.run(map, asked) + " " + byName(map) + " whole " + whole(map) + ", " + unique(map));
        }
    }

    /**
     * The first comparison removes the key that is being compared, if it is the newest, and grows
     * the table. The JVM asks about the oldest key first and may lose what a write does to a table
     * that grew, so only uniqueness is printed, and after a removal not whether the map is whole.
     */
    static void removesAndGrows() {
        for (int i = 0; i < WRITES.length; i++) {
            ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
            Writing last = new Writing("a", "a", 7);
            map.put(new Writing("t", "g", 7), "old");
            map.put(new Writing("x", "x", 23), "1");
            map.put(last, "2");
            Writing asked = new Writing("asked", "g", 7);
            asked.action = () -> {
                map.remove(last);
                for (int j = 32; j < 43; j++) {
                    map.put(new Writing("z" + j, "z" + j, j), "z");
                }
            };
            Write write = WRITES[i];
            boolean removal = i >= FIRST_REMOVAL;
            show("removes and grows " + WRITE_NAMES[i], () -> {
                write.run(map, asked);
                String kept = removal ? "" : ", whole " + whole(map);
                return unique(map) + kept;
            });
        }
    }

    /**
     * Each comparison adds another key of the hash, five times over; each added key is asked once.
     * The JVM may ask about the first key twice, so it is not printed.
     */
    static void addsEveryTime() {
        for (int i = 0; i < FIRST_REMOVAL; i++) {
            ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
            map.put(new Writing("k0", "k0", 7), "0");
            Writing asked = new Writing("asked", "g", 7);
            List<String> asks = new ArrayList<>();
            int[] added = new int[1];
            Runnable add = new Runnable() {
                @Override
                public void run() {
                    int n = ++added[0];
                    map.put(new Writing("k" + n, "k" + n, 7), "v");
                    if (n < 5) {
                        asked.action = this;
                    }
                }
            };
            asked.action = add;
            asked.asks = asks;
            Write write = WRITES[i];
            show("adds every time " + WRITE_NAMES[i], () -> {
                String result = write.run(map, asked) + " " + byName(map);
                asked.asks = null;
                asks.remove("k0");
                asks.remove("k0");
                return result + " asked " + sorted(asks) + " whole " + whole(map);
            });
        }
    }

    /**
     * The first comparison removes both mappings, so the key's equal may be compared after it is
     * gone. The operation still carries on with that mapping. Which of the two is compared first
     * depends on the order of the chain, so both orders of insertion are run. putIfAbsent and
     * computeIfAbsent are left out, since what the JVM's do depends on that order, and so are
     * removals after clear, which the JVM's map counts wrong.
     */
    static void removesBeforeTheMatch() {
        for (boolean clear : new boolean[] {true, false}) {
            for (boolean keyFirst : new boolean[] {true, false}) {
                for (int i = 0; i < (clear ? FIRST_REMOVAL : WRITES.length); i++) {
                    if (WRITE_NAMES[i].endsWith("IfAbsent")) {
                        continue;
                    }
                    ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
                    Writing held = new Writing("held", "g", 7);
                    Writing other = new Writing("other", "o", 7);
                    map.put(keyFirst ? held : other, keyFirst ? "old" : "x");
                    map.put(keyFirst ? other : held, keyFirst ? "x" : "old");
                    Writing asked = new Writing("asked", "g", 7);
                    asked.action = clear ? map::clear : () -> {
                        map.remove(other);
                        map.remove(held);
                    };
                    Write write = WRITES[i];
                    String label = (clear ? "equals clears two, " : "equals removes two, ") + (keyFirst ? "key put first " : "key put last ");
                    show(label + WRITE_NAMES[i], () -> write.run(map, asked) + " " + byName(map));
                }
            }
        }
    }

    public static void main(String[] args) {
        equalsThatWrites();
        removesBeforeTheMatch();
        addsInTwoSteps();
        removesAndGrows();
        addsEveryTime();
        nulls();
        iterators();
        computeReentry();
        racing();
        views();
        bulk();
    }

    static void nulls() {
        ConcurrentHashMap<String, Integer> m = new ConcurrentHashMap<>();
        m.put("a", 1);
        show("null: put key", () -> m.put(null, 1));
        show("null: put value", () -> m.put("a", null));
        show("null: get", () -> m.get(null));
        show("null: containsKey", () -> m.containsKey(null));
        show("null: containsValue", () -> m.containsValue(null));
        show("null: contains", () -> m.contains(null));
        show("null: remove", () -> m.remove(null));
        show("null: remove(k, null)", () -> m.remove("a", null));
        show("null: remove(null, v)", () -> m.remove(null, 1));
        show("null: getOrDefault", () -> m.getOrDefault(null, 5));
        show("null: putIfAbsent value", () -> m.putIfAbsent("b", null));
        show("null: replace value", () -> m.replace("a", null));
        show("null: replace(k, null, v)", () -> m.replace("a", null, 2));
        show("null: computeIfAbsent key", () -> m.computeIfAbsent(null, k -> 1));
        show("null: computeIfAbsent result", () -> m.computeIfAbsent("b", k -> null) + " " + m);
        show("null: compute result on absent", () -> m.compute("b", (k, v) -> null) + " " + m);
        show("null: merge value", () -> m.merge("a", null, (x, y) -> x));
        show("null: putAll with a null value", () -> { Map<String, Integer> h = new HashMap<>(); h.put("z", null); m.putAll(h); return m; });
        show("null: copy of a map with a null value", () -> { Map<String, Integer> h = new HashMap<>(); h.put("z", null); return new ConcurrentHashMap<>(h); });
        show("null: keySet contains", () -> m.keySet().contains(null));
        show("null: values contains", () -> m.values().contains(null));
        show("null: entrySet contains", () -> m.entrySet().contains(null));
        show("null: equals", () -> m.equals(null));
        show("null: entry setValue", () -> m.entrySet().iterator().next().setValue(null));
        show("null: replaceAll result", () -> { m.replaceAll((k, v) -> null); return m; });
        show("null: copy of null", () -> new ConcurrentHashMap<>((Map<String, Integer>) null));
        show("ctor: negative capacity", () -> new ConcurrentHashMap<>(-1));
        show("ctor: zero load factor", () -> new ConcurrentHashMap<>(4, 0f));
        show("ctor: NaN load factor", () -> new ConcurrentHashMap<>(4, Float.NaN));
        show("ctor: zero concurrency", () -> new ConcurrentHashMap<>(4, 0.75f, 0));
    }

    static void iterators() {
        ConcurrentHashMap<Integer, String> w = new ConcurrentHashMap<>();
        for (int i = 0; i < 8; i++) {
            w.put(i, "v" + i);
        }
        List<Object> seen = new ArrayList<>();
        for (Integer k : w.keySet()) {
            seen.add(k);
            if (k == 2) {
                w.remove(5);
                w.remove(1);
                w.put(100, "x");
                w.put(6, "new6");
                w.put(9, "v9");
            }
        }
        System.out.println("weak: removal and insertion while iterating: " + facts(seen, List.of(0, 2, 3, 4, 6, 7)) + ", map " + sorted(w));

        ConcurrentHashMap<Integer, String> one = new ConcurrentHashMap<>();
        one.put(1, "a");
        Iterator<Map.Entry<Integer, String>> it = one.entrySet().iterator();
        Map.Entry<Integer, String> first = it.next();
        one.remove(1);
        show("weak: entry of a removed mapping", () -> first.getValue());
        show("weak: its setValue puts the mapping back", () -> first.setValue("zz") + " " + one);
        show("weak: iterator remove after the map removed it", () -> { one.remove(1); it.remove(); return one; });
        Iterator<Integer> it2 = w.keySet().iterator();
        show("iterator: remove before next", () -> { it2.remove(); return null; });
        show("iterator: remove twice", () -> { it2.next(); it2.remove(); it2.remove(); return null; });
        show("iterator: next on an empty map", () -> new ConcurrentHashMap<Integer, Integer>().keySet().iterator().next());

        ConcurrentHashMap<Integer, Integer> ahead = of(1, 1, 2, 2);
        Iterator<Integer> it3 = ahead.keySet().iterator();
        ahead.remove(1);
        ahead.remove(2);
        show("weak: next after removing every key", () -> { int k = it3.next(); return (k == 1 || k == 2) + " then hasNext " + it3.hasNext(); });

        ConcurrentHashMap<Integer, Integer> v = of(1, 1);
        Iterator<Map.Entry<Integer, Integer>> it4 = v.entrySet().iterator();
        v.put(1, 100);
        Map.Entry<Integer, Integer> e1 = it4.next();
        v.put(1, 300);
        show("weak: entry value read at next", () -> e1 + " later " + e1.getValue() + " map " + v);
        Iterator<Integer> vi = v.values().iterator();
        v.put(1, 200);
        show("weak: values iterator reads at next", () -> vi.next());

        ConcurrentHashMap<Integer, Integer> grow = new ConcurrentHashMap<>();
        for (int i = 0; i < 6; i++) {
            grow.put(i, i);
        }
        List<Object> grownSeen = new ArrayList<>();
        for (Integer k : grow.keySet()) {
            grownSeen.add(k);
            if (grownSeen.size() == 2) {
                for (int i = 6; i < 40; i++) {
                    grow.put(i, i);
                }
            }
        }
        System.out.println("weak: table grew twice while iterating: " + facts(grownSeen, List.of(0, 1, 2, 3, 4, 5)) + ", size " + grow.size());

        ConcurrentHashMap<Integer, Integer> drained = of(1, 1, 2, 2, 3, 3);
        drained.forEach((k, val) -> drained.remove(k));
        show("weak: forEach removing every key", () -> drained);

        ConcurrentHashMap<Integer, Integer> reput = of(1, 1);
        int[] passes = new int[1];
        for (Integer k : reput.keySet()) {
            passes[0]++;
            reput.remove(k);
            reput.put(k, k + 1);
        }
        show("weak: removing and putting the only key again", () -> passes[0] + " " + reput);
    }

    /** Iteration while inserting and while removing, printing only what the documentation promises. */
    static void racing() {
        ConcurrentHashMap<Integer, Integer> m = new ConcurrentHashMap<>();
        for (int i = 0; i < 200; i++) {
            m.put(i, i);
        }
        List<Object> seen = new ArrayList<>();
        show("racing: insert while iterating", () -> {
            for (Integer k : m.keySet()) {
                seen.add(k);
                if (k < 200 && k % 2 == 0) {
                    m.put(1000 + k, k);
                }
            }
            return facts(seen, m.keySet().stream().filter(k -> k < 200).toList()) + ", size " + m.size();
        });
        seen.clear();
        show("racing: remove ahead and behind while iterating", () -> {
            for (Integer k : m.keySet()) {
                seen.add(k);
                if (k < 200 && k % 5 == 0) {
                    m.remove(k + 1);
                    m.remove(199 - k);
                }
            }
            return facts(seen, new ArrayList<>(m.keySet())) + ", size " + m.size();
        });
        seen.clear();
        show("racing: iterator remove of every odd key, inserting as it goes", () -> {
            Iterator<Map.Entry<Integer, Integer>> it = m.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, Integer> e = it.next();
                seen.add(e.getKey());
                if (e.getKey() % 2 != 0) {
                    it.remove();
                    m.put(100000 + 2 * e.getKey(), 0);
                }
            }
            List<Integer> left = new ArrayList<>();
            for (Integer k : m.keySet()) {
                if (k < 100000) {
                    left.add(k);
                }
            }
            return facts(seen, left) + ", positive odd keys left " + left.stream().filter(k -> k % 2 != 0).count() + ", size " + m.size();
        });
        show("racing: forEach inserting and removing", () -> {
            ConcurrentHashMap<Integer, Integer> moved = new ConcurrentHashMap<>();
            for (int i = 0; i < 100; i++) {
                moved.put(i, i);
            }
            // A JVM runs this forEach on several threads.
            List<Object> visited = Collections.synchronizedList(new ArrayList<>());
            moved.forEach(1, (k, val) -> {
                visited.add(k);
                moved.remove(k);
                moved.put(k + 1_000_000, val);
            });
            return facts(visited, List.of()) + ", size " + moved.size();
        });
    }

    static void computeReentry() {
        ConcurrentHashMap<Integer, Integer> rc = new ConcurrentHashMap<>();
        show("reentry: computeIfAbsent of the same key", () -> rc.computeIfAbsent(1, k -> rc.computeIfAbsent(1, j -> 5)));
        show("reentry: compute of the same key", () -> rc.compute(1, (k, x) -> rc.compute(1, (j, y) -> 5)));
        show("reentry: computeIfAbsent function puts its own key", () -> rc.computeIfAbsent(7, k -> { rc.put(7, 70); return 71; }) + " " + rc);
        show("reentry: compute function merges its own key", () -> rc.compute(8, (k, x) -> rc.merge(8, 1, Integer::sum)) + " " + rc);
        show("reentry: after the throws", () -> sorted(rc) + " " + rc.size());
        show("reentry: computeIfAbsent of a key in another bin", () -> rc.computeIfAbsent(3, k -> rc.computeIfAbsent(4, j -> 6)) + " " + sorted(rc));
        show("reentry: function throws", () -> rc.computeIfAbsent(500, k -> { throw new IllegalArgumentException("boom"); }));
        show("reentry: after the throw", () -> rc.containsKey(500) + " " + rc.size());
        show("reentry: merge on an absent key skips the function", () -> rc.merge(9, 5, (x, y) -> { throw new AssertionError(); }) + " " + sorted(rc));

        String[] inners = {"get same bin", "put other bin", "remove other bin", "size", "iterate"};
        String[] outers = {"computeIfAbsent", "compute absent", "compute present", "computeIfPresent", "merge present"};
        for (String outer : outers) {
            for (String inner : inners) {
                ConcurrentHashMap<Integer, Integer> m = new ConcurrentHashMap<>();
                m.put(17, 170);
                m.put(2, 20);
                if (outer.contains("resent")) {
                    m.put(1, 10);
                }
                Object[] innerResult = new Object[1];
                java.util.function.Supplier<Integer> f = () -> {
                    innerResult[0] = switch (inner) {
                        case "get same bin" -> m.get(17);
                        case "put other bin" -> m.put(3, 0);
                        case "remove other bin" -> m.remove(2);
                        case "size" -> m.size();
                        case "iterate" -> sorted(m.keySet());
                        default -> throw new IllegalStateException();
                    };
                    return 99;
                };
                show("reentry: " + outer + " / " + inner, () -> {
                    Object result = switch (outer) {
                        case "computeIfAbsent" -> m.computeIfAbsent(1, k -> f.get());
                        case "compute absent", "compute present" -> m.compute(1, (k, x) -> f.get());
                        case "computeIfPresent" -> m.computeIfPresent(1, (k, x) -> f.get());
                        case "merge present" -> m.merge(1, 5, (x, y) -> f.get());
                        default -> throw new IllegalStateException();
                    };
                    return result + " inner " + innerResult[0] + " map " + sorted(m) + " size " + m.size();
                });
            }
        }

        ConcurrentHashMap<String, Integer> memo = new ConcurrentHashMap<>();
        show("memo: recursive computeIfAbsent across bins", () -> fib(memo, 12) + " " + memo.size());
    }

    // Keys "f0".."f12" spread over bins; the JVM decides whether a nested call meets its own bin.
    static int fib(ConcurrentHashMap<String, Integer> memo, int n) {
        if (n < 2) {
            return n;
        }
        Integer known = memo.get("f" + n);
        if (known != null) {
            return known;
        }
        int value = fib(memo, n - 1) + fib(memo, n - 2);
        return memo.computeIfAbsent("f" + n, k -> value);
    }

    static void views() {
        ConcurrentHashMap<String, Integer> a = new ConcurrentHashMap<>();
        for (int i = 0; i < 10; i++) {
            a.put("k" + i, i);
        }
        show("view: mappingCount", () -> a.mappingCount());
        show("view: keySet add", () -> a.keySet().add("x"));
        show("view: keySet getMap", () -> (a.keySet().getMap() == a) + " " + a.keySet().getMappedValue());
        show("view: keySet(default) add", () -> { ConcurrentHashMap.KeySetView<String, Integer> ks = a.keySet(-1); return ks.add("new") + " " + ks.add("new") + " " + a.get("new") + " " + ks.getMappedValue(); });
        show("view: keySet(default) addAll", () -> a.keySet(7).addAll(List.of("p", "q", "k1")) + " " + a.get("p") + " " + a.get("k1"));
        show("view: keySet(null)", () -> a.keySet(null));
        show("view: keySet(default) add null", () -> a.keySet(1).add(null));
        show("view: newKeySet", () -> { ConcurrentHashMap.KeySetView<String, Boolean> s = ConcurrentHashMap.newKeySet(); s.add("b"); s.add("a"); s.add("a"); return sorted(s) + " " + s.getMappedValue() + " " + sorted(s.getMap()); });
        show("view: newKeySet(4) add null", () -> ConcurrentHashMap.<String>newKeySet(4).add(null));
        show("view: keys", () -> sorted(Collections.list(a.keys())));
        show("view: elements", () -> sorted(Collections.list(a.elements())));
        show("view: contains value", () -> a.contains(3) + " " + a.contains(-5));
        show("view: toString", () -> sortedText(a));
        show("view: values toString", () -> sortedText(a.values()));
        show("view: entrySet toString", () -> sortedText(a.entrySet()));
        show("view: hashCode", () -> a.hashCode() + " " + a.keySet().hashCode() + " " + a.entrySet().hashCode());
        show("view: equals", () -> a.equals(new HashMap<>(a)) + " " + new HashMap<>(a).equals(a) + " " + a.keySet().equals(new HashMap<>(a).keySet()));
        show("view: entrySet add", () -> a.entrySet().add(Map.entry("k1", 11)) + " " + a.get("k1") + " " + a.entrySet().add(Map.entry("zz", 1)) + " " + a.entrySet().add(Map.entry("zz", 1)));
        show("view: entrySet contains", () -> a.entrySet().contains(Map.entry("zz", 1)) + " " + a.entrySet().contains(Map.entry("zz", 2)));
        show("view: entrySet remove", () -> a.entrySet().remove(Map.entry("zz", 9)) + " " + a.entrySet().remove(Map.entry("zz", 1)) + " " + a.containsKey("zz"));
        show("view: keySet remove", () -> a.keySet().remove("k0") + " " + a.keySet().remove("k0") + " " + a.containsKey("k0"));
        show("view: values remove", () -> a.values().remove(2) + " " + a.containsKey("k2"));
        show("view: values removeIf", () -> a.values().removeIf(x -> x > 7) + " " + sorted(a));
        show("view: keySet removeAll", () -> a.keySet().removeAll(List.of("k3", "absent")) + " " + sorted(a));
        show("view: keySet retainAll", () -> a.keySet().retainAll(List.of("k4", "k5", "k6", "new", "p")) + " " + sorted(a));
        show("view: keySet toArray", () -> sorted(List.of(a.keySet().toArray(new String[0]))));
        show("view: values toArray", () -> sorted(List.of(a.values().toArray())));
        show("view: spliterator characteristics", () -> Integer.toHexString(a.keySet().spliterator().characteristics()) + " " + Integer.toHexString(a.values().spliterator().characteristics()) + " " + Integer.toHexString(a.entrySet().spliterator().characteristics()));
        show("view: stream sum", () -> a.values().stream().mapToInt(Integer::intValue).sum());
        show("view: replaceAll", () -> { a.replaceAll((k, x) -> x * 2); return sorted(a); });
        show("view: getOrDefault", () -> a.getOrDefault("nope", -1) + " " + a.getOrDefault("k4", -1));
        show("view: putIfAbsent", () -> a.putIfAbsent("k4", 0) + " " + a.putIfAbsent("k9", 9) + " " + sorted(a));
        show("view: replace", () -> a.replace("k4", 8, 80) + " " + a.replace("k4", 8, 81) + " " + a.replace("k5", 50) + " " + a.replace("none", 1) + " " + sorted(a));
        show("view: remove(k, v)", () -> a.remove("k4", 1) + " " + a.remove("k4", 80) + " " + sorted(a));
        show("view: merge", () -> a.merge("k5", 1, Integer::sum) + " " + a.merge("k5", 1, (x, y) -> null) + " " + a.merge("m", 3, Integer::sum) + " " + sorted(a));
        show("view: computeIfPresent", () -> a.computeIfPresent("m", (k, x) -> x + 1) + " " + a.computeIfPresent("m", (k, x) -> null) + " " + a.computeIfPresent("m", (k, x) -> 1) + " " + sorted(a));
        show("view: values equals is identity", () -> a.values().equals(a.values()) + " " + a.values().equals(new ArrayList<>(a.values())));
        show("view: clear through keySet", () -> { a.keySet().clear(); return a + " " + a.isEmpty() + " " + a.size(); });
        ConcurrentHashMap<Object, Object> self = new ConcurrentHashMap<>();
        self.put("me", self);
        show("view: holds itself", () -> self + " " + self.values() + " " + self.keySet());
        show("view: is a ConcurrentMap", () -> (self instanceof ConcurrentMap) + " " + (self instanceof java.io.Serializable) + " " + (self instanceof Cloneable));
        Map<String, Integer> src = new LinkedHashMap<>();
        src.put("b", 2);
        src.put("a", 1);
        show("view: copy constructor", () -> sorted(new ConcurrentHashMap<>(src)));
    }

    static void bulk() {
        ConcurrentHashMap<String, Integer> a = new ConcurrentHashMap<>();
        for (int i = 0; i < 12; i++) {
            a.put("k" + i, i);
        }
        long seq = Long.MAX_VALUE;
        StringBuilder sb = new StringBuilder();
        a.forEach(seq, (k, v) -> sb.append(k).append(' '));
        show("bulk: forEach", () -> sorted(sb));
        StringBuilder sb2 = new StringBuilder();
        a.forEach(seq, (k, v) -> v > 5 ? k : null, x -> sb2.append(x).append(' '));
        show("bulk: forEach transformed", () -> sorted(sb2));
        StringBuilder sb3 = new StringBuilder();
        a.forEachKey(seq, k -> sb3.append(k).append(' '));
        a.forEachValue(seq, v -> sb3.append(v).append(' '));
        a.forEachEntry(seq, e -> sb3.append(e).append(' '));
        a.forEachKey(seq, k -> k.endsWith("1") ? k : null, x -> sb3.append('[').append(x).append("] "));
        a.forEachValue(seq, v -> v % 5 == 0 ? v : null, x -> sb3.append('<').append(x).append("> "));
        a.forEachEntry(seq, e -> e.getValue() == 3 ? e.getKey() : null, x -> sb3.append('{').append(x).append("} "));
        show("bulk: forEach keys, values, entries", () -> sorted(sb3));
        show("bulk: search", () -> a.search(seq, (k, v) -> v == 4 ? k : null) + " " + a.search(seq, (k, v) -> null) + " " + Set.of("k7", "k8", "k9", "k10", "k11").contains(a.search(seq, (k, v) -> v > 6 ? k : null)));
        show("bulk: searchKeys, searchValues, searchEntries", () -> a.searchKeys(seq, k -> k.endsWith("7") ? k : null) + " " + Set.of(10, 11).contains(a.searchValues(seq, v -> v > 9 ? v : null)) + " " + a.searchEntries(seq, e -> e.getValue() == 2 ? e.getKey() : null));
        show("bulk: reduce", () -> a.reduce(seq, (k, v) -> k, (x, y) -> x.compareTo(y) < 0 ? x : y) + " " + a.reduce(seq, (k, v) -> null, (x, y) -> x));
        show("bulk: reduce keys", () -> a.reduceKeys(seq, (x, y) -> x.compareTo(y) > 0 ? x : y) + " " + a.reduceKeys(seq, String::length, Integer::sum));
        show("bulk: reduce values", () -> a.reduceValues(seq, Integer::sum) + " " + a.reduceValues(seq, v -> v * 2, Integer::sum));
        show("bulk: reduce entries", () -> a.reduceEntries(seq, (x, y) -> x.getValue() > y.getValue() ? x : y) + " " + a.reduceEntries(seq, e -> e.getValue(), Integer::max));
        show("bulk: reduce entries setValue", () -> a.reduceEntries(seq, (x, y) -> x).setValue(3));
        show("bulk: primitive reductions", () -> a.reduceToLong(seq, (k, v) -> v, 0L, Long::sum) + " " + a.reduceToInt(seq, (k, v) -> v, 100, Integer::sum) + " " + a.reduceToDouble(seq, (k, v) -> v / 2.0, 0.5, Double::sum));
        show("bulk: key reductions", () -> a.reduceKeysToInt(seq, String::length, 0, Integer::sum) + " " + a.reduceKeysToLong(seq, String::length, 1L, Long::sum) + " " + a.reduceKeysToDouble(seq, String::length, 0, Math::max));
        show("bulk: value reductions", () -> a.reduceValuesToInt(seq, v -> v, 0, Integer::sum) + " " + a.reduceValuesToLong(seq, v -> v, 0L, Long::max) + " " + a.reduceValuesToDouble(seq, v -> v, 0, Double::sum));
        show("bulk: entry reductions", () -> a.reduceEntriesToInt(seq, e -> e.getValue(), 0, Integer::sum) + " " + a.reduceEntriesToLong(seq, e -> e.getValue(), 0L, Long::sum) + " " + a.reduceEntriesToDouble(seq, e -> e.getValue(), 0, Double::sum));
        show("bulk: commutative reductions at threshold 1", () -> a.reduceValues(1, Integer::sum) + " " + a.reduceToLong(1, (k, v) -> v, 0L, Long::sum) + " " + a.reduceKeysToInt(1, String::length, 0, Integer::sum));
        show("bulk: on an empty map", () -> new ConcurrentHashMap<String, Integer>().reduceValues(seq, Integer::sum) + " " + new ConcurrentHashMap<String, Integer>().search(seq, (k, v) -> k));
    }
}
