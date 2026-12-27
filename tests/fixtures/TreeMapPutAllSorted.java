import java.util.*;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
/**
 * What an empty TreeMap or TreeSet asks a sorted source for, and what it then calls. Left out, as
 * they differ: how often an insertion compares, and sources whose size() is wrong.
 */
public class TreeMapPutAllSorted {
    static String log = "";
    static class T extends TreeMap<Integer, Integer> {
        T() {} T(Comparator<Integer> c) { super(c); }
        @Override public Integer put(Integer k, Integer v) { log += "put" + k + " "; return super.put(k, v); }
    }
    static class Src extends TreeMap<Integer, Integer> {
        Src() {} Src(Comparator<Integer> c) { super(c); }
        @Override public int size() { log += "size "; return super.size(); }
        @Override public Set<Map.Entry<Integer, Integer>> entrySet() { log += "entrySet "; return super.entrySet(); }
        @Override public Comparator<? super Integer> comparator() { log += "comparator "; return super.comparator(); }
    }
    static class Eq implements Comparator<Integer> {
        public int compare(Integer a, Integer b) { return a.compareTo(b); }
        @Override public boolean equals(Object o) { log += "equals "; return o instanceof Eq; }
        @Override public int hashCode() { return 1; }
    }
    static Comparator<Integer> plain = (a, b) -> { return a.compareTo(b); };
    static <M extends Map<Integer, Integer>> M fill(M m, int n) { for (int i = 1; i <= n; i++) m.put(i, i == 2 ? null : i); return m; }
    static void run(String name, T target, Map<Integer, Integer> source) {
        log = "";
        String r = "";
        try { target.putAll(source); } catch (RuntimeException e) { r = e.getClass().getSimpleName() + " "; }
        var calls = log;
        String ends = "";
        try { ends = target.isEmpty() ? "" : target.firstKey() + ".." + target.lastKey(); } catch (RuntimeException e) { ends = "no ends"; }
        System.out.println(name + ": " + calls + "| " + r + target + " " + target.size() + " " + ends);
    }
    static StringBuilder log2 = new StringBuilder();
    static class TS extends TreeSet<Integer> { TS() {} TS(Comparator<Integer> c) { super(c); }
        @Override public boolean add(Integer e) { log2.append("add "); return super.add(e); }
        @Override public int size() { log2.append("size "); return super.size(); } }
    static class SetSrc extends TreeSet<Integer> { SetSrc() {} SetSrc(Comparator<Integer> c) { super(c); }
        @Override public int size() { log2.append("src.size "); return super.size(); }
        @Override public Comparator<? super Integer> comparator() { log2.append("src.comparator "); return super.comparator(); }
        @Override public Iterator<Integer> iterator() { log2.append("src.iterator "); return super.iterator(); } }
    static void addAll(String n, TS t, Collection<Integer> c) { log2.setLength(0); var r = t.addAll(c); var l = log2.toString(); System.out.println(n + ": " + l + "| " + r + " " + t + " " + t.size()); }
    static void sets() {
        for (int n : new int[] {0, 1, 3}) {
            var s = new SetSrc(); var rev = new SetSrc(Comparator.reverseOrder()); for (int i = 0; i < n; i++) { s.add(i); rev.add(i); }
            addAll("empty sorted " + n, new TS(), s);
            addAll("empty reversed source " + n, new TS(), rev);
            addAll("same reversed " + n, new TS(Comparator.reverseOrder()), rev);
            var full = new TS(); full.add(9); addAll("full " + n, full, s);
            addAll("list " + n, new TS(), new ArrayList<>(s));
            addAll("skip " + n, new TS(), new ConcurrentSkipListSet<>(s));
            addAll("view " + n, new TS(), s.headSet(9));
        }
    }
    public static void main(String[] args) {
        sets();
        for (int n : new int[] {0, 1, 3, 9}) {
            run("natural " + n, new T(), fill(new Src(), n));
            run("same comparator " + n, new T(plain), fill(new Src(plain), n));
            run("equal comparators " + n, new T(new Eq()), fill(new Src(new Eq()), n));
            run("different " + n, new T(plain), fill(new Src(), n));
            run("different reversed " + n, new T(), fill(new Src(Comparator.reverseOrder()), n));
            run("natural vs naturalOrder " + n, new T(), fill(new Src(Comparator.naturalOrder()), n));
            run("hash source " + n, new T(), fill(new HashMap<>(), n));
            run("view source " + n, new T(), fill(new TreeMap<Integer, Integer>(), n).headMap(99, true));
            run("descending source " + n, new T(Comparator.reverseOrder()), fill(new TreeMap<Integer, Integer>(), n).descendingMap());
            var sk = new ConcurrentSkipListMap<Integer, Integer>(); for (int i = 1; i <= n; i++) sk.put(i, i); run("skip list " + n, new T(), sk);
            var full = fill(new T(), 1);
            run("full " + n, full, fill(new Src(), n));
        }
        class Odd extends AbstractMap<Integer, Integer> implements SortedMap<Integer, Integer> {
            final int[] keys; final int size;
            Odd(int size, int... keys) { this.size = size; this.keys = keys; }
            public int size() { log += "size "; return size; }
            public Set<Map.Entry<Integer, Integer>> entrySet() {
                log += "entrySet ";
                return new AbstractSet<>() {
                    public int size() { log += "es.size "; return keys.length; }
                    public Iterator<Map.Entry<Integer, Integer>> iterator() {
                        log += "iterator ";
                        var list = new ArrayList<Map.Entry<Integer, Integer>>();
                        for (int k : keys) list.add(new AbstractMap.SimpleEntry<>(k, k) {
                            @Override public Integer getKey() { log += "K" + super.getKey() + " "; return super.getKey(); }
                            @Override public Integer getValue() { log += "V "; return super.getValue(); }
                        });
                        var it = list.iterator();
                        return new Iterator<>() {
                            public boolean hasNext() { log += "h "; return it.hasNext(); }
                            public Map.Entry<Integer, Integer> next() { log += "n "; return it.next(); }
                        };
                    }
                };
            }
            public Comparator<? super Integer> comparator() { log += "comparator "; return null; }
            public SortedMap<Integer, Integer> subMap(Integer a, Integer b) { return null; }
            public SortedMap<Integer, Integer> headMap(Integer a) { return null; }
            public SortedMap<Integer, Integer> tailMap(Integer a) { return null; }
            public Integer firstKey() { return null; }
            public Integer lastKey() { return null; }
        }
        run("odd unsorted", new T(), new Odd(3, 3, 1, 2));
        run("odd duplicate", new T(), new Odd(3, 1, 1, 2));
        run("odd more", new T(), new Odd(2, 1, 2, 3, 4));
        run("odd zero", new T(), new Odd(0, 1, 2));
        class Own implements Comparator<Integer> {
            final String n; Own(String n) { this.n = n; }
            public int compare(Integer a, Integer b) { return a.compareTo(b); }
            @Override public boolean equals(Object o) { log += n + ".equals "; return true; }
        }
        run("whose equals", new T(new Own("receiver")), fill(new Src(new Own("source")), 2));
        var nulls = new TreeMap<Integer, Integer>((a, b) -> 0);
        nulls.put(null, 1);
        run("null key", new T(), nulls);
        var c = new TreeMap<Integer, Integer>(); var t = new T();
        t.putAll(c); t.put(1, 1);
        // The copy is its own tree.
        var src = fill(new Src(), 5); var copy = new T(); log = ""; copy.putAll(src); src.put(7, 7); copy.remove(1); copy.put(0, 0);
        System.out.println(copy + " " + src);
        var entries = fill(new Src(), 2); var into2 = new T(); into2.putAll(entries);
        into2.firstEntry(); for (var e : into2.entrySet()) { if (e.getKey() == 1) e.setValue(100); }
        System.out.println(into2 + " " + entries);
    }
}
