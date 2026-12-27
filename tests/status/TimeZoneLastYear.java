import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.TimeZone;

/** The offset in July of the last year that a Date can hold, where the zone's rules have daylight saving. */
public class TimeZoneLastYear {
    public static void main(String[] args) {
        long july = LocalDate.of(292278994, 7, 5).atStartOfDay(ZoneOffset.UTC).toEpochSecond() * 1000;
        System.out.println(TimeZone.getTimeZone("America/New_York").getOffset(july));
    }
}
