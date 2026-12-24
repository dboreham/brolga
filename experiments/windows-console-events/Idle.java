import java.lang.management.*;
public class Idle {
    public static void main(String[] a) throws Exception {
        long t0 = System.nanoTime();
        for (int i = 0; i < 200; i++) Thread.sleep(1);
        System.out.println("200 x sleep(1): " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        t0 = System.nanoTime();
        Thread t = new Thread(() -> { try { Thread.sleep(3000); } catch (InterruptedException e) {} });
        t.start(); t.join();
        System.out.println("join of a 3 s sleeper: " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        if (a.length > 0) { t0 = System.nanoTime(); System.out.println("read " + System.in.read() + " after " + (System.nanoTime() - t0) / 1_000_000 + " ms"); }
    }
}
