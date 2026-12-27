import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/** Walks of a Properties, and of a Hashtable beside it, that change the table. */
public class PropertiesWalk {
    interface Walk {
        void walk(Hashtable<Object, Object> table, List<String> seen, Consumer<String> then);
    }

    static final String[] WALKS = {"keySet", "entrySet", "values", "keys", "elements", "forEach", "replaceAll",
        "stream", "keys forEach", "removeIf"};

    static Walk walk(String name) {
        return switch (name) {
            case "keySet" -> (t, seen, then) -> { for (Object k : t.keySet()) visit(k, seen, then); };
            case "entrySet" -> (t, seen, then) -> {
                for (var e : t.entrySet()) visit(e.getKey() + "" + e.getValue(), seen, then);
            };
            case "values" -> (t, seen, then) -> { for (Object v : t.values()) visit(v, seen, then); };
            case "keys" -> (t, seen, then) -> {
                for (var e = t.keys(); e.hasMoreElements();) visit(e.nextElement(), seen, then);
            };
            case "elements" -> (t, seen, then) -> {
                for (var e = t.elements(); e.hasMoreElements();) visit(e.nextElement(), seen, then);
            };
            case "forEach" -> (t, seen, then) -> t.forEach((k, v) -> visit(k + "" + v, seen, then));
            case "replaceAll" -> (t, seen, then) -> t.replaceAll((k, v) -> {
                visit(k + "" + v, seen, then);
                return v + "+";
            });
            case "stream" -> (t, seen, then) -> t.keySet().stream().forEach(k -> visit(k, seen, then));
            case "keys forEach" -> (t, seen, then) -> t.keySet().forEach(k -> visit(k, seen, then));
            default -> (t, seen, then) -> t.keySet().removeIf(k -> {
                visit(k, seen, then);
                return false;
            });
        };
    }

    static void visit(Object found, List<String> seen, Consumer<String> then) {
        seen.add(String.valueOf(found));
        then.accept(String.valueOf(found).substring(0, 1).toLowerCase());
    }

    static Hashtable<Object, Object> table(boolean properties) {
        Hashtable<Object, Object> table = properties ? new Properties() : new Hashtable<>();
        for (String key : new String[] {"a", "b", "d", "e"}) {
            table.put(key, key + "0");
        }
        return table;
    }

    static void change(Hashtable<Object, Object> t, String how, String current) {
        switch (how) {
            case "add" -> t.put("c", "c0");
            case "add many" -> {
                for (int i = 0; i < 30; i++) {
                    t.put("z" + i, "z");
                }
            }
            case "remove others" -> {
                for (String key : new String[] {"a", "b", "d", "e"}) {
                    if (!key.equals(current)) {
                        t.remove(key);
                    }
                }
            }
            case "remove self" -> t.remove(current);
            case "remove all" -> {
                for (String key : new String[] {"a", "b", "d", "e"}) {
                    t.remove(key);
                }
            }
            case "replace" -> {
                for (String key : new String[] {"a", "b", "d", "e"}) {
                    t.put(key, key.toUpperCase());
                }
            }
            default -> t.clear();
        }
    }

    static void walks(boolean properties) {
        for (String name : WALKS) {
            for (String how : new String[] {"add", "add many", "remove others", "remove self",
                "remove all", "replace", "clear"}) {
                var table = table(properties);
                List<String> seen = new ArrayList<>();
                boolean[] done = {false};
                String result;
                try {
                    walk(name).walk(table, seen, current -> {
                        if (!done[0]) {
                            done[0] = true;
                            change(table, how, current);
                        }
                    });
                    result = "completes";
                } catch (RuntimeException e) {
                    result = e.getClass().getSimpleName();
                }
                // The two tables walk in different orders, and whether a walk visits an added mapping is open.
                if (result.equals("completes")) {
                    long old = seen.stream().map(v -> v.substring(0, 1)).filter("abde"::contains).distinct().count();
                    boolean linesUp = !name.equals("stream") && !name.equals("keys forEach");
                    // A Hashtable's keys() and elements() may miss a mapping while many are added.
                    if (how.equals("add") || how.equals("add many") && properties) {
                        result += " old " + old;
                        // The class documentation: each mapping there at the start, exactly once.
                        if (properties) {
                            result += " visits " + seen.stream().filter(v -> "abde".contains(v.substring(0, 1))).count();
                        }
                    } else if (how.equals("remove self")) {
                        result += " seen " + seen.size();
                    } else if (how.startsWith("remove") || how.equals("clear")) {
                        // A stream and forEach of a view may see one more here than on the JVM.
                        result += linesUp ? " seen " + seen.size() : "";
                    } else if (how.equals("replace")) {
                        result += " replaced " + seen.stream().filter(v -> !v.contains("0")).count();
                    }
                }
                String left = switch (how) {
                    case "add", "add many", "remove others", "remove self" -> table.size() + " mappings";
                    default -> new TreeMap<>(table).toString();
                };
                System.out.println(name + ", " + how + ": " + result + ", " + left);
            }
        }
    }

