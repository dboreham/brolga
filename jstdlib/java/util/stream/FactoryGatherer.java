package java.util.stream;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;

/** What Gatherer.of and Gatherer.ofSequential return. */
final class FactoryGatherer<T, A, R> implements Gatherer<T, A, R> {
    private final Supplier<A> initializer;
    private final Integrator<A, T, R> integrator;
    private final BinaryOperator<A> combiner;
    private final BiConsumer<A, Downstream<? super R>> finisher;

    FactoryGatherer(
            Supplier<A> initializer,
            Integrator<A, T, R> integrator,
            BinaryOperator<A> combiner,
            BiConsumer<A, Downstream<? super R>> finisher) {
        this.initializer = Objects.requireNonNull(initializer);
        this.integrator = Objects.requireNonNull(integrator);
        this.combiner = Objects.requireNonNull(combiner);
        this.finisher = Objects.requireNonNull(finisher);
    }

    @Override
    public Supplier<A> initializer() {
        return initializer;
    }

    @Override
    public Integrator<A, T, R> integrator() {
        return integrator;
    }

    @Override
    public BinaryOperator<A> combiner() {
        return combiner;
    }

    @Override
    public BiConsumer<A, Downstream<? super R>> finisher() {
        return finisher;
    }
}
