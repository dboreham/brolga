import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * LinkedList's removal by equals() when equals() changes the list, the calls between its removal
 * methods, and clone().
 */
public class LinkedListRemovalAndClone {
    static void run(String name, Supplier<Object> body) {
        try {
            System.out.println(name + ": " + body.get());
        } catch (RuntimeException e) {
            System.out.println(name + ": " + e.getClass().getSimpleName());
        }
    }

    /** An element whose equals() runs an action, then gives a fixed answer. */
    static final class Probe {
        private final Runnable action;
        private final boolean answer;
        final List<Object> asked = new ArrayList<>();

        Probe(boolean answer, Runnable action) {
            this.answer = answer;
            this.action = action;
        }

        @Override
        public boolean equals(Object other) {
            asked.add(other);
            action.run();
            return answer;
        }

        @Override
        public int hashCode() {
            return 0;
        }
    }

    static LinkedList<Object> abc() {
        return new LinkedList<>(List.of("a", "b", "c"));
    }

    static void removals(String name, BiFunction<LinkedList<Object>, Object, Boolean> remove) {
        System.out.println(name);

        LinkedList<Object> grown = abc();
        boolean[] once = {true};
        Probe appends = new Probe(false, () -> {
            if (once[0]) {
                once[0] = false;
                grown.addLast("z");
                grown.addFirst("y");
            }
        });
        run("  appends", () -> remove.apply(grown, appends) + " asked " + appends.asked + " " + grown);

        LinkedList<Object> other = abc();
        Probe takesAnother = new Probe(true, () -> {
            if (name.equals("removeLastOccurrence")) {
                other.removeFirst();
            } else {
                other.removeLast();
            }
        });
        run("  takes another", () -> remove.apply(other, takesAnother) + " " + other + " " + other.size());

        LinkedList<Object> cleared = abc();
        Probe clearsAndRefuses = new Probe(false, cleared::clear);
        run("  clears, false", () -> remove.apply(cleared, clearsAndRefuses) + " " + cleared.size()
                + " asked " + clearsAndRefuses.asked);

        // The JVM counts the entry out a second time here and reports a size of -1.
        for (int length = 1; length <= 3; length += 2) {
            LinkedList<Object> gone = length == 1 ? new LinkedList<>(List.of("a")) : abc();
            Probe clearsAndMatches = new Probe(true, gone::clear);
            run("  clears, true, from " + length, () -> remove.apply(gone, clearsAndMatches) + " "
                    + Math.max(gone.size(), 0) + " " + gone.peekFirst() + " " + gone.peekLast());
        }

        LinkedList<Object> view = abc();
        Probe refuses = new Probe(false, () -> { });
        run("  reversed", () -> remove.apply(view.reversed(), refuses) + " asked " + refuses.asked);

        LinkedList<Object> walked = abc();
        Iterator<Object> iterator = walked.iterator();
        run("  present", () -> remove.apply(walked, "b") + " " + remove.apply(walked, null) + " " + walked);
        run("  iterator after", iterator::next);
    }

    static final class Calls extends LinkedList<String> {
        @Override
        public boolean remove(Object o) {
            System.out.println("    remove " + o);
            return super.remove(o);
        }

        @Override
        public boolean removeFirstOccurrence(Object o) {
            System.out.println("    removeFirstOccurrence " + o);
            return super.removeFirstOccurrence(o);
        }

        @Override
        public boolean removeLastOccurrence(Object o) {
            System.out.println("    removeLastOccurrence " + o);
            return super.removeLastOccurrence(o);
        }
    }

    /** A subclass whose add() reports the call and then does what a test asks. */
    static final class Adds extends LinkedList<String> {
        String tag = "first";
        Runnable during = () -> { };
        static boolean report;

        @Override
        public boolean add(String element) {
            boolean result = super.add(element);
            if (report) {
                System.out.println("    add " + element + " to " + this + ", changes " + modCount);
                during.run();
            }
            return result;
        }

        int changes() {
            return modCount;
        }
    }

