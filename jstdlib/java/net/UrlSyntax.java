package java.net;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The scheme, the server authority, IPv6 literals and dot segments of a {@link URL}. The rules are those of
 * RFC 2396 and RFC 2373 where the JVM keeps them, and else what fixtures {@code UrlParsing} and
 * {@code UrlOperations} hold.
 */
final class UrlSyntax {
    private UrlSyntax() {
    }

    /** The parts of an authority. */
    static final class Server {
        String userInfo;
        String host = "";
        int port = -1;
    }

    /**
     * Splits an authority. One with two {@code @} is left whole, as a registry's name.
     *
     * <p>With several faults the first of these is reported (fixture UrlParsing and probe
     * UrlWriting): the form of a bracketed host, its address, what follows the bracket, the
     * port's number, the port's range, the host's chars, the user information's chars.
     *
     * @throws IllegalArgumentException when the host, the port or the user information is refused
     */
    static Server server(String authority) {
        Server server = new Server();
        int at = authority.indexOf('@');
        if (at != authority.lastIndexOf('@')) {
            refuse(authority, "\\", "authority");
            return server;
        }
        // RFC 2396, 3.2.2: [userinfo "@"] host [":" port].
        String hostport = authority.substring(at + 1);
        // RFC 2732: a host in brackets is an IPv6 address, whose colons don't start the port.
        boolean literal = hostport.startsWith("[");
        int end;
        if (literal) {
            end = hostport.indexOf(']') + 1;
            // It must close, with two chars or more inside: "[z]" has the wrong form, "[zz]" is a
            // wrong address (fixture UrlParsing).
            if (end < 4) {
                throw quoting("Invalid authority field", authority);
            }
        } else {
            int colon = hostport.indexOf(':');
            end = colon < 0 ? hostport.length() : colon;
        }
        String host = hostport.substring(0, end);
        String address = literal ? host.substring(1, end - 1) : null;
        if (literal && !isIpv6(address)) {
            throw quoting("Invalid host", host);
        }
        if (end < hostport.length() && hostport.charAt(end) != ':') {
            throw quoting("Invalid authority field", authority);
        }
        // An empty port is no port (RFC 2396 lets it be; fixture UrlParsing, "http://h:").
        if (end + 1 < hostport.length()) {
            // The range form of parseInt, for the message the JVM has (probe UrlConstruction).
            server.port = Integer.parseInt(hostport, end + 1, hostport.length(), 10);
            if (server.port < -1) {
                throw new IllegalArgumentException("Invalid port number :" + server.port);
            }
        }
        String refused = literal ? refusedInZone(address) : refusedInHost(host);
        if (refused != null) {
            throw new IllegalArgumentException(refused);
        }
        server.host = host;
        if (at >= 0) {
            server.userInfo = authority.substring(0, at);
            refuse(server.userInfo, "[\\]", "user-info");
        }
        return server;
    }

