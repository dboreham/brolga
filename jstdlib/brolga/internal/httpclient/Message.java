package brolga.internal.httpclient;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import brolga.internal.http.Grammar;

/** One request of an exchange, checked and ready to be written. A redirect makes another. */
final class Message {
    final HttpRequest request;
    final URI uri;
    final String method;
    final String scheme;
    /** As the URI writes it, with the brackets of an IPv6 address. */
    final String host;
    /** As the URI has it, which may be past the largest port: the exchange fails then. */
    final int port;
    final byte[] head;
    /** The head up to where the cookie fields go, and the request's own for them. */
    private final String start;
    private final String ownCookies;
    final boolean ownCookie2;
    final HttpRequest.BodyPublisher publisher;
    final long length;
    final boolean expectContinue;
    final boolean closeAsked;
    /** Null for a request that goes directly. */
    final InetSocketAddress proxy;
    final Duration timeout;

    /** Throws {@code IllegalArgumentException} for a request that cannot be written. */
    Message(HttpRequest request, Function<URI, InetSocketAddress> route) {
        this.request = request;
        // The request may be a class of the program's, so all of it is checked here.
        URI uri = RequestBuilder.checked(request.uri());
        method = RequestBuilder.checkedMethod(request.method());
        scheme = uri.getScheme();
        host = uri.getHost();
        this.uri = uri;
        port = uri.getPort() < 0 ? 80 : uri.getPort();
        timeout = request.timeout().orElse(null);
        if (timeout != null && (timeout.isNegative() || timeout.isZero())) {
            throw new IllegalArgumentException("Invalid duration: " + timeout);
        }
        publisher = request.bodyPublisher().orElse(null);
        length = publisher == null ? 0 : publisher.contentLength();
        expectContinue = request.expectContinue() && length != 0;
        proxy = route.apply(uri);

        StringBuilder fields = new StringBuilder();
        // Cookies go after the other fields, all of them in one (probes `HcRedirects` and
        // `HcCookie6`).
        StringBuilder cookies = null;
        boolean cookie2 = false;
        boolean ownHost = false;
        boolean ownAgent = false;
        boolean ownExpect = false;
        boolean close = false;
        for (Map.Entry<String, List<String>> header : request.headers().map().entrySet()) {
            String name = header.getKey();
            for (String value : header.getValue()) {
                if (!Grammar.isToken(name)) {
                    throw new IllegalArgumentException("invalid header name: \"" + name + "\"");
                }
                if (!Grammar.isFieldValue(value)) {
                    throw new IllegalArgumentException("invalid header value: \"" + value + "\"");
                }
                if (name.equalsIgnoreCase("Transfer-Encoding")) {
                    // The publisher decides the framing, which chunked alone does not change.
                    if (!Grammar.trim(value).equalsIgnoreCase("chunked")) {
                        throw new IllegalArgumentException(
                                "restricted header value: \"" + name + ": " + value + "\"");
                    }
                    continue;
                }
                // What is meant for a proxy stays with a direct request (probe `HcProxyHeaders`).
                if (proxy == null && name.regionMatches(true, 0, "Proxy-", 0, 6)) {
                    continue;
                }
                if (Settings.isRestricted(name)) {
                    throw new IllegalArgumentException("restricted header name: \"" + name + "\"");
                }
                if (name.equalsIgnoreCase("Host")) {
                    if (ownHost || !Grammar.isHostAndPort(Grammar.trim(value))) {
                        throw new IllegalArgumentException(
                                "invalid header value: \"" + name + ": " + value + "\"");
                    }
                    ownHost = true;
                }
                ownAgent |= name.equalsIgnoreCase("User-Agent");
                ownExpect |= name.equalsIgnoreCase("Expect");
                close |= name.equalsIgnoreCase("Connection")
                        && Grammar.hasElement(value, "close");
                if (name.equalsIgnoreCase("Cookie")) {
                    if (cookies == null) {
                        cookies = new StringBuilder(value);
                    } else {
                        cookies.append("; ").append(value);
                    }
                    continue;
                }
                cookie2 |= name.equalsIgnoreCase("Cookie2");
                fields.append(name).append(": ").append(value).append("\r\n");
            }
        }
        closeAsked = close;
        ownCookies = cookies == null ? null : cookies.toString();
        ownCookie2 = cookie2;
        start = head(uri, fields, ownHost, ownAgent, expectContinue && !ownExpect);
        head = head("", null);
    }

    /**
     * The head with {@code second}, whole {@code Cookie2} fields, and a {@code Cookie} field of
     * {@code first} ahead of the request's own values.
     */
    byte[] head(String second, String first) {
        StringBuilder text = new StringBuilder(start).append(second);
        if (first != null || ownCookies != null) {
            text.append("Cookie: ");
            if (first != null) {
                text.append(first);
                if (ownCookies != null) {
                    text.append("; ");
                }
            }
            if (ownCookies != null) {
                text.append(ownCookies);
            }
            text.append("\r\n");
        }
        // What is not ASCII is sent as a question mark (probe `HcRequests`, "latin1 value").
        return text.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** The request line and the other fields, in the JVM's order (probe `HcRequests`). */
    private String head(URI uri, StringBuilder fields, boolean ownHost, boolean ownAgent,
            boolean expect) {
        URI ascii = URI.create(uri.toASCIIString());
        String path = ascii.getRawPath();
        String query = ascii.getRawQuery();
        String authority = ascii.getPort() < 0 || ascii.getPort() == 80
                ? host : host + ":" + port;
        StringBuilder target = new StringBuilder();
        if (proxy != null) {
            target.append("http://").append(authority).append(path);
        } else {
            target.append(path.isEmpty() ? "/" : path);
        }
        if (query != null && !query.isEmpty()) {
            target.append('?').append(query);
        }
        checkVisible(target);
        checkVisible(authority);
        StringBuilder text = new StringBuilder();
        text.append(method).append(' ').append(target).append(" HTTP/1.1\r\n");
        boolean bodiless = method.equals("GET") || method.equals("HEAD")
                || method.equals("DELETE");
        if (length > 0 || length == 0 && !bodiless) {
            text.append("Content-Length: ").append(length).append("\r\n");
        }
        if (expect) {
            text.append("Expect: 100-continue\r\n");
        }
        if (!ownHost) {
            text.append("Host: ").append(authority).append("\r\n");
        }
        if (length < 0) {
            text.append("Transfer-encoding: chunked\r\n");
        }
        if (!ownAgent) {
            // The one value here that neither the request nor the URI gives.
            String version = String.valueOf(System.getProperty("java.version"));
            if (!Grammar.isFieldValue(version)) {
                throw new IllegalArgumentException("invalid java.version: \"" + version + "\"");
            }
            text.append("User-Agent: Java-http-client/").append(version).append("\r\n");
        }
        return text.append(fields).toString();
    }

    private static void checkVisible(CharSequence part) {
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c <= ' ' || c >= 0x7f) {
                throw new IllegalArgumentException("unsupported URI " + part);
            }
        }
    }
}
