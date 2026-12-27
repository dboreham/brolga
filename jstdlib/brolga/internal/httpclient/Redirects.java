package brolga.internal.httpclient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Optional;

/**
 * Where a client that follows redirects goes next. Only {@code followRedirects} makes one, so a
 * program that never calls it links none of this.
 */
final class Redirects {
    /** The requests of one exchange at most, read once (probe `HcRedirects`). */
    private static final long MOST_SENDS = Settings.number("jdk.httpclient.redirects.retrylimit", 5);

    private final HttpClient.Redirect policy;
    Redirects(HttpClient.Redirect policy) {
        this.policy = policy;
    }

    /** The request that follows {@code answer}, or null if the answer is the last. */
    Message next(Message message, AnswerReader.Head answer, int sends)
            throws IOException {
        int status = answer.status;
        boolean moved = status == 301 || status == 302 || status == 303 || status == 307
                || status == 308;
        if (!moved) {
            return null;
        }
        Optional<String> location = answer.headers().firstValue("location");
        if (location.isEmpty()) {
            throw new IOException("Invalid redirection");
        }
        URI target;
        try {
            target = message.uri.resolve(URI.create(location.get()));
        } catch (IllegalArgumentException invalid) {
            throw new IOException(invalid.toString(), invalid);
        }
        boolean secure = "https".equalsIgnoreCase(target.getScheme());
        if (!secure && !"http".equalsIgnoreCase(target.getScheme())) {
            return null;
        }
        if (target.getHost() == null) {
            throw new IOException("Invalid redirection");
        }
        // NORMAL never goes from https to plain http.
        boolean downgrade = !secure && message.scheme.equalsIgnoreCase("https");
        if (downgrade && policy == HttpClient.Redirect.NORMAL || sends >= MOST_SENDS) {
            return null;
        }
        // What a server sends never reaches the program as an unchecked exception.
        if (target.getPort() > 65535) {
            throw new IOException("Invalid redirection: port out of range:" + target.getPort());
        }
        boolean same = sameOrigin(message.uri, target);
        RequestBuilder builder = (RequestBuilder) RequestBuilder.from(message.request,
                (name, value) -> same || !staysWithOrigin(name));
        builder.uri(target);
        if (status == 303
                || (status == 301 || status == 302) && message.method.equals("POST")) {
            builder.asGet();
        }
        InetSocketAddress proxy = message.proxy;
        return new Message(builder.build(), uri -> proxy);
    }

    private static boolean sameOrigin(URI one, URI other) {
        return one.getScheme().equalsIgnoreCase(other.getScheme())
                && one.getHost().equalsIgnoreCase(other.getHost())
                && port(one) == port(other);
    }

    private static int port(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return uri.getScheme().equalsIgnoreCase("https") ? 443 : 80;
    }

    /** A field that names a credential or a place of the origin it was written for. */
    private static boolean staysWithOrigin(String name) {
        return name.equalsIgnoreCase("Authorization") || name.equalsIgnoreCase("Cookie")
                || name.equalsIgnoreCase("Proxy-Authorization") || name.equalsIgnoreCase("Origin")
                || name.equalsIgnoreCase("Referer") || name.equalsIgnoreCase("Host");
    }
}
