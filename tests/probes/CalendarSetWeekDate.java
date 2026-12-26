import java.util.*;

/**
 * GregorianCalendar.setWeekDate with fields already pending, the public calls a Calendar.Builder
 * week date amounts to. A library that differs here differs in the builder too. The last line has no
 * week date: a builder given an era that does not exist.
 */
public class CalendarSetWeekDate {
    static void show(String what, boolean lenient, int... pairs) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        c.setLenient(lenient);
        c.clear();
        String result;
        try {
            for (int i = 0; i < pairs.length; i += 2) {
                c.set(pairs[i], pairs[i + 1]);
            }
            c.setWeekDate(2020, 10, Calendar.MONDAY);
            result = "millis=" + c.getTimeInMillis() + " era=" + c.get(Calendar.ERA);
        } catch (IllegalArgumentException e) {
            result = e.getMessage();
        }
        System.out.println(what + (lenient ? "" : " strict") + ": " + result);
    }

    public static void main(String[] args) {
        show("nothing pending", true);
        show("hour of day 25", true, Calendar.HOUR_OF_DAY, 25);
        show("zone offset", true, Calendar.ZONE_OFFSET, 3_600_000);
        show("dst offset", true, Calendar.DST_OFFSET, 3_600_000);
        show("era BC", true, Calendar.ERA, GregorianCalendar.BC);
        show("era 5", true, Calendar.ERA, 5);
        show("day of year", false, Calendar.DAY_OF_YEAR, 20);
        show("week of month", false, Calendar.WEEK_OF_MONTH, 3);
        show("a date and another week", false, Calendar.YEAR, 2024, Calendar.MONTH, 6, Calendar.DAY_OF_MONTH, 4,
                Calendar.WEEK_OF_YEAR, 10, Calendar.DAY_OF_WEEK, 2);
        show("month and day that do not exist", false, Calendar.MONTH, 1, Calendar.DAY_OF_MONTH, 30);
        try {
            Calendar c = new Calendar.Builder().setTimeZone(TimeZone.getTimeZone("UTC")).setFields(Calendar.ERA, 5, Calendar.YEAR, 2000)
                    .build();
            System.out.println("builder era 5: millis=" + c.getTimeInMillis());
        } catch (IllegalArgumentException e) {
            System.out.println("builder era 5: " + e.getMessage());
        }
    }
}
