import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/** checkedSortedSet and checkedSortedMap: their checks, views and calls on the wrapped one. */
public class CollectionsCheckedSorted {
    static final List<String> LOG = new ArrayList<>();

    static void log(String call) {
        LOG.add(call);
    }

    /** What {@code set.toArray(array)} returns, without the calls it makes in the log. */
    static <T> T[] given(Collection<?> set, T[] array) {
        try {
            return set.toArray(array);
        } finally {
            LOG.clear();
        }
    }

    static void t(String label, Supplier<Object> action) {
        LOG.clear();
        String result;
        try {
            result = String.valueOf(action.get());
        } catch (ClassCastException e) {
            // The messages of a failed comparison name classes and loaders; ours are the wrappers'.
            String message = e.getMessage();
            result = "!! CCE" + (message.startsWith("Attempt") ? ": " + message : "");
        } catch (IllegalArgumentException | IllegalStateException | NullPointerException
                | UnsupportedOperationException | NoSuchElementException | ArrayStoreException
                | ConcurrentModificationException e) {
            result = "!! " + e.getClass().getSimpleName();
        }
        System.out.println(label + " -> " + result + " " + LOG);
    }

    static Object run(Runnable action) {
        action.run();
        return "ok";
    }

    static class LoggedSet implements SortedSet<Integer> {
        final SortedSet<Integer> in;
        LoggedSet(SortedSet<Integer> in) { this.in = in; }
        public int size() { log("size"); return in.size(); }
        public boolean isEmpty() { log("isEmpty"); return in.isEmpty(); }
        public boolean contains(Object o) { log("contains " + o); return in.contains(o); }
        public Iterator<Integer> iterator() { log("iterator"); return in.iterator(); }
        public Object[] toArray() { log("toArray"); return in.toArray(); }
        public <T> T[] toArray(T[] a) { log("toArray(T[])"); return in.toArray(a); }
        public <T> T[] toArray(IntFunction<T[]> f) { log("toArray(f)"); return in.toArray(f); }
        public boolean add(Integer e) { log("add " + e); return in.add(e); }
        public boolean remove(Object o) { log("remove " + o); return in.remove(o); }
        public boolean containsAll(Collection<?> c) { log("containsAll " + c); return in.containsAll(c); }
        public boolean addAll(Collection<? extends Integer> c) { log("addAll " + c); return in.addAll(c); }
        public boolean removeAll(Collection<?> c) { log("removeAll " + c); return in.removeAll(c); }
        public boolean retainAll(Collection<?> c) { log("retainAll " + c); return in.retainAll(c); }
        public boolean removeIf(Predicate<? super Integer> p) { log("removeIf"); return in.removeIf(p); }
        public void clear() { log("clear"); in.clear(); }
        public void forEach(Consumer<? super Integer> a) { log("forEach"); in.forEach(a); }
        public Spliterator<Integer> spliterator() { log("spliterator"); return in.spliterator(); }
        public Stream<Integer> stream() { log("stream"); return in.stream(); }
        public Stream<Integer> parallelStream() { log("parallelStream"); return in.parallelStream(); }
        @Override public boolean equals(Object o) { log("equals"); return in.equals(o); }
        @Override public int hashCode() { log("hashCode"); return in.hashCode(); }
        @Override public String toString() { log("toString"); return in.toString(); }

        public Comparator<? super Integer> comparator() { log("comparator"); return in.comparator(); }
        public Integer first() { log("first"); return in.first(); }
        public Integer last() { log("last"); return in.last(); }
        public SortedSet<Integer> headSet(Integer to) { log("headSet " + to); return new LoggedSet(in.headSet(to)); }
        public SortedSet<Integer> tailSet(Integer from) { log("tailSet " + from); return new LoggedSet(in.tailSet(from)); }
        public SortedSet<Integer> subSet(Integer from, Integer to) { log("subSet " + from + " " + to); return new LoggedSet(in.subSet(from, to)); }
    }

