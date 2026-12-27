package brolga.internal.http;

import java.io.IOException;

/** Bytes that are not the message they should be, or that could be read in two ways. */
public final class Malformed extends IOException {
    public Malformed(String message) {
        super(message);
    }
}
