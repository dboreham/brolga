package java.net;

/**
 * The parts of a URI, read from its text by the grammar of RFC 2396 as RFC 2732 and the
 * {@link URI} class documentation amend it.
 *
 * <p>The text is cut at the delimiters first ({@code #}, the scheme's {@code :}, {@code //},
 * {@code /} and {@code ?}), and each part is then checked from left to right, so an error is the
 * first one in the text. The reasons and indexes are the ones the JVM reports; the fixture
 * {@code UriParsing} compares them.
 */
final class UriSyntax {
    final String text;
    String scheme;
    /** The raw scheme-specific part. */
    String ssp;
    /** The raw authority, as written. */
    String authority;
    String userInfo;
    /** The host, or null when there is no authority or it is registry-based. */
    String host;
    int port = -1;
    /** The raw path, or null for an opaque URI. */
    String path;
    String query;
    String fragment;

    /** Why the authority is not server-based, once it was found not to be. */
    private String fault;
    private int faultIndex;
    private boolean serverRequired;

    UriSyntax(String text) {
        this.text = text;
    }

    static UriSyntax parse(String text) throws URISyntaxException {
        UriSyntax uri = new UriSyntax(text);
        uri.split();
        return uri;
    }

    /**
     * As {@link #parse}, requiring that an authority is server-based. An authority that is not is
     * then the error reported, whatever follows it (fixture {@code UriParsing}).
     */
    static UriSyntax parseServer(String text) throws URISyntaxException {
        UriSyntax uri = new UriSyntax(text);
        uri.serverRequired = true;
        uri.split();
        return uri;
    }

