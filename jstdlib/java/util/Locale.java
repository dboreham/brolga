package java.util;

import brolga.internal.LocaleData;
import brolga.internal.LocaleSupport;

/**
 * A language, script, country, variant and extensions. Locale data exists only for the root locale, English
 * and US English, so formatting with any other locale throws UnsupportedOperationException. The
 * default locale is the one the environment selects, as on the JVM.
 */
public final class Locale implements Cloneable, java.io.Serializable {
    public enum Category {
        DISPLAY,
        FORMAT
    }

    public static final Locale ENGLISH = new Locale("en", "", true);
    public static final Locale FRENCH = new Locale("fr", "", true);
    public static final Locale GERMAN = new Locale("de", "", true);
    public static final Locale ITALIAN = new Locale("it", "", true);
    public static final Locale JAPANESE = new Locale("ja", "", true);
    public static final Locale KOREAN = new Locale("ko", "", true);
    public static final Locale CHINESE = new Locale("zh", "", true);
    public static final Locale SIMPLIFIED_CHINESE = new Locale("zh", "CN", true);
    public static final Locale TRADITIONAL_CHINESE = new Locale("zh", "TW", true);
    public static final Locale FRANCE = new Locale("fr", "FR", true);
    public static final Locale GERMANY = new Locale("de", "DE", true);
    public static final Locale ITALY = new Locale("it", "IT", true);
    public static final Locale JAPAN = new Locale("ja", "JP", true);
    public static final Locale KOREA = new Locale("ko", "KR", true);
    public static final Locale UK = new Locale("en", "GB", true);
    public static final Locale US = new Locale("en", "US", true);
    public static final Locale CANADA = new Locale("en", "CA", true);
    public static final Locale CANADA_FRENCH = new Locale("fr", "CA", true);
    public static final Locale ROOT = new Locale("", "", true);
    public static final Locale CHINA = SIMPLIFIED_CHINESE;
    public static final Locale PRC = SIMPLIFIED_CHINESE;
    public static final Locale TAIWAN = TRADITIONAL_CHINESE;
    public static final char PRIVATE_USE_EXTENSION = 'x';
    public static final char UNICODE_LOCALE_EXTENSION = 'u';

    /** The plain setter's latest argument, which {@link Defaults} starts with if it runs later. */
    private static Locale chosen;

    /**
     * The default locales, read from the environment when first used. The read is a class
     * initializer, which callers reach by a call and never inline. A default the program chose
     * first replaces the read, so the plain setter never needs it to succeed.
     */
    private static final class Defaults {
        static Locale plain;
        static Locale display;
        static Locale format;

        static {
            if (chosen == null) {
                display = from(LocaleSupport.display());
                format = from(LocaleSupport.format());
                plain = display;
                LocaleSupport.startedWith(display, format);
            } else {
                plain = chosen;
                display = chosen;
                format = chosen;
            }
        }
    }

    private final String language;
    private final String script;
    private final String country;
    private final String variant;
    /** Canonical extension subtags, with private use after the other keys. */
    private final String extensions;

    @Deprecated(since = "19")
    public Locale(String language, String country, String variant) {
        this.language = current(asciiLower(language));
        this.script = "";
        this.country = asciiUpper(country);
        this.variant = Objects.requireNonNull(variant);
        this.extensions = legacyExtensions(this.language, this.country, this.variant);
    }

    /** A locale with a script, whose case is already canonical. */
    Locale(String language, String script, String country, String variant) {
        this.language = current(asciiLower(language));
        this.script = script;
        this.country = asciiUpper(country);
        this.variant = Objects.requireNonNull(variant);
        this.extensions = legacyExtensions(this.language, this.country, this.variant);
    }

    private Locale(String language, String script, String country, String variant, String extensions) {
        this.language = language;
        this.script = script;
        this.country = country;
        this.variant = variant;
        this.extensions = extensions;
        LocaleSupport.enableOverrides();
    }

    private static String legacyExtensions(String language, String country, String variant) {
        if (variant.equals("JP") && language.equals("ja") && country.equals("JP")) {
            return "u-ca-japanese";
        }
        if (variant.equals("TH") && language.equals("th") && country.equals("TH")) {
            return "u-nu-thai";
        }
        return "";
    }

    /** The class documentation's replacements for three withdrawn ISO 639 codes. */
    private static String current(String language) {
        return switch (language) {
            case "iw" -> "he";
            case "in" -> "id";
            case "ji" -> "yi";
            default -> language;
        };
    }

    private static String asciiLower(String value) {
        int first = 0;
        while (first < value.length() && (value.charAt(first) < 'A' || value.charAt(first) > 'Z')) {
            first++;
        }
        if (first == value.length()) return value;
        char[] chars = value.toCharArray();
        for (int i = first; i < chars.length; i++) {
            if (chars[i] >= 'A' && chars[i] <= 'Z') {
                chars[i] = (char) (chars[i] + ('a' - 'A'));
            }
        }
        return new String(chars);
    }

