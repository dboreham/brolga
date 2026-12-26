// mapConcurrent: whether it waits for the tasks it cancels, the interrupt status, and driving
// composed gatherers by hand.
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Gatherer;
import java.util.stream.Gatherers;
import java.util.stream.Stream;

public class GatherConcurrentEnd {
    static final StringBuffer LOG = new StringBuffer();

    static void log(Object s) {
        LOG.append(s).append(' ');
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException("interrupted");
        }
    }

    /** Fails or returns after millis; once interrupted it goes on for another 100 ms. */
    static int stubborn(int v, long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            log("interrupted" + v);
            sleep(100);
            log("dead" + v);
            return -v;
        }
        return v;
    }

    static void run(String title, Supplier<Object> body) {
        try {
            Object result = body.get();
            log("=> " + result);
        } catch (Throwable e) {
            log("threw " + e.getClass().getName() + " " + e.getMessage());
        }
        sleep(400);
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    static String flag() {
        return Thread.currentThread().isInterrupted() ? "!" : "";
    }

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

    public static void main(String[] args) {
        run("failure joins", () -> Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(3, v -> {
            if (v == 1) {
                sleep(30);
                throw new ArithmeticException("boom");
            }
            return stubborn(v, 300);
        })).toList());
        run("limit joins", () -> Stream.of(1, 2, 3).gather(Gatherers.mapConcurrent(3, v -> stubborn(v, v == 1 ? 30 : 300)))
                .limit(1).toList());
        run("downstream throw joins", () -> Stream.of(1, 2, 3)
                .gather(Gatherers.mapConcurrent(3, v -> stubborn(v, v == 1 ? 30 : 300)))
                .map(v -> v / 0).toList());
        run("same instance", () -> {
            RuntimeException boom = new RuntimeException("x");
            try {
                Stream.of(1).gather(Gatherers.mapConcurrent(2, v -> {
                    throw boom;
                })).toList();
            } catch (RuntimeException e) {
                return (e == boom) + " " + e.getStackTrace()[0].getClassName() + " " + e.getSuppressed().length;
            }
            return "none";
        });
        run("flag", () -> {
            Thread.currentThread().interrupt();
            List<String> out = Stream.of(1, 2, 3, 4).peek(v -> log("src" + v + flag()))
                    .gather(Gatherers.mapConcurrent(2, v -> {
                        sleep(20);
                        return "r" + v + flag();
                    })).peek(v -> log("out " + v + flag())).toList();
            return out + " " + Thread.interrupted();
        });
        run("flag max1", () -> {
            Thread.currentThread().interrupt();
            List<String> out = Stream.of(1, 2).peek(v -> log("src" + v + flag()))
                    .gather(Gatherers.mapConcurrent(1, v -> "r" + v))
                    .peek(v -> log("out " + v + flag())).toList();
            return out + " " + Thread.interrupted();
        });
        run("running", () -> {
            AtomicInteger running = new AtomicInteger();
            AtomicInteger most = new AtomicInteger();
            long count = Stream.iterate(1, i -> i + 1).limit(12).gather(Gatherers.mapConcurrent(3, v -> {
                most.accumulateAndGet(running.incrementAndGet(), Math::max);
                sleep(60);
                running.decrementAndGet();
                return v;
            })).count();
            return count + " " + most;
        });
        run("slow source", () -> Stream.of(1, 2, 3).peek(v -> {
            sleep(60);
            log("src" + v);
        }).gather(Gatherers.mapConcurrent(5, v -> v)).peek(v -> log("out" + v)).toList());
        run("late failure", () -> Stream.of(1, 2, 3, 4, 5).peek(v -> log("src" + v))
                .gather(Gatherers.mapConcurrent(10, v -> {
                    if (v == 2) {
                        throw new ArithmeticException("boom2");
                    }
                    if (v == 1) {
                        sleep(100);
                    }
                    log("ran" + v);
                    return v;
                })).peek(v -> log("out" + v)).toList());

        drive("drive andThen", pass("a", -1).andThen(pass("b", -1)), 100, List.of(1, 2));
        drive("drive andThen, second stops", pass("a", -1).andThen(pass("b", 1)), 100, List.of(1, 2));
        drive("drive andThen, first stops", pass("a", 1).andThen(pass("b", -1)), 100, List.of(1, 2));
        drive("drive andThen, rejects", pass("a", -1).andThen(pass("b", -1)), 1, List.of(1, 2));
        drive("drive window", Gatherers.windowFixed(2), 100, List.of(1, 2, 3));
        drive("drive window rejects", Gatherers.windowFixed(1), 1, List.of(1, 2, 3));
        drive("drive sliding rejects", Gatherers.windowSliding(2), 1, List.of(1, 2, 3));
        drive("drive fold", Gatherers.fold(() -> 0, Integer::sum), 100, List.of(1, 2));
        drive("drive scan rejects", Gatherers.scan(() -> 0, Integer::sum), 1, List.of(1, 2));
        drive("drive mapConcurrent", Gatherers.mapConcurrent(1, v -> "r" + v), 100, List.of(1, 2));
        drive("drive mapConcurrent rejects", Gatherers.mapConcurrent(1, v -> "r" + v), 1, List.of(1, 2));

        run("state types", () -> {
            var a = pass("a", -1);
            Object plain = a.andThen(a).initializer().get();
            return (plain != null) + " mc greedy " + (Gatherers.mapConcurrent(2, v -> v).integrator()
                    instanceof Gatherer.Integrator.Greedy) + " seq "
                    + ((Object) Gatherers.mapConcurrent(2, v -> v).combiner() == Gatherer.defaultCombiner())
                    + " finisher "
                    + ((Object) Gatherers.mapConcurrent(2, v -> v).finisher() == Gatherer.defaultFinisher());
        });
        run("parallel combine", () -> {
            Gatherer<Integer, ?, Integer> sum = Gatherer.of(() -> new int[1], (s, e, d) -> {
                s[0] += e;
                return true;
            }, (x, y) -> {
                x[0] += y[0];
                return x;
            }, (s, d) -> d.push(s[0]));
            Gatherer<Integer, ?, Integer> both = sum.andThen(sum);
            return Stream.of(1, 2, 3, 4).parallel().gather(sum).toList() + " "
                    + Stream.of(1, 2, 3, 4).parallel().gather(both).toList() + " "
                    + ((Object) both.combiner() == Gatherer.defaultCombiner()) + " "
                    + Stream.of(5, 3, 1, 4).parallel().gather(Gatherers.windowFixed(3)).toList() + " "
                    + Stream.of(1, 2, 3).parallel().gather(Gatherers.fold(() -> "", (s, v) -> s + v)).toList() + " "
                    + Stream.of(1, 2, 3).parallel().gather(Gatherers.mapConcurrent(2, v -> v * 2)).toList();
        });
        run("stateless combiner", () -> String.valueOf(
                Gatherer.of((Gatherer.Integrator<Void, Object, Object>) (s, e, d) -> true).combiner().apply(null, null)));
        run("stateless initializer", () -> (Object) Gatherer.of((Gatherer.Integrator<Void, Object, Object>) (s, e, d) -> true)
                .initializer() == Gatherer.defaultInitializer());

        run("window list", () -> {
            List<Integer> w = Stream.of(1, null, 3).gather(Gatherers.<Integer>windowFixed(3)).toList().get(0);
            log(w);
            log(w.contains(null));
            log(w.indexOf(3));
            log(w.hashCode());
            log(w.equals(java.util.Arrays.asList(1, null, 3)));
            attempt("add", () -> w.add(1));
            attempt("set", () -> w.set(0, 1));
            attempt("remove", () -> w.remove(0));
            attempt("removeObj", () -> w.remove((Object) 9));
            attempt("clear", () -> w.clear());
            attempt("addAll empty", () -> w.addAll(List.of()));
            attempt("removeAll none", () -> w.removeAll(List.of(9)));
            attempt("retainAll", () -> w.retainAll(w));
            attempt("removeIf none", () -> w.removeIf(x -> false));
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
            attempt("removeLast", () -> w.removeLast());
            attempt("reversed", () -> w.reversed().add(1));
            attempt("get 3", () -> w.get(3));
            return "";
        });
        run("sliding", () -> Stream.of(1, 2, 3).gather(Gatherers.windowSliding(3)).toList() + " "
                + Stream.of(1, 2).gather(Gatherers.windowSliding(3)).toList() + " "
                + Stream.of(1, 2, 3, 4).gather(Gatherers.windowSliding(1)).toList() + " "
                + Stream.of().gather(Gatherers.windowSliding(2)).toList() + " "
                + Stream.of().gather(Gatherers.windowFixed(2)).toList() + " "
                + Stream.of().gather(Gatherers.fold(() -> "i", (a, b) -> a)).toList() + " "
                + Stream.of().gather(Gatherers.scan(() -> "i", (a, b) -> a)).toList());
        run("huge window", () -> Stream.of(1, 2).gather(Gatherers.windowFixed(1000)).toList() + " "
                + Stream.of(1, 2).gather(Gatherers.windowSliding(1000)).toList());
        run("initial calls", () -> {
            var s = Stream.of().gather(Gatherers.scan(() -> {
                log("initial");
                return 0;
            }, (a, b) -> a));
            log("built");
            return s.toList() + " " + Stream.of(1).limit(0).gather(Gatherers.fold(() -> {
                log("initial2");
                return 7;
            }, (a, b) -> a)).toList();
        });
    }

    static void attempt(String name, Runnable r) {
        try {
            r.run();
            log(name + ":ok");
        } catch (RuntimeException e) {
            log(name + ":" + e.getClass().getSimpleName()
                    + (e instanceof UnsupportedOperationException ? "(" + e.getMessage() + ")" : ""));
        }
    }
}
