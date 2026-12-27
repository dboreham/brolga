package brolga.internal.httpserver;

import java.io.EOFException;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.sun.net.httpserver.Headers;

/**
 * Reads one request head (RFC 9112) and refuses what two servers in a row could read
 * differently. A head past a limit ends the connection without an answer.
 */
final class HeadReader {
    /** What a head says of its request. */
    static final class Head {
        String method;
        URI uri;
        String protocol;
        boolean old;
        final Headers headers = new Headers();
        boolean chunked;
        long length;
    }

    private final Connection connection;
    private final Limits limits;
    private final long end;
    private byte[] line = new byte[0];
    private int length;
    private long counted;

    HeadReader(Connection connection, Limits limits, long end) {
        this.connection = connection;
        this.limits = limits;
        this.end = end;
    }

    /**
     * The next line without its end, which is a carriage return and a line feed and nothing else.
     * It is taken in the pieces that have arrived, each counted before it is kept.
     */
    private String nextLine(boolean first) throws IOException {
        length = 0;
        boolean unfit = false;
        byte[] received = connection.received;
        while (true) {
            if (!connection.await(end)) {
                throw new EOFException("connection closed inside a request head");
            }
            int from = connection.from;
            int to = connection.to;
            int stop = controlAt(received, from, to);
            // A control character is refused only once the line has ended properly.
            while (stop < to && received[stop] != '\r' && received[stop] != '\n') {
                unfit = true;
                stop = controlAt(received, stop + 1, to);
            }
            int count = stop - from;
            // How many more bytes this line may have.
            long room = Math.max(limits.headerBytes - counted - Limits.LINE_OVERHEAD - length, 0);
            int taken = (int) Math.min(count, room);
            if (taken > 0) {
                connection.hold(taken);
            }
            boolean ends = stop < to;
            if (ends && received[stop] == '\n' && count <= room) {
                throw invalid(first, "Invalid LF");
            }
            if (count > room || ends && count == room) {
                throw new IOException("request head too large");
            }
            connection.from = ends ? stop + 1 : to;
            if (!ends || length > 0) {
                keep(received, from, count);
                if (!ends) {
                    continue;
                }
            }
            // Before the line feed is read, which may overwrite what has arrived.
            String text = length == 0
                    ? new String(received, from, count, StandardCharsets.ISO_8859_1)
                    : new String(line, 0, length, StandardCharsets.ISO_8859_1);
            if (connection.readByte(end) != '\n') {
                throw invalid(first, "Invalid CR");
            }
            counted += text.length() + Limits.LINE_OVERHEAD;
            if (unfit) {
                throw invalid(first, "Invalid character");
            }
            return text;
        }
    }

    /** Adds a piece to a line that did not arrive in one. */
    private void keep(byte[] bytes, int from, int count) {
        if (count > line.length - length) {
            byte[] larger = new byte[Math.max(length + count, Math.max(line.length * 2, 256))];
            System.arraycopy(line, 0, larger, 0, length);
            line = larger;
        }
        System.arraycopy(bytes, from, line, length, count);
        length += count;
    }

    /**
     * Where the first control character but a tab stands in {@code bytes} from {@code from}, or
     * {@code to} if there is none before it.
     */
    static int controlAt(byte[] bytes, int from, int to) {
        for (int i = from; i < to; i++) {
            int c = bytes[i];
            // A byte of 0x80 and up is negative here, and no control character.
            if (c >= 0 && c < ' ' && c != '\t' || c == 0x7f) {
                return i;
            }
        }
        return to;
    }

    private static Refusal invalid(boolean first, String kind) {
        String prefix = first ? "" : "Failed to parse headers: ";
        return new Refusal(400, prefix + kind + " in request header");
    }

