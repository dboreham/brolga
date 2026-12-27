/*
 *  Copyright 2015 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TURI to java.net.URI,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.net;

import brolga.internal.Normalization;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;

/**
 * A URI reference as defined by RFC 2396 and amended by RFC 2732, with the deviations the JDK API
 * documentation lists for this class.
 *
 * <p>The components are kept raw, as written; a decoding getter decodes on each call. On a URI that
 * resolution, normalization or relativization made, the JVM's raw scheme-specific part depends on
 * what was asked first: after the string form it is the text as written, and before it the parts
 * decoded and quoted again, so that {@code %41} reads {@code A} (fixture {@code UriOperations}).
 */
public final class URI implements Comparable<URI>, Serializable {
    /** The string form. */
    private final String text;
    private final String scheme;
    /** Null on a URI that was put together, until it is asked for. */
    private String ssp;
    /** Whether the string form has been asked for. */
    private boolean textRead;
    private final String authority;
    private final String userInfo;
    private final String host;
    private final int port;
    /** Null for an opaque URI, and only then. */
    private final String path;
    private final String query;
    private final String fragment;
    private int hash;

    public URI(String str) throws URISyntaxException {
        this(UriSyntax.parse(str));
    }

    public URI(String scheme, String userInfo, String host, int port, String path, String query,
            String fragment) throws URISyntaxException {
        this(UriSyntax.parseServer(
                UriSyntax.fromServer(scheme, userInfo, host, port, path, query, fragment)));
    }

    public URI(String scheme, String authority, String path, String query, String fragment)
            throws URISyntaxException {
        this(UriSyntax.parse(UriSyntax.fromAuthority(scheme, authority, path, query, fragment)));
    }

    public URI(String scheme, String host, String path, String fragment)
            throws URISyntaxException {
        this(scheme, null, host, -1, path, null, fragment);
    }

    public URI(String scheme, String ssp, String fragment) throws URISyntaxException {
        this(UriSyntax.parse(UriSyntax.fromSchemeSpecificPart(scheme, ssp, fragment)));
    }

    private URI(UriSyntax parts) {
        text = parts.text;
        scheme = parts.scheme;
        ssp = parts.ssp;
        authority = parts.authority;
        userInfo = parts.userInfo;
        host = parts.host;
        port = parts.port;
        path = parts.path;
        query = parts.query;
        fragment = parts.fragment;
    }

    /**
     * The hierarchical URI that resolution or normalization puts together from raw components,
     * taking the authority of {@code server}, which may be null.
     */
    private URI(String scheme, URI server, String path, String query, String fragment) {
        this.scheme = scheme;
        authority = server == null ? null : server.authority;
        userInfo = server == null ? null : server.userInfo;
        host = server == null ? null : server.host;
        port = server == null ? -1 : server.port;
        this.path = path;
        this.query = query;
        this.fragment = fragment;
        StringBuilder out = new StringBuilder();
        if (scheme != null) {
            out.append(scheme).append(':');
        }
        if (host != null) {
            out.append("//");
            if (userInfo != null) {
                out.append(userInfo).append('@');
            }
            out.append(host);
            if (port != -1) {
                out.append(':').append(port);
            }
        } else if (authority != null) {
            out.append("//").append(authority);
        }
        out.append(path);
        if (query != null) {
            out.append('?').append(query);
        }
        if (fragment != null) {
            out.append('#').append(fragment);
        }
        text = out.toString();
    }

