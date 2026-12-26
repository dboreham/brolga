import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.IntSummaryStatistics;
import java.util.Iterator;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.*;
import java.util.stream.*;

/**
 * The stream interfaces' default {@code takeWhile}, {@code dropWhile} and {@code gather}, and the
 * halves of a {@code concat}, reached through user streams that implement everything else by
 * forwarding to a library stream.
 */
public class StreamInterfaceDefaults {
    static final class Refs<T> implements Stream<T> {
        private final Stream<T> source;

        Refs(Stream<T> source) {
            this.source = source;
        }

        public boolean allMatch(Predicate<? super T> a0) {
            return source.allMatch(a0);
        }

        public boolean anyMatch(Predicate<? super T> a0) {
            return source.anyMatch(a0);
        }

        public void close() {
            System.out.println("  source.close");
            source.close();
        }

        public <R, A> R collect(Collector<? super T, A, R> a0) {
            return source.collect(a0);
        }

        public <R> R collect(Supplier<R> a0, BiConsumer<R, ? super T> a1, BiConsumer<R, R> a2) {
            return source.collect(a0, a1, a2);
        }

        public long count() {
            return source.count();
        }

        public Stream<T> distinct() {
            return source.distinct();
        }

        public Stream<T> filter(Predicate<? super T> a0) {
            return source.filter(a0);
        }

        public Optional<T> findAny() {
            return source.findAny();
        }

        public Optional<T> findFirst() {
            return source.findFirst();
        }

        public <R> Stream<R> flatMap(Function<? super T, ? extends Stream<? extends R>> a0) {
            return source.flatMap(a0);
        }

        public DoubleStream flatMapToDouble(Function<? super T, ? extends DoubleStream> a0) {
            return source.flatMapToDouble(a0);
        }

        public IntStream flatMapToInt(Function<? super T, ? extends IntStream> a0) {
            return source.flatMapToInt(a0);
        }

        public LongStream flatMapToLong(Function<? super T, ? extends LongStream> a0) {
            return source.flatMapToLong(a0);
        }

        public void forEach(Consumer<? super T> a0) {
            source.forEach(a0);
        }

        public void forEachOrdered(Consumer<? super T> a0) {
            source.forEachOrdered(a0);
        }

        public boolean isParallel() {
            log("  source.isParallel");
            return source.isParallel();
        }

        public Iterator<T> iterator() {
            return source.iterator();
        }

        public Stream<T> limit(long a0) {
            return source.limit(a0);
        }

        public <R> Stream<R> map(Function<? super T, ? extends R> a0) {
            return source.map(a0);
        }

        public DoubleStream mapToDouble(ToDoubleFunction<? super T> a0) {
            return source.mapToDouble(a0);
        }

        public IntStream mapToInt(ToIntFunction<? super T> a0) {
            return source.mapToInt(a0);
        }

        public LongStream mapToLong(ToLongFunction<? super T> a0) {
            return source.mapToLong(a0);
        }

        public Optional<T> max(Comparator<? super T> a0) {
            return source.max(a0);
        }

        public Optional<T> min(Comparator<? super T> a0) {
            return source.min(a0);
        }

        public boolean noneMatch(Predicate<? super T> a0) {
            return source.noneMatch(a0);
        }

        public Stream<T> onClose(Runnable a0) {
            return source.onClose(a0);
        }

        public Stream<T> parallel() {
            return source.parallel();
        }

        public Stream<T> peek(Consumer<? super T> a0) {
            return source.peek(a0);
        }

        public Optional<T> reduce(BinaryOperator<T> a0) {
            return source.reduce(a0);
        }

        public T reduce(T a0, BinaryOperator<T> a1) {
            return source.reduce(a0, a1);
        }

        public <U> U reduce(U a0, BiFunction<U, ? super T, U> a1, BinaryOperator<U> a2) {
            return source.reduce(a0, a1, a2);
        }

        public Stream<T> sequential() {
            return source.sequential();
        }

        public Stream<T> skip(long a0) {
            return source.skip(a0);
        }

        public Stream<T> sorted() {
            return source.sorted();
        }

        public Stream<T> sorted(Comparator<? super T> a0) {
            return source.sorted(a0);
        }

        public Spliterator<T> spliterator() {
            log("  source.spliterator");
            return source.spliterator();
        }

        public Object[] toArray() {
            return source.toArray();
        }

