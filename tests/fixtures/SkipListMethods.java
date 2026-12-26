import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Random;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.Spliterator;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Every public method of ConcurrentSkipListMap and ConcurrentSkipListSet and of their views: the
 * key set, the values, the entry set, the range views, the descending views and views of views.
 * Each case prints what the call returned or threw and, where it may have changed, the map or
 * set the view belongs to. A seeded run of changes against a TreeMap, with iterators left open
 * across them, ends the fixture.
 */
public class SkipListMethods {
    /** More steps than any walk here takes; one that goes past it has not ended. */
    static final int LIMIT = 1_000_000;
    static int steps;

    static void step() {
        if (++steps > LIMIT) {
            throw new AssertionError("a walk took more than " + LIMIT + " steps");
        }
    }

    /** The value, after counting a step: what a callback returns, so the walk that calls it is bounded. */
    static <T> T stepped(T value) {
        step();
        return value;
    }

    static String outcome(Supplier<Object> call) {
        try {
            return String.valueOf(call.get());
        } catch (IllegalArgumentException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        } catch (RuntimeException e) {
            return e.getClass().getName();
        }
    }

    static void show(String label, Supplier<Object> call) {
        System.out.println("  " + label + ": " + outcome(call));
    }

    static ConcurrentSkipListMap<Integer, String> filled(Comparator<Integer> order) {
        ConcurrentSkipListMap<Integer, String> m = new ConcurrentSkipListMap<>(order);
        for (int k = 90; k >= 0; k -= 10) {
            m.put(k, "v" + k);
        }
        return m;
    }

    static void wholeMap(String name, Comparator<Integer> order) {
        System.out.println(name);
        ConcurrentSkipListMap<Integer, String> m = new ConcurrentSkipListMap<>(order);
        show("empty", () -> m + " " + m.size() + " " + m.isEmpty() + " " + m.firstEntry() + " " + m.lastEntry()
                + " " + m.pollFirstEntry() + " " + m.pollLastEntry() + " " + m.hashCode());
        show("firstKey of none", m::firstKey);
        show("lastKey of none", m::lastKey);
        show("put", () -> m.put(30, "c") + " " + m.put(10, "a") + " " + m.put(20, "b") + " " + m.put(10, "A"));
        show("putIfAbsent", () -> m.putIfAbsent(10, "x") + " " + m.putIfAbsent(40, "d"));
        show("get", () -> m.get(10) + " " + m.get(15) + " " + m.getOrDefault(15, "none") + " "
                + m.getOrDefault(20, "none") + " " + m.containsKey(30) + " " + m.containsKey(35) + " "
                + m.containsValue("d") + " " + m.containsValue("x"));
        show("comparator", () -> m.comparator() == order);
        show("map", () -> m + " " + m.size() + " " + m.isEmpty() + " " + m.hashCode());
        show("replace", () -> m.replace(20, "B") + " " + m.replace(25, "x") + " " + m.replace(30, "c", "C") + " "
                + m.replace(30, "c", "x") + " " + m.replace(35, "c", "x"));
        show("remove", () -> m.remove(40) + " " + m.remove(40) + " " + m.remove(30, "c") + " " + m.remove(30, "C")
                + " " + m.remove(35, "C") + " " + m);
        show("computeIfAbsent", () -> m.computeIfAbsent(30, k -> "c" + k) + " " + m.computeIfAbsent(30, k -> "x")
                + " " + m.computeIfAbsent(35, k -> null) + " " + m);
        show("computeIfPresent", () -> m.computeIfPresent(30, (k, v) -> v + k) + " "
                + m.computeIfPresent(35, (k, v) -> "x") + " " + m.computeIfPresent(30, (k, v) -> null) + " " + m);
        show("compute", () -> m.compute(40, (k, v) -> v + "/" + k) + " " + m.compute(40, (k, v) -> v + "/" + k)
                + " " + m.compute(40, (k, v) -> null) + " " + m.compute(45, (k, v) -> null) + " " + m);
        show("merge", () -> m.merge(50, "e", String::concat) + " " + m.merge(50, "f", String::concat) + " "
                + m.merge(50, "g", (a, b) -> null) + " " + m);
        show("forEach", () -> {
            StringBuilder sb = new StringBuilder();
            m.forEach((k, v) -> stepped(sb).append(k).append(v).append(' '));
            return sb;
        });
        show("replaceAll", () -> {
            m.replaceAll((k, v) -> stepped(v + v));
            return m;
        });
        show("putAll", () -> {
            Map<Integer, String> more = new LinkedHashMap<>();
            more.put(70, "g");
            more.put(5, "z");
            more.put(10, "a");
            m.putAll(more);
            return m;
        });
        show("ends", () -> m.firstKey() + " " + m.lastKey() + " " + m.firstEntry() + " " + m.lastEntry());
        show("near 20", () -> m.lowerKey(20) + " " + m.floorKey(20) + " " + m.ceilingKey(20) + " " + m.higherKey(20)
                + " " + m.lowerEntry(20) + " " + m.floorEntry(20) + " " + m.ceilingEntry(20) + " "
                + m.higherEntry(20));
        show("near 15", () -> m.lowerKey(15) + " " + m.floorKey(15) + " " + m.ceilingKey(15) + " " + m.higherKey(15));
        show("near the ends", () -> m.lowerKey(-1) + " " + m.floorKey(-1) + " " + m.ceilingKey(-1) + " "
                + m.higherKey(-1) + " " + m.lowerKey(99) + " " + m.floorKey(99) + " " + m.ceilingKey(99) + " "
                + m.higherKey(99) + " " + m.lowerEntry(m.firstKey()) + " " + m.higherEntry(m.lastKey()));
        show("poll", () -> m.pollFirstEntry() + " " + m.pollLastEntry() + " " + m);
        show("putFirst", () -> m.putFirst(1, "x"));
        show("putLast", () -> m.putLast(99, "x"));
        show("an entry's setValue", () -> m.firstEntry().setValue("x"));
        show("an iterator's entry's setValue", () -> m.entrySet().iterator().next().setValue("x"));
        show("a found entry's setValue", () -> m.ceilingEntry(m.firstKey()).setValue("x"));
        show("a polled entry", () -> {
            Map.Entry<Integer, String> e = m.pollFirstEntry();
            m.put(e.getKey(), "again");
            return e + " " + e.getKey() + " " + e.getValue() + " " + e.equals(Map.entry(e.getKey(), e.getValue()))
                    + " " + (e.hashCode() == Map.entry(e.getKey(), e.getValue()).hashCode()) + " " + m;
        });
        show("equals", () -> m.equals(new HashMap<>(m)) + " " + new HashMap<>(m).equals(m) + " "
                + m.equals(new TreeMap<>(m)) + " " + m.equals(m.clone()) + " " + m.equals(null) + " "
                + m.equals("map") + " " + m.equals(new HashMap<>()) + " " + (m.hashCode() == new HashMap<>(m).hashCode()));
        show("equals a map with another value", () -> {
            Map<Integer, String> other = new HashMap<>(m);
            other.put(m.firstKey(), "other");
            return m.equals(other);
        });
        show("equals a map with one more", () -> {
            Map<Integer, String> other = new HashMap<>(m);
            other.put(1000, "other");
            return m.equals(other) + " " + other.equals(m);
        });
        show("equals a map with one fewer", () -> {
            Map<Integer, String> other = new HashMap<>(m);
            other.remove(m.firstKey());
            return m.equals(other) + " " + other.equals(m);
        });
        show("equals a map with a null value", () -> {
            Map<Integer, String> other = new HashMap<>(m);
            other.put(m.firstKey(), null);
            return m.equals(other);
        });
        show("equals a map with keys of another class", () -> {
            Map<Object, Object> other = new HashMap<>(m);
            other.remove(m.firstKey());
            other.put("key", "value");
            return m.equals(other);
        });
        show("clone", () -> {
            ConcurrentSkipListMap<Integer, String> copy = m.clone();
            copy.put(1, "copy");
            m.put(2, "mine");
            String result = copy + " " + m + " " + (copy.comparator() == order) + " " + copy.getClass().getName();
            m.remove(2);
            return result;
        });
        show("clear", () -> {
            m.clear();
            return m + " " + m.size() + " " + m.isEmpty();
        });
    }

