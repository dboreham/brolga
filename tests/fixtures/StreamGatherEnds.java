import java.util.*;
import java.util.stream.*;
import java.util.function.*;

/**
 * Which finishers run when a gathered stream is read through concat or flatMap. concat does not
 * finish a half once its reader has stopped, so a finisher there may never run; flatMap does.
 */
public class StreamGatherEnds {
    static final StringBuilder LOG = new StringBuilder();
    static void log(String s) { LOG.append(s).append(' '); }

    static Gatherer<Integer, ?, Integer> g(String n) {
        return Gatherer.ofSequential((v, x, d) -> { log(n + x); return d.push(x); },
                (v, d) -> log(n + "fin(rej=" + d.isRejecting() + ")"));
    }
    /**
     * Logs only that it finished. What a half of concat does with an element after its reader has
     * stopped differs here with and without a gatherer.
     */
    static Gatherer<Integer, ?, Integer> fin(String n) {
        return Gatherer.ofSequential((v, x, d) -> d.push(x), (v, d) -> log(n + "fin"));
    }
    static Gatherer<Integer, ?, Integer> throwing() {
        return Gatherer.ofSequential((v, x, d) -> d.push(x), (v, d) -> {
            throw new IllegalStateException("finished");
        });
    }

    static Stream<Integer> left() { return Stream.of(1, 2).gather(g("L")); }
    static Stream<Integer> right() { return Stream.of(3, 4).gather(g("R")); }
    static void run(String title, Supplier<Object> body) {
        Object r;
        try { r = body.get(); } catch (Throwable t) { r = t; }
        System.out.println(title + " => " + r + " | " + LOG);
        LOG.setLength(0);
    }
    static <T> List<T> pulled(Stream<T> s) {
        List<T> out = new ArrayList<>();
        s.iterator().forEachRemaining(out::add);
        return out;
    }
    static Object first(Stream<Integer> s) {
        var p = s.spliterator();
        List<Integer> out = new ArrayList<>();
        p.tryAdvance(out::add);
        return out;
    }

