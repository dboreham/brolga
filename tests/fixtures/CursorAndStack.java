import java.util.*;

/**
 * What the cursors of AbstractList throw when get, add, set or remove fails and the list changed, and
 * what Stack calls.
 */
public class CursorAndStack {
    static class L extends AbstractList<Object> {
        int size = 3; boolean change; RuntimeException fail;
        @Override public Object get(int i) {
            System.out.print("get " + i + " ");
            if (change) modCount++;
            if (fail != null) throw fail;
            return "v" + i;
        }
        @Override public int size() { System.out.print("size "); return size; }
        @Override public void add(int i, Object o) { System.out.print("add " + i + " "); if (change) modCount++; if (fail != null) throw fail; modCount++; }
        @Override public Object set(int i, Object o) { System.out.print("set " + i + " "); if (change) modCount++; if (fail != null) throw fail; return o; }
        @Override public Object remove(int i) { System.out.print("remove " + i + " "); if (change) modCount++; if (fail != null) throw fail; modCount++; return "r"; }
    }
    interface Act { Object run(); }
    static void ask(String label, Act a) {
        String r;
        try { r = String.valueOf(a.run()); }
        catch (Throwable t) { r = t.getClass().getSimpleName() + (t.getCause() == null ? "" : " cause " + t.getCause().getClass().getSimpleName()); }
        System.out.println("| " + label + ": " + r);
    }
    static class St extends Stack<Object> {
        @Override public int size() { System.out.print("size "); return super.size(); }
        @Override public boolean isEmpty() { System.out.print("isEmpty "); return super.isEmpty(); }
        @Override public Object peek() { System.out.print("peek "); return super.peek(); }
        @Override public Object elementAt(int i) { System.out.print("elementAt " + i + " "); return super.elementAt(i); }
        @Override public Object lastElement() { System.out.print("lastElement "); return super.lastElement(); }
        @Override public Object get(int i) { System.out.print("get " + i + " "); return super.get(i); }
        @Override public void removeElementAt(int i) { System.out.print("removeElementAt " + i + " "); super.removeElementAt(i); }
        @Override public Object remove(int i) { System.out.print("remove " + i + " "); return super.remove(i); }
        @Override public void addElement(Object o) { System.out.print("addElement "); super.addElement(o); }
        @Override public boolean add(Object o) { System.out.print("add "); return super.add(o); }
        @Override public int lastIndexOf(Object o) { System.out.print("lastIndexOf "); return super.lastIndexOf(o); }
        @Override public Object pop() { System.out.print("pop "); return super.pop(); }
        @Override public boolean empty() { System.out.print("empty "); return super.empty(); }
    }
    public static void main(String[] args) {
        RuntimeException[] fails = {null, new IndexOutOfBoundsException("x"), new ArrayIndexOutOfBoundsException("y"), new NoSuchElementException("z"), new IllegalStateException("s"), new ConcurrentModificationException("c")};
        for (boolean change : new boolean[] {false, true}) for (var f : fails) {
            String n = (change ? "changes, " : "") + (f == null ? "returns" : f.getClass().getSimpleName());
            L l = new L();
            ask("iterator next " + n, () -> { var i = l.iterator(); l.change = change; l.fail = f; return i.next(); });
            L m = new L();
            ask("listIterator next " + n, () -> { var i = m.listIterator(); m.change = change; m.fail = f; return i.next(); });
            L k = new L();
            ask("listIterator previous " + n, () -> { var i = k.listIterator(3); k.change = change; k.fail = f; return i.previous(); });
            L q = new L();
            ask("then again " + n, () -> { var i = q.listIterator(); q.change = change; q.fail = f; try { i.next(); } catch (RuntimeException e) { } return i.nextIndex() + " " + i.next(); });
            L a = new L();
            ask("cursor add " + n, () -> { var i = a.listIterator(1); a.change = change; a.fail = f; i.add("x"); return i.nextIndex(); });
            L b = new L();
            ask("cursor set " + n, () -> { var i = b.listIterator(1); i.next(); b.change = change; b.fail = f; i.set("x"); return i.nextIndex(); });
            L c = new L();
            ask("cursor remove " + n, () -> { var i = c.listIterator(1); i.next(); c.change = change; c.fail = f; i.remove(); return i.nextIndex(); });
            L d = new L();
            ask("iterator remove " + n, () -> { var i = d.iterator(); i.next(); d.change = change; d.fail = f; i.remove(); return i.hasNext(); });
        }
        for (int n = 0; n < 3; n++) {
            St s = new St(); for (int i = 0; i < n; i++) s.push("e" + i); System.out.println();
            ask(n + " peek", s::peek); ask(n + " empty", s::empty); ask(n + " search", () -> s.search("e0")); ask(n + " search none", () -> s.search("q")); ask(n + " pop", s::pop); ask(n + " push", () -> s.push("p"));
        }
    }
}