    private static String asciiUpper(String value) {
        int first = 0;
        while (first < value.length() && (value.charAt(first) < 'a' || value.charAt(first) > 'z')) {
            first++;
        }
        if (first == value.length()) return value;
        char[] chars = value.toCharArray();
        for (int i = first; i < chars.length; i++) {
            if (chars[i] >= 'a' && chars[i] <= 'z') {
                chars[i] = (char) (chars[i] - ('a' - 'A'));
            }
        }
        return new String(chars);
    }

    /**
     * Builds one of the constants above, whose parts are already in canonical case. The
     * constructor only stores, so Locale's initializer runs before main and code that uses the
     * constants needs no class initialization check.
     */
    private Locale(String language, String country, boolean canonical) {
        this.language = language;
        this.script = "";
        this.country = country;
        this.variant = "";
        this.extensions = "";
    }

    @Deprecated(since = "19")
    public Locale(String language, String country) {
        this(language, country, "");
    }

    @Deprecated(since = "19")
    public Locale(String language) {
        this(language, "", "");
    }

    public static Locale of(String language, String country, String variant) {
        return new Locale(language, country, variant);
    }

    public static Locale of(String language, String country) {
        return new Locale(language, country, "");
    }

    public static Locale of(String language) {
        return new Locale(language, "", "");
    }

    public static Locale getDefault() {
        return Defaults.plain;
    }

    public static Locale getDefault(Category category) {
        return switch (category) {
            case DISPLAY -> Defaults.display;
            case FORMAT -> Defaults.format;
        };
    }

    /** US for US English, and otherwise a new object, which no constant shares. */
    private static Locale from(LocaleSupport.Setting setting) {
        Locale locale = new Locale(setting.language, setting.script, setting.country, setting.variant);
        return locale.equals(US) ? US : locale;
    }

    public static synchronized void setDefault(Locale newLocale) {
        Objects.requireNonNull(newLocale, "Can't set default locale to NULL");
        String language = newLocale.getLanguage();
        chosen = newLocale;
        // This store throws if an earlier read of the environment failed.
        Defaults.plain = newLocale;
        Defaults.display = newLocale;
        Defaults.format = newLocale;
        // The case mappings change last, so a call that throws leaves them alone.
        LocaleSupport.caseLanguage(language);
    }

    public static synchronized void setDefault(Category category, Locale newLocale) {
        Objects.requireNonNull(category, "Category cannot be NULL");
        Objects.requireNonNull(newLocale, "Can't set default locale to NULL");
        switch (category) {
            case DISPLAY -> Defaults.display = newLocale;
            case FORMAT -> Defaults.format = newLocale;
        }
    }

    public static final class Builder {
        private String language = "";
        private String script = "";
        private String region = "";
        private String variant = "";
        private String privateVariant = "";
        private final java.util.TreeMap<Character, String> extensions = new java.util.TreeMap<>();

        public Builder() {}

        public Builder setLocale(Locale locale) {
            if (locale == null) {
                throw new NullPointerException("Cannot read field \"baseLocale\" because \"locale\" is null");
            }
            Builder next = new Builder();
            boolean nynorsk = locale.language.equals("no") && locale.country.equals("NO")
                    && locale.variant.equals("NY");
            boolean legacyVariant = nynorsk || locale.language.equals("ja")
                    && locale.country.equals("JP") && locale.variant.equals("JP")
                    || locale.language.equals("th") && locale.country.equals("TH")
                    && locale.variant.equals("TH");
            next.setLanguage(nynorsk ? "nn" : locale.language);
            next.setScript(locale.script);
            next.setRegion(locale.country);
            if (!legacyVariant) next.setVariant(locale.variant);
            for (char key : locale.getExtensionKeys()) {
                next.extensions.put(key, locale.getExtension(key));
            }
            language = next.language;
            script = next.script;
            region = next.region;
            variant = next.variant;
            privateVariant = next.privateVariant;
            extensions.clear();
            extensions.putAll(next.extensions);
            return this;
        }

