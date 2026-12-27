package brolga.internal.net;

import java.net.CookieStore;
import java.net.HttpCookie;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The store in memory. A cookie is found by its domain, or by the URI it was added with. Probes
 * `HcCookie2` to `HcCookie4` settle what the API page of {@code CookieStore} leaves open.
 *
 * <p>Cookies are kept under a copy of themselves as it was when added, which is equal to what
 * another cookie of the same name, domain and path is equal to.
 */
public final class CookieJar implements CookieStore {
    /** One of equal cookies, the last added last. */
    private final LinkedHashMap<HttpCookie, HttpCookie> all = new LinkedHashMap<>();
    /** What each URI's scheme and host was given; a URI without cookies has no entry. */
    private final LinkedHashMap<URI, LinkedHashMap<HttpCookie, HttpCookie>> added =
            new LinkedHashMap<>();
    /** The URIs that hold each cookie in {@link #added}. */
    private final HashMap<HttpCookie, Set<URI>> holders = new HashMap<>();
    /** Additions since what had expired was last dropped. */
    private int unswept;

    @Override
    public synchronized void add(URI uri, HttpCookie cookie) {
        Objects.requireNonNull(cookie, "cookie is null");
        // Sweeping as often as this keeps the expired under half, at a constant cost each.
        if (++unswept > all.size() / 2 + 8) {
            expire();
        }
        HttpCookie key = (HttpCookie) cookie.clone();
        all.remove(key);
        if (cookie.getMaxAge() == 0) {
            forget(key);
            return;
        }
        // A cookie with a domain replaces the equal one wherever that was added. Without a
        // domain it belongs to its URI, and another URI's stays with that one (fixture
        // {@code HttpClientCookies}).
        if (cookie.getDomain() != null) {
            forgetOthers(key, cookie);
        }
        all.put(key, cookie);
        if (uri != null) {
            URI at = key(uri);
            LinkedHashMap<HttpCookie, HttpCookie> own =
                    added.computeIfAbsent(at, ignored -> new LinkedHashMap<>());
            own.remove(key);
            own.put(key, cookie);
            holders.computeIfAbsent(key, ignored -> new HashSet<>()).add(at);
        }
    }

    @Override
    public synchronized List<HttpCookie> get(URI uri) {
        Objects.requireNonNull(uri, "uri is null");
        expire();
        boolean secure = "https".equalsIgnoreCase(uri.getScheme());
        String host = uri.getHost();
        List<HttpCookie> found = new ArrayList<>();
        HashSet<HttpCookie> taken = new HashSet<>();
        if (host != null) {
            for (Map.Entry<HttpCookie, HttpCookie> entry : all.entrySet()) {
                HttpCookie cookie = entry.getValue();
                if ((secure || !cookie.getSecure()) && covers(cookie, host)) {
                    found.add(cookie);
                    taken.add(entry.getKey());
                }
            }
        }
        Map<HttpCookie, HttpCookie> own = added.get(key(uri));
        if (own != null) {
            for (Map.Entry<HttpCookie, HttpCookie> entry : own.entrySet()) {
                HttpCookie cookie = entry.getValue();
                if ((secure || !cookie.getSecure()) && !taken.contains(entry.getKey())) {
                    found.add(cookie);
                }
            }
        }
        return List.copyOf(found);
    }

    @Override
    public synchronized List<HttpCookie> getCookies() {
        expire();
        return List.copyOf(all.values());
    }

    @Override
    public synchronized List<URI> getURIs() {
        expire();
        return List.copyOf(added.keySet());
    }

    @Override
    public synchronized boolean remove(URI uri, HttpCookie cookie) {
        Objects.requireNonNull(cookie, "cookie is null");
        boolean removed = all.remove(cookie) != null;
        removed |= forget(cookie);
        if (removed) {
            return true;
        }
        // The program may have changed the cookie's domain or path since it added it.
        HttpCookie key = keyOfEqual(cookie);
        if (key == null) {
            return false;
        }
        all.remove(key);
        forget(key);
        return true;
    }

