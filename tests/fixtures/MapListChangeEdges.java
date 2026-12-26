import java.util.*;
import java.util.function.Supplier;

/**
 * HashMap's order as it grows and its conditional removal, LinkedList's clear and clone as a walk
 * or a subclass sees them, TreeMap views at the ends of their range, and unsigned parse failures.
 */
public class MapListChangeEdges {
    static final StringBuilder log = new StringBuilder();

    static void show(String name, Supplier<Object> body) {
        log.setLength(0);
        String result;
        try {
            result = String.valueOf(body.get());
        } catch (NullPointerException e) {
            result = "NullPointerException";
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        System.out.println(name + ": " + result + (log.length() == 0 ? "" : " | " + log));
    }

    static void growth() {
        for (float factor : new float[] {0.05f, 0.6f, 0.75f, 0.9f, 1.5f, 2.7f}) {
            for (int capacity : new int[] {0, 4, 16, 17}) {
                var map = new HashMap<Integer, Integer>(capacity, factor);
                StringBuilder orders = new StringBuilder();
                for (int i = 1; i <= 90; i++) {
                    // Every key lands in a low bucket of a small table and moves as it grows.
                    map.put(i * 16 + i % 3, i);
                    if (i % 5 == 0 || i < 14) {
                        orders.append(map.keySet().iterator().next()).append(',').append(map.keySet().hashCode())
                                .append(',').append(String.join("", map.keySet().stream().limit(6)
                                        .map(k -> k + ";").toList()));
                    }
                }
                System.out.println("growth " + capacity + " " + factor + " " + orders.toString().hashCode() + " "
                        + map.keySet());
            }
        }
        for (float factor : new float[] {0.6f, 0.75f, 1.5f}) {
            var map = new HashMap<Integer, Integer>(16, factor);
            map.put(32, 0);
            for (int i = 1; i <= 17; i++) {
                map.put(i, 0);
            }
            map.put(0, 0);
            System.out.println("order " + factor + " " + map.keySet());
        }
    }

    static void walkAcrossGrowth() {
        for (String kind : new String[] {"forEach", "spliterator", "iterator"}) {
            var map = new HashMap<Integer, Integer>();
            for (int i : new int[] {0, 64, 128, 192, 1, 2, 3, 4, 5, 6, 7, 8}) {
                map.put(i, i);
            }
            var seen = new ArrayList<Integer>();
            java.util.function.Consumer<Integer> grow = key -> {
                seen.add(key);
                if (seen.size() == 2) {
                    for (int x = 9; x < 14; x++) {
                        map.put(x, x);
                    }
                }
            };
            show("walk " + kind, () -> {
                switch (kind) {
                    case "forEach" -> map.keySet().forEach(grow);
                    case "spliterator" -> map.keySet().spliterator().forEachRemaining(grow);
                    default -> {
                        for (Integer key : map.keySet()) {
                            grow.accept(key);
                        }
                    }
                }
                return "done";
            });
            System.out.println("seen " + seen);
        }
    }

    static final class Key {
        final int n;
        final int hash;
        Runnable onEquals;

        Key(int n, int hash) {
            this.n = n;
            this.hash = hash;
        }

        @Override public int hashCode() {
            return hash;
        }

        @Override public boolean equals(Object other) {
            log.append(n).append(".equals(").append(other).append(") ");
            Runnable run = onEquals;
            onEquals = null;
            if (run != null) {
                run.run();
            }
            return other instanceof Key key && key.n == n;
        }

        @Override public String toString() {
            return "k" + n;
        }
    }

    static final class Value {
        final String name;
        Runnable onEquals;

        Value(String name) {
            this.name = name;
        }

        @Override public int hashCode() {
            return name.hashCode();
        }

        @Override public boolean equals(Object other) {
            log.append(name).append(".asks(").append(other).append(") ");
            Runnable run = onEquals;
            onEquals = null;
            if (run != null) {
                run.run();
            }
            return other instanceof Value value && value.name.equals(name);
        }

        @Override public String toString() {
            return name;
        }
    }

    interface Change {
        void apply(Map<Key, Value> map);
    }

    static void conditionalRemove() {
        var changes = new LinkedHashMap<String, Change>();
        changes.put("nothing", m -> { });
        changes.put("removes another in the bucket", m -> m.remove(new Key(1, 5)));
        changes.put("removes elsewhere", m -> m.remove(new Key(3, 6)));
        changes.put("adds to the bucket", m -> m.put(new Key(4, 5), new Value("d")));
        changes.put("replaces the value", m -> m.put(new Key(2, 5), new Value("z")));
        changes.put("grows the table", m -> {
            for (int i = 10; i < 40; i++) {
                m.put(new Key(i, i), new Value("x"));
            }
        });
        for (var change : changes.entrySet()) {
            for (boolean linked : new boolean[] {false, true}) {
                for (boolean entrySet : new boolean[] {false, true}) {
                    // HashMap on the JVM leaves the compared entry linked when an equals takes out
                    // the one before it, so only the linked map is compared there.
                    if (!linked && change.getKey().equals("removes another in the bucket")) {
                        continue;
                    }
                    Map<Key, Value> map = linked ? new LinkedHashMap<>() : new HashMap<>();
                    map.put(new Key(1, 5), new Value("a"));
                    map.put(new Key(2, 5), new Value("b"));
                    map.put(new Key(3, 6), new Value("c"));
                    Value given = new Value("b");
                    given.onEquals = () -> change.getValue().apply(map);
                    Key key = new Key(2, 5);
                    show((linked ? "linked " : "") + (entrySet ? "entry " : "") + change.getKey(), () ->
                            (entrySet ? map.entrySet().remove(new AbstractMap.SimpleEntry<>(key, given))
                                    : map.remove(key, given)) + " " + map.size() + " " + map);
                }
            }
        }
        var map = new HashMap<Key, Value>();
        // Second in its bucket: with the entry at the head, the JVM drops the one after it too.
        map.put(new Key(1, 5), new Value("a"));
        map.put(new Key(2, 5), new Value("b"));
        Key probe = new Key(2, 5);
        probe.onEquals = () -> map.remove(new Key(2, 5));
        show("key equals takes the entry out", () -> map.remove(probe, new Value("b")) + " " + map.size() + " " + map);
        var nulls = new HashMap<String, String>();
        nulls.put(null, "n");
        nulls.put("x", null);
        show("nulls", () -> nulls.remove(null, "m") + " " + nulls.remove("x", "y") + " " + nulls.remove("x", null)
                + " " + nulls.remove("x", null) + " " + nulls.remove(null, "n") + " " + nulls);
    }

    static class Noted extends LinkedList<String> {
        private static final long serialVersionUID = 1L;
        String tag = "tag";
        boolean on;

        @Override public boolean add(String element) {
            if (on) {
                log.append("add ").append(element).append(" at size ").append(size()).append(" mod ")
                        .append(modCount).append("; ");
            }
            return super.add(element);
        }

        @Override public Iterator<String> iterator() {
            if (on) {
                log.append("iterator; ");
            }
            return super.iterator();
        }

        int changes() {
            return modCount;
        }
    }

    static LinkedList<String> abcd() {
        return new LinkedList<>(List.of("a", "b", "c", "d"));
    }

    static void linkedList() {
        for (String at : new String[] {"a", "b", "d"}) {
            for (boolean stream : new boolean[] {false, true}) {
                var list = abcd();
                var seen = new StringBuilder();
                java.util.function.Consumer<String> clear = element -> {
                    seen.append(element).append(' ');
                    if (at.equals(element)) {
                        list.clear();
                    }
                };
                show("clear at " + at + (stream ? " in a stream" : " in a spliterator"), () -> {
                    if (stream) {
                        list.stream().forEach(clear);
                    } else {
                        list.spliterator().forEachRemaining(clear);
                    }
                    return "done";
                });
                System.out.println("saw " + seen + list);
            }
        }
        for (boolean last : new boolean[] {false, true}) {
            var list = abcd();
            Object clearing = new Object() {
                @Override public boolean equals(Object other) {
                    log.append(other).append(' ');
                    list.clear();
                    return false;
                }
            };
            show("search that clears", () -> (last ? list.removeLastOccurrence(clearing)
                    : list.removeFirstOccurrence(clearing)) + " " + list);
        }
        var counted = new Noted();
        counted.clear();
        System.out.println("changes after clearing nothing " + counted.changes());
        counted.add("x");
        counted.add("y");
        counted.clear();
        System.out.println("changes after clearing two " + counted.changes() + " " + counted.peekFirst() + " "
                + counted.peekLast());
        var source = new Noted();
        source.add("x");
        source.add("y");
        source.add("z");
        source.removeLast();
        source.on = true;
        show("clone of a subclass", () -> {
            var copy = (Noted) source.clone();
            copy.on = false;
            return copy + " " + copy.tag + " " + copy.changes() + " " + (copy.getClass() == source.getClass());
        });
        var list = abcd();
        @SuppressWarnings("unchecked")
        var view = (LinkedList<String>) list.reversed().clone();
        view.addFirst("z");
        System.out.println("clone of a reversed view " + view + " " + list);
    }

    static void treeViews() {
        Comparator<Integer> order = (a, b) -> {
            log.append('(').append(a).append(',').append(b).append(')');
            return Integer.compare(a, b);
        };
        var map = new TreeMap<Integer, String>(order);
        for (int key = 10; key <= 50; key += 10) {
            map.put(key, "v" + key);
        }
        var views = new LinkedHashMap<String, NavigableMap<Integer, String>>();
        views.put("closed", map.subMap(20, true, 40, true));
        views.put("open", map.subMap(20, false, 40, false));
        views.put("head", map.headMap(30, true));
        views.put("tail", map.tailMap(30, false));
        views.put("empty", map.subMap(25, true, 26, true));
        views.put("descending", map.subMap(20, true, 40, false).descendingMap());
        views.put("all descending", map.descendingMap());
        views.forEach((name, view) -> {
            for (int key : new int[] {5, 10, 20, 25, 30, 40, 45, 50, 55}) {
                show(name + " " + key, () -> view.lowerKey(key) + " " + view.floorKey(key) + " "
                        + view.ceilingKey(key) + " " + view.higherKey(key) + " " + view.containsKey(key) + " "
                        + view.entrySet().contains(Map.entry(key, "v" + key)) + " "
                        + view.entrySet().contains(Map.entry(key, "other")));
            }
            show(name + " no entry", () -> view.entrySet().contains("v20") + " " + view.entrySet().contains(null));
            for (int key : new int[] {5, 30}) {
                show(name + " merge " + key + " null value", () -> view.merge(key, null, (a, b) -> a));
                show(name + " merge " + key + " null function", () -> view.merge(key, "n", null));
            }
        });
    }

    static void unsigned() {
        for (String text : new String[] {"-", "-1", "-x", "+", "+-1", "4294967296x", "99999999999999999999x",
                "18446744073709551616", "+18446744073709551615", "1x"}) {
            for (int radix : new int[] {2, 10, 16, 36}) {
                show("int " + text + " " + radix, () -> Integer.toUnsignedString(Integer.parseUnsignedInt(text, radix)));
                show("long " + text + " " + radix, () -> Long.toUnsignedString(Long.parseUnsignedLong(text, radix)));
                show("int range " + text + " " + radix, () -> Integer.toUnsignedString(
                        Integer.parseUnsignedInt("ab" + text + "cd", 2, 2 + text.length(), radix)));
                show("long range " + text + " " + radix, () -> Long.toUnsignedString(
                        Long.parseUnsignedLong("ab" + text + "cd", 2, 2 + text.length(), radix)));
            }
        }
        // The largest and the next in every radix.
        for (int radix = 2; radix <= 36; radix++) {
            int r = radix;
            String max = Long.toUnsignedString(-1L, radix);
            String over = new java.math.BigInteger("18446744073709551616").toString(radix);
            show("long max " + radix, () -> Long.parseUnsignedLong(max, r));
            show("long over " + radix, () -> Long.parseUnsignedLong(over, r));
        }
    }

    public static void main(String[] args) {
        growth();
        walkAcrossGrowth();
        conditionalRemove();
        linkedList();
        treeViews();
        unsigned();
    }
}
