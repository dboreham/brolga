package java.net;

import java.util.Objects;

/** A proxy's kind and address, or {@link #NO_PROXY} for a direct connection. */
public class Proxy {
    public enum Type {
        DIRECT, HTTP, SOCKS
    }

    private final Type type;
    private final SocketAddress address;

    public static final Proxy NO_PROXY = new Proxy();

    private Proxy() {
        type = Type.DIRECT;
        address = null;
    }

    /** A null type is taken as it is (probe `HcProxy`, "null type"). */
    public Proxy(Type type, SocketAddress sa) {
        if (type == Type.DIRECT || !(sa instanceof InetSocketAddress)) {
            throw new IllegalArgumentException(
                    "type " + type + " is not compatible with address " + sa);
        }
        this.type = type;
        this.address = sa;
    }

    public Type type() {
        return type;
    }

    public SocketAddress address() {
        return address;
    }

    @Override
    public String toString() {
        return type == Type.DIRECT ? "DIRECT" : type + " @ " + address;
    }

    @Override
    public final boolean equals(Object obj) {
        return obj instanceof Proxy other && type == other.type
                && Objects.equals(address, other.address);
    }

    @Override
    public final int hashCode() {
        return Objects.hash(type, address);
    }
}
