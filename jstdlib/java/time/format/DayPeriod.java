package java.time.format;

import java.time.LocalTime;
import java.util.Locale;
import brolga.internal.LocaleSupport;

/**
 * A flexible day period of a locale, such as "in the afternoon": the minutes of the day from a
 * start up to an end, or one minute for midnight and noon. English also has AM and PM, which it
 * parses and does not print.
 */
final class DayPeriod {
    // BEGIN generated: day-periods
    // Written by scripts/text_tables.py; do not edit.
    // CLDR 47 (Unicode License v3): main/root.xml, main/en.xml, main/en_001.xml, main/en_GB.xml,
    // supplemental/supplementalData.xml, supplemental/dayPeriods.xml
    // cldr-common-47.zip sha256 d5ee2abac64158c04884a722f8ef4830ea22b6c74aac20185be2838db8eda788
    // Periods in the order midnight, noon, morning, afternoon, evening, night, AM, PM. A period
    // covers the minutes from its start up to its end; midnight and noon cover one minute.
    private static final int[] ENGLISH_STARTS = {0, 720, 0, 720, 1080, 1260, 0, 720};
    private static final int[] ENGLISH_ENDS = {0, 720, 720, 1080, 1260, 1440, 720, 1440};
    private static final int[] ROOT_STARTS = {0, 720};
    private static final int[] ROOT_ENDS = {720, 1440};
    // Names by width: abbreviated, narrow, wide, each in the order of the periods.
    private static final String[][] ENGLISH_NAMES = {
        {"midnight", "noon", "in the morning", "in the afternoon", "in the evening", "at night", "AM", "PM"},
        {"mi", "n", "in the morning", "in the afternoon", "in the evening", "at night", "a", "p"},
        {"midnight", "noon", "in the morning", "in the afternoon", "in the evening", "at night", "AM", "PM"},
    };
    private static final String[][] BRITISH_NAMES = {
        {"midnight", "noon", "in the morning", "in the afternoon", "in the evening", "at night", "am", "pm"},
        {"mi", "n", "in the morning", "in the afternoon", "in the evening", "at night", "am", "pm"},
        {"midnight", "noon", "in the morning", "in the afternoon", "in the evening", "at night", "am", "pm"},
    };
    private static final String[][] ROOT_NAMES = {
        {"AM", "PM"},
        {"AM", "PM"},
        {"AM", "PM"},
    };
    // END generated: day-periods

    private static final DayPeriod[] ENGLISH = periods(ENGLISH_STARTS, ENGLISH_ENDS);
    private static final DayPeriod[] ROOT = periods(ROOT_STARTS, ROOT_ENDS);

    /** English periods that formatting uses; AM and PM follow them. */
    private static final int ENGLISH_FLEXIBLE = 6;

    private final int index;
    private final int start;
    private final int end;
    private final boolean english;

    private DayPeriod(int index, int start, int end, boolean english) {
        this.index = index;
        this.start = start;
        this.end = end;
        this.english = english;
    }

    private static DayPeriod[] periods(int[] starts, int[] ends) {
        DayPeriod[] periods = new DayPeriod[starts.length];
        for (int i = 0; i < periods.length; i++) {
            periods[i] = new DayPeriod(i, starts[i], ends[i], starts == ENGLISH_STARTS);
        }
        return periods;
    }

    private static DayPeriod[] all(Locale locale) {
        if (!SimpleDateTimeTextProvider.hasProbedText(locale)) {
            throw LocaleSupport.missing("Day period text for locale " + locale
                    + " needs locale data, which is not in this build yet", locale);
        }
        return locale.getLanguage().isEmpty() ? ROOT : ENGLISH;
    }

    /** The period that holds a minute of the day in the locale, which is never AM or PM in English. */
    static DayPeriod ofMinute(Locale locale, long minuteOfDay) {
        DayPeriod[] all = all(locale);
        int count = all == ENGLISH ? ENGLISH_FLEXIBLE : all.length;
        for (int i = 0; i < count; i++) {
            if (all[i].start == all[i].end && all[i].start == minuteOfDay) {
                return all[i];
            }
        }
        for (int i = 0; i < count; i++) {
            if (all[i].start != all[i].end && all[i].includes(minuteOfDay)) {
                return all[i];
            }
        }
        throw new IllegalStateException("no day period holds minute " + minuteOfDay);
    }

    /** Every period the locale parses. */
    static DayPeriod[] parsable(Locale locale) {
        return all(locale);
    }

    boolean includes(long minuteOfDay) {
        if (start == end) {
            // Midnight is both ends of the day, 00:00 and 24:00, as appendDayPeriodText documents.
            return minuteOfDay == start || start == 0 && minuteOfDay == 1440;
        }
        return start < end ? minuteOfDay >= start && minuteOfDay < end : minuteOfDay >= start || minuteOfDay < end;
    }

    /** The middle of the period, which a parse with no clock field resolves to. */
    LocalTime midpoint() {
        int length = start == end ? 0 : Math.floorMod(end - start, 1440);
        if (start != end && length == 0) {
            length = 1440;
        }
        int minute = (start + length / 2) % 1440;
        return LocalTime.of(minute / 60, minute % 60);
    }

    String text(TextStyle style, Locale locale) {
        if (!hasText(style, locale)) {
            throw LocaleSupport.missing("Day period text for locale " + locale
                    + " needs locale data, which is not in this build yet", locale);
        }
        int width = switch (style) {
            case SHORT, SHORT_STANDALONE -> 0;
            case NARROW, NARROW_STANDALONE -> 1;
            case FULL, FULL_STANDALONE -> 2;
        };
        if (!english) {
            return ROOT_NAMES[width][index];
        }
        return (locale.getCountry().equals("GB") ? BRITISH_NAMES : ENGLISH_NAMES)[width][index];
    }

    boolean hasText(TextStyle style, Locale locale) {
        boolean narrow = style == TextStyle.NARROW || style == TextStyle.NARROW_STANDALONE;
        return LocaleSupport.hasDayPeriodText(locale, narrow, english && index >= ENGLISH_FLEXIBLE);
    }

    @Override
    public String toString() {
        return "DayPeriod(" + clock(start) + (start == end ? "" : "-" + clock(end)) + ")";
    }

    private static String clock(int minute) {
        return (minute / 60 < 10 ? "0" : "") + minute / 60 + (minute % 60 < 10 ? ":0" : ":") + minute % 60;
    }
}
