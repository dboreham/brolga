import java.io.*;
import java.util.*;
import java.util.function.*;
/**
 * The arrays readNBytes asks a stream to fill, for answers in and out of contract, and the calls
 * Collections.rotate makes on a random-access list, up to the largest sizes and distances.
 */
public class ReadAndRotateCalls {
    static class S extends InputStream {
        final int[] answers; int at; final List<byte[]> seen = new ArrayList<>();
        S(int... a) { answers = a; }
        public int read() { return -1; }
        public int read(byte[] b, int off, int len) {
            int n = at < answers.length ? answers[at++] : -1;
            int id = -1; for (int i = 0; i < seen.size(); i++) if (seen.get(i) == b) id = i;
            if (id < 0) { id = seen.size(); seen.add(b); }
            System.out.print("read(#" + id + " " + b.length + "," + off + "," + len + ")=" + n + " ");
            for (int i = 0; i < Math.min(n, len); i++) b[off + i] = (byte) (at * 10 + i);
            return n;
        }
    }
    static void rn(int len, int... a) {
        var s = new S(a);
        try { byte[] r = s.readNBytes(len); int id = -1; for (int i = 0; i < s.seen.size(); i++) if (s.seen.get(i) == r) id = i;
            System.out.println("-> " + r.length + " same#" + id + " " + (r.length < 20 ? Arrays.toString(r) : "")); }
        catch (Throwable t) { System.out.println("-> " + t.getClass().getSimpleName()); }
    }
    static class R extends ArrayList<Object> {
        int sz; R(int n) { for (int i = 0; i < n; i++) super.add(i); }
        public int size() { System.out.print("size "); return super.size(); }
        public Object get(int i) { System.out.print("get " + i + " "); return super.get(i); }
        public Object set(int i, Object o) { System.out.print("set " + i + "=" + o + " "); return super.set(i, o); }
    }
    static class Huge extends AbstractList<Object> implements RandomAccess {
        final int n; int calls; Huge(int n) { this.n = n; }
        public int size() { return n; }
        public Object get(int i) { System.out.print("get " + i + " "); return "g" + i; }
        public Object set(int i, Object o) { System.out.print("set " + i + " "); if (++calls > 6) throw new IllegalStateException(); return "s" + i; }
    }
    public static void main(String[] args) {
        rn(5, 2, 0, 2, -1); rn(5, 5); rn(20000, 16384, 0, 3, -1); rn(40000, 5, 0, 5, -1);
        rn(40000, 16384, 0, 0, 3, -1);
        rn(5, -2); rn(5, 2, -7); rn(5, 7, -1); rn(3, 2, 2, -1);rn(5, 2, 7, -1);
        rn(20000, 16385, -1); rn(0, 3);
        for (int n : new int[] {0, 1, 2, 4, 6}) for (int d : new int[] {0, 1, 2, 3, -1, 6, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            var r = new R(n);
            System.out.print("rot " + n + " " + d + ": ");
            try { Collections.rotate(r, d); System.out.println("| " + r.toString()); } catch (Throwable t) { System.out.println(t.getClass().getSimpleName()); }
        }
        for (int n : new int[] {Integer.MAX_VALUE, (1 << 30) + 5}) for (int d : new int[] {1, -1, Integer.MIN_VALUE, Integer.MAX_VALUE, 1 << 30}) {
            System.out.print("huge " + n + " " + d + ": ");
            try { Collections.rotate(new Huge(n), d); System.out.println(); } catch (Throwable t) { System.out.println(t.getClass().getSimpleName()); }
        }
    }
}
