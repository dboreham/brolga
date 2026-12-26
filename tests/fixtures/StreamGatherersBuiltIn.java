import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Gatherer;
import java.util.stream.Gatherers;
import java.util.stream.Stream;

/**
 * The windows, fold and scan, Gatherer's factories and defaults, and gatherers whose functions the
 * program calls itself.
 */
public class StreamGatherersBuiltIn {
    static final StringBuilder LOG = new StringBuilder();

    static void log(Object s) {
        LOG.append(s).append(' ');
    }

    static void run(String title, Supplier<Object> body) {
        try {
            Object result = body.get();
            log("=> " + result);
        } catch (Throwable e) {
            log("threw " + e.getClass().getName() + " " + e.getMessage());
        }
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    static void attempt(String name, Runnable r) {
        try {
            r.run();
            log(name + ":ok");
        } catch (RuntimeException e) {
            // A subclass of the documented exception may be thrown.
            log(name + ":" + (e instanceof IndexOutOfBoundsException ? "IndexOutOfBounds"
                    : e.getClass().getSimpleName() + " " + e.getMessage()));
        }
    }

    static void windows() {
        for (int size : new int[] {1, 2, 3, 7, 8, 9, 100, 1_000_000}) {
            run("size " + size, () -> Stream.of(1, 2, 3, 4, 5, 6, 7, 8).gather(Gatherers.windowFixed(size)).toList()
                    + " " + Stream.of(1, 2, 3, 4, 5, 6, 7, 8).gather(Gatherers.windowSliding(size)).toList());
        }
        run("long stream", () -> Stream.iterate(0, i -> i + 1).limit(1000).gather(Gatherers.windowSliding(40))
                .map(w -> w.get(0) + w.get(39)).reduce(0, Integer::sum) + " "
                + Stream.iterate(0, i -> i + 1).limit(1000).gather(Gatherers.windowFixed(40)).map(List::size).toList());
        run("empty", () -> Stream.of().gather(Gatherers.windowFixed(2)).toList() + " "
                + Stream.of().gather(Gatherers.windowSliding(2)).toList());
        run("infinite", () -> Stream.iterate(1, i -> i + 1).gather(Gatherers.windowFixed(2)).limit(2).toList() + " "
                + Stream.iterate(1, i -> i + 1).gather(Gatherers.windowSliding(3)).findFirst());
        run("one gatherer, two streams", () -> {
            Gatherer<Integer, ?, List<Integer>> pairs = Gatherers.windowFixed(2);
            return Stream.of(1, 2, 3).gather(pairs).toList() + " " + Stream.of(4).gather(pairs).toList();
        });
        run("window list", () -> {
            List<Integer> w = Stream.of(1, null, 3).gather(Gatherers.<Integer>windowFixed(3)).toList().get(0);
            log(w);
            log(w.contains(null));
            log(w.indexOf(3));
            log(w.hashCode());
            log(w.equals(Arrays.asList(1, null, 3)));
            attempts(w);
            List<Integer> s = Stream.of(1, 2).gather(Gatherers.<Integer>windowSliding(2)).toList().get(0);
            attempts(s);
            return "";
        });
    }

    static void attempts(List<Integer> w) {
        attempt("add", () -> w.add(1));
        attempt("set", () -> w.set(0, 1));
        attempt("remove", () -> w.remove(0));
        attempt("removeObj", () -> w.remove((Object) 9));
        attempt("clear", w::clear);
        attempt("addAll", () -> w.addAll(List.of()));
        attempt("removeAll", () -> w.removeAll(List.of(9)));
        attempt("retainAll", () -> w.retainAll(w));
        attempt("removeIf", () -> w.removeIf(x -> false));
        attempt("sort", () -> w.sort(null));
        attempt("replaceAll", () -> w.replaceAll(x -> x));
        attempt("iterator", () -> {
            var it = w.iterator();
            it.next();
            it.remove();
        });
        attempt("listIterator", () -> {
            var it = w.listIterator();
            it.next();
            it.set(2);
        });
        attempt("subList", () -> w.subList(0, 1).add(1));
        attempt("addFirst", () -> w.addFirst(1));
        attempt("removeLast", w::removeLast);
        attempt("reversed", () -> w.reversed().add(1));
        attempt("get 9", () -> w.get(9));
    }

    static void foldAndScan() {
        run("fold", () -> Stream.of(1, 2, 3).gather(Gatherers.fold(() -> "", (s, v) -> s + v)).toList());
        run("fold empty", () -> Stream.of().gather(Gatherers.fold(() -> "i", (a, b) -> a)).toList());
        run("fold to null", () -> Stream.of(1).gather(Gatherers.fold(() -> "i", (a, b) -> null)).toList());
        run("scan", () -> Stream.of(1, 2, 3).gather(Gatherers.scan(() -> "", (s, v) -> s + v)).toList());
        run("scan empty", () -> Stream.of().gather(Gatherers.scan(() -> "i", (a, b) -> a)).toList());
        run("scan infinite", () -> Stream.iterate(1, i -> i + 1).gather(Gatherers.scan(() -> 0, Integer::sum)).limit(4)
                .toList());
        run("initial calls", () -> {
            Stream<Integer> s = Stream.of().gather(Gatherers.scan(() -> {
                log("initial");
                return 0;
            }, (a, b) -> a));
            log("built");
            return s.toList() + " " + Stream.of(1).limit(0).gather(Gatherers.fold(() -> {
                log("initial2");
                return 7;
            }, (a, b) -> a)).toList();
        });
        run("folder throws", () -> Stream.of(1, 2).gather(Gatherers.fold(() -> 0, (a, b) -> a / 0)).toList());
        run("fold after a throw", () -> afterThrow(Gatherers.fold(() -> 10, (a, b) -> b == 2 ? a / 0 : a + b)));
        run("scan after a throw", () -> afterThrow(Gatherers.scan(() -> 10, (a, b) -> b == 2 ? a / 0 : a + b)));
    }

    /** Integrates 1, 2 and 3 by hand and goes on after a function that throws. */
    static <A> String afterThrow(Gatherer<Integer, A, Integer> g) {
        A state = g.initializer().get();
        StringBuilder out = new StringBuilder();
        Gatherer.Downstream<Integer> down = e -> {
            out.append(e).append(' ');
            return true;
        };
        for (int v = 1; v <= 3; v++) {
            try {
                g.integrator().integrate(state, v, down);
            } catch (ArithmeticException e) {
                out.append("threw ");
            }
        }
        g.finisher().accept(state, down);
        return out.toString();
    }

    static void arguments() {
        run("window 0", () -> Gatherers.windowFixed(0));
        run("window -1", () -> Gatherers.windowSliding(-1));
        run("fold null initial", () -> Gatherers.fold(null, null));
        run("fold null folder", () -> Gatherers.fold(Object::new, null));
        run("scan null initial", () -> Gatherers.scan(null, null));
        run("scan null scanner", () -> Gatherers.scan(Object::new, null));
        run("mapConcurrent 0", () -> Gatherers.mapConcurrent(0, null));
        run("mapConcurrent null", () -> Gatherers.mapConcurrent(1, null));
        run("ofSequential null 1", () -> Gatherer.ofSequential((Gatherer.Integrator<Void, Object, Object>) null));
        run("ofSequential null 2", () -> Gatherer.ofSequential((Supplier<Object>) null, (s, e, d) -> true));
        run("ofSequential null 3", () -> Gatherer.ofSequential(Object::new, (s, e, d) -> true, null));
        run("of null 1", () -> Gatherer.of((Gatherer.Integrator<Void, Object, Object>) null));
        run("of null combiner", () -> Gatherer.of(Object::new, (s, e, d) -> true, null, (s, d) -> {
        }));
        run("andThen null", () -> Gatherers.windowFixed(1).andThen(null));
        run("Integrator.of null", () -> Gatherer.Integrator.of(null));
        run("Integrator.ofGreedy null", () -> Gatherer.Integrator.ofGreedy(null));
    }

    static void defaults() {
        run("defaults of ofSequential", () -> {
            Gatherer<Object, Void, Object> g = Gatherer.ofSequential((s, e, d) -> true);
            return ((Object) g.initializer() == Gatherer.defaultInitializer()) + " "
                    + ((Object) g.combiner() == Gatherer.defaultCombiner()) + " "
                    + ((Object) g.finisher() == Gatherer.defaultFinisher());
        });
        run("defaults of an anonymous gatherer", () -> {
            Gatherer<Object, Object, Object> g = () -> (s, e, d) -> true;
            return (g.initializer() == Gatherer.defaultInitializer()) + " "
                    + (g.combiner() == Gatherer.defaultCombiner()) + " "
                    + (g.finisher() == Gatherer.defaultFinisher());
        });
        run("of is parallelizable", () -> {
            Gatherer<Object, Void, Object> g = Gatherer.of((s, e, d) -> true);
            return ((Object) g.combiner() == Gatherer.defaultCombiner()) + " " + g.combiner().apply(null, null) + " "
                    + ((Object) g.initializer() == Gatherer.defaultInitializer()) + " "
                    + ((Object) g.finisher() == Gatherer.defaultFinisher());
        });
        run("default functions", () -> {
            log(Gatherer.defaultInitializer().get());
            Gatherer.defaultFinisher().accept(null, null);
            return Gatherer.defaultCombiner().apply("x", "y");
        });
        run("factories keep the integrator", () -> {
            Gatherer.Integrator<Void, Object, Object> i = (s, e, d) -> true;
            Gatherer.Integrator.Greedy<Object, Object, Object> greedy = (s, e, d) -> true;
            return (Gatherer.Integrator.of(i) == i) + " " + (Gatherer.Integrator.ofGreedy(greedy) == greedy) + " "
                    + (Gatherer.ofSequential(i).integrator() == i);
        });
        run("downstream default", () -> ((Gatherer.Downstream<Object>) e -> true).isRejecting());
        run("composed", () -> {
            Gatherer<Object, Void, Object> greedy = Gatherer.ofSequential(
                    Gatherer.Integrator.ofGreedy((s, e, d) -> d.push(e)));
            Gatherer<Object, Void, Object> plain = Gatherer.ofSequential((s, e, d) -> d.push(e));
            Gatherer<Object, Void, Object> parallel = Gatherer.of((s, e, d) -> d.push(e));
            return (greedy.andThen(greedy).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                    + (greedy.andThen(plain).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                    + (plain.andThen(greedy).integrator() instanceof Gatherer.Integrator.Greedy) + " "
                    + ((Object) greedy.andThen(greedy).combiner() == Gatherer.defaultCombiner()) + " "
                    + ((Object) greedy.andThen(greedy).finisher() == Gatherer.defaultFinisher()) + " "
                    + ((Object) greedy.andThen(greedy).initializer() == Gatherer.defaultInitializer()) + " "
                    + ((Object) plain.andThen(plain).initializer() == Gatherer.defaultInitializer()) + " "
                    + ((Object) parallel.andThen(plain).combiner() == Gatherer.defaultCombiner()) + " "
                    + ((Object) plain.andThen(parallel).combiner() == Gatherer.defaultCombiner()) + " "
                    + ((Object) parallel.andThen(parallel).combiner() == Gatherer.defaultCombiner());
        });
        run("built-in shape", () -> {
            StringBuilder out = new StringBuilder();
            List<Gatherer<Integer, ?, ?>> all = List.of(Gatherers.windowFixed(2), Gatherers.windowSliding(2),
                    Gatherers.fold(() -> 0, (a, b) -> a), Gatherers.scan(() -> 0, (a, b) -> a),
                    Gatherers.mapConcurrent(2, v -> v));
            for (Gatherer<Integer, ?, ?> g : all) {
                out.append(g.integrator() instanceof Gatherer.Integrator.Greedy).append(' ')
                        .append((Object) g.combiner() == Gatherer.defaultCombiner()).append(' ')
                        .append((Object) g.finisher() == Gatherer.defaultFinisher()).append("; ");
            }
            return out;
        });
    }

    /** Calls a gatherer's functions as its documentation describes, with a downstream of its own. */
    static <T, A, R> void drive(String title, Gatherer<T, A, R> g, int accept, List<T> elements) {
        run(title, () -> {
            A state = g.initializer().get();
            AtomicInteger left = new AtomicInteger(accept);
            Gatherer.Downstream<R> down = new Gatherer.Downstream<R>() {
                @Override
                public boolean push(R element) {
                    log("push(" + element + ")");
                    return left.decrementAndGet() > 0;
                }

                @Override
                public boolean isRejecting() {
                    return left.get() <= 0;
                }
            };
            var integrator = g.integrator();
            for (T e : elements) {
                log("in(" + e + ")=" + integrator.integrate(state, e, down));
            }
            g.finisher().accept(state, down);
            return "done";
        });
    }

    static <T> Gatherer<T, ?, T> pass(String name, int stopAfter) {
        return Gatherer.ofSequential(() -> new int[1], (s, e, d) -> {
            log(name + ".in(" + e + ")");
            boolean more = d.push(e);
            return more && (stopAfter < 0 || ++s[0] < stopAfter);
        }, (s, d) -> {
            log(name + ".finish");
            d.push(null);
        });
    }

    static void byHand() {
        drive("andThen", pass("a", -1).andThen(pass("b", -1)), 100, List.of(1, 2));
        drive("andThen, second stops", pass("a", -1).andThen(pass("b", 1)), 100, List.of(1, 2));
        drive("andThen, first stops", pass("a", 1).andThen(pass("b", -1)), 100, List.of(1, 2));
        drive("andThen, rejects", pass("a", -1).andThen(pass("b", -1)), 1, List.of(1, 2));
        drive("andThen three", pass("a", -1).andThen(pass("b", -1)).andThen(pass("c", -1)), 100, List.of(1));
        drive("window", Gatherers.windowFixed(2), 100, List.of(1, 2, 3));
        drive("window rejects", Gatherers.windowFixed(1), 1, List.of(1, 2, 3));
        drive("sliding rejects", Gatherers.windowSliding(2), 1, List.of(1, 2, 3));
        drive("fold", Gatherers.fold(() -> 0, Integer::sum), 100, List.of(1, 2));
        drive("scan rejects", Gatherers.scan(() -> 0, Integer::sum), 1, List.of(1, 2));
        drive("mapConcurrent", Gatherers.mapConcurrent(1, v -> "r" + v), 100, List.of(1, 2));
        drive("mapConcurrent rejects", Gatherers.mapConcurrent(1, v -> "r" + v), 1, List.of(1, 2));
    }

    static void parallel() {
        // The results a parallel stream must give. Which partitions a JVM makes is not fixed.
        Gatherer<Integer, ?, Integer> sum = Gatherer.of(() -> new int[1], (s, e, d) -> {
            s[0] += e;
            return true;
        }, (x, y) -> {
            x[0] += y[0];
            return x;
        }, (s, d) -> d.push(s[0]));
        run("parallel sum", () -> Stream.of(1, 2, 3, 4).parallel().gather(sum).toList());
        run("parallel composed", () -> Stream.of(1, 2, 3, 4).parallel().gather(sum.andThen(sum)).toList());
        run("parallel window", () -> Stream.of(5, 3, 1, 4).parallel().gather(Gatherers.windowFixed(3)).toList());
        run("parallel fold", () -> Stream.of(1, 2, 3).parallel().gather(Gatherers.fold(() -> "", (s, v) -> s + v))
                .toList());
        run("parallel mapConcurrent", () -> Stream.of(1, 2, 3).parallel()
                .gather(Gatherers.mapConcurrent(2, v -> v * 2)).toList());
        run("combine by hand", () -> {
            var g = Gatherer.of(() -> new int[] {1}, (int[] s, Integer e, Gatherer.Downstream<? super Integer> d) -> true,
                    (x, y) -> {
                        x[0] = x[0] * 10 + y[0];
                        return x;
                    }, (s, d) -> d.push(s[0]));
            drive("combined", g.andThen(g), 100, List.of(1));
            return combined(g.andThen(g));
        });
    }

    static <A, R> Object combined(Gatherer<Integer, A, R> g) {
        A state = g.combiner().apply(g.initializer().get(), g.initializer().get());
        StringBuilder out = new StringBuilder();
        g.finisher().accept(state, e -> {
            out.append(e).append(' ');
            return true;
        });
        return out;
    }

    public static void main(String[] args) {
        windows();
        foldAndScan();
        arguments();
        defaults();
        byHand();
        parallel();
    }
}
