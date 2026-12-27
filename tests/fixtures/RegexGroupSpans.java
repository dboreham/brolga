import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The spans of groups that the match went back on: a group inside a part that runs at most once,
 * or repeated, that was tried and given back.
 */
public class RegexGroupSpans {
    public static void main(String[] args) {
        String[] bodies = {"(.)", "((.))", "(.)b", "((.)b)", "(a)b", "((a)b)", "((a))b", "(a)|b", "(a(b)?)",
            "(.)*b", "((.)*b)", "((.)?)", "((.)??)"};
        String[] repeats = {"?", "??", "?+", "{0,1}", "{0,1}?", "{1}", "{0,1}+", "*", "{0,3}", "{2}"};
        String[] tails = {".", "a?", "a", ""};
        String[] inputs = {"a", "ac", "ab", "aa", "aba", "abb"};
        for (String body : bodies) {
            for (String repeat : repeats) {
                for (String tail : tails) {
                    for (boolean own : new boolean[] {false, true}) {
                        // A capturing body is also repeated without parentheses of its own.
                        if (own && !body.startsWith("((")) {
                            continue;
                        }
                        String regex = (own ? body : "(?:" + body + ")") + repeat + tail;
                        Matcher m = Pattern.compile(regex).matcher("");
                        StringBuilder out = new StringBuilder(regex + ":");
                        for (String input : inputs) {
                            m.reset(input);
                            out.append(' ').append(input).append('=');
                            if (!m.lookingAt()) {
                                out.append('-');
                                continue;
                            }
                            for (int g = 0; g <= m.groupCount(); g++) {
                                out.append(m.start(g)).append(',').append(m.end(g)).append(';');
                            }
                        }
                        System.out.println(out);
                    }
                }
            }
        }
    }
}
