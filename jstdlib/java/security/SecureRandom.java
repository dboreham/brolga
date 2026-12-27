package java.security;

import java.util.Locale;
import java.util.Objects;
import java.util.Random;

import brolga.internal.SecuritySettings;

/**
 * Random numbers from the kernel's random source. This class buffers nothing and keeps no state from
 * a seed: each call of {@link #nextBytes} and {@link #generateSeed} calls {@code getrandom}, which
 * the C library may answer without a system call. The members that
 * take or return {@code java.security.Provider}, {@code SecureRandomSpi} or
 * {@code SecureRandomParameters} are omitted.
 */
public class SecureRandom extends Random {
    private static final String DEFAULT = "NativePRNG";

    /** The name {@link #getAlgorithm} gives. */
    private final String algorithm;

    /** The default algorithm's name upper-cased, which decides {@code toString} and reseeding. */
    private final String kind;

    /** What {@code toString} gives for a {@code DRBG} the program configured, or null. */
    private final String configured;

    // Random's constructor passes 0 to setSeed, which overrides see (fixture SecureRandoms).
    @SuppressWarnings("this-escape")
    public SecureRandom() {
        super(0L);
        algorithm = getClass() == SecureRandom.class ? DEFAULT : "unknown";
        kind = "NATIVEPRNG";
        configured = null;
    }

    public SecureRandom(byte[] seed) {
        this();
        // A seed could only add to bytes that are already fresh from the kernel.
        Objects.requireNonNull(seed);
    }

    private SecureRandom(String algorithm, String kind, String configured) {
        super(0L);
        this.algorithm = algorithm;
        this.kind = kind;
        this.configured = configured;
    }

    public static SecureRandom getInstance(String algorithm) throws NoSuchAlgorithmException {
        SecureRandom random = named(requireAlgorithm(algorithm));
        if (random == null) {
            throw new NoSuchAlgorithmException(algorithm + " SecureRandom not available");
        }
        return random;
    }

    public static SecureRandom getInstance(String algorithm, String provider)
            throws NoSuchAlgorithmException, NoSuchProviderException {
        requireAlgorithm(algorithm);
        if (provider == null || provider.isEmpty()) {
            throw new IllegalArgumentException("missing provider");
        }
        SecureRandom random = null;
        switch (provider) {
            case "SUN" -> random = named(algorithm);
            // The JVM's other providers on Linux, none of which has a SecureRandom.
            case "SunRsaSign", "SunEC", "SunJSSE", "SunJCE", "SunJGSS", "SunSASL", "XMLDSig",
                    "SunPCSC", "JdkLDAP", "JdkSASL", "SunPKCS11" -> { }
            default -> throw new NoSuchProviderException("no such provider: " + provider);
        }
        if (random == null) {
            throw new NoSuchAlgorithmException(
                    "no such algorithm: " + algorithm + " for provider " + provider);
        }
        return random;
    }

    public static SecureRandom getInstanceStrong() throws NoSuchAlgorithmException {
        SecuritySettings set = SecuritySettings.current;
        SecureRandom chosen = set == null ? null : set.strongRandom();
        return chosen != null ? chosen : getInstance("NativePRNGBlocking");
    }

    private static String requireAlgorithm(String algorithm) {
        if (algorithm == null) {
            throw new NullPointerException("null algorithm name");
        }
        return algorithm;
    }

    /**
     * The generator of a name, or null. {@code SHA1PRNG} is refused: seeded before its first use it
     * repeats its stream on the JVM, and kernel bytes cannot.
     */
    private static SecureRandom named(String algorithm) throws NoSuchAlgorithmException {
        String kind = algorithm.toUpperCase(Locale.ROOT);
        return switch (kind) {
            case "NATIVEPRNG", "NATIVEPRNGBLOCKING", "NATIVEPRNGNONBLOCKING" ->
                    new SecureRandom(algorithm, kind, null);
            case "DRBG" -> {
                SecuritySettings set = SecuritySettings.current;
                yield new SecureRandom(algorithm, kind, set == null ? null : set.drbg());
            }
            default -> null;
        };
    }

    public String getAlgorithm() {
        return algorithm;
    }

    @Override
    public String toString() {
        return switch (kind) {
            case "NATIVEPRNGBLOCKING" -> "Blocking";
            case "NATIVEPRNGNONBLOCKING" -> "NonBlocking";
            case "DRBG" -> configured != null ? configured : "Hash_DRBG,SHA-256,128,reseed_only";
            default -> DEFAULT;
        };
    }

    /** The seed is dropped: every byte comes from the kernel, which a seed cannot improve here. */
    public void setSeed(byte[] seed) {
        Objects.requireNonNull(seed);
    }

    // Passes a nonzero seed on as eight bytes, lowest first (fixture SecureRandoms).
    @Override
    public void setSeed(long seed) {
        if (seed != 0) {
            byte[] bytes = new byte[Long.BYTES];
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = (byte) (seed >>> (Byte.SIZE * i));
            }
            setSeed(bytes);
        }
    }

    /** Only {@code DRBG} reseeds, and it has nothing to do: no state outlives a call. */
    public void reseed() {
        if (!kind.equals("DRBG")) {
            throw new UnsupportedOperationException();
        }
    }

    @Override
    public void nextBytes(byte[] bytes) {
        randomBytes(Objects.requireNonNull(bytes));
    }

    // The top `bits` of the bytes read as a big-endian number, for every int (fixture SecureRandoms).
    @Override
    protected final int next(int bits) {
        int length = (bits + 7) / Byte.SIZE;
        byte[] bytes = new byte[length];
        nextBytes(bytes);
        int low = 0;
        // Walks from the last byte, the lowest one; only four fit.
        for (int place = 0; place < Math.min(length, Integer.BYTES); place++) {
            low |= (bytes[length - 1 - place] & 0xFF) << (Byte.SIZE * place);
        }
        return low >>> (length * Byte.SIZE - bits);
    }

    public byte[] generateSeed(int numBytes) {
        if (numBytes < 0) {
            throw new IllegalArgumentException("numBytes cannot be negative");
        }
        byte[] seed = new byte[numBytes];
        randomBytes(seed);
        return seed;
    }

    public static byte[] getSeed(int numBytes) {
        return new SecureRandom().generateSeed(numBytes);
    }

    private static native void randomBytes(byte[] b);
}
