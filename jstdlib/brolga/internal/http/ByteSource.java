package brolga.internal.http;

import java.io.IOException;

/** A connection as a decoder reads it: both calls wait, and give -1 at the end of the stream. */
public interface ByteSource {
    int read() throws IOException;

    int read(byte[] b, int off, int len) throws IOException;
}
