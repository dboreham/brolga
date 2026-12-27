package brolga.internal.httpclient;

import java.net.Authenticator;
import java.net.InetAddress;
import java.net.PasswordAuthentication;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The Basic credentials that URL connections had accepted with one authenticator: a server's are
 * sent ahead for the same directory and below and are used again for the same realm, a proxy's for
 * every request through it (probe {@code UcSix}). An authenticator is known by its identity, not
 * by {@code equals}, as {@code HttpURLConnection.setAuthenticator} asks. A store does not hold
 * its authenticator, and can be collected once the program holds neither that authenticator nor
 * a connection that was given it.
 */
final class UrlCredentials {
    private static final ReentrantLock LOCK = new ReentrantLock();
    /** Those of the default authenticator, whichever it is at the time. */
    static final UrlCredentials DEFAULT = new UrlCredentials(0);

    /** The number of the newest store of a connection's own authenticator; under the lock. */
    private static long numbered;

    /** The store of a connection's own authenticator, which the authenticator carries. */
    static UrlCredentials of(Authenticator own) {
        LOCK.lock();
        try {
            Object kept = own.__jrtUrlStore(null);
            if (kept == null) {
                kept = own.__jrtUrlStore(new UrlCredentials(++numbered));
            }
            return (UrlCredentials) kept;
        } finally {
            LOCK.unlock();
        }
    }

    /** Tells the authenticators apart in a pool's key; 0 is the default one's. */
    final long number;
    private final Authentication directories = new Authentication(null);
    private final HashMap<String, String> realms = new HashMap<>();

    private UrlCredentials(long number) {
        this.number = number;
    }

    /** What credentials are sent with one request, and where they belong once accepted. */
    static final class Party {
        final boolean proxy;
        String field;
        /** Set while the credentials are not known to be good. */
        Authentication.Place fresh;
        String realm;

        Party(boolean proxy) {
            this.proxy = proxy;
        }
    }

    static Authentication.Place server(URL url) {
        String path = url.getPath();
        return new Authentication.Place(
                url.getProtocol() + "://" + url.getHost() + ":" + url.getPort(),
                Authentication.resolved(path.substring(0, path.lastIndexOf('/') + 1)));
    }

    static Authentication.Place proxy(String address) {
        return new Authentication.Place("proxy " + address, "");
    }

    /** Sets what is known for {@code place}, unless the party has credentials under trial. */
    void sendAhead(Party party, Authentication.Place place) {
        if (party.fresh == null || !party.fresh.equals(place)) {
            party.fresh = null;
            party.field = directories.known(place);
        }
    }

    void accepted(Party party) {
        if (party.fresh == null) {
            return;
        }
        directories.accept(party.fresh, party.field);
        LOCK.lock();
        try {
            realms.put(party.fresh.origin() + " " + party.realm, party.field);
        } finally {
            LOCK.unlock();
        }
        party.fresh = null;
    }

    /**
     * Credentials for a challenge: those of the realm if they were not just refused, else the
     * authenticator's: {@code own}, or the default one if null. False when there are none.
     */
    boolean answer(Authenticator own, Party party, Authentication.Place place, String challenge,
            String host, int port, URL url) {
        String realm = Authentication.parameter(challenge, "realm");
        String known;
        LOCK.lock();
        try {
            known = realms.get(place.origin() + " " + realm);
        } finally {
            LOCK.unlock();
        }
        if (known == null || known.equals(party.field)) {
            PasswordAuthentication given;
            try {
                given = ask(own, host, port, realm, url,
                        party.proxy ? Authenticator.RequestorType.PROXY
                                : Authenticator.RequestorType.SERVER);
            } catch (RuntimeException thrown) {
                throw new RuntimeException(thrown);
            }
            if (given == null) {
                return false;
            }
            String pair = given.getUserName() + ":" + new String(given.getPassword());
            boolean utf = "UTF-8".equalsIgnoreCase(
                    Authentication.parameter(challenge, "charset"));
            known = "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(
                    utf ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1));
        }
        party.field = known;
        party.fresh = place;
        party.realm = realm;
        return true;
    }

    private static PasswordAuthentication ask(Authenticator own, String host, int port,
            String realm, URL url, Authenticator.RequestorType type) {
        InetAddress site;
        try {
            site = InetAddress.getByName(host);
        } catch (UnknownHostException unknown) {
            site = null;
        }
        return own == null
                ? Authenticator.requestPasswordAuthentication(
                        host, site, port, "http", realm, "basic", url, type)
                : own.requestPasswordAuthenticationInstance(
                        host, site, port, "http", realm, "basic", url, type);
    }
}
