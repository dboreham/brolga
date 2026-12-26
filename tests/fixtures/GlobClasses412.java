import java.nio.file.*;
import java.util.Random;
import java.util.regex.PatternSyntaxException;
/** Character classes of every shape: what each matches, or the whole error. */
public class GlobClasses412 {
    public static void main(String[] args) {
        String alphabet = "[[]]!^---/ab1+&\\{},~";
        Random random = new Random(412);
        Path[] names = new Path[95];
        for (int i = 0; i < names.length; i++) {
            names[i] = Path.of(String.valueOf((char) (i + 32)));
        }
        String[] fixed = {"[^-]", "[!^-a]", "[!--]", "[ -&&]", "[ -&-z]", "[&&-z]", "[ab-]", "[ab-",
                "[--a]", "[- -]", "[a-b-]", "[a-z-", "[a-\0]", "[+-\\]]", "[!]-]", "{a,[}", "[{]}{",
                "{a,[b,}]}", "a[!", "{[a-"};
        for (int round = 0; round < fixed.length + 600; round++) {
            StringBuilder glob = new StringBuilder("[");
            if (round < fixed.length) {
                glob = new StringBuilder(fixed[round]);
            } else {
                for (int n = random.nextInt(7); n >= 0; n--) {
                    glob.append(alphabet.charAt(random.nextInt(alphabet.length())));
                }
                if (random.nextInt(3) > 0) {
                    glob.append(']');
                }
            }
            String result;
            try {
                PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
                StringBuilder hits = new StringBuilder();
                for (Path name : names) {
                    if (matcher.matches(name)) {
                        hits.append(name);
                    }
                }
                result = "matches " + hits;
            } catch (PatternSyntaxException e) {
                result = e.getDescription() + " @" + e.getIndex() + " in " + e.getPattern();
            }
            System.out.println(glob + "  " + result);
        }
    }
}