    private HttpCookie keyOfEqual(HttpCookie cookie) {
        for (Map.Entry<HttpCookie, HttpCookie> entry : all.entrySet()) {
            if (entry.getValue().equals(cookie)) {
                return entry.getKey();
            }
        }
        for (LinkedHashMap<HttpCookie, HttpCookie> own : added.values()) {
            for (Map.Entry<HttpCookie, HttpCookie> entry : own.entrySet()) {
                if (entry.getValue().equals(cookie)) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    @Override
    public synchronized boolean removeAll() {
        if (all.isEmpty() && added.isEmpty()) {
            return false;
        }
        all.clear();
        added.clear();
        holders.clear();
        return true;
    }

    /** Drops {@code key} from every URI that holds it. */
    private boolean forget(HttpCookie key) {
        Set<URI> at = holders.remove(key);
        if (at == null) {
            return false;
        }
        for (URI uri : at) {
            drop(uri, key);
        }
        return true;
    }

    /** As {@link #forget}, but a URI that holds {@code cookie} itself keeps it. */
    private void forgetOthers(HttpCookie key, HttpCookie cookie) {
        Set<URI> at = holders.get(key);
        if (at == null) {
            return;
        }
        for (Iterator<URI> uris = at.iterator(); uris.hasNext();) {
            URI uri = uris.next();
            if (added.get(uri).get(key) != cookie) {
                drop(uri, key);
                uris.remove();
            }
        }
    }

    private void drop(URI uri, HttpCookie key) {
        LinkedHashMap<HttpCookie, HttpCookie> own = added.get(uri);
        own.remove(key);
        if (own.isEmpty()) {
            added.remove(uri);
        }
    }

    private void expire() {
        unswept = 0;
        all.values().removeIf(HttpCookie::hasExpired);
        for (Iterator<Map.Entry<URI, LinkedHashMap<HttpCookie, HttpCookie>>> uris =
                added.entrySet().iterator(); uris.hasNext();) {
            Map.Entry<URI, LinkedHashMap<HttpCookie, HttpCookie>> uri = uris.next();
            for (Iterator<Map.Entry<HttpCookie, HttpCookie>> own =
                    uri.getValue().entrySet().iterator(); own.hasNext();) {
                Map.Entry<HttpCookie, HttpCookie> entry = own.next();
                if (entry.getValue().hasExpired()) {
                    Set<URI> at = holders.get(entry.getKey());
                    at.remove(uri.getKey());
                    if (at.isEmpty()) {
                        holders.remove(entry.getKey());
                    }
                    own.remove();
                }
            }
            if (uri.getValue().isEmpty()) {
                uris.remove();
            }
        }
    }

    /** Scheme and host stand for a URI that has a host: `http` whatever its own scheme. */
    private static URI key(URI uri) {
        String host = uri.getHost();
        return host == null ? uri : URI.create("http://" + host);
    }

    /** Whether the cookie's domain takes in the host. */
    private static boolean covers(HttpCookie cookie, String host) {
        String domain = cookie.getDomain();
        if (domain == null) {
            return false;
        }
        if (isAddress(host)) {
            return domain.equalsIgnoreCase(host);
        }
        if (cookie.getVersion() == 1) {
            return HttpCookie.domainMatches(domain, host);
        }
        // Version 0, by fixture {@code HttpClientCookies}: whole labels at any depth, and .local
        // also takes in every name without a dot.
        boolean local = domain.equalsIgnoreCase(".local");
        int dot = domain.indexOf('.', 1);
        if (!local && (dot < 0 || dot == domain.length() - 1)) {
            return false;
        }
        if (local && host.indexOf('.') < 0) {
            return true;
        }
        String suffix = domain.startsWith(".") ? domain : "." + domain;
        String dotted = "." + host;
        return dotted.regionMatches(true, dotted.length() - suffix.length(), suffix, 0,
                suffix.length());
    }

    private static boolean isAddress(String host) {
        if (host.startsWith("[")) {
            return true;
        }
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (c != '.' && (c < '0' || c > '9')) {
                return false;
            }
        }
        return true;
    }
}
