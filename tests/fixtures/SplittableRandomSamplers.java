import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/**
 * The samplers of {@code SplittableRandom}. This program checks the quality of the draws and
 * prints no generated value: each line says {@code pass} or {@code FAIL} with the statistic, and
 * every line is the same on the JVM and here. The values a seed gives are compared by
 * {@code SplittableRandomValues}; {@code nextGaussian} and {@code nextExponential} differ from the
 * JVM's on purpose (decision 0097), so their distribution is what is checked. The seeds are fixed,
 * so a run is deterministic. The limits are five or more standard deviations, so a correct
 * generator fails a check with probability under 1e-5 for the whole program, and the JVM passing
 * is the evidence that the limits are fair.
 *
 * <p>Also checked exactly: equal seeds give equal sequences, a stream gives the values the
 * matching method gives, a split leaves the same state behind on every run, and the exceptions.
 */
public class SplittableRandomSamplers {
    /**
     * The divisor of every sample count below. A test that collects on every allocation sets it
     * higher, since a run's time grows with the number of draws. Each check compares a z-score
     * or a chi-square score to a fixed limit, so a smaller count keeps its meaning: at the
     * largest divisor the tests use, the rarest bin of the widest chi-square test (4096 bins) still
     * expects 30 draws, far over the 5 a chi-square approximation needs, and a counter or a
     * moment is still checked over tens of thousands of draws.
     */
    static final int DIVISOR =
            Integer.parseInt(System.getenv().getOrDefault("SAMPLE_DIVISOR", "1"));
    static final int N = (1 << 18) / DIVISOR;

    static void report(String label, boolean ok, String detail) {
        System.out.println(label + ": " + (ok ? "pass" : "FAIL " + detail));
    }

    /** z-score of a count out of n draws with success probability p. */
    static double countZ(long count, long n, double p) {
        return (count - n * p) / Math.sqrt(n * p * (1 - p));
    }

    static void check(String label, double z, double limit) {
        report(label, Math.abs(z) <= limit, "z=" + z);
    }

    /** Wilson-Hilferty z-score of a chi-square statistic with df degrees of freedom. */
    static double chiZ(double stat, int df) {
        double v = 2.0 / (9.0 * df);
        return (Math.cbrt(stat / df) - (1 - v)) / Math.sqrt(v);
    }

    static double uniformChiZ(long[] counts, long n) {
        double expected = (double) n / counts.length;
        double stat = 0;
        for (long c : counts) {
            stat += (c - expected) * (c - expected) / expected;
        }
        return chiZ(stat, counts.length - 1);
    }

    static void bitBalance(String label, RandomGenerator rng, boolean wide) {
        int bits = wide ? 64 : 32;
        long[] ones = new long[bits];
        for (int i = 0; i < N; i++) {
            long v = wide ? rng.nextLong() : rng.nextInt() & 0xffffffffL;
            for (int b = 0; b < bits; b++) {
                ones[b] += (v >>> b) & 1;
            }
        }
        double worst = 0;
        for (int b = 0; b < bits; b++) {
            worst = Math.max(worst, Math.abs(countZ(ones[b], N, 0.5)));
        }
        check(label, worst, 5.5);
    }

    static double correlationZ(double[] xs, double[] ys) {
        int n = xs.length;
        double mx = 0, my = 0;
        for (int i = 0; i < n; i++) {
            mx += xs[i];
            my += ys[i];
        }
        mx /= n;
        my /= n;
        double sxy = 0, sxx = 0, syy = 0;
        for (int i = 0; i < n; i++) {
            sxy += (xs[i] - mx) * (ys[i] - my);
            sxx += (xs[i] - mx) * (xs[i] - mx);
            syy += (ys[i] - my) * (ys[i] - my);
        }
        return sxy / Math.sqrt(sxx * syy) * Math.sqrt(n);
    }

