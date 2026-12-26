import java.util.regex.*;

/** Where a syntax error after a quotation is reported, with no paired escape involved. */
public class QuoteIndexProbe {
    public static void main(String[] args) {
        for (String p : new String[] {"a\\Q\\E\\u12", "a\\Q\\E)", "\\Q\\E\\x{", "ab\\Q.\\E)"}) {
            try {
                Pattern.compile(p);
                System.out.println(p + " compiles");
            } catch (PatternSyntaxException e) {
                System.out.println(p + " " + e.getDescription() + " at " + e.getIndex());
            }
        }
    }
}
