import java.util.*;
import java.util.function.*;

/**
 * Hashtable's Map defaults: a function that changes the table's structure gets
 * ConcurrentModificationException after it returns, with its result dropped; the null rules of
 * each; and the order forEach and replaceAll visit entries, which is the reverse of the iterator.
 */
public class HashtableDefaults {

    static void showStep(String name, Supplier<Object> step) {
        try {
            System.out.println(name + ": " + step.get());
        } catch (Throwable e) {
            System.out.println(name + ": " + e.getClass().getName());
        }
    }

    static Hashtable<String, String> oneEntry() {
        Hashtable<String, String> t = new Hashtable<>();
        t.put("a", "1");
        return t;
    }

    static void functionsThatChangeTheTable() {
        for (String kind : List.of("other key", "same key", "remove")) {
            Hashtable<String, String> t1 = oneEntry();
            Function<String, String> f = k -> { change(t1, kind); return "v"; };
            showStep("computeIfAbsent " + kind, () -> t1.computeIfAbsent("b", f) + " " + t1);
            Hashtable<String, String> t2 = oneEntry();
            showStep("compute absent " + kind, () -> t2.compute("b", (k, v) -> { change(t2, kind); return "v"; }) + " " + t2);
            Hashtable<String, String> t3 = oneEntry();
            showStep("compute present " + kind, () -> t3.compute("a", (k, v) -> { change(t3, kind); return "v"; }) + " " + t3);
            Hashtable<String, String> t4 = oneEntry();
            showStep("computeIfPresent " + kind, () -> t4.computeIfPresent("a", (k, v) -> { change(t4, kind); return "v"; }) + " " + t4);
            Hashtable<String, String> t5 = oneEntry();
            showStep("merge " + kind, () -> t5.merge("a", "x", (p, q) -> { change(t5, kind); return "v"; }) + " " + t5);
            Hashtable<String, String> t6 = oneEntry();
            showStep("replaceAll " + kind, () -> { t6.replaceAll((k, v) -> { change(t6, kind); return "v"; }); return t6; });
            Hashtable<String, String> t7 = oneEntry();
            showStep("forEach " + kind, () -> { t7.forEach((k, v) -> change(t7, kind)); return t7; });
        }
        Hashtable<String, String> t = oneEntry();
        showStep("computeIfAbsent null key", () -> t.computeIfAbsent(null, k -> "v"));
        showStep("computeIfAbsent null result", () -> t.computeIfAbsent("b", k -> null) + " " + t);
        showStep("compute null result", () -> t.compute("a", (k, v) -> null) + " " + t);
        showStep("compute null function", () -> t.compute("a", null));
        showStep("replaceAll null result", () -> { t.put("a", "1"); t.replaceAll((k, v) -> null); return t; });
        showStep("putIfAbsent null value", () -> t.putIfAbsent("q", null));
        showStep("getOrDefault null key", () -> t.getOrDefault(null, "d"));
    }

    static void change(Hashtable<String, String> t, String kind) {
        switch (kind) {
            case "other key" -> t.put("z", "9");
            case "same key" -> t.put("b", "8");
            default -> t.remove("a");
        }
    }


    static void show(String name, Supplier<Object> step, Hashtable<String, String> t) {
        try {
            System.out.println(name + ": " + step.get() + " " + t);
        } catch (Throwable e) {
            System.out.println(name + ": " + e.getClass().getSimpleName() + " " + t);
        }
    }

    static Hashtable<String, String> table() {
        Hashtable<String, String> t = new Hashtable<>();
        t.put("a", "1");
        t.put("c", "3");
        return t;
    }

