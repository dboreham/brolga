import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * java.util.Spliterators and java.util.stream.StreamSupport: sizes and characteristics of every
 * factory, the iterator adapters, AbstractSpliterator, and streams over spliterators, including
 * which spliterator methods a pipeline calls. An implicit NullPointerException prints without its
 * message.
 */
public class SpliteratorsAndStreamSupport {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            System.out.println(label + ": " + step.run());
        } catch (Exception e) {
            boolean implicit = e instanceof NullPointerException && (e.getMessage() == null || e.getMessage().startsWith("Cannot "));
            System.out.println(label + ": " + e.getClass().getName() + (implicit ? "" : ": " + e.getMessage()));
        }
    }

    /** Size and characteristics, then one element taken, then the size again and the rest. */
    static String walk(Spliterator<?> s) {
        StringBuilder sb = new StringBuilder();
        sb.append("chars=").append(Integer.toHexString(s.characteristics()));
        sb.append(" est=").append(s.estimateSize()).append(" exact=").append(s.getExactSizeIfKnown());
        boolean took = s.tryAdvance(e -> sb.append(" first=").append(e));
        sb.append(" took=").append(took);
        sb.append(" est=").append(s.estimateSize()).append(" exact=").append(s.getExactSizeIfKnown());
        List<Object> rest = new ArrayList<>();
        s.forEachRemaining(rest::add);
        sb.append(" rest=").append(rest).append(" est=").append(s.estimateSize());
        sb.append(" again=").append(s.tryAdvance(e -> sb.append(" unexpected ").append(e)));
        return sb.toString();
    }

    static String comparator(Spliterator<?> s) {
        try {
            return String.valueOf(s.getComparator());
        } catch (IllegalStateException e) {
            return "IllegalStateException";
        }
    }

    static Iterator<String> letters(String... values) {
        return Arrays.asList(values).iterator();
    }

    static PrimitiveIterator.OfInt ints(int... values) {
        return Arrays.stream(values).iterator();
    }

    /** A spliterator that logs which of its traversal methods a caller uses. */
    static final class Logged extends Spliterators.AbstractSpliterator<Integer> {
        final List<String> log = new ArrayList<>();
        int next;
        final int end;

        Logged(int end, long est, int characteristics) {
            super(est, characteristics);
            this.end = end;
        }

        @Override
        public boolean tryAdvance(Consumer<? super Integer> action) {
            log.add("tryAdvance");
            if (next >= end) {
                return false;
            }
            action.accept(next++);
            return true;
        }

        @Override
        public void forEachRemaining(Consumer<? super Integer> action) {
            log.add("forEachRemaining");
            while (next < end) {
                action.accept(next++);
            }
        }

    }

    static final class LoggedInts extends Spliterators.AbstractIntSpliterator {
        final List<String> log = new ArrayList<>();
        int next;

        LoggedInts(long est, int characteristics) {
            super(est, characteristics);
        }

        @Override
        public boolean tryAdvance(IntConsumer action) {
            log.add("tryAdvance");
            if (next >= 5) {
                return false;
            }
            action.accept(next++);
            return true;
        }
    }

    /** Whether a stream's spliterator is SIZED, and its size before and after one element. */
    static void sized(String label, Spliterator<?> s) {
        String line = "stream " + label + ": " + s.hasCharacteristics(Spliterator.SIZED) + " " + s.getExactSizeIfKnown();
        boolean took = s.tryAdvance(e -> { });
        System.out.println(line + " " + took + " " + s.hasCharacteristics(Spliterator.SIZED) + " " + s.getExactSizeIfKnown());
    }

    static void streamSizes() {
        List<Integer> v = List.of(3, 1, 2);
        sized("List.of", v.stream().spliterator());
        sized("ArrayList", new ArrayList<>(v).stream().spliterator());
        sized("Stream.of", Stream.of(1, 2).spliterator());
        sized("empty", Stream.empty().spliterator());
        sized("map", v.stream().map(x -> x).spliterator());
        sized("peek", v.stream().peek(x -> System.out.println("peek " + x)).spliterator());
        sized("concat", Stream.concat(v.stream(), Stream.of(4)).spliterator());
        sized("mapToObj", IntStream.range(0, 3).mapToObj(x -> x).spliterator());
        sized("mapToInt", v.stream().mapToInt(x -> x).spliterator());
        sized("int range", IntStream.range(0, 3).spliterator());
        sized("long", java.util.stream.LongStream.of(1, 2).spliterator());
        sized("double", java.util.stream.DoubleStream.of(1, 2).map(x -> x).spliterator());
        sized("chars", "abc".chars().spliterator());
        sized("sized spliterator", StreamSupport.stream(Spliterators.spliterator(new Object[] {1, 2}, 0), false).map(x -> x).spliterator());
        sized("filter", v.stream().filter(x -> true).spliterator());
        sized("distinct", v.stream().distinct().spliterator());
        sized("flatMap", v.stream().flatMap(Stream::of).spliterator());
        sized("takeWhile", v.stream().takeWhile(x -> true).spliterator());
        sized("iterate limit", Stream.iterate(1, x -> x).limit(3).spliterator());
        sized("unknown spliterator", StreamSupport.stream(Spliterators.spliteratorUnknownSize(v.iterator(), 0), false).spliterator());
        // Their sizes after an element follow the JVM's own buffering, so only the first answer counts.
        System.out.println("stream first sizes: " + new java.util.HashSet<>(v).stream().spliterator().getExactSizeIfKnown()
                + " " + v.stream().sorted().spliterator().getExactSizeIfKnown()
                + " " + v.stream().limit(2).spliterator().getExactSizeIfKnown()
                + " " + v.stream().skip(1).spliterator().getExactSizeIfKnown());
        List<Integer> late = new ArrayList<>(v);
        Spliterator<Integer> s = late.stream().spliterator();
        Spliterator<Integer> mapped = late.stream().map(x -> x).spliterator();
        late.add(4);
        System.out.println("stream late binding: " + s.getExactSizeIfKnown() + " " + mapped.getExactSizeIfKnown());
        Spliterator<Integer> all = v.stream().spliterator();
        all.forEachRemaining(x -> { });
        System.out.println("stream drained: " + all.estimateSize() + " " + all.tryAdvance(x -> { }) + " " + all.estimateSize());
        Spliterator<Integer> again = StreamSupport.stream(new ArrayList<>(v).stream().spliterator(), false).spliterator();
        System.out.println("stream of a stream: " + again.getExactSizeIfKnown());
    }

    /** Arrays.spliterator: flags, ranges and bounds messages, late reads, and the primitive kinds. */
    static void arraySpliterators() {
        String[] letters = {"a", "b", "c"};
        show("Arrays", () -> walk(Arrays.spliterator(letters)));
        show("Arrays range", () -> walk(Arrays.spliterator(letters, 1, 3)));
        show("Arrays empty range", () -> walk(Arrays.spliterator(letters, 3, 3)));
        show("Arrays int", () -> walk(Arrays.spliterator(new int[] {1, 2})));
        show("Arrays int range", () -> walk(Arrays.spliterator(new int[] {1, 2}, 0, 1)));
        show("Arrays long", () -> walk(Arrays.spliterator(new long[] {3, 4})));
        show("Arrays long range", () -> walk(Arrays.spliterator(new long[] {3, 4}, 1, 2)));
        show("Arrays double", () -> walk(Arrays.spliterator(new double[] {0.5})));
        show("Arrays double range", () -> walk(Arrays.spliterator(new double[] {0.5, 1.5}, 0, 2)));
        show("Arrays from past to", () -> Arrays.spliterator(letters, 2, 1));
        show("Arrays negative from", () -> Arrays.spliterator(letters, -1, 1));
        show("Arrays to past end", () -> Arrays.spliterator(letters, 0, 4));
        show("Arrays both past end", () -> Arrays.spliterator(letters, 5, 4));
        show("Arrays int from past to", () -> Arrays.spliterator(new int[1], 1, 0));
        show("Arrays long to past end", () -> Arrays.spliterator(new long[1], 0, 2));
        show("Arrays double negative from", () -> Arrays.spliterator(new double[1], -1, 1));
        show("Arrays null", () -> Arrays.spliterator((Object[]) null));
        show("Arrays null int", () -> Arrays.spliterator((int[]) null));
        show("Arrays null range", () -> Arrays.spliterator((long[]) null, 0, 0));
        show("Arrays comparator", () -> comparator(Arrays.spliterator(letters)));
        show("Arrays later write", () -> {
            String[] late = {"x"};
            Spliterator<String> s = Arrays.spliterator(late);
            late[0] = "y";
            return walk(s);
        });
    }

    public static void main(String[] args) {
        arraySpliterators();
        streamSizes();
        Object[] objects = {"a", "b", "c", "d"};
        show("array", () -> walk(Spliterators.spliterator(objects, 0)));
        show("array ordered", () -> walk(Spliterators.spliterator(objects, Spliterator.ORDERED | Spliterator.NONNULL)));
        show("array range", () -> walk(Spliterators.spliterator(objects, 1, 3, Spliterator.IMMUTABLE)));
        // Long.MAX_VALUE is a size like any other until a split: then only the part stops claiming it.
        show("split of the largest size", () -> {
            Spliterator<Object> whole = Spliterators.spliterator(Arrays.asList(objects).iterator(), Long.MAX_VALUE, 0);
            Spliterator<Object> part = whole.trySplit();
            return walk(part) + " | " + walk(whole);
        });
        show("int split of the largest size", () -> {
            Spliterator.OfInt whole = Spliterators.spliterator(IntStream.of(1, 2, 3).iterator(), Long.MAX_VALUE, Spliterator.ORDERED);
            Spliterator.OfInt part = whole.trySplit();
            return walk(part) + " | " + walk(whole);
        });
        show("array empty range", () -> walk(Spliterators.spliterator(objects, 2, 2, 0)));
        show("array bad range", () -> Spliterators.spliterator(objects, 3, 1, 0));
        show("array reversed negative", () -> Spliterators.spliterator(objects, -1, -2, 0));
        show("array range past end", () -> Spliterators.spliterator(objects, 1, 5, 0));
        show("array negative start", () -> Spliterators.spliterator(objects, -1, 2, 0));
        show("array null", () -> Spliterators.spliterator((Object[]) null, 0));
        show("array comparator", () -> comparator(Spliterators.spliterator(objects, 0)));
        show("array sorted comparator", () -> comparator(Spliterators.spliterator(objects, Spliterator.SORTED)));
        show("iterator sorted comparator", () -> comparator(Spliterators.spliterator(letters("a"), 1, Spliterator.SORTED)) + " "
                + comparator(Spliterators.spliteratorUnknownSize(letters("a"), Spliterator.SORTED)) + " "
                + comparator(Spliterators.spliteratorUnknownSize(letters("a"), 0)));
        show("abstract sorted comparator", () -> comparator(new Logged(1, 1, Spliterator.SORTED)));
        show("empty comparator", () -> comparator(Spliterators.emptySpliterator()));
        show("int array", () -> walk(Spliterators.spliterator(new int[] {5, 6, 7}, Spliterator.ORDERED)));
        show("int array range", () -> walk(Spliterators.spliterator(new int[] {5, 6, 7, 8}, 1, 3, 0)));
        show("int array bad range", () -> Spliterators.spliterator(new int[3], 2, 4, 0));
        show("long array", () -> walk(Spliterators.spliterator(new long[] {1L << 40, -1}, 0)));
        show("long array range", () -> walk(Spliterators.spliterator(new long[] {1, 2, 3}, 2, 3, Spliterator.DISTINCT)));
        show("double array", () -> walk(Spliterators.spliterator(new double[] {0.5, -0.0}, 0)));
        show("double array range", () -> walk(Spliterators.spliterator(new double[] {1, 2, 3}, 0, 1, 0)));
        show("collection", () -> walk(Spliterators.spliterator(List.of("x", "y", "z"), Spliterator.ORDERED)));
        show("iterator sized", () -> walk(Spliterators.spliterator(letters("p", "q", "r"), 3, Spliterator.ORDERED)));
        show("iterator sized wrong", () -> walk(Spliterators.spliterator(letters("p", "q"), 10, 0)));
        show("iterator sized concurrent", () -> walk(Spliterators.spliterator(letters("p"), 1, Spliterator.CONCURRENT)));
        show("iterator unknown", () -> walk(Spliterators.spliteratorUnknownSize(letters("m", "n"), Spliterator.ORDERED)));
        show("iterator unknown sized flag", () -> walk(Spliterators.spliteratorUnknownSize(letters("m"), Spliterator.SIZED | Spliterator.SUBSIZED)));
        show("iterator null", () -> Spliterators.spliteratorUnknownSize((Iterator<String>) null, 0));
        show("iterator sized null", () -> Spliterators.spliterator((Iterator<String>) null, 1, 0));
        show("int iterator", () -> walk(Spliterators.spliterator(ints(1, 2, 3), 3, 0)));
        show("int iterator unknown", () -> walk(Spliterators.spliteratorUnknownSize(ints(4, 5), Spliterator.NONNULL)));
        show("long iterator", () -> walk(Spliterators.spliterator(Arrays.stream(new long[] {9, 8}).iterator(), 2, 0)));
        show("long iterator unknown", () -> walk(Spliterators.spliteratorUnknownSize(Arrays.stream(new long[] {7}).iterator(), 0)));
        show("double iterator", () -> walk(Spliterators.spliterator(Arrays.stream(new double[] {1.5}).iterator(), 1, 0)));
        show("double iterator unknown", () -> walk(Spliterators.spliteratorUnknownSize(Arrays.stream(new double[] {2.5, 3.5}).iterator(), 0)));
        show("tryAdvance null", () -> Spliterators.spliterator(objects, 0).tryAdvance(null));
        show("forEachRemaining null", () -> {
            Spliterators.spliterator(objects, 0).forEachRemaining(null);
            return "no exception";
        });
        show("iterator tryAdvance null", () -> Spliterators.spliteratorUnknownSize(letters("a"), 0).tryAdvance(null));
        show("empty", () -> walk(Spliterators.emptySpliterator()));
        show("empty int", () -> walk(Spliterators.emptyIntSpliterator()));
        show("empty long", () -> walk(Spliterators.emptyLongSpliterator()));
        show("empty double", () -> walk(Spliterators.emptyDoubleSpliterator()));
        show("empty split", () -> Spliterators.emptySpliterator().trySplit());
        show("empty tryAdvance null", () -> Spliterators.emptySpliterator().tryAdvance(null));
        show("empty forEachRemaining null", () -> {
            Spliterators.emptyIntSpliterator().forEachRemaining((IntConsumer) null);
            return "no exception";
        });

        show("iterator adapter", () -> {
            Iterator<Object> it = Spliterators.iterator(Spliterators.spliterator(objects, 0));
            StringBuilder sb = new StringBuilder();
            sb.append(it.hasNext()).append(it.hasNext()).append(' ').append(it.next());
            it.forEachRemaining(e -> sb.append(',').append(e));
            sb.append(' ').append(it.hasNext());
            try {
                it.next();
            } catch (NoSuchElementException e) {
                sb.append(" NoSuchElementException");
            }
            return sb;
        });
        show("iterator adapter remove", () -> {
            Iterator<Object> it = Spliterators.iterator(Spliterators.spliterator(objects, 0));
            it.next();
            it.remove();
            return "removed";
        });
        show("iterator adapter laziness", () -> {
            Logged s = new Logged(3, 3, 0);
            Iterator<Integer> it = Spliterators.iterator(s);
            String before = s.log.toString();
            it.next();
            it.hasNext();
            it.hasNext();
            return before + " " + s.log;
        });
        show("int iterator adapter", () -> {
            PrimitiveIterator.OfInt it = Spliterators.iterator(Spliterators.spliterator(new int[] {3, 4}, 0));
            return it.nextInt() + " " + it.next() + " " + it.hasNext();
        });
        show("long iterator adapter", () -> {
            PrimitiveIterator.OfLong it = Spliterators.iterator(Spliterators.spliterator(new long[] {3}, 0));
            return it.nextLong() + " " + it.hasNext();
        });
        show("double iterator adapter", () -> {
            PrimitiveIterator.OfDouble it = Spliterators.iterator(Spliterators.spliterator(new double[] {0.25}, 0));
            return it.nextDouble() + " " + it.hasNext();
        });
        show("iterator adapter null", () -> Spliterators.iterator((Spliterator<String>) null));

        show("abstract", () -> walk(new Logged(4, 4, Spliterator.ORDERED)));
        show("abstract unknown", () -> walk(new Logged(2, Long.MAX_VALUE, 0)));
        show("abstract sized flag", () -> walk(new Logged(2, 2, Spliterator.SIZED)));
        show("abstract int", () -> walk(new LoggedInts(5, Spliterator.SIZED | Spliterator.ORDERED)));

        show("stream", () -> StreamSupport.stream(Spliterators.spliterator(objects, Spliterator.ORDERED), false)
                .map(o -> o + "!").collect(Collectors.toList()));
        show("stream not parallel", () -> StreamSupport.stream(Spliterators.spliterator(objects, 0), false).isParallel());
        show("stream parallel flag", () -> {
            Stream<Object> s = StreamSupport.stream(Spliterators.spliterator(objects, Spliterator.ORDERED), true);
            return s.isParallel() + " " + s.sequential().isParallel();
        });
        show("stream iterator source", () -> StreamSupport.stream(Spliterators.spliteratorUnknownSize(letters("a", "bb", "ccc"), Spliterator.ORDERED), false)
                .filter(s -> s.length() > 1).map(String::toUpperCase).collect(Collectors.joining("+")));
        show("stream lazy", () -> {
            Logged s = new Logged(10, 10, Spliterator.ORDERED);
            Stream<Integer> stream = StreamSupport.stream(s, false);
            String before = s.log.toString();
            Object first = stream.filter(i -> i > 2).findFirst().orElse(-1);
            return before + " " + first + " " + s.log;
        });
        show("stream forEach", () -> {
            Logged s = new Logged(3, 3, Spliterator.ORDERED);
            List<Integer> seen = new ArrayList<>();
            StreamSupport.stream(s, false).forEach(seen::add);
            return seen + " " + s.log.contains("forEachRemaining") + " " + s.log.contains("tryAdvance");
        });
        show("stream limit", () -> {
            Logged s = new Logged(100, Long.MAX_VALUE, Spliterator.ORDERED);
            List<Integer> seen = StreamSupport.stream(s, false).limit(3).collect(Collectors.toList());
            return seen + " " + s.log.stream().filter(m -> m.equals("tryAdvance")).count() + " " + s.log.contains("forEachRemaining");
        });
        show("stream iterator", () -> {
            Logged s = new Logged(3, 3, Spliterator.ORDERED);
            Iterator<Integer> it = StreamSupport.stream(s, false).map(i -> i * 2).iterator();
            return it.next() + " " + it.next() + " " + it.next() + " " + it.hasNext();
        });
        show("stream count sized", () -> {
            List<Integer> peeked = new ArrayList<>();
            long count = StreamSupport.stream(Spliterators.spliterator(new Object[] {1, 2, 3}, 0), false).peek(o -> peeked.add((Integer) o)).count();
            return count + " " + peeked;
        });
        show("stream count unknown", () -> {
            List<String> peeked = new ArrayList<>();
            long count = StreamSupport.stream(Spliterators.spliteratorUnknownSize(letters("a", "b"), 0), false).peek(peeked::add).count();
            return count + " " + peeked;
        });
        show("stream toArray", () -> Arrays.toString(StreamSupport.stream(Spliterators.spliterator(letters("u", "v"), 2, 0), false).toArray()));
        show("stream reused", () -> {
            Stream<Object> s = StreamSupport.stream(Spliterators.spliterator(objects, 0), false);
            s.count();
            return s.count();
        });
        show("stream null", () -> StreamSupport.stream((Spliterator<Object>) null, false));
        show("stream from supplier", () -> {
            List<String> log = new ArrayList<>();
            Stream<String> s = StreamSupport.stream(() -> {
                log.add("supplied");
                return Spliterators.spliterator(letters("s", "t"), 2, Spliterator.ORDERED);
            }, Spliterator.ORDERED | Spliterator.SIZED, false);
            String before = log.toString();
            String joined = s.collect(Collectors.joining(""));
            return before + " " + joined + " " + log;
        });
        show("stream from supplier parallel", () -> StreamSupport.stream(() -> Spliterators.spliterator(objects, 0), 0, true).isParallel());
        show("stream from null supplier", () -> StreamSupport.stream((java.util.function.Supplier<Spliterator<Object>>) null, 0, false));
        show("stream onClose", () -> {
            List<String> log = new ArrayList<>();
            try (Stream<Object> s = StreamSupport.stream(Spliterators.spliterator(objects, 0), false).onClose(() -> log.add("closed"))) {
                log.add("count " + s.count());
            }
            return log;
        });
        show("int stream", () -> StreamSupport.intStream(Spliterators.spliterator(new int[] {1, 2, 3, 4}, 0), false).map(i -> i * i).sum());
        show("int stream parallel", () -> StreamSupport.intStream(Spliterators.spliterator(new int[] {1}, 0), true).isParallel());
        show("int stream abstract", () -> {
            LoggedInts s = new LoggedInts(Long.MAX_VALUE, 0);
            int[] got = StreamSupport.intStream(s, false).filter(i -> i % 2 == 0).toArray();
            return Arrays.toString(got);
        });
        show("int stream from supplier", () -> StreamSupport.intStream(() -> Spliterators.spliterator(new int[] {7, 8}, 0), Spliterator.SIZED, false).boxed().collect(Collectors.toList()));
        show("long stream", () -> StreamSupport.longStream(Spliterators.spliterator(new long[] {10, 20}, 0), false).max().getAsLong());
        show("long stream from supplier", () -> StreamSupport.longStream(() -> Spliterators.spliterator(new long[] {3, 4}, 0), 0, false).count());
        show("double stream", () -> StreamSupport.doubleStream(Spliterators.spliterator(new double[] {1.5, 2.5}, 0), false).sum());
        show("double stream from supplier", () -> StreamSupport.doubleStream(() -> Spliterators.spliterator(new double[] {0.5}, 0), 0, false).average().getAsDouble());
        show("int stream null", () -> StreamSupport.intStream((Spliterator.OfInt) null, false));
        show("stream of list spliterator", () -> StreamSupport.stream(List.of(3, 1, 2).spliterator(), false).sorted().collect(Collectors.toList()));
        show("iterable to stream", () -> {
            Iterable<String> iterable = () -> letters("i", "j", "k");
            return StreamSupport.stream(iterable.spliterator(), false).collect(Collectors.joining("-"));
        });
        show("range stream spliterator back", () -> StreamSupport.intStream(IntStream.range(0, 4).spliterator(), false).sum());
    }
}
