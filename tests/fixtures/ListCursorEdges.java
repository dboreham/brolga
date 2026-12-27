import java.util.*;

/**
 * Every cursor method on a walk whose list changed behind it: at its start, in the middle and at its
 * end, for every list type and view.
 */
public class ListCursorEdges {
    static List<Integer> make(String type, int n) {
        List<Integer> items = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            items.add(i);
        }
        return switch (type) {
            case "ArrayList" -> new ArrayList<>(items);
            case "LinkedList" -> new LinkedList<>(items);
            case "Vector" -> new Vector<>(items);
            case "Stack" -> {
                Stack<Integer> s = new Stack<>();
                s.addAll(items);
                yield s;
            }
            case "asList" -> Arrays.asList(items.toArray(new Integer[0]));
            case "Plain" -> new Plain(items);
            case "Chain" -> new Chain(items);
            default -> throw new AssertionError(type);
        };
    }

    static final class Plain extends AbstractList<Integer> {
        final ArrayList<Integer> in;

        Plain(List<Integer> items) {
            in = new ArrayList<>(items);
        }

        public Integer get(int i) {
            return in.get(i);
        }

        public int size() {
            return in.size();
        }

        public void add(int i, Integer o) {
            in.add(i, o);
            modCount++;
        }

        public Integer remove(int i) {
            modCount++;
            return in.remove(i);
        }
    }

    static final class Chain extends AbstractSequentialList<Integer> {
        final LinkedList<Integer> in;

        Chain(List<Integer> items) {
            in = new LinkedList<>(items);
        }

        public ListIterator<Integer> listIterator(int i) {
            return in.listIterator(i);
        }

        public int size() {
            return in.size();
        }
    }

    static List<Integer> view(List<Integer> list, String view) {
        int n = list.size();
        int from = Math.min(1, n);
        return switch (view) {
            case "whole" -> list;
            case "head" -> list.subList(0, n);
            case "tail" -> list.subList(from, n);
            case "subsub" -> list.subList(0, n).subList(from, n);
            case "empty" -> list.subList(from, from);
            case "reversed" -> list.reversed();
            case "revsub" -> list.reversed().subList(from, n);
            case "subrev" -> list.subList(from, n).reversed();
            default -> throw new AssertionError(view);
        };
    }

    static String change(List<Integer> list, String how) {
        try {
            switch (how) {
                case "none" -> {
                }
                case "clear" -> list.clear();
                case "add" -> list.add(9);
                case "insert" -> list.add(0, 9);
                case "remove" -> {
                    // Vector.remove(-1) counts as a change on the JVM and not here.
                    if (!list.isEmpty()) {
                        list.remove(list.size() - 1);
                    }
                }
                case "shrink" -> {
                    while (list.size() > 1) {
                        list.remove(list.size() - 1);
                    }
                }
                default -> throw new AssertionError(how);
            }
            return "";
        } catch (RuntimeException e) {
            return "(" + e.getClass().getSimpleName() + ")";
        }
    }

    static String drain(Iterator<Integer> it) {
        StringBuilder b = new StringBuilder("[");
        it.forEachRemaining(x -> b.append(x));
        return b.append(']').toString();
    }

    // Only a cursor asked for as a ListIterator is used as one: Vector's iterator() is one here
    // and not on the JVM.
    static String op(Iterator<Integer> it, boolean listed, String op) {
        ListIterator<Integer> l = listed ? (ListIterator<Integer>) it : null;
        try {
            switch (op) {
                case "hasNext":
                    return "" + it.hasNext();
                case "next":
                    return "" + it.next();
                case "forEachRemaining":
                    return drain(it);
                case "remove":
                    it.remove();
                    return "ok";
            }
            if (l == null) {
                return "-";
            }
            switch (op) {
                case "hasPrevious":
                    return "" + l.hasPrevious();
                case "previous":
                    return "" + l.previous();
                case "nextIndex":
                    return "" + l.nextIndex();
                case "previousIndex":
                    return "" + l.previousIndex();
                case "set":
                    l.set(5);
                    return "ok";
                case "add":
                    l.add(5);
                    return "ok";
                default:
                    throw new AssertionError(op);
            }
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        String only = args.length > 0 ? args[0] : "";
        for (String type : new String[] {"ArrayList", "LinkedList", "Vector", "Stack", "asList",
                "Plain", "Chain"}) {
            for (String view : new String[] {"whole", "head", "tail", "subsub", "empty",
                    "reversed", "revsub", "subrev"}) {
                for (int n : new int[] {0, 1, 3}) {
                    for (String cursor : new String[] {"iterator", "listIterator", "atEnd",
                            "stepped", "drained", "backed", "descending"}) {
                        for (String how : new String[] {"none", "clear", "add", "insert",
                                "remove", "shrink"}) {
                            StringBuilder line = new StringBuilder(type + " " + view + " " + n
                                    + " " + cursor + " " + how + ":");
                            for (String op : new String[] {"hasNext", "next", "forEachRemaining",
                                    "hasPrevious", "previous", "nextIndex", "previousIndex",
                                    "remove", "set", "add"}) {
                                line.append(' ').append(one(type, view, n, cursor, how, op));
                            }
                            if (line.toString().startsWith(only)) {
                                System.out.println(line);
                            }
                        }
                    }
                }
            }
        }
    }

    static String one(String type, String viewName, int n, String cursor, String how, String op) {
        List<Integer> list = make(type, n);
        Iterator<Integer> it;
        String changed;
        try {
            List<Integer> seen = view(list, viewName);
            it = switch (cursor) {
                case "iterator", "drained" -> seen.iterator();
                case "atEnd" -> seen.listIterator(seen.size());
                case "descending" -> seen instanceof Deque<Integer> deque
                        ? deque.descendingIterator() : seen.iterator();
                default -> seen.listIterator();
            };
            switch (cursor) {
                case "stepped" -> it.next();
                case "drained" -> drain(it);
                case "backed" -> {
                    it.next();
                    ((ListIterator<Integer>) it).previous();
                }
                default -> {
                }
            }
        } catch (RuntimeException e) {
            return "!";
        }
        changed = change(list, how);
        boolean listed = !cursor.equals("iterator") && !cursor.equals("drained")
                && !cursor.equals("descending");
        return changed + op(it, listed, op);
    }
}
