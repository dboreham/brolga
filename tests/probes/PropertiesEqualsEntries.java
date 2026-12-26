import java.util.*;
import java.util.function.*;

/**
 * The second half of Properties.equals: what it asks of the argument's entries, which key and value
 * are the ones asked, what nulls do there, which monitors are held, and whether mappings added
 * while it runs are compared.
 */
public class PropertiesEqualsEntries {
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
        for (int count : new int[] {1, 2}) {
            Properties table = new Properties();
            Split map = new Split();
            for (int i = 0; i < count; i++) {
                T key = new T("k" + i, "myKey" + i);
                T value = new T("v", "myValue" + i);
                table.put(key, value);
                map.answers.put(key, value);
                map.list(new T("k" + i, "theirKey" + i), new T("v", "theirValue" + i));
            }
            op("all " + count, () -> table.equals(map));
        }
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

    /** Every get adds one mapping, up to a limit, to this table. */
    static void additions() {
        for (int held : new int[] {1, 6, 40}) {
            for (int limit : new int[] {1, 5, 100}) {
                Properties table = new Properties();
                for (int i = 0; i < held; i++) {
                    table.put("k" + i, "v");
                }
                int[] gets = {0};
                Map<Object, Object> map = new AbstractMap<>() {
                    @Override
                    public Object get(Object key) {
                        if (gets[0] < limit) {
                            table.put("n" + gets[0], "v");
                        }
                        gets[0]++;
                        return "v";
                    }

                    @Override
                    public Set<Map.Entry<Object, Object>> entrySet() {
                        return Set.of();
                    }
                };
                boolean result = table.equals(map);
                System.out.println("held " + held + " adds " + limit + " = " + result + " gets " + gets[0]
                        + " size " + table.size());
            }
        }
    }

    public static void main(String[] args) {
        entries();
        monitors();
        additions();
    }
}
