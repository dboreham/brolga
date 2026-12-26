package java.util.stream;

import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;

/** The functions a gatherer has when it declares none, told apart by identity. */
final class GathererDefaults {
    private GathererDefaults() {
    }

    static final Supplier<Object> INITIALIZER = () -> null;

    static final BinaryOperator<Object> COMBINER = (a, b) -> {
        throw new UnsupportedOperationException("This combiner cannot be used!");
    };

    static final BiConsumer<Object, Gatherer.Downstream<Object>> FINISHER = (state, downstream) -> {
    };

    /** The combiner of a parallel gatherer without state. */
    static <A> BinaryOperator<A> stateless() {
        return (a, b) -> null;
    }
}
