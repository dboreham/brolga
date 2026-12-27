import java.text.*;
import java.time.*;
import java.util.*;

/**
 * setLocale keeps the subformats that are there, whether the pattern or a setter put them in; only
 * what is made later uses the new locale.
 */
public class MessageSetLocale {
    static final Object[] ARGS = {1234567.5, new Date(0), List.of("a", "b"), LocalDateTime.of(2020, 3, 4, 5, 6)};

    static void show(String label, MessageFormat m, Object arg) {
        Object[] a = {arg};
        Format[] before = m.getFormats();
        String text = m.format(a);
        m.setLocale(Locale.ROOT);
        Format[] after = m.getFormats();
        StringBuilder same = new StringBuilder();
        for (int i = 0; i < after.length; i++) {
            same.append(before[i] == after[i]);
        }
        System.out.println(label + " | " + text + " | " + m.format(a) + " | " + same + " " + m.getLocale());
        System.out.println(label + " | " + m.toPattern());
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        String[] patterns = {"{0}", "{0,number}", "{0,number,integer}", "{0,number,percent}",
            "{0,number,currency}", "{0,number,#,##0.00}", "{0,choice,0#few|10#many {0,number} {0}}",
            "{0,date}", "{0,date,short}", "{0,date,full}", "{0,date,EEEE d MMMM yyyy}", "{0,time}",
            "{0,time,long}", "{0,list}", "{0,list,or}", "{0,list,unit}", "{0,dtf_date}", "{0,dtf_time,short}",
            "{0,dtf_datetime,long}", "{0,dtf_date,EEEE d MMMM}", "{0,ISO_LOCAL_DATE}"};
        for (String p : patterns) {
            int kind = p.contains("list") ? 2 : p.contains("dtf") || p.contains("ISO") ? 3
                    : p.contains("date") || p.contains("time") ? 1 : 0;
            Object arg = ARGS[kind];
            if (p.equals("{0,dtf_datetime,long}")) {
                arg = ZonedDateTime.of((LocalDateTime) arg, ZoneOffset.UTC);
            }
            show(p, new MessageFormat(p, Locale.US), arg);
            MessageFormat set = new MessageFormat("{0}", Locale.US);
            set.setFormat(0, new MessageFormat(p, Locale.US).getFormats().length > 0
                    ? new MessageFormat(p, Locale.US).getFormats()[0] : null);
            show("set " + p, set, arg);
        }
        show("set ChoiceFormat", with(new ChoiceFormat("0#n {0,number}")), 1234567.5);
        show("set DecimalFormat", with(new DecimalFormat("#,##0.0", DecimalFormatSymbols.getInstance(Locale.US))),
                1234567.5);
        show("set SimpleDateFormat", with(new SimpleDateFormat("MMMM", Locale.US)), ARGS[1]);
        show("set DateFormat", with(DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.LONG, Locale.US)),
                ARGS[1]);
        show("set ListFormat", with(ListFormat.getInstance(Locale.US, ListFormat.Type.OR, ListFormat.Style.FULL)),
                ARGS[2]);
        show("set ListFormat of patterns", with(ListFormat.getInstance(new String[] {"{0}s{1}", "{0}m{1}",
            "{0}e{1}", "{0}t{1}", ""})), ARGS[2]);
        show("set MessageFormat", with(new MessageFormat("in {0}", Locale.US)), new Object[] {1234.5});
        show("set date formatter", with(java.time.format.DateTimeFormatter.ofPattern("MMMM", Locale.US).toFormat()),
                ARGS[3]);
        // What is made after the change uses the new locale.
        MessageFormat m = new MessageFormat("{0,number,currency}", Locale.US);
        m.setLocale(Locale.ROOT);
        System.out.println(m.format(new Object[] {2}));
        m.applyPattern("{0,number,currency} {1,list} {2,date,long}");
        System.out.println(m.format(new Object[] {2, ARGS[2], ARGS[1]}));
    }

    static MessageFormat with(Format f) {
        MessageFormat m = new MessageFormat("{0}", Locale.US);
        m.setFormat(0, f);
        return m;
    }
}