    static void refusals() {
        System.out.println("what is refused");
        ConcurrentSkipListMap<Integer, String> m = filled(null);
        show("get(null)", () -> m.get(null));
        show("getOrDefault(null)", () -> m.getOrDefault(null, "d"));
        show("containsKey(null)", () -> m.containsKey(null));
        show("containsValue(null)", () -> m.containsValue(null));
        show("put(null, v)", () -> m.put(null, "v"));
        show("put(k, null)", () -> m.put(1, null));
        show("putIfAbsent(null, v)", () -> m.putIfAbsent(null, "v"));
        show("putIfAbsent(k, null)", () -> m.putIfAbsent(10, null));
        show("putIfAbsent(absent, null)", () -> m.putIfAbsent(11, null));
        show("remove(null)", () -> m.remove(null));
        show("remove(null, v)", () -> m.remove(null, "v"));
        show("remove(k, null)", () -> m.remove(10, null));
        show("remove(null, null)", () -> m.remove(null, null));
        show("replace(null, v)", () -> m.replace(null, "v"));
        show("replace(k, null)", () -> m.replace(10, null));
        show("replace(absent, null)", () -> m.replace(11, null));
        show("replace(null, v, v)", () -> m.replace(null, "v", "v"));
        show("replace(k, null, v)", () -> m.replace(10, null, "v"));
        show("replace(k, v, null)", () -> m.replace(10, "v10", null));
        show("replace(absent, null, null)", () -> m.replace(11, null, null));
        show("compute(null, f)", () -> m.compute(null, (k, v) -> v));
        show("compute(k, null)", () -> m.compute(10, null));
        show("computeIfAbsent(null, f)", () -> m.computeIfAbsent(null, k -> "v"));
        show("computeIfAbsent(present, null)", () -> m.computeIfAbsent(10, null));
        show("computeIfPresent(null, f)", () -> m.computeIfPresent(null, (k, v) -> v));
        show("computeIfPresent(absent, null)", () -> m.computeIfPresent(11, null));
        show("merge(null, v, f)", () -> m.merge(null, "v", (a, b) -> a));
        show("merge(k, null, f)", () -> m.merge(10, null, (a, b) -> a));
        show("merge(absent, v, null)", () -> m.merge(11, "v", null));
        show("forEach(null)", () -> {
            m.forEach(null);
            return "returned";
        });
        show("replaceAll(null)", () -> {
            m.replaceAll(null);
            return "returned";
        });
        show("forEach(null) of an empty map", () -> {
            new ConcurrentSkipListMap<Integer, String>().forEach(null);
            return "returned";
        });
        show("replaceAll(null) of an empty map", () -> {
            new ConcurrentSkipListMap<Integer, String>().replaceAll(null);
            return "returned";
        });
        show("replaceAll to null", () -> {
            try {
                m.replaceAll((k, v) -> stepped(k == 30 ? null : v + "!"));
                return "returned";
            } finally {
                System.out.println("    " + m);
            }
        });
        show("putAll(null)", () -> {
            m.putAll(null);
            return "returned";
        });
        show("putAll with a null value", () -> {
            Map<Integer, String> more = new LinkedHashMap<>();
            more.put(1, "a");
            more.put(2, null);
            more.put(3, "c");
            try {
                m.putAll(more);
                return "returned";
            } finally {
                System.out.println("    " + m);
            }
        });
        show("putAll with a null key", () -> {
            Map<Integer, String> more = new LinkedHashMap<>();
            more.put(4, "a");
            more.put(null, "b");
            m.putAll(more);
            return "returned";
        });
        show("lowerKey(null)", () -> m.lowerKey(null));
        show("floorEntry(null)", () -> m.floorEntry(null));
        show("ceilingKey(null)", () -> m.ceilingKey(null));
        show("higherEntry(null)", () -> m.higherEntry(null));
        show("subMap(null, k)", () -> m.subMap(null, 10));
        show("subMap(k, null)", () -> m.subMap(10, null));
        show("subMap(null, true, k, true)", () -> m.subMap(null, true, 10, true));
        show("headMap(null)", () -> m.headMap(null));
        show("headMap(null, true)", () -> m.headMap(null, true));
        show("tailMap(null)", () -> m.tailMap(null));
        show("tailMap(null, false)", () -> m.tailMap(null, false));
        show("new map of a null map", () -> new ConcurrentSkipListMap<Integer, String>((Map<Integer, String>) null));
        show("new map of a null sorted map",
                () -> new ConcurrentSkipListMap<Integer, String>((SortedMap<Integer, String>) null));
        show("new map of a null comparator",
                () -> new ConcurrentSkipListMap<Integer, String>((Comparator<Integer>) null).comparator());
        show("new map of a map with a null value", () -> {
            Map<Integer, String> source = new HashMap<>();
            source.put(1, null);
            return new ConcurrentSkipListMap<>(source);
        });
        show("new map of a sorted map with a null value", () -> {
            TreeMap<Integer, String> source = new TreeMap<>();
            source.put(1, null);
            return new ConcurrentSkipListMap<>(source);
        });
        show("new map of a sorted map with a null key", () -> {
            TreeMap<Integer, String> source = new TreeMap<>(Comparator.nullsFirst(Comparator.naturalOrder()));
            source.put(null, "v");
            return new ConcurrentSkipListMap<>(source);
        });

        ConcurrentSkipListMap<Object, Object> any = new ConcurrentSkipListMap<>();
        show("a key that cannot be compared, in an empty map", () -> any.get(new Object()) + " "
                + any.containsKey(new Object()) + " " + any.remove(new Object()) + " " + any.lowerKey(new Object())
                + " " + any.keySet().contains(new Object()) + " " + any.entrySet().contains(Map.entry(new Object(), 1)));
        show("put of one", () -> any.put(new Object(), 1));
        show("putIfAbsent of one", () -> any.putIfAbsent(new Object(), 1));
        show("computeIfAbsent of one", () -> any.computeIfAbsent(new Object(), k -> 1));
        show("merge of one", () -> any.merge(new Object(), 1, (a, b) -> a));
        any.put("text", 1);
        show("a key of another class", () -> any.put(1, 1));
        show("get of one", () -> any.get(1));
        show("containsKey of one", () -> any.containsKey(1));
        show("remove of one", () -> any.remove(1));
        show("ceilingKey of one", () -> any.ceilingKey(1));
        show("its key set's contains", () -> any.keySet().contains(1));
        show("its entry set's contains", () -> any.entrySet().contains(Map.entry(1, 1)));
        show("its entry set's remove", () -> any.entrySet().remove(Map.entry(1, 1)));
        show("subMap of two", () -> any.subMap(1, 2));
        show("the map after", () -> any);

        ConcurrentSkipListSet<Integer> s = new ConcurrentSkipListSet<>(List.of(1, 2, 3));
        show("set add(null)", () -> s.add(null));
        show("set contains(null)", () -> s.contains(null));
        show("set remove(null)", () -> s.remove(null));
        show("set lower(null)", () -> s.lower(null));
        show("set floor(null)", () -> s.floor(null));
        show("set ceiling(null)", () -> s.ceiling(null));
        show("set higher(null)", () -> s.higher(null));
        show("set subSet(null, e)", () -> s.subSet(null, 2));
        show("set headSet(null)", () -> s.headSet(null));
        show("set tailSet(null, true)", () -> s.tailSet(null, true));
        show("set addAll(null)", () -> s.addAll(null));
        show("set addAll with a null", () -> s.addAll(Arrays.asList(7, null, 8)) + " " + s);
        show("set removeAll(null)", () -> s.removeAll(null));
        show("set retainAll(null)", () -> s.retainAll(null));
        show("set containsAll(null)", () -> s.containsAll(null));
        show("set removeIf(null)", () -> s.removeIf(null));
        show("set forEach(null)", () -> {
            s.forEach(null);
            return "returned";
        });
        show("empty set removeAll(null)", () -> new ConcurrentSkipListSet<Integer>().removeAll(null));
        show("empty set retainAll(null)", () -> new ConcurrentSkipListSet<Integer>().retainAll(null));
        show("new set of a null collection", () -> new ConcurrentSkipListSet<Integer>((Collection<Integer>) null));
        show("new set of a null sorted set", () -> new ConcurrentSkipListSet<Integer>((SortedSet<Integer>) null));
        show("new set of a collection with a null", () -> new ConcurrentSkipListSet<>(Arrays.asList(1, null)));
        show("new set of a null comparator",
                () -> new ConcurrentSkipListSet<Integer>((Comparator<Integer>) null).comparator());
        show("set of elements that cannot be compared", () -> new ConcurrentSkipListSet<Object>().add(new Object()));
        show("set contains of one, empty", () -> new ConcurrentSkipListSet<Object>().contains(new Object()));
        show("set addFirst", () -> {
            s.addFirst(0);
            return "returned";
        });
        show("set addLast", () -> {
            s.addLast(9);
            return "returned";
        });
        show("the set after", () -> s);
    }

    record View(String name, Function<ConcurrentSkipListMap<Integer, String>, ConcurrentNavigableMap<Integer, String>> of) {
    }

