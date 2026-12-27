package brolga.internal.httpclient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Optional;

/** A request as built. */
final class Request extends HttpRequest {
    private final URI uri;
    private final String method;
    private final HttpHeaders headers;
    private final BodyPublisher body;
    private final Duration timeout;
    private final HttpClient.Version version;
    private final boolean expectContinue;

    Request(URI uri, String method, HttpHeaders headers, BodyPublisher body, Duration timeout,
            HttpClient.Version version, boolean expectContinue) {
        this.uri = uri;
        this.method = method;
        this.headers = headers;
        this.body = body;
        this.timeout = timeout;
        this.version = version;
        this.expectContinue = expectContinue;
    }

    @Override
    public Optional<BodyPublisher> bodyPublisher() {
        return Optional.ofNullable(body);
    }

    @Override
    public String method() {
        return method;
    }

    @Override
    public Optional<Duration> timeout() {
        return Optional.ofNullable(timeout);
    }

    @Override
    public boolean expectContinue() {
        return expectContinue;
    }

    @Override
    public URI uri() {
        return uri;
    }

    @Override
    public Optional<HttpClient.Version> version() {
        return Optional.ofNullable(version);
    }

    @Override
    public HttpHeaders headers() {
        return headers;
    }

    @Override
    public String toString() {
        return uri.toString() + " " + method;
    }
}
