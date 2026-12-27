package brolga.internal;

import java.io.IOException;

/** A socket's input that can be waited for without taking from it. */
public interface ReadWait {
    /**
     * Returns once a read would not wait. The socket's time limit and its failures are those of a
     * read.
     */
    void awaitReadable() throws IOException;
}
