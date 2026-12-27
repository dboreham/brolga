package com.sun.net.httpserver;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;

/**
 * HTTP Basic authentication (RFC 7617).
 */
public abstract class BasicAuthenticator extends Authenticator {
    protected final String realm;
    private final Charset charset;

    public BasicAuthenticator(String realm) {
        this(realm, Charset.defaultCharset());
    }

    public BasicAuthenticator(String realm, Charset charset) {
        Objects.requireNonNull(charset);
        if (realm.isEmpty()) {
            throw new IllegalArgumentException("realm must not be empty");
        }
        checkQuotable(realm);
        this.realm = realm;
        this.charset = charset;
    }

    /**
     * The inside of a quoted string (RFC 7230, 3.2.6): no control character, a quote only after a
     * backslash and no backslash left over. A tab is refused too (probe {@code HttpServerApi}).
     */
    private static void checkQuotable(String realm) {
        boolean escaped = false;
        for (int i = 0; i < realm.length(); i++) {
            char c = realm.charAt(i);
            if (c < ' ' || c == 0x7f || c > 0xff || (c == '"' && !escaped)) {
                throw new IllegalArgumentException("realm invalid: " + realm);
            }
            escaped = !escaped && c == '\\';
        }
        if (escaped) {
            throw new IllegalArgumentException("realm invalid: " + realm);
        }
    }

    public String getRealm() {
        return realm;
    }

    @Override
    public Result authenticate(HttpExchange t) {
        // Fixture HttpBasicAuth settles each outcome below.
        String field = t.getRequestHeaders().getFirst("Authorization");
        if (field == null) {
            challenge(t);
            return new Retry(401);
        }
        // The scheme and exactly one space; no other scheme gets a challenge.
        if (!field.regionMatches(true, 0, "Basic ", 0, 6)) {
            return new Failure(401);
        }
        // Text that is no Base64 throws IllegalArgumentException.
        String pair = new String(Base64.getDecoder().decode(field.substring(6)), charset);
        int colon = pair.indexOf(':');
        if (colon < 0) {
            throw new StringIndexOutOfBoundsException("no colon in the credentials");
        }
        String username = pair.substring(0, colon);
        if (checkCredentials(username, pair.substring(colon + 1))) {
            return new Success(new HttpPrincipal(username, realm));
        }
        challenge(t);
        return new Failure(401);
    }

    /** RFC 7617, 2 and 2.1: only UTF-8 is announced. */
    private void challenge(HttpExchange t) {
        String value = "Basic realm=\"" + realm + "\"";
        if (charset.equals(StandardCharsets.UTF_8)) {
            value += ", charset=\"UTF-8\"";
        }
        t.getResponseHeaders().set("WWW-Authenticate", value);
    }

    public abstract boolean checkCredentials(String username, String password);
}
