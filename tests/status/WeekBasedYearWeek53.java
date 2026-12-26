import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Week 53 of a week-based year that has 52, parsed in smart mode. */
public class WeekBasedYearWeek53 {
    public static void main(String[] args) {
        try {
            System.out.println(LocalDate.parse("2021-53-1", DateTimeFormatter.ofPattern("YYYY-ww-e", Locale.US)));
        } catch (DateTimeException e) {
            System.out.println("refused");
        }
    }
}