    /** Refuses the first control char or char of {@code marks}. */
    private static void refuse(String text, String marks, String where) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < ' ' || c == 0x7F || marks.indexOf(c) >= 0) {
                throw new IllegalArgumentException(
                        "Illegal character found in " + where + ": " + describe(c));
            }
        }
    }

    /** Where a text goes on after one "url:" at {@code start}, in any case of letters. */
    static int afterPrefix(String spec, int start) {
        return spec.regionMatches(true, start, "url:", 0, 4) ? start + 4 : start;
    }

    /**
     * The scheme at {@code start}, as written, or null when no ':' before {@code limit} ends a
     * name there. A name is a letter and then letters, digits, '+', '-' and '.' (RFC 2396, 3.1),
     * where the JVM counts any letter or digit of one char, after folding to lower case: it
     * refuses U+0130, whose lower case has a combining mark (fixture UrlParsing, probe
     * UrlWriting).
     */
    static String scheme(String spec, int start, int limit) {
        int colon = spec.indexOf(':', start);
        if (colon <= start || colon >= limit) {
            return null;
        }
        String written = spec.substring(start, colon);
        String name = written.toLowerCase(Locale.ROOT);
        if (!Character.isLetter(name.charAt(0))) {
            return null;
        }
        for (int i = 1; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '+' && c != '-' && c != '.') {
                return null;
            }
        }
        return written;
    }

    /**
     * Puts a relative path in place of the last name of {@code base}. A base with no path gives
     * nothing to resolve against, and the dot segments stay (fixture UrlParsing, "http://h").
     * Before an authority the result has a root.
     */
    static String resolve(String base, String relative, boolean authority) {
        String root = authority ? "/" : "";
        if (base == null || base.isEmpty()) {
            return root + relative;
        }
        int slash = base.lastIndexOf('/');
        String directory = slash < 0 ? root : base.substring(0, slash + 1);
        return withoutDots(directory + relative, false);
    }

    /**
     * Resolves the {@code .} and {@code ..} segments of a path, or of the {@code entry} of a
     * {@code jar:} URL, which starts with a slash. The segments are what the slashes separate;
     * the first is empty in a path with a root. Probe UrlWriting tries all short paths.
     *
     * <ul>
     * <li>A {@code ..} removes itself and the segment before it, but never the first segment. In a
     * path, one that directly follows the root stays, and is not removed by the next.
     * <li>In an entry, a {@code ..} with only the root before it is dropped.
     * <li>A {@code .} is dropped: in a path before any {@code ..} is applied, in an entry after
     * all but the last segment's, so there {@code a/./..} keeps {@code a}.
     * <li>A last {@code ..} looks for the first segment, after the first, that begins with two
     * dots: itself, or one that stayed, or a name such as {@code ...}. The segment before that
     * one goes, with all that follows, and its slash stays ({@code a/b/.../..} gives
     * {@code a/}). Where only the first segment is before it, a path stays as it is and an
     * entry keeps the first segment alone, without a slash.
     * <li>A path without a root drops a first {@code .} only when something follows it.
     * </ul>
     */
    static String withoutDots(String path, boolean entry) {
        List<String> kept = new ArrayList<>();
        int from = 0;
        for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', from)) {
            String segment = path.substring(from, slash);
            from = slash + 1;
            if (!entry && !kept.isEmpty() && segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                boolean atRoot = kept.size() == 2 && kept.get(0).isEmpty()
                        && kept.get(1).equals("..");
                if (kept.size() > 1 && !atRoot) {
                    kept.remove(kept.size() - 1);
                    continue;
                }
                if (entry) {
                    continue;
                }
            }
            kept.add(segment);
        }
        if (entry) {
            kept.removeIf(segment -> segment.equals("."));
        }
        String last = path.substring(from);
        kept.add(last);
        if (last.equals("..") && kept.size() > 1) {
            int dots = 1;
            while (!kept.get(dots).startsWith("..")) {
                dots++;
            }
            if (dots > 1) {
                kept.subList(dots - 1, kept.size()).clear();
                kept.add("");
            } else if (entry) {
                kept.subList(1, kept.size()).clear();
            }
        }
        if (kept.size() > 1 && kept.get(0).equals(".")
                && !(kept.size() == 2 && kept.get(1).isEmpty())) {
            kept.remove(0);
        }
        if (kept.size() > 1 && kept.get(kept.size() - 1).equals(".")) {
            kept.set(kept.size() - 1, "");
        }
        return String.join("/", kept);
    }

    /**
     * A refusal that quotes a part of the authority. The JVM's message has one space for each run
     * of them and none at its end, so a text that begins with spaces follows the colon directly
     * (fixture UrlParsing).
     */
    private static IllegalArgumentException quoting(String what, String text) {
        String message = what + ": " + text;
        StringBuilder out = new StringBuilder(message.length());
        for (int i = 0; i < message.length(); i++) {
            char c = message.charAt(i);
            if (c != ' ' || i + 1 < message.length() && message.charAt(i + 1) != ' ') {
                out.append(c);
            }
        }
        return new IllegalArgumentException(out.toString());
    }

    /**
     * A host as a constructor takes it apart from its URL: an IPv6 address gets its brackets.
     */
    static String host(String host) throws MalformedURLException {
        boolean bracketed = host.startsWith("[") && host.endsWith("]");
        if (bracketed || host.indexOf(':') >= 0 && !host.startsWith("[")) {
            String address = bracketed ? host.substring(1, host.length() - 1) : host;
            if (!isIpv6(address)) {
                throw new MalformedURLException("Unrecognized IPv6 address format");
            }
            String refused = refusedInZone(address);
            if (refused != null) {
                throw new MalformedURLException(refused);
            }
            return bracketed ? host : "[" + host + "]";
        }
        String refused = refusedInHost(host);
        if (refused != null) {
            throw new MalformedURLException(refused);
        }
        return host;
    }

    /** The message for the first char the zone of an address must not hold, or null. */
    private static String refusedInZone(String address) {
        for (int i = address.indexOf('%') + 1; i > 0 && i < address.length(); i++) {
            char c = address.charAt(i);
            if (c < ' ' || c == 0x7F || "/?#[\\]".indexOf(c) >= 0) {
                return "Illegal character found in IPv6 scoped address: " + describe(c);
            }
        }
        return null;
    }

    /** The message for the first char a host name must not hold, or null. */
    private static String refusedInHost(String host) {
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (c <= ' ' || c == 0x7F || "\"<>[\\]^`{|}/?#@".indexOf(c) >= 0) {
                return "Illegal character found in host: " + describe(c);
            }
        }
        return null;
    }

    private static String describe(char c) {
        if (c == '\n') {
            return "LF";
        }
        if (c == '\r') {
            return "CR";
        }
        return c < ' ' || c == 0x7F ? "control char (code=" + (int) c + ")" : "'" + c + "'";
    }

    /** Whether {@code s} is an IPv6 address in the text form of RFC 2373, with an optional zone. */
    private static boolean isIpv6(String s) {
        int percent = s.indexOf('%');
        if (percent >= 0) {
            if (percent == s.length() - 1) {
                return false;
            }
            s = s.substring(0, percent);
        }
        if (s.indexOf('.') >= 0) {
            int colon = s.lastIndexOf(':');
            if (colon < 0 || !isIpv4(s.substring(colon + 1))) {
                return false;
            }
            // The dotted form stands for two groups.
            s = s.substring(0, colon + 1) + "0:0";
        }
        int gap = s.indexOf("::");
        if (gap < 0) {
            return groups(s) == 8;
        }
        int before = groups(s.substring(0, gap));
        int after = groups(s.substring(gap + 2));
        return before >= 0 && after >= 0 && before + after <= 7;
    }

    /** The number of hexadecimal groups between single colons, or -1 when one is not a group. */
    private static int groups(String s) {
        if (s.isEmpty()) {
            return 0;
        }
        int count = 1;
        int value = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ':') {
                if (value < 0) {
                    return -1;
                }
                count++;
                value = -1;
                continue;
            }
            int digit = c < 128 ? Character.digit(c, 16) : -1;
            if (digit < 0) {
                return -1;
            }
            value = (value < 0 ? 0 : value * 16) + digit;
            if (value > 0xFFFF) {
                return -1;
            }
        }
        return value < 0 ? -1 : count;
    }

    private static boolean isIpv4(String s) {
        int numbers = 1;
        int value = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.') {
                if (value < 0) {
                    return false;
                }
                numbers++;
                value = -1;
            } else if (c >= '0' && c <= '9') {
                value = (value < 0 ? 0 : value * 10) + c - '0';
                if (value > 255) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return value >= 0 && numbers == 4;
    }
}
