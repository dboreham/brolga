/*
 *  Copyright 2015 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TDateFormat to java.text.DateFormat,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.text;

import java.util.*;
import brolga.internal.LocaleSupport;

public abstract class DateFormat extends Format {
    protected Calendar calendar;
    protected NumberFormat numberFormat;
    public final static int DEFAULT = 2;
    public final static int FULL = 0;
    public final static int LONG = 1;
    public final static int MEDIUM = 2;
    public final static int SHORT = 3;
    public final static int ERA_FIELD = 0;
    public final static int YEAR_FIELD = 1;
    public final static int MONTH_FIELD = 2;
    public final static int DATE_FIELD = 3;
    public final static int HOUR_OF_DAY1_FIELD = 4;
    public final static int HOUR_OF_DAY0_FIELD = 5;
    public final static int MINUTE_FIELD = 6;
    public final static int SECOND_FIELD = 7;
    public final static int MILLISECOND_FIELD = 8;
    public final static int DAY_OF_WEEK_FIELD = 9;
    public final static int DAY_OF_YEAR_FIELD = 10;
    public final static int DAY_OF_WEEK_IN_MONTH_FIELD = 11;
    public final static int WEEK_OF_YEAR_FIELD = 12;
    public final static int WEEK_OF_MONTH_FIELD = 13;
    public final static int AM_PM_FIELD = 14;
    public final static int HOUR1_FIELD = 15;
    public final static int HOUR0_FIELD = 16;
    public final static int TIMEZONE_FIELD = 17;

    // brolgac: a subclass sets the calendar. Making the default one here would fail under a
    // default locale whose calendar the library lacks, although the subclass replaces it.
    protected DateFormat() {
    }

    @Override
    public Object clone() {
        DateFormat clone = (DateFormat) super.clone();
        clone.calendar = (Calendar) calendar.clone();
        clone.numberFormat = (NumberFormat) numberFormat.clone();
        return clone;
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
        DateFormat dateFormat = (DateFormat) object;
        return numberFormat.equals(dateFormat.numberFormat)
                && calendar.getFirstDayOfWeek() == dateFormat.calendar.getFirstDayOfWeek()
                && calendar.getMinimalDaysInFirstWeek() == dateFormat.calendar.getMinimalDaysInFirstWeek()
                && calendar.isLenient() == dateFormat.calendar.isLenient()
                && calendar.getTimeZone().getID().equals(dateFormat.calendar.getTimeZone().getID())
                && calendar.getTimeZone().hasSameRules(dateFormat.calendar.getTimeZone());
    }

    @Override
    public final StringBuffer format(Object object, StringBuffer buffer, FieldPosition field) {
        if (object instanceof Date) {
            return format((Date) object, buffer, field);
        }
        if (object instanceof Number) {
            return format(new Date(((Number) object).longValue()), buffer, field);
        }
        throw new IllegalArgumentException("Cannot format given Object as a Date");
    }

    public final String format(Date date) {
        return format(date, new StringBuffer(), new FieldPosition(0)).toString();
    }

    public abstract StringBuffer format(Date date, StringBuffer buffer, FieldPosition field);

    public static Locale[] getAvailableLocales() {
        return Locale.getAvailableLocales();
    }

    public NumberFormat getNumberFormat() {
        return numberFormat;
    }

    public void setNumberFormat(NumberFormat format) {
        numberFormat = format;
    }

    public Calendar getCalendar() {
        return calendar;
    }

    public TimeZone getTimeZone() {
        return calendar.getTimeZone();
    }

    public void setTimeZone(TimeZone timeZone) {
        calendar.setTimeZone(timeZone);
    }

    public static DateFormat getDateInstance() {
        return getDateInstance(DEFAULT);
    }

    public static DateFormat getDateInstance(int style) {
        return getDateInstance(style, Locale.getDefault(Locale.Category.FORMAT));
    }

    public static DateFormat getDateInstance(int style, Locale locale) {
        return new SimpleDateFormat(stylePattern(DATE, checkStyle(style, "date"), locale), locale);
    }

    public static DateFormat getDateTimeInstance() {
        return getDateTimeInstance(DEFAULT, DEFAULT);
    }

    public static DateFormat getDateTimeInstance(int dateStyle, int timeStyle) {
        return getDateTimeInstance(dateStyle, timeStyle, Locale.getDefault(Locale.Category.FORMAT));
    }

    public static DateFormat getDateTimeInstance(int dateStyle, int timeStyle, Locale locale) {
        return new SimpleDateFormat(dateTimePattern(dateStyle, timeStyle, locale), locale);
    }

    static String dateTimePattern(int dateStyle, int timeStyle, Locale locale) {
        String time = stylePattern(TIME, checkStyle(timeStyle, "time"), locale);
        String date = stylePattern(DATE, checkStyle(dateStyle, "date"), locale);
        return date + (DateFormatSymbols.isRoot(locale) ? " " : ", ") + time;
    }

    public final static DateFormat getInstance() {
        return getDateTimeInstance(SHORT, SHORT);
    }

    public final static DateFormat getTimeInstance() {
        return getTimeInstance(DEFAULT);
    }

    public static DateFormat getTimeInstance(int style) {
        return getTimeInstance(style, Locale.getDefault(Locale.Category.FORMAT));
    }

    public static DateFormat getTimeInstance(int style, Locale locale) {
        return new SimpleDateFormat(stylePattern(TIME, checkStyle(style, "time"), locale), locale);
    }

    // BEGIN generated: style-patterns
    // Written by scripts/text_tables.py; do not edit.
    // CLDR 47 (Unicode License v3): main/root.xml, main/en.xml, main/en_001.xml, main/en_GB.xml,
    // supplemental/supplementalData.xml, supplemental/dayPeriods.xml
    // cldr-common-47.zip sha256 d5ee2abac64158c04884a722f8ef4830ea22b6c74aac20185be2838db8eda788
    // brolgac: the root and English style patterns, in place of TeaVM's CLDR tables. Rows are
    // the date and the time patterns, each FULL, LONG, MEDIUM, SHORT.
    private static final int DATE = 0;
    private static final int TIME = 1;
    private static final String[][] ROOT_PATTERNS = {
        {"y MMMM d, EEEE", "y MMMM d", "y MMM d", "y-MM-dd"},
        {"HH:mm:ss zzzz", "HH:mm:ss z", "HH:mm:ss", "HH:mm"},
    };
    private static final String[][] ENGLISH_PATTERNS = {
        {"EEEE, MMMM d, y", "MMMM d, y", "MMM d, y", "M/d/yy"},
        {"h:mm:ss\u202fa zzzz", "h:mm:ss\u202fa z", "h:mm:ss\u202fa", "h:mm\u202fa"},
    };
    // END generated: style-patterns

    private static int checkStyle(int style, String kind) {
        if (style < FULL || style > SHORT) {
            throw new IllegalArgumentException("Illegal " + kind + " style " + style);
        }
        return style;
    }

    private static String stylePattern(int kind, int style, Locale locale) {
        LocaleSupport.requireNoUnicodeKey(locale, "rg", "date and time formatting");
        String pattern = (DateFormatSymbols.isRoot(locale) ? ROOT_PATTERNS : ENGLISH_PATTERNS)[kind][style];
        if (!LocaleSupport.hasDateTimePattern(locale, pattern, ROOT_PATTERNS[kind][style])) {
            throw LocaleSupport.missing("date formatting data for locale " + locale, locale);
        }
        return pattern;
    }

    @Override
    public int hashCode() {
        return calendar.getFirstDayOfWeek() + calendar.getMinimalDaysInFirstWeek()
                + (calendar.isLenient() ? 1231 : 1237);
    }

    public boolean isLenient() {
        return calendar.isLenient();
    }

    public Date parse(String string) throws ParseException {
        ParsePosition position = new ParsePosition(0);
        Date date = parse(string, position);
        if (date == null) {
            throw new ParseException("Unparseable date: \"" + string + "\"", position.getErrorIndex());
        }
        return date;
    }

    public abstract Date parse(String string, ParsePosition position);

    @Override
    public Object parseObject(String string, ParsePosition position) {
        return parse(string, position);
    }

    public void setCalendar(Calendar cal) {
        calendar = cal;
    }

    public void setLenient(boolean value) {
        calendar.setLenient(value);
    }

    public static class Field extends Format.Field {
        private static HashMap<Integer, Field> table = new HashMap<>();
        public final static Field ERA = new Field("era", Calendar.ERA);
        public final static Field YEAR = new Field("year", Calendar.YEAR);
        public final static Field MONTH = new Field("month", Calendar.MONTH);
        public final static Field HOUR_OF_DAY0 = new Field("hour of day", Calendar.HOUR_OF_DAY);
        public final static Field HOUR_OF_DAY1 = new Field("hour of day 1", -1);
        public final static Field MINUTE = new Field("minute", Calendar.MINUTE);
        public final static Field SECOND = new Field("second", Calendar.SECOND);
        public final static Field MILLISECOND = new Field("millisecond", Calendar.MILLISECOND);
        public final static Field DAY_OF_WEEK = new Field("day of week", Calendar.DAY_OF_WEEK);
        public final static Field DAY_OF_MONTH = new Field("day of month", Calendar.DAY_OF_MONTH);
        public final static Field DAY_OF_YEAR = new Field("day of year", Calendar.DAY_OF_YEAR);
        public final static Field DAY_OF_WEEK_IN_MONTH = new Field("day of week in month",
                Calendar.DAY_OF_WEEK_IN_MONTH);
        public final static Field WEEK_OF_YEAR = new Field("week of year", Calendar.WEEK_OF_YEAR);
        public final static Field WEEK_OF_MONTH = new Field("week of month", Calendar.WEEK_OF_MONTH);
        public final static Field AM_PM = new Field("am pm", Calendar.AM_PM);
        public final static Field HOUR0 = new Field("hour", Calendar.HOUR);
        public final static Field HOUR1 = new Field("hour 1", -1);
        public final static Field TIME_ZONE = new Field("time zone", -1);
        private int calendarField = -1;

        @SuppressWarnings("this-escape")
        protected Field(String fieldName, int calendarField) {
            super(fieldName);
            this.calendarField = calendarField;
            if (calendarField != -1 && table.get(calendarField) == null) {
                table.put(calendarField, this);
            }
        }

        public int getCalendarField() {
            return calendarField;
        }

        public static Field ofCalendarField(int calendarField) {
            if (calendarField < 0 || calendarField >= Calendar.FIELD_COUNT) {
                throw new IllegalArgumentException();
            }

            return table.get(calendarField);
        }
    }
}
