package brolga.internal.httpclient;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

/**
 * What {@code PushPromiseHandler.of} documents. Only a program calls it: nothing is pushed over
 * HTTP/1.1.
 */
public final class PushPromises<T> implements HttpResponse.PushPromiseHandler<T> {
    private final Function<HttpRequest, HttpResponse.BodyHandler<T>> handlers;
    private final ConcurrentMap<HttpRequest, CompletableFuture<HttpResponse<T>>> map;

    public PushPromises(Function<HttpRequest, HttpResponse.BodyHandler<T>> handlers,
            ConcurrentMap<HttpRequest, CompletableFuture<HttpResponse<T>>> map) {
        this.handlers = Objects.requireNonNull(handlers);
        this.map = Objects.requireNonNull(map);
    }

    @Override
    public void applyPushPromise(HttpRequest initiating, HttpRequest push,
            Function<HttpResponse.BodyHandler<T>, CompletableFuture<HttpResponse<T>>> acceptor) {
        Objects.requireNonNull(acceptor);
        URI from = initiating.uri();
        URI to = push.uri();
        boolean sameOrigin = from.getScheme().equalsIgnoreCase(to.getScheme())
                && from.getHost().equalsIgnoreCase(to.getHost()) && from.getPort() == to.getPort();
        // Not accepting is how a promise is rejected.
        if (sameOrigin && !map.containsKey(push)) {
            map.put(push, acceptor.apply(handlers.apply(push)));
        }
    }
}