        public Builder setLanguageTag(String tag) {
            if (tag == null) {
                throw new NullPointerException("Cannot invoke \"String.length()\" because \"s\" is null");
            }
            if (tag.isEmpty()) {
                throw new IllformedLocaleException("Empty subtag", 0);
            }
            tag = grandfatheredTag(tag);
            String[] parts = tag.split("-", -1);
            int at = 0;
            int i = 0;
            if (parts[0].equalsIgnoreCase("x")) {
                i = 1;
                at = 2;
                int start = i;
                while (i < parts.length && isPrivateSubtag(parts[i])) {
                    at += parts[i++].length() + 1;
                }
                if (i == start) {
                    throw new IllformedLocaleException("Incomplete privateuse", 0);
                }
                if (i < parts.length) {
                    throw new IllformedLocaleException(parts[i].isEmpty() ? "Empty subtag"
                            : "Invalid subtag: " + parts[i], at);
                }
                return setLanguageTagResult(parseLanguageTag(tag, false), tag);
            } else if (parts[0].isEmpty()) {
                throw new IllformedLocaleException("Empty subtag", 0);
            } else if (!isLanguageSubtag(parts[0])) {
                throw new IllformedLocaleException("Invalid subtag: " + parts[0], 0);
            } else {
                i = 1;
                at = parts[0].length() + 1;
                for (int n = 0; n < 3 && i < parts.length && parts[i].length() == 3
                        && isLetters(parts[i]); n++) {
                    at += parts[i++].length() + 1;
                }
                if (i < parts.length && parts[i].length() == 4 && isLetters(parts[i])) {
                    at += parts[i++].length() + 1;
                }
                if (i < parts.length && isRegionSubtag(parts[i])) {
                    at += parts[i++].length() + 1;
                }
                while (i < parts.length && isVariantSubtag(parts[i])) {
                    at += parts[i++].length() + 1;
                }
            }
            while (i < parts.length) {
                if (parts[i].isEmpty()) {
                    throw new IllformedLocaleException("Empty subtag", at);
                }
                if (parts[i].length() != 1 || !isExtensionKey(parts[i].charAt(0))) {
                    throw new IllformedLocaleException("Invalid subtag: " + parts[i], at);
                }
                char originalKey = parts[i].charAt(0);
                char key = Character.toLowerCase(originalKey);
                int keyAt = at;
                at += parts[i++].length() + 1;
                int minimum = key == 'x' ? 1 : 2;
                int start = i;
                while (i < parts.length && parts[i].length() >= minimum && isPrivateSubtag(parts[i])) {
                    at += parts[i++].length() + 1;
                }
                if (i == start) {
                    throw new IllformedLocaleException(key == 'x' ? "Incomplete privateuse"
                            : "Incomplete extension '" + originalKey + "'", keyAt);
                }
                if (key == 'x') {
                    break;
                }
            }
            if (i < parts.length) {
                throw new IllformedLocaleException(parts[i].isEmpty() ? "Empty subtag"
                        : "Invalid subtag: " + parts[i], at);
            }
            return setLanguageTagResult(parseLanguageTag(tag, false), tag);
        }

        private Builder setLanguageTagResult(Locale locale, String tag) {
            language = locale.language;
            script = locale.script;
            region = locale.country;
            privateVariant = privateVariantOf(tag);
            variant = privateVariant.isEmpty() ? locale.variant
                    : locale.variant.substring(0, locale.variant.length() - privateVariant.length()
                            - (locale.variant.length() == privateVariant.length() ? 0 : 1));
            extensions.clear();
            for (char key : locale.getExtensionKeys()) {
                extensions.put(key, locale.getExtension(key));
            }
            return this;
        }

        private static String privateVariantOf(String tag) {
            String[] parts = tag.split("-", -1);
            for (int i = 0; i < parts.length; i++) {
                if (!parts[i].equalsIgnoreCase("x")) continue;
                for (int j = i + 1; j + 1 < parts.length; j++) {
                    if (parts[j].equalsIgnoreCase("lvariant")) {
                        return String.join("_", java.util.Arrays.copyOfRange(parts, j + 1, parts.length));
                    }
                }
                break;
            }
            return "";
        }

        public Builder setLanguage(String value) {
            if (value == null || value.isEmpty()) {
                language = "";
            } else if (!isLanguageSubtag(value)) {
                throw new IllformedLocaleException("Ill-formed language: " + value, 0);
            } else {
                language = current(value.toLowerCase(ROOT));
            }
            return this;
        }

        public Builder setScript(String value) {
            if (value == null || value.isEmpty()) {
                script = "";
            } else if (value.length() != 4 || !isLetters(value)) {
                throw new IllformedLocaleException("Ill-formed script: " + value, 0);
            } else {
                String lower = value.toLowerCase(ROOT);
                script = Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
            }
            return this;
        }

        public Builder setRegion(String value) {
            if (value == null || value.isEmpty()) {
                region = "";
            } else if (!isRegionSubtag(value)) {
                throw new IllformedLocaleException("Ill-formed region: " + value, 0);
            } else {
                region = value.toUpperCase(ROOT);
            }
            return this;
        }

        public Builder setVariant(String value) {
            if (value == null || value.isEmpty()) {
                variant = "";
                return this;
            }
            String[] parts = value.split("[_-]", -1);
            int at = 0;
            for (String part : parts) {
                if (!isVariantSubtag(part)) {
                    throw new IllformedLocaleException("Ill-formed variant: " + value, at);
                }
                at += part.length() + 1;
            }
            variant = String.join("_", parts);
            return this;
        }

