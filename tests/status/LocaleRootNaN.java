import java.text.NumberFormat;
import java.util.Locale;

public class LocaleRootNaN {
    public static void main(String[] args) {
        String shown = NumberFormat.getInstance(Locale.forLanguageTag("und-x-a")).format(Double.NaN);
        System.out.println((int) shown.charAt(0));
    }
}
