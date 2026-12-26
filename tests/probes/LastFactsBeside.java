import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.regex.*;

/** Cases beside LastFacts: quotation marks and filler around paired escapes, and which path refusal comes first. */
public class LastFactsBeside {
    static String show(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) out.append(c < ' ' || c > '~' ? String.format("<%04x>", (int) c) : "" + c);
        return out.toString();
    }

    static void escape(int flags, String p) {
        String[] texts = {"\ud83d\ude00", "\ud83d", "\ud83d ", "\ud83d \ude00", "\ud83du", "\ud83d\ude00\ude00", "A"};
        StringBuilder line = new StringBuilder("more " + flags + " " + show(p) + " ->");
        try {
            Pattern compiled = Pattern.compile(p, flags);
            for (String t : texts) if (compiled.matcher(t).matches()) line.append(" matches ").append(show(t));
        } catch (PatternSyntaxException e) {
            line.append(" ").append(e.getDescription()).append(" at ").append(e.getIndex());
        }
        System.out.println(line);
    }

    static void path(String first, String... more) {
        try {
            System.out.println("path -> [" + show(Path.of(first, more).toString()) + "]");
        } catch (InvalidPathException e) {
            System.out.println("path -> input [" + show(e.getInput()) + "] " + e.getReason());
        } catch (NullPointerException e) {
            System.out.println("path -> NPE");
        }
    }

    static void blanks() {
        String[] patterns = {"\\ud83d\\ ude00", "\\ud83d\\ #c\n ude00", "\\ud83d\\ u de00", "\\ud83d\\ u0041", "\\ud83d\\ ud83d", "\\ud83d\\ x",
                "\\ud83d\\ ", "\\ud83d\\ u", "\\ud83d\\ u12", "\\ud83d\\#\\ude00", "\\ud83d\\#c\nude00", "\\ud83d\\\nude00", "\\ u0041", "\\ud83d\\ \\Q\\Eude00",
                "\\ud83d\\\\Q\\Eude00", "[\\ud83d\\ ude00]", "[\\ud83d\\ u0041]"};
        String[] texts = {"\ud83d\ude00", "\ud83d", "\ud83d u0041", "\ud83d ud83d", "\ud83d x", "\ud83d ", "\ud83d#\ude00", "\ud83dA", " u0041", "u", " ", "A"};
        for (String p : patterns) {
            StringBuilder line = new StringBuilder("blank " + show(p) + " ->");
            try {
                Pattern compiled = Pattern.compile(p, Pattern.COMMENTS);
                for (String t : texts) if (compiled.matcher(t).matches()) line.append(" matches ").append(show(t));
            } catch (PatternSyntaxException e) {
                line.append(" ").append(e.getDescription()).append(" at ").append(e.getIndex());
            }
            System.out.println(line);
        }
    }

    public static void main(String[] args) {
        blanks();
        String[] plain = {"\\ud83d\\Q\\E\\ude00", "\\Q\\E\\ud83d\\ude00", "\\u00\\Q\\E41", "\\ud83d\\u\\Q\\Ede00", "\\ud83d\\Q\\\\ude00\\E",
                "\\ud83d\\U", "\\ud83d\\x{de00}", "\\x{d83d}\\ude00", "\\ud83d\\x{de00}", "[z-\\ud83d\\u0041]", "[\\ud83d\\u]", "\\ud83d\\u004"};
        for (String p : plain) escape(0, p);
        String[] comments = {"\\ud83d\\ ude00", "\\ud83d \\u de00", "\\ud83d # c\n \\ude00", "\\ud83d \\u0041", "\\ud83d \\ud83d", "\\ud83d #\\ude00",
                "\\ud83d\\Q \\E\\ude00", "[\\ud83d \\ude00]", "\\ud83d \\u", "\\ud83d +", "\\ud83d\\ude00 +"};
        for (String p : comments) escape(Pattern.COMMENTS, p);
        path("\0", (String) null);
        path("", "a", null);
        path(null);
        path("a", (String[]) null);
        path("\ud800\0");
        path("a//\ud800", "\0");
        path("a//\0//");
        path("a/", "/\udc00/");
        path("", "", "//x//", "", "y//");
        path("//");
        path("//a");
    }
}
