import java.util.Arrays;
import java.util.Locale;

public class LocaleCtorCase491 {
    private static void show(String label, Locale locale) {
        System.out.println(label + " -> " + locale.getLanguage() + "|" + locale.getScript() + "|"
                + locale.getCountry() + "|" + locale.getVariant() + "|" + locale.toLanguageTag()
                + "|" + locale.hashCode());
    }

    @SuppressWarnings("deprecation")
    public static void main(String[] args) {
        for (String[] pair : new String[][] {{"K", "US"}, {"KK", "US"},
                {"en", "ı"}, {"en", "İ"}, {"en", "ſ"}, {"en", "K"}}) {
            Locale locale = Locale.of(pair[0], pair[1]);
            System.out.println(Arrays.toString(pair) + " -> " + locale.getLanguage() + "|"
                    + locale.getCountry() + "|" + locale.toLanguageTag() + "|"
                    + locale.hashCode());
        }
        for (String language : new String[] {"K", "KK", "İ", "İI", "ſ", "IW", "eN"}) {
            show("ctor1:" + language, new Locale(language));
            show("of1:" + language, Locale.of(language));
        }
        for (String region : new String[] {"ı", "İ", "ſ", "K", "uS", "0K"}) {
            show("ctor2:" + region, new Locale("en", region));
            show("of2:" + region, Locale.of("en", region));
        }
        for (String variant : new String[] {"K", "KK", "İ", "ı", "ſ", "JP", "POSIX", "ı_K"}) {
            show("ctor3:" + variant, new Locale("en", "US", variant));
            show("of3:" + variant, Locale.of("en", "US", variant));
        }
        for (String[] parts : new String[][] {{"K", "ı", "İ"}, {"KK", "ſ", "K"},
                {"IW", "uS", "JP"}}) {
            String label = Arrays.toString(parts);
            show("ctor3:" + label, new Locale(parts[0], parts[1], parts[2]));
            show("of3:" + label, Locale.of(parts[0], parts[1], parts[2]));
        }
        everyCharacter();
    }

    /** Every ASCII character and four others that have a case partner, in the language and country. */
    @SuppressWarnings("deprecation")
    private static void everyCharacter() {
        StringBuilder all = new StringBuilder("\u212a\u0130\u0131\u017f");
        for (char c = 0; c < 128; c++) all.append(c);
        // Each character alone, then behind and ahead of letters that do or do not change.
        for (int i = 0; i < all.length(); i++) {
            String c = String.valueOf(all.charAt(i));
            for (String text : new String[] {c, "aB" + c, c + "Ab", "en" + c, "DE" + c}) {
                String label = (int) all.charAt(i) + ":" + text.indexOf(c) + ":" + text.length();
                every(label + " language", text, "de");
                every(label + " country", "en", text);
            }
        }
        every("empty", "", "");
        every("whole", all.toString(), all.toString());
    }

    @SuppressWarnings("deprecation")
    private static void every(String label, String language, String country) {
        Locale[] made = {new Locale(language), new Locale(language, country),
                new Locale(language, country, "Vx"), Locale.of(language),
                Locale.of(language, country), Locale.of(language, country, "Vx")};
        StringBuilder line = new StringBuilder(label);
        for (Locale locale : made) {
            line.append('|').append(escape(locale.getLanguage())).append(',')
                    .append(escape(locale.getCountry())).append(',').append(locale.hashCode());
        }
        // Locales made from the same parts in another ASCII case.
        Locale lower = Locale.of(asciiSwap(language, 'A', 'Z'), asciiSwap(country, 'A', 'Z'), "Vx");
        Locale upper = Locale.of(asciiSwap(language, 'a', 'z'), asciiSwap(country, 'a', 'z'), "Vx");
        Locale given = made[5];
        line.append('|').append(given.equals(lower)).append(given.equals(upper))
                .append(lower.equals(upper)).append(given.hashCode() == lower.hashCode())
                .append(given.hashCode() == upper.hashCode());
        System.out.println(line);
    }

    private static String asciiSwap(String text, char first, char last) {
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            if (chars[i] >= first && chars[i] <= last) chars[i] ^= 0x20;
        }
        return new String(chars);
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c > 32 && c < 127) out.append(c);
            else out.append('<').append((int) c).append('>');
        }
        return out.toString();
    }
}
