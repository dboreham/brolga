import static java.time.temporal.ChronoField.*;

import java.time.DateTimeException;
import java.time.chrono.JapaneseChronology;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalField;
import java.util.HashMap;
import java.util.Map;

/**
 * Japanese dates from an aligned week, as {@code resolveDate} documents them: strict mode refuses a
 * date in another month or year, and a named day is the next or same one. A JVM refuses the fields
 * in strict and smart mode and counts a lenient named day as days, so the test lists the output.
 */
public class TimeJapaneseWeeksDocumented {
    static String resolve(ResolverStyle style, Object[] pairs) {
        Map<TemporalField, Long> fields = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((TemporalField) pairs[i], ((Number) pairs[i + 1]).longValue());
        }
        try {
            Object date = JapaneseChronology.INSTANCE.resolveDate(fields, style);
            String text = date.toString().replace("Japanese ", "");
            return fields.isEmpty() ? text : text + " left " + fields;
        } catch (DateTimeException e) {
            return e.getMessage().replace("Strict mode rejected resolved date as it is in a ", "refused: ");
        }
    }

    static void all(String label, Object... pairs) {
        for (ResolverStyle style : ResolverStyle.values()) {
            System.out.println(label + " " + style + " " + resolve(style, pairs));
        }
    }

    static void month(int year, int month, int week, int aligned, int named) {
        String label = year + "-" + month + " week " + week;
        all(label + " aligned " + aligned, YEAR, year, MONTH_OF_YEAR, month,
                ALIGNED_WEEK_OF_MONTH, week, ALIGNED_DAY_OF_WEEK_IN_MONTH, aligned);
        all(label + " day " + named,
                YEAR, year, MONTH_OF_YEAR, month, ALIGNED_WEEK_OF_MONTH, week, DAY_OF_WEEK, named);
    }

    static void year(int year, int week, int aligned, int named) {
        String label = year + " week " + week;
        all(label + " aligned " + aligned,
                YEAR, year, ALIGNED_WEEK_OF_YEAR, week, ALIGNED_DAY_OF_WEEK_IN_YEAR, aligned);
        all(label + " day " + named, YEAR, year, ALIGNED_WEEK_OF_YEAR, week, DAY_OF_WEEK, named);
    }

    public static void main(String[] args) {
        // February 2024 starts on a Thursday and has 29 days.
        month(2024, 2, 2, 3, 3);
        month(2024, 2, 5, 1, 4);
        month(2024, 2, 5, 2, 3);
        // Week 53 of 2024 starts on Monday, December 30.
        year(2024, 2, 3, 3);
        year(2024, 53, 2, 2);
        year(2024, 53, 3, 3);
        // The era changes on May 1, 2019, which is another month and not another year.
        month(2019, 4, 5, 2, 3);
        year(2019, 18, 3, 3);
    }
}
