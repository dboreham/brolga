import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * {@code addAll} with the collection itself or a view of itself. The documentation leaves most of
 * these undefined, so what is compared is what OpenJDK does.
 */
public class AddAllItself {
    enum Color { RED, GREEN, BLUE }

    static final class Own extends AbstractList<Integer> {
        final List<Integer> items = new ArrayList<>();

        @Override
        public Integer get(int index) {
            return items.get(index);
        }

        @Override
        public int size() {
            return items.size();
        }

        @Override
        public void add(int index, Integer value) {
            modCount++;
            items.add(index, value);
        }
    }

    static void report(String name, Callable<Object> call) {
        try {
            System.out.println(name + " " + call.call());
        } catch (Exception e) {
            System.out.println(name + " " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    static <C extends Collection<Integer>> C filled(C c, int size) {
        for (int i = 1; i <= size; i++) {
            c.add(i);
        }
        return c;
    }

    static void self(String name, Supplier<Collection<Integer>> make) {
        for (int size : new int[] {0, 1, 3, 20}) {
            // OpenJDK refuses a deque of one and takes itself here; the documentation says
            // neither.
            if (name.equals("ArrayDeque") && size == 1) {
                continue;
            }
            Collection<Integer> c = filled(make.get(), size);
            report(name + " " + size + " itself", () -> c.addAll(c) + " " + c);
        }
    }

    static void lists(String name, Supplier<List<Integer>> make) {
        self(name, make::get);
        for (int size : new int[] {0, 1, 3, 20}) {
            int from = Math.min(1, size);
            for (int at : new int[] {0, size / 2, size}) {
                List<Integer> c = filled(make.get(), size);
                report(name + " " + size + " itself at " + at, () -> c.addAll(at, c) + " " + c);
                List<Integer> d = filled(make.get(), size);
                report(name + " " + size + " subList at " + at,
                        () -> d.addAll(at, d.subList(from, size)) + " " + d);
            }
            List<Integer> c = filled(make.get(), size);
            report(name + " " + size + " subList", () -> c.addAll(c.subList(from, size)) + " " + c);
            List<Integer> d = filled(make.get(), size);
            report(name + " " + size + " reversed", () -> d.addAll(d.reversed()) + " " + d);
            List<Integer> e = filled(make.get(), size);
            report(name + " " + size + " unmodifiable",
                    () -> e.addAll(Collections.unmodifiableList(e)) + " " + e);
            List<Integer> f = filled(make.get(), size);
            report(name + " " + size + " reversed gets list",
                    () -> f.reversed().addAll(f) + " " + f);
            List<Integer> g = filled(make.get(), size);
            report(name + " " + size + " subList gets list",
                    () -> g.subList(from, size).addAll(g) + " " + g);
            List<Integer> h = filled(make.get(), size);
            report(name + " " + size + " subList gets itself", () -> {
                List<Integer> view = h.subList(from, size);
                return view.addAll(view) + " " + h;
            });
        }
    }

    static void deques(String name, Supplier<Deque<Integer>> make) {
        self(name, make::get);
        for (int size : new int[] {0, 1, 3, 20}) {
            Deque<Integer> d = filled(make.get(), size);
            report(name + " " + size + " reversed", () -> d.addAll(d.reversed()) + " " + d);
            // Whether OpenJDK takes this depends on whether the array has to grow.
            if (name.equals("ArrayDeque") && size == 20) {
                continue;
            }
            Deque<Integer> f = filled(make.get(), size);
            report(name + " " + size + " reversed gets deque",
                    () -> f.reversed().addAll(f) + " " + f);
        }
    }

    static void sorted(String name, Supplier<NavigableSet<Integer>> make) {
        self(name, make::get);
        for (int size : new int[] {0, 1, 3, 20}) {
            NavigableSet<Integer> a = filled(make.get(), size);
            report(name + " " + size + " descending", () -> a.addAll(a.descendingSet()) + " " + a);
            NavigableSet<Integer> b = filled(make.get(), size);
            report(name + " " + size + " headSet", () -> b.addAll(b.headSet(3, true)) + " " + b);
            NavigableSet<Integer> c = filled(make.get(), size);
            report(name + " " + size + " headSet gets set",
                    () -> c.headSet(100, true).addAll(c) + " " + c);
            NavigableSet<Integer> d = filled(make.get(), size);
            report(name + " " + size + " descending gets set",
                    () -> d.descendingSet().addAll(d) + " " + d);
        }
    }

    public static void main(String[] args) {
        lists("ArrayList", ArrayList::new);
        lists("LinkedList", LinkedList::new);
        lists("Vector", Vector::new);
        lists("Stack", Stack::new);
        lists("CopyOnWriteArrayList", CopyOnWriteArrayList::new);
        lists("synchronized ArrayList", () -> Collections.synchronizedList(new ArrayList<>()));
        lists("synchronized LinkedList", () -> Collections.synchronizedList(new LinkedList<>()));
        lists("checked ArrayList",
                () -> Collections.checkedList(new ArrayList<>(), Integer.class));
        lists("checked LinkedList",
                () -> Collections.checkedList(new LinkedList<>(), Integer.class));
        lists("AbstractList", Own::new);

        deques("LinkedList as deque", LinkedList::new);
        deques("ArrayDeque", ArrayDeque::new);
        deques("ConcurrentLinkedDeque", ConcurrentLinkedDeque::new);
        deques("LinkedBlockingDeque", LinkedBlockingDeque::new);

        self("PriorityQueue", PriorityQueue::new);
        self("ConcurrentLinkedQueue", ConcurrentLinkedQueue::new);
        self("LinkedBlockingQueue", LinkedBlockingQueue::new);
        self("ArrayBlockingQueue", () -> new ArrayBlockingQueue<>(100));
        self("synchronized Collection",
                () -> Collections.synchronizedCollection(new ArrayList<>()));
        self("checked Queue",
                () -> Collections.checkedQueue(new LinkedList<>(), Integer.class));
        self("asLifoQueue", () -> Collections.asLifoQueue(new ArrayDeque<>()));

        self("HashSet", HashSet::new);
        self("LinkedHashSet", LinkedHashSet::new);
        self("CopyOnWriteArraySet", CopyOnWriteArraySet::new);
        self("newKeySet", ConcurrentHashMap::newKeySet);
        self("newSetFromMap", () -> Collections.newSetFromMap(new HashMap<>()));
        sorted("TreeSet", TreeSet::new);
        sorted("ConcurrentSkipListSet", ConcurrentSkipListSet::new);
        sorted("synchronized TreeSet",
                () -> Collections.synchronizedNavigableSet(new TreeSet<>()));

        EnumSet<Color> colors = EnumSet.of(Color.RED, Color.BLUE);
        report("EnumSet itself", () -> colors.addAll(colors) + " " + colors);

        Map<Integer, Integer> map = new HashMap<>(Map.of(1, 2));
        report("keySet itself", () -> map.keySet().addAll(map.keySet()));
        report("values itself", () -> map.values().addAll(map.values()));
        TreeMap<Integer, Integer> tree = new TreeMap<>(Map.of(1, 2));
        report("navigableKeySet itself",
                () -> tree.navigableKeySet().addAll(tree.navigableKeySet()));

        for (List<Integer> source : List.of(new ArrayList<>(List.of(1, 2, 3)),
                new LinkedList<>(List.of(1, 2, 3)))) {
            report("unmodifiable walk", () -> {
                StringBuilder seen = new StringBuilder();
                for (Integer i : Collections.unmodifiableList(source)) {
                    seen.append(i);
                    source.add(0);
                }
                return seen;
            });
            report("unmodifiable remove", () -> {
                Iterator<Integer> it = Collections.unmodifiableList(source).iterator();
                it.next();
                it.remove();
                return source;
            });
            report("unmodifiable set", () -> {
                ListIterator<Integer> it = Collections.unmodifiableList(source).listIterator(1);
                it.next();
                it.set(9);
                return source;
            });
        }
        // LinkedList.addAll asks the source for its array and calls no add method.
        List<Integer> watched = new LinkedList<>() {
            @Override
            public void add(int index, Integer value) {
                System.out.println("add at " + index);
                super.add(index, value);
            }

            @Override
            public boolean add(Integer value) {
                System.out.println("add " + value);
                return super.add(value);
            }
        };
        report("watched", () -> watched.addAll(List.of(1, 2)) + " " + watched.addAll(1, watched)
                + " " + watched);
        report("watched outside", () -> watched.addAll(99, List.of(1)));
        // The message of a NullPointerException from the library differs.
        report("watched null", () -> {
            try {
                return watched.addAll(null);
            } catch (NullPointerException e) {
                return "refused";
            }
        });
        report("empty addAll keeps iterators", () -> {
            Iterator<Integer> it = watched.iterator();
            watched.addAll(List.of());
            return it.next();
        });
        List<Integer> back = new ArrayList<>(List.of(1, 2)).reversed();
        report("reversed outside", () -> back.addAll(3, List.of(4)));
        report("reversed at 1", () -> back.addAll(1, List.of(4, 5)) + " " + back);

        List<Integer> full = new ArrayList<>(List.of(1, 2));
        report("List.of as source", () -> full.addAll(List.copyOf(full)) + " " + full);
        ArrayBlockingQueue<Integer> bounded = filled(new ArrayBlockingQueue<>(4), 3);
        report("drainTo itself", () -> bounded.drainTo(bounded));
    }
}
