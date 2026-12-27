package brolga.internal.httpclient;

import java.io.EOFException;
import java.io.IOException;
import java.net.http.HttpHeaders;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import brolga.internal.http.ByteSource;
import brolga.internal.http.ChunkedDecoder;
import brolga.internal.http.Grammar;
import brolga.internal.http.Malformed;

/**
 * Reads one answer and refuses what two readers could frame differently (RFC 9112). A line of the
 * head ends in CR LF or a bare LF (2.2), and a CR stands nowhere else.
 */
final class AnswerReader {
    /**
     * What a field line counts for beside its name and value ({@code jdk.http.maxHeaderSize}).
     * The count takes in every head of one answer, interim ones too, and every blank received.
     */
    private static final int LINE_OVERHEAD = 32;

    /** One head, of the answer or of an interim one. */
    static final class Head {
        int status;
        /** The status line, without its end. */
        String line;
        /** The field names as sent, and their values beside them. */
        final List<String> names = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        private HttpHeaders built;
        /** Whether it is HTTP/1.0. */
        boolean old;
        /** Whether the connection may take another request. */
        boolean keep;

        /** The fields as the client gives them, the names in lower case. */
        HttpHeaders headers() {
            if (built == null) {
                Map<String, List<String>> fields = new LinkedHashMap<>();
                for (int i = 0; i < names.size(); i++) {
                    fields.computeIfAbsent(names.get(i).toLowerCase(Locale.ROOT),
                            ignored -> new ArrayList<>()).add(values.get(i));
                }
                built = HttpHeaders.of(fields, (name, value) -> true);
            }
            return built;
        }

