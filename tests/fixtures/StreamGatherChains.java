import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.stream.Gatherer;
import java.util.stream.Gatherers;
import java.util.stream.Stream;

/**
 * Gatherers composed into one: what a stage learns from a push when a later one has stopped, which
 * andThen two gathers in a row call, and when a composed gatherer reads the ones it holds.
 */
public class StreamGatherChains {
    static final StringBuilder LOG = new StringBuilder();

    static void log(String s) {
        LOG.append(s).append(' ');
    }

    static void run(String title, Supplier<Object> body) {
        Object result;
        try {
            result = body.get();
        } catch (Throwable t) {
            result = t.getClass().getName() + " " + (t instanceof NullPointerException ? "" : t.getMessage());
        }
        System.out.println(title + " => " + result + " | " + LOG);
        LOG.setLength(0);
    }

    /**
     * How the integrator answers: T true, P what its push returned, F false, N true without a
     * push, X false without a push.
     */
    static Gatherer<Integer, ?, Integer> stage(String name, boolean greedy, char how) {
        Gatherer.Integrator.Greedy<Void, Integer, Integer> integrator = (state, x, d) -> {
            if (how == 'N' || how == 'X') {
                log(name + x + "(rej=" + d.isRejecting() + ")");
                return how == 'N';
            }
            boolean before = d.isRejecting();
            boolean more = d.push(x);
            log(name + x + ":" + more + "(rej=" + before + ">" + d.isRejecting() + ")");
            return how == 'T' || how == 'P' && more;
        };
        return Gatherer.<Integer, Integer>ofSequential(greedy ? integrator : integrator::integrate,
                (state, d) -> {
                    boolean rejecting = d.isRejecting();
                    log(name + "fin(rej=" + rejecting + ")=" + d.push(name.charAt(0) - 'a' + 7));
                });
    }

    /** Three gathers and two, over every way the middle one answers. */
    static void stops() {
        for (char how : "TPFNX".toCharArray()) {
            for (boolean greedy : new boolean[] {true, false}) {
                String middle = "b" + (greedy ? "g" : "n") + how;
                for (char last : "TPF".toCharArray()) {
                    run("aP " + middle + " c" + last, () -> Stream.of(1, 2).gather(stage("a", false, 'P'))
                            .gather(stage("b", greedy, how)).gather(stage("c", false, last)).toList());
                }
                run("aP " + middle + " cF gd", () -> Stream.of(1, 2).gather(stage("a", false, 'P'))
                        .gather(stage("b", greedy, how)).gather(stage("c", true, 'P'))
                        .gather(stage("d", false, 'F')).toList());
                run("aP " + middle + " limit 1", () -> Stream.of(1, 2).gather(stage("a", false, 'P'))
                        .gather(stage("b", greedy, how)).limit(1).toList());
                run("aP " + middle + " limit 0", () -> Stream.of(1, 2).gather(stage("a", false, 'P'))
                        .gather(stage("b", greedy, how)).limit(0).toList());
                run("aP " + middle + " by hand", () -> stage("a", false, 'P')
                        .andThen(stage("b", greedy, how)).andThen(stage("c", false, 'F')) != null);
            }
        }
    }

    /** A composed integrator driven by hand. A greedy first part's false is ignored. */
    static <A> void drive(String title, Gatherer<Integer, A, Integer> gatherer) {
        run(title, () -> {
            A state = gatherer.initializer().get();
            boolean one = gatherer.integrator().integrate(state, 1, x -> true);
            boolean two = gatherer.integrator().integrate(state, 2, x -> true);
            return one + " " + two + " greedy=" + (gatherer.integrator() instanceof Gatherer.Integrator.Greedy);
        });
    }

    static void byHand() {
        for (boolean firstGreedy : new boolean[] {true, false}) {
            for (char first : "TF".toCharArray()) {
                for (boolean secondGreedy : new boolean[] {true, false}) {
                    for (char second : "TF".toCharArray()) {
                        drive("drive " + firstGreedy + first + " " + secondGreedy + second,
                                stage("a", firstGreedy, first).andThen(stage("b", secondGreedy, second)));
                    }
                }
            }
        }
    }

