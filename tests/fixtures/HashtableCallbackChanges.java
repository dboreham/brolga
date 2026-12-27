import java.util.*;
import java.util.function.Consumer;

/**
 * The views' toString and hashCode of a Hashtable and a Properties that a key or value changes, or that
 * hold themselves, what hashCode asks of a subclass, and how often computeIfPresent, compute and merge
 * hash their key when the function returns null.
 */
public class HashtableCallbackChanges {
    static final StringBuilder calls = new StringBuilder();

    static final class K {
        final String name;
        final int hash;
        Runnable onText;
        Runnable onHash;

        K(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public String toString() {
            calls.append("text ").append(name).append("; ");
            Runnable run = onText;
            if (run != null) {
                onText = null;
                run.run();
            }
            return name;
        }

        @Override
        public int hashCode() {
            calls.append("hash ").append(name).append("; ");
            Runnable run = onHash;
            if (run != null) {
                onHash = null;
                run.run();
            }
            return hash;
        }
    }

    static Hashtable<Object, Object> make(boolean properties) {
        return properties ? new Properties() : new Hashtable<>();
    }

    static void show(String label, java.util.function.Supplier<Object> call) {
        calls.setLength(0);
        String result;
        try {
            result = String.valueOf(call.get());
        } catch (Throwable e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println(label + ": " + result);
    }

    static void views() {
        for (String change : new String[] {"clear", "remove", "grow"}) {
            for (int view = 0; view < 3; view++) {
                Hashtable<Object, Object> table = new Hashtable<>();
                K a = new K("a", 1);
                K b = new K("b", 2);
                table.put(a, a);
                table.put(b, b);
                b.onText = () -> {
                    if (change.equals("clear")) {
                        table.clear();
                    } else if (change.equals("remove")) {
                        table.remove(a);
                    } else {
                        for (int i = 0; i < 20; i++) {
                            table.put("z" + i, i);
                        }
                    }
                };
                Object shown = view == 0 ? table.keySet() : view == 1 ? table.entrySet() : table.values();
                show("view " + view + " " + change, shown::toString);
            }
        }
    }

    static void asksOfASubclass() {
        for (int claimed : new int[] {0, 1, 2, 5}) {
            Hashtable<Object, Object> table = new Hashtable<>() {
                @Override
                public int size() {
                    calls.append("size; ");
                    return claimed;
                }

                @Override
                public boolean isEmpty() {
                    calls.append("isEmpty; ");
                    return false;
                }

                @Override
                public Set<Map.Entry<Object, Object>> entrySet() {
                    calls.append("entrySet; ");
                    return super.entrySet();
                }
            };
            table.put("a", 1);
            table.put("b", 2);
            show("hashCode when size() says " + claimed, table::hashCode);
            System.out.println("  " + calls);
        }
        Properties properties = new Properties() {
            @Override
            public Set<Map.Entry<Object, Object>> entrySet() {
                calls.append("entrySet; ");
                return super.entrySet();
            }
        };
        properties.put("a", "b");
        show("Properties subclass hashCode", properties::hashCode);
        System.out.println("  " + calls);
    }

    static void selves(boolean properties) {
        String kind = properties ? "Properties " : "Hashtable ";
        Map<String, Consumer<Hashtable<Object, Object>>> shapes = new LinkedHashMap<>();
        shapes.put("empty", t -> { });
        shapes.put("as value", t -> t.put("k", t));
        shapes.put("as key and value", t -> t.put(t, t));
        shapes.put("as key, with another", t -> {
            t.put(t, "v");
            t.put("k", "w");
        });
        shapes.put("in a list", t -> t.put("k", new ArrayList<>(List.of(t))));
        shapes.forEach((shape, fill) -> {
            Hashtable<Object, Object> table = make(properties);
            fill.accept(table);
            show(kind + shape, table::hashCode);
            show(kind + shape + " again", table::hashCode);
        });
    }

    // The change runs in the hashCode of whichever value is hashed first.
    static void hashes() {
        String[] changes = {"nested", "throws", "clear", "remove first", "remove other", "replace others", "add", "clone"};
        for (String change : changes) {
            Hashtable<Object, Object> table = new Hashtable<>();
            List<K> values = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                values.add(new K("v" + i, 1 << (4 * i)));
                table.put(i == 1 ? 12 : i, values.get(i));
            }
            Runnable run = () -> {
                values.forEach(v -> v.onHash = null);
                switch (change) {
                    case "nested" -> System.out.println("  inner " + table.hashCode());
                    case "throws" -> throw new IllegalStateException();
                    case "clear" -> table.clear();
                    case "remove first" -> table.remove(3);
                    case "remove other" -> table.remove(12);
                    case "replace others" -> {
                        table.put(0, "n0");
                        table.put(12, "n1");
                    }
                    case "add" -> table.put(4, 4);
                    default -> System.out.println("  clone " + table.clone().equals(table));
                }
            };
            values.forEach(v -> v.onHash = run);
            show("hashCode " + change, table::hashCode);
            System.out.println("  " + calls);
            values.forEach(v -> v.onHash = null);
            // After a throw the JVM's Hashtable answers 0 (HashtableCallbackDifferences).
            if (!change.equals("throws")) {
                show("hashCode after " + change, table::hashCode);
            }
        }
    }

