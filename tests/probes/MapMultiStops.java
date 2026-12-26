import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * What mapMulti passes on, and what each stage and terminal does with it once it has enough. Every
 * line is a case, what it gave, and the calls in order: s the source's peek, m the mapper.
 */
public class MapMultiStops {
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
            say("/m" + x);
        });
    }

    static Stream<Integer> peek(Stream<Integer> s, String tag) {
        return s.peek(x -> say(tag + x));
    }

    static Predicate<Integer> test(String tag, Predicate<Integer> p) {
        return x -> {
            say(tag + x);
            return p.test(x);
        };
    }

    static Gatherer<Integer, ?, Integer> gatherer(boolean greedy, int stopAfter, boolean pushes) {
        Gatherer.Integrator<int[], Integer, Integer> in = (st, x, d) -> {
            say("g" + x + (d.isRejecting() ? "R" : ""));
            boolean more = !pushes || d.push(x);
            say(more ? "+" : "-");
            return ++st[0] != stopAfter;
        };
        return Gatherer.ofSequential(() -> new int[1],
                greedy ? Gatherer.Integrator.ofGreedy((st, x, d) -> in.integrate(st, x, d)) : in,
                (st, d) -> {
                    say("fin" + (d.isRejecting() ? "R" : ""));
                    d.push(99);
                });
    }

    static void terminals() {
        run("findFirst", () -> peek(multi(), "p").findFirst());
        run("findAny", () -> peek(multi(), "p").findAny());
        run("anyMatch first", () -> multi().anyMatch(test("t", x -> x == 10)));
        run("anyMatch later", () -> multi().anyMatch(test("t", x -> x == 11)));
        run("anyMatch only first", () -> multi().anyMatch(test("t", x -> x == 10 || x == 12)));
        run("allMatch", () -> multi().allMatch(test("t", x -> x != 10)));
        run("allMatch later true", () -> multi().allMatch(test("t", x -> x != 11)));
        run("noneMatch", () -> multi().noneMatch(test("t", x -> x == 10)));
        run("forEach", () -> { multi().forEach(x -> say("e" + x)); return ""; });
        run("forEachOrdered", () -> { multi().forEachOrdered(x -> say("e" + x)); return ""; });
        run("count", () -> peek(multi(), "p").count());
        run("toList", () -> peek(multi(), "p").toList());
        run("reduce", () -> multi().reduce((a, b) -> a + b));
        run("iterator one", () -> {
            Iterator<Integer> it = peek(multi(), "p").iterator();
            say("made");
            say("has" + it.hasNext());
            Object a = it.next();
            say("got" + a);
            return a;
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
            boolean b = sp.tryAdvance(x -> say("got" + x));
            return b;
        });
        run("spliterator all", () -> {
            Spliterator<Integer> sp = peek(multi(), "p").spliterator();
            sp.forEachRemaining(x -> say("got" + x));
            return "";
        });
    }

    static void stages() {
        run("limit0", () -> peek(peek(multi(), "p").limit(0), "q").toList());
        run("limit1", () -> peek(peek(multi(), "p").limit(1), "q").toList());
        run("limit2", () -> peek(peek(multi(), "p").limit(2), "q").toList());
        run("limit3", () -> peek(peek(multi(), "p").limit(3), "q").toList());
        run("limit4", () -> peek(peek(multi(), "p").limit(4), "q").toList());
        run("limit findFirst", () -> peek(multi().limit(5), "q").findFirst());
        run("takeWhile", () -> peek(multi().takeWhile(test("t", x -> x != 11)), "q").toList());
        run("takeWhile first", () -> peek(multi().takeWhile(test("t", x -> x != 10)), "q").toList());
        run("takeWhile findFirst", () -> peek(multi().takeWhile(test("t", x -> x < 100)), "q").findFirst());
        run("takeWhile anyMatch", () -> multi().takeWhile(test("t", x -> x != 12)).anyMatch(test("u", x -> x == 10)));
        run("takeWhile limit", () -> peek(multi().takeWhile(test("t", x -> x != 12)).limit(1), "q").toList());
        run("limit takeWhile", () -> peek(multi().limit(1).takeWhile(test("t", x -> x != 12)), "q").toList());
        run("takeWhile takeWhile", () -> multi().takeWhile(test("t", x -> x != 11)).takeWhile(test("u", x -> x != 10)).toList());
        run("takeWhile iterator", () -> {
            Iterator<Integer> it = multi().takeWhile(test("t", x -> x != 11)).iterator();
            while (it.hasNext()) {
                say("got" + it.next());
            }
            return "";
        });
        run("filter findFirst", () -> multi().filter(test("t", x -> x > 10)).findFirst());
        run("map findFirst", () -> multi().map(x -> { say("f" + x); return -x; }).findFirst());
        run("dropWhile findFirst", () -> multi().dropWhile(test("t", x -> x < 11)).findFirst());
        run("skip findFirst", () -> peek(multi().skip(1), "q").findFirst());
        run("distinct findFirst", () -> peek(multi().distinct(), "q").findFirst());
        run("sorted findFirst", () -> peek(peek(multi(), "p").sorted(), "q").findFirst());
        run("sorted before", () -> peek(multi(Stream.of(2, 1).sorted()), "q").findFirst());
        run("sorted before limit", () -> peek(multi(Stream.of(2, 1).sorted()).limit(1), "q").toList());
        run("sorted before limit0", () -> peek(multi(Stream.of(2, 1).sorted()).limit(0), "q").toList());
        run("sorted after limit0", () -> peek(multi().sorted().limit(0), "q").toList());
        run("mapToInt findFirst", () -> multi().mapToInt(x -> { say("f" + x); return x; }).peek(x -> say("q" + x)).findFirst());
        run("mapToLong anyMatch", () -> multi().mapToLong(x -> x).anyMatch(x -> { say("t" + x); return true; }));
        run("mapToDouble takeWhile", () -> multi().mapToDouble(x -> x).takeWhile(x -> { say("t" + x); return x != 11; }).boxed().toList());
        run("boxed limit", () -> peek(multi().mapToInt(x -> x).limit(1).boxed(), "q").toList());
        run("unordered findFirst", () -> peek(multi().unordered(), "q").findFirst());
        run("close", () -> {
            try (Stream<Integer> s = multi(Stream.of(1, 2).onClose(() -> say("c1"))).onClose(() -> say("c2"))) {
                return s.findFirst();
            }
        });
    }

    static void nested() {
        run("flatMap after", () -> peek(multi().flatMap(x -> { say("fm" + x); return peek(Stream.of(x, -x), "i"); }), "q").findFirst());
        run("flatMap after limit", () -> peek(multi().flatMap(x -> { say("fm" + x); return peek(Stream.of(x, -x), "i"); }).limit(1), "q").toList());
        run("flatMap after endless", () -> multi().flatMap(x -> { say("fm" + x); return peek(Stream.iterate(x, y -> y + 1), "i"); }).findFirst());
        run("flatMap after endless limit", () -> multi().flatMap(x -> { say("fm" + x); return peek(Stream.iterate(x, y -> y + 1), "i"); }).limit(2).toList());
        run("flatMap after close", () -> multi().flatMap(x -> { say("fm" + x); return Stream.of(x, -x).onClose(() -> say("c" + x)); }).findFirst());
        run("flatMap after takeWhile inner", () -> multi().flatMap(x -> { say("fm" + x); return Stream.of(x, -x); }).takeWhile(test("t", x -> x != 10)).toList());
        run("flatMapToInt after", () -> multi().flatMapToInt(x -> { say("fm" + x); return IntStream.of(x, -x).peek(y -> say("i" + y)); }).findFirst());
        run("mapMulti after mapMulti", () -> peek(multi().<Integer>mapMulti((x, d) -> {
            say("n" + x);
            d.accept(x);
            d.accept(-x);
        }), "q").findFirst());
        run("mapMulti after mapMulti limit", () -> peek(multi().<Integer>mapMulti((x, d) -> {
            say("n" + x);
            d.accept(x);
            d.accept(-x);
        }).limit(3), "q").toList());
        run("mapMultiToInt after mapMulti", () -> multi().mapMultiToInt((x, d) -> {
            say("n" + x);
            d.accept(x);
            d.accept(-x);
        }).findFirst());
        run("mapMulti inside flatMap", () -> peek(Stream.of(1, 2).flatMap(x -> multi(Stream.of(x, x + 2))), "q").findFirst());
        run("mapMulti inside flatMap limit", () -> peek(Stream.of(1, 2).flatMap(x -> multi(Stream.of(x, x + 2))).limit(1), "q").toList());
        run("mapMulti inside flatMap takeWhile", () -> Stream.of(1, 2).flatMap(x -> multi(Stream.of(x, x + 2))).takeWhile(test("t", x -> x != 11)).toList());
        run("mapMulti inside flatMap anyMatch", () -> Stream.of(1, 2).flatMap(x -> multi(Stream.of(x, x + 2))).anyMatch(test("t", x -> true)));
        run("mapMulti inside flatMap iterator", () -> Stream.of(1, 2).flatMap(x -> multi(Stream.of(x, x + 2))).iterator().next());
        run("flatMap around", () -> Stream.of(1, 2).flatMap(x -> { say("fm" + x); return multi(Stream.of(x)).onClose(() -> say("c" + x)); }).findFirst());
        run("concat left findFirst", () -> peek(Stream.concat(multi(), peek(Stream.of(7), "r")), "q").findFirst());
        run("concat right findFirst", () -> peek(Stream.concat(Stream.empty(), multi()), "q").findFirst());
        run("concat left limit", () -> peek(Stream.concat(multi(), peek(Stream.of(7), "r")).limit(1), "q").toList());
        run("concat left takeWhile", () -> Stream.concat(multi(), peek(Stream.of(7), "r")).takeWhile(test("t", x -> x != 11)).toList());
        run("concat then mapMulti", () -> multi(Stream.concat(Stream.of(1), Stream.of(2))).findFirst());
        run("concat iterator", () -> peek(Stream.concat(multi(), Stream.of(7)), "q").iterator().next());
    }

    static void gathers() {
        for (boolean greedy : new boolean[] {false, true}) {
            String g = greedy ? "greedy " : "";
            run(g + "gather stops at 1", () -> peek(multi().gather(gatherer(greedy, 1, true)), "q").toList());
            run(g + "gather stops at 2", () -> peek(multi().gather(gatherer(greedy, 2, true)), "q").toList());
            run(g + "gather findFirst", () -> peek(multi().gather(gatherer(greedy, -1, true)), "q").findFirst());
            run(g + "gather limit1", () -> peek(multi().gather(gatherer(greedy, -1, true)).limit(1), "q").toList());
            run(g + "gather silent stops at 2", () -> multi().gather(gatherer(greedy, 2, false)).toList());
            run(g + "gather takeWhile", () -> multi().gather(gatherer(greedy, -1, true)).takeWhile(test("t", x -> x != 11)).toList());
            run(g + "gather iterator", () -> multi().gather(gatherer(greedy, 2, true)).iterator().next());
        }
        run("gather before", () -> peek(multi(Stream.of(1, 2).gather(gatherer(false, -1, true))), "q").findFirst());
        run("gather before limit", () -> multi(Stream.of(1, 2).gather(gatherer(false, -1, true))).limit(1).toList());
        run("gather before greedy", () -> multi(Stream.of(1, 2).gather(gatherer(true, -1, true))).findFirst());
        run("windowFixed", () -> peek(multi(), "p").gather(Gatherers.windowFixed(2)).findFirst());
        run("scan", () -> peek(multi(), "p").gather(Gatherers.scan(() -> 0, Integer::sum)).findFirst());
        run("fold", () -> peek(multi(), "p").gather(Gatherers.fold(() -> 0, Integer::sum)).findFirst());
        run("mapConcurrent", () -> peek(multi(), "p").gather(Gatherers.mapConcurrent(1, x -> x)).findFirst());
        run("two gathers", () -> multi().gather(gatherer(false, 2, true)).gather(gatherer(false, 1, true)).toList());
    }

    static Consumer<Integer> kept;

    static void throwing() {
        run("mapper throws after one", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> {
            d.accept(x);
            throw new IllegalStateException("boom");
        }).peek(x -> say("p" + x)).toList());
        run("mapper throws after enough", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> {
            d.accept(x);
            throw new IllegalStateException("boom");
        }).peek(x -> say("p" + x)).findFirst());
        run("mapper throws iterator", () -> {
            Iterator<Integer> it = Stream.of(1, 2).<Integer>mapMulti((x, d) -> {
                d.accept(x);
                if (x == 1) {
                    throw new IllegalStateException("boom");
                }
            }).iterator();
            for (int i = 0; i < 4; i++) {
                try {
                    say("has" + it.hasNext());
                    say("got" + it.next());
                } catch (RuntimeException e) {
                    say(e.getClass().getSimpleName());
                }
            }
            return "";
        });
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
        run("throws after enough", () -> multi().peek(x -> {
            if (x == 11) {
                throw new UnsupportedOperationException("stage");
            }
        }).findFirst());
        run("match throws after enough", () -> multi().anyMatch(x -> {
            if (x == 11) {
                throw new UnsupportedOperationException("stage");
            }
            return true;
        }));
    }

    static void consumerKept() {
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
        run("kept from the element before", () -> {
            Consumer<Integer>[] first = new Consumer[1];
            return Stream.of(1, 2).<Integer>mapMulti((x, d) -> {
                if (first[0] == null) {
                    first[0] = d;
                } else {
                    say("same" + (first[0] == d));
                    first[0].accept(50);
                }
                d.accept(x);
            }).toList();
        });
    }

    static void nulls() {
        run("null mapper", () -> Stream.of(1).mapMulti(null));
        run("null mapper int", () -> Stream.of(1).mapMultiToInt(null));
        run("null mapper long", () -> Stream.of(1).mapMultiToLong(null));
        run("null mapper double", () -> Stream.of(1).mapMultiToDouble(null));
        run("null mapper IntStream", () -> IntStream.of(1).mapMulti(null));
        run("null mapper LongStream", () -> LongStream.of(1).mapMulti(null));
        run("null mapper DoubleStream", () -> DoubleStream.of(1).mapMulti(null));
        run("null mapper empty", () -> Stream.empty().mapMulti(null));
        run("usable after null mapper", () -> {
            Stream<Integer> s = Stream.of(1);
            try {
                s.mapMulti(null);
            } catch (NullPointerException e) {
                say("npe");
            }
            return s.toList();
        });
        run("usable after null IntStream mapper", () -> {
            IntStream s = IntStream.of(1);
            try {
                s.mapMulti(null);
            } catch (NullPointerException e) {
                say("npe");
            }
            return s.sum();
        });
        run("null mapper used stream", () -> {
            Stream<Integer> s = Stream.of(1);
            s.toList();
            return s.mapMulti(null);
        });
        run("null mapper used IntStream", () -> {
            IntStream s = IntStream.of(1);
            s.sum();
            return s.mapMulti(null);
        });
        run("used twice", () -> {
            Stream<Integer> s = Stream.of(1);
            s.<Integer>mapMulti((x, d) -> {});
            return s.<Integer>mapMulti((x, d) -> {});
        });
        run("used by toInt then map", () -> {
            Stream<Integer> s = Stream.of(1);
            s.mapMultiToInt((x, d) -> {});
            return s.map(x -> x);
        });
        run("source closed", () -> {
            Stream<Integer> s = Stream.of(1);
            Stream<Integer> m = s.<Integer>mapMulti((x, d) -> {});
            s.close();
            return m.toList();
        });
        run("null passed", () -> Stream.of(1).<Integer>mapMulti((x, d) -> { d.accept(null); d.accept(x); }).toList());
        run("null findFirst", () -> Stream.of(1).<Integer>mapMulti((x, d) -> { d.accept(null); d.accept(x); }).peek(x -> say("p" + x)).findFirst());
        run("value then null findFirst", () -> Stream.of(1).<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(null); }).peek(x -> say("p" + x)).findFirst());
        run("null distinct sorted", () -> Stream.of(1).<Integer>mapMulti((x, d) -> { d.accept(null); d.accept(null); }).distinct().toList());
        run("nothing", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> say("m" + x)).findFirst());
        run("nothing endless limit0", () -> Stream.iterate(1, x -> x + 1).<Integer>mapMulti((x, d) -> say("m" + x)).limit(0).toList());
        run("nothing then some", () -> Stream.iterate(1, x -> x + 1).peek(x -> say("s" + x)).<Integer>mapMulti((x, d) -> {
            if (x > 3) {
                d.accept(x);
                d.accept(x);
            }
        }).limit(3).toList());
    }

    static void primitives() {
        run("int findFirst", () -> IntStream.of(1, 2).peek(x -> say("s" + x)).mapMulti((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); }).peek(x -> say("p" + x)).findFirst());
        run("long findFirst", () -> LongStream.of(1, 2).peek(x -> say("s" + x)).mapMulti((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); }).peek(x -> say("p" + x)).findFirst());
        run("double findFirst", () -> DoubleStream.of(1, 2).peek(x -> say("s" + x)).mapMulti((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); }).peek(x -> say("p" + x)).findFirst());
        run("toInt findFirst", () -> Stream.of(1, 2).mapMultiToInt((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); }).peek(x -> say("p" + x)).findFirst());
        run("toLong findFirst", () -> Stream.of(1, 2).mapMultiToLong((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); }).peek(x -> say("p" + x)).findFirst());
        run("toDouble findFirst", () -> Stream.of(1, 2).mapMultiToDouble((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 1); }).peek(x -> say("p" + x)).findFirst());
    }

    static void characteristics(String name, Spliterator<?> sp) {
        System.out.println(name + ": " + sp.characteristics() + " " + sp.estimateSize());
    }

    static void shapes() {
        characteristics("shape obj", Stream.of(1, 2).<Integer>mapMulti((x, d) -> {}).spliterator());
        characteristics("shape sorted set", new TreeSet<>(List.of(1, 2)).stream().<Integer>mapMulti((x, d) -> {}).spliterator());
        characteristics("shape set", new HashSet<>(List.of(1, 2)).stream().<Integer>mapMulti((x, d) -> {}).spliterator());
        characteristics("shape int", IntStream.range(0, 2).mapMulti((x, d) -> {}).spliterator());
        characteristics("shape long", LongStream.range(0, 2).mapMulti((x, d) -> {}).spliterator());
        characteristics("shape double", DoubleStream.of(1, 2).mapMulti((x, d) -> {}).spliterator());
        characteristics("shape toInt", Stream.of(1, 2).mapMultiToInt((x, d) -> {}).spliterator());
        characteristics("shape toLong", Stream.of(1, 2).mapMultiToLong((x, d) -> {}).spliterator());
        characteristics("shape toDouble", Stream.of(1, 2).mapMultiToDouble((x, d) -> {}).spliterator());
        run("distinct of sorted set", () -> new TreeSet<>(List.of(1, 2)).stream().<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(x); }).distinct().toList());
        run("parallel flag", () -> Stream.of(1).parallel().<Integer>mapMulti((x, d) -> {}).isParallel());
    }

    public static void main(String[] args) {
        terminals();
        stages();
        nested();
        gathers();
        throwing();
        consumerKept();
        nulls();
        primitives();
        shapes();
    }
}
