import java.util.SplittableRandom;
import java.util.Spliterator;
import java.util.stream.BaseStream;

/** When the streams of SplittableRandom draw, what they report about themselves, and every range and size error. */
public class SplittableStreams {
    /** How many steps of its state a generator seeded with 7 has taken. Asking takes one more. */
    static int position(SplittableRandom r) {
        long next = r.nextLong();
        SplittableRandom twin = new SplittableRandom(7);
        for (int i = 0; i < 100_000; i++) if (twin.nextLong() == next) return i;
        return -1;
    }

    static void shape(String label, java.util.function.Function<SplittableRandom, BaseStream<?, ?>> make) {
        SplittableRandom r = new SplittableRandom(7);
        BaseStream<?, ?> s = make.apply(r);
        Spliterator<?> it = s.spliterator();
        System.out.println(label + ": sized " + it.hasCharacteristics(Spliterator.SIZED) + " ordered " + it.hasCharacteristics(Spliterator.ORDERED)
            + " estimate " + it.estimateSize() + ", drawn before asking " + position(r));
    }

    static void error(String label, Runnable call) {
        try {
            call.run();
            System.out.println(label + ": accepted");
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        shape("ints()", r -> r.ints());
        shape("ints(o,b)", r -> r.ints(0, 8));
        shape("longs(o,b)", r -> r.longs(0, 8));
        shape("doubles(o,b)", r -> r.doubles(0, 8));
        shape("ints(MAX,o,b)", r -> r.ints(Long.MAX_VALUE, 0, 8));
        shape("ints(5,o,b)", r -> r.ints(5, 0, 8));
        shape("splits()", r -> r.splits());
        shape("splits(5)", r -> r.splits(5));
        shape("splits(source)", r -> r.splits(new SplittableRandom(1)));

        SplittableRandom r = new SplittableRandom(7);
        var a = r.ints(0, 1 << 20).iterator();
        var b = r.doubles(0, 1).iterator();
        System.out.println("iterators made, drawn " + position(r));
        SplittableRandom t = new SplittableRandom(7);
        t.nextLong();
        boolean order = a.nextInt() == t.nextInt(0, 1 << 20);
        order &= r.nextLong() == t.nextLong();
        order &= b.nextDouble() == t.nextDouble(0, 1);
        order &= a.nextInt() == t.nextInt(0, 1 << 20);
        // This line comes out false: hasNext already draws the value, and the twin below takes it
        // only at next. SplittableStreamValues shows the order with that allowed for.
        order &= a.hasNext();
        order &= r.nextInt() == t.nextInt();
        order &= a.nextInt() == t.nextInt(0, 1 << 20);
        System.out.println("each value is drawn when it is asked for: " + order);

        r = new SplittableRandom(7); r.ints(0, 8).limit(3).toArray(); System.out.println("ints(o,b).limit(3) drew " + position(r));
        r = new SplittableRandom(7); r.longs(0, 8).limit(3).toArray(); System.out.println("longs(o,b).limit(3) drew " + position(r));
        r = new SplittableRandom(7); r.doubles(0, 8).findFirst(); System.out.println("doubles(o,b).findFirst() drew " + position(r));
        r = new SplittableRandom(7); r.ints(0, 8).skip(2).limit(3).toArray(); System.out.println("ints(o,b).skip(2).limit(3) drew " + position(r));
        r = new SplittableRandom(7); r.ints(10).skip(4).toArray(); System.out.println("ints(10).skip(4) drew " + position(r));
        r = new SplittableRandom(7); System.out.println("count " + r.ints(10).count() + " drew " + position(r));
        r = new SplittableRandom(7); System.out.println("splits count " + r.splits(10).count() + " drew " + position(r));
        r = new SplittableRandom(7); r.ints(10).anyMatch(x -> true); System.out.println("ints(10).anyMatch drew " + position(r));
        r = new SplittableRandom(7); r.ints(0, 8).takeWhile(x -> false).toArray(); System.out.println("ints(o,b).takeWhile(false) drew " + position(r));
        r = new SplittableRandom(7); r.ints(0, 8).flatMap(x -> java.util.stream.IntStream.of(x, x)).limit(3).toArray(); System.out.println("flatMap limit(3) drew " + position(r));

        SplittableRandom e = new SplittableRandom(7);
        for (long size : new long[] {-1, Long.MIN_VALUE}) {
            error("ints(" + size + ")", () -> e.ints(size));
            error("longs(" + size + ")", () -> e.longs(size));
            error("doubles(" + size + ")", () -> e.doubles(size));
            error("splits(" + size + ")", () -> e.splits(size));
            error("rngs(" + size + ")", () -> e.rngs(size));
            error("ints(" + size + ",1,1)", () -> e.ints(size, 1, 1));
            error("longs(" + size + ",1,1)", () -> e.longs(size, 1, 1));
            error("doubles(" + size + ",NaN,1)", () -> e.doubles(size, Double.NaN, 1));
        }
        error("ints(0,1,1)", () -> e.ints(0, 1, 1));
        for (long[] p : new long[][] {{1, 1}, {2, 1}, {0, 1}, {Integer.MIN_VALUE, Integer.MAX_VALUE}}) {
            int o = (int) p[0], h = (int) p[1];
            String at = "(" + o + "," + h + ")";
            error("ints" + at, () -> e.ints(o, h));
            error("ints(3)" + at, () -> e.ints(3, o, h));
            error("nextInt" + at, () -> e.nextInt(o, h));
        }
        for (long[] p : new long[][] {{1, 1}, {2, 1}, {0, 1}, {Long.MIN_VALUE, Long.MAX_VALUE}, {Long.MAX_VALUE, Long.MIN_VALUE}}) {
            String at = "(" + p[0] + "," + p[1] + ")";
            error("longs" + at, () -> e.longs(p[0], p[1]));
            error("longs(3)" + at, () -> e.longs(3, p[0], p[1]));
            error("nextLong" + at, () -> e.nextLong(p[0], p[1]));
        }
        double inf = Double.POSITIVE_INFINITY, nan = Double.NaN, max = Double.MAX_VALUE;
        for (double[] p : new double[][] {{1, 1}, {2, 1}, {0, 1}, {nan, 1}, {0, nan}, {nan, nan}, {-inf, 1}, {0, inf}, {-inf, inf},
                {inf, inf}, {inf, 0}, {0, -inf}, {-0.0, 0.0}, {0.0, -0.0}, {-max, max}, {0, Double.MIN_VALUE}}) {
            String at = "(" + p[0] + "," + p[1] + ")";
            error("doubles" + at, () -> e.doubles(p[0], p[1]));
            error("doubles(3)" + at, () -> e.doubles(3, p[0], p[1]));
            error("nextDouble" + at, () -> e.nextDouble(p[0], p[1]));
        }
        error("nextInt(0)", () -> e.nextInt(0));
        error("nextLong(-1)", () -> e.nextLong(-1));
        error("nextDouble(NaN)", () -> e.nextDouble(nan));
        error("nextDouble(Inf)", () -> e.nextDouble(inf));
        error("nextFloat(0)", () -> e.nextFloat(0));
        error("nextFloat(1,1)", () -> e.nextFloat(1, 1));
        error("nextBytes(null)", () -> e.nextBytes(null));
    }
}
