import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator.SplittableGenerator;
import java.util.stream.BaseStream;
import java.util.stream.Stream;

/**
 * The values {@code SplittableRandom} gives for a seed, which programs store: every line must be
 * the JVM's. The samplers are left out (decision 0097), and so are parallel streams, whose values
 * on the JVM change with the number of processors.
 */
public class SplittableRandomValues {
    static long hash;

    static void add(long v) {
        hash = hash * 1_000_003 + v;
    }

    /** Every kind of draw and stream, folded into {@link #hash}. */
    static void everything(SplittableRandom r) {
        add(r.nextInt());
        add(r.nextLong());
        add(r.nextInt(1000));
        add(r.nextInt(1 << 20));
        add(r.nextInt((1 << 30) + 1));
        add(r.nextInt(-5, 100));
        add(r.nextInt(Integer.MIN_VALUE, Integer.MAX_VALUE));
        add(r.nextInt(-2_000_000_000, 2_000_000_000));
        add(r.nextLong(1000));
        add(r.nextLong(1L << 40));
        add(r.nextLong((1L << 62) + 1));
        add(r.nextLong(-5, 100));
        add(r.nextLong(Long.MIN_VALUE, Long.MAX_VALUE));
        add(r.nextLong(Long.MIN_VALUE + 3, Long.MAX_VALUE - 3));
        add(Double.doubleToLongBits(r.nextDouble()));
        add(Double.doubleToLongBits(r.nextDouble(9.75)));
        add(Double.doubleToLongBits(r.nextDouble(-7.5, 2.25)));
        add(Double.doubleToLongBits(r.nextDouble(-Double.MAX_VALUE, Double.MAX_VALUE)));
        add(Float.floatToIntBits(r.nextFloat()));
        add(Float.floatToIntBits(r.nextFloat(3.5f)));
        add(Float.floatToIntBits(r.nextFloat(-2f, 7f)));
        add(Float.floatToIntBits(r.nextFloat(-Float.MAX_VALUE, Float.MAX_VALUE)));
        add(r.nextBoolean() ? 1 : 2);
        for (int length : new int[] {0, 1, 7, 8, 11, 16}) {
            byte[] bytes = new byte[length];
            r.nextBytes(bytes);
            add(Arrays.hashCode(bytes));
        }
        add(Arrays.hashCode(r.ints(3).toArray()));
        add(Arrays.hashCode(r.ints().limit(3).toArray()));
        add(Arrays.hashCode(r.ints(3, -5, 17).toArray()));
        add(Arrays.hashCode(r.ints(-5, 17).limit(3).toArray()));
        add(Arrays.hashCode(r.ints(Integer.MIN_VALUE, Integer.MAX_VALUE).limit(3).toArray()));
        add(Arrays.hashCode(r.longs(3).toArray()));
        add(Arrays.hashCode(r.longs().limit(3).toArray()));
        add(Arrays.hashCode(r.longs(3, -100, 1000).toArray()));
        add(Arrays.hashCode(r.longs(-100, 1000).limit(3).toArray()));
        add(Arrays.hashCode(r.longs(Long.MIN_VALUE, Long.MAX_VALUE).limit(3).toArray()));
        add(Arrays.hashCode(r.doubles(3).toArray()));
        add(Arrays.hashCode(r.doubles().limit(3).toArray()));
        add(Arrays.hashCode(r.doubles(3, 2.5, 9.75).toArray()));
        add(Arrays.hashCode(r.doubles(2.5, 9.75).limit(3).toArray()));
        add(Arrays.hashCode(r.doubles(-Double.MAX_VALUE, Double.MAX_VALUE).limit(3).toArray()));
        add(Arrays.hashCode(r.equiDoubles(1, 2, true, true).limit(3).toArray()));
    }

    static void show(String label, SplittableGenerator g) {
        System.out.println(label + ": " + g.nextInt() + " " + g.nextLong() + " " + g.nextInt(1000) + " "
                + g.nextLong(-50, 50) + " " + g.nextDouble() + " " + g.nextFloat() + " " + g.nextBoolean());
    }

