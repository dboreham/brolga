import java.util.regex.Matcher;
import java.util.regex.Pattern;

// A find() that fails because the last match, an empty one, ended at the end of the region.
public class MatcherFailedPastRegion {
    public static void main(String[] args) {
        Matcher matcher = Pattern.compile("$").matcher("a");
        matcher.find();
        System.out.println(matcher.find() + " " + matcher.hasMatch());
    }
}
