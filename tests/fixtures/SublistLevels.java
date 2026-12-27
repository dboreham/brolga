import java.util.*;
import java.util.function.*;

/**
 * Sublists of an ArrayList four levels deep: each change through each level and what every level
 * then answers, a stale view at each level, every cursor method, changes made from inside a call,
 * streams and spliterators, and what Collections.disjoint answers.
 */
public class SublistLevels {
    static final class Counted extends ArrayList<Integer> {
        Counted() {
            super(List.of(9, 8, 7, 6, 5, 4, 3, 2, 1, 0));
        }

        int changes() {
            return modCount;
        }
    }

    /** The list, four views each inside the one before, and a sibling of the second. */
    static List<List<Integer>> levels(Counted list) {
        var one = list.subList(1, 9);
        var two = one.subList(1, 7);
        var three = two.subList(1, 5);
        var four = three.subList(1, 3);
        return List.of(list, one, two, three, four, one.subList(0, 2));
    }

    static String tried(Supplier<Object> call) {
        try {
            return String.valueOf(call.get());
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName().replaceAll("[a-z]", "");
        }
    }

    static String state(List<List<Integer>> levels) {
        var line = new StringBuilder();
        for (var view : levels) {
            line.append(' ').append(tried(view::toString));
        }
        return line.toString();
    }

    static Map<String, Function<List<Integer>, Object>> changes() {
        var changes = new LinkedHashMap<String, Function<List<Integer>, Object>>();
        changes.put("add", v -> v.add(42));
        changes.put("add at", v -> { v.add(1, 42); return ""; });
        changes.put("addFirst", v -> { v.addFirst(42); return ""; });
        changes.put("addLast", v -> { v.addLast(42); return ""; });
        changes.put("addAll", v -> v.addAll(List.of(41, 42)));
        changes.put("addAll at", v -> v.addAll(1, List.of(41, 42)));
        changes.put("addAll none", v -> v.addAll(List.of()));
        changes.put("addAll self", v -> v.addAll(v));
        changes.put("remove at", v -> v.remove(0));
        changes.put("remove value", v -> v.remove(Integer.valueOf(5)));
        changes.put("removeFirst", List::removeFirst);
        changes.put("removeLast", List::removeLast);
        changes.put("removeAll", v -> v.removeAll(List.of(5, 4)));
        changes.put("removeAll none", v -> v.removeAll(List.of(77)));
        changes.put("retainAll", v -> v.retainAll(List.of(5)));
        changes.put("removeIf", v -> v.removeIf(x -> x % 2 == 0));
        changes.put("removeIf none", v -> v.removeIf(x -> false));
        changes.put("clear", v -> { v.clear(); return ""; });
        changes.put("set", v -> v.set(0, 42));
        changes.put("replaceAll", v -> { v.replaceAll(x -> x + 20); return ""; });
        changes.put("sort", v -> { v.sort(null); return ""; });
        changes.put("reverse", v -> { Collections.reverse(v); return ""; });
        changes.put("reversed add", v -> { v.reversed().add(42); return ""; });
        changes.put("cursor add", v -> { var i = v.listIterator(1); i.add(42); return i.nextIndex(); });
        changes.put("cursor remove", v -> { var i = v.listIterator(); i.next(); i.remove(); return i.nextIndex(); });
        changes.put("cursor set", v -> { var i = v.listIterator(); i.next(); i.set(42); return i.next(); });
        return changes;
    }

    static void throughEachLevel() {
        changes().forEach((name, change) -> {
            for (int level = 0; level < 6; level++) {
                var list = new Counted();
                var levels = levels(list);
                var view = levels.get(level);
                int before = list.changes();
                var result = tried(() -> change.apply(view));
                System.out.println(name + " " + level + ": " + result + " +" + (list.changes() - before) + state(levels));
            }
        });
    }

