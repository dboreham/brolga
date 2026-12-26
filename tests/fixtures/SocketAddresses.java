import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.Arrays;

/** The addresses of java.net, without any connection: literals, bytes, predicates and equality. */
public class SocketAddresses {
    static final String[] LITERALS = {
        "127.0.0.1", "127.1", "127.0.1", "2130706433", "0", "1.2.3.4", "01.02.03.04",
        "0x7f.0.0.1", "256.0.0.1", "1.2.3.4.", ".1.2.3.4", "1..2", "", " 127.0.0.1",
        "127.0.0.1 ", "+1.2.3.4", "4294967295", "4294967296", "1.16777215", "1.16777216",
        "1.2.65535", "1.2.65536", "00000000001", "a.b.c.d", "localhost", "::", "::1", "[::1]",
        "[127.0.0.1]", "[::1", "1::", "1:2:3:4:5:6:7:8", "1:2:3:4:5:6:7::", "::2:3:4:5:6:7:8",
        "1:2:3:4:5:6:7:8:9", "1::2::3", "12345::", "g::", ":1", "1:", ":::", "::1.2.3.4",
        "::ffff:1.2.3.4", "::ffff:102:304", "1:2:3:4:5:6:1.2.3.4", "1:2:3:4:5:6:7:1.2.3.4",
        "::1.2.3", "::256.1.1.1", "::01.2.3.4", "FE80::ABCD", "fe80::1%1", "fe80::1%lo",
        "fe80::1%0", "fe80::1%", "fe80::1%99999", "::1%1", "1.2.3.4%1", "::ffff:1.2.3.4%1",
        "0:0:0:0:0:0:0:0", "2001:db8::", "2001:0db8:0000:0000:0000:ff00:0042:8329", "::%1",
        "::1/64", "\uff11.\uff12.\uff13.\uff14", "\u0661.2.3.4",
        "000000000000001", "0000000000000001", "1.2.3.000000001", "1.2.3.0000000001",
        "000000001.2.3.4", "0000000001.2.3.4", "::00001", "::000000000000ffff", "::10000",
        "::1.2.3.000000001", "::1.2.3.0000000001", "fe80::1%2147483647", "fe80::1%2147483648",
        "fe80::1%0000000000000000000000001", "fe80::1% 1", "1::%1%1", "[fe80::1%1]", "[fe80::1]%1",
        "[::ffff:1.2.3.4]", "[]", "[", "]", "%1", "::0.0.0.0", "1:2:3:4:5:6:7:8::",
        "1:2:3:4::5:6:7:8", "::ffff:1.2.3", "  ", "  x  ", "a  b", "\tx", "x\n", "\u0001x\u0001",
        "\u3000x\u3000", " ::1 ",
    };

    static final String[] CLASSIFIED = {
        "0.0.0.0", "127.0.0.1", "127.255.0.1", "10.1", "172.16.1", "172.31.65535",
        "172.32.0.1", "192.168.257", "192.169.0.1", "169.254.1.1", "224.0.0.1", "224.0.1.1",
        "238.255.255.255", "239.0.0.1", "239.192.0.1", "239.195.0.1", "239.196.0.1",
        "239.255.0.1", "240.0.0.1", "8.8.8.8", "::", "::1", "fe80::1", "febf::1", "fec0::1",
        "fc00::1", "ff01::1", "ff02::1", "ff12::1", "ff05::1", "ff08::1", "ff0e::1", "ff00::1",
        "2001:db8::1", "::1.2.3.4",
    };

    interface Body {
        Object run() throws Exception;
    }

    static void show(String label, Body body) {
        String result;
        try {
            result = String.valueOf(body.run());
        } catch (Exception failed) {
            result = "!" + failed.getClass().getName() + ": " + failed.getMessage();
        }
        System.out.println(label + " = " + result);
    }

    static String describe(InetAddress a) {
        return a.getClass().getSimpleName() + " " + a + " " + a.getHostAddress() + " "
                + Arrays.toString(a.getAddress()) + " " + a.hashCode();
    }

