import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Every count of every week letter, printed. */
public class TimeWeekLetterFormatting {
    public static void main(String[] args) {
        LocalDate[] dates = {
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31), LocalDate.of(2021, 1, 2),
            LocalDate.of(2026, 3, 8), LocalDate.of(5, 6, 7), LocalDate.of(-44, 3, 15),
            LocalDate.of(12345, 10, 30),
        };
        // the text styles of 'e' and 'c' need day names, which FRANCE does not have here
        String[] numbers = {
            "w", "ww", "www", "W", "WW", "e", "ee", "c", "cc", "Y", "YY", "YYY", "YYYY", "YYYYY",
            "YYYYYY", "YYYYYYYYY", "YYYYwwe", "uuuuWc", "wHH", "ppw", "ppppY",
        };
        String[] names = {"eee", "eeee", "eeeee", "eeeeee", "ccc", "cccc", "ccccc", "cccccc"};
        for (Locale locale : new Locale[] {Locale.FRANCE, Locale.US, Locale.ROOT}) {
            for (String pattern : numbers) {
                line(locale, pattern, dates);
            }
            if (!locale.equals(Locale.FRANCE)) {
                for (String pattern : names) {
                    line(locale, pattern, dates);
                }
            }
        }
    }

    static void line(Locale locale, String pattern, LocalDate[] dates) {
        StringBuilder out = new StringBuilder(locale + " " + pattern + ":");
        try {
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern, locale);
            out.append(' ').append(formatter);
            for (LocalDate date : dates) {
                try {
                    out.append(' ').append(formatter.format(date.atTime(7, 8)));
                } catch (RuntimeException e) {
                    out.append(' ').append(e.getClass().getSimpleName());
                }
            }
        } catch (IllegalArgumentException e) {
            out.append(" IllegalArgumentException ").append(e.getMessage());
        }
        System.out.println(out);
    }
}
