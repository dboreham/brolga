import java.util.*;

/** What a copy of an ArrayDeque is, and what its constructor makes of a saturated size. */
public class ArrayDequeCopies {
    static class D extends ArrayDeque<Integer> {
        String tag = "kept";
        D() {}
        @Override public void addLast(Integer e) { System.out.print("addLast "); super.addLast(e); }
        @Override public boolean add(Integer e) { System.out.print("add "); return super.add(e); }
    }
    static class Huge extends AbstractCollection<Integer> {
        public int size() { return Integer.MAX_VALUE; }
        public Iterator<Integer> iterator() { throw new AssertionError(); }
    }
    public static void main(String[] args) {
        for (int n : new int[] {0, 1, 8, 9, 17}) {
            var d = new D();
            for (int i = 0; i < n; i++) d.addFirst(i);
            var copy = d.clone();
            System.out.println((copy instanceof D c ? c.tag : "no D") + " " + copy);
            copy.addFirst(-1);
            d.pollLast();
            System.out.println(d + " " + copy);
        }
        try {
            new ArrayDeque<>(new Huge());
        } catch (OutOfMemoryError e) {
            System.out.println("OutOfMemoryError " + e.getCause());
        }
    }
}