    public static void main(String[] args) {
        for (int n = 0; n <= 4; n++) {
            int k = n;
            run("concat limit " + k, () -> Stream.concat(left(), right()).limit(k).toList());
        }
        run("concat findFirst", () -> Stream.concat(left(), right()).findFirst());
        run("concat findFirst left empty", () -> Stream.concat(Stream.<Integer>empty().gather(g("L")), right()).findFirst());
        run("concat anyMatch 2", () -> Stream.concat(left(), right()).anyMatch(x -> x == 2));
        run("concat anyMatch 3", () -> Stream.concat(left(), right()).anyMatch(x -> x == 3));
        run("concat anyMatch 4", () -> Stream.concat(left(), right()).anyMatch(x -> x == 4));
        run("concat toList", () -> Stream.concat(left(), right()).toList());
        run("concat takeWhile", () -> Stream.concat(left(), right()).takeWhile(x -> x < 2).toList());
        run("concat takeWhile never", () -> Stream.concat(left(), right()).takeWhile(x -> x < 9).toList());
        run("concat iterator", () -> pulled(Stream.concat(left(), right())));
        run("concat iterator limit 1", () -> pulled(Stream.concat(left(), right()).limit(1)));
        run("concat iterator limit 2", () -> pulled(Stream.concat(left(), right()).limit(2)));
        run("concat spliterator first", () -> first(Stream.concat(left(), right())));
        run("concat inner limit, toList", () -> Stream.concat(left().limit(1), right()).toList());
        run("concat inner limit, limit 5", () -> Stream.concat(left().limit(1), right()).limit(5).toList());
        run("concat inner limit, findFirst", () -> Stream.concat(left().limit(1), right()).findFirst());
        run("concat map after", () -> Stream.concat(left().map(x -> x).filter(x -> true), right()).findFirst());
        run("concat sorted after", () -> Stream.concat(left().sorted(), right()).findFirst());
        run("concat sorted before", () -> Stream.concat(Stream.of(2, 1).sorted().gather(fin("L")), right()).findFirst());
        run("concat then gather", () -> Stream.concat(left(), right()).gather(g("O")).findFirst());
        run("concat then gather toList", () -> Stream.concat(left(), right()).gather(g("O")).limit(1).toList());
        run("concat nested", () -> Stream.concat(Stream.concat(left(), right()), Stream.of(9)).findFirst());
        run("concat nested outer", () -> Stream.concat(Stream.of(9), Stream.concat(left(), right())).limit(2).toList());
        run("concat stop then fin", () -> Stream.concat(Stream.of(1, 2).gather(Gatherers.windowFixed(3)),
                Stream.of(List.of(7))).findFirst());
        run("concat int", () -> IntStream.concat(left().mapToInt(x -> x), right().mapToInt(x -> x)).findFirst());
        run("concat int limit", () -> IntStream.concat(left().mapToInt(x -> x), right().mapToInt(x -> x)).limit(1).sum());
        for (int n = 0; n <= 3; n++) {
            int k = n;
            run("flatMap limit " + k, () -> Stream.of(0, 0).flatMap(z -> left()).limit(k).toList());
        }
        run("flatMap findFirst", () -> Stream.of(0).flatMap(z -> left()).findFirst());
        run("flatMap toList", () -> Stream.of(0).flatMap(z -> left()).toList());
        run("flatMap anyMatch", () -> Stream.of(0).flatMap(z -> left()).anyMatch(x -> x == 1));
        run("flatMap iterator limit", () -> pulled(Stream.of(0).flatMap(z -> left()).limit(1)));
        run("flatMap inner limit", () -> Stream.of(0).flatMap(z -> left().limit(1)).limit(5).toList());
        run("flatMapToInt findFirst", () -> Stream.of(0).flatMapToInt(z -> left().mapToInt(x -> x)).findFirst());
        run("flatMap over concat findFirst", () -> Stream.of(0).flatMap(z -> Stream.concat(left(), Stream.of(9))).findFirst());
        run("concat over a gathered concat", () -> Stream.concat(
                Stream.concat(Stream.of(1), Stream.of(2)).gather(g("O")), Stream.of(3)).findFirst());
        run("concat then gather and limit", () -> Stream.concat(left(), Stream.of(3)).gather(g("O")).limit(1).toList());
        run("concat int iterator", () -> IntStream.concat(left().mapToInt(x -> x), IntStream.of(3)).iterator().next());
        run("concat long findFirst", () -> LongStream.concat(left().mapToLong(x -> x), LongStream.of(3)).findFirst());
        run("concat double findFirst", () -> DoubleStream.concat(left().mapToDouble(x -> x), DoubleStream.of(3)).findFirst());
        run("concat long sorted after", () -> LongStream.concat(left().mapToLong(x -> x).sorted(), LongStream.of(3)).findFirst());
        run("concat, the half's finisher throws", () -> Stream.concat(Stream.of(1, 2).gather(throwing()), Stream.of(3))
                .findFirst());
        run("concat, the half's finisher throws, all read", () -> Stream.concat(
                Stream.of(1, 2).gather(throwing()), Stream.of(3)).toList());
        // Once a half has begun to finish, every finisher in it runs.
        run("concat, a finisher's push satisfies the reader", () -> Stream.concat(Stream.of(1, 2)
                .gather(Gatherers.fold(() -> 0, Integer::sum)).map(x -> x).gather(fin("a")), Stream.of(4)).findFirst());
        run("concat, the same in the second half", () -> Stream.concat(Stream.<Integer>empty(), Stream.of(1, 2)
                .gather(Gatherers.fold(() -> 0, Integer::sum)).map(x -> x).gather(fin("a"))).findFirst());
        run("concat, the second half is left before its end", () -> Stream.concat(
                Stream.of(1).gather(fin("a")), Stream.of(2, 3).gather(fin("b"))).limit(2).toList());
        run("concat of windows, limit 1", () -> Stream.concat(Stream.of(1, 2, 3).gather(Gatherers.windowFixed(2)),
                Stream.of(List.of(4))).limit(1).toList());
    }
}
