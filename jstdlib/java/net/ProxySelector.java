package java.net;

import java.io.IOException;
import java.util.List;

import brolga.internal.SocksCheck;
import brolga.internal.net.SystemProxies;

/** Which proxy a connection to a URI goes through. */
public abstract class ProxySelector {
    private static volatile ProxySelector current = new SystemProxies();

    public ProxySelector() {}

    public static ProxySelector getDefault() {
        return current;
    }

    /** A plain socket asks a selector the program has set, though it cannot speak SOCKS. */
    public static void setDefault(ProxySelector ps) {
        current = ps;
        SocksCheck.installed = new SocksCheck() {
            @Override
            public void check(InetSocketAddress to) throws IOException {
                ProxySelector selector = current;
                if (selector != null) {
                    refuseSocks(selector, to);
                }
            }
        };
    }

    /** The first entry decides (probe `HcProxySockets`). */
    private static void refuseSocks(ProxySelector selector, InetSocketAddress to)
            throws IOException {
        String host = to.getHostString();
        String authority = (host.indexOf(':') < 0 ? host : "[" + host + "]") + ":" + to.getPort();
        URI uri;
        try {
            uri = new URI("socket", "//" + authority, null);
        } catch (URISyntaxException bad) {
            throw new SocketException(bad.getMessage());
        }
        List<Proxy> proxies = selector.select(uri);
        if (!proxies.isEmpty() && proxies.get(0).type() == Proxy.Type.SOCKS) {
            throw new SocketException("SOCKS proxies are not supported yet");
        }
    }

    public abstract List<Proxy> select(URI uri);

    public abstract void connectFailed(URI uri, SocketAddress sa, IOException ioe);

    /** One proxy for every `http` and `https` URI; none for a null address. */
    public static ProxySelector of(InetSocketAddress proxyAddress) {
        Proxy proxy = proxyAddress == null ? null : new Proxy(Proxy.Type.HTTP, proxyAddress);
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                if (uri == null) {
                    throw new IllegalArgumentException("URI can't be null");
                }
                String scheme = uri.getScheme();
                if (scheme == null) {
                    throw new IllegalArgumentException("protocol can't be null");
                }
                boolean served = proxy != null
                        && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"));
                return List.of(served ? proxy : Proxy.NO_PROXY);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
                if (uri == null || sa == null || ioe == null) {
                    throw new IllegalArgumentException("Arguments can't be null.");
                }
            }
        };
    }
}
