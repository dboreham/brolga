import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Which connections of a plain socket a set {@code socksProxyHost} concerns. Here they fail; the
 * others connect. With an argument, the loopback address of IPv6.
 */
public class SocketSocks {
    static int port;

    interface Connecting {
        Socket make() throws Exception;
    }

    static void to(String what, Connecting connecting) {
        String result;
        try (Socket made = connecting.make()) {
            result = "direct";
        } catch (Exception failed) {
            // The words are each library's own, so: whether they speak of SOCKS.
            boolean socks = String.valueOf(failed.getMessage()).contains("SOCKS");
            result = socks ? "for the proxy" : failed.getClass().getSimpleName();
        }
        System.out.println(what + ": " + result);
    }

    static Socket connect(InetSocketAddress at) throws IOException {
        Socket socket = new Socket();
        socket.connect(at, 2000);
        return socket;
    }

    static void all(String round) throws Exception {
        System.out.println("== " + round);
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        InetAddress alias = InetAddress.getByAddress("some.example", loopback.getAddress());
        String[] names = {"127.0.0.1", "localhost", "LOCALHOST", "0.0.0.0", "127.1",
                "::ffff:127.0.0.1"};
        for (String name : names) {
            to("name " + name, () -> new Socket(name, port));
        }
        to("address", () -> new Socket(loopback, port));
        to("unnamed address", () -> new Socket(InetAddress.getByAddress(loopback.getAddress()), port));
        to("another name of loopback", () -> new Socket(alias, port));
        to("connect by that name", () -> connect(new InetSocketAddress(alias, port)));
        to("local end given", () -> new Socket(alias, port, loopback, 0));
        to("local end by name", () -> new Socket("127.0.0.1", port, loopback, 0));
        to("unresolved", () -> connect(InetSocketAddress.createUnresolved("h.invalid", 1)));
        to("unknown name", () -> new Socket("h.invalid", 1));
    }

    public static void main(String[] args) throws Exception {
        ServerSocket origin = new ServerSocket(0);
        port = origin.getLocalPort();
        // What a JVM takes for its proxy: it answers with something that is not SOCKS.
        ServerSocket proxy = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread answering = new Thread(() -> {
            while (true) {
                try (Socket caller = proxy.accept()) {
                    caller.getInputStream().read(new byte[64]);
                    caller.getOutputStream().write("junk, not SOCKS".getBytes());
                } catch (IOException ended) {
                    return;
                }
            }
        });
        answering.setDaemon(true);
        answering.start();
        // Takes what connects, so that no later connect waits for room.
        Thread accepting = new Thread(() -> {
            while (true) {
                try {
                    origin.accept().close();
                } catch (IOException ended) {
                    return;
                }
            }
        });
        accepting.setDaemon(true);
        accepting.start();
        System.setProperty("socksProxyPort", "" + proxy.getLocalPort());
        System.setProperty("socksProxyHost", "127.0.0.1");
        if (args.length > 0) {
            to("name ::1", () -> new Socket("::1", port));
            to("address ::1", () -> new Socket(InetAddress.getByName("::1"), port));
            System.exit(0);
        }
        all("property set");
        ProxySelector standard = ProxySelector.getDefault();
        ProxySelector.setDefault(null);
        all("no default selector");
        ProxySelector.setDefault(standard);
        System.setProperty("socksProxyHost", "");
        all("empty host");
        System.setProperty("socksProxyHost", "127.0.0.1");
        all("set again, default selector set");
        try (ServerSocket listening = new ServerSocket(0)) {
            System.out.println("a server listens: " + listening.isBound());
        }
        System.exit(0);
    }
}
