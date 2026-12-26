import java.util.*;
import java.util.function.*;

/** ArrayList.forEach and Vector.forEach under actions that change the list. */
public class ForEachChanges {
    static void walk(String label, List<String> list, BiConsumer<List<String>, String> change) {
        for (String s : new String[] {"a", "b", "c"}) list.add(s);
        StringBuilder seen = new StringBuilder();
        String end = "returned";
        try {
            list.forEach(x -> { seen.append(x); change.accept(list, x); });
        } catch (RuntimeException e) {
            end = e.getClass().getSimpleName() + " " + e.getMessage();
        }
        System.out.println(list.getClass().getSimpleName() + " " + label + ": saw " + seen + " " + end + " now " + list);
    }
    static class Peek extends ArrayList<String> {
        @Override public String get(int i) { return "get!"; }
        @Override public int size() { return 1; }
        @Override public String toString() { return "peek"; }
    }
    static class Raw extends Vector<String> {
        void swap() { Object[] o = Arrays.copyOf(elementData, elementData.length); o[1] = "swapped"; elementData = o; }
        void cut() { elementCount = 2; }
        void poke() { elementData[1] = "poked"; }
    }
    public static void main(String[] args) {
        for (Supplier<List<String>> s : List.<Supplier<List<String>>>of(ArrayList::new, Vector::new)) {
            for (String at : new String[] {"a", "b", "c"}) {
                walk("add at " + at, s.get(), (l, x) -> { if (x.equals(at)) l.add("d"); });
                walk("remove at " + at, s.get(), (l, x) -> { if (x.equals(at)) l.remove(l.size() - 1); });
            }
            walk("clear at a", s.get(), (l, x) -> l.clear());
            walk("set later", s.get(), (l, x) -> l.set(2, "z"));
            walk("add then remove", s.get(), (l, x) -> { l.add("d"); l.remove("d"); });
            walk("sort at a", s.get(), (l, x) -> { if (x.equals("a")) l.sort(Comparator.reverseOrder()); });
            walk("add then throw", s.get(), (l, x) -> { l.add("d"); throw new IllegalStateException("mine"); });
            walk("ensure at a", s.get(), (l, x) -> { if (x.equals("a")) { if (l instanceof ArrayList<String> al) al.ensureCapacity(100); else ((Vector<String>) l).ensureCapacity(100); } });
            walk("trim at a", s.get(), (l, x) -> { if (x.equals("a")) { if (l instanceof ArrayList<String> al) al.trimToSize(); else ((Vector<String>) l).trimToSize(); } });
            try { s.get().forEach(null); System.out.println("null returned"); } catch (RuntimeException e) { System.out.println("null on empty " + e.getClass().getSimpleName()); }
        }
        Peek p = new Peek();
        p.add("x"); p.add("y");
        p.forEach(x -> System.out.println("peek saw " + x));
        walk("swap array", new Raw(), (l, x) -> { if (x.equals("a")) ((Raw) l).swap(); });
        walk("cut count", new Raw(), (l, x) -> { if (x.equals("a")) ((Raw) l).cut(); });
        walk("poke", new Raw(), (l, x) -> { if (x.equals("a")) ((Raw) l).poke(); });
        Vector<String> v = new Vector<>(List.of("m"));
        v.forEach(x -> System.out.println("vector holds its monitor " + Thread.holdsLock(v)));
    }
}
