import java.util.*;
import java.util.stream.*;

/**
 * 30,000 random pipelines with a mapMulti in each and every call traced, all four stream types and
 * no concat. Compare the output of a compiled build with the JVM's, line by line. A line is
 * terminal.stage.stage.stage.stage result |trace.
 */
public class MapMultiMatrix {
    static final StringBuilder log = new StringBuilder();
    static int k;

    static void say(String s) {
        log.append(s).append(' ');
    }

    static Gatherer<Integer, ?, Integer> gatherer(int at, int stop, boolean greedy) {
        Gatherer.Integrator<int[], Integer, Integer> in = (s, x, d) -> {
            say("g" + at + ":" + x + (d.isRejecting() ? "R" : ""));
            boolean more = d.push(x);
            say(more ? "+" : "-");
            return ++s[0] != stop;
        };
        return Gatherer.ofSequential(() -> new int[1],
                greedy ? Gatherer.Integrator.ofGreedy((s, x, d) -> in.integrate(s, x, d)) : in,
                (s, d) -> say("F" + at));
    }

    static Stream<Integer> multi(Stream<Integer> s, int at, int n) {
        return s.<Integer>mapMulti((x, d) -> {
            say("m" + at + ":" + x);
            for (int i = 0; i < n; i++) {
                d.accept(x + i);
            }
            say("/m" + at);
        });
    }

    static IntStream ints(IntStream s, int at, int c) {
        return switch (c) {
            case 0 -> s.mapMulti((x, d) -> { say("m" + at + ":" + x); d.accept(x); d.accept(x + 1); d.accept(x + 2); });
            case 1 -> s.takeWhile(x -> { say("t" + at + ":" + x); return x != 3; });
            case 2 -> s.limit(2);
            case 3 -> s.dropWhile(x -> { say("d" + at + ":" + x); return x < 2; });
            case 4 -> s.flatMap(x -> { say("f" + at + ":" + x); return IntStream.of(x, x + 1).peek(y -> say("i" + at + ":" + y)); });
            case 5 -> s.skip(1);
            case 6 -> s.distinct();
            case 7 -> s.sorted();
            case 8 -> s.filter(x -> { say("w" + at + ":" + x); return x % 2 == 1; });
            default -> s.map(x -> { say("a" + at + ":" + x); return x; });
        };
    }

    static LongStream longs(LongStream s, int at, int c) {
        return switch (c) {
            case 0 -> s.mapMulti((x, d) -> { say("m" + at + ":" + x); d.accept(x); d.accept(x + 1); d.accept(x + 2); });
            case 1 -> s.takeWhile(x -> { say("t" + at + ":" + x); return x != 3; });
            case 2 -> s.limit(2);
            case 3 -> s.dropWhile(x -> { say("d" + at + ":" + x); return x < 2; });
            case 4 -> s.flatMap(x -> { say("f" + at + ":" + x); return LongStream.of(x, x + 1).peek(y -> say("i" + at + ":" + y)); });
            case 5 -> s.skip(1);
            case 6 -> s.distinct();
            case 7 -> s.sorted();
            case 8 -> s.filter(x -> { say("w" + at + ":" + x); return x % 2 == 1; });
            default -> s.map(x -> { say("a" + at + ":" + x); return x; });
        };
    }

    static DoubleStream doubles(DoubleStream s, int at, int c) {
        return switch (c) {
            case 0 -> s.mapMulti((x, d) -> { say("m" + at + ":" + x); d.accept(x); d.accept(x + 1); d.accept(x + 2); });
            case 1 -> s.takeWhile(x -> { say("t" + at + ":" + x); return x != 3; });
            case 2 -> s.limit(2);
            case 3 -> s.dropWhile(x -> { say("d" + at + ":" + x); return x < 2; });
            case 4 -> s.flatMap(x -> { say("f" + at + ":" + x); return DoubleStream.of(x, x + 1).peek(y -> say("i" + at + ":" + y)); });
            case 5 -> s.skip(1);
            case 6 -> s.distinct();
            case 7 -> s.sorted();
            case 8 -> s.filter(x -> { say("w" + at + ":" + x); return x % 2 == 1; });
            default -> s.map(x -> { say("a" + at + ":" + x); return x; });
        };
    }

