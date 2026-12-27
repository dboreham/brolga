package java.util;

import java.util.random.RandomGenerator;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * A generator whose instances can be split into independent ones. The API does not fix the values
 * of a seeded sequence, but programs store seeds, so ints, longs and splits here are the JVM's
 * for the same seed, and with them everything computed from those (fixture
 * {@code SplittableRandomValues}). A parallel stream is left out: its values on a JVM change with
 * the number of processors.
 *
 * <p>The scheme is SplitMix, from Steele, Lea and Flood, "Fast splittable pseudorandom number
 * generators" (OOPSLA 2014): a state that grows by an odd step, mixed on output. Which published
 * mixer serves which draw was found by trying them against the JVM's output (probes
 * {@code WhichMixer} and {@code WhichStep} in {@code tests/probes}).
 *
 * <p>Threads take turns and switch only in blocking calls and callbacks, and the methods call
 * program code only through a {@code source} argument, so the state is one plain field.
 */
public final class SplittableRandom implements RandomGenerator, RandomGenerator.SplittableGenerator {
    /** The step of Vigna's splitmix64: 2^64 divided by the golden ratio, rounded to an odd number. */
    private static final long ROOT_STEP = 0x9e3779b97f4a7c15L;

    private long state;
    private final long step;

    public SplittableRandom(long seed) {
        this(seed, ROOT_STEP);
    }

    public SplittableRandom() {
        this(Double.doubleToRawLongBits(Math.random()) ^ System.nanoTime(), ROOT_STEP);
    }

    private SplittableRandom(long state, long step) {
        this.state = state;
        this.step = step;
    }

    private long advance() {
        state += step;
        return state;
    }

    /**
     * "Mix13" of David Stafford's "Better Bit Mixing" (2011), also the finalizer of Vigna's
     * public-domain {@code splitmix64.c}. Of the 14 mixers of that table it alone gives the JVM's
     * longs (probe {@code WhichMixer}).
     */
    private static long mix13(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    /**
     * The step of a split-off generator: the 64-bit finalizer of Appleby's public-domain
     * MurmurHash3, made odd, with every second bit flipped when neighbouring bits differ in fewer
     * than 24 places (probe {@code WhichStep}: 200,000 seeds). The count includes the highest bit
     * against a zero above it, which for an odd number cannot change the outcome.
     */
    private static long stepFrom(long draw) {
        long z = (draw ^ (draw >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        long odd = (z ^ (z >>> 33)) | 1;
        int changes = Long.bitCount(odd ^ (odd >>> 1));
        return changes < 24 ? odd ^ 0xaaaaaaaaaaaaaaaaL : odd;
    }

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

    @Override
    public SplittableRandom split() {
        // Two steps of this generator: the first is the child's state after mixing, the second
        // goes into the child's step unmixed (probe WhichStep).
        long childState = nextLong();
        return new SplittableRandom(childState, stepFrom(advance()));
    }

    @Override
    public SplittableRandom split(SplittableGenerator source) {
        // The JVM's message for a null source is the VM's own for a nextLong() call on it (probe
        // SplittableSplits), which a call here would not produce.
        if (source == null) {
            throw new NullPointerException("Cannot invoke \"java.util.random."
                    + "RandomGenerator$SplittableGenerator.nextLong()\" because \"source\" is null");
        }
        // Two longs of the source and nothing else of it or of this generator (same probe).
        long childState = source.nextLong();
        long stepDraw = source.nextLong();
        return new SplittableRandom(childState, stepFrom(stepDraw));
    }

    @Override
    public int nextInt() {
        // The high half of Stafford's "Mix04" (probe WhichMixer). That mixer ends in
        // z ^= z >>> 32, which cannot change the high half, so the step is not here.
        long z = advance();
        z = (z ^ (z >>> 33)) * 0x62a9d9ed799705f5L;
        z = (z ^ (z >>> 28)) * 0xcb24d0a5c88c35b3L;
        return (int) (z >>> 32);
    }

    @Override
    public long nextLong() {
        return mix13(advance());
    }

    @Override
    public void nextBytes(byte[] bytes) {
        SplittableGenerator.super.nextBytes(bytes);
    }

    @Override
    public Stream<SplittableGenerator> splits() {
        return splits(this);
    }

    @Override
    public Stream<SplittableGenerator> splits(long streamSize) {
        return splits(streamSize, this);
    }

    @Override
    public Stream<SplittableGenerator> splits(SplittableGenerator source) {
        return splits(Long.MAX_VALUE, source);
    }

    @Override
    public Stream<SplittableGenerator> splits(long streamSize, SplittableGenerator source) {
        checkSize(streamSize);
        Objects.requireNonNull(source, "source should be non-null");
        return StreamSupport.<SplittableGenerator>__jrtDrawn(() -> split(source), streamSize);
    }

    @Override
    public IntStream ints(long streamSize) {
        checkSize(streamSize);
        return StreamSupport.__jrtDrawnInts(this::nextInt, streamSize);
    }

    @Override
    public IntStream ints() {
        return ints(Long.MAX_VALUE);
    }

    @Override
    public IntStream ints(long streamSize, int randomNumberOrigin, int randomNumberBound) {
        checkSize(streamSize);
        checkRange(randomNumberOrigin, randomNumberBound);
        return StreamSupport.__jrtDrawnInts(
                () -> nextInt(randomNumberOrigin, randomNumberBound), streamSize);
    }

    @Override
    public IntStream ints(int randomNumberOrigin, int randomNumberBound) {
        return ints(Long.MAX_VALUE, randomNumberOrigin, randomNumberBound);
    }

    @Override
    public LongStream longs(long streamSize) {
        checkSize(streamSize);
        return StreamSupport.__jrtDrawnLongs(this::nextLong, streamSize);
    }

    @Override
    public LongStream longs() {
        return longs(Long.MAX_VALUE);
    }

    @Override
    public LongStream longs(long streamSize, long randomNumberOrigin, long randomNumberBound) {
        checkSize(streamSize);
        checkRange(randomNumberOrigin, randomNumberBound);
        return StreamSupport.__jrtDrawnLongs(
                () -> nextLong(randomNumberOrigin, randomNumberBound), streamSize);
    }

    @Override
    public LongStream longs(long randomNumberOrigin, long randomNumberBound) {
        return longs(Long.MAX_VALUE, randomNumberOrigin, randomNumberBound);
    }

    @Override
    public DoubleStream doubles(long streamSize) {
        checkSize(streamSize);
        return StreamSupport.__jrtDrawnDoubles(this::nextDouble, streamSize);
    }

    @Override
    public DoubleStream doubles() {
        return doubles(Long.MAX_VALUE);
    }

    @Override
    public DoubleStream doubles(long streamSize, double randomNumberOrigin,
            double randomNumberBound) {
        checkSize(streamSize);
        checkRange(randomNumberOrigin, randomNumberBound);
        return StreamSupport.__jrtDrawnDoubles(
                () -> nextDouble(randomNumberOrigin, randomNumberBound), streamSize);
    }

    @Override
    public DoubleStream doubles(double randomNumberOrigin, double randomNumberBound) {
        return doubles(Long.MAX_VALUE, randomNumberOrigin, randomNumberBound);
    }
}
