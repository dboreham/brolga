import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.Random;
import java.util.regex.PatternSyntaxException;

/**
 * Bracket expressions of a glob at their edges: what each matches, or the whole error. A "[]"
 * after a class breaks the regular expression, so the error's pattern shows how the class was
 * spelled.
 */
public class GlobBrackets {
    static final String[] NAMES = {
        "a", "b", "m", "x", "z", "A", "Q", "t", "p", "L", "0", "4", "1", "-", "+", "^", "!", "&", "\\", "[", "]",
        "{", "}", ",", ".", "$", "(", "|", "=", "#", " ", "~", "_", "\t", "\n", "\u0007", "\u001b", "a/b", "aa",
    };

    static String printable(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append('<').append(Integer.toHexString(c)).append('>');
            }
        }
        return out.toString();
    }

    static void probe(String glob) {
        StringBuilder line = new StringBuilder(printable(glob)).append("  ");
        try {
            PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
            for (String name : NAMES) {
                line.append(matcher.matches(Path.of(name)) ? '1' : '0');
            }
        } catch (PatternSyntaxException e) {
            // After a quotation the JVM's index counts in another text than the pattern (docs/jdk-differences.md).
            boolean quoted = e.getPattern().contains("\\Q");
            line.append(e.getDescription()).append(" @").append(quoted ? "?" : e.getIndex())
                    .append(" in ").append(printable(e.getPattern()));
        }
        System.out.println(line);
    }

    public static void main(String[] args) {
        String[] classes = {
            // A hyphen first, last, after a range, and next to a bracket.
            "[-]", "[-a]", "[a-]", "[!-]", "[!-a]", "[!a-]", "[-a-c]", "[a-c-]", "[a-c-e]", "[a-c-/]", "[--]",
            "[!--]", "[--a]", "[---]", "[+--]", "[+--a]", "[+---]", "[a--]", "[a--b]", "[a-]-", "-[a]", "[a-[]",
            "[A-[]", "[A-[x]]", "[[-a]", "[[-[]", "[a-]]", "[]-a]", "[--]]",
            // '^' and '!' in each place.
            "[^]", "[^a]", "[a^]", "[^^]", "[^-]", "[^-a]", "[^--]", "[^^-]", "[^^-a]", "[a-^]", "[a-^-z]",
            "[!]", "[!!]", "[!^]", "[!^-]", "[!^-a]", "[!^^]", "[a!]", "[!!-#]", "[a^-z]",
            // '&', a backslash and '/'.
            "[&]", "[&&]", "[&&&]", "[!&&]", "[^&&]", "[a-z&&]", "[&&-z]", "[&-z&]", "[&-&&]", "[&-&-]",
            "[ -&&&]", "[\\]", "[\\\\]", "[\\]]", "[!\\[]", "[/]", "[a/]", "[!/]", "[^/]", "[-/]", "[^-/]",
            "[!-/]", "[/-a]", "[a-/]", "[+-/]", "[ -/]", "[a/-b]",
            // No end.
            "[", "[a", "[!", "[^", "[-", "[!-", "[^-", "[a-", "[ab-", "[a-b", "[a-b-", "{[a-", "{[a-}", "{[a-,b}",
            "[a-b]-[", "[+-/",
            // Reversed, empty, and classes beside groups.
            "[z-a]", "[b-a]", "[a-a]", "[]", "[]]", "{[}],b}", "{a,[b]}", "{[,],b}", "[[]", "[a[]",
            // The char 0.
            "[\0]", "[!\0]", "[\0-a]", "[\0--]", "[a-\0]", "[\0-\0]", "[-\0]", "[a\0", "[\0",
            // Surrogates.
            "[\ud83d\ude00]", "[!\ud83d\ude00]", "[a-\ud83d\ude00]", "[\ud83d\ude00-\ude02]",
            "[\ud83d\ude00-\uffff]", "[x\ud83d\ude00-\ude00]", "[\ud83d-\ude00]", "[\ude00\ud83d]",
            // A range that ends in a backslash is read with what follows it.
            "[+-\\]", "[+-\\t]", "[+-\\n]", "[+-\\x41]", "[+-\\x{7a}]", "[+-\\u007a]", "[+-\\0172]",
            "[+-\\Qa\\E]", "[+-\\cz]", "[+-\\w]", "[+-\\pL]", "[\0-\\p{L}]", "[\0-\\e]", "[\0-\\a]", "[\0-\\\\]",
            "[\0-\\[]", "[\0-\\&&]", "[!\0-\\t]",
        };
        for (String glob : classes) {
            probe(glob);
            probe(glob + "[]");
        }
        String alphabet = "[]]!^--&&\\/ab+z,{}\0";
        Random random = new Random(23);
        for (int round = 0; round < 500; round++) {
            StringBuilder glob = new StringBuilder("[");
            for (int n = random.nextInt(9); n >= 0; n--) {
                glob.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            probe(glob.append(random.nextBoolean() ? "]" : "][]").toString());
        }
    }
}
