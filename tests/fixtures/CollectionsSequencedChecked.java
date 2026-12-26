import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Queue;
import java.util.RandomAccess;
import java.util.SequencedCollection;
import java.util.SequencedMap;
import java.util.SequencedSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * unmodifiableSequencedCollection, unmodifiableSequencedSet, checkedNavigableSet and
 * checkedNavigableMap: every refused call, the exceptions, the views they hand out and their
 * wrapping.
 */
public class CollectionsSequencedChecked {
    static void t(String label, Supplier<Object> action) {
        try {
            System.out.println(label + " -> " + action.get());
        } catch (Throwable e) {
            System.out.println(label + " !! " + e.getClass().getName()
                    + (e instanceof NullPointerException ? "" : ": " + e.getMessage()));
        }
    }

    static NavigableMap<Integer, String> freshMap() { return Collections.checkedNavigableMap(new TreeMap<>(Map.of(1,"a",2,"b",3,"c")), Integer.class, String.class); }
    static NavigableSet<Integer> freshSet() { return Collections.checkedNavigableSet(new TreeSet<>(List.of(1,2,3,4)), Integer.class); }
    static void run(String name, Supplier<SequencedCollection<Integer>> mk, boolean set) {
        System.out.println("== " + name);
        SequencedCollection<Integer> c = mk.get();
        SequencedCollection<Integer> u = set ? Collections.unmodifiableSequencedSet((SequencedSet<Integer>)(Object)c) : Collections.unmodifiableSequencedCollection(c);
        SequencedCollection<Integer> e = mk.get(); e.clear();
        SequencedCollection<Integer> ue = set ? Collections.unmodifiableSequencedSet((SequencedSet<Integer>)(Object)e) : Collections.unmodifiableSequencedCollection(e);
        for (var p : List.of(Map.entry("filled", u), Map.entry("empty", ue))) {
            String n = p.getKey(); SequencedCollection<Integer> v = p.getValue();
            t(n+" toString", () -> v.toString());
            t(n+" equals self", () -> v.equals(v));
            t(n+" equals under", () -> v.equals(n.equals("filled")?c:e));
            t(n+" under equals", () -> (n.equals("filled")?c:e).equals(v));
            t(n+" hashCode", () -> v.hashCode() == (n.equals("filled")?c:e).hashCode());
            t(n+" size", () -> v.size() + " " + v.isEmpty());
            t(n+" getFirst", () -> v.getFirst());
            t(n+" getLast", () -> v.getLast());
            t(n+" removeFirst", () -> v.removeFirst());
            t(n+" removeLast", () -> v.removeLast());
            t(n+" addFirst", () -> {v.addFirst(1); return 0;});
            t(n+" addLast", () -> {v.addLast(1); return 0;});
            t(n+" add", () -> v.add(1));
            t(n+" addAll", () -> v.addAll(List.of(1)));
            t(n+" addAll empty", () -> v.addAll(List.of()));
            t(n+" remove", () -> v.remove(1));
            t(n+" remove absent", () -> v.remove(100));
            t(n+" removeAll", () -> v.removeAll(List.of(1)));
            t(n+" removeAll empty", () -> v.removeAll(List.of()));
            t(n+" retainAll", () -> v.retainAll(List.of(1)));
            t(n+" removeIf", () -> v.removeIf(x->false));
            t(n+" removeIf all", () -> v.removeIf(x->true));
            t(n+" removeIf null", () -> v.removeIf(null));
            t(n+" clear", () -> {v.clear(); return 0;});
            t(n+" contains", () -> v.contains(1) + " " + v.containsAll(List.of(1)));
            t(n+" toArray", () -> v.toArray().length + " " + v.toArray(new Integer[0]).length + " " + v.toArray(Integer[]::new).length);
            t(n+" iterator.remove", () -> { var i = v.iterator(); if (i.hasNext()) i.next(); i.remove(); return 0;});
            t(n+" iterator.remove fresh", () -> { var i = v.iterator(); i.remove(); return 0;});
            t(n+" iterator.next", () -> { var i = v.iterator(); i.next(); return i.next();});
            t(n+" iterator.forEachRemaining", () -> { var i = v.iterator(); int[] k={0}; i.forEachRemaining(x->k[0]++); return k[0];});
            t(n+" stream", () -> v.stream().count() + " " + v.parallelStream().count());
            t(n+" spliterator", () -> v.spliterator().characteristics() + " " + v.spliterator().estimateSize());
            t(n+" forEach", () -> { int[] k={0}; v.forEach(x->k[0]++); return k[0];});
            t(n+" reversed", () -> v.reversed());
            t(n+" reversed.class", () -> (v.reversed() instanceof SequencedSet) + " " + (v.reversed() instanceof SortedSet) + " "+ (v.reversed() instanceof NavigableSet)+ " " + (v.reversed() instanceof List)+ " " + (v.reversed() instanceof Deque) + " " + (v instanceof SequencedSet)+ " " + (v instanceof SortedSet) + " " + (v instanceof List) + " " + (v instanceof Set) + " " + (v instanceof RandomAccess));
            t(n+" reversed.reversed", () -> v.reversed().reversed());
            t(n+" reversed.getFirst", () -> v.reversed().getFirst());
            t(n+" reversed.removeFirst", () -> v.reversed().removeFirst());
            t(n+" reversed.addFirst", () -> {v.reversed().addFirst(1); return 0;});
            t(n+" reversed.add", () -> v.reversed().add(1));
            t(n+" reversed.clear", () -> {v.reversed().clear(); return 0;});
            t(n+" reversed.iterator.remove", () -> { var i = v.reversed().iterator(); if (i.hasNext()) i.next(); i.remove(); return 0;});
            t(n+" reversed equals", () -> v.reversed().equals(v.reversed()) + " " + v.reversed().equals(c.reversed()));
            t(n+" reversed hashCode", () -> v.reversed().hashCode() == c.reversed().hashCode());
            t(n+" reversed toString", () -> v.reversed().toString());
            t(n+" reversed size", () -> v.reversed().size());
        }
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void wrappersOfSequenced() {

        run("ArrayList col", () -> new ArrayList<>(List.of(1,2,3)), false);
        run("LinkedList col", () -> new LinkedList<>(List.of(1,2,3)), false);
        run("ArrayDeque col", () -> new ArrayDeque<>(List.of(1,2,3)), false);
        run("LinkedHashSet col", () -> new LinkedHashSet<>(List.of(1,2,3)), false);
        run("TreeSet col", () -> new TreeSet<>(List.of(1,2,3)), false);
        run("LinkedHashSet set", () -> new LinkedHashSet<>(List.of(1,2,3)), true);
        run("TreeSet set", () -> new TreeSet<>(List.of(1,2,3)), true);
        t("null col", () -> Collections.unmodifiableSequencedCollection(null));
        t("null set", () -> Collections.unmodifiableSequencedSet(null));
        t("nest", () -> { var u = Collections.unmodifiableSequencedSet(new LinkedHashSet<>(List.of(1))); return Collections.unmodifiableSequencedSet(u) == u; });
        t("nest2", () -> { var u = Collections.unmodifiableSequencedCollection(new ArrayList<>(List.of(1))); return Collections.unmodifiableSequencedCollection(u) == u; });
        t("reversed identity", () -> { var u = Collections.unmodifiableSequencedCollection(new ArrayList<>(List.of(1))); return u.reversed() == u.reversed(); });
        t("live", () -> { var l = new ArrayList<>(List.of(1)); var u = Collections.unmodifiableSequencedCollection(l); l.add(2); return u + " " + u.reversed(); });
        t("col equals set", () -> { var l = new LinkedHashSet<>(List.of(1)); var u = Collections.unmodifiableSequencedCollection(l); var u2 = Collections.unmodifiableSequencedCollection(l); return u.equals(u2) + " " + u.equals(l) + " " + (u.hashCode()==System.identityHashCode(u)); });
        t("col equals list", () -> { var l = new ArrayList<>(List.of(1)); var u = Collections.unmodifiableSequencedCollection(l); return u.equals(l) + " " + l.equals(u) + " " + (u.hashCode()==System.identityHashCode(u)); });
        t("set equals", () -> { var l = new LinkedHashSet<>(List.of(1)); var u = Collections.unmodifiableSequencedSet(l); return u.equals(l) + " " + l.equals(u) + " " + u.hashCode() + " " + u.equals(Set.of(1)) + " " + Set.of(1).equals(u); });
        t("sorted set under set", () -> { var l = new TreeSet<>(List.of(3,1,2)); var u = Collections.unmodifiableSequencedSet(l); return u + " " + u.reversed() + " " + u.getFirst() + " " + u.getLast() + " " + u.reversed().getFirst(); });
        t("comparator not leaked", () -> { var l = new TreeSet<>(List.of(3,1,2)); var u = Collections.unmodifiableSequencedSet(l); return (u instanceof SortedSet); });
        t("deque col mutators", () -> { var l = new ArrayDeque<>(List.of(3,1,2)); var u = Collections.unmodifiableSequencedCollection(l); return u + " " + u.reversed() + " " + (u instanceof Deque) + " " + (u instanceof Queue); });
        t("list col list view", () -> { var l = new ArrayList<>(List.of(3,1,2)); var u = Collections.unmodifiableSequencedCollection(l); return (u instanceof List) + " " + (u instanceof RandomAccess); });
        t("stream toList", () -> Collections.unmodifiableSequencedCollection(new ArrayList<>(List.of(3,1,2))).stream().toList());
        t("list of set chars", () -> { var l = new LinkedHashSet<>(List.of(3,1,2)); return Collections.unmodifiableSequencedSet(l).spliterator().characteristics() + " " + l.spliterator().characteristics() + " " + Collections.unmodifiableSequencedCollection(l).spliterator().characteristics()+ " "+ Collections.unmodifiableSet(l).spliterator().characteristics(); });
        t("iter hasNext", () -> { var l = new LinkedHashSet<>(List.of(3,1,2)); var it = Collections.unmodifiableSequencedSet(l).iterator(); return it.hasNext() + " " + it.next() + " " + it.hasNext(); });
        t("list arg replaced", () -> { var l = new ArrayList<>(List.of(3,1,2)); var u = Collections.unmodifiableSequencedCollection(l); u.reversed().forEach(x->{}); return Collections.unmodifiableSequencedCollection(l.reversed()).reversed(); });

    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void sortedMapViews() {
        var map = Collections.unmodifiableSortedMap(new TreeMap<Integer, String>());
        var keys = map.sequencedKeySet();
        var entries = map.sequencedEntrySet();
        var values = map.sequencedValues();
        rewrapped("uss(sorted keys)", keys, Collections.unmodifiableSequencedSet(keys));
        rewrapped("uss(sorted keys reversed)", keys.reversed(),
                Collections.unmodifiableSequencedSet(keys.reversed()));
        rewrapped("uss(sorted entries)", entries, Collections.unmodifiableSequencedSet(entries));
        rewrapped("usc(sorted values)", values, Collections.unmodifiableSequencedCollection(values));
    }
    static void rewrapped(String n, SequencedCollection<?> view, SequencedCollection<?> wrapper) {
        t(n + " same", () -> wrapper == view);
        t(n + " removeFirst", () -> wrapper.removeFirst());
        t(n + " removeLast", () -> wrapper.removeLast());
        t(n + " reversed removeFirst", () -> wrapper.reversed().removeFirst());
        t(n + " reversed removeLast", () -> wrapper.reversed().removeLast());
    }
    static void identities() {

        var lhs = new LinkedHashSet<>(List.of(1,2));
        var uc = Collections.unmodifiableCollection(lhs);
        var us = Collections.unmodifiableSet(lhs);
        var ul = Collections.unmodifiableList(new ArrayList<>(List.of(1)));
        var um = Collections.unmodifiableMap(new HashMap<>());
        var usm = Collections.unmodifiableSequencedMap(new LinkedHashMap<>());
        var uss = Collections.unmodifiableSequencedSet(lhs);
        var usc = Collections.unmodifiableSequencedCollection(lhs);
        t("uss(uss)", () -> Collections.unmodifiableSequencedSet(uss) == uss);
        t("usc(usc)", () -> Collections.unmodifiableSequencedCollection(usc) == usc);
        t("usc(uss)", () -> Collections.unmodifiableSequencedCollection(uss) == uss);
        t("uc(usc)", () -> Collections.unmodifiableCollection(usc) == usc);
        t("uc(uss)", () -> Collections.unmodifiableCollection(uss) == uss);
        t("us(uss)", () -> Collections.unmodifiableSet(uss) == uss);
        t("usc(ul)", () -> Collections.unmodifiableSequencedCollection(ul) == ul);
        t("usc(immutable list)", () -> { var l = List.of(1); return Collections.unmodifiableSequencedCollection(l) == l;});
        t("uss(uss.reversed)", () -> { var r = uss.reversed(); return Collections.unmodifiableSequencedSet(r) == r; });
        t("usc(usc.reversed)", () -> { var r = usc.reversed(); return Collections.unmodifiableSequencedCollection(r) == r; });
        t("uss(unmodSortedSet)", () -> { var s = Collections.unmodifiableSortedSet(new TreeSet<>(List.of(1))); return Collections.unmodifiableSequencedSet(s) == s;});
        t("checked(checked)", () -> { var c = Collections.checkedSet(new HashSet<Integer>(), Integer.class); return Collections.checkedSet(c, Integer.class) == c;});
        t("checkedNavSet(checkedNavSet)", () -> { var c = Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class); return Collections.checkedNavigableSet(c, Integer.class) == c;});
        t("checkedNavMap(checkedNavMap)", () -> { var c = Collections.checkedNavigableMap(new TreeMap<Integer,Integer>(), Integer.class, Integer.class); return Collections.checkedNavigableMap(c, Integer.class, Integer.class) == c;});

    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void checkedMapPuts() {

        NavigableMap<Integer,String> tm = new TreeMap<>(Map.of(1,"a",2,"b",3,"c"));
        NavigableMap<Integer,String> m = Collections.checkedNavigableMap(tm, Integer.class, String.class);
        Map raw = m;
        t("put badkey", () -> raw.put("x", "v"));
        t("put badval", () -> raw.put(9, 5));
        t("put null val", () -> raw.put(9, null));
        t("put null key", () -> raw.put(null, "v"));
        t("putIfAbsent badval", () -> raw.putIfAbsent(7, 5));
        t("putIfAbsent existing badval", () -> raw.putIfAbsent(1, 5));
        t("putIfAbsent badkey", () -> raw.putIfAbsent("k", "v"));
        t("merge badval", () -> raw.merge(1, 5, (x,y)->x));
        t("merge badkey", () -> raw.merge("k", "v", (x,y)->x));
        t("compute badval", () -> ((Map)m).compute(1, (k,v)->5));
        t("compute badkey", () -> ((Map)m).compute("k", (k,v)->"x"));
        t("computeIfAbsent bad", () -> ((Map)m).computeIfAbsent(8, k->5));
        t("computeIfAbsent badkey", () -> ((Map)m).computeIfAbsent("q", k->"s"));
        t("computeIfPresent bad", () -> ((Map)m).computeIfPresent(1, (k,v)->5));
        t("replace bad", () -> raw.replace(1, 5));
        t("replace badkey", () -> raw.replace("k", "v"));
        t("replace3 badnew", () -> raw.replace(1, "a", 5));
        t("replaceAll bad", () -> { ((Map)m).replaceAll((k,v)->5); return m; });
        System.out.println(tm);
        t("putAll bad", () -> { Map x = new LinkedHashMap(); x.put(8,"h"); x.put("z","q"); raw.putAll(x); return null;});
        System.out.println(tm);
        t("entry setValue bad", () -> { Map.Entry e = m.entrySet().iterator().next(); return e.setValue(5); });
        t("firstEntry setValue", () -> m.firstEntry().setValue("q"));
        t("firstEntry setValue bad", () -> ((Map.Entry)m.firstEntry()).setValue(5));
        t("floorEntry", () -> m.floorEntry(2));
        t("pollFirstEntry", () -> m.pollFirstEntry());
        t("navigableKeySet", () -> ((Set)m.navigableKeySet()).add("x"));
        t("navigableKeySet2", () -> ((Set)m.navigableKeySet()).add(5));
        t("descendingKeySet", () -> ((Set)m.descendingKeySet()).add("x"));
        t("keySet add", () -> ((Set)m.keySet()).add("x"));
        t("values add", () -> ((Collection)m.values()).add(5));
        t("values add2", () -> ((Collection)m.values()).add("x"));
        t("entrySet add", () -> ((Set)m.entrySet()).add(Map.entry(1,"x")));
        t("entrySet add bad", () -> ((Set)m.entrySet()).add(Map.entry("a",5)));
        t("entrySet add bad val", () -> ((Set)m.entrySet()).add(Map.entry(8,5)));
        t("entrySet addAll", () -> ((Set)m.entrySet()).addAll(List.of(Map.entry(8,5))));
        t("descendingMap", () -> ((Map)m.descendingMap()).put("x", "y"));
        t("descendingMap2", () -> ((Map)m.descendingMap()).put(1, 5));
        t("subMap2", () -> ((Map)m.subMap(1, 3)).put("x", "y"));
        t("subMap4", () -> ((Map)m.subMap(1, true, 3, true)).put(1, 5));
        t("headMap", () -> ((Map)m.headMap(3)).put(1, 5));
        t("headMap2", () -> ((Map)m.headMap(3, true)).put(1, 5));
        t("tailMap", () -> ((Map)m.tailMap(1)).put(1, 5));
        t("tailMap2", () -> ((Map)m.tailMap(1, false)).put(1, 5));
        t("reversed", () -> ((Map)m.reversed()).put(1, 5));
        t("reversed class nav", () -> m.reversed() instanceof NavigableMap);
        t("sequencedKeySet", () -> ((Set)m.sequencedKeySet()).add("x"));
        t("sequencedValues", () -> ((Collection)m.sequencedValues()).add(5));
        t("sequencedEntrySet", () -> ((Set)m.sequencedEntrySet()).add(Map.entry(8,5)));
        t("putFirst", () -> m.putFirst(0, "z"));
        t("putLast", () -> m.putLast(10, "z"));
        t("putFirst bad", () -> ((SequencedMap)m).putFirst("a", 5));
        t("subMap fromKey > toKey", () -> m.subMap(3, 1));
        t("equals", () -> m.equals(tm) + " " + tm.equals(m) + " " + m.hashCode() + " " + m);
        t("comparator", () -> m.comparator());
        t("firstKey on empty", () -> Collections.checkedNavigableMap(new TreeMap<Integer,String>(), Integer.class, String.class).firstKey());
        t("firstEntry on empty", () -> Collections.checkedNavigableMap(new TreeMap<Integer,String>(), Integer.class, String.class).firstEntry());
        t("null map", () -> Collections.checkedNavigableMap(null, Integer.class, String.class));
        t("null keyType", () -> Collections.checkedNavigableMap(tm, null, String.class));
        t("null valType", () -> Collections.checkedNavigableMap(tm, Integer.class, null));
        t("primitive type", () -> ((Map)Collections.checkedNavigableMap(new TreeMap<Integer,String>(), int.class, String.class)).put(1, "x"));
        t("Number type put", () -> ((Map)Collections.checkedNavigableMap((NavigableMap)new TreeMap<Integer,String>(), (Class)Number.class, String.class)).put(1, "x"));
        t("array type", () -> ((Map)Collections.checkedNavigableMap((NavigableMap)new TreeMap<Object,Object>(), (Class)int[].class, String.class)).put("1", "x"));
        t("iterator remove", () -> { Iterator i = m.entrySet().iterator(); i.next(); i.remove(); return tm; });

    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void checkedMapViews() {

        NavigableMap<Integer,String> m = freshMap();
        Map raw = m;
        t("put both bad", () -> raw.put("x", 5));
        t("putIfAbsent both bad", () -> raw.putIfAbsent("x", 5));
        t("merge both bad", () -> raw.merge("x", 5, (p,q)->p));
        t("merge badval existing", () -> raw.merge(1, 5, (p,q)->p));
        t("merge null value", () -> raw.merge(1, null, (p,q)->p));
        t("merge null fn", () -> raw.merge(1, "z", null));
        t("merge fn bad", () -> raw.merge(1, "z", (BiFunction)(p,q)->5));
        t("merge fn bad absent key", () -> raw.merge(8, "z", (BiFunction)(p,q)->5));
        t("merge fn null", () -> { raw.merge(1, "z", (BiFunction)(p,q)->null); return m; });
        m.put(1, "a");
        t("merge fn not called absent", () -> raw.merge(9, "z", (BiFunction)(p,q)->{throw new IllegalStateException();}));
        t("compute badkey fn bad", () -> raw.compute("k", (BiFunction)(k,v)->5));
        t("compute fn null missing", () -> raw.compute(77, (BiFunction)(k,v)->null));
        t("compute fn called?", () -> raw.compute("k", (BiFunction)(k,v)->{System.out.print("[called]");return "x";}));
        t("computeIfAbsent key present fn bad", () -> raw.computeIfAbsent(1, k->5));
        t("computeIfAbsent absent fn bad", () -> raw.computeIfAbsent(55, k->5));
        t("computeIfAbsent absent fn null", () -> raw.computeIfAbsent(56, k->null));
        t("computeIfPresent absent fn bad", () -> raw.computeIfPresent(57, (BiFunction)(k,v)->5));
        t("computeIfPresent badkey", () -> raw.computeIfPresent("k", (BiFunction)(k,v)->"z"));
        t("replace absent bad val", () -> raw.replace(88, 5));
        t("replace3 badold", () -> raw.replace(1, 5, "z"));
        t("replace3 badkey", () -> raw.replace("k", "a", "z"));
        t("replace3 badnew absent", () -> raw.replace(88, "a", 5));
        t("replace3 all bad", () -> raw.replace("k", 5, 6));
        t("remove badkey", () -> raw.remove("k"));
        t("remove2 badkey", () -> raw.remove("k", "a"));
        t("get badkey", () -> raw.get("k"));
        t("containsKey badkey", () -> raw.containsKey("k"));
        t("putAll empty", () -> { raw.putAll(Map.of()); return m; });
        t("putAll ok", () -> { raw.putAll(Map.of(10, "j")); return m; });
        t("putAll bad val second", () -> { Map x = new LinkedHashMap(); x.put(11,"h"); x.put(12, 5); raw.putAll(x); return null;});
        System.out.println(m);
        t("putAll null", () -> { raw.putAll(null); return null;});
        t("replaceAll second bad", () -> { int[] n = {0}; raw.replaceAll((BiFunction)(k,v)-> n[0]++ == 0 ? "Q" : 5); return m;});
        System.out.println(m);
        t("replaceAll ok", () -> { m.replaceAll((k,v)->v+"!"); return m;});
        t("replaceAll null fn", () -> { m.replaceAll(null); return m;});
        t("forEach", () -> { StringBuilder sb = new StringBuilder(); m.forEach((k,v)->sb.append(k).append(v)); return sb;});
        t("entry equals/hash/toString", () -> { Map.Entry e = m.firstEntry(); return e + " " + e.hashCode() + " " + e.equals(Map.entry(1,"a!")) + " " + Map.entry(1,"a!").equals(e)+ " " + e.getKey()+e.getValue(); });
        t("lastEntry setValue", () -> m.lastEntry().setValue("q"));
        t("entrySet iter setValue", () -> { Map.Entry e = m.entrySet().iterator().next(); e.setValue("ok"); return m;});
        t("entrySet contains", () -> m.entrySet().contains(Map.entry(2,"ok")));
        t("map forEach entry", () -> { String[] s = {null}; m.forEach((k,v)->s[0]="called"); return s[0];});
        t("entrySet equals", () -> m.entrySet().equals(new TreeMap<>(m).entrySet()) + " " + m.entrySet().hashCode() + " " + m.entrySet());
        t("entrySet removeIf", () -> m.entrySet().removeIf(e->e.getKey()==2) + " " + m);
        t("entrySet remove", () -> m.entrySet().remove(Map.entry(3,"c")) + " " + m);
        t("keySet == keySet", () -> m.keySet() == m.keySet());
        t("navigableKeySet == ", () -> m.navigableKeySet() == m.navigableKeySet());
        t("values == ", () -> m.values() == m.values());
        t("entrySet == ", () -> m.entrySet() == m.entrySet());
        t("descendingMap == ", () -> m.descendingMap() == m.descendingMap());
        t("keySet instanceof Navigable", () -> (m.keySet() instanceof NavigableSet) + " " + (m.keySet() instanceof SortedSet));
        t("entrySet instanceof Sorted", () -> (m.entrySet() instanceof SequencedSet) + " " + (m.entrySet() instanceof SortedSet) );
        t("sequencedKeySet reversed add", () -> ((Set)m.sequencedKeySet().reversed()).add("s"));
        t("keySet subSet add", () -> ((Set)m.navigableKeySet().subSet(1, 4)).add("s"));
        t("keySet descendingSet add", () -> ((Set)m.navigableKeySet().descendingSet()).add("s"));
        t("keySet add ok", () -> m.navigableKeySet().add(100));
        t("pollFirstEntry", () -> m.pollFirstEntry());
        t("pollLastEntry", () -> m.pollLastEntry());
        t("pollFirstEntry empty", () -> freshMap().headMap(0).pollFirstEntry());
        t("clear", () -> { m.clear(); return m; });
        t("pollFirstEntry empty2", () -> m.pollFirstEntry());
        t("firstEntry empty", () -> m.firstEntry());
        t("sequencedKeySet empty removeFirst", () -> m.sequencedKeySet().removeFirst());
        t("sequencedKeySet empty getFirst", () -> m.sequencedKeySet().getFirst());
        t("sequencedKeySet empty reversed getFirst", () -> m.sequencedKeySet().reversed().getFirst());
        t("sequencedValues empty removeFirst", () -> m.sequencedValues().removeFirst());
        t("sequencedEntrySet empty removeFirst", () -> m.sequencedEntrySet().removeFirst());
        t("sequencedEntrySet empty getFirst", () -> m.sequencedEntrySet().getFirst());
        t("sequencedEntrySet empty addFirst", () -> {m.sequencedEntrySet().addFirst(Map.entry(1,"a")); return 1;});
        t("navigableKeySet empty pollFirst", () -> m.navigableKeySet().pollFirst());
        t("navigableKeySet empty first", () -> m.navigableKeySet().first());
        t("navigableKeySet empty removeFirst", () -> m.navigableKeySet().removeFirst());
        t("navigableKeySet empty getFirst", () -> m.navigableKeySet().getFirst());
        t("navigableKeySet empty addFirst", () -> { m.navigableKeySet().addFirst(1); return 1;});
        t("navigableKeySet empty addFirst bad", () -> { ((NavigableSet)m.navigableKeySet()).addFirst("x"); return 1;});

    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void checkedSets() {

        NavigableSet<Integer> s = freshSet();
        Set raw = s;
        t("add bad", () -> raw.add("x"));
        t("add null", () -> raw.add(null));
        t("addAll bad", () -> raw.addAll(List.of(9, "x")));
        t("addAll", () -> s + " " + raw.addAll(List.of(9, 10)));
        t("addAll null", () -> raw.addAll(null));
        t("addAll empty", () -> raw.addAll(List.of()));
        t("addAll with null", () -> raw.addAll(Arrays.asList(12, null)));
        t("remove bad", () -> raw.remove("x"));
        t("contains bad", () -> raw.contains("x"));
        t("ceiling bad", () -> s.ceiling((Integer)(Object)"x"));
        t("first/last", () -> s.first() + " " + s.last() + " " + s.getFirst() + " " + s.getLast());
        t("addFirst", () -> { s.addFirst(0); return 1;});
        t("addLast", () -> { s.addLast(99); return 1;});
        t("addFirst bad", () -> { ((NavigableSet)s).addFirst("x"); return 1;});
        t("headSet add bad", () -> ((Set)s.headSet(3)).add("x"));
        t("headSet add out of range", () -> s.headSet(3).add(5));
        t("headSet add ok", () -> s.headSet(3).add(0) + " " + s);
        t("headSet2 add bad", () -> ((Set)s.headSet(3, true)).add("x"));
        t("tailSet add bad", () -> ((Set)s.tailSet(3)).add("x"));
        t("tailSet2 add bad", () -> ((Set)s.tailSet(3, false)).add("x"));
        t("subSet add bad", () -> ((Set)s.subSet(1, 3)).add("x"));
        t("subSet4 add bad", () -> ((Set)s.subSet(1, true, 3, true)).add("x"));
        t("descendingSet add bad", () -> ((Set)s.descendingSet()).add("x"));
        t("reversed add bad", () -> ((Set)s.reversed()).add("x"));
        t("reversed instanceof", () -> (s.reversed() instanceof NavigableSet) + " " + s.reversed());
        t("headSet instanceof", () -> (s.headSet(3) instanceof NavigableSet) + " " + (s.headSet(3) instanceof SortedSet));
        t("subSet4 instanceof", () -> (s.subSet(1,true,3,true) instanceof NavigableSet));
        t("headSet2 instanceof", () -> (s.headSet(3,true) instanceof NavigableSet));
        t("descendingSet instanceof", () -> (s.descendingSet() instanceof NavigableSet));
        t("headSet iterator remove", () -> { Iterator i = s.headSet(3).iterator(); i.next(); i.remove(); return s;});
        t("pollFirst", () -> s.pollFirst() + " " + s);
        t("pollLast", () -> s.pollLast() + " " + s);
        t("removeFirst", () -> s.removeFirst() + " " + s);
        t("removeLast", () -> s.removeLast() + " " + s);
        t("equals", () -> s.equals(new TreeSet<>(s)) + " " + new TreeSet<>(s).equals(s) + " " + s.hashCode() + " " + s + " " + s.equals(s) + " " + s.comparator());
        t("removeIf", () -> s.removeIf(x->x>4) + " " + s);
        t("stream", () -> s.stream().toList());
        t("spliterator", () -> s.spliterator().characteristics() + " " + new TreeSet<>(s).spliterator().characteristics());
        t("toArray", () -> Arrays.toString(s.toArray()) + Arrays.toString(s.toArray(new Integer[0])));
        t("toArray bad type", () -> Arrays.toString(s.toArray(new String[0])));
        t("toArray gen", () -> Arrays.toString(s.toArray(Integer[]::new)));
        t("forEach", () -> { StringBuilder sb = new StringBuilder(); s.forEach(sb::append); return sb;});
        t("retainAll", () -> s.retainAll(List.of(2)) + " " + s);
        t("removeAll", () -> s.removeAll(List.of(2)) + " " + s);
        t("containsAll", () -> s.containsAll(List.of(2)));
        t("empty ops", () -> { NavigableSet<Integer> e = Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class); return e.pollFirst() + " " + e.pollLast() + " " + e.lower(1) + " " + e + " " + e.isEmpty();});
        t("empty first", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class).first());
        t("empty last", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class).last());
        t("empty getFirst", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class).getFirst());
        t("empty getLast", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class).getLast());
        t("empty removeFirst", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class).removeFirst());
        t("empty removeLast", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class).removeLast());
        t("empty addFirst", () -> {Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class).addFirst(1); return 1;});
        t("empty reversed removeFirst", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(), Integer.class).reversed().removeFirst());
        t("null set", () -> Collections.checkedNavigableSet(null, Integer.class));
        t("null type", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(), null));
        t("null type nonempty", () -> Collections.checkedNavigableSet(new TreeSet<Integer>(List.of(1)), null));
        t("subSet reversed range", () -> s.subSet(5, 1));
        t("subSet reversed range 4", () -> s.subSet(5, true, 1, true));
        t("nested wrap", () -> Collections.checkedNavigableSet(s, Integer.class) + " " + Collections.checkedNavigableSet(s, Integer.class).equals(s));
        t("wrong type set wrapped", () -> { NavigableSet r = new TreeSet(); r.add(1); NavigableSet c = Collections.checkedNavigableSet(r, (Class)String.class); return c + " " + c.add("a");});
        t("wrong type set wrapped2", () -> { NavigableSet r = new TreeSet(); r.add(1); NavigableSet c = Collections.checkedNavigableSet(r, (Class)String.class); return c.add("a");});
        t("wrong type set wrapped3", () -> { NavigableSet r = new TreeSet(); NavigableSet c = Collections.checkedNavigableSet(r, (Class)String.class); return c.add(1);});
        t("primitive type", () -> { NavigableSet c = Collections.checkedNavigableSet(new TreeSet<Integer>(), (Class)int.class); return c.add(1);});
        t("comparator set", () -> { NavigableSet<String> c = Collections.checkedNavigableSet(new TreeSet<String>(Comparator.reverseOrder()), String.class); c.add("a"); c.add("b"); return c + " " + (c.comparator() != null) + " " + c.first() + " " + c.reversed();});
        t("checkedNavigableSet toString of view", () -> s.headSet(3) + " " + s.descendingSet());
        t("view hashCode", () -> s.headSet(3).hashCode() + " " + s.headSet(3).equals(Set.of(0, 1, 2)));
        t("clear", () -> { s.clear(); return s + " " + s.size();});
        t("pollFirst on cleared", () -> s.pollFirst());

    }

    static String kinds(Object view) {
        return (view instanceof NavigableSet ? "navigable set " : "") + (view instanceof SortedSet ? "sorted set " : "")
                + (view instanceof NavigableMap ? "navigable map " : "") + (view instanceof SortedMap ? "sorted map " : "")
                + (view instanceof SequencedSet ? "sequenced set " : "") + (view instanceof SequencedMap ? "sequenced map" : "");
    }

    static void viewKinds() {
        NavigableSet<Integer> s = Collections.checkedNavigableSet(new TreeSet<>(List.of(1, 2, 3)), Integer.class);
        NavigableMap<Integer, String> m = Collections.checkedNavigableMap(new TreeMap<>(Map.of(1, "a", 2, "b")),
                Integer.class, String.class);
        System.out.println("set " + kinds(s) + "| reversed " + kinds(s.reversed()) + "| descending " + kinds(s.descendingSet())
                + "| head " + kinds(s.headSet(2)) + "| head2 " + kinds(s.headSet(2, true)) + "| tail " + kinds(s.tailSet(2))
                + "| tail2 " + kinds(s.tailSet(2, true)) + "| sub " + kinds(s.subSet(1, 3)) + "| sub4 " + kinds(s.subSet(1, true, 3, true)));
        System.out.println("map " + kinds(m) + "| reversed " + kinds(m.reversed()) + "| descending " + kinds(m.descendingMap())
                + "| head " + kinds(m.headMap(2)) + "| head2 " + kinds(m.headMap(2, true)) + "| tail " + kinds(m.tailMap(1))
                + "| tail2 " + kinds(m.tailMap(1, false)) + "| sub " + kinds(m.subMap(1, 2)) + "| sub4 " + kinds(m.subMap(1, true, 2, true)));
        System.out.println("keys " + kinds(m.keySet()) + "| navigable " + kinds(m.navigableKeySet()) + "| descending "
                + kinds(m.descendingKeySet()) + "| sequenced " + kinds(m.sequencedKeySet()) + "| entries " + kinds(m.entrySet())
                + "| values " + kinds(m.values()));
        System.out.println(s.headSet(3).add(0) + " " + m.headMap(2).put(0, "z") + " " + s + " " + m);
        System.out.println(s.reversed().reversed() + " " + m.reversed().reversed() + " " + s.descendingSet().first() + " " + m.descendingMap().firstKey());
        Set<Integer> keys = m.keySet();
        System.out.println(keys.remove(0) + " " + m + " " + m.descendingKeySet().pollFirst() + " " + m);
    }

    public static void main(String[] args) {
        wrappersOfSequenced();
        identities();
        sortedMapViews();
        checkedMapPuts();
        checkedMapViews();
        checkedSets();
        viewKinds();
    }
}
