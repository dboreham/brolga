import java.util.regex.Pattern;

/**
 * Lookbehinds where the JVM steps by chars and misses or splits a character outside the BMP,
 * against the documentation. A lookbehind must hold at a position exactly when its body, matched
 * forward, matches some stretch that ends there. Each difference prints a line; the JVM prints
 * many, so this program is not compared with it.
 */
public class RegexLookbehindDocumented {
    private static final String E = "\ud83d\ude00";
    private static final String M = "\ud83d\udcb0";

    public static void main(String[] args) {
        String[] bodies = {
            "\\x{1F600}", "x\\x{1F600}y", "\\x{1F600}|ab", "\\x{1F600}{2,3}", "(\\x{1F600}){2}",
            "a\\x{1F600}", "[\\x{1F600}]x", "[\\x{1F600}\\x{1F4B0}]{2}", "(?i)\\x{1F600}",
            "\\p{So}", "\\p{So}a\\p{So}", ".", "..", "...", ".{2,4}", "[^a]{3}", "\\W\\W", "\\R.",
            "\\x{de00}", "\\x{d83d}", "\\x{de00}|ab", "(?<!\\x{1F600}).", "(?<=\\x{1F600}).{2}",
            "\\ud83d\\ude00",
        };
        String[] texts = {
            "", "a", E, E + E, M + E + "x", "x" + E + "y" + E, "ab" + E + E + E, "a" + E + "b" + M,
            E + "a" + E, "x\ud83d" + E + "\ude00x", "\ude00\ud83dx", "a\r\n" + E + "a",
        };
        int checked = 0;
        for (String body : bodies) {
            for (String text : texts) {
                checked += check(body, text);
            }
        }
        // A body that captures takes the whole character.
        var capture = Pattern.compile("(?<=(.))").matcher(E);
        while (capture.find()) {
            System.out.println("captured " + capture.group(1).length() + " at " + capture.start());
        }
        System.out.println("checked " + checked);
    }

    private static int check(String body, String text) {
        var behind = Pattern.compile("(?<=" + body + ")").matcher(text).useTransparentBounds(true);
        var forward = Pattern.compile(body).matcher(text).useTransparentBounds(true);
        int checked = 0;
        for (int end = 0; end <= text.length(); end++) {
            if (splitsPair(text, end)) {
                continue;
            }
            boolean expected = false;
            for (int start = end; start >= 0 && !expected; start--) {
                expected = !splitsPair(text, start) && forward.region(start, end).matches();
            }
            checked++;
            if (behind.region(end, text.length()).lookingAt() != expected) {
                System.out.println("differs: " + body + " at " + end + " of " + text.length() + " chars");
            }
        }
        return checked;
    }

    private static boolean splitsPair(String text, int index) {
        return index > 0 && index < text.length() && Character.isHighSurrogate(text.charAt(index - 1))
                && Character.isLowSurrogate(text.charAt(index));
    }
}
