import java.text.MessageFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Locale;

/**
 * The rows of MessageFormat's table of subformats with the default locale and the message's locale
 * each US, UK, German and root, on letters that depend on the locale. Each line has the message's
 * text and whether it is the text of the call the table names for that row.
 */
public class MessageCustomLocales {
    static final LocalDateTime WHEN = LocalDateTime.of(2021, 1, 1, 13, 4, 5);
    static final Locale[] LOCALES = {Locale.US, Locale.UK, Locale.GERMANY, Locale.ROOT};

    interface Text {
        String get();
    }

    static String of(Text text) {
        try {
            return text.get();
        } catch (UnsupportedOperationException | IllegalArgumentException e) {
            // Missing locale data; through a Format it comes as an IllegalArgumentException.
            return "unsupported";
        }
    }

    static void row(String label, String element, Locale locale, Object value, Text documented) {
        String shown = of(() -> new MessageFormat("{0," + element + "}", locale).format(new Object[] {value}));
        String named = of(documented);
        System.out.println(label + " " + element + ": " + shown + (shown.equals(named) ? "" : " (documented " + named + ")"));
    }

    static DateTimeFormatter localized(String type, FormatStyle style) {
        return switch (type) {
            case "dtf_date" -> DateTimeFormatter.ofLocalizedDate(style);
            case "dtf_time" -> DateTimeFormatter.ofLocalizedTime(style);
            default -> DateTimeFormatter.ofLocalizedDateTime(style);
        };
    }

    public static void main(String[] args) {
        // The test lists the texts of a date, which would otherwise follow the machine's zone.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"));
        String[] patterns = {"B", "MMMM", "MMMMM", "YYYY-ww-e", "EEEE", "a"};
        for (Locale fallback : LOCALES) {
            for (Locale locale : LOCALES) {
                Locale.setDefault(fallback);
                String label = "default " + fallback + " message " + locale;
                for (String type : new String[] {"dtf_date", "dtf_time", "dtf_datetime"}) {
                    for (String pattern : patterns) {
                        row(label, type + "," + pattern, locale, WHEN,
                                () -> DateTimeFormatter.ofPattern(pattern, locale).format(WHEN));
                    }
                    row(label, type, locale, WHEN,
                            () -> localized(type, FormatStyle.MEDIUM).withLocale(locale).format(WHEN));
                    for (FormatStyle style : new FormatStyle[] {FormatStyle.SHORT, FormatStyle.MEDIUM}) {
                        row(label, type + "," + style.name().toLowerCase(Locale.ROOT), locale, WHEN,
                                () -> localized(type, style).withLocale(locale).format(WHEN));
                    }
                }
                row(label, "number", locale, 1234.5, () -> java.text.NumberFormat.getInstance(locale).format(1234.5));
                row(label, "number,integer", locale, 1234.5,
                        () -> java.text.NumberFormat.getIntegerInstance(locale).format(1234.5));
                row(label, "number,percent", locale, 0.5,
                        () -> java.text.NumberFormat.getPercentInstance(locale).format(0.5));
                row(label, "number,#,##0.0", locale, 1234.5, () -> new java.text.DecimalFormat("#,##0.0",
                        java.text.DecimalFormatSymbols.getInstance(locale)).format(1234.5));
                java.util.Date date = new java.util.Date(0);
                row(label, "date,MMMM EEEE", locale, date,
                        () -> new java.text.SimpleDateFormat("MMMM EEEE", locale).format(date));
                row(label, "time,a YYYY-ww-u", locale, date,
                        () -> new java.text.SimpleDateFormat("a YYYY-ww-u", locale).format(date));
                List<String> list = List.of("a", "b", "c");
                row(label, "list", locale, list, () -> java.text.ListFormat
                        .getInstance(locale, java.text.ListFormat.Type.STANDARD, java.text.ListFormat.Style.FULL)
                        .format(list));
                row(label, "list,or", locale, list, () -> java.text.ListFormat
                        .getInstance(locale, java.text.ListFormat.Type.OR, java.text.ListFormat.Style.FULL)
                        .format(list));
            }
        }
    }
}
