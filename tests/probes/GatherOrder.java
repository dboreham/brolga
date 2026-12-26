// What a sequential pipeline calls, in what order, around a gatherer.
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Spliterator;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.stream.Gatherer;
import java.util.stream.Stream;

public class GatherOrder {
    static final StringBuilder LOG = new StringBuilder();

    static void log(String s) {
        LOG.append(s).append(' ');
    }

    static void show(String title) {
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    /** Passes elements on, logging every call made on it. stopAfter < 0 never stops by itself. */
    static final class Traced implements Gatherer<Object, int[], Object> {
        final String name;
        final boolean greedy;
        final int stopAfter;

        Traced(String name, boolean greedy, int stopAfter) {
            this.name = name;
            this.greedy = greedy;
            this.stopAfter = stopAfter;
        }

        @Override
        public Supplier<int[]> initializer() {
            log(name + ".initializer()");
            return () -> {
                log(name + ".init");
                return new int[1];
            };
        }

        @Override
        public Integrator<int[], Object, Object> integrator() {
            log(name + ".integrator()");
            Integrator.Greedy<int[], Object, Object> f = (s, e, d) -> {
                log(name + ".in(" + e + ",rej=" + d.isRejecting() + ")");
                boolean more = d.push(e);
                log(name + ".pushed=" + more + ",rej=" + d.isRejecting());
                return stopAfter < 0 || ++s[0] < stopAfter;
            };
            return greedy ? f : Integrator.<int[], Object, Object>of(f::integrate);
        }

        @Override
        public java.util.function.BinaryOperator<int[]> combiner() {
            log(name + ".combiner()");
            return Gatherer.defaultCombiner();
        }

        @Override
        public BiConsumer<int[], Downstream<? super Object>> finisher() {
            log(name + ".finisher()");
            return (s, d) -> {
                log(name + ".finish(rej=" + d.isRejecting() + ")");
                boolean more = d.push(name + "-end");
                log(name + ".pushed=" + more + ",rej=" + d.isRejecting());
            };
        }
    }

    static Traced t(String name) {
        return new Traced(name, false, -1);
    }

    static Stream<Object> src(Object... values) {
        return Stream.of(values).peek(v -> log("src(" + v + ")"));
    }

    static void run(String title, Supplier<Object> body) {
        try {
            Object result = body.get();
            log("=> " + result);
        } catch (Throwable e) {
            log("threw " + e.getClass().getName() + " " + e.getMessage());
        }
        show(title);
    }

    public static void main(String[] args) {
        run("lazy", () -> {
            src(1, 2).gather(t("a"));
            return "built";
        });
        run("toList", () -> src(1, 2).gather(t("a")).toList());
        run("forEach", () -> {
            src(1, 2).gather(t("a")).forEach(v -> log("each " + v));
            return "done";
        });
        run("empty", () -> src().gather(t("a")).toList());
        run("count", () -> src(1, 2).gather(t("a")).count());
        run("collect", () -> src(1, 2).gather(t("a")).map(String::valueOf).collect(java.util.stream.Collectors.joining(",")));
        run("two gathers", () -> src(1, 2).gather(t("a")).gather(t("b")).toList());
        run("andThen", () -> src(1, 2).gather(t("a").andThen(t("b"))).toList());
        run("map between", () -> src(1, 2).gather(t("a")).map(v -> {
            log("map " + v);
            return v;
        }).gather(t("b")).toList());
        run("sorted before", () -> src(2, 1).sorted().gather(t("a")).toList());
        run("sorted after", () -> src(2, 1).gather(t("a")).map(String::valueOf).sorted().toList());
        run("sorted both", () -> src(2, 1).gather(t("a")).map(String::valueOf).sorted().gather(t("b")).toList());

        run("stop after 1", () -> src(1, 2, 3).gather(new Traced("a", false, 1)).toList());
        run("stop, infinite", () -> Stream.iterate(1, i -> i + 1).peek(v -> log("src(" + v + ")"))
                .gather(new Traced("a", false, 2)).toList());
        run("limit 1", () -> src(1, 2, 3).gather(t("a")).limit(1).toList());
        run("limit 1 greedy", () -> src(1, 2, 3).gather(new Traced("a", true, -1)).limit(1).toList());
        run("limit 0", () -> src(1, 2).gather(t("a")).limit(0).toList());
        run("limit before", () -> src(1, 2, 3).limit(1).gather(t("a")).toList());
        run("limit 0 before", () -> src(1, 2, 3).limit(0).gather(t("a")).toList());
        run("findFirst", () -> src(1, 2, 3).gather(t("a")).findFirst());
        run("anyMatch", () -> src(1, 2, 3).gather(t("a")).anyMatch(v -> true));
        run("takeWhile", () -> src(1, 2, 3).gather(t("a")).takeWhile(v -> false).toList());
        run("two, limit", () -> src(1, 2, 3).gather(t("a")).gather(t("b")).limit(1).toList());
        run("two, second stops", () -> src(1, 2, 3).gather(t("a")).gather(new Traced("b", false, 1)).toList());
        run("andThen, second stops", () -> src(1, 2, 3).gather(t("a").andThen(new Traced("b", false, 1))).toList());
        run("andThen, first stops", () -> src(1, 2, 3).gather(new Traced("a", false, 1).andThen(t("b"))).toList());
        run("sorted then limit", () -> src(2, 1, 3).gather(t("a")).map(String::valueOf).sorted().limit(1).toList());
        run("flatMap before", () -> src(1, 2).flatMap(v -> Stream.of(v, v)).gather(new Traced("a", false, 1)).toList());
        run("flatMap after", () -> src(1, 2).gather(t("a")).flatMap(v -> Stream.of(v, v)).limit(1).toList());
        run("inside flatMap", () -> src(1, 2).flatMap(v -> Stream.of(v, v).gather(t("a"))).limit(1).toList());

        run("iterator", () -> {
            Iterator<Object> it = src(1, 2, 3).gather(t("a")).iterator();
            log("|made|");
            List<Object> out = new ArrayList<>();
            while (it.hasNext()) {
                Object v = it.next();
                log("|got " + v + "|");
                out.add(v);
            }
            return out;
        });
        run("spliterator", () -> {
            Spliterator<Object> s = src(1, 2, 3).gather(t("a")).spliterator();
            log("|made|");
            while (s.tryAdvance(v -> log("|got " + v + "|"))) {
            }
            return s.characteristics() + " " + s.estimateSize();
        });
        run("characteristics", () -> {
            Spliterator<Object> s = src(1, 2, 3).gather(t("a")).spliterator();
            return s.characteristics() + " " + s.estimateSize() + " " + s.getExactSizeIfKnown();
        });
        run("gather.map.spliterator characteristics", () -> Stream.of(3, 1).gather(t("a")).sorted().spliterator().characteristics());
        run("concat lazy", () -> Stream.concat(src(1).gather(t("a")), src(2).gather(t("b"))).toList());
        run("concat limit", () -> Stream.concat(src(1).gather(t("a")), src(2).gather(t("b"))).limit(1).toList());
    }
}
