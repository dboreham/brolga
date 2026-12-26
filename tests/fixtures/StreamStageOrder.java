import java.util.*;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.function.*;
import java.util.stream.*;

/** When the stages of a stream run, seen through the log every lambda writes. */
public class StreamStageOrder {
    static final StringBuilder log = new StringBuilder();

    static void say(Object s) {
        log.append(s).append(' ');
    }

    static void run(String name, Supplier<Object> body) {
        Object result;
        try {
            result = body.get();
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println(name + ": " + result + " | " + log);
        log.setLength(0);
    }

    // A natural sorted() after elements already in natural order

    static void order(String name, Supplier<Stream<Integer>> s) {
        run(name, () -> {
            s.get().peek(x -> say("a" + x)).sorted().forEach(x -> say("b" + x));
            return "";
        });
    }

    static void order(String name, IntStream s) {
        run(name, () -> {
            s.peek(x -> say("a" + x)).sorted().forEach(x -> say("b" + x));
            return "";
        });
    }

    static void order(String name, LongStream s) {
        run(name, () -> {
            s.peek(x -> say("a" + x)).sorted().forEach(x -> say("b" + x));
            return "";
        });
    }

    static void order(String name, DoubleStream s) {
        run(name, () -> {
            s.peek(x -> say("a" + x)).sorted().forEach(x -> say("b" + x));
            return "";
        });
    }

    static TreeSet<Integer> tree() {
        return new TreeSet<>(List.of(2, 1, 3));
    }

    static <T> Spliterator<T> split(List<T> list, int characteristics, Comparator<? super T> comparator) {
        Iterator<T> it = list.iterator();
        return new Spliterators.AbstractSpliterator<T>(list.size(), characteristics) {
            @Override
            public boolean tryAdvance(Consumer<? super T> action) {
                if (!it.hasNext()) {
                    return false;
                }
                action.accept(it.next());
                return true;
            }

            @Override
            public Comparator<? super T> getComparator() {
                return comparator;
            }
        };
    }

    static final class Key implements Comparable<Key> {
        final int k;

        Key(int k) {
            this.k = k;
        }

        @Override
        public int compareTo(Key o) {
            say("compare");
            return Integer.compare(k, o.k);
        }

        @Override
        public String toString() {
            return "k" + k;
        }
    }

    static void skips() {
        Supplier<Stream<Integer>> once = () -> Stream.of(3, 1, 2).sorted();
        order("list", () -> Stream.of(3, 1, 2));
        order("sorted", once);
        order("sorted(C)", () -> Stream.of(3, 1, 2).sorted(Comparator.reverseOrder()));
        order("sorted then sorted(C)", () -> once.get().sorted(Comparator.reverseOrder()));
        order("sorted(naturalOrder)", () -> Stream.of(3, 1, 2).sorted(Comparator.naturalOrder()));
        order("filter", () -> once.get().filter(x -> true));
        order("distinct", () -> once.get().distinct());
        order("limit", () -> once.get().limit(5));
        order("skip", () -> once.get().skip(1));
        order("peek", () -> once.get().peek(x -> {}));
        order("takeWhile", () -> once.get().takeWhile(x -> x < 3));
        order("dropWhile", () -> once.get().dropWhile(x -> x < 2));
        order("unordered", () -> once.get().unordered());
        order("parallel", () -> once.get().parallel().sequential().onClose(() -> {}));
        order("map", () -> once.get().map(x -> x));
        order("flatMap", () -> once.get().flatMap(x -> Stream.of(x)));
        order("mapMulti", () -> once.get().<Integer>mapMulti((x, d) -> d.accept(x)));
        order("gather", () -> once.get().gather(Gatherer.<Integer, Integer>of((v, x, d) -> d.push(x))));
        order("concat", () -> Stream.concat(once.get(), Stream.of()));
        order("mapToInt boxed", () -> once.get().mapToInt(x -> x).boxed());

        order("tree", () -> tree().stream());
        order("tree(C)", () -> {
            TreeSet<Integer> t = new TreeSet<>(Comparator.<Integer>naturalOrder());
            t.addAll(tree());
            return t.stream();
        });
        order("tree descending", () -> tree().descendingSet().stream());
        order("tree descending twice", () -> tree().descendingSet().descendingSet().stream());
        order("tree headSet", () -> tree().headSet(9).stream());
        order("treemap keys", () -> new TreeMap<>(Map.of(2, 0, 1, 0)).keySet().stream());
        order("treemap values", () -> new TreeMap<>(Map.of(2, 5, 1, 4)).values().stream());
        order("skip list", () -> new ConcurrentSkipListSet<>(tree()).stream());
        order("unmodifiable", () -> Collections.unmodifiableSet(tree()).stream());
        order("synchronized", () -> Collections.synchronizedSortedSet(tree()).stream());
        order("tree spliterator", () -> StreamSupport.stream(tree().spliterator(), false));
        order("stream spliterator", () -> StreamSupport.stream(tree().stream().spliterator(), false));
        order("unordered spliterator", () -> StreamSupport.stream(tree().stream().unordered().spliterator(), false));
        order("lying", () -> StreamSupport.stream(split(List.of(2, 1), Spliterator.SORTED, null), false));
        order("comparator", () -> StreamSupport.stream(split(List.of(2, 1), Spliterator.SORTED, Comparator.reverseOrder()), false));
        order("supplier declared", () -> StreamSupport.stream(() -> split(List.of(2, 1), 0, null), Spliterator.SORTED, false));
        order("supplier undeclared", () -> StreamSupport.stream(() -> split(List.of(2, 1), Spliterator.SORTED, null), 0, false));

        order("int range", IntStream.range(1, 4));
        order("int of", IntStream.of(3, 1, 2));
        order("int sorted", IntStream.of(3, 1, 2).sorted());
        order("int bits", BitSet.valueOf(new long[] {14}).stream());
        order("int filter", IntStream.range(1, 4).filter(x -> true).limit(9).skip(0).takeWhile(x -> true).dropWhile(x -> false).unordered());
        order("int distinct", IntStream.range(1, 4).distinct());
        order("int map", IntStream.range(1, 4).map(x -> x));
        order("int boxed", () -> IntStream.range(1, 4).boxed());
        order("int mapToObj", () -> IntStream.range(1, 4).mapToObj(x -> x));
        order("int asLong", IntStream.range(1, 4).asLongStream());
        order("int asDouble", IntStream.range(1, 4).asDoubleStream());
        order("int of tree", tree().stream().mapToInt(x -> x));
        order("long range", LongStream.range(1, 4).filter(x -> true).peek(x -> {}));
        order("long distinct", LongStream.range(1, 4).distinct());
        order("long sorted", LongStream.of(2, 1).sorted().limit(5));
        order("long asDouble", LongStream.range(1, 4).asDoubleStream());
        order("double sorted", DoubleStream.of(2, 1).sorted().skip(0));
        order("double distinct", DoubleStream.of(2, 1).sorted().distinct());

        run("boxed doubles", () -> {
            IntStream.range(1, 3).asDoubleStream().boxed().peek(x -> say("a" + x)).sorted().forEach(x -> say("b" + x));
            return "";
        });
        run("compareTo", () -> Stream.of(new Key(2), new Key(1)).sorted().peek(x -> say("a" + x)).sorted().toList());
        run("first of a tree", () -> tree().stream().peek(x -> say("a" + x)).sorted().findFirst());
        run("limit0 of a tree", () -> tree().stream().peek(x -> say("a" + x)).sorted().limit(0).toList());
        run("limit0 of two", () -> Stream.of(2, 1).peek(x -> say("a" + x)).sorted().peek(x -> say("m" + x)).sorted().limit(0).toList());
        run("sorted tree gather", () -> tree().stream().peek(x -> say("a" + x)).sorted().gather(logging("g")).toList());
    }

    // gather: when the finisher runs, and what it is told

    static Gatherer<Integer, ?, Integer> logging(String name) {
        return Gatherer.ofSequential(() -> {
            say(name + "init");
            return new int[1];
        }, (s, x, d) -> {
            say(name + x + d.isRejecting());
            d.push(x);
            return x < 3;
        }, (s, d) -> {
            say(name + "fin" + d.isRejecting());
            say(d.push(7));
            say(d.isRejecting());
        });
    }

    static Stream<Integer> numbers() {
        return Stream.of(1, 2, 3, 4).peek(x -> say("s" + x));
    }

    static void pull(String name, Supplier<Stream<Integer>> s) {
        run(name, () -> {
            Iterator<Integer> it = s.get().iterator();
            while (it.hasNext()) {
                say("got" + it.next());
            }
            return "";
        });
    }

    static void gathers() {
        pull("finisher after the last", () -> numbers().gather(logging("g")));
        pull("finisher after limit", () -> numbers().gather(logging("g")).limit(2));
        pull("finisher after sorted", () -> numbers().sorted().gather(logging("g")));
        pull("finisher in a second half", () -> Stream.concat(Stream.of(0), numbers().gather(logging("g"))).gather(logging("h")));
        pull("finisher after a sorted second half", () -> Stream.concat(Stream.of(0), Stream.of(1).sorted()).gather(logging("h")));
        run("one next", () -> numbers().gather(logging("g")).limit(1).iterator().next());
        run("limit0", () -> numbers().gather(logging("g")).limit(0).toList());
        run("limit0 both sides", () -> numbers().limit(0).gather(logging("g")).limit(0).toList());
        run("limit0 both sides, sorted", () -> numbers().limit(0).sorted().gather(logging("g")).limit(0).toList());
        run("limit0 both sides, two", () -> numbers().limit(0).gather(logging("g")).map(x -> x).gather(logging("h")).limit(0).toList());
        run("limit0 int", () -> IntStream.range(0, 3).limit(0).boxed().gather(logging("g")).limit(0).toList());
        run("limit0 long", () -> LongStream.range(0, 3).limit(0).boxed().map(Long::intValue).gather(logging("g")).limit(0).count());
        run("limit0 double", () -> DoubleStream.of(1).limit(0).boxed().map(Double::intValue).gather(logging("g")).limit(0).count());
        run("limit0 both sides, dropped", () -> numbers().limit(0).gather(logging("g")).filter(x -> false).limit(0).toList());
        run("limit0 both sides, composed", () -> numbers().limit(0).gather(logging("g")).gather(logging("h")).filter(x -> false)
                .limit(0).toList());
        run("limit0 one side, composed", () -> numbers().limit(0).gather(logging("g")).gather(logging("h")).toList());
        run("limit0 empty", () -> Stream.<Integer>empty().gather(logging("g")).limit(0).toList());
    }

    // forEachRemaining, one element giving several values

    static Stream<Integer> several() {
        return Stream.of(1, 2).<Integer>mapMulti((x, d) -> {
            say("m" + x);
            d.accept(x * 10);
            d.accept(x * 10 + 1);
            say("/m");
        }).peek(x -> say("p" + x));
    }

    static void remaining(String name, Supplier<Stream<Integer>> s) {
        run(name + " iterator", () -> {
            Iterator<Integer> it = s.get().iterator();
            it.forEachRemaining(x -> say("got" + x));
            return it.hasNext();
        });
        run(name + " spliterator", () -> {
            Spliterator<Integer> sp = s.get().spliterator();
            sp.forEachRemaining(x -> say("got" + x));
            return sp.tryAdvance(x -> say("more"));
        });
        run(name + " after next", () -> {
            Iterator<Integer> it = s.get().iterator();
            say("got" + it.next());
            say("then");
            it.forEachRemaining(x -> say("got" + x));
            return it.hasNext();
        });
        run(name + " after hasNext", () -> {
            Iterator<Integer> it = s.get().iterator();
            it.hasNext();
            say("then");
            it.forEachRemaining(x -> say("got" + x));
            return it.hasNext();
        });
        run(name + " after tryAdvance", () -> {
            Spliterator<Integer> sp = s.get().spliterator();
            sp.tryAdvance(x -> say("got" + x));
            say("then");
            sp.forEachRemaining(x -> say("got" + x));
            return "";
        });
    }

    static void remainings() {
        remaining("mapMulti", StreamStageOrder::several);
        remaining("flatMap", () -> Stream.of(1, 2).flatMap(x -> Stream.of(x * 10, x * 10 + 1).peek(y -> say("i" + y))));
        remaining("sorted", () -> Stream.of(2, 1).peek(x -> say("s" + x)).sorted().peek(x -> say("p" + x)));
        remaining("gather", () -> numbers().gather(logging("g")));
        remaining("limit", () -> several().limit(3));
        run("int", () -> {
            IntStream.of(1, 2).mapMulti((x, d) -> {
                d.accept(x);
                d.accept(x + 10);
                say("/m");
            }).iterator().forEachRemaining((int x) -> say("got" + x));
            IntStream.of(3).mapMulti((x, d) -> {
                d.accept(x);
                say("/m");
            }).spliterator().forEachRemaining((Integer x) -> say("got" + x));
            return "";
        });
        run("long", () -> {
            LongStream.of(1, 2).flatMap(x -> LongStream.of(x, x + 10).peek(y -> say("i" + y))).iterator()
                    .forEachRemaining((Long x) -> say("got" + x));
            LongStream.of(3).spliterator().forEachRemaining((long x) -> say("got" + x));
            return "";
        });
        run("double", () -> {
            DoubleStream.of(1, 2).mapMulti((x, d) -> {
                d.accept(x);
                d.accept(x + 10);
                say("/m");
            }).iterator().forEachRemaining((double x) -> say("got" + x));
            DoubleStream.of(3).spliterator().forEachRemaining((double x) -> say("got" + x));
            return "";
        });
        // A value the action has been given is no longer in a fresh iterator.
        run("asks", () -> {
            Iterator<Integer> it = Stream.of(1, 2, 3).iterator();
            it.forEachRemaining(x -> say("got" + x + " " + it.hasNext()));
            return it.hasNext();
        });
        run("asks int", () -> {
            PrimitiveIterator.OfInt it = IntStream.of(1, 2, 3).iterator();
            it.forEachRemaining((int x) -> say("got" + x + " " + it.hasNext()));
            return it.hasNext();
        });
        // A source that is read on demand goes on after the action threw.
        thrown("generate", () -> {
            int[] n = {0};
            return Stream.generate(() -> ++n[0]);
        });
        thrown("iterate", () -> Stream.iterate(1, x -> x + 1));
        thrown("iterator", () -> StreamSupport.stream(Spliterators.spliteratorUnknownSize(List.of(1, 2, 3, 4).iterator(), 0), false));
        thrown("concat", () -> Stream.concat(Stream.of(1, 2), Stream.of(3, 4)));
        // A barrier gives nothing twice.
        thrown("sorted", () -> Stream.of(2, 1, 3).sorted());
        thrown("sorted half", () -> Stream.concat(Stream.of(3, 2).sorted(), Stream.empty()));
    }

    /** forEachRemaining with an action that throws at 2, and what the iterator gives afterwards. */
    static void thrown(String name, Supplier<Stream<Integer>> s) {
        run("throws " + name, () -> {
            Iterator<Integer> it = s.get().iterator();
            try {
                it.forEachRemaining(x -> {
                    say("got" + x);
                    if (x == 2) {
                        throw new IllegalStateException();
                    }
                });
            } catch (IllegalStateException e) {
                say("!");
            }
            for (int i = 0; i < 3 && it.hasNext(); i++) {
                say("then" + it.next());
            }
            return "";
        });
    }

    public static void main(String[] args) {
        skips();
        gathers();
        remainings();
    }
}
