import java.util.*;
import java.util.function.*;

/**
 * What Properties.equals asks of the argument, its entries, the keys and the values, and what it
 * answers when a call throws or changes the table. Every logged case holds at most one mapping, so
 * the order a table is walked in does not show.
 */
public class PropertiesEquals {
    static final StringBuilder log = new StringBuilder();

    static final class T {
        final String name;
        final String tag;

        T(String name, String tag) {
            this.name = name;
            this.tag = tag;
        }

        @Override
        public int hashCode() {
            log.append(" h(").append(tag).append(')');
            return name.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            log.append(" e(").append(tag).append(',').append(other).append(')');
            return other instanceof T t && t.name.equals(name);
        }

        @Override
        public String toString() {
            return tag;
        }
    }

    /** A map whose get answers from one place and whose entries are another. */
    static final class Split extends AbstractMap<Object, Object> {
        final Map<Object, Object> answers = new HashMap<>();
        final List<Map.Entry<Object, Object>> listed = new ArrayList<>();

        @Override
        public Object get(Object key) {
            log.append(" get(").append(key).append(')');
            return answers.get(key);
        }

        @Override
        public Set<Map.Entry<Object, Object>> entrySet() {
            log.append(" entrySet");
            return new AbstractSet<>() {
                @Override
                public int size() {
                    log.append(" size");
                    return listed.size();
                }

                @Override
                public Iterator<Map.Entry<Object, Object>> iterator() {
                    log.append(" iterator");
                    Iterator<Map.Entry<Object, Object>> from = listed.iterator();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            log.append(" hasNext");
                            return from.hasNext();
                        }

                        @Override
                        public Map.Entry<Object, Object> next() {
                            log.append(" next");
                            return from.next();
                        }
                    };
                }
            };
        }

        void list(Object key, Object value) {
            listed.add(new Map.Entry<>() {
                @Override
                public Object getKey() {
                    log.append(" getKey");
                    return key;
                }

                @Override
                public Object getValue() {
                    log.append(" getValue");
                    return value;
                }

                @Override
                public Object setValue(Object v) {
                    throw new UnsupportedOperationException();
                }
            });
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
        System.out.println(name + " = " + result + " |" + log);
    }

    static void entries() {
        T mineKey = new T("k", "myKey");
        T mineValue = new T("v", "myValue");
        Object[][] listed = {
            {new T("k", "theirKey"), new T("v", "theirValue")},
            {new T("k", "theirKey"), new T("w", "theirValue")},
            {new T("z", "theirKey"), new T("v", "theirValue")},
            {null, new T("v", "theirValue")},
            {new T("k", "theirKey"), null},
            {new T("z", "theirKey"), null},
            {null, null},
            {mineKey, mineValue},
        };
        for (int i = 0; i < listed.length; i++) {
            Properties table = new Properties();
            table.put(mineKey, mineValue);
            Split map = new Split();
            map.answers.put(mineKey, mineValue);
            map.list(listed[i][0], listed[i][1]);
            op("entry " + i, () -> table.equals(map));
            Properties empty = new Properties();
            Split alone = new Split();
            alone.list(listed[i][0], listed[i][1]);
            op("empty, entry " + i, () -> empty.equals(alone));
        }
        Properties empty = new Properties();
        Split holed = new Split();
        holed.listed.add(null);
        op("a null entry", () -> empty.equals(holed));
    }

    static void monitors() {
        Properties table = new Properties();
        table.put("a", "1");
        Properties other = new Properties() {
            @Override
            public Object get(Object key) {
                log.append(" get holds ").append(Thread.holdsLock(table)).append(',').append(Thread.holdsLock(this));
                return super.get(key);
            }

            @Override
            public Set<Map.Entry<Object, Object>> entrySet() {
                log.append(" entrySet holds ").append(Thread.holdsLock(table)).append(',')
                        .append(Thread.holdsLock(this));
                return super.entrySet();
            }
        };
        other.put("a", "1");
        op("monitors", () -> table.equals(other));
    }

    static void arguments() {
        Properties one = new Properties();
        T key = new T("k", "myKey");
        T value = new T("v", "myValue");
        one.put(key, value);
        op("itself", () -> one.equals(one));
        op("null", () -> one.equals(null));
        op("a string", () -> one.equals("s"));
        Properties logged = new Properties() {
            @Override
            public int size() {
                log.append(" SIZE");
                return super.size();
            }

            @Override
            public Object get(Object asked) {
                log.append(" GET");
                return super.get(asked);
            }

            @Override
            public Set<Map.Entry<Object, Object>> entrySet() {
                log.append(" ENTRYSET");
                return super.entrySet();
            }
        };
        logged.put(key, value);
        op("overridden, itself", () -> logged.equals(logged));
        op("overridden, argument", () -> one.equals(logged));
        op("overridden, receiver", () -> logged.equals(one));
        op("a hashtable", () -> one.equals(new Hashtable<>(one)));
        Properties strings = new Properties();
        strings.setProperty("a", "1");
        op("a tree of other keys", () -> strings.equals(new TreeMap<>(Map.of(1, "1"))));
        op("an immutable map", () -> strings.equals(Map.of("a", "1")));
        op("a longer map", () -> strings.equals(Map.of("a", "1", "b", "2")));
        op("an empty map", () -> strings.equals(Map.of()));
        Properties defaulted = new Properties(strings);
        op("only defaults, empty map", () -> defaulted.equals(Map.of()));
        op("only defaults, its map", () -> defaulted.equals(Map.of("a", "1")));
    }

    static void throwing() {
        for (String at : new String[] {"size", "containsKey", "get", "entrySet", "key", "value"}) {
            for (RuntimeException thrown : new RuntimeException[] {new NullPointerException(),
                    new ClassCastException(), new UnsupportedOperationException()}) {
                Properties table = new Properties();
                Object mine = new Object();
                Object theirs = new Object() {
                    @Override
                    public boolean equals(Object other) {
                        if (at.equals("value")) {
                            throw thrown;
                        }
                        return true;
                    }
                };
                Object key = new Object() {
                    @Override
                    public int hashCode() {
                        return 1;
                    }

                    @Override
                    public boolean equals(Object other) {
                        if (at.equals("key")) {
                            throw thrown;
                        }
                        return true;
                    }
                };
                Object stored = new Object() {
                    @Override
                    public int hashCode() {
                        return 1;
                    }
                };
                table.put(stored, mine);
                Map<Object, Object> map = new AbstractMap<>() {
                    @Override
                    public int size() {
                        if (at.equals("size")) {
                            throw thrown;
                        }
                        return 1;
                    }

                    @Override
                    public boolean containsKey(Object asked) {
                        if (at.equals("containsKey")) {
                            throw thrown;
                        }
                        return true;
                    }

                    @Override
                    public Object get(Object asked) {
                        if (at.equals("get")) {
                            throw thrown;
                        }
                        return theirs;
                    }

                    @Override
                    public Set<Map.Entry<Object, Object>> entrySet() {
                        if (at.equals("entrySet")) {
                            throw thrown;
                        }
                        return Set.of(Map.entry(key, theirs));
                    }
                };
                op(at + " throws " + thrown.getClass().getSimpleName(), () -> table.equals(map));
            }
        }
    }

    /**
     * The argument's get changes this table on its first call. The argument lists no entries, so the
     * answer is that of this table's own mappings. Every key has one hash code or its own.
     */
    static void changes(boolean oneHash) {
        for (String change : new String[] {"clear", "remove others", "remove self", "replace others",
                "replace self", "add beside a difference", "put from another thread"}) {
            Properties table = new Properties();
            for (int i = 0; i < 6; i++) {
                table.put(new Name("k" + i, oneHash), "v");
            }
            int[] gets = {0};
            Thread[] writer = {null};
            Map<Object, Object> map = new AbstractMap<>() {
                @Override
                public Object get(Object current) {
                    String name = ((Name) current).name;
                    if (gets[0]++ == 0) {
                        for (int i = 0; i < 100; i++) {
                            Name key = new Name("k" + i, oneHash);
                            boolean self = key.name.equals(name);
                            switch (change) {
                                case "clear" -> table.clear();
                                case "remove others" -> {
                                    if (!self) {
                                        table.remove(key);
                                    }
                                }
                                case "remove self" -> {
                                    if (self) {
                                        table.remove(key);
                                    }
                                }
                                case "replace others" -> {
                                    if (!self && i < 6) {
                                        table.put(key, "new");
                                    }
                                }
                                case "replace self" -> {
                                    if (self) {
                                        table.put(key, "new");
                                    }
                                }
                                case "add beside a difference" -> table.put(new Name("n" + i, oneHash), "v");
                                default -> {
                                }
                            }
                        }
                        if (change.equals("put from another thread")) {
                            writer[0] = new Thread(() -> table.put(new Name("late", oneHash), "v"));
                            writer[0].start();
                            try {
                                writer[0].join(50);
                            } catch (InterruptedException e) {
                                throw new AssertionError(e);
                            }
                            System.out.println("  writer waits " + writer[0].isAlive() + " size " + table.size());
                        }
                    }
                    return change.equals("add beside a difference") && name.equals("k3") ? "w" : "v";
                }

                @Override
                public Set<Map.Entry<Object, Object>> entrySet() {
                    return Set.of();
                }
            };
            boolean result = table.equals(map);
            if (writer[0] != null) {
                try {
                    writer[0].join();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            // How many are compared before the difference depends on the walk's order. After clear()
            // the JVM goes on through the cleared mappings that shared a bucket, which the class
            // documentation permits and does not promise.
            boolean counted = !change.equals("add beside a difference") && !(oneHash && change.equals("clear"));
            String asked = counted ? " gets " + gets[0] : "";
            System.out.println(change + " = " + result + asked + " size " + table.size());
        }
    }

    static final class Name {
        final String name;
        final boolean oneHash;

        Name(String name, boolean oneHash) {
            this.name = name;
            this.oneHash = oneHash;
        }

        @Override
        public int hashCode() {
            return oneHash ? 7 : name.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Name n && n.name.equals(name);
        }
    }

    /** What equals of an entry of the entry set answers, whatever calls it takes. */
    static void heldEntry() {
        T key = new T("k", "myKey");
        T value = new T("v", "myValue");
        Properties table = new Properties();
        table.put(key, value);
        Map.Entry<Object, Object> mine = table.entrySet().iterator().next();
        System.out.println("held, itself " + mine.equals(mine));
        System.out.println("held, null " + mine.equals(null));
        System.out.println("held, a string " + mine.equals("k=v"));
        System.out.println("held, same objects " + mine.equals(Map.entry(key, value)));
        for (String[] names : new String[][] {{"k", "v"}, {"z", "v"}, {"k", "w"}}) {
            T k = new T(names[0], "theirKey");
            T v = new T(names[1], "theirValue");
            HashMap<Object, Object> map = new HashMap<>();
            map.put(k, v);
            System.out.println("held, " + names[0] + "=" + names[1] + " " + mine.equals(Map.entry(k, v)) + " "
                    + mine.equals(new AbstractMap.SimpleEntry<>(k, v)) + " "
                    + mine.equals(map.entrySet().iterator().next()));
        }
        System.out.println("held, null key " + mine.equals(new AbstractMap.SimpleEntry<>(null, value)));
        System.out.println("held, null value " + mine.equals(new AbstractMap.SimpleEntry<>(key, null)));
        System.out.println("held, nulls " + mine.equals(new AbstractMap.SimpleEntry<>(null, null)));
        // The API documentation leaves open what such an entry is equal to, but not that it answers.
        table.remove(key);
        mine.equals(Map.entry(key, value));
        System.out.println("removed, itself " + mine.equals(mine));
    }

    public static void main(String[] args) {
        heldEntry();
        entries();
        monitors();
        arguments();
        throwing();
        changes(false);
        changes(true);
    }
}
