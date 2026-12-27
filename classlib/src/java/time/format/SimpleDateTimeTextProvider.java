/*
 *  Copyright 2020 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's org.threeten.bp.format.SimpleDateTimeTextProvider to java.time.format.SimpleDateTimeTextProvider,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
/*
 * Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos
 *
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 *  * Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 *  * Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 *  * Neither the name of JSR-310 nor the names of its contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
 * LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
 * A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package java.time.format;

import brolga.internal.LocaleSupport;
import static java.time.temporal.ChronoField.AMPM_OF_DAY;
import static java.time.temporal.ChronoField.DAY_OF_WEEK;
import static java.time.temporal.ChronoField.ERA;
import static java.time.temporal.ChronoField.MONTH_OF_YEAR;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.time.chrono.Chronology;
import java.time.chrono.IsoChronology;
import java.time.chrono.JapaneseChronology;
import java.time.chrono.MinguoChronology;
import java.time.chrono.ThaiBuddhistChronology;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalField;

/**
 * The Service Provider Implementation to obtain date-time text for a field.
 * <p>
 * This implementation serves English text from tables, and the root locale's text.
 *
 * <h3>Specification for implementors</h3>
 * This class is immutable and thread-safe.
 */
final class SimpleDateTimeTextProvider extends DateTimeTextProvider {

    /** Comparator. */
    private static final Comparator<Entry<String, Long>> COMPARATOR = (obj1, obj2) -> {
        return obj2.getKey().length() - obj1.getKey().length();  // longest to shortest
    };

    /** Cache. */
    private final Map<Entry<TemporalField, Locale>, Object> cache = new HashMap<>();
    /** Era names of the non-ISO chronologies, by chronology ID and locale. */
    private final Map<Entry<String, Locale>, LocaleStore> eraCache = new HashMap<>();

    //-----------------------------------------------------------------------
    @Override
    public String getText(TemporalField field, long value, TextStyle style, Locale locale) {
        Object store = findStore(field, locale);
        if (store instanceof LocaleStore) {
            String text = ((LocaleStore) store).getText(value, style);
            if (text != null) {
                LocaleSupport.requireDateTimeValue(locale, dataItem(field, style), value);
            }
            return text;
        }
        return null;
    }

    @Override
    public Iterator<Entry<String, Long>> getTextIterator(TemporalField field, TextStyle style, Locale locale) {
        Object store = findStore(field, locale);
        if (store instanceof LocaleStore) {
            LocaleStore localeStore = (LocaleStore) store;
            return availableNames(localeStore, localeStore.getTextIterator(style),
                    IsoChronology.INSTANCE, field, style, locale);
        }
        return null;
    }

    private static LocaleSupport.DateTimeItem dataItem(TemporalField field, TextStyle style) {
        boolean full = style == FULL || style == FULL_SA;
        boolean narrow = style == NARROW || style == NARROW_SA;
        if (field == MONTH_OF_YEAR) {
            return full ? LocaleSupport.DateTimeItem.MONTH_FULL
                    : narrow ? LocaleSupport.DateTimeItem.MONTH_NARROW : LocaleSupport.DateTimeItem.MONTH_SHORT;
        }
        if (field == DAY_OF_WEEK) {
            return full ? LocaleSupport.DateTimeItem.DAY_FULL
                    : narrow ? LocaleSupport.DateTimeItem.DAY_NARROW : LocaleSupport.DateTimeItem.DAY_SHORT;
        }
        if (field == ERA) {
            return full ? LocaleSupport.DateTimeItem.ERA_FULL
                    : narrow ? LocaleSupport.DateTimeItem.ERA_NARROW : LocaleSupport.DateTimeItem.ERA_SHORT;
        }
        if (field == IsoFields.QUARTER_OF_YEAR) {
            return full ? LocaleSupport.DateTimeItem.QUARTER_FULL
                    : narrow ? LocaleSupport.DateTimeItem.QUARTER_NARROW
                    : style == SHORT_SA ? LocaleSupport.DateTimeItem.QUARTER_SHORT_STANDALONE
                    : LocaleSupport.DateTimeItem.QUARTER_SHORT;
        }
        if (field == AMPM_OF_DAY) {
            return narrow ? LocaleSupport.DateTimeItem.AM_PM_NARROW : LocaleSupport.DateTimeItem.AM_PM;
        }
        throw new IllegalStateException("text data item for " + field);
    }