    static class LoggedMap implements SortedMap<Integer, String> {
        final SortedMap<Integer, String> in;
        LoggedMap(SortedMap<Integer, String> in) { this.in = in; }
        public int size() { log("size"); return in.size(); }
        public boolean isEmpty() { log("isEmpty"); return in.isEmpty(); }
        public boolean containsKey(Object k) { log("containsKey " + k); return in.containsKey(k); }
        public boolean containsValue(Object v) { log("containsValue " + v); return in.containsValue(v); }
        public String get(Object k) { log("get " + k); return in.get(k); }
        public String getOrDefault(Object k, String d) { log("getOrDefault"); return in.getOrDefault(k, d); }
        public String put(Integer k, String v) { log("put " + k + " " + v); return in.put(k, v); }
        public String remove(Object k) { log("remove " + k); return in.remove(k); }
        public boolean remove(Object k, Object v) { log("remove " + k + " " + v); return in.remove(k, v); }
        public void putAll(Map<? extends Integer, ? extends String> m) { log("putAll"); in.putAll(m); }
        public void clear() { log("clear"); in.clear(); }
        public String putIfAbsent(Integer k, String v) { log("putIfAbsent " + k + " " + v); return in.putIfAbsent(k, v); }
        public String replace(Integer k, String v) { log("replace " + k + " " + v); return in.replace(k, v); }
        public boolean replace(Integer k, String o, String v) { log("replace " + k + " " + o + " " + v); return in.replace(k, o, v); }
        public void replaceAll(BiFunction<? super Integer, ? super String, ? extends String> f) { log("replaceAll"); in.replaceAll(f); }
        public void forEach(BiConsumer<? super Integer, ? super String> a) { log("forEach"); in.forEach(a); }
        public String compute(Integer k, BiFunction<? super Integer, ? super String, ? extends String> f) { log("compute " + k); return in.compute(k, f); }
        public String computeIfAbsent(Integer k, Function<? super Integer, ? extends String> f) { log("computeIfAbsent " + k); return in.computeIfAbsent(k, f); }
        public String computeIfPresent(Integer k, BiFunction<? super Integer, ? super String, ? extends String> f) { log("computeIfPresent " + k); return in.computeIfPresent(k, f); }
        public String merge(Integer k, String v, BiFunction<? super String, ? super String, ? extends String> f) { log("merge " + k + " " + v); return in.merge(k, v, f); }
        public Comparator<? super Integer> comparator() { log("comparator"); return in.comparator(); }
        public Integer firstKey() { log("firstKey"); return in.firstKey(); }
        public Integer lastKey() { log("lastKey"); return in.lastKey(); }
        public SortedMap<Integer, String> headMap(Integer to) { log("headMap " + to); return new LoggedMap(in.headMap(to)); }
        public SortedMap<Integer, String> tailMap(Integer from) { log("tailMap " + from); return new LoggedMap(in.tailMap(from)); }
        public SortedMap<Integer, String> subMap(Integer from, Integer to) { log("subMap " + from + " " + to); return new LoggedMap(in.subMap(from, to)); }
        public Set<Integer> keySet() { log("keySet"); return in.keySet(); }
        public Collection<String> values() { log("values"); return in.values(); }
        public Set<Map.Entry<Integer, String>> entrySet() { log("entrySet"); return new LoggedEntries(in.entrySet()); }
        @Override public boolean equals(Object o) { log("equals"); return in.equals(o); }
        @Override public int hashCode() { log("hashCode"); return in.hashCode(); }
        @Override public String toString() { log("toString"); return in.toString(); }
    }

