// An hour rolled backwards into a gap at midnight.
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarRollMidnightGap {
    static GregorianCalendar calendar(String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        return c;
    }

    public static void main(String[] args) {
        GregorianCalendar c = calendar("America/Havana");
        c.set(2021, Calendar.MARCH, 14, 1, 15);
        c.roll(Calendar.HOUR_OF_DAY, -1);
        System.out.println(c.getTimeInMillis());
    }
}
