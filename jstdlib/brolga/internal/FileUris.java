package brolga.internal;

import java.net.URI;

/** What {@code new File(URI)} and {@code Path.of(URI)} ask of a {@code file:} URI. */
public final class FileUris {
    private FileUris() {
    }

    /**
     * The decoded path of {@code uri}, which the caller has found to be a hierarchical {@code file}
     * URI. The checks and their messages are the JVM's (fixture {@code UriFiles}).
     */
    public static String path(URI uri) {
        if (uri.getRawAuthority() != null) {
            throw new IllegalArgumentException("URI has an authority component");
        }
        if (uri.getRawFragment() != null) {
            throw new IllegalArgumentException("URI has a fragment component");
        }
        if (uri.getRawQuery() != null) {
            throw new IllegalArgumentException("URI has a query component");
        }
        String path = uri.getPath();
        if (path.isEmpty()) {
            throw new IllegalArgumentException("URI path component is empty");
        }
        return path;
    }
}
