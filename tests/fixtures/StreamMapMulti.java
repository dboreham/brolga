import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * mapMulti passes on everything one call of the mapper gives, also after the end has enough, and
 * each stage and terminal deals with what still arrives. A line is a case, what it gave, and the
 * calls in order: s the source's peek, m the mapper, /m the mapper returning.
 *
 * <p>Left out, as they differ with flatMap too: forEachRemaining of an iterator or spliterator
 * calls the stages for all of one element before the action, concat does not read a half one
 * element at a time, and an iterator runs a gatherer's finisher as soon as the source ends. An
 * iterator used after it has thrown is left out as well.
 */
public class StreamMapMulti {
    static final StringBuilder log = new StringBuilder();

    static void say(String s) {
        log.append(s).append(' ');
    }

    static void run(String name, Supplier<Object> body) {
        Object result;
        try {
            result = body.get();
        } catch (Throwable t) {
            result = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : "(" + t.getMessage() + ")");
        }
        System.out.println(name + ": " + result + " | " + log);
        log.setLength(0);
    }

    /** 1, 2 -> 10 11 12, 20 21 22 */
    static Stream<Integer> multi() {
        return multi(Stream.of(1, 2));
    }

    static Stream<Integer> multi(Stream<Integer> s) {
        return s.peek(x -> say("s" + x)).<Integer>mapMulti((x, d) -> {
            say("m" + x);
            for (int i = 0; i < 3; i++) {
                d.accept(x * 10 + i);
            }
            say("/m");
        });
    }

    static IntStream ints() {
        return IntStream.of(1, 2).mapMulti((x, d) -> {
            say("m" + x);
            for (int i = 0; i < 3; i++) {
                d.accept(x * 10 + i);
            }
            say("/m");
        });
    }

    static LongStream longs() {
        return LongStream.of(1, 2).mapMulti((x, d) -> {
            say("m" + x);
            for (int i = 0; i < 3; i++) {
                d.accept(x * 10 + i);
            }
            say("/m");
        });
    }

    static DoubleStream doubles() {
        return DoubleStream.of(1, 2).mapMulti((x, d) -> {
            say("m" + (int) x);
            for (int i = 0; i < 3; i++) {
                d.accept(x * 10 + i);
            }
            say("/m");
        });
    }

    static Stream<Integer> peek(Stream<Integer> s, String tag) {
        return s.peek(x -> say(tag + x));
    }

    static <T> Predicate<T> test(String tag, Predicate<T> p) {
        return x -> {
            say(tag + x);
            return p.test(x);
        };
    }

    static IntPredicate intTest(String tag, IntPredicate p) {
        return x -> {
            say(tag + x);
            return p.test(x);
        };
    }

    static LongPredicate longTest(String tag, LongPredicate p) {
        return x -> {
            say(tag + x);
            return p.test(x);
        };
    }

    static DoublePredicate doubleTest(String tag, DoublePredicate p) {
        return x -> {
            say(tag + (int) x);
            return p.test(x);
        };
    }

    static Gatherer<Integer, ?, Integer> gatherer(boolean greedy, int stopAfter, boolean pushes) {
        Gatherer.Integrator<int[], Integer, Integer> in = (state, x, d) -> {
            say("g" + x + (d.isRejecting() ? "R" : ""));
            boolean more = !pushes || d.push(x);
            say(more ? "+" : "-");
            return ++state[0] != stopAfter;
        };
        return Gatherer.ofSequential(() -> new int[1],
                greedy ? Gatherer.Integrator.ofGreedy((state, x, d) -> in.integrate(state, x, d)) : in,
                (state, d) -> {
                    say("fin" + (d.isRejecting() ? "R" : ""));
                    d.push(99);
                });
    }

    static void terminals() {
        run("findFirst", () -> peek(multi(), "p").findFirst());
        run("findAny", () -> peek(multi(), "p").findAny());
        run("anyMatch", () -> multi().anyMatch(test("t", x -> x == 10)));
        run("anyMatch later", () -> multi().anyMatch(test("t", x -> x == 11)));
        run("allMatch", () -> multi().allMatch(test("t", x -> x != 10)));
        run("noneMatch", () -> multi().noneMatch(test("t", x -> x == 11)));
        run("forEach", () -> { multi().forEach(x -> say("e" + x)); return ""; });
        run("count", () -> peek(multi(), "p").count());
        run("toList", () -> peek(multi(), "p").toList());
        run("toArray", () -> Arrays.toString(multi().toArray()));
        run("reduce", () -> multi().reduce((a, b) -> a + b));
        run("iterator one", () -> {
            Iterator<Integer> it = peek(multi(), "p").iterator();
            say("made");
            say("has" + it.hasNext());
            return it.next();
        });
        run("iterator all", () -> {
            Iterator<Integer> it = peek(multi(), "p").iterator();
            while (it.hasNext()) {
                say("got" + it.next());
            }
            return "";
        });
        run("spliterator one", () -> {
            Spliterator<Integer> sp = peek(multi(), "p").spliterator();
            say("made");
            return sp.tryAdvance(x -> say("got" + x));
        });
    }

    static void stages() {
        for (int n = 0; n <= 4; n++) {
            int max = n;
            run("limit " + n, () -> peek(peek(multi(), "p").limit(max), "q").toList());
        }
        run("takeWhile", () -> peek(multi().takeWhile(test("t", x -> x != 11)), "q").toList());
        run("takeWhile first", () -> peek(multi().takeWhile(test("t", x -> x != 10)), "q").toList());
        run("takeWhile findFirst", () -> peek(multi().takeWhile(test("t", x -> x < 100)), "q").findFirst());
        run("takeWhile anyMatch", () -> multi().takeWhile(test("t", x -> x != 12)).anyMatch(test("u", x -> x == 10)));
        run("takeWhile limit", () -> peek(multi().takeWhile(test("t", x -> x != 12)).limit(1), "q").toList());
        run("limit takeWhile", () -> peek(multi().limit(1).takeWhile(test("t", x -> x != 12)), "q").toList());
        run("takeWhile iterator", () -> {
            Iterator<Integer> it = multi().takeWhile(test("t", x -> x != 11)).iterator();
            while (it.hasNext()) {
                say("got" + it.next());
            }
            return "";
        });
        // Each stage passes on what arrives after findFirst has its element.
        run("through the stages", () -> peek(multi()
                .filter(test("f", x -> x > 0))
                .map(x -> { say("a" + x); return x; })
                .peek(x -> say("p" + x))
                .distinct()
                .skip(1)
                .dropWhile(test("d", x -> x < 11))
                .limit(10), "q").findFirst());
        run("sorted after", () -> peek(peek(multi(), "p").sorted(), "q").findFirst());
        run("sorted before", () -> peek(multi(Stream.of(2, 1).sorted()), "q").findFirst());
        run("sorted before limit", () -> peek(multi(Stream.of(2, 1).sorted()).limit(1), "q").toList());
        run("sorted before limit0", () -> peek(multi(Stream.of(2, 1).sorted()).limit(0), "q").toList());
        run("sorted after limit0", () -> peek(multi().sorted().limit(0), "q").toList());
        run("distinct of a sorted set", () -> peek(new TreeSet<>(List.of(1, 2)).stream()
                .<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(x); }).distinct(), "q").findFirst());
        run("close", () -> {
            try (Stream<Integer> s = multi(Stream.of(1, 2).onClose(() -> say("c1"))).onClose(() -> say("c2"))) {
                return s.findFirst();
            }
        });
    }

    static void primitives() {
        // The boxed and converted stages of each type, after findFirst has its value.
        run("int stages", () -> ints().filter(intTest("f", x -> x > 0)).map(x -> x).peek(x -> say("p" + x))
                .distinct().skip(1).dropWhile(intTest("d", x -> x < 11)).limit(10).boxed()
                .peek(x -> say("q" + x)).findFirst());
        run("long stages", () -> longs().filter(longTest("f", x -> x > 0)).map(x -> x).peek(x -> say("p" + x))
                .distinct().skip(1).dropWhile(longTest("d", x -> x < 11)).limit(10).boxed()
                .peek(x -> say("q" + x)).findFirst());
        run("double stages", () -> doubles().filter(doubleTest("f", x -> x > 0)).map(x -> x).peek(x -> say("p" + x))
                .distinct().skip(1).dropWhile(doubleTest("d", x -> x < 11)).limit(10).boxed()
                .peek(x -> say("q" + x)).findFirst());
        run("int findFirst", () -> ints().peek(x -> say("p" + x)).findFirst());
        run("long findFirst", () -> longs().peek(x -> say("p" + x)).findFirst());
        run("double findFirst", () -> doubles().peek(x -> say("p" + x)).findFirst());
        run("int anyMatch", () -> ints().anyMatch(intTest("t", x -> true)));
        run("long anyMatch", () -> longs().anyMatch(longTest("t", x -> true)));
        run("double anyMatch", () -> doubles().anyMatch(doubleTest("t", x -> true)));
        run("int takeWhile", () -> ints().takeWhile(intTest("t", x -> x != 11)).boxed().toList());
        run("long takeWhile", () -> longs().takeWhile(longTest("t", x -> x != 11)).boxed().toList());
        run("double takeWhile", () -> doubles().takeWhile(doubleTest("t", x -> x != 11)).boxed().toList());
        run("int limit", () -> ints().peek(x -> say("p" + x)).limit(1).peek(x -> say("q" + x)).sum());
        run("long limit", () -> longs().peek(x -> say("p" + x)).limit(1).peek(x -> say("q" + x)).sum());
        run("double limit", () -> doubles().peek(x -> say("p" + x)).limit(1).peek(x -> say("q" + x)).sum());
        run("int iterator", () -> ints().peek(x -> say("p" + x)).iterator().next());
        run("long iterator", () -> longs().peek(x -> say("p" + x)).iterator().next());
        run("double iterator", () -> doubles().peek(x -> say("p" + x)).iterator().next());
        run("int twice", () -> ints().mapMulti((x, d) -> { say("n" + x); d.accept(x); d.accept(-x); })
                .peek(x -> say("p" + x)).findFirst());
        run("long twice", () -> longs().mapMulti((x, d) -> { say("n" + x); d.accept(x); d.accept(-x); })
                .peek(x -> say("p" + x)).findFirst());
        run("double twice", () -> doubles().mapMulti((x, d) -> { say("n" + x); d.accept(x); d.accept(-x); })
                .peek(x -> say("p" + x)).findFirst());

        run("toInt", () -> Stream.of(1, 2).mapMultiToInt((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); })
                .peek(x -> say("p" + x)).findFirst());
        run("toLong", () -> Stream.of(1, 2).mapMultiToLong((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); })
                .peek(x -> say("p" + x)).findFirst());
        run("toDouble", () -> Stream.of(1, 2).mapMultiToDouble((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); })
                .peek(x -> say("p" + x)).findFirst());

        run("obj to int", () -> multi().mapToInt(x -> { say("a" + x); return x; }).findFirst());
        run("obj to long", () -> multi().mapToLong(x -> { say("a" + x); return x; }).findFirst());
        run("obj to double", () -> multi().mapToDouble(x -> { say("a" + x); return x; }).findFirst());
        run("int to obj", () -> ints().mapToObj(x -> { say("a" + x); return x; }).findFirst());
        run("int to long", () -> ints().mapToLong(x -> { say("a" + x); return x; }).findFirst());
        run("int to double", () -> ints().mapToDouble(x -> { say("a" + x); return x; }).findFirst());
        run("int as long", () -> ints().asLongStream().peek(x -> say("p" + x)).findFirst());
        run("int as double", () -> ints().asDoubleStream().peek(x -> say("p" + x)).findFirst());
        run("long to obj", () -> longs().mapToObj(x -> { say("a" + x); return x; }).findFirst());
        run("long to int", () -> longs().mapToInt(x -> { say("a" + x); return (int) x; }).findFirst());
        run("long to double", () -> longs().mapToDouble(x -> { say("a" + x); return x; }).findFirst());
        run("long as double", () -> longs().asDoubleStream().peek(x -> say("p" + x)).findFirst());
        run("double to obj", () -> doubles().mapToObj(x -> { say("a" + x); return x; }).findFirst());
        run("double to int", () -> doubles().mapToInt(x -> { say("a" + x); return (int) x; }).findFirst());
        run("double to long", () -> doubles().mapToLong(x -> { say("a" + x); return (long) x; }).findFirst());
    }

    /** Behind flatMap, what arrives late gets a stream made and one element read, which goes nowhere. */
    static void nested() {
        run("flatMap after", () -> peek(multi().flatMap(x -> {
            say("fm" + x);
            return peek(Stream.of(x, -x), "i").onClose(() -> say("c" + x));
        }), "q").findFirst());
        run("flatMap after endless", () -> multi().flatMap(x -> peek(Stream.iterate(x, y -> y + 1), "i")).limit(2).toList());
        run("flatMap after null", () -> multi().flatMap(x -> { say("fm" + x); return x == 10 ? Stream.of(x) : null; }).findFirst());
        run("flatMap after throws", () -> multi().flatMap(x -> {
            if (x == 11) {
                throw new IllegalStateException("late");
            }
            return Stream.of(x);
        }).findFirst());
        run("flatMap after sorted inner", () -> multi().flatMap(x -> peek(peek(Stream.of(x + 1, x), "i").sorted(), "j"))
                .findFirst());
        run("flatMap after mapMulti inner", () -> peek(multi().flatMap(x -> multi(Stream.of(x))), "q").findFirst());
        run("flatMapToInt after", () -> multi().flatMapToInt(x -> IntStream.of(x, -x).peek(y -> say("i" + y))).findFirst());
        run("flatMapToLong after", () -> multi().flatMapToLong(x -> LongStream.of(x, -x).peek(y -> say("i" + y))).findFirst());
        run("flatMapToDouble after", () -> multi().flatMapToDouble(x -> DoubleStream.of(x, -x).peek(y -> say("i" + y))).findFirst());
        run("int flatMap after", () -> ints().flatMap(x -> IntStream.of(x, -x).peek(y -> say("i" + y)))
                .peek(x -> say("q" + x)).findFirst());
        run("long flatMap after", () -> longs().flatMap(x -> LongStream.of(x, -x).peek(y -> say("i" + y)))
                .peek(x -> say("q" + x)).findFirst());
        run("double flatMap after", () -> doubles().flatMap(x -> DoubleStream.of(x, -x).peek(y -> say("i" + y)))
                .peek(x -> say("q" + x)).findFirst());
        run("mapMulti twice", () -> peek(multi().<Integer>mapMulti((x, d) -> {
            say("n" + x);
            d.accept(x);
            d.accept(-x);
        }).limit(3), "q").toList());
        run("inside flatMap", () -> peek(Stream.of(1, 2).flatMap(x -> multi(Stream.of(x, x + 2))), "q").findFirst());
        run("inside flatMap takeWhile", () -> Stream.of(1, 2).flatMap(x -> multi(Stream.of(x, x + 2)))
                .takeWhile(test("t", x -> x != 11)).toList());
        run("inside flatMap iterator", () -> Stream.of(1, 2).flatMap(x -> multi(Stream.of(x, x + 2))).iterator().next());
        run("inside a flatMap that has stopped", () -> multi().flatMap(x -> multi(Stream.of(x))).findFirst());
        run("concat then", () -> multi(Stream.concat(Stream.of(1), Stream.of(2))).findFirst());
        run("concat forEach", () -> { Stream.concat(multi(), Stream.of(7)).forEach(x -> say("e" + x)); return ""; });
    }

    static void gathers() {
        for (boolean greedy : new boolean[] {false, true}) {
            String g = greedy ? "greedy " : "";
            run(g + "gather stops at 1", () -> peek(multi().gather(gatherer(greedy, 1, true)), "q").toList());
            run(g + "gather findFirst", () -> peek(multi().gather(gatherer(greedy, -1, true)), "q").findFirst());
            run(g + "gather silent", () -> multi().gather(gatherer(greedy, 2, false)).toList());
            run(g + "gather takeWhile", () -> multi().gather(gatherer(greedy, -1, true)).takeWhile(test("t", x -> x != 11)).toList());
        }
        run("gather before", () -> peek(multi(Stream.of(1, 2).gather(gatherer(false, -1, true))), "q").findFirst());
        run("two gathers", () -> multi().gather(gatherer(false, 2, true)).gather(gatherer(false, 1, true)).toList());
        run("windowFixed", () -> peek(multi(), "p").gather(Gatherers.windowFixed(2)).findFirst());
        run("scan", () -> peek(multi(), "p").gather(Gatherers.scan(() -> 0, Integer::sum)).findFirst());
    }

    static Consumer<Integer> kept;

    static void throwing() {
        run("mapper throws after one", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> {
            d.accept(x);
            throw new IllegalStateException("boom");
        }).peek(x -> say("p" + x)).toList());
        run("mapper throws after enough", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> {
            d.accept(x);
            d.accept(x);
            throw new IllegalStateException("boom");
        }).peek(x -> say("p" + x)).findFirst());
        run("stage throws", () -> multi().peek(x -> {
            if (x == 11) {
                throw new UnsupportedOperationException("stage");
            }
            say("p" + x);
        }).toList());
        run("stage throws, mapper catches", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> {
            for (int i = 0; i < 3; i++) {
                try {
                    d.accept(x * 10 + i);
                } catch (RuntimeException e) {
                    say("caught");
                }
            }
        }).peek(x -> {
            if (x == 11) {
                throw new UnsupportedOperationException("stage");
            }
        }).toList());
        run("stage throws after enough", () -> multi().peek(x -> {
            if (x == 11) {
                throw new UnsupportedOperationException("stage");
            }
        }).findFirst());
    }

    static void consumers() {
        List<Integer> seen = new ArrayList<>();
        run("kept after forEach", () -> {
            Stream.of(1).<Integer>mapMulti((x, d) -> { kept = d; d.accept(x); }).forEach(seen::add);
            kept.accept(2);
            return seen;
        });
        run("kept after toList", () -> {
            List<Integer> l = Stream.of(1).<Integer>mapMulti((x, d) -> { kept = d; d.accept(x); }).toList();
            kept.accept(2);
            return l;
        });
        run("kept after findFirst", () -> {
            Optional<Integer> o = Stream.of(1).<Integer>mapMulti((x, d) -> { kept = d; d.accept(x); })
                    .peek(x -> say("p" + x)).findFirst();
            kept.accept(2);
            return o;
        });
    }

    static void nulls() {
        run("null mapper", () -> Stream.of(1).mapMulti(null));
        run("null mapper toInt", () -> Stream.of(1).mapMultiToInt(null));
        run("null mapper toLong", () -> Stream.of(1).mapMultiToLong(null));
        run("null mapper toDouble", () -> Stream.of(1).mapMultiToDouble(null));
        run("null mapper int", () -> IntStream.of(1).mapMulti(null));
        run("null mapper long", () -> LongStream.of(1).mapMulti(null));
        run("null mapper double", () -> DoubleStream.of(1).mapMulti(null));
        run("usable after null mapper", () -> {
            Stream<Integer> s = Stream.of(1);
            try {
                s.mapMulti(null);
            } catch (NullPointerException e) {
                say("npe");
            }
            return s.toList();
        });
        run("null mapper used stream", () -> {
            Stream<Integer> s = Stream.of(1);
            s.toList();
            return s.mapMulti(null);
        });
        run("used twice", () -> {
            Stream<Integer> s = Stream.of(1);
            s.mapMultiToInt((x, d) -> {});
            return s.<Integer>mapMulti((x, d) -> {});
        });
        run("null passed", () -> Stream.of(1).<Integer>mapMulti((x, d) -> { d.accept(null); d.accept(x); }).toList());
        run("null findFirst", () -> Stream.of(1).<Integer>mapMulti((x, d) -> { d.accept(null); d.accept(x); })
                .peek(x -> say("p" + x)).findFirst());
        run("value then null findFirst", () -> Stream.of(1).<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(null); })
                .peek(x -> say("p" + x)).findFirst());
        run("nothing", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> say("m" + x)).findFirst());
        run("nothing endless limit0", () -> Stream.iterate(1, x -> x + 1).<Integer>mapMulti((x, d) -> say("m" + x)).limit(0).toList());
        run("nothing then some", () -> Stream.iterate(1, x -> x + 1).peek(x -> say("s" + x)).<Integer>mapMulti((x, d) -> {
            if (x > 3) {
                d.accept(x);
                d.accept(x);
            }
        }).limit(3).toList());
    }

    /** Many values from one call, and a source that changes under the mapper. */
    static void many() {
        run("many", () -> Stream.of(1).<Integer>mapMulti((x, d) -> {
            for (int i = 0; i < 100_000; i++) {
                d.accept(i);
            }
        }).filter(x -> x % 2 == 0).count());
        run("many int", () -> IntStream.of(1).mapMulti((x, d) -> {
            for (int i = 0; i < 100_000; i++) {
                d.accept(i);
            }
        }).asLongStream().sum());
        run("a list that changes", () -> {
            ArrayList<Integer> l = new ArrayList<>(List.of(1, 2, 3));
            return l.stream().<Integer>mapMulti((x, d) -> { l.add(x); d.accept(x); say("m" + x); d.accept(x); say("n" + x); })
                    .peek(x -> say("p" + x)).findFirst();
        });
    }

    static void shapes() {
        for (Spliterator<?> sp : List.of(
                multi().spliterator(),
                new HashSet<>(List.of(1, 2)).stream().<Integer>mapMulti((x, d) -> {}).spliterator(),
                IntStream.range(0, 2).mapMulti((x, d) -> {}).spliterator(),
                LongStream.range(0, 2).mapMulti((x, d) -> {}).spliterator(),
                DoubleStream.of(1, 2).mapMulti((x, d) -> {}).spliterator(),
                Stream.of(1, 2).mapMultiToInt((x, d) -> {}).spliterator(),
                Stream.of(1, 2).mapMultiToLong((x, d) -> {}).spliterator(),
                Stream.of(1, 2).mapMultiToDouble((x, d) -> {}).spliterator())) {
            System.out.println("shape: " + sp.characteristics() + " " + sp.estimateSize());
        }
        log.setLength(0);
    }

    public static void main(String[] args) {
        terminals();
        stages();
        primitives();
        nested();
        gathers();
        throwing();
        consumers();
        nulls();
        many();
        shapes();
    }
}