    // Properties hashes keys, so a key can change it. Every mapping weighs 100, so the order they
    // are asked in does not show.
    static void keyHashes() {
        for (String change : new String[] {"clear", "remove others", "replace own", "add", "throws"}) {
            Properties table = new Properties();
            List<K> keys = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                keys.add(new K("k", 10 * (i + 1)));
                table.put(keys.get(i), Integer.valueOf(10 * (i + 1) ^ 100));
            }
            for (K key : keys) {
                key.onHash = () -> {
                    keys.forEach(k -> k.onHash = null);
                    switch (change) {
                        case "clear" -> table.clear();
                        case "remove others" -> table.keySet().removeIf(k -> k != key);
                        case "replace own" -> table.put(key, Integer.valueOf(key.hash ^ 7));
                        case "add" -> table.put("z", "z");
                        default -> throw new IllegalStateException();
                    }
                };
            }
            show("Properties key " + change, table::hashCode);
            keys.forEach(k -> k.onHash = null);
            show("Properties after key " + change, table::hashCode);
        }
    }

    static void computedNull() {
        for (boolean properties : new boolean[] {false, true}) {
            for (String method : new String[] {"computeIfPresent", "compute", "merge"}) {
                for (String change : new String[] {"none", "add another", "replace own"}) {
                    Hashtable<Object, Object> table = make(properties);
                    K key = new K("k", 7);
                    table.put(key, "v");
                    Runnable run = () -> {
                        if (change.equals("add another")) {
                            table.put("other", "x");
                        } else if (change.equals("replace own")) {
                            table.put("k", "y");
                        }
                    };
                    calls.setLength(0);
                    String result;
                    try {
                        result = String.valueOf(switch (method) {
                            case "computeIfPresent" -> table.computeIfPresent(key, (k, v) -> {
                                run.run();
                                return null;
                            });
                            case "compute" -> table.compute(key, (k, v) -> {
                                run.run();
                                return null;
                            });
                            default -> table.merge(key, "m", (a, b) -> {
                                run.run();
                                return null;
                            });
                        });
                    } catch (ConcurrentModificationException e) {
                        result = e.getClass().getSimpleName();
                    }
                    String asked = calls.toString();
                    System.out.println((properties ? "Properties " : "Hashtable ") + method + " " + change + ": "
                            + result + " " + asked + table.containsKey(key));
                }
            }
        }
    }

    public static void main(String[] args) {
        hashes();
        selves(false);
        selves(true);
        views();
        asksOfASubclass();
        keyHashes();
        computedNull();
    }
}
