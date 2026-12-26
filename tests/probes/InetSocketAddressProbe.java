import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Locale;

/** What InetSocketAddress's constructors and createUnresolved do, beyond what the docs say. */
public class InetSocketAddressProbe {
    interface Body {
        Object run() throws Exception;
    }

    static void show(String label, Body body) {
        String result;
        try {
            result = String.valueOf(body.run());
        } catch (Exception failed) {
            result = "!" + failed.getClass().getName() + ": " + failed.getMessage()
                    + " cause=" + failed.getCause();
        }
        System.out.println(label + " = " + result);
    }

    static String parts(InetSocketAddress a) {
        InetAddress in = a.getAddress();
        return a + " host=[" + a.getHostString() + "] unresolved=" + a.isUnresolved() + " port="
                + a.getPort() + " class=" + (in == null ? null : in.getClass().getSimpleName());
    }

    static volatile String finalized = "not run";

    static class Watched extends InetSocketAddress {
        Watched(int port) {
            super(port);
        }

        Watched(InetAddress a, int port) {
            super(a, port);
        }

        @Override
        @SuppressWarnings("removal")
        protected void finalize() {
            finalized = "ran, port=" + getPort() + " unresolved=" + isUnresolved();
        }
    }

    /** The control: an object that was made does get its finalizer run. */
    static Object dropped() {
        new Watched(9);
        return "made";
    }

    static void afterThrow(String label, Body body) throws Exception {
        finalized = "not run";
        show(label, body);
        for (int i = 0; i < 20 && finalized.equals("not run"); i++) {
            System.gc();
            System.runFinalization();
            Thread.sleep(20);
        }
        System.out.println(label + " finalizer " + finalized);
    }

    public static void main(String[] args) throws Exception {
        for (int port : new int[] {Integer.MIN_VALUE, -65536, -1, 0, 1, 65535, 65536, 65537, Integer.MAX_VALUE}) {
            show("wild " + port, () -> parts(new InetSocketAddress(port)));
            show("addr " + port, () -> parts(new InetSocketAddress(InetAddress.getLoopbackAddress(), port)));
            show("null " + port, () -> parts(new InetSocketAddress((InetAddress) null, port)));
            show("name " + port, () -> parts(InetSocketAddress.createUnresolved("h", port)));
            show("null name " + port, () -> parts(InetSocketAddress.createUnresolved(null, port)));
            show("looked null " + port, () -> parts(new InetSocketAddress((String) null, port)));
        }
        String[] names = {"", " ", "  h  ", "1.2.3.4", "::1", "[::1]", "[", "localhost", "a:80",
            "a/b", "no such host", "\0", "B\u00fccher", "H.EXAMPLE.", "0.0.0.0"};
        for (String name : names) {
            String shown = name.replace("\0", "\\0");
            show("odd '" + shown + "'", () -> {
                InetSocketAddress a = InetSocketAddress.createUnresolved(name, 7);
                return parts(a).replace("\0", "\\0") + " same=" + (a.getHostString() == name);
            });
        }
        InetAddress given = InetAddress.getByAddress("", new byte[] {0, 0, 0, 0});
        show("given same", () -> new InetSocketAddress(given, 1).getAddress() == given);
        show("given zero", () -> parts(new InetSocketAddress(given, 1)));
        InetAddress wild = new InetSocketAddress(1).getAddress();
        show("wild again", () -> new InetSocketAddress(2).getAddress() == wild);
        show("wild of null", () -> new InetSocketAddress((InetAddress) null, 3).getAddress() == wild);
        show("wild of socket", () -> new Socket().getLocalAddress() == wild);
        show("wild facts", () -> wild.isAnyLocalAddress() + " " + wild.getHostAddress() + " " + wild);
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"));
        show("locale", () -> new InetSocketAddress(-12345));
        Locale.setDefault(Locale.ROOT);
        afterThrow("dropped", () -> dropped());
        afterThrow("thrown wild", () -> new Watched(-1));
        afterThrow("thrown addr", () -> new Watched(InetAddress.getLoopbackAddress(), 65536));
    }
}
