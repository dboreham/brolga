package java.net;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import brolga.internal.net.CookieText;

/**
 * A cookie of the Netscape draft (version 0) or of RFC 2965 (version 1). What the API page leaves
 * open is settled by the probes `HcCookie` to `HcCookie5`.
 */
public final class HttpCookie implements Cloneable {
    private final String name;
    private String value;
    private String comment;
    private String commentURL;
    private boolean discard;
    private String domain;
    private long maxAge = -1;
    private String path;
    private String portlist;
    private boolean secure;
    private boolean httpOnly;
    private int version = 1;
    private final long created = System.currentTimeMillis();

    public HttpCookie(String name, String value) {
        name = name.trim();
        if (name.isEmpty() || name.charAt(0) == '$') {
            throw new IllegalArgumentException("Illegal cookie name");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c <= ' ' || c >= 127 || c == ',' || c == ';') {
                throw new IllegalArgumentException("Illegal cookie name");
            }
        }
        this.name = name;
        this.value = value;
    }

    /** The millisecond the cookie was made, which a clone keeps. */
    long created() {
        return created;
    }

    public static List<HttpCookie> parse(String header) {
        return CookieText.parse(header);
    }

    public boolean hasExpired() {
        if (maxAge == 0) {
            return true;
        }
        return maxAge > 0 && (System.currentTimeMillis() - created) / 1000 > maxAge;
    }

    public void setComment(String purpose) {
        comment = purpose;
    }

    public String getComment() {
        return comment;
    }

    public void setCommentURL(String purpose) {
        commentURL = purpose;
    }

    public String getCommentURL() {
        return commentURL;
    }

    public void setDiscard(boolean discard) {
        this.discard = discard;
    }

    public boolean getDiscard() {
        return discard;
    }

    public void setPortlist(String ports) {
        portlist = ports;
    }

    public String getPortlist() {
        return portlist;
    }

    public void setDomain(String pattern) {
        domain = pattern == null ? null : pattern.toLowerCase(Locale.ROOT);
    }

    public String getDomain() {
        return domain;
    }

    public void setMaxAge(long expiry) {
        maxAge = expiry;
    }

    public long getMaxAge() {
        return maxAge;
    }

    public void setPath(String uri) {
        path = uri;
    }

    public String getPath() {
        return path;
    }

    public void setSecure(boolean flag) {
        secure = flag;
    }

    public boolean getSecure() {
        return secure;
    }

    public String getName() {
        return name;
    }

    public void setValue(String newValue) {
        value = newValue;
    }

    public String getValue() {
        return value;
    }

    public int getVersion() {
        return version;
    }

    public void setVersion(int v) {
        if (v != 0 && v != 1) {
            throw new IllegalArgumentException("cookie version should be 0 or 1");
        }
        version = v;
    }

    public boolean isHttpOnly() {
        return httpOnly;
    }

    public void setHttpOnly(boolean httpOnly) {
        this.httpOnly = httpOnly;
    }

    public static boolean domainMatches(String domain, String host) {
        if (domain == null || host == null) {
            return false;
        }
        // Also a string equal to the host needs a dot inside, or to be .local (fixture
        // {@code HttpClientCookies}).
        int dot = domain.indexOf('.', 1);
        if (!domain.equalsIgnoreCase(".local") && (dot < 0 || dot == domain.length() - 1)) {
            return false;
        }
        String effective = host.indexOf('.') < 0 ? host + ".local" : host;
        // The domain is the effective name, or starts with a dot and leaves one label in front of
        // it: no part of a label is taken in (fixture {@code HttpClientCookies}).
        int front = effective.length() - domain.length();
        if (front >= 0 && effective.regionMatches(true, front, domain, 0, domain.length())) {
            return front == 0
                    || domain.startsWith(".") && effective.lastIndexOf('.', front - 1) < 0;
        }
        // .a.b takes in a.b itself (fixture {@code HttpClientCookies}).
        return domain.equalsIgnoreCase("." + host);
    }

    @Override
    public String toString() {
        if (version == 0) {
            return name + "=" + value;
        }
        StringBuilder text = new StringBuilder(name).append("=\"").append(value).append('"');
        if (path != null) {
            text.append(";$Path=\"").append(path).append('"');
        }
        if (domain != null) {
            text.append(";$Domain=\"").append(domain).append('"');
        }
        if (portlist != null) {
            text.append(";$Port=\"").append(portlist).append('"');
        }
        return text.toString();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        return obj instanceof HttpCookie other && name.equalsIgnoreCase(other.name)
                && (domain == null ? other.domain == null : domain.equalsIgnoreCase(other.domain))
                && Objects.equals(path, other.path);
    }

    @Override
    public int hashCode() {
        return name.toLowerCase(Locale.ROOT).hashCode()
                + (domain == null ? 0 : domain.toLowerCase(Locale.ROOT).hashCode())
                + (path == null ? 0 : path.hashCode());
    }

    @Override
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
