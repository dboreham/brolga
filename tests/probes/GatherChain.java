// Chains of andThen: how the joined gatherers associate, whose andThen and getters are called, and
// how long a chain may grow. Arguments: none for the logged cases, or "depth SHAPE N" for one chain.
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.stream.Gatherer;
import java.util.stream.Stream;

@SuppressWarnings({"unchecked", "rawtypes"})
public class GatherChain {
    static final StringBuilder LOG = new StringBuilder();

    static void log(Object s) {
        LOG.append(s).append(' ');
    }

    static void show(String title) {
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    /** Logs every call, andThen too, and stops at the element numbered by stopAt. */
    static final class Part implements Gatherer<String, String, String> {
        final String name;
        boolean state = true;
        boolean greedy;
        int stopAt;
        int seen;
        int made;
        String nullGetter = "";
        String throwOnce = "";

        Part(String name) {
            this.name = name;
        }

        void getter(String what) {
            log(name + "." + what + "()");
            if (throwOnce.equals(what)) {
                throwOnce = "";
                throw new IllegalStateException(name + "." + what);
            }
        }

        boolean integrate(String s, String e, Downstream<? super String> d) {
            log(name + ".in(" + s + "," + e + ")");
            boolean more = d.push(e + name);
            log(name + ".pushed=" + more);
            return ++seen != stopAt;
        }

        @Override
        public Supplier<String> initializer() {
            getter("initializer");
            if (nullGetter.equals("initializer")) {
                return null;
            }
            return state ? () -> {
                log(name + ".init");
                return name + ++made;
            } : Gatherer.defaultInitializer();
        }

        @Override
        public Integrator<String, String, String> integrator() {
            getter("integrator");
            Integrator.Greedy<String, String, String> body = this::integrate;
            return nullGetter.equals("integrator") ? null : greedy ? body : body::integrate;
        }

        @Override
        public BinaryOperator<String> combiner() {
            getter("combiner");
            return (x, y) -> {
                log(name + ".comb(" + x + "," + y + ")");
                return x + "+" + y;
            };
        }

        @Override
        public BiConsumer<String, Downstream<? super String>> finisher() {
            getter("finisher");
            return (s, d) -> {
                log(name + ".fin(" + s + ")");
                log(name + ".endPushed=" + d.push("end" + name));
            };
        }

        @Override
        public <R> Gatherer<String, ?, R> andThen(Gatherer<? super String, ?, ? extends R> next) {
            log(name + ".andThen(" + (next instanceof Part p ? p.name : "joined") + ")");
            return Gatherer.super.andThen(next);
        }
    }

    static Gatherer.Downstream<String> out() {
        return e -> {
            log("out(" + e + ")");
            return true;
        };
    }

    static void attempt(Runnable body) {
        try {
            body.run();
        } catch (Throwable t) {
            log("threw " + t.getClass().getSimpleName()
                    + "(" + (t instanceof IllegalStateException ? t.getMessage() : "") + ")");
        }
    }

    static <A> void drive(Gatherer<String, A, String> g, int elements) {
        A s = g.initializer().get();
        LOG.setLength(0);
        for (int i = 0; i < elements; i++) {
            log("||" + g.integrator().integrate(s, "e" + i, out()));
        }
        log("|fin|");
        g.finisher().accept(s, out());
    }

    static Gatherer<String, ?, String> shape(String shape, Part[] p) {
        return switch (shape) {
            case "left3" -> p[0].andThen(p[1]).andThen(p[2]);
            case "right3" -> p[0].andThen(p[1].andThen(p[2]));
            case "left4" -> p[0].andThen(p[1]).andThen(p[2]).andThen(p[3]);
            case "pairs4" -> p[0].andThen(p[1]).andThen(p[2].andThen(p[3]));
            default -> p[0].andThen(p[1].andThen(p[2]).andThen(p[3]));
        };
    }

    static Part[] parts(int stopper, boolean state, boolean greedy) {
        Part[] p = new Part[4];
        for (int i = 0; i < 4; i++) {
            p[i] = new Part("abcd".substring(i, i + 1));
            p[i].state = state;
            p[i].greedy = greedy;
        }
        if (stopper >= 0) {
            p[stopper].stopAt = 1;
            p[stopper].greedy = false;
        }
        return p;
    }

    static void association() {
        String[] shapes = {"left3", "right3", "left4", "pairs4", "inner4"};
        for (String shape : shapes) {
            LOG.setLength(0);
            Gatherer<String, ?, String> g = shape(shape, parts(-1, true, false));
            show(shape + " built");
            attempt(g::integrator);
            show(shape + " integrator");
            attempt(g::initializer);
            attempt(g::combiner);
            attempt(g::finisher);
            show(shape + " other getters");
        }
        for (String shape : shapes) {
            int n = shape.endsWith("3") ? 3 : 4;
            for (int stopper = 1; stopper < n; stopper++) {
                for (boolean[] kind : new boolean[][] {{true, false}, {true, true}, {false, true}}) {
                    Part[] p = parts(stopper, kind[0], kind[1]);
                    attempt(() -> drive(shape(shape, p), 2));
                    show(shape + " state " + kind[0] + " greedy " + kind[1] + " stops " + p[stopper].name);
                }
            }
        }
    }

    static void reading() {
        Part[] p = parts(-1, true, false);
        Gatherer<String, ?, String> ab = p[0].andThen(p[1]);
        LOG.setLength(0);
        attempt(ab::integrator);
        show("ab read");
        Gatherer<String, ?, String> abc = ab.andThen(p[2]);
        attempt(abc::integrator);
        show("then abc read");
        attempt(ab::initializer);
        show("then ab again");
        for (String what : new String[] {"initializer", "integrator", "combiner", "finisher"}) {
            for (int who = 0; who < 3; who++) {
                Part[] q = parts(-1, true, false);
                q[who].throwOnce = what;
                Gatherer<String, ?, String> g = q[0].andThen(q[1]).andThen(q[2]);
                LOG.setLength(0);
                attempt(g::integrator);
                log("|");
                attempt(g::integrator);
                show("throws once " + q[who].name + "." + what);
            }
        }
        for (String what : new String[] {"initializer", "integrator"}) {
            for (int who = 0; who < 3; who++) {
                Part[] q = parts(-1, true, false);
                q[who].nullGetter = what;
                Gatherer<String, ?, String> g = q[0].andThen(q[1]).andThen(q[2]);
                LOG.setLength(0);
                attempt(() -> drive(g, 1));
                show("null " + q[who].name + "." + what);
            }
        }
        attempt(() -> p[0].andThen(p[1]).andThen(null));
        show("joined andThen null");
    }

    /** A quiet gatherer of one kind: S state, P no state and plain, G no state and greedy. */
    static Gatherer<Integer, ?, Integer> quiet(char kind) {
        Gatherer.Integrator.Greedy<int[], Integer, Integer> body = (s, e, d) -> d.push(e);
        Gatherer.Integrator<int[], Integer, Integer> plainBody = body::integrate;
        Gatherer.Integrator.Greedy<Void, Integer, Integer> none = (s, e, d) -> d.push(e);
        Gatherer.Integrator<Void, Integer, Integer> plainNone = none::integrate;
        Supplier<int[]> made = () -> new int[1];
        BinaryOperator<int[]> keep = (x, y) -> x;
        BiConsumer<int[], Gatherer.Downstream<? super Integer>> end = (s, d) -> {
        };
        return switch (kind) {
            case 'S' -> Gatherer.of(made, plainBody, keep, end);
            case 'P' -> Gatherer.of(plainNone);
            default -> Gatherer.of(none);
        };
    }

    /** As many gather calls in a row as the chain is long. */
    static void pipeline(char kind, int n) {
        step("pipeline", () -> {
            Stream<Integer> s = Stream.of(1);
            for (int i = 0; i < n; i++) {
                s = s.gather(quiet(kind));
            }
            s.toList();
        });
    }

    static <A> void depth(Gatherer<Integer, A, Integer> g) {
        List<Integer> got = new ArrayList<>();
        Gatherer.Downstream<Integer> down = got::add;
        Object[] state = new Object[1];
        step("getters", () -> {
            g.initializer();
            g.integrator();
            g.combiner();
            g.finisher();
        });
        step("initializer", () -> state[0] = g.initializer().get());
        step("integrator", () -> g.integrator().integrate((A) state[0], 1, down));
        step("combiner", () -> {
            if ((Object) g.combiner() != Gatherer.defaultCombiner()) {
                g.combiner().apply((A) state[0], g.initializer().get());
            }
        });
        step("finisher", () -> g.finisher().accept((A) state[0], down));
        step("stream", () -> Stream.of(1).gather(g).toList());
    }

    static void step(String what, Runnable body) {
        long from = System.nanoTime();
        try {
            body.run();
            System.out.println("  " + what + " ok " + (System.nanoTime() - from) / 1_000_000 + "ms");
        } catch (Throwable t) {
            System.out.println("  " + what + " " + t.getClass().getSimpleName());
        }
    }

    static void depth(String shape, char kind, int n) {
        Gatherer<Integer, ?, Integer>[] g = new Gatherer[] {quiet(kind)};
        step("build", () -> {
            for (int i = 1; i < n; i++) {
                g[0] = shape.equals("left") ? g[0].andThen(quiet(kind)) : quiet(kind).andThen(g[0]);
            }
        });
        depth(g[0]);
    }

    public static void main(String[] args) {
        if (args.length == 0) {
            association();
            reading();
        } else {
            if (args[1].equals("pipeline")) {
                pipeline(args[2].charAt(0), Integer.parseInt(args[3]));
            } else {
                depth(args[1], args[2].charAt(0), Integer.parseInt(args[3]));
            }
        }
    }
}
