import java.util.*;
import java.util.stream.*;

/** When the result of concat says it is parallel. */
public class ConcatParallelMode {
    static BaseStream<?, ?> make(int kind, boolean parallel) {
        BaseStream<?, ?> s = switch (kind) {
            case 0 -> Stream.of(1, 2);
            case 1 -> IntStream.of(1, 2);
            case 2 -> LongStream.of(1, 2);
            default -> DoubleStream.of(1, 2);
        };
        return parallel ? s.parallel() : s;
    }

    @SuppressWarnings("unchecked")
    static BaseStream<?, ?> concat(int kind, BaseStream<?, ?> a, BaseStream<?, ?> b) {
        return switch (kind) {
            case 0 -> Stream.concat((Stream<Integer>) a, (Stream<Integer>) b);
            case 1 -> IntStream.concat((IntStream) a, (IntStream) b);
            case 2 -> LongStream.concat((LongStream) a, (LongStream) b);
            default -> DoubleStream.concat((DoubleStream) a, (DoubleStream) b);
        };
    }

    public static void main(String[] args) {
        for (int kind = 0; kind < 4; kind++) {
            for (int m = 0; m < 4; m++) {
                BaseStream<?, ?> c = concat(kind, make(kind, (m & 1) != 0), make(kind, (m & 2) != 0));
                System.out.print(kind + " " + m + ": " + c.isParallel());
                System.out.print(" sequential " + c.sequential().isParallel());
                System.out.println(" parallel " + c.parallel().isParallel());
            }
            BaseStream<?, ?> a = make(kind, false);
            BaseStream<?, ?> b = make(kind, false);
            BaseStream<?, ?> c = concat(kind, a, b);
            a.parallel();
            b.parallel();
            System.out.println(kind + " inputs made parallel later: " + c.isParallel());
            a = make(kind, true);
            c = concat(kind, a, make(kind, false));
            a.sequential();
            System.out.println(kind + " input made sequential later: " + c.isParallel());
            a = make(kind, false);
            b = make(kind, false);
            c = concat(kind, a, b);
            c.parallel();
            System.out.println(kind + " inputs after result parallel: " + a.isParallel() + " " + b.isParallel());
            BaseStream<?, ?> nested = concat(kind, concat(kind, make(kind, false), make(kind, true)), make(kind, false));
            System.out.println(kind + " nested: " + nested.isParallel());
        }
        Stream<Integer> mapped = Stream.of(1).parallel().map(x -> x);
        System.out.println("derived input: " + Stream.concat(Stream.of(2), mapped).isParallel());
        List<Integer> list = new ArrayList<>(List.of(1));
        Stream<Integer> c = Stream.concat(list.stream(), Stream.of(9));
        list.add(2);
        try {
            System.out.println("source changed later: " + c.toList());
        } catch (java.util.ConcurrentModificationException e) {
            System.out.println("source changed later: " + e.getClass().getSimpleName());
        }
        Stream<Integer> used = Stream.of(1).parallel();
        used.count();
        try {
            Stream.concat(Stream.of(2), used);
        } catch (IllegalStateException e) {
            System.out.println("used input: " + e.getMessage());
        }
    }
}