    /** Logs its getters. A custom one replaces what andThen composes. */
    static final class Named implements Gatherer<Integer, Void, Integer> {
        final String name;
        final boolean custom;

        Named(String name, boolean custom) {
            this.name = name;
            this.custom = custom;
        }

        @Override
        public Supplier<Void> initializer() {
            log(name + ".initializer");
            return () -> null;
        }

        @Override
        public Integrator<Void, Integer, Integer> integrator() {
            log(name + ".integrator");
            return (state, x, d) -> {
                log(name + " int " + x);
                return d.push(x);
            };
        }

        @Override
        public BinaryOperator<Void> combiner() {
            log(name + ".combiner");
            return Gatherer.super.combiner();
        }

        @Override
        public BiConsumer<Void, Downstream<? super Integer>> finisher() {
            log(name + ".finisher");
            return (state, d) -> log(name + " fin");
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> Gatherer<Integer, ?, R> andThen(Gatherer<? super Integer, ?, ? extends R> next) {
            String other = next == null ? "null" : next instanceof Named n ? n.name : "composed";
            log(name + ".andThen(" + other + ")");
            if (custom) {
                return (Gatherer<Integer, ?, R>) new Named(name + "+" + other, true);
            }
            return Gatherer.super.andThen(next);
        }
    }

    static void composition() {
        for (boolean custom : new boolean[] {true, false}) {
            System.out.println("custom " + custom);
            Named a = new Named("a", custom);
            Named b = new Named("b", custom);
            Named c = new Named("c", custom);
            run("build two", () -> {
                Stream.of(1).gather(a).gather(b);
                return "built";
            });
            run("build three", () -> {
                Stream.of(1).gather(a).gather(b).gather(c);
                return "built";
            });
            run("run two", () -> Stream.of(1).gather(a).gather(b).toList());
            run("run three", () -> Stream.of(1).gather(a).gather(b).gather(c).toList());
            run("onClose between", () -> Stream.of(1).gather(a).onClose(() -> {}).gather(b).toList());
            run("sorted before", () -> Stream.of(1).sorted().gather(a).gather(b).toList());
            run("second null", () -> Stream.of(1).gather(a).gather(null).toList());
            run("used twice", () -> {
                Stream<Integer> s = Stream.of(1).gather(a);
                s.gather(b);
                return s.gather(c).toList();
            });
        }

        run("composed argument", () -> new Named("a", false).andThen(new Named("b", false))
                .andThen(new Named("c", false).andThen(new Named("d", false))) != null);
        run("composed argument, twice over", () -> new Named("a", false).andThen(new Named("b", false))
                .andThen(new Named("c", false).andThen(new Named("d", false)).andThen(new Named("e", false))) != null);
        run("composed, then null", () -> new Named("a", false).andThen(new Named("b", false)).andThen(null));

        Gatherer<Integer, ?, Integer> flaky = new Named("a", false).andThen(new Gatherer<Integer, Void, Integer>() {
            boolean failed;

            @Override
            public Integrator<Void, Integer, Integer> integrator() {
                log("f.integrator");
                return (state, x, d) -> d.push(x);
            }

            @Override
            public BiConsumer<Void, Downstream<? super Integer>> finisher() {
                log("f.finisher");
                if (!failed) {
                    failed = true;
                    throw new IllegalStateException("once");
                }
                return Gatherer.defaultFinisher();
            }
        });
        run("a getter throws", () -> flaky.integrator() != null);
        run("read again", () -> flaky.integrator() != null);
        run("then kept", () -> flaky.finisher() != null);

        run("composed, getters", () -> {
            Gatherer<Integer, ?, Integer> both = new Named("a", false).andThen(new Named("b", false));
            log("|");
            both.initializer();
            log("|");
            both.integrator();
            both.finisher();
            both.combiner();
            boolean same = both.integrator() == both.integrator() && both.initializer() == both.initializer();
            Stream.of(1).gather(both).toList();
            Stream.of(2).gather(both).toList();
            return same;
        });
    }

