package java.security;

import java.nio.ByteBuffer;
import java.util.Objects;
import brolga.internal.MessageDigests;

/**
 * Cryptographic message digest. Members that take or return {@code java.security.Provider}
 * ({@code getInstance(String, Provider)} and {@code getProvider()}) are omitted.
 */
public abstract class MessageDigest extends MessageDigestSpi {
    private final String algorithm;
    private boolean builtIn;

    /** Whether an update came after the last digest or reset. Only {@link #toString} shows it. */
    private boolean updated;

    protected MessageDigest(String algorithm) {
        this.algorithm = algorithm;
    }

    public static MessageDigest getInstance(String algorithm) throws NoSuchAlgorithmException {
        if (algorithm == null) {
            throw new NullPointerException("null algorithm name");
        }
        MessageDigest md = MessageDigests.create(algorithm);
        if (md == null) {
            throw new NoSuchAlgorithmException(algorithm + " MessageDigest not available");
        }
        md.builtIn = true;
        return md;
    }

    public static MessageDigest getInstance(String algorithm, String provider)
            throws NoSuchAlgorithmException, NoSuchProviderException {
        Objects.requireNonNull(algorithm, "null algorithm name");
        if (provider == null || provider.isEmpty()) {
            throw new IllegalArgumentException("missing provider");
        }
        // The built-in digests are the JVM's "SUN" ones, and there is no other provider.
        if (!provider.equals("SUN")) {
            throw new NoSuchProviderException("no such provider: " + provider);
        }
        MessageDigest md = MessageDigests.create(algorithm);
        if (md == null) {
            throw new NoSuchAlgorithmException(
                    "no such algorithm: " + algorithm + " for provider SUN");
        }
        md.builtIn = true;
        return md;
    }

    public void update(byte input) {
        engineUpdate(input);
        updated = true;
    }

    public void update(byte[] input, int offset, int len) {
        if (input != null && input.length - offset >= len) {
            engineUpdate(input, offset, len);
            updated = true;
            return;
        }
        throw new IllegalArgumentException(input == null
                ? "No input buffer given" : "Input buffer too short");
    }

    public void update(byte[] input) {
        engineUpdate(input, 0, input.length);
        updated = true;
    }

    public final void update(ByteBuffer input) {
        if (input == null) {
            throw new NullPointerException();
        }
        engineUpdate(input);
        updated = true;
    }

    public byte[] digest() {
        byte[] result = engineDigest();
        updated = false;
        return result;
    }

    public int digest(byte[] buf, int offset, int len) throws DigestException {
        if (buf != null && buf.length - offset >= len) {
            int written = engineDigest(buf, offset, len);
            updated = false;
            return written;
        }
        throw new IllegalArgumentException(buf == null
                ? "No output buffer given" : "Output buffer too small for specified offset and length");
    }

    public byte[] digest(byte[] input) {
        update(input);
        return digest();
    }

    @Override
    public String toString() {
        return algorithm + " Message Digest from " + (builtIn ? "SUN" : "(no provider)")
                + (updated ? ", <in progress>\n" : ", <initialized>\n");
    }

    /**
     * Whether both hold the same bytes, or both are null. The time depends on the length of
     * {@code digesta} alone: each of its bytes is read once, against some byte of
     * {@code digestb}, and a difference only sets bits that are looked at after the last one.
     */
    public static boolean isEqual(byte[] digesta, byte[] digestb) {
        if (digesta == null || digestb == null) {
            return digesta == digestb;
        }
        // An array of no bytes has nothing to read, so one zero stands in for it. It is made for
        // every call, so that an empty array costs no allocation that another does not.
        byte[] standIn = new byte[1];
        byte[] other = digestb.length == 0 ? standIn : digestb;
        int differences = digesta.length ^ digestb.length;
        int at = 0;
        for (byte one : digesta) {
            differences |= one ^ other[at];
            // Around {@code other} without a branch: the subtraction is negative while the next
            // index is inside, and its sign keeps the index; past the end the mask is 0.
            at = (at + 1) & ((at + 1 - other.length) >> 31);
        }
        return differences == 0;
    }

    public void reset() {
        engineReset();
        updated = false;
    }

    public final String getAlgorithm() {
        return algorithm;
    }

    public final int getDigestLength() {
        int stated = engineGetDigestLength();
        return stated != 0 ? stated : lengthOfCopysDigest();
    }

    /** The length a digest has when the implementation does not state one, or 0 when it cannot be copied. */
    private int lengthOfCopysDigest() {
        try {
            return ((MessageDigest) clone()).digest().length;
        } catch (CloneNotSupportedException e) {
            return 0;
        }
    }

    @Override
    public Object clone() throws CloneNotSupportedException {
        return super.clone();
    }
}
