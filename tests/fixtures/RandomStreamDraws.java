import java.util.*;
import java.util.function.Supplier;
import java.util.stream.*;

/** A stream of known size still draws only what its stages take, and count draws nothing. */
public class RandomStreamDraws {
    static class Logging extends Random {
        int draws;
        Logging() { super(1); }
        @Override public int nextInt() { draws++; return super.nextInt(); }
        @Override public long nextLong() { draws++; return super.nextLong(); }
        @Override public double nextDouble() { draws++; return super.nextDouble(); }
    }
    interface Use { Object apply(IntStream s); }
    static void run(String label, long size, Use use) {
        Logging g = new Logging();
        Object out;
        try { out = use.apply(size < 0 ? g.ints() : g.ints(size)); }
        catch (Throwable e) { out = e.getClass().getSimpleName() + " " + e.getMessage(); }
        System.out.println((size < 0 ? "" : size + " ") + label + ": " + out + " drew " + g.draws);
    }
    public static void main(String[] args) {
        for (long size : new long[] {-1, 6}) {
            run("limit", size, s -> s.limit(3).sum());
            run("limit0", size, s -> s.limit(0).sum());
            run("limit count", size, s -> s.limit(3).count());
            run("skip", size, s -> s.skip(2).limit(2).sum());
            run("skip findFirst", size, s -> s.skip(4).findFirst());
            run("iterator", size, s -> { PrimitiveIterator.OfInt i = s.iterator(); return i.nextInt() + " " + i.nextInt(); });
            run("spliterator", size, s -> { Spliterator.OfInt i = s.spliterator(); i.tryAdvance((int x) -> {}); return ""; });
            run("findFirst", size, s -> s.findFirst());
            run("findAny", size, s -> s.map(x -> x).findAny());
            run("anyMatch", size, s -> s.anyMatch(x -> true));
            run("peek count", size, s -> s.limit(4).peek(x -> {}).count());
            run("takeWhile", size, s -> s.takeWhile(x -> false).count());
            run("dropWhile", size, s -> s.dropWhile(x -> false).findFirst());
            run("boxed limit", size, s -> s.boxed().limit(2).toList());
            run("flatMap", size, s -> s.flatMap(x -> IntStream.of(x, x)).limit(3).sum());
            run("distinct", size, s -> s.map(x -> x & 7).distinct().limit(3).sum());
            run("sorted distinct", size, s -> s.limit(5).sorted().distinct().count());
            run("unordered", size, s -> s.unordered().limit(3).sum());
            run("filter limit", size, s -> s.filter(x -> x > 0).limit(3).sum());
        }
        run("count", 6, s -> s.count());
        run("skip count", 6, s -> s.skip(2).count());
        run("map count", 6, s -> s.map(x -> x).count());
        run("sorted count", 6, s -> s.sorted().count());
        run("toArray", 6, s -> s.toArray().length);
    }
}