    /** Two greedy gatherers, with and without state, when the second relays a rejection. */
    static void greedy() {
        for (boolean state : new boolean[] {false, true}) {
            Gatherer<Integer, ?, Integer> a = stage("a", true, 'T');
            Gatherer<Integer, ?, Integer> b = stage("b", true, 'P');
            Gatherer<Integer, ?, Integer> c = state ? Gatherers.scan(() -> 0, Integer::sum) : b;
            run("greedy, state " + state, () -> Stream.of(1, 2).gather(a).gather(b).gather(c).limit(1).toList());
            run("greedy, state " + state + ", default initializer", () -> (Object) a.andThen(c).initializer()
                    == Gatherer.defaultInitializer());
        }
        Gatherer<Integer, ?, Integer> plain = stage("p", false, 'T');
        run("plain then greedy, default initializer", () -> (Object) plain.andThen(stage("a", true, 'T')).initializer()
                == Gatherer.defaultInitializer());
    }

    /** A counting gatherer whose function number fail throws, counted from 1. */
    static Gatherer<Integer, ?, Integer> counting(int which, boolean greedy, int fail) {
        Supplier<int[]> initializer = () -> {
            if (fail == 1) {
                throw new AssertionError("initializer " + which);
            }
            return new int[1];
        };
        Gatherer.Integrator.Greedy<int[], Integer, Integer> integrator = (state, x, d) -> {
            if (fail == 2) {
                throw new AssertionError("integrator " + which);
            }
            state[0] += x;
            return d.push(x);
        };
        Gatherer.Integrator<int[], Integer, Integer> chosen = greedy ? integrator : integrator::integrate;
        return Gatherer.of(initializer, chosen, (x, y) -> {
            if (fail == 3) {
                throw new AssertionError("combiner " + which);
            }
            log("merge" + which);
            return new int[] {x[0] + y[0]};
        }, (state, d) -> {
            if (fail == 4) {
                throw new AssertionError("finisher " + which);
            }
            d.push(state[0]);
        });
    }

    /** Every function of a composed gatherer, called by hand. */
    static <A> void combine(String title, Gatherer<Integer, A, Integer> gatherer) {
        run(title, () -> {
            A left = gatherer.initializer().get();
            A right = gatherer.initializer().get();
            Gatherer.Downstream<Integer> out = x -> {
                log("out" + x);
                return true;
            };
            gatherer.integrator().integrate(left, 1, out);
            gatherer.integrator().integrate(right, 2, out);
            gatherer.finisher().accept(gatherer.combiner().apply(left, right), out);
            return "default initializer " + ((Object) gatherer.initializer() == Gatherer.defaultInitializer());
        });
    }

    static void functions() {
        Gatherer<Integer, ?, Integer> plain = Gatherer.of((state, x, d) -> d.push(x));
        Gatherer<Integer, ?, Integer> greedy = Gatherer.of(Gatherer.Integrator.ofGreedy((state, x, d) -> d.push(x)));
        List<Supplier<Gatherer<Integer, ?, Integer>>> kinds = List.of(() -> plain, () -> greedy,
                () -> counting(1, true, 0), () -> counting(2, false, 0));
        for (int i = 0; i < kinds.size(); i++) {
            for (int j = 0; j < kinds.size(); j++) {
                combine("combine " + i + j, kinds.get(i).get().andThen(kinds.get(j).get()));
            }
        }
        for (int fail = 1; fail <= 4; fail++) {
            combine("first fails " + fail, counting(1, true, fail).andThen(counting(2, false, 0)));
            combine("second fails " + fail, counting(1, true, 0).andThen(counting(2, false, fail)));
        }
    }

    /** A gatherer that refuses to be composed. */
    static final class Refusing implements Gatherer<Integer, Void, Integer> {
        @Override
        public Integrator<Void, Integer, Integer> integrator() {
            return (state, x, d) -> d.push(x);
        }

        @Override
        public <R> Gatherer<Integer, ?, R> andThen(Gatherer<? super Integer, ?, ? extends R> next) {
            throw new IllegalStateException("refused");
        }
    }

    /** Logs what it is asked, and takes and rejects as set. */
    static Gatherer.Downstream<Integer> down(boolean takes, boolean rejects) {
        return new Gatherer.Downstream<Integer>() {
            @Override
            public boolean push(Integer x) {
                log("down" + x);
                return takes;
            }

            @Override
            public boolean isRejecting() {
                log("asked");
                return rejects;
            }
        };
    }

