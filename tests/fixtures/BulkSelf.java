import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/**
 * Every bulk method of a collection or map with itself or a view of itself as the argument, for
 * every ordered pair of views of one source, each on a fresh source of no, one and three elements.
 */
public class BulkSelf {
    record View<S>(String name, Function<S, Object> of) {}

    static final int[] SIZES = {0, 1, 3};
    static final StringBuilder OUT = new StringBuilder();

    static final Set<String> ENDLESS = Set.of("ConcurrentLinkedDeque", "LinkedBlockingDeque");

    /** The views that walk a deque from its head to its tail. */
    static final Set<String> FORWARD =
            Set.of("it", "unmodifiable", "synchronized", "checked", "checkedQueue", "lifo");

    /**
     * The additions for which the JVM's walk of the source meets what is added and never ends.
     * Here the source is read once.
     */
    static boolean endless(String to, String from) {
        boolean atHead = to.equals("reversed") || to.equals("lifo");
        return atHead && (from.equals("reversed") || from.equals("reversed.lifo"))
                || to.equals("reversed.lifo") && FORWARD.contains(from);
    }

    /** A {@code LinkedBlockingQueue} walks a wrapper of itself as it grows, here and on the JVM. */
    static boolean loopsOnBoth(String to, String from) {
        return (to.equals("it") || to.equals("synchronized"))
                && (from.equals("unmodifiable") || from.equals("synchronized") || from.equals("checked"));
    }

    /**
     * What differs from the JVM, by name. All are additions to a list or deque while walking it
     * through a view, which the documentation leaves undefined.
     */
    static boolean differs(String family, int size, String to, String op, String from) {
        if (size == 0 || !op.equals("addAll") || !FORWARD.contains(from)) {
            return false;
        }
        // An ArrayDeque given a forward view of itself throws on both, after all of it was added
        // on the JVM and after part of it here; of one element, nothing is thrown here.
        if (family.equals("ArrayDeque")) {
            return to.equals("it") || to.equals("synchronized");
        }
        // The JVM's walk of a linked list of one element throws once it has grown.
        return family.equals("LinkedList as deque") && size == 1
                && (to.equals("lifo") || to.equals("reversed.lifo"));
    }

    static <S> View<S> view(String name, Function<S, Object> of) {
        return new View<>(name, of);
    }

