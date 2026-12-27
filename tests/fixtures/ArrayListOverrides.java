import java.util.*;
import java.util.function.*;
import java.util.stream.*;
// What a subclass of ArrayList sees called. Every public method logs its name, and each List,
// sequenced and cursor operation runs on the list, its sublists, its reversed views and views of
// those. Then overrides that do less or more than asked, and overrides that throw.
public class ArrayListOverrides {
    static final StringBuilder log = new StringBuilder();
    static boolean on;
    static void c(String s) { if (on) log.append(' ').append(s); }
    static class A extends ArrayList<String> {
        A(List<String> start) { super(start); }
        public String get(int i) { c("get " + i); return super.get(i); }
        public String set(int i, String e) { c("set " + i); return super.set(i, e); }
        public boolean add(String e) { c("add"); return super.add(e); }
        public void add(int i, String e) { c("add@" + i); super.add(i, e); }
        public String remove(int i) { c("remove@" + i); return super.remove(i); }
        public boolean remove(Object o) { c("remove(o)"); return super.remove(o); }
        public int size() { c("size"); return super.size(); }
        public boolean isEmpty() { c("isEmpty"); return super.isEmpty(); }
        public int indexOf(Object o) { c("indexOf"); return super.indexOf(o); }
        public int lastIndexOf(Object o) { c("lastIndexOf"); return super.lastIndexOf(o); }
        public boolean contains(Object o) { c("contains"); return super.contains(o); }
        public boolean containsAll(Collection<?> o) { c("containsAll"); return super.containsAll(o); }
        public void clear() { c("clear"); super.clear(); }
        public boolean addAll(Collection<? extends String> x) { c("addAll"); return super.addAll(x); }
        public boolean addAll(int i, Collection<? extends String> x) { c("addAll@" + i); return super.addAll(i, x); }
        protected void removeRange(int a, int b) { c("removeRange " + a + " " + b); super.removeRange(a, b); }
        public boolean removeAll(Collection<?> x) { c("removeAll"); return super.removeAll(x); }
        public boolean retainAll(Collection<?> x) { c("retainAll"); return super.retainAll(x); }
        public boolean removeIf(Predicate<? super String> p) { c("removeIf"); return super.removeIf(p); }
        public void replaceAll(UnaryOperator<String> f) { c("replaceAll"); super.replaceAll(f); }
        public void sort(Comparator<? super String> f) { c("sort"); super.sort(f); }
        public void forEach(Consumer<? super String> f) { c("forEach"); super.forEach(f); }
        public Iterator<String> iterator() { c("iterator"); return super.iterator(); }
        public ListIterator<String> listIterator() { c("listIterator"); return super.listIterator(); }
        public ListIterator<String> listIterator(int i) { c("listIterator@" + i); return super.listIterator(i); }
        public List<String> subList(int a, int b) { c("subList " + a + " " + b); return super.subList(a, b); }
        public Object[] toArray() { c("toArray"); return super.toArray(); }
        public <T> T[] toArray(T[] t) { c("toArray(t)"); return super.toArray(t); }
        public Spliterator<String> spliterator() { c("spliterator"); return super.spliterator(); }
        public Stream<String> stream() { c("stream"); return super.stream(); }
        public void ensureCapacity(int n) { c("ensureCapacity"); super.ensureCapacity(n); }
        public void trimToSize() { c("trimToSize"); super.trimToSize(); }
        public String getFirst() { c("getFirst"); return super.getFirst(); }
        public String getLast() { c("getLast"); return super.getLast(); }
        public String removeFirst() { c("removeFirst"); return super.removeFirst(); }
        public String removeLast() { c("removeLast"); return super.removeLast(); }
        public void addFirst(String e) { c("addFirst"); super.addFirst(e); }
        public void addLast(String e) { c("addLast"); super.addLast(e); }
        public boolean equals(Object o) { c("equals"); return super.equals(o); }
        public int hashCode() { c("hashCode"); return super.hashCode(); }
        public String toString() { c("toString"); return super.toString(); }
    }
    record Op(String name, Function<List<String>, Object> run) {}
    static final List<Op> ops = new ArrayList<>();
    static void op(String name, Function<List<String>, Object> f) { ops.add(new Op(name, f)); }
    static void act(String name, Consumer<List<String>> f) { op(name, l -> { f.accept(l); return ""; }); }
    static <T> String walk(Iterator<T> i) { var b = new StringBuilder(); while (i.hasNext()) b.append(i.next()); return b.toString(); }
    static void ops() {
        op("size", List::size); op("isEmpty", List::isEmpty);
        op("get", l -> l.get(0)); op("get bad", l -> l.get(9)); op("get neg", l -> l.get(-1));
        op("set", l -> l.set(0, "x")); op("set bad", l -> l.set(9, "x"));
        op("add", l -> l.add("x")); act("add@0", l -> l.add(0, "x")); act("add@1", l -> l.add(1, "x")); act("add@end", l -> l.add(l.size(), "x")); act("add bad", l -> l.add(9, "x"));
        act("addFirst", l -> l.addFirst("x")); act("addLast", l -> l.addLast("x"));
        op("getFirst", List::getFirst); op("getLast", List::getLast);
        op("removeFirst", List::removeFirst); op("removeLast", List::removeLast);
        op("remove@0", l -> l.remove(0)); op("remove@1", l -> l.remove(1)); op("remove bad", l -> l.remove(9));
        op("remove b", l -> l.remove("b")); op("remove none", l -> l.remove("q")); op("remove null", l -> l.remove(null));
        op("contains", l -> l.contains("b")); op("contains none", l -> l.contains("q"));
        op("indexOf", l -> l.indexOf("b")); op("lastIndexOf", l -> l.lastIndexOf("b")); op("indexOf null", l -> l.indexOf(null));
        op("containsAll", l -> l.containsAll(List.of("a", "b"))); op("containsAll none", l -> l.containsAll(List.of("q"))); op("containsAll empty", l -> l.containsAll(List.of()));
        op("containsAll self", l -> l.containsAll(l));
        op("addAll", l -> l.addAll(List.of("x", "y"))); op("addAll empty", l -> l.addAll(List.of())); op("addAll self", l -> l.addAll(l));
        op("addAll@1", l -> l.addAll(1, List.of("x", "y"))); op("addAll@1 empty", l -> l.addAll(1, List.of())); op("addAll@bad", l -> l.addAll(9, List.of("x"))); op("addAll@0 self", l -> l.addAll(0, l));
        op("removeAll", l -> l.removeAll(List.of("b"))); op("removeAll none", l -> l.removeAll(List.of("q"))); op("removeAll self", l -> l.removeAll(l));
        op("retainAll", l -> l.retainAll(List.of("b"))); op("retainAll none", l -> l.retainAll(List.of("q"))); op("retainAll self", l -> l.retainAll(l));
        op("removeIf", l -> l.removeIf("b"::equals)); op("removeIf none", l -> l.removeIf("q"::equals));
        act("replaceAll", l -> l.replaceAll(s -> s + s));
        act("sort", l -> l.sort(null)); act("sort reverse", l -> l.sort(Comparator.reverseOrder()));
        act("clear", List::clear);
        op("toArray", l -> Arrays.toString(l.toArray())); op("toArray(t)", l -> Arrays.toString(l.toArray(new String[0]))); op("toArray(gen)", l -> Arrays.toString(l.toArray(String[]::new)));
        op("toString", Object::toString); op("hashCode", Object::hashCode);
        op("equals same", l -> l.equals(l)); op("equals list", l -> l.equals(List.of("a", "b", "c", "b"))); op("equals array", l -> l.equals(new ArrayList<>(List.of("a", "b", "c", "b")))); op("equals linked", l -> l.equals(new LinkedList<>(List.of("b", "c"))));
        op("equals set", l -> l.equals(Set.of())); op("equals null", l -> l.equals(null));
        op("for", l -> { var b = new StringBuilder(); for (var s : l) b.append(s); return b; });
        op("iterator", l -> { l.iterator(); return ""; });
        op("iterator.hasNext", l -> l.iterator().hasNext()); op("iterator.next", l -> l.iterator().next());
        act("iterator.remove", l -> { var i = l.iterator(); i.next(); i.remove(); });
        act("iterator.remove early", l -> l.iterator().remove());
        act("iterator.remove twice", l -> { var i = l.iterator(); i.next(); i.remove(); i.remove(); });
        act("iterator.remove all", l -> { var i = l.iterator(); while (i.hasNext()) { i.next(); i.remove(); } });
        op("iterator.past", l -> { var i = l.iterator(); while (i.hasNext()) i.next(); return i.next(); });
        op("iterator.forEachRemaining", l -> { var b = new StringBuilder(); l.iterator().forEachRemaining(b::append); return b; });
        op("listIterator", l -> walk(l.listIterator())); op("listIterator@2", l -> walk(l.listIterator(2))); op("listIterator bad", l -> l.listIterator(9));
        op("li.queries", l -> { var i = l.listIterator(1); return "" + i.hasNext() + i.hasPrevious() + i.nextIndex() + i.previousIndex(); });
        op("li.previous", l -> { var i = l.listIterator(l.size()); var b = new StringBuilder(); while (i.hasPrevious()) b.append(i.previous()); return b; });
        op("li.previous at 0", l -> l.listIterator().previous());
        act("li.set", l -> { var i = l.listIterator(); i.next(); i.set("x"); });
        act("li.set previous", l -> { var i = l.listIterator(1); i.previous(); i.set("x"); });
        act("li.set early", l -> l.listIterator().set("x"));
        act("li.add", l -> { var i = l.listIterator(); i.add("x"); i.add("y"); });
        act("li.add then next", l -> { var i = l.listIterator(); i.next(); i.add("x"); i.next(); i.set("y"); });
        act("li.remove", l -> { var i = l.listIterator(); i.next(); i.remove(); i.next(); });
        act("li.remove previous", l -> { var i = l.listIterator(1); i.previous(); i.remove(); i.next(); });
        act("li.set after add", l -> { var i = l.listIterator(); i.add("x"); i.set("y"); });
        op("li.forEachRemaining", l -> { var b = new StringBuilder(); l.listIterator(1).forEachRemaining(b::append); return b; });
        op("forEach", l -> { var b = new StringBuilder(); l.forEach(b::append); return b; });
        op("stream", l -> l.stream().collect(Collectors.joining())); op("stream.count", l -> l.stream().count()); op("stream.toList", l -> l.stream().toList()); op("parallelStream", l -> l.parallelStream().map(s -> s).toList());
        op("spliterator", l -> { var b = new StringBuilder(); var s = l.spliterator(); s.tryAdvance(b::append); s.forEachRemaining(b::append); return b; });
        op("spliterator.size", l -> l.spliterator().estimateSize());
        op("subList", l -> { l.subList(0, 0); return ""; }); op("subList bad", l -> l.subList(0, 9)); op("subList reversed range", l -> l.subList(1, 0));
        op("reversed", l -> { l.reversed(); return ""; });
        // outside readers
        op("new ArrayList", l -> new ArrayList<>(l)); 
        op("new HashSet", l -> new HashSet<>(l)); op("new LinkedHashSet", l -> new LinkedHashSet<>(l)); 
        op("new PriorityQueue", l -> new PriorityQueue<>(l));
        op("List.copyOf", l -> List.copyOf(l)); 
        op("other.addAll", l -> { var o = new ArrayList<String>(); o.addAll(l); return o; }); op("other.addAll@0", l -> { var o = new ArrayList<String>(); o.addAll(0, l); return o; });
        op("linked.addAll", l -> { var o = new LinkedList<String>(); o.addAll(l); return o; }); op("vector.addAll", l -> { var o = new Vector<String>(); o.addAll(l); return o; });
        op("set.addAll", l -> { var o = new HashSet<String>(); o.addAll(l); return o; });
        op("other.containsAll", l -> List.of("a", "b", "c").containsAll(l)); op("other.removeAll", l -> { var o = new ArrayList<>(List.of("a", "z")); o.removeAll(l); return o; });
        op("other.equals", l -> new ArrayList<>(List.of("a", "b", "c", "b")).equals(l)); 
        op("String.join", l -> String.join(",", l));
        op("Collections.max", l -> Collections.max(l)); op("Collections.min", l -> Collections.min(l)); op("Collections.frequency", l -> Collections.frequency(l, "b"));
        act("Collections.sort", l -> Collections.sort(l)); act("Collections.reverse", l -> Collections.reverse(l)); act("Collections.swap", l -> Collections.swap(l, 0, 1));
        act("Collections.rotate", l -> Collections.rotate(l, 1)); act("Collections.shuffle", l -> Collections.shuffle(l, new Random(1))); 
        op("Collections.binarySearch", l -> Collections.binarySearch(l, "b")); 
        op("Collections.synchronizedList", l -> Collections.synchronizedList(l).remove("b"));
    }
    static class Asked extends AbstractList<String> {
        final List<String> d;
        Asked(String... s) { d = Arrays.asList(s); }
        public int size() { c("arg.size"); return d.size(); }
        public boolean isEmpty() { c("arg.isEmpty"); return d.isEmpty(); }
        public String get(int i) { c("arg.get"); return d.get(i); }
        public boolean contains(Object o) { c("arg.contains"); return d.contains(o); }
        public Iterator<String> iterator() { c("arg.iterator"); return d.iterator(); }
        public ListIterator<String> listIterator() { c("arg.listIterator"); return d.listIterator(); }
        public Object[] toArray() { c("arg.toArray"); return d.toArray(); }
        public <T> T[] toArray(T[] t) { c("arg.toArray(t)"); return d.toArray(t); }
    }
    static void argumentOps() {
        for (var args : new String[][] {{}, {"b"}, {"q", null}, {"a", "b", "c", "b"}}) {
            var n = Arrays.toString(args);
            op("addAll " + n, l -> l.addAll(new Asked(args))); op("addAll@1 " + n, l -> l.addAll(1, new Asked(args)));
            op("removeAll " + n, l -> l.removeAll(new Asked(args))); op("retainAll " + n, l -> l.retainAll(new Asked(args)));
            op("containsAll " + n, l -> l.containsAll(new Asked(args))); op("equals " + n, l -> l.equals(new Asked(args)));
        }
        op("remove null", l -> { l.add(null); return l.remove(null); }); op("searches null", l -> { l.add(null); return "" + l.indexOf(null) + l.lastIndexOf(null) + l.contains(null); });
        act("nulls", l -> { l.add(null); l.set(0, null); l.add(1, null); var i = l.listIterator(); i.next(); i.set(null); i.add(null); });
        op("toArray(big)", l -> Arrays.toString(l.toArray(new String[] {"z", "z", "z", "z", "z", "z"})));
    }