    public static URI create(String str) {
        try {
            return new URI(str);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    public URL toURL() throws MalformedURLException {
        return URL.of(this, null);
    }

    public URI parseServerAuthority() throws URISyntaxException {
        if (authority != null && host == null) {
            // Reading the text again finds why the authority is registry-based.
            UriSyntax.parseServer(toString());
        }
        return this;
    }

    public URI normalize() {
        if (path == null) {
            return this;
        }
        String normal = normalizePath(path);
        return normal.equals(path) ? this : new URI(scheme, this, normal, query, fragment);
    }

    /** Resolution by RFC 2396 section 5.2, as the documentation of this method describes it. */
    public URI resolve(URI uri) {
        if (uri.isAbsolute() || isOpaque()) {
            return uri;
        }
        if (uri.authority != null) {
            return new URI(scheme, uri, uri.path, uri.query, uri.fragment);
        }
        if (uri.path.isEmpty() && uri.query == null && uri.fragment != null) {
            // The JVM returns this URI when the fragments are the same (fixture UriOperations).
            return uri.fragment.equals(fragment)
                    ? this : new URI(scheme, this, path, query, uri.fragment);
        }
        String resolved = uri.path;
        if (!resolved.startsWith("/")) {
            if (path.isEmpty() && !resolved.isEmpty() && scheme != null) {
                resolved = "/" + resolved;
            } else {
                resolved = path.substring(0, path.lastIndexOf('/') + 1) + resolved;
            }
            resolved = normalizePath(resolved);
        }
        return new URI(scheme, this, resolved, uri.query, uri.fragment);
    }

    public URI resolve(String str) {
        return resolve(create(str));
    }

    public URI relativize(URI uri) {
        if (isOpaque() || uri.isOpaque() || !equalIgnoringCase(scheme, uri.scheme)
                || compareRaw(authority, uri.authority) != 0) {
            return uri;
        }
        String base = normalizePath(path);
        String target = normalizePath(uri.path);
        String rest = "";
        if (!base.equals(target)) {
            if (!base.endsWith("/")) {
                base += "/";
            }
            if (!target.startsWith(base)) {
                return uri;
            }
            rest = target.substring(base.length());
        }
        return new URI(null, (URI) null, rest, uri.query, uri.fragment);
    }

    /**
     * {@code path} without its empty and {@code .} segments, and without each {@code ..} segment
     * together with the segment before it that it removes.
     */
    private static String normalizePath(String path) {
        int length = path.length();
        StringBuilder out = new StringBuilder(length);
        // Where each segment kept so far starts.
        int[] starts = new int[length / 2 + 1];
        int count = 0;
        int i = 0;
        if (path.startsWith("/")) {
            out.append('/');
            i = 1;
        }
        boolean relative = i == 0;
        while (i < length) {
            int end = path.indexOf('/', i);
            if (end < 0) {
                end = length;
            }
            int size = end - i;
            if (size == 2 && path.startsWith("..", i) && count > 0
                    && !isDotDot(out, starts[count - 1])) {
                out.setLength(starts[--count]);
            } else if (size > 1 || size == 1 && path.charAt(i) != '.') {
                starts[count++] = out.length();
                out.append(path, i, Math.min(end + 1, length));
            }
            i = end + 1;
        }
        // A colon in a relative path's first segment would read as the end of a scheme.
        if (relative) {
            int colon = out.indexOf(":");
            int slash = out.indexOf("/");
            if (colon >= 0 && (slash < 0 || colon < slash)) {
                out.insert(0, "./");
            }
        }
        return out.toString();
    }

    private static boolean isDotDot(StringBuilder path, int start) {
        int length = path.length();
        return start + 1 < length && path.charAt(start) == '.' && path.charAt(start + 1) == '.'
                && (start + 2 == length || path.charAt(start + 2) == '/');
    }

    public String getScheme() {
        return scheme;
    }

    public boolean isAbsolute() {
        return scheme != null;
    }

    public boolean isOpaque() {
        return path == null;
    }

    public String getRawSchemeSpecificPart() {
        if (ssp == null) {
            ssp = textRead ? writtenSchemeSpecificPart() : requotedSchemeSpecificPart();
        }
        return ssp;
    }

    private String writtenSchemeSpecificPart() {
        int start = scheme == null ? 0 : scheme.length() + 1;
        int end = fragment == null ? text.length() : text.length() - fragment.length() - 1;
        return text.substring(start, end);
    }

    private String requotedSchemeSpecificPart() {
        try {
            return host != null
                    ? UriSyntax.fromServer(null, getUserInfo(), host, port, getPath(), getQuery(),
                            null)
                    : UriSyntax.fromAuthority(null, getAuthority(), getPath(), getQuery(), null);
        } catch (URISyntaxException e) {
            // Only a relative path under a scheme is refused, and there is no scheme here.
            throw new AssertionError(e);
        }
    }

    public String getSchemeSpecificPart() {
        return UriChars.decode(getRawSchemeSpecificPart(), true);
    }

    public String getRawAuthority() {
        return authority;
    }

    public String getAuthority() {
        return UriChars.decode(authority, true);
    }

    public String getRawUserInfo() {
        return userInfo;
    }

    public String getUserInfo() {
        return UriChars.decode(userInfo, false);
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public String getRawPath() {
        return path;
    }

    public String getPath() {
        return UriChars.decode(path, false);
    }

    public String getRawQuery() {
        return query;
    }

    public String getQuery() {
        return UriChars.decode(query, false);
    }

    public String getRawFragment() {
        return fragment;
    }

    public String getFragment() {
        return UriChars.decode(fragment, false);
    }

    @Override
    public boolean equals(Object ob) {
        if (this == ob) {
            return true;
        }
        if (!(ob instanceof URI that) || isOpaque() != that.isOpaque()
                || !equalIgnoringCase(scheme, that.scheme)
                || compareRaw(fragment, that.fragment) != 0) {
            return false;
        }
        if (isOpaque()) {
            return compareRaw(ssp, that.ssp) == 0;
        }
        if (compareRaw(path, that.path) != 0 || compareRaw(query, that.query) != 0) {
            return false;
        }
        if (host != null && that.host != null) {
            return compareRaw(userInfo, that.userInfo) == 0 && host.equalsIgnoreCase(that.host)
                    && port == that.port;
        }
        return host == null && that.host == null && compareRaw(authority, that.authority) == 0;
    }

    /**
     * Equal URIs have equal hash codes, and the value is the JVM's, which fixture
     * {@code UriOperations} compares.
     */
    @Override
    public int hashCode() {
        if (hash == 0) {
            int h = hashIgnoringCase(0, scheme);
            h = mix(h, fragment);
            if (isOpaque()) {
                h = mix(h, ssp);
            } else {
                h = mix(mix(h, path), query);
                if (host != null) {
                    h = hashIgnoringCase(mix(h, userInfo), host) + 1949 * port;
                } else {
                    h = mix(h, authority);
                }
            }
            hash = h;
        }
        return hash;
    }

    private static int hashIgnoringCase(int h, String s) {
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                h = 31 * h + Character.toLowerCase(s.charAt(i));
            }
        }
        return h;
    }

    /** Adds a raw component, whose escapes hash as if their digits were in upper case. */
    private static int mix(int h, String raw) {
        if (raw == null) {
            return h;
        }
        if (raw.indexOf('%') >= 0) {
            char[] chars = raw.toCharArray();
            for (int i = 0; i < chars.length; i++) {
                if (inEscape(raw, i)) {
                    chars[i] = Character.toUpperCase(chars[i]);
                }
            }
            raw = new String(chars);
        }
        return 127 * h + raw.hashCode();
    }

    /** Whether the char at {@code i} is one of the two that follow a {@code %}. */
    private static boolean inEscape(String s, int i) {
        return i >= 1 && s.charAt(i - 1) == '%' || i >= 2 && s.charAt(i - 2) == '%';
    }

    private static boolean equalIgnoringCase(String a, String b) {
        return a == null ? b == null : a.equalsIgnoreCase(b);
    }

    /**
     * Compares raw components as strings, except that escapes differing only in the case of their
     * digits are equal. An undefined component comes before a defined one.
     */
    private static int compareRaw(String a, String b) {
        if (a == null || b == null) {
            return a == b ? 0 : a == null ? -1 : 1;
        }
        int length = Math.min(a.length(), b.length());
        for (int i = 0; i < length; i++) {
            char x = a.charAt(i);
            char y = b.charAt(i);
            if (x != y) {
                if (inEscape(a, i)) {
                    x = Character.toLowerCase(x);
                    y = Character.toLowerCase(y);
                }
                if (x != y) {
                    return x - y;
                }
            }
        }
        return a.length() - b.length();
    }

    /** The ordering this method's documentation gives, component by component. */
    @Override
    public int compareTo(URI that) {
        int order = compareIgnoringCase(scheme, that.scheme);
        if (order != 0) {
            return order;
        }
        if (isOpaque() != that.isOpaque()) {
            return isOpaque() ? 1 : -1;
        }
        if (isOpaque()) {
            order = compareRaw(ssp, that.ssp);
            return order != 0 ? order : compareRaw(fragment, that.fragment);
        }
        if (host != null && that.host != null) {
            order = compareRaw(userInfo, that.userInfo);
            if (order == 0) {
                order = host.compareToIgnoreCase(that.host);
            }
            if (order == 0) {
                order = port - that.port;
            }
        } else {
            order = compareRaw(authority, that.authority);
        }
        if (order == 0) {
            order = compareRaw(path, that.path);
        }
        if (order == 0) {
            order = compareRaw(query, that.query);
        }
        return order != 0 ? order : compareRaw(fragment, that.fragment);
    }

    private static int compareIgnoringCase(String a, String b) {
        if (a == null || b == null) {
            return a == b ? 0 : a == null ? -1 : 1;
        }
        return a.compareToIgnoreCase(b);
    }

    @Override
    public String toString() {
        textRead = true;
        return text;
    }

    /**
     * The string form with every char outside US-ASCII escaped as its UTF-8 bytes. The JVM first
     * puts the text in Normalization Form C, and fails on an unpaired surrogate with a
     * {@link NullPointerException} (fixture {@code UriOperations}).
     */
    public String toASCIIString() {
        int length = text.length();
        int ascii = 0;
        while (ascii < length && text.charAt(ascii) < 128) {
            ascii++;
        }
        if (ascii == length) {
            return toString();
        }
        textRead = true;
        for (int i = ascii; i < length; i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < length
                    && Character.isLowSurrogate(text.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                throw new NullPointerException();
            }
        }
        StringBuilder out = new StringBuilder(length);
        for (byte b : Normalization.nfc(text).getBytes(StandardCharsets.UTF_8)) {
            if (b >= 0) {
                out.append((char) b);
            } else {
                UriChars.appendEscape(out, b & 0xFF);
            }
        }
        return out.toString();
    }
}
