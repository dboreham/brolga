import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;

// Constant date formats of a date, a time and an offset, in a program that boxes no long and makes
// no Date or Instant.
public class FormatDateLocalDate {
    public static void main(String[] args) {
        System.out.println(String.format("%tF %<tA %<tB %<tj", LocalDate.of(2026, 12, 25)));
        System.out.printf("%tH:%<tM%n", LocalTime.of(4, 7));
        System.out.println(String.format("%tz %<tZ", ZoneOffset.ofHours(2)));
    }
}