    record View(String name, Function<A, List<String>> of) {}
    public static void main(String[] args) {
        ownArray();
        ops();
        argumentOps();
        var views = List.of(
            new View("list", a -> a), new View("sub", a -> a.subList(1, a.size())),
            new View("subsub", a -> a.subList(0, a.size()).subList(1, a.size())), new View("rev", a -> a.reversed()),
            new View("revrev", a -> a.reversed().reversed()), new View("revsub", a -> a.reversed().subList(1, a.size())),
            new View("subrev", a -> a.subList(1, a.size()).reversed()));
        var states = Map.of("full", List.of("a", "b", "c", "b"), "one", List.of("b"));
        for (var view : views) {
            for (var state : new String[] {"full", "one", "empty"}) {
                for (var op : ops) {
                    if (state.equals("empty") && (view.name().startsWith("sub") || view.name().endsWith("sub"))) continue;
                    var a = new A(states.getOrDefault(state, List.of()));
                    String result;
                    var line = view.name() + " " + state + " " + op.name() + ":";
                    log.setLength(0);
                    try {
                        var v = view.of().apply(a);
                        on = true;
                        result = String.valueOf(op.run().apply(v));
                    } catch (RuntimeException e) {
                        result = e.getClass().getSimpleName();
                    }
                    on = false;
                    var after = new StringBuilder();
                    for (var s : a.toArray()) after.append(s).append(',');
                    System.out.println(line + log + " | " + result + " | " + after);
                }
            }
        }
        misbehaving();
        throwing();
    }

