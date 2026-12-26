import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * How `Socket(String, int)` and `Socket(String, int, InetAddress, int)` get from a host to an
 * address: which error wins, where an unknown name is reported, and what stands for a null host.
 * Run with `crates/brolgac/tests/differential/resolver.c` preloaded and `RESOLVER_LOG=1` to see the lookups.
 */
public class SocketHostProbe {
    interface Call {
        Object run() throws Exception;
    }

    static void p(String label, Call c) {
        System.err.println("-- " + label);
        String result;
        try {
            Object o = c.run();
            if (o instanceof Socket s) {
                result = s.getInetAddress() + " local=" + s.getLocalAddress();
                s.close();
            } else {
                result = String.valueOf(o);
            }
        } catch (Exception e) {
            result = "!" + e.getClass().getName() + ": " + e.getMessage()
                    + (e.getCause() == null ? "" : " cause " + e.getCause());
        }
        System.err.println(label + " = " + result);
    }

    public static void main(String[] args) throws Exception {
        p("byName(null)", () -> InetAddress.getByName(null));
        p("byName(empty)", () -> InetAddress.getByName(""));
        p("loopback", () -> InetAddress.getLoopbackAddress());
        for (String host : new String[] {null, "", "one.invalid", "nosuch.invalid", "err-3.invalid",
                "[::g]", "1", "0x7f.1"}) {
            for (int port : new int[] {-1, 65536}) {
                p("2 " + host + " " + port, () -> new Socket(host, port));
                p("4 " + host + " " + port, () -> new Socket(host, port, null, 0));
            }
        }
        for (String host : new String[] {"nosuch.invalid", "err-3.invalid", "[::g]", "0x7f.1",
                "a\0b.invalid"}) {
            p("2 unknown " + host.replace('\0', '0'), () -> new Socket(host, 1));
            p("4 unknown " + host.replace('\0', '0'), () -> new Socket(host, 1, null, 0));
        }
        InetAddress foreign = InetAddress.getByName("192.0.2.1");
        p("unknown, bad local port", () -> new Socket("nosuch.invalid", 1, null, -1));
        p("known, bad local port", () -> new Socket("one.invalid", 1, null, 65536));
        p("null, bad local port", () -> new Socket((String) null, 1, null, -1));
        p("both ports bad", () -> new Socket("nosuch.invalid", -1, null, -2));
        p("unknown, foreign local", () -> new Socket("nosuch.invalid", 1, foreign, 0));
        p("known, foreign local", () -> new Socket("127.0.0.1", 1, foreign, 0));
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = server.getLocalPort();
            p("unknown, local in use", () ->
                    new Socket("nosuch.invalid", 1, InetAddress.getByName("127.0.0.1"), port));
            p("null host", () -> new Socket((String) null, port));
            p("empty host", () -> new Socket("", port));
            p("null host, 4", () -> new Socket((String) null, port, null, 0));
            p("empty host, 4", () -> new Socket("", port, null, 0));
            p("two", () -> new Socket("two.invalid", port));
            p("two, 4", () -> new Socket("two.invalid", port, null, 0));
        }
        p("port 0 unknown", () -> new Socket("nosuch.invalid", 0));
        p("unresolved connect", () -> {
            new Socket().connect(InetSocketAddress.createUnresolved("h.invalid", 5));
            return "";
        });
    }
}