    /** Children of both kinds of split, several levels down, each drawing and splitting further. */
    static void tree(SplittableRandom r, int depth) {
        add(r.nextInt());
        add(r.nextLong());
        if (depth == 0) {
            return;
        }
        tree(r.split(), depth - 1);
        tree(new SplittableRandom(depth).split(r), depth - 1);
        add(r.nextLong());
    }

    static void splitStreams(String label, Stream<? extends Object> stream, SplittableRandom parent) {
        StringBuilder line = new StringBuilder(label);
        for (Object child : stream.limit(3).toList()) {
            line.append(' ').append(((SplittableGenerator) child).nextLong());
        }
        System.out.println(line.append(" then ").append(parent.nextLong()));
    }

    /** A source that names the calls made on it. */
    static final class Logging implements SplittableGenerator {
        final List<String> calls = new ArrayList<>();
        long next = 100;

        public long nextLong() {
            calls.add("nextLong");
            return next++;
        }

        public SplittableGenerator split() {
            calls.add("split");
            return this;
        }

        public SplittableGenerator split(SplittableGenerator source) {
            calls.add("split(source)");
            return this;
        }

        public Stream<SplittableGenerator> splits(long size) {
            calls.add("splits(n)");
            return Stream.empty();
        }

        public Stream<SplittableGenerator> splits(SplittableGenerator source) {
            calls.add("splits(source)");
            return Stream.empty();
        }

        public Stream<SplittableGenerator> splits(long size, SplittableGenerator source) {
            calls.add("splits(n, source)");
            return Stream.empty();
        }
    }

    /** How many steps a generator seeded with 7 has taken; asking takes one more. */
    static int position(SplittableRandom r) {
        long next = r.nextLong();
        SplittableRandom twin = new SplittableRandom(7);
        for (int i = 0; i < 1000; i++) {
            if (twin.nextLong() == next) {
                return i;
            }
        }
        return -1;
    }

    static void drawn(String label, java.util.function.Consumer<SplittableRandom> use) {
        SplittableRandom r = new SplittableRandom(7);
        use.accept(r);
        System.out.println(label + " drew " + position(r));
    }