    @Override
    public String getText(Chronology chrono, TemporalField field, long value, TextStyle style, Locale locale) {
        if (field == ERA && chrono != IsoChronology.INSTANCE) {
            String text = findEraStore(chrono, locale).getText(value, style);
            if (text != null) {
                LocaleSupport.requireDateTimeValue(locale, eraItem(chrono, style), value);
            }
            return text;
        }
        return getText(field, value, style, locale);
    }

    @Override
    public Iterator<Entry<String, Long>> getTextIterator(Chronology chrono, TemporalField field, TextStyle style, Locale locale) {
        if (field == ERA && chrono != IsoChronology.INSTANCE) {
            LocaleStore store = findEraStore(chrono, locale);
            return availableNames(store, store.getTextIterator(style), chrono, field, style, locale);
        }
        return getTextIterator(field, style, locale);
    }

    private static LocaleSupport.DateTimeItem eraItem(Chronology chrono, TextStyle style) {
        String name = eraTextName(chrono);
        if (name.equals("Minguo") || name.equals("roc")) {
            return LocaleSupport.DateTimeItem.MINGUO_ERA;
        }
        if (name.equals("Japanese")) {
            return style == NARROW || style == NARROW_SA
                    ? LocaleSupport.DateTimeItem.JAPANESE_ERA_NARROW
                    : LocaleSupport.DateTimeItem.JAPANESE_ERA;
        }
        if ((name.equals("ThaiBuddhist") || name.equals("buddhist"))
                && (style == SHORT || style == SHORT_SA)) {
            return LocaleSupport.DateTimeItem.THAI_SHORT_ERA;
        }
        return LocaleSupport.DateTimeItem.NON_ISO_ERA;
    }

    private static LocaleSupport.DateTimeItem item(Chronology chrono, TemporalField field, TextStyle style) {
        return field == ERA && chrono != IsoChronology.INSTANCE
                ? eraItem(chrono, style) : dataItem(field, style);
    }

    private static Iterator<Entry<String, Long>> availableNames(LocaleStore store,
            Iterator<Entry<String, Long>> names, Chronology chrono, TemporalField field,
            TextStyle style, Locale locale) {
        if (names == null || locale.getScript().isEmpty()) {
            return names;
        }
        if (style != null) {
            LocaleSupport.DateTimeItem item = item(chrono, field, style);
            if (LocaleSupport.hasDateTimeItem(locale, item)) {
                return names;
            }
            List<Entry<String, Long>> filtered = new ArrayList<>();
            names.forEachRemaining(name -> {
                if (LocaleSupport.hasDateTimeValue(locale, item, name.getValue())) {
                    filtered.add(name);
                }
            });
            return filtered.iterator();
        }
        Set<Entry<String, Long>> shared = new HashSet<>();
        for (TextStyle candidate : TextStyle.values()) {
            LocaleSupport.DateTimeItem item = item(chrono, field, candidate);
            Iterator<Entry<String, Long>> allowed = store.getTextIterator(candidate);
            if (allowed != null) {
                allowed.forEachRemaining(name -> {
                    if (LocaleSupport.hasDateTimeValue(locale, item, name.getValue())) {
                        shared.add(name);
                    }
                });
            }
        }
        List<Entry<String, Long>> filtered = new ArrayList<>();
        names.forEachRemaining(name -> {
            if (shared.contains(name)) {
                filtered.add(name);
            }
        });
        return filtered.iterator();
    }

    void requireFailedText(Chronology chrono, TemporalField field, TextStyle style, Locale locale) {
        if (style != null) {
            LocaleSupport.requireDateTimeItem(locale, item(chrono, field, style));
        } else {
            for (TextStyle candidate : TextStyle.values()) {
                LocaleSupport.requireDateTimeItem(locale, item(chrono, field, candidate));
            }
        }
    }

    //-----------------------------------------------------------------------
    private LocaleStore findEraStore(Chronology chrono, Locale locale) {
        Entry<String, Locale> key = createEntry(eraTextName(chrono), locale);
        LocaleStore store = eraCache.get(key);
        if (store == null) {
            store = createEraStore(chrono, locale);
            eraCache.put(key, store);
        }
        return store;
    }

    private Object findStore(TemporalField field, Locale locale) {
        Entry<TemporalField, Locale> key = createEntry(field, locale);
        Object store = cache.get(key);
        if (store == null) {
            store = createStore(field, locale);
            cache.putIfAbsent(key, store);
            store = cache.get(key);
        }
        return store;
    }

