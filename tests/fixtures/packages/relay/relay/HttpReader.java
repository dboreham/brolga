package relay;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Parses messages from bytes as they arrive, without I/O: {@link #add} takes them and {@link #next}
 * gives a message once it is whole.
 */
final class HttpReader {
    static final int HEAD_LIMIT = 8192;
    private static final int LINE_LIMIT = 1024;

    private static final int HEAD = 0;
    private static final int LENGTH = 1;
    private static final int CHUNK_SIZE = 2;
    private static final int CHUNK_DATA = 3;
    private static final int CHUNK_END = 4;
    private static final int TRAILER = 5;
    private static final int UNTIL_CLOSE = 6;

    /** Which part of a message is arriving, each of which has a time limit of its own. */
    enum Part { NONE, HEAD, BODY }

    private final boolean response;
    private final int bodyLimit;

    private byte[] buffer = new byte[4096];
    private int start;
    private int end;
    /** How far the current line or head has been searched, so that no byte is looked at twice. */
    private int scanned;

    private int state = HEAD;
    private Message message;
    private ByteArrayOutputStream body;
    private int remaining;
    private int trailerBytes;

    HttpReader(boolean response, int bodyLimit) {
        this.response = response;
        this.bodyLimit = bodyLimit;
    }

    void add(byte[] bytes, int offset, int length) {
        if (end + length > buffer.length) {
            int held = end - start;
            byte[] to = buffer;
            if (held + length > buffer.length) {
                to = new byte[Math.max(buffer.length * 2, held + length)];
            }
            System.arraycopy(buffer, start, to, 0, held);
            buffer = to;
            scanned -= start;
            start = 0;
            end = held;
        }
        System.arraycopy(bytes, offset, buffer, end, length);
        end += length;
    }

    /** Whether part of a message has arrived. */
    boolean started() {
        return part() != Part.NONE;
    }

    Part part() {
        if (state != HEAD) {
            return Part.BODY;
        }
        return end > start ? Part.HEAD : Part.NONE;
    }

    /** The next whole message, or null if more bytes are needed. */
    Message next() throws HttpError {
        while (true) {
            switch (state) {
                case HEAD -> {
                    int after = headEnd();
                    if (after < 0) {
                        return null;
                    }
                    head(after);
                    if (state == HEAD && message != null) {
                        return finish();
                    }
                }
                case LENGTH, CHUNK_DATA -> {
                    take(Math.min(remaining, end - start));
                    if (remaining > 0) {
                        return null;
                    }
                    if (state == LENGTH) {
                        return finish();
                    }
                    state = CHUNK_END;
                }
                case CHUNK_SIZE -> {
                    String line = line();
                    if (line == null) {
                        return null;
                    }
                    remaining = chunkSize(line);
                    state = remaining == 0 ? TRAILER : CHUNK_DATA;
                }
                case CHUNK_END -> {
                    String line = line();
                    if (line == null) {
                        return null;
                    }
                    if (!line.isEmpty()) {
                        throw new HttpError(400);
                    }
                    state = CHUNK_SIZE;
                }
                case TRAILER -> {
                    String line = line();
                    if (line == null) {
                        return null;
                    }
                    if (line.isEmpty()) {
                        return finish();
                    }
                    // Trailers are checked as headers are, and dropped.
                    field(line);
                    trailerBytes += line.length();
                    if (trailerBytes > HEAD_LIMIT) {
                        throw new HttpError(431);
                    }
                }
                default -> {
                    if (body.size() + (end - start) > bodyLimit) {
                        throw new HttpError(413);
                    }
                    body.write(buffer, start, end - start);
                    start = end;
                    scanned = end;
                    return null;
                }
            }
        }
    }

    /** What the end of the stream completes: a body without a length, or else nothing. */
    Message end() {
        return state == UNTIL_CLOSE ? finish() : null;
    }

    private Message finish() {
        Message done = message;
        if (body != null) {
            done.body = body.toByteArray();
        }
        message = null;
        body = null;
        state = HEAD;
        scanned = start;
        trailerBytes = 0;
        return done;
    }

    private void take(int length) {
        body.write(buffer, start, length);
        start += length;
        scanned = start;
        remaining -= length;
    }

    /** Where the head's empty line ends, or -1. A line must end with CR LF. */
    private int headEnd() throws HttpError {
        for (int i = scanned; i < end; i++) {
            if (buffer[i] != '\n') {
                continue;
            }
            if (i == start || buffer[i - 1] != '\r') {
                throw new HttpError(400);
            }
            if (i - start >= 3 && buffer[i - 2] == '\n') {
                if (i + 1 - start > HEAD_LIMIT) {
                    throw new HttpError(431);
                }
                return i + 1;
            }
        }
        scanned = end;
        if (end - start > HEAD_LIMIT) {
            throw new HttpError(431);
        }
        return -1;
    }

    private String line() throws HttpError {
        for (int i = scanned; i < end; i++) {
            if (buffer[i] == '\n') {
                if (i == start || buffer[i - 1] != '\r' || i - start > LINE_LIMIT) {
                    throw new HttpError(400);
                }
                String line = new String(buffer, start, i - 1 - start, StandardCharsets.ISO_8859_1);
                start = i + 1;
                scanned = start;
                return line;
            }
        }
        scanned = end;
        if (end - start > LINE_LIMIT) {
            throw new HttpError(400);
        }
        return null;
    }

    private void head(int after) throws HttpError {
        String text = new String(buffer, start, after - 4 - start, StandardCharsets.ISO_8859_1);
        start = after;
        scanned = after;
        String[] lines = text.split("\r\n");
        if (lines.length == 0) {
            throw new HttpError(400);
        }
        String first = lines[0];
        int one = first.indexOf(' ');
        int two = first.indexOf(' ', one + 1);
        if (one <= 0 || two < 0) {
            throw new HttpError(400);
        }
        String a = first.substring(0, one);
        String b = first.substring(one + 1, two);
        String c = first.substring(two + 1);
        String version = response ? a : c;
        if (!version.equals("HTTP/1.1") && !version.equals("HTTP/1.0")) {
            throw new HttpError(400);
        }
        if (response ? b.length() != 3 || number(b, 3) < 100 || !isText(c)
                : !isToken(a) || !isTarget(b)) {
            throw new HttpError(400);
        }
        Map<String, String> headers = headers(lines);
        // An interim reply comes before the real one, and is not passed on.
        if (response && number(b, 3) < 200) {
            return;
        }
        message = new Message(a, b, c, headers);
        framing(version);
    }

    private static Map<String, String> headers(String[] lines) throws HttpError {
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String[] field = field(lines[i]);
            String name = field[0];
            String value = field[1];
            String old = headers.get(name);
            // A repeated header's values make a list; a length may only be repeated as it was.
            if (old != null && !name.equals("content-length")) {
                value = old + ", " + value;
            } else if (old != null && !old.equals(value)) {
                throw new HttpError(400);
            }
            headers.put(name, value);
        }
        return headers;
    }

    /** A header or trailer line's name, in lower case, and value (RFC 9112, section 5). */
    private static String[] field(String line) throws HttpError {
        int colon = line.indexOf(':');
        if (colon < 0 || !isToken(line.substring(0, colon))) {
            throw new HttpError(400);
        }
        String value = line.substring(colon + 1);
        if (!isText(value)) {
            throw new HttpError(400);
        }
        return new String[] {
            line.substring(0, colon).toLowerCase(java.util.Locale.ROOT), trim(value)
        };
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    /** Without the spaces and tabs around it, which alone are blanks in HTTP. */
    static String trim(String text) {
        int from = 0;
        int to = text.length();
        while (from < to && isBlank(text.charAt(from))) {
            from++;
        }
        while (to > from && isBlank(text.charAt(to - 1))) {
            to--;
        }
        return text.substring(from, to);
    }

    /** Whether a character may stand in a value: a blank, or anything that is not a control. */
    private static boolean isTextCharacter(char c) {
        return c == '\t' || c >= ' ' && c != 127;
    }

    private static boolean isText(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!isTextCharacter(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Where the token that starts at {@code from} ends (RFC 9110, section 5.6.2). */
    private static int tokenEnd(String text, int from) {
        int i = from;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                    || "!#$%&'*+-.^_`|~".indexOf(c) >= 0)) {
                break;
            }
            i++;
        }
        return i;
    }

    private static boolean isToken(String text) {
        return !text.isEmpty() && tokenEnd(text, 0) == text.length();
    }

    /** A path from the root, in visible ASCII, with no fragment. */
    private static boolean isTarget(String text) {
        if (!text.startsWith("/")) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c <= ' ' || c >= 127 || c == '#') {
                return false;
            }
        }
        return true;
    }

    /** Decides how the body ends. */
    private void framing(String version) throws HttpError {
        String coding = message.headers.get("transfer-encoding");
        String length = message.headers.get("content-length");
        if (response && (message.second.equals("204") || message.second.equals("304"))) {
            return;
        }
        if (coding != null) {
            // HTTP/1.0 has no transfer codings, so a reader of that version would not see one.
            if (length != null || version.equals("HTTP/1.0")) {
                throw new HttpError(400);
            }
            if (!coding.equalsIgnoreCase("chunked")) {
                throw new HttpError(501);
            }
            state = CHUNK_SIZE;
        } else if (length != null) {
            remaining = number(length, 10);
            if (remaining < 0) {
                throw new HttpError(400);
            }
            if (remaining > bodyLimit) {
                throw new HttpError(413);
            }
            state = remaining == 0 ? HEAD : LENGTH;
        } else if (response) {
            state = UNTIL_CLOSE;
        }
        if (state != HEAD) {
            body = new ByteArrayOutputStream(state == LENGTH ? remaining : 256);
        }
    }

    /** A decimal number of at most {@code digits} digits, or -1. */
    private static int number(String text, int digits) {
        if (text.isEmpty() || text.length() > digits) {
            return -1;
        }
        long value = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            value = value * 10 + (c - '0');
        }
        return (int) Math.min(value, Integer.MAX_VALUE);
    }

    private int chunkSize(String line) throws HttpError {
        int digits = 0;
        long size = 0;
        while (digits < line.length() && Character.digit(line.charAt(digits), 16) >= 0) {
            size = size * 16 + Character.digit(line.charAt(digits++), 16);
        }
        if (digits == 0 || digits > 8) {
            throw new HttpError(400);
        }
        extensions(line, digits);
        if (body.size() + size > bodyLimit) {
            throw new HttpError(413);
        }
        return (int) size;
    }

    /**
     * Checks a chunk's extensions, {@code *( ";" name [ "=" value ] )} with blanks allowed around
     * the two signs only (RFC 9112, section 7.1.1).
     */
    private static void extensions(String line, int from) throws HttpError {
        int i = from;
        while (i < line.length()) {
            i = blanksEnd(line, i);
            if (!line.startsWith(";", i)) {
                throw new HttpError(400);
            }
            i = wordEnd(line, blanksEnd(line, i + 1));
            int sign = blanksEnd(line, i);
            if (line.startsWith("=", sign)) {
                int value = blanksEnd(line, sign + 1);
                i = line.startsWith("\"", value) ? quotedEnd(line, value) : wordEnd(line, value);
            }
        }
    }

    private static int blanksEnd(String text, int from) {
        int i = from;
        while (i < text.length() && isBlank(text.charAt(i))) {
            i++;
        }
        return i;
    }

    /** As {@link #tokenEnd}, where there has to be a token. */
    private static int wordEnd(String text, int from) throws HttpError {
        int end = tokenEnd(text, from);
        if (end == from) {
            throw new HttpError(400);
        }
        return end;
    }

    /** Where the quoted string that starts at {@code from} ends (RFC 9110, section 5.6.4). */
    private static int quotedEnd(String text, int from) throws HttpError {
        for (int i = from + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                return i + 1;
            }
            if (c == '\\' && ++i == text.length()) {
                break;
            }
            if (!isTextCharacter(text.charAt(i))) {
                break;
            }
        }
        throw new HttpError(400);
    }
}