    static final List<View> VIEWS = List.of(
            new View("descendingMap()", m -> m.descendingMap()),
            new View("descendingMap().descendingMap()", m -> m.descendingMap().descendingMap()),
            new View("subMap(20, 60)", m -> m.subMap(20, 60)),
            new View("subMap(20, false, 60, true)", m -> m.subMap(20, false, 60, true)),
            new View("subMap(25, true, 55, true)", m -> m.subMap(25, true, 55, true)),
            new View("subMap(40, 40)", m -> m.subMap(40, 40)),
            new View("subMap(40, true, 40, true)", m -> m.subMap(40, true, 40, true)),
            new View("headMap(40)", m -> m.headMap(40)),
            new View("headMap(40, true)", m -> m.headMap(40, true)),
            new View("tailMap(40)", m -> m.tailMap(40)),
            new View("tailMap(40, false)", m -> m.tailMap(40, false)),
            new View("subMap(10, 80).subMap(20, 60)", m -> m.subMap(10, 80).subMap(20, 60)),
            new View("subMap(10, 80).headMap(50, true)", m -> m.subMap(10, 80).headMap(50, true)),
            new View("subMap(10, 80).tailMap(50, false)", m -> m.subMap(10, 80).tailMap(50, false)),
            new View("subMap(20, 60).descendingMap()", m -> m.subMap(20, 60).descendingMap()),
            new View("descendingMap().subMap(60, 20)", m -> m.descendingMap().subMap(60, 20)),
            new View("descendingMap().headMap(40)", m -> m.descendingMap().headMap(40)),
            new View("descendingMap().tailMap(40, false)", m -> m.descendingMap().tailMap(40, false)),
            new View("descendingMap().subMap(70, true, 20, true).descendingMap()",
                    m -> m.descendingMap().subMap(70, true, 20, true).descendingMap()),
            new View("reversed().headMap(30).reversed()", m -> (ConcurrentNavigableMap<Integer, String>)
                    ((ConcurrentNavigableMap<Integer, String>) m.reversed().headMap(30)).reversed()),
            new View("tailMap(40).descendingMap().tailMap(60, true).descendingMap().subMap(50, 60)",
                    m -> m.tailMap(40).descendingMap().tailMap(60, true).descendingMap().subMap(50, 60)));

    static final int[] PROBES = {-5, 0, 15, 20, 25, 40, 55, 60, 65, 90, 95};

    static void mapView(View view) {
        System.out.println("map view " + view.name());
        ConcurrentSkipListMap<Integer, String> m = filled(null);
        ConcurrentNavigableMap<Integer, String> v = view.of().apply(m);
        show("view", () -> v + " " + v.size() + " " + v.isEmpty() + " " + v.hashCode() + " "
                + v.equals(new HashMap<>(v)) + " " + new HashMap<>(v).equals(v) + " " + v.equals(m) + " "
                + v.equals(view.of().apply(m)) + " " + v.equals(null));
        show("views", () -> v.keySet() + " " + v.navigableKeySet() + " " + v.descendingKeySet() + " " + v.values()
                + " " + v.entrySet() + " " + v.descendingMap() + " " + v.reversed());
        show("sequenced views", () -> v.sequencedKeySet() + " " + v.sequencedValues() + " " + v.sequencedEntrySet()
                + " " + v.sequencedKeySet().reversed() + " " + v.sequencedValues().reversed() + " "
                + v.sequencedEntrySet().reversed());
        show("the same views each time, and the same again when reversed twice", () -> (v.keySet() == v.keySet()) + " " + (v.keySet() == v.navigableKeySet())
                + " " + (v.values() == v.values()) + " " + (v.entrySet() == v.entrySet()) + " "
                + v.descendingMap().descendingMap().equals(v)
                + " " + v.reversed().reversed().equals(v) + " " + v.descendingKeySet().descendingSet().equals(v.keySet()));
        show("comparator", () -> {
            Comparator<? super Integer> order = v.comparator();
            return order == null ? "none" : "" + Integer.signum(order.compare(1, 2));
        });
        show("ends", () -> v.firstEntry() + " " + v.lastEntry());
        show("firstKey", v::firstKey);
        show("lastKey", v::lastKey);
        for (int probe : PROBES) {
            show("at " + probe, () -> v.lowerKey(probe) + " " + v.floorKey(probe) + " " + v.ceilingKey(probe) + " "
                    + v.higherKey(probe) + " " + v.lowerEntry(probe) + " " + v.floorEntry(probe) + " "
                    + v.ceilingEntry(probe) + " " + v.higherEntry(probe) + " " + v.get(probe) + " "
                    + v.containsKey(probe) + " " + v.getOrDefault(probe, "none") + " " + v.keySet().contains(probe)
                    + " " + v.entrySet().contains(Map.entry(probe, "v" + probe)));
        }
        show("containsValue", () -> v.containsValue("v40") + " " + v.containsValue("v0") + " "
                + v.values().contains("v50") + " " + v.values().contains("v90"));
        for (int probe : new int[] {-5, 15, 20, 45, 60, 95}) {
            show("put " + probe, () -> v.put(probe, "p"));
            show("putIfAbsent " + probe, () -> v.putIfAbsent(probe, "q"));
            show("replace " + probe, () -> v.replace(probe, "r"));
            show("replace " + probe + " if", () -> v.replace(probe, "r", "s") + " " + v.replace(probe, "r", "s"));
            show("compute " + probe, () -> v.compute(probe, (k, old) -> old + "c"));
            show("compute " + probe + " to nothing", () -> v.compute(probe, (k, old) -> null));
            show("computeIfAbsent " + probe, () -> v.computeIfAbsent(probe, k -> "a" + k));
            show("computeIfAbsent " + probe + " to nothing", () -> v.computeIfAbsent(probe + 1, k -> null));
            show("computeIfPresent " + probe, () -> v.computeIfPresent(probe, (k, old) -> old + "p"));
            show("merge " + probe, () -> v.merge(probe, "m", String::concat));
            show("the map", () -> m);
            show("merge " + probe + " to nothing", () -> v.merge(probe, "m", (a, b) -> null));
            show("remove " + probe + " if", () -> {
                String before = m.get(probe);
                if (before == null) {
                    m.put(probe, "v" + probe);
                }
                return v.remove(probe, "other") + " " + v.remove(probe, "v" + probe) + " " + m.containsKey(probe);
            });
            show("remove " + probe, () -> {
                m.put(probe, "v" + probe);
                return v.remove(probe) + " " + v.remove(probe) + " " + m.remove(probe);
            });
        }
        show("the map", () -> m);
        show("a write with both a key outside and a null", () -> outcome(() -> v.put(1000, null)) + " "
                + outcome(() -> v.putIfAbsent(1000, null)) + " " + outcome(() -> v.replace(1000, null)) + " "
                + outcome(() -> v.replace(1000, null, null)) + " " + outcome(() -> v.remove(1000, null)) + " "
                + outcome(() -> v.merge(1000, null, (a, b) -> a)));
        show("nulls", () -> outcome(() -> v.get(null)) + " " + outcome(() -> v.containsKey(null)) + " "
                + outcome(() -> v.remove(null)) + " " + outcome(() -> v.put(null, "v")) + " "
                + outcome(() -> v.containsValue(null)) + " " + outcome(() -> v.lowerKey(null)) + " "
                + outcome(() -> v.ceilingEntry(null)) + " " + outcome(() -> v.keySet().contains(null)) + " "
                + outcome(() -> v.keySet().remove(null)) + " " + outcome(() -> v.values().contains(null)) + " "
                + outcome(() -> v.values().remove(null)) + " " + outcome(() -> v.entrySet().contains(null)) + " "
                + outcome(() -> v.entrySet().contains(new AbstractMap.SimpleEntry<>(null, "v"))) + " "
                + outcome(() -> v.entrySet().contains(new AbstractMap.SimpleEntry<>(30, null))) + " "
                + outcome(() -> v.entrySet().remove(new AbstractMap.SimpleEntry<>(null, "v"))) + " "
                + outcome(() -> v.entrySet().remove(new AbstractMap.SimpleEntry<>(30, null))) + " "
                + outcome(() -> v.headMap(null)) + " " + outcome(() -> v.tailMap(null, true)) + " "
                + outcome(() -> v.subMap(null, 30)) + " " + outcome(() -> v.subMap(30, null)));
        show("what cannot be added", () -> outcome(() -> v.putFirst(30, "x")) + " " + outcome(() -> v.putLast(30, "x"))
                + " " + outcome(() -> v.keySet().add(30)) + " " + outcome(() -> v.keySet().addAll(List.of(30))) + " "
                + outcome(() -> v.keySet().addAll(List.of())) + " " + outcome(() -> v.values().add("x")) + " "
                + outcome(() -> v.entrySet().add(Map.entry(30, "x"))) + " "
                + outcome(() -> {
                    v.sequencedKeySet().addFirst(30);
                    return "added";
                }) + " " + outcome(() -> {
                    v.sequencedValues().addLast("x");
                    return "added";
                }));
        show("an entry's setValue", () -> v.isEmpty() ? "none" : outcome(() -> v.firstEntry().setValue("x")) + " "
                + outcome(() -> v.entrySet().iterator().next().setValue("x")) + " "
                + outcome(() -> v.sequencedEntrySet().getFirst().setValue("x")));
        for (int from : new int[] {-5, 20, 40, 60, 95}) {
            for (int to : new int[] {-5, 20, 40, 60, 95}) {
                show("subMap(" + from + ", " + to + ")", () -> v.subMap(from, to) + " " + outcome(() -> v.subMap(from, false, to, true))
                        + " " + outcome(() -> v.subMap(from, true, to, true)) + " " + outcome(() -> v.subMap(from, false, to, false)));
            }
            show("headMap(" + from + ")", () -> v.headMap(from) + " " + outcome(() -> v.headMap(from, true)));
            show("tailMap(" + from + ")", () -> v.tailMap(from) + " " + outcome(() -> v.tailMap(from, false)));
        }
        show("putAll", () -> {
            Map<Integer, String> more = new LinkedHashMap<>();
            more.put(30, "thirty");
            more.put(45, "new");
            more.put(1000, "outside");
            more.put(50, "fifty");
            try {
                v.putAll(more);
                return "returned";
            } finally {
                System.out.println("    " + m);
            }
        });
        show("forEach", () -> {
            StringBuilder sb = new StringBuilder();
            v.forEach((k, value) -> stepped(sb).append(k).append(value).append(' '));
            return sb;
        });
        show("replaceAll", () -> {
            v.replaceAll((k, value) -> stepped(value + "'"));
            return m;
        });
        show("pollFirstEntry", () -> v.pollFirstEntry() + " " + m);
        show("pollLastEntry", () -> v.pollLastEntry() + " " + m);
        show("its key set's pollFirst and pollLast", () -> v.navigableKeySet().pollFirst() + " "
                + v.navigableKeySet().pollLast() + " " + m);
        show("its descending map's polls", () -> v.descendingMap().pollFirstEntry() + " "
                + v.descendingMap().pollLastEntry() + " " + m);
        show("its sequenced views' removals", () -> {
            for (int k = 0; k <= 90; k += 10) {
                m.put(k, "v" + k);
            }
            return outcome(() -> v.sequencedKeySet().removeFirst()) + " "
                    + outcome(() -> v.sequencedValues().removeLast()) + " "
                    + outcome(() -> v.sequencedEntrySet().removeFirst()) + " "
                    + outcome(() -> v.sequencedKeySet().reversed().removeFirst()) + " "
                    + outcome(() -> v.sequencedKeySet().getFirst()) + " " + outcome(() -> v.sequencedValues().getLast())
                    + " " + outcome(() -> v.sequencedEntrySet().getLast()) + " " + m;
        });
        show("removal through its views", () -> {
            for (int k = 0; k <= 90; k += 10) {
                m.put(k, "v" + k);
            }
            return v.keySet().remove(30) + " " + v.keySet().remove(30) + " " + v.keySet().remove(0) + " "
                    + v.keySet().remove(90) + " " + v.values().remove("v40") + " " + v.values().remove("v40") + " "
                    + v.values().remove("v0") + " " + v.entrySet().remove(Map.entry(50, "other")) + " "
                    + v.entrySet().remove(Map.entry(50, "v50")) + " " + v.entrySet().remove(Map.entry(90, "v90"))
                    + " " + v.entrySet().remove("v50") + " " + m;
        });
        show("removal through its views' iterators", () -> {
            for (int k = 0; k <= 90; k += 10) {
                m.put(k, "v" + k);
            }
            StringBuilder sb = new StringBuilder();
            for (Collection<?> c : List.of(v.keySet(), v.values(), v.entrySet(), v.descendingKeySet(),
                    v.sequencedValues(), v.descendingMap().entrySet())) {
                Iterator<?> it = c.iterator();
                sb.append(outcome(() -> {
                    it.remove();
                    return "removed";
                })).append(' ');
                if (it.hasNext()) {
                    sb.append(it.next()).append(' ');
                    it.remove();
                    sb.append(outcome(() -> {
                        it.remove();
                        return "removed";
                    })).append(' ');
                }
            }
            return sb.append(m);
        });
        show("bulk removal through its views", () -> {
            for (int k = 0; k <= 90; k += 10) {
                m.put(k, "v" + k);
            }
            return v.keySet().removeAll(List.of(0, 20, 30)) + " " + v.keySet().retainAll(List.of(0, 40, 50, 60, 90))
                    + " " + v.values().removeAll(List.of("v0", "v40")) + " " + v.values().removeIf(s -> stepped(s.equals("v60")))
                    + " " + v.entrySet().removeIf(e -> stepped(e.getKey() == 90)) + " "
                    + v.entrySet().retainAll(List.of(Map.entry(50, "v50"), Map.entry(40, "v40"))) + " "
                    + v.keySet().removeIf(k -> stepped(k == 50)) + " " + m;
        });
        show("clear", () -> {
            for (int k = 0; k <= 90; k += 10) {
                m.put(k, "v" + k);
            }
            v.clear();
            return m + " " + v + " " + v.size() + " " + v.isEmpty();
        });
        show("its views' clear", () -> {
            StringBuilder sb = new StringBuilder();
            for (int which = 0; which < 4; which++) {
                for (int k = 0; k <= 90; k += 10) {
                    m.put(k, "v" + k);
                }
                if (which == 3) {
                    v.descendingMap().clear();
                } else {
                    (which == 0 ? v.keySet() : which == 1 ? v.values() : v.entrySet()).clear();
                }
                sb.append(m.keySet()).append(' ');
            }
            return sb;
        });
        show("empty", () -> v + " " + v.firstEntry() + " " + v.lastEntry() + " " + v.pollFirstEntry() + " "
                + v.pollLastEntry() + " " + v.keySet().pollFirst() + " " + outcome(v::firstKey) + " "
                + outcome(v::lastKey) + " " + outcome(() -> v.keySet().first()) + " "
                + outcome(() -> v.navigableKeySet().removeFirst()) + " "
                + outcome(() -> v.sequencedKeySet().getFirst()) + " " + outcome(() -> v.sequencedEntrySet().removeLast())
                + " " + v.keySet().iterator().hasNext() + " " + outcome(() -> v.values().iterator().next()));
    }

