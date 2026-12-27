package java.util;

import java.io.Serializable;
import java.text.DateFormat;
import java.text.Format;
import java.time.Instant;

/**
 * An instant, in milliseconds since 1970-01-01T00:00Z. The deprecated field methods,
 * {@link #toString} and {@link #getTimezoneOffset} read it in the default time zone and in
 * {@link LegacyCalendar}. Years are astronomical going in, through the constructors and
 * {@link #setYear}, and era years coming out, through {@link #getYear} and the strings, as on the
 * JDK by probe (tests/fixtures/UtilDates.java). {@code toLocaleString} is not here.
 */
public class Date implements Serializable, Cloneable, Comparable<Date> {
    private static final String[] DAYS = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
    private static final String[] MONTHS = {
        "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
    };

    /*
     * What parse has read, by position. A year that is UNSET and a month or other field below zero
     * have not been read.
     */
    private static final int YEAR = 0;
    private static final int MONTH = 1;
    private static final int DAY = 2;
    private static final int HOUR = 3;
    private static final int MINUTE = 4;
    private static final int SECOND = 5;
    /** Minutes west of UTC, which are zero until a zone or an offset is read. */
    private static final int ZONE_WEST = 6;
    /** Not zero once a zone or an offset is read. */
    private static final int ZONED = 7;
    private static final int UNSET = Integer.MIN_VALUE;

    private long time;

    public Date() {
        this(System.currentTimeMillis());
    }

    public Date(long date) {
        time = date;
    }

    @Deprecated
    public Date(int year, int month, int date) {
        this(year, month, date, 0, 0, 0);
    }

    @Deprecated
    public Date(int year, int month, int date, int hrs, int min) {
        this(year, month, date, hrs, min, 0);
    }

    @Deprecated
    public Date(int year, int month, int date, int hrs, int min, int sec) {
        time = TimeZone.defaultRef().localToUtc(LegacyCalendar.localMillis(year + 1900L, month, date, hrs, min, sec, 0));
    }

    /** Reads the time as {@link #parse} does. */
    @Deprecated
    public Date(String s) {
        this(parse(s));
    }

    /** What {@code %t} reads a {@code Date} through. */
    Calendar __jrtCalendar() {
        return Calendar.__jrtOfMillis(getTime());
    }

    @Override
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    /**
     * The milliseconds of a date and time in the syntax the JDK's Javadoc describes, left to right.
     * A number is a year, an hour, a minute, a second, a month, a day of the month or a zone offset
     * by what follows it and what has been read. A word of two letters or more is the start of a
     * month or weekday name (the later month where two start alike), of a zone name, or
     * {@code am} or {@code pm}. Text in parentheses is skipped. Any other character that the Javadoc
     * does not allow, or a date it cannot complete, is an IllegalArgumentException. What the Javadoc
     * leaves open follows probes of the JDK (fixture DateParsing).
     */
    @Deprecated
    public static long parse(String s) {
        if (s == null) {
            throw malformed();
        }
        int[] read = {UNSET, -1, -1, -1, -1, -1, 0, 0};
        // The last of + - : / since a number or a word.
        char mark = 0;
        for (int at = 0, end; at < s.length(); at = end) {
            char c = s.charAt(at);
            end = at + 1;
            if (isAsciiDigit(c)) {
                // By probe, a number too long for an int keeps its low 32 bits.
                int number = c - '0';
                while (end < s.length() && isAsciiDigit(s.charAt(end))) {
                    number = number * 10 + (s.charAt(end++) - '0');
                }
                if (mark == '+' || mark == '-' && read[YEAR] != UNSET) {
                    takeOffset(read, mark, number);
                } else {
                    takeNumber(read, number, end < s.length() ? s.charAt(end) : ' ');
                }
                mark = 0;
            } else if (isAsciiLetter(c)) {
                while (end < s.length() && isAsciiLetter(s.charAt(end))) {
                    end++;
                }
                takeWord(read, s.substring(at, end));
                mark = 0;
            } else if (c == '+' || c == '-' || c == ':' || c == '/') {
                mark = c;
            } else if (c == '(') {
                end = afterComment(s, at);
            } else if (c > ' ' && c != ',') {
                throw malformed();
            }
        }
        return timeOf(read);
    }

