public class Sig {
    static volatile long spin;
    public static void main(String[] a) throws Exception {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { System.out.println("hook ran"); System.out.flush(); }));
        System.out.println("ready " + a[0]); System.out.flush();
        switch (a[0]) {
            case "sleep" -> Thread.sleep(8000);
            case "read" -> System.out.println("read " + System.in.read());
            case "spin" -> { long end = System.currentTimeMillis() + 8000; while (System.currentTimeMillis() < end) spin++; }
            case "wait" -> { Object o = new Object(); synchronized (o) { o.wait(8000); } }
            case "join" -> { Thread t = new Thread(() -> { try { Thread.sleep(8000); } catch (InterruptedException e) {} }); t.start(); t.join(); }
        }
        System.out.println("finished normally");
    }
}
