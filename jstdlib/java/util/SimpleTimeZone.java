package java.util;

/**
 * A zone with a raw offset and at most one daylight saving period a year, given by a start rule and
 * an end rule. Each rule names a month, a day (a day of the month, the nth weekday of the month
 * counted from either end, or the first or last weekday on or after or before a day) and a time in
 * wall, standard or UTC terms. The rules come from the Javadoc and from probes of the JDK
 * (tests/fixtures/SimpleTimeZones.java). Dates are read in the proleptic Gregorian calendar.
 */
public class SimpleTimeZone extends TimeZone {
    public static final int WALL_TIME = 0;
    public static final int STANDARD_TIME = 1;
    public static final int UTC_TIME = 2;

    private static final long DAY = LegacyCalendar.DAY;
    private static final int DEFAULT_SAVINGS = 3_600_000;

    /** How a decoded rule picks its day. */
    private static final int NO_RULE = 0;
    private static final int DAY_OF_MONTH = 1;
    private static final int DAY_OF_WEEK_IN_MONTH = 2;
    private static final int DAY_OF_WEEK_GE_DAY_OF_MONTH = 3;
    private static final int DAY_OF_WEEK_LE_DAY_OF_MONTH = 4;

    /** Month lengths that decide which days a rule may name, with February at 28. */
    private static final int[] MONTH_LENGTHS = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};

    private int rawOffset;
    private int startYear;
    /** Set by the constructors after {@code setID}: by probe, a subclass sees 0 there. */
    private int dstSavings;
    private boolean useDaylight;

    private int startMonth;
    private int startDay;
    private int startDayOfWeek;
    private int startTime;
    private int startTimeMode;
    private int startMode;

    private int endMonth;
    private int endDay;
    private int endDayOfWeek;
    private int endTime;
    private int endTimeMode;
    private int endMode;

    @SuppressWarnings("this-escape")
    public SimpleTimeZone(int rawOffset, String ID) {
        this.rawOffset = rawOffset;
        setID(ID);
        dstSavings = DEFAULT_SAVINGS;
    }

    public SimpleTimeZone(int rawOffset, String ID, int startMonth, int startDay, int startDayOfWeek, int startTime,
            int endMonth, int endDay, int endDayOfWeek, int endTime) {
        this(rawOffset, ID, startMonth, startDay, startDayOfWeek, startTime, WALL_TIME, endMonth, endDay, endDayOfWeek,
                endTime, WALL_TIME, DEFAULT_SAVINGS);
    }

    public SimpleTimeZone(int rawOffset, String ID, int startMonth, int startDay, int startDayOfWeek, int startTime,
            int endMonth, int endDay, int endDayOfWeek, int endTime, int dstSavings) {
        this(rawOffset, ID, startMonth, startDay, startDayOfWeek, startTime, WALL_TIME, endMonth, endDay, endDayOfWeek,
                endTime, WALL_TIME, dstSavings);
    }

    @SuppressWarnings("this-escape")
    public SimpleTimeZone(int rawOffset, String ID, int startMonth, int startDay, int startDayOfWeek, int startTime,
            int startTimeMode, int endMonth, int endDay, int endDayOfWeek, int endTime, int endTimeMode,
            int dstSavings) {
        // The order is that of ZonePartialProbe, a subclass that keeps itself in setID and looks
        // after the constructor threw (cases in tests/fixtures/SimpleTimeZones.java): the name
        // before any field, then every value as given, and only then the checks.
        setID(ID);
        this.rawOffset = rawOffset;
        this.startMonth = startMonth;
        this.startDay = startDay;
        this.startDayOfWeek = startDayOfWeek;
        this.startTime = startTime;
        this.startTimeMode = startTimeMode;
        this.endMonth = endMonth;
        this.endDay = endDay;
        this.endDayOfWeek = endDayOfWeek;
        this.endTime = endTime;
        this.endTimeMode = endTimeMode;
        this.dstSavings = dstSavings;
        // The start rule, the end rule and the saving are checked in that order. The time modes
        // are not: by probe a value that names no mode is kept, whatever the Javadoc says.
        decodeStart();
        decodeEnd();
        if (dstSavings <= 0) {
            throw new IllegalArgumentException("Illegal daylight saving value: " + dstSavings);
        }
        refuseStartAtYearEnd("SimpleTimeZone constructor");
        refuseEndAtYearEnd("SimpleTimeZone constructor");
    }

    public void setStartYear(int year) {
        startYear = year;
    }

    public void setStartRule(int startMonth, int startDay, int startDayOfWeek, int startTime) {
        this.startMonth = startMonth;
        this.startDay = startDay;
        this.startDayOfWeek = startDayOfWeek;
        this.startTime = startTime;
        startTimeMode = WALL_TIME;
        decodeStart();
        refuseStartAtYearEnd("SimpleTimeZone.setStartRule");
    }

    public void setStartRule(int startMonth, int startDay, int startTime) {
        setStartRule(startMonth, startDay, 0, startTime);
    }

    public void setStartRule(int startMonth, int startDay, int startDayOfWeek, int startTime, boolean after) {
        setStartRule(startMonth, after ? startDay : -startDay, -startDayOfWeek, startTime);
    }

    public void setEndRule(int endMonth, int endDay, int endDayOfWeek, int endTime) {
        this.endMonth = endMonth;
        this.endDay = endDay;
        this.endDayOfWeek = endDayOfWeek;
        this.endTime = endTime;
        endTimeMode = WALL_TIME;
        decodeEnd();
        refuseEndAtYearEnd("SimpleTimeZone.setEndRule");
    }

    public void setEndRule(int endMonth, int endDay, int endTime) {
        setEndRule(endMonth, endDay, 0, endTime);
    }

    public void setEndRule(int endMonth, int endDay, int endDayOfWeek, int endTime, boolean after) {
        setEndRule(endMonth, after ? endDay : -endDay, -endDayOfWeek, endTime);
    }

    /** The offset at an instant: raw, plus the saving inside the daylight saving period. */
    @Override
    public int getOffset(long date) {
        return offsetAtStandardLocal(date + rawOffset);
    }

    @Override
    public int getOffset(int era, int year, int month, int day, int dayOfWeek, int milliseconds) {
        if (era != GregorianCalendar.BC && era != GregorianCalendar.AD) {
            throw new IllegalArgumentException("Illegal era " + era);
        }
        return offsetAtStandardLocal(fieldsToMillis(era, year, month, day, dayOfWeek, milliseconds));
    }

    /**
     * Reads the local time as standard time to pick the offset, so a time in the gap before the
     * start takes the daylight offset, as the JDK does for zones that give offsets by field.
     */
    @Override
    long localToUtc(long local) {
        return local - offsetAtStandardLocal(local);
    }

    @Override
    public int getRawOffset() {
        return rawOffset;
    }

    @Override
    public void setRawOffset(int offsetMillis) {
        rawOffset = offsetMillis;
    }

    public void setDSTSavings(int millisSavedDuringDaylightTime) {
        if (millisSavedDuringDaylightTime <= 0) {
            throw new IllegalArgumentException("Illegal daylight saving value: " + millisSavedDuringDaylightTime);
        }
        dstSavings = millisSavedDuringDaylightTime;
    }

    @Override
    public int getDSTSavings() {
        return useDaylight ? dstSavings : 0;
    }

    @Override
    public boolean useDaylightTime() {
        return useDaylight;
    }

    @Override
    public boolean observesDaylightTime() {
        return useDaylight;
    }

    @Override
    public boolean inDaylightTime(Date date) {
        return getOffset(date.getTime()) != rawOffset;
    }

    /** By probe, two rules that always pick the same days in other terms are not the same rules. */
    @Override
    public boolean hasSameRules(TimeZone other) {
        return other instanceof SimpleTimeZone that && Arrays.equals(offsetRules(), that.offsetRules());
    }

    /**
     * What sets this zone's offsets, as numbers. Without daylight saving time that is the raw offset
     * alone, and by probe whatever is left of a rule, a saving or a start year does not count.
     */
    private int[] offsetRules() {
        if (!useDaylight) {
            return new int[] {rawOffset};
        }
        return new int[] {rawOffset, dstSavings, startYear,
                startMode, startMonth, startDay, startDayOfWeek, startTime, startTimeMode,
                endMode, endMonth, endDay, endDayOfWeek, endTime, endTimeMode};
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof SimpleTimeZone that && getID().equals(that.getID()) && hasSameRules(that);
    }

    /**
     * A base-31 polynomial over the ID, the raw offset, whether there is daylight saving time and,
     * if there is, the days and times of the two rules: the JDK's numbers, by probe. The modes, the
     * saving and the start year are left out, and equal zones still hash alike.
     */
    @Override
    public int hashCode() {
        int hash = 31 * (31 * getID().hashCode() + rawOffset) + Boolean.hashCode(useDaylight);
        if (useDaylight) {
            hash = 31 * (31 * (31 * (31 * hash + startMonth) + startDay) + startDayOfWeek) + startTime;
            hash = 31 * (31 * (31 * (31 * hash + endMonth) + endDay) + endDayOfWeek) + endTime;
        }
        return hash;
    }

    @Override
    public String toString() {
        return getClass().getName() + "[id=" + getID() + ",offset=" + rawOffset + ",dstSavings=" + dstSavings
                + ",useDaylight=" + useDaylight + ",startYear=" + startYear
                + ",startMode=" + startMode + ",startMonth=" + startMonth + ",startDay=" + startDay
                + ",startDayOfWeek=" + startDayOfWeek + ",startTime=" + startTime + ",startTimeMode=" + startTimeMode
                + ",endMode=" + endMode + ",endMonth=" + endMonth + ",endDay=" + endDay
                + ",endDayOfWeek=" + endDayOfWeek + ",endTime=" + endTime + ",endTimeMode=" + endTimeMode + "]";
    }

    /**
     * The offset for a time on this zone's standard clock. Daylight saving time holds from the latest
     * start or end at or before the time, among those of the clock's year and the years on each
     * side, so a period that a time of day carries over the year end still counts. When a start and
     * an end coincide, the start wins.
     */
    private int offsetAtStandardLocal(long local) {
        if (!useDaylight) {
            return rawOffset;
        }
        long year = LegacyCalendar.fields(Math.floorDiv(local, DAY), Long.MIN_VALUE)[0];
        long latest = Long.MIN_VALUE;
        boolean startIsLatest = false;
        for (long y = Math.max(year - 1, startYear); y <= year + 1; y++) {
            long end = ruleDay(y, endMonth, endDay, endDayOfWeek, endMode) * DAY + endTime
                    + (endTimeMode == UTC_TIME ? rawOffset : endTimeMode == WALL_TIME ? -dstSavings : 0);
            if (end <= local && (end > latest || latest == Long.MIN_VALUE)) {
                latest = end;
                startIsLatest = false;
            }
            long start = ruleDay(y, startMonth, startDay, startDayOfWeek, startMode) * DAY + startTime
                    + (startTimeMode == UTC_TIME ? rawOffset : 0);
            if (start <= local && start >= latest) {
                latest = start;
                startIsLatest = true;
            }
        }
        return startIsLatest ? rawOffset + dstSavings : rawOffset;
    }

    /** The epoch day a rule names in a year. */
    private static long ruleDay(long year, int month, int day, int dayOfWeek, int mode) {
        long first = LegacyCalendar.gregorianDay(year, month + 1);
        switch (mode) {
            // A rule refused before its form was read has none, and getOffset still answers. By probe
            // the JVM then takes the month's first day for a start rule (fixture SimpleTimeZones).
            case 0:
                return first;
            case DAY_OF_MONTH:
                return first + day - 1;
            case DAY_OF_WEEK_IN_MONTH:
                if (day > 0) {
                    long start = first + day * 7L - 7;
                    return start + Math.floorMod(dayOfWeek - LegacyCalendar.dayOfWeek(start), 7);
                } else {
                    long last = first + LegacyCalendar.gregorianMonthLength(year, month) - 1 + (day + 1) * 7L;
                    return last - Math.floorMod(LegacyCalendar.dayOfWeek(last) - dayOfWeek, 7);
                }
            case DAY_OF_WEEK_GE_DAY_OF_MONTH: {
                long from = first + day - 1;
                return from + Math.floorMod(dayOfWeek - LegacyCalendar.dayOfWeek(from), 7);
            }
            case DAY_OF_WEEK_LE_DAY_OF_MONTH: {
                long from = first + day - 1;
                return from - Math.floorMod(LegacyCalendar.dayOfWeek(from) - dayOfWeek, 7);
            }
            default:
                throw new IllegalStateException("rule mode " + mode);
        }
    }

    /**
     * Checks the start rule and turns its day and weekday into a mode, a positive weekday and, for a
     * weekday on or before a day, a positive day. A rule whose day is 0 is not checked, and turns
     * daylight saving time off. By probe, a rule that fails a check stays as far decoded as it got.
     */
    private void decodeStart() {
        useDaylight = startDay != 0 && endDay != 0;
        if (startDay != 0) {
            checkClock("start", startMonth, startTime);
            startMode = modeOf(startDay, startDayOfWeek);
            startDay = startMode == DAY_OF_WEEK_LE_DAY_OF_MONTH ? -startDay : startDay;
            startDayOfWeek = Math.abs(startDayOfWeek);
            checkDay("start", startMode, startMonth, startDay, startDayOfWeek);
        }
    }

    /** Checks the end rule as {@link #decodeStart} does the start rule. */
    private void decodeEnd() {
        useDaylight = startDay != 0 && endDay != 0;
        if (endDay != 0) {
            checkClock("end", endMonth, endTime);
            endMode = modeOf(endDay, endDayOfWeek);
            endDay = endMode == DAY_OF_WEEK_LE_DAY_OF_MONTH ? -endDay : endDay;
            endDayOfWeek = Math.abs(endDayOfWeek);
            checkDay("end", endMode, endMonth, endDay, endDayOfWeek);
        }
    }

    /**
     * Which of the four forms in the class description the signs of a rule's day and weekday
     * name. Once it is known, the weekday's sign is dropped, and so is the day's for a weekday
     * on or before a day; any other negative day is left for the range check.
     */
    private static int modeOf(int day, int dayOfWeek) {
        if (dayOfWeek == 0) {
            return DAY_OF_MONTH;
        }
        if (dayOfWeek > 0) {
            return DAY_OF_WEEK_IN_MONTH;
        }
        return day > 0 ? DAY_OF_WEEK_GE_DAY_OF_MONTH : DAY_OF_WEEK_LE_DAY_OF_MONTH;
    }

    private void refuseStartAtYearEnd(String call) {
        if (startDay != 0) {
            refuseYearEnd(call, "start", startMode, startMonth, startDay);
        }
    }

    private void refuseEndAtYearEnd(String call) {
        if (endDay != 0) {
            refuseYearEnd(call, "end", endMode, endMonth, endDay);
        }
    }

    /**
     * Throws for a rule whose day can fall in the next or the previous year: a weekday on or after a
     * day from 26 December, the fifth weekday of December, a weekday on or before a day up to 6
     * January, or the fifth weekday from the end of January. OpenJDK's daylight saving period for
     * such a rule follows no documented rule.
     */
    private static void refuseYearEnd(String call, String which, int mode, int month, int day) {
        boolean crosses = switch (mode) {
            case DAY_OF_WEEK_IN_MONTH -> day == 5 && month == 11 || day == -5 && month == 0;
            case DAY_OF_WEEK_GE_DAY_OF_MONTH -> month == 11 && day > 25;
            case DAY_OF_WEEK_LE_DAY_OF_MONTH -> month == 0 && day < 7;
            default -> false;
        };
        if (crosses) {
            throw new UnsupportedOperationException(call + ": a " + which + " rule that can fall in the next or the "
                    + "previous year is not in this build, because OpenJDK's daylight saving period for it follows "
                    + "no documented rule");
        }
    }

    /** Throws for a month or a time of day out of range, with the JDK's messages. */
    private static void checkClock(String which, int month, int time) {
        if (month < Calendar.JANUARY || month > Calendar.DECEMBER) {
            throw new IllegalArgumentException("Illegal " + which + " month " + month);
        }
        if (time < 0 || time > DAY) {
            throw new IllegalArgumentException("Illegal " + which + " time " + time);
        }
    }

    /**
     * Throws for a weekday or a day that the mode does not allow, with the JDK's messages. By probe,
     * a weekday is refused only above {@code SATURDAY}: the one negative value that has no positive
     * counterpart passes.
     */
    private static void checkDay(String which, int mode, int month, int day, int dayOfWeek) {
        if (dayOfWeek > Calendar.SATURDAY) {
            throw new IllegalArgumentException("Illegal " + which + " day of week " + dayOfWeek);
        }
        if (mode == DAY_OF_WEEK_IN_MONTH) {
            if (day < -5 || day > 5) {
                throw new IllegalArgumentException("Illegal " + which + " day of week in month " + day);
            }
        } else if (day < 1 || day > MONTH_LENGTHS[month]) {
            throw new IllegalArgumentException("Illegal " + which + " day " + day);
        }
    }
}
