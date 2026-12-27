package java.util.zip;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * Reads the compressed form of the data in another stream. Which calls reach the compressor and
 * that stream, and in which order, is pinned by fixture DeflaterStreams. Input that the
 * compressor will never take ends in an IOException (fixture DeflaterStreamsEnded).
 */
public class DeflaterInputStream extends FilterInputStream {
    private static final int DEFAULT_SIZE = 512;
    private static final int SKIP_SIZE = 512;

    protected final Deflater def;
    protected final byte[] buf;     // input read from the other stream

    private boolean ownsDeflater;   // close() ends a compressor that the stream made itself
    private boolean closed;
    private boolean sawEnd;         // a read has given -1, which only available() remembers

    public DeflaterInputStream(InputStream in, Deflater defl, int bufLen) {
        super(in);
        Objects.requireNonNull(in);
        Objects.requireNonNull(defl);
        if (bufLen <= 0) {
            throw new IllegalArgumentException("Buffer size < 1");
        }
        def = defl;
        buf = new byte[bufLen];
    }

    public DeflaterInputStream(InputStream in, Deflater defl) {
        this(in, defl, DEFAULT_SIZE);
    }

    public DeflaterInputStream(InputStream in) {
        this(in, new Deflater());
        ownsDeflater = true;
    }

    @Override
    public int read() throws IOException {
        var one = new byte[1];
        return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
    }

    /** Fills the whole range, reading the other stream as often as it takes, unless it ends. */
    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        ensureOpen();
        Objects.requireNonNull(b, "Null buffer for read");
        Objects.checkFromIndexSize(off, len, b.length);
        if (len == 0) {
            return 0;
        }
        int count = 0;
        while (count < len && !def.finished()) {
            if (def.needsInput()) {
                fill();
            }
            int made = def.deflate(b, off + count, len - count);
            count += made;
            // What is ready is handed over before the input that will never be taken is reported.
            if (made == 0 && def.holdsDeadInput()) {
                if (count == 0) {
                    throw new IOException("read beyond end of stream");
                }
                break;
            }
        }
        if (count == 0 && def.finished()) {
            sawEnd = true;
            return -1;
        }
        return count;
    }

    /** One read of the other stream for the compressor. Its end asks the compressor to finish. */
    private void fill() throws IOException {
        int count = in.read(buf, 0, buf.length);
        if (count < 0) {
            def.finish();
        } else if (count > 0) {
            def.setInput(buf, 0, count);
        }
    }

    @Override
    public long skip(long n) throws IOException {
        if (n < 0) {
            throw new IllegalArgumentException("negative skip length");
        }
        ensureOpen();
        // The implementation note's limit for one call.
        long wanted = Math.min(n, Integer.MAX_VALUE);
        var unwanted = new byte[SKIP_SIZE];
        long skipped = 0;
        while (skipped < wanted) {
            int count = read(unwanted, 0, (int) Math.min(wanted - skipped, SKIP_SIZE));
            if (count == -1) {
                break;
            }
            skipped += count;
        }
        return skipped;
    }

    @Override
    public int available() throws IOException {
        ensureOpen();
        return sawEnd ? 0 : 1;
    }

    /** The stream counts as closed from the start, also when closing the other stream fails. */
    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        if (ownsDeflater) {
            def.end();
        }
        in.close();
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    @Override
    public void mark(int limit) {}

    @Override
    public void reset() throws IOException {
        throw new IOException("mark/reset not supported");
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Stream closed");
        }
    }
}
