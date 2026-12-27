import java.util.*;
import java.util.function.*;

/**
 * removeAll and retainAll of an ArrayList, a sublist and a sublist of a sublist: the kinds of
 * argument and element, a contains() or equals() that sets or throws, a view out of date, what a
 * subclass sees and how far the modification count moves. What differs from the JVM is left out: a
 * contains() that reads the list or sets an element it was already asked about, a change of the
 * list's structure (ArrayListKeepChanged), and a sublist of a list with duplicates as the argument.
 */
public class ArrayListBulkByContains {
    static final String[] SHAPES = {"it", "sub", "sub.sub"};

    static boolean watching;

    static class Watched extends ArrayList<String> {
        Watched(List<String> items) {
            super(items);
        }

        int count() {
            return modCount;
        }

        static void saw(String name) {
            if (watching) {
                System.out.print("[" + name + "]");
            }
        }

        @Override public int size() { saw("size"); return super.size(); }
        @Override public boolean isEmpty() { saw("isEmpty"); return super.isEmpty(); }
        @Override public String get(int i) { saw("get"); return super.get(i); }
        @Override public String set(int i, String s) { saw("set"); return super.set(i, s); }
        @Override public String remove(int i) { saw("remove(int)"); return super.remove(i); }
        @Override public boolean remove(Object o) { saw("remove"); return super.remove(o); }
        @Override public boolean contains(Object o) { saw("contains"); return super.contains(o); }
        @Override public Iterator<String> iterator() { saw("iterator"); return super.iterator(); }
        @Override public boolean removeIf(Predicate<? super String> p) { saw("removeIf"); return super.removeIf(p); }
        @Override public void ensureCapacity(int n) { saw("ensureCapacity"); }
        @Override protected void removeRange(int a, int b) { saw("removeRange"); super.removeRange(a, b); }
    }

    static <T> List<T> view(String shape, List<T> list) {
        int n = list.size();
        return switch (shape) {
            case "sub" -> list.subList(Math.min(1, n), Math.max(n - 1, Math.min(1, n)));
            case "sub.sub" -> {
                List<T> outer = view("sub", list);
                int m = outer.size();
                yield outer.subList(Math.min(1, m), Math.max(m - 1, Math.min(1, m)));
            }
            default -> list;
        };
    }

    static String thrown(Supplier<Object> call) {
        try {
            return String.valueOf(call.get());
        } catch (RuntimeException | Error e) {
            return e.getClass().getSimpleName();
        }
    }

    static <T> boolean bulk(List<T> target, boolean retain, Collection<?> other) {
        return retain ? target.retainAll(other) : target.removeAll(other);
    }

    static Collection<Object> asking(Predicate<Object> answer) {
        return new AbstractCollection<>() {
            @Override public boolean contains(Object o) { return answer.test(o); }
            @Override public Iterator<Object> iterator() { System.out.print("[iterator]"); return List.of().iterator(); }
            @Override public int size() { System.out.print("[size]"); return 1; }
            @Override public boolean isEmpty() { System.out.print("[isEmpty]"); return false; }
        };
    }

    static List<String> letters() {
        return List.of("w", "a", "b", "c", "d", "e", "f", "z");
    }

    /** Every kind of argument, over elements with null, duplicates and two types. */
    static void arguments() {
        Map<String, Supplier<Collection<?>>> others = new LinkedHashMap<>();
        others.put("null", () -> null);
        others.put("empty", () -> List.of());
        others.put("emptySet", () -> Set.of());
        others.put("setOf", () -> Set.of("a"));
        others.put("hash", () -> new HashSet<>(Arrays.asList("a", null)));
        others.put("nulls", () -> Arrays.asList((String) null));
        others.put("tree", () -> new TreeSet<>(List.of("a")));
        others.put("all", () -> Arrays.asList("a", "b", null, 1));
        List<List<Object>> sources = List.of(
                List.of(), Arrays.asList("b", "a", null, "b", "a", "c"), Arrays.asList("b", "a", 1, "b", "c"));
        for (String shape : SHAPES) {
            for (List<Object> source : sources) {
                others.forEach((name, other) -> {
                    for (boolean retain : new boolean[] {false, true}) {
                        ArrayList<Object> list = new ArrayList<>(source);
                        List<Object> target = view(shape, list);
                        System.out.println(shape + " " + retain + " " + name + " " + source + " "
                                + thrown(() -> bulk(target, retain, other.get())) + " " + list + " "
                                + thrown(target::toString));
                    }
                });
            }
        }
    }

    /** The list itself, or a view, of distinct elements: the argument may be any range of it. */
    static void own() {
        for (String shape : SHAPES) {
            for (boolean retain : new boolean[] {false, true}) {
                for (int from = -1; from <= 8; from++) {
                    for (int to = from < 0 ? -1 : from; to <= (from < 0 ? -1 : 8); to++) {
                        ArrayList<String> list = new ArrayList<>(letters());
                        List<String> target = view(shape, list);
                        Collection<String> other = from < 0 ? target : list.subList(from, to);
                        System.out.println(shape + " " + retain + " own " + from + " " + to + " "
                                + thrown(() -> bulk(target, retain, other)) + " " + list + " "
                                + thrown(target::toString));
                    }
                }
            }
        }
    }