    static void computes(boolean properties) {
        for (String op : new String[] {"compute", "computeIfAbsent", "computeIfPresent", "merge"}) {
            for (String how : new String[] {"add", "remove others", "remove self", "replace", "clear", "add self",
                "add again", "remove self, null", "add again, null", "add self, throws", "add self, caught"}) {
                var t = table(properties);
                // "j" shares a place with no other key on the JVM.
                String key = op.equals("computeIfAbsent") ? "j" : "d";
                java.util.function.Supplier<String> body = () -> {
                    if (how.startsWith("add self")) {
                        try {
                            t.put(key, "self");
                        } catch (IllegalStateException e) {
                            if (!how.endsWith("caught")) {
                                throw e;
                            }
                        }
                        if (how.endsWith("throws")) {
                            throw new IllegalArgumentException();
                        }
                    } else if (how.startsWith("add again")) {
                        t.remove(key);
                        t.put(key, "again");
                    } else {
                        change(t, how.replace(", null", ""), key);
                    }
                    return how.endsWith(", null") ? null : "R";
                };
                String result;
                try {
                    Object value = switch (op) {
                        case "compute" -> t.compute(key, (k, o) -> body.get());
                        case "computeIfAbsent" -> t.computeIfAbsent(key, k -> body.get());
                        case "computeIfPresent" -> t.computeIfPresent(key, (k, o) -> body.get());
                        default -> t.merge(key, "m", (o, n) -> body.get());
                    };
                    result = "gives " + value;
                } catch (RuntimeException e) {
                    result = e.getClass().getSimpleName()
                            + (e instanceof IllegalStateException ? " " + e.getMessage() : "");
                }
                System.out.println(op + ", " + how + ": " + result + ", " + new TreeMap<>(t));
            }
        }
    }

    static void absent() {
        for (String op : new String[] {"computeIfAbsent", "compute"}) {
            for (String how : new String[] {"add self", "nested"}) {
                Properties p = new Properties();
                java.util.function.Supplier<Object> body = () -> {
                    if (how.equals("add self")) {
                        p.put("q", "self");
                    } else {
                        p.computeIfAbsent("q", k -> "inner");
                    }
                    return "R";
                };
                try {
                    Object value = op.equals("compute") ? p.compute("q", (k, v) -> body.get())
                            : p.computeIfAbsent("q", k -> body.get());
                    System.out.println(op + " absent, " + how + ": gives " + value);
                } catch (IllegalStateException e) {
                    System.out.println(op + " absent, " + how + ": " + e.getMessage() + " " + p);
                }
            }
        }
    }

    // The key of a computation that threw is written like any other.
    static void thrown() {
        for (String op : new String[] {"computeIfAbsent", "compute"}) {
            Properties p = new Properties();
            java.util.function.Supplier<Object> body = () -> {
                throw new IllegalArgumentException();
            };
            try {
                if (op.equals("compute")) {
                    p.compute("q", (k, v) -> body.get());
                } else {
                    p.computeIfAbsent("q", k -> body.get());
                }
            } catch (IllegalArgumentException e) {
                System.out.println(op + " threw " + p.put("q", "after") + " " + p);
            }
        }
    }

