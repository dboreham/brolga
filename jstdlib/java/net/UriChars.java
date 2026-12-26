package java.net;

import java.nio.charset.StandardCharsets;

/**
 * The character categories of the {@link URI} class documentation, and the quoting and decoding of
 * escaped octets.
 */
final class UriChars {
    /** unreserved and punct: the user information. */
    static final int USER_INFO = 1;
    /** Those and {@code @}: a registry-based authority. */
    static final int AUTHORITY = 2;
    /** Those, {@code /} and {@code @}: the path. */
    static final int PATH = 4;
    /** unreserved and reserved: the query, the fragment and an opaque scheme-specific part. */
    static final int URIC = 8;
    /** An authority as a constructor quotes it: {@link #AUTHORITY} and the brackets. */
    static final int BRACKETED_AUTHORITY = 16;

    private static final String HEX = "0123456789ABCDEF";

    private static final byte[] ASCII = table();

    private UriChars() {
    }

    private static byte[] table() {
        byte[] table = new byte[128];
        int everywhere = USER_INFO | AUTHORITY | PATH | URIC | BRACKETED_AUTHORITY;
        for (char c = 0; c < 128; c++) {
            if (isAlphanumeric(c)) {
                table[c] = (byte) everywhere;
            }
        }
        allow(table, "_-!.~'()*", everywhere);
        allow(table, ",;:$&+=", everywhere);
        allow(table, "@", AUTHORITY | PATH | URIC | BRACKETED_AUTHORITY);
        allow(table, "/", PATH | URIC);
        allow(table, "?", URIC);
        allow(table, "[]", URIC | BRACKETED_AUTHORITY);
        return table;
    }

    private static void allow(byte[] table, String characters, int categories) {
        for (int i = 0; i < characters.length(); i++) {
            table[characters.charAt(i)] |= (byte) categories;
        }
    }

    static boolean isAlpha(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    static boolean isAlphanumeric(char c) {
        return isAlpha(c) || isDigit(c);
    }

    static boolean isHex(char c) {
        return isDigit(c) || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F';
    }

    private static int hexValue(char c) {
        return isDigit(c) ? c - '0' : (c | 0x20) - 'a' + 10;
    }

    /** Whether {@code c} may stand unescaped in a component of {@code category}. */
    static boolean allows(int category, char c) {
        return c < 128 ? (ASCII[c] & category) != 0 : isOther(c);
    }

    /** The "other" category, for a char outside US-ASCII. */
    private static boolean isOther(char c) {
        return !Character.isISOControl(c) && !Character.isSpaceChar(c);
    }

    static void appendEscape(StringBuilder out, int octet) {
        out.append('%').append(HEX.charAt(octet >> 4 & 0xF)).append(HEX.charAt(octet & 0xF));
    }

    /** Appends {@code s}, escaping every character {@code category} does not allow. */
    static void quote(StringBuilder out, String s, int category) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (allows(category, c)) {
                out.append(c);
            } else if (c < 128) {
                appendEscape(out, c);
            } else {
                // A control or a space outside US-ASCII, which is never half a surrogate pair.
                for (byte b : String.valueOf(c).getBytes(StandardCharsets.UTF_8)) {
                    appendEscape(out, b & 0xFF);
                }
            }
        }
    }

    /**
     * {@code raw} with its escaped octets decoded as UTF-8, or null for null. With
     * {@code keepBracketed}, what follows a {@code [} is left as written until a {@code ]}, so
     * that an IPv6 address and its scope stay as they were.
     */
    static String decode(String raw, boolean keepBracketed) {
        if (raw == null || raw.indexOf('%') < 0) {
            return raw;
        }
        int length = raw.length();
        StringBuilder out = new StringBuilder(length);
        byte[] octets = new byte[length / 3];
        boolean bracketed = false;
        int i = 0;
        while (i < length) {
            char c = raw.charAt(i);
            if (c == '%' && !bracketed) {
                int count = 0;
                do {
                    octets[count++] = (byte) (hexValue(raw.charAt(i + 1)) << 4
                            | hexValue(raw.charAt(i + 2)));
                    i += 3;
                } while (i < length && raw.charAt(i) == '%');
                out.append(new String(octets, 0, count, StandardCharsets.UTF_8));
                continue;
            }
            if (keepBracketed && (c == '[' || c == ']')) {
                bracketed = c == '[';
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }
}