    static class LoggedEntries extends AbstractSet<Map.Entry<Integer, String>> {
        final Set<Map.Entry<Integer, String>> in;
        LoggedEntries(Set<Map.Entry<Integer, String>> in) { this.in = in; }
        public int size() { log("es.size"); return in.size(); }
        public boolean isEmpty() { log("es.isEmpty"); return in.isEmpty(); }
        public void clear() { log("es.clear"); in.clear(); }
        public boolean contains(Object o) { log("es.contains " + o); return in.contains(o); }
        public boolean remove(Object o) { log("es.remove " + o); return in.remove(o); }
        // Which of these a wrapper asks for is documented nowhere, so they log nothing.
        public Object[] toArray() { return in.toArray(); }
        public <T> T[] toArray(T[] a) { return in.toArray(a); }
        public int hashCode() { log("es.hashCode"); return in.hashCode(); }
        public String toString() { log("es.toString"); return in.toString(); }
        public Iterator<Map.Entry<Integer, String>> iterator() {
            log("es.iterator");
            var it = in.iterator();
            return new Iterator<>() {
                public boolean hasNext() { return it.hasNext(); }
                public Map.Entry<Integer, String> next() { log("es.next"); return it.next(); }
                public void remove() { log("es.it.remove"); it.remove(); }
                public void forEachRemaining(Consumer<? super Map.Entry<Integer, String>> a) { log("es.forEachRemaining"); it.forEachRemaining(a); }
            };
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void collection(Supplier<? extends Collection<Integer>> make) {
        t("add", () -> make.get().add(7));
        t("add null", () -> make.get().add(null));
        t("add wrong", () -> ((Collection) make.get()).add("x"));
        t("addAll", () -> make.get().addAll(List.of(7, 8)));
        t("addAll empty", () -> make.get().addAll(List.of()));
        t("addAll wrong", () -> ((Collection) make.get()).addAll(Arrays.asList(7, "x", 2.5)));
        t("addAll null element", () -> make.get().addAll(Arrays.asList(7, null)));
        t("addAll null", () -> make.get().addAll(null));
        t("addAll self", () -> { var c = make.get(); return c.addAll(c); });
        t("remove", () -> make.get().remove((Object) 3));
        t("remove absent", () -> make.get().remove((Object) 30));
        t("remove wrong", () -> make.get().remove("x"));
        t("remove null", () -> make.get().remove((Object) null));
        t("removeAll", () -> make.get().removeAll(List.of(1, 3)));
        t("removeAll null", () -> make.get().removeAll(null));
        t("retainAll", () -> make.get().retainAll(List.of(1)));
        t("retainAll null", () -> make.get().retainAll(null));
        t("removeIf", () -> make.get().removeIf(x -> x == 1));
        t("removeIf null", () -> make.get().removeIf(null));
        t("clear", () -> run(make.get()::clear));
        t("size", () -> make.get().size());
        t("isEmpty", () -> make.get().isEmpty());
        t("contains", () -> make.get().contains(3));
        t("contains wrong", () -> make.get().contains("x"));
        t("containsAll", () -> make.get().containsAll(List.of(1, 3)));
        t("containsAll null", () -> make.get().containsAll(null));
        t("toArray", () -> Arrays.toString(make.get().toArray()));
        t("toArray array", () -> Arrays.toString(make.get().toArray(new Integer[0])));
        t("toArray function", () -> Arrays.toString(make.get().toArray(Integer[]::new)));
        t("toArray null function", () -> make.get().toArray((IntFunction<Integer[]>) null));
        t("toArray wrong array", () -> Arrays.toString(make.get().toArray(new String[0])));
        t("forEach", () -> { var seen = new ArrayList<>(); make.get().forEach(seen::add); return seen; });
        t("forEach null", () -> run(() -> make.get().forEach(null)));
        t("iterator", () -> { var seen = new ArrayList<>(); make.get().iterator().forEachRemaining(seen::add); return seen; });
        t("iterator remove", () -> { var c = make.get(); var i = c.iterator(); i.next(); i.remove(); return c.size(); });
        t("spliterator", () -> { var s = make.get().spliterator(); var seen = new ArrayList<>(); s.tryAdvance(seen::add); s.forEachRemaining(seen::add); return seen; });
        t("characteristics", () -> make.get().spliterator().characteristics());
        t("stream", () -> make.get().stream().map(x -> x * 2).toList());
        t("parallelStream", () -> make.get().parallelStream().count());
        t("toString", () -> make.get().toString());
        t("hashCode of the elements", () -> { var c = make.get(); return c.hashCode(); });
        t("equals self", () -> { var c = make.get(); return c.equals(c); });
        t("equals other", () -> make.get().equals(make.get()));
        t("equals null", () -> make.get().equals(null));
    }

    static SortedSet<Integer> set(List<Integer> start) {
        return Collections.checkedSortedSet(new LoggedSet(new TreeSet<>(start)), Integer.class);
    }

    static SortedMap<Integer, String> map(List<Integer> start) {
        var tree = new TreeMap<Integer, String>();
        for (int i : start) {
            tree.put(i, "v" + i);
        }
        return Collections.checkedSortedMap(new LoggedMap(tree), Integer.class, String.class);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void sets(List<Integer> start) {
        collection(() -> set(start));
        t("comparator", () -> set(start).comparator());
        t("first", () -> set(start).first());
        t("last", () -> set(start).last());
        t("getFirst", () -> set(start).getFirst());
        t("getLast", () -> set(start).getLast());
        t("removeFirst", () -> set(start).removeFirst());
        t("removeLast", () -> set(start).removeLast());
        t("addFirst", () -> run(() -> set(start).addFirst(2)));
        t("addLast wrong", () -> run(() -> ((SortedSet) set(start)).addLast("x")));
        List<Supplier<SortedSet<Integer>>> views = List.of(
                () -> set(start).headSet(4), () -> set(start).tailSet(2), () -> set(start).subSet(2, 6),
                () -> set(start).subSet(0, 9).headSet(6).tailSet(2));
        for (var view : views) {
            t("view", () -> view.get().toString());
            t("view add", () -> view.get().add(3));
            t("view add out of range", () -> view.get().add(30));
            t("view add wrong", () -> ((SortedSet) view.get()).add("x"));
            t("view addAll wrong", () -> ((SortedSet) view.get()).addAll(List.of("x")));
            t("view equals", () -> view.get().equals(new TreeSet<>(List.of(3))));
            t("view stream", () -> view.get().stream().toList());
        }
        t("range backwards", () -> set(start).subSet(5, 1));
        t("headSet null", () -> set(start).headSet(null));
        // The reversed view asks the set other things here, so only its answers are printed.
        t("reversed", () -> { var r = set(start).reversed(); var s = r.toString() + r.stream().toList(); LOG.clear(); return s; });
        t("reversed add wrong", () -> { var r = (SortedSet) set(start).reversed(); LOG.clear(); try { return r.add("x"); } finally { LOG.clear(); } });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void maps(List<Integer> start) {
        Supplier<SortedMap<Integer, String>> make = () -> map(start);
        Supplier<SortedMap> raw = () -> map(start);
        Object[][] keys = {{3}, {9}, {null}, {"x"}};
        Object[] values = {"w", null, 2};
        for (Object[] boxed : keys) {
            Object k = boxed[0];
            for (Object v : values) {
                t("put " + k + " " + v, () -> raw.get().put(k, v));
                t("putIfAbsent " + k + " " + v, () -> raw.get().putIfAbsent(k, v));
                t("replace " + k + " " + v, () -> raw.get().replace(k, v));
                t("replace " + k + " old " + v, () -> raw.get().replace(k, v, "n"));
                t("replace " + k + " new " + v, () -> raw.get().replace(k, "v3", v));
                t("merge " + k + " " + v, () -> raw.get().merge(k, v, (a, b) -> "m"));
                t("remove " + k + " " + v, () -> raw.get().remove(k, v));
                // An empty TreeMap takes a null key here otherwise than on the JVM, without any wrapper.
                if (k != null || !start.isEmpty()) {
                    t("compute " + k + " gives " + v, () -> raw.get().compute(k, (a, b) -> v));
                    t("computeIfAbsent " + k + " gives " + v, () -> raw.get().computeIfAbsent(k, a -> v));
                }
                t("computeIfPresent " + k + " gives " + v, () -> raw.get().computeIfPresent(k, (a, b) -> v));
                t("merge " + k + " gives " + v, () -> raw.get().merge(k, "w", (a, b) -> v));
            }
            t("get " + k, () -> raw.get().get(k));
            t("containsKey " + k, () -> raw.get().containsKey(k));
            t("containsValue " + k, () -> raw.get().containsValue(k));
            t("getOrDefault " + k, () -> raw.get().getOrDefault(k, "d"));
            t("remove " + k, () -> raw.get().remove(k));
            t("compute " + k + " null function", () -> raw.get().compute(k, null));
            t("computeIfAbsent " + k + " null function", () -> raw.get().computeIfAbsent(k, null));
            t("computeIfPresent " + k + " null function", () -> raw.get().computeIfPresent(k, null));
            t("merge " + k + " null function", () -> raw.get().merge(k, 2, null));
        }
        t("replaceAll", () -> { var m = make.get(); m.replaceAll((k, v) -> v + k); return m; });
        t("replaceAll wrong", () -> run(() -> raw.get().replaceAll((k, v) -> 2)));
        t("replaceAll null", () -> run(() -> make.get().replaceAll(null)));
        var bad = new LinkedHashMap<Object, Object>();
        bad.put(7, "a");
        bad.put("x", 2);
        t("putAll", () -> run(() -> make.get().putAll(Map.of(7, "g"))));
        t("putAll wrong", () -> run(() -> raw.get().putAll(bad)));
        t("putAll null", () -> run(() -> make.get().putAll(null)));
        t("putFirst", () -> make.get().putFirst(1, "a"));
        t("putLast", () -> make.get().putLast(1, "a"));
        t("clear", () -> run(make.get()::clear));
        t("size", () -> make.get().size());
        t("isEmpty", () -> make.get().isEmpty());
        t("forEach", () -> { var seen = new ArrayList<>(); make.get().forEach((k, v) -> seen.add(k + v)); return seen; });
        t("comparator", () -> make.get().comparator());
        t("firstKey", () -> make.get().firstKey());
        t("lastKey", () -> make.get().lastKey());
        t("firstEntry", () -> make.get().firstEntry());
        t("pollFirstEntry", () -> make.get().pollFirstEntry());
        // These two go through the reversed view, which asks the map other things here.
        t("lastEntry", () -> { var e = make.get().lastEntry(); LOG.clear(); return e; });
        t("pollLastEntry", () -> { var e = make.get().pollLastEntry(); LOG.clear(); return e; });
        t("keySet", () -> make.get().keySet().toString());
        t("keySet add wrong", () -> ((Set) make.get().keySet()).add("x"));
        t("values", () -> make.get().values().toString());
        t("values add wrong", () -> ((Collection) make.get().values()).add(2));
        t("sequencedKeySet", () -> make.get().sequencedKeySet().toString());
        t("sequencedValues", () -> make.get().sequencedValues().toString());
        t("toString", () -> make.get().toString());
        t("hashCode", () -> make.get().hashCode());
        t("equals self", () -> { var m = make.get(); return m.equals(m); });
        t("equals other", () -> make.get().equals(new TreeMap<>(Map.of(1, "v1"))));
        t("equals null", () -> make.get().equals(null));

        List<Supplier<SortedMap<Integer, String>>> views = List.of(
                () -> map(start).headMap(4), () -> map(start).tailMap(2), () -> map(start).subMap(2, 6),
                () -> map(start).subMap(0, 9).headMap(6).tailMap(2));
        for (var view : views) {
            t("view", () -> view.get().toString());
            t("view put", () -> view.get().put(3, "n"));
            t("view put out of range", () -> view.get().put(30, "n"));
            t("view put wrong key", () -> ((SortedMap) view.get()).put("x", "n"));
            t("view put wrong value", () -> ((SortedMap) view.get()).put(30, 2));
            t("view merge wrong", () -> ((SortedMap) view.get()).merge(3, 2, (a, b) -> a));
            t("view setValue wrong", () -> { var i = view.get().entrySet().iterator(); return i.hasNext() ? ((Map.Entry) i.next()).setValue(2) : "none"; });
        }
        t("range backwards", () -> make.get().subMap(5, 1));
        t("headMap null", () -> make.get().headMap(null));
        t("reversed", () -> { var s = make.get().reversed().toString(); LOG.clear(); return s; });
        t("reversed put wrong", () -> { var r = (SortedMap) make.get().reversed(); try { return r.put("x", "n"); } finally { LOG.clear(); } });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void entries(List<Integer> start) {
        Supplier<Set<Map.Entry<Integer, String>>> make = () -> map(start).entrySet();
        Supplier<Set> raw = () -> map(start).entrySet();
        var one = Map.entry(1, "v1");
        t("es same", () -> { var m = map(start); return m.entrySet() == m.entrySet(); });
        t("es size", () -> make.get().size());
        t("es isEmpty", () -> make.get().isEmpty());
        t("es clear", () -> run(make.get()::clear));
        t("es contains", () -> make.get().contains(one));
        t("es contains other", () -> make.get().contains("x"));
        t("es contains null", () -> make.get().contains(null));
        t("es remove", () -> make.get().remove(one));
        t("es remove other", () -> make.get().remove("x"));
        t("es containsAll", () -> make.get().containsAll(List.of(one)));
        t("es removeAll", () -> make.get().removeAll(List.of(one)));
        t("es removeAll empty", () -> make.get().removeAll(List.of()));
        t("es removeAll null", () -> make.get().removeAll(null));
        t("es retainAll", () -> make.get().retainAll(List.of(one)));
        t("es removeIf", () -> make.get().removeIf(e -> e.getKey() == 1));
        t("es removeIf setValue wrong", () -> raw.get().removeIf(e -> ((Map.Entry) e).setValue(2) == null));
        t("es add", () -> make.get().add(one));
        t("es addAll", () -> make.get().addAll(List.of(one)));
        t("es addAll empty", () -> make.get().addAll(List.of()));
        t("es equals", () -> make.get().equals(new HashSet<>(map(start).entrySet())));
        t("es equals smaller", () -> make.get().equals(Set.of()));
        t("es equals list", () -> make.get().equals(List.of()));
        t("es hashCode", () -> make.get().hashCode());
        t("es toString", () -> make.get().toString());
        t("es toArray", () -> Arrays.toString(make.get().toArray()));
        t("es toArray setValue wrong", () -> { var a = make.get().toArray(); return a.length == 0 ? "none" : ((Map.Entry) a[0]).setValue(2); });
        // Which calls toArray(T[]) makes on the map's set is a listed difference, so these show results alone.
        t("es toArray(T[]) setValue wrong", () -> { var a = given(make.get(), new Map.Entry[0]); return a.length == 0 ? "none" : a[0].setValue(2); });
        t("es toArray into a long array", () -> {
            Object[] in = new Object[5];
            Arrays.fill(in, "z");
            Object[] out = given(make.get(), in);
            return (in == out) + Arrays.toString(out);
        });
        t("es toArray wrong array", () -> given(make.get(), new String[0]).length);
        t("es toArray null", () -> make.get().toArray((Object[]) null));
        t("es forEach wrong", () -> run(() -> raw.get().forEach(e -> ((Map.Entry) e).setValue(2))));
        t("es stream wrong", () -> run(() -> raw.get().stream().forEach(e -> ((Map.Entry) e).setValue(2))));
        t("es forEachRemaining wrong", () -> run(() -> raw.get().iterator().forEachRemaining(e -> ((Map.Entry) e).setValue(2))));
        t("es tryAdvance wrong", () -> raw.get().spliterator().tryAdvance(e -> ((Map.Entry) e).setValue(2)));
        t("es characteristics", () -> make.get().spliterator().characteristics());
        t("es estimate", () -> make.get().spliterator().estimateSize());
        t("es stream", () -> make.get().stream().toList());
        t("es iterator remove", () -> { var m = map(start); var i = m.entrySet().iterator(); if (i.hasNext()) { i.next(); i.remove(); } return m; });
        // An argument that writes to what it is compared with gets a checked entry, or none.
        for (String call : List.of("contains", "remove")) {
            t("es hostile " + call, () -> {
                var m = map(start);
                var seen = new ArrayList<Object>();
                Map.Entry<Integer, String> hostile = new AbstractMap.SimpleEntry<>(1, "v1") {
                    @Override public boolean equals(Object o) {
                        seen.add("equals called");
                        return false;
                    }
                };
                boolean answer = call.equals("contains") ? m.entrySet().contains(hostile) : m.entrySet().remove(hostile);
                return answer + " " + seen + " " + m;
            });
        }
        t("entry", () -> {
            var i = make.get().iterator();
            if (!i.hasNext()) {
                return "none";
            }
            var e = i.next();
            return e.getKey() + " " + e.getValue() + " " + e + " " + e.hashCode() + " " + e.equals(one)
                    + e.equals(e) + e.equals("x") + e.equals(null) + " " + e.setValue("s") + e.setValue(null) + e;
        });
    }

    /** A map whose entry set removes by scanning, asking one side whether it equals the other. */
    static class ScannedMap extends LoggedMap {
        final boolean wantedFirst;
        ScannedMap(SortedMap<Integer, String> in, boolean wantedFirst) {
            super(in);
            this.wantedFirst = wantedFirst;
        }
        @Override public Set<Map.Entry<Integer, String>> entrySet() {
            return new LoggedEntries(in.entrySet()) {
                @Override public boolean remove(Object o) {
                    for (var i = in.iterator(); i.hasNext();) {
                        var own = i.next();
                        if (wantedFirst ? o.equals(own) : own.equals(o)) {
                            i.remove();
                            return true;
                        }
                    }
                    return false;
                }
            };
        }
    }

    /** An entry equal as documented, whose equals first tries to store an Integer in the other. */
    static class Writing extends AbstractMap.SimpleEntry<Integer, String> {
        Writing(Integer key, String value) {
            super(key, value);
        }
        @SuppressWarnings("unchecked")
        @Override public boolean equals(Object o) {
            try {
                ((Map.Entry<Object, Object>) o).setValue(2);
            } catch (UnsupportedOperationException | ClassCastException e) {
                // Either refusal keeps the value out.
            }
            return super.equals(o);
        }
        @Override public int hashCode() {
            return super.hashCode();
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void entryRemove() {
        Object[] arguments = {
            null, "a", e("a", "1"), e("a", "2"), e("A", "1"), e("z", "1"), e(null, "1"), e("a", null),
            e("n", null), e(5, "1"), e("a", 5), e(null, null)};
        List<Comparator<String>> orders = Arrays.asList(
                null, String.CASE_INSENSITIVE_ORDER, Comparator.nullsFirst(Comparator.<String>naturalOrder()));
        for (boolean empty : new boolean[] {false, true}) {
            for (Comparator<String> order : orders) {
                for (Object argument : arguments) {
                    t("es remove " + argument, () -> {
                        var tree = new TreeMap<String, String>(order);
                        if (!empty) {
                            tree.put("a", "1");
                            tree.put("n", null);
                        }
                        Set set = Collections.checkedSortedMap(tree, String.class, String.class).entrySet();
                        return set.remove(argument) + " " + tree;
                    });
                }
            }
        }
        for (boolean wantedFirst : new boolean[] {false, true}) {
            for (var argument : List.of(new Writing(3, "v3"), new Writing(3, "x"), new Writing(9, "v9"))) {
                t("es remove scanned " + wantedFirst + " " + argument, () -> {
                    var tree = new TreeMap<Integer, String>(Map.of(1, "v1", 3, "v3"));
                    var m = Collections.checkedSortedMap(new ScannedMap(tree, wantedFirst), Integer.class, String.class);
                    return m.entrySet().remove(argument) + " " + tree;
                });
            }
        }
        for (int key = 1; key <= 7; key++) {
            int k = key;
            t("es remove own " + k, () -> {
                var tree = new TreeMap<Integer, String>();
                for (int i : new int[] {4, 2, 6, 1, 3, 5, 7}) {
                    tree.put(i, "v" + i);
                }
                var set = Collections.checkedSortedMap(tree, Integer.class, String.class).entrySet();
                for (var entry : set) {
                    if (entry.getKey() == k) {
                        return set.remove(entry) + " " + tree;
                    }
                }
                return "none";
            });
        }
    }

    static void entryEquals() {
        var tree = new TreeMap<String, String>(Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER));
        tree.put(null, "0");
        tree.put("a", "1");
        tree.put("n", null);
        var plain = new ArrayList<>(tree.entrySet());
        var checked = new ArrayList<>(
                Collections.checkedSortedMap(tree, String.class, String.class).entrySet());
        var again = new ArrayList<>(
                Collections.checkedSortedMap(tree, String.class, String.class).entrySet());
        for (int i = 0; i < plain.size(); i++) {
            var entry = checked.get(i);
            Object[] arguments = {
                null, "a=1", e(null, "0"), e(null, null), e("a", "1"), e("a", "2"), e("A", "1"),
                e("a", null), e("n", null), e("n", "1"), e(5, "1"), e("a", 5), Map.entry("a", "1"),
                plain.get(i), entry, again.get(i), checked.get((i + 1) % plain.size())};
            for (Object argument : arguments) {
                t("entry equals " + plain.get(i) + " " + argument, () -> {
                    boolean answer = entry.equals(argument);
                    return answer + (answer ? " " + (entry.hashCode() == argument.hashCode()) : "");
                });
            }
        }
        t("entry equals leaves", () -> tree);
        for (String value : List.of("v3", "x")) {
            t("entry equals writing " + value, () -> {
                var numbers = new TreeMap<Integer, String>(Map.of(3, "v3"));
                var m = Collections.checkedSortedMap(numbers, Integer.class, String.class);
                Object held = m.entrySet().iterator().next();
                return held.equals(new Writing(3, value)) + " " + numbers;
            });
        }
    }

    /** A map whose entry set walks in contains, asking one side whether it equals the other. */
    static class WalkedMap extends LoggedMap {
        final boolean wantedFirst;
        WalkedMap(SortedMap<Integer, String> in, boolean wantedFirst) {
            super(in);
            this.wantedFirst = wantedFirst;
        }
        @Override public Set<Map.Entry<Integer, String>> entrySet() {
            return new LoggedEntries(in.entrySet()) {
                @Override public boolean contains(Object o) {
                    for (var own : in) {
                        if (wantedFirst ? o.equals(own) : own.equals(o)) {
                            return true;
                        }
                    }
                    return false;
                }
            };
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void entryContains() {
        Object[] arguments = {
            null, "a", e("a", "1"), e("a", "2"), e("A", "1"), e("z", "1"), e(null, "1"), e("a", null),
            e("n", null), e(5, "1"), e("a", 5), e(null, null)};
        List<Comparator<String>> orders = Arrays.asList(
                null, String.CASE_INSENSITIVE_ORDER, Comparator.nullsFirst(Comparator.<String>naturalOrder()));
        for (boolean empty : new boolean[] {false, true}) {
            for (Comparator<String> order : orders) {
                for (Object argument : arguments) {
                    var tree = new TreeMap<String, String>(order);
                    if (!empty) {
                        tree.put("a", "1");
                        tree.put("n", null);
                    }
                    var map = Collections.checkedSortedMap(tree, String.class, String.class);
                    t("es contains " + argument, () -> ((Set) map.entrySet()).contains(argument));
                    t("es head contains " + argument, () -> ((Set) map.headMap("m").entrySet()).contains(argument));
                }
            }
        }
        for (boolean wantedFirst : new boolean[] {false, true}) {
            for (String value : List.of("v3", "x")) {
                var argument = new Writing(3, value);
                t("es contains walked " + wantedFirst + " " + argument, () -> {
                    var tree = new TreeMap<Integer, String>(Map.of(1, "v1", 3, "v3"));
                    var m = Collections.checkedSortedMap(new WalkedMap(tree, wantedFirst), Integer.class, String.class);
                    boolean answer = m.entrySet().contains(argument);
                    boolean typed = true;
                    for (Object held : (Collection<?>) tree.values()) {
                        typed &= held instanceof String;
                    }
                    return answer + " " + typed;
                });
            }
        }
    }

    static Map.Entry<Object, Object> e(Object key, Object value) {
        return new AbstractMap.SimpleEntry<>(key, value);
    }

    /** A wrapped entry set that logs its calls. */
    static class ArraySet extends AbstractSet<Map.Entry<Integer, String>> {
        final List<Object> held;
        RuntimeException onContains;

        ArraySet(List<Object> held) {
            this.held = held;
        }

        public int size() {
            log("as.size");
            return held.size();
        }

        @SuppressWarnings("unchecked")
        public Iterator<Map.Entry<Integer, String>> iterator() {
            log("as.iterator");
            return (Iterator) held.iterator();
        }

        @Override
        public boolean contains(Object o) {
            log("as.contains " + o);
            if (onContains != null) {
                throw onContains;
            }
            return super.contains(o);
        }
    }

    /** A set to compare with that logs its calls. */
    static class OtherSet extends AbstractSet<Object> {
        final List<Object> held;

        OtherSet(List<Object> held) {
            this.held = held;
        }

        public int size() {
            log("other.size");
            return held.size();
        }

        public Iterator<Object> iterator() {
            log("other.iterator");
            return held.iterator();
        }
    }

    static List<Object> raw(int count) {
        var held = new ArrayList<Object>();
        for (int i = 1; i <= count; i++) {
            held.add(new AbstractMap.SimpleEntry<>(i, "v" + i));
        }
        return held;
    }

    static Set<Map.Entry<Integer, String>> over(ArraySet inner) {
        SortedMap<Integer, String> backing = new TreeMap<>() {
            @Override
            public Set<Map.Entry<Integer, String>> entrySet() {
                return inner;
            }
        };
        return Collections.checkedSortedMap(backing, Integer.class, String.class).entrySet();
    }

    /** The elements, and for each entry whether a wrong value gets into it. */
    @SuppressWarnings("unchecked")
    static String kinds(Object[] array) {
        if (array == null) {
            return "null";
        }
        var out = new StringBuilder(array.getClass().getSimpleName());
        for (Object o : array) {
            out.append(' ').append(o);
            if (o instanceof Map.Entry<?, ?> entry) {
                var writable = (Map.Entry<Object, Object>) entry;
                Object value = writable.getValue();
                try {
                    writable.setValue(2);
                    writable.setValue(value);
                    out.append(":unchecked");
                } catch (ClassCastException e) {
                    out.append(":checked");
                }
            }
        }
        return out.toString();
    }

    static Object[] marked(int length) {
        var array = new Object[length];
        Arrays.fill(array, "z");
        return array;
    }

    static String[] words(int length) {
        var array = new String[length];
        Arrays.fill(array, "z");
        return array;
    }

    static void entryArrays() {
        List<Supplier<Object[]>> callers = List.of(
                () -> marked(0), () -> marked(2), () -> marked(3), () -> marked(5),
                () -> new Map.Entry<?, ?>[0], () -> new Map.Entry<?, ?>[3], () -> new Map.Entry<?, ?>[5],
                () -> words(0), () -> words(2), () -> words(3), () -> words(5), () -> null);
        for (int count : new int[] {0, 1, 3}) {
            for (var make : callers) {
                var tree = new TreeMap<Integer, String>();
                for (int i = 1; i <= count; i++) {
                    tree.put(i, "v" + i);
                }
                var set = Collections.checkedSortedMap(tree, Integer.class, String.class).entrySet();
                Object[] caller = make.get();
                String kind = caller == null ? "null" : caller.getClass().getSimpleName() + " " + caller.length;
                t("es array " + count + " into " + kind, () -> {
                    Object[] out = set.toArray(caller);
                    return (out == caller ? "the caller's " : "another ") + kinds(out);
                });
            }
        }
    }

    static void equality() {
        var same = raw(3);
        List<List<Object>> others = List.of(same, List.of(), raw(2), List.of("a", "b", "c"),
                Arrays.asList(null, null, null));
        for (int count : new int[] {0, 3}) {
            var set = over(new ArraySet(raw(count)));
            t("es equals itself " + count, () -> set.equals(set));
            t("es equals null " + count, () -> set.equals(null));
            t("es equals a list " + count, () -> set.equals(same));
            for (var other : others) {
                t("es equals " + count + " " + other, () -> set.equals(new OtherSet(other)));
            }
        }
        for (RuntimeException thrown : List.of(new ClassCastException("Attempt"), new NullPointerException())) {
            var inner = new ArraySet(raw(3));
            inner.onContains = thrown;
            t("es equals when contains throws " + thrown.getClass().getSimpleName(),
                    () -> over(inner).equals(new OtherSet(same)));
        }
    }

    /** A set that logs how its array is asked for. */
    static class LoggedArraySet extends ArraySet {
        LoggedArraySet(List<Object> held) {
            super(held);
        }

        @Override
        public Object[] toArray() {
            log("as.toArray");
            return held.toArray();
        }
    }

    static void entryArrayRefusals() {
        List<List<Object>> contents = List.of(raw(2), Arrays.asList(raw(1).get(0), null), List.of("no entry"));
        for (List<Object> held : contents) {
            var set = over(new LoggedArraySet(new ArrayList<>(held)));
            t("es toArray " + held, () -> kinds(set.toArray()));
            t("es toArray null " + held, () -> set.toArray((Object[]) null));
            t("es next " + held, () -> {
                var each = set.iterator();
                each.next();
                each.next();
                return "both";
            });
        }
        var tree = new TreeMap<Integer, String>(Map.of(1, "a"));
        var set = Collections.checkedSortedMap(tree, Integer.class, String.class).entrySet();
        t("es toArray own entry type", () -> set.toArray(new AbstractMap.SimpleEntry<?, ?>[0]));
    }

    public static void main(String[] args) {
        for (List<Integer> start : List.of(List.<Integer>of(), List.of(1, 3, 5))) {
            System.out.println("== set " + start);
            sets(start);
            System.out.println("== map " + start);
            maps(start);
            entries(start);
        }
        System.out.println("== entry removal");
        entryRemove();
        System.out.println("== entry equality");
        entryEquals();
        System.out.println("== entry containment");
        entryContains();
        System.out.println("== entry arrays");
        entryArrays();
        entryArrayRefusals();
        equality();
        System.out.println("== arguments");
        t("null set", () -> Collections.checkedSortedSet(null, Integer.class));
        t("null set type", () -> Collections.checkedSortedSet(new TreeSet<Integer>(), null));
        t("null map", () -> Collections.checkedSortedMap(null, Integer.class, String.class));
        t("null key type", () -> Collections.checkedSortedMap(new TreeMap<Integer, String>(), null, String.class));
        t("null value type", () -> Collections.checkedSortedMap(new TreeMap<Integer, String>(), Integer.class, null));
        Comparator<Integer> down = Collections.reverseOrder();
        t("comparator of the set", () -> Collections.checkedSortedSet(new TreeSet<>(down), Integer.class).comparator() == down);
        var s = Collections.checkedSortedSet(new TreeSet<Integer>(), Integer.class);
        var m = Collections.checkedSortedMap(new TreeMap<Integer, String>(), Integer.class, String.class);
        System.out.println((s instanceof NavigableSet) + " " + (m instanceof NavigableMap));
    }
}
