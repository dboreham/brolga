package brolga.internal.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Locale;

import brolga.internal.http.Grammar;

/**
 * The default selector: the proxy system properties of the networking properties page, read at
 * each {@code select}. Probes `HcProxy` to `HcProxy5` settle what the page leaves open.
 */
public final class SystemProxies extends ProxySelector {
    private static final String LOOPBACK = "localhost|127.*|[::1]|0.0.0.0";

    @Override
    public List<Proxy> select(URI uri) {
        if (uri == null) {
            throw new IllegalArgumentException("URI can't be null.");
        }
        String scheme = uri.getScheme();
        String host = host(uri);
        if (scheme == null || host == null) {
            throw new IllegalArgumentException("protocol = " + scheme + " host = " + host);
        }
        String kind = scheme.toLowerCase(Locale.ROOT);
        int usual = switch (kind) {
            case "http", "ftp" -> 80;
            case "https" -> 443;
            case "socket" -> 0;
            default -> -1;
        };
        if (usual < 0) {
            return List.of(Proxy.NO_PROXY);
        }
        // One list for a scheme, also when it falls back to SOCKS; `https` goes by that of `http`.
        String exceptions = switch (kind) {
            case "ftp" -> "ftp.nonProxyHosts";
            case "socket" -> "socksNonProxyHosts";
            default -> "http.nonProxyHosts";
        };
        if (usual > 0) {
            String name = named(kind + ".proxyHost");
            if (name == null) {
                name = named("proxyHost");
            }
            if (name != null) {
                int port = port(kind + ".proxyPort", port("proxyPort", usual));
                return to(Proxy.Type.HTTP, name, port, host, exceptions);
            }
        }
        String socks = named("socksProxyHost");
        if (socks == null) {
            return List.of(Proxy.NO_PROXY);
        }
        return to(Proxy.Type.SOCKS, socks, port("socksProxyPort", 1080), host, exceptions);
    }

    @Override
    public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
        if (uri == null || sa == null || ioe == null) {
            throw new IllegalArgumentException("Arguments can't be null.");
        }
    }

    /** The host, or what stands for it in an authority that is no server's, such as `a_b`. */
    private static String host(URI uri) {
        String host = uri.getHost();
        String authority = uri.getAuthority();
        if (host != null || authority == null) {
            return host;
        }
        host = authority.substring(authority.lastIndexOf('@') + 1);
        int colon = host.lastIndexOf(':');
        return colon >= 0 && host.indexOf(']', colon) < 0 ? host.substring(0, colon) : host;
    }

    private static String named(String property) {
        String value = System.getProperty(property);
        return value == null || value.isEmpty() ? null : value;
    }

    /** A value that is no number, or zero, counts as not set. */
    private static int port(String property, int otherwise) {
        Integer port = Integer.getInteger(property);
        return port == null || port == 0 ? otherwise : port;
    }

    private static List<Proxy> to(Proxy.Type type, String name, int port, String host,
            String exceptions) {
        // Loopback stays direct beside a list, and not beside an empty one.
        String listed = System.getProperty(exceptions);
        String direct = listed == null ? LOOPBACK : listed.isEmpty() ? "" : listed + "|" + LOOPBACK;
        if (matches(Grammar.split(direct.toLowerCase(Locale.ROOT), '|'),
                host.toLowerCase(Locale.ROOT))) {
            return List.of(Proxy.NO_PROXY);
        }
        return List.of(new Proxy(type, InetSocketAddress.createUnresolved(name, port)));
    }

    /** A {@code *} stands for anything at either end of a pattern. */
    private static boolean matches(List<String> patterns, String host) {
        for (String pattern : patterns) {
            boolean head = pattern.startsWith("*");
            boolean tail = pattern.endsWith("*") && pattern.length() > 1;
            String text = pattern.substring(head ? 1 : 0, pattern.length() - (tail ? 1 : 0));
            if (head && tail ? host.contains(text)
                    : head ? host.endsWith(text)
                    : tail ? host.startsWith(text) : host.equals(text)) {
                return true;
            }
        }
        return false;
    }
}
