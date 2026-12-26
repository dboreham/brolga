package java.io;

import java.util.Objects;
import brolga.internal.NativeFiles;

/** Reads bytes from a file through its descriptor, unbuffered. */
public class FileInputStream extends InputStream {
    private final FileDescriptor descriptor;
    private boolean closed;

    public FileInputStream(String name) throws FileNotFoundException {
        this(new File(Objects.requireNonNull(name)));
    }

    public FileInputStream(File file) throws FileNotFoundException {
        descriptor = new FileDescriptor(openFile(file, NativeFiles.READ | NativeFiles.REJECT_DIRECTORY));
    }

    public FileInputStream(FileDescriptor fdObj) {
        descriptor = Objects.requireNonNull(fdObj);
    }

    public final FileDescriptor getFD() throws IOException {
        return descriptor;
    }

    /** Opens {@code file} as the JVM's file streams do, with their exception messages. */
    static int openFile(File file, int flags) throws FileNotFoundException {
        String name = file.getPath();
        if (file.isInvalid()) {
            throw new FileNotFoundException("Invalid file path");
        }
        int fd = NativeFiles.open(NativeFiles.path(name), flags);
        if (fd < 0) {
            throw new FileNotFoundException(name + " (" + NativeFiles.message(-fd) + ")");
        }
        return fd;
    }

    private void ensureOpen() throws IOException {
        if (closed || !descriptor.valid()) {
            throw new IOException("Stream Closed");
        }
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        Objects.requireNonNull(b);
        if (off < 0 || len < 0 || off > b.length - len) {
            throw new IndexOutOfBoundsException();
        }
        // As on the JVM, a read of nothing answers 0 once the stream is closed too.
        if (len == 0) {
            return 0;
        }
        ensureOpen();
        int result = NativeFiles.read(descriptor.number(), b, off, len);
        if (result < 0) {
            throw new IOException(NativeFiles.message(-result));
        }
        return result > 0 ? result : -1;
    }

    @Override
    public long skip(long n) throws IOException {
        ensureOpen();
        long current = NativeFiles.seek(descriptor.number(), 0, 1);
        long moved = current < 0 ? current : NativeFiles.seek(descriptor.number(), n, 1);
        if (moved < 0) {
            throw new IOException(NativeFiles.message((int) -moved));
        }
        return moved - current;
    }

    @Override
    public int available() throws IOException {
        ensureOpen();
        return NativeFiles.available(descriptor.number());
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        int number = descriptor.take();
        int rc = number < 0 ? 0 : NativeFiles.close(number);
        if (rc < 0) {
            throw new IOException(NativeFiles.message(-rc));
        }
    }
}
