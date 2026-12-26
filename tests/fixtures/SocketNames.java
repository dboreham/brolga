import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;

/**
 * What lookups answer, throw and print. The test preloads `resolver.c`, which answers the names
 * under .invalid and some loopback addresses, and names the machine. No name here leaves it.
 */
public class SocketNames {
    interface Call {
        Object run() throws Exception;
    }

    static void p(String label, Call c) {
        System.err.flush();
        String result;
        try {
            Object o = c.run();
            result = o instanceof Object[] a ? Arrays.toString(a) : String.valueOf(o);
        } catch (Exception e) {
            result = "!" + e.getClass().getName() + ": " + e.getMessage()
                    + (e.getCause() == null ? "" : " cause " + e.getCause());
        }
        System.err.println(label + " = " + result);
    }

    static String show(String s) {
        return s == null ? "null" : "\"" + s.replace("\0", "\\0").replace("\t", "\\t") + "\"";
    }

    static String scoped(InetAddress a) {
        return a + (a instanceof Inet6Address six ? " scope " + six.getScopeId() : "");
    }

    static String ports(Object o) {
        return String.valueOf(o).replaceAll("port=\\d+", "port=P").replaceAll(":\\d{3,}$", ":P");
    }

    static void lookups() {
        String[] names = {
            null, "", "localhost", "LocalHost", "127.0.0.1", "127.1", "1", "010.0.0.1", "0x7f.0.0.1",
            "0x7f000001", "0177.0.0.1", "00000000000000001", "::1", "[::1]", "[127.0.0.1]",
            "[localhost]", "[]", "[", "[::1", "::1]", "[one.invalid]", "::ffff:1.2.3.4", "::1%1",
            "::1%0", "::g", "a:b", "nosuch.invalid", " one.invalid", "  two.invalid", "x y.invalid",
            "a\0b.invalid", "one.invalid", "one.invalid.", "two.invalid", "mixed.invalid",
            "dup.invalid", "MIXED.invalid", "0.0.0.0", "::", "\u00e9.invalid",
        };
        for (String n : names) {
            p("getByName(" + show(n) + ")", () -> InetAddress.getByName(n));
            // A second lookup of a name that failed says less, and of one that was found nothing new.
            p("getAllByName(" + show(n) + ")", () -> InetAddress.getAllByName(n));
        }
        for (int code : new int[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 100}) {
            p("err " + code, () -> InetAddress.getByName("err-" + code + ".invalid"));
        }
        p("long", () -> InetAddress.getByName("x".repeat(3000) + ".invalid").toString().length());
        p("same object", () -> InetAddress.getByName("two.invalid") == InetAddress.getByName("two.invalid"));
        p("same array", () -> InetAddress.getAllByName("two.invalid") == InetAddress.getAllByName("two.invalid"));
        p("same literal", () -> InetAddress.getByName("1.2.3.4") == InetAddress.getByName("1.2.3.4"));
        p("failure kept", () -> InetAddress.getByName("flaky-a.invalid"));
        p("failure kept again", () -> InetAddress.getByName("flaky-a.invalid"));
        p("answer kept", () -> InetAddress.getByName("change-a.invalid"));
        p("answer kept again", () -> InetAddress.getByName("change-a.invalid"));
    }

    static void scopes() {
        for (String n : new String[] {"::1%lo", "::1%", "::1%l", "::%lo", "2001:db8::1%lo", "ff02::1%lo",
                "fec0::1%lo", "::ffff:1.2.3.4%lo", "::ffff:1.2.3.4%1", "[::1%lo]", "::1%99999999999",
                "::1%-1", "::1%+1", "::1%01", "fe80::1%", "::1%lo%lo", "fe80::1%999"}) {
            p("getByName " + n, () -> scoped(InetAddress.getByName(n)));
            p("ofLiteral " + n, () -> scoped(InetAddress.ofLiteral(n)));
        }
        for (String s : new String[] {"0x", "1.2.3.4.5", "0x100.1", " 1", "1 ", "08", "0x7f.1", "0377.0.0.1",
                "0400.0.0.1", "", null, "1.2.3.4", "4294967296"}) {
            p("ofPosix " + show(s), () -> Inet4Address.ofPosixLiteral(s));
        }
    }