    record SetView(String name, Function<NavigableSet<Integer>, NavigableSet<Integer>> of) {
    }

    static final List<SetView> SET_VIEWS = List.of(
            new SetView("the set", s -> s),
            new SetView("descendingSet()", s -> s.descendingSet()),
            new SetView("descendingSet().descendingSet()", s -> s.descendingSet().descendingSet()),
            new SetView("reversed()", s -> s.reversed()),
            new SetView("subSet(20, 60)", s -> (NavigableSet<Integer>) s.subSet(20, 60)),
            new SetView("subSet(20, false, 60, true)", s -> s.subSet(20, false, 60, true)),
            new SetView("headSet(40)", s -> (NavigableSet<Integer>) s.headSet(40)),
            new SetView("headSet(40, true)", s -> s.headSet(40, true)),
            new SetView("tailSet(40)", s -> (NavigableSet<Integer>) s.tailSet(40)),
            new SetView("tailSet(40, false)", s -> s.tailSet(40, false)),
            new SetView("subSet(10, 80).subSet(20, true, 60, true)", s -> s.subSet(10, true, 80, false).subSet(20, true, 60, true)),
            new SetView("subSet(20, 60).descendingSet()", s -> s.subSet(20, true, 60, false).descendingSet()),
            new SetView("descendingSet().subSet(60, 20)", s -> (NavigableSet<Integer>) s.descendingSet().subSet(60, 20)),
            new SetView("descendingSet().headSet(40, true).descendingSet().tailSet(50)",
                    s -> s.descendingSet().headSet(40, true).descendingSet().tailSet(50, true)),
            new SetView("subSet(40, 40)", s -> (NavigableSet<Integer>) s.subSet(40, 40)));

