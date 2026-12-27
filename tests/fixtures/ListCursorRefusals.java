import java.util.*;
import java.util.function.*;
/**
 * What every list's cursor throws when the list's add, set or remove throws, with and without a change
 * of the list: the list, its sublists, its reversed views and views of those.
 */
public class ListCursorRefusals {
    static RuntimeException fail;
    static boolean change;
    static class A extends ArrayList<Integer> {
        A() { super(List.of(1, 2, 3)); }
        void hit() { if (change) modCount++; if (fail != null) throw fail; }
        @Override public void add(int i, Integer x) { System.out.print("add "); hit(); super.add(i, x); }
        @Override public Integer set(int i, Integer x) { System.out.print("set "); hit(); return super.set(i, x); }
        @Override public Integer remove(int i) { System.out.print("remove "); hit(); return super.remove(i); }
    }
    static class V extends Vector<Integer> {
        V() { super(List.of(1, 2, 3)); }
        void hit() { if (change) modCount++; if (fail != null) throw fail; }
        @Override public void add(int i, Integer x) { System.out.print("add "); hit(); super.add(i, x); }
        @Override public Integer set(int i, Integer x) { System.out.print("set "); hit(); return super.set(i, x); }
        @Override public Integer remove(int i) { System.out.print("remove "); hit(); return super.remove(i); }
    }
    static class St extends Stack<Integer> {
        St() { push(1); push(2); push(3); }
        @Override public void add(int i, Integer x) { System.out.print("add "); if (fail != null) throw fail; super.add(i, x); }
        @Override public Integer set(int i, Integer x) { System.out.print("set "); if (fail != null) throw fail; return super.set(i, x); }
        @Override public Integer remove(int i) { System.out.print("remove "); if (fail != null) throw fail; return super.remove(i); }
    }
    static class B extends AbstractList<Integer> {
        final ArrayList<Integer> d = new ArrayList<>(List.of(1, 2, 3));
        void hit() { if (change) modCount++; if (fail != null) throw fail; }
        public Integer get(int i) { return d.get(i); }
        public int size() { return d.size(); }
        @Override public void add(int i, Integer x) { System.out.print("add "); hit(); d.add(i, x); modCount++; }
        @Override public Integer set(int i, Integer x) { System.out.print("set "); hit(); return d.set(i, x); }
        @Override public Integer remove(int i) { System.out.print("remove "); hit(); modCount++; return d.remove(i); }
    }
    static class R extends B implements RandomAccess {}
    static class Q extends AbstractSequentialList<Integer> {
        final LinkedList<Integer> d = new LinkedList<>(List.of(1, 2, 3));
        public int size() { return d.size(); }
        public ListIterator<Integer> listIterator(int i) { return d.listIterator(i); }
        @Override public void add(int i, Integer x) { System.out.print("add "); if (fail != null) throw fail; super.add(i, x); }
    }
    static class LL extends LinkedList<Integer> {
        LL() { super(List.of(1, 2, 3)); }
        @Override public void add(int i, Integer x) { System.out.print("add "); if (fail != null) throw fail; super.add(i, x); }
        @Override public Integer set(int i, Integer x) { System.out.print("set "); if (fail != null) throw fail; return super.set(i, x); }
        @Override public Integer remove(int i) { System.out.print("remove "); if (fail != null) throw fail; return super.remove(i); }
    }
    static void ask(String label, Runnable r) {
        String out = "done";
        try { r.run(); } catch (RuntimeException e) { out = e.getClass().getSimpleName() + " " + (e.getCause() == null ? "" : e.getCause().getClass().getSimpleName()); }
        System.out.println(label + ": " + out);
    }
    public static void main(String[] args) {
        Map<String, Supplier<List<Integer>>> lists = new LinkedHashMap<>();
        Map<String, Supplier<List<Integer>>> roots = new LinkedHashMap<>();
        roots.put("ArrayList", A::new); roots.put("Vector", V::new); roots.put("Stack", St::new); roots.put("AbstractList", B::new); roots.put("RandomAccess", R::new); roots.put("Sequential", Q::new); roots.put("LinkedList", LL::new);
        roots.forEach((n, m) -> {
            lists.put(n, m);
            lists.put(n + " sub", () -> m.get().subList(0, 3));
            lists.put(n + " sub sub", () -> m.get().subList(0, 3).subList(0, 2));
            lists.put(n + " reversed", () -> m.get().reversed());
            lists.put(n + " reversed sub", () -> m.get().reversed().subList(0, 2));
            lists.put(n + " sub reversed", () -> m.get().subList(0, 2).reversed());
        });
        RuntimeException[] fails = {new IndexOutOfBoundsException(), new ArrayIndexOutOfBoundsException(), new StringIndexOutOfBoundsException(), new IllegalStateException(), new NoSuchElementException()};
        for (boolean ch : new boolean[] {false, true}) for (var f : fails) lists.forEach((n, m) -> {
            String p = (ch ? "changes " : "") + n + " " + f.getClass().getSimpleName() + " ";
            for (String op : new String[] {"it.remove", "li.remove", "li.remove previous", "li.set", "li.add", "li.add at end"}) {
                fail = null; change = false;
                var l = m.get();
                ask(p + op, () -> {
                    if (op.equals("it.remove")) { var i = l.iterator(); i.next(); fail = f; change = ch; i.remove(); return; }
                    var i = l.listIterator(op.equals("li.add at end") ? l.size() : 1);
                    if (op.equals("li.remove previous")) i.previous(); else if (!op.startsWith("li.add")) i.next();
                    fail = f; change = ch;
                    if (op.startsWith("li.remove")) i.remove(); else if (op.equals("li.set")) i.set(9); else i.add(9);
                });
            }
        });
    }
}