    /**
     * Pushes its element twice and answers what answer[0] holds. Every function logs the state it
     * is given, which is null without a state.
     */
    static Gatherer<Integer, ?, Integer> twice(String name, boolean state, boolean greedy, boolean[] answer) {
        int[] made = {0};
        Supplier<String> own = () -> name + ++made[0];
        Gatherer.Integrator.Greedy<String, Integer, Integer> integrator = (s, x, d) -> {
            log(name + "(" + s + "," + x + ",rej=" + d.isRejecting() + ")");
            for (int i = 0; i < 2; i++) {
                boolean more = d.push(x);
                log(name + " pushed " + more + ",rej=" + d.isRejecting());
            }
            return answer[0];
        };
        Gatherer.Integrator<String, Integer, Integer> chosen = greedy ? integrator : integrator::integrate;
        return Gatherer.of(state ? own : Gatherer.<String>defaultInitializer(), chosen, (x, y) -> {
            log(name + ".comb(" + x + "," + y + ")");
            return x + "+" + y;
        }, (s, d) -> {
            boolean more = d.push(name.charAt(0) - 'a' + 7);
            log(name + ".fin(" + s + ",rej=" + d.isRejecting() + ") pushed " + more);
        });
    }

    /** The second answers true, then false, then true again, under every kind of downstream. */
    static <A> void stopping(String title, Gatherer<Integer, A, Integer> gatherer, boolean[] second) {
        for (int kind = 0; kind < 3; kind++) {
            Gatherer.Downstream<Integer> out = down(kind == 0, kind == 2);
            run(title + " down " + kind, () -> {
                A state = gatherer.initializer().get();
                for (int x = 1; x <= 3; x++) {
                    second[0] = x != 2;
                    log("=" + gatherer.integrator().integrate(state, x, out));
                }
                gatherer.finisher().accept(state, out);
                return "done";
            });
        }
    }

    /** Combines two states, the second integrator having stopped on neither, either or both. */
    static <A> void merging(String title, Gatherer<Integer, A, Integer> gatherer, boolean[] second) {
        for (int stops = 0; stops < 4; stops++) {
            int which = stops;
            run(title + " stopped " + stops, () -> {
                A left = gatherer.initializer().get();
                A right = gatherer.initializer().get();
                Gatherer.Downstream<Integer> out = down(true, false);
                second[0] = (which & 2) == 0;
                gatherer.integrator().integrate(left, 1, out);
                second[0] = (which & 1) == 0;
                gatherer.integrator().integrate(right, 2, out);
                second[0] = true;
                log("|");
                A merged = gatherer.combiner().apply(left, right);
                log("=" + gatherer.integrator().integrate(merged, 3, out));
                gatherer.finisher().accept(merged, out);
                return "left " + (merged == left) + " right " + (merged == right) + " null " + (merged == null);
            });
        }
    }

    /** {@code whole}, but the getter named answers null. */
    static <A> Gatherer<Integer, A, Integer> without(Gatherer<Integer, A, Integer> whole, String getter) {
        return new Gatherer<Integer, A, Integer>() {
            @Override
            public Supplier<A> initializer() {
                return getter.equals("initializer") ? null : whole.initializer();
            }

            @Override
            public Integrator<A, Integer, Integer> integrator() {
                return getter.equals("integrator") ? null : whole.integrator();
            }

            @Override
            public BinaryOperator<A> combiner() {
                return getter.equals("combiner") ? null : whole.combiner();
            }

            @Override
            public BiConsumer<A, Downstream<? super Integer>> finisher() {
                return getter.equals("finisher") ? null : whole.finisher();
            }
        };
    }