    static String classify(InetAddress a) {
        StringBuilder text = new StringBuilder();
        boolean[] facts = {
            a.isAnyLocalAddress(), a.isLoopbackAddress(), a.isLinkLocalAddress(),
            a.isSiteLocalAddress(), a.isMulticastAddress(), a.isMCGlobal(), a.isMCNodeLocal(),
            a.isMCLinkLocal(), a.isMCSiteLocal(), a.isMCOrgLocal(),
        };
        for (boolean fact : facts) {
            text.append(fact ? '1' : '.');
        }
        return text.toString();
    }

    public static void main(String[] args) throws Exception {
        for (String literal : LITERALS) {
            show("any '" + literal + "'", () -> describe(InetAddress.ofLiteral(literal)));
            show("v4 '" + literal + "'", () -> describe(Inet4Address.ofLiteral(literal)));
            show("v6 '" + literal + "'", () -> describe(Inet6Address.ofLiteral(literal)));
        }
        show("null literal", () -> InetAddress.ofLiteral(null));
        for (String literal : CLASSIFIED) {
            show(literal, () -> classify(InetAddress.ofLiteral(literal)));
        }
        show("compatible", () -> ((Inet6Address) InetAddress.ofLiteral("::1.2.3.4"))
                .isIPv4CompatibleAddress());
        show("compatible loopback", () -> ((Inet6Address) InetAddress.ofLiteral("::1"))
                .isIPv4CompatibleAddress());
        show("scope", () -> ((Inet6Address) InetAddress.ofLiteral("fe80::1%7")).getScopeId());
        show("no scope", () -> ((Inet6Address) InetAddress.ofLiteral("fe80::1")).getScopeId());

        byte[] four = {10, 1, 2, 3};
        byte[] mapped = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 10, 1, 2, 3};
        byte[] six = {32, 1, 13, -72, -1, -2, -3, -4, 5, 6, 7, 8, -128, 127, 0, -1};
        show("bytes 4", () -> describe(InetAddress.getByAddress(four)));
        show("bytes mapped", () -> describe(InetAddress.getByAddress("name", mapped)));
        show("bytes 16", () -> describe(InetAddress.getByAddress(six)));
        show("bytes named", () -> InetAddress.getByAddress("Some.Host", six));
        show("bytes empty host", () -> InetAddress.getByAddress("", four));
        show("bytes null host", () -> InetAddress.getByAddress(null, four));
        // Hash codes: the weight of each place, sums that wrap, many addresses, and no scope.
        for (int place = 0; place < 16; place++) {
            byte[] one = new byte[16];
            one[place] = -128;
            show("hash at " + place, () -> InetAddress.getByAddress(one).hashCode());
        }
        for (int value : new int[] {127, -128, -1}) {
            byte[] all = new byte[16];
            Arrays.fill(all, (byte) value);
            show("hash of all " + value, () -> InetAddress.getByAddress(all).hashCode());
        }
        show("hashes of many", () -> {
            byte[] bytes = new byte[16];
            int state = 1;
            int folded = 0;
            for (int n = 0; n < 2000; n++) {
                for (int i = 0; i < bytes.length; i++) {
                    state = state * 1103515245 + 12345;
                    bytes[i] = (byte) (state >>> 24);
                }
                folded = folded * 31 + InetAddress.getByAddress(bytes).hashCode();
            }
            return folded;
        });
        show("hash of two scopes", () -> InetAddress.ofLiteral("fe80::1%1").hashCode()
                == InetAddress.ofLiteral("fe80::1%2").hashCode());
        show("bytes 5", () -> InetAddress.getByAddress(new byte[5]));
        show("bytes null", () -> InetAddress.getByAddress(null));
        show("copied", () -> {
            byte[] mine = four.clone();
            InetAddress made = InetAddress.getByAddress(mine);
            mine[0] = 99;
            made.getAddress()[1] = 99;
            return made;
        });
        show("loopback", () -> describe(InetAddress.getLoopbackAddress()));
        show("equals name", () -> InetAddress.getByAddress("a", four)
                .equals(InetAddress.getByAddress("b", four)));
        show("equals scope", () -> InetAddress.ofLiteral("fe80::1%1")
                .equals(InetAddress.ofLiteral("fe80::1%2")));
        show("equals families", () -> InetAddress.ofLiteral("0.0.0.0")
                .equals(InetAddress.ofLiteral("::")));
        show("equals null", () -> InetAddress.getLoopbackAddress().equals(null));

