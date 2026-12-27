import java.text.*;
import java.util.*;

// Every clone() in java.text: the class itself, a named subclass with a field and an anonymous one.
// FieldPosition and ParsePosition have none; ListFormat and StringCharacterIterator are final.
public class FormatClones {
    interface Tagged {
        int[] tag();
    }

    static int constructed;

    static final class Symbols extends DateFormatSymbols implements Tagged {
        final int[] tag = {7};
        Symbols() {
            super(Locale.US);
            constructed++;
        }
        public int[] tag() {
            return tag;
        }
    }

    static final class Digits extends DecimalFormatSymbols implements Tagged {
        final int[] tag = {7};
        Digits() {
            super(Locale.US);
            constructed++;
        }
        public int[] tag() {
            return tag;
        }
    }

    static final class Decimal extends DecimalFormat implements Tagged {
        final int[] tag = {7};
        Decimal() {
            super("0.0", DecimalFormatSymbols.getInstance(Locale.US));
            constructed++;
        }
        public int[] tag() {
            return tag;
        }
    }

    static final class Choice extends ChoiceFormat implements Tagged {
        final int[] tag = {7};
        Choice() {
            super("0#a|1#b");
            constructed++;
        }
        public int[] tag() {
            return tag;
        }
    }

    static final class Dates extends SimpleDateFormat implements Tagged {
        final int[] tag = {7};
        Dates() {
            super("yyyy MMMM", Locale.US);
            constructed++;
        }
        public int[] tag() {
            return tag;
        }
    }

    static final class Message extends MessageFormat implements Tagged {
        final int[] tag = {7};
        Message() {
            super("a {0,number} {1,choice,0#x|1#y}", Locale.US);
            constructed++;
        }
        public int[] tag() {
            return tag;
        }
    }

    static final class Numbers extends NumberFormat implements Tagged {
        final int[] tag = {7};
        public StringBuffer format(double v, StringBuffer b, FieldPosition p) {
            return b.append("d");
        }
        public StringBuffer format(long v, StringBuffer b, FieldPosition p) {
            return b.append("l");
        }
        public Number parse(String s, ParsePosition p) {
            return null;
        }
        public int[] tag() {
            return tag;
        }
    }

    static final class Days extends DateFormat implements Tagged {
        final int[] tag = {7};
        Days(boolean set) {
            if (set) {
                calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
                numberFormat = NumberFormat.getIntegerInstance(Locale.US);
            }
        }
        public StringBuffer format(Date d, StringBuffer b, FieldPosition p) {
            return b.append("day");
        }
        public Date parse(String s, ParsePosition p) {
            return null;
        }
        public int[] tag() {
            return tag;
        }
    }

    static final class Plain extends Format implements Tagged {
        final int[] tag = {7};
        public StringBuffer format(Object o, StringBuffer b, FieldPosition p) {
            return b.append(o);
        }
        public Object parseObject(String s, ParsePosition p) {
            return null;
        }
        public int[] tag() {
            return tag;
        }
    }

    static void same(String name, Object original, Object copy) {
        System.out.println(name + " distinct=" + (original != copy) + " class=" + (original.getClass() == copy.getClass())
                + " equals=" + original.equals(copy) + "," + copy.equals(original)
                + " hash=" + (original.hashCode() == copy.hashCode()));
        if (original instanceof Tagged a) {
            Tagged b = (Tagged) copy;
            System.out.println(name + " field=" + b.tag()[0] + " shallow=" + (a.tag() == b.tag()));
        }
    }

    static void state(String name, Object original, Object copy, String left, String right) {
        System.out.println(name + " [" + left + "] [" + right + "] equals=" + original.equals(copy));
    }

    static String show(DateFormatSymbols s) {
        return s.getMonths()[0] + s.getShortMonths()[0] + s.getWeekdays()[1] + s.getShortWeekdays()[1]
                + s.getEras()[0] + s.getAmPmStrings()[0] + s.getLocalPatternChars() + s.getZoneStrings()[0][1];
    }

    static void change(DateFormatSymbols s, String x) {
        String[] thirteen = new String[13];
        String[] eight = new String[8];
        String[] two = new String[2];
        Arrays.fill(thirteen, x);
        Arrays.fill(eight, x);
        Arrays.fill(two, x);
        s.setMonths(thirteen);
        s.setShortMonths(thirteen);
        s.setWeekdays(eight);
        s.setShortWeekdays(eight);
        s.setEras(two);
        s.setAmPmStrings(two);
        s.setLocalPatternChars(x);
        s.setZoneStrings(new String[][] {{x, x, x, x, x}});
    }

