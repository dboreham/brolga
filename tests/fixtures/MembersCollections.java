import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.stream.Collector;
import java.util.stream.Stream;

/** Members of the collections, Arrays and Collector, called by their own type. */
public class MembersCollections {
    static void show(String label, Callable<?> action) {
        try {
            System.out.println(label + ": " + action.call());
        } catch (NullPointerException e) {
            System.out.println(label + ": NullPointerException");
        } catch (Exception e) {
            System.out.println(label + ": " + e);
        }
    }

    /** A map with only an entry set, which AbstractMap builds the rest on. */
    static class Pairs extends AbstractMap<String, Integer> {
        final ArrayList<Map.Entry<String, Integer>> entries = new ArrayList<>();
        int sizes;

        @SafeVarargs
        Pairs(Map.Entry<String, Integer>... given) {
            entries.addAll(Arrays.asList(given));
        }

        @Override
        public Set<Map.Entry<String, Integer>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<String, Integer>> iterator() {
                    return entries.iterator();
                }

                @Override
                public int size() {
                    sizes++;
                    return entries.size();
                }
            };
        }
    }

    /** A list with only the two methods a fixed list must have. */
    static class Range extends AbstractList<Integer> {
        final int size;

        Range(int size) {
            this.size = size;
        }

        @Override
        public Integer get(int index) {
            return index;
        }

        @Override
        public int size() {
            return size;
        }
    }

    static void abstractMaps() {
        Pairs pairs = new Pairs(Map.entry("one", 1), new AbstractMap.SimpleEntry<>(null, 0),
                new AbstractMap.SimpleEntry<>("nothing", null), Map.entry("two", 2));
        AbstractMap<String, Integer> map = pairs;
        System.out.println(map.size() + " " + pairs.sizes + " " + map.get("one") + " " + map.get(null) + " " + map.get("nothing")
                + " " + map.get("three") + " " + map.get(1));
        System.out.println(map.containsKey("two") + " " + map.containsKey(null) + " " + map.containsKey("nothing") + " "
                + map.containsKey("three") + " " + map.containsKey(2));
        show("put", () -> map.put("three", 3));
        System.out.println(map.remove("one") + " " + map.remove("one") + " " + map.remove(null) + " " + map.remove("nothing")
                + " " + map);
        map.clear();
        System.out.println(map.size() + " " + map);
        AbstractMap<String, Integer> fixed = new AbstractMap<>() {
            @Override
            public Set<Map.Entry<String, Integer>> entrySet() {
                return Set.of(Map.entry("only", 1));
            }
        };
        System.out.println(fixed.size() + " " + fixed.get("only") + " " + fixed.remove("other"));
        show("remove from a fixed map", () -> fixed.remove("only"));
        show("clear a fixed map", () -> {
            fixed.clear();
            return "cleared";
        });
        List<Iterable<?>> fixedOnes = new ArrayList<>();
        for (int size = 1; size <= 4; size++) {
            Map<Integer, String> numbers = new HashMap<>();
            for (int i = 0; i < size; i++) {
                numbers.put(i, "v" + i);
            }
            Map<Integer, String> copy = Map.copyOf(numbers);
            fixedOnes.addAll(List.of(List.copyOf(numbers.values()), Set.copyOf(numbers.values()), copy.keySet(), copy.values(),
                    copy.entrySet()));
        }
        fixedOnes.addAll(List.of(Collections.singleton(1), Collections.singletonList(1), Collections.singletonMap(1, 2).keySet(),
                Collections.singletonMap(1, 2).values(), Collections.singletonMap(1, 2).entrySet(), Collections.nCopies(2, 1),
                Collections.unmodifiableList(new ArrayList<>(List.of(1))), Collections.unmodifiableSet(new HashSet<>(Set.of(1))),
                Collections.unmodifiableMap(new HashMap<>(Map.of(1, 2))).entrySet(), Stream.of(1, 2).toList()));
        for (Iterable<?> each : fixedOnes) {
            Iterator<?> elements = each.iterator();
            elements.next();
            show("remove", () -> {
                elements.remove();
                return "removed";
            });
        }
        AbstractMap<String, Integer> hash = new HashMap<>();
        System.out.println(hash.put("a", 1) + " " + hash.put("a", 2) + " " + hash.put(null, 3) + " " + hash.get(null) + " "
                + hash.size() + " " + hash.remove("a") + " " + hash.containsKey("a"));
        hash.clear();
        System.out.println(hash.size());
    }

    static void hashMaps() {
        HashMap<Object, String> map = new HashMap<>();
        map.put(null, "null");
        map.put("value", null);
        map.put(1, "int");
        map.put(1L, "long");
        map.put(0.0, "zero");
        System.out.println(map.containsKey(null) + " " + map.containsKey("value") + " " + map.containsKey(new String("value"))
                + " " + map.containsKey((short) 1) + " " + map.containsKey(-0.0) + " " + map.containsKey(1L));
        LinkedHashMap<String, Integer> linked = new LinkedHashMap<>(0);
        for (int i = 0; i < 20; i++) {
            linked.put("k" + (i * 7 % 20), i);
        }
        linked.put("k0", 100);
        System.out.println(linked);
        show("a capacity below zero", () -> new LinkedHashMap<String, String>(-1));
    }

    static void entries() {
        AbstractMap.SimpleImmutableEntry<String, List<String>> entry =
                new AbstractMap.SimpleImmutableEntry<>("key", new ArrayList<>(List.of("a")));
        entry.getValue().add("b");
        System.out.println(entry.getValue() + " " + entry + " " + entry.equals(Map.entry("key", List.of("a", "b"))));
        show("setValue", () -> entry.setValue(List.of()));
        AbstractMap.SimpleImmutableEntry<String, String> empty = new AbstractMap.SimpleImmutableEntry<>(null, null);
        System.out.println(empty.getValue() + " " + empty.hashCode() + " " + empty);
    }

    static final class CountingVector extends Vector<String> {
        int cut(int from, int to) {
            int before = modCount;
            removeRange(from, to);
            return modCount - before;
        }
    }

    static final class CountingList extends ArrayList<String> {
        int cut(int from, int to) {
            int before = modCount;
            removeRange(from, to);
            return modCount - before;
        }
    }

    // An empty range counts as a change, so an iterator that is under way stops.
    static void emptyRanges() {
        CountingVector vector = new CountingVector();
        CountingList list = new CountingList();
        for (String s : new String[] {"a", "b", "c"}) {
            vector.add(s);
            list.add(s);
        }
        for (int at : new int[] {0, 1, 3}) {
            System.out.println("empty range at " + at + ": " + vector.cut(at, at) + " " + list.cut(at, at) + " " + vector);
        }
        Iterator<String> old = vector.iterator();
        old.next();
        vector.cut(1, 1);
        show("iterator after an empty range", old::next);
    }

    static void lists() {
        ArrayList<String> list = new ArrayList<>(List.of("a", "b", "c", "d"));
        System.out.println(list.set(1, "B") + " " + list.set(3, null) + " " + list);
        show("set at the size", () -> list.set(4, "e"));
        show("set below", () -> list.set(-1, "e"));
        String[] large = {"1", "2", "3", "4", "5", "6"};
        System.out.println((list.toArray(large) == large) + " " + Arrays.toString(large));
        String[] exact = new String[4];
        System.out.println((list.toArray(exact) == exact) + " " + Arrays.toString(exact));
        Object[] fresh = list.toArray(new CharSequence[0]);
        System.out.println(fresh.length + " " + fresh.getClass().getSimpleName() + " " + Arrays.toString(fresh));
        show("toArray of another type", () -> list.toArray(new Integer[4]));
        Iterator<String> old = list.iterator();
        list.clear();
        System.out.println(list.size() + " " + list + " " + list.toArray(new String[] {"left", "right"})[0]);
        show("an iterator after clear", old::next);
        list.add("again");
        System.out.println(list);

        AbstractList<Integer> range = new Range(3);
        System.out.println(range.equals(List.of(0, 1, 2)) + " " + range.equals(new LinkedList<>(List.of(0, 1, 2))) + " "
                + range.equals(List.of(0, 1)) + " " + range.equals(List.of(0, 1, 2, 3)) + " " + range.equals(Set.of(0, 1, 2))
                + " " + range.equals(null) + " " + range.equals(range) + " " + List.of(0, 1, 2).equals(range));
        System.out.println(new Range(0).equals(Collections.EMPTY_LIST) + " " + Collections.EMPTY_LIST + " "
                + Collections.EMPTY_LIST.size() + " " + (Collections.EMPTY_LIST == (Object) Collections.emptyList()));
        show("add to the empty list", () -> {
            @SuppressWarnings("unchecked")
            List<Object> empty = Collections.EMPTY_LIST;
            return empty.add("x");
        });

        LinkedList<String> linked = new LinkedList<>();
        linked.addLast("a");
        linked.addLast(null);
        linked.addFirst("z");
        linked.addLast("b");
        System.out.println(linked + " " + linked.getLast() + " " + linked.peekFirst() + " " + linked.indexOf(null));
    }

    static void deques() {
        ArrayDeque<Integer> stack = new ArrayDeque<>(2);
        for (int i = 0; i < 20; i++) {
            stack.push(i);
            if (i % 5 == 4) {
                System.out.print(stack.pop() + " ");
            }
        }
        System.out.println(stack);
        stack.addLast(-1);
        System.out.println(stack.pop() + " " + stack.peek() + " " + stack.peekLast() + " " + stack.size());
        show("push null", () -> {
            stack.push(null);
            return stack;
        });
        stack.clear();
        show("pop from nothing", stack::pop);
    }

    static void arrays() {
        System.out.println(Arrays.hashCode((Object[]) null) + " " + Arrays.hashCode(new Object[0]) + " "
                + Arrays.hashCode(new Object[] {null}) + " " + Arrays.hashCode(new Object[] {"a", 1, null, 2.5})
                + " " + (Arrays.hashCode(new Object[] {"a", 1, null, 2.5}) == Arrays.asList("a", 1, null, 2.5).hashCode()));
        double[] doubles = {1, 2, 3};
        Arrays.fill(doubles, -0.0);
        System.out.println(Arrays.toString(doubles));
        Arrays.fill(new double[0], 1);
        long[] longs = {1, 2, 3, 4, 5};
        Arrays.fill(longs, 1, 3, Long.MIN_VALUE);
        Arrays.fill(longs, 5, 5, 9);
        System.out.println(Arrays.toString(longs));
        Arrays.fill(longs, -1);
        System.out.println(Arrays.toString(longs));
        int[] ints = new int[6];
        Arrays.fill(ints, 2, 5, 7);
        System.out.println(Arrays.toString(ints));
        show("fill backwards", () -> {
            Arrays.fill(ints, 4, 2, 1);
            return "filled";
        });
        show("fill from below", () -> {
            Arrays.fill(ints, -1, 2, 1);
            return "filled";
        });
        show("fill past the end", () -> {
            Arrays.fill(longs, 4, 6, 1);
            return "filled";
        });
        System.out.println(Arrays.toString(ints) + " " + Arrays.toString(longs));
        System.out.println(Arrays.toString(Arrays.copyOf(longs, 2)) + " " + Arrays.toString(Arrays.copyOf(longs, 7)));
        show("copyOf less than none", () -> Arrays.copyOf(longs, -1));
        float[] floats = {0f, Float.NaN, 1f};
        System.out.println(Arrays.equals(floats, new float[] {0f, Float.NaN, 1f}) + " "
                + Arrays.equals(floats, new float[] {-0f, Float.NaN, 1f}) + " " + Arrays.equals(floats, new float[] {0f, Float.NaN})
                + " " + Arrays.equals(floats, null) + " " + Arrays.equals((float[]) null, null));
    }

    static void collectors() {
        Collector<String, StringBuilder, String> joined = Collector.of(StringBuilder::new, (b, s) -> b.append(s).append(';'),
                StringBuilder::append, StringBuilder::toString);
        System.out.println(Stream.of("a", "b", "c").collect(joined) + " " + joined.characteristics());
        Collector<String, ArrayList<String>, List<String>> listed = Collector.of(ArrayList::new, ArrayList::add, (a, b) -> {
            a.addAll(b);
            return a;
        }, Collections::unmodifiableList, Collector.Characteristics.UNORDERED);
        System.out.println(Stream.of("x", "y").collect(listed) + " " + listed.characteristics());
        System.out.println(joined.finisher().apply(joined.combiner().apply(new StringBuilder("l"), new StringBuilder("r"))));
        show("characteristics do not change", () -> listed.characteristics().add(Collector.Characteristics.CONCURRENT));
        show("no finisher", () -> {
            Function<StringBuilder, String> none = null;
            return Collector.<String, StringBuilder, String>of(StringBuilder::new, StringBuilder::append, (a, b) -> a, none);
        });
    }

    static void exceptions() {
        ConcurrentModificationException plain = new ConcurrentModificationException();
        System.out.println(plain + " " + plain.getMessage() + " " + plain.getCause());
    }

    public static void main(String[] args) {
        abstractMaps();
        hashMaps();
        entries();
        lists();
        emptyRanges();
        deques();
        arrays();
        collectors();
        exceptions();
    }
}
