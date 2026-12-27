import java.text.ChoiceFormat;
import java.text.Format;
import java.text.ListFormat;
import java.text.MessageFormat;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** MessageFormat's list and java.time elements, with patterns read at run time. */
public class MessageTypes {
    interface Call {
        Object run() throws Exception;
    }

    static void show(String label, Call call) {
        String shown;
        try {
            shown = String.valueOf(call.run());
        } catch (Exception e) {
            shown = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(label + " | " + shown.replace('\u202f', '~'));
    }

    public static void main(String[] args) {
        ZonedDateTime when = ZonedDateTime.of(2023, 11, 16, 13, 4, 5, 0, ZoneId.of("America/New_York"));
        String[] elements = {"dtf_date", "dtf_date, ", "dtf_date, SHORT ", "DTF_DATE,medium", "dtf_date,Long",
            "dtf_date,full", "dtf_date, yyyy ", "dtf_time", "dtf_time,short", "dtf_time,medium", "dtf_time,long",
            "dtf_time,full", "dtf_datetime", "dtf_datetime,short", "dtf_datetime,long", "dtf_datetime,full",
            "dtf_datetime,MMM d", "BASIC_ISO_DATE", "ISO_LOCAL_DATE", " Iso_Offset_Date ", "ISO_DATE",
            "ISO_LOCAL_TIME", "ISO_OFFSET_TIME", "ISO_TIME", "ISO_LOCAL_DATE_TIME", "ISO_OFFSET_DATE_TIME",
            "ISO_ZONED_DATE_TIME", "ISO_DATE_TIME", "ISO_ORDINAL_DATE", "iso_wee\u212a_date", "\u0131so_date", "i\u017fo_offset_date", "dtf_t\u0131me,\u017fhort",
            "iso_o\ufb00set_date", "ISO_WEEK_DATE", "ISO_INSTANT",
            "RFC_1123_DATE_TIME", "ISO_DATE,short", "iso_local_date_x", "dtf", "dtf_date,l", "dtf_date,#",
            "dtf_date,'#'", "dtf_date,[yyyy]", "dtf_date,yyyy,MM"};
        for (Locale locale : new Locale[] {Locale.US, Locale.ROOT}) {
            for (String element : elements) {
                show(locale + " " + element, () -> {
                    MessageFormat format = new MessageFormat("{0," + element + "}", locale);
                    return format.format(new Object[] {when}) + " " + format.toPattern();
                });
            }
        }
        Object[] lists = {List.of("a", "b", "c"), new String[] {"x", "y"}, List.of(1, 2, 3), List.of(1000, 2)};
        String pattern = args.length > 0 ? args[0] : "{0,list} {1,list,or} {2,list,unit} {3,LIST, Or }";
        for (Locale locale : new Locale[] {Locale.US, Locale.ROOT}) {
            MessageFormat format = new MessageFormat(pattern, locale);
            show(locale + " lists", () -> format.format(lists) + " " + format.toPattern());
        }
        for (String element : new String[] {"list,", "list,  ", "list,and", "list, And ", "list,short",
                "list,unit,x", "li\ufb06", "l\u0131st,un\u0131t", "cho\u0131ce,0#a", "t\u0131me,\u017fhort",
                "number,\u0131nteger", "date,\u017fhort", "L\u0130ST"}) {
            show(element, () -> new MessageFormat("{0," + element + "}", Locale.US).toPattern());
        }
        show("not temporal", () -> new MessageFormat("{0,dtf_date}").format(new Object[] {5}));
        show("not a list", () -> new MessageFormat("{0,list}").format(new Object[] {"s"}));
        show("empty list", () -> new MessageFormat("{0,list}").format(new Object[] {List.of()}));
        show("nulls", () -> new MessageFormat("{0,dtf_date} {1,list}").format(new Object[] {null, null}));
        show("choice", () -> new MessageFormat("{0,choice,0#none|0<{1,list} on {2,ISO_DATE}}")
                .format(new Object[] {1, List.of("a", "b"), when}));
        show("parse date", () -> new MessageFormat("on {0,ISO_LOCAL_DATE}!", Locale.US)
                .parse("on 2023-11-16!").length);
        show("parse bad date", () -> new MessageFormat("on {0,ISO_LOCAL_DATE}!", Locale.US).parse("on 2023-11-1x!"));
        show("parse list", () -> Arrays.toString(new MessageFormat("got {0,list}", Locale.US)
                .parse("got a, b, and c")));
        for (Locale listLocale : new Locale[] {Locale.ROOT, Locale.US}) {
            for (Locale locale : new Locale[] {Locale.ROOT, Locale.US}) {
                StringBuilder out = new StringBuilder();
                for (ListFormat.Type type : ListFormat.Type.values()) {
                    for (ListFormat.Style style : ListFormat.Style.values()) {
                        MessageFormat format = new MessageFormat("{0}", locale);
                        format.setFormat(0, ListFormat.getInstance(listLocale, type, style));
                        out.append(format.toPattern()).append(' ');
                    }
                }
                System.out.println(listLocale + " in " + locale + ": " + out);
            }
        }
        show("custom list", () -> {
            MessageFormat format = new MessageFormat("{0}", Locale.US);
            format.setFormat(0, ListFormat.getInstance(ListFormat.getInstance(Locale.US, ListFormat.Type.OR,
                    ListFormat.Style.FULL).getPatterns()));
            return format.toPattern() + " " + format.format(lists);
        });
        show("formatter", () -> {
            MessageFormat format = new MessageFormat("{0}", Locale.US);
            format.setFormat(0, DateTimeFormatter.ISO_DATE.toFormat());
            return format.toPattern() + " " + format.format(new Object[] {when});
        });
        show("iterator", () -> {
            var iterator = new MessageFormat("x{0,list}y", Locale.US)
                    .formatToCharacterIterator(new Object[] {List.of("a", "b")});
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < iterator.getEndIndex(); i = iterator.getRunLimit()) {
                iterator.setIndex(i);
                out.append(iterator.getAttributes()).append(iterator.getRunLimit()).append(' ');
            }
            return out;
        });
        Format[] formats = new MessageFormat("{0,list}{1,dtf_time}", Locale.US).getFormats();
        System.out.println(formats[0] instanceof ListFormat);
        show("choice format", () -> new ChoiceFormat("0#{0,list}").format(0));
    }
}
