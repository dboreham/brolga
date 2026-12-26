import java.util.*;
import java.util.function.*;

/**
 * equals of an entry of Properties.entrySet(): whose equals is called, on which argument, how often,
 * in which order the argument is asked for its key and value, and when this entry's value is read.
 */
public class PropertiesEntryEquals {
    static final StringBuilder log = new StringBuilder();

    static final class T {
        final String name;
        final String tag;
        Runnable during;
        RuntimeException thrown;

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
            if (during != null) {
                during.run();
            }
            if (thrown != null) {
                throw thrown;
            }
            return other instanceof T t && t.name.equals(name);
        }

        @Override
        public String toString() {
            return tag;
        }
    }

    static final class Listed implements Map.Entry<Object, Object> {
        final Object key;
        final Object value;
        Runnable onValue;

        Listed(Object key, Object value) {
            this.key = key;
            this.value = value;
        }

        @Override
        public Object getKey() {
            log.append(" getKey");
            return key;
        }

        @Override
        public Object getValue() {
            log.append(" getValue");
            if (onValue != null) {
                onValue.run();
            }
            return value;
        }

        @Override
        public Object setValue(Object v) {
            throw new UnsupportedOperationException();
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

    static Map.Entry<Object, Object> held(Properties table) {
        return table.entrySet().iterator().next();
    }

    public static void main(String[] args) {
        T key = new T("k", "myKey");
        T value = new T("v", "myValue");
        Properties table = new Properties();
        table.put(key, value);
        Map.Entry<Object, Object> mine = held(table);
        System.out.println("class " + mine.getClass().getName());

        op("itself", () -> mine.equals(mine));
        op("another entry of the same mapping", () -> mine.equals(held(table)));
        op("null", () -> mine.equals(null));
        op("a string", () -> mine.equals("k=v"));
        op("its key", () -> mine.equals(key));

        for (String[] names : new String[][] {{"k", "v"}, {"z", "v"}, {"k", "w"}, {"z", "w"}}) {
            T k = new T(names[0], "theirKey");
            T v = new T(names[1], "theirValue");
            String label = names[0] + "=" + names[1];
            op("Map.entry " + label, () -> mine.equals(Map.entry(k, v)));
            op("SimpleEntry " + label, () -> mine.equals(new AbstractMap.SimpleEntry<>(k, v)));
            HashMap<Object, Object> hash = new HashMap<>();
            hash.put(k, v);
            op("HashMap entry " + label, () -> mine.equals(hash.entrySet().iterator().next()));
            op("logging entry " + label, () -> mine.equals(new Listed(k, v)));
        }
        op("same objects", () -> mine.equals(new Listed(key, value)));
        op("same key only", () -> mine.equals(new Listed(key, new T("v", "theirValue"))));

        T k = new T("k", "theirKey");
        T v = new T("v", "theirValue");
        T badKey = new T("z", "theirKey");
        for (Object[] pair : new Object[][] {{null, v}, {k, null}, {null, null}, {badKey, null}}) {
            op("SimpleEntry " + pair[0] + "=" + pair[1],
                    () -> mine.equals(new AbstractMap.SimpleEntry<>(pair[0], pair[1])));
            op("logging " + pair[0] + "=" + pair[1], () -> mine.equals(new Listed(pair[0], pair[1])));
        }

        for (String where : new String[] {"theirKey", "theirValue", "myKey", "myValue"}) {
            T tk = new T("k", "theirKey");
            T tv = new T("v", "theirValue");
            T at = switch (where) {
                case "theirKey" -> tk;
                case "theirValue" -> tv;
                case "myKey" -> key;
                default -> value;
            };
            at.thrown = new IllegalStateException();
            op(where + " equals throws", () -> mine.equals(new Listed(tk, tv)));
            at.thrown = new NullPointerException();
            op(where + " equals throws NPE", () -> mine.equals(new Listed(tk, tv)));
            at.thrown = new ClassCastException();
            op(where + " equals throws CCE", () -> mine.equals(new Listed(tk, tv)));
            at.thrown = null;
        }
        op("getKey throws", () -> mine.equals(new AbstractMap.SimpleEntry<Object, Object>(k, v) {
            @Override
            public Object getKey() {
                throw new IllegalStateException();
            }
        }));

        // When is this entry's value read?
        for (String when : new String[] {"inside key equals", "inside getValue"}) {
            Properties t = new Properties();
            t.put(key, value);
            Map.Entry<Object, Object> entry = held(t);
            T newer = new T("w", "newValue");
            T tk = new T("k", "theirKey");
            T tv = new T("v", "theirValue");
            Listed other = new Listed(tk, tv);
            if (when.equals("inside key equals")) {
                tk.during = () -> entry.setValue(newer);
            } else {
                other.onValue = () -> entry.setValue(newer);
            }
            op("value replaced " + when, () -> entry.equals(other));
        }

        T watch = new T("k", "theirKey");
        watch.during = () -> log.append(" holds ").append(Thread.holdsLock(table));
        op("lock", () -> mine.equals(new Listed(watch, new T("v", "theirValue"))));

        Properties strings = new Properties();
        strings.setProperty("a", "1");
        Map.Entry<Object, Object> text = held(strings);
        op("string entry, Map.entry", () -> text.equals(Map.entry("a", "1")));
        op("string entry, Hashtable entry",
                () -> text.equals(new Hashtable<>(strings).entrySet().iterator().next()));
        op("string entry, logging", () -> text.equals(new Listed(new T("a", "theirKey"), "1")));
        op("string entry, other value", () -> text.equals(Map.entry("a", "2")));
        op("toArray entry", () -> ((Map.Entry<?, ?>) table.entrySet().toArray()[0]).equals(new Listed(k, v)));
    }
}