    // Every call on the key whose value is being computed, while it is absent.
    static void reserved() {
        Map<String, Function<Properties, Object>> calls = new LinkedHashMap<>();
        calls.put("put", p -> p.put("q", "x"));
        calls.put("setProperty", p -> p.setProperty("q", "x"));
        calls.put("putIfAbsent", p -> p.putIfAbsent("q", "x"));
        calls.put("remove", p -> p.remove("q"));
        calls.put("remove value", p -> p.remove("q", "x"));
        calls.put("replace", p -> p.replace("q", "x"));
        calls.put("replace value", p -> p.replace("q", "x", "y"));
        calls.put("compute", p -> p.compute("q", (k, v) -> null));
        calls.put("computeIfAbsent", p -> p.computeIfAbsent("q", k -> null));
        calls.put("computeIfPresent", p -> p.computeIfPresent("q", (k, v) -> "z"));
        calls.put("merge", p -> p.merge("q", "m", (a, b) -> "z"));
        calls.put("putAll", p -> {
            p.putAll(Map.of("q", "x"));
            return "";
        });
        calls.put("keySet remove", p -> p.keySet().remove("q"));
        calls.put("get", p -> p.get("q"));
        calls.put("containsKey", p -> p.containsKey("q"));
        calls.put("size", p -> p.size());
        calls.put("clear", p -> {
            p.clear();
            return "";
        });
        calls.forEach((name, call) -> {
            for (boolean absent : new boolean[] {true, false}) {
                Properties p = new Properties();
                p.put("other", "o");
                String[] inner = {""};
                Function<String, Object> body = k -> {
                    try {
                        inner[0] = String.valueOf(call.apply(p));
                    } catch (IllegalStateException e) {
                        inner[0] = e.getMessage();
                    }
                    return "R";
                };
                Object outer = absent ? p.computeIfAbsent("q", k -> body.apply("q"))
                        : p.compute("q", (k, v) -> body.apply("q"));
                System.out.println(name + " while computing, " + absent + ": " + inner[0] + ", " + outer + " "
                        + new TreeMap<>(p));
            }
        });
    }

    // A filter that changes the mapping it is asked about.
    static void filters() {
        for (String view : new String[] {"keySet", "values", "entrySet"}) {
            for (String how : new String[] {"replace", "equal", "add again", "remove"}) {
                Properties p = new Properties();
                p.put("a", "1");
                Collection<?> c = view.equals("keySet") ? p.keySet()
                        : view.equals("values") ? p.values() : p.entrySet();
                boolean removed = c.removeIf(x -> {
                    if (how.equals("replace")) {
                        p.put("a", "2");
                    } else if (how.equals("equal")) {
                        p.put("a", new String("1"));
                    } else {
                        p.remove("a");
                        if (how.equals("add again")) {
                            p.put("a", "1");
                        }
                    }
                    return true;
                });
                System.out.println(view + " removeIf, " + how + ": " + removed + " " + p);
            }
        }
        Properties p = new Properties();
        p.put("a", "a");
        for (String key : new String[] {"a", "b"}) {
            try {
                System.out.println("merge null " + p.merge(key, null, (v, w) -> "x"));
            } catch (NullPointerException e) {
                System.out.println("merge null refused " + p);
            }
        }
    }

    static void iterators() {
        Properties p = new Properties();
        p.put("a", "1");
        p.put("b", "2");
        var entries = p.entrySet().iterator();
        var first = entries.next();
        p.remove("a");
        p.remove("b");
        System.out.println("has another " + entries.hasNext());
        var second = entries.next();
        System.out.println("both " + new TreeSet<>(List.of(first.toString(), second.toString())));
        System.out.println("removed " + new TreeSet<>(List.of(first.getValue(), second.getValue())) + " " + entries.hasNext());
        System.out.println("set " + second.setValue("9").toString().length() + " " + second.getValue());
        entries.remove();
        for (Runnable call : new Runnable[] {entries::remove, entries::next}) {
            try {
                call.run();
            } catch (RuntimeException e) {
                System.out.println(e.getClass().getSimpleName());
            }
        }
        p.put("a", "1");
        var keys = p.keySet().iterator();
        keys.next();
        p.remove("a");
        p.put("a", "new");
        keys.remove();
        System.out.println("removes by key " + p);
        p.put("a", "1");
        System.out.println("keys() is an Iterator " + (p.keys() instanceof Iterator));
        System.out.println("elements() is an Iterator " + (p.elements() instanceof Iterator));
        int[] calls = {0};
        p.replaceAll((k, v) -> {
            if (calls[0]++ < 2) {
                p.put(k, new String((String) v));
            }
            return v + "+";
        });
        System.out.println("an equal value: " + calls[0] + " call, " + p);
        calls[0] = 0;
        p.replaceAll((k, v) -> {
            if (calls[0]++ == 0) {
                p.put(k, "other");
            }
            return v + "+";
        });
        System.out.println("another value: " + calls[0] + " calls, " + p);
    }

    public static void main(String[] args) {
        System.out.println("Properties");
        walks(true);
        computes(true);
        absent();
        thrown();
        reserved();
        filters();
        iterators();
        System.out.println("Hashtable");
        walks(false);
        computes(false);
    }
}
