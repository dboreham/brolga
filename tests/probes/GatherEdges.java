// Stream state, argument checks, exceptions, rejection and source modification around gather.
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Gatherer;
import java.util.stream.Gatherers;
import java.util.stream.IntStream;
import java.util.stream.Stream;

public class GatherEdges {
    static final StringBuilder LOG = new StringBuilder();

    static void log(Object s) {
        LOG.append(s).append(' ');
    }

    static void run(String title, Supplier<Object> body) {
        try {
            Object result = body.get();
            log("=> " + result);
        } catch (Throwable e) {
            log("threw " + e.getClass().getName() + " " + e.getMessage()
                    + (e.getSuppressed().length > 0 ? " suppressed " + Arrays.toString(e.getSuppressed()) : "")
                    + (e.getCause() != null ? " cause " + e.getCause() : ""));
        }
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    static Stream<Integer> src(Integer... values) {
        return Stream.of(values).peek(v -> log("src(" + v + ")"));
    }

    static <T> Gatherer<T, ?, T> pass(String name, int stopAfter) {
        return Gatherer.ofSequential(() -> {
            log(name + ".init");
            return new int[1];
        }, (s, e, d) -> {
            log(name + ".in(" + e + ",rej=" + d.isRejecting() + ")");
            boolean more = d.push(e);
            log(name + ".pushed=" + more + ",rej=" + d.isRejecting());
            return stopAfter < 0 || ++s[0] < stopAfter;
        }, (s, d) -> {
            log(name + ".finish(rej=" + d.isRejecting() + ")");
        });
    }

    static <T> Gatherer<T, ?, T> twice() {
        return Gatherer.ofSequential((v, e, d) -> {
            log("first=" + d.push(e));
            log("second=" + d.push(e));
            return true;
        }, (v, d) -> log("finish " + d.push(null) + " " + d.push(null)));
    }

    public static void main(String[] args) {
        run("map between limit", () -> src(1, 2, 3).gather(pass("a", -1)).map(v -> v).gather(pass("b", -1)).limit(1).toList());
        run("map between second stops", () -> src(1, 2, 3).gather(pass("a", -1)).map(v -> v).gather(pass("b", 1)).toList());
        run("sorted, limit 0", () -> src(2, 1).sorted().gather(pass("a", -1)).limit(0).toList());
        run("sorted, findFirst", () -> src(2, 1).sorted().gather(pass("a", -1)).findFirst());
        run("sorted, stop", () -> src(2, 1).sorted().gather(pass("a", 1)).toList());
        run("sorted after stop, infinite", () -> Stream.iterate(1, i -> i + 1).gather(pass("a", 2)).sorted().toList());
        run("boxed sorted", () -> IntStream.of(2, 1).peek(v -> log("src " + v)).sorted().boxed().gather(pass("a", -1)).toList());
        run("limit0 upstream of sorted", () -> src(2, 1).gather(pass("a", -1)).sorted().limit(0).toList());
        run("limit 0 then second", () -> src(1, 2).gather(pass("a", -1)).limit(0).gather(pass("b", -1)).toList());
        run("push after false", () -> src(1, 2).gather(twice()).limit(1).toList());
        run("push after false, findFirst", () -> src(1, 2).gather(twice()).findFirst());
        run("push all", () -> src(1).gather(twice()).toList());
        run("skip after", () -> src(1, 2, 3).gather(pass("a", -1)).skip(1).limit(1).toList());

        run("gather null", () -> Stream.of(1).gather(null));
        run("gather null on used", () -> {
            Stream<Integer> s = Stream.of(1);
            s.count();
            return s.gather(null);
        });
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
            return s.gather(pass("a", -1));
        });
        run("use after gather", () -> {
            Stream<Integer> s = Stream.of(1);
            s.gather(pass("a", -1));
            return s.count();
        });
        run("gathered twice", () -> {
            Stream<Integer> s = Stream.of(1).gather(pass("a", -1));
            s.count();
            return s.count();
        });
        run("gather after close", () -> {
            Stream<Integer> s = Stream.of(1);
            s.close();
            return s.gather(pass("a", -1));
        });
        run("terminal after source close", () -> {
            Stream<Integer> s = Stream.of(1);
            Stream<Integer> g = s.gather(pass("a", -1));
            s.close();
            return g.toList();
        });
        run("close order", () -> {
            Stream<Integer> s = Stream.of(1).onClose(() -> log("close1"));
            Stream<Integer> g = s.gather(pass("a", -1)).onClose(() -> log("close2"));
            g.close();
            g.close();
            return "ok";
        });
        run("close throws", () -> {
            try (Stream<Integer> g = Stream.of(1).onClose(() -> {
                throw new IllegalStateException("c1");
            }).gather(pass("a", -1)).onClose(() -> {
                throw new IllegalStateException("c2");
            })) {
                return "body";
            }
        });
        run("onClose after gather used", () -> {
            Stream<Integer> s = Stream.of(1);
            s.gather(pass("a", -1));
            return s.onClose(() -> log("x"));
        });
        run("parallel flags", () -> Stream.of(1).parallel().gather(pass("a", -1)).isParallel() + " "
                + Stream.of(1).gather(pass("a", -1)).isParallel() + " "
                + Stream.of(1).gather(pass("a", -1)).parallel().isParallel());

