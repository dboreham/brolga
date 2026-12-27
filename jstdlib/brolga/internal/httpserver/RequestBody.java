package brolga.internal.httpserver;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/** The body of one request, of a stated length or in chunks (RFC 9112, 7.1). */
final class RequestBody extends InputStream {
    private final Connection connection;
    private final boolean chunked;
    private final Limits limits;
    private final Pace pace;
    private final ReentrantLock reading = new ReentrantLock();
    /** What is left of the body, or of the chunk being read. */
    private long left;
    private boolean afterChunk;
    private volatile boolean ended;
    private volatile boolean broken;
    private volatile boolean closed;
    /** The exchange this is the body of. */
    Exchange exchange;

    /** {@code by} is when the whole request has to be in, or 0 for the floor rate. */
    RequestBody(Connection connection, Limits limits, boolean chunked, long length, long by) {
        this.connection = connection;
        this.limits = limits;
        this.chunked = chunked;
        left = length;
        ended = !chunked && length == 0;
        pace = new Pace(by, Pace.requestCap);
    }

    /** Whether all of the body has been read. */
    boolean isReceived() {
        return ended;
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Stream is closed");
        }
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        Objects.checkFromIndexSize(off, len, b.length);
        exchange.checkTime();
        ensureOpen();
        if (len == 0) {
            return 0;
        }
        Refusal refused;
        reading.lock();
        try {
            // Again, now that no other reader is inside: the connection may have moved on.
            ensureOpen();
            int count = take(b, off, len);
            if (ended) {
                exchange.received();
            }
            return count;
        } catch (Refusal bad) {
            refused = bad;
        } catch (IOException failed) {
            exchange.checkTime();
            throw failed;
        } finally {
            reading.unlock();
        }
        exchange.refuse(refused);
        throw new IOException(refused.getMessage());
    }

    private int take(byte[] b, int off, int len) throws IOException {
        if (broken) {
            throw new IOException("the request body can't be read");
        }
        if (ended) {
            return -1;
        }
        boolean whole = false;
        try {
            if (chunked && left == 0 && !startChunk()) {
                ended = true;
                whole = true;
                return -1;
            }
            int count = connection.read(b, off, (int) Math.min(len, left), pace);
            if (count < 0) {
                throw new IOException("connection closed inside the request body");
            }
            left -= count;
            if (left == 0) {
                ended = !chunked;
                afterChunk = chunked;
            }
            whole = true;
            return count;
        } finally {
            broken = !whole;
        }
    }

    /** A line end or extension another reader could take differently, which is answered 400. */
    private static Refusal refusal() {
        return new Refusal(400, "Malformed chunked body");
    }

    private static IOException malformed() {
        return new IOException("malformed chunked body");
    }

    /** A line of the chunked coding, which ends in a carriage return and a line feed. */
    private String chunkLine(int longest, boolean counted) throws IOException {
        StringBuilder text = new StringBuilder();
        byte[] received = connection.received;
        while (true) {
            if (!connection.await(pace)) {
                throw new IOException("connection closed inside the request body");
            }
            int from = connection.from;
            int to = connection.to;
            int stop = HeadReader.controlAt(received, from, to);
            int taken = Math.min(stop - from, longest - text.length());
            if (taken > 0) {
                if (counted) {
                    connection.hold(taken);
                }
                text.append(new String(received, from, taken, StandardCharsets.ISO_8859_1));
            }
            if (taken < stop - from) {
                throw malformed();
            }
            if (stop == to) {
                connection.from = to;
                continue;
            }
            int b = received[stop];
            connection.from = stop + 1;
            if (b == '\r') {
                if (connection.readByte(pace) == '\n') {
                    return text.toString();
                }
                throw refusal();
            }
            // In a trailer, which is counted, it is a bad header field and answered 400.
            throw b == '\n' || counted ? refusal() : malformed();
        }
    }

    private static int skipBlanks(String text, int i) {
        while (i < text.length() && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static int skipToken(String text, int i) {
        while (i < text.length() && HeadReader.isTokenChar(text.charAt(i))) {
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

    /**
     * Whether {@code text} from {@code i} is a chunk-ext (RFC 9112, 7.1.1): any number of
     * {@code ;name} or {@code ;name=value}, the value a token or a quoted string.
     */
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

    /** Reads up to the next chunk's data; false after the last chunk and its trailers. */
    private boolean startChunk() throws IOException {
        if (afterChunk && !chunkLine(0, false).isEmpty()) {
            throw malformed();
        }
        afterChunk = false;
        String size = chunkLine(Limits.CHUNK_LINE, false);
        long value = 0;
        int i = 0;
        while (i < size.length() && Character.digit(size.charAt(i), 16) >= 0
                && value <= Long.MAX_VALUE >> 4) {
            value = value << 4 | Character.digit(size.charAt(i++), 16);
        }
        // Extensions mean nothing to this server, but must be well formed.
        if (i == 0 || (i < size.length() && Character.digit(size.charAt(i), 16) >= 0)) {
            throw malformed();
        }
        if (!isExtensions(size, i)) {
            throw refusal();
        }
        left = value;
        if (value > 0) {
            return true;
        }
        readTrailers();
        return false;
    }

    /**
     * The trailer section, which is read and dropped. Its lines share one head's size, count
     * against what all connections may hold, and must be header fields (RFC 9112, 7.1.2).
     */
    private void readTrailers() throws IOException {
        int room = limits.headerBytes;
        for (int fields = 1;; fields++) {
            String line = chunkLine(Math.max(room - Limits.LINE_OVERHEAD, 0), true);
            if (line.isEmpty()) {
                return;
            }
            room -= line.length() + Limits.LINE_OVERHEAD;
            if (fields > limits.headerFields) {
                throw new IOException("too many trailer fields");
            }
            // No colon, a blank before it or a folded line leaves no token for a name.
            int colon = line.indexOf(':');
            String name = line.substring(0, Math.max(colon, 0));
            if (!HeadReader.isToken(name) || name.equalsIgnoreCase("Content-Length")
                    || name.equalsIgnoreCase("Transfer-Encoding")
                    || name.equalsIgnoreCase("Host")) {
                throw refusal();
            }
        }
    }

    @Override
    public int available() throws IOException {
        ensureOpen();
        // The connection's buffer is the reader's: while one is inside, nothing is known to wait.
        if (!reading.tryLock()) {
            return 0;
        }
        try {
            ensureOpen();
            return ended || broken ? 0 : (int) Math.min(left, connection.available());
        } finally {
            reading.unlock();
        }
    }

    @Override
    public void close() {
        closed = true;
    }

    /** Closes the body and waits for a read under way, after which none touches the connection. */
    void retire() {
        closed = true;
        reading.lock();
        reading.unlock();
    }

    /** Reads what the handler left, and whether it was less than {@code most} and well formed. */
    boolean drain(long most) throws IOException {
        closed = true;
        reading.lock();
        try {
            if (broken || (!chunked && !ended && left >= most)) {
                return false;
            }
            if (ended) {
                return true;
            }
            byte[] dropped = new byte[4096];
            long total = 0;
            while (!ended) {
                int count = take(dropped, 0, dropped.length);
                total += Math.max(count, 0);
                if (total > 0 && total >= most) {
                    return false;
                }
            }
            return true;
        } catch (Refusal bad) {
            // The answer is out: the connection ends with no second one.
            return false;
        } finally {
            reading.unlock();
        }
    }
}
