import java.text.ChoiceFormat;
import java.text.DecimalFormat;
import java.text.FieldPosition;
import java.text.Format;
import java.text.MessageFormat;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/**
 * What {@code MessageFormat.toPattern} writes reads back as the same format. A pattern's text is
 * printed only where the JVM writes it the same way: the JVM leaves a literal closing brace bare,
 * which its documentation calls unbalanced, and hashes something else than {@code toPattern}.
 * {@code MESSAGE_STEP} takes every that many of the generated cases.
 */
public class MessagePatterns {
    static final Object[] ARGS = {1, -2.5, "s{x}", null};

    static String outcome(MessageFormat m, Object[] args) {
        try {
            return m.format(args);
        } catch (IllegalArgumentException e) {
            return e.getClass().getName();
        }
    }

    /** The pattern again, and whether it formats as the first did and is written the same again. */
    static String back(MessageFormat m, Object[] args) {
        String q = m.toPattern();
        MessageFormat again;
        try {
            again = new MessageFormat(q, Locale.US);
        } catch (IllegalArgumentException e) {
            return "refused " + q + ": " + e.getMessage();
        }
        boolean same = outcome(again, args).equals(outcome(m, args));
        boolean stable = again.toPattern().equals(q);
        return same && stable ? "ok" : "differs " + q + " -> " + again.toPattern() + " "
                + outcome(m, args) + " / " + outcome(again, args);
    }

    static final class Own extends Format {
        @Override
        public StringBuffer format(Object o, StringBuffer b, FieldPosition p) {
            return b.append("own");
        }

        @Override
        public Object parseObject(String s, ParsePosition p) {
            return null;
        }
    }

    static String random(Random r, String[] pieces, int most) {
        StringBuilder b = new StringBuilder();
        for (int n = r.nextInt(most); n > 0; n--) {
            b.append(pieces[r.nextInt(pieces.length)]);
        }
        return b.toString();
    }

    // The pieces leave out what the JVM parses otherwise than its documentation says, an unclosed
    // brace, and what its DecimalFormat.toPattern does not write back, a point and a quoted '#'.
    static final String[] TEXT = {"a", " ", "''", "'{'", "'}'", "'{}'", "|", "#", "<", ",", "0",
        "\u2264"};
    static final String[] NUMBER = {"0", "#", " ", "''", "'{'", "'}'", ",", "x", "%", "-", ";"};
    static final String[] CHOICE = {"a", " ", "''", "{0}", "{1,number,#}", "'{'0'}'", "#", "<",
        "'|'", ","};
    static final String[] DATE = {"y", "M", " ", "''", "'{'", "'}'", "{}", "-", ",", "'a'"};

    static String pattern(Random r) {
        StringBuilder b = new StringBuilder();
        for (int n = 1 + r.nextInt(4); n > 0; n--) {
            switch (r.nextInt(6)) {
                case 0 -> b.append(random(r, TEXT, 6));
                case 1 -> b.append('{').append(r.nextInt(3)).append('}');
                case 2 -> b.append("{0,number,").append(random(r, NUMBER, 7)).append('}');
                case 3 -> b.append("{0,choice,0#").append(random(r, CHOICE, 5)).append("|1<")
                        .append(random(r, CHOICE, 5)).append('}');
                case 4 -> b.append("{3,date,y").append(random(r, DATE, 6)).append('}');
                default -> b.append(random(r, TEXT, 3)).append("{1}");
            }
        }
        return b.toString();
    }

    /** A pattern whose only meaning is {@code text}, written as the documentation's rules say. */
    static String literal(String text) {
        int lead = 0;
        while (lead < text.length() && text.charAt(lead) == '\'') {
            lead++;
        }
        String rest = text.substring(lead);
        return "''".repeat(lead) + (rest.isEmpty() ? "" : "'" + rest.replace("'", "''") + "'");
    }

