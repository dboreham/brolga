package brolga.internal.httpclient;

import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executor;

/** The settings of a client to be. */
public final class ClientBuilder implements HttpClient.Builder {
    private Duration connectTimeout;
    private Executor executor;
    private HttpClient.Version version = HttpClient.Version.HTTP_2;
    private HttpClient.Redirect redirect = HttpClient.Redirect.NEVER;
    private Redirects redirects;
    private ProxySelector proxy;
    private Cookies cookies;
    /** The last authenticator given, in a memory that no client uses. */
    private Authentication authentication;

    @Override
    public HttpClient.Builder connectTimeout(Duration duration) {
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("Invalid duration: " + duration);
        }
        connectTimeout = duration;
        return this;
    }

    @Override
    public HttpClient.Builder executor(Executor executor) {
        this.executor = Objects.requireNonNull(executor);
        return this;
    }

    @Override
    public HttpClient.Builder version(HttpClient.Version version) {
        this.version = Objects.requireNonNull(version);
        return this;
    }

    /** A weight between HTTP/2 streams, of which there are none. */
    @Override
    public HttpClient.Builder priority(int priority) {
        if (priority < 1 || priority > 256) {
            throw new IllegalArgumentException("priority must be between 1 and 256");
        }
        return this;
    }

    @Override
    public HttpClient.Builder followRedirects(HttpClient.Redirect policy) {
        redirect = Objects.requireNonNull(policy);
        redirects = policy == HttpClient.Redirect.NEVER ? null : new Redirects(policy);
        return this;
    }

    @Override
    public HttpClient.Builder proxy(ProxySelector proxySelector) {
        proxy = Objects.requireNonNull(proxySelector);
        return this;
    }

    @Override
    public HttpClient.Builder cookieHandler(CookieHandler cookieHandler) {
        cookies = new Cookies(Objects.requireNonNull(cookieHandler));
        return this;
    }

    @Override
    public HttpClient.Builder authenticator(Authenticator authenticator) {
        authentication = new Authentication(Objects.requireNonNull(authenticator));
        return this;
    }

    @Override
    public HttpClient build() {
        return new Client(connectTimeout, executor, version, redirect, redirects, proxy, cookies,
                // What a client has had accepted is its own. Asked of the instance, so that
                // only a program that gives an authenticator links any of this.
                authentication == null ? null : authentication.anew());
    }
}
