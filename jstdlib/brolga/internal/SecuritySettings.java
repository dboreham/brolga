package brolga.internal;

import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * What the library's classes ask about the security properties a program set. Only
 * {@code Security.setProperty} makes one, so a program without that call links none of the reading.
 */
public abstract class SecuritySettings {
    /** Null until the program sets a security property. */
    public static volatile SecuritySettings current;

    protected SecuritySettings() {}

    /** The generator {@code securerandom.strongAlgorithms} selects, or null while it is not set. */
    public abstract SecureRandom strongRandom() throws NoSuchAlgorithmException;

    /** What a new {@code DRBG} prints by {@code securerandom.drbg.config}, or null while unset. */
    public abstract String drbg() throws NoSuchAlgorithmException;

    /** The name cache's times, as the {@code networkaddress.cache} properties stand now. */
    public abstract NameCacheSettings nameCache();
}
