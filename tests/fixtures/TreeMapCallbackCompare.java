import java.util.*;
import java.util.function.*;

/**
 * TreeMap and TreeSet callbacks that change the map they run on, null keys, and which methods of a
 * subclass the operations call. First every operation on a subclass that prints its get, put, remove
 * and containsKey calls, then 3000 random cases from a fixed seed, on the map and on its views.
 * Spliterators and streams are left out, and so is removing a key under replaceAll or under an
 * iteration of a view: what the JVM then does depends on its tree, and the API does not say.
 */
public class TreeMapCallbackCompare {
    static final StringBuilder log = new StringBuilder();
    static boolean logging;

    static void say(String s) {
        if (logging) log.append(s).append(' ');
    }

    static final class Logged extends TreeMap<Integer, String> {
        @Override public String get(Object k) { say("get"); return super.get(k); }
        @Override public String put(Integer k, String v) { say("put"); return super.put(k, v); }
        @Override public String remove(Object k) { say("remove"); return super.remove(k); }
        @Override public boolean containsKey(Object k) { say("containsKey"); return super.containsKey(k); }
    }

    static String result(Supplier<Object> s) {
        try {
            return String.valueOf(s.get());
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static void calls(String name, Function<NavigableMap<Integer, String>, Object> f) {
        for (int view = 0; view < 3; view++) {
            Logged m = new Logged();
            for (int i = 1; i <= 3; i++) m.put(i, "v" + i);
            NavigableMap<Integer, String> v = view == 0 ? m : view == 1 ? m.headMap(9, true) : m.descendingMap();
            log.setLength(0);
            logging = true;
            String r = result(() -> f.apply(v));
            logging = false;
            System.out.println(view + " " + name + " " + r + " | " + log + "| " + m);
        }
    }

    static void allCalls() {
        for (int key : new int[] {2, 7}) {
            calls("putIfAbsent " + key, m -> m.putIfAbsent(key, "n"));
            calls("compute " + key, m -> m.compute(key, (k, v) -> "n"));
            calls("computeNull " + key, m -> m.compute(key, (k, v) -> null));
            calls("computeIfAbsent " + key, m -> m.computeIfAbsent(key, k -> "n"));
            calls("computeIfPresent " + key, m -> m.computeIfPresent(key, (k, v) -> "n"));
            calls("computeIfPresentNull " + key, m -> m.computeIfPresent(key, (k, v) -> null));
            calls("merge " + key, m -> m.merge(key, "n", String::concat));
            calls("mergeNull " + key, m -> m.merge(key, "n", (a, b) -> null));
            calls("replace " + key, m -> m.replace(key, "n"));
            calls("replace3 " + key, m -> m.replace(key, "v2", "n"));
            calls("remove2 " + key, m -> m.remove(key, "v2"));
            calls("entryRemove " + key, m -> m.entrySet().remove(Map.entry(key, "v2")));
        }
        calls("forEach", m -> { m.forEach((k, v) -> {}); return ""; });
        calls("replaceAll", m -> { m.replaceAll((k, v) -> v + "!"); return ""; });
        calls("sameKeySet", m -> m.keySet() == m.navigableKeySet());
    }

    static Random random;
    static TreeMap<Integer, String> map;
    static int callbacks;

    static Integer key() {
        return random.nextInt(12) == 0 ? null : random.nextInt(20);
    }

    static final String[] ACTIONS = {"none", "add", "remove", "set", "clear", "readd", "addHigh", "removeHigh"};

    /** What a callback does to the map. */
    static void act(String action) {
        if (callbacks++ > 40) throw new IllegalStateException("too many");
        Integer k = random.nextInt(20);
        switch (action) {
            case "add" -> map.put(k, "a");
            case "remove" -> map.remove(k);
            case "set" -> { if (!map.isEmpty()) map.put(map.firstKey(), "s"); }
            case "clear" -> map.clear();
            case "readd" -> { if (map.containsKey(k)) { map.remove(k); map.put(k, "r"); } }
            case "addHigh" -> map.put(100 + callbacks, "h");
            case "removeHigh" -> map.pollLastEntry();
            default -> { }
        }
    }

    static NavigableMap<Integer, String> view(int kind, int lo, int hi) {
        return switch (kind) {
            case 0, 1 -> map;
            case 2 -> map.headMap(hi, random.nextBoolean());
            case 3 -> map.tailMap(lo, random.nextBoolean());
            case 4 -> map.subMap(lo, true, hi, random.nextBoolean());
            case 5 -> map.descendingMap();
            case 6 -> map.descendingMap().subMap(hi, true, lo, true);
            default -> map.headMap(hi, true).descendingMap();
        };
    }

    static final String[] OPS = {"computeIfAbsent", "compute", "computeIfPresent", "merge", "putIfAbsent", "replace",
        "forEach", "replaceAll", "entryForEach", "keyForEach", "valueForEach", "entryRemove", "keyRemove",
        "removeIf", "setForEach", "setRemoveIf", "loop"};

    static Object apply(String op, NavigableMap<Integer, String> v, Integer k, String action, String out,
            StringBuilder seen) {
        NavigableSet<Integer> set = v.navigableKeySet();
        switch (op) {
            case "computeIfAbsent": return v.computeIfAbsent(k, x -> { seen.append("f ").append(x); act(action); return out; });
            case "compute": return v.compute(k, (x, y) -> { seen.append("f ").append(x).append('=').append(y); act(action); return out; });
            case "computeIfPresent": return v.computeIfPresent(k, (x, y) -> { seen.append("f ").append(x).append('=').append(y); act(action); return out; });
            case "merge": return v.merge(k, "m", (x, y) -> { seen.append("f ").append(x).append('+').append(y); act(action); return out; });
            case "putIfAbsent": return v.putIfAbsent(k, out);
            case "replace": return v.replace(k, out);
            case "forEach": v.forEach((x, y) -> { seen.append(x).append(' '); act(action); }); return "";
            case "replaceAll":
                v.replaceAll((x, y) -> { seen.append(x).append(' '); act(action); return y + "!"; });
                return "";
            case "entryForEach": v.entrySet().forEach(e -> { seen.append(e.getKey()).append(' '); act(action); }); return "";
            case "keyForEach": set.forEach(x -> { seen.append(x).append(' '); act(action); }); return "";
            case "valueForEach": v.values().forEach(x -> { seen.append(x).append(' '); act(action); }); return "";
            case "entryRemove": return v.entrySet().remove(new AbstractMap.SimpleEntry<>(k, out));
            case "keyRemove": return set.remove(k);
            case "removeIf": return v.entrySet().removeIf(e -> { seen.append(e.getKey()).append(' '); act(action); return false; });
            case "setForEach": new TreeSet<>(map.keySet()).forEach(x -> seen.append(x)); set.descendingSet().forEach(x -> { seen.append(x).append(' '); act(action); }); return "";
            case "setRemoveIf": return set.removeIf(x -> { seen.append(x).append(' '); return x % 3 == 0; });
            default:
                for (Integer x : set) {
                    seen.append(x).append(' ');
                    act(action);
                }
                return "";
        }
    }

    public static void main(String[] args) {
        allCalls();
        random = new Random(666);
        Comparator<Integer> nulls = Comparator.nullsFirst(Comparator.naturalOrder());
        for (int i = 0; i < 3000; i++) {
            int order = random.nextInt(4);
            map = order < 2 ? new TreeMap<>() : order == 2 ? new TreeMap<>(nulls) : new TreeMap<>((a, b) -> a.compareTo(b));
            for (int n = random.nextInt(4) == 0 ? 0 : random.nextInt(9); n > 0; n--) {
                map.put(random.nextInt(20), random.nextInt(5) == 0 ? null : "v" + n);
            }
            int kind = random.nextInt(8);
            int lo = random.nextInt(10);
            int hi = lo + random.nextInt(10);
            String op = OPS[random.nextInt(OPS.length)];
            String drawn = ACTIONS[random.nextInt(ACTIONS.length)];
            Integer k = key();
            boolean iterates = op.equals("replaceAll") || op.equals("removeIf") || op.equals("loop")
                    || op.endsWith("ForEach") || kind >= 2 && op.equals("forEach");
            boolean removes = drawn.equals("remove") || drawn.equals("readd") || drawn.equals("removeHigh");
            String action = iterates && removes && (kind >= 2 || op.equals("replaceAll")) ? "clear" : drawn;
            String out = random.nextInt(3) == 0 ? null : random.nextInt(3) == 0 ? "v1" : "n";
            callbacks = 0;
            StringBuilder seen = new StringBuilder();
            String r = result(() -> apply(op, view(kind, lo, hi), k, action, out, seen));
            System.out.println(i + " " + order + " " + kind + " " + op + " " + action + " " + k + " " + out + " -> " + r
                    + " | " + seen + " | " + map);
        }
    }
}