    // Overrides that do nothing, or their change twice.
    static String mode = "";
    static class Odd extends ArrayList<String> {
        Odd() { super(List.of("a","b","c","d","e")); }
        public String remove(int i) { System.out.print(" [remove "+i+"]"); if (mode.equals("ignore")) return "ig"; if (mode.equals("twice")) { super.remove(i); return super.remove(i);} return super.remove(i); }
        public void add(int i, String e) { System.out.print(" [add "+i+"]"); if (mode.equals("ignore")) return; super.add(i,e); if (mode.equals("twice")) super.add(i,e); }
        public String set(int i, String e) { System.out.print(" [set "+i+"]"); if (mode.equals("ignore")) return "ig"; if (mode.equals("twice")) super.add(i,e); return super.set(i,e); }
        public boolean addAll(int i, Collection<? extends String> c) { System.out.print(" [addAll "+i+" "+c.getClass().getSimpleName()+"]"); if (mode.equals("ignore")) return false; if (mode.equals("twice")) super.addAll(i,c); return super.addAll(i,c); }
        protected void removeRange(int a, int b) { System.out.print(" [removeRange "+a+" "+b+"]"); if (mode.equals("ignore")) return; super.removeRange(a,b); }
    }
    static class Counted extends AbstractCollection<String> {
        List<String> items;
        Counted(String... s) { items = List.of(s); }
        public int size() { System.out.print(" [arg.size]"); return items.size(); }
        public Iterator<String> iterator() { System.out.print(" [arg.iterator]"); return items.iterator(); }
        public Object[] toArray() { System.out.print(" [arg.toArray]"); return items.toArray(); }
        public boolean isEmpty() { System.out.print(" [arg.isEmpty]"); return items.isEmpty(); }
    }
    interface Body { Object run(Odd a); }
    static void odd(String name, Body b) {
        for (var m : new String[] {"", "ignore", "twice"}) {
            var a = new Odd(); mode = m; System.out.print(name + " " + m + ":");
            Object r;
            try { r = b.run(a); } catch (RuntimeException e) { r = e.getClass().getSimpleName(); }
            System.out.println(" => " + r + " " + Arrays.toString(a.toArray()));
        }
    }
    static String state(List<String> s) { try { return s.size() + " " + Arrays.toString(s.toArray()); } catch (RuntimeException e) { return e.getClass().getSimpleName(); } }
    static void misbehaving() {
        odd("it.remove", a -> { var i = a.iterator(); i.next(); i.next(); i.remove(); String r = ""; while (i.hasNext()) r += i.next(); return r; });
        odd("li.remove after prev", a -> { var i = a.listIterator(2); i.previous(); i.remove(); return i.nextIndex() + " " + i.next(); });
        odd("li.add", a -> { var i = a.listIterator(2); i.add("x"); String r = i.nextIndex() + " "; while (i.hasNext()) r += i.next(); return r; });
        odd("li.set", a -> { var i = a.listIterator(2); i.next(); i.set("x"); return i.next(); });
        odd("li.remove again", a -> { var i = a.listIterator(2); i.next(); i.remove(); i.remove(); return ""; });
        odd("li.set after remove", a -> { var i = a.listIterator(2); i.next(); i.remove(); i.set("x"); return ""; });
        odd("sub.add", a -> { var s = a.subList(1, 4); s.add(1, "x"); return state(s); });
        odd("sub.addE", a -> { var s = a.subList(1, 4); var r = s.add("x"); return r + " " + state(s); });
        odd("sub.remove", a -> { var s = a.subList(1, 4); var r = s.remove(1); return r + " " + state(s); });
        odd("sub.remove o", a -> { var s = a.subList(1, 4); var r = s.remove("c"); return r + " " + state(s); });
        odd("sub.clear", a -> { var s = a.subList(1, 4); s.clear(); return state(s); });
        odd("sub.clear empty", a -> { var s = a.subList(2, 2); s.clear(); return state(s); });
        odd("sub.removeAll", a -> { var s = a.subList(1, 4); s.removeAll(List.of("c")); return state(s); });
        odd("sub.addAll", a -> { var s = a.subList(1, 4); var r = s.addAll(new Counted("x","y")); return r + " " + state(s); });
        odd("sub.addAll@", a -> { var s = a.subList(1, 4); var r = s.addAll(1, new Counted("x","y")); return r + " " + state(s); });
        odd("sub.addAll empty", a -> { var s = a.subList(1, 4); var r = s.addAll(new Counted()); return r + " " + state(s); });
        odd("sub.addAll bad", a -> { var s = a.subList(1, 4); var r = s.addAll(7, new Counted()); return r + " " + state(s); });
        odd("sub.set", a -> { var s = a.subList(1, 4); var r = s.set(1, "x"); return r + " " + state(s); });
        odd("subsub.remove", a -> { var s = a.subList(1, 5); var t = s.subList(1, 3); t.remove(0); return state(s) + " / " + state(t); });
        odd("sub.it.remove", a -> { var s = a.subList(1, 4); var i = s.iterator(); i.next(); i.remove(); String r = ""; while (i.hasNext()) r += i.next(); return r + " " + state(s); });
        odd("sub.li.add", a -> { var s = a.subList(1, 4); var i = s.listIterator(1); i.add("x"); String r = i.nextIndex()+" "; while (i.hasNext()) r += i.next(); return r + " " + state(s); });
        odd("sub.li.set", a -> { var s = a.subList(1, 4); var i = s.listIterator(1); i.next(); i.set("x"); String r = ""; while (i.hasNext()) r += i.next(); return r + " " + state(s); });
        odd("addAll", a -> a.addAll(new Counted("x")));
        odd("addAll empty", a -> a.addAll(new Counted()));
        odd("addAll@", a -> a.addAll(1, new Counted("x")));
        odd("addAll@ bad", a -> a.addAll(9, new Counted("x")));
        odd("removeFirst", a -> a.removeFirst());
        odd("remove(o)", a -> a.remove("b"));
        odd("sub.addFirst", a -> { var s = a.subList(1, 4); s.addFirst("x"); return state(s); });
        odd("sub.removeLast", a -> { var s = a.subList(1, 4); s.removeLast(); return state(s); });
        odd("sub.removeLast empty", a -> { var s = a.subList(2, 2); s.removeLast(); return state(s); });
    }

