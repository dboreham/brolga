package brolga.internal;

/** The network interface a scoped IPv6 literal names. */
public final class NativeInterfaces {
    /**
     * The scope id an address of {@code kind} gets from the interface of this name: 1 for
     * link-local, 2 for site-local, 0 for any other. -1 when no interface has the name, -2 when
     * the interface has no address of the kind.
     */
    public static native int scope(byte[] name, int kind);

    private NativeInterfaces() {}
}
