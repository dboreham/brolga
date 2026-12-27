import java.text.ChoiceFormat;
import java.text.DecimalFormat;
import java.text.FieldPosition;
import java.text.Format;
import java.text.MessageFormat;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A message's own choice format reaches the program each way it can, is given each element that
 * needs a subformat of the library, and the message it stayed in then formats it. The message's
 * pattern is a constant or computed, and the two give the same text.
 */
@SuppressWarnings({"serial", "overrides"})
public class MessageLeaks {
    static String change;

    static void changed(Object other) {
        if (other instanceof ChoiceFormat choice) {
            choice.applyPattern(change);
        }
    }

    static class Plain extends Format {
        @Override
        public boolean equals(Object other) {
            changed(other);
            return false;
        }

        @Override
        public StringBuffer format(Object object, StringBuffer buffer, FieldPosition field) {
            return buffer.append(object);
        }

        @Override
        public Object parseObject(String text, ParsePosition position) {
            return null;
        }
    }

    static class Numbers extends DecimalFormat {
        @Override
        public boolean equals(Object other) {
            changed(other);
            return false;
        }
    }

    static class Dates extends SimpleDateFormat {
        Dates() {
            super("yyyy", Locale.US);
        }

        @Override
        public boolean equals(Object other) {
            changed(other);
            return false;
        }
    }

    static class Choices extends ChoiceFormat {
        Choices() {
            super("0#x");
        }

        @Override
        public boolean equals(Object other) {
            changed(other);
            return false;
        }
    }

    static class Message extends MessageFormat {
        Message() {
            super("{0,choice,0#none|1#some}", Locale.US);
        }
    }

    static String computed(String pattern) {
        return new StringBuilder(pattern).toString();
    }

    static final int SOURCES = 6;

    static MessageFormat source(int kind) {
        switch (kind) {
            case 0:
                return new MessageFormat("{0,choice,0#none|1#some}", Locale.US);
            case 1:
                return new MessageFormat(computed("{0,choice,0#none|1#some}"), Locale.US);
            case 2:
                return new MessageFormat("{0,choice,0#none|1#some {2,date,yyyy}}", Locale.US);
            case 3:
                MessageFormat applied = new MessageFormat("", Locale.US);
                applied.applyPattern("{0,choice,0#none|1#some}");
                return applied;
            case 4:
                return new Message();
            default:
                Locale.setDefault(Locale.US);
                return new MessageFormat("{0,choice,0#none|1#some}");
        }
    }

    static final int WAYS = 11;

    /** Changes the choice format of {@code source} and returns the message to show. */
    static MessageFormat leak(MessageFormat source, int way) {
        MessageFormat holder = new MessageFormat("{0}", Locale.US);
        switch (way) {
            case 0 -> holder.setFormat(0, new Plain());
            case 1 -> holder.setFormats(new Format[] {new Plain()});
            case 2 -> holder.setFormatByArgumentIndex(0, new Plain());
            case 3 -> holder.setFormatsByArgumentIndex(new Format[] {new Plain()});
            case 4 -> holder.setFormat(0, new Numbers());
            case 5 -> holder.setFormat(0, new Dates());
            case 6 -> holder.setFormat(0, new Choices());
            case 7 -> {
                changed(source.getFormats()[0]);
                return source;
            }
            case 8 -> {
                changed(source.getFormatsByArgumentIndex()[0]);
                return source;
            }
            case 9 -> {
                MessageFormat copy = (MessageFormat) source.clone();
                changed(copy.getFormats()[0]);
                return copy;
            }
            default -> {
                MessageFormat copy = (MessageFormat) source.clone();
                holder.setFormat(0, new Plain());
                holder.equals(copy);
                return copy;
            }
        }
        holder.equals(source);
        return source;
    }

    static Object value(String type) {
        if (type.equals("list")) {
            return List.of("a", "b", "c");
        }
        if (type.startsWith("date") || type.startsWith("time")) {
            return new Date(1234567890123L);
        }
        return ZonedDateTime.of(2023, 11, 16, 13, 14, 15, 0, ZoneOffset.UTC);
    }

    static String show(int kind, int way, String type) {
        Object[] arguments = {1, value(type), new Date(0)};
        try {
            MessageFormat shown = leak(source(kind), way);
            String text = shown.format(arguments);
            StringBuilder walked = new StringBuilder();
            var iterator = shown.formatToCharacterIterator(arguments);
            for (char c = iterator.first(); c != java.text.CharacterIterator.DONE; c = iterator.next()) {
                walked.append(c);
            }
            return text + (walked.toString().equals(text) ? "" : " iterator " + walked);
        } catch (RuntimeException e) {
            return "way " + way + " " + e;
        }
    }

    static void equality() {
        MessageFormat plain = new MessageFormat("{0}", Locale.US);
        MessageFormat sub = new MessageFormat("{0}", Locale.US) {};
        ChoiceFormat choice = new ChoiceFormat("0#a");
        ChoiceFormat chosen = new ChoiceFormat("0#a") {};
        System.out.println(plain.equals(sub) + " " + sub.equals(plain) + " " + sub.equals(sub.clone()) + " "
                + choice.equals(chosen) + " " + chosen.equals(choice) + " " + chosen.equals(chosen.clone()) + " "
                + plain.equals(null) + " " + choice.equals(null));
    }

    public static void main(String[] args) {
        equality();
        for (String type : new String[] {"list", "dtf_date", "dtf_time", "dtf_datetime", "BASIC_ISO_DATE", "ISO_LOCAL_DATE", "ISO_OFFSET_DATE", "ISO_DATE", "ISO_LOCAL_TIME", "ISO_OFFSET_TIME", "ISO_TIME", "ISO_LOCAL_DATE_TIME", "ISO_OFFSET_DATE_TIME", "ISO_ZONED_DATE_TIME", "ISO_DATE_TIME", "ISO_ORDINAL_DATE", "ISO_WEEK_DATE", "ISO_INSTANT", "RFC_1123_DATE_TIME", "date", "time", "date,yyyy", "time,full", "dtf_date,yyyy"}) {
            for (boolean nested : new boolean[] {false, true}) {
                change = nested ? "0#none|1#'{0,choice,0#no|1#''on {1," + type + "}''}'" : "0#none|1#on {1," + type + "}";
                for (int kind = 0; kind < SOURCES; kind++) {
                    Set<String> shown = new LinkedHashSet<>();
                    for (int way = 0; way < WAYS; way++) {
                        shown.add(show(kind, way, type));
                    }
                    System.out.println(type + " " + nested + " " + kind + " " + shown);
                }
            }
        }
    }
}
