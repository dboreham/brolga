import java.util.*;
/**
 * Which sublists of an ArrayList are up to date after a change through one of them, and removeIf.
 */
public class SublistChanges {
    static String t(java.util.function.Supplier<Object> s) { try { return "" + s.get(); } catch (Exception e) { return e.getClass().getSimpleName(); } }
    public static void main(String[] args) {
        var l = new ArrayList<>(List.of(1,2,3,4,5,6));
        var a = l.subList(0, 5); l.add(7); var b = a.subList(1, 3);
        System.out.println("child of stale: " + t(() -> b.get(0)) + " " + t(b::size));
        l = new ArrayList<>(List.of(1,2,3,4,5,6));
        var p = l.subList(0, 5); var c = p.subList(1, 4); var g = c.subList(0, 2); var sib = p.subList(0, 2);
        g.add(9);
        System.out.println("after deep add: " + p + " " + c + " " + g + " sib " + t(sib::size) + " " + l);
        c.remove(0);
        System.out.println("after mid remove: " + p + " " + c + " below " + t(g::size) + " " + l);
        var x = p; var y = x.subList(0, 3);
        System.out.println("removeIf " + y.removeIf(v -> v == 1 || v == 3) + " " + y + " " + x + " " + l);
        System.out.println("none " + y.removeIf(v -> false) + " " + t(x::size));
        var z = new ArrayList<>(List.of(1,2,3,4)); var zs = z.subList(1, 3);
        System.out.println(t(() -> zs.removeIf(v -> { z.add(0); return true; })) + " " + z + " " + t(zs::size));
        System.out.println(t(() -> zs.removeIf(null)));
    }
}
