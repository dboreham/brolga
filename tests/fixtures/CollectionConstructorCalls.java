import java.util.*;
import java.util.concurrent.*;
/**
 * What the constructors that take a collection or a map call in a subclass.
 */
public class CollectionConstructorCalls {
    static StringBuilder log = new StringBuilder();
    static void c(String s) { log.append(s).append(' '); }
    static class AL extends ArrayList<Integer> { AL(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public void add(int i, Integer e) { c("add@"); super.add(i, e); }
        @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } @Override public boolean addAll(int i, Collection<? extends Integer> x) { c("addAll@"); return super.addAll(i, x); } }
    static class LL extends LinkedList<Integer> { LL(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public void add(int i, Integer e) { c("add@"); super.add(i, e); }
        @Override public void addLast(Integer e) { c("addLast"); super.addLast(e); } @Override public int size() { c("size"); return super.size(); }
        @Override public ListIterator<Integer> listIterator(int i) { c("listIterator"); return super.listIterator(i); }
        @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } @Override public boolean addAll(int i, Collection<? extends Integer> x) { c("addAll@" + i); return super.addAll(i, x); } }
    static class Ve extends Vector<Integer> { Ve(Collection<Integer> x) { super(x); }
        @Override public synchronized boolean add(Integer e) { c("add"); return super.add(e); } @Override public synchronized boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class HS extends HashSet<Integer> { HS(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class LS extends LinkedHashSet<Integer> { LS(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class TS extends TreeSet<Integer> { TS(Collection<Integer> x) { super(x); } TS(SortedSet<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class AD extends ArrayDeque<Integer> { AD(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public void addLast(Integer e) { c("addLast"); super.addLast(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class PQ extends PriorityQueue<Integer> { PQ(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean offer(Integer e) { c("offer"); return super.offer(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class CL extends ConcurrentLinkedQueue<Integer> { CL(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean offer(Integer e) { c("offer"); return super.offer(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class LBQ extends LinkedBlockingQueue<Integer> { LBQ(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean offer(Integer e) { c("offer"); return super.offer(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class CW extends CopyOnWriteArrayList<Integer> { CW(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class HM extends HashMap<Integer, Integer> { HM(Map<Integer, Integer> m) { super(m); }
        @Override public Integer put(Integer k, Integer v) { c("put"); return super.put(k, v); } @Override public void putAll(Map<? extends Integer, ? extends Integer> m) { c("putAll"); super.putAll(m); } }
    static class LHM extends LinkedHashMap<Integer, Integer> { LHM(Map<Integer, Integer> m) { super(m); }
        @Override public Integer put(Integer k, Integer v) { c("put"); return super.put(k, v); } @Override public void putAll(Map<? extends Integer, ? extends Integer> m) { c("putAll"); super.putAll(m); }
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Integer> e) { c("eldest"); return false; } }
    static class TM extends TreeMap<Integer, Integer> { TM(Map<Integer, Integer> m) { super(m); } TM(SortedMap<Integer, Integer> m) { super(m); }
        @Override public Integer put(Integer k, Integer v) { c("put"); return super.put(k, v); } @Override public void putAll(Map<? extends Integer, ? extends Integer> m) { c("putAll"); super.putAll(m); } }
    static class HT extends Hashtable<Integer, Integer> { HT(Map<Integer, Integer> m) { super(m); }
        @Override public synchronized Integer put(Integer k, Integer v) { c("put"); return super.put(k, v); } @Override public synchronized void putAll(Map<? extends Integer, ? extends Integer> m) { c("putAll"); super.putAll(m); } }
    static class CHM extends ConcurrentHashMap<Integer, Integer> { CHM(Map<Integer, Integer> m) { super(m); }
        @Override public Integer put(Integer k, Integer v) { c("put"); return super.put(k, v); } @Override public void putAll(Map<? extends Integer, ? extends Integer> m) { c("putAll"); super.putAll(m); } }
    static class CSS extends ConcurrentSkipListSet<Integer> { CSS(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class COWS extends CopyOnWriteArraySet<Integer> { COWS(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class LBD extends LinkedBlockingDeque<Integer> { LBD(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class ABQ extends ArrayBlockingQueue<Integer> { ABQ(Collection<Integer> x) { super(2+x.size(), false, x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class CLD extends ConcurrentLinkedDeque<Integer> { CLD(Collection<Integer> x) { super(x); }
        @Override public boolean add(Integer e) { c("add"); return super.add(e); } @Override public boolean addAll(Collection<? extends Integer> x) { c("addAll"); return super.addAll(x); } }
    static class CSM extends ConcurrentSkipListMap<Integer, Integer> { CSM(Map<Integer, Integer> m) { super(m); }
        @Override public Integer put(Integer k, Integer v) { c("put"); return super.put(k, v); } @Override public void putAll(Map<? extends Integer, ? extends Integer> m) { c("putAll"); super.putAll(m); } }
    static class IHM extends IdentityHashMap<Integer, Integer> { IHM(Map<Integer, Integer> m) { super(m); }
        @Override public Integer put(Integer k, Integer v) { c("put"); return super.put(k, v); } @Override public void putAll(Map<? extends Integer, ? extends Integer> m) { c("putAll"); super.putAll(m); } }
    static class WHM extends WeakHashMap<Integer, Integer> { WHM(Map<Integer, Integer> m) { super(m); }
        @Override public Integer put(Integer k, Integer v) { c("put"); return super.put(k, v); } @Override public void putAll(Map<? extends Integer, ? extends Integer> m) { c("putAll"); super.putAll(m); } }
    static void p(String n, java.util.function.Supplier<Object> s) { log.setLength(0); Object r; try { r = s.get(); } catch (RuntimeException e) { r = e.getClass().getSimpleName(); } var l = log.toString(); System.out.println(n + ": " + l + "| " + r); }
    public static void main(String[] args) {
        for (int n : new int[] {0, 2}) {
            var x = new ArrayList<Integer>(); for (int i = 0; i < n; i++) x.add(i);
            var m = new HashMap<Integer, Integer>(); for (int i = 0; i < n; i++) m.put(i, i);
            p("ArrayList " + n, () -> new AL(x)); p("LinkedList " + n, () -> new LL(x)); p("Vector " + n, () -> new Ve(x)); p("HashSet " + n, () -> new HS(x)); p("LinkedHashSet " + n, () -> new LS(x));
            p("TreeSet " + n, () -> new TS(x)); p("TreeSet sorted " + n, () -> new TS(new TreeSet<>(x))); p("ArrayDeque " + n, () -> new AD(x)); p("PriorityQueue " + n, () -> new PQ(x));
            p("ConcurrentLinkedQueue " + n, () -> new CL(x)); p("LinkedBlockingQueue " + n, () -> new LBQ(x)); p("CopyOnWriteArrayList " + n, () -> new CW(x));
            p("HashMap " + n, () -> new HM(m)); p("LinkedHashMap " + n, () -> new LHM(m)); p("TreeMap " + n, () -> new TM(m)); p("TreeMap sorted " + n, () -> new TM(new TreeMap<>(m)));
            p("CSS " + n, () -> new CSS(x)); p("COWS " + n, () -> new COWS(x)); p("LBD " + n, () -> new LBD(x)); p("ABQ " + n, () -> new ABQ(x)); p("CLD " + n, () -> new CLD(x)); p("CSM " + n, () -> new CSM(m)); p("IHM " + n, () -> new IHM(m)); p("WHM " + n, () -> new TreeMap<>(new WHM(m))); p("Hashtable " + n, () -> new HT(m)); p("ConcurrentHashMap " + n, () -> new CHM(m));
        }
        p("LinkedList null", () -> new LL(null));
    }
}
