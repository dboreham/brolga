package java.util.stream;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;

/**
 * An intermediate operation a program writes for {@link Stream#gather}. Pipelines run
 * sequentially, so combiner() is called only by a program that calls it.
 */
public interface Gatherer<T, A, R> {

    default Supplier<A> initializer() {
        return defaultInitializer();
    }

    Integrator<A, T, R> integrator();

    default BinaryOperator<A> combiner() {
        return defaultCombiner();
    }

    default BiConsumer<A, Downstream<? super R>> finisher() {
        return defaultFinisher();
    }

    default <RR> Gatherer<T, ?, RR> andThen(Gatherer<? super R, ?, ? extends RR> that) {
        Objects.requireNonNull(that);
        return new ComposedGatherer<>(this, that);
    }

    @SuppressWarnings("unchecked")
    static <A> Supplier<A> defaultInitializer() {
        return (Supplier<A>) GathererDefaults.INITIALIZER;
    }

    @SuppressWarnings("unchecked")
    static <A> BinaryOperator<A> defaultCombiner() {
        return (BinaryOperator<A>) GathererDefaults.COMBINER;
    }

    @SuppressWarnings("unchecked")
    static <A, R> BiConsumer<A, Downstream<? super R>> defaultFinisher() {
        return (BiConsumer<A, Downstream<? super R>>) (BiConsumer<?, ?>) GathererDefaults.FINISHER;
    }

    static <T, R> Gatherer<T, Void, R> ofSequential(Integrator<Void, T, R> integrator) {
        return new FactoryGatherer<>(defaultInitializer(), integrator, defaultCombiner(), defaultFinisher());
    }

    static <T, R> Gatherer<T, Void, R> ofSequential(
            Integrator<Void, T, R> integrator, BiConsumer<Void, Downstream<? super R>> finisher) {
        return new FactoryGatherer<>(defaultInitializer(), integrator, defaultCombiner(), finisher);
    }

    static <T, A, R> Gatherer<T, A, R> ofSequential(Supplier<A> initializer, Integrator<A, T, R> integrator) {
        return new FactoryGatherer<>(initializer, integrator, defaultCombiner(), defaultFinisher());
    }

    static <T, A, R> Gatherer<T, A, R> ofSequential(
            Supplier<A> initializer,
            Integrator<A, T, R> integrator,
            BiConsumer<A, Downstream<? super R>> finisher) {
        return new FactoryGatherer<>(initializer, integrator, defaultCombiner(), finisher);
    }

    static <T, R> Gatherer<T, Void, R> of(Integrator<Void, T, R> integrator) {
        return new FactoryGatherer<>(
                defaultInitializer(), integrator, GathererDefaults.stateless(), defaultFinisher());
    }

    static <T, R> Gatherer<T, Void, R> of(
            Integrator<Void, T, R> integrator, BiConsumer<Void, Downstream<? super R>> finisher) {
        return new FactoryGatherer<>(defaultInitializer(), integrator, GathererDefaults.stateless(), finisher);
    }

    static <T, A, R> Gatherer<T, A, R> of(
            Supplier<A> initializer,
            Integrator<A, T, R> integrator,
            BinaryOperator<A> combiner,
            BiConsumer<A, Downstream<? super R>> finisher) {
        return new FactoryGatherer<>(initializer, integrator, combiner, finisher);
    }

    /** The next stage of the pipeline, as a gatherer sees it. */
    @FunctionalInterface
    interface Downstream<T> {

        boolean push(T element);

        default boolean isRejecting() {
            return false;
        }
    }

    /** Takes one element. */
    @FunctionalInterface
    interface Integrator<A, T, R> {

        boolean integrate(A state, T element, Downstream<? super R> downstream);

        static <A, T, R> Integrator<A, T, R> of(Integrator<A, T, R> integrator) {
            return integrator;
        }

        static <A, T, R> Greedy<A, T, R> ofGreedy(Greedy<A, T, R> greedy) {
            return greedy;
        }

        /** An integrator that stops only when the downstream does, so its result is not read. */
        @FunctionalInterface
        interface Greedy<A, T, R> extends Integrator<A, T, R> {
        }
    }
}
