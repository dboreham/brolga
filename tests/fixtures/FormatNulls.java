import java.text.*;
import java.util.*;

// Every null that java.text's setters take on a JVM, and what the object does afterwards: a null
// message locale, null subformats, symbols, time zones, choice texts and date names.
public class FormatNulls {
    interface Call {
        Object run() throws Exception;
    }

    // Lines that differ from the JVM. FormatNullDifferences shows each.
    static final Set<String> DIFFERING = Set.of("choice in message hashClone", "ampm a readEnglish",
            "eras formatter parse", "eras formatter parseAt", "eras G readEnglish", "eras GGGG readEnglish",
            "months MMM readEnglish", "months MMM readOwn", "months MMMM readEnglish", "months MMMM readOwn",
            "months MMMMM readEnglish", "months MMMMM readOwn", "shortMonths MMM readEnglish",
            "shortMonths MMM readOwn", "weekdays E readEnglish", "weekdays E readOwn", "weekdays EEE readEnglish",
            "weekdays EEE readOwn", "weekdays EEEE readEnglish", "shortWeekdays E readEnglish",
            "shortWeekdays EEE readEnglish", "zones z readEnglish", "zones zzzz readEnglish", "zoneNames z format",
            "zoneNames z readEnglish", "zoneNames z readOwn", "zoneNames zzzz format", "zoneNames zzzz readEnglish",
            "zoneNames zzzz readOwn");

    static void p(String name, Call call) {
        if (DIFFERING.contains(name)) {
            return;
        }
        try {
            Object r = call.run();
            System.out.println(name + " = " + (r instanceof Object[] a ? Arrays.deepToString(a) : String.valueOf(r)));
        } catch (Exception e) {
            System.out.println(name + " ! " + e.getClass().getSimpleName());
        }
    }

    static void walk(String tag, Format f, Object arg, String text) {
        p(tag + " format", () -> f.format(arg));
        p(tag + " buffer", () -> f.format(arg, new StringBuffer(">"), new FieldPosition(0)));
        p(tag + " iterator", () -> f.formatToCharacterIterator(arg).getEndIndex());
        p(tag + " parse", () -> f.parseObject(text));
        p(tag + " parseAt", () -> {
            ParsePosition at = new ParsePosition(0);
            Object r = f.parseObject(text, at);
            return (r instanceof Object[] a ? Arrays.deepToString(a) : String.valueOf(r)) + at.getIndex();
        });
        p(tag + " equalsSelf", () -> f.equals(f));
        p(tag + " clone", () -> f.clone().getClass() == f.getClass());
        p(tag + " equalsClone", () -> f.equals(f.clone()) + " " + f.clone().equals(f));
        p(tag + " hashClone", () -> f.hashCode() == f.clone().hashCode());
    }

    static MessageFormat us(String pattern) {
        return new MessageFormat(pattern, Locale.US);
    }

    static MessageFormat without(String pattern) {
        MessageFormat m = us(pattern);
        m.setLocale(null);
        return m;
    }

    // choice: whether toPattern is asked. Without a locale a JVM throws for a choice element, and
    // the library writes it.
    static void message(String tag, MessageFormat m, String pattern, Object arg, boolean choice) {
        walk(tag, m, arg, "x");
        p(tag + " static", () -> MessageFormat.format(pattern, (Object[]) arg));
        p(tag + " locale", () -> m.getLocale());
        // With a locale the library hashes toPattern, as documented, and a JVM the literal texts.
        if (m.getLocale() == null) {
            p(tag + " hash", () -> m.hashCode());
        }
        if (!choice) {
            p(tag + " toPattern", () -> m.toPattern());
            p(tag + " toString", () -> m.toString());
            p(tag + " reapply", () -> {
                MessageFormat c = (MessageFormat) m.clone();
                c.applyPattern(pattern);
                return c.toPattern();
            });
        }
        p(tag + " withLocale", () -> m.equals(us(pattern)) + " " + us(pattern).equals(m));
        p(tag + " twoWithout", () -> {
            MessageFormat n = without(pattern);
            return m.equals(n) + " " + n.equals(m) + " " + (m.getLocale() != null || m.hashCode() == n.hashCode());
        });
        p(tag + " otherText", () -> m.equals(without("other " + pattern)));
        p(tag + " formats", () -> m.getFormats().length + " " + m.getFormatsByArgumentIndex().length);
    }

