package java.net;

import brolga.internal.Nameprep;
import brolga.internal.Punycode;
import java.text.ParseException;

/**
 * Internationalized domain names: the ToASCII and ToUnicode operations of RFC 3490, on each label
 * of a name. What the RFC leaves open, the empty name and a root alone, the separators ToUnicode
 * writes and the messages, is as the fixtures {@code IdnErrors} and {@code IdnNames} print on the
 * JVM.
 */
public final class IDN {
    public static final int ALLOW_UNASSIGNED = 1;
    public static final int USE_STD3_ASCII_RULES = 2;

    private static final String ACE_PREFIX = "xn--";
    private static final int MAX_LABEL = 63;

    private IDN() {
    }

    public static String toASCII(String input, int flag) {
        // The root written alone: the one empty label before a separator that passes (IdnNames).
        if (input.length() == 1 && isDot(input.charAt(0))) {
            return ".";
        }
        StringBuilder name = new StringBuilder(input.length());
        int start = 0;
        for (int i = 0; i < input.length(); i++) {
            if (isDot(input.charAt(i))) {
                name.append(labelToAscii(input.substring(start, i), flag)).append('.');
                start = i + 1;
            }
        }
        // No label follows a separator at the end, and the empty name has none (IdnNames).
        if (start < input.length()) {
            name.append(labelToAscii(input.substring(start), flag));
        }
        return name.toString();
    }

    public static String toASCII(String input) {
        return toASCII(input, 0);
    }

    public static String toUnicode(String input, int flag) {
        StringBuilder name = new StringBuilder(input.length());
        int start = 0;
        for (int i = 0; i < input.length(); i++) {
            if (isDot(input.charAt(i))) {
                name.append(labelToUnicode(input.substring(start, i), flag)).append('.');
                start = i + 1;
            }
        }
        // An empty label stays empty, so what is left needs no test.
        return name.append(labelToUnicode(input.substring(start), flag)).toString();
    }

    public static String toUnicode(String input) {
        return toUnicode(input, 0);
    }

    private static boolean isDot(char c) {
        return c == '.' || c == '\u3002' || c == '\uff0e' || c == '\uff61';
    }

    private static boolean hasDot(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (isDot(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x80) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasAcePrefix(String s) {
        return s.length() >= ACE_PREFIX.length()
                && equalsAsciiIgnoreCase(s.substring(0, ACE_PREFIX.length()), ACE_PREFIX);
    }

    /** RFC 3490's comparison. {@code String.equalsIgnoreCase} would link the tables of every letter. */
    private static boolean equalsAsciiIgnoreCase(String a, String b) {
        if (a.length() != b.length()) {
            return false;
        }
        for (int i = 0; i < a.length(); i++) {
            if (lowerAscii(a.charAt(i)) != lowerAscii(b.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static int lowerAscii(char c) {
        return c >= 'A' && c <= 'Z' ? c - 'A' + 'a' : c;
    }

    private static String prepare(String label, int flag) {
        try {
            return Nameprep.prepare(label, (flag & ALLOW_UNASSIGNED) != 0);
        } catch (ParseException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** RFC 3490 section 4.1. */
    private static String labelToAscii(String label, int flag) {
        String s = isAscii(label) ? label : prepare(label, flag);
        if ((flag & USE_STD3_ASCII_RULES) != 0) {
            checkHostName(s);
        }
        if (!isAscii(s)) {
            if (hasAcePrefix(s)) {
                throw new IllegalArgumentException("The input starts with the ACE Prefix");
            }
            // The encoding has at least one character for each code point.
            if (s.codePointCount(0, s.length()) > MAX_LABEL - ACE_PREFIX.length()) {
                throw tooLong();
            }
            StringBuilder encoded = new StringBuilder(ACE_PREFIX);
            Punycode.encode(s, encoded);
            s = encoded.toString();
        }
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Empty label is not a legal name");
        }
        if (s.length() > MAX_LABEL) {
            throw tooLong();
        }
        return s;
    }

    private static IllegalArgumentException tooLong() {
        return new IllegalArgumentException("The label in the input is too long");
    }

    /** The host name syntax of RFC 1122 and RFC 1123: no ASCII but letters, digits and inner hyphens. */
    private static void checkHostName(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80 && !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                    || c >= '0' && c <= '9' || c == '-')) {
                throw new IllegalArgumentException("Contains non-LDH ASCII characters");
            }
        }
        if (s.startsWith("-") || s.endsWith("-")) {
            throw new IllegalArgumentException("Has leading or trailing hyphen");
        }
    }

    /** RFC 3490 section 4.2: the label itself when any step fails. */
    private static String labelToUnicode(String label, int flag) {
        try {
            String s = isAscii(label) ? label : prepare(label, flag);
            // ToASCII gives at most MAX_LABEL characters, so a longer label cannot match below.
            if (!hasAcePrefix(s) || s.length() > MAX_LABEL) {
                return label;
            }
            String decoded = Punycode.decode(s, ACE_PREFIX.length());
            // A label holds no separator, so text with one is no equivalent label (IdnNames).
            return decoded != null && !hasDot(decoded)
                    && equalsAsciiIgnoreCase(labelToAscii(decoded, flag), s)
                    ? decoded : label;
        } catch (IllegalArgumentException e) {
            return label;
        }
    }
}
