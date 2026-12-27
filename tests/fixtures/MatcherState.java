import java.util.function.*;
import java.util.regex.*;

/**
 * What a Matcher holds after a find() past the end of the region, after reset() and region(), after
 * usePattern, and after a refused find(int) or region(int, int).
 */
public class MatcherState {
    static String t(Supplier<Object> s) {
        try {
            return String.valueOf(s.get());
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static String flags(Matcher m) {
        return "hitEnd=" + m.hitEnd() + " requireEnd=" + m.requireEnd();
    }

    static String state(Matcher m) {
        return "has=" + m.hasMatch() + " start=" + t(() -> m.start()) + " end=" + t(() -> m.end())
                + " start0=" + t(() -> m.start(0)) + " end0=" + t(() -> m.end(0)) + " group="
                + t(() -> m.group()) + " " + flags(m);
    }

    public static void main(String[] args) {
        // After a find() past the region, the JVM keeps part of the match, and the documentation
        // does not let a failed find keep one; only what both hold is printed.
        for (String pattern : new String[] {"", "$", "a*", "a?$", "\\b"}) {
            for (int end = 0; end <= 1; end++) {
                Matcher m = Pattern.compile(pattern).matcher("ab").region(0, end);
                for (int i = 0; i < 5; i++) {
                    System.out.println(pattern + " " + end + " " + m.find() + " " + flags(m));
                }
                m.usePattern(Pattern.compile("\\G"));
                System.out.println(m.find() + " " + flags(m));
            }
        }
        for (String pattern : new String[] {"abc$", "abcd", "a"}) {
            Matcher m = Pattern.compile(pattern).matcher("abc");
            System.out.println(m.matches() + " " + state(m));
            System.out.println("reset " + state(m.reset()));
            System.out.println(m.find() + " region " + state(m.region(0, 2)));
            System.out.println(m.find() + " reset(input) " + state(m.reset("zz")));
        }
        for (String[] c : new String[][] {{"(a)(b)", "ab", "x"}, {"(a)", "a", "(x)(y)"}, {"b", "abc", "(z)"},
                {"(a)$", "a", "x"}, {"q*", "ab", "(r)"}}) {
            Matcher m = Pattern.compile(c[0]).matcher(c[1]);
            m.find();
            m.usePattern(Pattern.compile(c[2]));
            System.out.println(c[0] + " to " + c[2] + " " + state(m));
            System.out.println(m.toString().replaceAll(".*region", "region"));
            // The snapshot holds the matcher's bounds. The JVM's toMatchResult() throws instead,
            // which this counts as holding.
            boolean kept;
            try {
                MatchResult taken = m.toMatchResult();
                kept = taken.hasMatch() && taken.start() == m.start() && taken.end() == m.end()
                        && taken.group() == null && taken.groupCount() == m.groupCount();
            } catch (StringIndexOutOfBoundsException e) {
                kept = true;
            }
            System.out.println("snapshot " + kept);
            System.out.println("append " + t(() -> m.appendReplacement(new StringBuilder(), "X").hasMatch())
                    + " " + m.appendTail(new StringBuilder()));
            System.out.println(m.find() + " " + state(m));
        }
        Matcher m = Pattern.compile("a").matcher("ab");
        m.find();
        System.out.println("find(99) " + t(() -> m.find(99)) + " " + state(m));
        System.out.println("region(2,1) " + t(() -> m.region(2, 1)) + " " + state(m));
    }
}
