import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import java.util.stream.*;

/**
 * For each public method of Random: which overridable methods it calls, seen through a subclass that
 * logs them, a subclass that overrides only next, and the wrapper Random.from makes. The values of
 * nextGaussian(mean, stddev) and nextExponential are left out where this library draws them by
 * another sampler than the JVM.
 */
public class RandomCalls {
        static StringBuilder log = new StringBuilder();
    static void in(String s) { log.append('(').append(s); }
    static <T> T out(T v) { log.append(')'); return v; }

    static class Logging extends Random {
        Logging() { super(42); log.setLength(0); }
        protected int next(int b) { in("next " + b); return out(super.next(b)); }
        public void setSeed(long s) { in("setSeed " + s); super.setSeed(s); out(0); }
        public int nextInt() { in("I"); return out(super.nextInt()); }
        public int nextInt(int b) { in("I " + b); return out(super.nextInt(b)); }
        public int nextInt(int a, int b) { in("I " + a + " " + b); return out(super.nextInt(a, b)); }
        public long nextLong() { in("L"); return out(super.nextLong()); }
        public long nextLong(long b) { in("L " + b); return out(super.nextLong(b)); }
        public long nextLong(long a, long b) { in("L " + a + " " + b); return out(super.nextLong(a, b)); }
        public boolean nextBoolean() { in("Z"); return out(super.nextBoolean()); }
        public float nextFloat() { in("F"); return out(super.nextFloat()); }
        public float nextFloat(float b) { in("F " + b); return out(super.nextFloat(b)); }
        public float nextFloat(float a, float b) { in("F " + a + " " + b); return out(super.nextFloat(a, b)); }
        public double nextDouble() { in("D"); return out(super.nextDouble()); }
        public double nextDouble(double b) { in("D " + b); return out(super.nextDouble(b)); }
        public double nextDouble(double a, double b) { in("D " + a + " " + b); return out(super.nextDouble(a, b)); }
        public double nextGaussian() { in("G"); return out(super.nextGaussian()); }
        public double nextGaussian(double m, double d) { in("G " + m + " " + d); return out(super.nextGaussian(m, d)); }
        public double nextExponential() { in("E"); return out(super.nextExponential()); }
        public void nextBytes(byte[] b) { in("B " + b.length); super.nextBytes(b); out(0); }
        public IntStream ints() { in("ints"); return out(super.ints()); }
        public IntStream ints(long n) { in("ints n"); return out(super.ints(n)); }
        public IntStream ints(int a, int b) { in("ints a b"); return out(super.ints(a, b)); }
        public IntStream ints(long n, int a, int b) { in("ints n a b"); return out(super.ints(n, a, b)); }
        public LongStream longs() { in("longs"); return out(super.longs()); }
        public LongStream longs(long n) { in("longs n"); return out(super.longs(n)); }
        public LongStream longs(long a, long b) { in("longs a b"); return out(super.longs(a, b)); }
        public LongStream longs(long n, long a, long b) { in("longs n a b"); return out(super.longs(n, a, b)); }
        public DoubleStream doubles() { in("doubles"); return out(super.doubles()); }
        public DoubleStream doubles(long n) { in("doubles n"); return out(super.doubles(n)); }
        public DoubleStream doubles(double a, double b) { in("doubles a b"); return out(super.doubles(a, b)); }
        public DoubleStream doubles(long n, double a, double b) { in("doubles n a b"); return out(super.doubles(n, a, b)); }
    }

    /** Records the calls a public constructor makes of its subclass, without the random seed. */
    static class Constructed extends Random {
        Constructed() { super(); }
        Constructed(long seed) { super(seed); }
        public void setSeed(long s) { log.append("setSeed "); super.setSeed(s); }
        protected int next(int b) { log.append("next "); return super.next(b); }
    }

    /** Which calls the public constructors make, and that Random.from makes none of its argument. */
    static void construction() {
        log.setLength(0);
        new Constructed();
        System.out.println("Random() : " + log);
        log.setLength(0);
        new Constructed(7);
        System.out.println("Random(long) : " + log);
        log.setLength(0);
        Random made = Random.from(new RandomGenerator() {
            RuntimeException no(String name) { log.append(name).append(' '); return new IllegalStateException(name); }
            public long nextLong() { throw no("nextLong"); }
            public int nextInt() { throw no("nextInt"); }
            public boolean isDeprecated() { throw no("isDeprecated"); }
            public int hashCode() { throw no("hashCode"); }
            public boolean equals(Object other) { throw no("equals"); }
            public String toString() { throw no("toString"); }
        });
        System.out.println("from : made " + (made != null) + " : " + log);
    }

    interface Call { Object run(Random r); }

    static void show(String name, Random r, Call c) {
        log.setLength(0);
        String v;
        try { v = String.valueOf(c.run(r)); } catch (RuntimeException e) { v = e.getClass().getSimpleName(); }
        System.out.println(name + " = " + v + " : " + log);
    }