    /**
     * The exception for {@code input}. The input the JVM reports has each run of spaces as one and
     * none at either end, while the index still counts them (fixture {@code UriParsing}).
     */
    private static URISyntaxException error(String input, String reason, int index) {
        StringBuilder reported = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c != ' '
                    || reported.length() > 0 && reported.charAt(reported.length() - 1) != ' ') {
                reported.append(c);
            }
        }
        if (reported.length() > 0 && reported.charAt(reported.length() - 1) == ' ') {
            reported.setLength(reported.length() - 1);
        }
        return new URISyntaxException(reported.toString(), reason, index);
    }

    private URISyntaxException error(String reason, int index) {
        return error(text, reason, index);
    }

    private void split() throws URISyntaxException {
        int length = text.length();
        int hash = text.indexOf('#');
        int end = hash < 0 ? length : hash;
        int start = 0;
        int colon = schemeEnd(end);
        if (colon >= 0) {
            checkScheme(colon);
            scheme = text.substring(0, colon);
            start = colon + 1;
            if (start == end) {
                throw error("Expected scheme-specific part", start);
            }
        }
        ssp = text.substring(start, end);
        if (scheme != null && text.charAt(start) != '/') {
            check(start, end, UriChars.URIC, "opaque part");
        } else {
            hierarchical(start, end);
        }
        if (hash >= 0) {
            check(hash + 1, length, UriChars.URIC, "fragment");
            fragment = text.substring(hash + 1);
        }
    }

    /** The index of the {@code :} that ends a scheme, or -1: none follows a {@code /} or {@code ?}. */
    private int schemeEnd(int end) {
        for (int i = 0; i < end; i++) {
            char c = text.charAt(i);
            if (c == ':') {
                return i;
            }
            if (c == '/' || c == '?') {
                break;
            }
        }
        return -1;
    }

    private void checkScheme(int end) throws URISyntaxException {
        if (end == 0) {
            throw error("Expected scheme name", 0);
        }
        for (int i = 0; i < end; i++) {
            char c = text.charAt(i);
            if (!UriChars.isAlpha(c)
                    && (i == 0 || !UriChars.isDigit(c) && c != '+' && c != '-' && c != '.')) {
                throw error("Illegal character in scheme name", i);
            }
        }
    }

    private void hierarchical(int start, int end) throws URISyntaxException {
        int question = text.indexOf('?', start);
        int pathEnd = question < 0 || question > end ? end : question;
        int pathStart = start;
        if (start + 1 < end && text.charAt(start) == '/' && text.charAt(start + 1) == '/') {
            int from = start + 2;
            int to = from;
            while (to < pathEnd && text.charAt(to) != '/') {
                to++;
            }
            if (to > from) {
                authority(from, to);
            } else if (from == text.length()) {
                // An empty authority needs a path, a query or a fragment after it.
                throw error("Expected authority", from);
            }
            pathStart = to;
        }
        check(pathStart, pathEnd, UriChars.PATH, "path");
        path = text.substring(pathStart, pathEnd);
        if (pathEnd < end) {
            check(pathEnd + 1, end, UriChars.URIC, "query");
            query = text.substring(pathEnd + 1, end);
        }
    }

    private void check(int from, int to, int category, String component)
            throws URISyntaxException {
        int i = from;
        while (i < to) {
            char c = text.charAt(i);
            if (c == '%') {
                i = escape(i, to);
            } else if (UriChars.allows(category, c)) {
                i++;
            } else {
                throw error("Illegal character in " + component, i);
            }
        }
    }

    /** The index after the escaped octet at {@code i}. */
    private int escape(int i, int to) throws URISyntaxException {
        if (i + 2 < to && UriChars.isHex(text.charAt(i + 1))
                && UriChars.isHex(text.charAt(i + 2))) {
            return i + 3;
        }
        throw error("Malformed escape pair", i);
    }

    private void authority(int from, int to) throws URISyntaxException {
        authority = text.substring(from, to);
        // The first char no registry name holds.
        int other = from;
        while (other < to) {
            char c = text.charAt(other);
            if (c == '%') {
                other = escape(other, to);
            } else if (UriChars.allows(UriChars.AUTHORITY, c)) {
                other++;
            } else {
                break;
            }
        }
        if (other == to) {
            // A registry name that also reads as a server is one.
            if (!server(from, to) && serverRequired) {
                throw error(text, fault, faultIndex);
            }
            return;
        }
        // Only a bracketed IPv6 address can hold more, so this is a server or an error. A % is
        // then taken as an address scope writes it, except after a leading ], which fixture
        // UriParsing settles.
        boolean escapes = text.charAt(from) == ']';
        int i = other;
        while (i < to) {
            char c = text.charAt(i);
            if (c == '%') {
                i = escapes ? escape(i, to) : i + 1;
            } else if (UriChars.allows(UriChars.BRACKETED_AUTHORITY, c)) {
                i++;
            } else {
                throw error("Illegal character in authority", other);
            }
        }
        if (!server(from, to)) {
            throw error(text, fault, faultIndex);
        }
    }

    private boolean fail(String reason, int index) {
        fault = reason;
        faultIndex = index;
        return false;
    }

    /**
     * Reads {@code [userinfo@]host[:port]}, setting the three parts when all of it is well formed
     * and recording the first fault otherwise.
     */
    private boolean server(int from, int to) {
        int hostStart = from;
        int at = text.indexOf('@', from);
        if (at >= 0 && at < to) {
            for (int i = from; i < at; i++) {
                char c = text.charAt(i);
                if (c == '[' || c == ']') {
                    return fail("Illegal character in user info", i);
                }
            }
            hostStart = at + 1;
        }
        int hostEnd;
        if (hostStart < to && text.charAt(hostStart) == '[') {
            int close = text.indexOf(']', hostStart + 1);
            if (close < 0 || close > to) {
                close = to;
            }
            if (close == to || close == hostStart + 1) {
                return fail("Expected closing bracket for IPv6 address", close);
            }
            int percent = text.indexOf('%', hostStart + 1);
            if (percent < 0 || percent > close) {
                percent = close;
            }
            if (!ipv6(hostStart + 1, percent) || percent < close && !scope(percent + 1, close)) {
                return false;
            }
            hostEnd = close + 1;
            if (hostEnd < to && text.charAt(hostEnd) != ':') {
                return fail("Expected port number", hostEnd);
            }
        } else {
            hostEnd = text.indexOf(':', hostStart);
            if (hostEnd < 0 || hostEnd > to) {
                hostEnd = to;
            }
            if (hostEnd == hostStart) {
                return fail("Expected hostname", hostStart);
            }
            if (ipv4Fault(hostStart, hostEnd) >= 0 && !hostname(hostStart, hostEnd)) {
                return false;
            }
        }
        long number = -1;
        if (hostEnd < to) {
            int first = hostEnd + 1;
            for (int i = first; i < to; i++) {
                if (!UriChars.isDigit(text.charAt(i))) {
                    return fail("Illegal character in port number", i);
                }
            }
            for (int i = first; i < to; i++) {
                number = (number < 0 ? 0 : number * 10) + (text.charAt(i) - '0');
                if (number > Integer.MAX_VALUE) {
                    return fail("Malformed port number", first);
                }
            }
        }
        if (hostStart > from) {
            userInfo = text.substring(from, hostStart - 1);
        }
        host = text.substring(hostStart, hostEnd);
        port = (int) number;
        return true;
    }

    /**
     * Domain labels of alphanumerics and inner hyphens, with an optional final period; of two or
     * more labels the last starts with a letter. The range is not empty.
     */
    private boolean hostname(int from, int to) {
        String reason = "Illegal character in hostname";
        int i = from;
        while (i < to) {
            int start = i;
            while (i < to
                    && (UriChars.isAlphanumeric(text.charAt(i)) || text.charAt(i) == '-')) {
                i++;
            }
            if (i == start || text.charAt(start) == '-') {
                return fail(reason, start);
            }
            // A final hyphen is reported before whatever follows it: probe HostnameFaults has
            // a-_ refused at the hyphen.
            if (text.charAt(i - 1) == '-') {
                return fail(reason, i - 1);
            }
            if (i < to) {
                if (text.charAt(i) != '.') {
                    return fail(reason, i);
                }
                i++;
            }
        }
        // The last label is judged only once every label is well formed: the probe has a.1_
        // refused at the _. A final period starts no label, so the search begins before it.
        int period = text.lastIndexOf('.', to - 2);
        if (period >= from && !UriChars.isAlpha(text.charAt(period + 1))) {
            return fail(reason, period + 1);
        }
        return true;
    }

    /**
     * -1 when the range is four decimal numbers up to 255 between periods, and otherwise where it
     * stops being that.
     */
    private int ipv4Fault(int from, int to) {
        int i = from;
        for (int number = 0; number < 4; number++) {
            if (number > 0) {
                if (i >= to || text.charAt(i) != '.') {
                    return i;
                }
                i++;
            }
            int start = i;
            int value = 0;
            while (i < to && UriChars.isDigit(text.charAt(i))) {
                value = Math.min(value * 10 + (text.charAt(i) - '0'), 256);
                i++;
            }
            if (i == start) {
                return i;
            }
            if (value > 255) {
                return start;
            }
        }
        return i == to ? -1 : i;
    }

    private boolean gap(int i, int to) {
        return i + 1 < to && text.charAt(i) == ':' && text.charAt(i + 1) == ':';
    }

    /**
     * An IPv6 address as RFC 2373 writes it: groups of up to four hex digits between colons, at
     * most one {@code ::} standing for missing zero groups, and optionally the last 32 bits in
     * dotted form. It describes sixteen bytes.
     */
    private boolean ipv6(int from, int to) {
        boolean compressed = gap(from, to);
        // What precedes the group at i: the start, a :: or a single colon.
        boolean afterGap = compressed;
        boolean afterColon = false;
        int i = compressed ? from + 2 : from;
        int bytes = 0;
        while (!(afterGap && i == to)) {
            int end = i;
            while (end < to && UriChars.isHex(text.charAt(end))) {
                end++;
            }
            boolean dotted = end < to && text.charAt(end) == '.';
            if (!afterGap && !afterColon && (end == i || dotted)) {
                return fail("Malformed IPv6 address", from);
            }
            if (afterColon) {
                if (compressed && i < to && text.charAt(i) == ':') {
                    return fail("Expected hex digits or IPv4 address", i);
                }
                if (end == i) {
                    return fail("Expected digits for an IPv6 address", i);
                }
            }
            if (dotted) {
                int run = i;
                while (run < to && (UriChars.isDigit(text.charAt(run)) || text.charAt(run) == '.')) {
                    run++;
                }
                if (run < to) {
                    return fail(compressed ? "Expected hex digits or IPv4 address"
                            : "Expected IPv4 address", i);
                }
                int bad = ipv4Fault(i, to);
                if (bad >= 0) {
                    return fail("Malformed IPv4 address", bad);
                }
                bytes += 4;
                break;
            }
            if (end == i) {
                return fail("Expected hex digits or IPv4 address", i);
            }
            if (end - i > 4) {
                return fail("IPv6 hexadecimal digit sequence too long", i);
            }
            bytes += 2;
            i = end;
            if (i == to) {
                break;
            }
            if (text.charAt(i) != ':') {
                return fail("Malformed IPv6 address", from);
            }
            afterGap = !compressed && gap(i, to);
            afterColon = !afterGap;
            compressed |= afterGap;
            i += afterGap ? 2 : 1;
        }
        if (bytes > 16) {
            return fail("IPv6 address too long", from);
        }
        if (!compressed && bytes < 16) {
            return fail("IPv6 address too short", from);
        }
        if (compressed && bytes == 16) {
            return fail("Malformed IPv6 address", from);
        }
        return true;
    }

    private boolean scope(int from, int to) {
        if (from == to) {
            return fail("scope id expected", -1);
        }
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (!UriChars.isAlphanumeric(c) && c != '_' && c != '.') {
                return fail("Illegal character in scope id", i);
            }
        }
        return true;
    }

    // The text the multi-argument constructors build from parts.

    private static StringBuilder start(String scheme) {
        StringBuilder out = new StringBuilder();
        if (scheme != null) {
            out.append(scheme).append(':');
        }
        return out;
    }

    private static void requireAbsolutePath(String scheme, String path, StringBuilder out)
            throws URISyntaxException {
        if (scheme != null && path != null && !path.isEmpty() && path.charAt(0) != '/') {
            throw error(out.toString(), "Relative path in absolute URI", -1);
        }
    }

    private static void appendFragment(StringBuilder out, String fragment) {
        if (fragment != null) {
            out.append('#');
            UriChars.quote(out, fragment, UriChars.URIC);
        }
    }

    /**
     * The length of the bracketed address at {@code from}, which a constructor copies as written,
     * or 0 when {@code from} opens none. The JVM asks for a {@code ]} and for a colon anywhere in
     * the part (fixture {@code UriOperations}).
     */
    private static int addressLength(String s, int from) {
        int close = s.startsWith("[", from) ? s.indexOf(']') : -1;
        return close < from || s.indexOf(':') < 0 ? 0 : close + 1;
    }

    static String fromSchemeSpecificPart(String scheme, String ssp, String fragment) {
        StringBuilder out = start(scheme);
        if (ssp != null) {
            if (ssp.startsWith("//[")) {
                // Without a bracketed address the JVM appends nothing of such a part
                // (fixture UriOperations).
                int address = addressLength(ssp, 2);
                if (address > 0) {
                    out.append(ssp, 0, address);
                    UriChars.quote(out, ssp.substring(address), UriChars.URIC);
                }
            } else {
                UriChars.quote(out, ssp, UriChars.URIC);
            }
        }
        appendFragment(out, fragment);
        return out.toString();
    }

    static String fromAuthority(String scheme, String authority, String path, String query,
            String fragment) throws URISyntaxException {
        StringBuilder out = start(scheme);
        if (authority != null) {
            out.append("//");
            int address = addressLength(authority, 0);
            out.append(authority, 0, address);
            UriChars.quote(out, authority.substring(address), UriChars.BRACKETED_AUTHORITY);
        }
        appendRest(out, path, query, fragment);
        requireAbsolutePath(scheme, path, out);
        return out.toString();
    }

    static String fromServer(String scheme, String userInfo, String host, int port, String path,
            String query, String fragment) throws URISyntaxException {
        StringBuilder out = start(scheme);
        // Without a host the JVM writes no //, user information or port, though the
        // documentation has any of the three bring the // (probe UriFromServer).
        if (host != null) {
            // Every port but -1 is written, so that parsing refuses one below it.
            String portSuffix = port == -1 ? "" : ":" + port;
            out.append("//")
                    .append(userPrefix(userInfo))
                    .append(enclosed(host))
                    .append(portSuffix);
        }
        appendRest(out, path, query, fragment);
        // Thrown before anything is parsed, so it is the error whatever else is wrong, and its
        // input is the whole text.
        requireAbsolutePath(scheme, path, out);
        return out.toString();
    }

    /** What stands before the host: the quoted user information and its {@code @}, or nothing. */
    private static CharSequence userPrefix(String userInfo) {
        if (userInfo == null) {
            return "";
        }
        StringBuilder prefix = new StringBuilder();
        UriChars.quote(prefix, userInfo, UriChars.USER_INFO);
        return prefix.append('@');
    }

    /**
     * {@code host} as the text holds it. Probe {@code tests/probes/UriFromServer} tries every
     * host of up to four chars from {@code a1:[].% /@}: the JVM adds brackets to exactly those
     * that have a colon and have a bracket at neither end, whether or not an address results.
     */
    private static String enclosed(String host) {
        boolean bare = host.indexOf(':') >= 0 && !host.startsWith("[") && !host.endsWith("]");
        return bare ? "[" + host + "]" : host;
    }

    private static void appendRest(StringBuilder out, String path, String query, String fragment) {
        if (path != null) {
            UriChars.quote(out, path, UriChars.PATH);
        }
        if (query != null) {
            out.append('?');
            UriChars.quote(out, query, UriChars.URIC);
        }
        appendFragment(out, fragment);
    }
}