    static void bits() {
        bitBalance("bits of nextLong", new SplittableRandom(20261221L), true);
        bitBalance("bits of nextInt", new SplittableRandom(20261222L), false);
        SplittableRandom r = new SplittableRandom(20261223L);
        long[] bytes = new long[256];
        byte[] buf = new byte[1 << 20];
        r.nextBytes(buf);
        for (byte b : buf) {
            bytes[b & 0xff]++;
        }
        check("nextBytes values", uniformChiZ(bytes, buf.length), 4.9);
        boolean lengths = true;
        for (int len = 0; len < 20; len++) {
            byte[] odd = new byte[len];
            Arrays.fill(odd, (byte) 0);
            r.nextBytes(odd);
            int zeros = 0;
            for (byte b : odd) {
                zeros += b == 0 ? 1 : 0;
            }
            lengths &= zeros < Math.max(4, len / 2 + 1);
        }
        report("nextBytes of every length", lengths, "too many zeros");
        int heads = 0;
        for (int i = 0; i < N; i++) {
            heads += r.nextBoolean() ? 1 : 0;
        }
        check("nextBoolean", countZ(heads, N, 0.5), 5.0);
    }

    static void bounded() {
        SplittableRandom r = new SplittableRandom(20261224L);
        for (int bound : new int[] {2, 10, 1000, 4096}) {
            long[] counts = new long[bound];
            int n = 1_000_000 / DIVISOR;
            for (int i = 0; i < n; i++) {
                counts[r.nextInt(bound)]++;
            }
            check("nextInt(" + bound + ") bins", uniformChiZ(counts, n), 4.9);
        }
        long[] shifted = new long[7];
        for (int i = 0; i < 700_000 / DIVISOR; i++) {
            int v = r.nextInt(-3, 4);
            shifted[v + 3]++;
        }
        check("nextInt(-3, 4) bins", uniformChiZ(shifted, 700_000 / DIVISOR), 4.9);

        boolean inRange = true;
        for (int i = 0; i < N; i++) {
            int a = r.nextInt(Integer.MIN_VALUE, Integer.MAX_VALUE);
            long b = r.nextLong(Long.MIN_VALUE + 1, Long.MAX_VALUE);
            inRange &= a < Integer.MAX_VALUE && b < Long.MAX_VALUE && b >= Long.MIN_VALUE + 1;
        }
        report("wide ranges stay inside", inRange, "outside");

        long bound = 3L << 61;
        double mean = 0;
        boolean below = true;
        for (int i = 0; i < N; i++) {
            long v = r.nextLong(bound);
            below &= v >= 0 && v < bound;
            mean += (double) v / bound;
        }
        mean /= N;
        report("nextLong(3 * 2^61) range", below, "outside");
        check("nextLong(3 * 2^61) mean", (mean - 0.5) / Math.sqrt(1.0 / 12 / N), 5.0);
        long[] top = new long[3];
        for (int i = 0; i < 300_000; i++) {
            top[(int) (r.nextLong(bound) >>> 61)]++;
        }
        check("nextLong(3 * 2^61) thirds", uniformChiZ(top, 300_000), 4.9);

        long[] lo = new long[100];
        for (int i = 0; i < 500_000; i++) {
            long v = r.nextLong(1_000_000_007L, 1_000_000_107L);
            lo[(int) (v - 1_000_000_007L)]++;
        }
        check("nextLong(origin, bound) bins", uniformChiZ(lo, 500_000), 4.9);
    }