    static String thrown(Supplier<Object> call) {
        try {
            return String.valueOf(call.get());
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static String state(Object source, boolean sorted) {
        List<String> items = new ArrayList<>();
        if (source instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                items.add(e.getKey() + "=" + e.getValue());
                if (items.size() > 40) {
                    break;
                }
            }
        } else {
            for (Object item : (Collection<?>) source) {
                items.add(String.valueOf(item));
                if (items.size() > 40) {
                    break;
                }
            }
        }
        if (sorted) {
            Collections.sort(items);
        }
        return items.toString();
    }

    @SuppressWarnings("unchecked")
    static <S> void collections(String family, IntFunction<S> make, boolean sorted, List<View<S>> views) {
        System.out.println("family " + family);
        String[] ops = {"addAll", "removeAll", "retainAll", "containsAll", "removeIf", "equals", "addAllAt"};
        for (int size : SIZES) {
            for (View<S> to : views) {
                for (View<S> from : views) {
                    for (String op : ops) {
                        S source = make.apply(size);
                        Collection<Object> target;
                        Collection<Object> other;
                        try {
                            target = (Collection<Object>) to.of().apply(source);
                            other = (Collection<Object>) from.of().apply(source);
                        } catch (RuntimeException e) {
                            continue;
                        }
                        if (op.equals("addAllAt") && !(target instanceof List<?>)) {
                            continue;
                        }
                        if (size > 0 && op.equals("addAll") && ENDLESS.contains(family)
                                && endless(to.name(), from.name())
                                || family.equals("LinkedBlockingQueue") && op.equals("addAll")
                                && size > 0 && loopsOnBoth(to.name(), from.name())
                                || differs(family, size, to.name(), op, from.name())) {
                            continue;
                        }
                        // Named before the call, so that a call that never returns shows which.
                        System.out.print(size + " " + to.name() + "." + op + "(" + from.name() + "): ");
                        System.out.flush();
                        System.out.print(thrown(() -> switch (op) {
                            case "addAll" -> target.addAll(other);
                            case "removeAll" -> target.removeAll(other);
                            case "retainAll" -> target.retainAll(other);
                            case "containsAll" -> target.containsAll(other);
                            case "removeIf" -> target.removeIf(other::contains);
                            case "equals" -> target.equals(other);
                            default -> ((List<Object>) target).addAll(target.size() / 2, other);
                        }));
                        System.out.println(" " + thrown(() -> state(source, sorted)));
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    static <S> void maps(String family, IntFunction<S> make, boolean sorted, List<View<S>> views) {
        System.out.println("family " + family);
        for (int size : SIZES) {
            for (View<S> to : views) {
                for (View<S> from : views) {
                    for (String op : new String[] {"putAll", "equals"}) {
                        S source = make.apply(size);
                        Map<Object, Object> target;
                        Map<Object, Object> other;
                        try {
                            target = (Map<Object, Object>) to.of().apply(source);
                            other = (Map<Object, Object>) from.of().apply(source);
                        } catch (RuntimeException e) {
                            continue;
                        }
                        System.out.print(size + " " + to.name() + "." + op + "(" + from.name() + "): ");
                        System.out.flush();
                        System.out.print(thrown(() -> {
                            if (op.equals("equals")) {
                                return target.equals(other);
                            }
                            target.putAll(other);
                            return "done";
                        }));
                        System.out.println(" " + thrown(() -> state(source, sorted)));
                    }
                }
            }
        }
    }

    static <C extends Collection<Integer>> IntFunction<C> filled(Supplier<C> make) {
        return size -> {
            C c = make.get();
            for (int i = 1; i <= size; i++) {
                c.add(i);
            }
            return c;
        };
    }

    static <M extends Map<Integer, Integer>> IntFunction<M> mapped(Supplier<M> make) {
        return size -> {
            M m = make.get();
            for (int i = 1; i <= size; i++) {
                m.put(i, i * 10);
            }
            return m;
        };
    }

    static <S extends Collection<Integer>> List<View<S>> plain() {
        return new ArrayList<>(List.of(
                view("it", c -> c),
                view("unmodifiable", c -> Collections.unmodifiableCollection(c)),
                view("synchronized", c -> Collections.synchronizedCollection(c)),
                view("checked", c -> Collections.checkedCollection(c, Integer.class))));
    }

    static <S extends List<Integer>> void list(String family, Supplier<S> make) {
        List<View<S>> views = plain();
        views.add(view("reversed", l -> l.reversed()));
        views.add(view("sub", l -> l.subList(0, l.size())));
        views.add(view("tail", l -> l.subList(Math.min(1, l.size()), l.size())));
        views.add(view("reversed.sub", l -> l.reversed().subList(0, l.size())));
        views.add(view("sub.reversed", l -> l.subList(0, l.size()).reversed()));
        views.add(view("unmodifiableList", l -> Collections.unmodifiableList(l)));
        views.add(view("unmodifiableList.reversed", l -> Collections.unmodifiableList(l).reversed()));
        views.add(view("synchronizedList", l -> Collections.synchronizedList(l)));
        views.add(view("checkedList", l -> Collections.checkedList(l, Integer.class)));
        collections(family, filled(make), false, views);
    }

    static <S extends Deque<Integer>> void deque(String family, Supplier<S> make) {
        List<View<S>> views = plain();
        views.add(view("reversed", d -> d.reversed()));
        views.add(view("checkedQueue", d -> Collections.checkedQueue(d, Integer.class)));
        views.add(view("lifo", d -> Collections.asLifoQueue(d)));
        views.add(view("reversed.lifo", d -> Collections.asLifoQueue(d.reversed())));
        collections(family, filled(make), false, views);
    }

    static <S extends Set<Integer>> List<View<S>> setViews() {
        List<View<S>> views = plain();
        views.add(view("unmodifiableSet", s -> Collections.unmodifiableSet(s)));
        views.add(view("synchronizedSet", s -> Collections.synchronizedSet(s)));
        views.add(view("checkedSet", s -> Collections.checkedSet(s, Integer.class)));
        return views;
    }

    static <S extends SequencedSet<Integer>> List<View<S>> sequencedViews() {
        List<View<S>> views = setViews();
        views.add(view("reversed", s -> s.reversed()));
        views.add(view("unmodifiableSequencedSet", s -> Collections.unmodifiableSequencedSet(s)));
        return views;
    }

    static <S extends NavigableSet<Integer>> void navigable(String family, Supplier<S> make) {
        List<View<S>> views = sequencedViews();
        views.add(view("descending", s -> s.descendingSet()));
        views.add(view("head", s -> s.headSet(2, true)));
        views.add(view("tail", s -> s.tailSet(2, true)));
        views.add(view("sub", s -> s.subSet(0, true, 9, true)));
        views.add(view("descending.tail", s -> s.descendingSet().tailSet(2, true)));
        views.add(view("unmodifiableNavigableSet", s -> Collections.unmodifiableNavigableSet(s)));
        views.add(view("synchronizedSortedSet", s -> Collections.synchronizedSortedSet(s)));
        collections(family, filled(make), false, views);
    }

    static <M extends Map<Integer, Integer>> List<View<M>> mapViews() {
        return new ArrayList<>(List.of(
                view("it", m -> m),
                view("unmodifiableMap", m -> Collections.unmodifiableMap(m)),
                view("synchronizedMap", m -> Collections.synchronizedMap(m)),
                view("checkedMap", m -> Collections.checkedMap(m, Integer.class, Integer.class))));
    }

    /** The key, value and entry views of each map view, each kind among itself. */
    static <M extends Map<Integer, Integer>> void map(String family, Supplier<M> make, boolean sorted,
            List<View<M>> views) {
        maps(family, mapped(make), sorted, views);
        List<View<M>> keys = new ArrayList<>();
        List<View<M>> values = new ArrayList<>();
        List<View<M>> entries = new ArrayList<>();
        for (View<M> v : views) {
            keys.add(view(v.name() + ".keys", m -> ((Map<?, ?>) v.of().apply(m)).keySet()));
            values.add(view(v.name() + ".values", m -> ((Map<?, ?>) v.of().apply(m)).values()));
            entries.add(view(v.name() + ".entries", m -> ((Map<?, ?>) v.of().apply(m)).entrySet()));
        }
        for (List<View<M>> kind : List.of(keys, values, entries)) {
            View<M> first = kind.get(0);
            kind.add(view("unmodifiable(" + first.name() + ")",
                    m -> Collections.unmodifiableCollection((Collection<?>) first.of().apply(m))));
            kind.add(view("synchronized(" + first.name() + ")",
                    m -> Collections.synchronizedCollection((Collection<?>) first.of().apply(m))));
        }
        collections(family + " keys", mapped(make), sorted, keys);
        collections(family + " values", mapped(make), sorted, values);
        collections(family + " entries", mapped(make), sorted, entries);
    }

    static <M extends SequencedMap<Integer, Integer>> List<View<M>> sequencedMapViews() {
        List<View<M>> views = mapViews();
        views.add(view("reversed", m -> m.reversed()));
        return views;
    }

    static <M extends NavigableMap<Integer, Integer>> List<View<M>> navigableMapViews() {
        List<View<M>> views = sequencedMapViews();
        views.add(view("descending", m -> m.descendingMap()));
        views.add(view("tail", m -> m.tailMap(2, true)));
        views.add(view("unmodifiableNavigableMap", m -> Collections.unmodifiableNavigableMap(m)));
        return views;
    }

    /** Reversed lists and their sublists asked to change nothing: an unmodifiable one refuses. */
    static void empty() {
        List<Supplier<List<Integer>>> bases = List.of(
                ArrayList::new,
                () -> new ArrayList<>(List.of(1, 2)),
                () -> new LinkedList<>(List.of(1, 2)),
                () -> new CopyOnWriteArrayList<>(List.of(1, 2)),
                () -> List.of(),
                () -> List.of(1),
                () -> List.of(1, 2),
                () -> List.of(1, 2, 3),
                () -> Arrays.asList(1, 2),
                () -> Collections.unmodifiableList(new ArrayList<>(List.of(1, 2))),
                () -> Collections.emptyList(),
                () -> Collections.singletonList(1),
                () -> Collections.nCopies(2, 1),
                () -> new ArrayList<>(List.of(1, 2)).stream().toList());
        List<Function<List<Integer>, List<Integer>>> shapes = List.of(
                l -> l.reversed(),
                l -> l.reversed().subList(0, l.size()),
                l -> l.subList(0, l.size()).reversed(),
                l -> l.reversed().reversed());
        String[] ops = {"addAll", "addAllAt", "removeAll", "retainAll", "containsAll", "removeIf",
            "replaceAll", "sort", "clear", "remove"};
        for (int base = 0; base < bases.size(); base++) {
            for (int shape = 0; shape < shapes.size(); shape++) {
                for (String op : ops) {
                    List<Integer> source = bases.get(base).get();
                    List<Integer> list = shapes.get(shape).apply(source);
                    System.out.println("empty " + base + " " + shape + " " + op + ": " + thrown(() -> {
                        switch (op) {
                            case "addAll" -> {
                                return list.addAll(List.of());
                            }
                            case "addAllAt" -> {
                                return list.addAll(0, List.of());
                            }
                            case "removeAll" -> {
                                return list.removeAll(List.of());
                            }
                            case "retainAll" -> {
                                return list.retainAll(source);
                            }
                            case "containsAll" -> {
                                return list.containsAll(List.of());
                            }
                            case "removeIf" -> {
                                return list.removeIf(x -> false);
                            }
                            case "replaceAll" -> list.replaceAll(x -> x);
                            case "sort" -> list.sort(null);
                            case "clear" -> list.clear();
                            default -> {
                                return list.remove(Integer.valueOf(9));
                            }
                        }
                        return "done";
                    }) + " " + source);
                }
            }
        }
    }

    public static void main(String[] args) {
        String which = System.getenv("FAMILIES");
        String group = which == null ? "all" : which;
        if (group.equals("all") || group.equals("lists")) {
            list("ArrayList", ArrayList::new);
            list("LinkedList", LinkedList::new);
            list("Vector", Vector::new);
            list("Stack", Stack::new);
            list("CopyOnWriteArrayList", CopyOnWriteArrayList::new);
        }
        if (group.equals("all") || group.equals("deques")) {
            deque("ArrayDeque", ArrayDeque::new);
            deque("LinkedList as deque", LinkedList::new);
            deque("ConcurrentLinkedDeque", ConcurrentLinkedDeque::new);
            deque("LinkedBlockingDeque", LinkedBlockingDeque::new);
            deque("bounded LinkedBlockingDeque", () -> new LinkedBlockingDeque<>(4));
            collections("PriorityQueue", filled(PriorityQueue::new), true, plain());
            collections("LinkedBlockingQueue", filled(LinkedBlockingQueue::new), false, plain());
            collections("ArrayBlockingQueue", filled(() -> new ArrayBlockingQueue<>(4)), false, plain());
            collections("ConcurrentLinkedQueue", filled(ConcurrentLinkedQueue::new), false, plain());
        }
        if (group.equals("all") || group.equals("sets")) {
            collections("HashSet", filled(HashSet::new), true, BulkSelf.<HashSet<Integer>>setViews());
            collections("LinkedHashSet", filled(LinkedHashSet::new), false,
                    BulkSelf.<LinkedHashSet<Integer>>sequencedViews());
            navigable("TreeSet", TreeSet::new);
            navigable("ConcurrentSkipListSet", ConcurrentSkipListSet::new);
            collections("CopyOnWriteArraySet", filled(CopyOnWriteArraySet::new), false,
                    BulkSelf.<CopyOnWriteArraySet<Integer>>setViews());
            collections("ConcurrentHashMap.newKeySet", filled(() -> ConcurrentHashMap.<Integer>newKeySet()),
                    true, BulkSelf.<Set<Integer>>setViews());
        }
        if (group.equals("all") || group.equals("empty")) {
            empty();
        }
        if (group.equals("all") || group.equals("maps")) {
            map("HashMap", HashMap::new, true, mapViews());
            map("LinkedHashMap", LinkedHashMap::new, false, sequencedMapViews());
            map("TreeMap", TreeMap::new, false, navigableMapViews());
            map("ConcurrentSkipListMap", ConcurrentSkipListMap::new, false, navigableMapViews());
            map("ConcurrentHashMap", ConcurrentHashMap::new, true, mapViews());
            map("Hashtable", Hashtable::new, true, mapViews());
            map("IdentityHashMap", IdentityHashMap::new, true, mapViews());
            map("WeakHashMap", WeakHashMap::new, true, mapViews());
        }
    }
}
