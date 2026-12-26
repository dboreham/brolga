package java.util.stream;

import java.util.ArrayList;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;

/**
 * The gatherer that {@link Gatherer#andThen} makes of two. A chain leans to the right: andThen on
 * one of these joins the third to the second, so a first is never itself a ComposedGatherer.
 */
final class ComposedGatherer<T, M, R> implements Gatherer<T, Object, R> {
    private final Gatherer<Object, Object, Object> first;
    private final Gatherer<Object, Object, Object> second;

    /** Null until a getter has read all four functions of both. */
    private Joined joined;

    ComposedGatherer(Gatherer<T, ?, M> first, Gatherer<? super M, ?, ? extends R> second) {
        this.first = untyped(first);
        this.second = untyped(second);
    }

    @SuppressWarnings("unchecked")
    private static Gatherer<Object, Object, Object> untyped(Gatherer<?, ?, ?> gatherer) {
        return (Gatherer<Object, Object, Object>) gatherer;
    }

    /**
     * Joins {@code that} at the far end of the chain. Joining c to a chain of a and b is
     * a.andThen(b.andThen(c)); when c is a chain of d and e, the inner part is
     * b.andThen(d).andThen(e). Each gatherer's own andThen is called, since a program may override
     * it, and the order of those calls shows where a chain is split: probe GatherChain "left4
     * built" and "pairs4 built", fixture StreamGatherChains "custom last, long argument".
     *
     * <p>A chain may be of any length, so the calls still owed are kept in lists and not on the
     * stack.
     */
    @Override
    @SuppressWarnings("unchecked")
    public <S> Gatherer<T, ?, S> andThen(Gatherer<? super R, ?, ? extends S> that) {
        Objects.requireNonNull(that);
        ArrayList<Gatherer<Object, Object, Object>> firsts = new ArrayList<>();
        ArrayList<Split> splits = new ArrayList<>();
        Gatherer<Object, Object, Object> receiver = untyped(this);
        Gatherer<Object, Object, Object> argument = untyped(that);
        while (true) {
            while (receiver instanceof ComposedGatherer<?, ?, ?> chain) {
                firsts.add(chain.first);
                if (argument instanceof ComposedGatherer<?, ?, ?> parts) {
                    splits.add(new Split(parts.second, firsts.size()));
                    argument = parts.first;
                }
                receiver = chain.second;
            }
            Gatherer<Object, Object, Object> result = untyped(receiver.andThen(argument));
            // The firsts that were passed after the latest split take the result, from the back.
            int depth = splits.isEmpty() ? 0 : splits.get(splits.size() - 1).depth;
            while (firsts.size() > depth) {
                result = untyped(firsts.remove(firsts.size() - 1).andThen(result));
            }
            if (splits.isEmpty()) {
                return (Gatherer<T, ?, S>) (Gatherer<?, ?, ?>) result;
            }
            receiver = result;
            argument = splits.remove(splits.size() - 1).rest;
        }
    }

    /** The second half of a split argument, which the result at this depth still has to take. */
    private static final class Split {
        private final Gatherer<Object, Object, Object> rest;

        /** How many firsts had been passed when the argument was split. */
        private final int depth;

        Split(Gatherer<Object, Object, Object> rest, int depth) {
            this.rest = rest;
            this.depth = depth;
        }
    }

