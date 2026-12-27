import java.util.*;
import java.util.function.*;

/** Which call of the map or of its key set each method of a set made from a map is. */
public class SetFromMapCalls {
    static final class LoggedKeys<K> extends AbstractSet<K> {
        final Set<K> of;
        LoggedKeys(Set<K> of) { this.of = of; }
        static void log(String s) { System.out.print(" keys." + s); }
        public int size() { log("size"); return of.size(); }
        public boolean isEmpty() { log("isEmpty"); return of.isEmpty(); }
        public boolean contains(Object o) { log("contains"); return of.contains(o); }
        public boolean containsAll(Collection<?> c) { log("containsAll"); return of.containsAll(c); }
        public Iterator<K> iterator() { log("iterator"); return of.iterator(); }
        public boolean remove(Object o) { log("remove"); return of.remove(o); }
        public boolean removeAll(Collection<?> c) { log("removeAll"); return of.removeAll(c); }
        public boolean retainAll(Collection<?> c) { log("retainAll"); return of.retainAll(c); }
        public boolean removeIf(Predicate<? super K> p) { log("removeIf"); return of.removeIf(p); }
        public void forEach(Consumer<? super K> a) { log("forEach"); of.forEach(a); }
        public Object[] toArray() { log("toArray"); return of.toArray(); }
        public <T> T[] toArray(T[] a) { log("toArray(a)"); return of.toArray(a); }
        public <T> T[] toArray(IntFunction<T[]> g) { log("toArray(gen)"); return of.toArray(g); }
        public java.util.stream.Stream<K> stream() { log("stream"); return of.stream(); }
        public java.util.stream.Stream<K> parallelStream() { log("parallelStream"); return of.stream(); }
        public Spliterator<K> spliterator() { log("spliterator"); return of.spliterator(); }
        public boolean equals(Object o) { log("equals"); return of.equals(o); }
        public int hashCode() { log("hashCode"); return of.hashCode(); }
        public String toString() { log("toString"); return of.toString(); }
        public void clear() { log("clear"); of.clear(); }
    }

    /** Keeps its entries in another map, so that only the calls of the set itself are printed. */
    static final class Logged extends AbstractMap<String, Boolean> {
        private final HashMap<String, Boolean> in = new HashMap<>();
        public Set<String> keySet() { return new LoggedKeys<>(in.keySet()); }
        public Set<Map.Entry<String, Boolean>> entrySet() { System.out.print(" map.entrySet"); return in.entrySet(); }
        public int size() { System.out.print(" map.size"); return in.size(); }
        public boolean isEmpty() { System.out.print(" map.isEmpty"); return in.isEmpty(); }
        public boolean containsKey(Object o) { System.out.print(" map.containsKey"); return in.containsKey(o); }
        public Boolean put(String k, Boolean v) { System.out.print(" map.put"); return in.put(k, v); }
        public Boolean remove(Object o) { System.out.print(" map.remove"); return in.remove(o); }
        public void clear() { System.out.print(" map.clear"); in.clear(); }
    }

    static void call(String name, Function<Set<String>, Object> f) {
        Set<String> s = Collections.newSetFromMap(new Logged());
        s.add("a");
        s.add("b");
        System.out.print("\n" + name + ":");
        Object r = f.apply(s);
        System.out.print(" -> " + (r instanceof Object[] a ? Arrays.toString(a) : r));
    }

    public static void main(String[] args) {
        call("size", s -> s.size());
        call("isEmpty", s -> s.isEmpty());
        call("contains", s -> s.contains("a"));
        call("containsAll", s -> s.containsAll(List.of("a")));
        call("add", s -> s.add("c"));
        call("addAll", s -> s.addAll(List.of("a", "c")));
        call("remove", s -> s.remove("a"));
        call("removeAll", s -> s.removeAll(List.of("a")));
        call("retainAll", s -> s.retainAll(List.of("a")));
        call("removeIf", s -> s.removeIf("a"::equals));
        call("clear", s -> { s.clear(); return 0; });
        call("iterator", s -> s.iterator().next());
        call("forEach", s -> { s.forEach(x -> {}); return 0; });
        call("toArray", s -> s.toArray());
        call("toArray(a)", s -> s.toArray(new String[0]));
        call("toArray(gen)", s -> s.toArray(String[]::new));
        call("stream", s -> s.stream().count());
        call("parallelStream", s -> s.parallelStream().count());
        call("spliterator", s -> s.spliterator().estimateSize());
        call("equals", s -> s.equals(Set.of("a", "b")));
        call("equals self", s -> s.equals(s));
        call("hashCode", s -> s.hashCode());
        call("toString", s -> s.toString());
        System.out.println();
    }
}
