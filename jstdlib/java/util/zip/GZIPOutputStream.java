package java.util.zip;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Writes a gzip file of one member (RFC 1952): a header, the data from a raw compressor, and a
 * trailer with the CRC-32 and the length of the data.
 */
public class GZIPOutputStream extends DeflaterOutputStream {
    private static final int DEFLATE = 8;
    private static final int UNKNOWN_SYSTEM = 255;
    private static final int TRAILER = 8;

    protected CRC32 crc = new CRC32();

    public GZIPOutputStream(OutputStream out, int size, boolean syncFlush) throws IOException {
        super(out, new Deflater(Deflater.DEFAULT_COMPRESSION, true), size, syncFlush);
        ownsDeflater = true;
        // Magic number, method, no flags, no time, no extra flags, system.
        out.write(new byte[] {
            (byte) GZIPInputStream.GZIP_MAGIC, (byte) (GZIPInputStream.GZIP_MAGIC >> 8), DEFLATE,
            0, 0, 0, 0, 0, 0, (byte) UNKNOWN_SYSTEM});
    }

    public GZIPOutputStream(OutputStream out, int size) throws IOException {
        this(out, size, false);
    }

    public GZIPOutputStream(OutputStream out, boolean syncFlush) throws IOException {
        this(out, DEFAULT_SIZE, syncFlush);
    }

    public GZIPOutputStream(OutputStream out) throws IOException {
        this(out, DEFAULT_SIZE, false);
    }

    @Override
    public void write(byte[] buf, int off, int len) throws IOException {
        super.write(buf, off, len);
        // only what was written without a failure
        crc.update(buf, off, len);
    }

    /**
     * The last compressed bytes and the trailer go out in one write when the buffer has room for
     * both, else the trailer follows by itself. So this loop calls the compressor itself, and a
     * subclass's deflate() has no part in finishing (fixture DeflaterStreams).
     */
    @Override
    public void finish() throws IOException {
        def.streamFinishes();
        if (def.finished()) {
            return;
        }
        def.finish();
        try {
            while (!def.finished()) {
                refuseDeadInput();
                int count = def.deflate(buf, 0, buf.length);
                if (def.finished() && count <= buf.length - TRAILER) {
                    putTrailer(buf, count);
                    out.write(buf, 0, count + TRAILER);
                    return;
                }
                if (count > 0) {
                    out.write(buf, 0, count);
                }
            }
            var trailer = new byte[TRAILER];
            putTrailer(trailer, 0);
            out.write(trailer);
        } catch (IOException e) {
            endOwnDeflater();
            throw e;
        }
    }

    private void putTrailer(byte[] to, int at) {
        ByteBuffer.wrap(to, at, TRAILER)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt((int) crc.getValue())
                .putInt((int) def.getBytesRead());
    }
}
