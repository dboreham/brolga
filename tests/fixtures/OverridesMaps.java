import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * Which overridable methods HashMap, LinkedHashMap, TreeMap, Hashtable, Properties, ConcurrentHashMap and AbstractMap, with their views
 * call. A subclass logs every method that changes something, one line for each operation: the calls,
 * the result and what is left. The calls the documentation requires are asked on their own at the
 * end. Reading calls are not logged.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class OverridesMaps {
    // A log, and a fresh object for each operation.
    static class H {
        static final StringBuilder log = new StringBuilder();
        static boolean on;
        static void c(String s) { if (on) log.append(' ').append(s.replace(" ", "")); }

        interface Body<T> { Object run(T t) throws Exception; }
        record Op<T>(String name, Body<? super T> body) {}

        static <T> void run(String prefix, List<Op<T>> ops, Supplier<? extends T> make, Function<T, String> state) {
            for (var op : ops) {
                on = false;
                var line = prefix + " " + op.name() + ":";
                var t = make.get();
                log.setLength(0);
                Object r;
                try {
                    on = true;
                    r = op.body().run(t);
                    on = false;
                    r = String.valueOf(r);
                } catch (Exception e) {
                    on = false;
                    r = e.getClass().getSimpleName();
                }
                String after;
                try { after = state.apply(t); } catch (RuntimeException e) { after = e.getClass().getSimpleName(); }
                System.out.println((line + log + " | " + r + " | " + after).replace("\n", "\\n").replace("\r", "\\r"));
            }
        }
    }

    static class Ops {
        static class Ops_<T> extends ArrayList<H.Op<T>> {
            void op(String n, H.Body<? super T> b) { add(new H.Op<T>(n, b)); }
            void act(String n, ActBody<? super T> b) { op(n, t -> { b.run(t); return ""; }); }
        }
        interface ActBody<T> { void run(T t) throws Exception; }

        static String walk(Iterator<?> i) { var b = new StringBuilder(); while (i.hasNext()) b.append(i.next()).append(';'); return b.toString(); }

        static <C extends Collection<String>> void collection(Ops_<C> o) {
            o.op("size", c -> c.size()); o.op("isEmpty", c -> c.isEmpty());
            o.op("add", c -> c.add("x")); o.op("add dup", c -> c.add("b"));
            o.op("remove", c -> c.remove("b")); o.op("remove none", c -> c.remove("q"));
            o.op("contains", c -> c.contains("b")); o.op("contains none", c -> c.contains("q"));
            o.op("containsAll", c -> c.containsAll(List.of("a", "b"))); o.op("containsAll self", c -> c.containsAll(c));
            o.op("addAll", c -> c.addAll(List.of("x", "y"))); o.op("addAll empty", c -> c.addAll(List.of()));
            o.op("removeAll", c -> c.removeAll(List.of("b"))); o.op("removeAll none", c -> c.removeAll(List.of("q"))); o.op("removeAll self", c -> c.removeAll(c));
            o.op("removeAll many", c -> c.removeAll(List.of("q", "r", "s", "t", "u", "v", "b")));
            o.op("retainAll", c -> c.retainAll(List.of("b"))); o.op("retainAll none", c -> c.retainAll(List.of("q"))); o.op("retainAll self", c -> c.retainAll(c));
            o.op("removeIf", c -> c.removeIf("b"::equals)); o.op("removeIf none", c -> c.removeIf("q"::equals));
            o.act("clear", c -> c.clear());
            o.op("toArray", c -> Arrays.toString(c.toArray())); o.op("toArray(t)", c -> Arrays.toString(c.toArray(new String[0]))); o.op("toArray(gen)", c -> Arrays.toString(c.toArray(String[]::new)));
            o.op("toString", c -> c.toString()); o.op("hashCode", c -> { c.hashCode(); return ""; }); o.op("equals self", c -> c.equals(c)); o.op("equals other", c -> c.equals(new HashSet<>(List.of("a", "b", "c"))));
            o.op("forEach", c -> { var b = new StringBuilder(); c.forEach(b::append); return b; });
            o.op("for", c -> { var b = new StringBuilder(); for (var s : c) b.append(s); return b; });
            o.op("iterator.remove", c -> { var i = c.iterator(); i.next(); i.remove(); return ""; });
            o.op("iterator.forEachRemaining", c -> { var b = new StringBuilder(); c.iterator().forEachRemaining(b::append); return b; });
            o.op("stream", c -> c.stream().map(s -> s).collect(Collectors.joining())); o.op("stream.count", c -> c.stream().count()); o.op("parallelStream", c -> c.parallelStream().map(s -> s).count());
            o.op("spliterator", c -> { var b = new StringBuilder(); c.spliterator().forEachRemaining(b::append); return b; });
            readers(o);
        }

        // What other classes ask of a collection they read.
        static <C extends Collection<String>> void readers(Ops_<C> o) {
            o.op("new ArrayList", c -> new ArrayList<>(c)); o.op("new LinkedList", c -> new LinkedList<>(c)); o.op("new Vector", c -> new Vector<>(c));
            o.op("new ArrayDeque", c -> new ArrayDeque<>(c)); o.op("new HashSet", c -> new HashSet<>(c)); o.op("new LinkedHashSet", c -> new LinkedHashSet<>(c));
            o.op("new TreeSet", c -> new TreeSet<>(c)); o.op("new PriorityQueue", c -> new PriorityQueue<>(c));
            o.op("List.copyOf", c -> List.copyOf(c)); o.op("Set.copyOf", c -> new TreeSet<>(Set.copyOf(c)));
            o.op("ArrayList.addAll", c -> { var x = new ArrayList<String>(); x.addAll(c); return x; });
            o.op("LinkedList.addAll", c -> { var x = new LinkedList<String>(); x.addAll(c); return x; });
            o.op("Vector.addAll", c -> { var x = new Vector<String>(); x.addAll(c); return x; });
            o.op("ArrayDeque.addAll", c -> { var x = new ArrayDeque<String>(); x.addAll(c); return x; });
            o.op("HashSet.addAll", c -> { var x = new HashSet<String>(); x.addAll(c); return x; });
            o.op("TreeSet.addAll", c -> { var x = new TreeSet<String>(); x.addAll(c); return x; });
            o.op("PriorityQueue.addAll", c -> { var x = new PriorityQueue<String>(); x.addAll(c); return x; });
            o.op("other.containsAll", c -> List.of("a", "b", "c").containsAll(c)); o.op("other.removeAll", c -> { var x = new ArrayList<>(List.of("a", "z")); x.removeAll(c); return x; });
            o.op("List.of.equals", c -> List.of("a", "b", "c").equals(c));
            o.op("String.join", c -> String.join(",", c));
            o.op("Collections.max", c -> Collections.max(c)); o.op("Collections.frequency", c -> Collections.frequency(c, "b"));
            o.op("Collections.disjoint", c -> Collections.disjoint(c, List.of("q"))); o.op("Collections.addAll", c -> Collections.addAll(c, "x", "y"));
            o.op("Collections.unmodifiableCollection", c -> Collections.unmodifiableCollection(c).toString());
        }

        static <C extends Queue<String>> void queue(Ops_<C> o) {
            o.op("offer", c -> c.offer("x")); o.op("poll", c -> c.poll()); o.op("peek", c -> c.peek()); o.op("element", c -> c.element()); o.op("remove()", c -> c.remove());
            o.op("drain", c -> { var b = new StringBuilder(); while (!c.isEmpty()) b.append(c.poll()); return b; });
        }

        static <C extends Deque<String>> void deque(Ops_<C> o) {
            o.act("push", c -> c.push("x")); o.op("pop", c -> c.pop()); o.act("addFirst", c -> c.addFirst("x")); o.act("addLast", c -> c.addLast("x"));
            o.op("offerFirst", c -> c.offerFirst("x")); o.op("offerLast", c -> c.offerLast("x")); o.op("pollFirst", c -> c.pollFirst()); o.op("pollLast", c -> c.pollLast());
            o.op("peekFirst", c -> c.peekFirst()); o.op("peekLast", c -> c.peekLast()); o.op("getFirst", c -> c.getFirst()); o.op("getLast", c -> c.getLast());
            o.op("removeFirst", c -> c.removeFirst()); o.op("removeLast", c -> c.removeLast());
            o.op("removeFirstOccurrence", c -> c.removeFirstOccurrence("b")); o.op("removeLastOccurrence", c -> c.removeLastOccurrence("b"));
            o.op("descendingIterator", c -> walk(c.descendingIterator()));
            o.act("descendingIterator.remove", c -> { var i = c.descendingIterator(); i.next(); i.remove(); });
            o.op("reversed.walk", c -> walk(c.reversed().iterator())); o.op("reversed.add", c -> c.reversed().add("x")); o.op("reversed.remove", c -> c.reversed().remove("b"));
            o.op("reversed.poll", c -> c.reversed().poll()); o.op("reversed.getFirst", c -> c.reversed().getFirst()); o.op("reversed.removeLast", c -> c.reversed().removeLast());
            o.act("reversed.addFirst", c -> c.reversed().addFirst("x")); o.act("reversed.addLast", c -> c.reversed().addLast("x")); o.act("reversed.push", c -> c.reversed().push("x"));
            o.op("reversed.addAll", c -> c.reversed().addAll(List.of("x", "y"))); o.op("reversed.removeIf", c -> c.reversed().removeIf("b"::equals)); o.op("reversed.toArray", c -> Arrays.toString(c.reversed().toArray()));
            o.op("reversed.toString", c -> c.reversed().toString()); o.op("reversed.contains", c -> c.reversed().contains("b"));
        }

        static <C extends SequencedSet<String>> void sequencedSet(Ops_<C> o) {
            o.act("addFirst", c -> c.addFirst("x")); o.act("addLast", c -> c.addLast("x")); o.act("addFirst dup", c -> c.addFirst("c")); o.act("addLast dup", c -> c.addLast("a"));
            o.op("getFirst", c -> c.getFirst()); o.op("getLast", c -> c.getLast()); o.op("removeFirst", c -> c.removeFirst()); o.op("removeLast", c -> c.removeLast());
            o.op("reversed.walk", c -> walk(c.reversed().iterator())); o.op("reversed.add", c -> c.reversed().add("x")); o.op("reversed.remove", c -> c.reversed().remove("b"));
            o.op("reversed.getFirst", c -> c.reversed().getFirst()); o.op("reversed.removeLast", c -> c.reversed().removeLast()); o.op("reversed.toString", c -> c.reversed().toString());
            o.act("reversed.addFirst", c -> c.reversed().addFirst("x")); o.act("reversed.addLast", c -> c.reversed().addLast("x"));
        }

        static <C extends NavigableSet<String>> void navigableSet(Ops_<C> o) {
            o.op("first", c -> c.first()); o.op("last", c -> c.last()); o.op("lower", c -> c.lower("b")); o.op("floor", c -> c.floor("b")); o.op("ceiling", c -> c.ceiling("b")); o.op("higher", c -> c.higher("b"));
            o.op("pollFirst", c -> c.pollFirst()); o.op("pollLast", c -> c.pollLast()); o.op("descendingIterator", c -> walk(c.descendingIterator()));
            o.op("headSet", c -> walk(c.headSet("b").iterator())); o.op("tailSet", c -> c.tailSet("b", true).size()); o.op("subSet", c -> c.subSet("a", "c").toString());
            o.op("headSet.add", c -> c.headSet("z").add("x")); o.op("headSet.remove", c -> c.headSet("z").remove("b")); o.act("headSet.clear", c -> c.headSet("b").clear());
            o.op("descendingSet", c -> c.descendingSet().toString()); o.op("descendingSet.add", c -> c.descendingSet().add("x")); o.op("descendingSet.pollFirst", c -> c.descendingSet().pollFirst());
        }

        static <M extends Map<String, String>> void map(Ops_<M> o) {
            o.op("size", m -> m.size()); o.op("isEmpty", m -> m.isEmpty()); o.op("get", m -> m.get("b")); o.op("get none", m -> m.get("q"));
            o.op("put new", m -> m.put("x", "9")); o.op("put old", m -> m.put("b", "9")); o.op("remove", m -> m.remove("b")); o.op("remove none", m -> m.remove("q"));
            o.op("remove pair", m -> m.remove("b", "2")); o.op("remove wrong pair", m -> m.remove("b", "7"));
            o.op("replace", m -> m.replace("b", "9")); o.op("replace none", m -> m.replace("q", "9")); o.op("replace pair", m -> m.replace("b", "2", "9")); o.op("replace wrong pair", m -> m.replace("b", "7", "9"));
            o.act("replaceAll", m -> m.replaceAll((k, v) -> v + v));
            o.op("merge new", m -> m.merge("x", "9", String::concat)); o.op("merge old", m -> m.merge("b", "9", String::concat)); o.op("merge drop", m -> m.merge("b", "9", (a, b) -> null));
            o.op("compute new", m -> m.compute("x", (k, v) -> "9")); o.op("compute old", m -> m.compute("b", (k, v) -> "9")); o.op("compute drop", m -> m.compute("b", (k, v) -> null)); o.op("compute nothing", m -> m.compute("q", (k, v) -> null));
            o.op("computeIfAbsent new", m -> m.computeIfAbsent("x", k -> "9")); o.op("computeIfAbsent old", m -> m.computeIfAbsent("b", k -> "9"));
            o.op("computeIfPresent old", m -> m.computeIfPresent("b", (k, v) -> "9")); o.op("computeIfPresent drop", m -> m.computeIfPresent("b", (k, v) -> null)); o.op("computeIfPresent none", m -> m.computeIfPresent("q", (k, v) -> "9"));
            o.op("putIfAbsent new", m -> m.putIfAbsent("x", "9")); o.op("putIfAbsent old", m -> m.putIfAbsent("b", "9"));
            o.op("getOrDefault", m -> m.getOrDefault("b", "d")); o.op("getOrDefault none", m -> m.getOrDefault("q", "d"));
            o.op("containsKey", m -> m.containsKey("b")); o.op("containsValue", m -> m.containsValue("2"));
            o.act("clear", m -> m.clear());
            o.act("putAll", m -> m.putAll(Map.of("x", "9"))); o.act("putAll self", m -> m.putAll(m)); o.act("putAll empty", m -> m.putAll(Map.of()));
            o.op("forEach", m -> { var b = new StringBuilder(); m.forEach((k, v) -> b.append(k).append(v)); return b; });
            o.op("toString", m -> m.toString()); o.op("hashCode", m -> { m.hashCode(); return ""; }); o.op("equals self", m -> m.equals(m)); o.op("equals other", m -> m.equals(new HashMap<>(Map.of("a", "1", "b", "2", "c", "3"))));
            view(o, "keySet", m -> m.keySet(), "b"); view(o, "values", m -> m.values(), "2"); view(o, "entrySet", m -> m.entrySet(), Map.entry("b", "2"));
            o.act("entry.setValue", m -> m.entrySet().iterator().next().setValue("9"));
            o.act("keySet.iterate+get", m -> { for (var k : m.keySet()) k.length(); });
            o.op("new HashMap", m -> new HashMap<>(m)); o.op("new LinkedHashMap", m -> new LinkedHashMap<>(m)); o.op("new TreeMap", m -> new TreeMap<>(m));
            o.op("new Hashtable", m -> new TreeMap<>(new Hashtable<>(m))); o.op("new ConcurrentHashMap", m -> new TreeMap<>(new java.util.concurrent.ConcurrentHashMap<>(m)));
            o.op("Map.copyOf", m -> new TreeMap<>(Map.copyOf(m)));
            o.op("HashMap.putAll", m -> { var x = new HashMap<String, String>(); x.putAll(m); return x; });
            o.op("TreeMap.putAll", m -> { var x = new TreeMap<String, String>(); x.putAll(m); return x; });
            o.op("other.equals", m -> new HashMap<>(Map.of("a", "1", "b", "2", "c", "3")).equals(m));
        }

        static <M, E> void view(Ops_<M> o, String name, Function<M, Collection<E>> of, Object present) {
            o.op(name, m -> { of.apply(m); return ""; });
            o.op(name + ".size", m -> of.apply(m).size()); o.op(name + ".contains", m -> of.apply(m).contains(present));
            o.op(name + ".iterate", m -> walk(of.apply(m).iterator()));
            o.op(name + ".forEach", m -> { var b = new StringBuilder(); of.apply(m).forEach(x -> b.append(x)); return b; });
            o.op(name + ".stream", m -> of.apply(m).stream().count());
            o.op(name + ".toArray", m -> Arrays.toString(of.apply(m).toArray()));
            o.op(name + ".toString", m -> of.apply(m).toString());
            o.op(name + ".remove", m -> of.apply(m).remove(present));
            o.act(name + ".iterator.remove", m -> { var i = of.apply(m).iterator(); i.next(); i.remove(); });
            o.op(name + ".removeIf", m -> of.apply(m).removeIf(x -> x.equals(present)));
            o.op(name + ".removeAll", m -> of.apply(m).removeAll(List.of(present)));
            o.op(name + ".retainAll", m -> of.apply(m).retainAll(List.of(present)));
            o.act(name + ".clear", m -> of.apply(m).clear());
        }

        static <M extends SequencedMap<String, String>> void sequencedMap(Ops_<M> o) {
            o.op("putFirst", m -> m.putFirst("x", "9")); o.op("putLast", m -> m.putLast("x", "9")); o.op("putFirst old", m -> m.putFirst("c", "9")); o.op("putLast old", m -> m.putLast("a", "9"));
            o.op("firstEntry", m -> m.firstEntry()); o.op("lastEntry", m -> m.lastEntry()); o.op("pollFirstEntry", m -> m.pollFirstEntry()); o.op("pollLastEntry", m -> m.pollLastEntry());
            o.op("sequencedKeySet", m -> walk(m.sequencedKeySet().iterator())); o.op("sequencedValues.removeLast", m -> m.sequencedValues().removeLast()); o.op("sequencedEntrySet.removeFirst", m -> m.sequencedEntrySet().removeFirst());
            o.op("reversed.toString", m -> m.reversed().toString()); o.op("reversed.get", m -> m.reversed().get("b")); o.op("reversed.put", m -> m.reversed().put("x", "9"));
            o.op("reversed.remove", m -> m.reversed().remove("b")); o.op("reversed.putFirst", m -> m.reversed().putFirst("x", "9")); o.op("reversed.keySet.remove", m -> m.reversed().keySet().remove("b"));
            o.op("reversed.pollFirstEntry", m -> m.reversed().pollFirstEntry()); o.op("reversed.merge", m -> m.reversed().merge("b", "9", String::concat)); o.act("reversed.clear", m -> m.reversed().clear());
        }

        static <M extends NavigableMap<String, String>> void navigableMap(Ops_<M> o) {
            o.op("firstKey", m -> m.firstKey()); o.op("lastKey", m -> m.lastKey()); o.op("lowerEntry", m -> m.lowerEntry("b")); o.op("lowerKey", m -> m.lowerKey("b"));
            o.op("floorEntry", m -> m.floorEntry("b")); o.op("floorKey", m -> m.floorKey("b")); o.op("ceilingEntry", m -> m.ceilingEntry("b")); o.op("ceilingKey", m -> m.ceilingKey("b"));
            o.op("higherEntry", m -> m.higherEntry("b")); o.op("higherKey", m -> m.higherKey("b"));
            o.op("headMap", m -> m.headMap("b").toString()); o.op("tailMap.size", m -> m.tailMap("b", true).size()); o.op("subMap", m -> m.subMap("a", "c").toString());
            o.op("headMap.put", m -> m.headMap("z").put("x", "9")); o.op("headMap.remove", m -> m.headMap("z").remove("b")); o.act("headMap.clear", m -> m.headMap("b").clear()); o.op("headMap.merge", m -> m.headMap("z").merge("b", "9", String::concat));
            o.op("navigableKeySet", m -> walk(m.navigableKeySet().iterator())); o.op("descendingKeySet.pollFirst", m -> m.descendingKeySet().pollFirst());
            o.op("descendingMap", m -> m.descendingMap().toString()); o.op("descendingMap.put", m -> m.descendingMap().put("x", "9")); o.op("descendingMap.pollFirstEntry", m -> m.descendingMap().pollFirstEntry());
        }
    }

    static class P_HashMap {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class HashMapS extends java.util.HashMap<String, String> {
            HashMapS() {}
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public String compute(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("compute(Object,BiFunction)"); return super.compute(p0, p1); }
            @Override public String computeIfAbsent(String p0, java.util.function.Function<? super String, ? extends String> p1) { H.c("computeIfAbsent(Object,Function)"); return super.computeIfAbsent(p0, p1); }
            @Override public String computeIfPresent(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("computeIfPresent(Object,BiFunction)"); return super.computeIfPresent(p0, p1); }
            @Override public String merge(String p0, String p1, java.util.function.BiFunction<? super String, ? super String, ? extends String> p2) { H.c("merge(Object,Object,BiFunction)"); return super.merge(p0, p1, p2); }
            @Override public String put(String p0, String p1) { H.c("put(Object,Object)"); return super.put(p0, p1); }
            @Override public void putAll(java.util.Map<? extends String, ? extends String> p0) { H.c("putAll(Map)"); super.putAll(p0); }
            @Override public String putIfAbsent(String p0, String p1) { H.c("putIfAbsent(Object,Object)"); return super.putIfAbsent(p0, p1); }
            @Override public String remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public boolean remove(java.lang.Object p0, java.lang.Object p1) { H.c("remove(Object,Object)"); return super.remove(p0, p1); }
            @Override public String replace(String p0, String p1) { H.c("replace(Object,Object)"); return super.replace(p0, p1); }
            @Override public boolean replace(String p0, String p1, String p2) { H.c("replace(Object,Object,Object)"); return super.replace(p0, p1, p2); }
            @Override public void replaceAll(java.util.function.BiFunction<? super String, ? super String, ? extends String> p0) { H.c("replaceAll(BiFunction)"); super.replaceAll(p0); }
        }
        static void run() throws Exception {
            var map = new Ops.Ops_<HashMapS>(); Ops.map(map);
            for (boolean full : new boolean[] {true, false}) {
                Supplier<HashMapS> make = () -> { var m = new HashMapS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; };
                var tag = "HashMapS " + (full ? "full" : "empty");
                H.run(tag, map, make, m -> m.entrySet().toString());
            }
        }
    }

    static class P_LinkedHashMap {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class LinkedHashMapS extends java.util.LinkedHashMap<String, String> {
            LinkedHashMapS() {}
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public String compute(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("compute(Object,BiFunction)"); return super.compute(p0, p1); }
            @Override public String computeIfAbsent(String p0, java.util.function.Function<? super String, ? extends String> p1) { H.c("computeIfAbsent(Object,Function)"); return super.computeIfAbsent(p0, p1); }
            @Override public String computeIfPresent(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("computeIfPresent(Object,BiFunction)"); return super.computeIfPresent(p0, p1); }
            @Override public String merge(String p0, String p1, java.util.function.BiFunction<? super String, ? super String, ? extends String> p2) { H.c("merge(Object,Object,BiFunction)"); return super.merge(p0, p1, p2); }
            @Override public java.util.Map.Entry<String, String> pollFirstEntry() { H.c("pollFirstEntry()"); return super.pollFirstEntry(); }
            @Override public java.util.Map.Entry<String, String> pollLastEntry() { H.c("pollLastEntry()"); return super.pollLastEntry(); }
            @Override public String put(String p0, String p1) { H.c("put(Object,Object)"); return super.put(p0, p1); }
            @Override public void putAll(java.util.Map<? extends String, ? extends String> p0) { H.c("putAll(Map)"); super.putAll(p0); }
            @Override public String putFirst(String p0, String p1) { H.c("putFirst(Object,Object)"); return super.putFirst(p0, p1); }
            @Override public String putIfAbsent(String p0, String p1) { H.c("putIfAbsent(Object,Object)"); return super.putIfAbsent(p0, p1); }
            @Override public String putLast(String p0, String p1) { H.c("putLast(Object,Object)"); return super.putLast(p0, p1); }
            @Override public String remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public boolean remove(java.lang.Object p0, java.lang.Object p1) { H.c("remove(Object,Object)"); return super.remove(p0, p1); }
            @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, String> p0) { H.c("removeEldestEntry(Entry)"); return super.removeEldestEntry(p0); }
            @Override public String replace(String p0, String p1) { H.c("replace(Object,Object)"); return super.replace(p0, p1); }
            @Override public boolean replace(String p0, String p1, String p2) { H.c("replace(Object,Object,Object)"); return super.replace(p0, p1, p2); }
            @Override public void replaceAll(java.util.function.BiFunction<? super String, ? super String, ? extends String> p0) { H.c("replaceAll(BiFunction)"); super.replaceAll(p0); }
        }
        static void run() throws Exception {
            var map = new Ops.Ops_<LinkedHashMapS>(); Ops.map(map);
            var sequencedMap = new Ops.Ops_<LinkedHashMapS>(); Ops.sequencedMap(sequencedMap);
            for (boolean full : new boolean[] {true, false}) {
                Supplier<LinkedHashMapS> make = () -> { var m = new LinkedHashMapS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; };
                var tag = "LinkedHashMapS " + (full ? "full" : "empty");
                H.run(tag, map, make, m -> m.entrySet().toString());
                H.run(tag, sequencedMap, make, m -> m.entrySet().toString());
            }
        }
    }

    static class P_TreeMap {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class TreeMapS extends java.util.TreeMap<String, String> {
            TreeMapS() {}
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public String compute(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("compute(Object,BiFunction)"); return super.compute(p0, p1); }
            @Override public String computeIfAbsent(String p0, java.util.function.Function<? super String, ? extends String> p1) { H.c("computeIfAbsent(Object,Function)"); return super.computeIfAbsent(p0, p1); }
            @Override public String computeIfPresent(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("computeIfPresent(Object,BiFunction)"); return super.computeIfPresent(p0, p1); }
            @Override public String merge(String p0, String p1, java.util.function.BiFunction<? super String, ? super String, ? extends String> p2) { H.c("merge(Object,Object,BiFunction)"); return super.merge(p0, p1, p2); }
            @Override public java.util.Map.Entry<String, String> pollFirstEntry() { H.c("pollFirstEntry()"); return super.pollFirstEntry(); }
            @Override public java.util.Map.Entry<String, String> pollLastEntry() { H.c("pollLastEntry()"); return super.pollLastEntry(); }
            @Override public String put(String p0, String p1) { H.c("put(Object,Object)"); return super.put(p0, p1); }
            @Override public void putAll(java.util.Map<? extends String, ? extends String> p0) { H.c("putAll(Map)"); super.putAll(p0); }
            @Override public String putFirst(String p0, String p1) { H.c("putFirst(Object,Object)"); return super.putFirst(p0, p1); }
            @Override public String putIfAbsent(String p0, String p1) { H.c("putIfAbsent(Object,Object)"); return super.putIfAbsent(p0, p1); }
            @Override public String putLast(String p0, String p1) { H.c("putLast(Object,Object)"); return super.putLast(p0, p1); }
            @Override public String remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public boolean remove(java.lang.Object p0, java.lang.Object p1) { H.c("remove(Object,Object)"); return super.remove(p0, p1); }
            @Override public String replace(String p0, String p1) { H.c("replace(Object,Object)"); return super.replace(p0, p1); }
            @Override public boolean replace(String p0, String p1, String p2) { H.c("replace(Object,Object,Object)"); return super.replace(p0, p1, p2); }
            @Override public void replaceAll(java.util.function.BiFunction<? super String, ? super String, ? extends String> p0) { H.c("replaceAll(BiFunction)"); super.replaceAll(p0); }
        }
        static void run() throws Exception {
            var map = new Ops.Ops_<TreeMapS>(); Ops.map(map);
            var sequencedMap = new Ops.Ops_<TreeMapS>(); Ops.sequencedMap(sequencedMap);
            var navigableMap = new Ops.Ops_<TreeMapS>(); Ops.navigableMap(navigableMap);
            for (boolean full : new boolean[] {true, false}) {
                Supplier<TreeMapS> make = () -> { var m = new TreeMapS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; };
                var tag = "TreeMapS " + (full ? "full" : "empty");
                H.run(tag, map, make, m -> m.entrySet().toString());
                H.run(tag, sequencedMap, make, m -> m.entrySet().toString());
                H.run(tag, navigableMap, make, m -> m.entrySet().toString());
            }
        }
    }

    static class P_Hashtable {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class HashtableS extends java.util.Hashtable<String, String> {
            HashtableS() {}
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public String compute(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("compute(Object,BiFunction)"); return super.compute(p0, p1); }
            @Override public String computeIfAbsent(String p0, java.util.function.Function<? super String, ? extends String> p1) { H.c("computeIfAbsent(Object,Function)"); return super.computeIfAbsent(p0, p1); }
            @Override public String computeIfPresent(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("computeIfPresent(Object,BiFunction)"); return super.computeIfPresent(p0, p1); }
            @Override public String merge(String p0, String p1, java.util.function.BiFunction<? super String, ? super String, ? extends String> p2) { H.c("merge(Object,Object,BiFunction)"); return super.merge(p0, p1, p2); }
            @Override public String put(String p0, String p1) { H.c("put(Object,Object)"); return super.put(p0, p1); }
            @Override public void putAll(java.util.Map<? extends String, ? extends String> p0) { H.c("putAll(Map)"); super.putAll(p0); }
            @Override public String putIfAbsent(String p0, String p1) { H.c("putIfAbsent(Object,Object)"); return super.putIfAbsent(p0, p1); }
            @Override public String remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public boolean remove(java.lang.Object p0, java.lang.Object p1) { H.c("remove(Object,Object)"); return super.remove(p0, p1); }
            @Override public String replace(String p0, String p1) { H.c("replace(Object,Object)"); return super.replace(p0, p1); }
            @Override public boolean replace(String p0, String p1, String p2) { H.c("replace(Object,Object,Object)"); return super.replace(p0, p1, p2); }
            @Override public void replaceAll(java.util.function.BiFunction<? super String, ? super String, ? extends String> p0) { H.c("replaceAll(BiFunction)"); super.replaceAll(p0); }
        }
        static void run() throws Exception {
            var map = new Ops.Ops_<HashtableS>(); Ops.map(map);
            for (boolean full : new boolean[] {true, false}) {
                Supplier<HashtableS> make = () -> { var m = new HashtableS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; };
                var tag = "HashtableS " + (full ? "full" : "empty");
                H.run(tag, map, make, m -> new TreeMap<>(m).toString());
            }
            var legacy = new Ops.Ops_<HashtableS>();
            legacy.op("elements", m -> Collections.list(m.elements()).size()); legacy.op("keys", m -> Collections.list(m.keys()).size()); legacy.op("contains", m -> m.contains("2"));
            legacy.op("clone", m -> m.clone().getClass().getSimpleName());
            for (boolean full : new boolean[] {true, false}) {
                H.run("HashtableS " + (full ? "full" : "empty") + " own", legacy, () -> { var m = new HashtableS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; }, m -> new TreeMap<>(m).toString());
            }
        }
    }

    static class P_Properties {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class PropertiesS extends java.util.Properties {
            PropertiesS() {}
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public java.lang.Object compute(java.lang.Object p0, java.util.function.BiFunction<? super java.lang.Object, ? super java.lang.Object, ?> p1) { H.c("compute(Object,BiFunction)"); return super.compute(p0, p1); }
            @Override public java.lang.Object computeIfAbsent(java.lang.Object p0, java.util.function.Function<? super java.lang.Object, ?> p1) { H.c("computeIfAbsent(Object,Function)"); return super.computeIfAbsent(p0, p1); }
            @Override public java.lang.Object computeIfPresent(java.lang.Object p0, java.util.function.BiFunction<? super java.lang.Object, ? super java.lang.Object, ?> p1) { H.c("computeIfPresent(Object,BiFunction)"); return super.computeIfPresent(p0, p1); }
            @Override public void load(java.io.InputStream p0) throws java.io.IOException { H.c("load(InputStream)"); super.load(p0); }
            @Override public void load(java.io.Reader p0) throws java.io.IOException { H.c("load(Reader)"); super.load(p0); }
            @Override public void loadFromXML(java.io.InputStream p0) throws java.io.IOException, java.util.InvalidPropertiesFormatException { H.c("loadFromXML(InputStream)"); super.loadFromXML(p0); }
            @Override public java.lang.Object merge(java.lang.Object p0, java.lang.Object p1, java.util.function.BiFunction<? super java.lang.Object, ? super java.lang.Object, ?> p2) { H.c("merge(Object,Object,BiFunction)"); return super.merge(p0, p1, p2); }
            @Override public java.lang.Object put(java.lang.Object p0, java.lang.Object p1) { H.c("put(Object,Object)"); return super.put(p0, p1); }
            @Override public void putAll(java.util.Map<?, ?> p0) { H.c("putAll(Map)"); super.putAll(p0); }
            @Override public java.lang.Object putIfAbsent(java.lang.Object p0, java.lang.Object p1) { H.c("putIfAbsent(Object,Object)"); return super.putIfAbsent(p0, p1); }
            @Override public java.lang.Object remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public boolean remove(java.lang.Object p0, java.lang.Object p1) { H.c("remove(Object,Object)"); return super.remove(p0, p1); }
            @Override public java.lang.Object replace(java.lang.Object p0, java.lang.Object p1) { H.c("replace(Object,Object)"); return super.replace(p0, p1); }
            @Override public boolean replace(java.lang.Object p0, java.lang.Object p1, java.lang.Object p2) { H.c("replace(Object,Object,Object)"); return super.replace(p0, p1, p2); }
            @Override public void replaceAll(java.util.function.BiFunction<? super java.lang.Object, ? super java.lang.Object, ?> p0) { H.c("replaceAll(BiFunction)"); super.replaceAll(p0); }
            @Override public java.lang.Object setProperty(java.lang.String p0, java.lang.String p1) { H.c("setProperty(String,String)"); return super.setProperty(p0, p1); }
        }
        static void run() throws Exception {
            var map = new Ops.Ops_<Map<String, String>>(); Ops.map(map);
            map.removeIf(op -> op.name().matches(".*(iterat|forEach|toArray|toString|new LinkedHashMap|setValue).*"));
            for (boolean full : new boolean[] {true, false}) {
                Supplier<Map<String, String>> make = () -> { var m = (Map<String, String>) (Map) new PropertiesS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; };
                var tag = "PropertiesS " + (full ? "full" : "empty");
                H.run(tag, map, make, m -> new TreeMap<>(m).toString());
            }
            var legacy = new Ops.Ops_<PropertiesS>();
            legacy.op("elements", m -> Collections.list(m.elements()).size()); legacy.op("keys", m -> Collections.list(m.keys()).size()); legacy.op("contains", m -> m.contains("2"));
            legacy.op("getProperty", m -> m.getProperty("b")); legacy.op("getProperty none", m -> m.getProperty("q")); legacy.op("getProperty default", m -> m.getProperty("q", "d")); legacy.op("setProperty", m -> m.setProperty("x", "9"));
            legacy.op("propertyNames", m -> Collections.list(m.propertyNames()).size()); legacy.op("stringPropertyNames", m -> new TreeSet<>(m.stringPropertyNames()));
            legacy.op("store", m -> { var w = new StringWriter(); m.store(w, null); return w.toString().lines().count(); }); legacy.op("store stream", m -> { var w = new ByteArrayOutputStream(); m.store(w, "c"); return ""; });
            legacy.op("load", m -> { m.load(new StringReader("x=9\nb=8\n")); return ""; }); legacy.op("load stream", m -> { m.load(new ByteArrayInputStream("x=9\n".getBytes())); return ""; });
            legacy.op("list", m -> { var w = new StringWriter(); var p = new PrintWriter(w); m.list(p); p.flush(); return w.toString().lines().count(); });
            legacy.op("storeToXML", m -> { var w = new ByteArrayOutputStream(); m.storeToXML(w, null); return ""; });
            legacy.op("clone", m -> m.clone().getClass().getSimpleName());
            for (boolean full : new boolean[] {true, false}) {
                H.run("PropertiesS " + (full ? "full" : "empty") + " own", legacy, () -> { var m = new PropertiesS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; }, m -> new TreeMap<>(m).toString());
            }
        }
    }

    static class P_ConcurrentHashMap {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class ConcurrentHashMapS extends java.util.concurrent.ConcurrentHashMap<String, String> {
            ConcurrentHashMapS() {}
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public String compute(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("compute(Object,BiFunction)"); return super.compute(p0, p1); }
            @Override public String computeIfAbsent(String p0, java.util.function.Function<? super String, ? extends String> p1) { H.c("computeIfAbsent(Object,Function)"); return super.computeIfAbsent(p0, p1); }
            @Override public String computeIfPresent(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("computeIfPresent(Object,BiFunction)"); return super.computeIfPresent(p0, p1); }
            @Override public String merge(String p0, String p1, java.util.function.BiFunction<? super String, ? super String, ? extends String> p2) { H.c("merge(Object,Object,BiFunction)"); return super.merge(p0, p1, p2); }
            @Override public String put(String p0, String p1) { H.c("put(Object,Object)"); return super.put(p0, p1); }
            @Override public void putAll(java.util.Map<? extends String, ? extends String> p0) { H.c("putAll(Map)"); super.putAll(p0); }
            @Override public String putIfAbsent(String p0, String p1) { H.c("putIfAbsent(Object,Object)"); return super.putIfAbsent(p0, p1); }
            @Override public String remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public boolean remove(java.lang.Object p0, java.lang.Object p1) { H.c("remove(Object,Object)"); return super.remove(p0, p1); }
            @Override public String replace(String p0, String p1) { H.c("replace(Object,Object)"); return super.replace(p0, p1); }
            @Override public boolean replace(String p0, String p1, String p2) { H.c("replace(Object,Object,Object)"); return super.replace(p0, p1, p2); }
            @Override public void replaceAll(java.util.function.BiFunction<? super String, ? super String, ? extends String> p0) { H.c("replaceAll(BiFunction)"); super.replaceAll(p0); }
        }
        static void run() throws Exception {
            var map = new Ops.Ops_<ConcurrentHashMapS>(); Ops.map(map);
            for (boolean full : new boolean[] {true, false}) {
                Supplier<ConcurrentHashMapS> make = () -> { var m = new ConcurrentHashMapS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; };
                var tag = "ConcurrentHashMapS " + (full ? "full" : "empty");
                H.run(tag, map, make, m -> new TreeMap<>(m).toString());
            }
            var legacy = new Ops.Ops_<ConcurrentHashMapS>();
            legacy.op("elements", m -> Collections.list(m.elements()).size()); legacy.op("keys", m -> Collections.list(m.keys()).size()); legacy.op("contains", m -> m.contains("2")); legacy.op("mappingCount", m -> m.mappingCount());
            legacy.act("forEach(n)", m -> m.forEach(100, (k, v) -> {})); legacy.op("search", m -> m.search(100, (k, v) -> null)); legacy.op("reduce", m -> m.reduceValues(100, String::concat) == null);
            legacy.op("keySet(value)", m -> m.keySet("9").add("x")); legacy.op("keySet(value).add old", m -> m.keySet("9").add("b")); legacy.op("keySet().add", m -> m.keySet().add("x"));
            for (boolean full : new boolean[] {true, false}) {
                H.run("ConcurrentHashMapS " + (full ? "full" : "empty") + " own", legacy, () -> { var m = new ConcurrentHashMapS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; }, m -> new TreeMap<>(m).toString());
            }
        }
    }

    static class P_AbstractMap {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class AbstractMapS extends java.util.AbstractMap<String, String> {
            final LinkedHashMap<String, String> d = new LinkedHashMap<>();
            AbstractMapS() {}
            @Override public Set<Map.Entry<String, String>> entrySet() { return d.entrySet(); }
            @Override public String put(String k, String v) { H.c("put(Object,Object)"); return d.put(k, v); }
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public String compute(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("compute(Object,BiFunction)"); return super.compute(p0, p1); }
            @Override public String computeIfAbsent(String p0, java.util.function.Function<? super String, ? extends String> p1) { H.c("computeIfAbsent(Object,Function)"); return super.computeIfAbsent(p0, p1); }
            @Override public String computeIfPresent(String p0, java.util.function.BiFunction<? super String, ? super String, ? extends String> p1) { H.c("computeIfPresent(Object,BiFunction)"); return super.computeIfPresent(p0, p1); }
            @Override public String merge(String p0, String p1, java.util.function.BiFunction<? super String, ? super String, ? extends String> p2) { H.c("merge(Object,Object,BiFunction)"); return super.merge(p0, p1, p2); }
            @Override public void putAll(java.util.Map<? extends String, ? extends String> p0) { H.c("putAll(Map)"); super.putAll(p0); }
            @Override public String putIfAbsent(String p0, String p1) { H.c("putIfAbsent(Object,Object)"); return super.putIfAbsent(p0, p1); }
            @Override public String remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public boolean remove(java.lang.Object p0, java.lang.Object p1) { H.c("remove(Object,Object)"); return super.remove(p0, p1); }
            @Override public String replace(String p0, String p1) { H.c("replace(Object,Object)"); return super.replace(p0, p1); }
            @Override public boolean replace(String p0, String p1, String p2) { H.c("replace(Object,Object,Object)"); return super.replace(p0, p1, p2); }
            @Override public void replaceAll(java.util.function.BiFunction<? super String, ? super String, ? extends String> p0) { H.c("replaceAll(BiFunction)"); super.replaceAll(p0); }
        }
        static void run() throws Exception {
            var map = new Ops.Ops_<AbstractMapS>(); Ops.map(map);
            for (boolean full : new boolean[] {true, false}) {
                Supplier<AbstractMapS> make = () -> { var m = new AbstractMapS(); if (full) { m.put("a", "1"); m.put("b", "2"); m.put("c", "3"); } return m; };
                var tag = "AbstractMapS " + (full ? "full" : "empty");
                H.run(tag, map, make, m -> m.entrySet().toString());
            }
        }
    }

    // AbstractMap.putAll asks put for each mapping, and LinkedHashMap asks removeEldestEntry after one.
    static void documented() {
        var calls = new StringBuilder();
        var bare = new AbstractMap<String, String>() {
            final LinkedHashMap<String, String> d = new LinkedHashMap<>();
            @Override public String put(String k, String v) { calls.append(" put(").append(k).append(')'); return d.put(k, v); }
            @Override public Set<Map.Entry<String, String>> entrySet() { return d.entrySet(); }
        };
        var source = new LinkedHashMap<String, String>();
        source.put("a", "1");
        source.put("b", "2");
        bare.putAll(source);
        System.out.println("AbstractMap putAll:" + calls + " | " + bare);
        calls.setLength(0);
        var eldest = new LinkedHashMap<String, String>() {
            @Override public String put(String k, String v) { calls.append(" put(").append(k).append(')'); return super.put(k, v); }
            @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { calls.append(" eldest(").append(e.getKey()).append(')'); return size() > 2; }
        };
        eldest.put("a", "1");
        eldest.put("b", "2");
        eldest.putFirst("c", "3");
        eldest.putLast("d", "4");
        System.out.println("removeEldestEntry:" + calls + " | " + eldest);
        // A put that throws inside putFirst or putLast leaves no end asked for.
        var refusing = new LinkedHashMap<String, String>() {
            @Override public String put(String k, String v) {
                if (v == null) throw new IllegalStateException();
                return super.put(k, v);
            }
        };
        refusing.put("a", "1");
        refusing.put("b", "2");
        try { refusing.putFirst("x", null); } catch (IllegalStateException e) { System.out.print("refused "); }
        refusing.put("c", "3");
        System.out.println(refusing);
        try { refusing.putLast("x", null); } catch (IllegalStateException e) { System.out.print("refused "); }
        refusing.put("d", "4");
        System.out.println(refusing);
    }

    public static void main(String[] args) throws Exception {
        P_HashMap.run();
        P_LinkedHashMap.run();
        P_TreeMap.run();
        P_Hashtable.run();
        P_Properties.run();
        P_ConcurrentHashMap.run();
        P_AbstractMap.run();
        documented();
    }
}