        public Builder setExtension(char key, String value) {
            if (!isExtensionKey(key)) {
                throw new IllformedLocaleException("Ill-formed extension key: " + key, 0);
            }
            key = Character.toLowerCase(key);
            if (value == null || value.isEmpty()) {
                extensions.remove(key);
                if (key == 'x') privateVariant = "";
                return this;
            }
            String[] parts = value.split("[-_]", -1);
            int at = 0;
            int minimum = key == 'x' ? 1 : 2;
            for (String part : parts) {
                if (part.length() < minimum || !isPrivateSubtag(part)) {
                    throw new IllformedLocaleException("Ill-formed extension value: " + part, at);
                }
                at += part.length() + 1;
            }
            String canonical = String.join("-", parts).toLowerCase(ROOT);
            if (key == 'x') {
                privateVariant = "";
                for (int i = 0; i + 1 < parts.length; i++) {
                    if (parts[i].equalsIgnoreCase("lvariant")) {
                        privateVariant = String.join("_", java.util.Arrays.copyOfRange(parts, i + 1, parts.length));
                        canonical = String.join("-", java.util.Arrays.copyOf(parts, i)).toLowerCase(ROOT);
                        break;
                    }
                }
            }
            if (canonical.isEmpty()) extensions.remove(key);
            else extensions.put(key, key == 'u' ? canonicalUnicode(canonical).toString() : canonical);
            return this;
        }

        public Builder setUnicodeLocaleKeyword(String key, String type) {
            if (key == null) {
                throw new NullPointerException("Cannot invoke \"String.length()\" because \"s\" is null");
            }
            if (key.length() != 2 || !isPrivateSubtag(key)) {
                throw new IllformedLocaleException("Ill-formed Unicode locale keyword key: " + key, 0);
            }
            java.util.TreeMap<String, String> keys = unicodeKeys();
            if (type == null) {
                keys.remove(key.toLowerCase(ROOT));
            } else {
                String[] parts = type.split("[-_]", -1);
                int at = 0;
                if (!type.isEmpty()) {
                    for (String part : parts) {
                        if (part.length() < 3 || !isPrivateSubtag(part)) {
                            throw new IllformedLocaleException("Ill-formed Unicode locale keyword type: " + type, at);
                        }
                        at += part.length() + 1;
                    }
                }
                keys.put(key.toLowerCase(ROOT), type.toLowerCase(ROOT));
            }
            storeUnicode(keys);
            return this;
        }

        public Builder addUnicodeLocaleAttribute(String attribute) {
            if (attribute == null) {
                throw new NullPointerException("Cannot invoke \"String.length()\" because \"s\" is null");
            }
            if (attribute.length() < 3 || !isPrivateSubtag(attribute)) {
                throw new IllformedLocaleException("Ill-formed Unicode locale attribute: " + attribute, 0);
            }
            java.util.TreeSet<String> attributes = unicodeAttributes();
            attributes.add(attribute.toLowerCase(ROOT));
            storeUnicode(attributes, unicodeKeys());
            return this;
        }

        public Builder removeUnicodeLocaleAttribute(String attribute) {
            Objects.requireNonNull(attribute);
            if (attribute.length() < 3 || !isPrivateSubtag(attribute)) {
                throw new IllformedLocaleException("Ill-formed Unicode locale attribute: " + attribute, 0);
            }
            java.util.TreeSet<String> attributes = unicodeAttributes();
            attributes.remove(attribute.toLowerCase(ROOT));
            storeUnicode(attributes, unicodeKeys());
            return this;
        }

        private java.util.TreeSet<String> unicodeAttributes() {
            java.util.TreeSet<String> attributes = new java.util.TreeSet<>();
            String value = extensions.get('u');
            if (value != null) {
                for (String part : value.split("-")) {
                    if (part.length() == 2) break;
                    attributes.add(part);
                }
            }
            return attributes;
        }

        private java.util.TreeMap<String, String> unicodeKeys() {
            java.util.TreeMap<String, String> keys = new java.util.TreeMap<>();
            String value = extensions.get('u');
            if (value != null) {
                String[] parts = value.split("-");
                for (int i = 0; i < parts.length;) {
                    if (parts[i].length() != 2) { i++; continue; }
                    String key = parts[i++];
                    StringBuilder type = new StringBuilder();
                    while (i < parts.length && parts[i].length() != 2) {
                        if (!type.isEmpty()) type.append('-');
                        type.append(parts[i++]);
                    }
                    keys.put(key, type.toString());
                }
            }
            return keys;
        }

        private void storeUnicode(java.util.TreeMap<String, String> keys) {
            storeUnicode(unicodeAttributes(), keys);
        }

        private void storeUnicode(java.util.TreeSet<String> attributes, java.util.TreeMap<String, String> keys) {
            StringBuilder value = new StringBuilder();
            for (String attribute : attributes) {
                if (!value.isEmpty()) value.append('-');
                value.append(attribute);
            }
            for (var entry : keys.entrySet()) {
                if (!value.isEmpty()) value.append('-');
                value.append(entry.getKey());
                if (!entry.getValue().isEmpty()) value.append('-').append(entry.getValue());
            }
            if (value.isEmpty()) extensions.remove('u');
            else extensions.put('u', value.toString());
        }

