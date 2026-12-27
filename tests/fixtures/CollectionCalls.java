import java.util.*;
import java.util.function.*;
/**
 * What Collections, ArrayDeque's constructor, a reversed view's toArray and AbstractList's cursors
 * call: the sizes at which an algorithm changes.
 */
public class CollectionCalls {
    static boolean on; static StringBuilder log = new StringBuilder();
    static void c(String s) { if (on) log.append(s).append(' '); }
    static class S extends AbstractSequentialList<Integer> {
        final LinkedList<Integer> d = new LinkedList<>();
        S(int n) { for (int i = 0; i < n; i++) d.add(i); }
        public int size() { c("size"); return d.size(); }
        public ListIterator<Integer> listIterator(int i) { c("li"); var it = d.listIterator(i); return new ListIterator<Integer>() {
            public boolean hasNext() { return it.hasNext(); } public Integer next() { c("n"); return it.next(); } public boolean hasPrevious() { return it.hasPrevious(); }
            public Integer previous() { c("p"); return it.previous(); } public int nextIndex() { return it.nextIndex(); } public int previousIndex() { return it.previousIndex(); }
            public void remove() { it.remove(); } public void set(Integer e) { c("iset"); it.set(e); } public void add(Integer e) { it.add(e); } }; }
        public Integer get(int i) { c("get"); return d.get(i); }
        public Integer set(int i, Integer e) { c("set"); return d.set(i, e); }
        public Object[] toArray() { c("toArray"); return d.toArray(); }
    }
    static class L extends ArrayList<Integer> {
        L(int n) { for (int i = 0; i < n; i++) super.add(i); }
        public int size() { c("Lsize"); return super.size(); } public boolean isEmpty() { c("LisEmpty"); return super.isEmpty(); }
        public boolean contains(Object o) { c("Lcontains"); return super.contains(o); } public Iterator<Integer> iterator() { c("Literator"); return super.iterator(); }
    }
    static class D extends ArrayDeque<Integer> {
        D(Collection<Integer> x) { super(x); }
        public void addLast(Integer e) { c("addLast"); super.addLast(e); } public boolean add(Integer e) { c("add"); return super.add(e); } public void addFirst(Integer e) { c("addFirst"); super.addFirst(e); }
    }
    static class T extends AbstractList<Integer> {
        public int size() { c("size"); return 3; } public Integer get(int i) { c("get"); return i; }
        public <E> E[] toArray(E[] a) { c("toArray(t" + a.length + ")"); return super.toArray(a); }
        public <E> E[] toArray(java.util.function.IntFunction<E[]> g) { c("toArray(gen)"); return super.toArray(g); }
    }
    static void p(String name, Runnable r) { log.setLength(0); on = true; String x = ""; try { r.run(); } catch (RuntimeException e) { x = e.getClass().getSimpleName(); } on = false;
        var s = log.toString(); System.out.println(name + ": " + (s.length() > 90 ? s.substring(0, 90) : s) + x); }
    // Message and cause of what next() and previous() throw past either end.
    static String thrown(Runnable r) {
        try { r.run(); return "no exception"; }
        catch (RuntimeException e) {
            var c = e.getCause();
            return e.getClass().getSimpleName() + " " + e.getMessage() + " | " + (c == null ? "no cause" : c.getClass().getSimpleName() + " " + c.getMessage());
        }
    }
    static class Bare extends AbstractList<String> {
        final ArrayList<String> d = new ArrayList<>(List.of("a", "b", "c"));
        public String get(int i) { return d.get(i); }
        public int size() { return d.size(); }
    }
    static class Own extends AbstractList<String> {
        public String get(int i) { if (i >= 2) throw new IndexOutOfBoundsException("own " + i); return "x"; }
        public int size() { return 3; }
    }
    static List<String> abc(List<String> l) { Collections.addAll(l, "a", "b", "c"); return l; }
    static void cursorEnds() {
        Map<String, Supplier<List<String>>> lists = new LinkedHashMap<>();
        lists.put("ArrayList", () -> abc(new ArrayList<>()));
        lists.put("sub", () -> abc(new ArrayList<>()).subList(1, 3));
        lists.put("sub sub", () -> abc(new ArrayList<>()).subList(0, 3).subList(1, 3));
        lists.put("empty", () -> new ArrayList<>());
        lists.put("empty sub", () -> abc(new ArrayList<>()).subList(1, 1));
        lists.put("reversed", () -> abc(new ArrayList<>()).reversed());
        lists.put("reversed sub", () -> abc(new ArrayList<>()).reversed().subList(1, 3));
        lists.put("sub reversed", () -> abc(new ArrayList<>()).subList(1, 3).reversed());
        lists.put("LinkedList", () -> abc(new LinkedList<>()));
        lists.put("LinkedList sub", () -> abc(new LinkedList<>()).subList(1, 3));
        lists.put("LinkedList reversed", () -> abc(new LinkedList<>()).reversed());
        lists.put("Vector", () -> abc(new Vector<>()));
        lists.put("Vector sub", () -> abc(new Vector<>()).subList(1, 3));
        lists.put("Vector reversed", () -> abc(new Vector<>()).reversed());
        lists.put("Stack", () -> abc(new Stack<>()));
        lists.put("Stack sub", () -> abc(new Stack<>()).subList(1, 3));
        lists.put("asList", () -> Arrays.asList("a", "b", "c"));
        lists.put("asList sub", () -> Arrays.asList("a", "b", "c").subList(1, 3));
        lists.put("asList reversed", () -> Arrays.asList("a", "b", "c").reversed());
        lists.put("AbstractList", () -> new Bare());
        lists.put("AbstractList sub", () -> new Bare().subList(1, 3));
        lists.put("AbstractList reversed", () -> new Bare().reversed());
        lists.put("own get throws", () -> new Own());
        lists.put("own get throws sub", () -> new Own().subList(1, 3));
        lists.put("List.of", () -> List.of("a", "b", "c"));
        lists.put("List.of sub", () -> List.of("a", "b", "c").subList(1, 3));
        lists.put("List.of reversed", () -> List.of("a", "b", "c").reversed());
        lists.put("unmodifiable", () -> Collections.unmodifiableList(abc(new ArrayList<>())));
        lists.put("synchronized", () -> Collections.synchronizedList(abc(new ArrayList<>())));
        lists.put("emptyList", () -> Collections.emptyList());
        lists.put("singletonList", () -> Collections.singletonList("a"));
        lists.put("nCopies", () -> Collections.nCopies(2, "a"));
        lists.forEach((name, make) -> {
            var it = make.get().iterator();
            show(name, "iterator", () -> { for (int i = 0; i < 10; i++) it.next(); });
            show(name, "iterator then rest", () -> it.forEachRemaining(x -> System.out.print(x)));
            show(name, "listIterator next", () -> { var l = make.get().listIterator(); for (int i = 0; i < 10; i++) l.next(); });
            show(name, "listIterator previous", () -> make.get().listIterator().previous());
            var li = make.get().listIterator(make.get().size());
            show(name, "listIterator(end) next", () -> li.next());
            show(name, "listIterator(end) rest", () -> li.forEachRemaining(x -> System.out.print(x)));
            show(name, "listIterator(end) back", () -> { for (int i = 0; i < 10; i++) li.previous(); });
            show(name, "rest after back", () -> li.forEachRemaining(x -> System.out.print(x)));
            show(name, "listIterator(0) previous", () -> make.get().listIterator(0).previous());
        });
    }
    static void show(String name, String op, Runnable r) {
        var s = thrown(r);
        System.out.println(name + " " + op + ": " + s);
    }
    public static void main(String[] args) {
        for (int n : new int[] {0, 1, 4, 5, 9, 10, 17, 18, 24, 25, 26}) {
            var r = new Random(1);
            p("shuffle " + n, () -> Collections.shuffle(new S(n), r));
            p("fill " + n, () -> Collections.fill(new S(n), 1));
        }
        for (int n : new int[] {0, 4, 99, 100}) p("rotate " + n, () -> Collections.rotate(new S(n), 1));
        p("rotate0 4", () -> Collections.rotate(new S(4), 0));
        p("deque(c)", () -> new D(List.of(1, 2)));
        p("rev.toArray(gen)", () -> System.out.print(Arrays.toString(new T().reversed().toArray(k -> { System.out.print("gen" + k + " "); return new Integer[5]; }))));
        p("Set.copyOf empty", () -> Set.copyOf(new L(0)));
        p("unmod.toString", () -> Collections.unmodifiableList(new ArrayList<>(List.of(1)) { public String toString() { c("toString"); return super.toString(); } }).toString());
        p("listIterator past the end", () -> {
            var l = new AbstractList<Integer>() { public int size() { c("size"); return 3; } public Integer get(int i) { return i; } };
            l.listIterator(9);
        });
        // After a cursor's add throws, the cursor stands and remembers where it did.
        for (var k : new String[] {"next", "prev", "rm"}) p("cursor throwing add, then " + k, () -> {
            var l = new AbstractList<Integer>() { public int size() { return 3; } public Integer get(int i) { return i; } public void add(int i, Integer e) { throw new IllegalStateException(); }
                public Integer remove(int i) { c("remove" + i); return i; } };
            var i = l.listIterator(); i.next(); try { i.add(5); } catch (RuntimeException e) {}
            switch (k) { case "next" -> c("" + i.next()); case "prev" -> c("" + i.previous()); default -> i.remove(); }
            c("" + i.nextIndex()); });
        cursorEnds();
    }
}