    @Override
    public Supplier<Object> initializer() {
        return joined().initializer;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Integrator<Object, T, R> integrator() {
        return (Integrator<Object, T, R>) (Integrator<?, ?, ?>) joined().integrator;
    }

    @Override
    public BinaryOperator<Object> combiner() {
        return joined().combiner;
    }

    @Override
    @SuppressWarnings("unchecked")
    public BiConsumer<Object, Downstream<? super R>> finisher() {
        return (BiConsumer<Object, Downstream<? super R>>) (BiConsumer<?, ?>) joined().finisher;
    }

    /** A getter that throws leaves nothing behind, so the next call reads from the start. */
    private Joined joined() {
        if (joined == null) {
            joined = new Joined(new Functions(first), new Functions(second));
        }
        return joined;
    }

    /**
     * The four functions of one gatherer. Probe GatherCompose "getters": each is read once, in the
     * order below, and a null one fails only where it is called.
     */
    private static final class Functions {
        private final Supplier<Object> initializer;
        private final Gatherer.Integrator<Object, Object, Object> integrator;
        private final BinaryOperator<Object> combiner;
        private final BiConsumer<Object, Gatherer.Downstream<? super Object>> finisher;

        Functions(Gatherer<Object, Object, Object> gatherer) {
            initializer = gatherer.initializer();
            integrator = gatherer.integrator();
            combiner = gatherer.combiner();
            finisher = gatherer.finisher();
        }

        boolean hasState() {
            return initializer != Gatherer.defaultInitializer();
        }

        boolean isGreedy() {
            return integrator instanceof Gatherer.Integrator.Greedy;
        }

        boolean canCombine() {
            return combiner != Gatherer.defaultCombiner();
        }

        boolean hasFinisher() {
            return finisher != Gatherer.defaultFinisher();
        }

        Object start() {
            return initializer.get();
        }

        boolean integrate(Object state, Object element, Gatherer.Downstream<? super Object> downstream) {
            return integrator.integrate(state, element, downstream);
        }

        /** Probe GatherCompose "mixed": without a state of its own there is nothing to combine. */
        Object merge(Object left, Object right) {
            return hasState() ? combiner.apply(left, right) : null;
        }

        void finish(Object state, Gatherer.Downstream<? super Object> downstream) {
            finisher.accept(state, downstream);
        }
    }

    /** The joined gatherer's state, when it has one. */
    private static final class BothStates {
        private final Object first;
        private final Object second;

        /** The second's integrator, not a greedy one, has answered false. */
        private boolean stopped;

        BothStates(Object first, Object second) {
            this.first = first;
            this.second = second;
        }
    }

    /** What the first pushes to: each element goes to the second's integrator. */
    private static final class Feed implements Gatherer.Downstream<Object> {
        private final Functions second;

        /** Null when the joined gatherer has no state, and then no stop is remembered. */
        private final BothStates states;

        private final Gatherer.Downstream<? super Object> downstream;

        Feed(Functions second, BothStates states, Gatherer.Downstream<? super Object> downstream) {
            this.second = second;
            this.states = states;
            this.downstream = downstream;
        }

        @Override
        public boolean push(Object element) {
            if (states == null) {
                // Probe GatherCompose "none GFGF": push gives the second's answer, and the next
                // push calls the second again.
                return second.integrate(null, element, downstream);
            }
            // A greedy integrator's answer need not be inspected, so it stops nothing.
            if (!states.stopped
                    && !second.integrate(states.second, element, downstream)
                    && !second.isGreedy()) {
                states.stopped = true;
            }
            return !states.stopped;
        }
    }

    /**
     * The functions of the joined gatherer, each made from those of its two parts. It has no state
     * only when neither part has one and both are greedy, so that there is no stop to remember.
     */
    private static final class Joined {
        private final Functions first;
        private final Functions second;
        private final boolean greedy;
        private final boolean stateless;

        private final Supplier<Object> initializer;
        private final Gatherer.Integrator<Object, Object, Object> integrator;
        private final BinaryOperator<Object> combiner;
        private final BiConsumer<Object, Gatherer.Downstream<? super Object>> finisher;

        Joined(Functions first, Functions second) {
            this.first = first;
            this.second = second;
            greedy = first.isGreedy() && second.isGreedy();
            stateless = greedy && !first.hasState() && !second.hasState();
            initializer = joinInitializers();
            integrator = joinIntegrators();
            combiner = joinCombiners();
            finisher = joinFinishers();
        }

        /** Probe GatherCompose "identities": the default initializer only without a state. */
        private Supplier<Object> joinInitializers() {
            return stateless ? Gatherer.defaultInitializer() : () -> new BothStates(first.start(), second.start());
        }

        private Gatherer.Integrator<Object, Object, Object> joinIntegrators() {
            if (greedy) {
                Gatherer.Integrator.Greedy<Object, Object, Object> body = this::integrate;
                return body;
            }
            return this::integrate;
        }

        /**
         * The first is called every time. With a state the answer is false once the second has
         * stopped (probe GatherCompose "second stopped, then silent first"), and a greedy first's
         * own answer is not looked at.
         */
        private boolean integrate(Object state, Object element, Gatherer.Downstream<? super Object> downstream) {
            BothStates states = states(state);
            boolean more = first.integrate(
                    stateless ? null : states.first, element, new Feed(second, states, downstream));
            if (stateless) {
                return more;
            }
            return !states.stopped && (first.isGreedy() || more);
        }

        /** A gatherer with the default combiner can only run sequentially, and so can the pair. */
        private BinaryOperator<Object> joinCombiners() {
            if (!first.canCombine() || !second.canCombine()) {
                return Gatherer.defaultCombiner();
            }
            if (stateless) {
                return (left, right) -> null;
            }
            return (left, right) -> merge((BothStates) left, (BothStates) right);
        }

        /** Probe GatherCompose "combine": the result has stopped if the right-hand state has. */
        private BothStates merge(BothStates left, BothStates right) {
            BothStates merged = new BothStates(
                    first.merge(left.first, right.first), second.merge(left.second, right.second));
            merged.stopped = right.stopped;
            return merged;
        }

        /** The default finisher means no end-of-stream hook, which takes two parts without one. */
        private BiConsumer<Object, Gatherer.Downstream<? super Object>> joinFinishers() {
            if (!first.hasFinisher() && !second.hasFinisher()) {
                return Gatherer.defaultFinisher();
            }
            return this::finish;
        }

        /**
         * The first's end goes through the second's integrator, before the second's own end. Probe
         * GatherCompose "finisher alone": the second's end runs even if it has stopped.
         */
        private void finish(Object state, Gatherer.Downstream<? super Object> downstream) {
            BothStates states = states(state);
            first.finish(stateless ? null : states.first, new Feed(second, states, downstream));
            second.finish(stateless ? null : states.second, downstream);
        }

        /** Null without a state, whatever a caller passes, so that the parts see null. */
        private BothStates states(Object state) {
            return stateless ? null : (BothStates) state;
        }
    }
}