        public Builder clear() {
            language = script = region = variant = privateVariant = "";
            extensions.clear();
            return this;
        }

        public Builder clearExtensions() {
            extensions.clear();
            privateVariant = "";
            return this;
        }

        public Locale build() {
            String combinedVariant = variant.isEmpty() ? privateVariant
                    : privateVariant.isEmpty() ? variant : variant + "_" + privateVariant;
            String value = extensionString(extensions);
            if (value.isEmpty() && script.isEmpty()) {
                value = legacyExtensions(language, region, combinedVariant);
            }
            return new Locale(language, script, region, combinedVariant, value);
        }
    }

    public enum IsoCountryCode { PART1_ALPHA2, PART1_ALPHA3, PART3 }

    private static final String ISO_ALPHA2 = "AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW";
    private static final String ISO_ALPHA3 = "ABW AFG AGO AIA ALA ALB AND ARE ARG ARM ASM ATA ATF ATG AUS AUT AZE BDI BEL BEN BES BFA BGD BGR BHR BHS BIH BLM BLR BLZ BMU BOL BRA BRB BRN BTN BVT BWA CAF CAN CCK CHE CHL CHN CIV CMR COD COG COK COL COM CPV CRI CUB CUW CXR CYM CYP CZE DEU DJI DMA DNK DOM DZA ECU EGY ERI ESH ESP EST ETH FIN FJI FLK FRA FRO FSM GAB GBR GEO GGY GHA GIB GIN GLP GMB GNB GNQ GRC GRD GRL GTM GUF GUM GUY HKG HMD HND HRV HTI HUN IDN IMN IND IOT IRL IRN IRQ ISL ISR ITA JAM JEY JOR JPN KAZ KEN KGZ KHM KIR KNA KOR KWT LAO LBN LBR LBY LCA LIE LKA LSO LTU LUX LVA MAC MAF MAR MCO MDA MDG MDV MEX MHL MKD MLI MLT MMR MNE MNG MNP MOZ MRT MSR MTQ MUS MWI MYS MYT NAM NCL NER NFK NGA NIC NIU NLD NOR NPL NRU NZL OMN PAK PAN PCN PER PHL PLW PNG POL PRI PRK PRT PRY PSE PYF QAT REU ROU RUS RWA SAU SDN SEN SGP SGS SHN SJM SLB SLE SLV SMR SOM SPM SRB SSD STP SUR SVK SVN SWE SWZ SXM SYC SYR TCA TCD TGO THA TJK TKL TKM TLS TON TTO TUN TUR TUV TWN TZA UGA UKR UMI URY USA UZB VAT VCT VEN VGB VIR VNM VUT WLF WSM YEM ZAF ZMB ZWE";
    private static final String ISO_PART3 = "AIDJ ANHH BQAQ BUMM BYAA CSHH CSXX CTKI DDDE DYBJ FQHH FXFR GEHH HVBF JTUM MIUM NHVU NQAQ NTHH PCHH PUUM PZPA RHZW SKIN SUHH TPTL VDVN WKUM YDYE YUCS ZRCD";

    public static String[] getISOCountries() {
        return ISO_ALPHA2.split(" ");
    }

