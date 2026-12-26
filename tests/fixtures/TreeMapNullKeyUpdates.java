import java.util.*;
import java.util.function.Supplier;

/** A null key on an empty and on a filled TreeMap, in natural order and with a comparator that takes null. */
public class TreeMapNullKeyUpdates {
    static final List<String> calls = new ArrayList<>();

    static void t(String label, Map<Integer, String> m, Supplier<Object> action) {
        calls.clear();
        String result;
        try {
            result = "" + action.get();
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println(label + " " + result + " " + calls + " " + m);
    }

    static String call(Object arguments, String result) {
        calls.add("" + arguments);
        return result;
    }

    static void ops(String label, Supplier<TreeMap<Integer, String>> make) {
        for (String value : new String[] {null, "n"}) {
            var a = make.get();
            t(label + " compute " + value, a, () -> a.compute(null, (k, v) -> call(k + "," + v, value)));
            var b = make.get();
            t(label + " computeIfAbsent " + value, b, () -> b.computeIfAbsent(null, k -> call(k, value)));
            var c = make.get();
            t(label + " computeIfPresent " + value, c, () -> c.computeIfPresent(null, (k, v) -> call(k + "," + v, value)));
            var d = make.get();
            t(label + " put " + value, d, () -> d.put(null, value));
        }
        var e = make.get();
        t(label + " merge", e, () -> e.merge(null, "n", (x, y) -> call(x + "," + y, x + y)));
        var f = make.get();
        t(label + " merge null value", f, () -> f.merge(null, null, (x, y) -> x));
        var g = make.get();
        t(label + " merge null function", g, () -> g.merge(null, "n", null));
        var h = make.get();
        t(label + " compute null function", h, () -> h.compute(null, null));
        var i = make.get();
        t(label + " computeIfAbsent null function", i, () -> i.computeIfAbsent(null, null));
        var j = make.get();
        t(label + " computeIfPresent null function", j, () -> j.computeIfPresent(null, null));
    }

    public static void main(String[] args) {
        Comparator<Integer> nullsFirst = Comparator.nullsFirst(Comparator.naturalOrder());
        for (int size : new int[] {0, 1, 3}) {
            ops("natural " + size, () -> fill(new TreeMap<>(), size));
            ops("nulls " + size, () -> fill(new TreeMap<>(nullsFirst), size));
            ops("nulls with null " + size, () -> {
                var m = fill(new TreeMap<>(nullsFirst), size);
                m.put(null, "z");
                return m;
            });
        }
    }

    static TreeMap<Integer, String> fill(TreeMap<Integer, String> m, int size) {
        for (int i = 1; i <= size; i++) {
            m.put(i, "v" + i);
        }
        return m;
    }
}
