import java.util.regex.Pattern;

// Constructs of java.util.regex.Pattern that are not supported.
public class RegexConstructs {
    public static void main(String[] args) {
        System.out.println(finds("\\X", 0, "e\u0301"));
        System.out.println(finds("a\\b{g}", 0, "ab"));
        System.out.println(finds("\\N{LATIN SMALL LETTER A}", 0, "a"));
        System.out.println(finds("e\u0301", Pattern.CANON_EQ, "\u00e9"));
    }

    private static String finds(String regex, int flags, String text) {
        try {
            return "" + Pattern.compile(regex, flags).matcher(text).find();
        } catch (UnsupportedOperationException | IllegalArgumentException e) {
            return e.getClass().getSimpleName();
        }
    }
}