    public static java.util.Set<String> getISOCountries(IsoCountryCode type) {
        String codes = switch (Objects.requireNonNull(type)) {
            case PART1_ALPHA2 -> ISO_ALPHA2;
            case PART1_ALPHA3 -> ISO_ALPHA3;
            case PART3 -> ISO_PART3;
        };
        return java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(java.util.Arrays.asList(codes.split(" "))));
    }

    public static Locale[] getAvailableLocales() {
        return new Locale[] {ROOT, ENGLISH, US};
    }

    /** Reads the valid prefix of a BCP 47 tag. */
    public static Locale forLanguageTag(String languageTag) {
        return parseLanguageTag(languageTag, true);
    }

    /** A builder retains only extensions supplied by the tag, deriving old defaults at build. */
    private static Locale parseLanguageTag(String languageTag, boolean addLegacyExtensions) {
        languageTag = grandfatheredTag(languageTag);
        String[] parts = languageTag.split("-");
        String language = "";
        String script = "";
        String country = "";
        StringBuilder variant = new StringBuilder();
        java.util.TreeMap<Character, String> extensions = new java.util.TreeMap<>();
        int i = 0;
        // The first ill-formed subtag ends the tag, so a bad language leaves nothing to read.
        if (parts.length > 0 && isLanguageSubtag(parts[0])) {
            language = parts[i++];
            if (language.equals("und")) {
                language = "";
            }
            // Up to three extended language subtags may follow, and the first replaces the language.
            for (int n = 0; n < 3 && i < parts.length && parts[i].length() == 3 && isLetters(parts[i]); n++, i++) {
                if (n == 0) {
                    language = parts[i];
                }
            }
            if (i < parts.length && parts[i].length() == 4 && isLetters(parts[i])) {
                String found = parts[i++].toLowerCase(ROOT);
                script = Character.toUpperCase(found.charAt(0)) + found.substring(1);
            }
            if (i < parts.length && isRegionSubtag(parts[i])) {
                country = parts[i++];
            }
            while (i < parts.length && isVariantSubtag(parts[i])) {
                appendVariant(variant, parts[i++]);
            }
        } else if (parts.length == 0 || !parts[0].equalsIgnoreCase("x")) {
            return ROOT;
        }
        while (i < parts.length && parts[i].length() == 1 && isExtensionKey(parts[i].charAt(0))) {
            char key = Character.toLowerCase(parts[i].charAt(0));
            boolean repeated = extensions.containsKey(key);
            int start = ++i;
            int minimum = key == 'x' ? 1 : 2;
            while (i < parts.length && parts[i].length() >= minimum && isPrivateSubtag(parts[i])) {
                i++;
            }
            if (i == start) {
                break;
            }
            if (repeated) {
                continue;
            }
            StringBuilder value = new StringBuilder();
            for (int j = start; j < i; j++) {
                if (!value.isEmpty()) {
                    value.append('-');
                }
                value.append(parts[j].toLowerCase(ROOT));
            }
            if (key == 'u') {
                value = canonicalUnicode(value.toString());
            }
            if (key == 'x') {
                String[] privateParts = value.toString().split("-");
                for (int j = 0; j < privateParts.length; j++) {
                    if (privateParts[j].equals("lvariant") && j + 1 < privateParts.length) {
                        StringBuilder remaining = new StringBuilder();
                        for (int k = 0; k < j; k++) {
                            if (!remaining.isEmpty()) {
                                remaining.append('-');
                            }
                            remaining.append(privateParts[k]);
                        }
                        value = remaining;
                        for (int k = j + 1; k < privateParts.length; k++) {
                            appendVariant(variant, parts[start + k]);
                        }
                        break;
                    }
                }
            }
            if (!value.isEmpty()) {
                extensions.put(key, value.toString());
            }
            if (key == 'x') {
                break;
            }
        }
        language = current(language.toLowerCase(ROOT));
        country = country.toUpperCase(ROOT);
        String value = extensionString(extensions);
        if (addLegacyExtensions && value.isEmpty() && script.isEmpty()) {
            value = legacyExtensions(language, country, variant.toString());
        }
        return new Locale(language, script, country, variant.toString(), value);
    }

    /** Whole-tag replacements in the Locale API's grandfathered-tag table. */
    private static String grandfatheredTag(String tag) {
        for (int i = 0; i < tag.length(); i++) {
            if (tag.charAt(i) > 127) return tag;
        }
        return switch (tag.toLowerCase(ROOT)) {
            case "art-lojban" -> "jbo";
            case "cel-gaulish" -> "xtg-x-cel-gaulish";
            case "en-gb-oed" -> "en-GB-x-oed";
            case "i-ami" -> "ami";
            case "i-bnn" -> "bnn";
            case "i-default" -> "en-x-i-default";
            case "i-enochian" -> "und-x-i-enochian";
            case "i-hak" -> "hak";
            case "i-klingon" -> "tlh";
            case "i-lux" -> "lb";
            case "i-mingo" -> "see-x-i-mingo";
            case "i-navajo" -> "nv";
            case "i-pwn" -> "pwn";
            case "i-tao" -> "tao";
            case "i-tay" -> "tay";
            case "i-tsu" -> "tsu";
            case "no-bok" -> "nb";
            case "no-nyn" -> "nn";
            case "sgn-be-fr" -> "sfb";
            case "sgn-be-nl" -> "vgt";
            case "sgn-ch-de" -> "sgg";
            case "zh-guoyu" -> "cmn";
            case "zh-hakka" -> "hak";
            case "zh-min" -> "nan-x-zh-min";
            case "zh-min-nan" -> "nan";
            case "zh-xiang" -> "hsn";
            default -> tag;
        };
    }

    private static String extensionString(java.util.TreeMap<Character, String> extensions) {
        StringBuilder result = new StringBuilder();
        for (var entry : extensions.entrySet()) {
            if (entry.getKey() == 'x') continue;
            if (!result.isEmpty()) result.append('-');
            result.append(entry.getKey()).append('-').append(entry.getValue());
        }
        String privateUse = extensions.get('x');
        if (privateUse != null) {
            if (!result.isEmpty()) result.append('-');
            result.append("x-").append(privateUse);
        }
        return result.toString();
    }

    private static StringBuilder canonicalUnicode(String value) {
        String[] parts = value.split("-");
        java.util.TreeSet<String> attributes = new java.util.TreeSet<>();
        java.util.TreeMap<String, String> keys = new java.util.TreeMap<>();
        int i = 0;
        while (i < parts.length && parts[i].length() >= 3) {
            attributes.add(parts[i++]);
        }
        while (i < parts.length && parts[i].length() == 2) {
            String key = parts[i++];
            StringBuilder type = new StringBuilder();
            while (i < parts.length && parts[i].length() >= 3) {
                if (!type.isEmpty()) {
                    type.append('-');
                }
                type.append(parts[i++]);
            }
            keys.putIfAbsent(key, type.toString());
        }
        StringBuilder result = new StringBuilder();
        for (String attribute : attributes) {
            if (!result.isEmpty()) {
                result.append('-');
            }
            result.append(attribute);
        }
        for (var entry : keys.entrySet()) {
            if (!result.isEmpty()) {
                result.append('-');
            }
            result.append(entry.getKey());
            if (!entry.getValue().isEmpty()) {
                result.append('-').append(entry.getValue());
            }
        }
        return result;
    }

    private static void appendVariant(StringBuilder variant, String subtag) {
        if (!variant.isEmpty()) {
            variant.append('_');
        }
        variant.append(subtag);
    }

    /** Two to eight ASCII letters. */
    private static boolean isLanguageSubtag(String s) {
        return s.length() >= 2 && s.length() <= 8 && isLetters(s);
    }

    /** Two ASCII letters or three digits. */
    private static boolean isRegionSubtag(String s) {
        if (s.length() == 2) {
            return isLetters(s);
        }
        if (s.length() != 3) {
            return false;
        }
        for (int i = 0; i < 3; i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean isLetters(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) {
                return false;
            }
        }
        return true;
    }

    /** Five to eight letters or digits, or a digit and three more. */
    private static boolean isVariantSubtag(String s) {
        return isPrivateSubtag(s)
                && (s.length() >= 5 || s.length() == 4 && s.charAt(0) >= '0' && s.charAt(0) <= '9');
    }

    /** One to eight ASCII letters or digits. */
    private static boolean isPrivateSubtag(String s) {
        if (s.isEmpty() || s.length() > 8) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) {
                return false;
            }
        }
        return true;
    }

    public String getLanguage() {
        return language;
    }

    public String getCountry() {
        return country;
    }

    public String getVariant() {
        return variant;
    }

    public final String getDisplayName() {
        return getDisplayName(getDefault(Category.DISPLAY));
    }

    /** The English name of a supported locale, in a display locale that shows English names. */
    public String getDisplayName(Locale inLocale) {
        Objects.requireNonNull(inLocale);
        if (!script.isEmpty() || !variant.isEmpty() || !(language.isEmpty() || language.equals("en"))
                || !(country.isEmpty() || country.equals("US"))) {
            throw LocaleSupport.missing("display names for " + this, this);
        }
        if (!LocaleSupport.showsEnglishNames(inLocale)) {
            throw LocaleSupport.missing("display names in locale " + inLocale, inLocale);
        }
        String name = language.isEmpty() ? "" : LocaleData.ENGLISH_LANGUAGE_NAME;
        if (country.isEmpty()) {
            return name;
        }
        return language.isEmpty() ? LocaleData.UNITED_STATES_NAME
                : name + " (" + LocaleData.UNITED_STATES_NAME + ")";
    }

    public String getScript() {
        return script;
    }

    public boolean hasExtensions() {
        return !extensions.isEmpty();
    }

    public Locale stripExtensions() {
        return extensions.isEmpty() ? this : new Locale(language, script, country, variant, "");
    }

    public String getExtension(char key) {
        if (!isExtensionKey(key)) {
            throw new IllegalArgumentException("Ill-formed extension key: " + key);
        }
        key = Character.toLowerCase(key);
        if (extensions.isEmpty()) {
            return null;
        }
        int start = 0;
        while (start < extensions.length()) {
            char found = extensions.charAt(start);
            int valueStart = start + 2;
            int end = found == 'x' ? extensions.length() : nextExtension(valueStart);
            if (found == key) {
                return extensions.substring(valueStart, end);
            }
            start = end == extensions.length() ? end : end + 1;
        }
        return null;
    }

    private static boolean isExtensionKey(char key) {
        return key >= 'a' && key <= 'z' || key >= 'A' && key <= 'Z';
    }

    private static boolean isUnicodeKeyChar(char key) {
        return isExtensionKey(key) || key >= '0' && key <= '9';
    }

    private int nextExtension(int start) {
        for (int i = start; i + 2 < extensions.length(); i++) {
            if (extensions.charAt(i) == '-' && extensions.charAt(i + 2) == '-') {
                return i;
            }
        }
        return extensions.length();
    }

    public java.util.Set<Character> getExtensionKeys() {
        java.util.Set<Character> keys = new java.util.TreeSet<>();
        int start = 0;
        while (start < extensions.length()) {
            char key = extensions.charAt(start);
            keys.add(key);
            if (key == 'x') {
                break;
            }
            int end = nextExtension(start + 2);
            start = end == extensions.length() ? end : end + 1;
        }
        return java.util.Collections.unmodifiableSet(keys);
    }

    public java.util.Set<String> getUnicodeLocaleAttributes() {
        java.util.Set<String> attributes = new java.util.TreeSet<>();
        String value = getExtension('u');
        if (value != null) {
            for (String part : value.split("-")) {
                if (part.length() == 2) {
                    break;
                }
                attributes.add(part);
            }
        }
        return java.util.Collections.unmodifiableSet(attributes);
    }

    public java.util.Set<String> getUnicodeLocaleKeys() {
        java.util.Set<String> keys = new java.util.TreeSet<>();
        String value = getExtension('u');
        if (value != null) {
            for (String part : value.split("-")) {
                if (part.length() == 2) {
                    keys.add(part);
                }
            }
        }
        return java.util.Collections.unmodifiableSet(keys);
    }

    public String getUnicodeLocaleType(String key) {
        Objects.requireNonNull(key);
        if (key.length() != 2 || !isUnicodeKeyChar(key.charAt(0))
                || !isUnicodeKeyChar(key.charAt(1))) {
            throw new IllegalArgumentException("Ill-formed Unicode locale key: " + key);
        }
        String value = getExtension('u');
        if (value == null) {
            return null;
        }
        int start = 0;
        while (start < value.length()) {
            int end = value.indexOf('-', start);
            if (end < 0) {
                end = value.length();
            }
            if (end - start == 2 && value.charAt(start) == Character.toLowerCase(key.charAt(0))
                    && value.charAt(start + 1) == Character.toLowerCase(key.charAt(1))) {
                int typeStart = end == value.length() ? end : end + 1;
                int typeEnd = value.length();
                for (int at = typeStart; at < value.length();) {
                    int next = value.indexOf('-', at);
                    if (next < 0) {
                        next = value.length();
                    }
                    if (next - at == 2) {
                        typeEnd = at == typeStart ? at : at - 1;
                        break;
                    }
                    at = next + 1;
                }
                return value.substring(typeStart, typeEnd);
            }
            start = end + 1;
        }
        return null;
    }

    public String toLanguageTag() {
        // The documented special case for Norwegian Nynorsk.
        boolean nynorsk = language.equals("no") && country.equals("NO") && variant.equals("NY");
        String language = nynorsk ? "nn" : this.language;
        String variant = nynorsk ? "" : this.variant;
        // A part that BCP 47 cannot spell is left out.
        boolean named = isLanguageSubtag(language);
        StringBuilder tag = new StringBuilder(named ? language : "und");
        if (!script.isEmpty()) {
            tag.append('-').append(script);
        }
        if (isRegionSubtag(country)) {
            tag.append('-').append(country);
        }
        StringBuilder rest = new StringBuilder();
        if (!variant.isEmpty()) {
            String[] parts = variant.split("_", -1);
            int i = 0;
            while (i < parts.length && isVariantSubtag(parts[i])) {
                tag.append('-').append(parts[i++]);
            }
            while (i < parts.length && isPrivateSubtag(parts[i])) {
                rest.append('-').append(parts[i++]);
            }
        }
        if (!extensions.isEmpty()) {
            tag.append('-').append(extensions);
        }
        if (!rest.isEmpty()) {
            tag.append(extensions.startsWith("x-") || extensions.contains("-x-")
                    ? "-lvariant" : "-x-lvariant").append(rest);
        }
        if (!named && tag.toString().startsWith("und-x-")) {
            return tag.substring(4);
        }
        return tag.toString();
    }

    @Override
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    @Override
    public boolean equals(Object obj) {
        return this == obj || (obj instanceof Locale other && language.equals(other.language)
                && script.equals(other.script) && country.equals(other.country)
                && variant.equals(other.variant) && extensions.equals(other.extensions));
    }

    /**
     * The hash of the ASCII-lower-cased language, script and country followed by the variant as
     * written, which equals the JDK's in every case probed.
     */
    @Override
    public int hashCode() {
        int hash = asciiLower(language + script + country).concat(variant).hashCode();
        return extensions.isEmpty() ? hash : hash ^ extensions.hashCode();
    }

    @Override
    public final String toString() {
        if (language.isEmpty() && country.isEmpty()) {
            return "";
        }
        boolean tagged = !script.isEmpty() || !extensions.isEmpty();
        StringBuilder text = new StringBuilder(language);
        if (tagged || !country.isEmpty() || !variant.isEmpty()) {
            text.append('_').append(country);
        }
        if (!variant.isEmpty()) {
            text.append('_').append(variant);
        }
        if (tagged) {
            text.append("_#").append(script);
            if (!script.isEmpty() && !extensions.isEmpty()) {
                text.append('_');
            }
            text.append(extensions);
        }
        return text.toString();
    }
}