    static void error(String label, Runnable call) {
        try {
            call.run();
            System.out.println(label + ": accepted");
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static void values() {
        for (long seed : new long[] {0, 1, 42, -1, Long.MIN_VALUE, Long.MAX_VALUE, 0x123456789abcdefL}) {
            SplittableRandom r = new SplittableRandom(seed);
            show("seed " + seed, r);
            SplittableRandom child = r.split();
            show("  child", child);
            show("  grandchild", child.split());
            SplittableRandom sourced = child.split(r);
            show("  from source", sourced);
            show("  its child", sourced.split());
            show("  from itself", sourced.split(sourced));
            show("  parent", r);
        }
        for (long seed = 0; seed < 300; seed++) {
            everything(new SplittableRandom(seed));
            everything(new SplittableRandom(seed * 0x5851f42d4c957f2dL).split().split());
            tree(new SplittableRandom(-seed), 4);
            if (seed % 50 == 49) {
                System.out.println("seeds up to " + seed + ": " + hash);
            }
        }
        System.out.println("ints " + Arrays.toString(new SplittableRandom(3).ints(4).toArray()));
        System.out.println("ints(o, b) " + Arrays.toString(new SplittableRandom(3).ints(-5, 17).limit(8).toArray()));
        System.out.println("longs(o, b) " + Arrays.toString(new SplittableRandom(3).longs(-100, 1000).limit(8).toArray()));
        System.out.println("doubles(o, b) " + Arrays.toString(new SplittableRandom(3).doubles(2.5, 9.75).limit(4).toArray()));
        byte[] bytes = new byte[11];
        new SplittableRandom(3).nextBytes(bytes);
        System.out.println("bytes " + Arrays.toString(bytes));
    }

    static void splitForms() {
        SplittableRandom r;
        r = new SplittableRandom(99);
        splitStreams("splits()", r.splits(), r);
        r = new SplittableRandom(99);
        splitStreams("splits(3)", r.splits(3), r);
        r = new SplittableRandom(99);
        splitStreams("rngs()", r.rngs(), r);
        r = new SplittableRandom(99);
        splitStreams("rngs(3)", r.rngs(3), r);
        r = new SplittableRandom(99);
        splitStreams("splits(source)", r.splits(new SplittableRandom(5)), r);
        r = new SplittableRandom(99);
        splitStreams("splits(3, source)", r.splits(3, new SplittableRandom(5)), r);

        Logging log = new Logging();
        SplittableRandom receiver = new SplittableRandom(7);
        show("from a logging source", receiver.split(log));
        System.out.println("calls " + log.calls + ", receiver at " + position(receiver));
        error("split(null)", () -> new SplittableRandom(1).split(null));
        error("splits(null)", () -> new SplittableRandom(1).splits((SplittableGenerator) null));
        error("splits(2, null)", () -> new SplittableRandom(1).splits(2, null));
        error("splits(-1, null)", () -> new SplittableRandom(1).splits(-1, null));
    }

    static void order() {
        SplittableRandom r = new SplittableRandom(7);
        var ints = r.ints(0, 1000).iterator();
        var longs = r.longs(-7, 700).iterator();
        var doubles = r.doubles(0, 3).iterator();
        System.out.println("iterators made, drawn " + position(r));
        System.out.println("in turn " + doubles.nextDouble() + " " + ints.nextInt() + " " + r.nextLong() + " "
                + longs.nextLong() + " " + ints.nextInt());
        System.out.println("asked " + ints.hasNext() + " " + r.nextInt() + " " + ints.nextInt() + " " + r.nextInt());

        drawn("ints(o, b) unused", g -> g.ints(0, 8));
        drawn("ints(o, b).limit(3)", g -> g.ints(0, 8).limit(3).toArray());
        drawn("longs(o, b).limit(3)", g -> g.longs(0, 8).limit(3).toArray());
        drawn("doubles(o, b).findFirst()", g -> g.doubles(0, 8).findFirst());
        drawn("ints(o, b).skip(2).limit(3)", g -> g.ints(0, 8).skip(2).limit(3).toArray());
        drawn("ints(10).skip(4)", g -> g.ints(10).skip(4).toArray());
        drawn("ints(10).count()", g -> g.ints(10).count());
        drawn("splits(10).count()", g -> g.splits(10).count());
        drawn("ints(10).anyMatch", g -> g.ints(10).anyMatch(x -> true));
        drawn("ints(o, b).takeWhile", g -> g.ints(0, 8).takeWhile(x -> false).toArray());
        drawn("flatMap", g -> g.ints(0, 8).flatMap(x -> java.util.stream.IntStream.of(x, x)).limit(3).toArray());
    }

    static void size(String label, BaseStream<?, ?> stream) {
        var split = stream.spliterator();
        System.out.println(label + ": " + split.getExactSizeIfKnown() + ", estimate " + split.estimateSize());
    }

    /** The streams without a size report {@code Long.MAX_VALUE}, so counting one draws nothing. */
    static void unsized() {
        SplittableRandom r = new SplittableRandom(7);
        size("ints()", r.ints());
        size("longs()", r.longs());
        size("doubles()", r.doubles());
        size("splits()", r.splits());
        size("splits(source)", r.splits(new SplittableRandom(1)));
        size("rngs()", r.rngs());
        size("ints().limit(5)", r.ints().limit(5));
        size("splits().limit(5)", r.splits().limit(5));
        System.out.println("counts " + r.ints().count() + " " + r.longs().count() + " " + r.doubles().count() + " "
                + r.ints(0, 8).count() + " " + r.longs(0, 8).count() + " " + r.doubles(0, 8).count() + " "
                + r.splits().count() + " " + r.splits(r).count() + " " + r.rngs().count());
        System.out.println("limited counts " + r.ints().limit(5).count() + " " + r.splits().limit(5).count());
        System.out.println("drawn by all of that " + position(r));

        drawn("ints().limit(3)", g -> g.ints().limit(3).toArray());
        drawn("longs().limit(3)", g -> g.longs().limit(3).toArray());
        drawn("doubles().limit(3)", g -> g.doubles().limit(3).toArray());
        drawn("ints().skip(2).limit(3)", g -> g.ints().skip(2).limit(3).toArray());
        drawn("ints().findFirst()", g -> g.ints().findFirst());
        drawn("splits().limit(3)", g -> g.splits().limit(3).toList());
        drawn("splits().skip(2).limit(1)", g -> g.splits().skip(2).limit(1).toList());
        drawn("splits(itself).limit(3)", g -> g.splits(g).limit(3).toList());
        System.out.println("limit(3) " + Arrays.toString(new SplittableRandom(3).ints().limit(3).toArray()) + " "
                + Arrays.toString(new SplittableRandom(3).longs().limit(3).toArray()) + " "
                + Arrays.toString(new SplittableRandom(3).doubles().limit(3).toArray()));
    }

    static void errors() {
        SplittableRandom e = new SplittableRandom(7);
        size("ints(o, b) size", e.ints(0, 8));
        size("longs(o, b) size", e.longs(0, 8));
        size("doubles(o, b) size", e.doubles(0, 8));
        for (long n : new long[] {-1, Long.MIN_VALUE}) {
            error("ints(" + n + ")", () -> e.ints(n));
            error("longs(" + n + ")", () -> e.longs(n));
            error("doubles(" + n + ")", () -> e.doubles(n));
            error("splits(" + n + ")", () -> e.splits(n));
            error("rngs(" + n + ")", () -> e.rngs(n));
            error("ints(" + n + ", 1, 1)", () -> e.ints(n, 1, 1));
            error("longs(" + n + ", 1, 1)", () -> e.longs(n, 1, 1));
            error("doubles(" + n + ", NaN, 1)", () -> e.doubles(n, Double.NaN, 1));
        }
        for (int[] p : new int[][] {{1, 1}, {2, 1}, {0, 1}, {Integer.MIN_VALUE, Integer.MAX_VALUE},
                {Integer.MAX_VALUE, Integer.MIN_VALUE}}) {
            String at = "(" + p[0] + ", " + p[1] + ")";
            error("ints" + at, () -> e.ints(p[0], p[1]));
            error("ints(0) " + at, () -> e.ints(0, p[0], p[1]));
            error("nextInt" + at, () -> e.nextInt(p[0], p[1]));
        }
        for (long[] p : new long[][] {{1, 1}, {2, 1}, {0, 1}, {Long.MIN_VALUE, Long.MAX_VALUE},
                {Long.MAX_VALUE, Long.MIN_VALUE}}) {
            String at = "(" + p[0] + ", " + p[1] + ")";
            error("longs" + at, () -> e.longs(p[0], p[1]));
            error("longs(0) " + at, () -> e.longs(0, p[0], p[1]));
            error("nextLong" + at, () -> e.nextLong(p[0], p[1]));
        }
        double inf = Double.POSITIVE_INFINITY, nan = Double.NaN, max = Double.MAX_VALUE;
        for (double[] p : new double[][] {{1, 1}, {2, 1}, {0, 1}, {nan, 1}, {0, nan}, {nan, nan}, {-inf, 1},
                {0, inf}, {-inf, inf}, {inf, inf}, {inf, 0}, {0, -inf}, {-0.0, 0.0}, {0.0, -0.0}, {-max, max},
                {0, Double.MIN_VALUE}}) {
            String at = "(" + p[0] + ", " + p[1] + ")";
            error("doubles" + at, () -> e.doubles(p[0], p[1]));
            error("doubles(0) " + at, () -> e.doubles(0, p[0], p[1]));
            error("nextDouble" + at, () -> e.nextDouble(p[0], p[1]));
        }
        error("nextInt(0)", () -> e.nextInt(0));
        error("nextLong(-1)", () -> e.nextLong(-1));
        error("nextDouble(NaN)", () -> e.nextDouble(nan));
        error("nextDouble(Infinity)", () -> e.nextDouble(inf));
        error("nextFloat(0)", () -> e.nextFloat(0));
        error("nextFloat(1, 1)", () -> e.nextFloat(1, 1));
        System.out.println("after the refusals " + e.nextLong());
    }

    public static void main(String[] args) {
        values();
        splitForms();
        order();
        unsized();
        errors();
    }
}
