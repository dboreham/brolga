import java.io.StringReader;
import java.util.Scanner;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.MatchResult;

/** What the result of match() answers and refuses, for each kind of match. */
public class ScannerMatchResult {
    static void attempt(String label, Supplier<Object> body) {
        try {
            System.out.println("  " + label + ": " + body.get());
        } catch (RuntimeException e) {
            System.out.println("  " + label + ": " + e.getClass().getName() + " | " + e.getMessage());
        }
    }

    static void all(String kind, Scanner s) {
        System.out.println(kind);
        MatchResult r;
        try {
            r = s.match();
        } catch (IllegalStateException e) {
            System.out.println("  " + e.getClass().getName() + " | " + e.getMessage());
            return;
        }
        attempt("hasMatch", r::hasMatch);
        attempt("group", () -> "[" + r.group() + "] " + r.start() + " " + r.end());
        int n = r.groupCount();
        // A number match has the groups of the JDK's number pattern.
        if (n < 30) {
            attempt("groupCount", () -> n);
            for (int i = 0; i <= n; i++) {
                int g = i;
                attempt("group " + g, () -> "[" + r.group(g) + "] " + r.start(g) + " " + r.end(g));
            }
            for (int i : new int[] {-1, n + 1, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
                attempt("group(" + i + ")", () -> r.group(i));
                attempt("start(" + i + ")", () -> r.start(i));
                attempt("end(" + i + ")", () -> r.end(i));
            }
            attempt("namedGroups", () -> new TreeMap<>(r.namedGroups()));
            attempt("put", () -> r.namedGroups().put("z", 1));
            attempt("remove", () -> r.namedGroups().remove("z"));
            attempt("clear", () -> {
                r.namedGroups().clear();
                return "returns";
            });
        }
        for (String name : new String[] {"nope", "", null}) {
            attempt("group(\"" + name + "\")", () -> r.group(name));
            attempt("start(\"" + name + "\")", () -> r.start(name));
            attempt("end(\"" + name + "\")", () -> r.end(name));
        }
        attempt("same object twice", () -> s.match() == s.match());
        attempt("equal twice", () -> s.match().equals(s.match()));
    }

    static void relative(String label, MatchResult r) {
        StringBuilder b = new StringBuilder(label + ": " + r.group().length() + " " + (r.end() - r.start()));
        for (int i = 1; i <= r.groupCount(); i++) {
            String g = r.group(i);
            b.append(" [").append(g).append(' ');
            b.append(g == null ? r.start(i) + " " + r.end(i) : (r.start(i) - r.start()) + " " + (r.end(i) - r.start()));
            b.append(']');
        }
        System.out.println(b);
    }

    public static void main(String[] args) {
        all("fresh", new Scanner("a"));
        Scanner s = new Scanner("ab cd");
        s.next();
        all("next", s);
        s = new Scanner("ab cd");
        s.hasNext();
        all("hasNext", s);
        s = new Scanner("ab\ncd");
        s.nextLine();
        all("nextLine with separator", s);
        s.nextLine();
        all("nextLine without separator", s);
        s = new Scanner("\r\nx");
        s.hasNextLine();
        all("hasNextLine of an empty line", s);
        s = new Scanner("12 x");
        s.nextInt();
        all("nextInt", s);
        s = new Scanner("true x");
        s.nextBoolean();
        all("nextBoolean", s);
        s = new Scanner("abc def");
        s.findInLine("(?<l>a)(x)?(y?)(?<r>bc)");
        all("findInLine", s);
        s.close();
        all("after close", s);
        s = new Scanner("abc def");
        s.findInLine("b");
        all("findInLine without groups", s);
        s = new Scanner("abc");
        s.skip("");
        all("skip of nothing", s);
        s = new Scanner("ab,cd").useDelimiter(",");
        s.hasNext("a(?=b(,c))b");
        relative("hasNext look-ahead past the token", s.match());
        s.next("a(?=b(,c))b");
        relative("next after it", s.match());
        s = new Scanner("ab,cd").useDelimiter(",");
        s.next();
        s.next("(?<=(b,))cd");
        relative("next look-behind before the token", s.match());

        // Far from the start, where the buffer has moved, and held while it moves again.
        String filler = "x".repeat(700) + " ";
        String input = filler.repeat(6) + "key=value tail " + filler.repeat(6) + "end";
        for (boolean reader : new boolean[] {false, true}) {
            Scanner f = reader ? new Scanner(new StringReader(input)) : new Scanner(input);
            f.findWithinHorizon("(?<=(x) )(k)ey=(?=(value) (tail))(none)?", 0);
            MatchResult held = f.match();
            relative("far", held);
            int at = held.start();
            System.out.println("  start of far: " + at);
            while (f.hasNext()) {
                f.next();
            }
            relative("held", held);
            System.out.println("  unchanged: " + (at == held.start()));
            MatchResult last = f.hasNext() ? null : held;
            attempt("match at end", () -> f.match().group());
        }
    }
}