    static void symbols(String name, DateFormatSymbols s) {
        DateFormatSymbols c = (DateFormatSymbols) s.clone();
        same(name, s, c);
        change(c, "c");
        state(name + " copy changed", s, c, show(s), show(c));
        DateFormatSymbols d = (DateFormatSymbols) s.clone();
        change(s, "s");
        state(name + " original changed", s, d, show(s), show(d));
        same(name + " changed", s, s.clone());
        SimpleDateFormat f = new SimpleDateFormat("G yyyy MMMM MMM EEEE EEE a", s);
        DateFormatSymbols got = f.getDateFormatSymbols();
        System.out.println(name + " in formatter " + (got.getClass() == s.getClass()) + " " + got.equals(s) + " "
                + f.format(new Date(0)));
        same(name + " formatter", f, f.clone());
    }

    static void digits(String name, DecimalFormatSymbols s) {
        DecimalFormatSymbols c = (DecimalFormatSymbols) s.clone();
        same(name, s, c);
        c.setMinusSign('~');
        state(name + " copy changed", s, c, "" + s.getMinusSign(), "" + c.getMinusSign());
        DecimalFormatSymbols d = (DecimalFormatSymbols) s.clone();
        s.setMinusSign('_');
        state(name + " original changed", s, d, "" + s.getMinusSign(), "" + d.getMinusSign());
    }

    static void decimal(String name, DecimalFormat f) {
        DecimalFormat c = (DecimalFormat) f.clone();
        same(name, f, c);
        c.setPositivePrefix("c");
        DecimalFormatSymbols s = c.getDecimalFormatSymbols();
        s.setDecimalSeparator('!');
        c.setDecimalFormatSymbols(s);
        state(name + " copy changed", f, c, f.format(1.5), c.format(1.5));
        DecimalFormat d = (DecimalFormat) f.clone();
        f.setMultiplier(3);
        f.setMaximumFractionDigits(3);
        state(name + " original changed", f, d, f.format(1.5), d.format(1.5));
    }

    static void choice(String name, ChoiceFormat f) {
        ChoiceFormat c = (ChoiceFormat) f.clone();
        same(name, f, c);
        c.applyPattern("0#c|1#d");
        state(name + " copy changed", f, c, f.format(1), c.format(1));
        ChoiceFormat d = (ChoiceFormat) f.clone();
        f.setChoices(new double[] {0}, new String[] {"s"});
        state(name + " original changed", f, d, f.format(1), d.format(1));
    }

    static void dates(String name, SimpleDateFormat f) {
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        SimpleDateFormat c = (SimpleDateFormat) f.clone();
        same(name, f, c);
        c.applyPattern("MM");
        c.setTimeZone(TimeZone.getTimeZone("GMT+05:00"));
        c.set2DigitYearStart(new Date(0));
        c.getNumberFormat().setMinimumIntegerDigits(4);
        state(name + " copy changed", f, c, f.format(new Date(0)) + f.getTimeZone().getID()
                + f.getNumberFormat().getMinimumIntegerDigits() + (f.get2DigitYearStart().getTime() == 0),
                c.format(new Date(0)) + c.getTimeZone().getID());
        SimpleDateFormat d = (SimpleDateFormat) f.clone();
        DateFormatSymbols s = f.getDateFormatSymbols();
        change(s, "s");
        f.setDateFormatSymbols(s);
        f.getCalendar().setLenient(false);
        state(name + " original changed", f, d, f.format(new Date(0)) + f.getCalendar().isLenient(),
                d.format(new Date(0)) + d.getCalendar().isLenient());
    }

    static void message(String name, MessageFormat f) {
        Object[] args = {1.5, 1};
        MessageFormat c = (MessageFormat) f.clone();
        same(name, f, c);
        System.out.println(name + " subformats " + (f.getFormats()[0] != c.getFormats()[0]) + " "
                + (f.getFormats()[1] != c.getFormats()[1]));
        ((DecimalFormat) c.getFormats()[0]).setPositivePrefix("c");
        ((ChoiceFormat) c.getFormats()[1]).applyPattern("0#c");
        state(name + " copy's subformats changed", f, c, f.format(args), c.format(args));
        c.applyPattern("{0}");
        c.setLocale(Locale.ROOT);
        state(name + " copy changed", f, c, f.toPattern() + f.getLocale(), c.toPattern() + c.getLocale());
        MessageFormat d = (MessageFormat) f.clone();
        ((DecimalFormat) f.getFormats()[0]).setPositivePrefix("s");
        f.setFormat(1, null);
        state(name + " original changed", f, d, f.format(args), d.format(args));
    }

    static void days(String name, DateFormat f) {
        DateFormat c = (DateFormat) f.clone();
        same(name, f, c);
        c.setTimeZone(TimeZone.getTimeZone("GMT+05:00"));
        c.getNumberFormat().setMinimumIntegerDigits(4);
        state(name + " copy changed", f, c, f.getTimeZone().getID() + f.getNumberFormat().getMinimumIntegerDigits(),
                c.getTimeZone().getID() + c.getNumberFormat().getMinimumIntegerDigits());
    }

