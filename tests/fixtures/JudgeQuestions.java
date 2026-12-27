import java.io.*;
import java.util.*;
import java.util.function.*;

/**
 * Views of a changed list, reversed().toArray and readNBytes: what each answers, throws and calls.
 */
public class JudgeQuestions {
    static int calls;
    record Counting(int v) {
        @Override public boolean equals(Object o) { calls++; return o instanceof Counting c && c.v == v; }
        @Override public int hashCode() { calls++; return v; }
    }
    interface Act { Object run() throws Exception; }
    static void ask(String label, Act a) {
        calls = 0;
        String r;
        try { Object o = a.run(); r = String.valueOf(o instanceof Object[] x ? Arrays.toString(x) : o); }
        catch (Throwable t) { r = t.getClass().getSimpleName(); }
        System.out.println(label + ": " + r + ", calls " + calls);
    }
    static ArrayList<Object> list() { return new ArrayList<>(List.of(new Counting(1), new Counting(2), new Counting(3))); }
    static List<Object> stale() { var l = list(); var v = l.subList(0, 2); l.add("d"); return v; }
    static List<Object> staleDeep() { var l = list(); var v = l.subList(0, 3).subList(0, 2); l.add("d"); return v; }
    static class T extends ArrayList<Object> {
        T() { super(List.of(1, 2, 3)); }
        @Override public <E> E[] toArray(E[] a) { System.out.print("toArray(" + a.getClass().getSimpleName() + " " + a.length + ") "); return super.toArray(a); }
        @Override public Object[] toArray() { System.out.print("toArray() "); return super.toArray(); }
        @Override public <E> E[] toArray(IntFunction<E[]> f) { System.out.print("toArray(f) "); return super.toArray(f); }
        @Override public Object get(int i) { System.out.print("get " + i + " "); return super.get(i); }
        @Override public int size() { System.out.print("size "); return super.size(); }
    }
    static class S extends InputStream {
        final int[] answers; int at;
        S(int... a) { answers = a; }
        @Override public int read() { System.out.print("read() "); return -1; }
        @Override public int read(byte[] b, int off, int len) {
            int n = at < answers.length ? answers[at++] : -1;
            System.out.print("read(" + b.length + "," + off + "," + len + ")=" + n + " ");
            return Math.min(n, len);
        }
    }

