package java.net.http;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import brolga.internal.httpclient.ClientBuilder;

public abstract class HttpClient implements AutoCloseable {
    public enum Version {
        HTTP_1_1, HTTP_2
    }

    public enum Redirect {
        NEVER, ALWAYS, NORMAL
    }

    public interface Builder {
        /** Sends every request directly. */
        ProxySelector NO_PROXY = ProxySelector.of(null);

        Builder connectTimeout(Duration duration);

        Builder executor(Executor executor);

        Builder version(Version version);

        Builder priority(int priority);

        Builder followRedirects(Redirect policy);

        Builder proxy(ProxySelector proxySelector);

        Builder cookieHandler(CookieHandler cookieHandler);

        Builder authenticator(Authenticator authenticator);

        HttpClient build();
    }

    protected HttpClient() {}

    public static HttpClient newHttpClient() {
        return newBuilder().build();
    }

    public static Builder newBuilder() {
        return new ClientBuilder();
    }

    public abstract Optional<Duration> connectTimeout();

    public abstract Version version();

    public abstract Optional<Executor> executor();

    public abstract Redirect followRedirects();

    public abstract Optional<ProxySelector> proxy();

    public abstract Optional<CookieHandler> cookieHandler();

    public abstract Optional<Authenticator> authenticator();

    public abstract <T> HttpResponse<T> send(HttpRequest request,
            HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IOException, InterruptedException;

    public abstract <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> responseBodyHandler);

    public abstract <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> responseBodyHandler,
            HttpResponse.PushPromiseHandler<T> pushPromiseHandler);

    public void shutdown() {}

    public boolean awaitTermination(Duration duration) throws InterruptedException {
        Objects.requireNonNull(duration);
        return true;
    }

    public boolean isTerminated() {
        return false;
    }

    public void shutdownNow() {
        shutdown();
    }

    /** The calls, their order and the interrupt status are those HttpClientDefaults prints. */
    @Override
    public void close() {
        if (isTerminated()) {
            return;
        }
        shutdown();
        Duration day = Duration.ofDays(1);
        try {
            while (!awaitTermination(day)) {
                // Not terminated yet.
            }
        } catch (InterruptedException first) {
            shutdownNow();
            boolean terminated = isTerminated();
            while (!terminated) {
                try {
                    terminated = awaitTermination(day);
                } catch (InterruptedException again) {
                    // Only the first interrupt asks for shutdownNow().
                }
            }
            Thread.currentThread().interrupt();
        }
    }
}
