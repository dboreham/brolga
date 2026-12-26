import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Whether a name is looked up when the port is bad, with names nothing has looked up before.
 * Run with `crates/brolgac/tests/differential/resolver.c` preloaded and `RESOLVER_LOG=1`.
 */
public class SocketHostLookupProbe {
    interface Call {
        Object run() throws Exception;
    }

    static void p(String label, Call c) {
        System.err.println("-- " + label);
        try {
            System.err.println(label + " = " + c.run());
        } catch (Exception e) {
            System.err.println(label + " = !" + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        p("Socket fresh unknown, bad port", () -> new Socket("fresh1.invalid", -1));
        p("Socket 4 fresh unknown, bad port", () -> new Socket("fresh2.invalid", 65536, null, 0));
        p("Socket 4 fresh unknown, bad local port", () -> new Socket("fresh3.invalid", 1, null, -1));
        p("ISA fresh unknown, bad port", () -> new InetSocketAddress("fresh4.invalid", -1));
        p("createUnresolved bad port", () -> InetSocketAddress.createUnresolved("fresh5.invalid", -1));
    }
}
