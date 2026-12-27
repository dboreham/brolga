package brolga.internal;

/**
 * How long the name cache keeps things, and the addresses it may still use once their lifetime is
 * over and the resolver fails. The name cache guards every call.
 */
public interface NameCacheSettings {
    /** How many nanoseconds a lookup's answer, or its failure, is kept. */
    long lifetime(boolean found);

    /** Records a successful lookup of a name. */
    void found(String name, Object[] addresses);

    /** The addresses of a name that may still be used although the resolver fails, or null. */
    Object[] stale(String name);

    /** How many nanoseconds until the next try, after one that left the stale addresses in use. */
    long retryAfter(String name);

    /** Drops what may be used of a name. */
    void forget(String name);
}
