import java.net.IDN;

/**
 * Every character that Nameprep turns into text with a dot (RFC 3454, table B.2 with NFKC), at each place of a
 * label and with every set of flags, and what a second conversion makes of the result.
 */
public class IdnDots {
    static final int[] SEPARATORS = {'.', 0x3002, 0xff0e, 0xff61};
    static final int[] SINGLES = {0x2024, 0x2025, 0x2026, 0x33c2, 0x33c7, 0x33d8, 0xfe30, 0xfe52};

    static String shown(String text) {
        var b = new StringBuilder();
        for (char c : text.toCharArray()) {
            b.append(c > ' ' && c < 127 ? String.valueOf(c) : "\\u" + Integer.toHexString(c | 0x10000).substring(1));
        }
        return b.toString();
    }

    static String converted(String name, int flags) {
        try {
            return IDN.toASCII(name, flags);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static void show(int character) {
        String c = Character.toString(character);
        for (String name : new String[] {c, "a" + c + "b", c + "b", "a" + c, "a" + c + c + "b", "\u00fc" + c + "b"}) {
            var line = new StringBuilder(shown(name));
            for (int flags = 0; flags < 4; flags++) {
                String once = converted(name, flags);
                line.append(" | ").append(once == null ? "refused" : shown(once));
                if (once != null) {
                    String twice = converted(once, flags);
                    line.append(once.equals(twice) ? "" : " then " + (twice == null ? "refused" : shown(twice)));
                }
            }
            System.out.println(line + " | " + shown(IDN.toUnicode(name)));
        }
    }

    public static void main(String[] args) {
        for (int c : SEPARATORS) {
            show(c);
        }
        for (int c : SINGLES) {
            show(c);
        }
        for (int c = 0x2488; c <= 0x249b; c++) {
            show(c);
        }
        // Other characters that a host name can't hold and that pass without USE_STD3_ASCII_RULES.
        for (int c : new int[] {0, ' ', '/', '@', '_', ':', 0x7f, 0x2100, 0x2047}) {
            show(c);
        }
    }
}
