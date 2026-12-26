import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Spliterator;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.stream.Gatherer;
import java.util.stream.Gatherers;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Stream.gather with a program's gatherers: when each function runs, what ends the source early,
 * and the stream's use, close and argument rules.
 */
public class StreamGather {
    static final StringBuilder LOG = new StringBuilder();

    static void log(Object s) {
        LOG.append(s).append(' ');
    }

    static void run(String title, Supplier<Object> body) {
        try {
            Object result = body.get();
            log("=> " + result);
        } catch (Throwable e) {
            log("threw " + e.getClass().getName());
            // The JVM's own words for a dereferenced null are not part of the comparison.
            if (!(e instanceof NullPointerException)) {
                log(e.getMessage());
            }
            if (e.getSuppressed().length > 0) {
                log("suppressed " + Arrays.toString(e.getSuppressed()));
            }
        }
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    static Stream<Integer> src(Integer... values) {
        return Stream.of(values).peek(v -> log("src" + v));
    }

    /**
     * Passes elements on and logs each call. It says stop after stopAfter elements, or never when
     * that is negative, and the finisher pushes one element of its own.
     */
    static final class Traced implements Gatherer<Object, int[], Object> {
        final String name;
        final boolean greedy;
        final int stopAfter;
        final boolean rejection;

        Traced(String name, boolean greedy, int stopAfter, boolean rejection) {
            this.name = name;
            this.greedy = greedy;
            this.stopAfter = stopAfter;
            this.rejection = rejection;
        }

        @Override
        public Supplier<int[]> initializer() {
            return () -> {
                log(name + ".init");
                return new int[1];
            };
        }

        @Override
        public Integrator<int[], Object, Object> integrator() {
            Integrator.Greedy<int[], Object, Object> f = (s, e, d) -> {
                log(name + ".in(" + e + ")");
                pushed(d, e);
                return stopAfter < 0 || ++s[0] < stopAfter;
            };
            return greedy ? f : f::integrate;
        }

        private void pushed(Downstream<? super Object> d, Object e) {
            if (rejection) {
                boolean before = d.isRejecting();
                boolean more = d.push(e);
                log(name + ".pushed=" + more + "," + before + ">" + d.isRejecting());
            } else {
                d.push(e);
            }
        }

        @Override
        public BiConsumer<int[], Downstream<? super Object>> finisher() {
            return (s, d) -> {
                log(name + ".finish");
                pushed(d, name + "-end");
            };
        }
    }

    static Traced one(String name) {
        return new Traced(name, false, -1, true);
    }

    static Traced quiet(String name) {
        return new Traced(name, false, -1, false);
    }

    static Traced stops(String name, int after) {
        return new Traced(name, false, after, false);
    }

    static void order() {
        run("lazy", () -> {
            src(1, 2).gather(one("a"));
            return "built";
        });
        run("toList", () -> src(1, 2).gather(one("a")).toList());
        run("forEach", () -> {
            src(1, 2).gather(one("a")).forEach(v -> log("each " + v));
            return "done";
        });
        run("empty", () -> src().gather(one("a")).toList());
        run("count", () -> src(1, 2).gather(quiet("a")).count());
        run("two gathers", () -> src(1, 2).gather(quiet("a")).gather(quiet("b")).toList());
        run("three gathers", () -> src(1).gather(quiet("a")).gather(quiet("b")).gather(quiet("c")).toList());
        run("andThen", () -> src(1, 2).gather(quiet("a").andThen(quiet("b"))).toList());
        run("map between", () -> src(1, 2).gather(one("a")).map(v -> {
            log("map " + v);
            return v;
        }).gather(one("b")).toList());
        run("sorted before", () -> src(2, 1).sorted().gather(one("a")).toList());
        run("sorted after", () -> src(2, 1).gather(quiet("a")).map(String::valueOf).sorted().toList());
        run("sorted both", () -> src(2, 1).gather(quiet("a")).map(String::valueOf).sorted().gather(quiet("b")).toList());
        run("sorted between three", () -> src(2, 1).gather(quiet("a")).map(String::valueOf).sorted().gather(quiet("b"))
                .gather(quiet("c")).toList());
        run("int sorted before", () -> IntStream.of(2, 1).peek(v -> log("src" + v)).sorted().boxed().gather(quiet("a"))
                .toList());
        run("long sorted before", () -> java.util.stream.LongStream.of(2, 1).peek(v -> log("src" + v)).sorted()
                .mapToObj(v -> v).gather(quiet("a")).toList());
        run("double sorted before", () -> java.util.stream.DoubleStream.of(2, 1).peek(v -> log("src" + v)).sorted()
                .boxed().gather(quiet("a")).toList());
        run("concat", () -> Stream.concat(src(1).gather(quiet("a")), src(2).gather(quiet("b"))).gather(quiet("c")).toList());
        run("concat limit", () -> Stream.concat(src(1).gather(Gatherers.windowFixed(1)),
                src(2).gather(Gatherers.windowFixed(1))).limit(1).toList());
    }

    static void stopping() {
        run("stop after 1", () -> src(1, 2, 3).gather(stops("a", 1)).toList());
        run("stop, infinite", () -> Stream.iterate(1, i -> i + 1).peek(v -> log("src" + v)).gather(stops("a", 2)).toList());
        run("stop, generate", () -> Stream.generate(() -> 7).gather(stops("a", 2)).map(v -> v).toList());
        run("stop, then sorted", () -> Stream.iterate(1, i -> i + 1).gather(stops("a", 2)).map(String::valueOf).sorted()
                .toList());
        run("stop, range", () -> IntStream.iterate(1, i -> i + 1).boxed().gather(stops("a", 2)).toList());
        run("stop, flatMap before", () -> src(1, 2).flatMap(v -> Stream.iterate(v, i -> i + 1)).gather(stops("a", 3))
                .toList());
        run("stop, concat", () -> Stream.concat(Stream.iterate(1, i -> i + 1), src(9)).gather(stops("a", 2)).toList());
        run("limit 1", () -> src(1, 2, 3).gather(one("a")).limit(1).toList());
        run("limit 1 greedy", () -> src(1, 2, 3).gather(new Traced("a", true, -1, true)).limit(1).toList());
        run("limit 2, infinite", () -> Stream.iterate(1, i -> i + 1).gather(new Traced("a", true, -1, true)).limit(2)
                .toList());
        run("limit 0", () -> src(1, 2).gather(one("a")).limit(0).toList());
        run("limit 0 between", () -> src(1, 2).gather(one("a")).limit(0).gather(one("b")).toList());
        run("limit 0 two", () -> src(1, 2).gather(quiet("a")).gather(quiet("b")).limit(0).toList());
        run("limit before", () -> src(1, 2, 3).limit(1).gather(one("a")).toList());
        run("limit 0 before", () -> src(1, 2, 3).limit(0).gather(one("a")).toList());
        run("sorted, limit 0", () -> src(2, 1).sorted().gather(one("a")).limit(0).toList());
        run("sorted, findFirst", () -> src(2, 1).sorted().gather(one("a")).findFirst());
        run("sorted, stop", () -> src(2, 1).sorted().gather(stops("a", 1)).toList());
        run("then sorted, limit 0", () -> src(2, 1).gather(quiet("a")).map(String::valueOf).sorted().limit(0).toList());
        run("then sorted, limit 1", () -> src(2, 1).gather(quiet("a")).map(String::valueOf).sorted().limit(1).toList());
        run("findFirst", () -> src(1, 2, 3).gather(one("a")).findFirst());
        run("anyMatch", () -> src(1, 2, 3).gather(one("a")).anyMatch(v -> true));
        run("takeWhile", () -> src(1, 2, 3).gather(one("a")).takeWhile(v -> false).toList());
        run("skip then limit", () -> src(1, 2, 3).gather(one("a")).skip(1).limit(1).toList());
        run("map between, limit", () -> src(1, 2, 3).gather(one("a")).map(v -> v).gather(one("b")).limit(1).toList());
        run("map between, second stops", () -> src(1, 2, 3).gather(one("a")).map(v -> v)
                .gather(new Traced("b", false, 1, true)).toList());
        run("two, limit", () -> src(1, 2, 3).gather(one("a")).gather(one("b")).limit(1).toList());
        run("two, second stops", () -> src(1, 2, 3).gather(one("a")).gather(new Traced("b", false, 1, true)).toList());
        run("unordered between, limit", () -> src(1, 2, 3).gather(quiet("a")).unordered().gather(quiet("b"))
                .limit(1).toList());
        run("andThen, second stops", () -> src(1, 2, 3).gather(quiet("a").andThen(stops("b", 1))).toList());
        run("andThen, first stops", () -> src(1, 2, 3).gather(stops("a", 1).andThen(quiet("b"))).toList());
        run("flatMap after", () -> src(1, 2).gather(one("a")).flatMap(v -> Stream.of(v, v)).limit(1).toList());
        run("inside flatMap", () -> src(1, 2).flatMap(v -> Stream.of(v, v).gather(one("a"))).limit(1).toList());

        run("limit 0, iterator", () -> src(1).gather(one("a")).limit(0).iterator().hasNext());
        run("limit 0, spliterator", () -> src(1).gather(one("a")).limit(0).spliterator().tryAdvance(v -> log("got" + v)));
        run("gather after limit 0, iterator", () -> src(1).limit(0).gather(one("a")).iterator().hasNext());
        run("fold over an endless source, limit 0", () -> Stream.iterate(1, v -> {
            if (v == 100) {
                throw new IllegalStateException("read");
            }
            return v + 1;
        }).gather(Gatherers.fold(() -> 0, Integer::sum)).limit(0).spliterator().tryAdvance(v -> log("got" + v)));

        // A greedy integrator's result is not read.
        run("greedy says stop", () -> src(1, 2).gather(Gatherer.<Integer, Integer>ofSequential(
                Gatherer.Integrator.ofGreedy((s, e, d) -> {
                    d.push(e);
                    return false;
                }))).toList());
        run("push after false", () -> src(1, 2).gather(twice()).limit(1).toList());
        run("push twice", () -> src(1).gather(twice()).toList());
    }

    static <T> Gatherer<T, ?, T> twice() {
        return Gatherer.ofSequential((v, e, d) -> {
            log("first=" + d.push(e));
            log("second=" + d.push(e));
            return true;
        }, (v, d) -> {
            boolean first = d.push(null);
            log("finish " + first + " " + d.push(null));
        });
    }

    static void pulling() {
        run("iterator", () -> {
            Iterator<Object> it = src(1, 2, 3).gather(quiet("a")).iterator();
            log("|made|");
            List<Object> out = new ArrayList<>();
            while (it.hasNext()) {
                Object v = it.next();
                log("|got " + v + "|");
                out.add(v);
            }
            return out;
        });
        run("iterator, infinite", () -> {
            Iterator<Object> it = Stream.iterate(1, i -> i + 1).gather(quiet("a")).gather(quiet("b")).iterator();
            return "" + it.next() + it.next();
        });
        run("iterator, stops", () -> {
            Iterator<Object> it = src(1, 2, 3).gather(stops("a", 1)).iterator();
            List<Object> out = new ArrayList<>();
            it.forEachRemaining(out::add);
            return out;
        });
        run("spliterator", () -> {
            Spliterator<Object> s = src(1, 2).gather(quiet("a")).spliterator();
            log("|made|");
            while (s.tryAdvance(v -> log("|got " + v + "|"))) {
            }
            return "done";
        });
        run("characteristics", () -> {
            Spliterator<Object> s = src(1, 2, 3).gather(quiet("a")).spliterator();
            return s.characteristics() + " " + s.estimateSize() + " " + s.getExactSizeIfKnown();
        });
        Gatherer<Integer, ?, Integer> plain = Gatherer.ofSequential((s, e, d) -> d.push(e));
        run("characteristics by source", () -> new HashSet<>(List.of(1)).stream().gather(plain).spliterator()
                .characteristics()
                + " " + Stream.of(1).unordered().gather(plain).spliterator().characteristics()
                + " " + Stream.of(1).gather(plain).unordered().spliterator().characteristics()
                + " " + new TreeSet<>(List.of(1)).stream().gather(plain).spliterator().characteristics()
                + " " + Stream.of(2, 1).gather(plain).sorted().spliterator().characteristics());
    }

    static void streamState() {
        run("gather null", () -> Stream.of(1).gather(null));
        run("gather null then use", () -> {
            Stream<Integer> s = Stream.of(1);
            try {
                s.gather(null);
            } catch (NullPointerException e) {
                log("npe");
            }
            return s.count();
        });
        run("gather used", () -> {
            Stream<Integer> s = Stream.of(1);
            s.count();
            return s.gather(quiet("a"));
        });
        run("use after gather", () -> {
            Stream<Integer> s = Stream.of(1);
            s.gather(quiet("a"));
            return s.count();
        });
        run("gathered twice", () -> {
            Stream<Object> s = Stream.of(1).gather(quiet("a"));
            s.count();
            return s.count();
        });
        run("gather after close", () -> {
            Stream<Integer> s = Stream.of(1);
            s.close();
            return s.gather(quiet("a"));
        });
        run("terminal after source close", () -> {
            Stream<Integer> s = Stream.of(1);
            Stream<Object> g = s.gather(quiet("a"));
            s.close();
            return g.toList();
        });
        run("close order", () -> {
            Stream<Integer> s = Stream.of(1).onClose(() -> log("close1"));
            Stream<Object> g = s.gather(quiet("a")).onClose(() -> log("close2"));
            g.close();
            g.close();
            return "ok";
        });
        run("close throws", () -> {
            try (Stream<Object> g = Stream.of(1).onClose(() -> {
                throw new IllegalStateException("c1");
            }).gather(quiet("a")).onClose(() -> {
                throw new IllegalStateException("c2");
            })) {
                return "body";
            }
        });
        run("onClose after gather used", () -> {
            Stream<Integer> s = Stream.of(1);
            s.gather(quiet("a"));
            return s.onClose(() -> log("x"));
        });
        run("parallel flags", () -> Stream.of(1).parallel().gather(quiet("a")).isParallel() + " "
                + Stream.of(1).gather(quiet("a")).isParallel() + " "
                + Stream.of(1).gather(quiet("a")).parallel().isParallel());
    }

    static void failures() {
        run("init throws", () -> src(1).gather(Gatherer.<Integer, Object, Integer>ofSequential(() -> {
            throw new IllegalStateException("boom-init");
        }, (s, e, d) -> true)).onClose(() -> log("closed")).toList());
        run("integrate throws", () -> src(1, 2).gather(Gatherer.<Integer, Integer>ofSequential((s, e, d) -> {
            throw new ArithmeticException("boom");
        }, (s, d) -> log("finish"))).toList());
        run("finish throws", () -> src(1).gather(Gatherer.<Integer, Integer>ofSequential((s, e, d) -> true, (s, d) -> {
            throw new AssertionError("boom-finish");
        })).toList());
        run("downstream throws", () -> src(1, 2).gather(quiet("a")).map(v -> {
            throw new IllegalArgumentException("map " + v);
        }).toList());
        run("checked", () -> src(1).gather(Gatherer.<Integer, Integer>ofSequential((s, e, d) -> {
            throw StreamGather.<RuntimeException>sneaky(new java.io.IOException("io"));
        })).toList());
        run("throws, then reuse", () -> {
            Stream<Integer> s = src(1).gather(Gatherer.<Integer, Integer>ofSequential((st, e, d) -> {
                throw new ArithmeticException("boom");
            }));
            try {
                s.count();
            } catch (ArithmeticException e) {
                log("caught");
            }
            return s.count();
        });
        run("nulls", () -> Stream.of(1, null, 3).gather(quiet("a")).toList());
        run("integrator null", () -> Stream.of(1).gather(new Gatherer<Integer, Object, Integer>() {
            @Override
            public Integrator<Object, Integer, Integer> integrator() {
                return null;
            }
        }).toList());
        run("initializer null", () -> Stream.of(1).gather(new Gatherer<Integer, Object, Integer>() {
            @Override
            public Supplier<Object> initializer() {
                return null;
            }

            @Override
            public Integrator<Object, Integer, Integer> integrator() {
                return (s, e, d) -> d.push(e);
            }
        }).toList());
        run("finisher null", () -> Stream.of(1).gather(new Gatherer<Integer, Object, Integer>() {
            @Override
            public BiConsumer<Object, Downstream<? super Integer>> finisher() {
                return null;
            }

            @Override
            public Integrator<Object, Integer, Integer> integrator() {
                return (s, e, d) -> d.push(e);
            }
        }).toList());
    }

    static void modification() {
        run("modified, can stop", () -> {
            List<Integer> list = new ArrayList<>(List.of(1, 2, 3));
            list.stream().gather(quiet("a")).forEach(v -> {
                if (Integer.valueOf(1).equals(v)) {
                    list.add(4);
                }
            });
            return list;
        });
        run("modified, greedy", () -> {
            List<Integer> list = new ArrayList<>(List.of(1, 2, 3));
            list.stream().gather(new Traced("a", true, -1, false)).forEach(v -> {
                if (Integer.valueOf(1).equals(v)) {
                    list.add(4);
                }
            });
            return list;
        });
        run("modified, window", () -> {
            List<Integer> list = new ArrayList<>(List.of(1, 2, 3));
            list.stream().gather(Gatherers.windowFixed(1)).forEach(v -> {
                log(v);
                if (v.get(0) == 1) {
                    list.add(4);
                }
            });
            return list;
        });
        run("late binding", () -> {
            List<Integer> list = new ArrayList<>(List.of(1));
            Stream<List<Integer>> g = list.stream().gather(Gatherers.windowFixed(3));
            list.add(2);
            return g.toList();
        });
    }

    @SuppressWarnings("unchecked")
    static <E extends Throwable> RuntimeException sneaky(Throwable e) throws E {
        throw (E) e;
    }

    public static void main(String[] args) {
        order();
        stopping();
        pulling();
        streamState();
        failures();
        modification();
    }
}
