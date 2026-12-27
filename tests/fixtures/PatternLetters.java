import java.text.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Counts of `B` and `v` letters that no pattern takes, and month names that are null. */
public class PatternLetters {
    static void show(String what, java.util.function.Supplier<Object> body) {
        try {
            System.out.println(what + ": " + body.get());
        } catch (RuntimeException e) {
            System.out.println(what + ": " + e);
        }
    }

    public static void main(String[] args) {
        for (String letter : new String[] {"B", "v"}) {
            for (int count = 1; count <= 7; count++) {
                String pattern = letter.repeat(count);
                show(pattern, () -> DateTimeFormatter.ofPattern(pattern, Locale.US));
                show("H" + pattern + "'x'", () -> DateTimeFormatter.ofPattern("H" + pattern + "'x'", Locale.US));
            }
        }
        for (String pattern : new String[] {"MMM", "MMMM", "MMMMM", "M"}) {
            for (int hole : new int[] {0, 11}) {
                show(pattern + " " + hole, () -> {
                    DateFormatSymbols symbols = new DateFormatSymbols(Locale.US);
                    String[] months = symbols.getMonths();
                    String[] shorts = symbols.getShortMonths();
                    months[hole] = null;
                    shorts[hole] = null;
                    symbols.setMonths(months);
                    symbols.setShortMonths(shorts);
                    SimpleDateFormat format = new SimpleDateFormat(pattern + " d", symbols);
                    return format.format(new GregorianCalendar(2024, hole, 7).getTime());
                });
            }
        }
    }
}
