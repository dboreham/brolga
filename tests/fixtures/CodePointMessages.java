import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.function.IntFunction;

/**
 * Every method that checks a code point, on the smallest and largest value of each length in
 * hexadecimal and UTF-16, and the other messages and texts that write capital hexadecimal digits.
 */
public class CodePointMessages {
    static final int[] CODE_POINTS = {
        0, 0xF, 0x10, 0xFF, 0x100, 0xFFF, 0x1000, 0xD7FF, 0xD800, 0xDBFF, 0xDC00, 0xDFFF, 0xFFFF,
        0x10000, 0xFFFFF, 0x100000, 0x10FFFF,
        0x110000, 0xABCDEF, 0xFFFFFF, 0x1000000, 0xFEDCBA9, 0xFFFFFFF, 0x10000000, 0x7FFFFFFF,
        Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -0x10000000, -0x110000, -0x10000, -0xFF, -2, -1,
    };

    public static void main(String[] args) throws Exception {
        for (int codePoint : CODE_POINTS) {
            System.out.println("code point " + codePoint);
            check("toChars", codePoint, c -> units(new String(Character.toChars(c))));
            check("toChars into", codePoint, c -> {
                char[] into = new char[3];
                return Character.toChars(c, into, 1) + " " + units(new String(into));
            });
            check("toChars past the end", codePoint, c -> "" + Character.toChars(c, new char[1], 1));
            check("toString", codePoint, c -> units(Character.toString(c)));
            check("UnicodeBlock.of", codePoint, c -> "" + Character.UnicodeBlock.of(c));
            check("builder append", codePoint, c -> units(new StringBuilder("a").appendCodePoint(c).toString()));
            check("buffer append", codePoint, c -> units(new StringBuffer("a").appendCodePoint(c).toString()));
            for (int count : new int[] {-1, 0, 1, 2}) {
                check("builder repeat " + count, codePoint,
                        c -> units(new StringBuilder("a").repeat(c, count).toString()));
                check("buffer repeat " + count, codePoint,
                        c -> units(new StringBuffer("a").repeat(c, count).toString()));
            }
            check("new String", codePoint, c -> units(new String(new int[] {'a', c}, 0, 2)));
            check("%c", codePoint, c -> units(String.format("%c", c)));
            check("%C", codePoint, c -> "" + String.format("%C", c).length());
        }
        stores();
        escapes();
        references();
        uris();
    }

    static void check(String method, int codePoint, IntFunction<String> call) {
        String result;
        try {
            result = call.apply(codePoint);
        } catch (RuntimeException e) {
            result = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println("  " + method + ": " + result);
    }

    static String units(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            out.append(Integer.toHexString(text.charAt(i))).append(' ');
        }
        return out.toString();
    }

    /** Where toChars stops in an array too short for it, and what it has stored by then. */
    static void stores() {
        int[] indexes = {Integer.MIN_VALUE, -2, -1, 0, 1, 2, Integer.MAX_VALUE};
        for (int length = 0; length <= 2; length++) {
            for (int index : indexes) {
                for (int codePoint : new int[] {'A', 0x10000, 0x10FFFF}) {
                    char[] into = new char[length];
                    Arrays.fill(into, '.');
                    String result;
                    try {
                        result = "" + Character.toChars(codePoint, into, index);
                    } catch (ArrayIndexOutOfBoundsException e) {
                        result = e.getMessage();
                    }
                    System.out.println("store " + codePoint + " at " + index + ": " + result + " [ "
                            + units(new String(into)) + "]");
                }
            }
        }
    }

    static void escapes() {
        for (int c = 0; c < 0x80; c++) {
            escape((char) c);
        }
        for (char c : new char[] {0x80, 0xE9, 0xFF, 0x100, 0xFFF, 0x1000, 0xABCD, 0xD800, 0xDFFF, 0xFFFF}) {
            escape(c);
        }
    }

    static void escape(char c) {
        try {
            System.out.println("escape " + (int) c + ": " + units(("x\\" + c).translateEscapes()));
        } catch (IllegalArgumentException e) {
            System.out.println("escape " + (int) c + ": " + units(e.getMessage()));
        }
    }

    static void references() throws Exception {
        String[] references = {
            "#65", "#xFFFF", "#x10000", "#x10FFFF", "#x110000", "#1114112", "#xabcdef", "#xFFFFFF",
            "#x1000000", "#xFFFFFFF", "#x10000000", "#x7FFFFFFF", "#2147483647",
        };
        for (String reference : references) {
            String document = "<?xml version=\"1.0\"?>"
                    + "<!DOCTYPE properties SYSTEM \"http://java.sun.com/dtd/properties.dtd\">"
                    + "<properties><entry key=\"k\">&" + reference + ";</entry></properties>";
            Properties properties = new Properties();
            try {
                properties.loadFromXML(new ByteArrayInputStream(document.getBytes(StandardCharsets.UTF_8)));
                System.out.println(reference + ": " + units(properties.getProperty("k")));
            } catch (IllegalArgumentException e) {
                System.out.println(reference + ": " + e.getClass().getName() + ": " + e.getMessage());
            }
        }
    }

    /** The bytes of these names in UTF-8 cover both digits of an escape from 8 to F. */
    static void uris() {
        int[] codePoints = {
            0x80, 0x8A, 0xBF, 0xC0, 0xE9, 0x3FF, 0x7FF, 0x800, 0xABCD, 0xFFFD, 0x10000, 0x3FFFD, 0x10FFFD,
        };
        for (int codePoint : codePoints) {
            String name = "/nonexistent/" + Character.toString(codePoint);
            System.out.println(Integer.toHexString(codePoint) + " " + Path.of(name).toUri().toString());
        }
    }
}
