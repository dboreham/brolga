package java.nio.file;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.ClosedChannelException;
import java.util.Objects;
import brolga.internal.NativeFiles;

/** Streams over a descriptor that {@link Files} opened. */
final class DescriptorStreams {
    private DescriptorStreams() {
    }

    private static void check(int rc) throws IOException {
        if (rc < 0) {
            throw new IOException(NativeFiles.message(-rc));
        }
    }

    static final class Input extends InputStream {
        private final int fd;
        private boolean closed;

        Input(int fd) {
            this.fd = fd;
        }

        private void ensureOpen() throws IOException {
            if (closed) {
                throw new ClosedChannelException();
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
            // As on the JVM, a read of nothing answers 0 once the stream is closed too.
            if (len == 0) {
                return 0;
            }
            ensureOpen();
            int n = NativeFiles.read(fd, b, off, len);
            check(n);
            return n == 0 ? -1 : n;
        }

        /** As on the JVM, 0 for a pipe even when bytes wait in it (FilesAvailable). */
        @Override
        public int available() throws IOException {
            ensureOpen();
            return NativeFiles.sizeLeft(fd);
        }

        @Override
        public void close() throws IOException {
            if (!closed) {
                closed = true;
                check(NativeFiles.close(fd));
            }
        }
    }

    static final class Output extends OutputStream {
        private final int fd;
        private boolean closed;

        Output(int fd) {
            this.fd = fd;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] { (byte) b }, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            Objects.checkFromIndexSize(off, len, b.length);
            // As on the JVM, a write of nothing passes once the stream is closed too.
            if (len == 0) {
                return;
            }
            if (closed) {
                throw new ClosedChannelException();
            }
            check(NativeFiles.write(fd, b, off, len));
        }

        @Override
        public void close() throws IOException {
            if (!closed) {
                closed = true;
                check(NativeFiles.close(fd));
            }
        }
    }
}
