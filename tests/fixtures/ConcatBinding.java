import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * When Stream.concat binds its halves: every kind of source, changed between building the stream
 * and using it.
 *
 * <p>Compared are what is delivered or counted, and whether the change is reported. Not compared:
 * how far a walk gets before it throws, the size estimate of a walk that has begun, and how often
 * a spliterator is asked. {@link #differs} names the cases where the outcome itself differs.
 */
public class ConcatBinding {
    static StringBuilder seen = new StringBuilder();

    record Source(Supplier<Stream<Object>> stream, Runnable grow, Runnable shrink) {}

    static final class Positions extends AbstractList<Integer> implements RandomAccess {
        final ArrayList<Integer> in = new ArrayList<>(List.of(1, 2));

        public Integer get(int i) {
            return in.get(i);
        }

        public int size() {
            return in.size();
        }
    }

    @SuppressWarnings("unchecked")
    static <T> Stream<Object> up(Stream<T> s) {
        return (Stream<Object>) s;
    }

    static Source of(Collection<Integer> c) {
        return new Source(() -> up(c.stream()), () -> c.add(3), () -> c.remove(2));
    }

    static Source make(String kind) {
        List<Integer> two = List.of(1, 2);
        switch (kind) {
            case "ArrayList":
                return of(new ArrayList<>(two));
            case "LinkedList":
                return of(new LinkedList<>(two));
            case "Vector":
                return of(new Vector<>(two));
            case "ArrayDeque":
                return of(new ArrayDeque<>(two));
            case "HashSet":
                return of(new HashSet<>(two));
            case "LinkedHashSet":
                return of(new LinkedHashSet<>(two));
            case "TreeSet":
                return of(new TreeSet<>(two));
            case "PriorityQueue":
                return of(new PriorityQueue<>(two));
            case "subList": {
                ArrayList<Integer> list = new ArrayList<>(two);
                List<Integer> view = list.subList(0, 2);
                return new Source(() -> up(view.stream()), () -> view.add(3), () -> view.remove(1));
            }
            case "reversed": {
                ArrayList<Integer> list = new ArrayList<>(two);
                return new Source(() -> up(list.reversed().stream()), () -> list.add(3),
                        () -> list.remove(1));
            }
            case "keySet":
            case "values":
            case "entrySet": {
                HashMap<Integer, Integer> map = new HashMap<>(Map.of(1, 1, 2, 2));
                return new Source(() -> switch (kind) {
                    case "keySet" -> up(map.keySet().stream());
                    case "values" -> up(map.values().stream());
                    default -> up(map.entrySet().stream());
                }, () -> map.put(3, 3), () -> map.remove(2));
            }
            case "positions": {
                Positions list = new Positions();
                return new Source(() -> up(list.stream()), () -> list.in.add(3),
                        () -> list.in.remove(1));
            }
            case "asList": {
                Integer[] array = {1, 2};
                return new Source(() -> up(Arrays.asList(array).stream()), () -> array[0] = 3,
                        () -> array[1] = 4);
            }
            case "array": {
                Integer[] array = {1, 2};
                return new Source(() -> up(Arrays.stream(array)), () -> array[0] = 3,
                        () -> array[1] = 4);
            }
            case "collection": {
                ArrayList<Integer> list = new ArrayList<>(two);
                Collection<Integer> own = new AbstractCollection<>() {
                    public Iterator<Integer> iterator() {
                        seen.append("(iterator)");
                        return list.iterator();
                    }

                    public int size() {
                        seen.append("(size)");
                        return list.size();
                    }
                };
                return new Source(() -> up(own.stream()), () -> list.add(3), () -> list.remove(1));
            }
            case "spliterator":
            case "supplied": {
                ArrayList<Integer> list = new ArrayList<>(two);
                Supplier<Spliterator<Integer>> get = () -> {
                    seen.append("(get)");
                    return list.spliterator();
                };
                return new Source(() -> up(kind.equals("supplied")
                        ? StreamSupport.stream(get, Spliterator.SIZED | Spliterator.ORDERED, false)
                        : StreamSupport.stream(list.spliterator(), false)),
                        () -> list.add(3), () -> list.remove(1));
            }
            case "intSpliterator": {
                int[] size = {2};
                Spliterator.OfInt own = new Spliterators.AbstractIntSpliterator(2,
                        Spliterator.SIZED) {
                    int next;

                    public long estimateSize() {
                        seen.append("(estimate)");
                        return size[0] - next;
                    }

                    public boolean tryAdvance(IntConsumer action) {
                        if (next >= size[0]) {
                            return false;
                        }
                        action.accept(++next);
                        return true;
                    }
                };
                return new Source(() -> up(StreamSupport.intStream(own, false).boxed()),
                        () -> size[0] = 3, () -> size[0] = 1);
            }
            case "chars": {
                StringBuilder text = new StringBuilder("ab");
                return new Source(() -> up(text.chars().boxed()), () -> text.append('c'),
                        () -> text.setLength(1));
            }
            case "buffer": {
                StringBuffer text = new StringBuffer("ab");
                return new Source(() -> up(text.chars().boxed()), () -> text.setCharAt(1, 'z'),
                        () -> text.deleteCharAt(0));
            }
            case "codePoints": {
                StringBuilder text = new StringBuilder("ab");
                return new Source(() -> up(text.codePoints().boxed()), () -> text.append('c'),
                        () -> text.setLength(1));
            }
            case "bits": {
                BitSet bits = new BitSet();
                bits.set(1);
                bits.set(2);
                return new Source(() -> up(bits.stream().boxed()), () -> bits.set(3),
                        () -> bits.clear(2));
            }
            case "longs": {
                ArrayList<Integer> list = new ArrayList<>(two);
                return new Source(() -> up(list.stream().mapToLong(x -> x).boxed()),
                        () -> list.add(3), () -> list.remove(1));
            }
            case "doubles": {
                ArrayList<Integer> list = new ArrayList<>(two);
                return new Source(() -> up(list.stream().mapToDouble(x -> x).boxed()),
                        () -> list.add(3), () -> list.remove(1));
            }
            default:
                throw new AssertionError(kind);
        }
    }

    static Stream<Object> stage(Stream<Object> s, String stage) {
        return switch (stage) {
            case "none" -> s;
            case "map" -> s.map(x -> x);
            case "filter" -> s.filter(x -> true);
            case "sorted" -> s.sorted((a, b) -> 0);
            case "skip" -> s.skip(0);
            case "flatMap" -> s.flatMap(x -> Stream.of(x));
            default -> throw new AssertionError(stage);
        };
    }

    static void use(Stream<Object> s, String op) {
        switch (op) {
            case "count" -> seen.append(s.count());
            case "toList" -> seen.append(s.toList());
            case "forEach" -> s.forEach(seen::append);
            case "first" -> seen.append(s.anyMatch(x -> {
                seen.append(x);
                return false;
            }));
            case "spliterator" -> {
                var split = s.spliterator();
                long size = split.estimateSize();
                // An unsized estimate after a filter is a guess, not compared.
                seen.append('#').append(size == Long.MAX_VALUE ? "?" : "n").append(' ');
                split.forEachRemaining(seen::append);
            }
            case "stepped" -> {
                var split = s.spliterator();
                split.tryAdvance(seen::append);
                seen.append('#').append(split.estimateSize()).append(' ');
                while (split.tryAdvance(seen::append)) {
                }
            }
            case "iterator" -> s.iterator().forEachRemaining(seen::append);
            default -> throw new AssertionError(op);
        }
    }

    static String run(String kind, String place, String stage, String change, String op) {
        seen = new StringBuilder();
        Source first = make(kind);
        Source other = make("ArrayList");
        Source third = make("ArrayList");
        try {
            Stream<Object> half = stage(first.stream.get(), stage);
            Stream<Object> joined = switch (place) {
                case "left" -> Stream.concat(half, other.stream.get());
                case "right" -> Stream.concat(other.stream.get(), half);
                case "nestedLeft" ->
                    Stream.concat(Stream.concat(half, other.stream.get()), third.stream.get());
                case "nestedRight" ->
                    Stream.concat(other.stream.get(), Stream.concat(third.stream.get(), half));
                default -> throw new AssertionError(place);
            };
            seen.append(" | ");
            switch (change) {
                case "grow" -> first.grow.run();
                case "shrink" -> first.shrink.run();
                default -> {
                }
            }
            use(joined, op);
        } catch (RuntimeException e) {
            seen.append(' ').append(e.getClass().getSimpleName());
        }
        String out = seen.toString().replace("(estimate)", "");
        int used = out.indexOf(" | ");
        if (out.endsWith("ConcurrentModificationException") && used >= 0) {
            out = out.substring(0, used) + " | ConcurrentModificationException";
        }
        if (op.equals("stepped")) {
            out = out.replaceAll("#[0-9]+", "#");
        }
        // Neither is SIZED here, where the JVM's are.
        if (kind.equals("bits") || kind.equals("codePoints")) {
            out = out.replaceAll("#[0-9?n]+", "#");
        }
        return out;
    }

    /** The differences the status page lists. */
    static boolean differs(String kind, String stage, String change, String op) {
        if (change.equals("none")) {
            return false;
        }
        boolean hashed = kind.equals("HashSet") || kind.endsWith("Set") && kind.startsWith("key")
                || kind.equals("keySet") || kind.equals("values") || kind.equals("entrySet");
        // The JVM fails with an array error of its own where a sort meets more than was counted.
        if (stage.equals("sorted") && (hashed || kind.equals("TreeSet") || kind.equals("bits"))) {
            return true;
        }
        // The JVM's toList() fills an array of the size asked and finds one element too many.
        if (kind.equals("TreeSet") && change.equals("grow") && op.equals("toList")) {
            return true;
        }
        // A changed hash table is walked by the JVM's count(), and a changed BitSet is not bound here.
        return hashed && op.equals("count") || kind.equals("bits");
    }

    public static void main(String[] args) {
        String only = args.length > 0 ? args[0] : "";
        for (String kind : new String[] {"ArrayList", "LinkedList", "Vector", "ArrayDeque",
                "HashSet", "LinkedHashSet", "TreeSet", "PriorityQueue", "subList", "reversed",
                "keySet", "values", "entrySet", "positions", "asList", "array", "collection",
                "spliterator", "supplied", "intSpliterator", "chars", "codePoints", "bits",
                "longs", "doubles", "buffer"}) {
            for (String place : new String[] {"left", "right", "nestedLeft", "nestedRight"}) {
                for (String stage : new String[] {"none", "map", "filter", "sorted", "skip",
                        "flatMap"}) {
                    for (String change : new String[] {"none", "grow", "shrink"}) {
                        for (String op : new String[] {"count", "toList", "forEach", "first",
                                "spliterator", "stepped", "iterator"}) {
                            if (differs(kind, stage, change, op)) {
                                continue;
                            }
                            String line = kind + " " + place + " " + stage + " " + change + " "
                                    + op + ": " + run(kind, place, stage, change, op);
                            if (line.startsWith(only)) {
                                System.out.println(line);
                            }
                        }
                    }
                }
            }
        }
    }
}
