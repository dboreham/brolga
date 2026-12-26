// What the gatherer that andThen returns does, seen from the parts' functions and from the
// downstream: every call is logged, and the composed functions are called by hand.
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.stream.Gatherer;

@SuppressWarnings({"unchecked", "rawtypes"})
public class GatherCompose {
    static final StringBuilder LOG = new StringBuilder();

    static void log(Object s) {
        LOG.append(s).append(' ');
    }

    static void show(String title) {
        System.out.println(title + ": " + LOG);
        LOG.setLength(0);
    }

    static final class State {
        final String name;

        State(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** A gatherer whose every function is logged and set up by fields. */
    static final class Part implements Gatherer {
        final String name;
        boolean ownInit = true;
        boolean greedy = false;
        boolean ownComb = true;
        boolean ownFin = true;

        /** How many elements one call of the integrator pushes. */
        int pushes = 1;

        /** What the integrator answers. */
        boolean answer = true;

        /** The getter that answers null or throws, and the function that throws or answers null. */
        String nullGetter = "";
        String throwGetter = "";
        String throwing = "";
        String nulling = "";

        int made;

        Part(String name) {
            this.name = name;
        }

        Part(String name, boolean ownInit, boolean greedy, boolean ownComb, boolean ownFin) {
            this.name = name;
            this.ownInit = ownInit;
            this.greedy = greedy;
            this.ownComb = ownComb;
            this.ownFin = ownFin;
        }

        final Supplier<Object> init = new Supplier<>() {
            @Override
            public Object get() {
                log(name + ".init");
                fail("init");
                return nulling.equals("init") ? null : new State(name + ++made);
            }
        };

        final Integrator<Object, Object, Object> body = this::integrate;
        final Integrator.Greedy<Object, Object, Object> greedyBody = this::integrate;

        boolean integrate(Object s, Object e, Downstream<? super Object> d) {
            log(name + ".in(" + s + "," + e + ",rej=" + d.isRejecting() + ")");
            fail("in");
            for (int i = 0; i < pushes; i++) {
                boolean more = d.push(name + "(" + e + ")" + i);
                log(name + ".pushed=" + more + ",rej=" + d.isRejecting());
            }
            log(name + ".answers=" + answer);
            return answer;
        }

        final BinaryOperator<Object> comb = (a, b) -> {
            log(combName() + ".comb(" + a + "," + b + ")");
            fail("comb");
            return nulling.equals("comb") ? null : new State(combName() + "[" + a + "+" + b + "]");
        };

        String combName() {
            return name();
        }

        String name() {
            return nameField();
        }

        String nameField() {
            return this.name;
        }

        final BiConsumer<Object, Downstream<? super Object>> fin = (s, d) -> {
            log(nameField() + ".fin(" + s + ",rej=" + d.isRejecting() + ")");
            fail("fin");
            for (int i = 0; i < pushes; i++) {
                boolean more = d.push(nameField() + "-end" + i);
                log(nameField() + ".pushed=" + more + ",rej=" + d.isRejecting());
            }
        };

        void fail(String where) {
            if (throwing.equals(where)) {
                throw new IllegalStateException(name + "." + where);
            }
        }

        <F> F get(String getter, F value) {
            log(name + "." + getter + "()");
            if (throwGetter.equals(getter)) {
                throw new IllegalStateException(name + "." + getter + "()");
            }
            return nullGetter.equals(getter) ? null : value;
        }

        @Override
        public Supplier initializer() {
            return get("initializer", ownInit ? init : Gatherer.defaultInitializer());
        }

        @Override
        public Integrator integrator() {
            return get("integrator", greedy ? greedyBody : body);
        }

        @Override
        public BinaryOperator combiner() {
            return get("combiner", ownComb ? comb : Gatherer.defaultCombiner());
        }

        @Override
        public BiConsumer finisher() {
            return get("finisher", ownFin ? fin : Gatherer.defaultFinisher());
        }
    }

    /** The downstream of the composed gatherer: what push and isRejecting answer is fixed. */
    static final class Down implements Gatherer.Downstream<Object> {
        final String kind;
        final boolean takes;
        final boolean rejects;

        Down(String kind) {
            this.kind = kind;
            takes = kind.equals("open") || kind.equals("saysRejecting");
            rejects = kind.equals("rejecting") || kind.equals("saysRejecting");
        }

        @Override
        public boolean push(Object e) {
            log("down.push(" + e + ")=" + takes);
            return takes;
        }

        @Override
        public boolean isRejecting() {
            log("down.isRejecting=" + rejects);
            return rejects;
        }
    }

    static String kind(Gatherer g, String function) {
        Object f;
        try {
            f = switch (function) {
                case "initializer" -> g.initializer();
                case "integrator" -> g.integrator();
                case "combiner" -> g.combiner();
                default -> g.finisher();
            };
        } catch (Throwable t) {
            return "threw " + t.getClass().getSimpleName() + "(" + message(t) + ")";
        }
        if (f == null) {
            return "null";
        }
        if (f == (Object) Gatherer.defaultInitializer() || f == (Object) Gatherer.defaultCombiner()
                || f == (Object) Gatherer.defaultFinisher()) {
            return "default";
        }
        if (function.equals("integrator")) {
            return f instanceof Gatherer.Integrator.Greedy ? "greedy" : "plain";
        }
        return "own";
    }

    static final String[] GETTERS = {"initializer", "integrator", "combiner", "finisher"};

    /** The message, unless the JVM words it: such a one can name classes of the JDK's own. */
    static String message(Throwable t) {
        return t instanceof NullPointerException || t instanceof ClassCastException ? "" : t.getMessage();
    }

    static void attempt(String what, Runnable body) {
        try {
            body.run();
        } catch (Throwable t) {
            log(what + " threw " + t.getClass().getSimpleName() + "(" + message(t) + ")");
        }
    }

    static Part part(String name, int bits) {
        return new Part(name, (bits & 8) != 0, (bits & 4) != 0, (bits & 2) != 0, (bits & 1) != 0);
    }

    /** Which composed functions are the default ones, over every kind of pair. */
    static void identities() {
        System.out.println("columns: second's bits (ownInit greedy ownComb ownFin); "
                + "cell: I = own initializer, G = greedy, C = own combiner, F = own finisher");
        for (int a = 0; a < 16; a++) {
            StringBuilder row = new StringBuilder("first " + Integer.toBinaryString(16 + a).substring(1) + ":");
            for (int b = 0; b < 16; b++) {
                Gatherer g = part("a", a).andThen(part("b", b));
                row.append(' ')
                        .append(kind(g, "initializer").equals("default") ? '-' : 'I')
                        .append(kind(g, "integrator").equals("greedy") ? 'G' : '-')
                        .append(kind(g, "combiner").equals("default") ? '-' : 'C')
                        .append(kind(g, "finisher").equals("default") ? '-' : 'F');
                LOG.setLength(0);
            }
            System.out.println(row);
        }
    }

    static void getters() {
        for (int bits : new int[] {0, 4, 15, 11}) {
            for (String firstAsked : GETTERS) {
                Part a = part("a", bits);
                Part b = part("b", bits);
                Gatherer g = a.andThen(b);
                log("|made|");
                kind(g, firstAsked);
                log("|");
                for (String getter : GETTERS) {
                    kind(g, getter);
                }
                log("|same");
                log(g.initializer() == g.initializer());
                log(g.integrator() == g.integrator());
                log(g.combiner() == g.combiner());
                log(g.finisher() == g.finisher());
                log("part's");
                log(g.initializer() == a.init || g.initializer() == b.init);
                log(g.integrator() == a.body || g.integrator() == b.body || g.integrator() == a.greedyBody
                        || g.integrator() == b.greedyBody);
                log(g.combiner() == a.comb || g.combiner() == b.comb);
                log(g.finisher() == a.fin || g.finisher() == b.fin);
                show("getters bits " + bits + " first asked " + firstAsked);
            }
        }
        for (String how : new String[] {"null", "throw"}) {
            for (int which = 0; which < 2; which++) {
                for (String broken : GETTERS) {
                    for (int bits : new int[] {4, 15}) {
                        Part a = part("a", bits);
                        Part b = part("b", bits);
                        Part p = which == 0 ? a : b;
                        if (how.equals("null")) {
                            p.nullGetter = broken;
                        } else {
                            p.throwGetter = broken;
                        }
                        Gatherer g = a.andThen(b);
                        for (String getter : GETTERS) {
                            log("[" + getter + " " + kind(g, getter) + "]");
                        }
                        show(how + " " + p.name + "." + broken + " bits " + bits);
                        attempt("use", () -> drive(g, new Down("open"), 1));
                        show("  used");
                    }
                }
            }
        }
    }

    static void drive(Gatherer g, Down down, int times) {
        Object state = g.initializer().get();
        Gatherer.Integrator integrator = g.integrator();
        for (int i = 0; i < times; i++) {
            log("||" + integrator.integrate(state, "e" + i, down));
        }
        log("|fin|");
        g.finisher().accept(state, down);
    }

    /** Both integrators over every answer, greediness and downstream; with and without state. */
    static void integrators() {
        for (boolean state : new boolean[] {false, true}) {
            for (int n = 0; n < 16; n++) {
                for (String kind : new String[] {"open", "pushFalse", "rejecting", "saysRejecting"}) {
                    Part a = part("a", state ? 11 : 3);
                    Part b = part("b", state ? 11 : 3);
                    a.greedy = (n & 8) != 0;
                    a.answer = (n & 4) != 0;
                    b.greedy = (n & 2) != 0;
                    b.answer = (n & 1) != 0;
                    a.pushes = 2;
                    attempt("run", () -> drive(a.andThen(b), new Down(kind), 2));
                    LOG.replace(0, LOG.indexOf("a.finisher()") + 13, "");
                    show((state ? "state " : "none ") + (a.greedy ? "G" : "P") + (a.answer ? "T" : "F")
                            + (b.greedy ? "G" : "P") + (b.answer ? "T" : "F") + " " + kind);
                }
            }
        }
    }

    static void silent() {
        for (boolean state : new boolean[] {false, true}) {
            for (String kind : new String[] {"open", "rejecting"}) {
                Part a = part("a", state ? 11 : 3);
                Part b = part("b", state ? 11 : 3);
                a.pushes = 0;
                attempt("run", () -> drive(a.andThen(b), new Down(kind), 2));
                show("no push, state " + state + " " + kind);
            }
        }
        // A second integrator that stops, then a first that pushes nothing.
        for (boolean greedy : new boolean[] {false, true}) {
            Part a = part("a", 11);
            Part b = part("b", 11);
            a.greedy = greedy;
            b.answer = false;
            attempt("run", () -> {
                Gatherer g = a.andThen(b);
                Object s = g.initializer().get();
                log("||" + g.integrator().integrate(s, "e0", new Down("open")));
                a.pushes = 0;
                log("||" + g.integrator().integrate(s, "e1", new Down("open")));
                a.answer = false;
                log("||" + g.integrator().integrate(s, "e2", new Down("open")));
            });
            show("second stopped, then silent first, greedy " + greedy);
        }
    }

    static void identity() {
        Part a = part("a", 11);
        Gatherer<Object, Object, Object> spy = new Gatherer<>() {
            @Override
            public Integrator<Object, Object, Object> integrator() {
                return (s, e, d) -> {
                    log("sameDown=" + (d == OUTER));
                    return true;
                };
            }

            @Override
            public BiConsumer<Object, Downstream<? super Object>> finisher() {
                return (s, d) -> log("finSameDown=" + (d == OUTER));
            }
        };
        attempt("run", () -> drive(a.andThen(spy), OUTER, 1));
        show("downstream handed to the second");
    }

    static final Down OUTER = new Down("open");

    static void states() {
        for (int bits = 0; bits < 4; bits++) {
            Part a = part("a", (bits & 2) != 0 ? 11 : 3);
            Part b = part("b", (bits & 1) != 0 ? 11 : 3);
            Gatherer g = a.andThen(b);
            Object s = g.initializer().get();
            log("state " + (s == null ? "null" : "object"));
            Object t = g.initializer().get();
            log("distinct " + (s != t));
            attempt("junk", () -> g.integrator().integrate(new State("junk"), "e", new Down("open")));
            attempt("junkfin", () -> g.finisher().accept(new State("junk"), new Down("open")));
            attempt("null", () -> g.integrator().integrate(null, "e", new Down("open")));
            show("states " + bits);
        }
        // both stateless and greedy, then state argument
        Part a = part("a", 7);
        Part b = part("b", 7);
        Gatherer g = a.andThen(b);
        attempt("junk", () -> g.integrator().integrate(new State("junk"), "e", new Down("open")));
        attempt("junkfin", () -> g.finisher().accept(new State("junk"), new Down("open")));
        attempt("junkcomb", () -> log(g.combiner().apply(new State("x"), new State("y"))));
        show("stateless greedy, junk state");
        for (String how : new String[] {"throw", "null"}) {
            for (int which = 0; which < 2; which++) {
                Part c = part("a", 11);
                Part d = part("b", 11);
                Part p = which == 0 ? c : d;
                if (how.equals("throw")) {
                    p.throwing = "init";
                } else {
                    p.nulling = "init";
                }
                attempt("run", () -> drive(c.andThen(d), new Down("open"), 1));
                show("initializer " + p.name + " " + how);
            }
        }
    }

    static void finishers() {
        for (boolean state : new boolean[] {false, true}) {
            for (int n = 0; n < 4; n++) {
                for (String kind : new String[] {"open", "pushFalse", "rejecting"}) {
                    Part a = part("a", state ? 11 : 3);
                    Part b = part("b", state ? 11 : 3);
                    a.greedy = !state;
                    b.greedy = (n & 2) != 0 || !state;
                    b.answer = (n & 1) != 0;
                    a.pushes = 2;
                    attempt("run", () -> {
                        Gatherer g = a.andThen(b);
                        Object s = g.initializer().get();
                        LOG.setLength(0);
                        g.finisher().accept(s, new Down(kind));
                    });
                    show("finisher alone, state " + state + " second " + (b.greedy ? "G" : "P") + (b.answer ? "T" : "F") + " " + kind);
                }
            }
        }
        for (int which = 0; which < 4; which++) {
            Part a = part("a", (which & 2) != 0 ? 11 : 10);
            Part b = part("b", (which & 1) != 0 ? 11 : 10);
            attempt("run", () -> {
                Gatherer g = a.andThen(b);
                Object s = g.initializer().get();
                LOG.setLength(0);
                log(kind(g, "finisher"));
                g.finisher().accept(s, new Down("open"));
            });
            show("finisher own " + which);
        }
        for (int which = 0; which < 2; which++) {
            Part a = part("a", 11);
            Part b = part("b", 11);
            (which == 0 ? a : b).throwing = "fin";
            attempt("run", () -> drive(a.andThen(b), new Down("open"), 1));
            show("finisher throws " + which);
        }
    }

    static void combiners() {
        for (boolean greedy : new boolean[] {false, true}) {
            for (int stops = 0; stops < 4; stops++) {
                Part a = part("a", 11);
                Part b = part("b", 11);
                b.greedy = greedy;
                int which = stops;
                attempt("run", () -> {
                    Gatherer g = a.andThen(b);
                    Object left = g.initializer().get();
                    Object right = g.initializer().get();
                    b.answer = (which & 2) == 0;
                    g.integrator().integrate(left, "l", new Down("open"));
                    b.answer = (which & 1) == 0;
                    g.integrator().integrate(right, "r", new Down("open"));
                    b.answer = true;
                    LOG.setLength(0);
                    Object both = g.combiner().apply(left, right);
                    log("is left " + (both == left) + " is right " + (both == right));
                    log("|integrate both| " + g.integrator().integrate(both, "c", new Down("open")));
                    log("|integrate left| " + g.integrator().integrate(left, "c2", new Down("open")));
                    log("|integrate right| " + g.integrator().integrate(right, "c3", new Down("open")));
                    log("|finish both|");
                    g.finisher().accept(both, new Down("open"));
                });
                show("combine, second greedy " + greedy + " stopped " + ((stops & 2) != 0 ? "left " : "")
                        + ((stops & 1) != 0 ? "right" : ""));
            }
        }
        for (String how : new String[] {"throw", "null"}) {
            for (int which = 0; which < 2; which++) {
                Part c = part("a", 11);
                Part d = part("b", 11);
                Part p = which == 0 ? c : d;
                if (how.equals("throw")) {
                    p.throwing = "comb";
                } else {
                    p.nulling = "comb";
                }
                attempt("run", () -> {
                    Gatherer g = c.andThen(d);
                    Object left = g.initializer().get();
                    Object right = g.initializer().get();
                    LOG.setLength(0);
                    Object both = g.combiner().apply(left, right);
                    log("got " + (both == null ? "null" : "object"));
                    g.finisher().accept(both, new Down("open"));
                });
                show("combiner " + p.name + " " + how);
            }
        }
        Part a = part("a", 7);
        Part b = part("b", 7);
        attempt("run", () -> log(a.andThen(b).combiner().apply(null, null)));
        show("stateless greedy combine");
        Part c = part("a", 3);
        Part d = part("b", 3);
        attempt("run", () -> {
            Gatherer g = c.andThen(d);
            Object left = g.initializer().get();
            Object right = g.initializer().get();
            Object both = g.combiner().apply(left, right);
            log("is left " + (both == left) + " is right " + (both == right));
        });
        show("stateless plain combine");
    }

    /** An integrator that throws once: what the composed state says afterwards. */
    static void thrown() {
        for (String who : new String[] {"a", "b", "down"}) {
            Part a = part("a", 11);
            Part b = part("b", 11);
            a.pushes = 2;
            AtomicInteger left = new AtomicInteger(1);
            Gatherer.Downstream<Object> down = e -> {
                if (who.equals("down") && left.getAndDecrement() > 0) {
                    throw new IllegalStateException("down");
                }
                log("down.push(" + e + ")");
                return true;
            };
            attempt("run", () -> {
                Gatherer g = a.andThen(b);
                Object s = g.initializer().get();
                LOG.setLength(0);
                if (who.equals("a")) {
                    a.throwing = "in";
                }
                if (who.equals("b")) {
                    b.throwing = "in";
                    b.answer = false;
                }
                attempt("first", () -> g.integrator().integrate(s, "e0", down));
                a.throwing = "";
                b.throwing = "";
                log("||" + g.integrator().integrate(s, "e1", down));
            });
            show("thrown by " + who);
        }
    }

    /** The first pushes from a catch block, and the second's answer changes between calls. */
    static void again() {
        Part a = part("a", 11);
        Part b = part("b", 11);
        a.pushes = 1;
        attempt("run", () -> {
            Gatherer g = a.andThen(b);
            Object s = g.initializer().get();
            LOG.setLength(0);
            b.answer = false;
            log("||" + g.integrator().integrate(s, "e0", new Down("open")));
            b.answer = true;
            log("||" + g.integrator().integrate(s, "e1", new Down("open")));
            log("|fin|");
            a.pushes = 2;
            g.finisher().accept(s, new Down("open"));
        });
        show("second answers false, then true");
    }

    /** A parallel stream over a pair of which one or both parts can combine. */
    static void parallel() {
        for (int which = 1; which < 4; which++) {
            AtomicInteger inits = new AtomicInteger();
            AtomicInteger merges = new AtomicInteger();
            Gatherer<Integer, int[], Integer> can = Gatherer.of(() -> {
                inits.incrementAndGet();
                return new int[1];
            }, (s, e, d) -> d.push(e), (x, y) -> {
                merges.incrementAndGet();
                return x;
            }, (s, d) -> {
            });
            Gatherer<Integer, int[], Integer> cannot = Gatherer.ofSequential(() -> {
                inits.incrementAndGet();
                return new int[1];
            }, (s, e, d) -> d.push(e));
            Gatherer<Integer, ?, Integer> g = ((which & 2) != 0 ? can : cannot).andThen((which & 1) != 0 ? can : cannot);
            java.util.stream.IntStream.range(0, 64).boxed().parallel().gather(g).toList();
            log("states " + (inits.get() > 2 ? "many" : inits.get()) + " merged " + (merges.get() > 0));
            show("parallel, first can " + ((which & 2) != 0) + " second can " + ((which & 1) != 0));
        }
    }

    /** A part's finisher when the other has none, and a combiner that is null. */
    static void rest() {
        for (boolean stateless : new boolean[] {true, false}) {
            for (int which = 0; which < 2; which++) {
                Part a = part("a", (stateless ? 6 : 10) | (which == 0 ? 1 : 0));
                Part b = part("b", (stateless ? 6 : 10) | (which == 1 ? 1 : 0));
                Object f = a.andThen(b).finisher();
                LOG.setLength(0);
                log("is the part's " + (f == (which == 0 ? a : b).fin));
                show("one finisher, stateless " + stateless + " part " + which);
            }
            for (int which = 0; which < 2; which++) {
                Part a = part("a", stateless ? 7 : 11);
                Part b = part("b", stateless ? 7 : 11);
                (which == 0 ? a : b).nullGetter = "combiner";
                attempt("run", () -> {
                    Gatherer g = a.andThen(b);
                    log(kind(g, "combiner"));
                    Object left = g.initializer().get();
                    Object right = g.initializer().get();
                    LOG.setLength(0);
                    log(kind(g, "combiner"));
                    log(g.combiner().apply(left, right) == null ? "null" : "object");
                });
                show("null combiner, stateless " + stateless + " part " + which);
            }
        }
    }

    /**
     * Which part's combiner is called: over default and own initializers, and own ones that give
     * null. A null state shows as null.
     */
    static void mixed() {
        String[] kinds = {"default", "own", "givesNull"};
        for (String x : kinds) {
            for (String y : kinds) {
                for (boolean greedy : new boolean[] {false, true}) {
                    for (String broken : new String[] {"", "a", "b"}) {
                        Part a = part("a", (x.equals("default") ? 3 : 11) | (greedy ? 4 : 0));
                        Part b = part("b", (y.equals("default") ? 3 : 11) | (greedy ? 4 : 0));
                        a.nulling = x.equals("givesNull") ? "init" : "";
                        b.nulling = y.equals("givesNull") ? "init" : "";
                        if (!broken.isEmpty()) {
                            (broken.equals("a") ? a : b).nullGetter = "combiner";
                        }
                        attempt("run", () -> {
                            Gatherer g = a.andThen(b);
                            Object left = g.initializer().get();
                            Object right = g.initializer().get();
                            LOG.setLength(0);
                            Object both = g.combiner().apply(left, right);
                            log("got " + (both == null ? "null" : "object") + " |");
                            g.finisher().accept(both, new Down("open"));
                        });
                        show("mixed first " + x + " second " + y + " greedy " + greedy + " no combiner " + broken);
                    }
                }
            }
        }
    }

    public static void main(String[] args) {
        mixed();
        rest();
        identities();
        getters();
        integrators();
        silent();
        identity();
        states();
        finishers();
        combiners();
        thrown();
        again();
        parallel();
    }
}
