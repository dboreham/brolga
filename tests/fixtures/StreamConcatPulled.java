import java.util.*;
import java.util.function.Supplier;
import java.util.stream.*;

/**
 * A concat read through iterator or spliterator gives all of its first half before it reads the
 * second. Most second halves here throw when read, so reading one too early shows up as the error
 * standing before elements that should have come first.
 */
public class StreamConcatPulled {
    static <T> Stream<T> bomb() {
        return Stream.generate(() -> { throw new Error("read second"); });
    }

    static IntStream intBomb() {
        return IntStream.generate(() -> { throw new Error("read second"); });
    }

    static LongStream longBomb() {
        return LongStream.generate(() -> { throw new Error("read second"); });
    }

    static DoubleStream doubleBomb() {
        return DoubleStream.generate(() -> { throw new Error("read second"); });
    }

    static void section(String name, Runnable body) {
        System.out.print(name + ":");
        try {
            body.run();
            System.out.println(" end");
        } catch (Throwable t) {
            System.out.println(" " + t);
        }
    }

    static void got(Object x) {
        System.out.print(" " + x);
    }

    /** Reads a fresh stream in each of the three pulled ways. */
    static void pull(String name, Supplier<BaseStream<?, ?>> make) {
        section(name + ", iterator", () -> make.get().iterator().forEachRemaining(StreamConcatPulled::got));
        section(name + ", tryAdvance", () -> {
            Spliterator<?> s = make.get().spliterator();
            while (s.tryAdvance(StreamConcatPulled::got)) {
            }
        });
        section(name + ", tryAdvance then the rest", () -> {
            Spliterator<?> s = make.get().spliterator();
            s.tryAdvance(StreamConcatPulled::got);
            got("|");
            s.forEachRemaining(StreamConcatPulled::got);
        });
    }

    static Gatherer<Integer, ?, Integer> sum() {
        return Gatherers.fold(() -> 0, Integer::sum);
    }

    static Stream<Integer> folded() {
        return Stream.of(1, 2).gather(sum());
    }

    static Stream<Integer> sorted() {
        return Stream.of(2, 1).sorted();
    }

    static Stream<Integer> finisherThrows() {
        return Stream.<Integer>empty().gather(Gatherer.<Integer, Integer>ofSequential(
                (v, x, d) -> d.push(x),
                (v, d) -> { throw new Error("second finisher"); }));
    }

    static Stream<Integer> supplied() {
        return StreamSupport.stream(() -> List.of(8, 9).spliterator(), Spliterator.ORDERED, false);
    }

    static void references() {
        pull("fold", () -> Stream.concat(folded(), bomb()));
        pull("window", () -> Stream.concat(Stream.of(1).gather(Gatherers.windowFixed(2)), bomb()));
        pull("sorted", () -> Stream.concat(sorted(), bomb()));
        pull("inner limit", () -> Stream.concat(Stream.of(2, 1).limit(1), bomb()));
        pull("second never gives", () -> Stream.concat(folded(), Stream.iterate(0, y -> {
            if (y == 500) {
                throw new Error("guard");
            }
            return y + 1;
        }).filter(y -> false)));
        pull("second finisher", () -> Stream.concat(folded(), finisherThrows()));
        pull("both give at their end", () -> Stream.concat(sorted(), folded()));
        pull("second from a supplier", () -> Stream.concat(sorted(), supplied()));

        pull("empty first", () -> Stream.concat(Stream.<Integer>empty(), Stream.concat(sorted(), bomb())));
        pull("empty sorted first", () -> Stream.concat(Stream.<Integer>empty().sorted(), sorted()));
        pull("empty second", () -> Stream.concat(sorted(), Stream.empty()));
        pull("both empty", () -> Stream.concat(Stream.<Integer>empty(), Stream.empty()));
        pull("nested first", () -> Stream.concat(Stream.concat(sorted(), folded()), bomb()));
        pull("nested second", () -> Stream.concat(sorted(), Stream.concat(folded(), bomb())));
        pull("nested, empty inside", () -> Stream.concat(Stream.concat(folded(), Stream.empty()), finisherThrows()));
        pull("nested, empty outside", () -> Stream.concat(
                Stream.concat(Stream.concat(Stream.empty(), sorted()), Stream.empty()), bomb()));

        // A reader that stops among what the first half gave at its end.
        pull("limit 1", () -> Stream.concat(sorted(), bomb()).limit(1));
        pull("limit at the end of the first", () -> Stream.concat(sorted(), bomb()).limit(2));
        pull("takeWhile", () -> Stream.concat(sorted(), bomb()).takeWhile(x -> x < 2));
        pull("gather that stops", () -> Stream.concat(sorted(), bomb())
                .gather(Gatherer.<Integer, Integer>ofSequential((v, x, d) -> {
                    d.push(x);
                    return x < 2;
                })));
        pull("nested, limit", () -> Stream.concat(Stream.concat(folded(), bomb()), bomb()).limit(1));
        section("findFirst", () -> got(Stream.concat(sorted(), bomb()).findFirst()));
        section("forEach", () -> Stream.concat(sorted(), bomb()).forEach(StreamConcatPulled::got));

        section("close order", () -> {
            try (Stream<Integer> s = Stream.concat(
                    sorted().onClose(() -> got("first closed")), supplied().onClose(() -> got("second closed")))) {
                got(s.onClose(() -> got("concat closed")).iterator().next());
            }
        });
    }

