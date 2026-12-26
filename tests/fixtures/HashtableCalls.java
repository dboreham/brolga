import java.util.*;
import java.util.function.*;

/**
 * The calls of hashCode and equals that each operation of Hashtable and Properties makes on the
 * program's keys and values. Properties visits its entries in another order than OpenJDK's, so the
 * calls of an operation on the whole table are printed sorted.
 *
 * <p>No hashCode here makes the table grow: OpenJDK's Hashtable then looks in the table it had
 * before the call, and this library looks in the one the call left.
 */
public class HashtableCalls {
    static final StringBuilder log = new StringBuilder();

    static final class K {
        final String name;
        int hash;
        int step;
        Runnable onHash;

        K(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            log.append(" h(").append(name).append(')');
            if (onHash != null) {
                Runnable run = onHash;
                onHash = null;
                run.run();
            }
            int answer = hash;
            hash += step;
            return answer;
        }

        @Override
        public boolean equals(Object other) {
            log.append(" e(").append(name).append(',').append(other).append(')');
            return other instanceof K k && k.name.equals(name);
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
            log.append(" vh(").append(name).append(')');
            return name.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            log.append(" ve(").append(name).append(',').append(other).append(')');
            return other instanceof V v && v.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static boolean sorted;

    static void op(String name, Supplier<Object> step) {
        log.setLength(0);
        Object result;
        try {
            result = step.get();
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        String calls = log.toString().trim();
        if (sorted) {
            String[] parts = calls.split(" ");
            Arrays.sort(parts);
            calls = String.join(" ", parts);
        }
        System.out.println(name + " = " + result + " | " + calls);
    }

    static final K[] keys = new K[4];

    static Hashtable<Object, Object> fill(Supplier<Hashtable<Object, Object>> make, int count) {
        Hashtable<Object, Object> table = make.get();
        for (int i = 0; i < count; i++) {
            keys[i] = new K("k" + i, 5);
            table.put(keys[i], new V("v" + i));
        }
        return table;
    }

    interface Keyed {
        Object run(Hashtable<Object, Object> table, Object key);
    }

    static Map<String, Keyed> keyed() {
        Map<String, Keyed> calls = new LinkedHashMap<>();
        calls.put("get", (t, k) -> t.get(k));
        calls.put("containsKey", (t, k) -> t.containsKey(k));
        calls.put("getOrDefault", (t, k) -> t.getOrDefault(k, "d"));
        calls.put("put", (t, k) -> t.put(k, "n"));
        calls.put("remove", (t, k) -> t.remove(k));
        calls.put("putIfAbsent", (t, k) -> t.putIfAbsent(k, "n"));
        calls.put("remove pair", (t, k) -> t.remove(k, new V("v1")));
        calls.put("remove pair held", (t, k) -> t.remove(k, "none"));
        calls.put("replace", (t, k) -> t.replace(k, "n"));
        calls.put("replace pair", (t, k) -> t.replace(k, new V("v1"), "n"));
        calls.put("replace null old", (t, k) -> t.replace(k, null, "n"));
        calls.put("computeIfAbsent", (t, k) -> t.computeIfAbsent(k, x -> "n"));
        calls.put("computeIfPresent", (t, k) -> t.computeIfPresent(k, (x, v) -> "n"));
        calls.put("computeIfPresent null", (t, k) -> t.computeIfPresent(k, (x, v) -> null));
        calls.put("compute", (t, k) -> t.compute(k, (x, v) -> "n"));
        calls.put("compute null", (t, k) -> t.compute(k, (x, v) -> null));
        calls.put("merge", (t, k) -> t.merge(k, "n", (a, b) -> "m"));
        calls.put("merge null", (t, k) -> t.merge(k, "n", (a, b) -> null));
        calls.put("keySet contains", (t, k) -> t.keySet().contains(k));
        calls.put("keySet remove", (t, k) -> t.keySet().remove(k));
        calls.put("entry contains", (t, k) -> t.entrySet().contains(Map.entry(k, new V("v1"))));
        calls.put("entry remove", (t, k) -> t.entrySet().remove(Map.entry(k, new V("v1"))));
        return calls;
    }

    static void keyed(String kind, Supplier<Hashtable<Object, Object>> make) {
        System.out.println("== " + kind + ", keys of one hash code");
        for (var call : keyed().entrySet()) {
            for (int i = 0; i < 4; i++) {
                int at = i;
                Hashtable<Object, Object> table = fill(make, 4);
                op(call.getKey() + " held " + at, () -> call.getValue().run(table, keys[at]));
                Hashtable<Object, Object> other = fill(make, 4);
                op(call.getKey() + " copy " + at, () -> call.getValue().run(other, new K("k" + at, 5)));
            }
            Hashtable<Object, Object> table = fill(make, 3);
            op(call.getKey() + " absent", () -> call.getValue().run(table, new K("z", 5)));
            op(call.getKey() + " again", () -> call.getValue().run(table, new K("z", 5)));
            Hashtable<Object, Object> other = fill(make, 3);
            op(call.getKey() + " other hash", () -> call.getValue().run(other, new K("z", 6)));
        }
    }

    static void changingHashCode(String kind, Supplier<Hashtable<Object, Object>> make) {
        System.out.println("== " + kind + ", hashCode that changes the table");
        for (var call : keyed().entrySet()) {
            for (String change : new String[] {"clear", "remove", "add"}) {
                Hashtable<Object, Object> table = fill(make, 3);
                K key = new K("k1", 5);
                key.onHash = () -> {
                    switch (change) {
                        case "clear" -> table.clear();
                        case "remove" -> table.remove(keys[1]);
                        default -> table.put(new K("k3", 5), "added");
                    }
                };
                op(call.getKey() + " " + change, () -> call.getValue().run(table, key));
                int walked = 0;
                for (Object ignored : table.keySet()) {
                    walked++;
                }
                System.out.println("  size " + table.size() + " walked " + walked + " has k1 " + table.containsKey(keys[1]));
            }
        }
    }

    static void growth() {
        System.out.println("== growth");
        for (var call : keyed().entrySet()) {
            Hashtable<Object, Object> table = fill(() -> new Hashtable<>(4), 3);
            op(call.getKey() + " grows", () -> call.getValue().run(table, new K("z", 7)));
        }
        Hashtable<Object, Object> overridden = new Hashtable<>(1) {
            @Override
            protected void rehash() {
                log.append(" rehash at ").append(size());
                super.rehash();
            }
        };
        for (int i = 0; i < 12; i++) {
            K key = new K("g" + i, i % 3);
            op("put " + i, () -> overridden.put(key, "x"));
        }
        Hashtable<Object, Object> unstable = new Hashtable<>(1);
        K moving = new K("m", 1);
        moving.step = 1;
        op("put unstable", () -> unstable.put(moving, "n"));
        op("stored hash", () -> unstable.hashCode());
    }

    static void overrides() {
        System.out.println("== overridden methods");
        class Logged extends Hashtable<Object, Object> {
            @Override
            public Object get(Object key) {
                log.append(" GET");
                return super.get(key);
            }

            @Override
            public Object put(Object key, Object value) {
                log.append(" PUT");
                return super.put(key, value);
            }

            @Override
            public Object remove(Object key) {
                log.append(" REMOVE");
                return super.remove(key);
            }
        }
        for (var call : keyed().entrySet()) {
            Logged table = new Logged();
            K key = new K("k1", 5);
            table.put(key, "v");
            op(call.getKey() + " present", () -> call.getValue().run(table, key));
            op(call.getKey() + " missing", () -> call.getValue().run(table, new K("q", 4)));
        }
    }

    /** The calls of a Properties entry's equals are not the JVM's, so only its answer is printed. */
    static void entryEquals(String kind, String name, Supplier<Boolean> step) {
        if (kind.equals("Properties")) {
            System.out.println("entry equals " + name + " = " + step.get());
        } else {
            op("entry equals " + name, () -> step.get());
        }
    }

    static void whole(String kind, Supplier<Hashtable<Object, Object>> make) {
        System.out.println("== " + kind + ", whole table");
        sorted = kind.equals("Properties");
        Hashtable<Object, Object> table = fill(make, 4);
        Hashtable<Object, Object> same = fill(make, 4);
        Map<Object, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < 4; i++) {
            map.put(new K("k" + i, 5), new V("v" + i));
        }
        op("equals a map", () -> table.equals(map));
        op("equals its own kind", () -> table.equals(same));
        op("equals itself", () -> table.equals(table));
        op("equals a smaller map", () -> table.equals(Map.of()));
        op("equals a string", () -> table.equals("s"));
        op("hashCode", () -> table.hashCode());
        op("clone", () -> ((Hashtable<?, ?>) table.clone()).size());
        op("replaceAll", () -> {
            table.replaceAll((k, v) -> v);
            return table.size();
        });
        op("forEach", () -> {
            table.forEach((k, v) -> {
            });
            return table.size();
        });
        op("contains", () -> table.contains(new V("q")));
        op("containsValue", () -> table.values().contains(new V("q")));
        sorted = false;
        Hashtable<Object, Object> emptied = fill(make, 1);
        op("retainAll", () -> emptied.keySet().retainAll(List.of()));
        Hashtable<Object, Object> one = fill(make, 1);
        Map.Entry<Object, Object> entry = one.entrySet().iterator().next();
        op("entry hashCode", () -> entry.hashCode());
        entryEquals(kind, "held", () -> entry.equals(Map.entry(entry.getKey(), entry.getValue())));
        entryEquals(kind, "copy", () -> entry.equals(Map.entry(new K("k0", 5), new V("v0"))));
        entryEquals(kind, "other", () -> entry.equals(Map.entry(new K("q", 5), new V("v0"))));
        entryEquals(kind, "nulls", () -> entry.equals(new AbstractMap.SimpleEntry<>(null, null)));
        op("entry setValue", () -> entry.setValue(new V("s")));
        op("contains held", () -> one.contains(one.get(keys[0])));
        op("values remove", () -> one.values().remove(new V("s")));
        Hashtable<Object, Object> last = fill(make, 1);
        op("iterator remove", () -> {
            Iterator<Object> keys = last.keySet().iterator();
            keys.next();
            keys.remove();
            return last.size();
        });
        if (kind.equals("Properties")) {
            Hashtable<Object, Object> nulls = fill(make, 1);
            for (Object probe : new Object[] {new AbstractMap.SimpleEntry<>(null, "v"),
                    new AbstractMap.SimpleEntry<>(keys[0], null), new AbstractMap.SimpleEntry<>(null, null)}) {
                op("entrySet contains " + probe, () -> nulls.entrySet().contains(probe));
                op("entrySet remove " + probe, () -> nulls.entrySet().remove(probe));
            }
        }
        Hashtable<Object, Object> held = fill(make, 2);
        op("remove pair held value", () -> held.remove(keys[1], held.get(keys[1])));
    }

    public static void main(String[] args) {
        keyed("Hashtable", Hashtable::new);
        keyed("Properties", Properties::new);
        changingHashCode("Hashtable", Hashtable::new);
        growth();
        overrides();
        whole("Hashtable", Hashtable::new);
        whole("Properties", Properties::new);
    }
}
