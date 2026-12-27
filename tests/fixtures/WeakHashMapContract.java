import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Spliterator;
import java.util.WeakHashMap;

/**
 * What {@code WeakHashMap} does while every key is held, so no collection matters. Nothing printed
 * depends on the iteration order.
 */
public class WeakHashMapContract {
    interface Act {
        Object run() throws Exception;
    }

    static void show(String label, Act act) {
        try {
            System.out.println(label + " = " + act.run());
        } catch (IllegalArgumentException e) {
            System.out.println(label + " ! " + e.getMessage());
        } catch (Exception e) {
            System.out.println(label + " ! " + e.getClass().getName());
        }
    }

    static final class Key {
        final String name;
        int hash;

        Key(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && key.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** Holds keys for good: a local nothing reads again holds nothing. */
    static final List<Object> KEPT = new ArrayList<>();

    static <T> T kept(T key) {
        KEPT.add(key);
        return key;
    }

    static final class Cloning extends WeakHashMap<String, String> {
        Object copy() throws CloneNotSupportedException {
            return clone();
        }
    }

    static WeakHashMap<Object, Object> two() {
        WeakHashMap<Object, Object> map = new WeakHashMap<>();
        map.put("a", 1);
        map.put("b", 2);
        return map;
    }

    static List<String> sorted(Collection<?> items) {
        List<String> texts = new ArrayList<>();
        for (Object item : items) {
            texts.add(String.valueOf(item));
        }
        Collections.sort(texts);
        return texts;
    }

    static void constructors() {
        for (int capacity : new int[] {-1, 0, 1, 17, Integer.MIN_VALUE}) {
            show("capacity " + capacity, () -> new WeakHashMap<>(capacity));
        }
        for (float factor : new float[] {-1f, 0f, -0f, Float.NaN, Float.POSITIVE_INFINITY, 0.1f, 5f}) {
            show("factor " + factor, () -> {
                WeakHashMap<Object, Object> map = new WeakHashMap<>(4, factor);
                List<Object> keys = new ArrayList<>();
                for (int i = 0; i < 300; i++) {
                    keys.add(kept("x" + i));
                    map.put(keys.get(i), i);
                }
                int sum = 0;
                for (Object key : keys) {
                    sum += (Integer) map.get(key);
                }
                return map.size() + " " + sum;
            });
        }
        show("both bad", () -> new WeakHashMap<>(-1, -1f));
        show("null map", () -> new WeakHashMap<>((Map<Object, Object>) null));
        show("expected -1", () -> WeakHashMap.newWeakHashMap(-1));
        show("expected 0", () -> WeakHashMap.newWeakHashMap(0));
        show("expected 40", () -> WeakHashMap.newWeakHashMap(40));
        show("copy", () -> sorted(new WeakHashMap<>(Map.of("a", 1, "b", 2)).entrySet()));
        show("putAll null", () -> {
            new WeakHashMap<>().putAll(null);
            return "";
        });
        show("clone", () -> new Cloning().copy());
        show("interfaces", () -> ((Object) two() instanceof Cloneable) + " "
                + ((Object) two() instanceof java.io.Serializable));
    }

    static void nullKey() {
        show("null key", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            String text = "" + map.put(null, 1) + map.put(null, 2) + map.get(null) + map.containsKey(null)
                    + map.size() + map.keySet().contains(null) + map;
            for (Map.Entry<Object, Object> entry : map.entrySet()) {
                text += " " + entry.getKey() + "/" + entry.getValue() + "/" + entry.hashCode();
            }
            System.gc();
            text += " " + map.size() + map.remove(null) + map.size() + map.containsKey(null);
            return text;
        });
        show("null and zero hash", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            Key zero = kept(new Key("zero", 0));
            map.put(zero, 1);
            String text = "" + map.get(null);
            map.put(null, 2);
            return text + map.get(null) + map.get(zero) + map.remove(zero) + map.get(null);
        });
    }

