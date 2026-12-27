import java.util.*;
import java.util.function.*;

/**
 * Every way an object enters a checked map or is handed to it, with wrong and null keys and values:
 * each wrapper and its views over maps that hold nothing, right entries and wrong ones. Then the
 * kinds of type a map can be checked for, checked maps in checked maps, and entries kept and set
 * later.
 */
public class CheckedMapEntries {
    static final StringBuilder LOG = new StringBuilder();
    static final Comparator<Object> ANY = (a, b) -> String.valueOf(a).compareTo(String.valueOf(b));

    static String kind(Object o) {
        return o == null ? "null" : o instanceof String ? "'" + o + "'" : o instanceof Integer ? "#" + o : o.getClass().getSimpleName();
    }

    static String dump(Map<?, ?> map) {
        List<String> out = new ArrayList<>();
        for (var e : map.entrySet()) {
            out.add(kind(e.getKey()) + "=" + kind(e.getValue()));
        }
        Collections.sort(out);
        return out.toString();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static Map<Object, Object> backing(String name) {
        Map m = switch (name) {
            case "hash" -> new HashMap<>();
            case "tree" -> new TreeMap<>();
            case "any" -> new TreeMap<>(ANY);
            default -> throw new AssertionError();
        };
        return m;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static Map view(String view, Map<Object, Object> b) {
        Class k = String.class, v = Integer.class;
        return switch (view) {
            case "map" -> Collections.checkedMap(b, k, v);
            case "sorted" -> Collections.checkedSortedMap((SortedMap) b, k, v);
            case "sorted.head" -> Collections.checkedSortedMap((SortedMap) b, k, v).headMap("zz");
            case "sorted.tail" -> Collections.checkedSortedMap((SortedMap) b, k, v).tailMap("");
            case "sorted.sub" -> Collections.checkedSortedMap((SortedMap) b, k, v).subMap("", "zz");
            case "sorted.reversed" -> Collections.checkedSortedMap((SortedMap) b, k, v).reversed();
            case "nav" -> Collections.checkedNavigableMap((NavigableMap) b, k, v);
            case "nav.head" -> Collections.checkedNavigableMap((NavigableMap) b, k, v).headMap("zz", true);
            case "nav.head1" -> Collections.checkedNavigableMap((NavigableMap) b, k, v).headMap("zz");
            case "nav.tail" -> Collections.checkedNavigableMap((NavigableMap) b, k, v).tailMap("", true);
            case "nav.tail1" -> Collections.checkedNavigableMap((NavigableMap) b, k, v).tailMap("");
            case "nav.sub" -> Collections.checkedNavigableMap((NavigableMap) b, k, v).subMap("", true, "zz", true);
            case "nav.sub1" -> Collections.checkedNavigableMap((NavigableMap) b, k, v).subMap("", "zz");
            case "nav.desc" -> Collections.checkedNavigableMap((NavigableMap) b, k, v).descendingMap();
            case "nav.reversed" -> Collections.checkedNavigableMap((NavigableMap) b, k, v).reversed();
            case "map.map" -> Collections.checkedMap(Collections.checkedMap(b, (Class) Object.class, Object.class), k, v);
            case "map.object" -> Collections.checkedMap(Collections.checkedMap(b, k, v), (Class) Object.class, Object.class);
            case "sorted.object" -> Collections.checkedSortedMap(Collections.checkedSortedMap((SortedMap) b, k, v), (Class) Object.class, Object.class);
            case "nav.object" -> Collections.checkedNavigableMap(Collections.checkedNavigableMap((NavigableMap) b, k, v), (Class) Object.class, Object.class);
            default -> throw new AssertionError();
        };
    }

    static final Object[] KEYS = {"a", "n", "q", 7, null};
    static final Object[] VALUES = {2, "x", null};

    static Function<Object, Object> one(Object r) {
        return k -> { LOG.append(" f(").append(kind(k)).append(')'); return r; };
    }

    static BiFunction<Object, Object, Object> two(Object r) {
        return (k, v) -> { LOG.append(" f(").append(kind(k)).append(',').append(kind(v)).append(')'); return r; };
    }

    static String run(Supplier<Object> action) {
        try {
            return kind(action.get());
        } catch (RuntimeException e) {
            return "!" + e.getClass().getSimpleName();
        }
    }

    record Op(String name, Function<Map<Object, Object>, Object> call) {}

    static <E> E first(Iterable<E> all) {
        return all.iterator().next();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static List<Op> ops() {
        List<Op> ops = new ArrayList<>();
        for (Object k : KEYS) {
            String kn = kind(k);
            for (Object v : VALUES) {
                String vn = kind(v);
                String p = kn + " " + vn;
                ops.add(new Op("put " + p, m -> m.put(k, v)));
                ops.add(new Op("putIfAbsent " + p, m -> m.putIfAbsent(k, v)));
                ops.add(new Op("replace " + p, m -> m.replace(k, v)));
                ops.add(new Op("replace3 " + p, m -> m.replace(k, 1, v)));
                ops.add(new Op("replace3null " + p, m -> m.replace(k, null, v)));
                ops.add(new Op("replace3old " + p, m -> m.replace(k, v, 3)));
                ops.add(new Op("remove2 " + p, m -> m.remove(k, v)));
                ops.add(new Op("merge " + p, m -> m.merge(k, v, two(3))));
                ops.add(new Op("merge gives " + p, m -> m.merge(k, 4, two(v))));
                ops.add(new Op("compute " + p, m -> m.compute(k, two(v))));
                ops.add(new Op("computeIfAbsent " + p, m -> m.computeIfAbsent(k, one(v))));
                ops.add(new Op("computeIfPresent " + p, m -> m.computeIfPresent(k, two(v))));
                ops.add(new Op("putAll " + p, m -> { var s = new HashMap<>(); s.put(k, v); m.putAll(s); return "ok"; }));
                ops.add(new Op("putAll good then " + p, m -> { var s = new LinkedHashMap<>(); s.put("g", 9); s.put(k, v); m.putAll(s); return "ok"; }));
                ops.add(new Op("putAll lying " + p, m -> { m.putAll(lying(k, v)); return "ok"; }));
                ops.add(new Op("putAll lying forEach " + p, m -> { m.putAll(liar(k, v)); return "ok"; }));
                ops.add(new Op("putFirst " + p, m -> ((SequencedMap) m).putFirst(k, v)));
                ops.add(new Op("putLast " + p, m -> ((SequencedMap) m).putLast(k, v)));
            }
            ops.add(new Op("get " + kn, m -> m.get(k)));
            ops.add(new Op("getOrDefault " + kn, m -> m.getOrDefault(k, "x")));
            ops.add(new Op("remove " + kn, m -> m.remove(k)));
            ops.add(new Op("containsKey " + kn, m -> m.containsKey(k)));
            ops.add(new Op("keySet.add " + kn, m -> m.keySet().add(k)));
            ops.add(new Op("values.add " + kn, m -> m.values().add(k)));
        }
        for (Object r : VALUES) {
            String rn = kind(r);
            ops.add(new Op("replaceAll " + rn, m -> { m.replaceAll(two(r)); return "ok"; }));
            Map<String, Function<Map<Object, Object>, Map.Entry>> entries = new LinkedHashMap<>();
            entries.put("iterator", m -> first(m.entrySet()));
            entries.put("forEachRemaining", m -> { Object[] out = new Object[1]; m.entrySet().iterator().forEachRemaining(e -> { if (out[0] == null) out[0] = e; }); return (Map.Entry) out[0]; });
            entries.put("forEach", m -> { List<Map.Entry> out = new ArrayList<>(); m.entrySet().forEach(out::add); return out.get(0); });
            entries.put("spliterator", m -> { Object[] out = new Object[1]; m.entrySet().spliterator().tryAdvance(e -> out[0] = e); return (Map.Entry) out[0]; });
            entries.put("splitRemaining", m -> { List<Map.Entry> out = new ArrayList<>(); m.entrySet().spliterator().forEachRemaining(out::add); return out.get(0); });
            entries.put("trySplit", m -> { List<Map.Entry> out = new ArrayList<>(); var s = m.entrySet().spliterator(); var t = s.trySplit(); if (t != null) t.forEachRemaining(out::add); s.forEachRemaining(out::add); return out.get(0); });
            entries.put("stream", m -> (Map.Entry) m.entrySet().stream().findFirst().get());
            entries.put("streamToList", m -> (Map.Entry) m.entrySet().stream().toList().get(0));
            entries.put("removeIf", m -> { List<Map.Entry> out = new ArrayList<>(); m.entrySet().removeIf(e -> { out.add((Map.Entry) e); return false; }); return out.get(0); });
            entries.put("toArray", m -> (Map.Entry) m.entrySet().toArray()[0]);
            entries.put("toArray0", m -> (Map.Entry) m.entrySet().toArray(new Map.Entry[0])[0]);
            entries.put("toArray9", m -> (Map.Entry) m.entrySet().toArray(new Object[9])[0]);
            entries.put("toArrayFn", m -> (Map.Entry) m.entrySet().toArray(Map.Entry[]::new)[0]);
            entries.put("arrayList", m -> (Map.Entry) new ArrayList<>(m.entrySet()).get(0));
            entries.put("copySet", m -> (Map.Entry) first(new HashSet<>(m.entrySet())));
            entries.put("containsAll", m -> { List<Map.Entry> out = new ArrayList<>(); m.entrySet().containsAll(List.of(spy(out))); return out.isEmpty() ? null : out.get(0); });
            entries.put("retainAll", m -> { List<Map.Entry> out = new ArrayList<>(); m.entrySet().retainAll(new ArrayList<>() { @Override public boolean contains(Object o) { out.add((Map.Entry) o); return true; } }); return out.get(0); });
            entries.put("removeAll", m -> { List<Map.Entry> out = new ArrayList<>(); m.entrySet().removeAll(new AbstractSet<>() { public int size() { return 100; } public Iterator<Object> iterator() { return Collections.emptyIterator(); } @Override public boolean contains(Object o) { out.add((Map.Entry) o); return false; } }); return out.get(0); });
            entries.put("sequencedEntrySet", m -> (Map.Entry) first(((SequencedMap) m).sequencedEntrySet()));
            entries.put("sequencedEntrySet.reversed", m -> (Map.Entry) first(((SequencedMap) m).sequencedEntrySet().reversed()));
            entries.put("reversed.entrySet", m -> (Map.Entry) first(((SequencedMap) m).reversed().entrySet()));
            entries.put("firstEntry", m -> ((SequencedMap) m).firstEntry());
            entries.put("lastEntry", m -> ((SequencedMap) m).lastEntry());
            entries.put("pollFirstEntry", m -> ((SequencedMap) m).pollFirstEntry());
            entries.put("pollLastEntry", m -> ((SequencedMap) m).pollLastEntry());
            entries.put("reversed.firstEntry", m -> ((SequencedMap) m).reversed().firstEntry());
            entries.put("lowerEntry", m -> ((NavigableMap) m).lowerEntry("z"));
            entries.put("floorEntry", m -> ((NavigableMap) m).floorEntry("z"));
            entries.put("ceilingEntry", m -> ((NavigableMap) m).ceilingEntry("a"));
            entries.put("higherEntry", m -> ((NavigableMap) m).higherEntry("a"));
            entries.put("desc.entry", m -> (Map.Entry) first(((NavigableMap) m).descendingMap().entrySet()));
            entries.forEach((name, get) -> ops.add(new Op("setValue " + name + " " + rn, m -> {
                Map.Entry e = get.apply(m);
                return e == null ? "none" : e.setValue(r);
            })));
            ops.add(new Op("reversed.put q " + rn, m -> ((SequencedMap) m).reversed().put("q", r)));
            ops.add(new Op("reversed.compute 7 " + rn, m -> ((SequencedMap) m).reversed().compute(7, two(r))));
            ops.add(new Op("sequencedValues.add " + rn, m -> ((SequencedMap) m).sequencedValues().add(r)));
            ops.add(new Op("sequencedKeySet.add " + rn, m -> ((SequencedMap) m).sequencedKeySet().add(r)));
            ops.add(new Op("navigableKeySet.add " + rn, m -> ((NavigableMap) m).navigableKeySet().add(r)));
            ops.add(new Op("entrySet.add " + rn, m -> m.entrySet().add(new AbstractMap.SimpleEntry<>("q", r))));
            ops.add(new Op("entrySet.addAll " + rn, m -> m.entrySet().addAll(List.of())));
        }
        return ops;
    }

    /** Equal to nothing; hands each thing it is compared with to the list. */
    static Object spy(List<Map.Entry> out) {
        return new Object() {
            @Override public boolean equals(Object o) {
                if (o instanceof Map.Entry<?, ?> e) out.add(e);
                return false;
            }
            @Override public int hashCode() { return 0; }
        };
    }

    /** Good entries the first time it is walked, the given one after. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static Map lying(Object k, Object v) {
        return new AbstractMap<Object, Object>() {
            int walks;
            @Override public Set<Map.Entry<Object, Object>> entrySet() {
                LOG.append(" walk");
                Map.Entry e = walks++ == 0 ? new SimpleEntry<>("g", 9) : new SimpleEntry<>(k, v);
                return Collections.singleton(e);
            }
        };
    }

    /** A map whose forEach differs from its entry set. */
    static Map<Object, Object> liar(Object k, Object v) {
        return new HashMap<>(Map.of("g", 9)) {
            @Override public void forEach(BiConsumer<? super Object, ? super Object> action) {
                LOG.append(" forEach");
                action.accept(k, v);
            }
        };
    }

    /** An entry that logs its calls. A later read of its key or value gives another one. */
    static final class Logged implements Map.Entry<Object, Object> {
        final String name;
        final Object key;
        final Object value;
        int keys;
        int values;

        Logged(String name, Object key, Object value) {
            this.name = name;
            this.key = key;
            this.value = value;
        }

        @Override public Object getKey() {
            LOG.append(' ').append(name).append(".getKey");
            if ("throwKey".equals(value)) throw new IllegalStateException();
            return keys++ == 0 || !(key instanceof String) ? key : key + "-again";
        }
        @Override public Object getValue() {
            LOG.append(' ').append(name).append(".getValue");
            return values++ == 0 ? value : "again";
        }
        @Override public Object setValue(Object v) { LOG.append(' ').append(name).append(".setValue"); return null; }
        @Override public boolean equals(Object o) { LOG.append(' ').append(name).append(".equals"); return o == this; }
        @Override public int hashCode() { LOG.append(' ').append(name).append(".hashCode"); return 1; }
    }

    /** An entry set that logs its calls and gives the listed elements in order. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static final class Elements extends AbstractSet<Map.Entry<Object, Object>> {
        final Object[] elements;
        /** What toArray() returned, to see whether it was written to. */
        Object[] given;

        Elements(Object... elements) {
            this.elements = elements;
        }

        /** Where an entry's getKey puts another entry, in the array toArray() returned. */
        void overwrite(int at, Object element) {
            given[at] = element;
        }

        @Override public int size() { LOG.append(" set.size"); return elements.length; }
        @Override public boolean isEmpty() { LOG.append(" set.isEmpty"); return elements.length == 0; }
        @Override public Iterator<Map.Entry<Object, Object>> iterator() {
            LOG.append(" set.iterator");
            Iterator<Object> it = Arrays.asList(elements).iterator();
            return (Iterator) new Iterator<Object>() {
                @Override public boolean hasNext() { LOG.append(" hasNext"); return it.hasNext(); }
                @Override public Object next() { LOG.append(" next"); return it.next(); }
            };
        }
        @Override public Object[] toArray() {
            LOG.append(" set.toArray");
            given = elements.clone();
            return given;
        }
        @Override public <T> T[] toArray(T[] a) { LOG.append(" set.toArray(T[])"); return (T[]) elements.clone(); }
        @Override public <T> T[] toArray(java.util.function.IntFunction<T[]> f) { LOG.append(" set.toArray(f)"); return (T[]) elements.clone(); }
        @Override public void forEach(Consumer<? super Map.Entry<Object, Object>> action) {
            LOG.append(" set.forEach");
            for (Object e : elements) action.accept((Map.Entry<Object, Object>) e);
        }
        @Override public Spliterator<Map.Entry<Object, Object>> spliterator() { LOG.append(" set.spliterator"); return super.spliterator(); }
        @Override public java.util.stream.Stream<Map.Entry<Object, Object>> stream() { LOG.append(" set.stream"); return super.stream(); }
    }

    /** A map over such a set that logs its own calls. */
    static final class Argument extends AbstractMap<Object, Object> {
        final Elements set;

        Argument(Object... elements) {
            set = new Elements(elements);
        }

        @Override public Set<Map.Entry<Object, Object>> entrySet() { LOG.append(" arg.entrySet"); return set; }
        @Override public int size() { LOG.append(" arg.size"); return set.elements.length; }
        @Override public boolean isEmpty() { LOG.append(" arg.isEmpty"); return set.elements.length == 0; }
        @Override public void forEach(BiConsumer<? super Object, ? super Object> action) { LOG.append(" arg.forEach"); }
        @Override public Set<Object> keySet() { LOG.append(" arg.keySet"); return super.keySet(); }
        @Override public Collection<Object> values() { LOG.append(" arg.values"); return super.values(); }
        @Override public Object get(Object k) { LOG.append(" arg.get"); return null; }
        @Override public boolean containsKey(Object k) { LOG.append(" arg.containsKey"); return false; }
    }

    /** A backing map that logs what reaches it. It refuses the key "no". */
    static final class Backing extends TreeMap<Object, Object> {
        Backing() {
            super(ANY);
        }

        @Override public Object put(Object k, Object v) {
            LOG.append(" map.put(").append(kind(k)).append(',').append(kind(v)).append(')');
            if ("no".equals(k)) throw new UnsupportedOperationException();
            return super.put(k, v);
        }
        @Override public void putAll(Map<?, ?> m) { LOG.append(" map.putAll"); super.putAll(m); }
        @Override public Object putIfAbsent(Object k, Object v) { LOG.append(" map.putIfAbsent"); return super.putIfAbsent(k, v); }
        @Override public Object merge(Object k, Object v, BiFunction<? super Object, ? super Object, ?> f) { LOG.append(" map.merge"); return super.merge(k, v, f); }
        @Override public Object compute(Object k, BiFunction<? super Object, ? super Object, ?> f) { LOG.append(" map.compute"); return super.compute(k, f); }
        @Override public Object get(Object k) { LOG.append(" map.get"); return super.get(k); }
        @Override public boolean containsKey(Object k) { LOG.append(" map.containsKey"); return super.containsKey(k); }
        @Override public int size() { LOG.append(" map.size"); return super.size(); }
        @Override public boolean isEmpty() { LOG.append(" map.isEmpty"); return super.size() == 0; }
    }

    static Logged entry(int i, Object k, Object v) {
        return new Logged("e" + i, k, v);
    }

    /** What putAll asks of its argument and of the backing map, over every view that has it. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void asked() {
        Map<String, Supplier<Map<Object, Object>>> arguments = new LinkedHashMap<>();
        arguments.put("null map", () -> null);
        arguments.put("empty", () -> new Argument());
        arguments.put("one", () -> new Argument(entry(1, "b", 1)));
        arguments.put("three", () -> new Argument(entry(1, "c", 1), entry(2, "a", 2), entry(3, "b", 3)));
        arguments.put("equal keys", () -> new Argument(entry(1, "a", 1), entry(2, "b", 2), entry(3, "a", 3)));
        arguments.put("nulls", () -> new Argument(entry(1, "b", null), entry(2, null, 2)));
        arguments.put("bad key last", () -> new Argument(entry(1, "a", 1), entry(2, 7, 2)));
        arguments.put("bad value last", () -> new Argument(entry(1, "a", 1), entry(2, "b", "x")));
        arguments.put("bad key and value", () -> new Argument(entry(1, 7, "x"), entry(2, "b", 2)));
        arguments.put("bad value first", () -> new Argument(entry(1, "a", "x"), entry(2, 7, 2)));
        arguments.put("getKey throws", () -> new Argument(entry(1, "a", 1), entry(2, "b", "throwKey")));
        arguments.put("null entry", () -> new Argument(entry(1, "a", 1), null, entry(3, "c", 3)));
        arguments.put("another class", () -> new Argument(entry(1, "a", 1), "text", entry(3, "c", 3)));
        arguments.put("refused by the map", () -> new Argument(entry(1, "a", 1), entry(2, "no", 2), entry(3, "c", 3)));
        arguments.put("bad key, then getValue", () -> new Argument(new Logged("e1", 7, 1)));
        arguments.put("array written while read", () -> {
            Elements[] set = new Elements[1];
            Argument argument = new Argument(new AbstractMap.SimpleEntry<Object, Object>("a", 1) {
                @Override public Object getKey() {
                    set[0].overwrite(1, entry(9, "z", 9));
                    return super.getKey();
                }
            }, entry(2, "b", 2));
            set[0] = argument.set;
            return argument;
        });
        arguments.put("null entry set", () -> new AbstractMap<>() {
            @Override public Set<Map.Entry<Object, Object>> entrySet() { LOG.append(" arg.entrySet"); return null; }
        });
        for (String view : new String[] {"map", "map.map", "sorted", "sorted.sub", "sorted.reversed", "nav", "nav.desc"}) {
            arguments.forEach((name, argument) -> {
                Backing b = new Backing();
                Map<Object, Object> given = argument.get();
                Map<Object, Object> target = view(view, b);
                LOG.setLength(0);
                String result;
                try {
                    target.putAll(given);
                    result = "ok";
                } catch (ClassCastException e) {
                    // The library's own message names the key or the value; the cast of a non-entry does not.
                    result = "!ClassCastException" + (e.getMessage().startsWith("Attempt") ? " " + e.getMessage() : "");
                } catch (RuntimeException e) {
                    result = "!" + e.getClass().getSimpleName();
                }
                String calls = LOG.toString();
                String kept = "";
                if (given instanceof Argument a && a.set.given != null) {
                    kept = Arrays.equals(a.set.given, a.set.elements, (x, y) -> x == y ? 0 : 1) ? " array kept" : " array written";
                }
                System.out.println("putAll asked " + view + " " + name + " -> " + result + calls + kept + " " + dump(b));
            });
        }
    }

    public static void main(String[] args) {
        List<Op> ops = ops();
        for (String view : new String[] {"map", "map.map", "map.object", "sorted", "sorted.head", "sorted.tail", "sorted.sub",
                "sorted.reversed", "sorted.object", "nav", "nav.head", "nav.head1", "nav.tail", "nav.tail1", "nav.sub", "nav.sub1",
                "nav.desc", "nav.reversed", "nav.object"}) {
            // The views that share a wrapper's code are walked over one map and one state.
            boolean whole = view.equals("map") || view.equals("sorted") || view.equals("nav");
            String[] backings = view.equals("map") ? new String[] {"hash", "any"}
                    : view.equals("sorted") ? new String[] {"tree", "any"} : new String[] {"any"};
            for (String name : backings) {
                for (String state : whole ? new String[] {"empty", "full", "raw", "rawnull"} : new String[] {"raw"}) {
                    if (name.equals("tree") && state.equals("rawnull")) {
                        continue;
                    }
                    for (Op op : ops) {
                        // The reversed view's entry set compares the entries itself, so containsAll
                        // hands them to the argument here and not on the JVM.
                        if (view.equals("sorted.reversed") && op.name().startsWith("setValue containsAll")) {
                            continue;
                        }
                        // An empty list's get names another class of exception.
                        if (state.equals("empty") && op.name().startsWith("setValue streamToList")) {
                            continue;
                        }
                        Map<Object, Object> b = backing(name);
                        if (!state.equals("empty")) {
                            b.put("a", 1);
                        }
                        if (state.equals("full")) {
                            b.put("n", null);
                        }
                        if (state.startsWith("raw")) {
                            b.put("q", "x");
                            if (!name.equals("tree")) {
                                b.put(7, state.equals("raw") ? "x" : null);
                            }
                        }
                        LOG.setLength(0);
                        String result = run(() -> op.call().apply(view(view, b)));
                        System.out.println(view + " " + name + " " + state + " " + op.name() + " -> " + result + LOG + " " + dump(b));
                    }
                }
            }
        }
        types();
        nested();
        kept();
        asked();
    }

    static final Object[] OBJECTS = {"s", 1, 1L, new StringBuilder("b"), new int[0], new String[0], new Integer[0],
            new Object[0], null};

    /** checkedMap, checkedSortedMap or checkedNavigableMap of the map, by number. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static Map wrapper(int i, Map<Object, Object> b, Class<?> k, Class<?> v) {
        Class key = k, value = v;
        return switch (i) {
            case 0 -> Collections.checkedMap(b, key, value);
            case 1 -> Collections.checkedSortedMap((SortedMap) b, key, value);
            default -> Collections.checkedNavigableMap((NavigableMap) b, key, value);
        };
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void types() {
        Class<?>[] types = {CharSequence.class, Comparable.class, Number.class, Integer.class, Long.class, int.class,
                void.class, Void.class, int[].class, Object[].class, Number[].class, Object.class};
        for (Class<?> type : types) {
            for (Object o : OBJECTS) {
                for (int i = 0; i < 3; i++) {
                    Map<Object, Object> keys = new TreeMap<>(ANY);
                    Map<Object, Object> values = new TreeMap<>(ANY);
                    Map byKey = wrapper(i, keys, type, Object.class);
                    Map byValue = wrapper(i, values, Object.class, type);
                    System.out.println("type " + type.getSimpleName() + " " + kind(o) + " " + i
                            + " " + run(() -> byKey.put(o, 0)) + " " + run(() -> byKey.compute(o, (k, v) -> 1))
                            + " " + run(() -> byKey.computeIfAbsent(o, k -> 2)) + " " + keys.size()
                            + " " + run(() -> byValue.put("p", o)) + " " + run(() -> byValue.compute("c", (k, v) -> o))
                            + " " + run(() -> byValue.computeIfAbsent("d", k -> o))
                            + " " + run(() -> byValue.merge("e", 0, (a, c) -> o)) + " " + run(() -> byValue.merge("e", 0, (a, c) -> o))
                            + " " + values.size());
                }
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void nested() {
        for (int inner = 0; inner < 3; inner++) {
            for (int outer = 0; outer < 3; outer++) {
                for (boolean narrowOutside : new boolean[] {true, false}) {
                    Class<?> first = narrowOutside ? Number.class : Integer.class;
                    Class<?> second = narrowOutside ? Integer.class : Number.class;
                    for (Object o : new Object[] {1, 1L, "s", null}) {
                        Map<Object, Object> b = new TreeMap<>(ANY);
                        b.put(0, 0);
                        Map<Object, Object> once = wrapper(inner, b, first, first);
                        Map twice = wrapper(Math.min(outer, inner), once, second, second);
                        System.out.println("nested " + inner + " " + outer + " " + narrowOutside + " " + kind(o)
                                + " " + run(() -> twice.put(o, 0)) + " " + run(() -> twice.put(2, o))
                                + " " + run(() -> twice.compute(o, (k, v) -> 3))
                                + " " + run(() -> twice.computeIfPresent(0, (k, v) -> o))
                                + " " + run(() -> { twice.replaceAll((k, v) -> o); return "ok"; })
                                + " " + run(() -> ((Map.Entry) first(twice.entrySet())).setValue(o))
                                + " " + dump(b));
                    }
                }
            }
        }
    }

    /** An entry is taken, the map changes, and the entry is set. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void kept() {
        List<Consumer<Map>> changes = List.of(m -> {}, m -> m.put("a", 5), m -> m.put("b", 5), m -> m.remove("a"),
                Map::clear);
        for (int i = 0; i < 3; i++) {
            for (int change = 0; change < changes.size(); change++) {
                for (Object value : VALUES) {
                    Map<Object, Object> b = new TreeMap<>(ANY);
                    b.put("a", 1);
                    Map m = wrapper(i, b, String.class, Integer.class);
                    Map.Entry entry = (Map.Entry) first(m.entrySet());
                    Map.Entry firstEntry = i == 2 ? ((NavigableMap) m).firstEntry() : null;
                    changes.get(change).accept(m);
                    String result = run(() -> entry.setValue(value));
                    if (firstEntry != null) {
                        result += " " + run(() -> firstEntry.setValue(value));
                    }
                    System.out.println("kept " + i + " " + change + " " + kind(value) + " " + result + " " + dump(b));
                }
            }
        }
    }
}
