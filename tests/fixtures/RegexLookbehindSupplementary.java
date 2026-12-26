import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * Lookbehinds over characters outside the BMP, in patterns that hold a surrogate after the
 * lookbehind's opening, where the JVM counts in code points as the documentation reads.
 */
public class RegexLookbehindSupplementary {
    private static final String E = "\ud83d\ude00";
    private static final String M = "\ud83d\udcb0";
    private static final String HIGH = "\ud83d";
    private static final String LOW = "\ude00";

    public static void main(String[] args) {
        String text = "price " + M + "42";
        System.out.println(show(text.replaceAll("(?<=" + M + ")\\d+", "N")));
        System.out.println(show(text.replaceAll("(?<!" + M + ")42", "N")));
        System.out.println(show(Arrays.toString(("a" + E + "b").split("(?<=" + E + ")"))));

        String[] bodies = {
            E, M + E, "x" + E, E + "x", E + E, E + "|ab", "(?:" + E + "|" + M + M + ")x", E + "?",
            E + "{2}", E + "{0,3}", "(?:x" + E + "){1,2}", "(" + E + "){2}", "[" + E + M + "]",
            "[" + M + "-" + E + "a-z]{2}", "\\Q" + E + "\\E", "a?" + E + "?b", ".(?<=" + E + ")",
            ".(?<!" + E + ")", "(?=" + E + ").", "(?<=" + E + ").", HIGH, LOW, HIGH + "x", LOW + "x",
        };
        String[] texts = {
            "", "4", E + "4", "x" + E + "4", M + "4", E + E + "4", "ab" + E + E + E, E + "a" + E,
            "a" + E + "b" + M + M + "x4", "x" + E + "x" + E, HIGH + "x" + LOW + E, LOW + HIGH + "x4",
            "x" + HIGH + E + LOW + "x", HIGH + "4", LOW + "4",
        };
        for (String body : bodies) {
            for (String kind : new String[] {"(?<=", "(?<!"}) {
                for (String s : texts) {
                    find(kind + body + ")", 0, s);
                    find(kind + body + ")4", 0, s);
                }
            }
        }

        // After a lookahead and after another lookbehind.
        for (String s : texts) {
            find("(?=4)(?<=" + E + ")", 0, s);
            find("(?<=" + E + ")(?<!x" + E + ")", 0, s);
            find("(?<!" + M + ")(?<=" + E + "|x)", 0, s);
        }

        String upper = "\ud801\udc00";
        String lower = "\ud801\udc28";
        int ignoreCase = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        for (String s : new String[] {upper + "4", lower + "4", lower + upper + "a4", "4"}) {
            find("(?<=" + lower + ")4", ignoreCase, s);
            find("(?<!" + upper + "{2}a)4", ignoreCase, s);
            find("(?<= \\x{10428} a ) 4  # " + M + "\n", ignoreCase | Pattern.COMMENTS, s);
        }
        find("(?<=" + E + ")", Pattern.LITERAL, "(?<=" + E + ")" + E);

        String regions = "x" + E + E + "y" + E;
        for (String body : new String[] {E, E + E, "x" + E}) {
            var matcher = Pattern.compile("(?<=" + body + ").").matcher(regions);
            for (int from = 0; from <= regions.length(); from++) {
                for (boolean transparent : new boolean[] {false, true}) {
                    matcher.region(from, regions.length()).useTransparentBounds(transparent);
                    System.out.println(from + " " + transparent + " " + matcher.lookingAt() + " " + matcher.hitEnd());
                }
            }
        }
    }

    private static void find(String regex, int flags, String text) {
        var matcher = Pattern.compile(regex, flags).matcher(text);
        var found = new StringBuilder();
        while (matcher.find()) {
            found.append(matcher.start()).append('-').append(matcher.end()).append(' ');
        }
        System.out.println(show(regex) + " | " + show(text) + " => " + found + matcher.hitEnd());
    }

    private static String show(String s) {
        var shown = new StringBuilder();
        for (char c : s.toCharArray()) {
            shown.append(c >= 32 && c < 127 ? String.valueOf(c) : "<" + Integer.toHexString(c) + ">");
        }
        return shown.toString();
    }
}
