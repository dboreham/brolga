import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.*;

/**
 * Every method of a list that calls into its elements or argument, on every list type and view,
 * while the call changes the list. {@link #differs} names what the status page lists.
 */
public class ListCallbackChanges {
    static List<Object> root;
    static String change;
    static int when;
    static int calls;
    static StringBuilder log;

    static void callback() {
        if (calls++ != when) {
            return;
        }
        switch (change) {
            case "clear" -> root.clear();
            case "add" -> root.add(new E(9));
            case "remove" -> root.remove(root.size() - 1);
            case "set" -> root.set(0, new E(8));
            default -> {
            }
        }
    }

    static final class E implements Comparable<E> {
        final int v;
        /** What equals answers: 0 compares values, 1 is always true. */
        static int answer;

        E(int v) {
            this.v = v;
        }

        @Override
        public boolean equals(Object o) {
            log.append('e').append(v);
            if (o instanceof E other) {
                log.append(other.v);
            }
            callback();
            return answer == 1 || o instanceof E e && e.v == v;
        }

        @Override
        public int hashCode() {
            log.append('h').append(v);
            callback();
            return v;
        }

        @Override
        public String toString() {
            log.append('s').append(v);
            callback();
            return "E" + v;
        }

        @Override
        public int compareTo(E o) {
            // Not logged: how often a sort compares is its own affair.
            callback();
            return Integer.compare(v, o.v);
        }
    }

    static final class Plain extends AbstractList<Object> {
        final ArrayList<Object> in = new ArrayList<>();

        public Object get(int i) {
            return in.get(i);
        }

        public int size() {
            return in.size();
        }

        public Object set(int i, Object o) {
            return in.set(i, o);
        }

        public void add(int i, Object o) {
            in.add(i, o);
            modCount++;
        }

        public Object remove(int i) {
            modCount++;
            return in.remove(i);
        }
    }

    static final class Chain extends AbstractSequentialList<Object> {
        final LinkedList<Object> in = new LinkedList<>();

        public ListIterator<Object> listIterator(int i) {
            return in.listIterator(i);
        }

        public int size() {
            return in.size();
        }
    }

    /** An ArrayList whose overrides its own methods must not ask. */
    static final class Override_ extends ArrayList<Object> {
        @Override
        public Iterator<Object> iterator() {
            log.append('I');
            return super.iterator();
        }
    }

