import java.util.*;

/**
 * What equals, hashCode, indexOf, lastIndexOf and contains of an ArrayList and its sublists ask, in
 * which order, and what they throw: under every change a call can make to the list, to the argument
 * or through another view, for every kind of argument, and on a stale view. Reversed views, which
 * search through these methods, are walked too. Each line starts with its case, so that the first
 * argument picks some of them.
 */
public class ArrayListSearches {
    static final StringBuilder LOG = new StringBuilder();
    static Runnable change = () -> { };
    static String at = "";

    static Runnable first;

    static void asked(String call) {
        LOG.append(call).append(' ');
        if (first != null) {
            Runnable r = first;
            first = null;
            r.run();
        }
        if (call.startsWith(at + ".")) {
            at = "";
            change.run();
        }
    }

    /** Equal to another of the same value; a name tells the copies apart. */
    static final class E {
        final String name;
        final int v;

        E(String name, int v) {
            this.name = name;
            this.v = v;
        }

        @Override
        public boolean equals(Object o) {
            asked(name + ".eq(" + o + ")");
            return o instanceof E e && e.v == v;
        }

        @Override
        public int hashCode() {
            asked(name + ".hash()");
            return v;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static class Hidden extends ArrayList<Object> {
        void quietly(Runnable r) {
            int before = modCount;
            r.run();
            modCount = before;
        }
    }

    /** An ArrayList that logs what is asked of it. */
    static final class Loud extends Hidden {
        @Override public Iterator<Object> iterator() { LOG.append("A.iterator "); return super.iterator(); }
        @Override public int indexOf(Object o) { LOG.append("A.indexOf "); return super.indexOf(o); }
        @Override public int lastIndexOf(Object o) { LOG.append("A.lastIndexOf "); return super.lastIndexOf(o); }
    }

    /** A list of the program's own that logs every call. */
    static final class Own extends AbstractList<Object> {
        final List<Object> in;
        Own(List<Object> in) { this.in = in; }
        @Override public int size() { asked("O.size()"); return in.size(); }
        @Override public Object get(int i) { asked("O.get(" + i + ")"); return in.get(i); }
        @Override public Iterator<Object> iterator() {
            asked("O.iterator()");
            return walk();
        }
        @Override public ListIterator<Object> listIterator() {
            asked("O.listIterator()");
            return walk();
        }
        ListIterator<Object> walk() {
            ListIterator<Object> it = in.listIterator();
            return new ListIterator<Object>() {
                public boolean hasNext() { asked("O.hasNext()"); return it.hasNext(); }
                public Object next() { asked("O.next()"); return it.next(); }
                public boolean hasPrevious() { return it.hasPrevious(); }
                public Object previous() { return it.previous(); }
                public int nextIndex() { return it.nextIndex(); }
                public int previousIndex() { return it.previousIndex(); }
                public void remove() { it.remove(); }
                public void set(Object o) { it.set(o); }
                public void add(Object o) { it.add(o); }
            };
        }
    }

    static Hidden list;
    static List<Object> view;

    static ArrayList<Object> elements(String prefix, int... values) {
        ArrayList<Object> out = new ArrayList<>();
        int i = 0;
        for (int v : values) {
            out.add(new E(prefix + i++, v));
        }
        return out;
    }

    /** The list p, E q... r around a view of values 1 2 3 4 (whole list: just those). */
    static void build(String shape) {
        list = new Hidden();
        if (isWhole(shape)) {
            list.addAll(elements("e", 1, 2, 3, 4));
        } else {
            list.add(new E("lo", 0));
            list.addAll(elements("e", 1, 2, 3, 4));
            list.add(new E("hi", 5));
        }
        list.ensureCapacity(8);
        // Taken after ensureCapacity, which counts as a change.
        view = switch (shape) {
            case "whole" -> list;
            case "sub" -> list.subList(1, 5);
            case "subsub" -> list.subList(0, 6).subList(1, 5);
            case "reversed" -> list.reversed();
            case "subrev" -> list.subList(1, 5).reversed();
            case "revsub" -> list.reversed().subList(1, 5);
            default -> throw new AssertionError(shape);
        };
    }

    static final String[] SHAPES = {"whole", "sub", "subsub", "reversed", "subrev", "revsub"};

    static boolean isWhole(String shape) {
        return shape.equals("whole") || shape.equals("reversed");
    }

    static final String[] CHANGES = {"none", "clear", "add", "grow", "removeLast", "removeFirst",
        "set", "growSet", "trim", "throw", "clearThrow", "quietClear", "quietAdd", "quietGrowSet"};

    static Runnable changing(String how, boolean whole) {
        int first = whole ? 0 : 1;
        Runnable grow = () -> {
            for (int i = 0; i < 20; i++) {
                list.add(new E("n" + i, 3));
            }
        };
        Runnable set = () -> {
            list.set(first + 2, new E("s2", 9));
            list.set(first, new E("s0", 9));
        };
        return switch (how) {
            case "none" -> () -> { };
            case "clear" -> () -> list.clear();
            case "add" -> () -> list.add(new E("n", 3));
            case "grow" -> grow;
            case "removeLast" -> () -> list.remove(list.size() - 1);
            case "removeFirst" -> () -> list.remove(0);
            case "set" -> set;
            case "growSet" -> () -> { grow.run(); set.run(); };
            case "trim" -> () -> list.trimToSize();
            case "throw" -> () -> { throw new IllegalStateException(); };
            case "clearThrow" -> () -> { list.clear(); throw new IllegalStateException(); };
            case "quietClear" -> () -> list.quietly(() -> list.clear());
            case "quietAdd" -> () -> list.quietly(() -> list.add(new E("n", 3)));
            case "quietGrowSet" -> () -> list.quietly(() -> { grow.run(); set.run(); });
            default -> throw new AssertionError(how);
        };
    }

    interface Call { Object run(); }

    static String only = "";

    static void report(String label, Call call) {
        String out;
        try {
            out = String.valueOf(call.run());
        } catch (RuntimeException e) {
            out = e.getClass().getSimpleName();
        }
        change = () -> { };
        first = null;
        at = "";
        if (label.startsWith(only)) {
            System.out.println(label + ": " + LOG + "-> " + out);
        }
        LOG.setLength(0);
    }

    static void searches() {
        for (String shape : SHAPES) {
            for (String method : new String[] {"indexOf", "lastIndexOf", "contains"}) {
                for (int value : new int[] {2, 7}) {
                    for (String how : CHANGES) {
                        // The argument is called x: change at its first or its second call.
                        for (int when = 1; when <= 2; when++) {
                            build(shape);
                            int[] calls = {0};
                            int then = when;
                            Runnable r = changing(how, isWhole(shape));
                            Object argument = new Object() {
                                @Override public boolean equals(Object o) {
                                    LOG.append("x.eq(").append(o).append(") ");
                                    if (++calls[0] == then) {
                                        r.run();
                                    }
                                    return o instanceof E e && e.v == value;
                                }
                            };
                            report(shape + " " + method + "(" + value + ") " + how + "@" + when, () -> switch (method) {
                                case "indexOf" -> view.indexOf(argument);
                                case "lastIndexOf" -> view.lastIndexOf(argument);
                                default -> view.contains(argument);
                            });
                        }
                    }
                }
            }
            build(shape);
            Object third = view.get(2);
            report(shape + " indexOf(an element itself)", () -> view.indexOf(third));
            report(shape + " lastIndexOf(an element itself)", () -> view.lastIndexOf(third));
            report(shape + " indexOf(null), none", () -> view.indexOf(null));
            view.set(1, null);
            view.set(3, null);
            report(shape + " indexOf(null)", () -> view.indexOf(null));
            report(shape + " lastIndexOf(null)", () -> view.lastIndexOf(null));
            report(shape + " contains(null)", () -> view.contains(null));
            report(shape + " indexOf(e2) past nulls", () -> view.indexOf(new E("x", 3)));
        }
    }

    static void hashes() {
        for (String shape : SHAPES) {
            for (String how : CHANGES) {
                for (String when : new String[] {"e0", "e3"}) {
                    // Differs by name: a reversed view walks the list's positions from its end, and
                    // after a clear that no change count shows, its hashCode fails on the first.
                    boolean reversed = shape.startsWith("rev") || shape.equals("subrev");
                    if (reversed && how.equals("quietClear") && when.equals("e3")) {
                        continue;
                    }
                    build(shape);
                    change = changing(how, isWhole(shape));
                    at = when;
                    report(shape + " hashCode " + how + "@" + when, () -> view.hashCode());
                }
            }
            build(shape);
            view.set(1, null);
            report(shape + " hashCode with null", () -> view.hashCode());
        }
    }

    static List<Object> argument(String kind, int... values) {
        ArrayList<Object> items = elements("a", values);
        return switch (kind) {
            case "ArrayList" -> items;
            case "Loud" -> {
                Loud l = new Loud();
                l.addAll(items);
                LOG.setLength(0);
                yield l;
            }
            case "LinkedList" -> new LinkedList<>(items);
            case "Vector" -> new Vector<>(items);
            case "sublist" -> {
                items.add(0, new E("out", 0));
                items.add(new E("out", 0));
                yield items.subList(1, items.size() - 1);
            }
            case "Own" -> new Own(items);
            default -> throw new AssertionError(kind);
        };
    }

    static final String[] KINDS = {"ArrayList", "Loud", "LinkedList", "Vector", "sublist", "Own"};

    static void equality() {
        for (String shape : SHAPES) {
            for (String kind : KINDS) {
                int[][] others = {{1, 2, 3, 4}, {1, 2, 3}, {1, 2, 3, 4, 5}, {1, 9, 3, 4}, {}};
                for (int[] other : others) {
                    build(shape);
                    List<Object> a = argument(kind, other);
                    report(shape + " equals " + kind + Arrays.toString(other), () -> view.equals(a));
                }
                for (String how : CHANGES) {
                    for (String when : new String[] {"e0", "e3"}) {
                        for (int[] other : new int[][] {{1, 2, 3, 4}, {1, 2, 3}, {1, 2, 3, 4, 5}, {1, 9, 3, 4}}) {
                            build(shape);
                            List<Object> a = argument(kind, other);
                            change = changing(how, isWhole(shape));
                            at = when;
                            report(shape + " equals " + kind + Arrays.toString(other) + " " + how + "@" + when,
                                    () -> view.equals(a));
                        }
                    }
                }
                // The argument changes, not the list.
                for (String how : new String[] {"clear", "add", "removeLast", "set", "grow"}) {
                    for (String when : new String[] {"e0", "e3"}) {
                        for (int[] other : new int[][] {{1, 2, 3, 4}, {1, 9, 3, 4}}) {
                            build(shape);
                            ArrayList<Object> in = elements("a", other);
                            List<Object> a = switch (kind) {
                                case "ArrayList" -> in;
                                case "Loud" -> {
                                    Loud l = new Loud();
                                    l.addAll(in);
                                    in = l;
                                    yield l;
                                }
                                case "sublist" -> in.subList(0, in.size());
                                default -> null;
                            };
                            if (a == null) {
                                continue;
                            }
                            LOG.setLength(0);
                            ArrayList<Object> target = in;
                            change = () -> {
                                switch (how) {
                                    case "clear" -> target.clear();
                                    case "add" -> target.add(new E("n", 3));
                                    case "removeLast" -> target.remove(target.size() - 1);
                                    case "set" -> target.set(2, new E("s", 9));
                                    default -> {
                                        for (int i = 0; i < 20; i++) {
                                            target.add(new E("n" + i, 3));
                                        }
                                        target.set(2, new E("s", 9));
                                    }
                                }
                            };
                            at = when;
                            report(shape + " equals " + kind + Arrays.toString(other) + " argument " + how + "@" + when,
                                    () -> view.equals(a));
                        }
                    }
                }
            }
            build(shape);
            report(shape + " equals itself", () -> view.equals(view));
            report(shape + " equals null", () -> view.equals(null));
            report(shape + " equals a set", () -> view.equals(Set.of()));
            report(shape + " equals its own elements", () -> view.equals(new ArrayList<>(view)));
            report(shape + " equals a LinkedList of its own elements", () -> view.equals(new LinkedList<>(view)));
            view.set(1, null);
            report(shape + " equals with null", () -> view.equals(Arrays.asList(new E("a0", 1), null, new E("a2", 3), new E("a3", 4))));
            report(shape + " equals null against element", () -> view.equals(argument("ArrayList", 1, 2, 3, 4)));
        }
    }

    static void stale() {
        for (String shape : new String[] {"sub", "subsub", "empty"}) {
            for (String method : new String[] {"equalsSelf", "equalsNull", "equalsSet", "equalsList", "equalsOfStale",
                    "hashCode", "indexOf", "lastIndexOf", "contains"}) {
                build(shape.equals("empty") ? "sub" : shape);
                if (shape.equals("empty")) {
                    view = list.subList(2, 2);
                }
                List<Object> other = argument("Own", 1, 2);
                list.add(new E("n", 1));
                report("stale " + shape + " " + method, () -> switch (method) {
                    case "equalsSelf" -> view.equals(view);
                    case "equalsNull" -> view.equals(null);
                    case "equalsSet" -> view.equals(Set.of());
                    case "equalsList" -> view.equals(other);
                    case "equalsOfStale" -> other.equals(view) + " " + new ArrayList<>().equals(view);
                    case "hashCode" -> view.hashCode();
                    case "indexOf" -> view.indexOf(new E("x", 1));
                    case "lastIndexOf" -> view.lastIndexOf(new E("x", 1));
                    default -> view.contains(new E("x", 1));
                });
            }
        }
        // The list equals a stale view, and a view of it that goes stale on the way.
        ArrayList<Object> mine = elements("e", 1, 2);
        ArrayList<Object> base = elements("a", 1, 2);
        List<Object> part = base.subList(0, 2);
        base.add(null);
        report("list equals stale view", () -> mine.equals(part));
        report("Own equals stale view", () -> new Own(mine).equals(part));
    }

    /** A list that is nothing but the given iterator, which may be null or never run out. */
    static List<Object> only(Iterator<Object> it) {
        return new AbstractList<>() {
            @Override public int size() { LOG.append("size "); return 0; }
            @Override public Object get(int i) { LOG.append("get "); return null; }
            @Override public Iterator<Object> iterator() { LOG.append("iterator "); return it; }
        };
    }

    static List<Object> endless() {
        return only(new Iterator<>() {
            int next = 1;
            @Override public boolean hasNext() { LOG.append("hasNext "); return true; }
            @Override public Object next() { LOG.append("next "); return new E("n", next++); }
        });
    }

    /** equals against the remaining kinds of list, and with other kinds of element. */
    static void moreKinds() {
        for (String shape : SHAPES) {
            for (int[] values : new int[][] {{1, 2, 3, 4}, {1, 2, 3}, {1, 2, 3, 4, 5}, {4, 3, 2, 1}, {}}) {
                Object[] items = elements("a", values).toArray();
                Map<String, List<Object>> others = new LinkedHashMap<>();
                others.put("List.of", List.of(items));
                others.put("asList", Arrays.asList(items));
                others.put("copyOnWrite", new java.util.concurrent.CopyOnWriteArrayList<>(items));
                Stack<Object> stack = new Stack<>();
                stack.addAll(Arrays.asList(items));
                others.put("Stack", stack);
                others.put("reversed ArrayList", new ArrayList<>(Arrays.asList(items)).reversed());
                others.put("reversed LinkedList", new LinkedList<>(Arrays.asList(items)).reversed());
                others.put("unmodifiable", Collections.unmodifiableList(new ArrayList<>(Arrays.asList(items))));
                others.put("synchronized", Collections.synchronizedList(new ArrayList<>(Arrays.asList(items))));
                others.put("checked", Collections.checkedList(new ArrayList<>(Arrays.asList(items)), Object.class));
                others.forEach((kind, other) -> {
                    build(shape);
                    report(shape + " equals " + kind + Arrays.toString(values), () -> view.equals(other));
                });
            }
            build(shape);
            report(shape + " equals an endless list", () -> view.equals(endless()));
            report(shape + " equals a null iterator", () -> view.equals(only(null)));
            report(shape + " equals nCopies", () -> view.equals(Collections.nCopies(4, new E("c", 1))));
            report(shape + " equals emptyList", () -> view.equals(Collections.emptyList()));
            report(shape + " equals singletonList", () -> view.equals(Collections.singletonList(new E("s", 1))));
        }
        int[] array = {1};
        Object[][] contents = {{}, {null}, {null, null}, {1, "s", null}, {1L}, {Double.NaN}, {0.0}, {-0.0},
                {0.0f}, {Float.NaN}, {'a'}, {true}, {array}, {new int[] {1}}, {List.of(1)}, {new ArrayList<>(List.of(1))}};
        for (int i = 0; i < contents.length; i++) {
            for (int j = 0; j < contents.length; j++) {
                ArrayList<Object> mine = new ArrayList<>(Arrays.asList(contents[i]));
                List<Object> part = new ArrayList<>(mine);
                part.add(0, "before");
                part.add("after");
                List<Object> sub = part.subList(1, part.size() - 1);
                List<Object> linked = new LinkedList<>(Arrays.asList(contents[j]));
                List<Object> fixed = Arrays.asList(contents[j]);
                report("elements " + i + " " + j, () -> mine.equals(linked) + " " + sub.equals(linked)
                        + " " + mine.equals(fixed) + " " + sub.equals(new ArrayList<>(fixed)));
            }
        }
        // A range past the array is refused before the argument is asked for its iterator.
        ArrayList<Object> base = elements("e", 1, 2);
        List<Object> part = base.subList(0, 2);
        base.clear();
        base.trimToSize();
        report("trimmed equals a null iterator", () -> part.equals(only(null)));
        report("trimmed equals an endless list", () -> part.equals(endless()));
    }

    /** Which of its own methods the list asks. */
    static void overrides() {
        for (String method : new String[] {"equals", "equalsOf", "hashCode", "indexOf", "lastIndexOf",
                "contains", "remove", "sub.indexOf", "sub.contains", "sub.equals", "sub.hashCode"}) {
            Loud l = new Loud();
            l.addAll(elements("e", 1, 2));
            List<Object> sub = l.subList(0, 2);
            ArrayList<Object> other = elements("a", 1, 2);
            E x = new E("x", 2);
            LOG.setLength(0);
            report("override " + method, () -> switch (method) {
                case "equals" -> l.equals(other);
                case "equalsOf" -> other.equals(l);
                case "hashCode" -> l.hashCode();
                case "indexOf" -> l.indexOf(x);
                case "lastIndexOf" -> l.lastIndexOf(x);
                case "contains" -> l.contains(x);
                case "remove" -> l.remove(x);
                case "sub.indexOf" -> sub.indexOf(x);
                case "sub.contains" -> sub.contains(x);
                case "sub.equals" -> sub.equals(other);
                default -> sub.hashCode();
            });
        }
    }

    /** A list whose iterator changes the other list on one of its calls. */
    static final class Walked extends AbstractList<Object> {
        final List<Object> in = elements("a", 1, 2);
        final ArrayList<Object> mine;
        final String at;
        final String how;
        int skip;

        Walked(ArrayList<Object> mine, String at, int skip, String how) {
            this.mine = mine;
            this.at = at;
            this.skip = skip;
            this.how = how;
        }

        void event(String name) {
            LOG.append(name).append(' ');
            if (name.equals(at) && skip-- == 0) {
                switch (how) {
                    case "clear" -> mine.clear();
                    case "add" -> mine.add(new E("n", 3));
                    case "set" -> mine.set(1, new E("s", 9));
                    case "grow" -> {
                        for (int i = 0; i < 20; i++) {
                            mine.add(new E("n", 3));
                        }
                        mine.set(1, new E("s", 9));
                    }
                    case "removeFirst" -> mine.remove(0);
                    case "throw" -> throw new IllegalStateException();
                    default -> {
                    }
                }
            }
        }

        @Override public int size() { return in.size(); }
        @Override public Object get(int i) { return in.get(i); }

        @Override public Iterator<Object> iterator() {
            event("iterator");
            Iterator<Object> it = in.iterator();
            return new Iterator<>() {
                public boolean hasNext() { event("hasNext"); return it.hasNext(); }
                public Object next() { event("next"); return it.next(); }
            };
        }
    }

    static void argumentWalk() {
        for (boolean whole : new boolean[] {true, false}) {
            for (String when : new String[] {"iterator", "hasNext", "next"}) {
                for (int nth = 0; nth < (when.equals("iterator") ? 1 : 3); nth++) {
                    for (String change : new String[] {"clear", "add", "set", "grow", "removeFirst", "throw"}) {
                        ArrayList<Object> mine = new ArrayList<>(8);
                        mine.add(new E("e0", 1));
                        mine.add(new E("e1", 2));
                        List<Object> view = whole ? mine : mine.subList(0, 2);
                        Walked own = new Walked(mine, when, nth, change);
                        report((whole ? "whole" : "sub") + " " + change + " at " + when + " " + nth,
                                () -> view.equals(own));
                    }
                }
            }
        }
    }

    static void trimmed() {
        for (String method : new String[] {"equals", "hashCode", "indexOf", "lastIndexOf", "contains"}) {
            for (int from : new int[] {0, 2}) {
                for (String shrink : new String[] {"clearTrim", "removeTrim", "remove", "clear"}) {
                    ArrayList<Object> list = new ArrayList<>();
                    for (int i = 1; i <= 4; i++) {
                        list.add(new E("e" + (i - 1), i));
                    }
                    List<Object> view = list.subList(from, 4);
                    if (shrink.startsWith("clear")) {
                        list.clear();
                    } else {
                        list.remove(0);
                        list.remove(0);
                        list.remove(0);
                    }
                    if (shrink.endsWith("Trim")) {
                        list.trimToSize();
                    }
                    E x = new E("x", 7);
                    Own own = new Own(elements("a", 1, 2));
                    report("stale from " + from + " " + shrink + " " + method, () -> switch (method) {
                        case "equals" -> view.equals(own);
                        case "hashCode" -> view.hashCode();
                        case "indexOf" -> view.indexOf(x);
                        case "lastIndexOf" -> view.lastIndexOf(x);
                        default -> view.contains(x);
                    });
                    report("stale from " + from + " " + shrink + " " + method + " trivial", () -> view.equals(null)
                            + " " + view.equals(view) + " " + view.equals(Set.of()));
                }
            }
        }
    }

    static void throughViews() {
        String[] methods = {"equals", "hashCode", "indexOf", "lastIndexOf", "contains"};
        for (String method : methods) {
            for (String through : new String[] {"self", "parent", "child"}) {
                for (String how : new String[] {"add", "remove"}) {
                    ArrayList<Object> list = new ArrayList<>(16);
                    for (int i = 0; i <= 5; i++) {
                        list.add(new E("e" + i, i));
                    }
                    List<Object> parent = list.subList(0, 6);
                    List<Object> view = parent.subList(1, 5);
                    List<Object> child = view.subList(0, 4);
                    List<Object> other = new ArrayList<>(List.of(new E("a1", 1), new E("a2", 2), new E("a3", 3), new E("a4", 4)));
                    List<Object> target = through.equals("self") ? view
                            : through.equals("parent") ? parent : child;
                    at = "";
                    Runnable r = how.equals("add") ? () -> target.add(new E("n", 9)) : () -> target.remove(0);
                    // The first call into any element makes the change.
                    first = r;
                    report(method + " " + how + " through " + through, () -> switch (method) {
                        case "equals" -> view.equals(other);
                        case "hashCode" -> view.hashCode();
                        case "indexOf" -> view.indexOf(new E("x", 3));
                        case "lastIndexOf" -> view.lastIndexOf(new E("x", 3));
                        default -> view.contains(new E("x", 3));
                    });
                }
            }
        }
    }

    static void removals() {
        for (String how : new String[] {"clear", "add", "grow", "remove", "set", "throw"}) {
            for (int value : new int[] {1, 3, 7}) {
                ArrayList<Object> list = new ArrayList<>(8);
                for (int i = 1; i <= 3; i++) {
                    list.add(new E("e" + i, i));
                }
                first = () -> {
                    switch (how) {
                        case "clear" -> list.clear();
                        case "add" -> list.add(new E("n", 9));
                        case "grow" -> {
                            for (int i = 0; i < 20; i++) {
                                list.add(new E("n", 9));
                            }
                        }
                        case "remove" -> list.remove(2);
                        case "set" -> list.set(2, new E("s", 8));
                        default -> throw new IllegalStateException();
                    }
                };
                boolean differs = value == 1 && (how.equals("clear") || how.equals("grow"))
                        || value == 3 && how.equals("grow");
                if (differs) {
                    first = null;
                    continue;
                }
                report("remove(" + value + ") " + how, () -> list.remove(new E("x", value)) + " size " + list.size());
            }
        }
    }

    public static void main(String[] args) {
        only = args.length > 0 ? args[0] : "";
        overrides();
        stale();
        searches();
        hashes();
        equality();
        argumentWalk();
        trimmed();
        throughViews();
        removals();
        moreKinds();
    }
}
