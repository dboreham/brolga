import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * A spliterator of a stream, and of the collection itself, over each kind of list and view: bound by
 * a query for its size or by traversal, with the list changed through the view or under it first.
 */
public class StreamLateBinding {
    static final class Own extends AbstractList<Integer> {
        final List<Integer> in = new ArrayList<>(List.of(1, 2, 3));
        public Integer get(int i) { return in.get(i); }
        public int size() { return in.size(); }
        public void add(int i, Integer x) { in.add(i, x); modCount++; }
        public Integer remove(int i) { modCount++; return in.remove(i); }
    }

    static final class OwnRandomAccess extends AbstractList<Integer> implements RandomAccess {
        final List<Integer> in = new ArrayList<>(List.of(1, 2, 3));
        public Integer get(int i) { return in.get(i); }
        public int size() { return in.size(); }
        public void add(int i, Integer x) { in.add(i, x); modCount++; }
        public Integer remove(int i) { modCount++; return in.remove(i); }
    }

    static List<Integer> view(String shape, List<Integer> root) {
        return switch (shape) {
            case "sub" -> root.subList(0, root.size());
            case "sub.sub" -> root.subList(0, 3).subList(0, 3);
            case "rev" -> root.reversed();
            case "rev.sub" -> root.reversed().subList(0, 3);
            default -> root;
        };
    }

    public static void main(String[] args) {
        Map<String, Supplier<List<Integer>>> lists = new LinkedHashMap<>();
        lists.put("ArrayList", () -> new ArrayList<>(List.of(1, 2, 3)));
        lists.put("LinkedList", () -> new LinkedList<>(List.of(1, 2, 3)));
        lists.put("Vector", () -> new Vector<>(List.of(1, 2, 3)));
        lists.put("AbstractList", Own::new);
        lists.put("RandomAccess AbstractList", OwnRandomAccess::new);
        String[] shapes = {"it", "sub", "sub.sub", "rev", "rev.sub"};
        String[] queries = {"nothing", "estimateSize", "exactSize", "characteristics"};
        String[] changes = {"add", "remove", "rootAdd", "rootRemove"};
        // Of the stream, of the collection, and of the stream with stages on it.
        String[] ways = {"try", "each", "toList", "directTry", "directEach", "stagesEach"};
        lists.forEach((name, make) -> {
            for (String shape : shapes) {
                for (String query : queries) {
                    for (String change : changes) {
                        for (String way : ways) {
                            if (way.equals("toList") && !query.equals("nothing")) {
                                continue;
                            }
                            List<Integer> root = make.get();
                            List<Integer> list = view(shape, root);
                            List<Integer> got = new ArrayList<>();
                            String result = "";
                            try {
                                boolean direct = way.startsWith("direct");
                                Stream<Integer> stream = direct ? null : list.stream();
                                Spliterator<Integer> split = way.equals("toList") ? null
                                        : direct ? list.spliterator()
                                        : way.startsWith("stages")
                                                ? stream.map(x -> x).filter(x -> true).spliterator()
                                                : stream.spliterator();
                                switch (query) {
                                    case "estimateSize" -> result += split.estimateSize();
                                    case "exactSize" -> result += split.getExactSizeIfKnown();
                                    case "characteristics" -> result +=
                                            split.hasCharacteristics(Spliterator.SIZED);
                                    default -> { }
                                }
                                switch (change) {
                                    case "add" -> list.add(4);
                                    case "remove" -> list.remove(0);
                                    case "rootAdd" -> root.add(4);
                                    default -> root.remove(0);
                                }
                                if (way.equals("toList")) {
                                    got.addAll(stream.toList());
                                } else if (way.endsWith("ry")) {
                                    while (split.tryAdvance(got::add)) {
                                    }
                                } else {
                                    split.forEachRemaining(got::add);
                                }
                            } catch (RuntimeException e) {
                                result += " " + e.getClass().getSimpleName();
                            }
                            System.out.println(name + " " + shape + " " + query + " " + change + " "
                                    + way + ": " + got + " " + result);
                        }
                    }
                }
            }
        });
    }
}
