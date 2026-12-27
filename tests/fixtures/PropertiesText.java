import java.util.*;
import java.util.function.Function;

/**
 * Every text of a Properties and of its views, while a key's or a value's toString changes the
 * table. The order of the mappings differs from the JVM's, so only the table's first key or value
 * changes it, and the parts are printed sorted.
 */
public class PropertiesText {
    static final class Part {
        final String name;
        final int hash;
        Runnable onText;

        Part(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public String toString() {
            if (onText != null) {
                onText.run();
            }
            return name;
        }
    }

    static String parts(String text) {
        if (text.length() < 2) {
            return text;
        }
        String[] parts = text.substring(1, text.length() - 1).split(", ", -1);
        Arrays.sort(parts);
        return text.charAt(0) + String.join(", ", parts) + text.charAt(text.length() - 1);
    }

    public static void main(String[] args) {
        Map<String, Function<Properties, Object>> texts = new LinkedHashMap<>();
        texts.put("toString", p -> p.toString());
        texts.put("keySet", p -> p.keySet().toString());
        texts.put("values", p -> p.values().toString());
        texts.put("entrySet", p -> p.entrySet().toString());
        String[] changes = {"nothing", "clear", "remove others", "remove all", "replace others", "replace all",
            "add", "add many"};
        texts.forEach((name, text) -> {
            for (String where : new String[] {"key", "value"}) {
                for (String change : changes) {
                    Properties p = new Properties();
                    Part[] keys = {new Part("A", 1), new Part("B", 2), new Part("C", 3)};
                    Part[] values = {new Part("a", 4), new Part("b", 5), new Part("c", 6)};
                    for (int i = 0; i < 3; i++) {
                        p.put(keys[i], values[i]);
                    }
                    boolean[] done = {false};
                    for (int i = 0; i < 3; i++) {
                        int at = i;
                        Runnable run = () -> {
                            if (!done[0]) {
                                done[0] = true;
                                change(p, change, keys, at);
                            }
                        };
                        (where.equals("key") ? keys[i] : values[i]).onText = run;
                    }
                    String result = String.valueOf(text.apply(p));
                    // Which mapping comes first is the table's order, so only the shape is compared.
                    int count = result.length() < 3 ? 0 : result.split(", ", -1).length;
                    boolean whole = !result.contains(", }") && !result.contains(", ]");
                    String shown = change.equals("nothing") ? parts(result)
                            : change.startsWith("add") || change.startsWith("replace")
                                    ? "parts " + (change.startsWith("add") ? count >= 3 : count == 3)
                                    : "parts " + count;
                    System.out.println(name + ", " + where + " " + change + ": " + shown + " whole " + whole);
                }
            }
        });
        Properties p = new Properties();
        System.out.println(p + " " + p.keySet() + p.values() + p.entrySet());
        p.put("k", "1");
        p.setProperty("j", "2");
        p.put(3, 4);
        System.out.println(parts(p.toString()) + parts(String.valueOf(p.entrySet())));
        Part silent = new Part(null, 7);
        Properties q = new Properties();
        q.put(silent, silent);
        System.out.println(q + " " + q.keySet() + q.values() + q.entrySet());
        readOrder();
        elements();
        overrides();
        locksAndFailures();
    }

    // What the text shows when a key's or a value's toString changes its own mapping.
    static void readOrder() {
        String[] changes = {"put", "setValue", "remove", "clear", "remove and put", "text again"};
        for (String where : new String[] {"key", "value"}) {
            for (String change : changes) {
                Properties p = new Properties();
                Part key = new Part("K", 1);
                Part value = new Part("v", 2);
                p.put(key, value);
                var entry = p.entrySet().iterator().next();
                Part changing = where.equals("key") ? key : value;
                changing.onText = () -> {
                    changing.onText = null;
                    switch (change) {
                        case "put" -> p.put(key, "new");
                        case "setValue" -> entry.setValue("new");
                        case "remove" -> p.remove(key);
                        case "clear" -> p.clear();
                        case "remove and put" -> {
                            p.remove(key);
                            p.put(key, "new");
                        }
                        default -> System.out.println("inner " + p);
                    }
                };
                String text = p.toString();
                System.out.println("own " + where + " " + change + ": " + text + " then " + p);
            }
        }
    }

    record Pair(Object first, Object second) {
    }

    // One mapping each, so that the whole text is comparable.
    static void elements() {
        Properties inner = new Properties();
        inner.setProperty("in", "1");
        Properties defaults = new Properties();
        defaults.setProperty("d", "default");
        Object[] elements = {"", "a, b=c}", "\n\u00e9", 1, -2L, 1.5, true, 'c', new Pair(null, "s"),
            new StringBuilder("sb"), java.util.List.of(1, 2), java.util.Map.of("m", 1), inner, inner.keySet(),
            inner.values(), inner.entrySet(), new Part(null, 3), defaults};
        for (Object element : elements) {
            Properties asValue = new Properties(defaults);
            asValue.put("k", element);
            Properties asKey = new Properties();
            asKey.put(element, "v");
            System.out.println(asValue + " " + asValue.values() + asValue.entrySet() + " " + asKey + asKey.keySet());
        }
        System.out.println(new Properties(defaults));
    }

    static final class Overriding extends Properties {
        @Override
        public Set<Object> keySet() {
            System.out.println("keySet asked");
            return super.keySet();
        }

        @Override
        public Set<Map.Entry<Object, Object>> entrySet() {
            System.out.println("entrySet asked");
            return Map.<Object, Object>of("other", "set").entrySet();
        }

        @Override
        public Object get(Object key) {
            System.out.println("get asked");
            return "got";
        }

        @Override
        public int size() {
            System.out.println("size asked");
            return 0;
        }

        @Override
        public boolean isEmpty() {
            System.out.println("isEmpty asked");
            return true;
        }

        @Override
        public Enumeration<Object> keys() {
            System.out.println("keys asked");
            return super.keys();
        }
    }

    static void overrides() {
        Properties p = new Overriding();
        p.put("k", "v");
        System.out.println(p.toString());
    }

    static void locksAndFailures() {
        Properties p = new Properties();
        p.put("k", new Object() {
            @Override
            public String toString() {
                return "locked " + Thread.holdsLock(p);
            }
        });
        System.out.println(p + " " + p.values() + p.entrySet());
        IllegalStateException failure = new IllegalStateException("no text");
        p.put("k", new Object() {
            @Override
            public String toString() {
                throw failure;
            }
        });
        for (Object source : new Object[] {p, p.values(), p.entrySet()}) {
            try {
                System.out.println(source.toString());
            } catch (IllegalStateException e) {
                System.out.println((e == failure) + " " + p.size());
            }
        }
    }

    static void change(Properties p, String change, Part[] keys, int at) {
        switch (change) {
            case "clear" -> p.clear();
            case "remove others", "remove all" -> {
                for (int i = 0; i < 3; i++) {
                    if (i != at || change.endsWith("all")) {
                        p.remove(keys[i]);
                    }
                }
            }
            case "replace others", "replace all" -> {
                for (int i = 0; i < 3; i++) {
                    if (i != at || change.endsWith("all")) {
                        p.put(keys[i], "n");
                    }
                }
            }
            case "add" -> p.put("z", "z");
            case "add many" -> {
                for (int i = 0; i < 30; i++) {
                    p.put("z" + i, "z");
                }
            }
            default -> {
            }
        }
    }
}
