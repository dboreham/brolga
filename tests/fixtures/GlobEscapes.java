import java.nio.file.FileSystems;
import java.util.regex.PatternSyntaxException;

/** Every ASCII punctuation mark in a glob, plain and escaped, before a bracket that has no end, and prefixes of a pattern that are not known. */
public class GlobEscapes {
    static void show(String label, String pattern) {
        try {
            FileSystems.getDefault().getPathMatcher(pattern);
            System.out.println(label + " ok");
        } catch (PatternSyntaxException e) {
            System.out.println(label + " pattern=" + e.getPattern() + " index=" + e.getIndex() + " description=" + e.getDescription());
        } catch (RuntimeException e) {
            System.out.println(label + " " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        for (char mark : "!\"#$%&'()*+,-.:;<=>?@[\\]^_`{|}~".toCharArray()) {
            if ("*?[\\{".indexOf(mark) < 0) {
                show("plain " + mark, "glob:" + mark + "[A-\\]");
            }
            show("escaped " + mark, "glob:\\" + mark + "[A-\\]");
        }
        show("letters", "glob:aZ09 \u00e9[A-\\]");
        for (String pattern : new String[] {"x:a", ":a", "a", "", "glob", "glob:", "GLOB:a", "Regex:a", "regex:", "regex:[A-\\]", "glob:[",
                "glob:{", "glob:\\", "glob:a}", "glob:[a/]", "glob:{a,{b}}"}) {
            show("'" + pattern + "'", pattern);
        }
    }
}