    static Adds adds() {
        Adds list = new Adds();
        list.add("a");
        list.add("b");
        list.add("c");
        list.tag = "second";
        return list;
    }

    static void clones() {
        Adds plain = adds();
        plain.removeFirst();
        Adds.report = true;
        Adds copy = (Adds) plain.clone();
        Adds.report = false;
        System.out.println("copy " + copy.getClass().getSimpleName() + " " + copy + " " + copy.tag
                + " " + copy.changes() + " original " + plain.changes());
        copy.addFirst("z");
        plain.addLast("y");
        System.out.println("independent " + copy + " " + plain);

        for (String how : new String[] {"removes the first", "clears", "appends once", "removes the last"}) {
            Adds source = adds();
            boolean[] once = {true};
            source.during = () -> {
                if (!once[0]) {
                    return;
                }
                once[0] = false;
                switch (how) {
                    case "removes the first" -> source.removeFirst();
                    case "clears" -> source.clear();
                    case "appends once" -> source.addLast("x");
                    default -> source.removeLast();
                }
            };
            // The copy shares the field, so its add() runs the source's action.
            Adds.report = true;
            Adds taken = (Adds) source.clone();
            Adds.report = false;
            System.out.println("add " + how + ": copy " + taken + " " + taken.size() + " source " + source);
        }

        LinkedList<String> base = new LinkedList<>(List.of("1", "2", "3"));
        LinkedList<String> reversed = base.reversed();
        @SuppressWarnings("unchecked")
        LinkedList<String> again = (LinkedList<String>) reversed.clone();
        System.out.println("reversed clone " + again + " " + again.size());
        again.add("9");
        System.out.println("after add " + again + " " + reversed + " " + base);
    }

    /** A subclass whose add() records the element, adds it, and on one of the calls runs an action. */
    static final class Changes extends LinkedList<String> {
        Runnable during = () -> { };
        boolean cloning;
        int call;
        int runOn;

        @Override
        public boolean add(String element) {
            boolean result = super.add(element);
            // The copy shares these fields, so its calls run the source's action.
            if (cloning && call++ == runOn) {
                during.run();
            }
            return result;
        }
    }

    static void cloneWalks() {
        String[] changes = {"removes the first", "removes the last", "removes the one copied", "removes the next",
            "clears", "appends", "puts one in front", "puts one next", "sets the next", "sorts", "removes all"};
        for (int call = 0; call < 3; call++) {
            for (String change : changes) {
                Changes source = new Changes();
                for (String element : new String[] {"d", "b", "c", "a"}) {
                    source.add(element);
                }
                int at = call;
                source.runOn = call;
                source.during = () -> {
                    switch (change) {
                        case "removes the first" -> source.removeFirst();
                        case "removes the last" -> source.removeLast();
                        case "removes the one copied" -> source.remove(at);
                        case "removes the next" -> source.remove(at + 1);
                        case "clears" -> source.clear();
                        case "appends" -> source.addLast("x");
                        case "puts one in front" -> source.addFirst("h");
                        case "puts one next" -> source.listIterator(at + 1).add("i");
                        case "sets the next" -> source.set(at + 1, "q");
                        case "sorts" -> source.sort(null);
                        default -> source.removeIf(element -> true);
                    }
                };
                source.cloning = true;
                Changes copy = (Changes) source.clone();
                System.out.println("call " + call + " " + change + ": copy " + copy + " " + copy.size()
                        + " source " + source);
            }
        }
    }

    /** A subclass whose add() acts before it adds, or does not add at all. */
    static final class Refusing extends LinkedList<String> {
        Runnable first = () -> { };
        boolean refuse;

        @Override
        public boolean add(String element) {
            Runnable action = first;
            first = () -> { };
            action.run();
            return !refuse && super.add(element);
        }
    }

    /** A subclass whose add() throws whatever it is given, checked or not. */
    static final class Throwing extends LinkedList<String> {
        Throwable thrown;

        @SuppressWarnings("unchecked")
        static <T extends Throwable> void raise(Throwable thrown) throws T {
            throw (T) thrown;
        }

