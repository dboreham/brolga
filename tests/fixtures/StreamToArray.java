import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Vector;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.DoubleStream;
import java.util.stream.Gatherers;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

/** Stream.toArray with a generator whose array has another length than the one asked for. */
public class StreamToArray {
    static Stream<String> ab() {
        return Stream.of("a", "b");
    }

    static void run(String name, Supplier<Stream<?>> source) {
        for (int extra : new int[] {0, 2, -1}) {
            Object[][] made = new Object[1][];
            boolean parallel = source.get().isParallel();
            try {
                Object[] out = source.get().toArray(n -> {
                    System.out.print(name + " " + extra + " asked " + n);
                    made[0] = new Object[Math.max(0, n + extra)];
                    Arrays.fill(made[0], "x");
                    return made[0];
                });
                System.out.println(" -> " + Arrays.toString(out) + " " + (out == made[0]));
            } catch (RuntimeException e) {
                // A parallel stream words the refusal its own way, and may have written some slots.
                System.out.println(parallel ? " " + e.getClass().getName() : " " + e + " " + Arrays.toString(made[0]));
            }
        }
    }

    static void fails(String name, Supplier<Object> call) {
        try {
            System.out.println(name + " " + call.get());
        } catch (NullPointerException e) {
            System.out.println(name + " NPE");
        } catch (RuntimeException e) {
            System.out.println(name + " " + e);
        }
    }

