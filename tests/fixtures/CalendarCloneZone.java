import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

/** What a calendar and its clone share: the time zone, the set fields and the time. */
public class CalendarCloneZone {
    public static void main(String[] args) {
        SimpleTimeZone zone = new SimpleTimeZone(3_600_000, "One");
        GregorianCalendar first = new GregorianCalendar(zone);
        first.clear();
        first.set(2020, Calendar.MARCH, 4, 5, 6, 7);
        GregorianCalendar second = (GregorianCalendar) first.clone();
        System.out.println("equal " + first.equals(second) + " " + (first.hashCode() == second.hashCode()));
        ((SimpleTimeZone) second.getTimeZone()).setRawOffset(7_200_000);
        System.out.println("through the clone's getter: first " + first.getTimeZone().getRawOffset()
                + " second " + second.getTimeZone().getRawOffset() + " zone " + zone.getRawOffset());
        zone.setRawOffset(10_800_000);
        System.out.println("through the zone given: first " + first.getTimeZone().getRawOffset()
                + " second " + second.getTimeZone().getRawOffset());
        GregorianCalendar third = new GregorianCalendar(TimeZone.getTimeZone("Europe/Paris"));
        GregorianCalendar fourth = (GregorianCalendar) third.clone();
        System.out.println("same object " + (third.getTimeZone() == fourth.getTimeZone()));
        second.set(Calendar.DAY_OF_MONTH, 9);
        System.out.println("fields apart " + first.get(Calendar.DAY_OF_MONTH) + " " + second.get(Calendar.DAY_OF_MONTH));
        GregorianCalendar unset = new GregorianCalendar(new SimpleTimeZone(0, "Zero"));
        unset.clear();
        GregorianCalendar copy = (GregorianCalendar) unset.clone();
        copy.set(Calendar.YEAR, 1999);
        System.out.println("set " + unset.isSet(Calendar.YEAR) + " " + copy.isSet(Calendar.YEAR));
    }
}
