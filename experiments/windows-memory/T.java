import java.util.*;
public class T {
    public static void main(String[] a) throws Exception {
        switch (a[0]) {
            case "hello" -> System.out.println("hi");
            case "threads" -> { int n = Integer.parseInt(a[1]); Thread[] ts = new Thread[n]; for (int i = 0; i < n; i++) { ts[i] = new Thread(() -> { try { Thread.sleep(300); } catch (InterruptedException e) {} }); ts[i].start(); } for (Thread t : ts) t.join(); System.out.println(n); }
            case "heap" -> { List<byte[]> l = new ArrayList<>(); for (int i = 0; i < Integer.parseInt(a[1]); i++) l.add(new byte[1 << 20]); System.out.println(l.size()); }
            case "sparse" -> { byte[] b = new byte[Integer.parseInt(a[1]) << 20]; b[0] = 1; System.out.println(b.length); }
            case "churn" -> { long s = 0; for (int i = 0; i < 3_000_000; i++) { s += new int[16].length + ("x" + i).length(); } System.out.println(s); }
        }
    }
}
