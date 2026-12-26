import java.util.*;
import java.util.function.Supplier;

/**
 * The stream of a RandomAccess AbstractList and of its sublists: what a change during the traversal
 * does, which positions are read, and how often the list is asked its size.
 */
public class ListStreamChanges {
    static final class Open extends AbstractList<Integer> implements RandomAccess {
        final ArrayList<Integer> items = new ArrayList<>(List.of(1, 2, 3, 4, 5));
        int sizes;
        int refused = -1;

        @Override
        public int size() {
            sizes++;
            return items.size();
        }

        @Override
        public Integer get(int index) {
            System.out.println("  get " + index);
            if (index == refused) {
                throw new IndexOutOfBoundsException("refused");
            }
            return items.get(index);
        }

        @Override
        public Integer remove(int index) {
            modCount++;
            return items.remove(index);
        }

        void count() {
            modCount++;
        }

        void shrink(boolean counted) {
            items.remove(items.size() - 1);
            items.remove(items.size() - 1);
            if (counted) {
                count();
            }
        }
    }

    static void show(String name, Supplier<Object> body) {
        try {
            System.out.println(name + ": " + body.get());
        } catch (RuntimeException e) {
            System.out.println(name + ": " + e.getClass().getSimpleName());
        }
    }

    static List<Integer> view(Open list, boolean whole) {
        return whole ? list : list.subList(1, 5);
    }

    static void change(Open list, String kind) {
        switch (kind) {
            case "shrink counted" -> list.shrink(true);
            case "shrink silent" -> list.shrink(false);
            case "grow" -> list.items.add(9);
            case "count" -> list.count();
            default -> { }
        }
    }

    static void traversals(boolean whole) {
        String[] kinds = {"none", "shrink counted", "shrink silent", "grow", "count", "refuses", "action throws"};
        for (String kind : kinds) {
            Open list = new Open();
            List<Integer> view = view(list, whole);
            List<Integer> seen = new ArrayList<>();
            list.refused = kind.equals("refuses") ? 2 : -1;
            list.sizes = 0;
            show((whole ? "list " : "sublist ") + "forEach " + kind, () -> {
                view.stream().forEach(x -> {
                    if (kind.equals("action throws")) {
                        throw new IndexOutOfBoundsException("from the action");
                    }
                    seen.add(x);
                    if (seen.size() == 1) {
                        change(list, kind);
                    }
                });
                return "done";
            });
            System.out.println("  seen " + seen + " sizes " + list.sizes);
        }
    }

    static void pulls(boolean whole) {
        for (String kind : new String[] {"none", "shrink counted", "shrink silent", "grow", "count"}) {
            Open list = new Open();
            List<Integer> view = view(list, whole);
            List<Integer> seen = new ArrayList<>();
            list.sizes = 0;
            show((whole ? "list " : "sublist ") + "iterator " + kind, () -> {
                Iterator<Integer> it = view.stream().iterator();
                while (it.hasNext()) {
                    seen.add(it.next());
                    if (seen.size() == 1) {
                        change(list, kind);
                    }
                }
                return "done";
            });
            System.out.println("  seen " + seen + " sizes " + list.sizes);
        }
    }

    static Object terminal(List<Integer> view, String name) {
        return switch (name) {
            case "toList" -> view.stream().toList();
            case "toArray" -> Arrays.toString(view.stream().toArray());
            case "count" -> view.stream().count();
            case "anyMatch" -> view.stream().anyMatch(x -> x == 3);
            case "findFirst" -> view.stream().findFirst().get();
            case "reduce" -> view.stream().reduce(0, Integer::sum);
            case "sorted" -> view.stream().sorted().toList();
            case "map" -> view.stream().map(x -> x * 2).toList();
            case "limit" -> view.stream().limit(2).toList();
            default -> {
                List<Integer> out = new ArrayList<>();
                view.stream().forEach(out::add);
                yield out;
            }
        };
    }

    static void sizes(boolean whole) {
        String[] names = {"toList", "toArray", "count", "anyMatch", "findFirst", "reduce", "sorted", "map",
            "limit", "forEach"};
        for (String name : names) {
            Open list = new Open();
            List<Integer> view = view(list, whole);
            list.sizes = 0;
            show((whole ? "list " : "sublist ") + name, () -> terminal(view, name));
            System.out.println("  sizes " + list.sizes);
        }
    }

    public static void main(String[] args) {
        for (boolean whole : new boolean[] {true, false}) {
            traversals(whole);
            pulls(whole);
            sizes(whole);
        }
    }
}
