import java.text.DateFormat;
import java.util.*;

/**
 * Calendar.getAvailableLocales(): what it holds, how it relates to Locale's and DateFormat's
 * arrays, and whether each call gives a new one.
 */
public class CalendarAvailableLocales {
    public static void main(String[] args) {
        Locale[] first = Calendar.getAvailableLocales();
        Locale[] second = Calendar.getAvailableLocales();
        List<Locale> all = Arrays.asList(first);
        System.out.println("length " + first.length + ", ROOT " + all.contains(Locale.ROOT) + ", US "
                + all.contains(Locale.US) + ", ENGLISH " + all.contains(Locale.ENGLISH));
        System.out.println("new array each call " + (first != second) + ", equal " + Arrays.equals(first, second));
        System.out.println("distinct " + (new HashSet<>(all).size() == first.length));
        System.out.println("same as Locale's " + Arrays.equals(first, Locale.getAvailableLocales()));
        System.out.println("same as DateFormat's " + Arrays.equals(first, DateFormat.getAvailableLocales()));
        System.out.println("same set as Locale's " + new HashSet<>(all).equals(Set.of(Locale.getAvailableLocales())));
        Locale kept = first[0];
        first[0] = Locale.of("zz", "ZZ");
        System.out.println("write is not seen " + Calendar.getAvailableLocales()[0].equals(kept));
        Locale.setDefault(Locale.of("th", "TH"));
        System.out.println("same under another default " + Arrays.equals(second, Calendar.getAvailableLocales()));
        System.out.println("first three " + Arrays.toString(Arrays.copyOf(second, 3)));
    }
}
