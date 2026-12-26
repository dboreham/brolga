package java.io;

import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * A reader that buffers another. A line ends at '\n', '\r' or "\r\n"; after a line that ends with
 * '\r', a following '\n' is skipped by whichever read gets it. Every method but {@link #lines}
 * and {@link #markSupported} holds {@code lock}, the wrapped reader, as the JVM's lock map shows.
 */
public class BufferedReader extends Reader {
    private static final int DEFAULT_SIZE = 8192;

    private Reader in;
    private char[] buf;
    private int pos;
    private int count;
    private int mark = -1;
    private int readAheadLimit;
    private boolean markInvalidated;
    private boolean afterCRAtMark;

    /** Skip a '\n' if it is the next char, because the last line ended with '\r'. */
    boolean afterCR;

    public BufferedReader(Reader in, int sz) {
        super(in);
        if (sz <= 0) {
            throw new IllegalArgumentException("Buffer size <= 0");
        }
        this.in = in;
        this.buf = new char[sz];
    }

    public BufferedReader(Reader in) {
        this(in, DEFAULT_SIZE);
    }

    /** How many chars are buffered. */
    int buffered() {
        return count - pos;
    }

    /** Takes the next char if it is buffered and is {@code c}. */
    boolean takeBuffered(char c) {
        if (pos >= count || buf[pos] != c) {
            return false;
        }
        pos++;
        return true;
    }

    /** Makes the next reads give {@code taken} and then what is still unread. Uses up {@code taken}. */
    void putBack(StringBuilder taken) {
        taken.append(buf, pos, count - pos);
        pos = 0;
        count = taken.length();
        if (count > buf.length) {
            buf = new char[count];
        }
        taken.getChars(0, count, buf, 0);
    }

    private void ensureOpen() throws IOException {
        // close lets go of the source, so there is no other state to keep.
        if (in == null) {
            throw new IOException("Stream closed");
        }
    }

    /**
     * Refills the buffer after it is used up, keeping the marked chars while the mark is within
     * its read-ahead limit. Returns false at end of input.
     */
    private boolean fill() throws IOException {
        int kept = keepMarked();
        pos = kept;
        count = kept;
        int added;
        do {
            added = in.read(buf, kept, buf.length - kept);
        } while (added == 0);
        if (added < 0) {
            return false;
        }
        count += added;
        return true;
    }

    /**
     * Moves the marked chars to the front of a buffer that holds the read-ahead limit, and
     * returns how many there are. Drops a mark that reading further would take past its limit.
     */
    private int keepMarked() {
        if (mark < 0) {
            return 0;
        }
        int held = pos - mark;
        if (held >= readAheadLimit) {
            mark = -1;
            markInvalidated = true;
            return 0;
        }
        char[] target = buf.length < readAheadLimit ? new char[readAheadLimit] : buf;
        System.arraycopy(buf, mark, target, 0, held);
        buf = target;
        mark = 0;
        return held;
    }

    private boolean available() throws IOException {
        return pos < count || fill();
    }

    /**
     * Drops a '\n' that ends a "\r\n" pair whose '\r' ended the last line. It stays pending through
     * failed reads and ends of input, until a char arrives (FailedReadBuffering).
     */
    private boolean skipPendingLF() throws IOException {
        while (available()) {
            if (!afterCR) {
                return true;
            }
            afterCR = false;
            if (buf[pos] != '\n') {
                return true;
            }
            pos++;
        }
        return false;
    }

    @Override
    public int read() throws IOException {
        synchronized (lock) {
            ensureOpen();
            if (!skipPendingLF()) {
                return -1;
            }
            return buf[pos++];
        }
    }

    /**
     * Reads until one of the three ends the documentation names: {@code len} chars, the source's
     * -1, or a source that is not ready. A source's answer of 0 ends the call too when the source
     * read into {@code cbuf} (BrReadProbe "0 first, direct", "0 after chars, direct"). When the
     * source throws, the chars already copied count as read ("source throws after chars").
     */
    @Override
    public int read(char[] cbuf, int off, int len) throws IOException {
        synchronized (lock) {
            ensureOpen();
            if (cbuf == null) {
                // By probe, the JVM's own message (fixture IoText).
                throw new NullPointerException("Cannot read the array length because \"cbuf\" is null");
            }
            Objects.checkFromIndexSize(off, len, cbuf.length);
            if (len == 0) {
                return 0;
            }
            if (afterCR) {
                // afterCR stays set until there is a char to look at (BrReadProbe "pending CR, end
                // first" and "source throws"). The first char after the '\n' is buffered even for
                // a large len ("LF alone then more, len 9").
                if (!available()) {
                    return -1;
                }
                if (buf[pos] == '\n') {
                    pos++;
                }
                afterCR = false;
                if (!available()) {
                    return -1;
                }
            }
            int copied = 0;
            do {
                if (pos == count) {
                    int wanted = len - copied;
                    if (mark < 0 && wanted >= buf.length) {
                        int got = in.read(cbuf, off + copied, wanted);
                        if (got <= 0) {
                            return copied > 0 ? copied : got;
                        }
                        copied += got;
                        continue;
                    }
                    if (!fill()) {
                        return copied > 0 ? copied : -1;
                    }
                }
                int n = Math.min(len - copied, count - pos);
                System.arraycopy(buf, pos, cbuf, off + copied, n);
                pos += n;
                copied += n;
            } while (copied < len && in.ready());
            return copied;
        }
    }

    public String readLine() throws IOException {
        synchronized (lock) {
            ensureOpen();
            if (!skipPendingLF()) {
                return null;
            }
            StringBuilder line = new StringBuilder();
            while (true) {
                int start = pos;
                while (pos < count) {
                    char c = buf[pos];
                    if (c == '\n' || c == '\r') {
                        line.append(buf, start, pos - start);
                        pos++;
                        if (c == '\r') {
                            if (pos < count) {
                                if (buf[pos] == '\n') {
                                    pos++;
                                }
                            } else {
                                afterCR = true;
                            }
                        }
                        return line.toString();
                    }
                    pos++;
                }
                line.append(buf, start, pos - start);
                if (!fill()) {
                    return line.toString();
                }
            }
        }
    }

    @Override
    public long skip(long n) throws IOException {
        if (n < 0) {
            throw new IllegalArgumentException("skip value is negative");
        }
        synchronized (lock) {
            ensureOpen();
            long skipped = 0;
            while (skipped < n && skipPendingLF()) {
                int step = (int) Math.min(n - skipped, count - pos);
                pos += step;
                skipped += step;
            }
            return skipped;
        }
    }

    @Override
    public boolean ready() throws IOException {
        synchronized (lock) {
            ensureOpen();
            // A '\n' that ends a "\r\n" pair is not input, so drop it if that cannot block.
            if (afterCR && (pos < count || in.ready() && fill())) {
                afterCR = false;
                if (buf[pos] == '\n') {
                    pos++;
                }
            }
            return pos < count || in.ready();
        }
    }

    @Override
    public boolean markSupported() {
        return true;
    }

    @Override
    public void mark(int readAheadLimit) throws IOException {
        synchronized (lock) {
            if (readAheadLimit < 0) {
                throw new IllegalArgumentException("Read-ahead limit < 0");
            }
            ensureOpen();
            this.readAheadLimit = readAheadLimit;
            this.mark = pos;
            this.markInvalidated = false;
            this.afterCRAtMark = afterCR;
        }
    }

    @Override
    public void reset() throws IOException {
        synchronized (lock) {
            ensureOpen();
            if (mark < 0) {
                throw new IOException(markInvalidated ? "Mark invalid" : "Stream not marked");
            }
            pos = mark;
            afterCR = afterCRAtMark;
        }
    }

    @Override
    public void close() throws IOException {
        synchronized (lock) {
            if (in == null) {
                return;
            }
            // The reader stays open while the source closes, so the source can still read from it
            // or close it again (FlaggedRewrite "read inside close", "close from inside close"). It
            // is closed afterwards even if that threw ("unchecked close"). Source and buffer both
            // go: a read during which the source closed this reader then throws
            // NullPointerException at its next use of either, as on the JVM
            // (BufferedReaderBlockReads "close in read": no chars copied, no ready asked).
            try {
                in.close();
            } finally {
                in = null;
                buf = null;
            }
        }
    }

    /** Reads each line when the stream asks for it. */
    public Stream<String> lines() {
        Spliterator<String> source = new Spliterators.AbstractSpliterator<String>(
                Long.MAX_VALUE, Spliterator.ORDERED | Spliterator.NONNULL) {
            @Override
            public boolean tryAdvance(Consumer<? super String> action) {
                Objects.requireNonNull(action);
                String line;
                try {
                    line = readLine();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                if (line == null) {
                    return false;
                }
                action.accept(line);
                return true;
            }
        };
        return StreamSupport.stream(source, false);
    }
}
