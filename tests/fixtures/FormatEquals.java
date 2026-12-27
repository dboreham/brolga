import java.text.*;
import java.util.*;

/** equals and hashCode of each java.text class that documents them, with subclasses both ways. */
public class FormatEquals {
    static class Choice extends ChoiceFormat {
        Choice() { super("0#a"); }
    }

    static class Decimal extends DecimalFormat {
        Decimal() { super("0.##", DecimalFormatSymbols.getInstance(Locale.US)); }
    }

    static class Dates extends SimpleDateFormat {
        Dates() { super("yyyy", Locale.US); }
    }

    static class Symbols extends DateFormatSymbols {
        Symbols() { super(Locale.US); }
    }

    static class Digits extends DecimalFormatSymbols {
        Digits() { super(Locale.US); }
    }

    static class Field extends FieldPosition {
        Field() { super(1); }
    }

    static class Parse extends ParsePosition {
        Parse() { super(1); }
    }

    static class Message extends MessageFormat {
        Message() { super("{0}", Locale.US); }
    }

    static class Numbers extends NumberFormat {
        public StringBuffer format(double d, StringBuffer b, FieldPosition p) { return b; }
        public StringBuffer format(long d, StringBuffer b, FieldPosition p) { return b; }
        public Number parse(String s, ParsePosition p) { return null; }
    }

    static class Calendars extends DateFormat {
        Calendars() {
            calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
            numberFormat = NumberFormat.getIntegerInstance(Locale.US);
        }
        public StringBuffer format(Date d, StringBuffer b, FieldPosition p) { return b; }
        public Date parse(String s, ParsePosition p) { return null; }
    }

    static void pair(String name, Object a, Object b) {
        System.out.println(name + " " + a.equals(b) + " " + b.equals(a) + " " + (a.hashCode() == b.hashCode()));
        if (a instanceof Format f && b instanceof Format g) {
            MessageFormat x = new MessageFormat("{0}", Locale.US);
            MessageFormat y = new MessageFormat("{0}", Locale.US);
            x.setFormat(0, f);
            y.setFormat(0, g);
            System.out.println(name + " in a message " + x.equals(y) + " " + y.equals(x) + " " + x.equals(x));
        }
    }

    static void walk(String name, Object plain, Object equal, Object sub, Object other, Object anonymous,
            Object anonymousToo) {
        pair(name + " self", plain, plain);
        pair(name + " equal", plain, equal);
        pair(name + " subclass", plain, sub);
        pair(name + " two of the subclass", sub, other);
        pair(name + " anonymous", plain, anonymous);
        pair(name + " two anonymous classes", anonymous, anonymousToo);
        pair(name + " subclass and anonymous", sub, anonymous);
        System.out.println(name + " null " + plain.equals(null) + " " + sub.equals(null) + " "
                + plain.equals("x"));
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        walk("ChoiceFormat", new ChoiceFormat("0#a"), new ChoiceFormat("0#a"), new Choice(), new Choice(),
                new ChoiceFormat("0#a") { }, new ChoiceFormat("0#a") { });
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        walk("DecimalFormat", new DecimalFormat("0.##", us), new DecimalFormat("0.##", us), new Decimal(),
                new Decimal(), new DecimalFormat("0.##", us) { }, new DecimalFormat("0.##", us) { });
        walk("SimpleDateFormat", new SimpleDateFormat("yyyy", Locale.US),
                new SimpleDateFormat("yyyy", Locale.US), new Dates(), new Dates(),
                new SimpleDateFormat("yyyy", Locale.US) { }, new SimpleDateFormat("yyyy", Locale.US) { });
        walk("DateFormat instance", DateFormat.getDateInstance(DateFormat.SHORT, Locale.US),
                DateFormat.getDateInstance(DateFormat.SHORT, Locale.US), new Dates(), new Dates(),
                new Calendars(), new Calendars());
        walk("DateFormat subclasses", new Calendars(), new Calendars(), new Calendars() { },
                new Calendars() { }, new Calendars() { }, new Calendars() { });
        walk("NumberFormat subclasses", new Numbers(), new Numbers(), new Numbers() { }, new Numbers() { },
                new Numbers() { }, new Numbers() { });
        walk("DateFormatSymbols", new DateFormatSymbols(Locale.US), new DateFormatSymbols(Locale.US),
                new Symbols(), new Symbols(), new DateFormatSymbols(Locale.US) { },
                new DateFormatSymbols(Locale.US) { });
        walk("DecimalFormatSymbols", new DecimalFormatSymbols(Locale.US), new DecimalFormatSymbols(Locale.US),
                new Digits(), new Digits(), new DecimalFormatSymbols(Locale.US) { },
                new DecimalFormatSymbols(Locale.US) { });
        walk("FieldPosition", new FieldPosition(1), new FieldPosition(1), new Field(), new Field(),
                new FieldPosition(1) { }, new FieldPosition(1) { });
        walk("ParsePosition", new ParsePosition(1), new ParsePosition(1), new Parse(), new Parse(),
                new ParsePosition(1) { }, new ParsePosition(1) { });
        StringCharacterIterator chars = new StringCharacterIterator("text");
        pair("StringCharacterIterator self", chars, chars);
        pair("StringCharacterIterator equal", chars, new StringCharacterIterator("text"));
        pair("StringCharacterIterator clone", chars, chars.clone());
        walk("MessageFormat", new MessageFormat("{0}", Locale.US), new MessageFormat("{0}", Locale.US),
                new Message(), new Message(), new MessageFormat("{0}", Locale.US) { },
                new MessageFormat("{0}", Locale.US) { });
        String[] patterns = {"{0}, {1}", "{0}, {1}", "{0}, {1}", "{0}, {1}", ""};
        ListFormat list = ListFormat.getInstance(patterns);
        pair("ListFormat self", list, list);
        pair("ListFormat equal", list, ListFormat.getInstance(patterns));
        pair("ListFormat by locale", ListFormat.getInstance(), ListFormat.getInstance());
        System.out.println("ListFormat null " + list.equals(null) + " " + list.equals("x"));
    }
}
