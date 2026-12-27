import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import java.util.stream.*;
import java.util.function.Supplier;

/**
 * What the streams of random generators report, and what counts and stages make of the size.
 */
public class RandomStreamCharacteristics {
    static final String[] NAMES = {"DISTINCT", "SORTED", "ORDERED", "SIZED", "NONNULL", "IMMUTABLE", "CONCURRENT", "SUBSIZED"};
    static final int[] BITS = {1, 4, 16, 64, 256, 1024, 4096, 16384};
    static String flags(Spliterator<?> s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) if (s.hasCharacteristics(BITS[i])) b.append(NAMES[i]).append(' ');
        return b + "est=" + s.estimateSize() + " exact=" + s.getExactSizeIfKnown();
    }
    static <S extends BaseStream<?, S>> void show(String label, Supplier<S> s) {
        System.out.println(label + ": " + flags(s.get().spliterator()));
    }
    static void generator(String name, RandomGenerator g) {
        System.out.println("== " + name);
        show("ints()", () -> g.ints()); show("ints(5)", () -> g.ints(5)); show("ints(1,9)", () -> g.ints(1, 9)); show("ints(5,1,9)", () -> g.ints(5, 1, 9)); show("ints(0)", () -> g.ints(0));
        show("longs()", () -> g.longs()); show("longs(5)", () -> g.longs(5)); show("longs(1,9)", () -> g.longs(1L, 9L)); show("longs(5,1,9)", () -> g.longs(5, 1, 9));
        show("doubles()", () -> g.doubles()); show("doubles(3)", () -> g.doubles(3)); show("doubles(1,9)", () -> g.doubles(1.0, 9.0)); show("doubles(3,1,9)", () -> g.doubles(3, 1.0, 9.0));
    }
    static void stage(String label, Supplier<Object> s) {
        try { System.out.println(label + ": " + s.get()); }
        catch (Throwable e) { System.out.println(label + ": " + e.getClass().getName() + " " + e.getMessage()); }
    }
    public static void main(String[] args) {
        generator("Random", new Random(1));
        generator("subclass", new Random(1) {});
        generator("Splittable", new SplittableRandom(1));
        generator("TLR", ThreadLocalRandom.current());
        generator("Secure", new java.security.SecureRandom());
        generator("own", () -> 5L);
        generator("from", Random.from(new SplittableRandom(1)));
        show("splits()", () -> new SplittableRandom(1).splits()); show("splits(3)", () -> new SplittableRandom(1).splits(3));
        show("limit", () -> new Random(1).ints().limit(4)); show("skip", () -> new Random(1).ints().skip(2)); show("skip.limit", () -> new Random(1).ints().skip(2).limit(3));
        show("map", () -> new Random(1).ints().map(x -> x)); show("boxed", () -> new Random(1).ints().boxed()); show("filter", () -> new Random(1).ints().filter(x -> true));
        show("sorted(5)", () -> new Random(1).ints(5).sorted()); show("distinct(5)", () -> new Random(1).ints(5).distinct()); show("unordered(5)", () -> new Random(1).ints(5).unordered());
        show("asLong", () -> new Random(1).ints(5).asLongStream()); show("parallel", () -> new Random(1).ints().parallel());
        show("splits(source)", () -> new SplittableRandom(1).splits(new SplittableRandom(2)));
        show("rngs()", () -> new SplittableRandom(1).rngs());
        show("rngs(3)", () -> new SplittableRandom(1).rngs(3));
        show("subclass sized forms", () -> new Random(1) {
            @Override
            public IntStream ints(long size, int origin, int bound) {
                return IntStream.of(-1);
            }
        }.ints(5, 6));
        stage("split sum", () -> new SplittableRandom(1).splits(3).mapToLong(g -> g.nextLong()).sum());
        stage("sorted distinct", () -> new Random(1).ints(100, 0, 9).sorted().distinct().boxed().toList());
        stage("unordered distinct", () -> new Random(1).ints(100, 0, 9).unordered().distinct().sum());
        stage("count", () -> new Random(1).ints().count());
        stage("count limit", () -> new Random(1).ints().limit(7).count());
        stage("count skip", () -> new Random(1).ints().skip(7).count());
        stage("count skip2", () -> new Random(1).longs().skip(7).limit(3).count());
        stage("count map", () -> new Random(1).doubles().map(x -> x).count());
        stage("count boxed", () -> new Random(1).ints().boxed().count());
        stage("count sorted", () -> new Random(1).ints().sorted().count());
        stage("sorted limit", () -> new Random(1).longs().sorted().limit(1).count());
        stage("big ints count", () -> new Random(1).ints(Long.MAX_VALUE, 1, 2).count());
        stage("flatMap count", () -> IntStream.of(1).flatMap(x -> new Random(1).ints()).limit(3).count());
        stage("concat flags", () -> flags(IntStream.concat(new Random(1).ints(), new Random(2).ints()).spliterator()));
        stage("concat count", () -> IntStream.concat(new Random(1).ints(3), new Random(2).ints(4)).count());
    }
}