    // BEGIN generated: text-tables
    // Written by scripts/text_tables.py; do not edit.
    // CLDR 47 (Unicode License v3): main/root.xml, main/en.xml, main/en_001.xml, main/en_GB.xml,
    // supplemental/supplementalData.xml, supplemental/dayPeriods.xml
    // cldr-common-47.zip sha256 d5ee2abac64158c04884a722f8ef4830ea22b6c74aac20185be2838db8eda788
    // There are three sets of text: the root locale, British English, and English with or without
    // the US. Any other locale throws, because the library has no text for it. A style left out of
    // a table has no text, so the formatter prints the number, as the JDK does.
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July",
        "August", "September", "October", "November", "December"};
    private static final String[] MONTHS_SHORT = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug",
        "Sep", "Oct", "Nov", "Dec"};
    private static final String[] MONTHS_SHORT_GB = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug",
        "Sept", "Oct", "Nov", "Dec"};
    private static final String[] MONTHS_NARROW = {"J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N",
        "D"};
    private static final String[] DAYS = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday",
        "Sunday"};
    private static final String[] DAYS_SHORT = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
    private static final String[] DAYS_NARROW = {"M", "T", "W", "T", "F", "S", "S"};
    private static final String[] AMPM = {"AM", "PM"};
    private static final String[] AMPM_NARROW = {"a", "p"};
    private static final String[] AMPM_GB = {"am", "pm"};
    private static final String[] ERAS_ROOT = {"BCE", "CE"};
    private static final String[] ERAS = {"Before Christ", "Anno Domini"};
    private static final String[] ERAS_SHORT = {"BC", "AD"};
    private static final String[] ERAS_NARROW = {"B", "A"};
    private static final String[] QUARTERS = {"1st quarter", "2nd quarter", "3rd quarter", "4th quarter"};
    private static final String[] QUARTERS_SHORT = {"Q1", "Q2", "Q3", "Q4"};
    private static final String[] QUARTERS_NARROW = {"1", "2", "3", "4"};

    // Era names of the non-ISO chronologies. Every style has text, the standalone ones included.
    // Japanese and Thai Buddhist names are the same in all four locales; Minguo's root
    // names differ from its English ones. Lenient parsing never matches a narrow name in these
    // chronologies.
    private static final String[] JAPANESE_ERAS = {"Meiji", "Taish\u014d", "Sh\u014dwa", "Heisei", "Reiwa"};
    private static final String[] JAPANESE_ERAS_NARROW = {"M", "T", "S", "H", "R"};
    private static final String[] THAI_BUDDHIST_ERAS = {"BC", "BE"};
    private static final String[] MINGUO_ERAS_ROOT = {"Before R.O.C.", "R.O.C."};
    private static final String[] MINGUO_ERAS = {"B.R.O.C.", "Minguo"};

    // Era names of chronologies that are not built in, from the calendar type they report, as
    // user-defined chronologies print them on OpenJDK 25 in the root and US locales. Eras count
    // from 0, so the Japanese names start at 1, unlike the built-in Japanese chronology's. A type
    // with no names here has none in any locale probed (root, US, Japan, Germany), so the number
    // prints.
    private static final String[] TYPE_JAPANESE_ERAS = {"CE", "Meiji", "Taish\u014d", "Sh\u014dwa", "Heisei",
        "Reiwa"};
    private static final String[] TYPE_JAPANESE_ERAS_NARROW = {"CE", "M", "T", "S", "H", "R"};
    private static final String[] TYPE_ISLAMIC_ERAS = {"", "AH"};
    // END generated: text-tables
    private static final Set<String> ERA_TEXT_NAMES = Set.of("Japanese", "ThaiBuddhist", "Minguo",
            "japanese", "buddhist", "roc", "islamic-umalqura", "iso8601");

    private static final TextStyle FULL = TextStyle.FULL;
    private static final TextStyle FULL_SA = TextStyle.FULL_STANDALONE;
    private static final TextStyle SHORT = TextStyle.SHORT;
    private static final TextStyle SHORT_SA = TextStyle.SHORT_STANDALONE;
    private static final TextStyle NARROW = TextStyle.NARROW;
    private static final TextStyle NARROW_SA = TextStyle.NARROW_STANDALONE;

    /** Whether the probes cover the locale's text: the root locale, English, US and British English. */
    static boolean hasProbedText(Locale locale) {
        boolean language = locale.getLanguage().isEmpty() || locale.getLanguage().equals("en");
        boolean country = locale.getCountry().isEmpty()
                || ((locale.getCountry().equals("US") || locale.getCountry().equals("GB")) && !locale.getLanguage().isEmpty());
        return language && country && locale.getVariant().isEmpty();
    }

    private static void checkProbedText(Locale locale) {
        if (!hasProbedText(locale)) {
            throw LocaleSupport.missing("Date-time text for locale " + locale
                    + " needs locale data, which is not in this build yet", locale);
        }
    }

    /**
     * What selects a chronology's era names: the ID of a built-in chronology, the calendar type of
     * any other. A null calendar type throws, as on the JDK.
     */
    private static String eraTextName(Chronology chrono) {
        // By class: reading an INSTANCE would link that chronology into every program that prints text.
        boolean builtIn = chrono instanceof JapaneseChronology || chrono instanceof ThaiBuddhistChronology
                || chrono instanceof MinguoChronology;
        return builtIn ? chrono.getId() : Objects.requireNonNull(chrono.getCalendarType());
    }

    private LocaleStore createEraStore(Chronology chrono, Locale locale) {
        String name = eraTextName(chrono);
        Map<TextStyle, Map<Long, String>> styles = new HashMap<>();
        if (!ERA_TEXT_NAMES.contains(name)) {
            return new LocaleStore(styles);
        }
        checkProbedText(locale);
        switch (name) {
            case "Japanese":
                put(styles, -1, JAPANESE_ERAS, FULL, FULL_SA, SHORT, SHORT_SA);
                put(styles, -1, JAPANESE_ERAS_NARROW, NARROW, NARROW_SA);
                break;
            case "japanese":
                put(styles, 0, TYPE_JAPANESE_ERAS, FULL, FULL_SA, SHORT, SHORT_SA);
                put(styles, 0, TYPE_JAPANESE_ERAS_NARROW, NARROW, NARROW_SA);
                break;
            case "ThaiBuddhist":
            case "buddhist":
                put(styles, 0, THAI_BUDDHIST_ERAS, TextStyle.values());
                break;
            case "Minguo":
            case "roc":
                put(styles, 0, locale.getLanguage().isEmpty() ? MINGUO_ERAS_ROOT : MINGUO_ERAS, TextStyle.values());
                break;
            case "islamic-umalqura":
                put(styles, 0, TYPE_ISLAMIC_ERAS, TextStyle.values());
                break;
            case "iso8601":
                return (LocaleStore) findStore(ERA, locale);
            default:
                throw new IllegalStateException(name);
        }
        return new LocaleStore(styles, EnumSet.of(FULL, FULL_SA, SHORT, SHORT_SA));
    }

    private Object createStore(TemporalField field, Locale locale) {
        checkProbedText(locale);
        boolean root = locale.getLanguage().isEmpty();
        boolean gb = !root && locale.getCountry().equals("GB");
        Map<TextStyle, Map<Long, String>> styles = new HashMap<>();
        if (field == MONTH_OF_YEAR) {
            if (root) {
                put(styles, 1, MONTHS_SHORT, FULL, FULL_SA, SHORT, SHORT_SA);
            } else {
                put(styles, 1, MONTHS, FULL, FULL_SA);
                put(styles, 1, gb ? MONTHS_SHORT_GB : MONTHS_SHORT, SHORT, SHORT_SA);
                put(styles, 1, MONTHS_NARROW, NARROW, NARROW_SA);
            }
        } else if (field == DAY_OF_WEEK) {
            if (root) {
                put(styles, 1, DAYS_SHORT, FULL, FULL_SA, SHORT, SHORT_SA);
            } else {
                put(styles, 1, DAYS, FULL, FULL_SA);
                put(styles, 1, DAYS_SHORT, SHORT, SHORT_SA);
            }
            put(styles, 1, DAYS_NARROW, NARROW, NARROW_SA);
        } else if (field == AMPM_OF_DAY) {
            if (gb) {
                put(styles, 0, AMPM_GB, FULL, SHORT, NARROW);
            } else {
                put(styles, 0, AMPM, FULL, SHORT);
                put(styles, 0, root ? AMPM : AMPM_NARROW, NARROW);
            }
        } else if (field == ERA) {
            if (root) {
                put(styles, 0, ERAS_ROOT, FULL, SHORT, NARROW);
            } else {
                put(styles, 0, ERAS, FULL);
                put(styles, 0, ERAS_SHORT, SHORT);
                put(styles, 0, ERAS_NARROW, NARROW);
            }
        } else if (field == IsoFields.QUARTER_OF_YEAR) {
            if (root) {
                put(styles, 1, QUARTERS_SHORT, FULL, FULL_SA, SHORT);
            } else {
                put(styles, 1, QUARTERS, FULL, FULL_SA);
                put(styles, 1, QUARTERS_SHORT, SHORT);
                if (locale.getScript().isEmpty() || locale.getScript().equals("Latn")) {
                    put(styles, 1, QUARTERS_SHORT, SHORT_SA);
                }
            }
            put(styles, 1, QUARTERS_NARROW, NARROW, NARROW_SA);
        } else {
            return "";  // null marker for map
        }
        return new LocaleStore(styles);
    }

    private static void put(Map<TextStyle, Map<Long, String>> styles, long first, String[] names,
            TextStyle... forStyles) {
        Map<Long, String> map = new HashMap<>();
        for (int i = 0; i < names.length; i++) {
            map.put(first + i, names[i]);
        }
        for (TextStyle style : forStyles) {
            styles.put(style, map);
        }
    }

    //-----------------------------------------------------------------------
    /**
     * Helper method to create an immutable entry.
     *
     * @param text  the text, not null
     * @param field  the field, not null
     * @return the entry, not null
     */
    private static <A, B> Entry<A, B> createEntry(A text, B field) {
        return new SimpleImmutableEntry<A, B>(text, field);
    }


    /**
     * Stores the text for a single locale.
     * <p>
     * Some fields have a textual representation, such as day-of-week or month-of-year.
     * These textual representations can be captured in this class for printing
     * and parsing.
     * <p>
     * This class is immutable and thread-safe.
     */
    static final class LocaleStore {
        /**
         * Map of value to text.
         */
        private final Map<TextStyle, Map<Long, String>> valueTextMap;
        /**
         * Parsable data.
         */
        private final Map<TextStyle, List<Entry<String, Long>>> parsable;

        //-----------------------------------------------------------------------
        /**
         * Constructor.
         *
         * @param valueTextMap  the map of values to text to store, assigned and not altered, not null
         */
        LocaleStore(Map<TextStyle, Map<Long, String>> valueTextMap) {
            this(valueTextMap, valueTextMap.keySet());
        }

        /**
         * Constructor.
         *
         * @param valueTextMap  the map of values to text to store, assigned and not altered, not null
         * @param lenientStyles  the styles whose text lenient parsing, which names no style, matches
         */
        LocaleStore(Map<TextStyle, Map<Long, String>> valueTextMap, Set<TextStyle> lenientStyles) {
            this.valueTextMap = valueTextMap;
            Map<TextStyle, List<Entry<String, Long>>> map = new HashMap<>();
            List<Entry<String, Long>> allList = new ArrayList<>();
            for (TextStyle style : valueTextMap.keySet()) {
                Map<String, Entry<String, Long>> reverse = new HashMap<>();
                for (Map.Entry<Long, String> entry : valueTextMap.get(style).entrySet()) {
                    if (reverse.put(entry.getValue(), createEntry(entry.getValue(), entry.getKey())) != null) {
                        continue;  // not parsable, try next style
                    }
                }
                List<Entry<String, Long>> list = new ArrayList<>(reverse.values());
                Collections.sort(list, COMPARATOR);
                map.put(style, list);
                if (lenientStyles.contains(style)) {
                    allList.addAll(list);
                }
                map.put(null, allList);
            }
            Collections.sort(allList, COMPARATOR);
            this.parsable = map;
        }

        //-----------------------------------------------------------------------
        /**
         * Gets the text for the specified field value, locale and style
         * for the purpose of printing.
         *
         * @param value  the value to get text for, not null
         * @param style  the style to get text for, not null
         * @return the text for the field value, null if no text found
         */
        String getText(long value, TextStyle style) {
            Map<Long, String> map = valueTextMap.get(style);
            return map != null ? map.get(value) : null;
        }

        /**
         * Gets an iterator of text to field for the specified style for the purpose of parsing.
         * <p>
         * The iterator must be returned in order from the longest text to the shortest.
         *
         * @param style  the style to get text for, null for all parsable text
         * @return the iterator of text to field pairs, in order from longest text to shortest text,
         *  null if the style is not parsable
         */
        Iterator<Entry<String, Long>> getTextIterator(TextStyle style) {
            List<Entry<String, Long>> list = parsable.get(style);
            return list != null ? list.iterator() : null;
        }
    }

}