    static void staleAtEachLevel() {
        var calls = new LinkedHashMap<>(changes());
        calls.put("size", List::size);
        calls.put("isEmpty", List::isEmpty);
        calls.put("get", v -> v.get(0));
        calls.put("getFirst", List::getFirst);
        calls.put("getLast", List::getLast);
        calls.put("contains", v -> v.contains(5));
        calls.put("containsAll", v -> v.containsAll(List.of(5)));
        calls.put("indexOf", v -> v.indexOf(5));
        calls.put("lastIndexOf", v -> v.lastIndexOf(5));
        calls.put("equals", v -> v.equals(List.of()));
        calls.put("hashCode", List::hashCode);
        calls.put("toString", List::toString);
        calls.put("toArray", v -> v.toArray().length);
        calls.put("iterator", v -> v.iterator().hasNext());
        calls.put("forEach", v -> { v.forEach(x -> { }); return ""; });
        calls.put("stream", v -> v.stream().count());
        calls.put("stream made", v -> v.stream() != null);
        calls.put("parallelStream", v -> v.parallelStream() != null);
        calls.put("spliterator", v -> v.spliterator() != null);
        calls.put("reversed", v -> v.reversed() != null);
        calls.put("subList", v -> v.subList(0, 1) != null);
        calls.forEach((name, call) -> {
            for (int level = 1; level < 5; level++) {
                var list = new Counted();
                var view = levels(list).get(level);
                list.add(100);
                var result = tried(() -> call.apply(view));
                System.out.println("stale " + name + " " + level + ": " + result + " " + list);
            }
        });
    }

    static String step(ListIterator<Integer> i, String op) {
        return tried(() -> switch (op) {
            case "hasNext" -> i.hasNext();
            case "next" -> i.next();
            case "hasPrevious" -> i.hasPrevious();
            case "previous" -> i.previous();
            case "nextIndex" -> i.nextIndex();
            case "previousIndex" -> i.previousIndex();
            case "remove" -> { i.remove(); yield "ok"; }
            case "set" -> { i.set(50); yield "ok"; }
            case "add" -> { i.add(51); yield "ok"; }
            default -> {
                var rest = new StringBuilder();
                i.forEachRemaining(x -> rest.append(x));
                yield rest;
            }
        });
    }

    static void cursors() {
        var ops = new String[] {"hasNext", "next", "hasPrevious", "previous", "nextIndex", "previousIndex",
            "remove", "set", "add", "rest"};
        System.out.println("iterator is a ListIterator " + (new Counted().subList(0, 2).iterator() instanceof ListIterator));
        // Every pair of steps on every level, from the start, from the end, and after a change.
        for (int level = 1; level < 5; level++) {
            for (String first : ops) {
                for (String second : ops) {
                    for (String from : new String[] {"start", "end", "stale"}) {
                        var list = new Counted();
                        var levels = levels(list);
                        var view = levels.get(level);
                        var i = view.listIterator(from.equals("end") ? view.size() : 0);
                        var line = "cursor " + level + " " + from + " " + first + " " + second + ": ";
                        if (from.equals("stale")) {
                            step(i, "next");
                            list.add(100);
                        }
                        line += step(i, first) + " " + step(i, second) + " " + i.nextIndex();
                        System.out.println(line + state(levels));
                    }
                }
            }
        }
    }

