import java.text.Format;
import java.text.MessageFormat;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A choice format with each list and java.time element, flat and nested, taken out of its message
 * each way and set into another each way, with constant and computed patterns on both sides.
 * Then equals, hashCode and clone of a message with each element.
 */
public class MessageTransfer {
    /** A format whose equals is given the other message's subformat. */
    @SuppressWarnings({"serial", "overrides"})
    static class Catcher extends Format {
        Format caught;

        @Override
        public boolean equals(Object other) {
            caught = (Format) other;
            return false;
        }

        @Override
        public StringBuffer format(Object object, StringBuffer buffer, java.text.FieldPosition field) {
            return buffer;
        }

        @Override
        public Object parseObject(String text, java.text.ParsePosition position) {
            return null;
        }
    }

    static String computed(String pattern) {
        return new StringBuilder(pattern).toString();
    }

    static Object value(String type) {
        if (type.equals("list")) {
            return List.of("a", "b", "c");
        }
        return ZonedDateTime.of(2023, 11, 16, 13, 14, 15, 0, ZoneOffset.UTC);
    }

    static Format taken(MessageFormat source, int way) {
        switch (way) {
            case 0:
                return source.getFormats()[0];
            case 1:
                return source.getFormatsByArgumentIndex()[0];
            case 2:
                return ((MessageFormat) source.clone()).getFormats()[0];
            default:
                Catcher catcher = new Catcher();
                MessageFormat holder = new MessageFormat("{0}", Locale.US);
                holder.setFormat(0, catcher);
                holder.equals(source);
                return catcher.caught;
        }
    }

    static MessageFormat target(int kind) {
        switch (kind) {
            case 0:
                return new MessageFormat("{0}", Locale.US);
            case 1:
                return new MessageFormat(computed("{0}"), Locale.US);
            case 2:
                return new MessageFormat("{0} {2,date}", Locale.US);
            default:
                MessageFormat applied = new MessageFormat("", Locale.US);
                applied.applyPattern("{0}");
                return applied;
        }
    }

    static void set(MessageFormat target, Format format, int way) {
        switch (way) {
            case 0 -> target.setFormat(0, format);
            case 1 -> target.setFormats(new Format[] {format});
            case 2 -> target.setFormatByArgumentIndex(0, format);
            default -> target.setFormatsByArgumentIndex(new Format[] {format});
        }
    }

    static void walk(String label, String type, MessageFormat source) {
        Object[] arguments = {0, value(type), new java.util.Date(0)};
        Set<String> shown = new LinkedHashSet<>();
        int combinations = 0;
        for (int out = 0; out < 4; out++) {
            for (int in = 0; in < 4; in++) {
                for (int kind = 0; kind < 4; kind++) {
                    try {
                        MessageFormat target = target(kind);
                        set(target, taken(source, out), in);
                        shown.add(target.format(arguments));
                    } catch (RuntimeException e) {
                        shown.add(out + "," + in + "," + kind + " " + e);
                    }
                    combinations++;
                }
            }
        }
        System.out.println(label + " " + combinations + " " + shown);
    }

    static void objects(String type, String pattern) {
        MessageFormat one = new MessageFormat(pattern, Locale.US);
        MessageFormat other = new MessageFormat(pattern, Locale.US);
        MessageFormat copy = (MessageFormat) one.clone();
        Object[] arguments = {value(type)};
        System.out.println(type + " equals " + one.equals(one) + " " + one.equals(other) + " " + one.equals(copy)
                + " " + copy.equals(one) + " hash " + (one.hashCode() == other.hashCode()) + " "
                + (one.hashCode() == copy.hashCode()) + " copy " + (copy.getFormats()[0] == one.getFormats()[0])
                + " " + copy.format(arguments).equals(one.format(arguments)) + " " + one.toPattern());
        copy.setFormat(0, null);
        System.out.println(type + " changed copy " + one.equals(copy) + " " + one.format(arguments));
    }

