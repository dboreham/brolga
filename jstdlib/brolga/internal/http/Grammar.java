package brolga.internal.http;

import java.util.ArrayList;
import java.util.List;

/** The pieces of RFC 9110's grammar that a message's parts are checked against. */
public final class Grammar {
    private Grammar() {}

    /** A character of a token (RFC 9110, 5.6.2). */
    public static boolean isTokenChar(char c) {
        return isAlphaNumeric(c) || "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
    }

    public static boolean isToken(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!isTokenChar(text.charAt(i))) {
                return false;
            }
        }
        return !text.isEmpty();
    }

    /** Visible octets, spaces and tabs (RFC 9110, 5.5): nothing that could end a line. */
    public static boolean isFieldValue(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c < ' ' && c != '\t') || c == 0x7f || c > 0xff) {
                return false;
            }
        }
        return true;
    }

    /** {@code text} without the spaces and tabs at its ends. */
    public static String trim(String text) {
        int from = 0;
        int to = text.length();
        while (from < to && isBlank(text.charAt(from))) {
            from++;
        }
        while (to > from && isBlank(text.charAt(to - 1))) {
            to--;
        }
        return text.substring(from, to);
    }

    /** The parts between each {@code separator}, without the cost of a pattern. */
    public static List<String> split(String text, char separator) {
        List<String> parts = new ArrayList<>();
        int from = 0;
        for (int at = text.indexOf(separator); at >= 0; at = text.indexOf(separator, from)) {
            parts.add(text.substring(from, at));
            from = at + 1;
        }
        parts.add(text.substring(from));
        return parts;
    }

    /** Whether {@code word} is one of the elements of a comma-separated field line. */
    public static boolean hasElement(String line, String word) {
        for (String element : split(line, ',')) {
            if (trim(element).equalsIgnoreCase(word)) {
                return true;
            }
        }
        return false;
    }

    /** A {@code Host} field's value: a host of RFC 3986 and perhaps a port (RFC 9110, 7.2). */
    public static boolean isHostAndPort(String text) {
        int end;
        if (text.startsWith("[")) {
            end = text.indexOf(']') + 1;
            if (end < 3) {
                return false;
            }
            for (int i = 1; i < end - 1; i++) {
                char c = text.charAt(i);
                if (!isHex(c) && c != ':' && c != '.') {
                    return false;
                }
            }
        } else {
            int colon = text.indexOf(':');
            end = colon < 0 ? text.length() : colon;
            if (end == 0) {
                return false;
            }
            for (int i = 0; i < end; i++) {
                char c = text.charAt(i);
                if (c == '%') {
                    if (i + 2 >= end || !isHex(text.charAt(i + 1)) || !isHex(text.charAt(i + 2))) {
                        return false;
                    }
                } else if (!isAlphaNumeric(c) && "-._~!$&'()*+,;=".indexOf(c) < 0) {
                    return false;
                }
            }
        }
        if (end == text.length()) {
            return true;
        }
        if (text.charAt(end) != ':' || end + 1 == text.length()) {
            return false;
        }
        int port = 0;
        for (int i = end + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9' || port > 65535) {
                return false;
            }
            port = port * 10 + (c - '0');
        }
        return port <= 65535;
    }

    private static boolean isAlphaNumeric(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    public static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }
}
