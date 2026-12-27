package brolga.internal.httpclient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.BiPredicate;

import brolga.internal.http.Grammar;

/** What the program says of a request, checked as it says it (probe `HcRequests`). */
public final class RequestBuilder implements HttpRequest.Builder {
    private URI uri;
    private String method = "GET";
    private HttpRequest.BodyPublisher body;
    private Duration timeout;
    private HttpClient.Version version;
    private boolean expectContinue;
    private final TreeMap<String, List<String>> headers =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    static URI checked(URI uri) {
        Objects.requireNonNull(uri, "uri must be non-null");
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new IllegalArgumentException("URI with undefined scheme");
        }
        if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) {
            throw new IllegalArgumentException("invalid URI scheme " + scheme);
        }
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("unsupported URI " + uri);
        }
        return uri;
    }

    static String checkedMethod(String method) {
        Objects.requireNonNull(method);
        if (method.isEmpty()) {
            throw new IllegalArgumentException("illegal method <empty string>");
        }
        if (!Grammar.isToken(method)) {
            throw new IllegalArgumentException("illegal method \"" + method + "\"");
        }
        if (method.equals("CONNECT")) {
            throw new IllegalArgumentException("method CONNECT is not supported");
        }
        return method;
    }

    static void checkHeader(String name, String value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        if (!Grammar.isToken(name)) {
            throw new IllegalArgumentException("invalid header name: \"" + name + "\"");
        }
        if (Settings.isRestricted(name)) {
            throw new IllegalArgumentException("restricted header name: \"" + name + "\"");
        }
        if (!Grammar.isFieldValue(value)) {
            throw new IllegalArgumentException("invalid header value: \"" + value + "\"");
        }
    }

    public static HttpRequest.Builder from(HttpRequest request,
            BiPredicate<String, String> filter) {
        Objects.requireNonNull(request);
        Objects.requireNonNull(filter);
        RequestBuilder builder = new RequestBuilder();
        builder.uri(request.uri());
        for (Map.Entry<String, List<String>> header : request.headers().map().entrySet()) {
            for (String value : header.getValue()) {
                if (filter.test(header.getKey(), value)) {
                    builder.header(header.getKey(), value);
                }
            }
        }
        builder.method = checkedMethod(request.method());
        builder.body = request.bodyPublisher().orElse(null);
        request.timeout().ifPresent(builder::timeout);
        request.version().ifPresent(builder::version);
        builder.expectContinue = request.expectContinue();
        return builder;
    }

    /** A redirected request that asks for the answer of another: a GET with no body. */
    void asGet() {
        method = "GET";
        body = null;
    }

    @Override
    public HttpRequest.Builder uri(URI uri) {
        this.uri = checked(uri);
        return this;
    }

    @Override
    public HttpRequest.Builder expectContinue(boolean enable) {
        expectContinue = enable;
        return this;
    }

    @Override
    public HttpRequest.Builder version(HttpClient.Version version) {
        this.version = Objects.requireNonNull(version);
        return this;
    }

    @Override
    public HttpRequest.Builder header(String name, String value) {
        checkHeader(name, value);
        headers.computeIfAbsent(name, ignored -> new ArrayList<>()).add(value);
        return this;
    }

    @Override
    public HttpRequest.Builder headers(String... pairs) {
        if (pairs.length == 0 || pairs.length % 2 != 0) {
            throw new IllegalArgumentException("wrong number, " + pairs.length + ", of parameters");
        }
        for (int i = 0; i < pairs.length; i += 2) {
            header(pairs[i], pairs[i + 1]);
        }
        return this;
    }

    @Override
    public HttpRequest.Builder setHeader(String name, String value) {
        checkHeader(name, value);
        headers.remove(name);
        return header(name, value);
    }

    @Override
    public HttpRequest.Builder timeout(Duration duration) {
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("Invalid duration: " + duration);
        }
        timeout = duration;
        return this;
    }

    private HttpRequest.Builder set(String name, HttpRequest.BodyPublisher publisher) {
        method = name;
        body = publisher;
        return this;
    }

    @Override
    public HttpRequest.Builder GET() {
        return set("GET", null);
    }

    @Override
    public HttpRequest.Builder DELETE() {
        return set("DELETE", null);
    }

    @Override
    public HttpRequest.Builder POST(HttpRequest.BodyPublisher publisher) {
        return set("POST", Objects.requireNonNull(publisher));
    }

    @Override
    public HttpRequest.Builder PUT(HttpRequest.BodyPublisher publisher) {
        return set("PUT", Objects.requireNonNull(publisher));
    }

    @Override
    public HttpRequest.Builder method(String name, HttpRequest.BodyPublisher publisher) {
        return set(checkedMethod(name), Objects.requireNonNull(publisher));
    }

    @Override
    public HttpRequest build() {
        if (uri == null) {
            throw new IllegalStateException("uri is null");
        }
        HttpHeaders built = HttpHeaders.of(headers, (name, value) -> true);
        return new Request(uri, method, built, body, timeout, version, expectContinue);
    }

    @Override
    public HttpRequest.Builder copy() {
        RequestBuilder copy = new RequestBuilder();
        copy.uri = uri;
        copy.method = method;
        copy.body = body;
        copy.timeout = timeout;
        copy.version = version;
        copy.expectContinue = expectContinue;
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            copy.headers.put(header.getKey(), new ArrayList<>(header.getValue()));
        }
        return copy;
    }
}
