/*
 *  Copyright 2014 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TRandom to java.util.Random,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.io.Serializable;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.StreamSupport;
import brolga.internal.Threads;

public class Random extends Object implements RandomGenerator, Serializable {
    /** Each thread's generator for {@link ThreadLocalRandom}, in a program with threads. */
    private static final class PerThread {
        static final ThreadLocal<Random> GENERATORS = ThreadLocal.withInitial(Random::new);
    }

    /** A stored gaussian value for nextGaussian() */
    private double storedGaussian;

    /** Whether storedGuassian value is valid */
    private boolean haveStoredGaussian;

    // Could be improved more efficiently for JS backend
    private long seed;

    public Random() {
        this((long) (Math.random() * ((1L << 48)) - 1));
    }

    // brolgac: calls setSeed so that a subclass's override sees the seed, as the JDK documents.
    @SuppressWarnings("this-escape")
    public Random(long seed) {
        setSeed(seed);
    }

    // brolgac: stores the three fields as given. It calls nothing that a subclass can override,
    // because Random.from's wrapper refuses setSeed, and it draws nothing.
    private Random(long seed, double storedGaussian, boolean haveStoredGaussian) {
        this.seed = seed;
        this.storedGaussian = storedGaussian;
        this.haveStoredGaussian = haveStoredGaussian;
    }

    public void setSeed(@SuppressWarnings("unused") long seed) {
        this.seed = (seed ^ 0x5DEECE66DL) & ((1L << 48) - 1);
        // brolgac: a new seed discards the stored second gaussian, as the JDK documents.
        haveStoredGaussian = false;
    }

    // brolgac: Random.from, with setSeed refused on the wrapper as the JDK documents.
    public static Random from(RandomGenerator generator) {
        if (generator instanceof Random random) {
            return random;
        }
        return new Wrapper(Objects.requireNonNull(generator));
    }

    private static final class Wrapper extends Random {
        private final RandomGenerator generator;

        // brolgac: the wrapper overrides every method that reads Random's own state, so that state
        // is left as a new object's fields. Making it asks nothing of the generator, as
        // tests/probes/RandomConstruction.java shows on the JVM.
        Wrapper(RandomGenerator generator) {
            super(0L, 0.0, false);
            this.generator = generator;
        }

        // brolgac: Random.from documents the exception; that it has no message and no cause is what
        // tests/probes/RandomFromWrapper.java prints on the JVM.
        @Override
        public void setSeed(long seed) {
            throw new UnsupportedOperationException();
        }

        @Override
        protected int next(int bits) {
            return generator.nextInt() >>> (32 - bits);
        }

        @Override
        public boolean isDeprecated() {
            return generator.isDeprecated();
        }

        @Override
        public int nextInt() {
            return generator.nextInt();
        }

        @Override
        public int nextInt(int bound) {
            return generator.nextInt(bound);
        }

        @Override
        public int nextInt(int origin, int bound) {
            return generator.nextInt(origin, bound);
        }

        @Override
        public long nextLong() {
            return generator.nextLong();
        }

        @Override
        public long nextLong(long bound) {
            return generator.nextLong(bound);
        }

        @Override
        public long nextLong(long origin, long bound) {
            return generator.nextLong(origin, bound);
        }

        @Override
        public boolean nextBoolean() {
            return generator.nextBoolean();
        }

        @Override
        public void nextBytes(byte[] bytes) {
            generator.nextBytes(bytes);
        }

        @Override
        public float nextFloat() {
            return generator.nextFloat();
        }

        @Override
        public float nextFloat(float bound) {
            return generator.nextFloat(bound);
        }

        @Override
        public float nextFloat(float origin, float bound) {
            return generator.nextFloat(origin, bound);
        }

        @Override
        public double nextDouble() {
            return generator.nextDouble();
        }

        @Override
        public double nextDouble(double bound) {
            return generator.nextDouble(bound);
        }

        @Override
        public double nextDouble(double origin, double bound) {
            return generator.nextDouble(origin, bound);
        }

        @Override
        public double nextGaussian() {
            return generator.nextGaussian();
        }

        @Override
        public double nextGaussian(double mean, double stddev) {
            return generator.nextGaussian(mean, stddev);
        }

        @Override
        public double nextExponential() {
            return generator.nextExponential();
        }

        @Override
        public IntStream ints() {
            return generator.ints();
        }

        @Override
        public IntStream ints(long streamSize) {
            return generator.ints(streamSize);
        }

        @Override
        public IntStream ints(int origin, int bound) {
            return generator.ints(origin, bound);
        }

        @Override
        public IntStream ints(long streamSize, int origin, int bound) {
            return generator.ints(streamSize, origin, bound);
        }

        @Override
        public LongStream longs() {
            return generator.longs();
        }

        @Override
        public LongStream longs(long streamSize) {
            return generator.longs(streamSize);
        }

        @Override
        public LongStream longs(long origin, long bound) {
            return generator.longs(origin, bound);
        }

        @Override
        public LongStream longs(long streamSize, long origin, long bound) {
            return generator.longs(streamSize, origin, bound);
        }

        @Override
        public DoubleStream doubles() {
            return generator.doubles();
        }

        @Override
        public DoubleStream doubles(long streamSize) {
            return generator.doubles(streamSize);
        }

        @Override
        public DoubleStream doubles(double origin, double bound) {
            return generator.doubles(origin, bound);
        }

        @Override
        public DoubleStream doubles(long streamSize, double origin, double bound) {
            return generator.doubles(streamSize, origin, bound);
        }
    }

    @Override
    public int nextInt() {
        return next(32);
    }

    @Override
    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("bound must be positive");
        }
        if ((bound & -bound) == bound) {
            return (int) ((bound * (long) next(31)) >> 31);
        }

        int bits;
        int val;
        do {
            bits = next(31);
            val = bits % bound;
        } while (bits - val + (bound - 1) < 0);
        return val;
    }

    protected int next(int bits) {
        if (Threads.cooperative()) {
            if (this instanceof ThreadLocalRandom) {
                return nextOfRunningThread(bits);
            }
        }
        return advance(bits);
    }

    // The arithmetic is apart from next() so that next() is not recursive and stays inlinable.
    private int advance(int bits) {
        var newSeed = (seed * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1);
        seed = newSeed;
        return (int) (newSeed >> (48 - bits));
    }

    @Override
    public long nextLong() {
        return ((long) next(32) << 32) + next(32);
    }

    // brolgac: the documented next(1) and four bytes per nextInt(), low byte first.
    @Override
    public boolean nextBoolean() {
        return next(1) != 0;
    }

    @Override
    public void nextBytes(byte[] bytes) {
        int i = 0;
        while (i < bytes.length) {
            int rnd = nextInt();
            for (int n = Math.min(bytes.length - i, Integer.BYTES); n > 0; n--) {
                bytes[i++] = (byte) rnd;
                rnd >>= Byte.SIZE;
            }
        }
    }

    @Override
    public float nextFloat() {
        return next(24) * 0x1p-24f;
    }

    @Override
    public double nextDouble() {
        return (((long) next(26) << 27) + next(27)) * 0x1p-53;
    }

    /**
     * Generate a random number with Gaussian distribution:
     * centered around 0 with a standard deviation of 1.0.
     */
    // brolgac: the documented polar method, inlined from TeaVM's RandomUtils.pairGaussian.
    @Override
    public double nextGaussian() {
        // The stored second value of a pair belongs to a thread too.
        if (Threads.cooperative()) {
            if (this instanceof ThreadLocalRandom) {
                return ofRunningThread().nextGaussian();
            }
        }
        if (haveStoredGaussian) {
            haveStoredGaussian = false;
            return storedGaussian;
        }
        double v1;
        double v2;
        double s;
        do {
            v1 = 2 * nextDouble() - 1;
            v2 = 2 * nextDouble() - 1;
            s = v1 * v1 + v2 * v2;
        } while (s >= 1 || s == 0);
        double multiplier = StrictMath.sqrt(-2 * StrictMath.log(s) / s);
        storedGaussian = v2 * multiplier;
        haveStoredGaussian = true;
        return v1 * multiplier;
    }

    private static int nextOfRunningThread(int bits) {
        return ofRunningThread().advance(bits);
    }

    private static Random ofRunningThread() {
        return PerThread.GENERATORS.get();
    }

    // brolgac: the sized streams are mapped ranges, so count() draws nothing, as on the JVM.
    // The bounded streams draw from nextInt(), nextLong() and nextDouble() and do not call an
    // override of the bounded methods (fixture RandomCalls).

    private static void checkSize(long streamSize) {
        if (streamSize < 0) {
            throw new IllegalArgumentException("size must be non-negative");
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

    // brolgac: every stream reports its size, Long.MAX_VALUE for the endless ones, as the JDK
    // documents them to be equivalent (fixture RandomStreamCharacteristics).
    @Override
    public IntStream ints() {
        return StreamSupport.__jrtDrawnInts(this::nextInt, Long.MAX_VALUE);
    }

    @Override
    public IntStream ints(long streamSize) {
        checkSize(streamSize);
        return StreamSupport.__jrtDrawnInts(this::nextInt, streamSize);
    }

    @Override
    public IntStream ints(long streamSize, int origin, int bound) {
        checkSize(streamSize);
        checkRange(origin, bound);
        return StreamSupport.__jrtDrawnInts(() -> RandomGenerator.super.nextInt(origin, bound), streamSize);
    }

    @Override
    public IntStream ints(int origin, int bound) {
        checkRange(origin, bound);
        // Not through the sized form, which a subclass may override: the JVM calls no override.
        return StreamSupport.__jrtDrawnInts(() -> RandomGenerator.super.nextInt(origin, bound), Long.MAX_VALUE);
    }

    @Override
    public LongStream longs() {
        return StreamSupport.__jrtDrawnLongs(this::nextLong, Long.MAX_VALUE);
    }

    @Override
    public LongStream longs(long streamSize) {
        checkSize(streamSize);
        return StreamSupport.__jrtDrawnLongs(this::nextLong, streamSize);
    }

    @Override
    public LongStream longs(long streamSize, long origin, long bound) {
        checkSize(streamSize);
        checkRange(origin, bound);
        return StreamSupport.__jrtDrawnLongs(() -> RandomGenerator.super.nextLong(origin, bound), streamSize);
    }

    @Override
    public LongStream longs(long origin, long bound) {
        checkRange(origin, bound);
        // Not through the sized form, which a subclass may override: the JVM calls no override.
        return StreamSupport.__jrtDrawnLongs(() -> RandomGenerator.super.nextLong(origin, bound), Long.MAX_VALUE);
    }

    @Override
    public DoubleStream doubles() {
        return StreamSupport.__jrtDrawnDoubles(this::nextDouble, Long.MAX_VALUE);
    }

    @Override
    public DoubleStream doubles(long streamSize) {
        checkSize(streamSize);
        return StreamSupport.__jrtDrawnDoubles(this::nextDouble, streamSize);
    }

    @Override
    public DoubleStream doubles(long streamSize, double origin, double bound) {
        checkSize(streamSize);
        checkRange(origin, bound);
        return StreamSupport.__jrtDrawnDoubles(() -> RandomGenerator.super.nextDouble(origin, bound), streamSize);
    }

    @Override
    public DoubleStream doubles(double origin, double bound) {
        checkRange(origin, bound);
        // Not through the sized form, which a subclass may override: the JVM calls no override.
        return StreamSupport.__jrtDrawnDoubles(() -> RandomGenerator.super.nextDouble(origin, bound), Long.MAX_VALUE);
    }
}