    static void reals() {
        SplittableRandom r = new SplittableRandom(20261225L);
        double sum = 0, square = 0;
        boolean inRange = true;
        double[] xs = new double[N], ys = new double[N];
        for (int i = 0; i < N; i++) {
            double d = r.nextDouble();
            inRange &= d >= 0.0 && d < 1.0;
            sum += d;
            square += (d - 0.5) * (d - 0.5);
            xs[i] = d;
        }
        report("nextDouble range", inRange, "outside");
        check("nextDouble mean", (sum / N - 0.5) / Math.sqrt(1.0 / 12 / N), 5.0);
        // The variance of (d - 0.5)^2 is 1/80 - 1/144.
        check("nextDouble variance", (square / N - 1.0 / 12) / Math.sqrt((1.0 / 80 - 1.0 / 144) / N), 5.0);
        System.arraycopy(xs, 1, ys, 0, N - 1);
        ys[N - 1] = r.nextDouble();
        check("nextDouble neighbours", correlationZ(xs, ys), 5.0);
        long[] cells = new long[256];
        for (int i = 0; i < 1_000_000; i++) {
            cells[r.nextInt(16) * 16 + r.nextInt(16)]++;
        }
        check("pairs of nextInt(16)", uniformChiZ(cells, 1_000_000), 4.9);

        double fsum = 0;
        boolean fRange = true;
        for (int i = 0; i < N; i++) {
            float f = r.nextFloat();
            fRange &= f >= 0f && f < 1f;
            fsum += f;
        }
        report("nextFloat range", fRange, "outside");
        check("nextFloat mean", (fsum / N - 0.5) / Math.sqrt(1.0 / 12 / N), 5.0);

        double lo = -7.5, hi = 2.25, rsum = 0;
        boolean rRange = true;
        for (int i = 0; i < N; i++) {
            double d = r.nextDouble(lo, hi);
            rRange &= d >= lo && d < hi;
            rsum += d;
        }
        report("nextDouble(origin, bound) range", rRange, "outside");
        check("nextDouble(origin, bound) mean", (rsum / N - (lo + hi) / 2) / ((hi - lo) / Math.sqrt(12.0 * N)), 5.0);

        double g1 = 0, g2 = 0, g4 = 0, e1 = 0;
        for (int i = 0; i < N; i++) {
            double g = r.nextGaussian();
            g1 += g;
            g2 += g * g;
            g4 += g * g * g * g;
            e1 += r.nextExponential();
        }
        check("nextGaussian mean", g1 / N * Math.sqrt(N), 5.0);
        check("nextGaussian second moment", (g2 / N - 1) / Math.sqrt(2.0 / N), 5.0);
        check("nextGaussian fourth moment", (g4 / N - 3) / Math.sqrt(96.0 / N), 5.0);
        check("nextExponential mean", (e1 / N - 1) * Math.sqrt(N), 5.0);
        double s1 = 0;
        for (int i = 0; i < N; i++) {
            s1 += r.nextGaussian(10, 3);
        }
        check("nextGaussian(10, 3) mean", (s1 / N - 10) / (3 / Math.sqrt(N)), 5.0);
    }

    static void splitting() {
        SplittableRandom parent = new SplittableRandom(20261226L);
        SplittableRandom child = parent.split();
        long[] seen = new long[1 << 17];
        for (int i = 0; i < seen.length; i++) {
            seen[i] = parent.nextLong();
        }
        Arrays.sort(seen);
        boolean overlap = false;
        for (int i = 0; i < 1000; i++) {
            overlap |= Arrays.binarySearch(seen, child.nextLong()) >= 0;
        }
        report("a child does not repeat its parent", !overlap, "values shared");

        double[] xs = new double[N], ys = new double[N];
        SplittableRandom a = new SplittableRandom(20261227L);
        SplittableRandom b = a.split();
        for (int i = 0; i < N; i++) {
            xs[i] = a.nextDouble();
            ys[i] = b.nextDouble();
        }
        check("parent against child", correlationZ(xs, ys), 5.5);

        SplittableRandom deep = new SplittableRandom(20261228L);
        SplittableRandom c1 = deep.split().split().split();
        for (int i = 0; i < N; i++) {
            xs[i] = deep.nextDouble();
            ys[i] = c1.nextDouble();
        }
        check("parent against a split of splits", correlationZ(xs, ys), 5.5);

        List<SplittableRandom> siblings = new SplittableRandom(20261229L).splits(8)
                .map(g -> (SplittableRandom) g).toList();
        double worst = 0;
        double[][] draws = new double[8][1 << 15];
        for (int s = 0; s < 8; s++) {
            for (int i = 0; i < draws[s].length; i++) {
                draws[s][i] = siblings.get(s).nextDouble();
            }
        }
        for (int s = 0; s < 8; s++) {
            for (int t = s + 1; t < 8; t++) {
                worst = Math.max(worst, Math.abs(correlationZ(draws[s], draws[t])));
            }
        }
        check("eight siblings pairwise", worst, 5.7);
        long[] merged = new long[16];
        for (int i = 0; i < 1 << 17; i++) {
            merged[siblings.get(i & 7).nextInt(16)]++;
        }
        check("eight siblings interleaved", uniformChiZ(merged, 1 << 17), 4.9);

        // A long chain of splits, each taken from the previous, still gives balanced bits.
        SplittableRandom chain = new SplittableRandom(20261230L);
        long[] ones = new long[64];
        for (int i = 0; i < 1 << 14; i++) {
            chain = chain.split();
            long v = chain.nextLong();
            for (int bit = 0; bit < 64; bit++) {
                ones[bit] += (v >>> bit) & 1;
            }
        }
        double w = 0;
        for (int bit = 0; bit < 64; bit++) {
            w = Math.max(w, Math.abs(countZ(ones[bit], 1 << 14, 0.5)));
        }
        check("first draw of a chain of splits", w, 5.5);

        // The first draws of many children made in a row, as a program that splits per task does.
        SplittableRandom tasks = new SplittableRandom(20261231L);
        long[] firsts = new long[64];
        for (int i = 0; i < 1 << 15; i++) {
            firsts[tasks.split().nextInt(64)]++;
        }
        check("first draw of many children", uniformChiZ(firsts, 1 << 15), 4.9);
    }