        public <A> A[] toArray(IntFunction<A[]> a0) {
            return source.toArray(a0);
        }

        public Stream<T> unordered() {
            return source.unordered();
        }
    }

    static final class Ints implements IntStream {
        private final IntStream source;

        Ints(IntStream source) {
            this.source = source;
        }

        public boolean allMatch(IntPredicate a0) {
            return source.allMatch(a0);
        }

        public boolean anyMatch(IntPredicate a0) {
            return source.anyMatch(a0);
        }

        public DoubleStream asDoubleStream() {
            return source.asDoubleStream();
        }

        public LongStream asLongStream() {
            return source.asLongStream();
        }

        public OptionalDouble average() {
            return source.average();
        }

        public Stream<Integer> boxed() {
            return source.boxed();
        }

        public void close() {
            System.out.println("  source.close");
            source.close();
        }

        public <R> R collect(Supplier<R> a0, ObjIntConsumer<R> a1, BiConsumer<R, R> a2) {
            return source.collect(a0, a1, a2);
        }

        public long count() {
            return source.count();
        }

        public IntStream distinct() {
            return source.distinct();
        }

        public IntStream filter(IntPredicate a0) {
            return source.filter(a0);
        }

        public OptionalInt findAny() {
            return source.findAny();
        }

        public OptionalInt findFirst() {
            return source.findFirst();
        }

        public IntStream flatMap(IntFunction<? extends IntStream> a0) {
            return source.flatMap(a0);
        }

        public void forEach(IntConsumer a0) {
            source.forEach(a0);
        }

        public void forEachOrdered(IntConsumer a0) {
            source.forEachOrdered(a0);
        }

        public boolean isParallel() {
            log("  source.isParallel");
            return source.isParallel();
        }

        public PrimitiveIterator.OfInt iterator() {
            return source.iterator();
        }

        public IntStream limit(long a0) {
            return source.limit(a0);
        }

        public IntStream map(IntUnaryOperator a0) {
            return source.map(a0);
        }

        public DoubleStream mapToDouble(IntToDoubleFunction a0) {
            return source.mapToDouble(a0);
        }

        public LongStream mapToLong(IntToLongFunction a0) {
            return source.mapToLong(a0);
        }

        public <U> Stream<U> mapToObj(IntFunction<? extends U> a0) {
            return source.mapToObj(a0);
        }

        public OptionalInt max() {
            return source.max();
        }

        public OptionalInt min() {
            return source.min();
        }

        public boolean noneMatch(IntPredicate a0) {
            return source.noneMatch(a0);
        }

        public IntStream onClose(Runnable a0) {
            return source.onClose(a0);
        }

        public IntStream parallel() {
            return source.parallel();
        }

        public IntStream peek(IntConsumer a0) {
            return source.peek(a0);
        }

        public OptionalInt reduce(IntBinaryOperator a0) {
            return source.reduce(a0);
        }

        public int reduce(int a0, IntBinaryOperator a1) {
            return source.reduce(a0, a1);
        }

        public IntStream sequential() {
            return source.sequential();
        }

        public IntStream skip(long a0) {
            return source.skip(a0);
        }

        public IntStream sorted() {
            return source.sorted();
        }

        public Spliterator.OfInt spliterator() {
            log("  source.spliterator");
            return source.spliterator();
        }

        public int sum() {
            return source.sum();
        }

        public IntSummaryStatistics summaryStatistics() {
            return source.summaryStatistics();
        }

        public int[] toArray() {
            return source.toArray();
        }

        public IntStream unordered() {
            return source.unordered();
        }
    }

    static final class Longs implements LongStream {
        private final LongStream source;

        Longs(LongStream source) {
            this.source = source;
        }

        public boolean allMatch(LongPredicate a0) {
            return source.allMatch(a0);
        }

        public boolean anyMatch(LongPredicate a0) {
            return source.anyMatch(a0);
        }

        public DoubleStream asDoubleStream() {
            return source.asDoubleStream();
        }

        public OptionalDouble average() {
            return source.average();
        }

        public Stream<Long> boxed() {
            return source.boxed();
        }

        public void close() {
            System.out.println("  source.close");
            source.close();
        }

        public <R> R collect(Supplier<R> a0, ObjLongConsumer<R> a1, BiConsumer<R, R> a2) {
            return source.collect(a0, a1, a2);
        }

