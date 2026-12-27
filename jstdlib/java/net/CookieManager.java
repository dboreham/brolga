package java.net;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import brolga.internal.net.CookieJar;

/**
 * Takes the cookies of answers into a store and gives them back with requests, as RFC 2965
 * section 3.3 has it. Probes `HcCookie2` to `HcCookie4` settle what it leaves open.
 */
public class CookieManager extends CookieHandler {
    private final CookieStore store;
    private volatile CookiePolicy policy;

    public CookieManager() {
        this(null, null);
    }

    public CookieManager(CookieStore store, CookiePolicy cookiePolicy) {
        this.store = store == null ? new CookieJar() : store;
        this.policy = cookiePolicy == null ? CookiePolicy.ACCEPT_ORIGINAL_SERVER : cookiePolicy;
    }

    public void setCookiePolicy(CookiePolicy cookiePolicy) {
        if (cookiePolicy != null) {
            policy = cookiePolicy;
        }
    }

    public CookieStore getCookieStore() {
        return store;
    }

    /** By RFC 2965, a path matches when the cookie's is a prefix of it. */
    @Override
    public Map<String, List<String>> get(URI uri, Map<String, List<String>> requestHeaders)
            throws IOException {
        if (uri == null || requestHeaders == null) {
            throw new IllegalArgumentException("Argument is null");
        }
        String path = uri.getPath();
        if (path != null && path.isEmpty()) {
            path = "/";
        }
        String scheme = uri.getScheme();
        boolean https = "https".equalsIgnoreCase(scheme);
        boolean http = https || "http".equalsIgnoreCase(scheme);
        int port = port(uri);
        List<HttpCookie> chosen = new ArrayList<>();
        for (HttpCookie cookie : store.get(uri)) {
            if (path != null && cookie.getPath() != null && path.startsWith(cookie.getPath())
                    && (https || !cookie.getSecure()) && (http || !cookie.isHttpOnly())
                    && allows(cookie.getPortlist(), port)) {
                chosen.add(cookie);
            }
        }
        // The longer path first, then the older cookie (fixture {@code HttpClientCookies}), and
        // otherwise in the store's order: the sort is stable.
        chosen.sort((one, other) -> {
            int longer = other.getPath().length() - one.getPath().length();
            return longer != 0 ? longer : Long.compare(one.created(), other.created());
        });
        List<String> values = new ArrayList<>(chosen.size());
        for (HttpCookie cookie : chosen) {
            // Each version 1 cookie that equals the first one sent (fixture {@code HttpClientCookies}).
            if (cookie.getVersion() == 1 && cookie.equals(chosen.get(0))) {
                values.add("$Version=\"1\"");
            }
            values.add(cookie.toString());
        }
        return Map.of("Cookie", values);
    }

    @Override
    public void put(URI uri, Map<String, List<String>> responseHeaders) throws IOException {
        if (uri == null || responseHeaders == null) {
            throw new IllegalArgumentException("Argument is null");
        }
        for (Map.Entry<String, List<String>> field : responseHeaders.entrySet()) {
            String name = field.getKey();
            if (name == null || !name.equalsIgnoreCase("Set-Cookie")
                    && !name.equalsIgnoreCase("Set-Cookie2")) {
                continue;
            }
            for (String value : field.getValue()) {
                // A value that cannot be read is passed over. So is the rest of one whose cookie
                // the store refuses with the same exception (fixture {@code HttpClientCookies}).
                try {
                    for (HttpCookie cookie : HttpCookie.parse(value)) {
                        take(uri, cookie);
                    }
                } catch (IllegalArgumentException refused) {
                    continue;
                }
            }
        }
    }

    /** Completes a cookie that came from {@code uri} and keeps it if the policy says so. */
    private void take(URI uri, HttpCookie cookie) {
        var host = uri.getHost();
        // Only a null attribute is filled in, not an empty one (fixture {@code HttpClientCookies}).
        if (cookie.getDomain() == null && host != null) {
            cookie.setDomain(host.indexOf('.') < 0 ? host + ".local" : host);
        }
        if (cookie.getPath() == null) {
            // An opaque address has no path: the NullPointerException leaves {@code put}, whatever
            // the policy would say (fixture {@code HttpClientCookies}).
            var path = uri.getPath();
            var directory = path.substring(0, path.lastIndexOf('/') + 1);
            cookie.setPath(directory.isEmpty() ? "/" : directory);
        }
        // An empty port list becomes the address's port; one without that port drops the cookie
        // unasked (fixture {@code HttpClientCookies}).
        var ports = cookie.getPortlist();
        if (ports != null) {
            if (ports.isEmpty()) {
                cookie.setPortlist(String.valueOf(port(uri)));
            } else if (!allows(ports, port(uri))) {
                return;
            }
        }
        // An exception from the policy drops this cookie; an error, and anything the store throws,
        // leaves {@code put} (fixture {@code HttpClientCookies}).
        try {
            if (!policy.shouldAccept(uri, cookie)) {
                return;
            }
        } catch (Exception refused) {
            return;
        }
        store.add(uri, cookie);
    }

    private static int port(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        // Every other scheme, and `HTTPS` in capitals, counts as 80 (probes `HcPorts`, `HcPorts2`).
        return "https".equals(uri.getScheme()) ? 443 : 80;
    }

    /**
     * Whether a cookie with this port list goes to {@code port}; no list, or an empty one, to all.
     * An empty entry ends the list (fixture {@code HttpClientCookies}).
     */
    private static boolean allows(String ports, int port) {
        if (ports == null || ports.isEmpty()) {
            return true;
        }
        for (int from = 0, end; from <= ports.length(); from = end + 1) {
            end = ports.indexOf(',', from);
            if (end < 0) {
                end = ports.length();
            }
            if (end == from) {
                break;
            }
            try {
                if (Integer.parseInt(ports.substring(from, end)) == port) {
                    return true;
                }
            } catch (NumberFormatException notOne) {
                // An entry that is no number names no port.
            }
        }
        return false;
    }
}