    // Cursors over overrides that throw.
    static boolean bad;
    static class Refusing extends ArrayList<String> {
        Refusing() { super(List.of("a","b","c","d")); }
        public void add(int i, String e) { if (bad) throw new IllegalStateException("add"); super.add(i, e); }
        public String remove(int i) { if (bad) throw new IllegalStateException("remove"); return super.remove(i); }
    }
    static void refused(String name, List<String> l, ListIterator<String> i) {
        System.out.print(name);
        bad = true; try { i.add("x"); } catch (RuntimeException e) {} 
        System.out.print(" after add " + i.nextIndex());
        try { i.set("y"); System.out.print(" set ok"); } catch (RuntimeException e) { System.out.print(" " + e.getClass().getSimpleName()); }
        try { i.next(); i.remove(); } catch (RuntimeException e) { System.out.print(" " + e.getMessage()); }
        System.out.print(" after remove " + i.nextIndex());
        try { i.remove(); } catch (RuntimeException e) { System.out.print(" " + e.getMessage()); }
        bad = false; System.out.println(" " + l);
    }
    static void throwing() {
        var a = new Refusing(); var i = a.listIterator(); i.next(); refused("list", a, i);
        var b = new Refusing(); var s = b.subList(0, 3); var j = s.listIterator(); j.next(); refused("sub", s, j);
        var c = new Refusing(); var k = c.reversed().listIterator(); k.next(); refused("rev", c, k);
    }

    // An override may write into what toArray() of the collection it was handed gives: a reversed
    // view still inserts what it was asked to (HandedOverCollections walks the rest).
    static void ownArray() {
        var a = new ArrayList<Integer>() {
            @Override public boolean addAll(int i, Collection<? extends Integer> c) {
                Object[] held = c.toArray();
                held[0] = 42;
                return super.addAll(i, c);
            }
        };
        a.add(1);
        a.reversed().addAll(List.of(2, 3));
        System.out.println(a);
    }
}
