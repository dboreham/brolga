/*
 *  Copyright 2014 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TDateFormatSymbols to java.text.DateFormatSymbols,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.text;

import java.util.Arrays;
import java.util.Objects;
import java.io.Serializable;
import java.util.Locale;
import brolga.internal.LocaleSupport;
import brolga.internal.ZoneStrings;

public class DateFormatSymbols implements Serializable, Cloneable {
    private Locale locale;
    private String localPatternChars;
    String[] ampms;
    String[] eras;
    String[] months;
    String[] shortMonths;
    String[] shortWeekdays;
    String[] weekdays;
    String[][] zoneStrings;
    /** A bit per DateTimeItem whose names the program has set. */
    private int replaced;

    public DateFormatSymbols() {
        this(Locale.getDefault(Locale.Category.FORMAT));
    }

    public DateFormatSymbols(Locale locale) {
        // As on the JVM, English in a script it is not written in gets the root names.
        boolean root = isRoot(locale) || LocaleSupport.hasUnmatchedDateScript(locale);
        this.locale = locale;
        localPatternChars = "GyMdkHmsSEDFwWahKzZ";
        // BEGIN generated: symbols
        // Written by scripts/text_tables.py; do not edit.
        // CLDR 47 (Unicode License v3): main/root.xml, main/en.xml, main/en_001.xml, main/en_GB.xml,
        // supplemental/supplementalData.xml, supplemental/dayPeriods.xml
        // cldr-common-47.zip sha256 d5ee2abac64158c04884a722f8ef4830ea22b6c74aac20185be2838db8eda788
        ampms = new String[] {"AM", "PM"};
        shortMonths = new String[] {
            "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec", ""};
        shortWeekdays = new String[] {"", "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
        if (root) {
            // The root locale has no longer names than the short ones.
            eras = new String[] {"BCE", "CE"};
            months = shortMonths;
            weekdays = shortWeekdays;
        } else {
            eras = new String[] {"BC", "AD"};
            months = new String[] {"January", "February", "March", "April", "May", "June", "July", "August",
                "September", "October", "November", "December", ""};
            weekdays = new String[] {
                "", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"};
        }
        // END generated: symbols
    }

    /**
     * Whether the locale is the root locale. Throws UnsupportedOperationException unless it is the
     * root locale, English or US English, the locales this library has date formatting data for.
     */
    static boolean isRoot(Locale locale) {
        if (!LocaleSupport.hasFormattingData(locale)) {
            throw LocaleSupport.missing("date formatting data for locale " + locale, locale);
        }
        return locale.getLanguage().isEmpty();
    }

    // Of the caller's class, so a subclass's fields come along (fixture FormatClones).
    @Override
    public Object clone() {
        DateFormatSymbols symbols;
        try {
            symbols = (DateFormatSymbols) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
        if (ampms != null) {
            symbols.ampms = Arrays.copyOf(ampms, ampms.length);
        }
        if (eras != null) {
            symbols.eras = Arrays.copyOf(eras, eras.length);
        }
        if (months != null) {
            symbols.months = Arrays.copyOf(months, months.length);
        }
        if (shortMonths != null) {
            symbols.shortMonths = Arrays.copyOf(shortMonths, shortMonths.length);
        }
        if (shortWeekdays != null) {
            symbols.shortWeekdays = Arrays.copyOf(shortWeekdays.clone(), shortWeekdays.length);
        }
        if (weekdays != null) {
            symbols.weekdays = Arrays.copyOf(weekdays, weekdays.length);
        }
        if (zoneStrings != null) {
            symbols.zoneStrings = new String[zoneStrings.length][];
            for (int i = 0; i < zoneStrings.length; i++) {
                symbols.zoneStrings[i] = Arrays.copyOf(zoneStrings[i], zoneStrings[i].length);
            }
        }
        return symbols;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        // brolgac: by class, as documented (fixture FormatEquals).
        if (object == null || getClass() != object.getClass()) {
            return false;
        }

        DateFormatSymbols obj = (DateFormatSymbols) object;
        if (!Objects.equals(localPatternChars, obj.localPatternChars)) {
            return false;
        }
        if (!Arrays.equals(ampms, obj.ampms)) {
            return false;
        }
        if (!Arrays.equals(eras, obj.eras)) {
            return false;
        }
        if (!Arrays.equals(months, obj.months)) {
            return false;
        }
        if (!Arrays.equals(shortMonths, obj.shortMonths)) {
            return false;
        }
        if (!Arrays.equals(shortWeekdays, obj.shortWeekdays)) {
            return false;
        }
        if (!Arrays.equals(weekdays, obj.weekdays)) {
            return false;
        }
        return Arrays.deepEquals(zoneStrings, obj.zoneStrings) && isRoot(locale) == isRoot(obj.locale);
    }

    private void markReplaced(LocaleSupport.DateTimeItem... items) {
        for (LocaleSupport.DateTimeItem item : items) {
            replaced |= 1 << item.ordinal();
        }
    }

    boolean hasData(LocaleSupport.DateTimeItem item) {
        // A name the program has set is its own, whatever the locale's data holds.
        return (replaced & 1 << item.ordinal()) != 0 || LocaleSupport.hasDateTimeItem(locale, item);
    }

    boolean hasValue(LocaleSupport.DateTimeItem item, long value) {
        return hasData(item) || LocaleSupport.hasDateTimeValue(locale, item, value);
    }

    void requireData(LocaleSupport.DateTimeItem item) {
        if (!hasData(item)) {
            LocaleSupport.requireDateTimeItem(locale, item);
        }
    }

    void requireValue(LocaleSupport.DateTimeItem item, long value) {
        if (!hasValue(item, value)) {
            LocaleSupport.requireDateTimeValue(locale, item, value);
        }
    }

    public String[] getAmPmStrings() {
        requireData(LocaleSupport.DateTimeItem.AM_PM);
        return ampms.clone();
    }

    public String[] getEras() {
        requireData(LocaleSupport.DateTimeItem.SYMBOLS_ERA_SHORT);
        return eras.clone();
    }

    public String getLocalPatternChars() {
        return localPatternChars;
    }

    public String[] getMonths() {
        requireData(LocaleSupport.DateTimeItem.SYMBOLS_MONTH_FULL);
        return months.clone();
    }

    public String[] getShortMonths() {
        requireData(LocaleSupport.DateTimeItem.MONTH_SHORT);
        return shortMonths.clone();
    }

    public String[] getShortWeekdays() {
        requireData(LocaleSupport.DateTimeItem.DAY_SHORT);
        return shortWeekdays.clone();
    }

    public String[] getWeekdays() {
        requireData(LocaleSupport.DateTimeItem.SYMBOLS_DAY_FULL);
        return weekdays.clone();
    }

    public String[][] getZoneStrings() {
        // brolgac: unless set, the rows OpenJDK 25 gives for English, from a generated table. The
        // root locale's zone names are not in this build.
        String[][] zoneStrings = this.zoneStrings;
        if (zoneStrings == null) {
            requireZoneNames(locale);
            if (isRoot(locale)) {
                throw new UnsupportedOperationException("time zone names for the root locale");
            }
            zoneStrings = ZoneStrings.rows();
        }
        String[][] clone = new String[zoneStrings.length][];
        for (int i = zoneStrings.length; --i >= 0;) {
            clone[i] = zoneStrings[i].clone();
        }
        return clone;
    }

    void requireZoneNames(Locale formatLocale) {
        if (zoneStrings != null) {
            return;
        }
        Locale missing = LocaleSupport.hasUnmatchedDateScript(locale) ? locale : formatLocale;
        if (LocaleSupport.hasUnmatchedDateScript(missing)) {
            throw LocaleSupport.missing("Time zone names for locale " + missing
                    + " need locale data, which is not in this build yet", missing);
        }
    }

    boolean usesRootZoneNames() {
        return zoneStrings == null && isRoot(locale);
    }

    /** The locale whose zone names these symbols stand for, whatever the formatter's locale is. */
    Locale zoneNameLocale() {
        return locale;
    }

    @Override
    public int hashCode() {
        int hashCode;
        // A setter takes null names, which count as nothing (fixture FormatNulls).
        hashCode = localPatternChars.hashCode();
        for (String element : ampms) {
            hashCode += Objects.hashCode(element);
        }
        for (String element : eras) {
            hashCode += Objects.hashCode(element);
        }
        for (String element : months) {
            hashCode += Objects.hashCode(element);
        }
        for (String element : shortMonths) {
            hashCode += Objects.hashCode(element);
        }
        for (String element : shortWeekdays) {
            hashCode += Objects.hashCode(element);
        }
        for (String element : weekdays) {
            hashCode += Objects.hashCode(element);
        }
        for (String[] element : zoneStrings == null ? new String[0][] : zoneStrings) {
            for (int j = 0; j < element.length; j++) {
                if (element[j] != null) {
                    hashCode += element[j].hashCode();
                }
            }
        }
        return hashCode;
    }

    public void setAmPmStrings(String[] data) {
        ampms = data.clone();
        markReplaced(LocaleSupport.DateTimeItem.AM_PM);
    }

    public void setEras(String[] data) {
        eras = data.clone();
        markReplaced(LocaleSupport.DateTimeItem.ERA_SHORT, LocaleSupport.DateTimeItem.SYMBOLS_ERA_SHORT,
                LocaleSupport.DateTimeItem.LEGACY_ERA_PARSE);
    }

    public void setLocalPatternChars(String data) {
        if (data == null) {
            throw new NullPointerException();
        }
        localPatternChars = data;
    }

    public void setMonths(String[] data) {
        months = data.clone();
        markReplaced(LocaleSupport.DateTimeItem.SYMBOLS_MONTH_FULL, LocaleSupport.DateTimeItem.LEGACY_MONTH_FULL);
    }

    public void setShortMonths(String[] data) {
        shortMonths = data.clone();
        markReplaced(LocaleSupport.DateTimeItem.MONTH_SHORT);
    }

    public void setShortWeekdays(String[] data) {
        shortWeekdays = data.clone();
        markReplaced(LocaleSupport.DateTimeItem.DAY_SHORT);
    }

    public void setWeekdays(String[] data) {
        weekdays = data.clone();
        markReplaced(LocaleSupport.DateTimeItem.SYMBOLS_DAY_FULL, LocaleSupport.DateTimeItem.LEGACY_DAY_FULL);
    }

    public void setZoneStrings(String[][] data) {
        String[][] copy = new String[data.length][];
        for (int i = data.length; --i >= 0;) {
            copy[i] = data[i].clone();
        }
        zoneStrings = copy;
    }

    public static DateFormatSymbols getInstance(Locale locale) {
        return new DateFormatSymbols(locale);
    }

    public static final DateFormatSymbols getInstance() {
        return getInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static Locale[] getAvailableLocales() {
        return Locale.getAvailableLocales();
    }
}
