import java.util.*;

/**
 * The hour after a time of day field is cleared with the time computed and no field read in between,
 * where a field may hold no value and still have one stored.
 */
public class CalendarHourAfterMillis {
    static final int[] FIELDS = {Calendar.HOUR_OF_DAY, Calendar.AM_PM, Calendar.HOUR, Calendar.SECOND};
    static final int[] VALUES = {15, 1, 11, 0};

    public static void main(String[] args) {
        for (int given = 1; given < 8; given++) {
            for (int cleared = 0; cleared < 4; cleared++) {
                GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
                c.clear();
                for (int i = 0; i < 3; i++) {
                    if ((given >> i & 1) != 0) {
                        c.set(FIELDS[i], VALUES[i]);
                    }
                }
                c.getTimeInMillis();
                c.clear(FIELDS[cleared]);
                System.out.println("set " + given + " clear " + cleared + " -> " + c.getTimeInMillis() / 3_600_000L);
            }
        }
    }
}
