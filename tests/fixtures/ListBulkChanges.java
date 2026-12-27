import java.util.*;

/**
 * A bulk operation of an ArrayList or a sublist, one or two deep, whose callback changes the list
 * through one of its views: what is thrown, and that nothing outside the view is overwritten. Left
 * out, as they differ: removeAll and retainAll (ArrayListKeepChanged), the whole list's sort, a sort
 * whose comparator clears, the order inside a view whose sort failed, an element a comparator sets,
 * and the neighbour that the JVM overwrites at the last comparison of a shrunk view.
 */
public class ListBulkChanges {
    static class A extends ArrayList<Integer> {
        A(List<Integer> c) { super(c); }
    }
    static final String[] SHAPES = {"list", "sub", "sub2"};
    static final String[] OPS = {"sort", "replaceAll", "removeIf", "removeIfNone", "forEach", "rest", "listRest"};
    static final String[] CHANGES = {"shrink", "grow", "both", "clear", "set"};

    static void change(List<Integer> v, String kind) {
        switch (kind) {
            case "shrink" -> v.remove(v.size() - 1);
            case "grow" -> v.add(8);
            case "both" -> { v.add(8); v.remove(v.size() - 1); }
            case "clear" -> v.clear();
            default -> v.set(0, 7);
        }
    }

    static void run(boolean plain, String shape, String op, String kind, int through, int at) {
        List<Integer> start = List.of(3, 2, 1, 5, 4, 99, 98);
        ArrayList<Integer> root = plain ? new ArrayList<>(start) : new A(start);
        List<List<Integer>> views = new ArrayList<>();
        views.add(root);
        if (!shape.equals("list")) views.add(root.subList(0, 5));
        if (shape.equals("sub2")) views.add(views.get(1).subList(1, 4));
        boolean sort = op.equals("sort");
        if (through >= views.size() || sort && (shape.equals("list") || kind.equals("set") || kind.equals("clear"))) return;
        List<Integer> v = views.getLast();
        List<Integer> target = views.get(through);
        int[] calls = {0};
        Runnable hit = () -> {
            if (++calls[0] == at) change(target, kind);
            if (calls[0] > 60) throw new IllegalStateException();
        };
        String result = "done";
        try {
            switch (op) {
                case "sort" -> v.sort((x, y) -> { hit.run(); return x.compareTo(y); });
                case "replaceAll" -> v.replaceAll(x -> { hit.run(); return x + 10; });
                case "removeIf" -> result = "" + v.removeIf(x -> { hit.run(); return x % 2 == 0; });
                case "removeIfNone" -> result = "" + v.removeIf(x -> { hit.run(); return false; });
                case "forEach" -> v.forEach(x -> hit.run());
                case "rest" -> v.iterator().forEachRemaining(x -> hit.run());
                default -> v.listIterator(1).forEachRemaining(x -> hit.run());
            }
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        StringBuilder after = new StringBuilder();
        if (sort) {
            after.append(' ').append(root.size());
            // At the last comparison of a shrunk view the JVM overwrites the neighbour, and ours does not.
            if (!(kind.equals("shrink") && at == 7)) after.append(' ').append(root.stream().filter(x -> x != null && x > 90).toList());
        } else {
            for (List<Integer> w : views) {
                try { after.append(' ').append(w); } catch (RuntimeException e) { after.append(" stale"); }
            }
        }
        System.out.println((plain ? "" : "subclass ") + shape + " " + op + " " + kind + " through " + through + " at " + at
                + ": " + result + (sort ? "" : " calls " + calls[0]) + after);
    }

    public static void main(String[] args) {
        for (boolean plain : new boolean[] {true, false})
            for (String shape : SHAPES)
                for (String op : OPS)
                    for (String kind : CHANGES)
                        for (int through = 0; through < 3; through++)
                            for (int at : new int[] {1, 2, 3, 5, 7})
                                if (plain || at == 1) run(plain, shape, op, kind, through, at);
    }
}
