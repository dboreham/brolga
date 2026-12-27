package brolga.internal;

import java.util.Locale;

/**
 * The locales the environment selects, which locales the library has data for, and the exception
 * for the others. The environment is read when first asked for, so a program that never uses
 * the default locale does not pay for it.
 */
public final class LocaleSupport {
    /** What the environment says for the display or the format locale. */
    public static final class Setting {
        public final String language;
        public final String script;
        public final String country;
        public final String variant;

        /**
         * The {@code NAME=value} that chose the locale, or empty when none did. It is a variable of
         * the environment, or {@code AppleLanguages} for the language of the macOS settings.
         */
        public final String variable;

        Setting(String language, String script, String country, String variant, String variable) {
            this.language = language;
            this.script = script;
            this.country = country;
            this.variant = variant;
            this.variable = variable;
        }
    }

    private static Setting display;
    private static Setting format;

    /** The default locales made from the settings, which the exception message recognises. */
    private static Locale displayDefault;
    private static Locale formatDefault;

    private LocaleSupport() {
    }

    public static Setting display() {
        read();
        return display;
    }

    public static Setting format() {
        read();
        return format;
    }

    /** Records the objects that {@code Locale} starts with as its defaults. */
    public static void startedWith(Locale displayLocale, Locale formatLocale) {
        displayDefault = displayLocale;
        formatDefault = formatLocale;
    }

    /** Whether numbers and dates can be formatted in this locale: root, English or US English. */
    public static boolean hasFormattingData(Locale locale) {
        String language = locale.getLanguage();
        String country = locale.getCountry();
        return locale.getVariant().isEmpty()
                && (language.isEmpty() && country.isEmpty()
                        || language.equals("en") && (country.isEmpty() || country.equals("US")));
    }

    /** Refuses a Unicode setting where the named service has no data for its effect. */
    public static void requireNoUnicodeKey(Locale locale, String key, String service) {
        String value = locale.getUnicodeLocaleType(key);
        if (value != null && !(key.equals("nu") && value.equals("latn"))) {
            String name = locale.toString().isEmpty() ? "und-u-" + locale.getExtension('u')
                    : locale.toString();
            throw missing(service + " for locale " + name + " needs Unicode key " + key
                    + " data, which is not in this build yet", locale);
        }
    }

    /** A region override the JVM uses, or null for an ignored value. */
    public static String regionOverride(Locale locale) {
        String rg = locale.getUnicodeLocaleType("rg");
        if (rg == null || !rg.endsWith("zzzz") || rg.length() != 6 && rg.length() != 7) {
            return null;
        }
        if (rg.length() == 6 && !(rg.charAt(0) >= 'a' && rg.charAt(0) <= 'z'
                && rg.charAt(1) >= 'a' && rg.charAt(1) <= 'z')
                || rg.length() == 7 && !(rg.charAt(0) >= '0' && rg.charAt(0) <= '9'
                        && rg.charAt(1) >= '0' && rg.charAt(1) <= '9'
                        && rg.charAt(2) >= '0' && rg.charAt(2) <= '9')) {
            return null;
        }
        return rg.substring(0, rg.length() - 4);
    }

    public static boolean validCurrencyCode(String code) {
        return code != null && code.length() == 3
                && LocaleData.CURRENCY_CODES.contains(" " + code + " ");
    }

    /** A known currency override, or null when the key is ignored. */
    public static String currencyOverride(Locale locale) {
        String cu = locale.getUnicodeLocaleType("cu");
        if (cu == null || cu.length() != 3) {
            return null;
        }
        char a = cu.charAt(0);
        char b = cu.charAt(1);
        char c = cu.charAt(2);
        if (a < 'a' || a > 'z' || b < 'a' || b > 'z' || c < 'a' || c > 'z') {
            return null;
        }
        String code = new String(new char[] {(char) (a - 'a' + 'A'), (char) (b - 'a' + 'A'),
                (char) (c - 'a' + 'A')});
        return validCurrencyCode(code) ? code : null;
    }

    public static boolean hasNumberData(Locale locale) {
        return keys == null || keys.hasNumberData(locale);
    }

    public static void requireNumberData(Locale locale) {
        if (keys != null) {
            keys.requireNumberData(locale);
        }
    }

    public static UnsupportedOperationException missingCurrency(Locale locale, String service) {
        String extension = locale.getExtension('u');
        String name = locale.toString().isEmpty()
                ? extension == null ? "und" : "und-u-" + extension : locale.toString();
        return keys == null
                ? missing(service + " for locale " + name
                        + " needs currency data, which is not in this build yet", locale)
                : keys.missingCurrency(locale, service);
    }

