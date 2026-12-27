import java.util.*;

/**
 * Every method of a Hashtable and a Properties that searches, while the equals of a key or value
 * changes the table. Each leaves a whole table with a right size. The result and the mappings left
 * are those of a call made after the change, so a Properties loses no value to a mapping that was
 * added or removed (a value that equals replaces in place is PropertiesValueReplaced). A Hashtable whose
 * comparison removes the mapping searched for answers with it, as the JVM does, so only its table
 * is checked then (MapPutDuringEqualsTables). The JVM's tables break in other cases, so the expected
 * output is not its output.
 */
public class HashtableEqualsChanges {
    static Runnable hook;
    static boolean onMatch;
    static boolean every;
    static boolean busy;
    static boolean keysOnly;

    static void asked(boolean answer) {
        if (hook == null || busy || onMatch && !answer) {
            return;
        }
        Runnable run = hook;
        if (!every) {
            hook = null;
        }
        busy = true;
        try {
            run.run();
        } finally {
            busy = false;
        }
    }

    // All keys but the added ones share a hash code, so they share a chain.
    static final class K {
        final String name;
        final int hash;

        K(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            boolean answer = other instanceof K k && k.name.equals(name);
            asked(answer);
            return answer;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class V {
        final String name;

        V(String name) {
            this.name = name;
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            boolean answer = other instanceof V v && v.name.equals(name);
            if (!keysOnly) {
                asked(answer);
            }
            return answer;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static K key(String name) {
        return new K(name, 1);
    }

    static V value(String name) {
        return name == null ? null : new V(name);
    }

    static String name(Object value) {
        return value == null ? "null" : value.toString();
    }

    // The chain is c, b, a from its head.
    static final String[] CHANGES = {"none", "found", "before", "after", "found and after", "all", "grow"};

    static void change(String change, Hashtable<Object, Object> table, Map<String, String> model) {
        List<String> gone = switch (change) {
            case "found" -> List.of("b");
            case "before" -> List.of("c");
            case "after" -> List.of("a");
            case "found and after" -> List.of("b", "a");
            default -> List.of();
        };
        for (String key : gone) {
            if (table != null) {
                table.remove(key(key));
            } else {
                model.remove(key);
            }
        }
        if (change.equals("all")) {
            if (table != null) {
                table.clear();
            } else {
                model.clear();
            }
        }
        if (change.equals("grow")) {
            for (int i = 0; i < 30; i++) {
                if (table != null) {
                    table.put(new K("g" + i, i), value("w" + i));
                } else {
                    model.put("g" + i, "w" + i);
                }
            }
        }
    }

    static final String[] CALLS = {
        "get", "getOrDefault", "containsKey", "put", "putIfAbsent", "replace", "replace value", "replace other",
        "remove", "remove value", "remove other", "computeIfAbsent", "computeIfPresent", "computeIfPresent null",
        "compute", "compute null", "merge", "merge null", "contains", "containsValue", "keySet contains",
        "keySet remove", "entrySet contains", "entrySet remove", "values contains", "values remove",
    };

    static String call(String call, Hashtable<Object, Object> t, String k) {
        V held = value("v" + k);
        return switch (call) {
            case "get" -> name(t.get(key(k)));
            case "getOrDefault" -> name(t.getOrDefault(key(k), value("d")));
            case "containsKey" -> "" + t.containsKey(key(k));
            case "put" -> name(t.put(key(k), value("n")));
            case "putIfAbsent" -> name(t.putIfAbsent(key(k), value("n")));
            case "replace" -> name(t.replace(key(k), value("n")));
            case "replace value" -> "" + t.replace(key(k), held, value("n"));
            case "replace other" -> "" + t.replace(key(k), value("x"), value("n"));
            case "remove" -> name(t.remove(key(k)));
            case "remove value" -> "" + t.remove(key(k), held);
            case "remove other" -> "" + t.remove(key(k), value("x"));
            case "computeIfAbsent" -> name(t.computeIfAbsent(key(k), x -> value("n")));
            case "computeIfPresent" -> name(t.computeIfPresent(key(k), (x, v) -> value("n")));
            case "computeIfPresent null" -> name(t.computeIfPresent(key(k), (x, v) -> null));
            case "compute" -> name(t.compute(key(k), (x, v) -> value("n")));
            case "compute null" -> name(t.compute(key(k), (x, v) -> null));
            case "merge" -> name(t.merge(key(k), value("n"), (a, b) -> value("m")));
            case "merge null" -> name(t.merge(key(k), value("n"), (a, b) -> null));
            case "contains" -> "" + t.contains(held);
            case "containsValue" -> "" + t.containsValue(held);
            case "keySet contains" -> "" + t.keySet().contains(key(k));
            case "keySet remove" -> "" + t.keySet().remove(key(k));
            case "entrySet contains" -> "" + t.entrySet().contains(Map.entry(key(k), held));
            case "entrySet remove" -> "" + t.entrySet().remove(Map.entry(key(k), held));
            case "values contains" -> "" + t.values().contains(held);
            case "values remove" -> "" + t.values().remove(held);
            default -> throw new AssertionError(call);
        };
    }

    // What the call answers and does on a table that nothing changes.
    static String model(String call, Map<String, String> m, String k) {
        String old = m.get(k);
        boolean same = old != null && old.equals("v" + k);
        switch (call) {
            case "get":
                return name(old);
            case "getOrDefault":
                return old == null ? "d" : old;
            case "containsKey":
            case "keySet contains":
                return "" + (old != null);
            case "put":
                m.put(k, "n");
                return name(old);
            case "putIfAbsent":
                m.putIfAbsent(k, "n");
                return name(old);
            case "replace":
                m.replace(k, "n");
                return name(old);
            case "replace value":
                if (same) {
                    m.put(k, "n");
                }
                return "" + same;
            case "replace other":
            case "remove other":
                return "false";
            case "remove":
                m.remove(k);
                return name(old);
            case "remove value":
            case "entrySet remove":
                if (same) {
                    m.remove(k);
                }
                return "" + same;
            case "computeIfAbsent":
                return m.computeIfAbsent(k, x -> "n");
            case "computeIfPresent":
                return name(m.computeIfPresent(k, (x, v) -> "n"));
            case "computeIfPresent null":
                return name(m.computeIfPresent(k, (x, v) -> null));
            case "compute":
                return name(m.compute(k, (x, v) -> "n"));
            case "compute null":
                return name(m.compute(k, (x, v) -> null));
            case "merge":
                return name(m.merge(k, "n", (a, b) -> "m"));
            case "merge null":
                return name(m.merge(k, "n", (a, b) -> null));
            case "contains":
            case "containsValue":
            case "values contains":
                return "" + m.containsValue("v" + k);
            case "entrySet contains":
                return "" + same;
            case "keySet remove":
                return "" + (m.remove(k) != null);
            case "values remove":
                return "" + m.values().remove("v" + k);
            default:
                throw new AssertionError(call);
        }
    }

    static Hashtable<Object, Object> table(boolean properties) {
        Hashtable<Object, Object> table = properties ? new Properties() : new Hashtable<>();
        for (String k : new String[] {"a", "b", "c"}) {
            table.put(key(k), value("v" + k));
        }
        return table;
    }

    // The mappings by name, after checking that each is found, once, and counted.
    static Map<String, String> read(Hashtable<Object, Object> table) {
        Map<String, String> held = new TreeMap<>();
        int walked = 0;
        for (Object k : Collections.list(table.keys())) {
            walked++;
            Object v = table.get(k);
            if (v == null || held.put(k.toString(), v.toString()) != null) {
                throw new AssertionError("lost or twice: " + k);
            }
        }
        if (walked != table.size()) {
            throw new AssertionError("size " + table.size() + ", walked " + walked);
        }
        return held;
    }

    static void once() {
        int cases = 0;
        for (boolean properties : new boolean[] {false, true}) {
            for (String call : CALLS) {
                for (String change : CHANGES) {
                    for (String k : new String[] {"b", "d"}) {
                        for (boolean match : new boolean[] {false, true}) {
                            cases++;
                            String label = (properties ? "Properties " : "Hashtable ") + call + " " + k + ", " + change
                                    + (match ? " on the match" : " at once");
                            check(label, properties, call, change, k, match);
                        }
                    }
                }
            }
        }
        System.out.println(cases + " cases");
    }

    static final Set<String> VALUE_SEARCHES = Set.of("contains", "containsValue", "values contains", "values remove");

    static void check(String label, boolean properties, String call, String change, String k, boolean match) {
        Hashtable<Object, Object> table = table(properties);
        boolean[] ran = new boolean[1];
        onMatch = match;
        hook = () -> {
            ran[0] = true;
            change(change, table, null);
        };
        String result;
        try {
            result = call(call, table, k);
        } catch (ConcurrentModificationException e) {
            result = "ConcurrentModificationException";
        } catch (RuntimeException e) {
            result = e.toString();
        }
        hook = null;
        Map<String, String> model = new TreeMap<>(Map.of("a", "va", "b", "vb", "c", "vc"));
        if (ran[0]) {
            change(change, null, model);
        }
        // Hashtable's iterators are fail-fast, so a walk the change got under ends, removing nothing.
        boolean failedFast = !properties && call.equals("values remove") && !change.equals("none")
                && result.equals("ConcurrentModificationException");
        String expected = failedFast ? result : model(call, model, k);
        // A value search that found the value answers so, though the change then removed it.
        if (ran[0] && match && k.equals("b") && VALUE_SEARCHES.contains(call) && !call.equals("values remove")) {
            expected = "true";
        }
        // A Properties walk has its next mapping lined up, and hands it out though the change removed it.
        if (ran[0] && properties && k.equals("b") && call.equals("values remove") && result.equals("true")) {
            expected = result;
        }
        Map<String, String> held;
        try {
            held = read(table);
        } catch (AssertionError e) {
            System.out.println(label + ": " + e.getMessage());
            return;
        }
        boolean removesTarget = change.equals("found") || change.equals("found and after") || change.equals("all");
        if (!properties && ran[0] && k.equals("b") && removesTarget) {
            return;
        }
        if (!result.equals(expected) || !held.equals(model)) {
            System.out.println(label + ": " + result + (held.equals(model) ? "" : " " + held)
                    + ", after the change " + expected);
        }
    }

    // equals changes the table every time it is asked: each call ends, and the table stays whole.
    static void always() {
        String[] changes = {"put back", "add", "grow", "remove", "clear and put"};
        int cases = 0;
        for (boolean properties : new boolean[] {false, true}) {
            for (String change : changes) {
                Map<String, Integer> refused = new TreeMap<>();
                for (String call : CALLS) {
                    for (String k : new String[] {"b", "d"}) {
                        cases++;
                        Hashtable<Object, Object> table = table(properties);
                        int[] added = new int[1];
                        onMatch = false;
                        every = true;
                        hook = () -> {
                            switch (change) {
                                case "put back" -> {
                                    Object v = table.remove(key("b"));
                                    table.put(key("b"), v == null ? value("vb") : v);
                                }
                                case "add" -> {
                                    if (added[0] < 500) {
                                        table.put(key("h" + added[0]++), value("w"));
                                    }
                                }
                                case "grow" -> {
                                    for (int i = 0; i < 8 && added[0] < 2000; i++) {
                                        table.put(new K("h" + added[0], added[0]++), value("w"));
                                    }
                                }
                                case "remove" -> table.remove(key("a"));
                                default -> {
                                    table.clear();
                                    table.put(key("b"), value("vb"));
                                }
                            }
                        };
                        try {
                            call(call, table, k);
                        } catch (ConcurrentModificationException e) {
                            refused.merge(call + " " + k, 1, Integer::sum);
                        }
                        hook = null;
                        every = false;
                        read(table);
                    }
                }
                System.out.println((properties ? "Properties " : "Hashtable ") + change + " every time, refused: "
                        + refused.keySet());
            }
        }
        System.out.println(cases + " cases");
    }

    // How often a search compares before it gives up, with one mapping in the chain, so a walk is
    // one comparison. For b, equals removes the mapping and puts it back; for d, which is absent,
    // equals gives the chain another head.
    static void tries() {
        keysOnly = true;
        every = true;
        onMatch = false;
        for (boolean properties : new boolean[] {false, true}) {
            for (String k : new String[] {"b", "d"}) {
                Map<String, List<String>> outcomes = new TreeMap<>();
                for (String call : CALLS) {
                    if (VALUE_SEARCHES.contains(call)) {
                        continue;
                    }
                    Hashtable<Object, Object> table = properties ? new Properties() : new Hashtable<>();
                    table.put(key("b"), value("vb"));
                    int[] asked = {0};
                    Object[] head = {key("b")};
                    hook = () -> {
                        asked[0]++;
                        if (k.equals("b")) {
                            Object v = table.remove(key("b"));
                            table.put(key("b"), v);
                        } else {
                            table.remove(head[0]);
                            head[0] = key("h" + asked[0]);
                            table.put(head[0], value("w"));
                        }
                    };
                    String end = "answers";
                    try {
                        call(call, table, k);
                    } catch (ConcurrentModificationException e) {
                        end = "refused";
                    }
                    hook = null;
                    outcomes.computeIfAbsent(asked[0] + " comparisons, " + end, o -> new ArrayList<>()).add(call);
                }
                outcomes.forEach((outcome, calls) -> System.out.println(
                        (properties ? "Properties " : "Hashtable ") + k + ": " + outcome + ": " + calls));
            }
        }
    }

    public static void main(String[] args) {
        once();
        always();
        tries();
    }
}
