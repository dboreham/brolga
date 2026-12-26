package java.net;

import java.util.Arrays;
import java.util.Objects;

/**
 * An IP address, with the host name it was made with or has been looked up to have, if any.
 * Lookups go through {@link NameService}, which nothing else of this class reaches.
 */
public sealed class InetAddress implements java.io.Serializable permits Inet4Address, Inet6Address {
    /** {@code java.net.preferIPv4Stack}, read once: sockets and lookups are IPv4 only. */
    static final boolean IPV4_ONLY =
            "true".equalsIgnoreCase(System.getProperty("java.net.preferIPv4Stack"));

    /** {@code java.net.preferIPv6Addresses}, read once. */
    private static final String PREFERENCE = System.getProperty("java.net.preferIPv6Addresses");

    /** Whether a lookup's addresses stay in the resolver's order. */
    static final boolean SYSTEM_ORDER = "system".equalsIgnoreCase(PREFERENCE);

    static final boolean IPV6_FIRST = "true".equalsIgnoreCase(PREFERENCE);

    /** Whether the loopback and wildcard addresses are IPv6 ones (probe `Forms`). */
    private static final boolean IPV6_OWN = !IPV4_ONLY && (IPV6_FIRST || SYSTEM_ORDER);

    /** The host name, or null while the address has none. */
    String host;

    /** What a reverse lookup found, once one was asked for. */
    private String canonical;

    /** The address in network byte order: 4 bytes or 16. */
    final byte[] address;

    InetAddress(String host, byte[] address) {
        this.host = host;
        this.address = address;
    }

    public static InetAddress getByAddress(String host, byte[] addr) throws UnknownHostException {
        if (addr != null) {
            if (addr.length == Inet4Address.BYTES) {
                return new Inet4Address(host, addr.clone());
            }
            if (addr.length == Inet6Address.BYTES) {
                return Inet6Address.plain(host, addr.clone());
            }
        }
        throw new UnknownHostException("addr is of illegal length");
    }

    public static InetAddress getByAddress(byte[] addr) throws UnknownHostException {
        return getByAddress(null, addr);
    }

    public static InetAddress getLoopbackAddress() {
        if (IPV6_OWN) {
            byte[] six = new byte[Inet6Address.BYTES];
            six[Inet6Address.BYTES - 1] = 1;
            return new Inet6Address("localhost", six, 0, false);
        }
        return new Inet4Address("localhost", new byte[] {127, 0, 0, 1});
    }

    /** The one wildcard address, which every user shares (fixture `SocketAddresses`). */
    private static final class Wildcard {
        static final InetAddress ADDRESS = IPV6_OWN
                ? new Inet6Address("::", new byte[Inet6Address.BYTES], 0, false)
                : new Inet4Address("0.0.0.0", new byte[Inet4Address.BYTES]);
    }

    /** The wildcard address, as sockets report it when they are not bound to one address. */
    static InetAddress anyLocal() {
        return Wildcard.ADDRESS;
    }

    public static InetAddress getByName(String host) throws UnknownHostException {
        return resolve(host)[0];
    }

    public static InetAddress[] getAllByName(String host) throws UnknownHostException {
        return resolve(host).clone();
    }

    /** The addresses of a name or a literal, the loopback address for none. */
    private static InetAddress[] resolve(String host) throws UnknownHostException {
        if (host == null || host.isEmpty()) {
            return new InetAddress[] {getLoopbackAddress()};
        }
        InetAddress literal = literal(host);
        return literal != null ? new InetAddress[] {literal} : NameService.addresses(host);
    }

    /**
     * The address a literal stands for, or null when the text is a name to look up. Text that
     * only the loose POSIX form reads, and text with a colon or a bracket that is no IPv6
     * literal, is refused without a lookup (probes `Names`, `Forms`).
     */
    private static InetAddress literal(String host) throws UnknownHostException {
        byte[] four = AddressLiterals.ipv4(host, 0, host.length());
        if (four != null) {
            return new Inet4Address(null, four);
        }
        if (host.charAt(0) == '[' || host.indexOf(':') >= 0) {
            InetAddress six = AddressLiterals.ipv6(host);
            if (six == null) {
                throw new UnknownHostException(host + ": invalid IPv6 address literal");
            }
            return six;
        }
        if (AddressLiterals.posix(host) != null) {
            UnknownHostException refused = new UnknownHostException(host);
            refused.initCause(AddressLiterals.invalid(host));
            throw refused;
        }
        if (host.indexOf(0) >= 0) {
            throw new UnknownHostException("NUL character not allowed in hostname");
        }
        return null;
    }

    public static InetAddress getLocalHost() throws UnknownHostException {
        return NameService.localHost();
    }

    /** The name the address was made with, or else its reverse lookup, which it then keeps. */
    public String getHostName() {
        if (host == null) {
            host = NameService.nameOf(this);
        }
        return host;
    }

    public String getCanonicalHostName() {
        if (canonical == null) {
            canonical = NameService.nameOf(this);
        }
        return canonical;
    }

    /** A new object with the same address, scope and name. */
    InetAddress copy() {
        throw new AssertionError("each family copies its own addresses");
    }

    public static InetAddress ofLiteral(String ipAddressLiteral) {
        Objects.requireNonNull(ipAddressLiteral);
        byte[] four = AddressLiterals.ipv4(ipAddressLiteral, 0, ipAddressLiteral.length());
        if (four != null) {
            return new Inet4Address(null, four);
        }
        InetAddress six;
        try {
            six = AddressLiterals.ipv6(ipAddressLiteral);
        } catch (UnknownHostException refused) {
            throw AddressLiterals.invalid(ipAddressLiteral);
        }
        if (six != null) {
            return six;
        }
        throw AddressLiterals.invalid(ipAddressLiteral);
    }

    public byte[] getAddress() {
        return address.clone();
    }

    public String getHostAddress() {
        throw new AssertionError("each family formats its own addresses");
    }

    public boolean isMulticastAddress() {
        return false;
    }

    public boolean isAnyLocalAddress() {
        return false;
    }

    public boolean isLoopbackAddress() {
        return false;
    }

    public boolean isLinkLocalAddress() {
        return false;
    }

    public boolean isSiteLocalAddress() {
        return false;
    }

    public boolean isMCGlobal() {
        return false;
    }

    public boolean isMCNodeLocal() {
        return false;
    }

    public boolean isMCLinkLocal() {
        return false;
    }

    public boolean isMCSiteLocal() {
        return false;
    }

    public boolean isMCOrgLocal() {
        return false;
    }

    /** Addresses are equal when their bytes are: neither a name nor a scope counts. */
    @Override
    public boolean equals(Object obj) {
        return obj instanceof InetAddress other && Arrays.equals(address, other.address);
    }

    @Override
    public int hashCode() {
        throw new AssertionError("each family hashes its own addresses");
    }

    @Override
    public String toString() {
        return (host == null ? "" : host) + "/" + getHostAddress();
    }
}
