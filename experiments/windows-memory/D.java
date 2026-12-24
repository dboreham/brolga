public class D {
    static int depth(int n) { return n == 0 ? 0 : 1 + depth(n - 1); }
    static long big(int n) { long[] a = new long[8]; double x0=n,x1=n+1,x2=n+2,x3=n+3; long s = 0; for (int i = 0; i < 8; i++) { a[i] = i + n; s += a[i]; } return n == 0 ? s : s + big(n - 1) + (long)(x0+x1+x2+x3); }
    static int forever(int n) { return forever(n + 1) + 1; }
    public static void main(String[] a) throws Exception {
        Thread[] ts = new Thread[8];
        for (int i = 0; i < ts.length; i++) { int id = i; ts[i] = new Thread(() -> {
            System.out.println("t" + id + " depth " + depth(5000) + " big " + big(3000));
            try { forever(0); } catch (StackOverflowError e) { System.out.println("t" + id + " overflow caught"); }
        }); ts[i].start(); }
        for (Thread t : ts) t.join();
        try { forever(0); } catch (StackOverflowError e) { System.out.println("main overflow caught"); }
    }
}
