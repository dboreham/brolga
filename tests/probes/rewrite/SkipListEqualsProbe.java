import java.util.*;
import java.util.concurrent.*;

/** What ConcurrentSkipListMap.equals asks of the two maps. */
public class SkipListEqualsProbe {
    static final List<String> LOG = new ArrayList<>();

    static class Logged extends AbstractMap<Object, Object> {
        final LinkedHashMap<Object, Object> m = new LinkedHashMap<>();
        Runnable onGet = () -> { };

        Logged(Object... pairs) {
            for (int i = 0; i < pairs.length; i += 2) {
                m.put(pairs[i], pairs[i + 1]);
            }
        }

        @Override
        public int size() {
            LOG.add("size");
            return m.size();
        }

        @Override
        public Object get(Object k) {
            LOG.add("get " + k);
            onGet.run();
            return m.get(k);
        }

        @Override
        public boolean containsKey(Object k) {
            LOG.add("containsKey " + k);
            return m.containsKey(k);
        }

        @Override
        public Set<Map.Entry<Object, Object>> entrySet() {
            LOG.add("entrySet");
            return new AbstractSet<>() {
                public Iterator<Map.Entry<Object, Object>> iterator() {
                    LOG.add("iterator");
                    Iterator<Map.Entry<Object, Object>> it = m.entrySet().iterator();
                    return new Iterator<>() {
                        public boolean hasNext() {
                            return it.hasNext();
                        }

                        public Map.Entry<Object, Object> next() {
                            Map.Entry<Object, Object> e = it.next();
                            LOG.add("next " + e);
                            return e;
                        }
                    };
                }

                public int size() {
                    LOG.add("entrySet.size");
                    return m.size();
                }
            };
        }
    }

    record V(String n) {
        @Override
        public boolean equals(Object o) {
            LOG.add(n + ".equals(" + (o instanceof V v ? v.n : o) + ")");
            return o instanceof V v && v.n.equals(n);
        }

        @Override
        public String toString() {
            return n;
        }
    }

    static ConcurrentSkipListMap<Object, Object> map(Object... pairs) {
        ConcurrentSkipListMap<Object, Object> m = new ConcurrentSkipListMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return m;
    }

    static void show(String label, Map<?, ?> a, Object b) {
        LOG.clear();
        String r;
        try {
            r = "" + a.equals(b);
        } catch (Throwable t) {
            r = "threw " + t.getClass().getSimpleName();
        }
        System.out.println(label + ": " + r + " " + LOG);
    }

    public static void main(String[] args) {
        for (String view : new String[] {"whole", "range", "descending"}) {
            System.out.println("== " + view);
            java.util.function.Supplier<Map<Object, Object>> make = () -> {
                ConcurrentSkipListMap<Object, Object> m = map(1, new V("a"), 2, new V("b"), 3, new V("c"));
                return view.equals("whole") ? m : view.equals("range") ? m.headMap(9) : m.descendingMap();
            };
            show("same", make.get(), new Logged(3, new V("c"), 1, new V("a"), 2, new V("b")));
            show("fewer", make.get(), new Logged(1, new V("a")));
            show("one more", make.get(), new Logged(1, new V("a"), 2, new V("b"), 3, new V("c"), 4, new V("d")));
            show("other value", make.get(), new Logged(1, new V("a"), 2, new V("x"), 3, new V("c")));
            show("null value", make.get(), new Logged(1, new V("a"), 2, null, 3, new V("c")));
            show("null value extra", make.get(), new Logged(1, new V("a"), 2, new V("b"), 3, new V("c"), 4, null));
            show("string key same size", make.get(), new Logged("s", new V("a"), 2, new V("b"), 3, new V("c")));
            show("string key extra", make.get(), new Logged(1, new V("a"), 2, new V("b"), 3, new V("c"), "s", new V("d")));
            show("null key", make.get(), new Logged(null, new V("a"), 2, new V("b"), 3, new V("c")));
            show("not a map", make.get(), "text");
            show("null", make.get(), null);
            show("skip other", make.get(), map(1, new V("a"), 2, new V("b"), 3, new V("c")));
            show("hashmap", make.get(), new HashMap<>(Map.of(1, new V("a"), 2, new V("b"), 3, new V("c"))));
            Map<Object, Object> mine = make.get();
            show("self", mine, mine);
        }
        System.out.println("== changes while compared");
        for (String change : new String[] {"add here", "remove here", "add there", "remove all here"}) {
            ConcurrentSkipListMap<Object, Object> m = map(1, new V("a"), 2, new V("b"), 3, new V("c"));
            Logged other = new Logged(1, new V("a"), 2, new V("b"), 3, new V("c"));
            boolean[] once = {true};
            other.onGet = () -> {
                if (once[0]) {
                    once[0] = false;
                    switch (change) {
                        case "add here" -> m.put(4, new V("d"));
                        case "remove here" -> m.remove(3);
                        case "add there" -> other.m.put(5, new V("e"));
                        default -> m.clear();
                    }
                }
            };
            show(change, m, other);
        }
    }
}
