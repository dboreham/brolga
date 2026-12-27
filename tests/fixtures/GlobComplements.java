import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.PatternSyntaxException;

/**
 * For any list, {@code [list]} and {@code [!list]} never agree on a name of one character. Where one
 * is refused, so is the other. This holds in every Unicode form, over lists of up to three parts.
 * GLOB_STEP=n checks every nth list.
 */
public class GlobComplements {
    static final String[] PARTS = {
        "e", "K", "\u00e9", "\u0301", "\u0323", "\u212a", "\u0958", "\u1112", "\u1161", "\ud834\udd5e", "\ud83d\ude00", "\\",
        "a-e", "A-\u212a", "A-\\", "e-\u0301", "\u0301-\u0323", "\u212a-\u212b", "\u212a-\ud83d\ude00", "\u0958-\u0960",
    };

    static final String[] NAMES = {
        "A", "K", "\\", "a", "e", "f", "z", "\u00e9", "\u1eb9", "\u0301", "\u0302", "\u0323", "\u00c5", "\u0915", "\u093c",
        "\u0960", "\u1112", "\ud558", "\u1e30", "\uff21", "\ud834\udd57", "\ud834\udd65", "\ud83d\ude00", "\ud83d\ude01",
    };

    static int checks;
    static int refused;
    static int wrong;

    static PathMatcher matcher(String glob) {
        try {
            return FileSystems.getDefault().getPathMatcher("glob:" + glob);
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    static void check(String list) {
        PathMatcher in = matcher("[" + list + "]");
        PathMatcher out = matcher("[!" + list + "]");
        if (in == null || out == null) {
            refused++;
            if (in != out) {
                report(list, "refused once");
            }
            return;
        }
        for (String name : NAMES) {
            checks++;
            if (in.matches(Path.of(name)) == out.matches(Path.of(name))) {
                report(list, name);
            }
        }
    }

    static void report(String list, String what) {
        if (wrong++ < 20) {
            StringBuilder line = new StringBuilder();
            (list + " " + what).codePoints().forEach(c -> line.append(Integer.toHexString(c)).append(' '));
            System.out.println(line);
        }
    }

    public static void main(String[] args) {
        List<String> lists = new ArrayList<>(List.of(""));
        int from = 0;
        for (int length = 1; length <= 3; length++) {
            int to = lists.size();
            for (int i = from; i < to; i++) {
                for (String part : PARTS) {
                    lists.add(lists.get(i) + part);
                }
            }
            from = to;
        }
        int step = Integer.parseInt(System.getenv("GLOB_STEP"));
        for (int i = 1; i < lists.size(); i += step) {
            check(lists.get(i));
        }
        System.out.println(checks + " checks, " + refused + " lists refused, " + wrong + " wrong");
    }
}
