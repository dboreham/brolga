import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.security.Security;

/**
 * The security properties of the name cache. The test preloads `resolver.c`: `change-X` answers
 * another address after its first lookup, `once-X` fails after it, `flaky-X` fails at first, and
 * `hold-X` waits for the FIFO X. The lifetimes are read once, so each argument is a run of its own.
 */
public class SecurityNameCache {
    private static long start;

    static String look(String name) {
        try {
            return InetAddress.getByName(name + ".invalid").getHostAddress();
        } catch (UnknownHostException e) {
            return "unknown";
        }
    }

    static void at(int millis) throws InterruptedException {
        long left = millis - (System.nanoTime() - start) / 1_000_000;
        if (left > 0) {
            Thread.sleep(left);
        }
        System.out.println("-- " + millis);
    }

    static void p(String name) {
        System.out.println(name + " " + look(name));
    }

    static void set(String ttl, String negative, String stale) {
        Security.setProperty("networkaddress.cache.ttl", ttl);
        Security.setProperty("networkaddress.cache.negative.ttl", negative);
        Security.setProperty("networkaddress.cache.stale.ttl", stale);
    }

    static void twice() {
        for (String name : new String[] {"change-a", "change-a", "flaky-a", "flaky-a", "once-a", "once-a"}) {
            p(name);
        }
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            // Neither a literal nor the empty name is a lookup.
            case "none" -> {
                InetAddress.getByName("127.0.0.1");
                InetAddress.getByName("");
                InetAddress.getLoopbackAddress();
                set("0", "0", "100");
                twice();
            }
            case "unreadable" -> {
                set("soon", "soon", "-1");
                twice();
            }
            // A failed lookup is the first one too.
            case "late" -> {
                p("nosuch");
                set("0", "0", "0");
                twice();
            }
            case "localFirst" -> {
                InetAddress.getLocalHost();
                set("0", "0", "0");
                twice();
            }
            case "stale" -> {
                set("1", "1", "2");
                start = System.nanoTime();
                p("once-a");
                p("change-a");
                p("flaky-a");
                at(1500);
                // Past the lifetime, inside the stale time.
                p("once-a");
                p("once-a");
                p("change-a");
                p("flaky-a");
                at(3600);
                p("once-a");
                p("once-a");
            }
            case "waiting" -> waiting();
            // The machine's name is once-h: a failed lookup of it drops the stale addresses.
            case "local" -> {
                set("1", "0", "100");
                start = System.nanoTime();
                p("once-h");
                at(1500);
                p("once-h");
                try {
                    InetAddress.getLocalHost();
                    System.out.println("found");
                } catch (UnknownHostException e) {
                    System.out.println("no local host");
                }
                p("once-h");
            }
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    /** While one lookup refreshes a stale name, another takes the stale addresses. */
    static void waiting() throws Exception {
        set("1", "0", "100");
        Thread first = new Thread(() -> p("hold-a"));
        first.start();
        Thread.sleep(500);
        new FileOutputStream("a").close();
        first.join();
        Thread.sleep(1500);
        Thread refreshing = new Thread(() -> p("hold-a"));
        refreshing.start();
        Thread.sleep(500);
        p("hold-a");
        System.out.println("refreshing " + refreshing.isAlive());
        new FileOutputStream("a").close();
        refreshing.join();
    }
}
