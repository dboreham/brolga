import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

// Where a syntax error of a pattern with a quotation is counted, a quoted property name, a quotation inside an escaped surrogate pair, and an
// escaped blank after an escaped high surrogate under COMMENTS.
public class RegexQuotations {
    public static void main(String[] args) {
        for (String regex : new String[] {"a\\Q\\E)", "ab\\Q.\\E)", "\\p{\\QNo.Such\\E}", "\\ud83d\\u\\Qde00\\E"}) {
            try {
                System.out.println(Pattern.compile(regex).matcher("\ud83d\ude00").matches());
            } catch (PatternSyntaxException e) {
                System.out.println(e.getDescription() + " " + e.getIndex());
            }
        }
        System.out.println(Pattern.compile("\\ud83d\\ ude00", Pattern.COMMENTS).matcher("\ud83d\ude00").matches());
    }
}
