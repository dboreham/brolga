import static java.time.temporal.ChronoField.*;

import java.time.chrono.IsoChronology;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalField;
import java.util.HashMap;
import java.util.Map;

/** The date of a lenient aligned week of a month and a Monday. */
public class LenientWeekDayOfWeek {
    public static void main(String[] args) {
        Map<TemporalField, Long> fields = new HashMap<>(Map.of(
                YEAR, 2024L, MONTH_OF_YEAR, 2L, ALIGNED_WEEK_OF_MONTH, 2L, DAY_OF_WEEK, 1L));
        System.out.println(IsoChronology.INSTANCE.resolveDate(fields, ResolverStyle.LENIENT));
    }
}
