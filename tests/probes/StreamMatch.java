import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/** What anyMatch, allMatch and noneMatch do on each kind of stream. */
public class StreamMatch {
    static StringBuilder log = new StringBuilder();

    static void run(String name, Supplier<Object> body) {
        log.setLength(0);
        String result;
        try {
            result = String.valueOf(body.get());
        } catch (IllegalStateException e) {
            result = "ISE " + e.getMessage();
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println(name + ": " + result + " [" + log + "]");
    }

    static boolean note(String what, Object value, boolean answer) {
        log.append(what).append(value).append(' ');
        return answer;
    }

    static boolean match(int op, Stream<Integer> s, Predicate<Integer> p) {
        return op == 0 ? s.anyMatch(p) : op == 1 ? s.allMatch(p) : s.noneMatch(p);
    }

    static boolean match(int op, IntStream s, IntPredicate p) {
        return op == 0 ? s.anyMatch(p) : op == 1 ? s.allMatch(p) : s.noneMatch(p);
    }

    static boolean match(int op, LongStream s, LongPredicate p) {
        return op == 0 ? s.anyMatch(p) : op == 1 ? s.allMatch(p) : s.noneMatch(p);
    }

    static boolean match(int op, DoubleStream s, DoublePredicate p) {
        return op == 0 ? s.anyMatch(p) : op == 1 ? s.allMatch(p) : s.noneMatch(p);
    }

    static final String[] NAMES = {"any", "all", "none"};

    public static void main(String[] args) {
        for (int i = 0; i < 3; i++) {
            int op = i;
            String n = NAMES[i];
            answers(op, n);
            refusals(op, n);
            primitives(op, n);
            deliveries(op, n);
            failures(op, n);
        }
    }

    static void answers(int op, String n) {
        run(n + " empty", () -> match(op, Stream.<Integer>empty(), x -> note("p", x, true)));
        for (int mask = 0; mask < 8; mask++) {
            int m = mask;
            run(n + " mask " + m, () -> match(op, Stream.of(0, 1, 2), x -> note("p", x, (m >> x & 1) != 0)));
        }
        run(n + " null element", () -> match(op, Stream.of((Integer) null, 1), x -> note("p", x, x == null)));
    }

    static void refusals(int op, String n) {
        Stream<Integer> fresh = Stream.of(1);
        run(n + " null", () -> match(op, fresh, null));
        run(n + " after null", () -> match(op, fresh, x -> note("p", x, true)));
        run(n + " after match", () -> match(op, fresh, x -> note("p", x, true)));
        run(n + " null on used", () -> match(op, fresh, null));
        run(n + " null empty", () -> match(op, Stream.<Integer>empty(), null));
        Stream<Integer> closed = Stream.of(1);
        closed.close();
        run(n + " null on closed", () -> match(op, closed, null));
        run(n + " on closed", () -> match(op, closed, x -> true));
        Stream<Integer> source = Stream.of(1);
        Stream<Integer> derived = source.map(x -> x);
        source.close();
        run(n + " null on closed source", () -> match(op, derived, null));
        run(n + " on closed source", () -> match(op, derived, x -> true));
        run(n + " again on closed source", () -> match(op, derived, x -> true));
        IntStream ints = IntStream.of(1);
        run(n + " int null", () -> match(op, ints, null));
        run(n + " int after null", () -> match(op, ints, x -> true));
        run(n + " int null on used", () -> match(op, ints, null));
        LongStream longs = LongStream.of(1);
        run(n + " long null", () -> match(op, longs, null));
        run(n + " long after null", () -> match(op, longs, x -> true));
        run(n + " long null on used", () -> match(op, longs, null));
        DoubleStream doubles = DoubleStream.of(1);
        run(n + " double null", () -> match(op, doubles, null));
        run(n + " double after null", () -> match(op, doubles, x -> true));
        run(n + " double null on used", () -> match(op, doubles, null));
    }

    static void primitives(int op, String n) {
        run(n + " int empty", () -> match(op, IntStream.empty(), x -> note("p", x, true)));
        run(n + " long empty", () -> match(op, LongStream.empty(), x -> note("p", x, true)));
        run(n + " double empty", () -> match(op, DoubleStream.empty(), x -> note("p", x, true)));
        for (boolean hit : new boolean[] {false, true}) {
            run(n + " int " + hit, () -> match(op, IntStream.iterate(1, x -> x < 6, x -> x + 1)
                    .peek(x -> note("k", x, true)), x -> note("p", x, (x == 3) == hit)));
            run(n + " long " + hit, () -> match(op, LongStream.iterate(1, x -> x < 6, x -> x + 1)
                    .peek(x -> note("k", x, true)), x -> note("p", x, (x == 3) == hit)));
            run(n + " double " + hit, () -> match(op, DoubleStream.iterate(1, x -> x < 6, x -> x + 1)
                    .peek(x -> note("k", x, true)), x -> note("p", x, (x == 3) == hit)));
            run(n + " int mapMulti " + hit, () -> match(op, IntStream.of(1, 2).mapMulti((x, sink) -> {
                for (int j = 0; j < 3; j++) {
                    note("m", x * 10 + j, true);
                    sink.accept(x * 10 + j);
                }
            }).peek(x -> note("k", x, true)), x -> note("p", x, (x == 11) == hit)));
            run(n + " long mapMulti " + hit, () -> match(op, LongStream.of(1, 2).mapMulti((x, sink) -> {
                for (int j = 0; j < 3; j++) {
                    sink.accept(x * 10 + j);
                }
            }), x -> note("p", x, (x == 11) == hit)));
            run(n + " double mapMulti " + hit, () -> match(op, DoubleStream.of(1, 2).mapMulti((x, sink) -> {
                for (int j = 0; j < 3; j++) {
                    sink.accept(x * 10 + j);
                }
            }), x -> note("p", x, (x == 11) == hit)));
            run(n + " int flatMap " + hit, () -> match(op, IntStream.iterate(1, x -> x + 1)
                    .peek(x -> note("k", x, true))
                    .flatMap(x -> IntStream.of(x * 10, x * 10 + 1).onClose(() -> note("c", x, true))),
                    x -> note("p", x, (x == 20) == hit || x > 40)));
        }
    }

    static void deliveries(int op, String n) {
        // The element 3 decides every question: any and none need true there, all needs false.
        Predicate<Integer> p = x -> note("p", x, (x == 3) != (op == 1));
        run(n + " generate", () -> {
            int[] next = {0};
            return match(op, Stream.generate(() -> ++next[0]).peek(x -> note("k", x, true)), p);
        });
        run(n + " iterate", () -> match(op, Stream.iterate(1, x -> note("t", x, true), x -> {
            note("n", x, true);
            return x + 1;
        }), p));
        run(n + " flatMap", () -> match(op, Stream.iterate(1, x -> x + 2).peek(x -> note("k", x, true))
                .flatMap(x -> Stream.iterate(x, y -> y < x + 2, y -> y + 1)
                        .peek(y -> note("i", y, true))
                        .onClose(() -> note("c", x, true))), p));
        run(n + " sorted", () -> match(op, Stream.of(5, 3, 1, 4, 2).peek(x -> note("k", x, true))
                .sorted().peek(x -> note("s", x, true)), p));
        run(n + " mapMulti", () -> match(op, Stream.of(1, 3, 5).<Integer>mapMulti((x, sink) -> {
            note("m", x, true);
            sink.accept(x);
            sink.accept(x + 1);
        }).peek(x -> note("k", x, true)), p));
        run(n + " mapMulti flatMap", () -> match(op, Stream.of(3, 5).<Integer>mapMulti((x, sink) -> {
            sink.accept(x);
            sink.accept(x + 1);
        }).flatMap(x -> Stream.of(x, x + 10).peek(y -> note("i", y, true))), p));
        run(n + " gather window", () -> match(op, Stream.of(1, 2, 3, 4, 5, 6, 7)
                .peek(x -> note("k", x, true))
                .gather(Gatherers.windowFixed(2))
                .map(w -> w.get(0)), p));
        run(n + " gather finisher", () -> match(op, Stream.of(3, 4).gather(Gatherer.<Integer, int[], Integer>of(
                () -> new int[1], (s, x, d) -> true, (a, b) -> a, (s, d) -> {
                    note("f", d.push(3), true);
                    note("f", d.push(4), true);
                })), p));
        run(n + " limit0", () -> match(op, Stream.of(3).peek(x -> note("k", x, true)).limit(0), p));
        run(n + " sorted limit0", () -> match(op, Stream.of(3, 1).peek(x -> note("k", x, true))
                .sorted().limit(0), p));
        run(n + " takeWhile", () -> match(op, Stream.of(1, 3, 4).peek(x -> note("k", x, true))
                .takeWhile(x -> x < 4).distinct(), p));
        run(n + " concat", () -> match(op, Stream.concat(
                Stream.of(1, 3, 4).peek(x -> note("a", x, true)),
                Stream.of(5).peek(x -> note("b", x, true))), p));
        run(n + " collection", () -> match(op, new ArrayDeque<>(List.of(1, 3, 4)).stream()
                .peek(x -> note("k", x, true)), p));
        run(n + " list change early", () -> {
            List<Integer> list = new ArrayList<>(List.of(3, 4, 5));
            return match(op, list.stream(), x -> {
                list.add(9);
                return p.test(x);
            });
        });
        run(n + " list change never decided", () -> {
            List<Integer> list = new ArrayList<>(List.of(1, 2));
            return match(op, list.stream(), x -> {
                if (list.size() < 3) {
                    list.add(9);
                }
                return p.test(x);
            });
        });
        run(n + " spliterator", () -> match(op, StreamSupport.stream(
                new Spliterators.AbstractSpliterator<Integer>(3, Spliterator.SIZED) {
                    int i;

                    @Override
                    public boolean tryAdvance(Consumer<? super Integer> action) {
                        note("try", i, true);
                        if (i == 4) {
                            return false;
                        }
                        action.accept(++i);
                        return true;
                    }

                    @Override
                    public void forEachRemaining(Consumer<? super Integer> action) {
                        note("each", i, true);
                        super.forEachRemaining(action);
                    }
                }, false), p));
    }

    static void failures(int op, String n) {
        Stream<Integer> s = Stream.of(1, 2).peek(x -> note("k", x, true)).onClose(() -> note("c", 0, true));
        run(n + " throws", () -> match(op, s, x -> {
            throw new ArithmeticException();
        }));
        run(n + " after throw", () -> match(op, s, x -> true));
        run(n + " close after throw", () -> {
            s.close();
            return "closed";
        });
        run(n + " no close by itself", () -> match(op, Stream.of(1).onClose(() -> note("c", 0, true)), x -> true));
    }
}
