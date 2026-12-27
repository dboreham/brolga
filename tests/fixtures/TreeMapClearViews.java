import java.util.*;
import java.util.function.*;
/**
 * Which clear() of a TreeMap and its views compares keys, and which calls the map's clear(): every
 * bounded and unbounded, ascending and descending view, and its keys, entries and values.
 */
public class TreeMapClearViews {
    static int compares;
    static boolean refuse;
    static class M extends TreeMap<Integer, Integer> {
        M() { super((a, b) -> { compares++; if (refuse) throw new IllegalStateException(); return a.compareTo(b); }); for (int i = 1; i <= 5; i++) put(i, i); }
        @Override public void clear() { System.out.print("map.clear "); super.clear(); }
    }
    public static void main(String[] args) {
        Map<String, Function<NavigableMap<Integer, Integer>, NavigableMap<Integer, Integer>>> views = new LinkedHashMap<>();
        views.put("map", m -> m);
        views.put("descending", m -> m.descendingMap());
        views.put("descending descending", m -> m.descendingMap().descendingMap());
        views.put("reversed", m -> m.reversed());
        views.put("head all", m -> m.headMap(9, true));
        views.put("tail all", m -> m.tailMap(0, true));
        views.put("sub all", m -> m.subMap(0, true, 9, true));
        views.put("head part", m -> m.headMap(3, true));
        views.put("tail part", m -> m.tailMap(3, true));
        views.put("sub part", m -> m.subMap(2, true, 4, true));
        views.put("sub none", m -> m.subMap(7, true, 9, true));
        views.put("head descending", m -> m.headMap(3, true).descendingMap());
        views.put("descending head", m -> m.descendingMap().headMap(3, true));
        views.put("descending tail", m -> m.descendingMap().tailMap(3, true));
        views.put("descending sub", m -> m.descendingMap().subMap(4, true, 2, true));
        Map<String, Function<NavigableMap<Integer, Integer>, Collection<?>>> parts = new LinkedHashMap<>();
        parts.put("map", null);
        parts.put("keySet", m -> m.keySet());
        parts.put("navigableKeySet", m -> m.navigableKeySet());
        parts.put("descendingKeySet", m -> m.descendingKeySet());
        parts.put("keySet descendingSet", m -> m.navigableKeySet().descendingSet());
        parts.put("sequencedKeySet reversed", m -> m.sequencedKeySet().reversed());
        parts.put("keySet headSet", m -> m.navigableKeySet().headSet(3, true));
        parts.put("entrySet", m -> m.entrySet());
        parts.put("sequencedEntrySet reversed", m -> m.sequencedEntrySet().reversed());
        parts.put("values", m -> m.values());
        parts.put("sequencedValues reversed", m -> m.sequencedValues().reversed());
        views.forEach((vn, v) -> parts.forEach((pn, p) -> {
            for (boolean fails : new boolean[] {false, true}) {
                refuse = false;
                var m = new M();
                System.out.print(vn + " / " + pn + (fails ? " refusing: " : ": "));
                try {
                    var view = v.apply(m);
                    var part = p == null ? null : p.apply(view);
                    compares = 0;
                    refuse = fails;
                    if (part == null) view.clear(); else part.clear();
                } catch (RuntimeException e) {
                    System.out.print(e.getClass().getSimpleName() + " ");
                }
                refuse = false;
                System.out.println((compares > 0 ? "compares " : "") + m);
            }
        }));
    }
}