    static void fromInside() {
        var walks = new LinkedHashMap<String, BiConsumer<List<Integer>, Runnable>>();
        walks.put("forEach", (v, hit) -> v.forEach(x -> hit.run()));
        walks.put("iterator", (v, hit) -> { for (var x : v) hit.run(); });
        walks.put("rest", (v, hit) -> v.listIterator().forEachRemaining(x -> hit.run()));
        walks.put("stream", (v, hit) -> v.stream().forEach(x -> hit.run()));
        walks.put("spliterator", (v, hit) -> v.spliterator().forEachRemaining(x -> hit.run()));
        walks.put("removeIf", (v, hit) -> v.removeIf(x -> { hit.run(); return x == 5; }));
        walks.put("removeIf none", (v, hit) -> v.removeIf(x -> { hit.run(); return false; }));
        walks.put("replaceAll", (v, hit) -> v.replaceAll(x -> { hit.run(); return x; }));
        walks.put("sort", (v, hit) -> v.sort((a, b) -> { hit.run(); return a - b; }));
        walks.forEach((name, walk) -> {
            for (int level = 1; level < 5; level++) {
                for (int through = 0; through < 6; through++) {
                    var list = new Counted();
                    list.ensureCapacity(32);
                    var levels = levels(list);
                    var view = levels.get(level);
                    var target = levels.get(through);
                    boolean[] done = {false};
                    var result = tried(() -> {
                        walk.accept(view, () -> {
                            if (!done[0]) {
                                done[0] = true;
                                target.add(42);
                            }
                        });
                        return "done";
                    });
                    // A sort that fails leaves the order to the sort.
                    var after = name.equals("sort") && !result.equals("done")
                            ? " " + list.size() : state(levels);
                    System.out.println("inside " + name + " " + level + " through " + through + ": " + result + after);
                }
            }
        });
    }

    static void splitters() {
        for (int level = 1; level < 5; level++) {
            var list = new Counted();
            var view = levels(list).get(level);
            var early = view.spliterator();
            var stream = view.stream();
            view.add(42);
            System.out.println("after view add " + level + ": " + early.estimateSize() + " " + tried(stream::toList));
            var late = view.spliterator();
            var other = view.stream();
            list.add(100);
            System.out.println("after list add " + level + ": " + tried(late::estimateSize) + " "
                    + tried(() -> other.spliterator().estimateSize()) + " " + tried(() -> late.tryAdvance(x -> { })));
        }
    }

    static void disjoint() {
        var contents = List.of(List.<Integer>of(), List.of(1), List.of(1, 2), List.of(3, 4), List.of(4, 5, 1),
                List.of(6, 7, 8));
        Function<List<Integer>, Collection<Integer>> set = HashSet::new;
        Function<List<Integer>, Collection<Integer>> other = ArrayList::new;
        for (var first : List.of(set, other)) {
            for (var second : List.of(set, other)) {
                for (var a : contents) {
                    for (var b : contents) {
                        System.out.print("disjoint " + (first == set) + a + " " + (second == set) + b + ": ");
                        System.out.println(Collections.disjoint(first.apply(a), second.apply(b)));
                    }
                }
            }
        }
        var same = List.of(1, 2);
        System.out.println(" " + Collections.disjoint(same, same));
        for (var given : Arrays.asList(null, set, other)) {
            var here = given == null ? null : given.apply(List.of(1));
            System.out.println(" " + tried(() -> Collections.disjoint(here, null)) + " "
                    + tried(() -> Collections.disjoint(null, here)));
        }
    }

    public static void main(String[] args) {
        throughEachLevel();
        staleAtEachLevel();
        cursors();
        fromInside();
        splitters();
        disjoint();
        manyLevels(args.length == 0 ? 100_000 : Integer.parseInt(args[0]));
    }

    /** Each list is the rest of the one before, as a recursive walk over head and tail makes them. */
    static void manyLevels(int length) {
        System.out.println("many levels");
        List<Integer> list = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            list.add(i);
        }
        List<Integer> rest = list;
        long sum = 0;
        while (rest.size() > 3) {
            sum += rest.get(0);
            rest = rest.subList(1, rest.size());
        }
        rest.set(0, -1);
        System.out.println(sum + " " + rest + " " + rest.indexOf(length - 1) + " " + list.get(length - 3));
        List<Integer> view = list;
        for (int i = 0; i < 1_000; i++) {
            view = view.subList(1, view.size());
        }
        view.add(0, -2);
        view.remove(1);
        view.removeIf(x -> x == 1_001);
        System.out.println(view.get(0) + " " + view.get(1) + " " + view.size() + " " + list.size() + " " + list.get(1_000));
    }
}