        InetAddress loop = InetAddress.getLoopbackAddress();
        show("port only", () -> new InetSocketAddress(0));
        show("port -1", () -> new InetSocketAddress(-1));
        show("port 65536", () -> new InetSocketAddress(65536));
        show("no address", () -> new InetSocketAddress((InetAddress) null, 5));
        show("v6 end", () -> new InetSocketAddress(InetAddress.ofLiteral("::1"), 5));
        show("scoped end", () -> new InetSocketAddress(InetAddress.ofLiteral("fe80::1%1"), 5));
        show("named end", () -> new InetSocketAddress(InetAddress.getByAddress("N", new byte[] {1, 2, 3, 4}), 5));
        show("unresolved", () -> InetSocketAddress.createUnresolved("Host.Example", 5));
        show("unresolved null", () -> InetSocketAddress.createUnresolved(null, 5));
        show("unresolved port", () -> InetSocketAddress.createUnresolved("h", -1));
        show("unresolved empty", () -> InetSocketAddress.createUnresolved("", 1));
        show("unresolved equals", () -> InetSocketAddress.createUnresolved("Host", 5)
                .equals(InetSocketAddress.createUnresolved("hOST", 5)));
        show("unresolved ports", () -> InetSocketAddress.createUnresolved("Host", 5)
                .equals(InetSocketAddress.createUnresolved("Host", 6)));
        show("unresolved resolved", () -> InetSocketAddress.createUnresolved("localhost", 5)
                .equals(new InetSocketAddress(loop, 5)));
        show("unresolved hash", () -> InetSocketAddress.createUnresolved("Host", 5).hashCode());
        show("unresolved parts", () -> {
            InetSocketAddress u = InetSocketAddress.createUnresolved("H", 5);
            return u.getHostString() + " " + u.getAddress() + " " + u.getPort() + " " + u.isUnresolved();
        });
        show("resolved parts", () -> {
            InetSocketAddress r = new InetSocketAddress(InetAddress.ofLiteral("1.2.3.4"), 5);
            return r.getHostString() + " " + r.getAddress() + " " + r.getPort() + " " + r.isUnresolved();
        });
        show("resolved equals", () -> new InetSocketAddress(loop, 5)
                .equals(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), 5)));
        show("resolved hash", () -> new InetSocketAddress(loop, 5).hashCode());
        for (int port : new int[] {Integer.MIN_VALUE, -1, 0, 65535, 65536, Integer.MAX_VALUE}) {
            show("wild " + port, () -> new InetSocketAddress(port));
            show("addr " + port, () -> new InetSocketAddress(loop, port));
            show("null addr " + port, () -> new InetSocketAddress((InetAddress) null, port));
            show("name " + port, () -> InetSocketAddress.createUnresolved("h", port));
            show("null name " + port, () -> InetSocketAddress.createUnresolved(null, port));
        }
        for (String name : new String[] {" ", "  h  ", "1.2.3.4", "[::1]", "a:80", "a/b", "B\u00fccher"}) {
            show("odd '" + name + "'", () -> {
                InetSocketAddress u = InetSocketAddress.createUnresolved(name, 7);
                return u + " " + u.getAddress() + " " + u.isUnresolved() + " " + (u.getHostString() == name);
            });
        }
        show("given address", () -> new InetSocketAddress(loop, 1).getAddress() == loop);
        InetAddress wild = new InetSocketAddress(1).getAddress();
        show("wildcard", () -> describe(wild) + " " + wild.isAnyLocalAddress());
        show("wildcard again", () -> new InetSocketAddress(2).getAddress() == wild);
        show("wildcard of null",
                () -> new InetSocketAddress((InetAddress) null, 3).getAddress() == wild);
        show("empty host name", () -> {
            InetAddress e = InetAddress.getByAddress("", four);
            return "[" + e.getHostName() + "] [" + new InetSocketAddress(e, 1).getHostString() + "]";
        });
        show("one wildcard", () -> new Socket().getLocalAddress() == new InetSocketAddress(1).getAddress());
        show("unchecked", () -> new UnknownHostException("x"));
    }
}