    static void all(java.util.function.Supplier<Random> make) {
        Map<String, Call> calls = new LinkedHashMap<>();
        calls.put("nextInt", r -> r.nextInt());
        calls.put("nextInt5", r -> r.nextInt(5));
        calls.put("nextInt16", r -> r.nextInt(16));
        calls.put("nextInt2_9", r -> r.nextInt(2, 9));
        calls.put("nextIntWide", r -> r.nextInt(Integer.MIN_VALUE, Integer.MAX_VALUE));
        calls.put("nextLong", r -> r.nextLong());
        calls.put("nextLong5", r -> r.nextLong(5));
        calls.put("nextLong16", r -> r.nextLong(16));
        calls.put("nextLong2_9", r -> r.nextLong(2, 9));
        calls.put("nextLongWide", r -> r.nextLong(Long.MIN_VALUE, Long.MAX_VALUE));
        calls.put("nextBoolean", r -> r.nextBoolean());
        calls.put("nextFloat", r -> r.nextFloat());
        calls.put("nextFloat2", r -> r.nextFloat(2f));
        calls.put("nextFloat1_2", r -> r.nextFloat(1f, 2f));
        calls.put("nextDouble", r -> r.nextDouble());
        calls.put("nextDouble2", r -> r.nextDouble(2));
        calls.put("nextDouble1_2", r -> r.nextDouble(1, 2));
        calls.put("nextGaussian twice", r -> r.nextGaussian() + " " + r.nextGaussian());
        calls.put("nextGaussianMS", r -> { r.nextGaussian(1, 2); return "drawn"; });
        calls.put("nextExponential", r -> { r.nextExponential(); return "drawn"; });
        calls.put("nextBytes", r -> { byte[] b = new byte[6]; r.nextBytes(b); return Arrays.toString(b); });
        calls.put("ints n", r -> Arrays.toString(r.ints(2).toArray()));
        calls.put("ints n a b", r -> Arrays.toString(r.ints(2, 1, 5).toArray()));
        calls.put("ints", r -> Arrays.toString(r.ints().limit(2).toArray()));
        calls.put("ints a b", r -> Arrays.toString(r.ints(1, 5).limit(2).toArray()));
        calls.put("longs n", r -> Arrays.toString(r.longs(2).toArray()));
        calls.put("longs n a b", r -> Arrays.toString(r.longs(2, 1, 5).toArray()));
        calls.put("longs", r -> Arrays.toString(r.longs().limit(2).toArray()));
        calls.put("longs a b", r -> Arrays.toString(r.longs(1, 5).limit(2).toArray()));
        calls.put("doubles n", r -> Arrays.toString(r.doubles(2).toArray()));
        calls.put("doubles n a b", r -> Arrays.toString(r.doubles(2, 1, 5).toArray()));
        calls.put("doubles", r -> Arrays.toString(r.doubles().limit(2).toArray()));
        calls.put("doubles a b", r -> Arrays.toString(r.doubles(1, 5).limit(2).toArray()));
        calls.put("equiDoubles", r -> Arrays.toString(r.equiDoubles(0, 1, true, false).limit(2).toArray()));
        calls.put("count", r -> r.ints(3).count() + " " + r.longs(3).count() + " " + r.doubles(3).count());
        for (int[] range : new int[][] {{0, 8}, {-3, 4}, {0, 1000}, {0, 0x60000000}, {Integer.MIN_VALUE, 5}, {-5, Integer.MAX_VALUE}}) {
            int a = range[0], b = range[1];
            calls.put("ints " + a + " " + b, r -> Arrays.toString(r.ints(6, a, b).toArray()) + Arrays.toString(r.ints(a, b).limit(3).toArray()));
            calls.put("longs " + a + " " + b, r -> Arrays.toString(r.longs(6, a, b).toArray()) + Arrays.toString(r.longs(a, b).limit(3).toArray()));
        }
        calls.put("longs wide", r -> Arrays.toString(r.longs(4, Long.MIN_VALUE, 5).toArray()));
        calls.put("isDeprecated", r -> r.isDeprecated());
        calls.forEach((n, c) -> show(n, make.get(), c));
    }

    /** A SecureRandom's next is final, so its draws show in nextBytes. */
    static void secure() {
        SecureRandom random = new SecureRandom() {
            public int nextInt() { in("I"); return out(super.nextInt()); }
            public void nextBytes(byte[] b) {
                log.append(" bytes ").append(b.length);
                for (int i = 0; i < b.length; i++) {
                    b[i] = (byte) (17 * i + 3);
                }
            }
        };
        show("nextLong", random, r -> r.nextLong());
        show("nextInt", random, r -> r.nextInt());
        show("nextDouble", random, r -> r.nextDouble());
    }

