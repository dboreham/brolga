package java.net;

/** Which cookies a {@link CookieManager} keeps. */
public interface CookiePolicy {
    CookiePolicy ACCEPT_ALL = (uri, cookie) -> true;

    CookiePolicy ACCEPT_NONE = (uri, cookie) -> false;

    /** Those whose domain the URI's host domain-matches. */
    CookiePolicy ACCEPT_ORIGINAL_SERVER = (uri, cookie) -> uri != null && cookie != null
            && HttpCookie.domainMatches(cookie.getDomain(), uri.getHost());

    boolean shouldAccept(URI uri, HttpCookie cookie);
}
