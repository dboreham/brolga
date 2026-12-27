import java.util.*;

// Every collection the library itself makes and hands to a method the program can override: what a
// reversed view and the checked wrappers pass to addAll, asked everything such a method may ask.

public class HandedOverCollections {
    static void look(String site, Collection<?> c) {
        System.out.println(site + " size " + c.size() + " empty " + c.isEmpty() + " contains " + c.contains("a") + " " + c.contains("q")
                + " list " + (c instanceof List) + " set " + (c instanceof Set) + " random " + (c instanceof RandomAccess));
        Object[] first = c.toArray();
        Object[] second = c.toArray();
        System.out.println("  toArray " + Arrays.toString(first) + " same " + (first == second) + " " + first.getClass().getSimpleName());
        Arrays.fill(first, "X");
        Arrays.fill(second, "Y");
        System.out.println("  after writing both: " + c + " " + Arrays.toString(c.toArray()) + " " + Arrays.toString(first));
        String[] typed = c.toArray(new String[0]);
        Object[] roomy = new Object[c.size() + 2];
        Arrays.fill(roomy, "-");
        Object[] filled = c.toArray(roomy);
        String[] made = c.toArray(String[]::new);
        Arrays.fill(typed, "Z");
        Arrays.fill(made, "Z");
        System.out.println("  typed " + (filled == roomy) + " " + Arrays.toString(filled) + " " + made.length);
        if (filled.length > 0) filled[0] = "W";
        var walked = new ArrayList<Object>();
        for (var it = c.iterator(); it.hasNext();) walked.add(it.next());
        c.forEach(walked::add);
        var split = c.spliterator();
        System.out.println("  split sized " + split.hasCharacteristics(Spliterator.SIZED) + " ordered " + split.hasCharacteristics(Spliterator.ORDERED) + " " + split.estimateSize());
        split.forEachRemaining(walked::add);
        c.stream().forEach(walked::add);
        System.out.println("  walked " + walked);
        try {
            var it = c.iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
            System.out.println("  removed " + c);
        } catch (UnsupportedOperationException e) {
            System.out.println("  remove refused");
        }
        if (c instanceof List<?>) {
            var list = (List<Object>) c;
            try {
                var was = list.set(0, "S");
                System.out.println("  set " + was + " " + list + " " + Arrays.toString(list.toArray()) + " " + list.indexOf("S") + " " + list.subList(0, 1));
                list.set(0, was);
            } catch (UnsupportedOperationException | IndexOutOfBoundsException e) {
                System.out.println("  set " + e.getClass().getSimpleName());
            }
        }
        try {
            ((Collection<Object>) c).add("new");
            System.out.println("  added " + c);
        } catch (UnsupportedOperationException e) {
            System.out.println("  add refused");
        }
    }

    static class Arr extends ArrayList<String> {
        @Override public boolean addAll(Collection<? extends String> c) {
            look("list addAll", c);
            return super.addAll(c);
        }
        @Override public boolean addAll(int at, Collection<? extends String> c) {
            look("list addAll(" + at + ")", c);
            return super.addAll(at, c);
        }
    }

    static class Linked extends LinkedList<String> {
        @Override public boolean addAll(Collection<? extends String> c) {
            look("linked addAll", c);
            return super.addAll(c);
        }
        @Override public boolean addAll(int at, Collection<? extends String> c) {
            look("linked addAll(" + at + ")", c);
            return super.addAll(at, c);
        }
    }

    // Changes what toArray() gave before passing the collection on.
    static class Marks extends ArrayList<String> {
        @Override public boolean addAll(int at, Collection<? extends String> c) {
            var held = c.toArray();
            if (held.length > 0) held[0] = "marked";
            var changed = super.addAll(at, c);
            System.out.println("  held " + Arrays.toString(held));
            return changed;
        }
    }

    public static void main(String[] args) {
        for (List<String> base : List.<List<String>>of(new Arr(), new Linked())) {
            base.add("m");
            base.add("n");
            var r = base.reversed();
            r.addAll(List.of("a", "b"));
            System.out.println(base);
            r.addAll(1, List.of("c", "d"));
            System.out.println(base);
            r.addAll(List.of());
            r.addAll(0, Set.of("e"));
            System.out.println(base);
        }
        var marks = new Marks();
        marks.add("m");
        marks.reversed().addAll(List.of("a", "b"));
        System.out.println(marks);
        marks.reversed().addAll(1, List.of("c", "d"));
        System.out.println(marks);

        var strings = new Arr();
        var checked = Collections.checkedCollection(strings, String.class);
        checked.addAll(List.of("a", "b"));
        System.out.println(strings);
        var checkedList = Collections.checkedList(strings, String.class);
        checkedList.addAll(List.of("c"));
        checkedList.addAll(1, List.of("d", "a"));
        System.out.println(strings);
        var linked = new Linked();
        var queue = Collections.checkedQueue(linked, String.class);
        queue.addAll(List.of("q", "r"));
        System.out.println(linked);
    }
}
