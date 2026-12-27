import java.util.*;
import java.util.function.*;

/**
 * The exception class that each list type and view gives for an index or a range outside it: every
 * method that takes one, below, at and past both ends, and a range that runs backwards.
 */
public class ListIndexErrors {
    static final class Own extends AbstractList<Integer> {
        final List<Integer> in = new ArrayList<>();
        public Integer get(int i) { return in.get(i); }
        public int size() { return in.size(); }
        public Integer set(int i, Integer x) { return in.set(i, x); }
        public void add(int i, Integer x) { in.add(i, x); }
        public Integer remove(int i) { return in.remove(i); }
        void cut(int from, int to) { removeRange(from, to); }
    }
    static final class OwnSequential extends AbstractSequentialList<Integer> {
        final LinkedList<Integer> in = new LinkedList<>();
        public int size() { return in.size(); }
        public ListIterator<Integer> listIterator(int i) { return in.listIterator(i); }
    }
    static final class Ranged extends ArrayList<Integer> {
        void cut(int from, int to) { removeRange(from, to); }
    }
    static final class RangedVector extends Vector<Integer> {
        void cut(int from, int to) { removeRange(from, to); }
    }

    static final Map<String, Supplier<List<Integer>>> LISTS = new LinkedHashMap<>();

    static <L extends List<Integer>> L filled(L list) {
        list.addAll(List.of(1, 2, 3));
        return list;
    }

    static void list(String name, Supplier<List<Integer>> make) {
        LISTS.put(name, make);
        LISTS.put(name + ".sub", () -> make.get().subList(0, 3));
        LISTS.put(name + ".sub.sub", () -> make.get().subList(0, 3).subList(0, 3));
        LISTS.put(name + ".reversed", () -> make.get().reversed());
        LISTS.put(name + ".reversed.sub", () -> make.get().reversed().subList(0, 3));
        LISTS.put(name + ".sub.reversed", () -> make.get().subList(0, 3).reversed());
        LISTS.put(name + ".reversed.sub.reversed",
                () -> make.get().reversed().subList(0, 3).reversed());
    }