        run("init throws", () -> src(1).gather(Gatherer.<Integer, Object, Integer>ofSequential(() -> {
            throw new RuntimeException("boom-init");
        }, (s, e, d) -> true)).onClose(() -> log("closed")).toList());
        run("integrate throws", () -> src(1, 2).gather(Gatherer.<Integer, Integer>ofSequential((s, e, d) -> {
            throw new ArithmeticException("boom");
        }, (s, d) -> log("finish"))).toList());
        run("finish throws", () -> src(1).gather(Gatherer.<Integer, Integer>ofSequential((s, e, d) -> true, (s, d) -> {
            throw new AssertionError("boom-finish");
        })).toList());
        run("downstream throws", () -> src(1, 2).gather(pass("a", -1)).map(v -> v / 0).toList());
        run("checked sneaky", () -> src(1).gather(Gatherer.<Integer, Integer>ofSequential((s, e, d) -> {
            throw sneaky(new java.io.IOException("io"));
        })).toList());
        run("throws then reuse", () -> {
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

        run("nulls", () -> Stream.of(1, null, 3).gather(pass("a", -1)).toList());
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
            public java.util.function.BiConsumer<Object, Downstream<? super Integer>> finisher() {
                return null;
            }

            @Override
            public Integrator<Object, Integer, Integer> integrator() {
                return (s, e, d) -> d.push(e);
            }
        }).toList());

        run("arraylist modified, forEach", () -> {
            List<Integer> list = new ArrayList<>(List.of(1, 2, 3));
            list.stream().gather(pass("a", -1)).forEach(v -> {
                if (v == 1) {
                    list.add(4);
                }
            });
            return list;
        });
        run("arraylist modified, greedy", () -> {
            List<Integer> list = new ArrayList<>(List.of(1, 2, 3));
            list.stream().gather(Gatherer.<Integer, Integer>ofSequential(
                    Gatherer.Integrator.ofGreedy((s, e, d) -> d.push(e)))).forEach(v -> {
                log(v);
                if (v == 1) {
                    list.add(4);
                }
            });
            return list;
        });
        run("arraylist modified, window", () -> {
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
        run("count without traversal", () -> src(1, 2).map(v -> v).gather(pass("a", -1)).count());

        run("ofSequential null 1", () -> Gatherer.ofSequential((Gatherer.Integrator<Void, Object, Object>) null));
        run("ofSequential null 2", () -> Gatherer.ofSequential((Supplier<Object>) null, (s, e, d) -> true));
        run("ofSequential null 3", () -> Gatherer.ofSequential(Object::new, (s, e, d) -> true, null));
        run("of null 1", () -> Gatherer.of((Gatherer.Integrator<Void, Object, Object>) null));
        run("of null comb", () -> Gatherer.of(Object::new, (s, e, d) -> true, null, (s, d) -> {
        }));
        run("andThen null", () -> pass("a", -1).andThen(null));
        run("Integrator.of null", () -> Gatherer.Integrator.of(null));
        run("Integrator.ofGreedy null", () -> Gatherer.Integrator.ofGreedy(null));
        run("window 0", () -> Gatherers.windowFixed(0));
        run("window -1", () -> Gatherers.windowSliding(-1));
        run("fold null 1", () -> Gatherers.fold(null, (a, b) -> a));
        run("fold null 2", () -> Gatherers.fold(Object::new, null));
        run("scan null 1", () -> Gatherers.scan(null, (a, b) -> a));
        run("scan null 2", () -> Gatherers.scan(Object::new, null));
        run("mapConcurrent 0", () -> Gatherers.mapConcurrent(0, v -> v));
        run("mapConcurrent 0 null", () -> Gatherers.mapConcurrent(0, null));
        run("mapConcurrent null", () -> Gatherers.mapConcurrent(1, null));

        run("defaults same", () -> {
            Gatherer<Object, Void, Object> g = Gatherer.ofSequential((s, e, d) -> true);
            return ((Object) g.initializer() == Gatherer.defaultInitializer()) + " "
                    + ((Object) g.combiner() == Gatherer.defaultCombiner()) + " "
                    + ((Object) g.finisher() == Gatherer.defaultFinisher()) + " "
                    + ((Object) Gatherer.of((Gatherer.Integrator<Void, Object, Object>) (s, e, d) -> true).combiner()
                            == Gatherer.defaultCombiner());
        });
        run("default functions", () -> {
            Object state = Gatherer.defaultInitializer().get();
            log(state);
            Gatherer.defaultFinisher().accept(null, null);
            return Gatherer.defaultCombiner().apply("x", "y");
        });
        run("of integrator identity", () -> {
            Gatherer.Integrator<Void, Object, Object> i = (s, e, d) -> true;
            Gatherer.Integrator.Greedy<Object, Object, Object> gr = (s, e, d) -> true;
            return (Gatherer.Integrator.of(i) == i) + " " + (Gatherer.Integrator.ofGreedy(gr) == gr)
                    + " " + (Gatherer.ofSequential(i).integrator() == i);
        });
        run("andThen integrator greedy", () -> {
            Gatherer<Object, Void, Object> greedy = Gatherer.ofSequential(Gatherer.Integrator.ofGreedy((s, e, d) -> d.push(e)));
            Gatherer<Object, Void, Object> plain = Gatherer.ofSequential((s, e, d) -> d.push(e));
            return (greedy.andThen(greedy).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                    + (greedy.andThen(plain).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                    + (plain.andThen(greedy).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                    + (greedy.andThen(greedy).combiner() == Gatherer.defaultCombiner()) + " "
                    + (greedy.andThen(greedy).finisher() == Gatherer.defaultFinisher()) + " "
                    + (greedy.andThen(greedy).initializer() == Gatherer.defaultInitializer());
        });
        run("windows greedy", () -> (Gatherers.windowFixed(2).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                + (Gatherers.windowSliding(2).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                + (Gatherers.fold(() -> 0, (a, b) -> a).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                + (Gatherers.scan(() -> 0, (a, b) -> a).integrator() instanceof Gatherer.Integrator.Greedy));
        run("window defaults", () -> ((Object) Gatherers.windowFixed(2).combiner() == Gatherer.defaultCombiner()) + " "
                + ((Object) Gatherers.windowFixed(2).finisher() == Gatherer.defaultFinisher()) + " "
                + ((Object) Gatherers.fold(() -> 0, (a, b) -> a).combiner() == Gatherer.defaultCombiner()) + " "
                + ((Object) Gatherers.scan(() -> 0, (a, b) -> a).finisher() == Gatherer.defaultFinisher()));
    }

    @SuppressWarnings("unchecked")
    static <E extends Throwable> RuntimeException sneaky(Throwable e) throws E {
        throw (E) e;
    }
}
