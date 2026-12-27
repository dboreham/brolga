import java.util.Map;
import java.util.Scanner;
import java.util.function.Supplier;
import java.util.regex.MatchResult;

/**
 * Cases of match() beside ScannerMatchResult: groups by name that took no part, empty tokens, a
 * scanner closed without a match, and a null name given to a MatchResult of one's own.
 */
public class ScannerMatchGroups {
    static void attempt(String label, Supplier<Object> body) {
        try {
            System.out.println(label + ": " + body.get());
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e.getClass().getName() + " | " + e.getMessage());
        }
    }

    static void named(String label, MatchResult r, String name) {
        attempt(label + " " + name, () -> r.group(name) + " " + r.start(name) + " " + r.end(name));
    }

    public static void main(String[] args) {
        Scanner s = new Scanner("a");
        s.close();
        attempt("closed without a match", () -> s.match().group());
        Scanner f = new Scanner("a");
        f.findInLine("z");
        f.close();
        attempt("closed after a failed find", () -> f.match().group());

        Scanner n = new Scanner("key=value");
        n.findInLine("(?<k>key)(?<semi>;)?(?<empty>)=");
        MatchResult r = n.match();
        named("by name", r, "k");
        named("by name", r, "semi");
        named("by name", r, "empty");

        Scanner t = new Scanner("a,,b").useDelimiter(",");
        t.next();
        t.next();
        MatchResult e = t.match();
        attempt("empty token", () -> "[" + e.group() + "] " + e.start() + " " + e.end() + " " + e.groupCount());

        MatchResult own = new MatchResult() {
            public int start() { return 0; }
            public int start(int g) { return 0; }
            public int end() { return 0; }
            public int end(int g) { return 0; }
            public String group() { return ""; }
            public String group(int g) { return ""; }
            public int groupCount() { return 0; }
            @Override
            public Map<String, Integer> namedGroups() { return new java.util.HashMap<>(); }
        };
        attempt("own result, null name", () -> own.group((String) null));
    }
}