    /**
     * A contains() that runs {@code act} on one element: what is asked, in which order, and what
     * the list and the view are left with.
     */
    static void during(String name, BiConsumer<List<String>, Integer> act, boolean atCurrentOrLater) {
        for (String shape : SHAPES) {
            for (boolean retain : new boolean[] {false, true}) {
                for (String at : letters()) {
                    for (int index = 0; index < (atCurrentOrLater ? 8 : 1); index++) {
                        // A set() below the element asked about is left out, unless nothing before
                        // it goes, which is the first case here.
                        int asked = letters().indexOf(at);
                        int firstGone = shape.equals("sub.sub") ? (retain ? 2 : 3) : shape.equals("sub")
                                ? (retain ? 2 : 1) : (retain ? 0 : 1);
                        if (atCurrentOrLater && index < asked && index >= firstGone) {
                            continue;
                        }
                        ArrayList<String> list = new ArrayList<>(letters());
                        List<String> target = view(shape, list);
                        StringBuilder seen = new StringBuilder();
                        int slot = index;
                        Collection<Object> other = asking(o -> {
                            seen.append(o);
                            if (at.equals(o)) {
                                act.accept(list, slot);
                            }
                            return "a".equals(o) || "c".equals(o) || "d".equals(o);
                        });
                        System.out.println(shape + " " + retain + " " + name + " " + slot + " at " + at + " "
                                + thrown(() -> bulk(target, retain, other)) + " asked=" + seen + " " + list
                                + " " + thrown(target::toString));
                    }
                }
            }
        }
    }

    record Item(String name) {
        static Consumer<String> onEquals = n -> {};

        @Override public boolean equals(Object o) {
            onEquals.accept(name);
            return o instanceof Item other && other.name.equals(name);
        }

        @Override public int hashCode() {
            return 0;
        }

        @Override public String toString() {
            return name;
        }
    }

    /** An argument that compares, so that an element's equals() runs during the call. */
    static void equalsThrows() {
        for (String shape : SHAPES) {
            for (boolean retain : new boolean[] {false, true}) {
                for (Collection<Item> other : List.of(
                        List.of(new Item("a"), new Item("d")),
                        new HashSet<>(List.of(new Item("a"), new Item("d"))))) {
                    for (String at : new String[] {"a", "b", "d"}) {
                        Item.onEquals = n -> {};
                        ArrayList<Item> list = new ArrayList<>();
                        for (String s : letters()) {
                            list.add(new Item(s));
                        }
                        List<Item> target = view(shape, list);
                        Item.onEquals = n -> {
                            if (n.equals(at)) {
                                throw new IllegalStateException();
                            }
                        };
                        String result = thrown(() -> bulk(target, retain, other));
                        Item.onEquals = n -> {};
                        System.out.println(shape + " " + retain + " equals at " + at + " " + result + " " + list
                                + " " + thrown(target::toString));
                    }
                }
            }
        }
    }

    /** A change where nothing is rejected goes unreported, and the view stays out of date. */
    static void changedButNothingGoes() {
        for (String shape : SHAPES) {
            for (boolean retain : new boolean[] {false, true}) {
                ArrayList<String> list = new ArrayList<>(letters());
                List<String> target = view(shape, list);
                boolean[] done = {false};
                Collection<Object> other = asking(o -> {
                    if (!done[0]) {
                        done[0] = true;
                        list.add("x");
                    }
                    return retain;
                });
                System.out.println(shape + " " + retain + " kept all " + thrown(() -> bulk(target, retain, other))
                        + " " + list + " " + thrown(target::toString));
            }
        }
    }

    /** A view out of date, and one of an empty range. */
    static void stale() {
        for (int to : new int[] {0, 2}) {
            ArrayList<String> list = new ArrayList<>(List.of("a", "b", "c"));
            List<String> sub = list.subList(0, to);
            List<String> subSub = sub.subList(0, to);
            list.add("x");
            for (Collection<String> other : Arrays.asList(List.<String>of(), List.of("a"), null)) {
                for (boolean retain : new boolean[] {false, true}) {
                    System.out.println("stale " + to + " " + retain + " "
                            + thrown(() -> bulk(sub, retain, other)) + " "
                            + thrown(() -> bulk(subSub, retain, other)) + " " + list);
                }
            }
        }
    }

    static void subclass() {
        for (String shape : SHAPES) {
            for (boolean retain : new boolean[] {false, true}) {
                Watched list = new Watched(letters());
                List<String> target = view(shape, list);
                Iterator<String> before = list.iterator();
                int count = list.count();
                watching = true;
                boolean changed = bulk(target, retain, Set.of("b", "c", "e"));
                watching = false;
                System.out.println(shape + " " + retain + " subclass " + changed + " +" + (list.count() - count)
                        + " " + thrown(before::next) + " " + list + " " + target);
            }
        }
    }

    public static void main(String[] args) {
        arguments();
        own();
        during("throw", (l, i) -> {
            throw new IllegalStateException();
        }, false);
        during("error", (l, i) -> {
            throw new AssertionError();
        }, false);
        during("set", (l, i) -> l.set(i, "S"), true);
        during("set and throw", (l, i) -> {
            l.set(7, "S");
            throw new IllegalStateException();
        }, false);
        equalsThrows();
        changedButNothingGoes();
        stale();
        subclass();
    }
}
