import java.text.*;
import java.time.*;
import java.time.temporal.*;
import java.util.*;

/** Every call out of a MessageFormat's format and parse, with every method that changes the message. */
public class MessageReentry {
    static MessageFormat message;
    static int change;
    static boolean literal;
    static boolean done;
    static String runtime;

    static void fire() {
        if (done) {
            return;
        }
        done = true;
        switch (change) {
            case 0 -> {
                if (literal) {
                    message.applyPattern("{0}+{1}+{2}+{3}");
                } else {
                    message.applyPattern(runtime);
                }
            }
            case 1 -> {
                message.setFormat(1, new Say("one"));
                message.setFormat(2, null);
            }
            case 2 -> message.setFormats(new Format[] {null, new Say("s0"), new Say("s1")});
            case 3 -> message.setFormatByArgumentIndex(1, new Say("byIndex"));
            case 4 -> message.setFormatsByArgumentIndex(new Format[] {null, new Say("i1"), new Say("i2")});
            case 5 -> message.setLocale(Locale.ROOT);
            default -> { }
        }
    }

    static final class Say extends Format {
        final String text;
        Say(String text) { this.text = text; }
        public StringBuffer format(Object o, StringBuffer b, FieldPosition p) { return b.append(text); }
        public Object parseObject(String s, ParsePosition p) {
            p.setIndex(p.getIndex() + 1);
            return text;
        }
    }

    static final class Plain extends Format {
        public StringBuffer format(Object o, StringBuffer b, FieldPosition p) {
            fire();
            return b.append("{1,list}");
        }
        public AttributedCharacterIterator formatToCharacterIterator(Object o) {
            fire();
            return new AttributedString("it").getIterator();
        }
        public Object parseObject(String s, ParsePosition p) {
            fire();
            p.setIndex(p.getIndex() + 1);
            return "parsed";
        }
    }

    static final class Choice extends ChoiceFormat {
        Choice() { super("0#a"); }
        public StringBuffer format(long n, StringBuffer b, FieldPosition p) {
            fire();
            return b.append("{1,list} {3,date,yyyy} {0}");
        }
        public StringBuffer format(double n, StringBuffer b, FieldPosition p) {
            fire();
            return b.append("{1,list} {3,date,yyyy} {0}");
        }
        public Number parse(String s, ParsePosition p) {
            fire();
            p.setIndex(p.getIndex() + 1);
            return 7;
        }
    }

    static final class Decimal extends DecimalFormat {
        Decimal() { super("0"); }
        public StringBuffer format(long n, StringBuffer b, FieldPosition p) {
            fire();
            return b.append("dec");
        }
        public Number parse(String s, ParsePosition p) {
            fire();
            p.setIndex(p.getIndex() + 1);
            return 8;
        }
    }

    static final class Dates extends SimpleDateFormat {
        Dates() { super("yyyy"); }
        public StringBuffer format(Date d, StringBuffer b, FieldPosition p) {
            fire();
            return b.append("when");
        }
        public Date parse(String s, ParsePosition p) {
            fire();
            p.setIndex(p.getIndex() + 1);
            return new Date(0);
        }
    }

    static final class Words {
        public String toString() {
            fire();
            return "words";
        }
    }

    static final class Count extends Number {
        public int intValue() { fire(); return 1; }
        public long longValue() { fire(); return 1; }
        public float floatValue() { fire(); return 1; }
        public double doubleValue() { fire(); return 1; }
    }

    static final class When extends Date {
        When() { super(0); }
        public long getTime() {
            fire();
            return 0;
        }
    }

    static final class Day implements TemporalAccessor {
        public boolean isSupported(TemporalField f) {
            fire();
            return LocalDate.EPOCH.isSupported(f);
        }
        public long getLong(TemporalField f) {
            fire();
            return LocalDate.EPOCH.getLong(f);
        }
    }

    static final class Position extends FieldPosition {
        Position() { super(MessageFormat.Field.ARGUMENT); }
        public Format.Field getFieldAttribute() {
            fire();
            return super.getFieldAttribute();
        }
        public void setBeginIndex(int i) {
            fire();
            super.setBeginIndex(i);
        }
    }

    static final class Cursor extends ParsePosition {
        final int when;
        int calls;
        Cursor(int when) { super(0); this.when = when; }
        public int getIndex() {
            if (when == 0) fire();
            return super.getIndex();
        }
        public void setIndex(int i) {
            if (when == 1) fire();
            super.setIndex(i);
        }
        public void setErrorIndex(int i) {
            if (when == 2) fire();
            super.setErrorIndex(i);
        }
    }

    static final String[] CHANGES = {"applyPattern", "setFormat", "setFormats", "setByIndex", "setsByIndex",
        "setLocale", "nothing"};
    static final String[] FORMATS = {"Plain", "Choice", "Decimal", "Dates", "toString", "Count-number",
        "Count-choice", "Count-plain", "When", "When-date", "Day", "elements", "Position", "iterator",
        "iterator-toString", "toString-choice"};

