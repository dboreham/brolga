package brolga.internal.httpclient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;

/** An answer with the body its subscriber made. */
final class Response<T> implements HttpResponse<T> {
    private final HttpRequest request;
    private final int status;
    private final HttpHeaders headers;
    private final T body;
    private final String label;
    /** The answer that redirected to this one's request, or null. */
    private final Response<T> previous;

    Response(HttpRequest request, int status, HttpHeaders headers, T body, String label,
            Response<T> previous) {
        this.previous = previous;
        this.request = request;
        this.status = status;
        this.headers = headers;
        this.body = body;
        this.label = label;
    }

    @Override
    public int statusCode() {
        return status;
    }

    @Override
    public Optional<String> connectionLabel() {
        return Optional.of(label);
    }

    @Override
    public HttpRequest request() {
        return request;
    }

    @Override
    public Optional<HttpResponse<T>> previousResponse() {
        return Optional.ofNullable(previous);
    }

    @Override
    public HttpHeaders headers() {
        return headers;
    }

    @Override
    public T body() {
        return body;
    }

    @Override
    public URI uri() {
        return request.uri();
    }

    /** An HTTP/1.0 answer is reported as 1.1 too (probe `HcAnswers`). */
    @Override
    public HttpClient.Version version() {
        return HttpClient.Version.HTTP_1_1;
    }

    @Override
    public String toString() {
        return "(" + request.method() + " " + request.uri() + ") " + status;
    }
}