    /** The exponent symbol a region override selects, or null for the locale's own. */
    public static String regionExponent(Locale locale) {
        return keys == null ? null : keys.regionExponent(locale);
    }

    private interface Keys {
        String selectedCurrency(Locale locale);
        String selectedSymbol(Locale locale);
        String usdSymbol(Locale locale);
        boolean hasNumberData(Locale locale);
        String regionExponent(Locale locale);
        void requireNumberData(Locale locale);
        UnsupportedOperationException missingCurrency(Locale locale, String service);
    }

    private static Keys keys;

    /** The locale constructor for extension-bearing tags installs the optional key handler. */
    public static void enableOverrides() {
        if (keys == null) {
            keys = new Overrides();
        }
    }

    /** Called only for a US-country symbols object. */
    public static String selectedCurrency(Locale locale) {
        return keys == null ? "USD" : keys.selectedCurrency(locale);
    }

    public static String selectedSymbol(Locale locale) {
        return keys == null ? null : keys.selectedSymbol(locale);
    }

    public static String usdSymbol(Locale locale) {
        return keys == null ? null : keys.usdSymbol(locale);
    }

    private static final class Overrides implements Keys {
        public String selectedCurrency(Locale locale) {
            String cu = currencyOverride(locale);
            if (cu != null) {
                return cu;
            }
            String region = regionOverride(locale);
            if (region == null || region.length() == 3
                    || LocaleData.USD_CURRENCY_REGIONS.contains(" " + region + " ")) {
                return "USD";
            }
            return region.equals("zz") ? "XXX" : null;
        }

        public String selectedSymbol(Locale locale) {
            String region = regionOverride(locale);
            String cu = currencyOverride(locale);
            return region != null && !hasUnmatchedDateScript(locale)
                    && LocaleData.SELECTED_DOLLAR_REGIONS.contains(" " + region + " ")
                    && (cu == null || LocaleData.SELECTED_DOLLAR_CURRENCIES.contains(" " + region + cu + " "))
                    ? "$" : null;
        }

        public String usdSymbol(Locale locale) {
            if (!locale.getLanguage().equals("en") || hasUnmatchedDateScript(locale)) {
                return null;
            }
            String region = regionOverride(locale);
            if (region == null) {
                return null;
            }
            if (region.length() != 2 && !region.equals("001") && !region.equals("419")) {
                throw missingCurrency(locale, "currency symbols");
            }
            if (LocaleData.USD_ROOT_SYMBOL_REGIONS.contains(" " + region + " ")) {
                return LocaleData.USD_ROOT_SYMBOL;
            }
            return LocaleData.USD_CODE_SYMBOL_REGIONS.contains(" " + region + " ")
                    ? "USD" : LocaleData.USD_SYMBOL;
        }

        public boolean hasNumberData(Locale locale) {
            String region = regionOverride(locale);
            return hasUnmatchedDateScript(locale) || region == null
                    || region.equals("001") || region.equals("419") || region.length() == 2
                    && !LocaleData.NUMBER_OTHER_REGIONS.contains(" " + region + " ");
        }

        // Only an English locale in Latin script takes it (fixture LocaleRegionSymbols).
        public String regionExponent(Locale locale) {
            String region = regionOverride(locale);
            return region != null && locale.getLanguage().equals("en") && !hasUnmatchedDateScript(locale)
                    && LocaleData.SMALL_EXPONENT_REGIONS.contains(" " + region + " ") ? "e" : null;
        }

        public void requireNumberData(Locale locale) {
            if (!hasNumberData(locale)) {
                throw missing("number formatting data for locale " + locale
                        + " needs Unicode key rg data, which is not in this build yet", locale);
            }
        }

        public UnsupportedOperationException missingCurrency(Locale locale, String service) {
            String cu = currencyOverride(locale);
            String key = cu != null && !cu.equals("USD") && !cu.equals("XXX") ? "cu"
                    : regionOverride(locale) != null ? "rg" : cu != null ? "cu" : null;
            String extension = locale.getExtension('u');
            String name = locale.toString().isEmpty()
                    ? extension == null ? "und" : "und-u-" + extension : locale.toString();
            return missing(service + " for locale " + name
                    + (key == null ? " needs currency data, which is not in this build yet"
                            : " needs Unicode key " + key + " data, which is not in this build yet"), locale);
        }
    }

