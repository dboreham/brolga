import java.text.ParsePosition;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.JulianFields;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.time.temporal.WeekFields;
import java.util.Locale;

/** How the week letters share digits with the numbers next to them. */
public class TimeWeekLetterParsing {
    static final Locale[] LOCALES = {Locale.FRANCE, Locale.US, Locale.ROOT};

    static final String[] PATTERNS = {
        "w", "ww", "W", "e", "ee", "c", "Y", "YY", "YYY", "YYYY", "YYYYY",
        // the week letter last
        "uuuuw", "uuuuww", "uuuuW", "uuuue", "uuuuee", "uuuuc", "uuuuY", "uuuuYY", "uuuuYYYY", "gW", "HHw",
        // first
        "wHH", "wwHH", "WHH", "eHH", "eeHH", "cHH", "YHH", "YYHH", "YYYHH", "YYYYHH",
        // in the middle and in longer runs
        "HHwmm", "uuuuwwe", "uuuuWHH", "uuuueHH", "YYYYww", "Yww", "YYwwe", "Ywwe", "YYYYwwWe",
        "YYYYMMdd",
        // a literal, an optional section or padding between; OpenJDK throws ClassCastException for a
        // number appended after a padded one
        "uuuu'-'ww", "ww'-'HH", "uuuu[ww]", "uuuu[HH]ww", "[ww]HH", "ww[HH]", "uuuu[wwHH]",
        "HHppw", "uuuuppw", "uuuu-MM-W-e",
    };

    static final String[] TEXTS = {
        "4", "24", "01", "29", "312", "512", "2024", "20245", "202405", "2024059", "20240512",
        "202405120", "2024-05", "-5", "+2024", " 45", "12345678901234567890", "2024-02-29-5",
    };

    public static void main(String[] args) {
        for (Locale locale : LOCALES) {
            for (String pattern : PATTERNS) {
                for (boolean lenient : new boolean[] {false, true}) {
                    DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder();
                    if (lenient) {
                        builder.parseLenient();
                    }
                    line(locale + " " + pattern + (lenient ? " L" : " S"),
                            builder.appendPattern(pattern).toFormatter(locale), locale);
                }
            }
            // letters and numbers appended by separate calls, and a change of mode between them
            line(locale + " year+ww", new DateTimeFormatterBuilder()
                    .appendValue(ChronoField.YEAR).appendPattern("ww").toFormatter(locale), locale);
            line(locale + " w+hour", new DateTimeFormatterBuilder()
                    .appendPattern("w").appendValue(ChronoField.HOUR_OF_DAY, 2).toFormatter(locale), locale);
            line(locale + " Y+w+W", new DateTimeFormatterBuilder()
                    .appendPattern("Y").appendPattern("ww").appendPattern("W").toFormatter(locale), locale);
            line(locale + " w+lenient+HH", new DateTimeFormatterBuilder()
                    .appendPattern("w").parseLenient().appendPattern("HH").toFormatter(locale), locale);
            resolved(locale);
        }
    }

    static void line(String name, DateTimeFormatter formatter, Locale locale) {
        WeekFields weeks = WeekFields.of(locale);
        TemporalField[] fields = {
            weeks.weekBasedYear(), weeks.weekOfWeekBasedYear(), weeks.weekOfMonth(), weeks.dayOfWeek(),
            ChronoField.YEAR, ChronoField.MONTH_OF_YEAR, ChronoField.DAY_OF_MONTH, ChronoField.HOUR_OF_DAY,
            ChronoField.MINUTE_OF_HOUR, JulianFields.MODIFIED_JULIAN_DAY,
        };
        String[] codes = {"Y", "w", "W", "e", "u", "M", "d", "H", "m", "g"};
        StringBuilder out = new StringBuilder(name).append(':');
        for (String text : TEXTS) {
            ParsePosition position = new ParsePosition(0);
            TemporalAccessor parsed = formatter.parseUnresolved(text, position);
            out.append(' ');
            if (position.getErrorIndex() >= 0) {
                out.append('x').append(position.getErrorIndex());
                continue;
            }
            out.append(position.getIndex());
            for (int i = 0; i < fields.length; i++) {
                if (parsed.isSupported(fields[i])) {
                    out.append(codes[i]).append(parsed.getLong(fields[i]));
                }
            }
        }
        System.out.println(out);
    }

    /** Whole dates, strict and lenient. */
    static void resolved(Locale locale) {
        String[][] cases = {
            {"uuuu-MM-W-e", "2024-02-29-5"}, {"uuuu-MM-W-e", "2024-02-4-5"}, {"YYYYwwe", "2024055"},
            {"YYYY'-W'w-e", "2024-W5-1"}, {"YYwwc", "24052"}, {"YYYYwwe", "202451"},
        };
        for (String[] c : cases) {
            for (boolean lenient : new boolean[] {false, true}) {
                DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder();
                if (lenient) {
                    builder.parseLenient();
                }
                DateTimeFormatter formatter = builder.appendPattern(c[0]).toFormatter(locale);
                String result;
                try {
                    result = LocalDate.parse(c[1], formatter).toString();
                } catch (RuntimeException e) {
                    result = e.getClass().getSimpleName();
                }
                System.out.println(locale + " " + c[0] + " " + c[1] + (lenient ? " L " : " S ") + result);
            }
        }
    }
}