    static {
        list("ArrayList", () -> filled(new ArrayList<>()));
        list("LinkedList", () -> filled(new LinkedList<>()));
        list("Vector", () -> filled(new Vector<>()));
        list("Stack", () -> filled(new Stack<>()));
        list("asList", () -> Arrays.asList(1, 2, 3));
        list("List.of", () -> List.of(1, 2, 3));
        list("toList", () -> java.util.stream.Stream.of(1, 2, 3).toList());
        list("unmodifiable", () -> Collections.unmodifiableList(filled(new ArrayList<>())));
        list("unmodifiable Vector", () -> Collections.unmodifiableList(filled(new Vector<>())));
        list("synchronized", () -> Collections.synchronizedList(filled(new ArrayList<>())));
        list("synchronized Vector", () -> Collections.synchronizedList(filled(new Vector<>())));
        list("checked", () -> Collections.checkedList(filled(new ArrayList<>()), Integer.class));
        list("checked Vector", () -> Collections.checkedList(filled(new Vector<>()), Integer.class));
        list("nCopies", () -> Collections.nCopies(3, 1));
        list("AbstractList", () -> filled(new Own()));
        list("AbstractSequentialList", () -> filled(new OwnSequential()));
        LISTS.put("emptyList", () -> Collections.emptyList());
        LISTS.put("singletonList", () -> Collections.singletonList(1));
        LISTS.put("List.of()", () -> List.of());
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
                case "NoSuchElement" -> "N";
                default -> name;
            };
        }
    }

    interface AtIndex { void call(List<Integer> list, int i); }

    interface OnVector { void call(Vector<Integer> v, int i); }

    public static void main(String[] args) {
        Map<String, AtIndex> methods = new LinkedHashMap<>();
        methods.put("get", (l, i) -> l.get(i));
        methods.put("set", (l, i) -> l.set(i, 9));
        methods.put("add", (l, i) -> l.add(i, 9));
        methods.put("addAll", (l, i) -> l.addAll(i, List.of(9)));
        methods.put("addAll none", (l, i) -> l.addAll(i, List.of()));
        methods.put("remove", (l, i) -> l.remove(i));
        methods.put("listIterator", (l, i) -> l.listIterator(i));
        LISTS.forEach((name, make) -> {
            methods.forEach((method, call) -> {
                StringBuilder out = new StringBuilder(name + " " + method + ":");
                for (int i : new int[] {Integer.MIN_VALUE, -2, -1, 3, 4, 5, Integer.MAX_VALUE}) {
                    out.append(' ').append(thrown(() -> call.call(make.get(), i)));
                }
                System.out.println(out);
            });
            StringBuilder out = new StringBuilder(name + " subList:");
            int[] ends = {-1, 0, 1, 2, 3, 4};
            for (int from : ends) {
                for (int to : ends) {
                    out.append(' ').append(thrown(() -> make.get().subList(from, to)));
                }
            }
            System.out.println(out);
            System.out.println(name + " ends: " + thrown(() -> {
                List<Integer> l = make.get();
                l.subList(0, 0).getFirst();
            }) + thrown(() -> make.get().subList(0, 0).getLast()) + thrown(() -> make.get().subList(0, 0).removeFirst())
                    + thrown(() -> make.get().subList(0, 0).removeLast()));
        });

        // The index a reversed view's listIterator names is the view's own.
        for (List<Integer> list : List.of(filled(new ArrayList<>()), filled(new LinkedList<>()),
                filled(new Vector<>()))) {
            for (int i : new int[] {-1, 4}) {
                try {
                    list.reversed().listIterator(i);
                } catch (IndexOutOfBoundsException e) {
                    System.out.println(e.getMessage());
                }
            }
        }

        Map<String, OnVector> vector = new LinkedHashMap<>();
        vector.put("elementAt", (v, i) -> v.elementAt(i));
        vector.put("setElementAt", (v, i) -> v.setElementAt(9, i));
        vector.put("insertElementAt", (v, i) -> v.insertElementAt(9, i));
        vector.put("removeElementAt", (v, i) -> v.removeElementAt(i));
        vector.put("setSize", (v, i) -> v.setSize(i < 1000 ? i : -1));
        vector.put("indexOf from", (v, i) -> v.indexOf(1, i));
        vector.put("lastIndexOf from", (v, i) -> v.lastIndexOf(1, i));
        for (boolean stack : new boolean[] {false, true}) {
            vector.forEach((method, call) -> {
                StringBuilder out = new StringBuilder((stack ? "Stack " : "Vector ") + method + ":");
                for (int i : new int[] {Integer.MIN_VALUE, -2, -1, 0, 3, 4, 5, Integer.MAX_VALUE}) {
                    Vector<Integer> v = filled(stack ? new Stack<>() : new Vector<>());
                    out.append(' ').append(thrown(() -> call.call(v, i))).append(v.size());
                }
                System.out.println(out);
            });
        }
        System.out.println("empty vector: " + thrown(() -> new Vector<>().firstElement())
                + thrown(() -> new Vector<>().lastElement()) + thrown(() -> new Vector<>().removeElementAt(0))
                + thrown(() -> new Vector<>().elementAt(0)) + thrown(() -> new Vector<>().remove(0))
                + thrown(() -> new Vector<>().copyInto(new Object[0]))
                + thrown(() -> filled(new Vector<Integer>()).copyInto(new Object[1]))
                + thrown(() -> new Stack<>().peek()) + thrown(() -> new Stack<>().pop()));
        int[] ends = {-1, 0, 1, 2, 3, 4};
        for (int kind = 0; kind < 3; kind++) {
            StringBuilder out = new StringBuilder("removeRange " + kind + ":");
            for (int from : ends) {
                for (int to : ends) {
                    if (kind == 0) {
                        Ranged l = filled(new Ranged());
                        out.append(' ').append(thrown(() -> l.cut(from, to))).append(l.size());
                    } else if (kind == 1) {
                        // Vector's runs backwards too: OpenJDK's then copies elements and grows.
                        if (from > to && from >= 0 && to >= 0) {
                            continue;
                        }
                        RangedVector l = filled(new RangedVector());
                        out.append(' ').append(thrown(() -> l.cut(from, to))).append(l.size());
                    } else {
                        Own l = filled(new Own());
                        out.append(' ').append(thrown(() -> l.cut(from, to))).append(l.size());
                    }
                }
            }
            System.out.println(out);
        }
    }
}
