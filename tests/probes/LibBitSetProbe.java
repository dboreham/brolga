import java.util.*;

/** BitSet.get(int, int), nextSetBit, nextClearBit and or: results, sizes and refusals. */
public class LibBitSetProbe {
    static BitSet of(int... bits) { BitSet s = new BitSet(); for (int b : bits) s.set(b); return s; }
    static String d(BitSet s) {
        BitSet c = (BitSet) s.clone();
        String r = s + " len " + s.length() + " size " + s.size() + " clone " + c.size();
        BitSet g = (BitSet) s.clone();
        g.set(g.length() + 64);
        return r + " grown " + g.size();
    }
    static void show(String l, java.util.function.Supplier<Object> f) {
        try { System.out.println(l + ": " + f.get()); } catch (RuntimeException e) { System.out.println(l + ": " + e.getClass().getSimpleName() + " " + e.getMessage()); }
    }
    public static void main(String[] args) {
        BitSet s = of(0, 500);
        int[][] ranges = {{0, 0}, {5, 5}, {1000, 1000}, {0, 1}, {1, 2}, {0, 64}, {0, 65}, {0, 200}, {0, 501}, {0, 100000}, {1, 500}, {1, 501}, {400, 600}, {501, 600}, {500, 600}, {600, 700}, {64, 128}, {100, 300}, {0, Integer.MAX_VALUE}, {499, Integer.MAX_VALUE}};
        for (int[] r : ranges) show("get " + r[0] + " " + r[1], () -> d(s.get(r[0], r[1])));
        show("empty get", () -> d(new BitSet().get(0, 100)));
        BitSet t = of(3, 63, 64, 70, 127, 128, 200);
        for (int from : new int[] {0, 1, 3, 4, 63, 64, 65, 69}) show("get t " + from, () -> t.get(from, from + 64) + " " + t.get(from, 201) + " size " + t.get(from, 201).size() + " " + t.get(from, from + 130));
        show("get -1 0", () -> s.get(-1, 0));
        show("get 0 -1", () -> s.get(0, -1));
        show("get 2 1", () -> s.get(2, 1));
        show("get -1 -2", () -> s.get(-1, -2));
        show("nextSetBit -1", () -> s.nextSetBit(-1));
        show("nextSetBit MIN", () -> s.nextSetBit(Integer.MIN_VALUE));
        show("nextClearBit -1", () -> s.nextClearBit(-1));
        show("nextClearBit MIN", () -> s.nextClearBit(Integer.MIN_VALUE));
        show("next", () -> s.nextSetBit(0) + " " + s.nextSetBit(1) + " " + s.nextSetBit(500) + " " + s.nextSetBit(501) + " " + s.nextSetBit(Integer.MAX_VALUE) + " " + s.nextClearBit(0) + " " + s.nextClearBit(500) + " " + s.nextClearBit(Integer.MAX_VALUE));
        BitSet full = new BitSet(); full.set(0, 192);
        show("full", () -> full.nextClearBit(0) + " " + full.nextClearBit(191) + " " + full.nextClearBit(192) + " " + full.nextClearBit(1000) + " " + full.nextSetBit(192));
        show("top", () -> { BitSet m = of(Integer.MAX_VALUE); return m.nextSetBit(0) + " " + m.nextSetBit(Integer.MAX_VALUE) + " " + m.get(Integer.MAX_VALUE - 1, Integer.MAX_VALUE).size() + " " + m.get(Integer.MAX_VALUE - 70, Integer.MAX_VALUE); });
        show("all set", () -> { BitSet m = new BitSet(); m.set(0, Integer.MAX_VALUE); m.set(Integer.MAX_VALUE); return m.nextClearBit(0) + " " + m.nextClearBit(Integer.MAX_VALUE); });
        for (int[] a : new int[][] {{}, {1}, {500}, {1, 500}}) for (int[] b : new int[][] {{}, {2}, {700}, {2, 700}}) {
            show("or " + Arrays.toString(a) + Arrays.toString(b), () -> { BitSet x = of(a); x.or(of(b)); return d(x); });
        }
        show("or sized", () -> { BitSet x = new BitSet(64); x.or(of(100)); BitSet y = new BitSet(1000); y.or(of(1)); BitSet z = new BitSet(64); z.or(of(1)); return d(x) + " | " + d(y) + " | " + d(z); });
        show("or empty into empty sized", () -> { BitSet x = new BitSet(0); x.or(new BitSet()); return d(x); });
        show("or self", () -> { BitSet x = of(1, 500); x.or(x); return d(x); });
    }
}