    static boolean same(SplittableRandom x, SplittableRandom y) {
        for (int i = 0; i < 100; i++) {
            if (x.nextLong() != y.nextLong()) {
                return false;
            }
        }
        return true;
    }

    static void documented() {
        System.out.println("equal seeds: " + same(new SplittableRandom(7), new SplittableRandom(7)));
        System.out.println("different seeds: " + !same(new SplittableRandom(7), new SplittableRandom(8)));
        System.out.println("equal parents split equally: " + same(new SplittableRandom(9).split(), new SplittableRandom(9).split()));
        SplittableRandom p = new SplittableRandom(10);
        SplittableRandom q = new SplittableRandom(10);
        p.split();
        System.out.println("a split advances its parent: " + !same(p, q));
        SplittableRandom source = new SplittableRandom(11);
        SplittableRandom one = new SplittableRandom(12);
        SplittableRandom two = new SplittableRandom(12);
        SplittableRandom fromSource = one.split(source);
        System.out.println("split(source) leaves the parent alone: " + same(one, two));
        System.out.println("split(source) draws from the source: " + !same(source, new SplittableRandom(11)));
        SplittableRandom source2 = new SplittableRandom(11);
        System.out.println("split(source) depends on the source only: " + same(fromSource, new SplittableRandom(13).split(source2)));

        System.out.println("an unseeded generator differs from another: " + !same(new SplittableRandom(), new SplittableRandom()));
        Set<Long> firsts = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            firsts.add(new SplittableRandom().nextLong());
        }
        System.out.println("100 unseeded generators: " + firsts.size());

        System.out.println("ints(n) is nextInt(): " + streamMatches(
                new SplittableRandom(14).ints(50).toArray(), draw(new SplittableRandom(14), 50)));
        SplittableRandom ra = new SplittableRandom(15);
        SplittableRandom rb = new SplittableRandom(15);
        System.out.println("ints(n, o, b): " + Arrays.equals(ra.ints(50, -5, 17).toArray(), rb.ints(50, -5, 17).toArray())
                + " " + Arrays.equals(new SplittableRandom(15).ints(50, -5, 17).toArray(), intsFrom(new SplittableRandom(15), 50, -5, 17)));
        System.out.println("ints(o, b) limited: " + Arrays.equals(new SplittableRandom(16).ints(-5, 17).limit(50).toArray(), intsFrom(new SplittableRandom(16), 50, -5, 17)));
        System.out.println("ints() limited: " + Arrays.equals(new SplittableRandom(16).ints().limit(50).toArray(), draw(new SplittableRandom(16), 50)));
        SplittableRandom l1 = new SplittableRandom(17);
        long[] longs = new long[40];
        for (int i = 0; i < longs.length; i++) {
            longs[i] = l1.nextLong(-100, 1000);
        }
        System.out.println("longs(n, o, b): " + Arrays.equals(new SplittableRandom(17).longs(40, -100, 1000).toArray(), longs)
                + " " + Arrays.equals(new SplittableRandom(17).longs(-100, 1000).limit(40).toArray(), longs));
        SplittableRandom l2 = new SplittableRandom(18);
        long[] plain = new long[40];
        for (int i = 0; i < plain.length; i++) {
            plain[i] = l2.nextLong();
        }
        System.out.println("longs(n) and longs(): " + Arrays.equals(new SplittableRandom(18).longs(40).toArray(), plain)
                + " " + Arrays.equals(new SplittableRandom(18).longs().limit(40).toArray(), plain));
        SplittableRandom d1 = new SplittableRandom(19);
        double[] doubles = new double[40];
        for (int i = 0; i < doubles.length; i++) {
            doubles[i] = d1.nextDouble(2.5, 9.75);
        }
        System.out.println("doubles(n, o, b): " + Arrays.equals(new SplittableRandom(19).doubles(40, 2.5, 9.75).toArray(), doubles)
                + " " + Arrays.equals(new SplittableRandom(19).doubles(2.5, 9.75).limit(40).toArray(), doubles));
        SplittableRandom d2 = new SplittableRandom(20);
        double[] unit = new double[40];
        for (int i = 0; i < unit.length; i++) {
            unit[i] = d2.nextDouble();
        }
        System.out.println("doubles(n) and doubles(): " + Arrays.equals(new SplittableRandom(20).doubles(40).toArray(), unit)
                + " " + Arrays.equals(new SplittableRandom(20).doubles().limit(40).toArray(), unit));

