// The most weeks of a year, with a pending day of the week that moves the date back into 1582.
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarPendingWeekMaximum {
    static GregorianCalendar calendar(String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        return c;
    }

    public static void main(String[] args) {
        GregorianCalendar c = calendar("UTC");
        c.setTimeInMillis(-12_212_553_600_000L);
        c.set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY);
        System.out.println(c.getActualMaximum(Calendar.WEEK_OF_YEAR));
    }
}