    static void ints() {
        Supplier<IntStream> sorted = () -> IntStream.of(2, 1).sorted();
        Supplier<IntStream> folded = () -> folded().mapToInt(x -> x);
        pull("int sorted", () -> IntStream.concat(sorted.get(), intBomb()));
        pull("int fold", () -> IntStream.concat(folded.get(), intBomb()));
        pull("int inner limit", () -> IntStream.concat(IntStream.of(2, 1).limit(1), intBomb()));
        pull("int empty halves", () -> IntStream.concat(IntStream.empty(),
                IntStream.concat(IntStream.concat(sorted.get(), IntStream.empty()), intBomb())));
        pull("int nested", () -> IntStream.concat(IntStream.concat(sorted.get(), folded.get()), intBomb()));
        pull("int limit", () -> IntStream.concat(sorted.get(), intBomb()).limit(2));
        pull("int takeWhile", () -> IntStream.concat(sorted.get(), intBomb()).takeWhile(x -> x < 2));
        section("int close order", () -> {
            try (IntStream s = IntStream.concat(sorted.get().onClose(() -> got("first closed")),
                    intBomb().onClose(() -> got("second closed")))) {
                got(s.iterator().next());
            }
        });
    }

    static void longs() {
        Supplier<LongStream> sorted = () -> LongStream.of(2, 1).sorted();
        Supplier<LongStream> folded = () -> folded().mapToLong(x -> x);
        pull("long sorted", () -> LongStream.concat(sorted.get(), longBomb()));
        pull("long fold", () -> LongStream.concat(folded.get(), longBomb()));
        pull("long inner limit", () -> LongStream.concat(LongStream.of(2, 1).limit(1), longBomb()));
        pull("long empty halves", () -> LongStream.concat(LongStream.empty(),
                LongStream.concat(LongStream.concat(sorted.get(), LongStream.empty()), longBomb())));
        pull("long nested", () -> LongStream.concat(LongStream.concat(sorted.get(), folded.get()), longBomb()));
        pull("long limit", () -> LongStream.concat(sorted.get(), longBomb()).limit(2));
        pull("long takeWhile", () -> LongStream.concat(sorted.get(), longBomb()).takeWhile(x -> x < 2));
        section("long close order", () -> {
            try (LongStream s = LongStream.concat(sorted.get().onClose(() -> got("first closed")),
                    longBomb().onClose(() -> got("second closed")))) {
                got(s.iterator().next());
            }
        });
    }

    static void doubles() {
        Supplier<DoubleStream> sorted = () -> DoubleStream.of(2, 1).sorted();
        Supplier<DoubleStream> folded = () -> folded().mapToDouble(x -> x);
        pull("double sorted", () -> DoubleStream.concat(sorted.get(), doubleBomb()));
        pull("double fold", () -> DoubleStream.concat(folded.get(), doubleBomb()));
        pull("double inner limit", () -> DoubleStream.concat(DoubleStream.of(2, 1).limit(1), doubleBomb()));
        pull("double empty halves", () -> DoubleStream.concat(DoubleStream.empty(),
                DoubleStream.concat(DoubleStream.concat(sorted.get(), DoubleStream.empty()), doubleBomb())));
        pull("double nested", () -> DoubleStream.concat(
                DoubleStream.concat(sorted.get(), folded.get()), doubleBomb()));
        pull("double limit", () -> DoubleStream.concat(sorted.get(), doubleBomb()).limit(2));
        pull("double takeWhile", () -> DoubleStream.concat(sorted.get(), doubleBomb()).takeWhile(x -> x < 2));
        section("double close order", () -> {
            try (DoubleStream s = DoubleStream.concat(sorted.get().onClose(() -> got("first closed")),
                    doubleBomb().onClose(() -> got("second closed")))) {
                got(s.iterator().next());
            }
        });
    }

    public static void main(String[] args) {
        references();
        ints();
        longs();
        doubles();
    }
}
