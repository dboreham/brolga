// A week date whose year does not fit an int.
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarWeekDateOverflow {
    public static void main(String[] args) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        c.clear();
        c.setWeekDate(2021, Integer.MAX_VALUE, Calendar.SUNDAY);
        System.out.println(c.getWeekYear());
    }
}
