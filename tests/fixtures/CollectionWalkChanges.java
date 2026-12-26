import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * A collection changed during a walk: what is still visited and when the
 * ConcurrentModificationException comes, for each kind of walk. ArrayDeque, EnumSet and the
 * removals that depend on how the JDK stores elements are left out, and so are the walks of tree and
 * identity collections; the status page lists the differences.
 */
public class CollectionWalkChanges {
    static final int[] seen = {0};

    record Source(String name, Supplier<Object[]> make) {}

    static Source collection(String name, Supplier<Collection<Integer>> make) {
        return new Source(name, () -> {
            var c = make.get();
            c.addAll(List.of(1, 2, 3));
            return new Object[] {c, (Runnable) () -> c.add(100 + seen[0])};
        });
    }

    static Source map(String name, Supplier<Map<Integer, Integer>> make, String view) {
        return new Source(name + "." + view, () -> {
            var m = make.get();
            for (int i = 1; i <= 3; i++) {
                m.put(i, i);
            }
            Collection<?> c = view.equals("keys") ? m.keySet() : view.equals("values") ? m.values() : m.entrySet();
            return new Object[] {c, (Runnable) () -> m.put(100 + seen[0], 0)};
        });
    }

    @SuppressWarnings("unchecked")
    static String walk(Source source, BiConsumer<Collection<Object>, Consumer<Object>> walk) {
        seen[0] = 0;
        Object[] made = source.make.get();
        Runnable change = (Runnable) made[1];
        Consumer<Object> action = x -> {
            if (++seen[0] == 1) {
                change.run();
            }
        };
        String result = "ok";
        try {
            walk.accept((Collection<Object>) made[0], action);
        } catch (ConcurrentModificationException e) {
            result = "CME";
        }
        return seen[0] + " " + result;
    }

    static Map<String, BiConsumer<Collection<Object>, Consumer<Object>>> walks() {
        var walks = new LinkedHashMap<String, BiConsumer<Collection<Object>, Consumer<Object>>>();
        walks.put("spliterator.forEachRemaining", (c, a) -> c.spliterator().forEachRemaining(a));
        walks.put("tryAdvance", (c, a) -> {
            var s = c.spliterator();
            while (s.tryAdvance(a) && seen[0] < 20) {
            }
        });
        walks.put("tryAdvance then rest", (c, a) -> {
            var s = c.spliterator();
            s.tryAdvance(a);
            s.forEachRemaining(a);
        });
        walks.put("forEach", (c, a) -> c.forEach(a));
        walks.put("iterator.forEachRemaining", (c, a) -> c.iterator().forEachRemaining(a));
        walks.put("stream.forEach", (c, a) -> c.stream().forEach(a));
        walks.put("map.forEach", (c, a) -> c.stream().map(x -> x).forEach(a));
        walks.put("sorted.forEach", (c, a) -> c.stream().sorted().forEach(a));
        walks.put("anyMatch", (c, a) -> c.stream().anyMatch(x -> {
            a.accept(x);
            return false;
        }));
        walks.put("limit", (c, a) -> c.stream().limit(10).forEach(a));
        walks.put("flatMap.limit", (c, a) -> c.stream().flatMap(Stream::of).limit(10).forEach(a));
        walks.put("stream.iterator.forEachRemaining", (c, a) -> c.stream().iterator().forEachRemaining(a));
        walks.put("limit.iterator.forEachRemaining", (c, a) -> c.stream().limit(10).iterator().forEachRemaining(a));
        walks.put("stream.iterator.next", (c, a) -> {
            var i = c.stream().iterator();
            while (i.hasNext() && seen[0] < 20) {
                a.accept(i.next());
            }
        });
        walks.put("stream.spliterator", (c, a) -> c.stream().spliterator().forEachRemaining(a));
        walks.put("mapToInt.iterator", (c, a) -> c.stream().mapToInt(x -> 1).iterator().forEachRemaining((int x) -> a.accept(x)));
        walks.put("mapToLong.iterator", (c, a) -> c.stream().mapToLong(x -> 1).iterator().forEachRemaining((long x) -> a.accept(x)));
        walks.put("mapToDouble.spliterator", (c, a) -> c.stream().mapToDouble(x -> 1).spliterator().forEachRemaining((double x) -> a.accept(x)));
        return walks;
    }

