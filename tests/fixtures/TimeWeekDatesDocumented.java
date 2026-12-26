import static java.time.temporal.ChronoField.*;

import java.time.LocalDate;
import java.time.chrono.Chronology;
import java.time.chrono.IsoChronology;
import java.time.chrono.JapaneseChronology;
import java.time.chrono.MinguoChronology;
import java.time.chrono.ThaiBuddhistChronology;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalField;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Lenient dates from an aligned week and a day of the week, and a smart week 53 in a year of 52
 * weeks, as documented. A JVM answers differently, so the test lists the expected output.
 */
public class TimeWeekDatesDocumented {
    static String resolve(Chronology chronology, Object... pairs) {
        Map<TemporalField, Long> fields = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((TemporalField) pairs[i], ((Number) pairs[i + 1]).longValue());
        }
        try {
            Object date = chronology.resolveDate(fields, ResolverStyle.LENIENT);
            return fields.isEmpty() ? date.toString() : date + " left " + fields;
        } catch (ArithmeticException e) {
            return e.getClass().getSimpleName();
        }
    }

    static void lenient(Chronology chronology, int year) {
        for (long day : new long[] {1, 4, 7, 8, 15, 0, -6, -7, Long.MIN_VALUE, Long.MAX_VALUE}) {
            System.out.println(day + ": "
                    + resolve(chronology, YEAR, year, MONTH_OF_YEAR, 2, ALIGNED_WEEK_OF_MONTH, 2, DAY_OF_WEEK, day)
                    + " | " + resolve(chronology, YEAR, year, ALIGNED_WEEK_OF_YEAR, 2, DAY_OF_WEEK, day));
        }
        System.out.println(
                resolve(chronology, YEAR, year, MONTH_OF_YEAR, 15, ALIGNED_WEEK_OF_MONTH, -3, DAY_OF_WEEK, 3));
    }

    public static void main(String[] args) {
        lenient(IsoChronology.INSTANCE, 2024);
        lenient(ThaiBuddhistChronology.INSTANCE, 2567);
        lenient(MinguoChronology.INSTANCE, 113);
        lenient(JapaneseChronology.INSTANCE, 2024);
        System.out.println(LocalDate.parse("2021-53-1", DateTimeFormatter.ofPattern("YYYY-ww-e", Locale.US)));
    }
}
