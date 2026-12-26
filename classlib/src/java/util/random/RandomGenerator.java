/*
 *  Copyright 2023 ihromant.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TRandomGenerator to java.util.random.RandomGenerator,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.random;

import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

public interface RandomGenerator {
    /** The generator for an algorithm name; see {@link RandomAlgorithms} for the names it has. */
    static RandomGenerator of(String name) {
        return RandomAlgorithms.of(name);
    }

    static RandomGenerator getDefault() {
        return RandomAlgorithms.defaultGenerator();
    }

    default boolean isDeprecated() {
        return false;
    }

    default boolean nextBoolean() {
        return nextInt() < 0;
    }

    // brolgac: eight bytes per nextLong(), low byte first, as the JDK's default fills them.
    default void nextBytes(byte[] bytes) {
        int i = 0;
        while (i < bytes.length) {
            long rnd = nextLong();
            for (int n = Math.min(bytes.length - i, Long.BYTES); n > 0; n--) {
                bytes[i++] = (byte) rnd;
                rnd >>= Byte.SIZE;
            }
        }
    }

    default float nextFloat() {
        return (nextInt() >>> 8) * 0x1.0p-24f;
    }

    default float nextFloat(float bound) {
        checkBound(bound);
        float res = nextFloat() * bound;
        if (res >= bound) {
            res = Math.nextDown(bound);
        }
        return res;
    }

    default float nextFloat(float origin, float bound) {
        checkRange(origin, bound);
        // brolgac: a width that overflows is computed at half scale, bit for bit as the JDK does.
        float res = bound - origin < Float.POSITIVE_INFINITY
                ? nextFloat() * (bound - origin) + origin
                : (nextFloat() * (0.5f * bound - 0.5f * origin) + 0.5f * origin) * 2.0f;
        if (res >= bound) {
            res = Math.nextDown(bound);
        }
        return res;
    }

    default double nextDouble() {
        return (nextLong() >>> 11) * 0x1.0p-53;
    }

    default double nextDouble(double bound) {
        checkBound(bound);
        double res = nextDouble() * bound;
        if (res >= bound) {
            res = Math.nextDown(bound);
        }
        return res;
    }

    default double nextDouble(double origin, double bound) {
        checkRange(origin, bound);
        double res = bound - origin < Double.POSITIVE_INFINITY
                ? nextDouble() * (bound - origin) + origin
                : (nextDouble() * (0.5 * bound - 0.5 * origin) + 0.5 * origin) * 2.0;
        if (res >= bound) {
            res = Math.nextDown(bound);
        }
        return res;
    }

    default int nextInt() {
        return (int) (nextLong() >>> 32);
    }

    default int nextInt(int bound) {
        checkBound(bound);
        return boundedInt(this, nextInt(), 0, bound);
    }

    default int nextInt(int origin, int bound) {
        checkRange(origin, bound);
        return boundedInt(this, nextInt(), origin, bound);
    }

    long nextLong();

    default long nextLong(long bound) {
        checkBound(bound);
        return boundedLong(this, nextLong(), 0, bound);
    }

    default long nextLong(long origin, long bound) {
        checkRange(origin, bound);
        return boundedLong(this, nextLong(), origin, bound);
    }

    // brolgac: McFarland's modified ziggurat. The values are not the JVM's for the same generator;
    // the distribution is.
    default double nextGaussian() {
        return Ziggurat.gaussian(this);
    }

    // brolgac: scales the ziggurat directly, so an override of nextGaussian() is not consulted, as
    // on the JVM.
    default double nextGaussian(double mean, double stddev) {
        if (stddev < 0.0) {
            throw new IllegalArgumentException("standard deviation must be non-negative");
        }
        return mean + stddev * Ziggurat.gaussian(this);
    }

    default double nextExponential() {
        return Ziggurat.exponential(this);
    }

    default DoubleStream equiDoubles(double left, double right, boolean isLeftIncluded,
            boolean isRightIncluded) {
        EquidistantDoubles doubles = EquidistantDoubles.between(left, right, isLeftIncluded,
                isRightIncluded);
        return DoubleStream.generate(() -> doubles.next(this));
    }

    // brolgac: the streams. A sized one is an unsized stream cut off after streamSize values, so
    // count() draws them all. Random overrides these with sized streams.

    default IntStream ints() {
        return IntStream.generate(this::nextInt);
    }

    default IntStream ints(long streamSize) {
        checkSize(streamSize);
        return IntStream.generate(this::nextInt).limit(streamSize);
    }

    default IntStream ints(int origin, int bound) {
        checkRange(origin, bound);
        return IntStream.generate(() -> nextInt(origin, bound));
    }

    default IntStream ints(long streamSize, int origin, int bound) {
        checkSize(streamSize);
        checkRange(origin, bound);
        return IntStream.generate(() -> nextInt(origin, bound)).limit(streamSize);
    }

    default LongStream longs() {
        return LongStream.generate(this::nextLong);
    }

    default LongStream longs(long streamSize) {
        checkSize(streamSize);
        return LongStream.generate(this::nextLong).limit(streamSize);
    }

    default LongStream longs(long origin, long bound) {
        checkRange(origin, bound);
        return LongStream.generate(() -> nextLong(origin, bound));
    }

    default LongStream longs(long streamSize, long origin, long bound) {
        checkSize(streamSize);
        checkRange(origin, bound);
        return LongStream.generate(() -> nextLong(origin, bound)).limit(streamSize);
    }

    default DoubleStream doubles() {
        return DoubleStream.generate(this::nextDouble);
    }

    default DoubleStream doubles(long streamSize) {
        checkSize(streamSize);
        return DoubleStream.generate(this::nextDouble).limit(streamSize);
    }

    default DoubleStream doubles(double origin, double bound) {
        checkRange(origin, bound);
        return DoubleStream.generate(() -> nextDouble(origin, bound));
    }

    default DoubleStream doubles(long streamSize, double origin, double bound) {
        checkSize(streamSize);
        checkRange(origin, bound);
        return DoubleStream.generate(() -> nextDouble(origin, bound)).limit(streamSize);
    }

    // brolgac: the sub-interfaces for generators that can make others. Only SplittableRandom
    // implements them here; the names `of` accepts are in RandomAlgorithms.

    interface StreamableGenerator extends RandomGenerator {
        static StreamableGenerator of(String name) {
            return RandomAlgorithms.streamable(name);
        }

        Stream<RandomGenerator> rngs();

        default Stream<RandomGenerator> rngs(long streamSize) {
            checkSize(streamSize);
            return rngs().limit(streamSize);
        }
    }

    interface SplittableGenerator extends StreamableGenerator {
        static SplittableGenerator of(String name) {
            return RandomAlgorithms.splittable(name);
        }

        SplittableGenerator split();

        SplittableGenerator split(SplittableGenerator source);

        default Stream<SplittableGenerator> splits() {
            return splits(this);
        }

        Stream<SplittableGenerator> splits(long streamSize);

        Stream<SplittableGenerator> splits(SplittableGenerator source);

        Stream<SplittableGenerator> splits(long streamSize, SplittableGenerator source);

        @Override
        default Stream<RandomGenerator> rngs() {
            return splits().map(generator -> generator);
        }

        @Override
        default Stream<RandomGenerator> rngs(long streamSize) {
            return splits(streamSize).map(generator -> generator);
        }
    }

    private static void checkSize(long streamSize) {
        if (streamSize < 0) {
            throw new IllegalArgumentException("size must be non-negative");
        }
    }

    private static int boundedInt(RandomGenerator rng, int r, int origin, int bound) {
        // Wraps to zero or below when the width doesn't fit, apart from the power of two 2^31.
        int width = bound - origin;
        // A power of two takes the low bits of the draw (BoundedProbe, "[0,8)").
        if ((width & width - 1) == 0) {
            return origin + (r & width - 1);
        }
        if (width > 0) {
            // Draws count without their lowest bit. Those from the largest multiple of the width
            // on are in an incomplete block and are drawn again (LibBoundedLimitProbe).
            int limit = Integer.MAX_VALUE / width * width;
            int value = r >>> 1;
            while (value >= limit) {
                value = rng.nextInt() >>> 1;
            }
            return origin + value % width;
        }
        // A width that doesn't fit: the draw itself has to be in the range (BoundedProbe).
        int value = r;
        while (value < origin || value >= bound) {
            value = rng.nextInt();
        }
        return value;
    }

    private static long boundedLong(RandomGenerator rng, long r, long origin, long bound) {
        // As boundedInt, with long draws.
        long width = bound - origin;
        if ((width & width - 1) == 0) {
            return origin + (r & width - 1);
        }
        if (width > 0) {
            long limit = Long.MAX_VALUE / width * width;
            long value = r >>> 1;
            while (value >= limit) {
                value = rng.nextLong() >>> 1;
            }
            return origin + value % width;
        }
        long value = r;
        while (value < origin || value >= bound) {
            value = rng.nextLong();
        }
        return value;
    }

    private static void checkBound(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("bound must be positive");
        }
    }

    private static void checkBound(long bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("bound must be positive");
        }
    }

    private static void checkBound(double bound) {
        if (!(bound > 0.0 && bound < Double.POSITIVE_INFINITY)) {
            throw new IllegalArgumentException("bound must be finite and positive");
        }
    }

    private static void checkRange(int origin, int bound) {
        if (origin >= bound) {
            throw new IllegalArgumentException("bound must be greater than origin");
        }
    }

    private static void checkRange(long origin, long bound) {
        if (origin >= bound) {
            throw new IllegalArgumentException("bound must be greater than origin");
        }
    }

    private static void checkRange(double origin, double bound) {
        if (!Double.isFinite(origin) || !Double.isFinite(bound) || origin >= bound) {
            throw new IllegalArgumentException("bound must be greater than origin");
        }
    }
}
