import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;
import java.util.Scanner;
import java.util.function.Supplier;

/**
 * What a program sees when it uses data the library lacks for the default locale, and what it
 * sees for a locale it chose itself. The JVM has the data, so only the built program runs this.
 */
public class DefaultLocaleMessage {
    static void show(String label, Supplier<Object> call) {
        try {
            System.out.println(label + " | " + call.get());
        } catch (UnsupportedOperationException e) {
            System.out.println(label + " | " + e.getMessage());
        } catch (RuntimeException e) {
            System.out.println(label + " | " + e.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) {
        show("format", () -> String.format("%d", 3));
        show("scanner", () -> new Scanner("1,5").nextDouble());
        show("explicit", () -> NumberFormat.getInstance(Locale.GERMANY));
        // A localized offset needs data for the formatter's locale. A parse reports that, not a
        // parse error, and a locale the program passed is not blamed on the environment even
        // when it equals the environment's.
        show("offset, default locale", () -> ZoneOffset.from(DateTimeFormatter.ofPattern("O").parse("GMT")));
        Locale environment = Locale.getDefault(Locale.Category.FORMAT);
        show("offset, an equal locale the program passed", () -> ZoneOffset.from(
                DateTimeFormatter.ofPattern("O").withLocale(new Locale(environment.getLanguage(), environment.getCountry()))
                        .parse("GMT")));
        show("offset, another locale", () -> ZoneOffset.from(
                DateTimeFormatter.ofPattern("O").withLocale(Locale.FRANCE).parse("GMT")));
        show("month", () -> new SimpleDateFormat("MMMM").format(new Date(0)).isEmpty());
        Locale.setDefault(Locale.GERMANY);
        show("set by the program", () -> String.format("%d", 3));
        Locale.setDefault(Locale.US);
        show("US", () -> String.format("%d", 3));
    }
}
