package java.net;

import java.util.List;

/** Where a {@link CookieManager} keeps cookies. */
public interface CookieStore {
    void add(URI uri, HttpCookie cookie);

    List<HttpCookie> get(URI uri);

    List<HttpCookie> getCookies();

    List<URI> getURIs();

    boolean remove(URI uri, HttpCookie cookie);

    boolean removeAll();
}
