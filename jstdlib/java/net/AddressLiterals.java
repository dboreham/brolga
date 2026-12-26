package java.net;

import java.nio.charset.StandardCharsets;

import brolga.internal.NativeInterfaces;

/**
 * Reads the textual forms of an IP address. Only ASCII digits count, and no name is looked up;
 * a scope may name an interface of this machine. Every reader returns null for text that is not
 * of its form.
 */
final class AddressLiterals {
    private AddressLiterals() {}

    /**
     * The message shows the literal with each run of spaces as one, and none at its ends, so it
     * ends at the colon when nothing else is left. Tabs and other controls are shown.
     */
    static IllegalArgumentException invalid(String literal) {
        StringBuilder message = new StringBuilder("Invalid IP address literal:");
        boolean space = true;
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c == ' ') {
                space = true;
            } else {
                if (space) {
                    message.append(' ');
                    space = false;
                }
                message.append(c);
            }
        }
        return new IllegalArgumentException(message.toString());
    }

    /** The length of the longest dotted quad, {@code 255.255.255.255}. */
    private static final int LONGEST_QUAD = 15;

    /**
     * One to four decimal numbers separated by dots, from {@code from} to {@code to}. Each but
     * the last is one byte, and the last fills the bytes that are left. Zeros may lead a number,
     * but the whole is no longer than the longest quad.
     */
    static byte[] ipv4(String text, int from, int to) {
        if (to - from > LONGEST_QUAD) {
            return null;
        }
        long[] numbers = new long[Inet4Address.BYTES];
        int count = 0;
        long value = 0;
        int digits = 0;
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                value = value * 10 + (c - '0');
                digits++;
                if (value > 0xffff_ffffL) {
                    return null;
                }
            } else if (c == '.' && digits > 0 && count < numbers.length - 1) {
                numbers[count++] = value;
                value = 0;
                digits = 0;
            } else {
                return null;
            }
        }
        return digits == 0 ? null : quad(numbers, count, value);
    }

    /**
     * The loose form of {@code Inet4Address.ofPosixLiteral}: as {@link #ipv4}, but a number
     * that begins with {@code 0x} is hexadecimal, one that begins with 0 is octal, and no
     * length is too long.
     */
    static byte[] posix(String text) {
        long[] numbers = new long[Inet4Address.BYTES];
        int count = 0;
        int i = 0;
        int end = text.length();
        while (true) {
            int radix = 10;
            if (i < end && text.charAt(i) == '0') {
                radix = 8;
                if (i + 1 < end && (text.charAt(i + 1) == 'x' || text.charAt(i + 1) == 'X')) {
                    radix = 16;
                    i += 2;
                }
            }
            long value = 0;
            int digits = 0;
            for (; i < end && text.charAt(i) != '.'; i++) {
                int digit = hexadecimal(text.charAt(i));
                if (digit < 0 || digit >= radix) {
                    return null;
                }
                value = value * radix + digit;
                digits++;
                if (value > 0xffff_ffffL) {
                    return null;
                }
            }
            if (digits == 0) {
                return null;
            }
            if (i == end) {
                return quad(numbers, count, value);
            }
            if (count == numbers.length - 1) {
                return null;
            }
            numbers[count++] = value;
            i++;
        }
    }

    /** Four bytes: one for each of the {@code count} numbers, and the rest for {@code last}. */
    private static byte[] quad(long[] numbers, int count, long last) {
        byte[] bytes = new byte[Inet4Address.BYTES];
        for (int i = 0; i < count; i++) {
            if (numbers[i] > 0xff) {
                return null;
            }
            bytes[i] = (byte) numbers[i];
        }
        if (last >= 1L << 8 * (Inet4Address.BYTES - count)) {
            return null;
        }
        for (int i = Inet4Address.BYTES - 1; i >= count; i--) {
            bytes[i] = (byte) last;
            last >>>= 8;
        }
        return bytes;
    }

    /**
     * Up to eight hexadecimal groups, where one {@code ::} stands for the groups left out and a
     * dotted quad may take the place of the last two; optionally in brackets, and optionally with
     * a scope after {@code %}: a number, or else the name of an interface. A mapped IPv4 address
     * comes back as that address, and may not have a scope. The exception is for a literal whose
     * scope cannot be had.
     */
    static InetAddress ipv6(String text) throws UnknownHostException {
        int from = 0;
        int to = text.length();
        if (to > 0 && text.charAt(0) == '[') {
            if (text.charAt(to - 1) != ']') {
                return null;
            }
            from = 1;
            to--;
        }
        String zone = null;
        int percent = text.indexOf('%', from);
        if (percent >= 0 && percent < to) {
            zone = text.substring(percent + 1, to);
            if (zone.isEmpty()) {
                return null;
            }
            to = percent;
        }
        byte[] bytes = groups(text, from, to);
        if (bytes == null) {
            return null;
        }
        if (Inet6Address.isMapped(bytes)) {
            if (zone != null) {
                throw new UnknownHostException(text + ": invalid IPv4-mapped address");
            }
            return Inet6Address.plain(null, bytes);
        }
        if (zone == null) {
            return new Inet6Address(null, bytes, 0, false);
        }
        long number = number(zone);
        if (number >= 0) {
            return new Inet6Address(null, bytes, (int) number, true);
        }
        Inet6Address unscoped = new Inet6Address(null, bytes, 0, false);
        int kind = unscoped.isLinkLocalAddress() ? 1 : unscoped.isSiteLocalAddress() ? 2 : 0;
        int found = NativeInterfaces.scope(zone.getBytes(StandardCharsets.UTF_8), kind);
        if (found == -1) {
            throw new UnknownHostException("no such interface " + zone);
        }
        if (found < 0) {
            throw new UnknownHostException("no scope_id found");
        }
        return new Inet6Address(null, bytes, found, true, zone);
    }

    /** The scope number {@code zone} writes, or -1. It is not empty. */
    private static long number(String zone) {
        long value = 0;
        for (int i = 0; i < zone.length(); i++) {
            char c = zone.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            value = value * 10 + (c - '0');
            if (value > Integer.MAX_VALUE) {
                return -1;
            }
        }
        return value;
    }

    private static int hexadecimal(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        return c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
    }

    /** The 16 bytes of the groups from {@code from} to {@code to}. */
    private static byte[] groups(String text, int from, int to) {
        int[] groups = new int[Inet6Address.BYTES / 2];
        int count = 0;
        int gap = -1;
        int at = from;
        if (at + 1 < to && text.charAt(at) == ':' && text.charAt(at + 1) == ':') {
            gap = 0;
            at += 2;
        }
        while (at < to) {
            int end = at;
            int value = 0;
            // Any number of zeros may lead a group.
            while (end < to && value <= 0xffff && hexadecimal(text.charAt(end)) >= 0) {
                value = value * 16 + hexadecimal(text.charAt(end));
                end++;
            }
            if (end < to && text.charAt(end) == '.') {
                byte[] quad = ipv4(text, at, to);
                if (quad == null || count > groups.length - 2 || dots(text, at, to) != 3) {
                    return null;
                }
                groups[count++] = (quad[0] & 0xff) << 8 | quad[1] & 0xff;
                groups[count++] = (quad[2] & 0xff) << 8 | quad[3] & 0xff;
                break;
            }
            if (end == at || value > 0xffff || count == groups.length) {
                return null;
            }
            groups[count++] = value;
            if (end == to) {
                break;
            }
            if (text.charAt(end) != ':') {
                return null;
            }
            if (end + 1 < to && text.charAt(end + 1) == ':') {
                if (gap >= 0) {
                    return null;
                }
                gap = count;
                at = end + 2;
            } else {
                at = end + 1;
                if (at == to) {
                    return null;
                }
            }
        }
        // A "::" stands for one group at least.
        if (gap < 0 ? count != groups.length : count == groups.length) {
            return null;
        }
        byte[] bytes = new byte[Inet6Address.BYTES];
        int before = gap < 0 ? count : gap;
        for (int i = 0; i < count; i++) {
            int slot = i < before ? i : groups.length - count + i;
            bytes[2 * slot] = (byte) (groups[i] >> 8);
            bytes[2 * slot + 1] = (byte) groups[i];
        }
        return bytes;
    }

    private static int dots(String text, int from, int to) {
        int dots = 0;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '.') {
                dots++;
            }
        }
        return dots;
    }
}
