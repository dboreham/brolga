import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The documentation of Pattern says that a group holds what it most recently matched. After a
 * repeat of a group that itself repeats a group, that is what the same pattern written out without
 * the outer repeat holds in the last copy that matched it. OpenJDK keeps an earlier span for some
 * of these, so the answer is checked within one program.
 */
public class RegexGroupSpansDocumented {
    static int checked;

    /** Compares group 1 of the body in `repeated` with its last set copy in `written`. */
    static void check(String repeated, String written, String input) {
        Matcher a = Pattern.compile(repeated).matcher(input);
        Matcher b = Pattern.compile(written).matcher(input);
        if (!a.matches() || !b.matches()) {
            throw new AssertionError(repeated + " does not match " + input);
        }
        int last = b.start(2) >= 0 ? 2 : 1;
        if (a.start(1) != b.start(last) || a.end(1) != b.end(last)) {
            throw new AssertionError(repeated + " " + input + ": " + a.start(1) + "," + a.end(1));
        }
        checked++;
    }

    public static void main(String[] args) {
        for (String inner : new String[] {"(.){0,2}", "(.){1,2}", "(.){0,3}"}) {
            for (int length = 2; length <= 4; length++) {
                String input = "aaaa".substring(0, length);
                check("(?:" + inner + "){2}", "(?:" + inner + ")(?:" + inner + ")", input);
            }
        }
        check("(?:(.a)*b){2}", "(?:(.a)*b)(?:(.a)*b)", "aabaab");
        check("(?:(a){1,3}b){2}", "(?:(a){1,3}b)(?:(a){1,3}b)", "aabab");
        System.out.println("checked " + checked);
    }
}