    static void format(String which, boolean literal) {
        Object[] a = {1, List.of("x", "y"), 1234.5, new Date(0)};
        if (literal) {
            message = switch (which) {
                case "Count-choice" -> new MessageFormat(
                        "{0,choice,0#{1,list} {2}}|{1}|{2,number}|{3,date,yyyy}", Locale.US);
                case "When-date" -> new MessageFormat("{0,date,yyyy}|{1}|{2,number}|{3,choice,0#{1}}", Locale.US);
                case "Day" -> new MessageFormat("{0,ISO_LOCAL_DATE}|{1,list}|{2}|{3}", Locale.US);
                case "elements" -> new MessageFormat("{0,list}|{1,choice,0#a}|{2}|{3}", Locale.US);
                case "toString-choice" -> new MessageFormat("{0}|{2,choice,0#{1,list} {3,date,yyyy}}|{2}", Locale.US);
                default -> new MessageFormat("{0}|{1}|{2}|{3}", Locale.US);
            };
        } else {
            String p = switch (which) {
                case "Count-choice" -> "{0,choice,0#{1,list} {2}}|{1}|{2,number}|{3,date,yyyy}";
                case "When-date" -> "{0,date,yyyy}|{1}|{2,number}|{3,choice,0#{1}}";
                case "Day" -> "{0,ISO_LOCAL_DATE}|{1,list}|{2}|{3}";
                case "elements" -> "{0,list}|{1,choice,0#a}|{2}|{3}";
                case "toString-choice" -> "{0}|{2,choice,0#{1,list} {3,date,yyyy}}|{2}";
                default -> "{0}|{1}|{2}|{3}";
            };
            message = new MessageFormat(p + runtime.substring(runtime.length()), Locale.US);
        }
        switch (which) {
            case "Plain", "iterator" -> message.setFormat(0, new Plain());
            case "Choice" -> message.setFormat(0, new Choice());
            case "Decimal" -> message.setFormat(0, new Decimal());
            case "Dates" -> {
                message.setFormat(0, new Dates());
                a[0] = new Date(0);
            }
            case "toString", "iterator-toString", "toString-choice" -> a[0] = new Words();
            case "Count-number" -> {
                a[0] = new Count();
                message.setFormat(0, NumberFormat.getInstance(Locale.US));
            }
            case "Count-choice", "Count-plain" -> a[0] = new Count();
            case "When", "When-date" -> a[0] = new When();
            case "Day" -> a[0] = new Day();
            case "elements" -> a[0] = List.of(new Words(), "z");
            default -> { }
        }
        done = false;
        try {
            if (which.startsWith("iterator")) {
                AttributedCharacterIterator it = message.formatToCharacterIterator(a);
                StringBuilder b = new StringBuilder();
                for (char c = it.first(); c != CharacterIterator.DONE; c = it.next()) {
                    b.append(c);
                }
                System.out.println(b);
            } else {
                FieldPosition p = which.equals("Position") ? new Position() : new FieldPosition(0);
                System.out.println(message.format(a, new StringBuffer(), p));
            }
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getSimpleName());
        }
        System.out.println("  then " + message.toPattern().length() + " " + message.getLocale());
    }

    static final String[] PARSES = {"Plain", "Choice", "Decimal", "Dates", "getIndex", "setIndex",
        "setErrorIndex"};

    static void parse(String which, boolean literal) {
        if (literal) {
            message = new MessageFormat("{0}|{1}|{2}|{3}", Locale.US);
        } else {
            message = new MessageFormat("{0}|{1}|{2}|{3}" + runtime.substring(runtime.length()), Locale.US);
        }
        ParsePosition p = new ParsePosition(0);
        String text = "p|q|r|s";
        switch (which) {
            case "Plain" -> message.setFormat(0, new Plain());
            case "Choice" -> message.setFormat(0, new Choice());
            case "Decimal" -> message.setFormat(0, new Decimal());
            case "Dates" -> message.setFormat(0, new Dates());
            case "getIndex" -> p = new Cursor(0);
            case "setIndex" -> p = new Cursor(1);
            default -> {
                p = new Cursor(2);
                text = "p+q";
            }
        }
        done = false;
        try {
            Object[] r = message.parse(text, p);
            System.out.println(Arrays.toString(r) + " " + p.getIndex() + " " + p.getErrorIndex());
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        runtime = String.join("", "{0,choice,0#{1,list} {3,date,yyyy}}+{1}+{2}+{3,time,HH}",
                args.length > 0 ? args[0] : "");
        for (int l = 0; l < 2; l++) {
            literal = l == 0;
            for (change = 0; change < CHANGES.length; change++) {
                for (String which : FORMATS) {
                    System.out.print((literal ? "literal " : "runtime ") + CHANGES[change] + " " + which + ": ");
                    format(which, literal);
                }
                for (String which : PARSES) {
                    System.out.print((literal ? "literal " : "runtime ") + CHANGES[change] + " parse " + which + ": ");
                    parse(which, literal);
                }
            }
        }
    }
}