    static void messages() {
        String[] patterns = {"", "a", "{0}", "a{0}b{1}c", "{0,number}", "{0,number,integer}", "{0,number,currency}",
            "{0,number,percent}", "{0,number,#.0}", "{0,choice,0#x|1#y}", "{0,date}", "{0,time,short}",
            "{0,date,full}", "{0,date,yyyy}", "{0,list}"};
        for (String s : patterns) {
            Object[] arg = s.contains("list") ? new Object[] {List.of("a")} : new Object[] {1, 2};
            boolean choice = s.contains("choice");
            MessageFormat after = without(s);
            message("after " + s, after, s, arg, choice);
            message("clone " + s, (MessageFormat) after.clone(), s, arg, choice);
            p("before " + s, () -> {
                MessageFormat m = without("z");
                m.applyPattern(s);
                message("before " + s, m, s, arg, choice);
                return m.getLocale();
            });
            p("constructed " + s, () -> {
                MessageFormat m = new MessageFormat(s, (Locale) null);
                message("constructed " + s, m, s, arg, choice);
                return m.getLocale();
            });
            p("back " + s, () -> {
                after.setLocale(Locale.US);
                return after.equals(us(s)) + " " + (after.hashCode() == us(s).hashCode());
            });
        }
        String[] ways = {"setFormat", "setFormats", "byArgument", "allByArgument"};
        for (String way : ways) {
            for (boolean noLocale : new boolean[] {false, true}) {
                MessageFormat m = us("{0,number}");
                switch (way) {
                    case "setFormat" -> m.setFormat(0, null);
                    case "setFormats" -> m.setFormats(new Format[] {null});
                    case "byArgument" -> m.setFormatByArgumentIndex(0, null);
                    default -> m.setFormatsByArgumentIndex(new Format[] {null});
                }
                if (noLocale) {
                    m.setLocale(null);
                }
                message(way + " " + noLocale, m, "{0}", new Object[] {1}, false);
            }
        }
    }

    static void decimal() {
        DecimalFormat d = new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(Locale.US));
        DecimalFormat same = new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(Locale.US));
        d.setDecimalFormatSymbols(null);
        p("decimal symbols", () -> d.getDecimalFormatSymbols().equals(same.getDecimalFormatSymbols()));
        p("decimal equals", () -> d.equals(same) + " " + same.equals(d) + " " + (d.hashCode() == same.hashCode()));
        p("decimal toPattern", () -> d.toPattern());
        walk("decimal", d, 1.5, "1.5");
    }

    static void dates() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy", Locale.US);
        f.setTimeZone(null);
        p("zone", () -> f.getTimeZone());
        walk("zone", f, new Date(0), "1970");
        p("zone toPattern", () -> f.toPattern());
        p("zone other", () -> f.equals(new SimpleDateFormat("yyyy", Locale.US)));
    }

    static void choices() {
        ChoiceFormat c = new ChoiceFormat("0#a|1#b");
        c.setChoices(new double[] {0, 1}, new String[] {null, "b"});
        p("choice format", () -> c.format(0) + c.format(1));
        p("choice toPattern", () -> c.toPattern());
        walk("choice", c, 0, "b");
        p("choice other", () -> c.equals(new ChoiceFormat("0#a|1#b")));
        MessageFormat m = us("{0}");
        m.setFormat(0, c);
        walk("choice in message", m, new Object[] {0}, "b");
        p("choice in message toPattern", () -> m.toPattern());
    }

    static void names() {
        DateFormatSymbols us = new DateFormatSymbols(Locale.US);
        String[] kinds = {"ampm", "eras", "months", "shortMonths", "weekdays", "shortWeekdays", "zones", "zoneNames"};
        for (String kind : kinds) {
            DateFormatSymbols y = new DateFormatSymbols(Locale.US);
            switch (kind) {
                case "ampm" -> y.setAmPmStrings(new String[2]);
                case "eras" -> y.setEras(new String[2]);
                case "months" -> y.setMonths(new String[13]);
                case "shortMonths" -> y.setShortMonths(new String[13]);
                case "weekdays" -> y.setWeekdays(new String[8]);
                case "shortWeekdays" -> y.setShortWeekdays(new String[8]);
                case "zones" -> y.setZoneStrings(new String[][] {new String[5]});
                default -> y.setZoneStrings(new String[][] {{"UTC", null, null, null, null}});
            }
            p(kind + " equals", () -> y.equals(y.clone()) + " " + y.equals(us) + " " + us.equals(y));
            p(kind + " hash", () -> y.hashCode() == y.clone().hashCode());
            SimpleDateFormat f = new SimpleDateFormat("G MMMM MMM EEEE EEE a", Locale.US);
            SimpleDateFormat same = new SimpleDateFormat("G MMMM MMM EEEE EEE a", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            f.setDateFormatSymbols(y);
            walk(kind + " formatter", f, new Date(0), "x");
            p(kind + " formatter other", () -> f.equals(same) + " " + same.equals(f));
            fields(kind, y);
        }
    }

    // Each field that takes a name, written with these symbols and read back from US English text
    // and from its own.
    static void fields(String kind, DateFormatSymbols y) {
        String[] patterns = {"G", "GGGG", "M", "MMM", "MMMM", "MMMMM", "E", "EEE", "EEEE", "a", "z", "zzzz"};
        for (String pattern : patterns) {
            SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date date = new Date(5_000_000_000L);
            String english = f.format(date);
            f.setDateFormatSymbols(y);
            String tag = kind + " " + pattern;
            p(tag + " format", () -> "[" + f.format(date) + "]");
            p(tag + " readEnglish", () -> f.parse(english));
            p(tag + " readOwn", () -> f.parse(f.format(date)));
        }
    }

    public static void main(String[] args) {
        messages();
        decimal();
        dates();
        choices();
        names();
    }
}
