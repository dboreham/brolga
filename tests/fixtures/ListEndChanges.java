import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/**
 * A list or deque changed by add, remove or clear during a loop, at the first, the last but one and
 * the last element: what is still visited and whether ConcurrentModificationException comes. A "*"
 * stands for a walk that is known to differ: a stream of an ArrayList or Vector after a removal (the
 * JVM's shows how it stores elements), and anyMatch changed at the last element. ArrayDeque and the
 * concurrent deques are left out.
 */
public class ListEndChanges {
    static final class Linear extends AbstractSequentialList<Integer> {
        final LinkedList<Integer> list = new LinkedList<>();
        public int size() { return list.size(); }
        public ListIterator<Integer> listIterator(int i) { return list.listIterator(i); }
    }

    static final Map<String, Function<List<Integer>, Collection<Integer>>> SOURCES = new LinkedHashMap<>();

    static <C extends Collection<Integer>> void source(String name, Function<List<Integer>, C> make) {
        SOURCES.put(name, make::apply);
    }

    static List<Integer> part(List<Integer> in, Supplier<List<Integer>> make) {
        List<Integer> whole = make.get();
        whole.add(-1);
        whole.addAll(in);
        whole.add(-2);
        return whole.subList(1, whole.size() - 1);
    }

    static {
        source("ArrayList", ArrayList::new);
        source("LinkedList", LinkedList::new);
        source("Vector", Vector::new);
        source("Stack", in -> { Stack<Integer> s = new Stack<>(); s.addAll(in); return s; });
        source("ArrayList.subList", in -> part(in, ArrayList::new));
        source("LinkedList.subList", in -> part(in, LinkedList::new));
        source("Vector.subList", in -> part(in, Vector::new));
        source("Stack.subList", in -> part(in, Stack::new));
        source("LinkedList.subList.subList", in -> part(in, LinkedList::new).subList(0, 4));
        source("ArrayList.reversed", in -> new ArrayList<>(in).reversed());
        source("LinkedList.reversed", in -> new LinkedList<>(in).reversed());
        source("Vector.reversed", in -> new Vector<>(in).reversed());
        source("LinkedList.reversed.subList", in -> part(in, () -> new LinkedList<Integer>().reversed()));
        source("LinkedList.subList.reversed", in -> part(in, LinkedList::new).reversed());
        source("AbstractSequentialList", in -> { Linear l = new Linear(); l.list.addAll(in); return l; });
        source("synchronizedList", in -> Collections.synchronizedList(new LinkedList<>(in)));
        source("checkedList", in -> Collections.checkedList(new LinkedList<>(in), Integer.class));
        source("LinkedList as deque reversed", in -> ((Deque<Integer>) new LinkedList<>(in)).reversed());
    }

    static final Map<String, BiConsumer<Collection<Integer>, Consumer<Integer>>> WALKS = new LinkedHashMap<>();

    static {
        WALKS.put("iterator", (c, a) -> { for (Integer x : c) a.accept(x); });
        WALKS.put("listIterator", (c, a) -> {
            for (var i = ((List<Integer>) c).listIterator(); i.hasNext();) a.accept(i.next());
        });
        WALKS.put("previous", (c, a) -> {
            for (var i = ((List<Integer>) c).listIterator(c.size()); i.hasPrevious();) a.accept(i.previous());
        });
        WALKS.put("descendingIterator", (c, a) -> {
            for (var i = ((Deque<Integer>) c).descendingIterator(); i.hasNext();) a.accept(i.next());
        });
        WALKS.put("forEach", (c, a) -> c.forEach(a));
        WALKS.put("iterator.forEachRemaining", (c, a) -> c.iterator().forEachRemaining(a));
        WALKS.put("listIterator.forEachRemaining", (c, a) -> ((List<Integer>) c).listIterator().forEachRemaining(a));
        WALKS.put("descendingIterator.forEachRemaining",
                (c, a) -> ((Deque<Integer>) c).descendingIterator().forEachRemaining(a));
        WALKS.put("stream.forEach", (c, a) -> c.stream().forEach(a));
        WALKS.put("stream.map.forEach", (c, a) -> c.stream().map(x -> x).forEach(a));
        WALKS.put("stream.anyMatch", (c, a) -> c.stream().anyMatch(x -> { a.accept(x); return false; }));
        WALKS.put("stream.iterator", (c, a) -> {
            for (var i = c.stream().iterator(); i.hasNext();) a.accept(i.next());
        });
        WALKS.put("spliterator", (c, a) -> c.spliterator().forEachRemaining(a));
    }