    public static void main(String[] args) {
        int step = Integer.parseInt(System.getenv("MESSAGE_STEP"));
        // Every text of four of these chars, as literal text around an element.
        String[] chars = {"'", "{", "}", "a", ",", "#"};
        int failed = 0;
        for (int n = 0; n < 6 * 6 * 6 * 6; n += step) {
            String text = chars[n % 6] + chars[n / 6 % 6] + chars[n / 36 % 6] + chars[n / 216];
            MessageFormat m = new MessageFormat(literal(text) + "{0}" + literal(text), Locale.US);
            String result = outcome(m, ARGS).equals(text + "1" + text) ? back(m, ARGS)
                    : "wrong " + outcome(m, ARGS);
            if (!result.equals("ok") && failed++ < 20) {
                System.out.println("text " + text + " " + result);
            }
        }
        System.out.println("texts " + failed);

        Random r = new Random(786);
        int read = 0;
        failed = 0;
        for (int n = 0; n < 40000 / step; n++) {
            String p = pattern(r);
            Object[] values = {n % 3, -2.5, "s{x}", new Date(86_400_000L * n)};
            MessageFormat m;
            try {
                m = new MessageFormat(p, Locale.US);
            } catch (IllegalArgumentException e) {
                continue;
            }
            read++;
            if (read % 97 == 0) {
                System.out.println(n + " " + outcome(m, values));
            }
            String result = back(m, values);
            if (!result.equals("ok") && failed++ < 20) {
                System.out.println("pattern " + p + " " + result);
            }
        }
        System.out.println("read " + read + " failed " + failed);

        for (String p : new String[] {"", "it''s {0}", "''{0}''", "'{'", "'{{'", "a'{'b",
            "'{'{0}", "{0} o''clock", "{0,number,#'}'}", "{0,number,# '}'}", "{0,number,'{'0}",
            "{0,number,0{}}", "{0,number, 0 }", "{0,number,0 'o''clock'}", "{0,number,integer}",
            "{0,number,currency}", "{0,number,percent}", "{0,number}", "{0,choice,0#it''s zero|1#'{'x'}'}",
            "{0,choice,0#'{''{'}", "{0,choice,0#a |1# b }", "{0,choice,0#'|'|1#'#<'}", "{0,choice,}",
            "{0,date,''yy}", "{0,date,'{'yy'}'}", "{0,date,short}", "{0,time,full}"}) {
            MessageFormat m = new MessageFormat(p, Locale.US);
            System.out.println("[" + p + "] [" + m.toPattern() + "] " + m);
        }
        for (String p : new String[] {"{0,number,0 }|", "{0,number, 0}|", "{0,choice,0#a }|"}) {
            System.out.println(new MessageFormat(p, Locale.US).format(new Object[] {5}));
        }

        MessageFormat set = new MessageFormat("a {0} b {1,number} c {2}", Locale.US);
        set.setFormat(0, new Own());
        System.out.println(set.toPattern());
        set.setFormat(0, new DecimalFormat(" '{'0'}' "));
        set.setFormat(1, new ChoiceFormat(new double[] {0, 1}, new String[] {"'{", "}|'# "}));
        set.setFormat(2, new SimpleDateFormat("'{'yy'}'", Locale.US));
        Object[] values = {3, 0, new Date(0)};
        System.out.println(back(set, values) + " [" + outcome(set, values) + "]");

        MessageFormat one = new MessageFormat("it''s {0}", Locale.US);
        MessageFormat other = new MessageFormat("it''s '{0}", Locale.US);
        MessageFormat same = new MessageFormat(one.toPattern(), Locale.US);
        System.out.println(one.equals(same) + " " + (one.hashCode() == same.hashCode()) + " "
                + one.equals(other));
        System.out.println(new MessageFormat("a", Locale.US).hashCode() + " " + new MessageFormat("a", (Locale) null));
        System.out.print(new MessageFormat("a", Locale.ROOT));
    }
}