        /** The values of the field of this name, which is given in lower case. */
        private List<String> all(String name) {
            List<String> found = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                if (names.get(i).equalsIgnoreCase(name)) {
                    found.add(values.get(i));
                }
            }
            return found;
        }
    }

    /** The body as framed: of a stated length, in chunks, or up to the end of the stream. */
    static final class Body {
        private final ByteSource source;
        private final ChunkedDecoder chunks;
        /** The bytes to come, or -1 when the end of the stream says where the body ends. */
        private final long length;
        private long left;
        private boolean ended;

        private Body(ByteSource source, ChunkedDecoder chunks, long length) {
            this.source = source;
            this.chunks = chunks;
            this.length = length;
            left = length;
            ended = length == 0;
        }

        /** Whether the answer says it has at most {@code most} bytes. */
        boolean isShort(long most) {
            return chunks == null && length >= 0 && length <= most;
        }

        /** Whether it is known that nothing is left. */
        boolean isEnded() {
            return ended;
        }

        /** The bytes still to come of a body of a stated length, or -1. */
        long remaining() {
            return chunks == null && length >= 0 ? left : -1;
        }

        boolean isChunked() {
            return chunks != null;
        }

        int read(byte[] b) throws IOException {
            return read(b, 0, b.length);
        }

        int read(byte[] b, int off, int len) throws IOException {
            if (ended) {
                return -1;
            }
            if (chunks != null) {
                int count = chunks.read(b, off, len);
                ended = count < 0;
                return count;
            }
            if (length < 0) {
                int count = source.read(b, off, len);
                ended = count < 0;
                return count;
            }
            int count = source.read(b, off, (int) Math.min(len, left));
            if (count < 0) {
                throw new IOException("fixed content-length: " + length + ", bytes received: "
                        + (length - left));
            }
            left -= count;
            ended = left == 0;
            return count;
        }
    }

    private final ByteSource source;
    private final long maxHead = Settings.limit("jdk.http.maxHeaderSize", 393216);
    private long counted;
    private byte[] line = new byte[256];

    /** Whether a status line has been read and found to be one. */
    private boolean statusRead;

    boolean statusRead() {
        return statusRead;
    }

    AnswerReader(ByteSource source) {
        this.source = source;
    }

    private void count(long more) throws Malformed {
        counted += more;
        if (counted > maxHead) {
            throw new Malformed("Header size too big: " + counted + " > " + maxHead);
        }
    }

    private String nextLine() throws IOException {
        int length = 0;
        while (true) {
            int b = source.read();
            if (b < 0) {
                throw new EOFException("connection closed inside the response head");
            }
            if (b == '\n') {
                break;
            }
            if (b == '\r') {
                if (source.read() != '\n') {
                    throw new Malformed("Invalid CR in the response head");
                }
                break;
            }
            if (length == line.length) {
                byte[] larger = new byte[(int) Math.min(2L * length, Integer.MAX_VALUE - 8)];
                System.arraycopy(line, 0, larger, 0, length);
                line = larger;
            }
            line[length++] = (byte) b;
            if (length > maxHead) {
                throw new Malformed("Header size too big: " + length + " > " + maxHead);
            }
        }
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = (char) (line[i] & 0xff);
        }
        return new String(chars);
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    Head readHead() throws IOException {
        String status = nextLine();
        count(status.length());
        // HTTP/1.d SP ddd, then a space and a reason, or nothing.
        if (status.length() < 12 || !status.startsWith("HTTP/1.") || !isDigit(status.charAt(7))
                || status.charAt(8) != ' ' || !isDigit(status.charAt(9))
                || !isDigit(status.charAt(10)) || !isDigit(status.charAt(11))
                || status.charAt(9) == '0'
                || status.length() > 12 && status.charAt(12) != ' ') {
            throw new Malformed("Invalid status line: \"" + status + "\"");
        }
        statusRead = true;
        Head head = new Head();
        head.line = status;
        head.status = Integer.parseInt(status.substring(9, 12));
        head.old = status.charAt(7) == '0';
        List<String> names = head.names;
        List<StringBuilder> values = new ArrayList<>();
        for (String field = nextLine(); !field.isEmpty(); field = nextLine()) {
            if (Grammar.isBlank(field.charAt(0)) && !names.isEmpty()) {
                String folded = names.get(names.size() - 1).toLowerCase(Locale.ROOT);
                if (folded.equals("content-length") || folded.equals("transfer-encoding")) {
                    throw new Malformed("Folded framing header");
                }
                count(field.length());
                if (!Grammar.isFieldValue(field)) {
                    throw new Malformed("Invalid header value \"" + field + "\"");
                }
                // The fold's blanks become spaces (RFC 9112, 5.2).
                StringBuilder value = values.get(values.size() - 1);
                int from = 0;
                while (from < field.length() && Grammar.isBlank(field.charAt(from))) {
                    value.append(' ');
                    from++;
                }
                value.append(field, from, field.length());
                continue;
            }
            int colon = field.indexOf(':');
            String name = field.substring(0, Math.max(colon, 0));
            if (!Grammar.isToken(name)) {
                throw new Malformed("Invalid header line \"" + field + "\"");
            }
            String value = field.substring(colon + 1);
            if (!Grammar.isFieldValue(value)) {
                throw new Malformed("Invalid header value \"" + field + "\"");
            }
            String trimmed = Grammar.trim(value);
            // One blank after the colon is the usual form, which the module page's rule covers.
            int padding = Math.max(value.length() - trimmed.length() - 1, 0);
            count(name.length() + trimmed.length() + padding + LINE_OVERHEAD);
            names.add(name);
            values.add(new StringBuilder(trimmed));
        }
        for (StringBuilder value : values) {
            head.values.add(value.toString());
        }
        // HTTP/1.0 is kept too unless it says close, as on the JVM (probe `HcConnections`).
        head.keep = true;
        for (String value : head.all("connection")) {
            head.keep &= !Grammar.hasElement(value, "close");
        }
        return head;
    }

    /** How the body after a final head is framed (RFC 9112, 6.3). */
    Body body(Head head, String method) throws IOException {
        List<String> codings = head.all("transfer-encoding");
        List<String> lengths = head.all("content-length");
        // A length of zero says what the status says already.
        if (head.status == 204 && (!codings.isEmpty() || !lengths.stream().allMatch(
                length -> !length.isEmpty() && length.chars().allMatch(c -> c == '0')))) {
            throw new IOException("unexpected content length header with 204 response");
        }
        if (method.equals("HEAD") || head.status == 204 || head.status == 304) {
            return new Body(source, null, 0);
        }
        if (!codings.isEmpty()) {
            if (head.old || codings.size() != 1 || !codings.get(0).equalsIgnoreCase("chunked")
                    || !lengths.isEmpty()) {
                throw new Malformed("Conflicting or unsupported message framing");
            }
            return new Body(source, new ChunkedDecoder(source, maxHead), -1);
        }
        if (lengths.isEmpty()) {
            head.keep = false;
            return new Body(source, null, -1);
        }
        String text = lengths.get(0);
        for (String other : lengths) {
            if (!other.equals(text)) {
                throw new Malformed("Conflicting Content-Length values");
            }
        }
        long length = 0;
        boolean fits = !text.isEmpty();
        for (int i = 0; fits && i < text.length(); i++) {
            char c = text.charAt(i);
            fits = isDigit(c) && length <= (Long.MAX_VALUE - (c - '0')) / 10;
            if (fits) {
                length = length * 10 + (c - '0');
            }
        }
        if (!fits) {
            throw new Malformed("Invalid Content-Length \"" + text + "\"");
        }
        return new Body(source, null, length);
    }
}