    /** What making a wrapper asks of its generator, what setSeed on it throws, and what from returns as is. */
    static void wrapper() {
        log.setLength(0);
        Random random = Random.from(() -> { log.append("g.L "); return 5; });
        System.out.println("made : " + log);
        for (long seed : new long[] {0, 42, Long.MIN_VALUE}) {
            try {
                random.setSeed(seed);
                System.out.println("setSeed " + seed + " returned : " + log);
            } catch (UnsupportedOperationException e) {
                System.out.println("setSeed " + seed + " " + e.getClass().getName() + " " + e.getMessage() + " " + e.getCause() + " : " + log);
            }
        }
        System.out.println(random.nextLong() + " : " + log);
        Random subclass = new Logging();
        System.out.println("same " + (Random.from(subclass) == subclass) + " " + (Random.from(random) == random));
        Random plain = new Random(1);
        Random secure = new SecureRandom();
        Random local = ThreadLocalRandom.current();
        System.out.println("same " + (Random.from(plain) == plain) + " " + (Random.from(secure) == secure) + " "
                + (Random.from(local) == local));
        log.setLength(0);
        RandomGenerator asked = new RandomGenerator() {
            public long nextLong() { log.append("g.L "); return 5; }
            public int nextInt() { log.append("g.I "); return 5; }
            public boolean isDeprecated() { log.append("g.dep "); return false; }
        };
        System.out.println("new each time " + (Random.from(asked) != Random.from(asked)) + " : " + log);
        try {
            Random.from(null);
        } catch (NullPointerException e) {
            System.out.println("from null: NullPointerException");
        }
    }

    public static void main(String[] args) {
        System.out.println("-- wrapper");
        wrapper();
        System.out.println("-- construction");
        construction();
        System.out.println("-- subclass");
        all(Logging::new);
        System.out.println("-- only next");
        all(() -> new Random(42) {
            protected int next(int b) { log.append(" next ").append(b); return super.next(b); }
        });
        System.out.println("-- secure subclass");
        secure();
        System.out.println("-- from");
        all(() -> Random.from(new RandomGenerator() {
            long n;
            public long nextLong() { log.append("g.L "); return n += 0x1234567890abcdefL; }
            public boolean isDeprecated() { log.append("g.dep "); return true; }
            public int nextInt() { log.append("g.I "); return (int) ((n += 0x1234567890abcdefL) >>> 32); }
            public int nextInt(int b) { log.append("g.I(b) "); return 1; }
            public int nextInt(int a, int b) { log.append("g.I(a,b) "); return a; }
            public long nextLong(long b) { log.append("g.L(b) "); return 1; }
            public long nextLong(long a, long b) { log.append("g.L(a,b) "); return a; }
            public boolean nextBoolean() { log.append("g.Z "); return true; }
            public float nextFloat() { log.append("g.F "); return .25f; }
            public float nextFloat(float b) { log.append("g.F(b) "); return 0; }
            public float nextFloat(float a, float b) { log.append("g.F(a,b) "); return a; }
            public double nextDouble() { log.append("g.D "); return .25; }
            public double nextDouble(double b) { log.append("g.D(b) "); return 0; }
            public double nextDouble(double a, double b) { log.append("g.D(a,b) "); return a; }
            public double nextGaussian() { log.append("g.G "); return .5; }
            public double nextGaussian(double a, double b) { log.append("g.G(m,s) "); return a; }
            public double nextExponential() { log.append("g.E "); return .75; }
            public void nextBytes(byte[] b) { log.append("g.B "); }
            public IntStream ints() { log.append("g.ints "); return IntStream.of(1); }
            public IntStream ints(long n) { log.append("g.ints(n) "); return IntStream.of(2); }
            public IntStream ints(int a, int b) { log.append("g.ints(a,b) "); return IntStream.of(3); }
            public IntStream ints(long n, int a, int b) { log.append("g.ints(n,a,b) "); return IntStream.of(4); }
            public LongStream longs() { log.append("g.longs "); return LongStream.of(1); }
            public LongStream longs(long n) { log.append("g.longs(n) "); return LongStream.of(2); }
            public LongStream longs(long a, long b) { log.append("g.longs(a,b) "); return LongStream.of(3); }
            public LongStream longs(long n, long a, long b) { log.append("g.longs(n,a,b) "); return LongStream.of(4); }
            public DoubleStream doubles() { log.append("g.doubles "); return DoubleStream.of(1); }
            public DoubleStream doubles(long n) { log.append("g.doubles(n) "); return DoubleStream.of(2); }
            public DoubleStream doubles(double a, double b) { log.append("g.doubles(a,b) "); return DoubleStream.of(3); }
            public DoubleStream doubles(long n, double a, double b) { log.append("g.doubles(n,a,b) "); return DoubleStream.of(4); }
            public DoubleStream equiDoubles(double a, double b, boolean c, boolean d) { log.append("g.equi "); return DoubleStream.of(5); }
        }));
    }
}
