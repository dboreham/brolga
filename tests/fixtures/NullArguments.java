import java.util.AbstractMap;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Spliterator;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.*;
import java.util.stream.BaseStream;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import java.util.stream.DoubleStream;
import java.util.stream.Gatherers;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Every public method with a reference parameter of java.util.function, Comparator, Map.Entry, the
 * four optionals, the streams, their builders, Collectors, Collector and StreamSupport, given null.
 * The primitive forms of StreamSupport with a supplier are left out, a listed difference.
 * Each line says whether the call threw, a later use threw, or nothing did.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class NullArguments {
    enum Key { A }

    static <R> String outcome(Supplier<R> call, Consumer<? super R> use) {
        R made;
        try {
            made = call.get();
        } catch (RuntimeException e) {
            return "call " + e.getClass().getSimpleName();
        }
        try {
            use.accept(made);
        } catch (RuntimeException e) {
            return "later " + e.getClass().getSimpleName();
        }
        return "none";
    }

    static <R> void t(String name, Supplier<R> call, Consumer<? super R> use) {
        System.out.println(name + ": " + outcome(call, use));
    }

    static void now(String name, Runnable call) {
        t(name, () -> {
            call.run();
            return null;
        }, r -> {});
    }

    // ---- java.util.function

    static void functions() {
        Function<String, String> f = s -> s;
        t("Function.andThen", () -> f.andThen(null), g -> g.apply("a"));
        t("Function.compose", () -> f.compose(null), g -> g.apply("a"));
        UnaryOperator<String> u = s -> s;
        t("UnaryOperator.andThen", () -> u.andThen(null), g -> g.apply("a"));
        t("UnaryOperator.compose", () -> u.compose(null), g -> g.apply("a"));
        BiFunction<String, String, String> bf = (a, b) -> a;
        t("BiFunction.andThen", () -> bf.andThen(null), g -> g.apply("a", "b"));
        BinaryOperator<String> bo = (a, b) -> a;
        t("BinaryOperator.andThen", () -> bo.andThen(null), g -> g.apply("a", "b"));
        t("BinaryOperator.minBy", () -> BinaryOperator.minBy((Comparator<String>) null), g -> g.apply("a", "b"));
        t("BinaryOperator.maxBy", () -> BinaryOperator.maxBy((Comparator<String>) null), g -> g.apply("a", "b"));
        Predicate<String> p = s -> true;
        t("Predicate.and", () -> p.and(null), g -> g.test("a"));
        t("Predicate.or", () -> p.or(null), g -> g.test("a"));
        t("Predicate.not", () -> Predicate.not((Predicate<String>) null), g -> g.test("a"));
        t("Predicate.isEqual", () -> Predicate.isEqual(null), g -> g.test("a"));
        BiPredicate<String, String> bp = (a, b) -> true;
        t("BiPredicate.and", () -> bp.and(null), g -> g.test("a", "b"));
        t("BiPredicate.or", () -> bp.or(null), g -> g.test("a", "b"));
        IntPredicate ip = v -> true;
        t("IntPredicate.and", () -> ip.and(null), g -> g.test(1));
        t("IntPredicate.or", () -> ip.or(null), g -> g.test(1));
        LongPredicate lp = v -> true;
        t("LongPredicate.and", () -> lp.and(null), g -> g.test(1));
        t("LongPredicate.or", () -> lp.or(null), g -> g.test(1));
        DoublePredicate dp = v -> true;
        t("DoublePredicate.and", () -> dp.and(null), g -> g.test(1));
        t("DoublePredicate.or", () -> dp.or(null), g -> g.test(1));
        Consumer<String> c = s -> {};
        t("Consumer.andThen", () -> c.andThen(null), g -> g.accept("a"));
        BiConsumer<String, String> bc = (a, b) -> {};
        t("BiConsumer.andThen", () -> bc.andThen(null), g -> g.accept("a", "b"));
        IntConsumer ic = v -> {};
        t("IntConsumer.andThen", () -> ic.andThen(null), g -> g.accept(1));
        LongConsumer lc = v -> {};
        t("LongConsumer.andThen", () -> lc.andThen(null), g -> g.accept(1));
        DoubleConsumer dc = v -> {};
        t("DoubleConsumer.andThen", () -> dc.andThen(null), g -> g.accept(1));
        IntUnaryOperator iu = v -> v;
        t("IntUnaryOperator.andThen", () -> iu.andThen(null), g -> g.applyAsInt(1));
        t("IntUnaryOperator.compose", () -> iu.compose(null), g -> g.applyAsInt(1));
        LongUnaryOperator lu = v -> v;
        t("LongUnaryOperator.andThen", () -> lu.andThen(null), g -> g.applyAsLong(1));
        t("LongUnaryOperator.compose", () -> lu.compose(null), g -> g.applyAsLong(1));
        DoubleUnaryOperator du = v -> v;
        t("DoubleUnaryOperator.andThen", () -> du.andThen(null), g -> g.applyAsDouble(1));
        t("DoubleUnaryOperator.compose", () -> du.compose(null), g -> g.applyAsDouble(1));
    }

    // ---- Comparator and Map.Entry

    static void cmp(String name, Supplier<Comparator<String>> call) {
        // Equal elements, so that a second comparison is consulted.
        t(name, call, g -> g.compare("a", "a"));
    }

    static void comparators(String kind, Comparator<String> c) {
        cmp(kind + ".thenComparing(Comparator)", () -> c.thenComparing((Comparator<String>) null));
        cmp(kind + ".thenComparing(Function)", () -> c.thenComparing((Function<String, String>) null));
        cmp(kind + ".thenComparing(null, c)",
                () -> c.thenComparing((Function<String, String>) null, Comparator.<String>naturalOrder()));
        cmp(kind + ".thenComparing(f, null)", () -> c.thenComparing((String s) -> s, (Comparator<String>) null));
        cmp(kind + ".thenComparing(null, null)",
                () -> c.thenComparing((Function<String, String>) null, (Comparator<String>) null));
        cmp(kind + ".thenComparingInt", () -> c.thenComparingInt(null));
        cmp(kind + ".thenComparingLong", () -> c.thenComparingLong(null));
        cmp(kind + ".thenComparingDouble", () -> c.thenComparingDouble(null));
    }

    static void comparators() {
        comparators("natural", Comparator.naturalOrder());
        comparators("reverse", Comparator.reverseOrder());
        comparators("lambda", (a, b) -> 0);
        comparators("composed", Comparator.comparing((String s) -> s));
        comparators("nullsFirst", Comparator.nullsFirst(null));
        comparators("caseInsensitive", String.CASE_INSENSITIVE_ORDER);
        cmp("Comparator.comparing(Function)", () -> Comparator.comparing((Function<String, String>) null));
        cmp("Comparator.comparing(null, c)",
                () -> Comparator.comparing((Function<String, String>) null, Comparator.<String>naturalOrder()));
        cmp("Comparator.comparing(f, null)", () -> Comparator.comparing((String s) -> s, (Comparator<String>) null));
        cmp("Comparator.comparing(null, null)",
                () -> Comparator.comparing((Function<String, String>) null, (Comparator<String>) null));
        cmp("Comparator.comparingInt", () -> Comparator.comparingInt(null));
        cmp("Comparator.comparingLong", () -> Comparator.comparingLong(null));
        cmp("Comparator.comparingDouble", () -> Comparator.comparingDouble(null));
        cmp("Comparator.nullsFirst", () -> Comparator.nullsFirst(null));
        cmp("Comparator.nullsLast", () -> Comparator.nullsLast(null));
        cmp("Collections.reverseOrder", () -> Collections.reverseOrder(null));
        List<Comparator<String>> made = List.of(Comparator.naturalOrder(), Comparator.reverseOrder(),
                Comparator.<String>naturalOrder().reversed(), Comparator.comparing((String s) -> s),
                Comparator.comparingInt(String::length), Comparator.nullsFirst(Comparator.naturalOrder()),
                Comparator.nullsLast(Comparator.naturalOrder()), Collections.reverseOrder(null),
                String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < made.size(); i++) {
            Comparator<String> c = made.get(i);
            now("made " + i + " compare(null, a)", () -> c.compare(null, "a"));
            now("made " + i + " compare(a, null)", () -> c.compare("a", null));
            now("made " + i + " compare(null, null)", () -> c.compare(null, null));
            now("made " + i + " equals", () -> c.equals(null));
        }
        Map.Entry<String, String> nothing = new AbstractMap.SimpleEntry<>(null, null);
        now("comparingByKey() on null keys",
                () -> Map.Entry.<String, String>comparingByKey().compare(nothing, nothing));
        now("comparingByValue() of null", () -> Map.Entry.<String, String>comparingByValue().compare(null, null));
        for (Comparator<String> nulls : new Comparator[] {Comparator.nullsFirst(null), Comparator.nullsLast(null)}) {
            System.out.println("nulls only: " + nulls.compare(null, "a") + " " + nulls.compare("a", null) + " "
                    + nulls.compare("a", "b") + " " + nulls.reversed().compare(null, "a"));
        }
    }

    static void entries() {
        Map.Entry<String, String> e = Map.entry("a", "b");
        t("Entry.comparingByKey", () -> Map.Entry.<String, String>comparingByKey(null), g -> g.compare(e, e));
        t("Entry.comparingByValue", () -> Map.Entry.<String, String>comparingByValue(null), g -> g.compare(e, e));
        now("Entry.copyOf", () -> Map.Entry.copyOf(null));
        now("Entry.copyOf(null key)", () -> Map.Entry.copyOf(new AbstractMap.SimpleEntry<>(null, "b")));
        now("Entry.copyOf(null value)", () -> Map.Entry.copyOf(new AbstractMap.SimpleEntry<>("a", null)));
        Map[] maps = {new HashMap<>(), new LinkedHashMap<>(), new TreeMap<>(), new Hashtable<>(),
                new ConcurrentHashMap<>(), new ConcurrentSkipListMap<>(), new WeakHashMap<>(),
                new IdentityHashMap<>(), new EnumMap<>(Key.class)};
        for (Map map : maps) {
            String name = map.getClass().getSimpleName();
            Object key = map instanceof EnumMap ? Key.A : "a";
            map.put(key, "b");
            Map.Entry entry = (Map.Entry) map.entrySet().iterator().next();
            now(name + " entry.equals", () -> entry.equals(null));
            now(name + " entry.setValue", () -> entry.setValue(null));
        }
        now("Map.entry.equals", () -> e.equals(null));
        now("Map.entry.setValue", () -> e.setValue(null));
    }

    // ---- The optionals

    static void optionals() {
        now("Optional.of", () -> Optional.of(null));
        now("Optional.ofNullable", () -> Optional.ofNullable(null));
        for (Optional<String> o : new Optional[] {Optional.empty(), Optional.of("a")}) {
            String n = o.isPresent() ? "present" : "empty";
            now(n + " Optional.ifPresent", () -> o.ifPresent(null));
            now(n + " Optional.ifPresentOrElse(null, r)", () -> o.ifPresentOrElse(null, () -> {}));
            now(n + " Optional.ifPresentOrElse(c, null)", () -> o.ifPresentOrElse(v -> {}, null));
            now(n + " Optional.ifPresentOrElse(null, null)", () -> o.ifPresentOrElse(null, null));
            now(n + " Optional.filter", () -> o.filter(null));
            now(n + " Optional.map", () -> o.map(null));
            now(n + " Optional.flatMap", () -> o.flatMap(null));
            now(n + " Optional.or", () -> o.or(null));
            now(n + " Optional.orElse", () -> o.orElse(null));
            now(n + " Optional.orElseGet", () -> o.orElseGet(null));
            now(n + " Optional.orElseThrow", () -> o.orElseThrow(null));
            now(n + " Optional.equals", () -> o.equals(null));
        }
        for (OptionalInt o : new OptionalInt[] {OptionalInt.empty(), OptionalInt.of(1)}) {
            String n = o.isPresent() ? "present" : "empty";
            now(n + " OptionalInt.ifPresent", () -> o.ifPresent(null));
            now(n + " OptionalInt.ifPresentOrElse(null, r)", () -> o.ifPresentOrElse(null, () -> {}));
            now(n + " OptionalInt.ifPresentOrElse(c, null)", () -> o.ifPresentOrElse(v -> {}, null));
            now(n + " OptionalInt.ifPresentOrElse(null, null)", () -> o.ifPresentOrElse(null, null));
            now(n + " OptionalInt.orElseGet", () -> o.orElseGet(null));
            now(n + " OptionalInt.orElseThrow", () -> o.orElseThrow(null));
            now(n + " OptionalInt.equals", () -> o.equals(null));
        }
        for (OptionalLong o : new OptionalLong[] {OptionalLong.empty(), OptionalLong.of(1)}) {
            String n = o.isPresent() ? "present" : "empty";
            now(n + " OptionalLong.ifPresent", () -> o.ifPresent(null));
            now(n + " OptionalLong.ifPresentOrElse(null, r)", () -> o.ifPresentOrElse(null, () -> {}));
            now(n + " OptionalLong.ifPresentOrElse(c, null)", () -> o.ifPresentOrElse(v -> {}, null));
            now(n + " OptionalLong.ifPresentOrElse(null, null)", () -> o.ifPresentOrElse(null, null));
            now(n + " OptionalLong.orElseGet", () -> o.orElseGet(null));
            now(n + " OptionalLong.orElseThrow", () -> o.orElseThrow(null));
            now(n + " OptionalLong.equals", () -> o.equals(null));
        }
        for (OptionalDouble o : new OptionalDouble[] {OptionalDouble.empty(), OptionalDouble.of(1)}) {
            String n = o.isPresent() ? "present" : "empty";
            now(n + " OptionalDouble.ifPresent", () -> o.ifPresent(null));
            now(n + " OptionalDouble.ifPresentOrElse(null, r)", () -> o.ifPresentOrElse(null, () -> {}));
            now(n + " OptionalDouble.ifPresentOrElse(c, null)", () -> o.ifPresentOrElse(v -> {}, null));
            now(n + " OptionalDouble.ifPresentOrElse(null, null)", () -> o.ifPresentOrElse(null, null));
            now(n + " OptionalDouble.orElseGet", () -> o.orElseGet(null));
            now(n + " OptionalDouble.orElseThrow", () -> o.orElseThrow(null));
            now(n + " OptionalDouble.equals", () -> o.equals(null));
        }
    }

    // ---- Streams

    /** A terminal operation on whatever an intermediate one or a factory returned. */
    static void finish(Object made) {
        switch (made) {
            case Stream<?> s -> s.toArray();
            case IntStream s -> s.toArray();
            case LongStream s -> s.toArray();
            case DoubleStream s -> s.toArray();
            case null, default -> {}
        }
    }

    /** The call on an empty stream, on one with elements, and on used and closed ones. */
    static <S extends BaseStream<?, S>> void each(String name, Supplier<S> empty, Supplier<S> two,
            UnaryOperator<S> stage, Function<S, Object> call) {
        S used = two.get();
        stage.apply(used);
        S closed = two.get();
        closed.close();
        S source = two.get();
        S derived = stage.apply(source);
        source.close();
        System.out.println(name + ": " + outcome(() -> call.apply(empty.get()), NullArguments::finish)
                + " | " + outcome(() -> call.apply(two.get()), NullArguments::finish)
                + " | used " + outcome(() -> call.apply(used), NullArguments::finish)
                + " | closed " + outcome(() -> call.apply(closed), NullArguments::finish)
                + " | source closed " + outcome(() -> call.apply(derived), NullArguments::finish));
    }

    static void obj(String name, Function<Stream<String>, Object> call) {
        each("Stream." + name, () -> Stream.<String>empty(), () -> Stream.of("b", "a"), s -> s.filter(v -> true),
                call);
    }

    static void ints(String name, Function<IntStream, Object> call) {
        each("IntStream." + name, IntStream::empty, () -> IntStream.of(2, 1), s -> s.filter(v -> true), call);
    }

    static void longs(String name, Function<LongStream, Object> call) {
        each("LongStream." + name, LongStream::empty, () -> LongStream.of(2, 1), s -> s.filter(v -> true), call);
    }

    static void doubles(String name, Function<DoubleStream, Object> call) {
        each("DoubleStream." + name, DoubleStream::empty, () -> DoubleStream.of(2, 1), s -> s.filter(v -> true),
                call);
    }

    static void objectStreams() {
        obj("filter", s -> s.filter(null));
        obj("map", s -> s.map(null));
        obj("mapToInt", s -> s.mapToInt(null));
        obj("mapToLong", s -> s.mapToLong(null));
        obj("mapToDouble", s -> s.mapToDouble(null));
        obj("flatMap", s -> s.flatMap(null));
        obj("flatMapToInt", s -> s.flatMapToInt(null));
        obj("flatMapToLong", s -> s.flatMapToLong(null));
        obj("flatMapToDouble", s -> s.flatMapToDouble(null));
        obj("mapMulti", s -> s.mapMulti(null));
        obj("mapMultiToInt", s -> s.mapMultiToInt(null));
        obj("mapMultiToLong", s -> s.mapMultiToLong(null));
        obj("mapMultiToDouble", s -> s.mapMultiToDouble(null));
        obj("sorted", s -> s.sorted(null));
        obj("peek", s -> s.peek(null));
        obj("takeWhile", s -> s.takeWhile(null));
        obj("dropWhile", s -> s.dropWhile(null));
        obj("gather", s -> s.gather(null));
        obj("onClose", s -> s.onClose(null));
        obj("forEach", s -> {
            s.forEach(null);
            return null;
        });
        obj("forEachOrdered", s -> {
            s.forEachOrdered(null);
            return null;
        });
        obj("toArray", s -> s.toArray((IntFunction<String[]>) null));
        obj("reduce(identity, null)", s -> s.reduce("", null));
        obj("reduce(null identity)", s -> s.reduce(null, (a, b) -> b));
        obj("reduce(null, null)", s -> s.reduce((String) null, (BinaryOperator<String>) null));
        obj("reduce(op)", s -> s.reduce(null));
        obj("reduce(null identity, f, op)", s -> s.reduce(null, (a, b) -> b, (a, b) -> b));
        obj("reduce(identity, null, op)", s -> s.reduce("", null, (a, b) -> b));
        obj("reduce(identity, f, null)", s -> s.reduce("", (a, b) -> b, null));
        obj("reduce(null, null, null)", s -> s.reduce((String) null, (BiFunction<String, String, String>) null, null));
        obj("collect(null, a, c)", s -> s.collect(null, (a, b) -> {}, (a, b) -> {}));
        obj("collect(s, null, c)", s -> s.collect(Object::new, null, (a, b) -> {}));
        obj("collect(s, a, null)", s -> s.collect(Object::new, (a, b) -> {}, null));
        obj("collect(null, null, null)", s -> s.collect(null, null, null));
        obj("collect(Collector)", s -> s.collect((Collector<String, Object, Object>) null));
        obj("min", s -> s.min(null));
        obj("max", s -> s.max(null));
        obj("anyMatch", s -> s.anyMatch(null));
        obj("allMatch", s -> s.allMatch(null));
        obj("noneMatch", s -> s.noneMatch(null));
    }

    static void intStreams() {
        ints("filter", s -> s.filter(null));
        ints("map", s -> s.map(null));
        ints("mapToObj", s -> s.mapToObj(null));
        ints("mapToLong", s -> s.mapToLong(null));
        ints("mapToDouble", s -> s.mapToDouble(null));
        ints("flatMap", s -> s.flatMap(null));
        ints("mapMulti", s -> s.mapMulti(null));
        ints("peek", s -> s.peek(null));
        ints("takeWhile", s -> s.takeWhile(null));
        ints("dropWhile", s -> s.dropWhile(null));
        ints("onClose", s -> s.onClose(null));
        ints("forEach", s -> {
            s.forEach(null);
            return null;
        });
        ints("forEachOrdered", s -> {
            s.forEachOrdered(null);
            return null;
        });
        ints("reduce(identity, null)", s -> s.reduce(0, null));
        ints("reduce(op)", s -> s.reduce(null));
        ints("collect(null, a, c)", s -> s.collect(null, (a, b) -> {}, (a, b) -> {}));
        ints("collect(s, null, c)", s -> s.collect(Object::new, null, (a, b) -> {}));
        ints("collect(s, a, null)", s -> s.collect(Object::new, (a, b) -> {}, null));
        ints("collect(null, null, null)", s -> s.collect(null, null, null));
        ints("anyMatch", s -> s.anyMatch(null));
        ints("allMatch", s -> s.allMatch(null));
        ints("noneMatch", s -> s.noneMatch(null));
    }

    static void longStreams() {
        longs("filter", s -> s.filter(null));
        longs("map", s -> s.map(null));
        longs("mapToObj", s -> s.mapToObj(null));
        longs("mapToInt", s -> s.mapToInt(null));
        longs("mapToDouble", s -> s.mapToDouble(null));
        longs("flatMap", s -> s.flatMap(null));
        longs("mapMulti", s -> s.mapMulti(null));
        longs("peek", s -> s.peek(null));
        longs("takeWhile", s -> s.takeWhile(null));
        longs("dropWhile", s -> s.dropWhile(null));
        longs("onClose", s -> s.onClose(null));
        longs("forEach", s -> {
            s.forEach(null);
            return null;
        });
        longs("forEachOrdered", s -> {
            s.forEachOrdered(null);
            return null;
        });
        longs("reduce(identity, null)", s -> s.reduce(0, null));
        longs("reduce(op)", s -> s.reduce(null));
        longs("collect(null, a, c)", s -> s.collect(null, (a, b) -> {}, (a, b) -> {}));
        longs("collect(s, null, c)", s -> s.collect(Object::new, null, (a, b) -> {}));
        longs("collect(s, a, null)", s -> s.collect(Object::new, (a, b) -> {}, null));
        longs("collect(null, null, null)", s -> s.collect(null, null, null));
        longs("anyMatch", s -> s.anyMatch(null));
        longs("allMatch", s -> s.allMatch(null));
        longs("noneMatch", s -> s.noneMatch(null));
    }

    static void doubleStreams() {
        doubles("filter", s -> s.filter(null));
        doubles("map", s -> s.map(null));
        doubles("mapToObj", s -> s.mapToObj(null));
        doubles("mapToInt", s -> s.mapToInt(null));
        doubles("mapToLong", s -> s.mapToLong(null));
        doubles("flatMap", s -> s.flatMap(null));
        doubles("mapMulti", s -> s.mapMulti(null));
        doubles("peek", s -> s.peek(null));
        doubles("takeWhile", s -> s.takeWhile(null));
        doubles("dropWhile", s -> s.dropWhile(null));
        doubles("onClose", s -> s.onClose(null));
        doubles("forEach", s -> {
            s.forEach(null);
            return null;
        });
        doubles("forEachOrdered", s -> {
            s.forEachOrdered(null);
            return null;
        });
        doubles("reduce(identity, null)", s -> s.reduce(0, null));
        doubles("reduce(op)", s -> s.reduce(null));
        doubles("collect(null, a, c)", s -> s.collect(null, (a, b) -> {}, (a, b) -> {}));
        doubles("collect(s, null, c)", s -> s.collect(Object::new, null, (a, b) -> {}));
        doubles("collect(s, a, null)", s -> s.collect(Object::new, (a, b) -> {}, null));
        doubles("collect(null, null, null)", s -> s.collect(null, null, null));
        doubles("anyMatch", s -> s.anyMatch(null));
        doubles("allMatch", s -> s.allMatch(null));
        doubles("noneMatch", s -> s.noneMatch(null));
    }

    static void factory(String name, Supplier<Object> call) {
        // A limit, because some of these streams have no end.
        t(name, call, made -> {
            switch (made) {
                case Stream<?> s -> s.limit(3).toArray();
                case IntStream s -> s.limit(3).toArray();
                case LongStream s -> s.limit(3).toArray();
                case DoubleStream s -> s.limit(3).toArray();
                default -> {}
            }
        });
    }

    static void factories() {
        factory("Stream.of(null)", () -> Stream.of((Object) null));
        factory("Stream.of(null array)", () -> Stream.of((Object[]) null));
        factory("Stream.ofNullable", () -> Stream.ofNullable(null));
        factory("Stream.iterate(null seed)", () -> Stream.iterate(null, v -> v));
        factory("Stream.iterate(seed, null)", () -> Stream.iterate("", null));
        factory("Stream.iterate(null, null)", () -> Stream.iterate(null, (UnaryOperator<Object>) null));
        factory("Stream.iterate(seed, null, f)", () -> Stream.iterate("", null, v -> v));
        factory("Stream.iterate(seed, p, null)", () -> Stream.iterate("", v -> true, null));
        factory("Stream.iterate(null, p, f)", () -> Stream.iterate(null, v -> true, v -> v));
        factory("Stream.iterate(null, null, null)", () -> Stream.iterate(null, null, null));
        factory("Stream.generate", () -> Stream.generate(null));
        factory("Stream.concat(null, s)", () -> Stream.concat(null, Stream.of("a")));
        factory("Stream.concat(s, null)", () -> Stream.concat(Stream.of("a"), null));
        factory("Stream.concat(null, null)", () -> Stream.concat(null, null));
        factory("IntStream.of(null array)", () -> IntStream.of((int[]) null));
        factory("IntStream.iterate(seed, null)", () -> IntStream.iterate(0, null));
        factory("IntStream.iterate(seed, null, f)", () -> IntStream.iterate(0, null, v -> v));
        factory("IntStream.iterate(seed, p, null)", () -> IntStream.iterate(0, v -> true, null));
        factory("IntStream.generate", () -> IntStream.generate(null));
        factory("IntStream.concat(null, s)", () -> IntStream.concat(null, IntStream.of(1)));
        factory("IntStream.concat(s, null)", () -> IntStream.concat(IntStream.of(1), null));
        factory("LongStream.of(null array)", () -> LongStream.of((long[]) null));
        factory("LongStream.iterate(seed, null)", () -> LongStream.iterate(0, null));
        factory("LongStream.iterate(seed, null, f)", () -> LongStream.iterate(0, null, v -> v));
        factory("LongStream.iterate(seed, p, null)", () -> LongStream.iterate(0, v -> true, null));
        factory("LongStream.generate", () -> LongStream.generate(null));
        factory("LongStream.concat(null, s)", () -> LongStream.concat(null, LongStream.of(1)));
        factory("LongStream.concat(s, null)", () -> LongStream.concat(LongStream.of(1), null));
        factory("DoubleStream.of(null array)", () -> DoubleStream.of((double[]) null));
        factory("DoubleStream.iterate(seed, null)", () -> DoubleStream.iterate(0, null));
        factory("DoubleStream.iterate(seed, null, f)", () -> DoubleStream.iterate(0, null, v -> v));
        factory("DoubleStream.iterate(seed, p, null)", () -> DoubleStream.iterate(0, v -> true, null));
        factory("DoubleStream.generate", () -> DoubleStream.generate(null));
        factory("DoubleStream.concat(null, s)", () -> DoubleStream.concat(null, DoubleStream.of(1)));
        factory("DoubleStream.concat(s, null)", () -> DoubleStream.concat(DoubleStream.of(1), null));
        // A concat of a used half against a null one shows which is checked first.
        Stream<String> used = Stream.of("a");
        used.count();
        factory("Stream.concat(used, null)", () -> Stream.concat(used, null));
        factory("Stream.concat(null, used)", () -> Stream.concat(null, used));
        IntStream usedInts = IntStream.of(1);
        usedInts.count();
        factory("IntStream.concat(used, null)", () -> IntStream.concat(usedInts, null));

        Spliterator<String> none = null;
        factory("StreamSupport.stream(null)", () -> StreamSupport.stream(none, false));
        factory("StreamSupport.stream(null supplier)", () -> StreamSupport.stream(null, 0, false));
        factory("StreamSupport.intStream(null)", () -> StreamSupport.intStream((Spliterator.OfInt) null, false));
        factory("StreamSupport.longStream(null)", () -> StreamSupport.longStream((Spliterator.OfLong) null, false));
        factory("StreamSupport.doubleStream(null)",
                () -> StreamSupport.doubleStream((Spliterator.OfDouble) null, false));
    }

    static void builders() {
        now("Stream.Builder.accept", () -> Stream.builder().accept(null));
        now("Stream.Builder.add", () -> Stream.builder().add(null).build().toArray());
        Stream.Builder<Object> built = Stream.builder();
        built.build();
        now("built Stream.Builder.accept", () -> built.accept(null));
        now("built Stream.Builder.add", () -> built.add(null));
    }

    // ---- Collectors

    /** The call, then a collection of nothing, of two elements and of a repeated one, then by hand. */
    static void col(String name, Supplier<Collector<?, ?, ?>> call) {
        Collector made;
        try {
            made = call.get();
        } catch (RuntimeException e) {
            System.out.println(name + ": call " + e.getClass().getSimpleName());
            return;
        }
        Consumer<Collector> byHand = c -> {
            Object left = c.supplier().get();
            Object right = c.supplier().get();
            c.accumulator().accept(left, "a");
            c.accumulator().accept(right, "a");
            c.finisher().apply(c.combiner().apply(left, right));
        };
        System.out.println(name + ": "
                + outcome(() -> Stream.<String>empty().collect(made), r -> {})
                + " | " + outcome(() -> Stream.of("a", "b").collect(made), r -> {})
                + " | " + outcome(() -> Stream.of("a", "a").collect(made), r -> {})
                + " | by hand " + outcome(() -> made, byHand));
    }

    static void collectors() {
        Function<String, String> f = s -> s;
        BinaryOperator<String> op = (a, b) -> a;
        Predicate<String> p = s -> true;
        Collector<String, ?, Long> count = Collectors.counting();
        col("toCollection", () -> Collectors.toCollection(null));
        col("joining(null)", () -> Collectors.joining(null));
        col("joining(null, p, s)", () -> Collectors.joining(null, "[", "]"));
        col("joining(d, null, s)", () -> Collectors.joining(",", null, "]"));
        col("joining(d, p, null)", () -> Collectors.joining(",", "[", null));
        col("joining(null, null, null)", () -> Collectors.joining(null, null, null));
        col("mapping(null, c)", () -> Collectors.mapping(null, count));
        col("mapping(f, null)", () -> Collectors.mapping(f, null));
        col("mapping(null, null)", () -> Collectors.mapping(null, null));
        col("flatMapping(null, c)", () -> Collectors.flatMapping(null, count));
        col("flatMapping(f, null)", () -> Collectors.flatMapping(s -> Stream.of(s), null));
        col("flatMapping(null, null)", () -> Collectors.flatMapping(null, null));
        col("filtering(null, c)", () -> Collectors.filtering(null, count));
        col("filtering(p, null)", () -> Collectors.filtering(p, null));
        col("filtering(null, null)", () -> Collectors.filtering(null, null));
        col("collectingAndThen(null, f)", () -> Collectors.collectingAndThen(null, v -> v));
        col("collectingAndThen(c, null)", () -> Collectors.collectingAndThen(count, null));
        col("collectingAndThen(null, null)", () -> Collectors.collectingAndThen(null, null));
        col("minBy", () -> Collectors.minBy(null));
        col("maxBy", () -> Collectors.maxBy(null));
        col("summingInt", () -> Collectors.summingInt(null));
        col("summingLong", () -> Collectors.summingLong(null));
        col("summingDouble", () -> Collectors.summingDouble(null));
        col("averagingInt", () -> Collectors.averagingInt(null));
        col("averagingLong", () -> Collectors.averagingLong(null));
        col("averagingDouble", () -> Collectors.averagingDouble(null));
        col("summarizingInt", () -> Collectors.summarizingInt(null));
        col("summarizingLong", () -> Collectors.summarizingLong(null));
        col("summarizingDouble", () -> Collectors.summarizingDouble(null));
        col("reducing(null identity, op)", () -> Collectors.reducing(null, op));
        col("reducing(identity, null)", () -> Collectors.reducing("", null));
        col("reducing(null, null)", () -> Collectors.reducing((String) null, (BinaryOperator<String>) null));
        col("reducing(op)", () -> Collectors.reducing(null));
        col("reducing(null identity, f, op)", () -> Collectors.reducing(null, f, op));
        col("reducing(identity, null, op)", () -> Collectors.reducing("", null, op));
        col("reducing(identity, f, null)", () -> Collectors.reducing("", f, null));
        col("reducing(null, null, null)",
                () -> Collectors.reducing((String) null, (Function<String, String>) null, null));
        grouping("groupingBy", false);
        grouping("groupingByConcurrent", true);
        col("partitioningBy(null)", () -> Collectors.partitioningBy(null));
        col("partitioningBy(null, c)", () -> Collectors.partitioningBy(null, count));
        col("partitioningBy(p, null)", () -> Collectors.partitioningBy(p, null));
        col("partitioningBy(null, null)", () -> Collectors.partitioningBy(null, null));
        col("toMap(null, f)", () -> Collectors.toMap(null, f));
        col("toMap(f, null)", () -> Collectors.toMap(f, null));
        col("toMap(null, null)", () -> Collectors.toMap(null, null));
        col("toMap(null, f, op)", () -> Collectors.toMap(null, f, op));
        col("toMap(f, null, op)", () -> Collectors.toMap(f, null, op));
        col("toMap(f, f, null)", () -> Collectors.toMap(f, f, null));
        col("toMap(null, null, null)", () -> Collectors.toMap(null, null, null));
        col("toMap(null, f, op, m)", () -> Collectors.toMap(null, f, op, HashMap::new));
        col("toMap(f, null, op, m)", () -> Collectors.toMap(f, null, op, HashMap::new));
        col("toMap(f, f, null, m)", () -> Collectors.toMap(f, f, null, HashMap::new));
        col("toMap(f, f, op, null)", () -> Collectors.toMap(f, f, op, null));
        col("toMap(null, null, null, null)", () -> Collectors.toMap(null, null, null, null));
        col("toUnmodifiableMap(null, f)", () -> Collectors.toUnmodifiableMap(null, f));
        col("toUnmodifiableMap(f, null)", () -> Collectors.toUnmodifiableMap(f, null));
        col("toUnmodifiableMap(null, f, op)", () -> Collectors.toUnmodifiableMap(null, f, op));
        col("toUnmodifiableMap(f, null, op)", () -> Collectors.toUnmodifiableMap(f, null, op));
        col("toUnmodifiableMap(f, f, null)", () -> Collectors.toUnmodifiableMap(f, f, null));
        col("toConcurrentMap(null, f)", () -> Collectors.toConcurrentMap(null, f));
        col("toConcurrentMap(f, null)", () -> Collectors.toConcurrentMap(f, null));
        col("toConcurrentMap(null, null)", () -> Collectors.toConcurrentMap(null, null));
        col("toConcurrentMap(null, f, op)", () -> Collectors.toConcurrentMap(null, f, op));
        col("toConcurrentMap(f, null, op)", () -> Collectors.toConcurrentMap(f, null, op));
        col("toConcurrentMap(f, f, null)", () -> Collectors.toConcurrentMap(f, f, null));
        col("toConcurrentMap(null, null, null)", () -> Collectors.toConcurrentMap(null, null, null));
        col("toConcurrentMap(null, f, op, m)", () -> Collectors.toConcurrentMap(null, f, op, ConcurrentHashMap::new));
        col("toConcurrentMap(f, null, op, m)", () -> Collectors.toConcurrentMap(f, null, op, ConcurrentHashMap::new));
        col("toConcurrentMap(f, f, null, m)", () -> Collectors.toConcurrentMap(f, f, null, ConcurrentHashMap::new));
        col("toConcurrentMap(f, f, op, null)", () -> Collectors.toConcurrentMap(f, f, op, null));
        col("toConcurrentMap(null, null, null, null)", () -> Collectors.toConcurrentMap(null, null, null, null));
        col("teeing(null, c, m)", () -> Collectors.teeing(null, count, (a, b) -> a));
        col("teeing(c, null, m)", () -> Collectors.teeing(count, null, (a, b) -> a));
        col("teeing(c, c, null)", () -> Collectors.teeing(count, count, null));
        col("teeing(null, null, null)", () -> Collectors.teeing(null, null, null));
    }

    static void grouping(String name, boolean concurrent) {
        Function<String, String> f = s -> s;
        Collector<String, ?, Long> count = Collectors.counting();
        col(name + "(null)", () -> concurrent ? Collectors.groupingByConcurrent(null) : Collectors.groupingBy(null));
        col(name + "(null, c)",
                () -> concurrent ? Collectors.groupingByConcurrent(null, count) : Collectors.groupingBy(null, count));
        col(name + "(f, null)",
                () -> concurrent ? Collectors.groupingByConcurrent(f, null) : Collectors.groupingBy(f, null));
        col(name + "(null, null)",
                () -> concurrent ? Collectors.groupingByConcurrent(null, null) : Collectors.groupingBy(null, null));
        col(name + "(null, m, c)", () -> concurrent
                ? Collectors.groupingByConcurrent(null, ConcurrentHashMap::new, count)
                : Collectors.groupingBy(null, HashMap::new, count));
        col(name + "(f, null, c)", () -> concurrent
                ? Collectors.groupingByConcurrent(f, null, count)
                : Collectors.groupingBy(f, null, count));
        col(name + "(f, m, null)", () -> concurrent
                ? Collectors.groupingByConcurrent(f, ConcurrentHashMap::new, null)
                : Collectors.groupingBy(f, HashMap::new, null));
        col(name + "(null, null, null)", () -> concurrent
                ? Collectors.groupingByConcurrent(null, null, null)
                : Collectors.groupingBy(null, null, null));
    }

    static void collectorFactories() {
        Supplier<Object> s = Object::new;
        BiConsumer<Object, Object> a = (x, y) -> {};
        BinaryOperator<Object> c = (x, y) -> x;
        Function<Object, Object> f = x -> x;
        col("Collector.of(null, a, c)", () -> Collector.of(null, a, c));
        col("Collector.of(s, null, c)", () -> Collector.of(s, null, c));
        col("Collector.of(s, a, null)", () -> Collector.of(s, a, null));
        col("Collector.of(s, a, c, null array)", () -> Collector.of(s, a, c, (Collector.Characteristics[]) null));
        col("Collector.of(s, a, c, null one)", () -> Collector.of(s, a, c, (Collector.Characteristics) null));
        col("Collector.of(null, a, c, f)", () -> Collector.of(null, a, c, f));
        col("Collector.of(s, null, c, f)", () -> Collector.of(s, null, c, f));
        col("Collector.of(s, a, null, f)", () -> Collector.of(s, a, null, f));
        col("Collector.of(s, a, c, null)", () -> Collector.of(s, a, c, (Function<Object, Object>) null));
        col("Collector.of(s, a, c, f, null array)",
                () -> Collector.of(s, a, c, f, (Collector.Characteristics[]) null));
        col("Collector.of(s, a, c, f, null one)",
                () -> Collector.of(s, a, c, f, (Collector.Characteristics) null));
    }

    public static void main(String[] args) {
        functions();
        comparators();
        entries();
        optionals();
        objectStreams();
        intStreams();
        longStreams();
        doubleStreams();
        factories();
        builders();
        collectors();
        collectorFactories();
    }
}
