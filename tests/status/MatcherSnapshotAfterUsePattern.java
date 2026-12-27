import java.util.regex.Matcher;
import java.util.regex.Pattern;

// What a match gives between usePattern and the next match operation.
public class MatcherSnapshotAfterUsePattern {
    public static void main(String[] args) {
        Matcher matcher = Pattern.compile("(a)").matcher("a");
        matcher.find();
        matcher.usePattern(Pattern.compile("x"));
        try {
            System.out.println("snapshot " + matcher.toMatchResult().start());
        } catch (IndexOutOfBoundsException e) {
            System.out.println("snapshot threw");
        }
        try {
            matcher.appendReplacement(new StringBuilder(), "$0");
            System.out.println("appended");
        } catch (IndexOutOfBoundsException e) {
            System.out.println("append threw");
        }
    }
}
