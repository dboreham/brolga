import java.text.ListFormat;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Custom list patterns that hold a format element: every type and style of MessageFormat's table,
 * in each of the five patterns, and bare placeholders, for one to five elements.
 */
public class ListElements {
    static final String[] NAMES = {"start", "middle", "end", "two", "three"};
    static final String[] PLAIN = {"{0}, {1}", "{0}; {1}", "{0} and {1}", "{0} & {1}", "{0}, {1} + {2}"};

    static String shown(Object text) {
        return String.valueOf(text).replace('\u202f', '~');
    }

    static void show(String element, int where, String kind, Object[] values) {
        String[] patterns = PLAIN.clone();
        // The element goes just before the last placeholder.
        String last = where == 4 ? "{2}" : "{1}";
        patterns[where] = patterns[where].replace(last, "(" + element + ") " + last);
        String label = NAMES[where] + " " + element + " " + kind;
        try {
            ListFormat format = ListFormat.getInstance(patterns);
            StringBuilder out = new StringBuilder(label);
            for (int size = 1; size <= 5; size++) {
                Object[] list = new Object[size];
                for (int i = 0; i < size; i++) {
                    list[i] = values[i % values.length];
                }
                try {
                    out.append(" | ").append(shown(format.format((Object) list)));
                } catch (IllegalArgumentException e) {
                    out.append(" | IllegalArgumentException");
                }
            }
            System.out.println(out);
        } catch (IllegalArgumentException e) {
            System.out.println(label + " | refused by getInstance");
        }
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Locale.setDefault(Locale.US);
        Object[] numbers = {1234567.891, 2, 0.5};
        Object[] dates = {new Date(1_700_000_000_000L), new Date(0)};
        Object[] zoned = {ZonedDateTime.of(2024, 5, 6, 7, 8, 9, 0, ZoneId.of("UTC"))};
        Object[] lists = {List.of("x", "y", "z"), List.of("p", "q")};
        for (int where = 0; where < 5; where++) {
            for (String style : new String[] {"", ",number", ",number,integer", ",number,currency", ",number,percent",
                ",number,#,##0.0", ",choice,0#none|1#one|1<many"}) {
                show("{0" + style + "}", where, "number", numbers);
            }
            for (String type : new String[] {"date", "time"}) {
                for (String style : new String[] {"", ",short", ",medium", ",long", ",full", ",yyyy HH"}) {
                    show("{0," + type + style + "}", where, "date", dates);
                }
            }
            for (String type : new String[] {"dtf_date", "dtf_time", "dtf_datetime"}) {
                for (String style : new String[] {"", ",short", ",medium", ",long", ",full", ",yyyy HH"}) {
                    show("{0," + type + style + "}", where, "zoned", zoned);
                }
            }
            for (String type : new String[] {"BASIC_ISO_DATE", "ISO_LOCAL_DATE", "ISO_OFFSET_DATE", "ISO_DATE",
                "ISO_LOCAL_TIME", "ISO_OFFSET_TIME", "ISO_TIME", "ISO_LOCAL_DATE_TIME", "ISO_OFFSET_DATE_TIME",
                "ISO_ZONED_DATE_TIME", "ISO_DATE_TIME", "ISO_ORDINAL_DATE", "ISO_WEEK_DATE", "ISO_INSTANT",
                "RFC_1123_DATE_TIME"}) {
                show("{0," + type + "}", where, "zoned", zoned);
            }
            for (String style : new String[] {"", ",or", ",unit", ",and"}) {
                show("{0,list" + style + "}", where, "list", lists);
            }
            show("{0,spellout}", where, "number", numbers);
            show("{0}", where, "number", numbers);
            show("{1}", where, "number", numbers);
            show("{7,date}", where, "number", numbers);
        }
        String[] patterns = PLAIN.clone();
        patterns[3] = "{0} on {1} ({1}, {0}) {0}";
        ListFormat format = ListFormat.getInstance(patterns);
        Object[] values = {List.of("a", "b"), new Date(0)};
        System.out.println(shown(format.format((Object) values)));
        System.out.println(shown(format.format(values, new StringBuffer(">"), new java.text.FieldPosition(0))));
        var iterator = format.formatToCharacterIterator(values);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < iterator.getEndIndex(); i = iterator.getRunLimit()) {
            iterator.setIndex(i);
            out.append(iterator.getRunLimit()).append(' ');
        }
        System.out.println(out);
        System.out.println(format.toString().contains("({1}, {0})"));
        System.out.println(format.equals(ListFormat.getInstance(format.getPatterns())));
    }
}
