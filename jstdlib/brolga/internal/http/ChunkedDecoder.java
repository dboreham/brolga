package brolga.internal.http;

import java.io.EOFException;
import java.io.IOException;

/**
 * The data of a chunked body (RFC 9112, 7.1). A line ends in CR LF and nothing else. Extensions
 * must be well formed and mean nothing; trailer fields are checked and dropped.
 */
public final class ChunkedDecoder {
    private static final int LINE = 4096;
    /** What a trailer line counts for beside its own length, as a head's line does. */
    private static final int OVERHEAD = 32;

    private final ByteSource source;
    private final long trailerBytes;
    private long left;
    private boolean afterData;
    private boolean ended;

    /** {@code trailerBytes} is what the trailer section may count, as a head does. */
    public ChunkedDecoder(ByteSource source, long trailerBytes) {
        this.source = source;
        this.trailerBytes = trailerBytes;
    }

    /** Whether the last chunk and its trailers have been read. */
    public boolean isEnded() {
        return ended;
    }

    /** Some data of one chunk, waiting for it, or -1 once the body has ended. */
    public int read(byte[] b, int off, int len) throws IOException {
        if (ended) {
            return -1;
        }
        if (left == 0 && !startChunk()) {
            ended = true;
            return -1;
        }
        int count = source.read(b, off, (int) Math.min(len, left));
        if (count < 0) {
            throw truncated();
        }
        left -= count;
        afterData = left == 0;
        return count;
    }

    private static EOFException truncated() {
        return new EOFException("connection closed inside the chunked body");
    }

    private static Malformed malformed() {
        return new Malformed("malformed chunked body");
    }

    private String line(long longest) throws IOException {
        StringBuilder text = new StringBuilder();
        while (true) {
            int b = source.read();
            if (b == '\r') {
                if (source.read() == '\n') {
                    return text.toString();
                }
                throw malformed();
            }
            if (b < 0) {
                throw truncated();
            }
            if ((b < ' ' && b != '\t') || b == 0x7f || text.length() >= longest) {
                throw malformed();
            }
            text.append((char) b);
        }
    }

    private boolean startChunk() throws IOException {
        if (afterData) {
            line(0);
            afterData = false;
        }
        String size = line(LINE);
        long value = 0;
        int i = 0;
        while (i < size.length() && Character.digit(size.charAt(i), 16) >= 0) {
            if (value > Long.MAX_VALUE >> 4) {
                throw malformed();
            }
            value = value << 4 | Character.digit(size.charAt(i++), 16);
        }
        if (i == 0 || !isExtensions(size, i)) {
            throw malformed();
        }
        left = value;
        if (value > 0) {
            return true;
        }
        readTrailers();
        return false;
    }

    private void readTrailers() throws IOException {
        long room = trailerBytes;
        while (true) {
            String line = line(Math.max(room - OVERHEAD, 0));
            if (line.isEmpty()) {
                return;
            }
            room -= line.length() + OVERHEAD;
            // No colon, a blank before it or a folded line leaves no token for a name.
            int colon = line.indexOf(':');
            if (!Grammar.isToken(line.substring(0, Math.max(colon, 0)))) {
                throw malformed();
            }
        }
    }

    private static int skipBlanks(String text, int i) {
        while (i < text.length() && Grammar.isBlank(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int skipToken(String text, int i) {
        while (i < text.length() && Grammar.isTokenChar(text.charAt(i))) {
            i++;
        }
        return i;
    }

    /** The index past the quoted string that opens at {@code i}, or -1 if it does not close. */
    private static int skipQuoted(String text, int i) {
        for (i++; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                return i + 1;
            }
            if (c == '\\') {
                i++;
            }
        }
        return -1;
    }

    /** Whether {@code text} from {@code i} is a chunk-ext (RFC 9112, 7.1.1). */
    private static boolean isExtensions(String text, int i) {
        while (i < text.length()) {
            i = skipBlanks(text, i);
            if (i == text.length() || text.charAt(i) != ';') {
                return false;
            }
            int name = skipBlanks(text, i + 1);
            i = skipToken(text, name);
            if (i == name) {
                return false;
            }
            int equals = skipBlanks(text, i);
            if (equals < text.length() && text.charAt(equals) == '=') {
                int value = skipBlanks(text, equals + 1);
                i = value < text.length() && text.charAt(value) == '"'
                        ? skipQuoted(text, value) : skipToken(text, value);
                if (i <= value) {
                    return false;
                }
            }
        }
        return true;
    }
}
