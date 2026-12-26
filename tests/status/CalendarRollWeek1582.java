// A week of the year rolled from a day of the next week year, at the end of 1582.
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarRollWeek1582 {
    static GregorianCalendar calendar(String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        return c;
    }

    public static void main(String[] args) {
        GregorianCalendar c = calendar("UTC");
        c.set(1582, Calendar.DECEMBER, 30);
        c.roll(Calendar.WEEK_OF_YEAR, 1);
        System.out.println(c.getTimeInMillis());
    }
}