    static List<Object> make(String type) {
        List<Object> items = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            items.add(new E(i));
        }
        List<Object> list = switch (type.split(" ")[0]) {
            case "ArrayList" -> new ArrayList<>(items);
            case "LinkedList" -> new LinkedList<>(items);
            case "Vector" -> new Vector<>(items);
            case "Stack" -> {
                Stack<Object> s = new Stack<>();
                s.addAll(items);
                yield s;
            }
            case "asList" -> Arrays.asList(items.toArray());
            case "Override" -> {
                Override_ o = new Override_();
                o.addAll(items);
                yield o;
            }
            case "Plain" -> {
                Plain p = new Plain();
                p.in.addAll(items);
                yield p;
            }
            case "Chain" -> {
                Chain c = new Chain();
                c.in.addAll(items);
                yield c;
            }
            default -> throw new AssertionError(type);
        };
        return list;
    }

    static List<Object> view(List<Object> list, String type) {
        String[] words = type.split(" ");
        if (words.length == 1) {
            return list;
        }
        return switch (words[1]) {
            case "sub" -> list.subList(0, list.size());
            case "subsub" -> list.subList(0, list.size()).subList(0, list.size());
            case "reversed" -> list.reversed();
            case "revsub" -> list.reversed().subList(0, list.size());
            default -> throw new AssertionError(type);
        };
    }

    static List<Object> same() {
        return new ArrayList<>(List.of(new E(1), new E(2), new E(3)));
    }

    static Object call(List<Object> l, String method, int target) {
        List<Object> other = same();
        return switch (method) {
            case "equals" -> l.equals(other);
            case "equalsOfOther" -> other.equals(l);
            case "equalsLinked" -> l.equals(new LinkedList<>(other));
            case "equalsShort" -> l.equals(other.subList(0, 2)) + " " + l.equals(
                    new ArrayList<>(other.subList(0, 2)));
            case "equalsLong" -> {
                other.add(new E(4));
                yield l.equals(other) + " " + l.equals(new LinkedList<>(other));
            }
            case "equalsSelf" -> l.equals(l);
            case "equalsShared" -> {
                List<Object> linked = new LinkedList<>(l);
                List<Object> array = new ArrayList<>(l);
                List<Object> vector = new Vector<>(l);
                // How a copy reads an overriding list is the constructor's business, not this one's.
                log.setLength(0);
                yield linked.equals(l) + " " + l.equals(array) + " " + l.equals(vector);
            }
            case "hashCode" -> l.hashCode();
            case "contains" -> l.contains(new E(target));
            case "indexOf" -> l.indexOf(new E(target));
            case "lastIndexOf" -> l.lastIndexOf(new E(target));
            case "remove" -> l.remove(new E(target));
            case "containsAll" -> l.containsAll(List.of(new E(target), new E(1)));
            case "containsInAll" -> other.containsAll(l);
            case "toString" -> l.toString();
            case "sort" -> {
                l.sort(null);
                yield "sorted";
            }
            case "sortBy" -> {
                l.sort((a, b) -> ((E) a).compareTo((E) b));
                yield "sorted";
            }
            case "collectionsSort" -> {
                @SuppressWarnings("unchecked")
                List<E> typed = (List<E>) (List<?>) l;
                Collections.sort(typed);
                yield "sorted";
            }
            default -> throw new AssertionError(method);
        };
    }

    static String values(List<Object> list) {
        StringBuilder b = new StringBuilder();
        for (Object o : list) {
            b.append(o instanceof E e ? e.v : -1);
        }
        return b.toString();
    }

    static String run(String type, String method, String how, int at, int target, int answer) {
        change = "none";
        log = new StringBuilder();
        List<Object> list = make(type);
        root = list;
        List<Object> view = view(list, type);
        change = how;
        when = at;
        calls = 0;
        E.answer = answer;
        String out;
        try {
            out = String.valueOf(call(view, method, target));
        } catch (RuntimeException e) {
            out = e.getClass().getSimpleName();
        }
        change = "none";
        E.answer = 0;
        String seen = log.toString();
        log = new StringBuilder();
        return out + " " + seen + " " + values(list);
    }

    static boolean differs(String type, String method, String how) {
        // The JVM sorts an array-backed list in place: a cleared or shortened one fails on a null,
        // and a set element stays. Here the sorted copy goes back, or the change is reported.
        boolean array = !type.startsWith("LinkedList") && !type.startsWith("Plain")
                && !type.startsWith("Chain");
        if (method.contains("ort") && array && !how.equals("add") && !how.equals("none")) {
            return true;
        }
        // remove(Object) under a callback that adds: an array error of the JVM's own, and a
        // reversed view of a LinkedList, which reports the change on the JVM.
        return method.equals("remove") && how.equals("add")
                && (type.equals("ArrayList") || type.equals("Override")
                        || type.equals("LinkedList reversed"));
    }

    public static void main(String[] args) {
        String[] types = {"ArrayList", "ArrayList sub", "ArrayList subsub", "ArrayList reversed",
            "ArrayList revsub", "LinkedList", "LinkedList sub", "LinkedList reversed",
            "LinkedList revsub", "Vector", "Vector sub", "Vector reversed", "Stack", "Stack sub",
            "asList", "asList sub", "asList reversed", "Plain", "Plain sub", "Plain reversed",
            "Chain", "Chain sub", "Override", "Override sub"};
        String[] methods = {"equals", "equalsOfOther", "equalsLinked", "hashCode", "contains",
            "indexOf", "lastIndexOf", "remove", "containsAll", "containsInAll", "toString", "sort",
            "sortBy", "collectionsSort", "equalsShort", "equalsLong", "equalsSelf", "equalsShared"};
        String only = args.length > 0 ? args[0] : "";
        for (String type : types) {
            for (String method : methods) {
                for (String how : new String[] {"none", "clear", "add", "remove", "set"}) {
                    // On the JVM a remove whose equals shrinks the list leaves it broken.
                    if (method.equals("remove") && (how.equals("clear") || how.equals("remove"))) {
                        continue;
                    }
                    if (differs(type, method, how)) {
                        continue;
                    }
                    // A later comparison of a sort comes at a time the sort chooses.
                    int last = how.equals("none") || method.contains("ort") ? 1 : 3;
                    for (int at = 0; at < last; at++) {
                        for (int answer = 0; answer < 2; answer++) {
                            for (int target : new int[] {1, 3, 7}) {
                                String line = type + " " + method + " " + how + "@" + at
                                        + " a" + answer + " t" + target + ": "
                                        + run(type, method, how, at, target, answer);
                                if (line.startsWith(only)) {
                                    System.out.println(line);
                                }
                                // Only the methods that look for one element read the target.
                                if (!method.contains("ndex") && !method.startsWith("contains")
                                        && !method.equals("remove")) {
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
