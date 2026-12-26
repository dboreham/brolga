package java.util.zip;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * Reads the decompressed form of a gzip file (RFC 1952), one member after another. The headers and
 * trailers are read here, and the data between them by a raw inflater.
 */
public class GZIPInputStream extends InflaterInputStream {
    public static final int GZIP_MAGIC = 0x8b1f;

    private static final int DEFLATE = 8;
    private static final int FHCRC = 2;
    private static final int FEXTRA = 4;
    private static final int FNAME = 8;
    private static final int FCOMMENT = 16;

    protected CRC32 crc = new CRC32();
    protected boolean eos;

    /**
     * The input the inflater did not use when a member ended, buf[at..end]. A trailer and the next
     * header take these bytes before they read the other stream. The positions belong to one call,
     * so a source that reads from this stream during a header does not move them.
     */
    private static final class Unused {
        int at;
        final int end;

        Unused(int at, int end) {
            this.at = at;
            this.end = end;
        }

        /** Takes the next byte of buf that is left, from 0 to 255, or gives -1 when none is. */
        int take(byte[] buf) {
            return at < end ? buf[at++] & 0xff : -1;
        }
    }

    public GZIPInputStream(InputStream in, int size) throws IOException {
        super(in, new Inflater(true), size);
        ownsInflater = true;
        readHeader(new Unused(0, 0), false);
        crc.reset();
    }

    public GZIPInputStream(InputStream in) throws IOException {
        this(in, 512);
    }

    @Override
    public int read(byte[] b, int off, int length) throws IOException {
        ensureOpen();
        if (eos) {
            return -1;
        }
        for (;;) {
            int count = super.read(b, off, length);
            if (count != -1) {
                crc.update(b, off, count);
                return count;
            }
            if (!startNextMember()) {
                eos = true;
                return -1;
            }
        }
    }

    @Override
    public void close() throws IOException {
        super.close();
        eos = true;
    }

    /**
     * Checks the trailer of the member that just ended, and starts the next one if a header follows.
     * Whatever follows a member and is not a header ends the stream.
     */
    private boolean startNextMember() throws IOException {
        int remaining = inf.getRemaining();
        int end = remaining > 0 ? len : 0;
        Unused unused = new Unused(end - remaining, end);
        if (nextInt(unused) != (int) crc.getValue()) {
            throw new ZipException("Corrupt GZIP trailer");
        }
        if (nextInt(unused) != (int) inf.getBytesWritten()) {
            throw new ZipException("Corrupt GZIP trailer");
        }

        // The header's bytes go into crc, for the header's own check.
        crc.reset();
        try {
            readHeader(unused, remaining > 0);
        } catch (IOException e) {
            return false;
        }
        crc.reset();
        inf.reset();
        if (unused.at < unused.end) {
            inf.setInput(buf, unused.at, unused.end - unused.at);
        }
        return true;
    }

    /**
     * Reads a member's header. A read of the other stream that gives no bytes is tried again,
     * unless the header follows input the inflater did not use. It then counts as the end, and so
     * does a negative count.
     */
    private void readHeader(Unused unused, boolean emptyReadEnds) throws IOException {
        if (headerShort(unused) != GZIP_MAGIC) {
            throw new ZipException("Not in GZIP format");
        }
        if (headerByte(unused) != DEFLATE) {
            throw new ZipException("Unsupported compression method");
        }
        int flags = headerByte(unused);
        skipHeader(unused, 6, emptyReadEnds); // modification time, extra flags and operating system
        if ((flags & FEXTRA) != 0) {
            skipHeader(unused, headerShort(unused), emptyReadEnds);
        }
        if ((flags & FNAME) != 0) {
            skipString(unused);
        }
        if ((flags & FCOMMENT) != 0) {
            skipString(unused);
        }
        if ((flags & FHCRC) != 0) {
            int expected = (int) crc.getValue() & 0xffff;
            if (headerShort(unused) != expected) {
                throw new ZipException("Corrupt GZIP header");
            }
        }
    }

    /** The next byte of a header or trailer: an unused one while any is left, then one of in. */
    private int nextByte(Unused unused) throws IOException {
        int left = unused.take(buf);
        return left >= 0 ? left : sourceByte();
    }

    /** One read of the other stream, which has to give a byte. */
    private int sourceByte() throws IOException {
        int value = in.read();
        if ((value & 0xff) == value) {
            return value;
        }
        throw noByte(value);
    }

    /** What an answer of in.read() that is no byte means: the end, or a broken contract. */
    private IOException noByte(int value) {
        return value == -1
                ? new EOFException()
                : new IOException(
                        in.getClass().getName() + ".read() returned value out of range -1..255: " + value);
    }

    private int nextInt(Unused unused) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            value |= nextByte(unused) << shift;
        }
        return value;
    }

    private int headerByte(Unused unused) throws IOException {
        int b = nextByte(unused);
        crc.update(b);
        return b;
    }

    private int headerShort(Unused unused) throws IOException {
        int low = headerByte(unused);
        return low | headerByte(unused) << 8;
    }

    private void skipHeader(Unused unused, int count, boolean emptyReadEnds) throws IOException {
        byte[] scratch = new byte[128];
        while (count > 0) {
            int length = Math.min(count, scratch.length);
            int read;
            if (unused.at < unused.end) {
                read = Math.min(length, unused.end - unused.at);
                System.arraycopy(buf, unused.at, scratch, 0, read);
                unused.at += read;
            } else {
                read = in.read(scratch, 0, length);
                if (read == -1 || (read <= 0 && emptyReadEnds)) {
                    throw new EOFException();
                }
            }
            crc.update(scratch, 0, read);
            count -= read;
        }
    }

    private void skipString(Unused unused) throws IOException {
        while (headerByte(unused) != 0) {
            // the name and the comment are not kept
        }
    }
}
