import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.regex.PatternSyntaxException;

/** Globs and regular expressions that treat the Unicode forms of a name as the JVM on macOS doesn't. */
public class GlobFormDifferences {
    static void print(String what, String pattern, String name) {
        System.out.println(what + ": " + FileSystems.getDefault().getPathMatcher(pattern).matches(Path.of(name)));
    }

    static String text(String value) {
        StringBuilder out = new StringBuilder();
        value.codePoints().forEach(c -> out.append(c < 127 ? Character.toString(c) : "<" + Integer.toHexString(c) + ">"));
        return out.toString();
    }

    public static void main(String[] args) {
        print("a letter and a star match the letter with an accent", "glob:fe*", "fe\u0301");
        print("an omega matches the ohm sign", "glob:\u03a9", "\u2126");
        print("two question marks match three jamo", "glob:??", "\u1112\u1161\u11ab");
        print("two question marks match two marks that do not compose", "glob:??", "\u0344");
        print("a regular expression matches the other form", "regex:f\u00e9", "fe\u0301");
        print("a range from the Kelvin sign matches a K", "glob:[\u212a-\u212b]", "K");
        print("a range after a decomposed letter matches", "glob:fe\u0301[a-\u212a]", "fe\u0301b");
        print("a letter that stays two chars matches itself in brackets", "glob:[\u0958]", "\u0958");
        print("a negated letter and accent match the accented letter", "glob:[!e\u0301]", "\u00e9");
        print("a negated letter and accent match the letter", "glob:[!e\u0301]", "e");
        print("a negated letter and accent match the accent", "glob:[!e\u0301]", "\u0301");
        print("a decomposed letter in brackets matches the composed one", "glob:f[e\u0301]", "f\u00e9");
        print("a decomposed letter in brackets matches the letter alone", "glob:f[e\u0301]", "fe");
        print("three jamo in brackets match their syllable", "glob:[\u1112\u1161\u11ab]", "\ud55c");
        print("a range with a backslash before the Kelvin sign matches a K", "glob:[A-\\\u212a]", "K");
        print("a backslash and the Kelvin sign match a K", "glob:[\\\u212a]", "K");
        // Only what is listed gets its other form, and not a char inside a range.
        print("a negated range matches the Kelvin sign in it", "glob:[!\u2129-\u212b]", "\u212a");

        // A bracket expression keeps to what is written in it, whatever its chars would compose to.
        String[] names = {
            "B", "L", "a", "b", "e", "f", "z", "\u00e9", "\u0301", "\u0302", "\u0323", "\u0915", "\u093c", "\uff21",
            "\ud834\udd57", "\ud834\udd65", "\ud83d\ude00",
        };
        String[] globs = {
            // A mark after a range.
            "[a-e\u0301]", "[a-e\u0323\u0301]", "[a-\u0301\u0323]", "[!a-e\u0301]",
            // A mark that starts one.
            "[e\u0301-\u0302]", "[\u0301\u0323-\u0330]", "[!e\u0301-\u0302]",
            // An end that composes to a char before or after the other end.
            "[A-\u212a]", "[a-\u212a]", "[!a-\u212a]", "[\u212a-\u212b]",
            // A char that is two in Form C.
            "[\u0958]", "[!\u0958]", "[\u0958-\u0960]", "[\ud834\udd5e]", "[!\ud834\udd5e]",
            // An end outside the BMP.
            "[!\u212a-\ud83d\ude00]",
            // A backslash as the end of a range, which the regular expression reads with what follows.
            "[A-\\\u212a]", "[A-\\e\u0301]",
        };
        for (String glob : globs) {
            PathMatcher matcher;
            try {
                matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
            } catch (PatternSyntaxException e) {
                System.out.println(text(glob) + " is refused: " + text(e.getPattern()));
                continue;
            }
            StringBuilder line = new StringBuilder(text(glob)).append(":");
            for (String name : names) {
                if (matcher.matches(Path.of(name))) {
                    line.append(' ').append(text(name));
                }
            }
            System.out.println(line);
        }
    }
}