        SplittableRandom sized = new SplittableRandom(21);
        System.out.println("sizes: " + sized.ints(5).count() + " " + sized.longs(6).count() + " " + sized.doubles(7).count()
                + " " + sized.ints(8, 0, 3).count() + " " + sized.longs(9, 0, 3).count() + " " + sized.doubles(10, 0, 3).count()
                + " " + sized.splits(11).count() + " " + sized.rngs(12).count() + " " + sized.ints(0).count());
        System.out.println("a counted stream draws nothing: " + same(sized, new SplittableRandom(21)));

        List<SplittableRandom> made = new SplittableRandom(22).splits(4).map(g -> (SplittableRandom) g).toList();
        boolean distinct = true;
        for (int i = 0; i < made.size(); i++) {
            for (int j = i + 1; j < made.size(); j++) {
                distinct &= !same(made.get(i), made.get(j));
            }
        }
        System.out.println("splits(4) gives four different generators: " + distinct + " " + made.size());
        SplittableRandom src3 = new SplittableRandom(24);
        List<SplittableRandom> viaSource = new SplittableRandom(25).splits(2, src3).map(g -> (SplittableRandom) g).toList();
        System.out.println("splits(2, source) draws from the source: " + !same(src3, new SplittableRandom(24)) + " " + viaSource.size());
        System.out.println("rngs(2): " + new SplittableRandom(26).rngs(2).map(g -> g.getClass().getName()).toList()
                + " " + new SplittableRandom(26).rngs().limit(2).map(g -> g instanceof SplittableRandom).toList()
                + " " + new SplittableRandom(26).splits(2).map(g -> g.getClass().getName()).toList());
        SplittableRandom any = new SplittableRandom(27);
        System.out.println("types: " + (any instanceof RandomGenerator) + " " + (any instanceof RandomGenerator.SplittableGenerator)
                + " " + (any instanceof RandomGenerator.StreamableGenerator) + " " + any.isDeprecated());
        RandomGenerator.SplittableGenerator general = any;
        System.out.println("through the interface: " + (general.split() instanceof SplittableRandom) + " " + general.splits(2).count());
    }

    static int[] draw(SplittableRandom r, int n) {
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = r.nextInt();
        }
        return out;
    }

    static int[] intsFrom(SplittableRandom r, int n, int origin, int bound) {
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = r.nextInt(origin, bound);
        }
        return out;
    }

    static boolean streamMatches(int[] a, int[] b) {
        return Arrays.equals(a, b);
    }

    interface Call {
        Object run();
    }

    static void thrown(String label, Call call) {
        try {
            call.run();
            System.out.println(label + ": returned");
        } catch (RuntimeException e) {
            boolean implicit = e instanceof NullPointerException;
            System.out.println(label + ": " + e.getClass().getName() + (implicit ? "" : ": " + e.getMessage()));
        }
    }

    static void exceptions() {
        SplittableRandom r = new SplittableRandom(30);
        thrown("ints(-1)", () -> r.ints(-1));
        thrown("longs(-1)", () -> r.longs(-1));
        thrown("doubles(-1)", () -> r.doubles(-1));
        thrown("ints(3, 3)", () -> r.ints(3, 3));
        thrown("ints(5, 3, 3)", () -> r.ints(5, 3, 3));
        thrown("ints(-1, 5, 4)", () -> r.ints(-1, 5, 4));
        thrown("longs(4, 4)", () -> r.longs(4, 4));
        thrown("longs(2, 9, 1)", () -> r.longs(2, 9, 1));
        thrown("doubles(2, 2)", () -> r.doubles(2, 2));
        thrown("doubles(1, NaN)", () -> r.doubles(1, Double.NaN));
        thrown("doubles(3, 1, 0)", () -> r.doubles(3, 1, 0));
        thrown("doubles(0, -1e308, 1e308)", () -> r.doubles(0, -1e308, 1e308).count());
        thrown("splits(-1)", () -> r.splits(-1));
        thrown("splits(null)", () -> r.splits(null));
        thrown("splits(2, null)", () -> r.splits(2, null));
        thrown("splits(-1, null)", () -> r.splits(-1, null));
        thrown("rngs(-1)", () -> r.rngs(-1));
        thrown("split(null)", () -> r.split(null));
        thrown("nextBytes(null)", () -> {
            r.nextBytes(null);
            return null;
        });
        thrown("nextInt(0)", () -> r.nextInt(0));
        thrown("nextInt(-4)", () -> r.nextInt(-4));
        thrown("nextInt(5, 5)", () -> r.nextInt(5, 5));
        thrown("nextLong(0)", () -> r.nextLong(0));
        thrown("nextLong(8, 3)", () -> r.nextLong(8, 3));
        thrown("nextDouble(0)", () -> r.nextDouble(0));
        thrown("nextDouble(2, 1)", () -> r.nextDouble(2, 1));
        thrown("nextFloat(0)", () -> r.nextFloat(0));
        thrown("nextGaussian(0, -1)", () -> r.nextGaussian(0, -1));
    }

    static void factories() {
        String[] names = {"SplittableRandom", "Random", "SecureRandom", "NoSuchGenerator", ""};
        for (String name : names) {
            thrown("StreamableGenerator.of(" + name + ") type", () -> {
                RandomGenerator g = RandomGenerator.StreamableGenerator.of(name);
                return g.getClass().getName();
            });
            thrown("SplittableGenerator.of(" + name + ") type", () -> {
                RandomGenerator g = RandomGenerator.SplittableGenerator.of(name);
                return g.getClass().getName();
            });
        }
        System.out.println("RandomGenerator.of: " + RandomGenerator.of("SplittableRandom").getClass().getName()
                + " " + (RandomGenerator.of("SplittableRandom") != RandomGenerator.of("SplittableRandom")));
        thrown("StreamableGenerator.of(null)", () -> RandomGenerator.StreamableGenerator.of(null));
        thrown("SplittableGenerator.of(null)", () -> RandomGenerator.SplittableGenerator.of(null));
    }

    /** Four threads, each with a split of one generator, switch at waits and still draw what they would alone. */
    static void threads() throws InterruptedException {
        SplittableRandom root = new SplittableRandom(40);
        SplittableRandom replay = new SplittableRandom(40);
        Thread[] threads = new Thread[4];
        long[] sums = new long[4];
        long[] expected = new long[4];
        for (int t = 0; t < 4; t++) {
            SplittableRandom mine = root.split();
            SplittableRandom copy = replay.split();
            for (int i = 0; i < 5000; i++) {
                expected[t] += copy.nextInt(1000);
            }
            int index = t;
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 5000; i++) {
                    sums[index] += mine.nextInt(1000);
                    if (i % 500 == 0) {
                        Thread.yield();
                    }
                }
            });
        }
        for (Thread thread : threads) {
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        System.out.println("threads draw what they would alone: " + Arrays.equals(sums, expected));
    }

    public static void main(String[] args) throws InterruptedException {
        bits();
        bounded();
        reals();
        splitting();
        documented();
        exceptions();
        factories();
        threads();
    }
}
