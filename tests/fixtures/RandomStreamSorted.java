import java.util.*;
import java.util.stream.*;
import java.util.function.Supplier;

/** A sort that has to hold a stream of a size no array can have refuses it. */
public class RandomStreamSorted {
    static void s(String label, Supplier<Object> c) {
        try { System.out.println(label + ": " + c.get()); }
        catch (Throwable e) { System.out.println(label + ": " + e.getClass().getSimpleName() + " " + e.getMessage()); }
    }
    static int draws;
    static class G extends Random { G() { super(1); } @Override public int nextInt() { draws++; return super.nextInt(); } }
    public static void main(String[] args) {
        for (long n : new long[] {2147483639L, 2147483640L})
            s("size " + n, () -> new Random(1).ints(n).sorted().findFirst());
        s("ints", () -> new G().ints().sorted().findFirst()); System.out.println("drew " + draws);
        s("longs", () -> new Random().longs().sorted().findFirst());
        s("doubles", () -> new Random().doubles().sorted().findFirst());
        s("boxed", () -> new Random().ints().boxed().sorted().findFirst());
        s("boxed comparator", () -> new Random().ints().boxed().sorted(Comparator.reverseOrder()).findFirst());
        s("limit0", () -> new Random().ints().sorted().limit(0).findFirst());
        s("sorted limit0 toArray", () -> new Random().ints().sorted().limit(0).toArray().length);
        s("limit first", () -> new Random(1).ints().limit(3).sorted().findFirst().isPresent());
        s("count", () -> new Random().ints().sorted().count());
        s("iterator unbuilt", () -> { new Random().ints().sorted().iterator(); return "ok"; });
        s("iterator next", () -> new Random().ints().sorted().iterator().next());
        s("spliterator adv", () -> new Random().ints().sorted().spliterator().tryAdvance((int x) -> {}));
        s("range", () -> LongStream.range(0, Long.MAX_VALUE).sorted().findFirst());
        s("range mapped", () -> LongStream.range(0, Long.MAX_VALUE).map(x -> x).sorted().findFirst());
        s("map sorted", () -> new Random().ints().map(x -> x).sorted().findFirst());
        s("flatMap", () -> IntStream.of(1).flatMap(x -> new Random().ints().sorted()).findFirst());
        s("take", () -> new Random().ints().sorted().anyMatch(x -> true));
        s("concat", () -> IntStream.concat(IntStream.of(1), new Random().ints(3_000_000_000L)).sorted().findFirst());
        s("concat longs", () -> LongStream.concat(new Random().longs(3_000_000_000L), LongStream.of(1)).sorted().findFirst());
        s("concat objects", () -> Stream.concat(new Random().ints(3_000_000_000L).boxed(), Stream.of(1)).sorted().findFirst());
        s("int range", () -> IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE).sorted().count());
        s("range limit", () -> LongStream.range(0, Long.MAX_VALUE).limit(3).map(x -> -x).sorted().findFirst());
    }
}