    static final String[] CHANGES = {"add", "removeFirst", "removeLast", "clear"};

    static void change(Collection<Integer> c, String change) {
        switch (change) {
            case "add" -> c.add(9);
            case "clear" -> c.clear();
            default -> {
                boolean first = change.equals("removeFirst");
                if (c instanceof List<Integer> l) l.remove(first ? 0 : l.size() - 1);
                else if (first) ((Deque<Integer>) c).pollFirst();
                else ((Deque<Integer>) c).pollLast();
            }
        }
    }

    static String run(Function<List<Integer>, Collection<Integer>> source,
            BiConsumer<Collection<Integer>, Consumer<Integer>> walk, String change, int at) {
        Collection<Integer> c = source.apply(List.of(1, 2, 3, 4));
        StringBuilder seen = new StringBuilder();
        int[] count = {0};
        String end = "";
        try {
            walk.accept(c, x -> {
                seen.append(x == null ? "n" : x.toString());
                if (++count[0] == at) change(c, change);
                if (count[0] > 9) throw new IllegalStateException("endless");
            });
        } catch (ClassCastException e) {
            return "-";
        } catch (RuntimeException e) {
            end = "!" + e.getClass().getSimpleName().replaceAll("[a-z]+", "");
        }
        return seen + end;
    }

    static boolean differs(String source, String walk, String change, int at) {
        boolean stored = source.matches("(ArrayList|Vector|Stack)(\\.subList)?")
                && !source.equals("Vector.subList") && !source.equals("Stack.subList");
        boolean traversal = walk.equals("spliterator") || walk.equals("stream.forEach")
                || walk.equals("stream.map.forEach");
        if (stored && traversal && !change.equals("add") && at < 4) {
            return !(source.equals("ArrayList") && !walk.equals("spliterator"));
        }
        return walk.equals("stream.anyMatch") && at == 4 && !source.equals("ArrayList")
                && !source.contains("reversed") && !source.equals("AbstractSequentialList");
    }

    /** next() and hasNext() on an iterator that the list was changed behind. */
    static void behind(String source, Function<List<Integer>, Collection<Integer>> make) {
        StringBuilder line = new StringBuilder(source + " behind:");
        for (String change : CHANGES) {
            for (int read = 1; read <= 4; read++) {
                Collection<Integer> c = make.apply(List.of(1, 2, 3, 4));
                Iterator<Integer> i = c.iterator();
                for (int n = 0; n < read; n++) i.next();
                change(c, change);
                line.append(' ').append(i.hasNext()).append('/');
                try {
                    line.append(i.next());
                } catch (RuntimeException e) {
                    line.append(e.getClass().getSimpleName().replaceAll("[a-z]+", ""));
                }
            }
        }
        System.out.println(line);
    }

    public static void main(String[] args) {
        SOURCES.forEach((source, make) -> WALKS.forEach((walk, how) -> {
            StringBuilder line = new StringBuilder(source + " " + walk + ":");
            for (String change : CHANGES) {
                for (int at : new int[] {1, 3, 4}) {
                    line.append(' ').append(differs(source, walk, change, at) ? "*" : run(make, how, change, at));
                }
            }
            if (!line.toString().contains(" -")) System.out.println(line);
        }));
        SOURCES.forEach(ListEndChanges::behind);
    }
}