        public long count() {
            return source.count();
        }

        public LongStream distinct() {
            return source.distinct();
        }

        public LongStream filter(LongPredicate a0) {
            return source.filter(a0);
        }

        public OptionalLong findAny() {
            return source.findAny();
        }

        public OptionalLong findFirst() {
            return source.findFirst();
        }

        public LongStream flatMap(LongFunction<? extends LongStream> a0) {
            return source.flatMap(a0);
        }

        public void forEach(LongConsumer a0) {
            source.forEach(a0);
        }

        public void forEachOrdered(LongConsumer a0) {
            source.forEachOrdered(a0);
        }

        public boolean isParallel() {
            log("  source.isParallel");
            return source.isParallel();
        }

        public PrimitiveIterator.OfLong iterator() {
            return source.iterator();
        }

        public LongStream limit(long a0) {
            return source.limit(a0);
        }

        public LongStream map(LongUnaryOperator a0) {
            return source.map(a0);
        }

        public DoubleStream mapToDouble(LongToDoubleFunction a0) {
            return source.mapToDouble(a0);
        }

        public IntStream mapToInt(LongToIntFunction a0) {
            return source.mapToInt(a0);
        }

        public <U> Stream<U> mapToObj(LongFunction<? extends U> a0) {
            return source.mapToObj(a0);
        }

        public OptionalLong max() {
            return source.max();
        }

        public OptionalLong min() {
            return source.min();
        }

        public boolean noneMatch(LongPredicate a0) {
            return source.noneMatch(a0);
        }

        public LongStream onClose(Runnable a0) {
            return source.onClose(a0);
        }

        public LongStream parallel() {
            return source.parallel();
        }

        public LongStream peek(LongConsumer a0) {
            return source.peek(a0);
        }

        public OptionalLong reduce(LongBinaryOperator a0) {
            return source.reduce(a0);
        }

        public long reduce(long a0, LongBinaryOperator a1) {
            return source.reduce(a0, a1);
        }

        public LongStream sequential() {
            return source.sequential();
        }

        public LongStream skip(long a0) {
            return source.skip(a0);
        }

        public LongStream sorted() {
            return source.sorted();
        }

        public Spliterator.OfLong spliterator() {
            log("  source.spliterator");
            return source.spliterator();
        }

        public long sum() {
            return source.sum();
        }

        public LongSummaryStatistics summaryStatistics() {
            return source.summaryStatistics();
        }

        public long[] toArray() {
            return source.toArray();
        }

        public LongStream unordered() {
            return source.unordered();
        }
    }

    static final class Doubles implements DoubleStream {
        private final DoubleStream source;

        Doubles(DoubleStream source) {
            this.source = source;
        }

        public boolean allMatch(DoublePredicate a0) {
            return source.allMatch(a0);
        }

        public boolean anyMatch(DoublePredicate a0) {
            return source.anyMatch(a0);
        }

        public OptionalDouble average() {
            return source.average();
        }

        public Stream<Double> boxed() {
            return source.boxed();
        }

        public void close() {
            System.out.println("  source.close");
            source.close();
        }

        public <R> R collect(Supplier<R> a0, ObjDoubleConsumer<R> a1, BiConsumer<R, R> a2) {
            return source.collect(a0, a1, a2);
        }

        public long count() {
            return source.count();
        }

        public DoubleStream distinct() {
            return source.distinct();
        }

        public DoubleStream filter(DoublePredicate a0) {
            return source.filter(a0);
        }

        public OptionalDouble findAny() {
            return source.findAny();
        }

        public OptionalDouble findFirst() {
            return source.findFirst();
        }

        public DoubleStream flatMap(DoubleFunction<? extends DoubleStream> a0) {
            return source.flatMap(a0);
        }

        public void forEach(DoubleConsumer a0) {
            source.forEach(a0);
        }

        public void forEachOrdered(DoubleConsumer a0) {
            source.forEachOrdered(a0);
        }

        public boolean isParallel() {
            log("  source.isParallel");
            return source.isParallel();
        }

        public PrimitiveIterator.OfDouble iterator() {
            return source.iterator();
        }

        public DoubleStream limit(long a0) {
            return source.limit(a0);
        }

        public DoubleStream map(DoubleUnaryOperator a0) {
            return source.map(a0);
        }