    static void setView(String kind, Supplier<NavigableSet<Integer>> make, boolean adds, SetView view) {
        System.out.println(kind + " " + view.name());
        NavigableSet<Integer> whole = make.get();
        Runnable refill = () -> {
            for (int k = 0; k <= 90; k += 10) {
                if (adds) {
                    whole.add(k);
                } else {
                    BACKING.put(k, "v" + k);
                }
            }
        };
        refill.run();
        NavigableSet<Integer> s = view.of().apply(whole);
        show("view", () -> s + " " + s.size() + " " + s.isEmpty() + " " + s.hashCode() + " "
                + s.equals(new HashSet<>(s)) + " " + new HashSet<>(s).equals(s) + " " + s.equals(whole) + " "
                + s.equals(new TreeSet<>(s)) + " " + s.equals(new ArrayList<>(s)) + " " + s.equals(null) + " "
                + s.equals(view.of().apply(whole)));
        show("equals a set with one more", () -> {
            Set<Integer> other = new HashSet<>(s);
            other.add(1000);
            return s.equals(other) + " " + other.equals(s);
        });
        show("equals a set with another element", () -> {
            Set<Object> other = new HashSet<>(s);
            return other.remove(s.isEmpty() ? null : s.first()) + " " + other.add("text") + " " + s.equals(other);
        });
        show("comparator", () -> {
            Comparator<? super Integer> order = s.comparator();
            return order == null ? "none" : "" + Integer.signum(order.compare(1, 2));
        });
        show("arrays", () -> Arrays.toString(s.toArray()) + " " + Arrays.toString(s.toArray(new Integer[0])) + " "
                + Arrays.toString(s.toArray(new Integer[12])) + " " + Arrays.toString(s.toArray(Integer[]::new)));
        show("an array of another class", () -> s.isEmpty() ? "none" : s.toArray(new String[0]));
        show("iterators", () -> {
            StringBuilder sb = new StringBuilder();
            for (Iterator<Integer> it = s.iterator(); it.hasNext();) {
                step();
                sb.append(it.next()).append(' ');
            }
            sb.append("/ ");
            for (Iterator<Integer> it = s.descendingIterator(); it.hasNext();) {
                step();
                sb.append(it.next()).append(' ');
            }
            Iterator<Integer> it = s.iterator();
            it.forEachRemaining(e -> stepped(sb).append(e).append(' '));
            return sb + outcome(it::next);
        });
        show("stream", () -> s.stream().map(String::valueOf).collect(Collectors.joining(",")) + " " + s.stream().count()
                + " " + s.stream().sorted().findFirst() + " " + s.stream().skip(1).limit(2).toList() + " "
                + s.parallelStream().mapToInt(Integer::intValue).sum() + " " + s.stream().distinct().count() + " "
                + s.stream().anyMatch(e -> e == 40));
        show("forEach", () -> {
            StringBuilder sb = new StringBuilder();
            s.forEach(e -> stepped(sb).append(e).append(' '));
            return sb;
        });
        show("ends", () -> outcome(s::first) + " " + outcome(s::last) + " " + outcome(s::getFirst) + " "
                + outcome(s::getLast));
        for (int probe : PROBES) {
            show("at " + probe, () -> s.lower(probe) + " " + s.floor(probe) + " " + s.ceiling(probe) + " "
                    + s.higher(probe) + " " + s.contains(probe) + " " + s.containsAll(List.of(probe)) + " "
                    + s.containsAll(List.of()));
        }
        show("containsAll", () -> s.containsAll(new ArrayList<>(s)) + " " + s.containsAll(List.of(30, 40)) + " "
                + s.containsAll(List.of(30, 31)));
        for (int probe : new int[] {-5, 15, 20, 45, 60, 95}) {
            show("add " + probe, () -> s.add(probe) + " " + outcome(() -> s.add(probe)));
            show("addAll " + probe, () -> s.addAll(List.of(probe, probe + 1)));
            show("remove " + probe, () -> s.remove(probe) + " " + s.remove(probe) + " " + s.remove(probe + 1) + " "
                    + whole.remove(probe) + " " + whole.remove(probe + 1));
        }
        show("the whole set", () -> whole);
        show("what cannot be added", () -> outcome(() -> {
            s.addFirst(30);
            return "added";
        }) + " " + outcome(() -> {
            s.addLast(30);
            return "added";
        }) + " " + outcome(() -> s.addAll(List.of())));
        for (int from : new int[] {-5, 20, 40, 60, 95}) {
            for (int to : new int[] {-5, 20, 40, 60, 95}) {
                show("subSet(" + from + ", " + to + ")", () -> s.subSet(from, to) + " "
                        + outcome(() -> s.subSet(from, false, to, true)) + " " + outcome(() -> s.subSet(from, true, to, true)));
            }
            show("headSet(" + from + ")", () -> s.headSet(from) + " " + outcome(() -> s.headSet(from, true)));
            show("tailSet(" + from + ")", () -> s.tailSet(from) + " " + outcome(() -> s.tailSet(from, false)));
        }
        show("descendingSet", () -> s.descendingSet() + " " + s.reversed() + " " + s.descendingSet().descendingSet()
                + " " + s.descendingSet().descendingSet().equals(s) + " " + s.reversed().reversed().equals(s));
        show("polls", () -> s.pollFirst() + " " + s.pollLast() + " " + whole);
        show("removeFirst and removeLast", () -> outcome(s::removeFirst) + " " + outcome(s::removeLast) + " " + whole);
        show("its descending set's polls", () -> s.descendingSet().pollFirst() + " " + s.descendingSet().pollLast()
                + " " + whole);
        show("iterator removal", () -> {
            refill.run();
            Iterator<Integer> it = s.iterator();
            String early = outcome(() -> {
                it.remove();
                return "removed";
            });
            if (!it.hasNext()) {
                return early;
            }
            Integer first = it.next();
            it.remove();
            String twice = outcome(() -> {
                it.remove();
                return "removed";
            });
            Iterator<Integer> down = s.descendingIterator();
            Integer last = down.hasNext() ? down.next() : null;
            if (last != null) {
                down.remove();
            }
            return early + " " + first + " " + twice + " " + last + " " + whole;
        });
        show("bulk removal", () -> {
            refill.run();
            return s.removeAll(List.of(0, 20, 30, 1000)) + " " + s.removeAll(List.of(0, 1000)) + " "
                    + s.retainAll(List.of(0, 40, 50, 60, 90)) + " " + s.retainAll(new ArrayList<>(s)) + " "
                    + s.removeIf(e -> stepped(e == 50)) + " " + s.removeIf(e -> stepped(e == 50)) + " " + whole;
        });
        show("removeAll of itself", () -> {
            refill.run();
            return s.removeAll(s) + " " + whole;
        });
        show("retainAll and addAll of itself", () -> {
            refill.run();
            return s.retainAll(s) + " " + outcome(() -> s.addAll(s)) + " " + whole;
        });
        show("clear", () -> {
            refill.run();
            s.clear();
            return whole + " " + s + " " + s.size() + " " + s.isEmpty();
        });
        show("empty", () -> s.pollFirst() + " " + s.pollLast() + " " + outcome(s::first) + " " + outcome(s::last) + " "
                + outcome(s::getFirst) + " " + outcome(s::removeFirst) + " " + outcome(s::removeLast) + " "
                + s.iterator().hasNext() + " " + outcome(() -> s.descendingIterator().next()) + " " + s.stream().count());
        BACKING.clear();
    }

    /** The map whose key set the key-set cases use. */
    static final ConcurrentSkipListMap<Integer, String> BACKING = new ConcurrentSkipListMap<>();

    static final StringBuilder asked = new StringBuilder();

    /** A set that notes each call made to it, and throws from one of them. */
    static final class Asked<E> extends AbstractSet<E> {
        private final List<E> elements;
        private final String failing;
        private final Throwable failure;

        Asked(List<E> elements, String failing, Throwable failure) {
            this.elements = elements;
            this.failing = failing;
            this.failure = failure;
        }

        private void note(String call) {
            asked.append(" other.").append(call);
            if (call.equals(failing)) {
                if (failure instanceof Error error) {
                    throw error;
                }
                throw (RuntimeException) failure;
            }
        }

        @Override
        public Iterator<E> iterator() {
            note("iterator");
            return elements.iterator();
        }

        @Override
        public int size() {
            note("size");
            return elements.size();
        }

        @Override
        public boolean contains(Object o) {
            note("contains");
            return elements.contains(o);
        }

        @Override
        public boolean containsAll(Collection<?> c) {
            note("containsAll");
            return super.containsAll(c);
        }
    }

    /** A subclass of the set that notes each call to what equality may ask, and throws from one. */
    static final class AskedSet extends ConcurrentSkipListSet<Integer> {
        private static final long serialVersionUID = 1;
        String failing = "";
        RuntimeException failure;

        private void note(String call) {
            asked.append(" set.").append(call);
            if (call.equals(failing)) {
                throw failure;
            }
        }

        @Override
        public Iterator<Integer> iterator() {
            note("iterator");
            return super.iterator();
        }

        @Override
        public int size() {
            note("size");
            return super.size();
        }

        @Override
        public boolean contains(Object o) {
            note("contains");
            return super.contains(o);
        }

        @Override
        public boolean containsAll(Collection<?> c) {
            note("containsAll");
            return super.containsAll(c);
        }
    }

    static void equalTo(String label, Object receiver, Object other) {
        asked.setLength(0);
        String result;
        try {
            result = String.valueOf(receiver.equals(other));
        } catch (RuntimeException | Error e) {
            result = e.getClass().getName();
        }
        System.out.println(label + ": " + result + asked);
    }

    static AskedSet askedSet(int... elements) {
        AskedSet set = new AskedSet();
        for (int element : elements) {
            set.add(element);
        }
        return set;
    }