    public static void main(String[] args) {
        var sources = new ArrayList<Source>();
        sources.add(collection("ArrayList", ArrayList::new));
        sources.add(collection("ArrayList.subList", () -> new Growing()));
        sources.add(collection("LinkedList", LinkedList::new));
        sources.add(collection("Vector", Vector::new));
        sources.add(collection("Stack", Stack::new));
        sources.add(collection("PriorityQueue", PriorityQueue::new));
        sources.add(collection("HashSet", HashSet::new));
        sources.add(collection("LinkedHashSet", LinkedHashSet::new));
        for (String view : new String[] {"keys", "values", "entries"}) {
            sources.add(map("HashMap", HashMap::new, view));
            sources.add(map("LinkedHashMap", LinkedHashMap::new, view));
            sources.add(map("Hashtable", Hashtable::new, view));
        }
        var walks = walks();
        for (var source : sources) {
            System.out.println("== " + source.name);
            walks.forEach((name, how) -> {
                // Entries do not compare, so a sorted stream of them is not asked for.
                if (!(name.startsWith("sorted") && source.name.endsWith("entries"))) {
                    System.out.println(name + ": " + walk(source, how));
                }
            });
        }
        changes();
        afterThrow();
    }

    /** A view of all of an ArrayList; adding to it grows the list under the walk. */
    static final class Growing extends AbstractList<Integer> {
        private final ArrayList<Integer> list = new ArrayList<>();
        private List<Integer> view;

        @Override
        public boolean addAll(Collection<? extends Integer> c) {
            return list.addAll(c);
        }

        @Override
        public boolean add(Integer e) {
            return list.add(e);
        }

        @Override
        public Integer get(int index) {
            return view().get(index);
        }

        @Override
        public int size() {
            return view().size();
        }

        private List<Integer> view() {
            if (view == null) {
                view = list.subList(0, list.size());
            }
            return view;
        }

        @Override
        public Spliterator<Integer> spliterator() {
            return view().spliterator();
        }

        @Override
        public Stream<Integer> stream() {
            return view().stream();
        }

        @Override
        public Iterator<Integer> iterator() {
            return view().iterator();
        }

        @Override
        public void forEach(Consumer<? super Integer> action) {
            view().forEach(action);
        }
    }

    /** The throw comes from the tryAdvance that made the change, or from the next one. */
    static void changes() {
        System.out.println("== which tryAdvance");
        List<Collection<Integer>> all = List.of(new ArrayList<>(), new PriorityQueue<>(), new LinkedList<>(), new HashSet<>(), new Vector<>());
        for (var c : all) {
            c.addAll(List.of(1, 2, 3));
            var s = c.spliterator();
            var calls = new ArrayList<Integer>();
            String result = "ok";
            int call = 0;
            try {
                boolean more = true;
                while (more) {
                    call++;
                    more = s.tryAdvance(x -> {
                        calls.add(x);
                        if (calls.size() == 2) {
                            c.add(9);
                        }
                    });
                }
            } catch (ConcurrentModificationException e) {
                result = "CME";
            }
            System.out.println(c.getClass().getSimpleName() + " call " + call + " " + result);
        }
    }

    /** An action that throws: the exception gets out of a fresh iterator's forEachRemaining. */
    static void afterThrow() {
        System.out.println("== after a throw");
        var i = new HashSet<>(List.of(1, 2, 3)).stream().iterator();
        try {
            i.forEachRemaining(x -> {
                throw new IllegalStateException("stop at " + x);
            });
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage() + " " + i.hasNext());
        }
    }
}
