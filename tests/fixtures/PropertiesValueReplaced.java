import java.util.*;

/**
 * Every write of a Hashtable and a Properties that first compares a value, while that value's equals
 * puts another value at the key. The write still acts on the mapping, as on the JVM, so the value
 * that equals put there is removed or overwritten.
 */
public class PropertiesValueReplaced {
    static Runnable hook;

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
            Runnable run = hook;
            hook = null;
            if (run != null) {
                run.run();
            }
            return other instanceof V v && v.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final String[] CALLS = {
        "remove value", "replace value", "entrySet remove", "entrySet removeAll", "entrySet retainAll",
        "values remove", "values removeAll", "values retainAll", "replaceAll",
    };

    static Object call(String call, Hashtable<Object, Object> t, Runnable replace) {
        V given = new V("v");
        hook = call.equals("replaceAll") ? null : replace;
        return switch (call) {
            case "remove value" -> t.remove("k", given);
            case "replace value" -> t.replace("k", given, new V("new"));
            case "entrySet remove" -> t.entrySet().remove(Map.entry("k", given));
            case "entrySet removeAll" -> t.entrySet().removeAll(List.of(Map.entry("k", given)));
            case "entrySet retainAll" -> t.entrySet().retainAll(List.of(Map.entry("k", given)));
            case "values remove" -> t.values().remove(given);
            case "values removeAll" -> t.values().removeAll(List.of(given));
            case "values retainAll" -> t.values().retainAll(List.of(given));
            default -> {
                // The function puts an equal value, so the two are compared.
                boolean[] first = {true};
                t.replaceAll((k, v) -> {
                    if (first[0]) {
                        first[0] = false;
                        t.put("k", new V("v"));
                        hook = replace;
                    }
                    return new V("result");
                });
                yield "done";
            }
        };
    }

    public static void main(String[] args) {
        for (boolean properties : new boolean[] {false, true}) {
            for (String call : CALLS) {
                // Hashtable's replaceAll compares no value.
                if (!properties && call.equals("replaceAll")) {
                    continue;
                }
                Hashtable<Object, Object> t = properties ? new Properties() : new Hashtable<>();
                t.put("k", new V("v"));
                boolean[] ran = {false};
                Object result;
                try {
                    result = call(call, t, () -> {
                        ran[0] = true;
                        t.put("k", new V("different"));
                    });
                } catch (ConcurrentModificationException e) {
                    result = "ConcurrentModificationException";
                }
                hook = null;
                System.out.println((properties ? "Properties " : "Hashtable ") + call + ": " + result + " " + t
                        + (ran[0] ? "" : " (not compared)"));
            }
        }
    }
}
