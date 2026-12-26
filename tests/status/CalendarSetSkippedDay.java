// A field set with a set offset on the last minute before the end of the day after the one Samoa skipped.
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarSetSkippedDay {
    static GregorianCalendar calendar(String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        return c;
    }

    public static void main(String[] args) {
        GregorianCalendar c = calendar("Pacific/Apia");
        c.setTimeInMillis(1_325_239_200_000L);
        c.get(Calendar.YEAR);
        c.set(Calendar.MINUTE, -1);
        c.set(Calendar.DST_OFFSET, 0);
        System.out.println(c.getTimeInMillis());
    }
}