    static void reverse() throws Exception {
        for (String literal : new String[] {"127.0.0.1", "127.0.0.2", "127.0.0.3", "127.0.0.4", "::1",
                "::ffff:127.0.0.2", "0.0.0.0", "::"}) {
            InetAddress a = InetAddress.getByName(literal);
            p(literal + " toString", () -> a);
            p(literal + " getHostName", () -> a.getHostName());
            p(literal + " toString after", () -> a);
            p(literal + " getHostName again", () -> a.getHostName());
            p(literal + " canonical", () -> a.getCanonicalHostName());
            p(literal + " canonical again", () -> a.getCanonicalHostName());
            p(literal + " fresh getHostName", () -> InetAddress.getByName(literal).getHostName());
        }
        InetAddress two = InetAddress.getByName("two.invalid");
        p("two getHostName", () -> two.getHostName());
        p("two canonical", () -> two.getCanonicalHostName());
        p("two toString", () -> two);
        InetAddress given = InetAddress.getByAddress("some.thing", new byte[] {127, 0, 0, 2});
        p("given getHostName", () -> given.getHostName());
        p("given canonical", () -> given.getCanonicalHostName());
        InetAddress loop = InetAddress.getLoopbackAddress();
        p("loop name", () -> loop.getHostName() + " " + loop.getCanonicalHostName());
    }

    static void socketAddresses() {
        for (String n : new String[] {"localhost", "nosuch.invalid", "two.invalid", "127.0.0.2",
                "127.0.0.4", "[::1]", "", "mixed.invalid"}) {
            p("ISA " + show(n), () -> {
                InetSocketAddress s = new InetSocketAddress(n, 80);
                String before = s + " unresolved=" + s.isUnresolved() + " hostString=" + s.getHostString();
                String name = s.getHostName();
                return before + " | getHostName=" + name + " -> " + s + " " + s.getHostString()
                        + " hash " + (s.isUnresolved() ? s.hashCode() : 0);
            });
        }
        p("ISA null", () -> new InetSocketAddress((String) null, 80));
        p("ISA null bad port", () -> new InetSocketAddress((String) null, -1));
        p("ISA name bad port", () -> new InetSocketAddress("two.invalid", -1));
        p("ISA equals", () -> new InetSocketAddress("one.invalid", 1).equals(new InetSocketAddress("127.0.0.1", 1)));
        p("ISA(port).getHostName", () -> new InetSocketAddress(5).getHostName() + " " + new InetSocketAddress(5));
        p("ISA(addr).getHostName", () -> new InetSocketAddress(InetAddress.getByName("127.0.0.2"), 5).getHostName());
        p("unresolved getHostName", () -> InetSocketAddress.createUnresolved("h.invalid", 5).getHostName());
    }