    static void equality() {
        System.out.println("equality");
        ConcurrentSkipListMap<Integer, String> map = new ConcurrentSkipListMap<>(Map.of(1, "a", 2, "b"));
        Map<String, Supplier<Set<?>>> receivers = new LinkedHashMap<>();
        receivers.put("set", () -> new ConcurrentSkipListSet<>(List.of(1, 2)));
        receivers.put("subclass", () -> askedSet(1, 2));
        receivers.put("key set", map::keySet);
        receivers.put("entry set", map::entrySet);
        for (Map.Entry<String, Supplier<Set<?>>> receiver : receivers.entrySet()) {
            boolean entries = receiver.getKey().equals("entry set");
            Object first = entries ? Map.entry(1, "a") : 1;
            Object second = entries ? Map.entry(2, "b") : 2;
            Object third = entries ? Map.entry(3, "c") : 3;
            Object unfit = entries ? Map.entry("x", "a") : "x";
            Set<?> set = receiver.getValue().get();
            String name = receiver.getKey() + " equals ";
            equalTo(name + "itself", set, set);
            equalTo(name + "null", set, null);
            equalTo(name + "a list", set, List.of(first, second));
            equalTo(name + "the same", set, new Asked<>(List.of(first, second), "", null));
            equalTo(name + "fewer", set, new Asked<>(List.of(first), "", null));
            equalTo(name + "more", set, new Asked<>(List.of(first, second, third), "", null));
            equalTo(name + "none", set, new Asked<>(List.of(), "", null));
            equalTo(name + "one that does not compare", set, new Asked<>(List.of(first, unfit), "", null));
            equalTo(name + "one with null", set, new Asked<>(Arrays.asList(first, null), "", null));
            for (Throwable failure : new Throwable[] {
                    new ClassCastException(), new NullPointerException(), new IllegalStateException(), new AssertionError()}) {
                for (String failing : new String[] {"containsAll", "iterator", "contains", "size"}) {
                    equalTo(name + "a set whose " + failing + " throws " + failure.getClass().getSimpleName(), receiver.getValue().get(),
                            new Asked<>(List.of(first, second), failing, failure));
                }
            }
        }
        for (RuntimeException failure : new RuntimeException[] {
                new ClassCastException(), new NullPointerException(), new IllegalStateException()}) {
            for (String failing : new String[] {"containsAll", "iterator", "contains", "size"}) {
                AskedSet set = askedSet(1, 2);
                set.failing = failing;
                set.failure = failure;
                equalTo("a subclass whose " + failing + " throws " + failure.getClass().getSimpleName(), set,
                        new Asked<>(List.of(1, 2), "", null));
            }
        }
        equalTo("a subclass equals a hash set", askedSet(1, 2), new HashSet<>(List.of(1, 2)));
        equalTo("a subclass equals an immutable set", askedSet(1, 2), Set.of(1, 2));
        equalTo("a key set equals a subclass", map.keySet(), askedSet(1, 2));
        equalTo("a set equals one in reverse order", new ConcurrentSkipListSet<>(List.of(1, 2)), askedSet(2, 1).descendingSet());
        TreeSet<String> anyCase = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        anyCase.add("A");
        equalTo("a set equals one that ignores case", new ConcurrentSkipListSet<>(List.of("a")), anyCase);
        ConcurrentSkipListSet<String> ignoring = new ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER);
        ignoring.add("a");
        equalTo("a set that ignores case equals one that does not", ignoring, new ConcurrentSkipListSet<>(List.of("A")));
    }

    static void setsOfTheirOwn() {
        System.out.println("sets");
        ConcurrentSkipListSet<Integer> s = new ConcurrentSkipListSet<>();
        show("empty", () -> s + " " + s.size() + " " + s.isEmpty() + " " + s.comparator() + " " + s.hashCode());
        show("add", () -> s.add(3) + " " + s.add(1) + " " + s.add(2) + " " + s.add(3) + " " + s);
        show("addAll", () -> s.addAll(List.of(5, 4, 3)) + " " + s.addAll(List.of(5, 4)) + " " + s);
        show("clone", () -> {
            ConcurrentSkipListSet<Integer> copy = s.clone();
            copy.add(100);
            s.add(200);
            String result = copy + " " + s + " " + copy.getClass().getName();
            s.remove(200);
            return result;
        });
        show("the class of a view", () -> s.subSet(1, 3).getClass() == ConcurrentSkipListSet.class
                && s.headSet(3, true).getClass() == ConcurrentSkipListSet.class
                && s.tailSet(3).getClass() == ConcurrentSkipListSet.class
                && s.descendingSet().getClass() == ConcurrentSkipListSet.class);
        show("the clone of a range", () -> {
            ConcurrentSkipListSet<Integer> copy = ((ConcurrentSkipListSet<Integer>) s.subSet(2, 5)).clone();
            copy.add(100);
            s.add(3);
            return copy + " " + s + " " + copy.comparator();
        });
        show("the clone of a descending view", () -> {
            ConcurrentSkipListSet<Integer> copy = ((ConcurrentSkipListSet<Integer>) s.descendingSet()).clone();
            copy.add(100);
            copy.add(-100);
            return copy + " " + s + " " + copy.first() + " " + Integer.signum(copy.comparator().compare(1, 2)) + " "
                    + copy.headSet(3);
        });
        show("the clone of a descending range", () -> {
            ConcurrentSkipListSet<Integer> copy =
                    ((ConcurrentSkipListSet<Integer>) s.descendingSet().subSet(4, true, 2, true)).clone();
            copy.add(100);
            return copy + " " + copy.descendingSet();
        });
        Comparator<String> byLength = Comparator.comparing(String::length);
        ConcurrentSkipListSet<String> words = new ConcurrentSkipListSet<>(byLength);
        show("a set with a comparator", () -> words.add("ccc") + " " + words.add("a") + " " + words.add("bb") + " "
                + words.add("dd") + " " + words + " " + (words.comparator() == byLength) + " " + words.contains("xx")
                + " " + words.remove("zzz") + " " + words.ceiling("") + " " + words.descendingSet() + " "
                + (words.clone().comparator() == byLength) + " " + words.headSet("xx", true));
        show("a set of a collection", () -> new ConcurrentSkipListSet<>(List.of(3, 1, 2, 1 + 1)));
        show("a set of a sorted set", () -> {
            TreeSet<String> source = new TreeSet<>(byLength.reversed());
            source.addAll(List.of("a", "bbb", "cc"));
            ConcurrentSkipListSet<String> copy = new ConcurrentSkipListSet<>((SortedSet<String>) source);
            return copy + " " + (copy.comparator() == source.comparator()) + " " + copy.add("zz");
        });
        show("a set of a sorted set, as a collection", () -> {
            TreeSet<String> source = new TreeSet<>(Comparator.reverseOrder());
            source.addAll(List.of("a", "bbb", "cc"));
            ConcurrentSkipListSet<String> copy = new ConcurrentSkipListSet<>((Collection<String>) source);
            return copy + " " + copy.comparator();
        });
        ConcurrentSkipListMap<String, Integer> lengths = new ConcurrentSkipListMap<>(byLength);
        show("a map with a comparator", () -> lengths.put("ccc", 3) + " " + lengths.put("a", 1) + " "
                + lengths.put("bb", 2) + " " + lengths.put("dd", 22) + " " + lengths + " " + lengths.get("xx") + " "
                + lengths.descendingMap() + " " + lengths.headMap("xx", true) + " " + lengths.firstKey() + " "
                + lengths.ceilingKey("") + " " + (lengths.clone().comparator() == byLength));
        show("a map of a map", () -> {
            Map<Integer, String> source = new LinkedHashMap<>();
            source.put(3, "c");
            source.put(1, "a");
            source.put(2, "b");
            ConcurrentSkipListMap<Integer, String> copy = new ConcurrentSkipListMap<>(source);
            return copy + " " + copy.comparator();
        });
        show("a map of a sorted map", () -> {
            TreeMap<String, Integer> source = new TreeMap<>(byLength.reversed());
            source.put("a", 1);
            source.put("ccc", 3);
            source.put("bb", 2);
            ConcurrentSkipListMap<String, Integer> copy = new ConcurrentSkipListMap<>((SortedMap<String, Integer>) source);
            return copy + " " + (copy.comparator() == source.comparator()) + " " + copy.put("zz", 9);
        });
        show("a map of a sorted map, as a map", () -> {
            TreeMap<String, Integer> source = new TreeMap<>(Comparator.reverseOrder());
            source.put("a", 1);
            source.put("ccc", 3);
            ConcurrentSkipListMap<String, Integer> copy = new ConcurrentSkipListMap<>((Map<String, Integer>) source);
            return copy + " " + copy.comparator();
        });
        show("descending comparators", () -> {
            ConcurrentSkipListMap<Integer, String> natural = filled(null);
            Comparator<Integer> reverse = Comparator.reverseOrder();
            ConcurrentSkipListMap<Integer, String> reversed = filled(reverse);
            return (natural.descendingMap().comparator() == Collections.reverseOrder()) + " "
                    + natural.descendingMap().descendingMap().comparator() + " "
                    + Integer.signum(reversed.descendingMap().comparator().compare(1, 2)) + " "
                    + (reversed.descendingMap().descendingMap().comparator().compare(1, 2) > 0) + " "
                    + natural.descendingKeySet().comparator().compare(1, 2) + " " + reversed + " "
                    + reversed.descendingMap() + " " + reversed.headMap(40) + " " + reversed.firstKey();
        });
    }

    static String characteristics(Spliterator<?> s) {
        StringBuilder sb = new StringBuilder();
        String[] names = {"ORDERED", "DISTINCT", "SORTED", "SIZED", "NONNULL", "IMMUTABLE", "CONCURRENT", "SUBSIZED"};
        int[] bits = {Spliterator.ORDERED, Spliterator.DISTINCT, Spliterator.SORTED, Spliterator.SIZED,
                Spliterator.NONNULL, Spliterator.IMMUTABLE, Spliterator.CONCURRENT, Spliterator.SUBSIZED};
        for (int i = 0; i < bits.length; i++) {
            if (s.hasCharacteristics(bits[i])) {
                sb.append(names[i]).append(' ');
            }
        }
        return sb.append(s.getExactSizeIfKnown()).toString();
    }

    /** Splits as often as the spliterator allows and gives the elements of all the parts in order. */
    static <T> List<T> throughSplits(Spliterator<T> rest, boolean[] strict) {
        List<Spliterator<T>> parts = new ArrayList<>();
        while (true) {
            step();
            Spliterator<T> prefix = rest.trySplit();
            if (prefix == null) {
                break;
            }
            parts.add(prefix);
        }
        List<T> all = new ArrayList<>();
        for (Spliterator<T> part : parts) {
            int before = all.size();
            part.forEachRemaining(e -> stepped(all).add(e));
            strict[0] &= all.size() > before;
        }
        int before = all.size();
        rest.forEachRemaining(e -> stepped(all).add(e));
        strict[0] &= parts.isEmpty() || all.size() > before;
        return all;
    }

    static <T> void spliterator(String name, Supplier<Spliterator<T>> make, Object comparator, List<T> expected) {
        show(name, () -> {
            Spliterator<T> s = make.get();
            String order;
            try {
                Comparator<? super T> c = s.getComparator();
                order = c == null ? "natural" : c == comparator ? "the comparator" : "a comparator";
            } catch (IllegalStateException e) {
                order = "unsorted";
            }
            List<T> one = new ArrayList<>();
            boolean advanced = s.tryAdvance(one::add);
            s.forEachRemaining(e -> stepped(one).add(e));
            boolean[] strict = {true};
            List<T> split = throughSplits(make.get(), strict);
            Spliterator<T> late = make.get();
            boolean rest = !late.tryAdvance(e -> { })
                    || throughSplits(late, strict).equals(expected.subList(1, expected.size()));
            return characteristics(make.get()) + " " + order + " " + advanced + " " + s.tryAdvance(one::add) + " "
                    + one.equals(expected) + " " + split.equals(expected) + " " + rest + " every split left some "
                    + strict[0] + " " + outcome(() -> s.tryAdvance(null))
                    + " " + outcome(() -> {
                        s.forEachRemaining(null);
                        return "returned";
                    });
        });
    }

    static void spliterators() {
        System.out.println("spliterators");
        for (int size : new int[] {0, 1, 2, 5, 40}) {
            for (boolean ordered : new boolean[] {false, true}) {
                Comparator<Integer> order = ordered ? Comparator.reverseOrder() : null;
                ConcurrentSkipListMap<Integer, String> m = new ConcurrentSkipListMap<>(order);
                ConcurrentSkipListSet<Integer> s = new ConcurrentSkipListSet<>(order);
                TreeMap<Integer, String> model = new TreeMap<>(order);
                for (int i = 0; i < size; i++) {
                    int k = (i * 7919) % 10007;
                    m.put(k, "v" + k);
                    s.add(k);
                    model.put(k, "v" + k);
                }
                String of = " of " + size + (ordered ? " with a comparator" : "");
                spliterator("key set" + of, () -> m.keySet().spliterator(), order, new ArrayList<>(model.keySet()));
                spliterator("values" + of, () -> m.values().spliterator(), order, new ArrayList<>(model.values()));
                List<Map.Entry<Integer, String>> entries = new ArrayList<>();
                model.forEach((k, v) -> entries.add(Map.entry(k, v)));
                spliterator("entry set" + of, () -> m.entrySet().spliterator(), order, entries);
                spliterator("set" + of, s::spliterator, order, new ArrayList<>(model.keySet()));
                show("the entry set's order" + of, () -> {
                    Comparator<? super Map.Entry<Integer, String>> c = m.entrySet().spliterator().getComparator();
                    return Integer.signum(c.compare(Map.entry(1, "b"), Map.entry(2, "a")));
                });
                show("streams" + of, () -> m.keySet().stream().limit(3).toList() + " " + m.values().stream().count()
                        + " " + m.entrySet().stream().map(Map.Entry::getKey).reduce(0, Integer::sum) + " "
                        + s.stream().sorted().limit(2).toList() + " " + s.stream().sorted(Comparator.naturalOrder()).limit(2).toList()
                        + " " + m.keySet().parallelStream().filter(k -> k % 2 == 0).count() + " "
                        + m.descendingKeySet().stream().limit(2).toList() + " "
                        + m.headMap(5000).values().stream().limit(2).toList() + " "
                        + s.descendingSet().stream().skip(1).findFirst() + " "
                        + m.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(1).toList());
            }
        }
        show("an estimate after elements were removed covers what a split hands out and leaves", () -> {
            ConcurrentSkipListMap<Integer, Integer> map = new ConcurrentSkipListMap<>();
            for (int i = 1; i <= 4; i++) {
                map.put(i, i);
            }
            Spliterator<Integer> rest = map.keySet().spliterator();
            rest.tryAdvance(map::remove);
            rest.tryAdvance(map::remove);
            long estimate = rest.estimateSize();
            Spliterator<Integer> prefix = rest.trySplit();
            int[] given = {0};
            if (prefix != null) {
                prefix.forEachRemaining(e -> stepped(given)[0]++);
            }
            rest.forEachRemaining(e -> stepped(given)[0]++);
            return given[0] + " " + (given[0] <= estimate);
        });
        // More elements than the first split hands out.
        ConcurrentSkipListSet<Integer> large = new ConcurrentSkipListSet<>();
        int[] keys = new int[1100];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = (i * 7919) % 10007;
        }
        Arrays.sort(keys);
        List<Integer> expected = new ArrayList<>();
        for (int key : keys) {
            Integer boxed = key;
            expected.add(boxed);
            large.add(boxed);
        }
        spliterator("set of 1100", large::spliterator, null, expected);
    }

    static final int KEYS = 400;
    static final int ROUNDS = 3000;

    /** An iterator left open across changes, with what it has given so far. */
    static final class Open {
        final Iterator<Integer> it;
        final boolean falling;
        final boolean[] atStart = new boolean[KEYS];
        final boolean[] removedSince = new boolean[KEYS];
        final boolean[] addedSince = new boolean[KEYS];
        final boolean[] given = new boolean[KEYS];
        int last = -1;
        boolean inOrder = true;

        Open(Iterator<Integer> it, boolean falling, boolean[] present) {
            this.it = it;
            this.falling = falling;
            System.arraycopy(present, 0, atStart, 0, KEYS);
        }

        void take() {
            int k = it.next();
            inOrder &= last < 0 || (falling ? k < last : k > last);
            last = k;
            given[k] = true;
        }

        /**
         * Whether what the iterator gave was in order without repeats, held every key that was
         * there from its start to its end, and nothing that was never there.
         */
        boolean consistent() {
            boolean whole = inOrder;
            for (int k = 0; k < KEYS; k++) {
                whole &= !given[k] || atStart[k] || addedSince[k];
                whole &= given[k] || !atStart[k] || removedSince[k];
            }
            return whole;
        }
    }

    static void againstATreeMap(long seed, Comparator<Integer> order) {
        Random random = new Random(seed);
        // Which open iterator moves next is drawn apart from the changes: an iterator may or may
        // not show what was added beside it, so when one ends is not the same everywhere.
        Random turns = new Random(seed + 1);
        ConcurrentSkipListMap<Integer, Integer> m = new ConcurrentSkipListMap<>(order);
        TreeMap<Integer, Integer> model = new TreeMap<>(order);
        List<Open> open = new ArrayList<>();
        boolean[] before = new boolean[KEYS];
        boolean[] now = new boolean[KEYS];
        long sum = 0;
        boolean same = true;
        boolean iterations = true;
        int finished = 0;
        for (int round = 0; round < ROUNDS; round++) {
            int k = random.nextInt(KEYS);
            int other = random.nextInt(KEYS);
            int lo = Math.min(k, other);
            int hi = Math.max(k, other);
            if (order != null) {
                int swap = lo;
                lo = hi;
                hi = swap;
            }
            int value = round;
            Integer boxed = value;
            Object got;
            Object expected;
            int op = random.nextInt(34);
            switch (op) {
                case 0, 1, 2, 3 -> {
                    got = m.put(k, value);
                    expected = model.put(k, value);
                }
                case 4, 5, 6 -> {
                    got = m.remove(k);
                    expected = model.remove(k);
                }
                case 7 -> {
                    got = m.putIfAbsent(k, value);
                    expected = model.putIfAbsent(k, value);
                }
                case 8 -> {
                    got = m.get(k) + " " + m.containsKey(k);
                    expected = model.get(k) + " " + model.containsKey(k);
                }
                case 9 -> {
                    got = m.lowerKey(k) + " " + m.floorEntry(k) + " " + m.ceilingKey(k) + " " + m.higherEntry(k);
                    expected = model.lowerKey(k) + " " + model.floorEntry(k) + " " + model.ceilingKey(k) + " "
                            + model.higherEntry(k);
                }
                case 10 -> {
                    got = m.compute(k, (key, v) -> v == null ? boxed : v % 3 == 0 ? null : (Integer) (v + 1));
                    expected = model.compute(k, (key, v) -> v == null ? boxed : v % 3 == 0 ? null : (Integer) (v + 1));
                }
                case 11 -> {
                    got = m.merge(k, value, (a, b) -> a % 2 == 0 ? null : (Integer) (a + b));
                    expected = model.merge(k, value, (a, b) -> a % 2 == 0 ? null : (Integer) (a + b));
                }
                case 12 -> {
                    got = m.computeIfAbsent(k, key -> value) + " " + m.computeIfPresent(other, (key, v) -> v + 1);
                    expected = model.computeIfAbsent(k, key -> value) + " "
                            + model.computeIfPresent(other, (key, v) -> v + 1);
                }
                case 13 -> {
                    got = m.replace(k, value) + " " + m.replace(other, value, value + 1);
                    expected = model.replace(k, value) + " " + model.replace(other, value, value + 1);
                }
                case 14 -> {
                    got = m.firstEntry() + " " + m.lastEntry() + " " + m.size() + " " + m.isEmpty();
                    expected = model.firstEntry() + " " + model.lastEntry() + " " + model.size() + " " + model.isEmpty();
                }
                case 15 -> {
                    got = m.subMap(lo, hi).size() + " " + m.subMap(lo, hi).firstEntry() + " "
                            + m.headMap(k, true).lastEntry() + " " + m.tailMap(k, false).firstEntry() + " "
                            + m.descendingMap().subMap(hi, true, lo, true).firstEntry();
                    expected = model.subMap(lo, hi).size() + " " + model.subMap(lo, hi).firstEntry() + " "
                            + model.headMap(k, true).lastEntry() + " " + model.tailMap(k, false).firstEntry() + " "
                            + model.descendingMap().subMap(hi, true, lo, true).firstEntry();
                }
                case 16 -> {
                    got = m.remove(k, model.get(k)) + " " + m.remove(other, -1);
                    expected = model.remove(k, model.get(k)) + " " + model.remove(other, -1);
                }
                case 17 -> {
                    expected = model.headMap(k).keySet().toString().hashCode() + " "
                            + model.tailMap(k, true).descendingMap().values().toString().hashCode();
                    got = m.headMap(k).keySet().toString().hashCode() + " "
                            + m.tailMap(k).descendingMap().values().toString().hashCode();
                }
                case 18 -> {
                    got = m.descendingMap().lowerKey(k) + " " + m.descendingMap().ceilingEntry(k) + " "
                            + m.subMap(lo, true, hi, true).descendingMap().floorKey(k) + " "
                            + m.subMap(lo, true, hi, true).higherKey(k);
                    expected = model.descendingMap().lowerKey(k) + " " + model.descendingMap().ceilingEntry(k) + " "
                            + model.subMap(lo, true, hi, true).descendingMap().floorKey(k) + " "
                            + model.subMap(lo, true, hi, true).higherKey(k);
                }
                case 19 -> {
                    got = m.equals(model) + " " + (m.hashCode() == model.hashCode()) + " " + m.toString().equals(model.toString())
                            + " " + m.keySet().equals(model.keySet()) + " " + m.entrySet().equals(model.entrySet());
                    expected = "true true true true true";
                }
                case 20 -> {
                    got = m.pollFirstEntry();
                    expected = model.pollFirstEntry();
                }
                case 21 -> {
                    got = m.pollLastEntry();
                    expected = model.pollLastEntry();
                }
                case 22 -> {
                    got = m.subMap(lo, true, hi, false).pollFirstEntry() + " " + m.headMap(k).descendingMap().pollFirstEntry();
                    expected = model.subMap(lo, true, hi, false).pollFirstEntry() + " "
                            + model.headMap(k, false).descendingMap().pollFirstEntry();
                }
                case 23 -> {
                    int width = random.nextInt(8);
                    int to = order == null ? k + width : k - width;
                    m.subMap(k, true, to, true).clear();
                    model.subMap(k, true, to, true).clear();
                    got = m.size();
                    expected = model.size();
                }
                case 24 -> {
                    got = m.keySet().removeIf(key -> stepped(key % 97 == value % 97)) + " " + m.values().remove(value - 5);
                    expected = model.keySet().removeIf(key -> key % 97 == value % 97) + " " + model.values().remove(value - 5);
                }
                case 25 -> {
                    got = m.tailMap(k).keySet().pollFirst() + " " + m.descendingKeySet().headSet(k, true).pollLast();
                    expected = model.tailMap(k, true).navigableKeySet().pollFirst() + " "
                            + model.descendingKeySet().headSet(k, true).pollLast();
                }
                case 26 -> {
                    Iterator<Integer> a = m.subMap(lo, true, hi, true).keySet().iterator();
                    Iterator<Integer> b = model.subMap(lo, true, hi, true).keySet().iterator();
                    StringBuilder sa = new StringBuilder();
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < 3 && a.hasNext() && b.hasNext(); i++) {
                        sa.append(a.next());
                        sb.append(b.next());
                        if (i == 1) {
                            a.remove();
                            b.remove();
                        }
                    }
                    got = sa.toString();
                    expected = sb.toString();
                }
                case 27 -> {
                    if (round % 50 == 0) {
                        m.replaceAll((key, v) -> stepped(v + 1));
                        model.replaceAll((key, v) -> v + 1);
                    }
                    got = m.entrySet().remove(Map.entry(k, value - 1)) + " " + m.descendingMap().remove(other);
                    expected = model.entrySet().remove(Map.entry(k, value - 1)) + " " + model.descendingMap().remove(other);
                }
                case 28 -> {
                    m.subMap(lo, true, hi, true).put(k, value);
                    model.subMap(lo, true, hi, true).put(k, value);
                    got = m.descendingMap().putIfAbsent(other, value);
                    expected = model.descendingMap().putIfAbsent(other, value);
                }
                default -> {
                    got = m.keySet().remove(k) + " " + m.descendingMap().headMap(k, true).size();
                    expected = model.keySet().remove(k) + " " + model.descendingMap().headMap(k, true).size();
                }
            }
            same &= String.valueOf(got).equals(String.valueOf(expected));
            sum = sum * 31 + String.valueOf(got).hashCode();
            for (int key = 0; key < KEYS; key++) {
                now[key] = false;
            }
            for (Integer key : model.keySet()) {
                now[key] = true;
            }
            for (int key = 0; key < KEYS; key++) {
                if (now[key] != before[key]) {
                    for (Open o : open) {
                        (now[key] ? o.addedSince : o.removedSince)[key] = true;
                    }
                    before[key] = now[key];
                }
            }
            if (round % 150 == 0) {
                same &= m.toString().equals(model.toString()) && m.size() == model.size()
                        && m.descendingMap().toString().equals(model.descendingMap().toString());
                boolean down = (round / 150) % 2 == 1;
                open.add(new Open(down ? m.descendingKeySet().iterator() : m.keySet().iterator(), down != (order != null),
                        before));
            }
            if (!open.isEmpty() && round % 7 == 0) {
                Open o = open.get(turns.nextInt(open.size()));
                if (o.it.hasNext()) {
                    o.take();
                } else {
                    iterations &= o.consistent();
                    finished++;
                    open.remove(o);
                }
            }
            if (open.size() > 4) {
                Open o = open.remove(0);
                while (o.it.hasNext()) {
                    step();
                    o.take();
                }
                iterations &= o.consistent();
                finished++;
            }
        }
        System.out.println("  " + (order == null ? "natural order" : "a comparator") + ": every result as the TreeMap's "
                + same + ", iterations consistent " + (iterations && finished >= 10) + ", results " + sum + ", size "
                + m.size() + ", sum of keys " + m.keySet().stream().mapToInt(Integer::intValue).sum());
    }

    public static void main(String[] args) {
        wholeMap("map", null);
        Comparator<Integer> reverse = Comparator.reverseOrder();
        wholeMap("map with a comparator", reverse);
        refusals();
        for (View view : VIEWS) {
            mapView(view);
        }
        for (SetView view : SET_VIEWS) {
            setView("set", ConcurrentSkipListSet::new, true, view);
        }
        for (SetView view : SET_VIEWS) {
            setView("key set", BACKING::keySet, false, view);
        }
        setView("descending key set", BACKING::descendingKeySet, false, SET_VIEWS.get(0));
        setView("a range's key set", () -> BACKING.subMap(10, true, 80, true).navigableKeySet(), false, SET_VIEWS.get(0));
        setView("a range's key set", () -> BACKING.subMap(10, true, 80, true).navigableKeySet(), false, SET_VIEWS.get(4));
        setsOfTheirOwn();
        equality();
        spliterators();
        System.out.println("changes beside a TreeMap");
        againstATreeMap(341, null);
        againstATreeMap(20261215, reverse);
        System.out.println("steps within the limit: " + (steps <= LIMIT));
    }
}
