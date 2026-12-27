package brolga.internal;

import com.sun.net.httpserver.Headers;

/**
 * The HTTP server's way to fix the headers it has read without checking them again.
 * {@code Headers} sets {@link #headers} when it is initialized.
 */
public abstract class HeaderAccess {
    public static HeaderAccess headers;

    /** Unchangeable headers of {@code checked}, which no program may have held. */
    public abstract Headers fixed(Headers checked);
}
