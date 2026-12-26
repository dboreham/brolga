package java.io;

import java.util.Enumeration;
import java.util.Objects;

/** Reads the streams of a sequence one after another, closing each as it ends. */
public class SequenceInputStream extends InputStream {
    private final Enumeration<? extends InputStream> streams;
    private InputStream in;

    public SequenceInputStream(Enumeration<? extends InputStream> e) {
        this.streams = e;
        next();
    }

    public SequenceInputStream(InputStream s1, InputStream s2) {
        this(new Enumeration<InputStream>() {
            private int index;

            @Override
            public boolean hasMoreElements() {
                return index < 2;
            }

            @Override
            public InputStream nextElement() {
                return index++ == 0 ? s1 : s2;
            }
        });
    }

    private void next() {
        in = streams.hasMoreElements() ? Objects.requireNonNull(streams.nextElement()) : null;
    }

    private void closeAndNext() throws IOException {
        in.close();
        next();
    }

    @Override
    public int available() throws IOException {
        return in == null ? 0 : in.available();
    }

    @Override
    public int read() throws IOException {
        while (in != null) {
            int c = in.read();
            if (c >= 0) {
                return c;
            }
            closeAndNext();
        }
        return -1;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        // After the last stream, every read is the end, whatever its arguments.
        if (in != null) {
            Objects.checkFromIndexSize(off, len, Objects.requireNonNull(b).length);
            if (len == 0) {
                return 0;
            }
        }
        while (in != null) {
            int count = in.read(b, off, len);
            // As on the JVM, a stream that reads nothing has ended.
            if (count > 0) {
                return count;
            }
            closeAndNext();
        }
        return -1;
    }

    @Override
    public long transferTo(OutputStream out) throws IOException {
        Objects.requireNonNull(out, "out");
        long total = 0;
        while (in != null) {
            total += in.transferTo(out);
            closeAndNext();
        }
        return total;
    }

    /** Closes every remaining stream. The first failure is thrown, holding the later ones. */
    @Override
    public void close() throws IOException {
        IOException failure = null;
        while (in != null) {
            try {
                in.close();
            } catch (IOException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
            next();
        }
        if (failure != null) {
            throw failure;
        }
    }
}
