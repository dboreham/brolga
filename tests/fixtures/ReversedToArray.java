import java.util.*;
/**
 * What reversed().toArray(T[]) asks the list for and returns, for arrays shorter and longer than the
 * list and for a list that returns more than it holds.
 */
public class ReversedToArray {
    static Object[] given, gave;
    static int extra;
    static class B extends AbstractList<Object> {
        public Object get(int i) { System.out.print("get "); return i; }
        public int size() { System.out.print("size "); return 3; }
        @SuppressWarnings("unchecked")
        @Override public <E> E[] toArray(E[] a) {
            System.out.print("toArray(" + a.getClass().getSimpleName() + " " + a.length + " same=" + (a == mine) + ") ");
            given = a;
            E[] r = Arrays.copyOf(a, 3 + extra);
            for (int i = 0; i < 3; i++) r[i] = (E) Integer.valueOf(i);
            if (extra > 0) { r[3] = null; }
            gave = r; return r;
        }
        @Override public Object[] toArray() { System.out.print("toArray() "); return new Object[] {0, 1, 2}; }
    }
    static Object[] mine;
    public static void main(String[] args) {
        for (int x : new int[] {0, 2}) for (int n : new int[] {0, 2, 3, 4, 5, 7}) {
            extra = x; mine = new Number[n]; Arrays.fill(mine, 9);
            try {
                Object[] r = new B().reversed().toArray(mine);
                System.out.println(n + " x" + x + " -> " + Arrays.toString(r) + " mine=" + (r == mine) + " gave=" + (r == gave) + " " + r.getClass().getSimpleName() + " mine now " + Arrays.toString(mine));
            } catch (Throwable t) { System.out.println(t.getClass().getSimpleName()); }
        }
    }
}
