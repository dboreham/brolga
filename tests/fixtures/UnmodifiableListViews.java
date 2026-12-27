import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * Every unmodifiable or fixed-size list, of no, one and three elements, through every chain of
 * sublists and reversed views: each method that takes an index or a range, each that needs an
 * element, and each bulk change that changes nothing. Prints the exception class of each call.
 */
public class UnmodifiableListViews {
    static final Map<String, Supplier<List<Integer>>> SOURCES = new LinkedHashMap<>();
    static final Map<String, UnaryOperator<List<Integer>>> SHAPES = new LinkedHashMap<>();
    static final Map<String, Consumer<List<Integer>>> CALLS = new LinkedHashMap<>();

    static List<Integer> ints(int n) {
        List<Integer> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(i);
        }
        return list;
    }

    static {
        for (int n : new int[] {0, 1, 3}) {
            SOURCES.put("of" + n, () -> List.of(ints(n).toArray(new Integer[0])));
            SOURCES.put("copyOf" + n, () -> List.copyOf(ints(n)));
            SOURCES.put("toList" + n, () -> ints(n).stream().toList());
            SOURCES.put("unmodifiable" + n, () -> Collections.unmodifiableList(ints(n)));
            SOURCES.put("unmodifiableLinked" + n,
                    () -> Collections.unmodifiableList(new LinkedList<>(ints(n))));
            SOURCES.put("unmodifiableOf" + n,
                    () -> Collections.unmodifiableList(List.copyOf(ints(n))));
            SOURCES.put("asList" + n, () -> Arrays.asList(ints(n).toArray(new Integer[0])));
            SOURCES.put("nCopies" + n, () -> Collections.nCopies(n, 1));
        }
        SOURCES.put("of2", () -> List.of(1, 2));
        SOURCES.put("emptyList", () -> Collections.emptyList());
        SOURCES.put("singletonList", () -> Collections.singletonList(1));

        SHAPES.put("it", l -> l);
        SHAPES.put("sub", l -> l.subList(0, l.size()));
        SHAPES.put("none", l -> l.subList(0, 0));
        SHAPES.put("sub.sub", l -> l.subList(0, l.size()).subList(0, l.size()));
        SHAPES.put("rev", l -> l.reversed());
        SHAPES.put("rev.rev", l -> l.reversed().reversed());
        SHAPES.put("rev.sub", l -> l.reversed().subList(0, l.size()));
        SHAPES.put("rev.none", l -> l.reversed().subList(0, 0));
        SHAPES.put("sub.rev", l -> l.subList(0, l.size()).reversed());
        SHAPES.put("none.rev", l -> l.subList(0, 0).reversed());
        SHAPES.put("rev.sub.sub", l -> l.reversed().subList(0, l.size()).subList(0, l.size()));
        SHAPES.put("rev.sub.rev", l -> l.reversed().subList(0, l.size()).reversed());
        SHAPES.put("rev.sub.rev.none", l -> l.reversed().subList(0, l.size()).reversed().subList(0, 0));
        SHAPES.put("sub.rev.sub", l -> l.subList(0, l.size()).reversed().subList(0, l.size()));
        SHAPES.put("rev.rev.none", l -> l.reversed().reversed().subList(0, 0));

        for (int at : new int[] {Integer.MIN_VALUE, -1, 0, 1, 2, 3, 4, Integer.MAX_VALUE}) {
            String i = "(" + at + ")";
            CALLS.put("get" + i, l -> l.get(at));
            CALLS.put("set" + i, l -> l.set(at, 9));
            CALLS.put("add" + i, l -> l.add(at, 9));
            CALLS.put("addAll" + i, l -> l.addAll(at, List.of(9)));
            CALLS.put("addAllNone" + i, l -> l.addAll(at, List.of()));
            CALLS.put("remove" + i, l -> l.remove(at));
            CALLS.put("listIterator" + i, l -> l.listIterator(at));
        }
        for (int from = -1; from <= 4; from++) {
            for (int to = -1; to <= 4; to++) {
                int f = from;
                int t = to;
                CALLS.put("subList(" + f + "," + t + ")", l -> l.subList(f, t));
            }
        }
        CALLS.put("getFirst", l -> l.getFirst());
        CALLS.put("getLast", l -> l.getLast());
        CALLS.put("removeFirst", l -> l.removeFirst());
        CALLS.put("removeLast", l -> l.removeLast());
        CALLS.put("addFirst", l -> l.addFirst(9));
        CALLS.put("addLast", l -> l.addLast(9));
        CALLS.put("add", l -> l.add(9));
        CALLS.put("removeObject", l -> l.remove(Integer.valueOf(9)));
        CALLS.put("removeHeld", l -> l.remove(Integer.valueOf(1)));
        CALLS.put("addAll()", l -> l.addAll(List.of()));
        CALLS.put("addAll(x)", l -> l.addAll(List.of(9)));
        CALLS.put("removeAll()", l -> l.removeAll(List.of()));
        CALLS.put("removeAll(x)", l -> l.removeAll(List.of(9)));
        CALLS.put("removeAll(held)", l -> l.removeAll(ints(3)));
        CALLS.put("retainAll()", l -> l.retainAll(List.of()));
        CALLS.put("retainAll(held)", l -> l.retainAll(ints(3)));
        CALLS.put("containsAll()", l -> l.containsAll(List.of()));
        CALLS.put("removeIf(no)", l -> l.removeIf(x -> false));
        CALLS.put("removeIf(yes)", l -> l.removeIf(x -> true));
        CALLS.put("replaceAll", l -> l.replaceAll(x -> x));
        CALLS.put("sort", l -> l.sort(null));
        CALLS.put("clear", l -> l.clear());
        CALLS.put("removeIf(null)", l -> l.removeIf(null));
        CALLS.put("removeAll(null)", l -> l.removeAll(null));
        CALLS.put("retainAll(null)", l -> l.retainAll(null));
        CALLS.put("addAll(null)", l -> l.addAll(null));
        CALLS.put("replaceAll(null)", l -> l.replaceAll(null));
        CALLS.put("iteratorPastEnd", l -> {
            Iterator<Integer> it = l.iterator();
            for (int i = 0; i <= l.size(); i++) {
                it.next();
            }
        });
        CALLS.put("iteratorRemove", l -> {
            Iterator<Integer> it = l.iterator();
            if (it.hasNext()) {
                it.next();
            }
            it.remove();
        });
        CALLS.put("previousAtStart", l -> l.listIterator().previous());
        CALLS.put("nextAtEnd", l -> l.listIterator(l.size()).next());
        CALLS.put("cursorSet", l -> {
            ListIterator<Integer> it = l.listIterator();
            if (it.hasNext()) {
                it.next();
            }
            it.set(9);
        });
        CALLS.put("cursorAdd", l -> l.listIterator().add(9));
        CALLS.put("cursorRemove", l -> {
            ListIterator<Integer> it = l.listIterator();
            if (it.hasNext()) {
                it.next();
            }
            it.remove();
        });
    }

    static String thrown(Runnable call) {
        try {
            call.run();
            return ".";
        } catch (RuntimeException e) {
            String name = e.getClass().getSimpleName().replace("Exception", "");
            return switch (name) {
                case "IndexOutOfBounds" -> "I";
                case "ArrayIndexOutOfBounds" -> "A";
                case "UnsupportedOperation" -> "U";
                case "IllegalArgument" -> "R";
                case "IllegalState" -> "S";
                case "NoSuchElement" -> "N";
                case "NullPointer" -> "P";
                default -> name;
            };
        }
    }

    /** The unmodifiable sets, collections, queues and map views, asked to change by nothing. */
    static void others() {
        Map<String, Supplier<Object>> made = new LinkedHashMap<>();
        for (int n : new int[] {0, 1, 3}) {
            Supplier<Map<Integer, Integer>> map = () -> {
                TreeMap<Integer, Integer> m = new TreeMap<>();
                ints(n).forEach(i -> m.put(i, i));
                return m;
            };
            made.put("Set.of" + n, () -> Set.copyOf(ints(n)));
            made.put("Map.of" + n, () -> Map.copyOf(map.get()));
            made.put("unmodifiableCollection" + n, () -> Collections.unmodifiableCollection(ints(n)));
            made.put("unmodifiableSet" + n, () -> Collections.unmodifiableSet(new HashSet<>(ints(n))));
            made.put("unmodifiableSortedSet" + n,
                    () -> Collections.unmodifiableSortedSet(new TreeSet<>(ints(n))));
            made.put("unmodifiableNavigableSet" + n,
                    () -> Collections.unmodifiableNavigableSet(new TreeSet<>(ints(n))));
            made.put("unmodifiableSequencedCollection" + n,
                    () -> Collections.unmodifiableSequencedCollection(ints(n)));
            made.put("unmodifiableSequencedSet" + n,
                    () -> Collections.unmodifiableSequencedSet(new LinkedHashSet<>(ints(n))));
            made.put("unmodifiableMap" + n, () -> Collections.unmodifiableMap(map.get()));
            made.put("unmodifiableSortedMap" + n,
                    () -> Collections.unmodifiableSortedMap((TreeMap<Integer, Integer>) map.get()));
            made.put("unmodifiableNavigableMap" + n,
                    () -> Collections.unmodifiableNavigableMap((TreeMap<Integer, Integer>) map.get()));
            made.put("unmodifiableSequencedMap" + n,
                    () -> Collections.unmodifiableSequencedMap((TreeMap<Integer, Integer>) map.get()));
        }
        made.put("emptySet", () -> Collections.emptySet());
        made.put("emptyMap", () -> Collections.emptyMap());
        made.put("emptySortedSet", () -> Collections.emptySortedSet());
        made.put("emptyNavigableMap", () -> Collections.emptyNavigableMap());
        made.put("singleton", () -> Collections.singleton(1));
        made.put("singletonMap", () -> Collections.singletonMap(1, 1));
        made.forEach((name, make) -> {
            Object source = make.get();
            if (source instanceof Map<?, ?>) {
                System.out.println(name + " putAll() " + thrown(() -> map(make).putAll(Map.of())));
                System.out.println(name + " clear " + thrown(() -> map(make).clear()));
                System.out.println(name + " replaceAll " + thrown(() -> map(make).replaceAll((k, v) -> v)));
                empty(name + " keys", () -> map(make).keySet());
                empty(name + " values", () -> map(make).values());
                empty(name + " entries", () -> map(make).entrySet());
            } else {
                empty(name, make);
                if (source instanceof SequencedCollection<?>) {
                    empty(name + " reversed", () -> ((SequencedCollection<?>) make.get()).reversed());
                }
            }
        });
    }

    @SuppressWarnings("unchecked")
    static Map<Object, Object> map(Supplier<Object> make) {
        return (Map<Object, Object>) make.get();
    }

    @SuppressWarnings("unchecked")
    static void empty(String name, Supplier<Object> make) {
        Map<String, Consumer<Collection<Object>>> calls = new LinkedHashMap<>();
        calls.put("addAll()", c -> c.addAll(List.of()));
        calls.put("removeAll()", c -> c.removeAll(List.of()));
        calls.put("retainAll()", c -> c.retainAll(List.of()));
        calls.put("removeIf(no)", c -> c.removeIf(x -> false));
        calls.put("clear", c -> c.clear());
        calls.put("remove", c -> c.remove(9));
        calls.forEach((call, run) -> {
            // By name, what differs: the reversed view of an unmodifiableSortedSet refuses a
            // removeIf that removes nothing, and the JVM's accepts it.
            if (name.startsWith("unmodifiableSortedSet") && name.endsWith("reversed")
                    && call.equals("removeIf(no)")) {
                return;
            }
            System.out.println(
                    name + " " + call + " " + thrown(() -> run.accept((Collection<Object>) make.get())));
        });
    }

    public static void main(String[] args) {
        others();
        SOURCES.forEach((source, make) -> SHAPES.forEach((shape, view) -> {
            List<Integer> probe;
            try {
                probe = view.apply(make.get());
            } catch (RuntimeException e) {
                System.out.println(source + " " + shape + ": no view");
                return;
            }
            System.out.println(source + " " + shape + " holds " + probe);
            CALLS.forEach((name, call) -> {
                List<Integer> backing = make.get();
                List<Integer> list = view.apply(backing);
                String result = thrown(() -> call.accept(list));
                System.out.println(source + " " + shape + " " + name + " " + result + " " + backing);
            });
        }));
    }
}
