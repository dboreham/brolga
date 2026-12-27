import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.chrono.MinguoDate;
import java.time.chrono.ThaiBuddhistDate;
import java.time.format.DateTimeFormatter;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;

/**
 * Every date and time conversion with every type the class takes for them: a type that lacks the
 * field is refused, every other one is formatted.
 */
public class FormatDateTypes {
    public static void main(String[] args) {
        LocalDateTime local = LocalDateTime.of(2026, 12, 25, 3, 4, 5);
        Calendar calendar = Calendar.getInstance(Locale.US);
        calendar.setTimeInMillis(0);
        Object[] dates = {
            0L, new Date(0), new GregorianCalendar(2026, Calendar.DECEMBER, 25), calendar, Instant.EPOCH,
            local, local.toLocalDate(), local.toLocalTime(),
            OffsetDateTime.of(local, ZoneOffset.UTC), OffsetTime.of(local.toLocalTime(),
                    ZoneOffset.UTC), ZonedDateTime.of(local, ZoneOffset.UTC), Year.of(2026),
            YearMonth.of(2026, 12), MonthDay.of(12, 25), Month.MAY, DayOfWeek.FRIDAY,
            ZoneOffset.UTC, ThaiBuddhistDate.from(local), MinguoDate.from(local),
            DateTimeFormatter.ISO_DATE.parse("2026-12-25")};
        for (char c : "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc".toCharArray()) {
            for (Object date : dates) {
                for (String format : new String[] {"%t" + c, "%T" + c, "%-30t" + c}) {
                    String type = date.getClass().getSimpleName();
                    try {
                        System.out.println(format + " " + type + " " + String.format(Locale.US, format, date) + "|");
                    } catch (RuntimeException e) {
                        System.out.println(format + " " + type + " " + e);
                    }
                }
            }
        }
    }
}