    public static void requireCurrencyFactoryData(Locale locale) {
        String cu = locale.getUnicodeLocaleType("cu");
        String rg = locale.getUnicodeLocaleType("rg");
        if (cu == null && rg == null) {
            return;
        }
        if (locale.getCountry().equals("US") && (cu == null || cu.equals("usd"))
                && (rg == null || rg.equals("uszzzz"))) {
            return;
        }
        throw missingCurrency(locale, "currency formatting");
    }

    public static boolean hasScannerSeparators(Locale locale) {
        String numbering = locale.getUnicodeLocaleType("nu");
        return hasFormattingData(locale) && hasNumberData(locale)
                && (numbering == null || numbering.equals("latn")
                || numbering.equals("thai"));
    }

    /** A date or time table item. The English row is in Latn; the root row has no script. */
    public enum DateTimeItem {
        MONTH_FULL, MONTH_SHORT, MONTH_NARROW, DAY_FULL, DAY_SHORT, DAY_NARROW,
        ERA_SHORT, ERA_FULL, ERA_NARROW, QUARTER_FULL, QUARTER_SHORT, QUARTER_SHORT_STANDALONE,
        QUARTER_NARROW,
        AM_PM, AM_PM_NARROW, DAY_PERIOD, DAY_PERIOD_NARROW,
        LEGACY_MONTH_FULL, LEGACY_DAY_FULL, LEGACY_ERA_PARSE,
        SYMBOLS_MONTH_FULL, SYMBOLS_DAY_FULL, SYMBOLS_ERA_SHORT, MINGUO_ERA,
        THAI_SHORT_ERA, JAPANESE_ERA, JAPANESE_ERA_NARROW, NON_ISO_ERA
    }

    /** Whether an item from our row also gives the JVM's answer for an explicit other script. */
    public static boolean hasDateTimeItem(Locale locale, DateTimeItem item) {
        if (!hasUnmatchedDateScript(locale)) {
            return true;
        }
        // Which items OpenJDK 25 gives the same for every such script as without one.
        boolean english = locale.getLanguage().equals("en");
        return switch (item) {
            case DAY_SHORT, DAY_NARROW, QUARTER_SHORT, QUARTER_NARROW, JAPANESE_ERA_NARROW,
                    NON_ISO_ERA -> true;
            case MONTH_SHORT, AM_PM -> !(english && locale.getCountry().equals("GB"));
            case MONTH_NARROW, ERA_FULL, ERA_NARROW, QUARTER_FULL, QUARTER_SHORT_STANDALONE,
                    DAY_PERIOD, LEGACY_DAY_FULL, SYMBOLS_MONTH_FULL, SYMBOLS_DAY_FULL,
                    SYMBOLS_ERA_SHORT, MINGUO_ERA -> !english;
            case THAI_SHORT_ERA, JAPANESE_ERA -> english;
            case MONTH_FULL, DAY_FULL, ERA_SHORT, AM_PM_NARROW, DAY_PERIOD_NARROW,
                    LEGACY_MONTH_FULL, LEGACY_ERA_PARSE -> false;
        };
    }

    /** A few values agree even though their surrounding table item does not. */
    public static boolean hasDateTimeValue(Locale locale, DateTimeItem item, long value) {
        if (hasDateTimeItem(locale, item)) {
            return true;
        }
        if ((item == DateTimeItem.MONTH_FULL || item == DateTimeItem.LEGACY_MONTH_FULL) && value == 5
                && (locale.getLanguage().isEmpty() || locale.getLanguage().equals("en"))) {
            return true;
        }
        if (item == DateTimeItem.THAI_SHORT_ERA && value == 0
                && locale.getLanguage().isEmpty() && !locale.getScript().isEmpty()) {
            return true;
        }
        if (item == DateTimeItem.JAPANESE_ERA && locale.getLanguage().isEmpty()
                && !locale.getScript().isEmpty() && value != 0 && value != 1) {
            return true;
        }
        if (item == DateTimeItem.LEGACY_ERA_PARSE && locale.getLanguage().isEmpty()
                && !locale.getScript().isEmpty() && (value == 0 || value == 1)) {
            return true;
        }
        return item == DateTimeItem.MONTH_SHORT && !locale.getScript().isEmpty()
                && locale.getLanguage().equals("en") && locale.getCountry().equals("GB") && value != 9;
    }

    public static void requireDateTimeValue(Locale locale, DateTimeItem item, long value) {
        if (!hasDateTimeValue(locale, item, value)) {
            throw missing("Date-time text for locale " + locale
                    + " needs locale data, which is not in this build yet", locale);
        }
    }