    static void numbers(String name, NumberFormat f) {
        NumberFormat c = (NumberFormat) f.clone();
        same(name, f, c);
        c.setMinimumIntegerDigits(5);
        state(name + " copy changed", f, c, "" + f.getMinimumIntegerDigits(), "" + c.getMinimumIntegerDigits());
        NumberFormat d = (NumberFormat) f.clone();
        f.setGroupingUsed(!f.isGroupingUsed());
        state(name + " original changed", f, d, "" + f.isGroupingUsed(), "" + d.isGroupingUsed());
    }

    static void iterator(String name, CharacterIterator i) {
        i.setIndex(1);
        CharacterIterator c = (CharacterIterator) i.clone();
        System.out.println(name + " distinct=" + (i != c) + " class=" + (i.getClass() == c.getClass())
                + " equals=" + i.equals(c) + " at=" + c.getIndex() + c.current());
        c.next();
        System.out.println(name + " copy moved " + i.getIndex() + " " + c.getIndex());
        i.first();
        System.out.println(name + " original moved " + i.getIndex() + " " + c.getIndex());
    }

    public static void main(String[] args) {
        symbols("symbols", new DateFormatSymbols(Locale.US));
        symbols("symbols named", new Symbols());
        symbols("symbols anonymous", new DateFormatSymbols(Locale.US) {});
        digits("digits", new DecimalFormatSymbols(Locale.US));
        digits("digits named", new Digits());
        digits("digits anonymous", new DecimalFormatSymbols(Locale.US) {});
        decimal("decimal", new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(Locale.US)));
        decimal("decimal named", new Decimal());
        decimal("decimal anonymous", new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(Locale.US)) {});
        choice("choice", new ChoiceFormat("0#a|1#b"));
        choice("choice named", new Choice());
        choice("choice anonymous", new ChoiceFormat("0#a|1#b") {});
        dates("dates", new SimpleDateFormat("yyyy MMMM", Locale.US));
        dates("dates named", new Dates());
        dates("dates anonymous", new SimpleDateFormat("yyyy MMMM", Locale.US) {});
        message("message", new MessageFormat("a {0,number} {1,choice,0#x|1#y}", Locale.US));
        message("message named", new Message());
        message("message anonymous", new MessageFormat("a {0,number} {1,choice,0#x|1#y}", Locale.US) {});
        numbers("number named", new Numbers());
        numbers("number anonymous", new NumberFormat() {
            public StringBuffer format(double v, StringBuffer b, FieldPosition p) {
                return b;
            }
            public StringBuffer format(long v, StringBuffer b, FieldPosition p) {
                return b;
            }
            public Number parse(String s, ParsePosition p) {
                return null;
            }
        });
        days("date named", new Days(true));
        days("date anonymous", new DateFormat() {
            {
                calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
                numberFormat = NumberFormat.getIntegerInstance(Locale.US);
            }
            public StringBuffer format(Date d, StringBuffer b, FieldPosition p) {
                return b;
            }
            public Date parse(String s, ParsePosition p) {
                return null;
            }
        });
        try {
            new Days(false).clone();
            System.out.println("unset date format cloned");
        } catch (NullPointerException e) {
            System.out.println("unset date format NullPointerException");
        }
        Plain plain = new Plain();
        Plain copy = (Plain) plain.clone();
        System.out.println("format named " + (plain != copy) + (plain.getClass() == copy.getClass())
                + (plain.tag == copy.tag));
        Format anonymous = new Format() {
            public StringBuffer format(Object o, StringBuffer b, FieldPosition p) {
                return b;
            }
            public Object parseObject(String s, ParsePosition p) {
                return null;
            }
        };
        System.out.println("format anonymous " + (anonymous.getClass() == anonymous.clone().getClass()));
        ListFormat list = ListFormat.getInstance(Locale.US, ListFormat.Type.STANDARD, ListFormat.Style.FULL);
        same("list", list, list.clone());
        iterator("string iterator", new StringCharacterIterator("abc"));
        AttributedCharacterIterator attributed = new AttributedString("abc").getIterator();
        attributed.setIndex(1);
        AttributedCharacterIterator other = (AttributedCharacterIterator) attributed.clone();
        other.next();
        System.out.println("attributed " + (attributed.getClass() == other.getClass()) + " " + attributed.getIndex()
                + " " + other.getIndex());
        attributed.first();
        System.out.println("attributed " + attributed.getIndex() + " " + other.getIndex());
        System.out.println("constructed " + constructed);
    }
}
