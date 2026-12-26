import java.util.*;
import java.util.function.*;

/**
 * What Properties.equals asks of the two maps, their keys and their values, unsorted; what it does
 * when one of them throws; and what it sees of changes made while it runs.
 */
public class PropertiesEqualsCalls {
    static final StringBuilder log = new StringBuilder();
    static String trigger;
    static Runnable action;

    static void note(String what) {
        log.append(' ').append(what);
        if (trigger != null && what.startsWith(trigger)) {
            trigger = null;
            action.run();
        }
    }

    static final class K {
        final String name;

        K(String name) {
            this.name = name;
        }

        @Override
        public int hashCode() {
            note("h(" + name + ")");
            return name.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            note("e(" + name + "," + other + ")");
            return other instanceof K k && k.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class V {
        final String name;
        final String tag;

        V(String name, String tag) {
            this.name = name;
            this.tag = tag;
        }

        @Override
        public int hashCode() {
            note("vh(" + tag + ")");
            return name.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            note("ve(" + tag + "," + other + ")");
            return other instanceof V v && v.name.equals(name);
        }

        @Override
        public String toString() {
            return tag;
        }
    }

    /** A map that says what it is asked. */
    static class Other extends AbstractMap<Object, Object> {
        final Map<Object, Object> held = new LinkedHashMap<>();
        Integer claimed;

        @Override
        public Object put(Object key, Object value) {
            return held.put(key, value);
        }

        @Override
        public int size() {
            note("O.size");
            return claimed != null ? claimed : held.size();
        }

        @Override
        public boolean isEmpty() {
            note("O.isEmpty");
            return held.isEmpty();
        }

        @Override
        public Object get(Object key) {
            note("O.get(" + key + ")");
            return held.get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            note("O.containsKey(" + key + ")");
            return held.containsKey(key);
        }

        @Override
        public Set<Map.Entry<Object, Object>> entrySet() {
            note("O.entrySet");
            Set<Map.Entry<Object, Object>> entries = held.entrySet();
            return new AbstractSet<>() {
                @Override
                public int size() {
                    note("O.entrySet.size");
                    return entries.size();
                }

                @Override
                public Iterator<Map.Entry<Object, Object>> iterator() {
                    note("O.iterator");
                    return entries.iterator();
                }
            };
        }
    }

    static class Props extends Properties {
        @Override
        public int size() {
            note("T.size");
            return super.size();
        }

        @Override
        public Object get(Object key) {
            note("T.get(" + key + ")");
            return super.get(key);
        }

        @Override
        public Object getOrDefault(Object key, Object other) {
            note("T.getOrDefault(" + key + ")");
            return super.getOrDefault(key, other);
        }

        @Override
        public boolean containsKey(Object key) {
            note("T.containsKey(" + key + ")");
            return super.containsKey(key);
        }

        @Override
        public Set<Map.Entry<Object, Object>> entrySet() {
            note("T.entrySet");
            return super.entrySet();
        }

        @Override
        public Set<Object> keySet() {
            note("T.keySet");
            return super.keySet();
        }

        @Override
        public void forEach(BiConsumer<? super Object, ? super Object> consumer) {
            note("T.forEach");
            super.forEach(consumer);
        }
    }

    static void op(String name, Supplier<Object> step) {
        log.setLength(0);
        String result;
        try {
            result = String.valueOf(step.get());
        } catch (Throwable e) {
            result = "throws " + e.getClass().getSimpleName();
        }
        trigger = null;
        System.out.println(name + " = " + result + " |" + log);
    }

    static <M extends Map<Object, Object>> M fill(M map, int count, String tag) {
        for (int i = 0; i < count; i++) {
            map.put(new K("k" + i), new V("v" + i, tag + i));
        }
        return map;
    }

    static Other other(int count) {
        return fill(new Other(), count, "o");
    }

    static void differ(Map<Object, Object> map, String key) {
        for (Map.Entry<Object, Object> entry : map.entrySet()) {
            if (((K) entry.getKey()).name.equals(key)) {
                entry.setValue(new V("x", "x"));
                return;
            }
        }
    }

    static void calls() {
        for (int mine : new int[] {0, 1, 2}) {
            for (int theirs : new int[] {0, 1, 2}) {
                Properties table = fill(new Properties(), mine, "t");
                Other map = other(theirs);
                log.setLength(0);
                op("sizes " + mine + " " + theirs, () -> table.equals(map));
                Props logged = fill(new Props(), mine, "t");
                Other map2 = other(theirs);
                op("logged sizes " + mine + " " + theirs, () -> logged.equals(map2));
            }
        }
        for (String key : new String[] {"k0", "k1", "k2"}) {
            Properties table = fill(new Properties(), 3, "t");
            Other map = other(3);
            differ(map.held, key);
            op("value differs at " + key, () -> table.equals(map));
            Other absent = other(3);
            absent.held.keySet().removeIf(k -> ((K) k).name.equals(key));
            absent.held.put(new K("z"), new V("v", "z"));
            op("key absent " + key, () -> table.equals(absent));
        }
        Properties one = fill(new Properties(), 1, "t");
        op("itself", () -> one.equals(one));
        Props self = fill(new Props(), 2, "t");
        op("logged itself", () -> self.equals(self));
        op("null", () -> one.equals(null));
        op("a string", () -> one.equals("s"));
        op("a properties", () -> one.equals(fill(new Props(), 1, "o")));
        op("a hashtable", () -> one.equals(fill(new Hashtable<>(), 1, "o")));
        V shared = new V("v0", "s");
        Properties same = new Properties();
        same.put(new K("k0"), shared);
        Other sameOther = new Other();
        sameOther.held.put(new K("k0"), shared);
        op("the same value", () -> same.equals(sameOther));
        Other nullValue = new Other();
        nullValue.held.put(new K("k0"), null);
        op("null value", () -> one.equals(nullValue));
        Other nullKey = new Other();
        nullKey.held.put(null, new V("v0", "n"));
        op("null key", () -> one.equals(nullKey));
        Other foreign = new Other();
        foreign.held.put(3, 4);
        op("foreign key", () -> one.equals(foreign));
        Properties strings = new Properties();
        strings.setProperty("a", "1");
        op("a tree of other keys", () -> strings.equals(new TreeMap<>(Map.of(1, "1"))));
        op("an immutable map", () -> strings.equals(Map.of("a", "1")));
        Properties defaulted = new Properties(strings);
        op("only defaults, empty map", () -> defaulted.equals(Map.of()));
        op("only defaults, its map", () -> defaulted.equals(Map.of("a", "1")));
        Other lies = other(1);
        lies.claimed = 2;
        op("claims 2", () -> one.equals(lies));
        Other hides = other(2);
        hides.claimed = 1;
        op("claims 1", () -> one.equals(hides));
    }

    static void locks() {
        Properties table = fill(new Properties(), 1, "t");
        Properties second = new Properties() {
            @Override
            public synchronized Object get(Object key) {
                note("holds(this=" + Thread.holdsLock(table) + ",other=" + Thread.holdsLock(this) + ")");
                return super.get(key);
            }
        };
        fill(second, 1, "o");
        for (String at : new String[] {"O.size", "O.get"}) {
            Other map = other(1);
            trigger = at;
            action = () -> note("holds=" + Thread.holdsLock(table));
            op("lock at " + at, () -> table.equals(map));
        }
        op("lock of the other", () -> table.equals(second));
    }

    static void throwing() {
        Supplier<Throwable>[] kinds = kinds();
        for (String at : new String[] {"O.size", "O.get", "O.containsKey", "O.entrySet", "O.iterator",
                "h(k0)", "e(k0", "ve("}) {
            for (Supplier<Throwable> kind : kinds) {
                Properties table = fill(new Properties(), 1, "t");
                Other map = other(1);
                Throwable thrown = kind.get();
                trigger = at;
                action = () -> raise(thrown);
                op(at + " throws " + thrown.getClass().getSimpleName(), () -> table.equals(map));
            }
        }
    }

    @SuppressWarnings("unchecked")
    static Supplier<Throwable>[] kinds() {
        return new Supplier[] {NullPointerException::new, ClassCastException::new,
            IllegalArgumentException::new, IllegalStateException::new,
            UnsupportedOperationException::new, ConcurrentModificationException::new,
            AssertionError::new, () -> new Exception("checked")};
    }

    static <T extends Throwable> void raise(Throwable t) throws T {
        @SuppressWarnings("unchecked")
        T thrown = (T) t;
        throw thrown;
    }

    static void changes() {
        for (String change : new String[] {"clear", "remove others", "add", "add many", "replace others",
                "remove self", "replace self"}) {
            for (String at : new String[] {"O.size", "O.get", "ve("}) {
                Properties table = new Properties();
                Map<Object, Object> map = new LinkedHashMap<>();
                for (int i = 0; i < 6; i++) {
                    table.put("k" + i, new V("v", "t"));
                    map.put("k" + i, new V("v", "o"));
                }
                Other asked = new Other();
                asked.held.putAll(map);
                trigger = at;
                action = () -> {
                    String last = String.valueOf(log);
                    int open = last.lastIndexOf("O.get(");
                    String current = open < 0 ? "" : last.substring(open + 6, last.indexOf(')', open));
                    for (int i = 0; i < 100; i++) {
                        String key = "k" + i;
                        boolean self = key.equals(current);
                        switch (change) {
                            case "clear" -> table.clear();
                            case "remove others" -> {
                                if (!self) {
                                    table.remove(key);
                                }
                            }
                            case "add" -> table.put("k7", new V("new", "n"));
                            case "add many" -> table.put("n" + i, new V("new", "n"));
                            case "replace others" -> {
                                if (!self && i < 6) {
                                    table.put(key, new V("new", "n"));
                                }
                            }
                            case "remove self" -> {
                                if (self) {
                                    table.remove(key);
                                }
                            }
                            default -> {
                                if (self) {
                                    table.put(key, new V("new", "n"));
                                }
                            }
                        }
                    }
                };
                log.setLength(0);
                op(change + " at " + at, () -> table.equals(asked));
                System.out.println("  size " + table.size());
            }
        }
        for (String change : new String[] {"grow", "shrink"}) {
            Properties table = fill(new Properties(), 1, "t");
            Other map = other(1);
            trigger = "O.get";
            action = () -> {
                if (change.equals("grow")) {
                    map.held.put(new K("more"), "m");
                } else {
                    map.held.clear();
                }
            };
            op("the other " + change + "s", () -> table.equals(map));
        }
    }

    public static void main(String[] args) {
        calls();
        locks();
        throwing();
        changes();
    }
}
