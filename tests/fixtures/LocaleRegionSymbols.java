import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.Locale;

public class LocaleRegionSymbols {
    public static void main(String[] args) {
        for (String tag : new String[] {"und", "en", "en-x-a", "en-US-u-ca-gregory", "en-US-u-rg-auzzzz",
                "en-u-rg-auzzzz", "en-Latn-US-u-rg-auzzzz", "en-Cyrl-US-u-rg-auzzzz", "und-u-rg-auzzzz",
                "en-US-u-rg-gbzzzz", "en-US-u-rg-au", "en-US-u-rg-001zzzz"}) {
            Locale locale = Locale.forLanguageTag(tag);
            DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(locale);
            DecimalFormat format = new DecimalFormat("0.0E0", symbols);
            String shown = format.format(12345);
            System.out.println(tag + " " + symbols.getExponentSeparator() + " " + shown + " "
                    + format.parse(shown, new java.text.ParsePosition(0)) + " "
                    + (tag.startsWith("und-") ? "-" : NumberFormat.getInstance(locale).format(Double.NaN)));
        }
    }
}