        @Override
        public boolean add(String element) {
            if (thrown != null) {
                Throwing.<RuntimeException>raise(thrown);
            }
            return super.add(element);
        }
    }

    static void cloneFailuresAndViews() {
        Refusing early = new Refusing();
        early.add("1");
        early.add("2");
        early.add("3");
        early.first = early::clear;
        System.out.println("clears before adding: " + early.clone() + " " + early);
        early.add("1");
        early.add("2");
        early.refuse = true;
        Object nothing = early.clone();
        System.out.println("refuses: " + nothing + " " + early);

        for (Throwable thrown : new Throwable[] {new CloneNotSupportedException("c"), new IllegalStateException("i"),
                new Error("e"), new Exception("checked")}) {
            Throwing list = new Throwing();
            list.add("1");
            list.thrown = thrown;
            try {
                list.clone();
                System.out.println("no throw");
            } catch (Throwable caught) {
                System.out.println("clone threw " + caught + " " + (caught == thrown));
            }
        }

        Appends base = new Appends();
        base.add("1");
        base.add("2");
        LinkedList<String> view = base.reversed();
        System.out.println("  cloning a subclass's view");
        @SuppressWarnings("unchecked")
        LinkedList<String> again = (LinkedList<String>) view.clone();
        System.out.println("  cloned");
        System.out.println(again + " " + (again == view) + " " + (again.getClass() == view.getClass()));
        System.out.println("  cloning an empty subclass");
        Object empty = new Appends().clone();
        System.out.println("  cloned " + empty.getClass().getSimpleName());

        LinkedList<String> plain = new LinkedList<>(Arrays.asList("a", null, "c"));
        @SuppressWarnings("unchecked")
        LinkedList<String> copy = (LinkedList<String>) plain.clone();
        Iterator<String> walking = plain.iterator();
        copy.removeFirst();
        copy.addLast("d");
        copy.set(0, "z");
        System.out.println("plain " + plain + " " + plain.size() + " copy " + copy + " " + copy.size() + " "
                + copy.getFirst() + " " + copy.getLast() + " " + copy.reversed() + " " + walking.next());
    }

    /** A subclass that reports each call of a method that adding an element could make. */
    static final class Appends extends LinkedList<String> {
        @Override
        public boolean add(String element) {
            System.out.println("    add " + element);
            return super.add(element);
        }

        @Override
        public void addLast(String element) {
            System.out.println("    addLast " + element);
            super.addLast(element);
        }

        @Override
        public void add(int index, String element) {
            System.out.println("    add at " + index);
            super.add(index, element);
        }

        @Override
        public ListIterator<String> listIterator(int index) {
            System.out.println("    listIterator " + index);
            return super.listIterator(index);
        }

        @Override
        public int size() {
            System.out.println("    size");
            return super.size();
        }

        int changes() {
            return modCount;
        }
    }

    static void appends() {
        Appends list = new Appends();
        run("add", () -> list.add("a"));
        run("add null", () -> list.add(null));
        run("addLast", () -> {
            list.addLast("b");
            return list.changes();
        });
        Iterator<String> iterator = list.iterator();
        run("add after an iterator", () -> list.add("c"));
        run("iterator", iterator::next);
        System.out.println(list.getFirst() + " " + list.getLast() + " " + list.peekLast());
    }

    public static void main(String[] args) {
        appends();
        removals("remove", (list, o) -> list.remove(o));
        removals("removeFirstOccurrence", (list, o) -> list.removeFirstOccurrence(o));
        removals("removeLastOccurrence", (list, o) -> list.removeLastOccurrence(o));

        Calls calls = new Calls();
        calls.add("a");
        calls.add("b");
        calls.add("c");
        run("  remove", () -> calls.remove("a"));
        run("  first", () -> calls.removeFirstOccurrence("b"));
        run("  last", () -> calls.removeLastOccurrence("c"));

        clones();
        cloneWalks();
        cloneFailuresAndViews();
    }
}
