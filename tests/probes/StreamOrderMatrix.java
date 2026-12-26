import java.util.*;
import java.util.stream.*;

/**
 * 30,000 random pipelines with a seed, every lambda logged. Compare the output of a compiled build
 * with the JVM's line by line (stream_order_matrix.py). A line is
 * terminal.source.stage.stage.stage.stage result |log, where a primitive
 * detour (16 to 18) is followed by its two inner stages as -a-b.
 */
public class StreamOrderMatrix {
    static final StringBuilder log = new StringBuilder();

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
        return Gatherer.ofSequential(() -> {
            say("I" + at);
            return new int[1];
        }, greedy ? Gatherer.Integrator.ofGreedy((s, x, d) -> in.integrate(s, x, d)) : in, (s, d) -> {
            say("F" + at + d.isRejecting());
            say(d.push(8) ? "+" : "-");
        });
    }

    static Stream<Integer> source(int c) {
        return switch (c) {
            case 0 -> Stream.of(3, 1, 2);
            case 1 -> new TreeSet<>(List.of(3, 1, 2)).stream();
            case 2 -> IntStream.range(1, 4).boxed();
            case 3 -> Stream.of(3, 1, 2).peek(x -> say("s" + x)).sorted();
            case 4 -> new ArrayList<>(List.of(3, 1, 2)).stream();
            case 5 -> Stream.of();
            default -> Stream.iterate(3, x -> x > 0, x -> x - 1);
        };
    }

    static IntStream ints(IntStream s, int at, int c) {
        return switch (c) {
            case 0 -> s.sorted();
            case 1 -> s.distinct();
            case 2 -> s.limit(2);
            case 3 -> s.peek(x -> say("p" + at + ":" + x));
            case 4 -> s.filter(x -> { say("w" + at + ":" + x); return x % 2 == 1; });
            case 5 -> s.takeWhile(x -> { say("t" + at + ":" + x); return x != 3; });
            case 6 -> s.asLongStream().mapToInt(x -> (int) x);
            case 7 -> s.mapMulti((x, d) -> { say("m" + at + ":" + x); d.accept(x); d.accept(x + 1); say("/m" + at); });
            case 8 -> IntStream.concat(s, IntStream.of(7).peek(x -> say("c" + at)));
            default -> s.map(x -> { say("a" + at + ":" + x); return x; });
        };
    }

    static LongStream longs(LongStream s, int at, int c) {
        return switch (c) {
            case 0 -> s.sorted();
            case 1 -> s.distinct();
            case 2 -> s.skip(1);
            case 3 -> s.peek(x -> say("p" + at + ":" + x));
            case 4 -> s.dropWhile(x -> { say("d" + at + ":" + x); return x < 2; });
            case 5 -> s.limit(0);
            case 6 -> s.asDoubleStream().mapToLong(x -> (long) x);
            case 7 -> s.flatMap(x -> { say("f" + at + ":" + x); return LongStream.of(x, x + 1).peek(y -> say("i" + at + ":" + y)); });
            case 8 -> LongStream.concat(LongStream.of(7).peek(x -> say("c" + at)), s);
            default -> s.unordered();
        };
    }

    static DoubleStream doubles(DoubleStream s, int at, int c) {
        return switch (c) {
            case 0 -> s.sorted();
            case 1 -> s.distinct();
            case 2 -> s.limit(1);
            case 3 -> s.peek(x -> say("p" + at + ":" + x));
            case 4 -> s.filter(x -> { say("w" + at + ":" + x); return x > 1; });
            case 5 -> s.mapMulti((x, d) -> { say("m" + at + ":" + x); d.accept(x); d.accept(x + 1); say("/m" + at); });
            default -> s.map(x -> { say("a" + at + ":" + x); return x; });
        };
    }

    static Stream<Integer> stage(Stream<Integer> s, int c, int at, Random r, StringBuilder desc) {
        int inner = r.nextInt(10);
        int other = r.nextInt(10);
        if (c >= 16 && c <= 18) {
            desc.append('-').append(c == 18 ? inner % 7 : inner).append('-').append(c == 18 ? other % 7 : other);
        }
        return switch (c) {
            case 0 -> s.peek(x -> say("p" + at + ":" + x));
            case 1 -> s.filter(x -> { say("w" + at + ":" + x); return x % 2 == 1; });
            case 2 -> s.map(x -> { say("a" + at + ":" + x); return x; });
            case 3 -> s.takeWhile(x -> { say("t" + at + ":" + x); return x != 3; });
            case 4 -> s.dropWhile(x -> { say("d" + at + ":" + x); return x < 2; });
            case 5 -> s.limit(inner % 4);
            case 6 -> s.skip(1);
            case 7 -> s.distinct();
            case 8, 9 -> s.sorted();
            case 10 -> s.sorted(Comparator.reverseOrder());
            case 11 -> s.unordered();
            case 12 -> s.flatMap(x -> { say("f" + at + ":" + x); return Stream.of(x, x + 1).peek(y -> say("i" + at + ":" + y)); });
            case 13 -> s.<Integer>mapMulti((x, d) -> {
                say("m" + at + ":" + x);
                d.accept(x);
                d.accept(x + 1);
                say("/m" + at);
            });
            case 14 -> s.gather(gatherer(at, 2, false));
            case 15 -> s.gather(gatherer(at, -1, inner < 5));
            case 16 -> ints(ints(s.mapToInt(x -> x), at, inner), at + 10, other).boxed();
            case 17 -> longs(longs(s.mapToLong(x -> x), at, inner), at + 10, other).boxed().map(Long::intValue);
            case 18 -> doubles(doubles(s.mapToDouble(x -> x), at, inner % 7), at + 10, other % 7).boxed().map(Double::intValue);
            case 19 -> Stream.concat(s, Stream.of(7).peek(x -> say("c" + at)));
            case 20 -> Stream.concat(Stream.of(0).peek(x -> say("c" + at)), s);
            default -> s.sorted().peek(x -> say("q" + at + ":" + x)).sorted();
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
                return s.count();
            case 3:
                return s.toList();
            case 4:
                s.forEach(x -> { say("e" + x); l.add(x); });
                return l;
            case 5: {
                Iterator<Integer> it = s.iterator();
                while (it.hasNext()) {
                    Integer x = it.next();
                    say("n" + x);
                    l.add(x);
                }
                return l;
            }
            case 6:
                s.iterator().forEachRemaining(x -> { say("e" + x); l.add(x); });
                return l;
            case 7: {
                Iterator<Integer> it = s.iterator();
                if (it.hasNext()) {
                    say("n" + it.next());
                }
                it.forEachRemaining(x -> { say("e" + x); l.add(x); });
                return l;
            }
            case 8:
                s.spliterator().forEachRemaining(x -> { say("e" + x); l.add(x); });
                return l;
            case 9: {
                Spliterator<Integer> sp = s.spliterator();
                sp.tryAdvance(x -> say("n" + x));
                sp.forEachRemaining(x -> { say("e" + x); l.add(x); });
                return l;
            }
            default: {
                Iterator<Integer> it = s.iterator();
                for (int i = 0; i < 2 && it.hasNext(); i++) {
                    say("n" + it.next());
                }
                return l;
            }
        }
    }

    public static void main(String[] args) {
        Random r = new Random(623);
        for (int i = 0; i < 30000; i++) {
            int terminal = r.nextInt(11);
            int from = r.nextInt(7);
            StringBuilder desc = new StringBuilder().append(terminal).append('.').append(from);
            Object result;
            try {
                Stream<Integer> s = source(from).peek(x -> say("S" + x));
                for (int at = 0; at < 4; at++) {
                    int c = r.nextInt(22);
                    desc.append('.').append(c);
                    s = stage(s, c, at, r, desc);
                }
                result = end(s, terminal);
            } catch (RuntimeException e) {
                result = e.getClass().getSimpleName();
            }
            System.out.println(desc + " " + result + " |" + log);
            log.setLength(0);
        }
    }
}
