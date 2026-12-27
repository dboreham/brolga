package java.util.zip;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

/**
 * Writes the compressed form of the data to another stream. The compressor holds all the state of
 * the compression. Which calls reach it and the other stream, and in which order, is pinned by
 * fixture DeflaterStreams. Input that the compressor will never take is refused with an
 * IOException (fixture DeflaterStreamsEnded).
 */
public class DeflaterOutputStream extends FilterOutputStream {
    static final int DEFAULT_SIZE = 512;

    protected Deflater def;
    protected byte[] buf;           // compressed data on its way to the other stream

    private final boolean syncFlush;
    boolean ownsDeflater;           // close() ends a compressor that the stream made itself
    private boolean closed;

    public DeflaterOutputStream(OutputStream out, Deflater def, int size, boolean syncFlush) {
        super(out);
        Objects.requireNonNull(out);
        Objects.requireNonNull(def);
        if (size <= 0) {
            throw new IllegalArgumentException("buffer size <= 0");
        }
        this.def = def;
        buf = new byte[size];
        this.syncFlush = syncFlush;
    }

    public DeflaterOutputStream(OutputStream out, Deflater def, int size) {
        this(out, def, size, false);
    }

    public DeflaterOutputStream(OutputStream out, Deflater def, boolean syncFlush) {
        this(out, def, DEFAULT_SIZE, syncFlush);
    }

    public DeflaterOutputStream(OutputStream out, Deflater def) {
        this(out, def, DEFAULT_SIZE, false);
    }

    public DeflaterOutputStream(OutputStream out, boolean syncFlush) {
        this(out, new Deflater(), DEFAULT_SIZE, syncFlush);
        ownsDeflater = true;
    }

    public DeflaterOutputStream(OutputStream out) {
        this(out, false);
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        if (def.finished() || def.closedToStreams()) {
            throw writeBeyondEnd();
        }
        // A null array is reported before a bad range, and the latter has no message (fixture
        // DeflaterStreams).
        int size = b.length;
        if (off < 0 || len < 0 || off > size - len) {
            throw new IndexOutOfBoundsException();
        }
        // A subclass of Deflater sees this second question before it is given input.
        if (len == 0 || def.finished()) {
            return;
        }
        def.setInput(b, off, len);
        while (!def.needsInput()) {
            refuseDeadInput();
            deflate();
        }
    }

    /** One call of the compressor, and what it made written to the other stream. */
    protected void deflate() throws IOException {
        int count = def.deflate(buf, 0, buf.length);
        if (count > 0) {
            out.write(buf, 0, count);
        }
    }

    public void finish() throws IOException {
        def.streamFinishes();
        if (def.finished()) {
            return;
        }
        def.finish();
        try {
            while (!def.finished()) {
                refuseDeadInput();
                deflate();
            }
        } catch (IOException e) {
            endOwnDeflater();
            throw e;
        }
    }

    @Override
    public void flush() throws IOException {
        if (syncFlush && !def.finished()) {
            // Deflater.deflate asks for more than 6 bytes of room for a flush, or the flush
            // marker may be written over and over.
            byte[] room = buf.length > 6 ? buf : new byte[DEFAULT_SIZE];
            int count;
            do {
                count = def.deflate(room, 0, room.length, Deflater.SYNC_FLUSH);
                if (count > 0) {
                    out.write(room, 0, count);
                }
            } while (count == room.length);
        }
        out.flush();
    }

    /**
     * Finishes, ends an own compressor and closes the other stream, which happens whatever the
     * finish did. The stream counts as closed from the start.
     */
    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            try {
                finish();
            } finally {
                endOwnDeflater();
            }
        } catch (IOException failure) {
            try {
                out.close();
            } catch (IOException another) {
                if (another != failure) {
                    another.addSuppressed(failure);
                }
                throw another;
            }
            throw failure;
        } catch (Throwable failure) {
            out.close();
            throw failure;
        }
        out.close();
    }

    void endOwnDeflater() {
        if (ownsDeflater) {
            def.end();
        }
    }

    /** Throws when the compressor holds input that no call would take. */
    void refuseDeadInput() throws IOException {
        if (def.holdsDeadInput()) {
            throw writeBeyondEnd();
        }
    }

    private static IOException writeBeyondEnd() {
        return new IOException("write beyond end of stream");
    }
}