        public IntStream mapToInt(DoubleToIntFunction a0) {
            return source.mapToInt(a0);
        }

        public LongStream mapToLong(DoubleToLongFunction a0) {
            return source.mapToLong(a0);
        }

        public <U> Stream<U> mapToObj(DoubleFunction<? extends U> a0) {
            return source.mapToObj(a0);
        }

        public OptionalDouble max() {
            return source.max();
        }

        public OptionalDouble min() {
            return source.min();
        }

        public boolean noneMatch(DoublePredicate a0) {
            return source.noneMatch(a0);
        }

        public DoubleStream onClose(Runnable a0) {
            return source.onClose(a0);
        }

        public DoubleStream parallel() {
            return source.parallel();
        }

        public DoubleStream peek(DoubleConsumer a0) {
            return source.peek(a0);
        }

        public OptionalDouble reduce(DoubleBinaryOperator a0) {
            return source.reduce(a0);
        }

        public double reduce(double a0, DoubleBinaryOperator a1) {
            return source.reduce(a0, a1);
        }

        public DoubleStream sequential() {
            return source.sequential();
        }

        public DoubleStream skip(long a0) {
            return source.skip(a0);
        }

        public DoubleStream sorted() {
            return source.sorted();
        }

        public Spliterator.OfDouble spliterator() {
            log("  source.spliterator");
            return source.spliterator();
        }

        public double sum() {
            return source.sum();
        }

        public DoubleSummaryStatistics summaryStatistics() {
            return source.summaryStatistics();
        }

        public double[] toArray() {
            return source.toArray();
        }

        public DoubleStream unordered() {
            return source.unordered();
        }
    }

    static final int SOURCE = Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SIZED
            | Spliterator.SUBSIZED | Spliterator.NONNULL;

    /** Off while a concat is built, which asks a user half for different things here. */
    static boolean logs = true;

    static void log(String line) {
        if (logs) {
            System.out.println(line);
        }
    }

    static <S> S quietly(Supplier<S> build) {
        logs = false;
        S built = build.get();
        logs = true;
        return built;
    }