    public static void main(String[] args) {
        run("of", () -> ab());
        run("empty", () -> Stream.empty());
        run("map", () -> ab().map(x -> x));
        run("peek", () -> ab().peek(x -> {}));
        run("unordered", () -> ab().unordered());
        run("sorted", () -> ab().sorted());
        run("limit", () -> ab().limit(5));
        run("skip", () -> ab().skip(0));
        run("sorted-limit", () -> ab().sorted().limit(5));
        run("concat", () -> Stream.concat(ab(), ab()));
        run("filter", () -> ab().filter(x -> true));
        run("filter-none", () -> ab().filter(x -> false));
        run("filter-sorted", () -> ab().filter(x -> true).sorted());
        run("filter-map", () -> ab().filter(x -> true).map(x -> x));
        run("filter-limit", () -> ab().filter(x -> true).limit(5));
        run("filter-skip", () -> ab().filter(x -> true).skip(0));
        run("distinct", () -> ab().distinct());
        run("distinct-sorted", () -> ab().distinct().sorted());
        run("flatMap", () -> ab().flatMap(x -> Stream.of(x)));
        run("mapMulti", () -> ab().<String>mapMulti((x, sink) -> sink.accept(x)));
        run("concat-filter", () -> Stream.concat(ab(), ab().filter(x -> true)));
        run("iterate", () -> Stream.iterate("a", x -> x.length() < 3, x -> x + "a"));
        run("generate", () -> Stream.generate(() -> "g").limit(2));
        run("takeWhile", () -> ab().takeWhile(x -> true));
        run("dropWhile", () -> ab().dropWhile(x -> false));
        run("gather", () -> ab().gather(Gatherers.windowFixed(1)));
        run("builder", () -> Stream.<String>builder().add("a").add("b").build());
        run("split", () -> Pattern.compile(",").splitAsStream("a,b"));
        run("lines", () -> "a\nb".lines());

        run("arraylist", () -> new ArrayList<>(List.of("a", "b")).stream());
        run("linkedlist", () -> new LinkedList<>(List.of("a", "b")).stream());
        run("vector", () -> new Vector<>(List.of("a", "b")).stream());
        run("sublist", () -> new ArrayList<>(List.of("a", "b", "c")).subList(0, 2).stream());
        run("linked-sublist", () -> new LinkedList<>(List.of("a", "b", "c")).subList(0, 2).stream());
        run("hashset", () -> new HashSet<>(List.of("a", "b")).stream());
        run("hashset-filter", () -> new HashSet<>(List.of("a", "b")).stream().filter(x -> true));
        run("linkedhashset", () -> new LinkedHashSet<>(List.of("a", "b")).stream());
        run("hashmap-keys", () -> new HashMap<>(Map.of("a", 1, "b", 2)).keySet().stream().sorted());
        run("linkedhashmap", () -> new LinkedHashMap<>(Map.of("a", 1)).values().stream());
        run("treeset", () -> new TreeSet<>(List.of("a", "b")).stream());
        run("headset", () -> new TreeSet<>(List.of("a", "b")).headSet("z").stream());
        run("headmap", () -> new TreeMap<>(Map.of("a", 1, "b", 2)).headMap("z").values().stream());
        run("deque", () -> new ArrayDeque<>(List.of("a", "b")).stream());
        run("priority", () -> new PriorityQueue<>(List.of("a", "b")).stream());
        run("listof", () -> List.of("a", "b").stream());
        run("setof", () -> Set.of("a").stream());
        run("asList", () -> Arrays.asList("a", "b").stream());
        run("ncopies", () -> Collections.nCopies(2, "a").stream());
        run("singleton", () -> Collections.singletonList("a").stream());
        run("synchronized", () -> Collections.synchronizedList(new ArrayList<>(List.of("a"))).stream());
        run("unmodifiable", () -> Collections.unmodifiableSet(new HashSet<>(List.of("a"))).stream());
        run("copyonwrite", () -> new CopyOnWriteArrayList<>(List.of("a")).stream());
        run("concurrentmap", () -> new ConcurrentHashMap<>(Map.of("a", 1)).keySet().stream());
        run("concurrentqueue", () -> new ConcurrentLinkedQueue<>(List.of("a")).stream());
        run("own", () -> new AbstractCollection<String>() {
            public int size() {
                return 1;
            }

            public Iterator<String> iterator() {
                return List.of("a").iterator();
            }
        }.stream());

        run("int-boxed", () -> IntStream.range(0, 2).boxed());
        run("int-filter", () -> IntStream.range(0, 2).filter(x -> true).boxed());
        run("int-sorted", () -> IntStream.of(2, 1).sorted().mapToObj(x -> x));
        run("int-limit", () -> IntStream.iterate(0, x -> x + 1).limit(2).boxed());
        run("int-flat", () -> IntStream.range(0, 2).flatMap(x -> IntStream.of(x)).boxed());
        run("long-filter", () -> LongStream.range(0, 2).filter(x -> true).mapToObj(x -> x));
        run("double-filter", () -> DoubleStream.of(1, 2).filter(x -> true).boxed());
        run("chars", () -> "ab".chars().boxed());
        run("builder-chars", () -> new StringBuilder("ab").chars().boxed());
        run("random", () -> new Random(1).ints(2).boxed());
        run("splittable", () -> new SplittableRandom(1).longs(2).boxed());

        run("par-filter", () -> ab().parallel().filter(x -> true));
        run("par-flatMap", () -> ab().parallel().flatMap(x -> Stream.of(x)));
        run("par-concat-filter", () -> Stream.concat(ab(), ab().filter(x -> true)).parallel());
        // A longer array is accepted here even though the size is known.
        run("par-of", () -> ab().parallel().map(x -> x));
        run("par-list", () -> new ArrayList<>(List.of("a", "b")).parallelStream());
        run("par-concat", () -> Stream.concat(Stream.of("a").parallel(), Stream.of("b")));
        run("par-empty", () -> Stream.empty().parallel());
        run("par-filter-sorted", () -> ab().parallel().filter(x -> true).sorted());
        run("par-distinct-filter", () -> ab().parallel().distinct().filter(x -> true));
        run("par-set-distinct", () -> new HashSet<>(List.of("a", "b")).parallelStream().distinct());
        run("par-iterate", () -> Stream.iterate("a", x -> x.length() < 3, x -> x + "a").parallel());
        run("par-generate", () -> Stream.generate(() -> "g").limit(2).parallel());
        run("par-takeWhile", () -> ab().parallel().takeWhile(x -> true));
        run("par-gather", () -> ab().parallel().gather(Gatherers.windowFixed(1)));
        run("sequential", () -> ab().parallel().sequential());

        fails("ase-sized", () -> ab().toArray(n -> new Integer[n]));
        fails("ase-unsized", () -> ab().filter(x -> true).toArray(n -> new Integer[n]));
        fails("short-and-type", () -> ab().filter(x -> true).toArray(n -> new Integer[0]));
        fails("null-array", () -> ab().filter(x -> true).toArray(n -> null));
        fails("null-array-empty", () -> Stream.of().filter(x -> true).toArray(n -> null));
        fails("null-generator", () -> ab().filter(x -> {
            System.out.println("saw " + x);
            return true;
        }).toArray((IntFunction<Object[]>) null));
    }
}