    static void views() {
        show("same views", () -> {
            WeakHashMap<Object, Object> map = two();
            return (map.keySet() == map.keySet()) + " " + (map.values() == map.values()) + " "
                    + (map.entrySet() == map.entrySet());
        });
        show("keys add", () -> two().keySet().add("c"));
        show("values add", () -> two().values().add(1));
        show("entries add", () -> two().entrySet().add(null));
        show("entries", () -> {
            Set<Map.Entry<Object, Object>> set = two().entrySet();
            return "" + set.contains(null) + set.contains("a") + set.contains(Map.entry("a", 1))
                    + set.contains(Map.entry("a", 2))
                    + set.contains(new AbstractMap.SimpleEntry<>(null, null))
                    + set.remove(Map.entry("a", 2)) + set.remove(Map.entry("a", 1)) + set.remove(null)
                    + set.remove("b") + set.size();
        });
        show("null value", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            map.put("a", null);
            Set<Map.Entry<Object, Object>> set = map.entrySet();
            return "" + set.contains(new AbstractMap.SimpleEntry<>("a", null))
                    + set.contains(new AbstractMap.SimpleEntry<>("z", null)) + map.containsValue(null)
                    + map.containsValue(1) + set.remove(new AbstractMap.SimpleEntry<>("a", null)) + map.size()
                    + map.containsValue(null);
        });
        show("keys remove", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            map.put("a", null);
            return "" + map.keySet().remove("a") + map.keySet().remove("a") + map.size();
        });
        show("values remove", () -> {
            WeakHashMap<Object, Object> map = two();
            map.put("c", 1);
            return "" + map.values().remove(1) + map.size() + map.values().contains(2)
                    + map.values().removeAll(List.of(2)) + map.values().retainAll(List.of()) + map;
        });
        show("bulk", () -> {
            WeakHashMap<Object, Object> map = two();
            map.put("c", 3);
            return "" + map.keySet().removeAll(List.of("a", "z")) + map.keySet().retainAll(List.of("b"))
                    + map + map.keySet().removeIf("b"::equals) + map.values().removeIf(v -> true)
                    + map.entrySet().removeIf(e -> true) + map;
        });
        show("arrays", () -> {
            WeakHashMap<Object, Object> map = two();
            Object[] given = {9, 9, 9, 9};
            map.keySet().toArray(given);
            Arrays.sort(given, 0, 2);
            return Arrays.toString(given) + map.values().toArray().length + " "
                    + map.entrySet().toArray().getClass().getSimpleName() + " "
                    + map.keySet().toArray(new String[0]).getClass().getSimpleName();
        });
        show("wrong array", () -> two().values().toArray(new String[0]));
        show("self", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            map.put("s", map);
            return map.toString() + map.values() + map.entrySet();
        });
    }

    static void entries() {
        show("setValue", () -> {
            WeakHashMap<Object, Object> map = two();
            for (Map.Entry<Object, Object> entry : map.entrySet()) {
                entry.setValue((Integer) entry.getValue() * 10);
            }
            return map.get("a") + " " + map.get("b");
        });
        show("removed entry", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            map.put("a", 1);
            Map.Entry<Object, Object> entry = map.entrySet().iterator().next();
            map.remove("a");
            String text = entry.getKey() + " " + entry.getValue() + " " + entry.setValue(7) + " "
                    + entry.getValue() + " " + map.containsKey("a") + " " + map.entrySet().contains(entry);
            map.put("a", 99);
            text += " " + entry.getValue();
            map.clear();
            return text + " " + entry.getKey() + " " + entry.getValue();
        });
        show("equal entry", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            map.put("a", 1);
            Map.Entry<Object, Object> entry = map.entrySet().iterator().next();
            Map.Entry<Object, Object> other = Map.entry("a", 1);
            return "" + entry.equals(other) + other.equals(entry) + entry.equals(null) + entry.equals("x")
                    + (entry.hashCode() == other.hashCode()) + " " + entry;
        });
        show("mutated key", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            Key key = kept(new Key("m", 5));
            map.put(key, 1);
            key.hash = 77;
            Map.Entry<Object, Object> entry = map.entrySet().iterator().next();
            return entry.hashCode() + " " + map.hashCode() + " " + map.keySet().hashCode() + " " + map.get(key)
                    + " " + map.containsKey(key) + " " + map.entrySet().contains(entry) + " " + map.remove(key)
                    + " " + map.size();
        });
        show("equal keys", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            Key first = kept(new Key("a", 1));
            Key second = kept(new Key("a", 1));
            Key other = kept(new Key("b", 1));
            map.put(first, 1);
            map.put(other, 2);
            String text = "" + map.get(second) + map.put(second, 3) + map.size();
            for (Object key : map.keySet()) {
                text += " " + (key == first) + (key == second);
            }
            boolean kept = map.keySet().stream().anyMatch(k -> k == first);
            return text.length() + " " + kept + " " + map.remove(second) + map.size();
        });
        show("many collisions", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            List<Key> keys = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                keys.add(kept(new Key("c" + i, i % 3)));
                map.put(keys.get(i), i);
            }
            for (int i = 0; i < 100; i += 2) {
                map.remove(keys.get(i));
            }
            int sum = 0;
            for (Key key : keys) {
                Object value = map.get(key);
                sum += value == null ? 0 : (Integer) value;
            }
            return map.size() + " " + sum;
        });
    }

    static void iterators() {
        show("empty next", () -> new WeakHashMap<>().keySet().iterator().next());
        show("remove first", () -> {
            two().keySet().iterator().remove();
            return "";
        });
        show("remove twice", () -> {
            Iterator<Object> it = two().keySet().iterator();
            it.next();
            it.remove();
            it.remove();
            return "";
        });
        show("remove all", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            List<Key> keys = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                keys.add(kept(new Key("k" + i, i / 4)));
                map.put(keys.get(i), i);
            }
            int count = 0;
            for (Iterator<Object> it = map.values().iterator(); it.hasNext(); count++) {
                it.next();
                it.remove();
            }
            return count + " " + map.size() + " " + keys.size();
        });
        show("new key", () -> {
            WeakHashMap<Object, Object> map = two();
            Iterator<Object> it = map.keySet().iterator();
            it.next();
            map.put("c", 3);
            String text = "" + it.hasNext();
            try {
                it.next();
            } catch (java.util.ConcurrentModificationException e) {
                text += " changed";
            }
            return text;
        });
        show("old key", () -> {
            WeakHashMap<Object, Object> map = two();
            Iterator<Object> it = map.keySet().iterator();
            it.next();
            map.put("a", 3);
            map.put("b", 3);
            map.remove("zz");
            return it.next() != null;
        });
        show("removed key", () -> {
            WeakHashMap<Object, Object> map = two();
            Iterator<Object> it = map.keySet().iterator();
            it.next();
            map.remove("a");
            return it.next();
        });
        show("cleared", () -> {
            WeakHashMap<Object, Object> map = two();
            Iterator<Object> it = map.keySet().iterator();
            it.next();
            map.clear();
            return it.next();
        });
        show("cleared empty", () -> {
            WeakHashMap<Object, Object> map = new WeakHashMap<>();
            Iterator<Object> it = map.keySet().iterator();
            map.clear();
            return it.next();
        });
        show("remove after change", () -> {
            WeakHashMap<Object, Object> map = two();
            Iterator<Object> it = map.keySet().iterator();
            it.next();
            map.put("c", 1);
            it.remove();
            return "";
        });
        show("end after change", () -> {
            WeakHashMap<Object, Object> map = two();
            Iterator<Object> it = map.keySet().iterator();
            it.next();
            it.next();
            map.put("c", 1);
            return it.next();
        });
    }

    /** Runs {@code walk} with a callback that changes the map on the call numbered {@code at}. */
    interface Walk {
        void over(WeakHashMap<Object, Object> map, java.util.function.Consumer<Runnable> each);
    }

    /** The change adds a key, or removes the one visited first, which is never ahead again. */
    static void change(String label, int at, boolean add, Walk walk) {
        int[] calls = {0};
        WeakHashMap<Object, Object> map = two();
        Object first = map.keySet().iterator().next();
        String end = "done";
        try {
            walk.over(map, ignored -> {
                if (++calls[0] == at) {
                    if (add) {
                        map.put("c", 3);
                    } else {
                        map.remove(first);
                    }
                }
            });
        } catch (java.util.ConcurrentModificationException e) {
            end = "changed";
        }
        System.out.println(label + " at " + at + " add " + add + ": " + end + " after " + calls[0]);
    }

    static void traversals() {
        for (boolean add : new boolean[] {true, false}) {
            for (int at = 1; at <= 2; at++) {
                change("forEach", at, add, (map, each) -> map.forEach((k, v) -> each.accept(null)));
                change("replaceAll", at, add, (map, each) -> map.replaceAll((k, v) -> {
                    each.accept(null);
                    return v;
                }));
            }
        }
        change("keys forEach", 2, false, (map, each) -> map.keySet().forEach(k -> each.accept(null)));
        change("values forEach", 2, false, (map, each) -> map.values().forEach(v -> each.accept(null)));
        change("entries forEach", 2, false, (map, each) -> map.entrySet().forEach(e -> each.accept(null)));
        change("keys spliterator", 2, false,
                (map, each) -> map.keySet().spliterator().forEachRemaining(k -> each.accept(null)));
        change("values tryAdvance", 1, true,
                (map, each) -> map.values().spliterator().tryAdvance(v -> each.accept(null)));
        show("replaced", () -> {
            WeakHashMap<Object, Object> map = two();
            map.replaceAll((k, v) -> k + "" + v);
            return sorted(map.values());
        });
        show("replaced by a function that adds a key", () -> {
            WeakHashMap<Object, Object> map = two();
            try {
                map.replaceAll((k, v) -> {
                    map.put("c", 3);
                    return "new";
                });
            } catch (java.util.ConcurrentModificationException e) {
                // How many of the function's results are in the map.
                return "changed, " + java.util.Collections.frequency(map.values(), "new");
            }
            return "done";
        });
        show("forEach null", () -> {
            new WeakHashMap<>().forEach(null);
            return "";
        });
        show("replaceAll null", () -> {
            new WeakHashMap<>().replaceAll(null);
            return "";
        });
        show("defaults", () -> {
            WeakHashMap<Object, Object> map = two();
            return "" + map.merge("a", 5, (x, y) -> (Integer) x + (Integer) y) + map.compute("b", (k, v) -> null)
                    + map.putIfAbsent("z", 1) + map.computeIfPresent("z", (k, v) -> 9) + map.replace("z", 3)
                    + map.remove("z", 3) + map.getOrDefault("q", "d")
                    + map.computeIfAbsent("c", k -> {
                        map.put("d", 4);
                        return 3;
                    })
                    + sorted(map.entrySet());
        });
        show("equals", () -> {
            WeakHashMap<Object, Object> map = two();
            HashMap<Object, Object> hash = new HashMap<>(map);
            return "" + map.equals(hash) + hash.equals(map) + (map.hashCode() == hash.hashCode())
                    + map.keySet().equals(hash.keySet()) + map.entrySet().equals(hash.entrySet())
                    + map.values().equals(hash.values()) + map.equals(null) + map.equals(map);
        });
    }

    static String flags(Spliterator<?> split) {
        return split.characteristics() + " " + split.estimateSize() + " " + split.getExactSizeIfKnown();
    }

    static void spliterators() {
        show("flags", () -> {
            WeakHashMap<Object, Object> map = two();
            return flags(map.keySet().spliterator()) + ", " + flags(map.values().spliterator()) + ", "
                    + flags(map.entrySet().spliterator());
        });
        show("late binding", () -> {
            WeakHashMap<Object, Object> map = two();
            Spliterator<Object> split = map.keySet().spliterator();
            map.put("c", 1);
            List<Object> seen = new ArrayList<>();
            split.forEachRemaining(seen::add);
            return sorted(seen);
        });
        show("changed after binding", () -> {
            WeakHashMap<Object, Object> map = two();
            Spliterator<Object> split = map.values().spliterator();
            split.estimateSize();
            map.put("c", 1);
            int[] seen = {0};
            try {
                split.forEachRemaining(v -> seen[0]++);
            } catch (java.util.ConcurrentModificationException e) {
                return "changed " + (seen[0] > 0);
            }
            return seen[0];
        });
        show("null action", () -> two().keySet().spliterator().tryAdvance(null));
        show("streams", () -> {
            WeakHashMap<Object, Object> map = two();
            return map.keySet().stream().count() + " " + map.values().stream().mapToInt(v -> (Integer) v).sum()
                    + " " + map.entrySet().stream().count() + " " + map.keySet().stream().sorted().toList()
                    + map.keySet().parallelStream().count() + new ArrayList<>(map.values()).size();
        });
    }

    static void setFromMap() {
        show("set of a filled map", () -> Collections.newSetFromMap(two2()));
        show("set", () -> {
            Set<Object> set = Collections.newSetFromMap(new WeakHashMap<>());
            String text = "" + set.add("a") + set.add("a") + set.add(null) + set.contains(null) + set.remove("a")
                    + set.remove("a") + set.size() + set + set.hashCode() + set.isEmpty() + " "
                    + set.spliterator().characteristics();
            set.add("b");
            set.add("c");
            set.remove(null);
            text += sorted(set) + "" + set.stream().count() + set.containsAll(List.of("b", "c"))
                    + set.removeAll(List.of("b")) + set.retainAll(List.of("c")) + set;
            set.clear();
            return text + set.size();
        });
    }

    static WeakHashMap<Object, Boolean> two2() {
        WeakHashMap<Object, Boolean> map = new WeakHashMap<>();
        map.put("a", true);
        return map;
    }

    public static void main(String[] args) {
        constructors();
        nullKey();
        views();
        entries();
        iterators();
        traversals();
        spliterators();
        setFromMap();
    }
}
