package java.util.random;

import java.security.SecureRandom;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.SplittableRandom;
import java.util.function.Supplier;

/**
 * The algorithm names {@link RandomGenerator#of} accepts. Every name the JDK lists is here; one
 * whose class this library does not have throws {@link UnsupportedOperationException} where the
 * JDK returns a generator.
 */
final class RandomAlgorithms {
    /**
     * A name, what makes its generator, and the generator interface its class implements. The
     * interface is a class literal and not an enum of the library's: a program that reaches the
     * {@code values()} of enums, as one with an {@code EnumSet} does, links something of every
     * library enum, whether or not it uses random numbers.
     */
    private record Algorithm(String name, Supplier<RandomGenerator> factory,
            Class<? extends RandomGenerator> type) {
    }

    private static final String DEFAULT = "L32X64MixRandom";

    private static final List<Algorithm> ALGORITHMS = List.of(
            new Algorithm("L128X1024MixRandom", missing("L128X1024MixRandom"),
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("L128X128MixRandom", missing("L128X128MixRandom"),
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("L128X256MixRandom", missing("L128X256MixRandom"),
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("L32X64MixRandom", missing("L32X64MixRandom"),
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("L64X1024MixRandom", missing("L64X1024MixRandom"),
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("L64X128MixRandom", missing("L64X128MixRandom"),
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("L64X128StarStarRandom", missing("L64X128StarStarRandom"),
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("L64X256MixRandom", missing("L64X256MixRandom"),
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("Random", Random::new, RandomGenerator.class),
            new Algorithm("SecureRandom", SecureRandom::new, RandomGenerator.class),
            new Algorithm("SplittableRandom", SplittableRandom::new,
                    RandomGenerator.SplittableGenerator.class),
            new Algorithm("Xoroshiro128PlusPlus", missing("Xoroshiro128PlusPlus"),
                    RandomGenerator.StreamableGenerator.class),
            new Algorithm("Xoshiro256PlusPlus", missing("Xoshiro256PlusPlus"),
                    RandomGenerator.StreamableGenerator.class));

    private RandomAlgorithms() {
    }

    static RandomGenerator of(String name) {
        return find(name).factory().get();
    }

    static RandomGenerator.StreamableGenerator streamable(String name) {
        Algorithm algorithm = find(name);
        boolean streamable =
                RandomGenerator.StreamableGenerator.class.isAssignableFrom(algorithm.type());
        requireInterface(streamable, name, "StreamableGenerator");
        return (RandomGenerator.StreamableGenerator) algorithm.factory().get();
    }

    static RandomGenerator.SplittableGenerator splittable(String name) {
        Algorithm algorithm = find(name);
        boolean splittable =
                RandomGenerator.SplittableGenerator.class.isAssignableFrom(algorithm.type());
        requireInterface(splittable, name, "SplittableGenerator");
        return (RandomGenerator.SplittableGenerator) algorithm.factory().get();
    }

    private static Algorithm find(String name) {
        Objects.requireNonNull(name);
        for (Algorithm algorithm : ALGORITHMS) {
            if (algorithm.name().equals(name)) {
                return algorithm;
            }
        }
        throw new IllegalArgumentException(
                "No implementation of the random number generator algorithm \"" + name
                        + "\" is available");
    }

    private static void requireInterface(boolean has, String name, String kind) {
        if (!has) {
            throw new IllegalArgumentException(
                    "The random number generator algorithm \"" + name
                            + "\" is not implemented with the interface \"" + kind + "\"");
        }
    }

    static RandomGenerator defaultGenerator() {
        return of(DEFAULT);
    }

    private static Supplier<RandomGenerator> missing(String name) {
        return () -> {
            throw new UnsupportedOperationException(
                    "The random number generator algorithm \"" + name
                            + "\" has no implementation in this library");
        };
    }
}
