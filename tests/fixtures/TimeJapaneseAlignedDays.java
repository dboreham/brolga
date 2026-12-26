import static java.time.temporal.ChronoField.*;

import java.time.chrono.JapaneseChronology;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalField;
import java.util.HashMap;
import java.util.Map;

/** Lenient Japanese dates from an aligned week and an aligned day, past the month, year and era. */
public class TimeJapaneseAlignedDays {
    static void resolve(Object... pairs) {
        Map<TemporalField, Long> fields = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((TemporalField) pairs[i], ((Number) pairs[i + 1]).longValue());
        }
        String label = java.util.Arrays.toString(pairs);
        System.out.println(label + " -> "
                + JapaneseChronology.INSTANCE.resolveDate(fields, ResolverStyle.LENIENT) + " left " + fields);
    }

    static void month(int year, int month, int week, int day) {
        resolve(YEAR, year, MONTH_OF_YEAR, month, ALIGNED_WEEK_OF_MONTH, week, ALIGNED_DAY_OF_WEEK_IN_MONTH, day);
    }

    static void year(int year, int week, int day) {
        resolve(YEAR, year, ALIGNED_WEEK_OF_YEAR, week, ALIGNED_DAY_OF_WEEK_IN_YEAR, day);
    }

    public static void main(String[] args) {
        month(2024, 2, 2, 3);
        month(2024, 2, 5, 1);
        month(2024, 2, 5, 7);
        month(2019, 4, 5, 3);
        year(2024, 2, 3);
        year(2024, 53, 2);
        year(2024, 53, 3);
        year(2019, 18, 3);
    }
}
