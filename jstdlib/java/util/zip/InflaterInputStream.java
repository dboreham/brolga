package java.util.zip;

import brolga.internal.Streams;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/** Reads the decompressed form of the data in another stream. */
public class InflaterInputStream extends FilterInputStream {
    private static final int DEFAULT_SIZE = 512;

    protected Inflater inf;
    protected byte[] buf;           // input read from the other stream
    protected int len;              // what the last such read returned

    boolean ownsInflater;           // close() ends an inflater that the stream made itself
    private boolean closed;
    private boolean sawEnd;         // a read or a skip has met -1, which only available() remembers

    public InflaterInputStream(InputStream in, Inflater inf, int size) {
        super(in);
        // A null argument is reported before a bad size, with no message: probe InflaterStreamState.
        Objects.requireNonNull(in);
        Objects.requireNonNull(inf);
        if (size <= 0) {
            throw new IllegalArgumentException("buffer size <= 0");
        }
        this.inf = inf;
        buf = new byte[size];
    }

    public InflaterInputStream(InputStream in, Inflater inf) {
        this(in, inf, DEFAULT_SIZE);
    }

    public InflaterInputStream(InputStream in) {
        this(in, new Inflater());
        ownsInflater = true;
    }

    void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Stream closed");
        }
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int length) throws IOException {
        // In the JVM's order: closed, the array, the range, and only then an empty range.
        ensureOpen();
        Objects.requireNonNull(b);
        Objects.checkFromIndexSize(off, length, b.length);
        if (length == 0) {
            return 0;
        }
        // The loop of the Inflater class example, which a dictionary also ends. The calls and
        // their order are the JVM's: GzipStreams logs them, and probe InflaterStreamState shows
        // that an inflater holding output is asked for it before fill() is.
        while (!inf.finished() && !inf.needsDictionary()) {
            if (inf.needsInput() && !inf.mayHaveOutput()) {
                fill();
            }
            int count = inflateInto(b, off, length);
            if (count != 0) {
                return count;
            }
        }
        sawEnd = true;
        return -1;
    }

    private int inflateInto(byte[] b, int off, int length) throws ZipException {
        try {
            return inf.inflate(b, off, length);
        } catch (DataFormatException e) {
            String message = e.getMessage();
            throw new ZipException(message != null ? message : "Invalid ZLIB data format");
        }
    }

    /** Reads more input and hands it to the inflater. */
    protected void fill() throws IOException {
        ensureOpen();
        int count = readSource();
        inf.setInput(buf, 0, count);
    }

    /** One read of the other stream, counted in len. It must not end while input is wanted. */
    private int readSource() throws IOException {
        len = in.read(buf, 0, buf.length);
        if (len == -1) {
            throw new EOFException("Unexpected end of ZLIB input stream");
        }
        return len;
    }

    @Override
    public int available() throws IOException {
        ensureOpen();
        return sawEnd || inf.finished() ? 0 : 1;
    }

    @Override
    public long skip(long n) throws IOException {
        // Probe InflaterStreamSkip: a closed stream still reports a negative count as that, and
        // reports itself for a count of 0. Probe InflaterStreamSkipClose: a skip that is under
        // way does not look again.
        if (n < 0) {
            throw new IllegalArgumentException("negative skip length");
        }
        ensureOpen();
        // The implementation note's limit for one call.
        long wanted = Math.min(n, Integer.MAX_VALUE);
        // Through this stream's own read, so what is skipped is decompressed data.
        long skipped = Streams.discard(this, wanted);
        // Short of the count only at the end, which available() then remembers: probe
        // InflaterStreamSkip.
        if (skipped < wanted) {
            sawEnd = true;
        }
        return skipped;
    }

    @Override
    public void close() throws IOException {
        // Fixture InflaterClose: unlike what Closeable advises, a close in which something throws
        // leaves the stream unmarked, so reads get past the check and the next close does it all
        // again. An inflater of the stream's own has been ended by the time the other stream's
        // close runs, so a failure there does not keep it open.
        if (closed) {
            return;
        }
        if (ownsInflater) {
            inf.end();
        }
        super.close();
        closed = true;
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public void mark(int readlimit) {}

    @Override
    public void reset() throws IOException {
        throw new IOException("mark/reset not supported");
    }
}