    /** Whether a root or English date row is unavailable for this script. */
    public static boolean hasUnmatchedDateScript(Locale locale) {
        String script = locale.getScript();
        return !script.isEmpty() && (locale.getLanguage().isEmpty()
                || locale.getLanguage().equals("en") && !script.equals("Latn"));
    }

    /** A pattern selected from a row is usable when it is also the root row's pattern. */
    public static boolean hasDateTimePattern(Locale locale, String selected, String root) {
        String script = locale.getScript();
        return script.isEmpty() || locale.getLanguage().equals("en") && script.equals("Latn")
                || selected.equals(root);
    }

    public static void requireDateTimeItem(Locale locale, DateTimeItem item) {
        if (!hasDateTimeItem(locale, item)) {
            throw missing("Date-time text for locale " + locale
                    + " needs locale data, which is not in this build yet", locale);
        }
    }

    /** AM and PM remain shared even when the English flexible day periods do not. */
    public static boolean hasDayPeriodText(Locale locale, boolean narrow, boolean amPm) {
        if (hasDateTimeItem(locale, narrow ? DateTimeItem.DAY_PERIOD_NARROW : DateTimeItem.DAY_PERIOD)) {
            return true;
        }
        return !narrow && amPm && locale.getLanguage().equals("en")
                && !locale.getCountry().equals("GB");
    }

    /** Whether names shown in this locale are the English ones the library has. */
    public static boolean showsEnglishNames(Locale locale) {
        String language = locale.getLanguage();
        return language.isEmpty() || language.equals("en");
    }

    /**
     * The exception for data the library lacks. When {@code locale} is a default that came from
     * the environment or the system's settings, the program did not choose it, so the message says
     * where it came from and how to get past it.
     */
    public static UnsupportedOperationException missing(String message, Locale locale) {
        String setting = settingOf(locale);
        if (setting.isEmpty()) {
            return new UnsupportedOperationException(message);
        }
        return new UnsupportedOperationException(message + ". The locale " + locale + " comes from the "
                + (isSystemLanguage(setting) ? "system settings" : "environment") + " (" + setting
                + "). Run the program with " + variableToSet(locale)
                + ", or call Locale.setDefault(Locale.US) in it.");
    }

    /**
     * The {@code NAME=value} that gives the program an English default in place of {@code locale},
     * or empty when the program chose that locale itself.
     */
    public static String variableToSet(Locale locale) {
        String setting = settingOf(locale);
        if (setting.isEmpty()) {
            return "";
        }
        // Without the last option, the script of a language such as zh-Hans would stay.
        return isSystemLanguage(setting)
                ? "JAVA_TOOL_OPTIONS=\"-Duser.language=en -Duser.country=US -Duser.script=\"" : "LC_ALL=C.UTF-8";
    }

    /** Whether a setting is the language of macOS, which the locale variables do not change. */
    private static boolean isSystemLanguage(String setting) {
        return setting.startsWith("AppleLanguages=");
    }

    /** The {@code NAME=value} that chose {@code locale} as a default, or empty. */
    private static String settingOf(Locale locale) {
        if (locale == formatDefault) {
            return format.variable;
        } else if (locale == displayDefault) {
            return display.variable;
        }
        return "";
    }

    private static void read() {
        if (display != null) {
            return;
        }
        // A call with no room returns the length to ask for.
        byte[] block = new byte[defaultLocales(new byte[0])];
        defaultLocales(block);
        // Five fields for the display locale, then five for the format locale.
        String[] fields = new String[10];
        int start = 0;
        for (int i = 0; i < fields.length; i++) {
            int end = start;
            while (block[end] != 0) {
                end++;
            }
            fields[i] = ascii(block, start, end);
            start = end + 1;
        }
        format = setting(fields, 5);
        display = setting(fields, 0);
    }

    private static Setting setting(String[] fields, int at) {
        return new Setting(fields[at], fields[at + 1], fields[at + 2], fields[at + 3], fields[at + 4]);
    }

    /**
     * The bytes {@code from} up to {@code to} as characters. Locale names are ASCII, and reading
     * them this way keeps the charset decoders out of a program that only asks for the locale.
     */
    private static String ascii(byte[] buf, int from, int to) {
        char[] chars = new char[to - from];
        for (int i = from; i < to; i++) {
            chars[i - from] = (char) (buf[i] & 0xFF);
        }
        return new String(chars);
    }

    /** Tells the runtime which language the default locale has, for the no-argument case mappings. */
    public static native void caseLanguage(String language);

    /** Copies the default locales into {@code buf}; returns the block's full length. */
    private static native int defaultLocales(byte[] buf);
}
