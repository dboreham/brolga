// Whether the era is set after a year of zero.
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarIsSetEra {
    static GregorianCalendar calendar(String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        return c;
    }

    public static void main(String[] args) {
        GregorianCalendar c = calendar("UTC");
        c.set(Calendar.YEAR, 0);
        c.getTimeInMillis();
        System.out.println(c.isSet(Calendar.ERA));
    }
}