    static void stateAfterAChangeAndNullRules() {
        Hashtable<String, String> t;
        t = table(); Hashtable<String, String> t1 = t;
        show("cia", () -> t1.computeIfAbsent("b", k -> { t1.put("z", "9"); return "v"; }), t1);
        Hashtable<String, String> t2 = table();
        show("cip", () -> t2.computeIfPresent("a", (k, v) -> { t2.put("z", "9"); return "v"; }), t2);
        Hashtable<String, String> t3 = table();
        show("compute", () -> t3.compute("a", (k, v) -> { t3.put("z", "9"); return null; }), t3);
        Hashtable<String, String> t4 = table();
        show("merge", () -> t4.merge("a", "x", (p, q) -> { t4.put("z", "9"); return "v"; }), t4);
        Hashtable<String, String> t5 = table();
        int[] n = {0};
        show("forEach", () -> { t5.forEach((k, v) -> { n[0]++; t5.put("z" + n[0], "9"); }); return n[0]; }, t5);
        Hashtable<String, String> t6 = table();
        int[] m = {0};
        show("replaceAll", () -> { t6.replaceAll((k, v) -> { m[0]++; t6.put("z" + m[0], "9"); return "r"; }); return m[0]; }, t6);
        Hashtable<String, String> t7 = table();
        show("replaceAll value only", () -> { t7.replaceAll((k, v) -> { t7.put("a", "w"); return "r"; }); return ""; }, t7);
        Hashtable<String, String> t8 = table();
        show("forEach value only", () -> { t8.forEach((k, v) -> t8.put("a", "w" + v)); return ""; }, t8);
        Hashtable<String, String> t9 = table();
        show("merge null value", () -> t9.merge("a", null, (p, q) -> "v"), t9);
        show("merge absent", () -> t9.merge("q", "x", (p, q) -> "v"), t9);
        show("merge to null", () -> t9.merge("q", "x", (p, q) -> null), t9);
        show("cip null", () -> t9.computeIfPresent("a", (k, v) -> null), t9);
        show("compute absent null", () -> t9.compute("nope", (k, v) -> null), t9);
        show("putIfAbsent present", () -> t9.putIfAbsent("c", "x"), t9);
        show("putIfAbsent null key", () -> t9.putIfAbsent(null, "x"), t9);
        show("replace null value", () -> t9.replace("c", null), t9);
        show("replace absent null value", () -> t9.replace("nope", null), t9);
        show("replace3 null new", () -> t9.replace("c", "3", null), t9);
        show("replace3 mismatch null new", () -> t9.replace("c", "x", null), t9);
        show("remove2 null key", () -> t9.remove(null, "x"), t9);
        show("remove2 null value", () -> t9.remove("c", null), t9);
        show("getOrDefault absent", () -> t9.getOrDefault("nope", "d"), t9);
        show("cia null fn", () -> t9.computeIfAbsent("c", null), t9);
        show("cip null fn absent", () -> t9.computeIfPresent("nope", null), t9);
        show("merge null fn", () -> t9.merge("c", "x", null), t9);
        show("forEach null", () -> { t9.forEach(null); return ""; }, t9);
        Hashtable<String, String> e = new Hashtable<>();
        show("forEach null empty", () -> { e.forEach(null); return ""; }, e);
        show("replaceAll null empty", () -> { e.replaceAll(null); return ""; }, e);
        show("merge null key", () -> t9.merge(null, "x", (p, q) -> "v"), t9);
        show("compute null key", () -> t9.compute(null, (k, v) -> "v"), t9);
        show("cip null key", () -> t9.computeIfPresent(null, (k, v) -> "v"), t9);
    }


    record K(int h, String n) {
        @Override public int hashCode() { return h; }
        @Override public String toString() { return n; }
    }

    static void visitOrder() {
        Hashtable<Object, String> t = new Hashtable<>();
        // Colliding keys share a bucket; a range of hashes spreads over buckets.
        for (int i = 0; i < 6; i++) t.put(new K(3, "c" + i), "v");
        for (int i = 0; i < 8; i++) t.put(new K(i * 5, "k" + i), "v");
        StringBuilder it = new StringBuilder();
        for (Object k : t.keySet()) it.append(k).append(' ');
        System.out.println("iterator  " + it);
        StringBuilder fe = new StringBuilder();
        t.forEach((k, v) -> fe.append(k).append(' '));
        System.out.println("forEach   " + fe);
        StringBuilder ra = new StringBuilder();
        t.replaceAll((k, v) -> { ra.append(k).append(' '); return v; });
        System.out.println("replaceAll " + ra);
        System.out.println("toString  " + t);
        StringBuilder en = new StringBuilder();
        for (Enumeration<Object> e = t.keys(); e.hasMoreElements();) en.append(e.nextElement()).append(' ');
        System.out.println("keys      " + en);
        System.out.println("hashCode  " + t.hashCode());
    }

    public static void main(String[] args) {
        functionsThatChangeTheTable();
        stateAfterAChangeAndNullRules();
        visitOrder();
        keyCalls();
    }

    static String calls = "";

    static final class Counted {
        final int hash;
        final String name;
        Counted(int hash, String name) { this.hash = hash; this.name = name; }
        @Override
        public int hashCode() {
            calls += "h(" + name + ")";
            return hash;
        }
        @Override
        public boolean equals(Object o) {
            calls += "eq(" + name + "," + ((Counted) o).name + ")";
            return o instanceof Counted c && c.hash == hash;
        }
    }

    // A lookup asks the key it is given for its hash once, and asks the stored key whether it is equal.
    static void keyCalls() {
        Hashtable<Counted, String> t = new Hashtable<>();
        Counted stored = new Counted(1, "stored");
        Counted copy = new Counted(1, "copy");
        Counted other = new Counted(12, "other");
        t.put(stored, "v");
        showCalls("get", () -> t.get(copy));
        showCalls("get same", () -> t.get(stored));
        showCalls("get absent", () -> t.get(other));
        showCalls("containsKey", () -> t.containsKey(copy));
        showCalls("getOrDefault", () -> t.getOrDefault(copy, "d"));
        showCalls("put", () -> t.put(copy, "w"));
        showCalls("putIfAbsent", () -> t.putIfAbsent(copy, "x"));
        showCalls("computeIfAbsent", () -> t.computeIfAbsent(copy, k -> "y"));
        showCalls("remove absent", () -> t.remove(other));
        showCalls("remove", () -> t.remove(copy));
    }

    static void showCalls(String name, Supplier<Object> step) {
        calls = "";
        Object result = step.get();
        System.out.println(name + ": " + result + " " + calls);
    }
}
