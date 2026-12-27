import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * Which overridable methods LinkedList, Vector, Stack and AbstractList, with their sublists and reversed views
 * call. A subclass logs every method that changes something, one line for each operation: the calls,
 * the result and what is left. The calls the documentation requires are asked on their own at the
 * end. Reading calls are not logged.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class OverridesLists {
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

    static class ListOps {
        static final Ops.Ops_<List<String>> ops = new Ops.Ops_<>();
        static void op(String n, Function<List<String>, Object> f) { ops.op(n, l -> f.apply(l)); }
        static void act(String n, Consumer<List<String>> f) { ops.act(n, l -> f.accept(l)); }
        static <T> String walk(Iterator<T> i) { return Ops.walk(i); }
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
            op("new ArrayList", l -> new ArrayList<>(l)); op("new LinkedList", l -> new LinkedList<>(l)); op("new Vector", l -> new Vector<>(l));
            op("new HashSet", l -> new HashSet<>(l)); op("new LinkedHashSet", l -> new LinkedHashSet<>(l)); op("new TreeSet", l -> new TreeSet<>(l));
            op("new ArrayDeque", l -> new ArrayDeque<>(l)); op("new PriorityQueue", l -> new PriorityQueue<>(l));
            op("List.copyOf", l -> List.copyOf(l)); op("Set.copyOf", l -> new TreeSet<>(Set.copyOf(l)));
            op("other.addAll", l -> { var o = new ArrayList<String>(); o.addAll(l); return o; }); op("other.addAll@0", l -> { var o = new ArrayList<String>(); o.addAll(0, l); return o; });
            op("linked.addAll", l -> { var o = new LinkedList<String>(); o.addAll(l); return o; }); op("vector.addAll", l -> { var o = new Vector<String>(); o.addAll(l); return o; });
            op("deque.addAll", l -> { var o = new ArrayDeque<String>(); o.addAll(l); return o; }); op("set.addAll", l -> { var o = new HashSet<String>(); o.addAll(l); return o; });
            op("other.containsAll", l -> List.of("a", "b", "c").containsAll(l)); op("other.removeAll", l -> { var o = new ArrayList<>(List.of("a", "z")); o.removeAll(l); return o; });
            op("other.equals", l -> new ArrayList<>(List.of("a", "b", "c", "b")).equals(l)); op("List.of.equals", l -> List.of("a", "b", "c", "b").equals(l));
            op("String.join", l -> String.join(",", l));
            op("Collections.max", l -> Collections.max(l)); op("Collections.min", l -> Collections.min(l)); op("Collections.frequency", l -> Collections.frequency(l, "b"));
            act("Collections.sort", l -> Collections.sort(l)); act("Collections.reverse", l -> Collections.reverse(l)); act("Collections.swap", l -> Collections.swap(l, 0, 1));
            act("Collections.rotate", l -> Collections.rotate(l, 1)); act("Collections.shuffle", l -> Collections.shuffle(l, new Random(1))); act("Collections.fill", l -> Collections.fill(l, "f"));
            op("Collections.binarySearch", l -> Collections.binarySearch(l, "b")); op("Collections.addAll", l -> Collections.addAll(l, "x", "y"));
            op("Collections.unmodifiableList", l -> Collections.unmodifiableList(l).toString()); op("Collections.synchronizedList", l -> Collections.synchronizedList(l).remove("b"));
            op("Collections.disjoint", l -> Collections.disjoint(l, List.of("q")));
        }

        static class Arg extends AbstractList<String> {
            final List<String> d;
            Arg(String... s) { d = Arrays.asList(s); }
            public int size() { H.c("arg.size"); return d.size(); }
            public boolean isEmpty() { H.c("arg.isEmpty"); return d.isEmpty(); }
            public String get(int i) { H.c("arg.get"); return d.get(i); }
            public boolean contains(Object o) { H.c("arg.contains"); return d.contains(o); }
            public Iterator<String> iterator() { H.c("arg.iterator"); return d.iterator(); }
            public ListIterator<String> listIterator() { H.c("arg.listIterator"); return d.listIterator(); }
            public Object[] toArray() { H.c("arg.toArray"); return d.toArray(); }
            public <T> T[] toArray(T[] t) { H.c("arg.toArray(t)"); return d.toArray(t); }
        }
        static void argumentOps() {
            for (var args : new String[][] {{}, {"b"}, {"q", null}, {"a", "b", "c", "b"}}) {
                var n = Arrays.toString(args);
                op("addAll " + n, l -> l.addAll(new Arg(args))); op("addAll@1 " + n, l -> l.addAll(1, new Arg(args)));
                op("removeAll " + n, l -> l.removeAll(new Arg(args))); op("retainAll " + n, l -> l.retainAll(new Arg(args)));
                op("containsAll " + n, l -> l.containsAll(new Arg(args))); op("equals " + n, l -> l.equals(new Arg(args)));
            }
            op("remove null", l -> { l.add(null); return l.remove(null); }); op("searches null", l -> { l.add(null); return "" + l.indexOf(null) + l.lastIndexOf(null) + l.contains(null); });
            act("nulls", l -> { l.add(null); l.set(0, null); l.add(1, null); var i = l.listIterator(); i.next(); i.set(null); i.add(null); });
            op("toArray(big)", l -> Arrays.toString(l.toArray(new String[] {"z", "z", "z", "z", "z", "z"})));
        }

        static { ops(); argumentOps(); }
    }

    static class P_LinkedList {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class LinkedListS extends java.util.LinkedList<String> {
            LinkedListS() {}
            @Override public boolean add(String p0) { H.c("add(Object)"); return super.add(p0); }
            @Override public void add(int p0, String p1) { H.c("add(int,Object)"); super.add(p0, p1); }
            @Override public boolean addAll(java.util.Collection<? extends String> p0) { H.c("addAll(Collection)"); return super.addAll(p0); }
            @Override public boolean addAll(int p0, java.util.Collection<? extends String> p1) { H.c("addAll(int,Collection)"); return super.addAll(p0, p1); }
            @Override public void addFirst(String p0) { H.c("addFirst(Object)"); super.addFirst(p0); }
            @Override public void addLast(String p0) { H.c("addLast(Object)"); super.addLast(p0); }
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public boolean offer(String p0) { H.c("offer(Object)"); return super.offer(p0); }
            @Override public boolean offerFirst(String p0) { H.c("offerFirst(Object)"); return super.offerFirst(p0); }
            @Override public boolean offerLast(String p0) { H.c("offerLast(Object)"); return super.offerLast(p0); }
            @Override public String poll() { H.c("poll()"); return super.poll(); }
            @Override public String pollFirst() { H.c("pollFirst()"); return super.pollFirst(); }
            @Override public String pollLast() { H.c("pollLast()"); return super.pollLast(); }
            @Override public String pop() { H.c("pop()"); return super.pop(); }
            @Override public void push(String p0) { H.c("push(Object)"); super.push(p0); }
            @Override public String remove() { H.c("remove()"); return super.remove(); }
            @Override public boolean remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public String remove(int p0) { H.c("remove(int)"); return super.remove(p0); }
            @Override public boolean removeAll(java.util.Collection<?> p0) { H.c("removeAll(Collection)"); return super.removeAll(p0); }
            @Override public String removeFirst() { H.c("removeFirst()"); return super.removeFirst(); }
            @Override public boolean removeFirstOccurrence(java.lang.Object p0) { H.c("removeFirstOccurrence(Object)"); return super.removeFirstOccurrence(p0); }
            @Override public boolean removeIf(java.util.function.Predicate<? super String> p0) { H.c("removeIf(Predicate)"); return super.removeIf(p0); }
            @Override public String removeLast() { H.c("removeLast()"); return super.removeLast(); }
            @Override public boolean removeLastOccurrence(java.lang.Object p0) { H.c("removeLastOccurrence(Object)"); return super.removeLastOccurrence(p0); }
            @Override protected void removeRange(int p0, int p1) { H.c("removeRange(int,int)"); super.removeRange(p0, p1); }
            @Override public void replaceAll(java.util.function.UnaryOperator<String> p0) { H.c("replaceAll(UnaryOperator)"); super.replaceAll(p0); }
            @Override public boolean retainAll(java.util.Collection<?> p0) { H.c("retainAll(Collection)"); return super.retainAll(p0); }
            @Override public String set(int p0, String p1) { H.c("set(int,Object)"); return super.set(p0, p1); }
            @Override public void sort(java.util.Comparator<? super String> p0) { H.c("sort(Comparator)"); super.sort(p0); }
        }
        static class Holder {
            final List<String> view;
            Holder(List<String> l, int how) { view = how == 1 ? l.reversed() : l.subList(1, l.size()); }
        }
        static void run() throws Exception {
            for (boolean full : new boolean[] {true, false}) {
                Supplier<LinkedListS> base = () -> { var c = new LinkedListS(); if (full) Collections.addAll(c, "a", "b", "c", "b"); return c; };
                var tag = "LinkedListS " + (full ? "full" : "empty");
                H.run(tag + " list", ListOps.ops, () -> base.get(), l -> Arrays.toString(l.toArray()));
                H.run(tag + " rev", ListOps.ops, () -> new Holder(base.get(), 1).view, l -> Arrays.toString(l.toArray()));
                if (full) H.run(tag + " sub", ListOps.ops, () -> new Holder(base.get(), 2).view, l -> Arrays.toString(l.toArray()));
            }
            var queue = new Ops.Ops_<LinkedListS>(); Ops.queue(queue);
            var deque = new Ops.Ops_<LinkedListS>(); Ops.deque(deque);
            for (boolean full : new boolean[] {true, false}) {
                Supplier<LinkedListS> make = () -> { var c = new LinkedListS(); if (full) Collections.addAll(c, "a", "b", "c", "b"); return c; };
                var tag = "LinkedListS " + (full ? "full" : "empty");
                H.run(tag, queue, make, c -> Arrays.toString(c.toArray()));
                H.run(tag, deque, make, c -> Arrays.toString(c.toArray()));
            }
        }
    }

    static class P_Vector {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class VectorS extends java.util.Vector<String> {
            VectorS() {}
            @Override public boolean add(String p0) { H.c("add(Object)"); return super.add(p0); }
            @Override public void add(int p0, String p1) { H.c("add(int,Object)"); super.add(p0, p1); }
            @Override public boolean addAll(java.util.Collection<? extends String> p0) { H.c("addAll(Collection)"); return super.addAll(p0); }
            @Override public boolean addAll(int p0, java.util.Collection<? extends String> p1) { H.c("addAll(int,Collection)"); return super.addAll(p0, p1); }
            @Override public void addElement(String p0) { H.c("addElement(Object)"); super.addElement(p0); }
            @Override public void addFirst(String p0) { H.c("addFirst(Object)"); super.addFirst(p0); }
            @Override public void addLast(String p0) { H.c("addLast(Object)"); super.addLast(p0); }
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public void ensureCapacity(int p0) { H.c("ensureCapacity(int)"); super.ensureCapacity(p0); }
            @Override public void insertElementAt(String p0, int p1) { H.c("insertElementAt(Object,int)"); super.insertElementAt(p0, p1); }
            @Override public boolean remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public String remove(int p0) { H.c("remove(int)"); return super.remove(p0); }
            @Override public boolean removeAll(java.util.Collection<?> p0) { H.c("removeAll(Collection)"); return super.removeAll(p0); }
            @Override public void removeAllElements() { H.c("removeAllElements()"); super.removeAllElements(); }
            @Override public boolean removeElement(java.lang.Object p0) { H.c("removeElement(Object)"); return super.removeElement(p0); }
            @Override public void removeElementAt(int p0) { H.c("removeElementAt(int)"); super.removeElementAt(p0); }
            @Override public String removeFirst() { H.c("removeFirst()"); return super.removeFirst(); }
            @Override public boolean removeIf(java.util.function.Predicate<? super String> p0) { H.c("removeIf(Predicate)"); return super.removeIf(p0); }
            @Override public String removeLast() { H.c("removeLast()"); return super.removeLast(); }
            @Override protected void removeRange(int p0, int p1) { H.c("removeRange(int,int)"); super.removeRange(p0, p1); }
            @Override public void replaceAll(java.util.function.UnaryOperator<String> p0) { H.c("replaceAll(UnaryOperator)"); super.replaceAll(p0); }
            @Override public boolean retainAll(java.util.Collection<?> p0) { H.c("retainAll(Collection)"); return super.retainAll(p0); }
            @Override public String set(int p0, String p1) { H.c("set(int,Object)"); return super.set(p0, p1); }
            @Override public void setElementAt(String p0, int p1) { H.c("setElementAt(Object,int)"); super.setElementAt(p0, p1); }
            @Override public void setSize(int p0) { H.c("setSize(int)"); super.setSize(p0); }
            @Override public void sort(java.util.Comparator<? super String> p0) { H.c("sort(Comparator)"); super.sort(p0); }
            @Override public void trimToSize() { H.c("trimToSize()"); super.trimToSize(); }
        }
        static class Holder {
            final List<String> view;
            Holder(List<String> l, int how) { view = how == 1 ? l.reversed() : l.subList(1, l.size()); }
        }
        static void run() throws Exception {
            for (boolean full : new boolean[] {true, false}) {
                Supplier<VectorS> base = () -> { var c = new VectorS(); if (full) Collections.addAll(c, "a", "b", "c", "b"); return c; };
                var tag = "VectorS " + (full ? "full" : "empty");
                H.run(tag + " list", ListOps.ops, () -> base.get(), l -> Arrays.toString(l.toArray()));
                H.run(tag + " rev", ListOps.ops, () -> new Holder(base.get(), 1).view, l -> Arrays.toString(l.toArray()));
                if (full) H.run(tag + " sub", ListOps.ops, () -> new Holder(base.get(), 2).view, l -> Arrays.toString(l.toArray()));
            }
            var legacy = new Ops.Ops_<VectorS>();
            legacy.act("addElement", v -> v.addElement("x")); legacy.act("insertElementAt", v -> v.insertElementAt("x", 1)); legacy.op("removeElement", v -> v.removeElement("b")); legacy.op("removeElement none", v -> v.removeElement("q"));
            legacy.act("removeAllElements", v -> v.removeAllElements()); legacy.act("removeElementAt", v -> v.removeElementAt(1)); legacy.act("setElementAt", v -> v.setElementAt("x", 1));
            legacy.op("elementAt", v -> v.elementAt(1)); legacy.op("firstElement", v -> v.firstElement()); legacy.op("lastElement", v -> v.lastElement());
            legacy.op("copyInto", v -> { var a = new Object[9]; v.copyInto(a); return Arrays.toString(a); }); legacy.op("elements", v -> Collections.list(v.elements()));
            legacy.act("setSize grow", v -> v.setSize(6)); legacy.act("setSize shrink", v -> v.setSize(1)); legacy.op("capacity", v -> v.capacity()); legacy.act("trimToSize", v -> v.trimToSize()); legacy.act("ensureCapacity", v -> v.ensureCapacity(40));
            legacy.op("indexOf from", v -> v.indexOf("b", 2)); legacy.op("lastIndexOf from", v -> v.lastIndexOf("b", 2)); legacy.op("clone", v -> v.clone().getClass().getSimpleName());
            for (boolean full : new boolean[] {true, false}) {
                H.run("VectorS " + (full ? "full" : "empty") + " legacy", legacy, () -> { var v = new VectorS(); if (full) Collections.addAll(v, "a", "b", "c", "b"); return v; }, v -> Arrays.toString(v.toArray()));
            }
        }
    }

    static class P_Stack {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class StackS extends java.util.Stack<String> {
            StackS() {}
            @Override public boolean add(String p0) { H.c("add(Object)"); return super.add(p0); }
            @Override public void add(int p0, String p1) { H.c("add(int,Object)"); super.add(p0, p1); }
            @Override public boolean addAll(java.util.Collection<? extends String> p0) { H.c("addAll(Collection)"); return super.addAll(p0); }
            @Override public boolean addAll(int p0, java.util.Collection<? extends String> p1) { H.c("addAll(int,Collection)"); return super.addAll(p0, p1); }
            @Override public void addElement(String p0) { H.c("addElement(Object)"); super.addElement(p0); }
            @Override public void addFirst(String p0) { H.c("addFirst(Object)"); super.addFirst(p0); }
            @Override public void addLast(String p0) { H.c("addLast(Object)"); super.addLast(p0); }
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public void ensureCapacity(int p0) { H.c("ensureCapacity(int)"); super.ensureCapacity(p0); }
            @Override public void insertElementAt(String p0, int p1) { H.c("insertElementAt(Object,int)"); super.insertElementAt(p0, p1); }
            @Override public String pop() { H.c("pop()"); return super.pop(); }
            @Override public String push(String p0) { H.c("push(Object)"); return super.push(p0); }
            @Override public boolean remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public String remove(int p0) { H.c("remove(int)"); return super.remove(p0); }
            @Override public boolean removeAll(java.util.Collection<?> p0) { H.c("removeAll(Collection)"); return super.removeAll(p0); }
            @Override public void removeAllElements() { H.c("removeAllElements()"); super.removeAllElements(); }
            @Override public boolean removeElement(java.lang.Object p0) { H.c("removeElement(Object)"); return super.removeElement(p0); }
            @Override public void removeElementAt(int p0) { H.c("removeElementAt(int)"); super.removeElementAt(p0); }
            @Override public String removeFirst() { H.c("removeFirst()"); return super.removeFirst(); }
            @Override public boolean removeIf(java.util.function.Predicate<? super String> p0) { H.c("removeIf(Predicate)"); return super.removeIf(p0); }
            @Override public String removeLast() { H.c("removeLast()"); return super.removeLast(); }
            @Override protected void removeRange(int p0, int p1) { H.c("removeRange(int,int)"); super.removeRange(p0, p1); }
            @Override public void replaceAll(java.util.function.UnaryOperator<String> p0) { H.c("replaceAll(UnaryOperator)"); super.replaceAll(p0); }
            @Override public boolean retainAll(java.util.Collection<?> p0) { H.c("retainAll(Collection)"); return super.retainAll(p0); }
            @Override public String set(int p0, String p1) { H.c("set(int,Object)"); return super.set(p0, p1); }
            @Override public void setElementAt(String p0, int p1) { H.c("setElementAt(Object,int)"); super.setElementAt(p0, p1); }
            @Override public void setSize(int p0) { H.c("setSize(int)"); super.setSize(p0); }
            @Override public void sort(java.util.Comparator<? super String> p0) { H.c("sort(Comparator)"); super.sort(p0); }
            @Override public void trimToSize() { H.c("trimToSize()"); super.trimToSize(); }
        }
        static class Holder {
            final List<String> view;
            Holder(List<String> l, int how) { view = how == 1 ? l.reversed() : l.subList(1, l.size()); }
        }
        static void run() throws Exception {
            for (boolean full : new boolean[] {true, false}) {
                Supplier<StackS> base = () -> { var c = new StackS(); if (full) Collections.addAll(c, "a", "b", "c", "b"); return c; };
                var tag = "StackS " + (full ? "full" : "empty");
                H.run(tag + " list", ListOps.ops, () -> base.get(), l -> Arrays.toString(l.toArray()));
                H.run(tag + " rev", ListOps.ops, () -> new Holder(base.get(), 1).view, l -> Arrays.toString(l.toArray()));
                if (full) H.run(tag + " sub", ListOps.ops, () -> new Holder(base.get(), 2).view, l -> Arrays.toString(l.toArray()));
            }
            var legacy = new Ops.Ops_<StackS>();
            legacy.act("addElement", v -> v.addElement("x")); legacy.act("insertElementAt", v -> v.insertElementAt("x", 1)); legacy.op("removeElement", v -> v.removeElement("b")); legacy.op("removeElement none", v -> v.removeElement("q"));
            legacy.act("removeAllElements", v -> v.removeAllElements()); legacy.act("removeElementAt", v -> v.removeElementAt(1)); legacy.act("setElementAt", v -> v.setElementAt("x", 1));
            legacy.op("elementAt", v -> v.elementAt(1)); legacy.op("firstElement", v -> v.firstElement()); legacy.op("lastElement", v -> v.lastElement());
            legacy.op("copyInto", v -> { var a = new Object[9]; v.copyInto(a); return Arrays.toString(a); }); legacy.op("elements", v -> Collections.list(v.elements()));
            legacy.act("setSize grow", v -> v.setSize(6)); legacy.act("setSize shrink", v -> v.setSize(1)); legacy.op("capacity", v -> v.capacity()); legacy.act("trimToSize", v -> v.trimToSize()); legacy.act("ensureCapacity", v -> v.ensureCapacity(40));
            legacy.op("indexOf from", v -> v.indexOf("b", 2)); legacy.op("lastIndexOf from", v -> v.lastIndexOf("b", 2)); legacy.op("clone", v -> v.clone().getClass().getSimpleName());
            legacy.op("push", v -> v.push("x")); legacy.op("pop", v -> v.pop()); legacy.op("peek", v -> v.peek()); legacy.op("empty", v -> v.empty()); legacy.op("search", v -> v.search("b")); legacy.op("search none", v -> v.search("q"));
            for (boolean full : new boolean[] {true, false}) {
                H.run("StackS " + (full ? "full" : "empty") + " legacy", legacy, () -> { var v = new StackS(); if (full) Collections.addAll(v, "a", "b", "c", "b"); return v; }, v -> Arrays.toString(v.toArray()));
            }
        }
    }

    static class P_AbstractList {
        @SuppressWarnings({"unchecked", "deprecation", "removal"})
        static class AbstractListS extends java.util.AbstractList<String> {
            final ArrayList<String> d = new ArrayList<>();
            AbstractListS() {}
            @Override public String get(int i) { return d.get(i); }
            @Override public int size() { return d.size(); }
            @Override public String set(int i, String e) { H.c("set(int,Object)"); return d.set(i, e); }
            @Override public void add(int i, String e) { H.c("add(int,Object)"); d.add(i, e); modCount++; }
            @Override public String remove(int i) { H.c("remove(int)"); var r = d.remove(i); modCount++; return r; }
            @Override public boolean add(String p0) { H.c("add(Object)"); return super.add(p0); }
            @Override public boolean addAll(java.util.Collection<? extends String> p0) { H.c("addAll(Collection)"); return super.addAll(p0); }
            @Override public boolean addAll(int p0, java.util.Collection<? extends String> p1) { H.c("addAll(int,Collection)"); return super.addAll(p0, p1); }
            @Override public void addFirst(String p0) { H.c("addFirst(Object)"); super.addFirst(p0); }
            @Override public void addLast(String p0) { H.c("addLast(Object)"); super.addLast(p0); }
            @Override public void clear() { H.c("clear()"); super.clear(); }
            @Override public boolean remove(java.lang.Object p0) { H.c("remove(Object)"); return super.remove(p0); }
            @Override public boolean removeAll(java.util.Collection<?> p0) { H.c("removeAll(Collection)"); return super.removeAll(p0); }
            @Override public String removeFirst() { H.c("removeFirst()"); return super.removeFirst(); }
            @Override public boolean removeIf(java.util.function.Predicate<? super String> p0) { H.c("removeIf(Predicate)"); return super.removeIf(p0); }
            @Override public String removeLast() { H.c("removeLast()"); return super.removeLast(); }
            @Override protected void removeRange(int p0, int p1) { H.c("removeRange(int,int)"); super.removeRange(p0, p1); }
            @Override public void replaceAll(java.util.function.UnaryOperator<String> p0) { H.c("replaceAll(UnaryOperator)"); super.replaceAll(p0); }
            @Override public boolean retainAll(java.util.Collection<?> p0) { H.c("retainAll(Collection)"); return super.retainAll(p0); }
            @Override public void sort(java.util.Comparator<? super String> p0) { H.c("sort(Comparator)"); super.sort(p0); }
        }
        static class Holder {
            final List<String> view;
            Holder(List<String> l, int how) { view = how == 1 ? l.reversed() : l.subList(1, l.size()); }
        }
        static void run() throws Exception {
            for (boolean full : new boolean[] {true, false}) {
                Supplier<AbstractListS> base = () -> { var c = new AbstractListS(); if (full) Collections.addAll(c, "a", "b", "c", "b"); return c; };
                var tag = "AbstractListS " + (full ? "full" : "empty");
                H.run(tag + " list", ListOps.ops, () -> base.get(), l -> Arrays.toString(l.toArray()));
                H.run(tag + " rev", ListOps.ops, () -> new Holder(base.get(), 1).view, l -> Arrays.toString(l.toArray()));
                if (full) H.run(tag + " sub", ListOps.ops, () -> new Holder(base.get(), 2).view, l -> Arrays.toString(l.toArray()));
            }
        }
    }

    // Implementation requirements of AbstractList and AbstractCollection.
    static class Required extends AbstractList<String> {
        final ArrayList<String> d = new ArrayList<>(List.of("a", "b", "c", "d"));
        final StringBuilder calls = new StringBuilder();
        @Override public String get(int i) { return d.get(i); }
        @Override public int size() { return d.size(); }
        @Override public void add(int i, String e) { calls.append(" add(").append(i).append(')'); d.add(i, e); modCount++; }
        @Override public String remove(int i) { calls.append(" remove(").append(i).append(')'); modCount++; return d.remove(i); }
        @Override protected void removeRange(int from, int to) { calls.append(" removeRange(" + from + "," + to + ")"); super.removeRange(from, to); }
        @Override public ListIterator<String> listIterator(int i) { calls.append(" listIterator(").append(i).append(')'); return super.listIterator(i); }
    }

    static void asked(String name, Consumer<Required> call) {
        var list = new Required();
        call.accept(list);
        System.out.println(name + ":" + list.calls + " | " + list.d);
    }

    static void documented() {
        asked("add", l -> l.add("x"));
        asked("addAll(int)", l -> l.addAll(1, List.of("x", "y")));
        asked("clear", l -> l.clear());
        asked("subList.clear", l -> l.subList(1, 3).clear());
        asked("removeRange", l -> l.removeRange(1, 3));
        asked("addAll", l -> l.addAll(List.of("x", "y")));
    }

    public static void main(String[] args) throws Exception {
        P_LinkedList.run();
        P_Vector.run();
        P_Stack.run();
        P_AbstractList.run();
        documented();
    }
}
