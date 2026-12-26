package java.net;

/** An IP address, or a host name that nothing has resolved, with a port. */
public class InetSocketAddress extends SocketAddress {
    /** The name of an unresolved address, and null in a resolved one. */
    private final String unresolved;

    /** Null in an unresolved address. */
    private final InetAddress address;

    private final int port;

    /** One instance for every address that names none, as the probe shows at "wild again". */
    private static final InetAddress WILDCARD = InetAddress.anyLocal();

    public InetSocketAddress(int port) {
        this(WILDCARD, port);
    }

    public InetSocketAddress(InetAddress addr, int port) {
        this(null, addr == null ? WILDCARD : addr, port);
    }

    /**
     * Takes an unresolved name or an address, and leaves the other null. A bad port is reported
     * before a missing name, as the probe InetSocketAddressProbe shows at "null name -1".
     */
    private InetSocketAddress(String unresolved, InetAddress address, int port) {
        if (port < 0 || port > 0xffff) {
            throw new IllegalArgumentException("port out of range:" + port);
        }
        if (unresolved == null && address == null) {
            throw new IllegalArgumentException("hostname can't be null");
        }
        super();
        this.unresolved = unresolved;
        this.address = address;
        this.port = port;
    }

    /** Looks the name up; one that cannot be found leaves the address unresolved. */
    public InetSocketAddress(String hostname, int port) {
        if (hostname == null) {
            throw new IllegalArgumentException("hostname can't be null");
        }
        if (port < 0 || port > 0xffff) {
            throw new IllegalArgumentException("port out of range:" + port);
        }
        InetAddress found = null;
        try {
            found = InetAddress.getByName(hostname);
        } catch (UnknownHostException unknown) {
            // The name stays, unresolved.
        }
        this.unresolved = found == null ? hostname : null;
        this.address = found;
        this.port = port;
    }

    public final String getHostName() {
        return address == null ? unresolved : address.getHostName();
    }

    public static InetSocketAddress createUnresolved(String host, int port) {
        return new InetSocketAddress(host, null, port);
    }

    public final int getPort() {
        return port;
    }

    public final InetAddress getAddress() {
        return address;
    }

    public final String getHostString() {
        if (address == null) {
            return unresolved;
        }
        return address.host != null ? address.host : address.getHostAddress();
    }

    public final boolean isUnresolved() {
        return address == null;
    }

    @Override
    public String toString() {
        String where;
        if (address == null) {
            where = unresolved + "/<unresolved>";
        } else if (address instanceof Inet6Address) {
            where = (address.host == null ? "" : address.host) + "/[" + address.getHostAddress() + "]";
        } else {
            where = address.toString();
        }
        return where + ":" + port;
    }

    /** Ports, and then addresses, or for unresolved ones their names with case ignored. */
    @Override
    public final boolean equals(Object obj) {
        if (!(obj instanceof InetSocketAddress other) || port != other.port) {
            return false;
        }
        return address == null
                ? other.address == null && unresolved.equalsIgnoreCase(other.unresolved)
                : address.equals(other.address);
    }

    @Override
    public final int hashCode() {
        int where = address == null
                ? unresolved.toLowerCase(java.util.Locale.ROOT).hashCode()
                : address.hashCode();
        return where + port;
    }
}
