import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.regex.*;

/** Edges of paired \\u escapes and of joined path strings, beside LastFacts and LastFactsBeside. */
public class EscapePathEdges {
    static String show(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) out.append(c < ' ' || c > '~' ? String.format("<%04x>", (int) c) : "" + c);
        return out.toString();
    }

    public static void main(String[] args) {
        String[] patterns = {"[a-\\ud83d\\ude00]", "[a-\\ud83d\\ u0041]", "\\ud83d\\Q\\E\\u12", "[\\ud83d\\ u12]", "\\ud83d\\u0041{2}",
                "\\ud83d\\ude00{2}", "\\ud83d\\ u0041{2}", "(?x)\\ud83d \\ude00", "(?x)\\ud83d(?-x) \\ude00", "\\ud83d\\#",
                "(?<=\\ud83d\\ude00)A", "\\ud83d\\udbff\\udc00"};
        String[] texts = {"b", "\ud83d\ude00", "\ud83d\ude00\ud83d\ude00", "\ud83dAA", "\ud83d u0041", "\ud83d uu", "\ud83d u004111",
                "\ud83d \ude00", "\ud83d#", "\ud83d\ude00A", "\ud83d\udbff\udc00", "A", "u", " "};
        for (int flags : new int[] {0, Pattern.COMMENTS}) {
            for (String p : patterns) {
                StringBuilder line = new StringBuilder(flags + " " + show(p) + " ->");
                try {
                    Pattern compiled = Pattern.compile(p, flags);
                    for (int i = 0; i < texts.length; i++) {
                        Matcher m = compiled.matcher(texts[i]);
                        if (m.find()) line.append(' ').append(i).append('@').append(m.start()).append('-').append(m.end());
                    }
                } catch (PatternSyntaxException e) {
                    line.append(' ').append(e.getDescription()).append(" at ").append(e.getIndex());
                }
                System.out.println(line);
            }
        }
        String[][] paths = {{"/", "", "//"}, {"", "/a//"}, {"//", "a"}, {"\ud800", "\udc00"}, {"", "//\0"}, {"/", "\0", ""}, {"a", "//", "b"}};
        for (String[] c : paths) {
            try {
                System.out.println(show(String.join("|", c)) + " -> [" + show(Path.of(c[0], java.util.Arrays.copyOfRange(c, 1, c.length)).toString()) + "]");
            } catch (InvalidPathException e) {
                System.out.println(show(String.join("|", c)) + " -> [" + show(e.getInput()) + "] " + e.getIndex() + " " + e.getReason());
            }
        }
    }
}
