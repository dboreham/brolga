import java.util.Locale;
import java.util.Scanner;
import java.util.regex.MatchResult;

/** What match() returns after each kind of call, and after a failed one. */
public class ScannerMatch {
    interface Op {
        Object run(Scanner s);
    }

    static String esc(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '\n') b.append("\\n");
            else if (c == '\r') b.append("\\r");
            else if (c < 0x20 || c > 0x7e) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    /** Whether groupCount, group(i), start(i) and end(i) agree, whatever the count is. */
    static boolean consistent(MatchResult m) {
        for (int i = 0; i <= m.groupCount(); i++) {
            String group = m.group(i);
            boolean agrees = group == null ? m.start(i) == -1 && m.end(i) == -1
                    : m.end(i) - m.start(i) == group.length();
            if (!agrees) {
                return false;
            }
        }
        try {
            m.group(m.groupCount() + 1);
            return false;
        } catch (IndexOutOfBoundsException e) {
            return true;
        }
    }

    static String show(MatchResult m) {
        StringBuilder b = new StringBuilder();
        b.append(esc(m.group())).append(' ').append(m.start()).append('-').append(m.end());
        // After a number method the JVM's result has the groups of its number pattern, more than
        // thirty, and this library's has none. Neither count is printed.
        if (m.groupCount() == 0 || m.groupCount() > 30) {
            return b.append(consistent(m) ? "" : " inconsistent groups").toString();
        }
        b.append(" groups=").append(m.groupCount());
        for (int i = 1; i <= m.groupCount(); i++) {
            b.append(" [").append(esc(m.group(i))).append(' ').append(m.start(i)).append('-').append(m.end(i)).append(']');
        }
        return b.toString();
    }

    static String thrown(Throwable e) {
        return e.getClass().getName() + ": " + e.getMessage();
    }

    static void match(String label, Scanner s) {
        try {
            System.out.println("    " + label + " match: " + show(s.match()));
        } catch (Exception e) {
            System.out.println("    " + label + " match: " + thrown(e));
        }
    }

    static void probe(String label, String input, Op... ops) {
        System.out.println(label + " " + esc(input));
        Scanner s = new Scanner(input);
        match("fresh", s);
        int i = 0;
        for (Op op : ops) {
            i++;
            String result;
            try {
                Object o = op.run(s);
                result = o instanceof String str ? esc(str) : o instanceof Scanner ? "scanner" : String.valueOf(o);
            } catch (Exception e) {
                result = thrown(e);
            }
            System.out.println("  op" + i + " -> " + result);
            match("op" + i, s);
        }
    }

