import java.util.*;
import java.util.function.*;
import java.util.stream.*;

public class ComposedCallbacks {
    record Item(int id, long total, double score, String name) {}
    static final Comparator<Item> KEPT = Comparator.comparingLong(Item::total).reversed().thenComparingInt(Item::id);
    static final StringBuilder calls = new StringBuilder();

    static <T, R> Function<T, R> factory(Function<T, R> f) {
        return x -> f.apply(x);
    }

    static void compare(Comparator<Item> c, Item a, Item b) {
        System.out.println(Integer.signum(c.compare(a, b)));
    }

    static Integer fail(Integer x) {
        calls.append('X');
        throw new IllegalArgumentException("callback");
    }

    static void thrown(Function<Integer, Integer> f) {
        calls.setLength(0);
        try {
            f.apply(3);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage() + ":" + calls);
            for (StackTraceElement frame : e.getStackTrace()) {
                if (frame.getClassName().equals("ComposedCallbacks") && frame.getMethodName().equals("fail")) {
                    System.out.println(frame.getMethodName());
                }
            }
        }
    }

    public static void main(String[] args) {
        Item a = new Item(1, 8, 1.5, "a"), b = new Item(2, 8, 2.5, "b");
        List<Comparator<Item>> comparators = new ArrayList<>();
        comparators.add(KEPT);
        comparators.add(Comparator.comparing(Item::name));
        comparators.add(Comparator.comparing(Item::name, Comparator.reverseOrder()));
        comparators.add(Comparator.comparingInt(Item::id));
        comparators.add(Comparator.comparingDouble(Item::score));
        comparators.add(Comparator.comparingLong(Item::total).thenComparing(Comparator.comparingInt(Item::id)));
        comparators.add(Comparator.comparingLong(Item::total).thenComparing(Item::name));
        comparators.add(Comparator.comparingLong(Item::total).thenComparing(Item::name, Comparator.reverseOrder()));
        comparators.add(Comparator.comparingLong(Item::total).thenComparingLong(Item::id));
        comparators.add(Comparator.comparingLong(Item::total).thenComparingDouble(Item::score));
        for (Comparator<Item> c : comparators) {
            compare(c, a, b);
            compare(c.reversed(), a, b);
            compare(c, a, a);
        }
        compare(Comparator.nullsFirst(KEPT), null, b);
        compare(Comparator.nullsLast(KEPT), a, null);
        System.out.println(Map.Entry.<String, Item>comparingByValue(KEPT).compare(Map.entry("a", a), Map.entry("b", b)));
        Function<Integer, Integer> first = x -> { calls.append('A'); return x + 2; };
        Function<Integer, Integer> second = x -> { calls.append('B'); return x * 3; };
        calls.setLength(0);
        System.out.println(first.andThen(second).apply(4) + ":" + calls);
        calls.setLength(0);
        System.out.println(first.compose(second).apply(4) + ":" + calls);
        Function<Integer, Integer> throwing = ComposedCallbacks::fail;
        thrown(throwing.andThen(second));
        thrown(first.andThen(throwing));
        thrown(first.compose(throwing));
        thrown(throwing.compose(second));
        System.out.println(factory(first).getClass() == factory(second).getClass());
        for (int i = 0; i < 3; i++) System.out.println(factory((Integer x) -> x + 1).apply(i));
        Function<String, String> nullable = factory(x -> x);
        System.out.println(nullable.apply(null));
        for (boolean left : new boolean[] {false, true}) {
            for (boolean right : new boolean[] {false, true}) {
                Predicate<Integer> p = x -> { calls.append('L'); return left; };
                Predicate<Integer> q = x -> { calls.append('R'); return right; };
                calls.setLength(0);
                System.out.println(p.and(q).test(null) + ":" + calls);
                calls.setLength(0);
                System.out.println(p.or(q).test(null) + ":" + calls);
                calls.setLength(0);
                System.out.println(p.negate().test(null) + ":" + calls);
            }
        }
        try { first.andThen(null); } catch (NullPointerException e) { System.out.println("andThen-null"); }
        try { first.compose(null); } catch (NullPointerException e) { System.out.println("compose-null"); }
        Predicate<Integer> p = x -> true;
        try { p.and(null); } catch (NullPointerException e) { System.out.println("and-null"); }
        try { p.or(null); } catch (NullPointerException e) { System.out.println("or-null"); }
        System.out.println(Stream.of(1, 2, 3).collect(Collectors.mapping(x -> x + 1, Collectors.toList())));
        System.out.println(Stream.of(1, 2, 3).collect(Collectors.flatMapping(x -> Stream.of(x, -x), Collectors.toList())));
        System.out.println(Stream.of(1, 2, 3).collect(Collectors.filtering(x -> x > 1, Collectors.toList())));
        int finished = Stream.of(1, 2, 3).collect(Collectors.collectingAndThen(Collectors.toList(), List::size));
        System.out.println(finished);
        Map<Integer, Long> grouped = Stream.of(1, 2, 3).collect(Collectors.groupingBy(x -> x % 2, TreeMap::new, Collectors.counting()));
        System.out.println(grouped);
        System.out.println(Stream.of(1, 2, 3).collect(Collectors.partitioningBy(x -> x % 2 == 0, Collectors.counting())));
        String combined = Stream.of(1, 2, 3).collect(Collectors.teeing(Collectors.counting(), Collectors.summingInt(x -> x), (n, s) -> n + ":" + s));
        System.out.println(combined);
    }
}
