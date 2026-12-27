package java.util.zip;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

/**
 * Takes compressed data and writes its decompressed form to another stream. The calls on the
 * decompressor and on the other stream, and their order, are pinned by fixture DeflaterStreams.
 */
public class InflaterOutputStream extends FilterOutputStream {
    private static final int DEFAULT_SIZE = 512;

    protected final Inflater inf;
    protected final byte[] buf;     // decompressed data on its way to the other stream

    private boolean ownsInflater;   // close() ends a decompressor that the stream made itself
    private boolean closed;

    public InflaterOutputStream(OutputStream out, Inflater infl, int bufLen) {
        super(out);
        Objects.requireNonNull(out);
        Objects.requireNonNull(infl);
        if (bufLen <= 0) {
            throw new IllegalArgumentException("Buffer size < 1");
        }
        inf = infl;
        buf = new byte[bufLen];
    }

    public InflaterOutputStream(OutputStream out, Inflater infl) {
        this(out, infl, DEFAULT_SIZE);
    }

    public InflaterOutputStream(OutputStream out) {
        this(out, new Inflater());
        ownsInflater = true;
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        ensureOpen();
        // Fixture DeflaterStreams prints this message. A null array is reported ahead of a bad range.
        Objects.requireNonNull(b, "Null buffer for read");
        Objects.checkFromIndexSize(off, len, b.length);
        if (len == 0) {
            return;
        }
        var given = false;
        do {
            // Input left by a failed write goes first; the new bytes follow once it is used up.
            if (inf.needsInput()) {
                inf.setInput(b, off, len);
                given = true;
            }
            for (var count = inflate(); count > 0; count = inflate()) {
                out.write(buf, 0, count);
            }
            if (inf.needsDictionary()) {
                throw new ZipException("ZLIB dictionary missing");
            }
            // Past the end of the compressed data, the new bytes are dropped.
        } while (!inf.finished() && !given);
    }

    /** Once the data has ended there is nothing to do, and the other stream is not flushed. */
    @Override
    public void flush() throws IOException {
        ensureOpen();
        if (inf.finished()) {
            return;
        }
        while (!inf.finished() && !inf.needsInput()) {
            int count = inflate();
            if (count <= 0) {
                break;
            }
            out.write(buf, 0, count);
        }
        out.flush();
    }

    public void finish() throws IOException {
        ensureOpen();
        flush();
    }

    /**
     * The other stream is closed whatever the finish did, and a stream whose other stream failed
     * to close stays open. An own decompressor is ended before that close when the finish
     * succeeded. After a failed finish it is ended once the stream counts as closed, as nothing
     * could end it later (fixture DeflaterStreamsEnded).
     */
    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        try {
            finish();
            endOwnInflater();
        } finally {
            out.close();
            closed = true;
            endOwnInflater();
        }
    }

    private void endOwnInflater() {
        if (ownsInflater) {
            inf.end();
        }
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Stream closed");
        }
    }

    private int inflate() throws ZipException {
        try {
            return inf.inflate(buf, 0, buf.length);
        } catch (DataFormatException e) {
            String message = e.getMessage();
            throw new ZipException(message != null ? message : "Invalid ZLIB data format");
        }
    }
}