    public static void main(String[] args) {
        System.out.println("locale " + Locale.getDefault(Locale.Category.FORMAT));
        probe("next", "  ab cd", Scanner::next, Scanner::hasNext, Scanner::next, Scanner::hasNext, Scanner::next);
        probe("hasNext", "  ab cd", Scanner::hasNext, s -> s.useDelimiter(","));
        probe("nextLine", "ab cd\nef\r\ngh", Scanner::nextLine, Scanner::hasNextLine, Scanner::nextLine, Scanner::nextLine,
                Scanner::hasNextLine, Scanner::nextLine);
        probe("nextLine empty", "\n\n", Scanner::nextLine, Scanner::nextLine, Scanner::hasNextLine);
        probe("nextInt", " 42 -7 1,234 x", Scanner::hasNextInt, Scanner::nextInt, Scanner::nextInt, Scanner::nextInt,
                Scanner::hasNextInt, Scanner::nextInt, Scanner::next);
        probe("nextInt +", "+5 007 0 -0", Scanner::nextInt, Scanner::nextInt, Scanner::nextInt, Scanner::nextInt);
        probe("nextLong grouped", "-1,234,567 ١٢", Scanner::nextLong, Scanner::nextLong);
        probe("nextInt range", "3000000000 5", Scanner::hasNextInt, Scanner::nextInt, Scanner::hasNextLong,
                Scanner::nextLong);
        probe("nextByte/Short", "100 1000", Scanner::nextByte, Scanner::nextShort);
        probe("nextDouble", "-1,234.5e3 NaN -Infinity .5 5. +1e+2", Scanner::nextDouble, Scanner::nextDouble,
                Scanner::nextDouble, Scanner::nextDouble, Scanner::nextDouble, Scanner::nextDouble);
        probe("hasNextDouble", "2.5 x", Scanner::hasNextDouble, Scanner::nextFloat, Scanner::hasNextDouble,
                Scanner::nextDouble);
        probe("nextBoolean", "TRUE x", Scanner::hasNextBoolean, Scanner::nextBoolean, Scanner::hasNextBoolean,
                Scanner::nextBoolean);
        probe("nextBigInteger", "-12,345,678,901,234,567,890 7", Scanner::hasNextBigInteger, Scanner::nextBigInteger,
                Scanner::nextBigInteger);
        probe("nextBigDecimal", "-1,234.50e2 .5 7.", Scanner::hasNextBigDecimal, Scanner::nextBigDecimal,
                Scanner::nextBigDecimal, Scanner::nextBigDecimal);
        probe("next(pattern)", "abc12 q", s -> s.hasNext("([a-z]+)(\\d+)"), s -> s.next("([a-z]+)(\\d+)"),
                s -> s.hasNext("z"), s -> s.next("z"), s -> s.next("(q)"));
        probe("findInLine", "xx ab12 cd\nef34", s -> s.findInLine("([a-z]+)(\\d+)"), s -> s.findInLine("zz"),
                s -> s.findInLine("(c)(e)?(?<last>d)"), s -> s.findInLine("ef"), s -> s.nextLine(),
                s -> s.findInLine("ef"));
        probe("findWithinHorizon", "xx ab12 cd\nef34", s -> s.findWithinHorizon("(\\d+)", 0),
                s -> s.findWithinHorizon("ef", 2), s -> s.findWithinHorizon("ef", 0),
                s -> s.findWithinHorizon("ef", -1), s -> s.findWithinHorizon("(?=3)", 5));
        probe("skip", "  ab12 cd", s -> s.skip("(\\s*)(a)"), s -> s.skip("zz"), s -> s.skip("q*"),
                s -> s.skip("(?=b)"));
        probe("lookarounds", "abcabc", s -> s.findWithinHorizon("b(?=(c))", 0), s -> s.findWithinHorizon("(?<=(c))a", 0),
                s -> s.skip("(?<=(a))b(?=(c)(a)?)"));
        probe("lookahead past horizon", "abcdef", s -> s.findWithinHorizon("b(?=(cde))", 2),
                s -> s.findWithinHorizon("de", 2), s -> s.findWithinHorizon("de", 3));
        probe("findInLine lookahead newline", "ab\ncd", s -> s.findInLine("b(?=(\\nc))"));
        probe("findAll", "a1 b2 c", s -> s.findAll("[a-z](\\d)").map(ScannerMatch::show).toList(),
                s -> s.hasNext() ? s.next() : "<none>");
        probe("tokens", "a1 b2 c", s -> s.tokens().toList(), s -> s.hasNext());
        probe("tokens findFirst", "a1 b2 c", s -> s.tokens().findFirst().get(), s -> s.next());
        probe("findAll findFirst", "a1 b2 c", s -> s.findAll("\\d").findFirst().map(ScannerMatch::show).get(),
                s -> s.next());
        probe("settings keep match", "ab cd", Scanner::next, s -> s.useDelimiter(","), s -> s.useLocale(Locale.US),
                s -> s.useRadix(16), s -> s.reset(), s -> s.delimiter(), s -> s.locale(), s -> s.radix(),
                s -> s.ioException());
        probe("close", "ab cd", Scanner::next, s -> {
            s.close();
            return "closed";
        });
        probe("remove", "ab cd", Scanner::next, s -> {
            s.remove();
            return "removed";
        });
        probe("after NoSuchElement", "ab", Scanner::next, Scanner::next);
        probe("after NoSuchElement line", "", Scanner::nextLine);
        probe("nextInt at end", "1", Scanner::nextInt, Scanner::hasNextInt, Scanner::nextInt);
        probe("delimited", "a,,b;c", s -> s.useDelimiter("[,;]").next(), Scanner::next, Scanner::next, Scanner::next);
        probe("delimited nextInt", "1 fish 2 fish", s -> s.useDelimiter("\\s*(fish)\\s*").nextInt(), Scanner::nextInt,
                Scanner::hasNextInt);

        // Numbers in a long input, past any first buffer.
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 600; i++) {
            b.append(i).append(' ');
        }
        Scanner s = new Scanner(b.toString());
        for (int i = 0; i < 600; i++) {
            s.nextInt();
            if (i % 100 == 99 || i == 0) {
                System.out.println("    long " + i + " " + esc(s.match().group()));
            }
        }
    }
}
