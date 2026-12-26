package java.net;

import java.util.Objects;

/** An IPv4 address. */
public final class Inet4Address extends InetAddress {
    static final int BYTES = 4;

    Inet4Address(String host, byte[] address) {
        super(host, address);
    }

    public static Inet4Address ofLiteral(String ipAddressLiteral) {
        Objects.requireNonNull(ipAddressLiteral);
        byte[] four = AddressLiterals.ipv4(ipAddressLiteral, 0, ipAddressLiteral.length());
        if (four == null) {
            throw AddressLiterals.invalid(ipAddressLiteral);
        }
        return new Inet4Address(null, four);
    }

    public static Inet4Address ofPosixLiteral(String posixIPAddressLiteral) {
        Objects.requireNonNull(posixIPAddressLiteral);
        byte[] four = AddressLiterals.posix(posixIPAddressLiteral);
        if (four == null) {
            throw AddressLiterals.invalid(posixIPAddressLiteral);
        }
        return new Inet4Address(null, four);
    }

    @Override
    InetAddress copy() {
        return new Inet4Address(host, address);
    }

    private int part(int index) {
        return address[index] & 0xff;
    }

    @Override
    public String getHostAddress() {
        return part(0) + "." + part(1) + "." + part(2) + "." + part(3);
    }

    /** The address read as one number. */
    @Override
    public int hashCode() {
        return part(0) << 24 | part(1) << 16 | part(2) << 8 | part(3);
    }

    /** 224.0.0.0/4. */
    @Override
    public boolean isMulticastAddress() {
        return (part(0) & 0xf0) == 0xe0;
    }

    @Override
    public boolean isAnyLocalAddress() {
        return hashCode() == 0;
    }

    /** 127.0.0.0/8. */
    @Override
    public boolean isLoopbackAddress() {
        return part(0) == 127;
    }

    /** 169.254.0.0/16. */
    @Override
    public boolean isLinkLocalAddress() {
        return part(0) == 169 && part(1) == 254;
    }

    /** The private networks of RFC 1918. */
    @Override
    public boolean isSiteLocalAddress() {
        return part(0) == 10
                || part(0) == 172 && (part(1) & 0xf0) == 16
                || part(0) == 192 && part(1) == 168;
    }

    /** 224.0.1.0 to 238.255.255.255. */
    @Override
    public boolean isMCGlobal() {
        return part(0) >= 224 && part(0) <= 238 && !isMCLinkLocal();
    }

    /** 224.0.0.0/24. */
    @Override
    public boolean isMCLinkLocal() {
        return part(0) == 224 && part(1) == 0 && part(2) == 0;
    }

    /** 239.255.0.0/16, the local scope of RFC 2365. */
    @Override
    public boolean isMCSiteLocal() {
        return part(0) == 239 && part(1) == 255;
    }

    /** 239.192.0.0/14, the organization scope of RFC 2365. */
    @Override
    public boolean isMCOrgLocal() {
        return part(0) == 239 && (part(1) & 0xfc) == 192;
    }
}
