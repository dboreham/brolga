import java.util.*;
import java.util.function.Consumer;

/**
 * ArrayList and Vector when the callback of a bulk edit changes the list, whether their edits call
 * an overridden ensureCapacity, and when an explicit resize counts as a change.
 */
public class ListCapacityAndReplace {
    static final class Array extends ArrayList<String> {
        @Override
        public void ensureCapacity(int n) {
            System.out.println("    ensureCapacity " + n);
            super.ensureCapacity(n);
        }
    }

    static final class Vec extends Vector<String> {
        @Override
        public synchronized void ensureCapacity(int n) {
            System.out.println("    ensureCapacity " + n);
            super.ensureCapacity(n);
        }
    }

    static final class Hidden extends ArrayList<String> {
        /** Runs {@code change} and writes the old modCount back, so that no check sees it. */
        void quietly(Runnable change) {
            int before = modCount;
            change.run();
            modCount = before;
        }
    }

    static void hidden(String name, java.util.function.Consumer<Hidden> change) {
        Hidden list = new Hidden();
        list.ensureCapacity(3);
        list.addAll(List.of("a", "b", "c"));
        attempt(name, () -> list.forEach(x -> {
            System.out.println("  saw " + x);
            if (x.equals("a")) {
                list.quietly(() -> change.accept(list));
            }
        }), list);
    }

    static void attempt(String name, Runnable body, List<String> list) {
        String outcome = "ok";
        try {
            body.run();
        } catch (RuntimeException e) {
            outcome = e.getClass().getSimpleName();
        }
        int shown = Math.min(list.size(), 6);
        System.out.println(name + ": " + outcome + " " + list.size() + " " + list.subList(0, shown));
    }

    static void growth(List<String> list) {
        attempt("add", () -> list.add("a"), list);
        attempt("add at", () -> list.add(0, "b"), list);
        attempt("addAll nothing", () -> System.out.println("  " + list.addAll(List.of())), list);
        attempt("addAll nothing at", () -> System.out.println("  " + list.addAll(1, List.of())), list);
        attempt("addAll", () -> System.out.println("  " + list.addAll(List.of("c", "d"))), list);
        attempt("addAll at", () -> System.out.println("  " + list.addAll(1, List.of("e"))), list);
        attempt("many", () -> {
            for (int i = 0; i < 30; i++) {
                list.add("x");
            }
            list.addAll(2, Collections.nCopies(60, "y"));
        }, list);
    }

    static List<String> fresh(boolean vector) {
        List<String> list = vector ? new Vector<>() : new ArrayList<>();
        list.addAll(List.of("d", "b", "c", "a"));
        return list;
    }

    static void trim(List<String> list) {
        if (list instanceof ArrayList<String> array) {
            array.trimToSize();
        } else {
            ((Vector<String>) list).trimToSize();
        }
    }

    static void change(List<String> list, String how, int at) {
        switch (how) {
            case "clear" -> list.clear();
            case "clear and trim" -> {
                list.clear();
                trim(list);
            }
            case "shrink and trim" -> {
                list.remove(list.size() - 1);
                list.remove(list.size() - 1);
                trim(list);
            }
            case "trim" -> trim(list);
            case "grow" -> {
                for (int i = 0; i < 40; i++) {
                    list.add("z");
                }
            }
            case "add one" -> list.add("z");
            case "remove last" -> list.remove(list.size() - 1);
            case "set current" -> list.set(at, "current");
            case "set next" -> list.set((at + 1) % list.size(), "next");
            default -> throw new IllegalStateException(how);
        }
    }

    static void changes(boolean vector) {
        String[] hows = {"clear", "clear and trim", "shrink and trim", "trim", "grow", "add one", "remove last",
            "set current", "set next"};
        for (String how : hows) {
            for (int when = 0; when < 4; when++) {
                for (String edit : new String[] {"replaceAll", "forEach", "removeIf"}) {
                    // Only replaceAll is under test with the changes that leave the size in place or add one.
                    if (!edit.equals("replaceAll") && (how.startsWith("set") || how.endsWith("one")
                            || how.equals("remove last"))) {
                        continue;
                    }
                    List<String> list = fresh(vector);
                    StringBuilder given = new StringBuilder();
                    int[] calls = {0};
                    int step = when;
                    Runnable body = () -> {
                        java.util.function.Function<String, String> see = x -> {
                            given.append(x).append(' ');
                            int at = calls[0]++;
                            if (at == step) {
                                change(list, how, at);
                            }
                            return x + "!";
                        };
                        switch (edit) {
                            case "replaceAll" -> list.replaceAll(see::apply);
                            case "forEach" -> list.forEach(see::apply);
                            default -> list.removeIf(x -> see.apply(x).startsWith("b"));
                        }
                    };
                    attempt(how + " at " + when + " " + edit, body, list);
                    System.out.println("  given " + given);
                }
            }
        }
    }

    static final class Counted extends ArrayList<String> {
        Counted() {
        }

        Counted(int capacity) {
            super(capacity);
        }

        int changes() {
            return modCount;
        }
    }