    /** The index after the parenthesis that closes the one at {@code open}, or the length if none does. */
    private static int afterComment(String s, int open) {
        int depth = 0;
        int at = open;
        do {
            char c = s.charAt(at++);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            }
        } while (depth > 0 && at < s.length());
        return at;
    }

    /** A signed number: hours below 24, and otherwise hours and minutes run together. */
    private static void takeOffset(int[] read, char sign, int number) {
        if (read[ZONE_WEST] != 0) {
            throw malformed();
        }
        int minutes = number < 24 ? number * 60 : number / 100 * 60 + number % 100;
        read[ZONE_WEST] = sign == '-' ? minutes : -minutes;
        read[ZONED] = 1;
    }

    /** Gives an unsigned number, or one signed before there is a year, to the field it stands for. */
    private static void takeNumber(int[] read, int number, char next) {
        if (number >= 70) {
            // Too large for any field but the year.
            if (read[YEAR] != UNSET || next > ' ' && next != ',' && next != '/') {
                throw malformed();
            }
            read[YEAR] = number;
            return;
        }
        int field = switch (next) {
            case ':' -> read[HOUR] < 0 ? HOUR : MINUTE;
            case '/' -> read[MONTH] < 0 ? MONTH : DAY;
            default -> {
                if (next > ' ' && next != ',' && next != '-') {
                    throw malformed();
                }
                yield fieldOfBareNumber(read);
            }
        };
        if (field == YEAR) {
            read[YEAR] = number;
        } else if (read[field] >= 0) {
            throw malformed();
        } else {
            // By probe, these fields keep the low eight bits, signed. Only a number too long for
            // an int gets here with more.
            read[field] = (byte) (field == MONTH ? number - 1 : number);
        }
    }

    /** The field for a number below 70 that no colon or slash follows. */
    private static int fieldOfBareNumber(int[] read) {
        if (read[HOUR] >= 0 && read[MINUTE] < 0) {
            return MINUTE;
        }
        if (read[MINUTE] >= 0 && read[SECOND] < 0) {
            return SECOND;
        }
        return read[YEAR] == UNSET && read[MONTH] >= 0 && read[DAY] >= 0 ? YEAR : DAY;
    }

    private static void takeWord(int[] read, String word) {
        if (word.length() < 2) {
            throw malformed();
        }
        boolean pm = word.equalsIgnoreCase("pm");
        if (pm || word.equalsIgnoreCase("am")) {
            if (read[HOUR] < 1 || read[HOUR] > 12) {
                throw malformed();
            }
            read[HOUR] = read[HOUR] % 12 + (pm ? 12 : 0);
        } else if (namesPrefix(WEEKDAYS, word) < 0) {
            int month = namesPrefix(MONTH_NAMES, word);
            if (month < 0) {
                int zone = namesPrefix(ZONE_NAMES, word);
                if (zone < 0) {
                    throw malformed();
                }
                read[ZONE_WEST] = ZONE_MINUTES_WEST[zone];
                read[ZONED] = 1;
            } else if (read[MONTH] >= 0) {
                throw malformed();
            } else {
                read[MONTH] = month;
            }
        }
    }

    /** The instant of what was read, in the default zone if no zone was. */
    private static long timeOf(int[] read) {
        int year = read[YEAR];
        if (year == UNSET || read[MONTH] < 0 || read[DAY] < 0) {
            throw malformed();
        }
        if (year < 100) {
            year += centuryOfAbbreviatedYears(year);
        }
        long timeOfDay = Math.max(read[HOUR], 0) * 3_600_000L + Math.max(read[MINUTE], 0) * 60_000L
                + Math.max(read[SECOND], 0) * 1000L;
        // By probe, the year alone picks the calendar: Julian before 1582, Gregorian from it on.
        // Also by probe, a month past December carries into the year in int arithmetic.
        long local = LegacyCalendar.localMillis(year + read[MONTH] / 12, read[MONTH] % 12, read[DAY], timeOfDay,
                year < 1582 ? Long.MAX_VALUE : Long.MIN_VALUE);
        if (read[ZONED] == 0) {
            return TimeZone.defaultRef().localToUtc(local);
        }
        // In int arithmetic, which by probe is how a huge offset comes out.
        return local + read[ZONE_WEST] * 60_000;
    }

    private static final String[] WEEKDAYS = {"sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"};
    private static final String[] MONTH_NAMES = {
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october",
        "november", "december",
    };
    private static final String[] ZONE_NAMES = {"gmt", "ut", "utc", "est", "edt", "cst", "cdt", "mst", "mdt", "pst", "pdt"};
    private static final int[] ZONE_MINUTES_WEST = {0, 0, 0, 300, 240, 360, 300, 420, 360, 480, 420};

    private static IllegalArgumentException malformed() {
        return new IllegalArgumentException();
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isAsciiLetter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    /** The last name that starts with {@code word} in any case, or -1. The word is ASCII letters. */
    private static int namesPrefix(String[] names, String word) {
        for (int i = names.length - 1; i >= 0; i--) {
            if (names[i].regionMatches(true, 0, word, 0, word.length())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The century to add to a year below 100: the one in which it falls within 80 years before and
     * 19 years after the current year.
     */
    private static int centuryOfAbbreviatedYears(int year) {
        long currentYear = LegacyCalendar.fields(Math.floorDiv(System.currentTimeMillis(), LegacyCalendar.DAY))[0];
        long earliest = currentYear - 80;
        long century = Math.floorDiv(earliest, 100L) * 100;
        return (int) (century + year < earliest ? century + 100 : century);
    }

    @Deprecated
    public static long UTC(int year, int month, int date, int hrs, int min, int sec) {
        return LegacyCalendar.localMillis(year + 1900L, month, date, hrs, min, sec, 0);
    }

    /**
     * The local fields in the default zone: astronomical year, month, day of month, day of week
     * from Sunday, hours, minutes, seconds and milliseconds.
     */
    private long[] fields() {
        return fieldsAt(TimeZone.defaultRef().getOffset(time));
    }

    private long[] fieldsAt(int offset) {
        long epochDay = Math.floorDiv(time, LegacyCalendar.DAY);
        long ofDay = Math.floorMod(time, LegacyCalendar.DAY) + offset;
        epochDay += Math.floorDiv(ofDay, LegacyCalendar.DAY);
        ofDay = Math.floorMod(ofDay, LegacyCalendar.DAY);
        long[] date = LegacyCalendar.fields(epochDay);
        return new long[] {
            date[0], date[1], date[2], Math.floorMod(epochDay + 4, 7L),
            ofDay / 3_600_000, ofDay / 60_000 % 60, ofDay / 1000 % 60, ofDay % 1000,
        };
    }

    /** Sets the time from local fields in the default zone, one of them replaced. */
    private void set(int field, long value) {
        long[] f = fields();
        f[field] = value;
        time = TimeZone.defaultRef().localToUtc(LegacyCalendar.localMillis(f[0], f[1], f[2], f[4], f[5], f[6], f[7]));
    }

    private static long eraYear(long year) {
        return year >= 1 ? year : 1 - year;
    }

    @Deprecated
    public int getYear() {
        return (int) (eraYear(fields()[0]) - 1900);
    }

    @Deprecated
    public void setYear(int year) {
        set(0, year + 1900L);
    }

    @Deprecated
    public int getMonth() {
        return (int) fields()[1];
    }

    @Deprecated
    public void setMonth(int month) {
        set(1, month);
    }

    @Deprecated
    public int getDate() {
        return (int) fields()[2];
    }

    @Deprecated
    public void setDate(int date) {
        set(2, date);
    }

    @Deprecated
    public int getDay() {
        return (int) fields()[3];
    }

    @Deprecated
    public int getHours() {
        return (int) fields()[4];
    }

    @Deprecated
    public void setHours(int hours) {
        set(4, hours);
    }

    @Deprecated
    public int getMinutes() {
        return (int) fields()[5];
    }

    @Deprecated
    public void setMinutes(int minutes) {
        set(5, minutes);
    }

    @Deprecated
    public int getSeconds() {
        return (int) fields()[6];
    }

    @Deprecated
    public void setSeconds(int seconds) {
        set(6, seconds);
    }

    public long getTime() {
        return time;
    }

    public void setTime(long time) {
        this.time = time;
    }

    public boolean before(Date when) {
        return getTime() < when.getTime();
    }

    public boolean after(Date when) {
        return getTime() > when.getTime();
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Date date && getTime() == date.getTime();
    }

    @Override
    public int compareTo(Date anotherDate) {
        return Long.compare(getTime(), anotherDate.getTime());
    }

    @Override
    public int hashCode() {
        long t = getTime();
        return (int) t ^ (int) (t >>> 32);
    }

    /** {@code EEE MMM dd HH:mm:ss zzz yyyy}, the zone's short US English name and the era year. */
    @Override
    public String toString() {
        TimeZone zone = TimeZone.defaultRef();
        int offset = zone.getOffset(time);
        long[] f = fieldsAt(offset);
        StringBuilder s = new StringBuilder(28).append(DAYS[(int) f[3]]).append(' ').append(MONTHS[(int) f[1]]).append(' ');
        twoDigits(s, f[2]).append(' ');
        time(s, f).append(' ');
        s.append(zone.__jrtShortName(this, offset));
        return s.append(' ').append(eraYear(f[0])).toString();
    }

    /** {@code d MMM yyyy HH:mm:ss 'GMT'} in UTC, with the era year. */
    @Deprecated
    public String toGMTString() {
        long[] f = fieldsAt(0);
        StringBuilder s = new StringBuilder(24).append(f[2]).append(' ').append(MONTHS[(int) f[1]]).append(' ');
        s.append(eraYear(f[0])).append(' ');
        return time(s, f).append(" GMT").toString();
    }

    private static StringBuilder time(StringBuilder s, long[] f) {
        twoDigits(s, f[4]).append(':');
        twoDigits(s, f[5]).append(':');
        return twoDigits(s, f[6]);
    }

    private static StringBuilder twoDigits(StringBuilder s, long value) {
        return s.append((char) ('0' + value / 10)).append((char) ('0' + value % 10));
    }

    /** Minutes to add to local time for UTC, truncated toward zero. */
    @Deprecated
    public int getTimezoneOffset() {
        return -(TimeZone.defaultRef().getOffset(time) / 60_000);
    }

    /** IllegalArgumentException wrapping the ArithmeticException when the milliseconds overflow. */
    public static Date from(Instant instant) {
        try {
            return new Date(instant.toEpochMilli());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(e);
        }
    }

    public Instant toInstant() {
        return Instant.ofEpochMilli(getTime());
    }

    /**
     * The format {@code MessageFormat} gives a date in an element that names none, as its API
     * docs say. MessageFormat calls it on the argument, so date formatting is linked only into a
     * program that makes a {@code Date}.
     */
    public Format __jrtMessageFormat(Locale locale) {
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale);
    }

    /** A plain date of this one's time. MessageFormat calls it for a log message's argument. */
    public Date __jrtCopy() {
        return new Date(getTime());
    }
}