    static void run(String label, Runnable body) {
        System.out.println("== " + label);
        try {
            body.run();
        } catch (RuntimeException e) {
            System.out.println("  threw " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static boolean below(long x) {
        System.out.println("    test " + x);
        return x < 3;
    }

    /** A source that logs how it is read. */
    static Stream<Integer> logging(Integer... values) {
        Iterator<Integer> inner = Arrays.asList(values).iterator();
        return StreamSupport.stream(new Spliterators.AbstractSpliterator<Integer>(values.length, SOURCE) {
            @Override
            public boolean tryAdvance(Consumer<? super Integer> action) {
                System.out.println("    read");
                if (!inner.hasNext()) {
                    return false;
                }
                action.accept(inner.next());
                return true;
            }
        }, false);
    }

    static Refs<Integer> refs(Integer... values) {
        return new Refs<>(logging(values));
    }

    static void objects(String op, BiFunction<Stream<Integer>, Predicate<Integer>, Stream<Integer>> apply) {
        run(op + " pipeline", () -> {
            Stream<Integer> out = apply.apply(refs(1, 2, 3, 1), x -> below(x));
            System.out.println("  built parallel=" + out.isParallel());
            System.out.println("  " + out.peek(x -> System.out.println("    peek " + x)).toList());
        });
        // A sized source: counting the result has to read it.
        run(op + " count", () -> System.out.println("  " + apply.apply(refs(1, 2, 3, 1), x -> below(x)).count()));
        run(op + " past the end", () -> {
            Spliterator<Integer> s = apply.apply(refs(1, 5, 1), x -> below(x)).spliterator();
            for (int i = 0; i < 3; i++) {
                System.out.println("  " + s.tryAdvance(x -> System.out.println("    got " + x)));
            }
        });
        run(op + " forEachRemaining", () -> apply.apply(refs(1, 5, 1), x -> below(x)).spliterator()
                .forEachRemaining(x -> System.out.println("    got " + x)));
        run(op + " parallel", () -> {
            Stream<Integer> out = apply.apply(new Refs<>(Stream.of(1, 2, 3, 1).parallel()), x -> x < 3);
            System.out.println("  parallel=" + out.isParallel() + " " + out.toList());
        });
        run(op + " close", () -> {
            Stream<Integer> source = new Refs<>(Stream.of(1).onClose(() -> System.out.println("    source closed")));
            Stream<Integer> out = apply.apply(source, x -> true).onClose(() -> System.out.println("    result closed"));
            out.close();
            out.close();
        });
        run(op + " source reused", () -> {
            Stream<Integer> real = Stream.of(1);
            apply.apply(new Refs<>(real), x -> true);
            real.count();
        });
        run(op + " null", () -> apply.apply(refs(1), null));
        run(op + " consumed", () -> {
            Stream<Integer> real = Stream.of(1);
            real.count();
            apply.apply(new Refs<>(real), x -> true);
        });
    }

    static void gathered() {
        Gatherer<Integer, ?, Integer> below = Gatherer.ofSequential((v, e, d) -> below(e) && d.push(e));
        run("gather pipeline", () -> {
            Stream<Integer> out = refs(1, 2, 3, 1).gather(below);
            System.out.println("  built parallel=" + out.isParallel());
            System.out.println("  " + out.peek(x -> System.out.println("    peek " + x)).toList());
        });
        run("gather count", () -> System.out.println("  " + refs(1, 2, 3, 1).gather(below).count()));
        run("gather parallel", () -> {
            Stream<Integer> out = new Refs<>(Stream.of(1, 2, 3, 1).parallel()).gather(below);
            System.out.println("  parallel=" + out.isParallel() + " " + out.toList());
        });
        run("gather close", () -> {
            Stream<Integer> source = new Refs<>(Stream.of(1).onClose(() -> System.out.println("    source closed")));
            Stream<Integer> out = source.gather(below).onClose(() -> System.out.println("    result closed"));
            out.close();
            out.close();
        });
        run("gather source reused", () -> {
            Stream<Integer> real = Stream.of(1);
            new Refs<>(real).gather(below);
            real.count();
        });
        // The source is read for its spliterator before the gatherer is looked at. The JVM words a
        // dereferenced null in its own way.
        run("gather null", () -> {
            try {
                refs(1).gather(null);
            } catch (NullPointerException e) {
                System.out.println("  threw " + e.getClass().getName());
            }
        });
        run("gather consumed", () -> {
            Stream<Integer> real = Stream.of(1);
            real.count();
            new Refs<>(real).gather(below);
        });
    }

    static void ints(String op, BiFunction<IntStream, IntPredicate, IntStream> apply) {
        run(op + " int", () -> {
            IntStream out = apply.apply(new Ints(IntStream.of(1, 2, 3, 1)), x -> below((long) x));
            System.out.println("  built parallel=" + out.isParallel());
            System.out.println("  " + Arrays.toString(out.toArray()));
        });
        run(op + " int count", () -> System.out.println("  " + apply.apply(new Ints(Arrays.stream(new int[] {1, 5, 1})), x -> x < 3).count()));
        run(op + " int past the end", () -> {
            Spliterator.OfInt s = apply.apply(new Ints(IntStream.of(1, 5, 1)), x -> below((long) x)).spliterator();
            for (int i = 0; i < 4; i++) {
                System.out.println("  " + s.tryAdvance((int x) -> System.out.println("    got " + x)));
            }
        });
        run(op + " int close", () -> {
            IntStream source = new Ints(IntStream.of(1).onClose(() -> System.out.println("    source closed")));
            apply.apply(source, x -> true).close();
        });
        run(op + " int null", () -> apply.apply(new Ints(IntStream.of(1)), null));
    }

    static void longs(String op, BiFunction<LongStream, LongPredicate, LongStream> apply) {
        run(op + " long", () -> {
            LongStream out = apply.apply(new Longs(LongStream.of(1L, 2L, 3L, 1L)), x -> below((long) x));
            System.out.println("  built parallel=" + out.isParallel());
            System.out.println("  " + Arrays.toString(out.toArray()));
        });
        run(op + " long count", () -> System.out.println("  " + apply.apply(new Longs(Arrays.stream(new long[] {1L, 5L, 1L})), x -> x < 3).count()));
        run(op + " long past the end", () -> {
            Spliterator.OfLong s = apply.apply(new Longs(LongStream.of(1L, 5L, 1L)), x -> below((long) x)).spliterator();
            for (int i = 0; i < 4; i++) {
                System.out.println("  " + s.tryAdvance((long x) -> System.out.println("    got " + x)));
            }
        });
        run(op + " long close", () -> {
            LongStream source = new Longs(LongStream.of(1L).onClose(() -> System.out.println("    source closed")));
            apply.apply(source, x -> true).close();
        });
        run(op + " long null", () -> apply.apply(new Longs(LongStream.of(1L)), null));
    }

    static void doubles(String op, BiFunction<DoubleStream, DoublePredicate, DoubleStream> apply) {
        run(op + " double", () -> {
            DoubleStream out = apply.apply(new Doubles(DoubleStream.of(1.0, 2.0, 3.0, 1.0)), x -> below((long) x));
            System.out.println("  built parallel=" + out.isParallel());
            System.out.println("  " + Arrays.toString(out.toArray()));
        });
        run(op + " double count", () -> System.out.println("  " + apply.apply(new Doubles(Arrays.stream(new double[] {1.0, 5.0, 1.0})), x -> x < 3).count()));
        run(op + " double past the end", () -> {
            Spliterator.OfDouble s = apply.apply(new Doubles(DoubleStream.of(1.0, 5.0, 1.0)), x -> below((long) x)).spliterator();
            for (int i = 0; i < 4; i++) {
                System.out.println("  " + s.tryAdvance((double x) -> System.out.println("    got " + x)));
            }
        });
        run(op + " double close", () -> {
            DoubleStream source = new Doubles(DoubleStream.of(1.0).onClose(() -> System.out.println("    source closed")));
            apply.apply(source, x -> true).close();
        });
        run(op + " double null", () -> apply.apply(new Doubles(DoubleStream.of(1.0)), null));
    }

    /** Every element of the first half comes before anything reads the second. */
    static <S extends BaseStream<?, ?>> void concatPulled(String label, Supplier<S> build) {
        run(label + " iterator", () -> {
            try {
                quietly(build).iterator().forEachRemaining(x -> System.out.println("    got " + x));
            } catch (Error e) {
                System.out.println("  threw " + e.getMessage());
            }
        });
        run(label + " tryAdvance", () -> {
            try {
                Spliterator<?> s = quietly(build).spliterator();
                while (s.tryAdvance(x -> System.out.println("    got " + x))) {
                }
            } catch (Error e) {
                System.out.println("  threw " + e.getMessage());
            }
        });
    }

    static void concats() {
        Supplier<Object> fail = () -> {
            throw new Error("read second");
        };
        Supplier<Stream<Integer>> sorted = () -> new Refs<>(Stream.of(2, 1).sorted());
        Supplier<Stream<Integer>> bomb = () -> new Refs<>(Stream.generate(() -> (Integer) fail.get()));
        concatPulled("concat user first", () -> Stream.concat(sorted.get(), Stream.generate(() -> (Integer) fail.get())));
        concatPulled("concat user second", () -> Stream.concat(Stream.of(2, 1).sorted(), bomb.get()));
        concatPulled("concat user halves", () -> Stream.concat(sorted.get(), bomb.get()));
        concatPulled("concat user empty", () -> Stream.concat(new Refs<>(Stream.empty()),
                Stream.concat(sorted.get(), Stream.concat(new Refs<>(Stream.empty()), bomb.get()))));
        concatPulled("concat user limit", () -> Stream.concat(sorted.get(), bomb.get()).limit(2));
        concatPulled("concat int user", () -> IntStream.concat(new Ints(IntStream.of(2, 1).sorted()),
                new Ints(IntStream.generate(() -> (int) fail.get()))));
        concatPulled("concat long user", () -> LongStream.concat(new Longs(LongStream.of(2, 1).sorted()),
                new Longs(LongStream.generate(() -> (long) fail.get()))));
        concatPulled("concat double user", () -> DoubleStream.concat(new Doubles(DoubleStream.of(2, 1).sorted()),
                new Doubles(DoubleStream.generate(() -> (double) fail.get()))));
    }

    public static void main(String[] args) {
        concats();
        objects("takeWhile", Stream::takeWhile);
        objects("dropWhile", Stream::dropWhile);
        gathered();
        ints("takeWhile", IntStream::takeWhile);
        ints("dropWhile", IntStream::dropWhile);
        longs("takeWhile", LongStream::takeWhile);
        longs("dropWhile", LongStream::dropWhile);
        doubles("takeWhile", DoubleStream::takeWhile);
        doubles("dropWhile", DoubleStream::dropWhile);
    }
}
