import java.util.*;

/**
 * A subclass's rehash() that puts the key being added. The table holds the key once, with the
 * outer call's value. The JVM's Hashtable holds it twice and its Properties calls no rehash().
 */
public class HashtableRehashPuts {
    static final class K {
        final String name;

        K(String name) {
            this.name = name;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof K k && k.name.equals(name);
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    static Object target;
    static boolean armed;
    static boolean before;

    static Hashtable<Object, Object> make(boolean properties) {
        if (properties) {
            return new Properties() {
                @Override
                protected void rehash() {
                    if (!before) {
                        super.rehash();
                    }
                    if (armed) {
                        armed = false;
                        put(target, "from rehash");
                    }
                    if (before) {
                        super.rehash();
                    }
                }
            };
        }
        return new Hashtable<>() {
            @Override
            protected void rehash() {
                if (!before) {
                    super.rehash();
                }
                if (armed) {
                    armed = false;
                    put(target, "from rehash");
                }
                if (before) {
                    super.rehash();
                }
            }
        };
    }

    public static void main(String[] args) {
        String[] methods = {"put", "putIfAbsent", "computeIfAbsent", "compute", "merge", "putAll"};
        int cases = 0;
        for (boolean first : new boolean[] {false, true}) {
            for (boolean properties : new boolean[] {false, true}) {
                for (String method : methods) {
                    for (boolean strings : new boolean[] {false, true}) {
                        before = first;
                        Hashtable<Object, Object> table = make(properties);
                        for (int i = 0; i < 8; i++) {
                            table.put(strings ? "s" + i : new K("k" + i), i);
                        }
                        target = strings ? "target" : new K("target");
                        armed = true;
                        Object result = switch (method) {
                            case "put" -> table.put(target, "outer");
                            case "putIfAbsent" -> table.putIfAbsent(target, "outer");
                            case "computeIfAbsent" -> table.computeIfAbsent(target, k -> "outer");
                            case "compute" -> table.compute(target, (k, v) -> "outer");
                            case "merge" -> table.merge(target, "outer", (a, b) -> "merged");
                            default -> {
                                table.putAll(Map.of(target, "outer"));
                                yield null;
                            }
                        };
                        List<Object> held = new ArrayList<>();
                        table.forEach((k, v) -> {
                            if (k.equals(target)) {
                                held.add(v);
                            }
                        });
                        boolean returned = method.startsWith("put") ? result == null : "outer".equals(result);
                        if (armed || !returned || table.size() != 9 || !held.equals(List.of("outer"))) {
                            System.out.println(first + " " + properties + " " + method + " " + strings + ": "
                                    + result + " " + table.size() + " " + held + " " + armed);
                        }
                        cases++;
                    }
                }
            }
        }
        System.out.println(cases + " cases");
    }
}