    public static void main(String[] args) {
        for (int deep = 0; deep < 2; deep++) {
            Supplier<List<Object>> s = deep == 0 ? JudgeQuestions::stale : JudgeQuestions::staleDeep;
            String p = deep == 0 ? "stale " : "stale deep ";
            for (int i : new int[] {-1, 0, 1, 2, 3, 9}) {
                ask(p + "get " + i, () -> s.get().get(i));
                ask(p + "set " + i, () -> s.get().set(i, "x"));
                ask(p + "add " + i, () -> { s.get().add(i, "x"); return "done"; });
                ask(p + "remove " + i, () -> s.get().remove(i));
                ask(p + "addAll " + i + " empty", () -> s.get().addAll(i, List.of()));
                ask(p + "addAll " + i + " one", () -> s.get().addAll(i, List.of("y")));
                ask(p + "listIterator " + i, () -> { s.get().listIterator(i); return "made"; });
                ask(p + "subList 0 " + i, () -> { s.get().subList(0, i); return "made"; });
            }
            ask(p + "add", () -> s.get().add("x"));
            ask(p + "addAll empty", () -> s.get().addAll(List.of()));
            ask(p + "addAll null", () -> s.get().addAll(null));
            ask(p + "addAll 9 null", () -> s.get().addAll(9, null));
            ask(p + "size", () -> s.get().size());
            ask(p + "isEmpty", () -> s.get().isEmpty());
            ask(p + "indexOf", () -> s.get().indexOf(new Counting(2)));
            ask(p + "lastIndexOf", () -> s.get().lastIndexOf(new Counting(1)));
            ask(p + "contains", () -> s.get().contains(new Counting(7)));
            ask(p + "indexOf null", () -> s.get().indexOf(null));
            ask(p + "equals itself", () -> { var v = s.get(); return v.equals(v); });
            ask(p + "equals list", () -> s.get().equals(List.of(new Counting(1), new Counting(2))));
            ask(p + "equals other", () -> s.get().equals("no list"));
            ask(p + "hashCode", () -> s.get().hashCode());
            ask(p + "toArray", () -> s.get().toArray());
            ask(p + "toArray T", () -> s.get().toArray(new String[0]));
            ask(p + "toArray null", () -> s.get().toArray((Object[]) null));
            ask(p + "iterator", () -> { s.get().iterator(); return "made"; });
            ask(p + "removeIf null", () -> s.get().removeIf(null));
            ask(p + "removeIf", () -> s.get().removeIf(x -> true));
            ask(p + "removeAll null", () -> s.get().removeAll(null));
            ask(p + "removeAll", () -> s.get().removeAll(List.of()));
            ask(p + "retainAll null", () -> s.get().retainAll(null));
            ask(p + "replaceAll null", () -> { s.get().replaceAll(null); return "done"; });
            ask(p + "replaceAll", () -> { s.get().replaceAll(x -> x); return "done"; });
            ask(p + "sort", () -> { s.get().sort(null); return "done"; });
            ask(p + "clear", () -> { s.get().clear(); return "done"; });
            ask(p + "forEach", () -> { s.get().forEach(x -> { }); return "done"; });
            ask(p + "forEach null", () -> { s.get().forEach(null); return "done"; });
            ask(p + "toString", () -> s.get().toString().length());
            ask(p + "spliterator", () -> { s.get().spliterator(); return "made"; });
        }
        ask("cursor set first", () -> { var l = list(); var i = l.subList(0, 2).listIterator(); l.add("d"); i.set("x"); return "done"; });
        ask("cursor remove first", () -> { var l = list(); var i = l.subList(0, 2).listIterator(); l.add("d"); i.remove(); return "done"; });
        ask("cursor add first", () -> { var l = list(); var i = l.subList(0, 2).listIterator(); l.add("d"); i.add("x"); return "done"; });
        ask("cursor next at end", () -> { var l = list(); var i = l.subList(0, 2).listIterator(2); l.add("d"); return i.next(); });
        ask("cursor previous at start", () -> { var l = list(); var i = l.subList(0, 2).listIterator(); l.add("d"); return i.previous(); });
        ask("cursor set after next", () -> { var l = list(); var i = l.subList(0, 2).listIterator(); i.next(); l.add("d"); i.set("x"); return "done"; });
        ask("cursor forEachRemaining null", () -> { var l = list(); var i = l.subList(0, 2).listIterator(); l.add("d"); i.forEachRemaining(null); return "done"; });

        for (int n : new int[] {0, 1, 2, 3, 4, 5})
            ask("reversed toArray " + n, () -> { Object[] a = new Integer[n]; Arrays.fill(a, 9); return new T().reversed().toArray(a); });
        ask("reversed toArray String", () -> new T().reversed().toArray(new String[0]));
        ask("reversed toArray null", () -> new T().reversed().toArray((Object[]) null));
        ask("reversed toArray f", () -> new T().reversed().toArray(Integer[]::new));
        ask("reversed toArray plain", () -> new T().reversed().toArray());
        int[][] answers = {{1, 0, 1, 0, 1}, {0, 0, 3}, {5}, {2, 2, 2}, {-1}, {0, -1}, {1, -1}};
        for (int[] a : answers)
            for (int n : new int[] {0, 1, 3, 5, 9000, 20000})
                ask("readNBytes " + n + " of " + Arrays.toString(a), () -> new S(a).readNBytes(n).length);
        ask("readNBytes long", () -> { int[] a = new int[12]; Arrays.fill(a, 5000); return new S(a).readNBytes(40000).length; });
        ask("readNBytes negative", () -> new S(1).readNBytes(-1).length);
    }
}