    public static void main(String[] args) {
        walk("list flat", "list", new MessageFormat("{0,choice,0#'{1,list}'}", Locale.US));
        walk("list nested", "list", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,list}''}'}", Locale.US));
        walk("dtf_date flat", "dtf_date", new MessageFormat("{0,choice,0#'{1,dtf_date}'}", Locale.US));
        walk("dtf_date nested", "dtf_date", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,dtf_date}''}'}", Locale.US));
        walk("dtf_time flat", "dtf_time", new MessageFormat("{0,choice,0#'{1,dtf_time}'}", Locale.US));
        walk("dtf_time nested", "dtf_time", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,dtf_time}''}'}", Locale.US));
        walk("dtf_datetime flat", "dtf_datetime", new MessageFormat("{0,choice,0#'{1,dtf_datetime}'}", Locale.US));
        walk("dtf_datetime nested", "dtf_datetime", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,dtf_datetime}''}'}", Locale.US));
        walk("BASIC_ISO_DATE flat", "BASIC_ISO_DATE", new MessageFormat("{0,choice,0#'{1,BASIC_ISO_DATE}'}", Locale.US));
        walk("BASIC_ISO_DATE nested", "BASIC_ISO_DATE", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,BASIC_ISO_DATE}''}'}", Locale.US));
        walk("ISO_LOCAL_DATE flat", "ISO_LOCAL_DATE", new MessageFormat("{0,choice,0#'{1,ISO_LOCAL_DATE}'}", Locale.US));
        walk("ISO_LOCAL_DATE nested", "ISO_LOCAL_DATE", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_LOCAL_DATE}''}'}", Locale.US));
        walk("ISO_OFFSET_DATE flat", "ISO_OFFSET_DATE", new MessageFormat("{0,choice,0#'{1,ISO_OFFSET_DATE}'}", Locale.US));
        walk("ISO_OFFSET_DATE nested", "ISO_OFFSET_DATE", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_OFFSET_DATE}''}'}", Locale.US));
        walk("ISO_DATE flat", "ISO_DATE", new MessageFormat("{0,choice,0#'{1,ISO_DATE}'}", Locale.US));
        walk("ISO_DATE nested", "ISO_DATE", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_DATE}''}'}", Locale.US));
        walk("ISO_LOCAL_TIME flat", "ISO_LOCAL_TIME", new MessageFormat("{0,choice,0#'{1,ISO_LOCAL_TIME}'}", Locale.US));
        walk("ISO_LOCAL_TIME nested", "ISO_LOCAL_TIME", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_LOCAL_TIME}''}'}", Locale.US));
        walk("ISO_OFFSET_TIME flat", "ISO_OFFSET_TIME", new MessageFormat("{0,choice,0#'{1,ISO_OFFSET_TIME}'}", Locale.US));
        walk("ISO_OFFSET_TIME nested", "ISO_OFFSET_TIME", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_OFFSET_TIME}''}'}", Locale.US));
        walk("ISO_TIME flat", "ISO_TIME", new MessageFormat("{0,choice,0#'{1,ISO_TIME}'}", Locale.US));
        walk("ISO_TIME nested", "ISO_TIME", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_TIME}''}'}", Locale.US));
        walk("ISO_LOCAL_DATE_TIME flat", "ISO_LOCAL_DATE_TIME", new MessageFormat("{0,choice,0#'{1,ISO_LOCAL_DATE_TIME}'}", Locale.US));
        walk("ISO_LOCAL_DATE_TIME nested", "ISO_LOCAL_DATE_TIME", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_LOCAL_DATE_TIME}''}'}", Locale.US));
        walk("ISO_OFFSET_DATE_TIME flat", "ISO_OFFSET_DATE_TIME", new MessageFormat("{0,choice,0#'{1,ISO_OFFSET_DATE_TIME}'}", Locale.US));
        walk("ISO_OFFSET_DATE_TIME nested", "ISO_OFFSET_DATE_TIME", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_OFFSET_DATE_TIME}''}'}", Locale.US));
        walk("ISO_ZONED_DATE_TIME flat", "ISO_ZONED_DATE_TIME", new MessageFormat("{0,choice,0#'{1,ISO_ZONED_DATE_TIME}'}", Locale.US));
        walk("ISO_ZONED_DATE_TIME nested", "ISO_ZONED_DATE_TIME", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_ZONED_DATE_TIME}''}'}", Locale.US));
        walk("ISO_DATE_TIME flat", "ISO_DATE_TIME", new MessageFormat("{0,choice,0#'{1,ISO_DATE_TIME}'}", Locale.US));
        walk("ISO_DATE_TIME nested", "ISO_DATE_TIME", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_DATE_TIME}''}'}", Locale.US));
        walk("ISO_ORDINAL_DATE flat", "ISO_ORDINAL_DATE", new MessageFormat("{0,choice,0#'{1,ISO_ORDINAL_DATE}'}", Locale.US));
        walk("ISO_ORDINAL_DATE nested", "ISO_ORDINAL_DATE", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_ORDINAL_DATE}''}'}", Locale.US));
        walk("ISO_WEEK_DATE flat", "ISO_WEEK_DATE", new MessageFormat("{0,choice,0#'{1,ISO_WEEK_DATE}'}", Locale.US));
        walk("ISO_WEEK_DATE nested", "ISO_WEEK_DATE", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_WEEK_DATE}''}'}", Locale.US));
        walk("ISO_INSTANT flat", "ISO_INSTANT", new MessageFormat("{0,choice,0#'{1,ISO_INSTANT}'}", Locale.US));
        walk("ISO_INSTANT nested", "ISO_INSTANT", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,ISO_INSTANT}''}'}", Locale.US));
        walk("RFC_1123_DATE_TIME flat", "RFC_1123_DATE_TIME", new MessageFormat("{0,choice,0#'{1,RFC_1123_DATE_TIME}'}", Locale.US));
        walk("RFC_1123_DATE_TIME nested", "RFC_1123_DATE_TIME", new MessageFormat("{0,choice,0#'{0,choice,0#''{1,RFC_1123_DATE_TIME}''}'}", Locale.US));
        for (String type : new String[] {"list", "dtf_date", "dtf_time", "dtf_datetime", "BASIC_ISO_DATE", "ISO_LOCAL_DATE", "ISO_OFFSET_DATE", "ISO_DATE", "ISO_LOCAL_TIME", "ISO_OFFSET_TIME", "ISO_TIME", "ISO_LOCAL_DATE_TIME", "ISO_OFFSET_DATE_TIME", "ISO_ZONED_DATE_TIME", "ISO_DATE_TIME", "ISO_ORDINAL_DATE", "ISO_WEEK_DATE", "ISO_INSTANT", "RFC_1123_DATE_TIME"}) {
            walk(type + " computed", type, new MessageFormat(computed("{0,choice,0#'{1," + type + "}'}"), Locale.US));
            MessageFormat applied = new MessageFormat("", Locale.US);
            applied.applyPattern(computed("{0,choice,0#'{0,choice,0#''{1," + type + "}''}'}"));
            walk(type + " computed nested", type, applied);
        }
        objects("list", "{0,list}");
        objects("list", computed("{0,list}"));
        objects("dtf_date", "{0,dtf_date}");
        objects("dtf_date", computed("{0,dtf_date}"));
        objects("dtf_time", "{0,dtf_time}");
        objects("dtf_time", computed("{0,dtf_time}"));
        objects("dtf_datetime", "{0,dtf_datetime}");
        objects("dtf_datetime", computed("{0,dtf_datetime}"));
        objects("BASIC_ISO_DATE", "{0,BASIC_ISO_DATE}");
        objects("BASIC_ISO_DATE", computed("{0,BASIC_ISO_DATE}"));
        objects("ISO_LOCAL_DATE", "{0,ISO_LOCAL_DATE}");
        objects("ISO_LOCAL_DATE", computed("{0,ISO_LOCAL_DATE}"));
        objects("ISO_OFFSET_DATE", "{0,ISO_OFFSET_DATE}");
        objects("ISO_OFFSET_DATE", computed("{0,ISO_OFFSET_DATE}"));
        objects("ISO_DATE", "{0,ISO_DATE}");
        objects("ISO_DATE", computed("{0,ISO_DATE}"));
        objects("ISO_LOCAL_TIME", "{0,ISO_LOCAL_TIME}");
        objects("ISO_LOCAL_TIME", computed("{0,ISO_LOCAL_TIME}"));
        objects("ISO_OFFSET_TIME", "{0,ISO_OFFSET_TIME}");
        objects("ISO_OFFSET_TIME", computed("{0,ISO_OFFSET_TIME}"));
        objects("ISO_TIME", "{0,ISO_TIME}");
        objects("ISO_TIME", computed("{0,ISO_TIME}"));
        objects("ISO_LOCAL_DATE_TIME", "{0,ISO_LOCAL_DATE_TIME}");
        objects("ISO_LOCAL_DATE_TIME", computed("{0,ISO_LOCAL_DATE_TIME}"));
        objects("ISO_OFFSET_DATE_TIME", "{0,ISO_OFFSET_DATE_TIME}");
        objects("ISO_OFFSET_DATE_TIME", computed("{0,ISO_OFFSET_DATE_TIME}"));
        objects("ISO_ZONED_DATE_TIME", "{0,ISO_ZONED_DATE_TIME}");
        objects("ISO_ZONED_DATE_TIME", computed("{0,ISO_ZONED_DATE_TIME}"));
        objects("ISO_DATE_TIME", "{0,ISO_DATE_TIME}");
        objects("ISO_DATE_TIME", computed("{0,ISO_DATE_TIME}"));
        objects("ISO_ORDINAL_DATE", "{0,ISO_ORDINAL_DATE}");
        objects("ISO_ORDINAL_DATE", computed("{0,ISO_ORDINAL_DATE}"));
        objects("ISO_WEEK_DATE", "{0,ISO_WEEK_DATE}");
        objects("ISO_WEEK_DATE", computed("{0,ISO_WEEK_DATE}"));
        objects("ISO_INSTANT", "{0,ISO_INSTANT}");
        objects("ISO_INSTANT", computed("{0,ISO_INSTANT}"));
        objects("RFC_1123_DATE_TIME", "{0,RFC_1123_DATE_TIME}");
        objects("RFC_1123_DATE_TIME", computed("{0,RFC_1123_DATE_TIME}"));
    }
}
