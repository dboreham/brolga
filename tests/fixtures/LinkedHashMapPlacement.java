import java.util.*;
/**
 * Where mappings land when putFirst, putLast, put, every other writing and reading method, clone and
 * the hooks run inside one another, and after a throw, in insertion and access order.
 */
public class LinkedHashMapPlacement {
    static class M extends LinkedHashMap<String, Integer> {
        String inPut = "", inHook = "";
        M(boolean access) { super(8, .75f, access); put("a", 1); put("b", 2); put("c", 3); }
        void run(String what) {
            for (String step : what.split(" ")) {
                String[] p = step.split(":");
                switch (p[0]) {
                    case "put" -> put(p[1], 7);
                    case "first" -> putFirst(p[1], 7);
                    case "last" -> putLast(p[1], 7);
                    case "rfirst" -> reversed().putFirst(p[1], 7);
                    case "rlast" -> reversed().putLast(p[1], 7);
                    case "get" -> get(p[1]);
                    case "def" -> getOrDefault(p[1], 0);
                    case "absent" -> putIfAbsent(p[1], 7);
                    case "compute" -> compute(p[1], (k, v) -> 7);
                    case "computeAbsent" -> computeIfAbsent(p[1], k -> 7);
                    case "computePresent" -> computeIfPresent(p[1], (k, v) -> 7);
                    case "merge" -> merge(p[1], 7, (x, y) -> y);
                    case "replace" -> replace(p[1], 7);
                    case "replace3" -> replace(p[1], get(p[1]), 7);
                    case "replaceAll" -> replaceAll((k, v) -> v);
                    case "putAll" -> putAll(Map.of(p[1], 7));
                    case "remove" -> remove(p[1]);
                    case "clear" -> clear();
                    case "clone" -> { @SuppressWarnings("unchecked") M copy = (M) clone(); copy.inPut = ""; copy.inHook = ""; System.out.print("copy=" + copy.keySet()); copy.put("x", 1); copy.put("y", 1); copy.put("a", 1); System.out.print(copy.keySet()); copy.putLast("z", 1); copy.put("w", 1); System.out.print(copy.keySet() + " "); }
                    case "fail" -> throw new IllegalStateException();
                    case "failCompute" -> { try { compute("b", (k, v) -> { throw new IllegalStateException(); }); } catch (IllegalStateException e) { } }
                    case "failFirst" -> { try { putFirst("boom", 0); } catch (IllegalStateException e) { } }
                    default -> throw new AssertionError(step);
                }
            }
        }
        @Override public Integer put(String k, Integer v) {
            if (k.equals("boom")) throw new IllegalStateException();
            String todo = inPut;
            if (k.equals("k") && !todo.isEmpty()) { inPut = ""; run(todo); }
            return super.put(k, v);
        }
        @Override protected boolean removeEldestEntry(Map.Entry<String, Integer> e) {
            String todo = inHook;
            if (!todo.isEmpty()) { inHook = ""; run(todo); }
            return false;
        }
    }
    public static void main(String[] args) {
        String[] inner = {"put:n", "put:b", "first:n", "first:b", "last:n", "last:b", "rfirst:n", "rlast:n", "get:b", "def:b", "absent:n", "absent:b", "compute:n", "compute:b", "computeAbsent:n", "computeAbsent:b", "computePresent:b", "merge:n", "merge:b", "replace:b", "replace3:b", "replaceAll", "putAll:n", "putAll:b", "remove:b", "clear", "clone", "fail", "failFirst", "failCompute", "failFirst put:n get:b", "last:n put:m get:b", "first:n put:m get:b", "clone first:n clone", "last:n clone"};
        for (boolean access : new boolean[] {false, true})
            for (String outer : new String[] {"first:k", "last:k", "put:k", "first:a", "rfirst:k"})
                for (String in : inner) {
                    for (boolean hook : new boolean[] {false, true}) {
                        if (hook && outer.endsWith(":a")) continue;
                        M m = new M(access);
                        if (hook) m.inHook = in; else m.inPut = in;
                        System.out.print(access + " " + outer + (hook ? " hook " : " put ") + in + " -> ");
                        String end = "";
                        try {
                            if (outer.endsWith(":a")) { m.inPut = ""; M2 n = new M2(access); n.inPut = in; m = n; }
                            m.run(outer);
                        } catch (IllegalStateException e) { end = "threw "; }
                        m.inPut = ""; m.inHook = "";
                        m.put("after", 6);
                        m.get("c");
                        System.out.println(end + m.keySet());
                    }
                }
    }
    /** Runs what is inside a put of "a", which the map holds. */
    static class M2 extends M {
        M2(boolean access) { super(access); }
        @Override public Integer put(String k, Integer v) {
            String todo = inPut;
            if (k.equals("a") && todo != null && !todo.isEmpty()) { inPut = ""; run(todo); }
            return super.put(k, v);
        }
    }
}
