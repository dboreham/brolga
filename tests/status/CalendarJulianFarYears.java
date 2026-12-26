// A year past the millisecond range in a calendar that is always Julian.
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarJulianFarYears {
    static GregorianCalendar calendar(String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        return c;
    }

    public static void main(String[] args) {
        GregorianCalendar c = calendar("UTC");
        c.setGregorianChange(new Date(Long.MAX_VALUE));
        c.set(2_000_000_000, Calendar.JANUARY, 1);
        System.out.println(c.getTimeInMillis());
    }
}