    /** Calls every composed function, each on its own so that one that fails hides no other. */
    static <A> void using(String title, Gatherer<Integer, A, Integer> gatherer) {
        Gatherer.Downstream<Integer> out = down(true, false);
        Object[] state = {null};
        run(title + " getters", () -> (gatherer.initializer() == null) + " " + (gatherer.integrator() == null) + " "
                + (gatherer.integrator() instanceof Gatherer.Integrator.Greedy) + " " + (gatherer.combiner() == null)
                + " " + (gatherer.finisher() == null));
        run(title + " initializer", () -> {
            state[0] = gatherer.initializer().get();
            return state[0] == null;
        });
        @SuppressWarnings("unchecked")
        Supplier<A> made = () -> (A) state[0];
        run(title + " integrator", () -> gatherer.integrator().integrate(made.get(), 1, out));
        run(title + " combiner", () -> gatherer.combiner().apply(made.get(), made.get()) == null);
        run(title + " finisher", () -> {
            gatherer.finisher().accept(made.get(), out);
            return "done";
        });
    }

    static void internals() {
        boolean[] yes = {true};
        for (int n = 0; n < 16; n++) {
            boolean state = (n & 8) != 0;
            boolean[] first = {(n & 4) == 0};
            boolean[] second = {true};
            String title = "stop " + n;
            stopping(title, twice("a", state, (n & 2) != 0, first)
                    .andThen(twice("b", state, (n & 1) != 0, second)), second);
        }
        for (int n = 0; n < 4; n++) {
            boolean state = (n & 2) != 0;
            boolean[] second = {true};
            merging("merge " + n, twice("a", state, (n & 1) != 0, yes)
                    .andThen(twice("b", state, (n & 1) != 0, second)), second);
        }
        // One part with a state and one without: only the first kind is combined.
        for (boolean firstState : new boolean[] {false, true}) {
            boolean[] second = {true};
            merging("merge mixed " + firstState, twice("a", firstState, false, yes)
                    .andThen(twice("b", !firstState, false, second)), second);
        }
        for (boolean otherState : new boolean[] {false, true}) {
            using("no first combiner, plain " + otherState,
                    without(twice("a", false, false, yes), "combiner").andThen(twice("b", otherState, false, yes)));
            using("no second combiner, plain " + otherState,
                    twice("a", otherState, false, yes).andThen(without(twice("b", false, false, yes), "combiner")));
        }
        for (boolean state : new boolean[] {false, true}) {
            for (String getter : new String[] {"initializer", "integrator", "combiner", "finisher"}) {
                using("no first " + getter + " " + state,
                        without(twice("a", state, true, yes), getter).andThen(twice("b", state, true, yes)));
                using("no second " + getter + " " + state,
                        twice("a", state, true, yes).andThen(without(twice("b", state, true, yes), getter)));
            }
            Gatherer<Integer, ?, Integer> quiet = Gatherer.ofSequential(Gatherer.Integrator.ofGreedy((s, x, d) -> d.push(x)));
            Gatherer<Integer, ?, Integer> loud = twice("b", state, true, yes);
            run("finisher of its own " + state, () -> (quiet.andThen(loud).finisher() == (Object) loud.finisher())
                    + " " + (loud.andThen(quiet).finisher() == (Object) loud.finisher()));
        }
        boolean[] fail = {true};
        Gatherer<Integer, ?, Integer> once = Gatherer.ofSequential((s, x, d) -> {
            log("once" + x);
            if (fail[0]) {
                fail[0] = false;
                throw new IllegalStateException("once");
            }
            return d.push(x);
        });
        thrown("second throws once", twice("a", true, false, yes).andThen(once));
    }

    /** The composed integrator is called again after it has thrown. */
    static <A> void thrown(String title, Gatherer<Integer, A, Integer> gatherer) {
        A state = gatherer.initializer().get();
        Gatherer.Downstream<Integer> out = down(true, false);
        for (int x = 1; x <= 2; x++) {
            int element = x;
            run(title + " " + x, () -> gatherer.integrator().integrate(state, element, out));
        }
    }