    /** A character of a token (RFC 9110, 5.6.2). */
    static boolean isTokenChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
    }

    static boolean isToken(String text) {
        if (text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (!isTokenChar(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isVersion(String text) {
        return text.length() == 8 && text.startsWith("HTTP/") && isDigit(text.charAt(5))
                && text.charAt(6) == '.' && isDigit(text.charAt(7));
    }

    /** Whether the list a header's lines make has {@code word} in it (RFC 9110, 5.6.1). */
    static boolean lists(List<String> lines, String word) {
        for (String element : elements(lines)) {
            if (element.equalsIgnoreCase(word)) {
                return true;
            }
        }
        return false;
    }

    /** The elements of the list, without the empty ones, which mean nothing. */
    private static List<String> elements(List<String> lines) {
        List<String> found = new ArrayList<>();
        if (lines != null) {
            for (String line : lines) {
                for (String part : line.split(",")) {
                    String element = trim(part);
                    if (!element.isEmpty()) {
                        found.add(element);
                    }
                }
            }
        }
        return found;
    }

    Head read() throws IOException {
        String request = nextLine(true);
        while (request.isEmpty()) {
            request = nextLine(true);
        }
        Head head = new Head();
        int space = request.indexOf(' ');
        int second = space < 0 ? -1 : request.indexOf(' ', space + 1);
        if (second < 0) {
            throw new Refusal(400, "Bad request line");
        }
        head.method = request.substring(0, space);
        String target = request.substring(space + 1, second);
        head.protocol = request.substring(second + 1);
        if (!isToken(head.method) || target.isEmpty() || !isVersion(head.protocol)) {
            throw new Refusal(400, "Bad request line");
        }
        if (head.protocol.charAt(5) != '1') {
            throw new Refusal(505, "Only HTTP/1.x is supported");
        }
        head.old = head.protocol.charAt(7) == '0';
        readFields(head);
        // The two targets without a path (RFC 9112, 3.2.3 and 3.2.4). No context can have them.
        if (head.method.equals("OPTIONS") && target.equals("*")
                || head.method.equals("CONNECT") && isAuthorityForm(target)) {
            check(head);
            throw new Refusal(404, "No context found for request");
        }
        // A target that starts with two slashes is refused, as the JVM does. None has a fragment.
        if (target.startsWith("//") || target.indexOf('#') >= 0) {
            throw new Refusal(400, "Bad request URI");
        }
        head.uri = uri(target);
        boolean absolute = head.uri.getScheme() != null;
        // Origin form starts with a slash, and the path of an absolute form is empty or does.
        if (absolute ? head.uri.isOpaque() : !target.startsWith("/")) {
            throw new Refusal(400, "Bad request URI");
        }
        check(head);
        if (absolute) {
            useTarget(head, target);
        }
        return head;
    }

    private static URI uri(String target) throws Refusal {
        try {
            return new URI(target);
        } catch (URISyntaxException bad) {
            throw new Refusal(400, "Bad request URI");
        }
    }

    /**
     * A target in absolute form says which host is asked, whatever {@code Host} said (RFC 9112,
     * 3.2.2), and an empty path in it means {@code /}.
     */
    private static void useTarget(Head head, String target) throws Refusal {
        String authority = head.uri.getRawAuthority();
        if (authority != null) {
            head.headers.set("Host", authority);
        }
        if (head.uri.getRawPath().isEmpty()) {
            int query = target.indexOf('?');
            int end = query < 0 ? target.length() : query;
            head.uri = uri(target.substring(0, end) + "/" + target.substring(end));
        }
    }

    /** {@code uri-host ":" port}, with neither of them empty. */
    private static boolean isAuthorityForm(String target) {
        int colon = target.lastIndexOf(':');
        return colon > 0 && colon > target.lastIndexOf(']') && colon < target.length() - 1
                && isHost(target);
    }

    private void readFields(Head head) throws IOException {
        List<String> names = new ArrayList<>();
        List<StringBuilder> values = new ArrayList<>();
        int lines = 0;
        for (String field = nextLine(false); !field.isEmpty(); field = nextLine(false)) {
            if (++lines > limits.headerFields) {
                throw new IOException("too many header fields");
            }
            char first = field.charAt(0);
            if (first == ' ' || first == '\t') {
                if (names.isEmpty()) {
                    throw new Refusal(400, "Header key contains illegal characters");
                }
                String folded = names.get(names.size() - 1);
                if (folded.equalsIgnoreCase("Content-Length")
                        || folded.equalsIgnoreCase("Transfer-Encoding")
                        || folded.equalsIgnoreCase("Host")) {
                    throw new Refusal(400, "Folded framing header");
                }
                unfold(values.get(values.size() - 1), field);
                continue;
            }
            int colon = field.indexOf(':');
            if (colon <= 0) {
                throw new Refusal(400, "Failed to parse headers: Missing field separator");
            }
            String name = field.substring(0, colon);
            if (!isToken(name)) {
                throw new Refusal(400, "Header key contains illegal characters");
            }
            names.add(name);
            values.add(new StringBuilder(field.substring(colon + 1)));
        }
        for (int i = 0; i < names.size(); i++) {
            head.headers.add(names.get(i), trim(values.get(i).toString()));
        }
    }

    /** Joins a folded line, with spaces for the blanks of the fold (RFC 9112, 5.2). */
    private static void unfold(StringBuilder value, String field) {
        for (int i = value.length() - 1; i >= 0 && isBlank(value.charAt(i)); i--) {
            value.setCharAt(i, ' ');
        }
        int from = 0;
        while (from < field.length() && isBlank(field.charAt(from))) {
            value.append(' ');
            from++;
        }
        value.append(field, from, field.length());
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    private static String trim(String text) {
        int from = 0;
        int to = text.length();
        while (from < to && (text.charAt(from) == ' ' || text.charAt(from) == '\t')) {
            from++;
        }
        while (to > from && (text.charAt(to - 1) == ' ' || text.charAt(to - 1) == '\t')) {
            to--;
        }
        return text.substring(from, to);
    }

    /** The host and the framing of the body (RFC 9112, 3.2 and 6.3). */
    private static void check(Head head) throws Refusal {
        List<String> hosts = head.headers.get("Host");
        if (hosts != null && hosts.size() > 1) {
            throw new Refusal(400, "Multiple Host headers");
        }
        if (hosts == null && !head.old) {
            throw new Refusal(400, "Missing Host header");
        }
        if (hosts != null && !isHost(hosts.get(0))) {
            throw new Refusal(400, "Invalid Host header");
        }
        if (head.uri != null) {
            checkAuthority(head.uri);
        }
        List<String> codings = head.headers.get("Transfer-Encoding");
        List<String> lengths = head.headers.get("Content-Length");
        if (codings != null) {
            if (head.old) {
                throw new Refusal(400, "Transfer-Encoding before HTTP/1.1");
            }
            if (elements(codings).size() != 1 || !lists(codings, "chunked")) {
                throw new Refusal(501, "Unsupported Transfer-Encoding value");
            }
            if (lengths != null) {
                throw new Refusal(400, "Conflicting or malformed headers detected");
            }
            head.chunked = true;
        } else if (lengths != null) {
            if (lengths.size() != 1) {
                throw new Refusal(400, "Conflicting or malformed headers detected");
            }
            head.length = contentLength(lengths.get(0));
        }
    }

    /**
     * The authority of a target in absolute form must be what a {@code Host} may be, so it has no
     * user information, and an http or https URI must name a host (RFC 9110, 4.2.1 and 4.2.4).
     */
    private static void checkAuthority(URI target) throws Refusal {
        String scheme = target.getScheme();
        if (scheme == null) {
            return;
        }
        String authority = target.getRawAuthority();
        boolean web = scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https");
        if (authority != null && !isHost(authority)
                || web && (authority == null || authority.isEmpty() || authority.startsWith(":"))) {
            throw new Refusal(400, "Bad request URI");
        }
    }

    /**
     * Whether {@code text} is {@code uri-host [ ":" port ]} (RFC 9110, 7.2; RFC 3986, 3.2). A
     * comma, which a name may have by that grammar, is refused: it makes a list (fixture
     * HttpServerMessages).
     */
    private static boolean isHost(String text) {
        int end = 0;
        if (text.startsWith("[")) {
            end = text.indexOf(']') + 1;
            if (end == 0 || !isIpLiteral(text.substring(1, end - 1))) {
                return false;
            }
        } else {
            int colon = text.indexOf(':');
            end = colon < 0 ? text.length() : colon;
            if (!isRegName(text.substring(0, end))) {
                return false;
            }
        }
        if (end == text.length()) {
            return true;
        }
        if (text.charAt(end) != ':') {
            return false;
        }
        for (int i = end + 1; i < text.length(); i++) {
            if (!isDigit(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isHexDigit(char c) {
        return isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    /** Unreserved characters and sub-delims (RFC 3986, 2.2 and 2.3) but the comma. */
    private static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || isDigit(c)
                || "-._~!$&'()*+;=".indexOf(c) >= 0;
    }

    /** A reg-name, which also covers every IPv4 address, and may be empty. */
    private static boolean isRegName(String name) {
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '%') {
                if (i + 2 >= name.length() || !isHexDigit(name.charAt(i + 1))
                        || !isHexDigit(name.charAt(i + 2))) {
                    return false;
                }
                i += 2;
            } else if (!isNameChar(c)) {
                return false;
            }
        }
        return true;
    }

    /** What stands between the brackets: an IPv6address or an IPvFuture. */
    private static boolean isIpLiteral(String text) {
        if (text.startsWith("v") || text.startsWith("V")) {
            int dot = 1;
            while (dot < text.length() && isHexDigit(text.charAt(dot))) {
                dot++;
            }
            if (dot == 1 || dot + 1 >= text.length() || text.charAt(dot) != '.') {
                return false;
            }
            for (int i = dot + 1; i < text.length(); i++) {
                if (!isNameChar(text.charAt(i)) && text.charAt(i) != ':') {
                    return false;
                }
            }
            return true;
        }
        // Eight groups of 16 bits, or at most seven around one "::".
        int gap = text.indexOf("::");
        if (gap < 0) {
            return groups(text, true) == 8;
        }
        int before = groups(text.substring(0, gap), false);
        int after = groups(text.substring(gap + 2), true);
        return before >= 0 && after >= 0 && before + after <= 7;
    }

    /**
     * How many 16-bit groups the colon-separated {@code text} stands for, or -1 if it is not
     * such a list. An IPv4 address may end the whole address, and stands for two.
     */
    private static int groups(String text, boolean last) {
        if (text.isEmpty()) {
            return 0;
        }
        int count = 0;
        int from = 0;
        while (true) {
            int colon = text.indexOf(':', from);
            String group = text.substring(from, colon < 0 ? text.length() : colon);
            if (isGroup(group)) {
                count++;
            } else if (colon < 0 && last && isIpv4(group)) {
                count += 2;
            } else {
                return -1;
            }
            if (colon < 0) {
                return count;
            }
            from = colon + 1;
        }
    }

    private static boolean isGroup(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!isHexDigit(text.charAt(i))) {
                return false;
            }
        }
        return !text.isEmpty() && text.length() <= 4;
    }

    /** Four numbers from 0 to 255 without leading zeros, with dots between. */
    private static boolean isIpv4(String text) {
        int i = 0;
        for (int part = 0; part < 4; part++) {
            if (part > 0 && (i == text.length() || text.charAt(i++) != '.')) {
                return false;
            }
            int start = i;
            int value = 0;
            while (i < text.length() && i - start < 3 && isDigit(text.charAt(i))) {
                value = value * 10 + (text.charAt(i++) - '0');
            }
            if (i == start || value > 255 || (i - start > 1 && text.charAt(start) == '0')) {
                return false;
            }
        }
        return i == text.length();
    }

    /** Digits alone, so that no other reader can take the number for another one. */
    private static long contentLength(String text) throws Refusal {
        if (text.startsWith("-")) {
            throw new Refusal(400, "Illegal Content-Length value");
        }
        long value = 0;
        boolean fits = !text.isEmpty();
        for (int i = 0; fits && i < text.length(); i++) {
            char c = text.charAt(i);
            fits = isDigit(c) && value <= (Long.MAX_VALUE - (c - '0')) / 10;
            if (fits) {
                value = value * 10 + (c - '0');
            }
        }
        if (!fits) {
            throw new Refusal(400, "NumberFormatException thrown");
        }
        return value;
    }
}