    static Stream<Integer> stage(Stream<Integer> s, int c, int at, Random r) {
        int inner = r.nextInt(10);
        int other = r.nextInt(10);
        return switch (c) {
            case 0 -> multi(s, at, 0);
            case 1 -> multi(s, at, 1);
            case 2 -> multi(s, at, 3);
            case 3 -> s.peek(x -> say("p" + at + ":" + x));
            case 4 -> s.filter(x -> { say("w" + at + ":" + x); return x % 2 == 1; });
            case 5 -> s.map(x -> { say("a" + at + ":" + x); return x; });
            case 6 -> s.takeWhile(x -> { say("t" + at + ":" + x); return x != 3; });
            case 7 -> s.dropWhile(x -> { say("d" + at + ":" + x); return x < 2; });
            case 8 -> s.limit(inner % 4);
            case 9 -> s.skip(1);
            case 10 -> s.distinct();
            case 11 -> s.sorted();
            case 12 -> s.flatMap(x -> { say("f" + at + ":" + x); return Stream.of(x, x + 1).peek(y -> say("i" + at + ":" + y)); });
            case 13 -> s.flatMap(x -> { say("f" + at + ":" + x); return multi(Stream.of(x, x + 1), at + 10, 2); });
            case 14 -> s.gather(gatherer(at, 2, false));
            case 15 -> s.gather(gatherer(at, -1, inner < 5));
            case 16 -> ints(ints(s.mapToInt(x -> x), at, inner), at + 10, other).boxed();
            case 17 -> longs(longs(s.mapToLong(x -> x), at, inner), at + 10, other).boxed().map(Long::intValue);
            case 18 -> doubles(doubles(s.mapToDouble(x -> x), at, inner), at + 10, other).boxed().map(Double::intValue);
            case 19 -> ints(s.<Integer>mapMulti((x, d) -> d.accept(x)).mapMultiToInt((x, d) -> {
                say("m" + at + ":" + x);
                d.accept(x);
                d.accept(x + 1);
            }), at + 10, other).boxed();
            case 20 -> longs(s.mapMultiToLong((x, d) -> { say("m" + at + ":" + x); d.accept(x); d.accept(x + 1); }), at + 10, other)
                    .mapToObj(x -> (int) x);
            case 21 -> doubles(s.mapMultiToDouble((x, d) -> { say("m" + at + ":" + x); d.accept(x); d.accept(x + 1); }), at + 10, other)
                    .mapToObj(x -> (int) x);
            default -> s.flatMapToInt(x -> { say("f" + at + ":" + x); return IntStream.of(x, x + 1).peek(y -> say("i" + at + ":" + y)); })
                    .boxed();
        };
    }

    static Object end(Stream<Integer> s, int terminal) {
        List<Integer> l = new ArrayList<>();
        switch (terminal) {
            case 0:
                return s.findFirst();
            case 1:
                return s.anyMatch(x -> { say("u" + x); return x > 1; });
            case 2:
                return s.allMatch(x -> { say("u" + x); return x < 2; });
            case 3:
                return s.noneMatch(x -> { say("u" + x); return x == 2; });
            case 4:
                return s.count();
            case 5:
                return s.toList();
            case 6:
                s.forEach(x -> { say("e" + x); l.add(x); });
                return l;
            case 7:
                Iterator<Integer> it = s.iterator();
                while (it.hasNext()) {
                    Integer x = it.next();
                    say("n" + x);
                    l.add(x);
                }
                return l;
            case 8:
                return s.reduce((a, b) -> a + b);
            default:
                Spliterator<Integer> sp = s.spliterator();
                sp.tryAdvance(l::add);
                return l;
        }
    }

    public static void main(String[] args) {
        Random r = new Random(555);
        for (int i = 0; i < 30000; i++) {
            int terminal = r.nextInt(10);
            Stream<Integer> s = Stream.of(3, 1, 2).peek(x -> say("S" + x));
            StringBuilder desc = new StringBuilder().append(terminal);
            int multiAt = r.nextInt(4);
            for (int at = 0; at < 4; at++) {
                int c = at == multiAt ? 1 + r.nextInt(2) : r.nextInt(23);
                desc.append('.').append(c);
                s = stage(s, c, at, r);
            }
            Object result;
            try {
                result = end(s, terminal);
            } catch (RuntimeException e) {
                result = e.getClass().getSimpleName();
            }
            System.out.println(desc + " " + result + " |" + log);
            log.setLength(0);
        }
    }
}