    /** A program's andThen in the middle of a chain is handed one gatherer at a time. */
    static void overriddenInside() {
        run("custom second, chain argument", () -> new Named("a", false).andThen(new Named("b", true))
                .andThen(new Named("c", false).andThen(new Named("d", false))) != null);
        run("custom inside the argument", () -> new Named("a", false).andThen(new Named("b", false))
                .andThen(new Named("c", true)
                        .andThen(new Named("d", false).andThen(new Named("e", false)))) != null);
        run("custom last, long argument", () -> {
            Gatherer<Integer, ?, Integer> left = new Named("a", false).andThen(new Named("b", false))
                    .andThen(new Named("c", true));
            Gatherer<Integer, ?, Integer> right = new Named("d", false).andThen(new Named("e", false))
                    .andThen(new Named("f", false));
            log("|");
            return left.andThen(right) != null;
        });
        run("long receiver and argument", () -> {
            Gatherer<Integer, ?, Integer> left = new Named("a", false).andThen(new Named("b", false))
                    .andThen(new Named("c", false)).andThen(new Named("d", false));
            Gatherer<Integer, ?, Integer> right = new Named("e", false).andThen(new Named("f", false))
                    .andThen(new Named("g", false)).andThen(new Named("h", false));
            log("|");
            Gatherer<Integer, ?, Integer> both = left.andThen(right);
            log("|");
            return Stream.of(1).gather(both).toList();
        });
    }

    /** The first pushes its first element only, and the second stops at it. */
    static void silentAfterStop() {
        for (boolean greedy : new boolean[] {false, true}) {
            Gatherer.Integrator.Greedy<Void, Integer, Integer> onlyOne = (state, x, d) -> x != 1 || d.push(x) || true;
            Gatherer.Integrator<Void, Integer, Integer> plain = onlyOne::integrate;
            Gatherer<Integer, ?, Integer> first = Gatherer.ofSequential(greedy ? onlyOne : plain);
            drive("silent after stop, greedy " + greedy, first.andThen(stage("b", false, 'F')));
        }
    }

    /** Only a part with an initializer of its own is combined, also when that gave null. */
    static void nullStates() {
        Gatherer<Integer, ?, Integer> empty = Gatherer.of(() -> (Void) null, (state, x, d) -> d.push(x),
                (x, y) -> {
                    log("comb(" + x + "," + y + ")");
                    return null;
                }, (state, d) -> log("fin(" + state + ")"));
        Gatherer<Integer, ?, Integer> none = Gatherer.of((state, x, d) -> d.push(x));
        combine("null states, both", empty.andThen(empty));
        combine("null states, first", empty.andThen(none));
        combine("null states, second", none.andThen(empty));
    }

    /** Chains far longer than a program writes by hand, built from the left. */
    static void longChains() {
        int[] seen = {0};
        Gatherer.Integrator.Greedy<Void, Integer, Integer> pass = (state, x, d) -> d.push(x + 1);
        Gatherer.Integrator<Void, Integer, Integer> plain = pass::integrate;
        List<Gatherer<Integer, ?, Integer>> kinds = List.of(
                Gatherer.of(pass),
                Gatherer.of(plain),
                Gatherer.of(() -> new int[1], (state, x, d) -> {
                    state[0] += x;
                    return d.push(x);
                }, (x, y) -> new int[] {x[0] + y[0]}, (state, d) -> seen[0] += state[0]));
        for (int only = -1; only < kinds.size(); only++) {
            int kind = only;
            Gatherer<Integer, ?, Integer> chain = kinds.get(Math.max(kind, 0));
            for (int i = 1; i < 200; i++) {
                chain = chain.andThen(kinds.get(kind < 0 ? i % kinds.size() : kind));
            }
            combine("long " + kind, chain);
            Gatherer<Integer, ?, Integer> whole = chain;
            run("long stream " + kind, () -> Stream.of(1, 2).gather(whole).toList() + " " + seen[0]);
        }
        run("many gathers", () -> {
            Stream<Integer> s = Stream.of(1, 2);
            for (int i = 0; i < 200; i++) {
                s = s.gather(kinds.get(i % kinds.size()));
            }
            return s.toList() + " " + seen[0];
        });
    }

    public static void main(String[] args) {
        functions();
        internals();
        run("andThen throws", () -> {
            Stream.of(1).gather(new Refusing()).gather(stage("a", false, 'P'));
            return "built";
        });
        stops();
        byHand();
        composition();
        greedy();
        overriddenInside();
        silentAfterStop();
        nullStates();
        longChains();
    }
}
