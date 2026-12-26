import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Prints what the JVM does with quotations in patterns. Patterns and inputs are shown escaped. */
public class RegexQuoteProbe {
    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '\n') b.append("<NL>");
            else if (c >= 32 && c < 127) b.append(c);
            else b.append(String.format("<%04x>", (int) c));
        }
        return b.toString();
    }

    static void p(String regex, String... inputs) {
        f(regex, 0, inputs);
    }

    static void f(String regex, int flags, String... inputs) {
        StringBuilder out = new StringBuilder("/" + esc(regex) + "/" + (flags == 0 ? "" : flags));
        try {
            Pattern pattern = Pattern.compile(regex, flags);
            for (String input : inputs) {
                Matcher m = pattern.matcher(input);
                out.append("  \"").append(esc(input)).append("\":");
                int n = 0;
                while (m.find() && n++ < 12) {
                    out.append('[').append(m.start()).append(',').append(m.end());
                    for (int g = 1; g <= m.groupCount(); g++) out.append(' ').append(esc(String.valueOf(m.group(g))));
                    out.append(']');
                }
            }
        } catch (PatternSyntaxException e) {
            out.append("  PSE ").append(e.getDescription()).append(" @").append(e.getIndex())
                    .append(" in /").append(esc(e.getPattern())).append('/');
        } catch (RuntimeException e) {
            out.append("  ").append(e.getClass().getSimpleName()).append(' ').append(e.getMessage());
        }
        System.out.println(out);
    }

    public static void main(String[] args) {
        String ab = "abab abbb a+ ab+";
        String smile = "😀";
        if (args.length > 0) {
            for (String r : new String[] {"(?<a\\Q1\\E>x)\\k<a1>", "[a&\\Q\\E]", "[a-z&\\Q\\Ec]", "[\\v\\Q\\E-z]",
                "\\b{\\Q\\Eg}", "\\c\\Qa\\E", "\\p\\QL\\E", "(?\\Qi\\E:a)b"}) {
                p(r, "x x x !a a b c & y Ab");
            }
            System.out.println("# the same without quotations");
            p("(?<=\uD83D\uDE00)a", "a\uD83D\uDE00a");
            p("(?<=\uD83D\uDE00)\\Q\\Ea", "a\uD83D\uDE00a");
            p("(?x)[a - z]", "a - z m");
            p("(?x)[a- z]", "a - z m");
            p("(?x)[a -z]", "a - z m");
            return;
        }
        System.out.println("# quantifiers");
        for (String r : new String[] {"\\Qab\\E+", "\\Qab\\E*", "\\Qab\\E{2}", "\\Qab\\E?", "\\Qab\\E+?", "\\Qab\\E++",
            "a\\Q\\E+", "ab\\Q\\E{2}", "a\\Q\\E\\Q\\E+", "a\\Qb\\E\\Q\\E+", "a\\Q\\E?", "(ab)\\Q\\E+", "[ab]\\Q\\E+",
            "\\d\\Q\\E{2}", "^\\Q\\E*a", "\\b\\Q\\E+a", "\\Q\\E+", "\\Q\\E*a", "\\Q\\E?", "\\Q\\E{2}", "x|\\Q\\E+",
            "(\\Q\\E+)", "(?:\\Q\\E*)", "a|\\Q\\E*b", "a*\\Q\\E+", "a*\\Q\\E?", "a+\\Q\\E?", "a+\\Q?\\E", "a{2}\\Q\\E?",
            "a{2}\\Q+\\E", "a+\\Q\\E\\Q\\E", "a\\Q+\\E", "\\Qa+\\E", "\\Qa\\E\\Qb\\E+"}) {
            p(r, ab, "aaaa 12 1122 a?");
        }
        System.out.println("# surrogates");
        for (String r : new String[] {"\\Q😀\\E+", "\\Qa😀\\E+", "\uD83D\\Q\uDE00\\E", "\\Q\uD83D\\E\uDE00",
            "\\Q\uD83D\\E\\Q\uDE00\\E", "\uD83D\\Q\\E\uDE00", "[\\Q\uD83D\\E\uDE00]", "[\uD83D\\Q\uDE00\\E]",
            "\\Q\uD83D\\E", "\\Q\uDE00\\E", "[\\Q😀\\E]", "\\Q😀\\E{2}", "\\uD83D\\Q\\E\\uDE00", "\\uD83D\\Q\uDE00\\E",
            "\\Q\uD83D\\E\\uDE00", "(?<=\\Q😀\\E)a", "\\Q\\E(?<=a|bb)"}) {
            p(r, smile, smile + smile, "a" + smile + "a", "\uD83D", "\uDE00");
        }
        System.out.println("# classes");
        for (String r : new String[] {"[\\Qa]\\E]", "[\\Q^\\Ea]", "[^\\Qa\\E]", "[\\Q^a\\E]", "[a\\Q-\\Ez]", "[a-\\Qz\\E]",
            "[\\Qa\\E-z]", "[a\\Q\\E-z]", "[a-\\Q\\Ez]", "[a-\\Qz\\E\\Q\\E]", "[\\Qa&&b\\E]", "[a\\Q&&\\Eb]",
            "[a-z&&\\Qabc\\E]", "[a-z&\\Q&\\Eb]", "[a-z\\Q&\\E&b]", "[a-z&&\\Q\\E]", "[\\Q\\E]", "[\\Q\\E]a]", "[\\Q\\E^a]",
            "[^\\Q\\E]", "[^\\Q\\Ea]", "[\\Q\\Ea]", "[a\\Q\\E]", "[\\Q]\\E]", "[\\Q[\\E]", "[[\\Qa\\E]b]", "[\\Q\\\\E]",
            "[\\Qab\\E&&[a]]", "[&&\\Qa\\E]", "[a-z&&\\Q\\E[b]]", "[\\Q\\E&&a]", "[a&&\\Q\\E]", "[a-z&\\Q\\E&b]",
            "[a-z&&\\Q\\E&&b]", "[\\Qd\\E-\\Qf\\E]", "[a-\\Q]\\E]", "[a-\\Q[\\E]", "[a-\\Q-\\E]", "[a-\\Q\\\\E]",
            "[a-\\Q^\\E]", "[a-\\Qfz\\E]", "[\\Qaf\\E-z]", "[\\Qz\\E-a]", "[z-\\Qa\\E]", "[a-\\Q\\E]", "[a-\\Q\\E]z]",
            "[\\Qa\\E-]", "[a-\\Q\\E[b]]", "[\\Qv\\E-z]", "[\\v\\Q-\\Ez]", "[\\v-\\Qz\\E]", "[\\Q\\E\\Q\\E]",
            "[a-z&&[^\\Qa\\E]]", "[\\Qa\\E&&\\Qa\\E]"}) {
            p(r, "a b c d e f g h y z - & ^ ] [ \\ Q E 0 . \u000b");
        }
        System.out.println("# ends");
        for (String r : new String[] {"\\Qab", "\\Q", "a\\Q", "a\\Q+", "a+\\Q", "[\\Qab]", "[\\Qab", "[a\\Q", "(\\Qa)", "(\\Qa\\E",
            "\\Qa\\", "\\Qa\\E\\", "(\\Qa\\E\\", "\\E", "a\\Eb", "[\\E]", "[a\\Eb]", "\\E+", "a\\E+", "\\\\Qa", "\\\\Q\\E",
            "\\Q\\\\E", "\\Q\\Q\\E", "\\Qa\\Qb\\Ec", "\\Q\\\\Q\\E", "\\Q\\\\\\E", "\\Q\\E\\E", "\\\\\\Qa+\\E", "\\Q$^.|()\\E"}) {
            p(r, "ab ) a\\ a\\Qa Q \\ \\Q aQbc \\\\ $^.|()");
        }
        System.out.println("# digits");
        for (String r : new String[] {"(a)\\1\\Q2\\E", "(a)(b)(c)(d)(e)(f)(g)(h)(i)(j)\\1\\Q0\\E", "(a)\\1\\Q\\E0",
            "\\x4\\Q1\\E", "\\x41\\Q\\E", "\\x\\Q41\\E", "\\x{4\\Q1\\E}", "\\x{41\\Q\\E}", "\\x{\\Q41\\E}", "\\x\\Q{41}\\E",
            "\\u004\\Q1\\E", "\\u\\Q0041\\E", "\\u0041\\Q\\E", "a{1\\Q2\\E}", "a{1\\Q\\E}", "a{\\Q1\\E}", "a{\\Q\\E1}",
            "a{1,\\Q2\\E}", "a{1\\Q,\\E2}", "a{1,2\\Q\\E}", "a{1\\Q}\\E", "a{1\\Q\\E,2}", "a\\Q{\\E1}", "a\\Q\\E{1}",
            "\\0\\Q1\\E", "\\01\\Q2\\E", "\\07\\Q\\E7"}) {
            p(r, "a2 aa abcdefghijaa0 a0 aaa A x41 a{1} aaaaaaaaaaaa \u00011 \u00012 \u00077 \u00041");
        }
        System.out.println("# other places");
        for (String r : new String[] {"(\\Q?\\E:a)", "(\\Q\\E?:a)", "(?\\Q:\\Ea)", "(?\\Q\\E:a)", "(a\\Q)\\E)", "(a\\Q\\E)",
            "(?<\\Qn\\E>a)", "(?<n\\Q\\E>a)", "(?<n>a)\\k<\\Qn\\E>", "(?<n>a)\\k\\Q\\E<n>", "(?i\\Q\\E)a", "(?\\Qi\\E)a",
            "(?<\\Q=\\Ea)b", "(?\\Q\\E<=a)b", "(?<\\Q\\E=a)b", "a\\Q|\\Eb", "a\\Q\\E|b", "a|\\Q\\E", "\\c\\Qa\\E", "\\c\\Q\\E",
            "\\p\\Q{L}\\E", "\\p{\\QL\\E}", "\\p{L\\Q\\E}", "\\p\\Q\\EL", "\\pL\\Q\\E+", "\\b\\Q{g}\\E", "\\b\\Q\\E{g}",
            "\\N\\Q{x}\\E", "\\k\\Q<n>\\E", "a$\\Q\\E", "\\Q\\E^a", "(?<=\\Q+\\E)a", "(?<=a\\Q\\E+)b", "(?<=\\Qab\\E{2})c"}) {
            p(r, "a b aa +a ab:a ?:a a) |b abababc { \u001c \u0011");
        }
        System.out.println("# comments");
        for (String r : new String[] {"(?x)\\Qa b#c\\E d", "(?x)a \\Q\\E +", "(?x)a\\Q\\E # c\n +", "(?x)#\\Q\n a b\\E*",
            "(?x)a#\\Q\nb", "(?x)a#\\E\nb", "(?x)a#\\Q x\\E y\nb", "(?x)a#\\Q\\E\nb", "(?x)#\\Q\nb\\E", "(?x)\\Q \\E+",
            "(?x)[\\Q \\E#]\n]", "(?x)[\\Q #\\E]", "(?x)[a-\\Q \\E]", "(?x)[a\\Q\\E - z]", "(?x) \\Q#\\E x", "(?x)a{\\Q\\E 2}",
            "(?x)a{2 \\Q\\E}", "(?x)( \\Q\\E ?:a)", "(?x)\\Qa\\E +", "(?x)\\x4 \\Q1\\E", "(?x)\\1 \\Q\\E", "(?x)[ \\Q\\E^a]",
            "(?x)[\\Q\\E ^a]", "(?x)[^ \\Q\\E]a]", "(?x)\\Q\n\\E", "(?x)a\\Q\\E#\n*", "(?x)[a&\\Q\\E &b]", "(?x)[a& \\Q&\\E b]"}) {
            p(r, "a b#cd abcd aaaa a b ab ab\nb   #x ^ a-z \n");
        }
        f("\\Qa b#\\E", Pattern.COMMENTS, "a b# ab");
        f("a \\Q \\E b", Pattern.COMMENTS, "a b ab");
        System.out.println("# case");
        for (String r : new String[] {"(?i)\\Qab\\E+", "(?iu)\\Q\u00e9k\\E", "(?i)[\\Qa\\E-\\Qc\\E]+", "(?i)\\Q[A]\\E"}) {
            p(r, "ABab abBB \u00c9\u212a BbC [a]");
        }
        f("\\Qa.c\\E", Pattern.LITERAL, "a.c \\Qa.c\\E");
        f("\\Qa\\E(?<=a+)", Pattern.CANON_EQ);
        f("\\Q\u0301\\E(?<=a+)", Pattern.CANON_EQ);
        f("a\\Q\\E\u0301(?<=a+)", Pattern.CANON_EQ);
        System.out.println("# errors after a quotation");
        for (String r : new String[] {"\\Qa+b\\E(", "\\Qab\\E)", "\\Qab\\E[", "\\Qab\\E**{", "\\Qab\\E*??", "a\\Q\\E**{",
            "\\Qab\\E\\y", "\\Qab\\E\\", "\\Qab\\E{2,1}", "\\Qab\\E{x", "\\Qab\\E(?<n>x)(?<n>y)", "[\\Qab\\E", "[\\Qab",
            "(\\Qab", "(?<=a*)\\Q.\\E", "\\Q.\\E(?<=a*)", "\\Q\\E*)", "\\Q\\E\\k<z>", "\\Q.\\E\\p{Zz}", "\\Q\\E[b-a]",
            "\\Q😀\\E)", "x\\Q\\E(", "\\Q\t\\E)", "(\\Q\\E\\", "\\Qab\\E(?", "[a-\\Q"}) {
            p(r);
        }
        System.out.println("# quote");
        for (String s : new String[] {"", "a.b", "\\E", "a\\Eb*", "\\Q", "\\", "a\\", "\\\\E", "x\\E\\Ey", "😀\\E+", "#  x"}) {
            String q = Pattern.quote(s);
            p(q, s, "<" + s + s + ">");
            p(q + "+", s + s);
            p("[" + q + "]", s);
            f(q, Pattern.COMMENTS, "<" + s + ">");
        }
    }
}
