package brolga.internal;

/**
 * Name lookups for {@code java.net}. While one waits for the resolver, other threads run. A
 * lookup returns the length of its answer, which {@link #answer} then copies, before any other
 * lookup is made; or the negative {@code EAI} code it failed with.
 */
public final class NativeNames {
    /**
     * The addresses of a name in UTF-8 with no zero byte. Each is its length in one byte, its 4
     * or 16 bytes, and its scope id in 4 bytes, the highest first.
     */
    public static native int lookup(byte[] name, boolean ipv4Only);

    /** The name of an address of 4 or 16 bytes, in UTF-8. */
    public static native int reverse(byte[] address, int scope);

    public static native void answer(byte[] into);

    /** Stores the machine's name into {@code into}, of 256 bytes, and returns its length. */
    public static native int hostName(byte[] into);

    /** Stores what a failed lookup's code means into {@code into} and returns its length. */
    public static native int errorText(int code, byte[] into);

    private NativeNames() {}
}
