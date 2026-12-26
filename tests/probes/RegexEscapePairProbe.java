import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

// What follows an escaped high surrogate: where errors are counted, which error comes first, and
// whether an escaped metacharacter after it is a plain character.
public class RegexEscapePairProbe {
    static String show(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) out.append(c < ' ' || c > '~' ? String.format("<%04x>", (int) c) : "" + c);
        return out.toString();
    }

    static void run(int flags, String p) {
        String[] texts = {"\ud83d", "\ud83dA", "A", "\ud83d\ude00", "\ud83d*", "\ud83d]", "\ud83d[", "\ud83d&", "\ud83d-", "\ud83d^",
                "\ud83d)", "\ud83d|", "\ud83d\ud83d", "\ud83d\ud83d\ud83d\ude00", "&", "a", "]", "*", "-", "z", "\ud83dAA", "B", "0", "\ud83d\ud83d\ud83d\ud83d"};
        StringBuilder line = new StringBuilder(flags + " " + show(p) + " ->");
        try {
            Pattern compiled = Pattern.compile(p, flags);
            for (String t : texts) if (compiled.matcher(t).matches()) line.append(' ').append(show(t));
        } catch (PatternSyntaxException e) {
            line.append(' ').append(e.getDescription()).append(" at ").append(e.getIndex());
        }
        System.out.println(line);
    }

    public static void main(String[] args) {
        String h = "\\ud83d";
        String[] plain = {
            "[\\ue000-" + h + "\\u0041]", "[\\ue000-" + h + "]", "[\\ue000-" + h + "x]", "[\\ue000-" + h + "\\x41]", "[\\ue000-" + h + "\\\\]",
            "[\\ue000-" + h + "\\Q\\E\\u0041]", "[\\ue000-" + h + "\\Q\\E]", "[\\ue000-" + h + "\\Qx\\E]", "[\\ue000-" + h + "\\u12]", "[\\ue000-" + h + "\\u]",
            "[\\ude00\\ud83d\\ude00-" + h + "\\u0041]", "\ud83d\ude00[\\ue000-" + h + "\\u0041]", "[\\ue000-" + h + "\\u0041", "[\\ue000-" + h + "\\ud83d\\ude00]",
            h + "\\u002a", h + "\\u002a+", h + "\\u007c", h + "\\u0029", "(" + h + "\\u0029)", h + "\\u005b", h + "\\u0028", h + "\\u005c",
            "[" + h + "\\u005d]", "[" + h + "\\u005b]", "[" + h + "\\u0026&a]", "[a" + h + "\\u0026&a]", "[a-z&&" + h + "\\u0041]", "[" + h + "\\u0041&&A]",
            "[" + h + "\\u002dz]", "[a" + h + "\\u002dz]", "[" + h + "\\u005e]", "[^" + h + "\\u0041]", "[" + h + "\\u0041-B]", "[" + h + "\\u0041-\\u0030]",
            "[0-" + h + "\\u0041]", "[" + h + "\\u0041", "[" + h + "-" + h + "\\u0041]",
            h + h + h + "\\ude00", h + h + h + h, h + h + "\\u0041{2}", h + "\\u0041*", h + "*", h + "|", "(" + h + ")", "[" + h + "|]", "[" + h + "-]", "[" + h + ")]",
            "[" + h + "{2}]", h + "{2}", "(?<=" + h + "\\u0041)", h + "\\u0041\\u12", h + h + "\\u",
        };
        for (String p : plain) run(0, p);
        String[] comments = {
            "[\\ue000-" + h + " \\u0041]", "[\\ue000-" + h + " ]", "[\\ue000-" + h + " #c\n \\u0041 ]", "[\\ue000-" + h + " #c\n ]", "[\\ue000-" + h + " x]",
            "[\\ue000-" + h + "\\u0041 ]", "[\\ue000-" + h + " \\Q\\E \\u0041]", h + " #c\n \\u002a", h + " \\u0023", h + " \\u0020", "[" + h + " \\u005d]",
            h + " #c", h + "#\\ude00", h + " \\Q\\E \\ude00", h + " \\Q\\E +", h + " \\u0041 {2}",
        };
        for (String p : comments) run(Pattern.COMMENTS, p);
    }
}