    static void sockets() throws Exception {
        p("Socket null host bad port", () -> new Socket((String) null, -1));
        p("Socket nosuch", () -> new Socket("nosuch.invalid", 1));
        p("Socket nosuch bad port", () -> new Socket("nosuch.invalid", 70000));
        p("Socket name local bad port", () -> new Socket("order.invalid", 1, null, -1));
        p("Socket name local", () -> new Socket("nosuch2.invalid", 1, null, 0));
        // Names nothing has looked up yet, so the log shows the lookup that a bad port follows.
        p("Socket fresh bad port", () -> new Socket("fresh1.invalid", -1));
        p("Socket fresh local, bad port", () -> new Socket("fresh2.invalid", 65536, null, 0));
        p("Socket \"\" bad port", () -> new Socket("", 65536));
        p("Socket null local bad port", () -> new Socket((String) null, 1, null, 65536));
        p("Socket both ports bad", () -> new Socket("nosuch.invalid", -1, null, -2));
        // The local end is bound before an unknown name is reported.
        InetAddress foreign = InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, 1});
        p("Socket nosuch foreign local", () -> new Socket("nosuch.invalid", 1, foreign, 0));
        p("Socket bad literal", () -> new Socket("[::g]", 1));
        p("Socket loose literal", () -> new Socket("0x7f.1", 1));
        p("Socket NUL", () -> new Socket("a\0b.invalid", 1));
        p("connect unresolved", () -> {
            Socket s = new Socket();
            try {
                s.connect(InetSocketAddress.createUnresolved("h.invalid", 5));
            } finally {
                System.err.println("closed " + s.isClosed());
            }
            return "";
        });
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = server.getLocalPort();
            p("unknown, local in use", () ->
                    new Socket("nosuch.invalid", 1, InetAddress.getByName("127.0.0.1"), port));
            for (String none : new String[] {null, ""}) {
                p("Socket with local end " + show(none), () -> {
                    try (Socket s = new Socket(none, port, null, 0)) {
                        return s.getInetAddress();
                    }
                });
            }
            p("two: second address listens", () -> {
                try (Socket s = new Socket("two.invalid", port)) {
                    return s.getInetAddress() + " " + ports(s).replaceAll("localport=\\d+", "localport=L");
                }
            });
            p("two: connect(ISA)", () -> {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress("two.invalid", port));
                    return s.getInetAddress();
                }
            });
            p("Socket(\"\")", () -> {
                try (Socket s = new Socket("", port)) {
                    return s.getInetAddress() + " " + ports(s.getRemoteSocketAddress());
                }
            });
            p("Socket(null)", () -> {
                try (Socket s = new Socket((String) null, port)) {
                    return s.getInetAddress();
                }
            });
            p("Socket(0.0.0.0)", () -> {
                try (Socket s = new Socket("0.0.0.0", port)) {
                    return s.getInetAddress();
                }
            });
            p("Socket(literal) name", () -> {
                try (Socket s = new Socket("127.0.0.1", port)) {
                    return s.getInetAddress() + " " + s.getInetAddress().getHostName() + " "
                            + ports(s).replaceAll("localport=\\d+", "localport=L");
                }
            });
        }
        p("err on refused name", () -> new Socket("one.invalid", 1));
        p("err both refused", () -> new Socket("two.invalid", 1));
    }

    static void localHost() {
        p("getLocalHost", () -> InetAddress.getLocalHost());
        p("getLocalHost same", () -> InetAddress.getLocalHost() == InetAddress.getLocalHost());
        p("getLocalHost canonical", () -> InetAddress.getLocalHost().getCanonicalHostName());
    }

    static void preferIpv6() throws Exception {
        // The preferences are read at the first use of InetAddress.
        System.setProperty("java.net.preferIPv6Addresses", "true");
        p("mixed", () -> InetAddress.getAllByName("mixed.invalid"));
        p("loopback", () -> InetAddress.getLoopbackAddress());
        p("null", () -> InetAddress.getByName(null));
        p("isa(port)", () -> new InetSocketAddress(0));
        p("no host", () -> {
            try (ServerSocket s = new ServerSocket(0); Socket c = new Socket((String) null, s.getLocalPort())) {
                return c.getInetAddress();
            }
        });
        p("server", () -> {
            try (ServerSocket s = new ServerSocket(0); Socket c = new Socket("localhost", s.getLocalPort())) {
                return s.getInetAddress() + " " + c.getInetAddress() + " " + c.getLocalAddress() + " "
                        + new Socket().getLocalAddress();
            }
        });
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            preferIpv6();
            return;
        }
        lookups();
        scopes();
        reverse();
        socketAddresses();
        sockets();
        localHost();
    }
}