    static final class CountedVector extends Vector<String> {
        CountedVector() {
        }

        CountedVector(int capacity) {
            super(capacity);
        }

        int changes() {
            return modCount;
        }
    }

    static String next(Iterator<String> iterator) {
        try {
            return iterator.next();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    // An ensureCapacity that has to grow the array is a change. One that does not is none.
    static void explicitResizes() {
        for (int minimum : new int[] {-1, 0, 1, 2, 5, 10, 11}) {
            Counted one = new Counted(1);
            one.add("a");
            Counted none = new Counted(0);
            Counted defaulted = new Counted();
            Counted full = new Counted();
            full.add("a");
            StringBuilder line = new StringBuilder("ensureCapacity " + minimum + ":");
            for (Counted list : new Counted[] {one, none, defaulted, full}) {
                Iterator<String> iterator = list.iterator();
                list.ensureCapacity(minimum);
                line.append(' ').append(next(iterator));
            }
            System.out.println(line);
        }
        Counted list = new Counted(1);
        list.add("a");
        attempt("replaceAll growing", () -> list.replaceAll(x -> {
            list.ensureCapacity(2);
            return "replaced";
        }), list);
    }

    // How replaceAll counts, and what stands in a Vector's freed slot after a callback cleared it.
    static void replaceCounts() {
        Counted list = new Counted();
        CountedVector vector = new CountedVector();
        for (List<String> each : List.of(list, vector)) {
            int before = each == list ? list.changes() : vector.changes();
            each.replaceAll(x -> x);
            each.add("a");
            each.add("b");
            each.replaceAll(x -> x + "!");
            attempt("failing replaceAll", () -> each.replaceAll(x -> {
                if (x.startsWith("b")) {
                    throw new IllegalStateException();
                }
                return x + "?";
            }), each);
            attempt("adding replaceAll", () -> each.replaceAll(x -> {
                each.add("c");
                return x;
            }), each);
            attempt("null operator", () -> each.replaceAll(null), each);
            System.out.println("changes " + ((each == list ? list.changes() : vector.changes()) - before));
        }
        attempt("clearing replaceAll", () -> vector.replaceAll(x -> {
            vector.clear();
            return "late";
        }), vector);
        vector.setSize(3);
        System.out.println(vector);
    }

    // A Vector that reports the calls setSize() could make on it.
    static final class Sized extends Vector<String> {
        @Override
        public void ensureCapacity(int minimum) {
            System.out.println("  ensureCapacity " + minimum);
            super.ensureCapacity(minimum);
        }

        int changes() {
            return modCount;
        }
    }

    // setSize() is one change whatever the length, also the present one and a rejected one.
    static void setSizeChanges() {
        Sized vector = new Sized();
        for (int length : new int[] {0, 1, 1, 3, 3, 2, 30, 0, 0, -1}) {
            int before = vector.changes();
            String outcome = "";
            try {
                vector.setSize(length);
            } catch (ArrayIndexOutOfBoundsException e) {
                outcome = " rejected";
            }
            System.out.println("setSize " + length + ": " + (vector.changes() - before) + " size " + vector.size()
                    + " capacity " + vector.capacity() + outcome);
        }
        vector.add("a");
        attempt("replaceAll keeping the size", () -> vector.replaceAll(x -> {
            vector.setSize(vector.size());
            return "replaced";
        }), vector);
        Iterator<String> iterator = vector.iterator();
        vector.setSize(vector.size());
        System.out.println("iterator after setSize: " + next(iterator));
    }

    // What a negative size or index throws, and what has changed when it has.
    static void negativeArguments() {
        for (int capacity : new int[] {0, 2, 10}) {
            List<Consumer<CountedVector>> calls = List.of(
                    v -> v.setSize(-3), v -> v.setSize(Integer.MIN_VALUE), v -> v.insertElementAt("x", -1),
                    v -> v.add(-2, "x"), v -> v.addAll(-1, List.of("x")));
            for (Consumer<CountedVector> call : calls) {
                CountedVector vector = new CountedVector(capacity);
                if (capacity > 0) {
                    vector.add("a");
                    vector.add("b");
                }
                int before = vector.changes();
                Iterator<String> iterator = vector.iterator();
                String thrown = "nothing";
                try {
                    call.accept(vector);
                } catch (ArrayIndexOutOfBoundsException e) {
                    thrown = e.getMessage();
                }
                System.out.println("capacity " + capacity + ": " + thrown + ", changes " + (vector.changes() - before)
                        + ", " + vector + " capacity " + vector.capacity() + " next " + next(iterator));
            }
        }
    }

    public static void main(String[] args) {
        hidden("hidden add", l -> l.add("d"));
        hidden("hidden remove", l -> l.remove(2));
        hidden("hidden clear", l -> l.clear());
        hidden("hidden grow then set", l -> {
            l.ensureCapacity(100);
            l.set(2, "z");
        });
        negativeArguments();
        setSizeChanges();
        explicitResizes();
        replaceCounts();
        growth(new Array());
        growth(new Vec());
        changes(false);
        changes(true);
    }
}
