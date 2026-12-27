package brolga.internal.httpserver;

/**
 * What one server allows a client, read as it is made. The properties and their defaults are those
 * the {@code jdk.httpserver} module page documents; the other limits are this server's own.
 */
final class Limits {
    private static final long SECOND = 1_000_000_000L;

    /** How long a request head may take, and the waiting a body or a response starts with. */
    static final long GRACE = 30 * SECOND;
    /** Each 500 bytes moved earn one more second of waiting. */
    static final long NANOS_PER_BYTE = SECOND / 500;
    /** What a line of the head block counts for beside its own length. */
    static final int LINE_OVERHEAD = 32;
    /** Bytes of request head a connection holds before it draws on the shared allowance. */
    static final int OWN_HEAD = 16 * 1024;
    /** The request heads all connections hold beyond their own allowance. */
    static final int SHARED_HEADS = 32 * 1024 * 1024;
    static final int CHUNK_LINE = 4096;

    final int headerBytes = number("sun.net.httpserver.maxReqHeaderSize", 393216, Integer.MAX_VALUE);
    final int headerFields = number("sun.net.httpserver.maxReqHeaders", 200, 200);
    final int idleSeconds = number("sun.net.httpserver.idleInterval", 30, 30);
    final int idleConnections = number("sun.net.httpserver.maxIdleConnections", 200, 0);
    final int connections = number("jdk.httpserver.maxConnections", 8192, 8192);
    final long drain = number("sun.net.httpserver.drainAmount", 65536, 0);
    /**
     * The times the program set, in nanoseconds, and 0 for none. The properties are in seconds
     * (JDK-8388426; fixture HttpServerTimes).
     */
    final long requestNanos = number("sun.net.httpserver.maxReqTime", 0, 0) * SECOND;
    final long responseNanos = number("sun.net.httpserver.maxRspTime", 0, 0) * SECOND;
    final boolean noDelay = Boolean.getBoolean("sun.net.httpserver.nodelay");

    /** The property's number, {@code ordinary} when there is none, {@code none} when not above 0. */
    private static int number(String name, int ordinary, int none) {
        String text = System.getProperty(name);
        if (text == null) {
            return ordinary;
        }
        try {
            long value = Long.parseLong(text);
            return value <= 0 ? none : (int) Math.min(value, Integer.MAX_VALUE);
        } catch (NumberFormatException ignored) {
            return ordinary;
        }
    }
}
