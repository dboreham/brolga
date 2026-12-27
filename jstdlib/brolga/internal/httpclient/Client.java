package brolga.internal.httpclient;

import java.io.IOException;
import java.net.Authenticator;
import java.net.ConnectException;
import java.net.CookieHandler;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/** A client: its settings, its pool and the exchanges under way. */
final class Client extends HttpClient {
    private final Duration connectTimeout;
    private final Executor executor;
    private final HttpClient.Version version;
    private final HttpClient.Redirect redirect;
    /** Null when no redirect is followed. */
    final Redirects redirects;
    /** Null without a cookie handler. */
    final Cookies cookies;
    /** Null without an authenticator. */
    final Authentication authentication;
    /** The builder's selector, or null. */
    private final ProxySelector named;
    /** The one that is asked: the default is taken as the client is built (probe `HcProxy`). */
    private final ProxySelector selector;
    final Pool pool = new Pool();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final LinkedHashSet<Exchange<?>> running = new LinkedHashSet<>();
    private boolean shutdown;
    private long connections;

    Client(Duration connectTimeout, Executor executor, HttpClient.Version version,
            HttpClient.Redirect redirect, Redirects redirects, ProxySelector named,
            Cookies cookies, Authentication authentication) {
        this.authentication = authentication;
        this.cookies = cookies;
        this.named = named;
        this.selector = named != null ? named : ProxySelector.getDefault();
        this.redirect = redirect;
        this.redirects = redirects;
        this.connectTimeout = connectTimeout;
        this.executor = executor;
        this.version = version;
    }

    @Override
    public Optional<Duration> connectTimeout() {
        return Optional.ofNullable(connectTimeout);
    }

    @Override
    public HttpClient.Version version() {
        return version;
    }

    @Override
    public Optional<Executor> executor() {
        return Optional.ofNullable(executor);
    }

    @Override
    public HttpClient.Redirect followRedirects() {
        return redirect;
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
        return cookies == null ? Optional.empty() : Optional.of(cookies.handler);
    }

    @Override
    public Optional<Authenticator> authenticator() {
        return authentication == null
                ? Optional.empty() : Optional.of(authentication.authenticator);
    }

    @Override
    public Optional<ProxySelector> proxy() {
        return Optional.ofNullable(named);
    }

    /**
     * The proxy for a request to {@code uri}, or null to go directly. The selector is asked once
     * for a request and the answer holds for its redirects; the first entry decides, and only an
     * HTTP proxy is one (probes `HcProxy` and `HcProxy2`).
     */
    InetSocketAddress route(URI uri) {
        lock.lock();
        try {
            // A closed client asks nothing.
            if (shutdown) {
                return null;
            }
        } finally {
            lock.unlock();
        }
        if (selector == null) {
            return null;
        }
        List<Proxy> proxies = selector.select(uri);
        if (proxies.isEmpty()) {
            return null;
        }
        Proxy first = proxies.get(0);
        return first.type() == Proxy.Type.HTTP ? (InetSocketAddress) first.address() : null;
    }

    String nextLabel() {
        lock.lock();
        try {
            return Long.toString(++connections);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        Objects.requireNonNull(request);
        Objects.requireNonNull(handler);
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        Exchange<T> exchange = new Exchange<>(this, request, handler);
        if (!admit(exchange)) {
            throw new IOException("closed", new IOException("closed"));
        }
        exchange.askCookies();
        exchange.start();
        try {
            return exchange.response.get();
        } catch (InterruptedException interrupted) {
            exchange.fail(interrupted);
            throw new InterruptedException();
        } catch (ExecutionException failed) {
            throw thrown(failed.getCause());
        }
    }

    /** Counts an exchange as under way, unless the client has shut down. */
    private boolean admit(Exchange<?> exchange) {
        lock.lock();
        try {
            if (shutdown) {
                return false;
            }
            running.add(exchange);
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> handler) {
        return sendAsync(request, handler, null);
    }

    /** No push promise arrives over HTTP/1.1, so the handler of them is never called. */
    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> handler, HttpResponse.PushPromiseHandler<T> pushes) {
        Objects.requireNonNull(request);
        Objects.requireNonNull(handler);
        Exchange<T> exchange = new Exchange<>(this, request, handler);
        exchange.cancellable();
        if (admit(exchange)) {
            exchange.start();
        } else {
            exchange.response.completeExceptionally(new IOException("closed"));
        }
        return exchange.response;
    }

    /**
     * What {@code send} throws for a failure, which happened on another thread: an exception of
     * the same kind with that one as its cause (probes `HcAnswers` and `HcLifecycle`).
     */
    private static IOException thrown(Throwable failure) {
        String message = failure.getMessage();
        IOException thrown;
        if (failure instanceof HttpConnectTimeoutException) {
            thrown = new HttpConnectTimeoutException(message);
        } else if (failure instanceof HttpTimeoutException timeout) {
            return timeout;
        } else if (failure instanceof ConnectException) {
            thrown = new ConnectException(message);
        } else if (failure instanceof ProtocolException) {
            thrown = new ProtocolException(message);
        } else if (failure instanceof IllegalArgumentException) {
            throw new IllegalArgumentException(message, failure);
        } else {
            return new IOException(message, failure);
        }
        thrown.initCause(failure);
        return thrown;
    }

    /** An exchange is over: it failed, or it has its response and reads no more. */
    void over(Exchange<?> exchange) {
        lock.lock();
        try {
            if (running.remove(exchange)) {
                changed.signalAll();
            }
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void shutdown() {
        lock.lock();
        try {
            shutdown = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        pool.close();
    }

    @Override
    public void shutdownNow() {
        shutdown();
        List<Exchange<?>> all;
        lock.lock();
        try {
            all = new ArrayList<>(running);
        } finally {
            lock.unlock();
        }
        for (Exchange<?> exchange : all) {
            exchange.fail(new IOException("shutdownNow"));
        }
    }

    @Override
    public boolean awaitTermination(Duration duration) throws InterruptedException {
        long nanos = Exchange.nanos(Objects.requireNonNull(duration));
        lock.lock();
        try {
            while (!shutdown || !running.isEmpty()) {
                if (nanos <= 0) {
                    return false;
                }
                nanos = changed.awaitNanos(nanos);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean isTerminated() {
        lock.lock();
        try {
            return shutdown && running.isEmpty();
        } finally {
            lock.unlock();
        }
    }
}
