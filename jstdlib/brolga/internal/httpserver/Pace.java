package brolga.internal.httpserver;

/**
 * How long one transfer may still wait for the peer: up to a fixed end if the program set a time.
 * Otherwise each 500 bytes moved earn a second, and no more than the cap is ever saved up.
 */
public final class Pace {
    /** The most a request body saves up; the tests shorten it through {@code TestHooks}. */
    static volatile long requestCap = Limits.GRACE;
    /**
     * The most a response saves up. It is long because a full send buffer takes a write again only
     * after about a megabyte has left, which a slow client needs minutes for.
     */
    static volatile long responseCap = 10 * Limits.GRACE;

    private final long end;
    private final long cap;
    private long credit;

    /** {@code end} is a {@code System.nanoTime} value, or 0 for the floor rate. */
    Pace(long end, long cap) {
        this.end = end;
        this.cap = cap;
        credit = Math.min(Limits.GRACE, cap);
    }

    /** For {@code TestHooks}: transfers that begin from now on save up no more than this. */
    public static void shortenCaps(long nanos) {
        requestCap = nanos;
        responseCap = nanos;
    }

    long left() {
        return end != 0 ? end - System.nanoTime() : credit;
    }

    void count(long nanos, long bytes) {
        credit = Math.min(cap, credit - nanos + bytes * Limits.NANOS_PER_BYTE);
    }
}
