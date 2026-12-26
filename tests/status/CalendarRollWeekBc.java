// A week of the year rolled in BC.
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarRollWeekBc {
    static GregorianCalendar calendar(String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        return c;
    }

    public static void main(String[] args) {
        GregorianCalendar c = calendar("UTC");
        c.set(Calendar.ERA, GregorianCalendar.BC);
        c.set(5, Calendar.JANUARY, 1);
        c.roll(Calendar.WEEK_OF_YEAR, -1);
        System.out.println(c.getTimeInMillis());
    }
}
