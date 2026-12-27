package java.io;

import java.util.Objects;
import brolga.internal.NativeFiles;

/** Reads and writes a file at a position of the caller's choosing, unbuffered. */
public class RandomAccessFile implements DataOutput, DataInput, Closeable {
    private final int fd;
    private boolean closed;
    private final byte[] scratch = new byte[8];

    public RandomAccessFile(String name, String mode) throws FileNotFoundException {
        this(name != null ? new File(name) : null, mode);
    }

    public RandomAccessFile(File file, String mode) throws FileNotFoundException {
        int flags = switch (mode) {
            case "r" -> NativeFiles.READ;
            case "rw" -> NativeFiles.READ | NativeFiles.WRITE | NativeFiles.CREATE;
            case "rws" -> NativeFiles.READ | NativeFiles.WRITE | NativeFiles.CREATE | NativeFiles.SYNC;
            case "rwd" -> NativeFiles.READ | NativeFiles.WRITE | NativeFiles.CREATE | NativeFiles.DSYNC;
            default -> throw new IllegalArgumentException(
                    "Illegal mode \"" + mode + "\" must be one of \"r\", \"rw\", \"rws\", or \"rwd\"");
        };
        fd = FileInputStream.openFile(file, flags | NativeFiles.REJECT_DIRECTORY);
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Stream Closed");
        }
    }

    private static IOException failure(long errno) {
        return new IOException(NativeFiles.message((int) -errno));
    }

    private static void checkRange(byte[] b, int off, int len) {
        // By probe, a missing array is reported before a range that no array has (the fixture JavaIoFiles).
        Objects.requireNonNull(b);
        if (off < 0 || len < 0 || len > b.length - off) {
            throw new IndexOutOfBoundsException();
        }
    }

    public int read() throws IOException {
        int n = read(scratch, 0, 1);
        return n < 0 ? -1 : scratch[0] & 0xff;
    }

    public int read(byte[] b, int off, int len) throws IOException {
        checkRange(b, off, len);
        if (len == 0) {
            return 0;
        }
        ensureOpen();
        int n = NativeFiles.read(fd, b, off, len);
        if (n < 0) {
            throw failure(n);
        }
        return n == 0 ? -1 : n;
    }

    public int read(byte[] b) throws IOException {
        return read(b, 0, b.length);
    }

    public final void readFully(byte[] b) throws IOException {
        readFully(b, 0, b.length);
    }

    public final void readFully(byte[] b, int off, int len) throws IOException {
        checkRange(b, off, len);
        int done = 0;
        while (done < len) {
            int n = read(b, off + done, len - done);
            if (n < 0) {
                throw new EOFException();
            }
            done += n;
        }
    }

    public int skipBytes(int n) throws IOException {
        if (n <= 0) {
            return 0;
        }
        long position = getFilePointer();
        long end = length();
        long target = Math.min(position + n, end);
        seek(target);
        return (int) (target - position);
    }

    public void write(int b) throws IOException {
        scratch[0] = (byte) b;
        write(scratch, 0, 1);
    }

    public void write(byte[] b) throws IOException {
        write(b, 0, b.length);
    }

    public void write(byte[] b, int off, int len) throws IOException {
        checkRange(b, off, len);
        if (len == 0) {
            return;
        }
        ensureOpen();
        int rc = NativeFiles.write(fd, b, off, len);
        if (rc < 0) {
            throw failure(rc);
        }
    }

    public long getFilePointer() throws IOException {
        ensureOpen();
        long position = NativeFiles.seek(fd, 0, 1);
        if (position < 0) {
            throw failure(position);
        }
        return position;
    }

    public void seek(long pos) throws IOException {
        // By probe, a negative position is refused before a closed file (fixture FileStreamSkipClosed).
        if (pos < 0) {
            throw new IOException("Negative seek offset");
        }
        ensureOpen();
        long moved = NativeFiles.seek(fd, pos, 0);
        if (moved < 0) {
            throw failure(moved);
        }
    }

    public long length() throws IOException {
        ensureOpen();
        long[] stat = new long[3];
        int rc = NativeFiles.fstat(fd, stat);
        if (rc < 0) {
            throw failure(rc);
        }
        return stat[NativeFiles.STAT_SIZE];
    }

    public void setLength(long newLength) throws IOException {
        long position = getFilePointer();
        int rc = NativeFiles.truncate(fd, newLength);
        if (rc < 0) {
            throw failure(rc);
        }
        if (position > newLength) {
            seek(newLength);
        }
    }

    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        int rc = NativeFiles.close(fd);
        if (rc < 0) {
            throw failure(rc);
        }
    }

    private int readUnsigned(int count) throws IOException {
        readFully(scratch, 0, count);
        int value = 0;
        for (int i = 0; i < count; i++) {
            value = value << 8 | scratch[i] & 0xff;
        }
        return value;
    }

    public final boolean readBoolean() throws IOException {
        return readUnsigned(1) != 0;
    }

    public final byte readByte() throws IOException {
        return (byte) readUnsigned(1);
    }

    public final int readUnsignedByte() throws IOException {
        return readUnsigned(1);
    }

    public final short readShort() throws IOException {
        return (short) readUnsigned(2);
    }

    public final int readUnsignedShort() throws IOException {
        return readUnsigned(2);
    }

    public final char readChar() throws IOException {
        return (char) readUnsigned(2);
    }

    public final int readInt() throws IOException {
        return readUnsigned(4);
    }

    public final long readLong() throws IOException {
        long high = readUnsigned(4);
        return high << 32 | readUnsigned(4) & 0xffffffffL;
    }

    public final float readFloat() throws IOException {
        return Float.intBitsToFloat(readInt());
    }

    public final double readDouble() throws IOException {
        return Double.longBitsToDouble(readLong());
    }

    /** Reads up to a line end, taking each byte as one char. */
    public final String readLine() throws IOException {
        int c = read();
        if (c == -1) {
            return null;
        }
        StringBuilder line = new StringBuilder();
        while (c != -1 && c != '\n') {
            if (c == '\r') {
                int next = read();
                if (next != '\n' && next != -1) {
                    seek(getFilePointer() - 1);
                }
                break;
            }
            line.append((char) c);
            c = read();
        }
        return line.toString();
    }

    public final String readUTF() throws IOException {
        return DataInputStream.readUTF(this);
    }

    private void writeUnsigned(long value, int count) throws IOException {
        for (int i = 0; i < count; i++) {
            scratch[i] = (byte) (value >>> 8 * (count - 1 - i));
        }
        write(scratch, 0, count);
    }

    public final void writeBoolean(boolean v) throws IOException {
        write(v ? 1 : 0);
    }

    public final void writeByte(int v) throws IOException {
        write(v);
    }

    public final void writeShort(int v) throws IOException {
        writeUnsigned(v, 2);
    }

    public final void writeChar(int v) throws IOException {
        writeUnsigned(v, 2);
    }

    public final void writeInt(int v) throws IOException {
        writeUnsigned(v, 4);
    }

    public final void writeLong(long v) throws IOException {
        writeUnsigned(v, 8);
    }

    public final void writeFloat(float v) throws IOException {
        writeInt(Float.floatToIntBits(v));
    }

    public final void writeDouble(double v) throws IOException {
        writeLong(Double.doubleToLongBits(v));
    }

    public final void writeBytes(String s) throws IOException {
        byte[] bytes = new byte[s.length()];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) s.charAt(i);
        }
        write(bytes, 0, bytes.length);
    }

    public final void writeChars(String s) throws IOException {
        byte[] bytes = new byte[2 * s.length()];
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            bytes[2 * i] = (byte) (c >>> 8);
            bytes[2 * i + 1] = (byte) c;
        }
        write(bytes, 0, bytes.length);
    }

    public final void writeUTF(String str) throws IOException {
        // DataOutputStream has the encoding and its length check; the file gets one write.
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        new DataOutputStream(encoded).writeUTF(str);
        byte[] bytes = encoded.toByteArray();
        write(bytes, 0, bytes.length);
    }
}
