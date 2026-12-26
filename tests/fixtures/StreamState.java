import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.BaseStream;
import java.util.stream.Collectors;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/** A stream refuses any operation after a terminal operation, after linking, or after close. */
public class StreamState {
    interface Action {
        Object run();
    }

    static void check(String label, Action action) {
        try {
            System.out.println(label + " -> " + action.run());
        } catch (RuntimeException e) {
            System.out.println(label + " !! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    /** A null predicate is refused first and leaves the stream usable. */
    static void matchRefusals() {
        Stream<String> s = Stream.of("x");
        check("anyMatch null", () -> s.anyMatch(null));
        check("anyMatch after null", () -> s.anyMatch(v -> true));
        check("allMatch null on used", () -> s.allMatch(null));
        Stream<String> source = Stream.of("x");
        Stream<String> derived = source.map(v -> v);
        source.close();
        check("noneMatch null on closed source", () -> derived.noneMatch(null));
        check("noneMatch on closed source", () -> derived.noneMatch(v -> true));
        IntStream ints = IntStream.of(1);
        check("int allMatch null", () -> ints.allMatch(null));
        check("int allMatch after null", () -> ints.allMatch(v -> false));
        LongStream longs = LongStream.of(1);
        check("long noneMatch null", () -> longs.noneMatch(null));
        check("long noneMatch after null", () -> longs.noneMatch(v -> false));
        DoubleStream doubles = DoubleStream.of(1);
        check("double anyMatch null", () -> doubles.anyMatch(null));
        check("double anyMatch after null", () -> doubles.anyMatch(v -> false));
        Stream<String> thrown = Stream.of("x").onClose(() -> System.out.println("closed"));
        check("predicate throws", () -> thrown.anyMatch(v -> {
            throw new ArithmeticException("in predicate");
        }));
        check("after throw", () -> thrown.anyMatch(v -> true));
        thrown.close();
    }

    /** concat is parallel when either input is, as the inputs are when it is called. */
    static void concatMode() {
        for (int m = 0; m < 4; m++) {
            Stream<String> a = (m & 1) != 0 ? Stream.of("a").parallel() : Stream.of("a");
            Stream<String> b = (m & 2) != 0 ? Stream.of("b").parallel() : Stream.of("b");
            Stream<String> c = Stream.concat(a, b);
            System.out.println("concat " + m + " " + c.isParallel() + " " + c.sequential().isParallel() + " "
                    + c.parallel().isParallel() + " " + c.toList());
            IntStream i = IntStream.concat((m & 1) != 0 ? IntStream.of(1).parallel() : IntStream.of(1),
                    (m & 2) != 0 ? IntStream.of(2).parallel() : IntStream.of(2));
            LongStream l = LongStream.concat((m & 1) != 0 ? LongStream.of(1).parallel() : LongStream.of(1),
                    (m & 2) != 0 ? LongStream.of(2).parallel() : LongStream.of(2));
            DoubleStream d = DoubleStream.concat((m & 1) != 0 ? DoubleStream.of(1).parallel() : DoubleStream.of(1),
                    (m & 2) != 0 ? DoubleStream.of(2).parallel() : DoubleStream.of(2));
            System.out.println("primitive concat " + m + " " + i.isParallel() + " " + l.isParallel() + " "
                    + d.isParallel() + " " + i.sum() + " " + l.sum() + " " + d.sum());
        }
        Stream<String> a = Stream.of("a");
        Stream<String> b = Stream.of("b").parallel();
        Stream<String> c = Stream.concat(a, b);
        b.sequential();
        a.parallel();
        System.out.println("inputs changed later " + c.isParallel());
        c.sequential();
        System.out.println("inputs after result changed " + a.isParallel() + " " + b.isParallel());
    }

    public static void main(String[] args) {
        matchRefusals();
        concatMode();
        Stream<String> closed = Stream.of("a", "b");
        closed.close();
        closed.close();
        check("count after close", closed::count);
        check("filter after close", () -> closed.filter(s -> true));

        Stream<String> counted = Stream.of("a", "b");
        check("first count", counted::count);
        check("second count", counted::count);
        check("toList after count", counted::toList);
        counted.close();

        Stream<String> linked = Stream.of("a", "b");
        Stream<String> mapped = linked.map(String::toUpperCase);
        check("source after map", linked::count);
        check("mapped", mapped::toList);
        check("sorted then reuse", () -> {
            Stream<String> s = List.of("b", "a").stream();
            s.sorted();
            return s.findFirst();
        });
        check("collect twice", () -> {
            Stream<String> s = Stream.of("x");
            s.collect(Collectors.toList());
            return s.collect(Collectors.toList());
        });
        check("anyMatch then forEach", () -> {
            Stream<String> s = Stream.of("x");
            s.anyMatch(v -> true);
            s.forEach(v -> { });
            return "done";
        });
        check("closed then allMatch", () -> {
            Stream<String> s = Stream.of("x");
            s.close();
            return s.allMatch(v -> true);
        });
        check("noneMatch twice", () -> {
            Stream<String> s = Stream.of("x");
            s.noneMatch(v -> true);
            return s.noneMatch(v -> true);
        });

        // Closing the source ends the pipeline; closing a later stage does not.
        check("close source, count mapped", () -> {
            Stream<String> source = Stream.of("a", "b");
            Stream<String> derived = source.map(v -> v);
            source.close();
            return derived.count();
        });
        check("close source, collect two stages on", () -> {
            Stream<String> source = List.of("a", "b").stream();
            Stream<String> derived = source.map(v -> v).filter(v -> true).sorted();
            source.close();
            return derived.collect(Collectors.toList());
        });
        check("close mapped, count filtered", () -> {
            Stream<String> mid = Stream.of("a", "b").map(v -> v);
            Stream<String> last = mid.filter(v -> true);
            mid.close();
            return last.count();
        });
        check("close source after derived ran", () -> {
            Stream<String> source = Stream.of("a");
            Stream<String> derived = source.map(v -> v);
            derived.count();
            source.close();
            return "closed";
        });

        // A rejected null argument leaves the stream usable, except by the operations below.
        String[] operations = {"map", "filter", "anyMatch", "allMatch", "noneMatch", "collect", "forEach"};
        for (String operation : operations) {
            check(operation + " null, then count", () -> {
                Stream<String> s = Stream.of("a");
                try {
                    switch (operation) {
                        case "map" -> s.map(null);
                        case "filter" -> s.filter(null);
                        case "anyMatch" -> s.anyMatch(null);
                        case "allMatch" -> s.allMatch(null);
                        case "noneMatch" -> s.noneMatch(null);
                        case "collect" -> s.collect(null);
                        default -> s.forEach(null);
                    }
                } catch (NullPointerException e) {
                    System.out.println("  " + operation + " rejected null");
                }
                return s.count();
            });
        }
        nullArguments();
    }

    /** A source of so many ones that logs each call, and can fail as a stack walk does once over. */
    static final class Ones implements Spliterator<Integer> {
        private int left;
        private final boolean over;
        private final boolean sized;

        Ones(int left, boolean over, boolean sized) {
            this.left = left;
            this.over = over;
            this.sized = sized;
        }

        @Override
        public boolean tryAdvance(Consumer<? super Integer> action) {
            System.out.print("  try");
            if (over) {
                throw new IllegalStateException("over");
            }
            if (left == 0) {
                return false;
            }
            left--;
            action.accept(1);
            return true;
        }

        @Override
        public Spliterator<Integer> trySplit() {
            return null;
        }

        @Override
        public long estimateSize() {
            return left;
        }

        @Override
        public int characteristics() {
            return sized ? SIZED | SUBSIZED : 0;
        }
    }

    /** Prints the exception's class alone: the JVM's messages for a null name its own parameters. */
    static void report(String label, Runnable action) {
        String result = "ok";
        try {
            action.run();
        } catch (RuntimeException e) {
            result = e.getClass().getName();
        }
        System.out.println(label + " -> " + result);
    }

    /** Each operation that takes an argument, given a bad one. */
    static <T extends BaseStream<?, ?>> void refusals(String name, Supplier<T> fresh, UnaryOperator<T> derive,
            Map<String, Consumer<T>> operations) {
        operations.put("onClose", s -> s.onClose(null));
        operations.forEach((operation, call) -> {
            T used = fresh.get();
            derive.apply(used);
            report(name + " used " + operation, () -> call.accept(used));
            T closed = fresh.get();
            closed.close();
            report(name + " closed " + operation, () -> call.accept(closed));
            T source = fresh.get();
            T derived = derive.apply(source);
            source.close();
            report(name + " source closed " + operation, () -> call.accept(derived));
            T open = fresh.get();
            report(name + " open " + operation, () -> call.accept(open));
            report(name + " then " + operation, () -> open.iterator().hasNext());
        });
    }

    static void nullArguments() {
        Map<String, Consumer<Stream<Integer>>> objects = new LinkedHashMap<>();
        objects.put("filter", s -> s.filter(null));
        objects.put("map", s -> s.map(null));
        objects.put("flatMap", s -> s.flatMap(null));
        objects.put("mapMulti", s -> s.mapMulti(null));
        objects.put("sorted", s -> s.sorted(null));
        objects.put("peek", s -> s.peek(null));
        objects.put("limit", s -> s.limit(-1));
        objects.put("skip", s -> s.skip(-1));
        objects.put("takeWhile", s -> s.takeWhile(null));
        objects.put("dropWhile", s -> s.dropWhile(null));
        objects.put("gather", s -> s.gather(null));
        objects.put("forEach", s -> s.forEach(null));
        objects.put("forEachOrdered", s -> s.forEachOrdered(null));
        objects.put("toArray", s -> s.toArray(null));
        objects.put("reduce", s -> s.reduce(null));
        objects.put("collect", s -> s.collect(null));
        objects.put("min", s -> s.min(null));
        objects.put("max", s -> s.max(null));
        objects.put("anyMatch", s -> s.anyMatch(null));
        refusals("Stream", () -> Stream.of(1, 2), s -> s.map(v -> v), objects);

        Map<String, Consumer<IntStream>> ints = new LinkedHashMap<>();
        ints.put("map", s -> s.map(null));
        ints.put("forEach", s -> s.forEach(null));
        ints.put("forEachOrdered", s -> s.forEachOrdered(null));
        ints.put("reduce", s -> s.reduce(null));
        ints.put("anyMatch", s -> s.anyMatch(null));
        refusals("IntStream", () -> IntStream.of(1, 2), s -> s.map(v -> v), ints);

        Map<String, Consumer<LongStream>> longs = new LinkedHashMap<>();
        longs.put("map", s -> s.map(null));
        longs.put("forEach", s -> s.forEach(null));
        longs.put("forEachOrdered", s -> s.forEachOrdered(null));
        refusals("LongStream", () -> LongStream.of(1, 2), s -> s.map(v -> v), longs);

        Map<String, Consumer<DoubleStream>> doubles = new LinkedHashMap<>();
        doubles.put("map", s -> s.map(null));
        doubles.put("forEach", s -> s.forEach(null));
        doubles.put("forEachOrdered", s -> s.forEachOrdered(null));
        refusals("DoubleStream", () -> DoubleStream.of(1, 2), s -> s.map(v -> v), doubles);

        // With nothing in between, forEach hands a null on to a spliterator; toArray calls its
        // generator first only for a source of known size.
        for (int kind = 0; kind < 4; kind++) {
            int left = kind == 1 ? 0 : 2;
            boolean over = kind >= 2;
            boolean sized = kind == 3;
            Supplier<Stream<Integer>> ones = () -> StreamSupport.stream(new Ones(left, over, sized), false);
            report(kind + " spliterator forEach", () -> ones.get().forEach(null));
            report(kind + " spliterator mapped forEach", () -> ones.get().map(v -> v).forEach(null));
            report(kind + " spliterator toArray", () -> ones.get().toArray(null));
            report(kind + " spliterator mapped toArray", () -> ones.get().map(v -> v).toArray(null));
        }
        List<Stream<?>> walks = new ArrayList<>();
        for (int n = 0; n < 4; n++) {
            StackWalker.getInstance().walk(frames -> walks.add(frames));
        }
        report("walk over forEach", () -> walks.get(0).forEach(null));
        report("walk over toArray", () -> walks.get(1).toArray(null));
        report("walk over mapped forEach", () -> walks.get(2).map(f -> f).forEach(null));
        report("walk over mapped toArray", () -> walks.get(3).map(f -> f).toArray(null));
        report("empty forEach", () -> Stream.empty().forEach(null));
        report("empty list forEach", () -> new ArrayList<>().stream().forEach(null));
        report("sized toArray", () -> Stream.of(1).peek(v -> System.out.print("  peek")).toArray(null));
        report("unsized toArray", () -> Stream.of(1).filter(v -> true).peek(v -> System.out.print("  peek")).toArray(null));
    }
}
