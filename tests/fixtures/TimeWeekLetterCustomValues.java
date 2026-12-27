import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.util.Locale;

/** The week letters on a temporal whose own fields give values that no date gives, and 'cc'. */
public class TimeWeekLetterCustomValues {
    public static void main(String[] args) {
        for (Locale locale : new Locale[] {Locale.FRANCE, Locale.US, Locale.ROOT}) {
            for (String pattern : new String[] {"w", "ww", "W", "e", "ee", "c"}) {
                StringBuilder out = new StringBuilder(locale + " " + pattern + ":");
                for (long value : new long[] {-1, 0, 9, 10, 99, 100}) {
                    try {
                        out.append(' ').append(DateTimeFormatter.ofPattern(pattern, locale).format(temporal(value)));
                    } catch (RuntimeException e) {
                        out.append(' ').append(e.getMessage());
                    }
                }
                System.out.println(out);
            }
        }
        try {
            DateTimeFormatter.ofPattern("cc");
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    static TemporalAccessor temporal(long value) {
        return new TemporalAccessor() {
            public boolean isSupported(TemporalField field) {
                return true;
            }

            public long getLong(TemporalField field) {
                if (field == ChronoField.DAY_OF_WEEK) {
                    return 1;
                }
                if (field == ChronoField.DAY_OF_MONTH || field == ChronoField.DAY_OF_YEAR) {
                    return value * 7;
                }
                return field == ChronoField.YEAR ? 2024 : value;
            }

            public int get(TemporalField field) {
                return (int) getLong(field);
            }
        };
    }
}
