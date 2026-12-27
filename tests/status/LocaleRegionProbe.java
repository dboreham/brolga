// Prints the rows of locale-region-probe.tsv for the regions given as arguments:
//   javac -d OUT LocaleRegionProbe.java && java -cp OUT LocaleRegionProbe AC AD ...
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.Arrays;
import java.util.Currency;
import java.util.Locale;

public class LocaleRegionProbe {
    public static void main(String[] regions) {
        for (String region : regions) {
            String key = "-u-rg-" + region.toLowerCase(Locale.ROOT) + "zzzz";
            Locale locale = Locale.forLanguageTag("en-US" + key);
            DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(locale);
            String[] all = every(symbols);
            if (!Arrays.equals(all, every(DecimalFormatSymbols.getInstance(Locale.forLanguageTag("en" + key))))) {
                throw new AssertionError("en and en-US differ for " + region);
            }
            var row = new StringBuilder(region);
            for (String column : new String[] {
                    NumberFormat.getNumberInstance(locale).format(1234.5),
                    String.valueOf(symbols.getGroupingSeparator()),
                    String.valueOf(symbols.getDecimalSeparator()),
                    NumberFormat.getPercentInstance(locale).format(0.25),
                    Currency.getInstance("USD").getSymbol(locale),
                    symbols.getCurrency().getCurrencyCode(),
                    symbols.getCurrencySymbol()}) {
                row.append('|').append(column);
            }
            for (String column : all) {
                row.append('|');
                for (char c : column.toCharArray()) {
                    row.append(c > ' ' && c < 127 ? String.valueOf(c) : String.format("\\u%04X", (int) c));
                }
            }
            System.out.println(row);
        }
    }

    /** Every symbol that does not depend on the currency, in the order text_tables.py names them. */
    private static String[] every(DecimalFormatSymbols s) {
        return new String[] {"" + s.getZeroDigit(), "" + s.getGroupingSeparator(), "" + s.getDecimalSeparator(),
                "" + s.getPerMill(), "" + s.getPercent(), "" + s.getDigit(), "" + s.getPatternSeparator(), s.getNaN(),
                s.getInfinity(), "" + s.getMinusSign(), "" + s.getMonetaryDecimalSeparator(), s.getExponentSeparator(),
                "" + s.getMonetaryGroupingSeparator()};
    }
}
