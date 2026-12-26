package java.util;

import java.time.Instant;
import java.time.ZonedDateTime;

/**
 * Calendar fields in {@link LegacyCalendar}'s arithmetic, the one Date's deprecated methods use.
 * The cutover is 1582-10-15 by default; {@code setGregorianChange} also takes
 * {@code new Date(Long.MIN_VALUE)}, a calendar that is always Gregorian, and
 * {@code new Date(Long.MAX_VALUE)}, one that is always Julian, and throws for any other date.
 * Weeks, days of the year and days of the week in the month count days, so a cutover's skipped days
 * take no room, as on the JDK by probe (tests/fixtures/UtilCalendars.java).
 */
public class GregorianCalendar extends Calendar {
    public static final int BC = 0;
    public static final int AD = 1;

    private static final long DAY = LegacyCalendar.DAY;

    /** The number of 1 January 1970 when 1 January of year 1 is day 1. */
    private static final long DAY_OF_1970 = 719_163;

    /** 1582-10-15T00:00Z. */
    private static final long DEFAULT_CHANGE = LegacyCalendar.CUTOVER * DAY;

    private static final int[] MINIMUM = {0, 1, 0, 1, 0, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, -46_800_000, 0};
    private static final int[] LEAST_MAXIMUM = {1, 292_269_054, 11, 50, 3, 28, 355, 7, 3, 1, 11, 23, 59, 59, 999, 50_400_000, 1_200_000};
    private static final int[] MAXIMUM = {1, 292_278_994, 11, 53, 6, 31, 366, 7, 6, 1, 11, 23, 59, 59, 999, 50_400_000, 7_200_000};

    /** The least maxima under a pure Gregorian or pure Julian calendar, which the JVM takes from its cutover year. */
    private static final int[] LEAST_MAXIMUM_GREGORIAN = {1, 292_269_054, 11, 52, 4, 28, 230, 7, 3, 1, 11, 23, 59, 59, 999, 50_400_000, 1_200_000};
    private static final int[] LEAST_MAXIMUM_JULIAN = {1, 292_269_054, 4, 1, 2, 28, 4, 7, 3, 1, 11, 23, 59, 59, 999, 50_400_000, 1_200_000};

    /**
     * The fields that rank the date combinations of the Javadoc's resolution table, in its order:
     * each one's own field, and the day of the week where it has one. The year and month do not
     * count, by probe. The own field must be set for the combination to be chosen, and the day of
     * the week too, unless no combination has all its fields set.
     */
    private static final int[][] DATE_COMBINATIONS = {
        {DAY_OF_MONTH},
        {WEEK_OF_MONTH, DAY_OF_WEEK},
        {DAY_OF_WEEK_IN_MONTH, DAY_OF_WEEK},
        {DAY_OF_YEAR},
        {WEEK_OF_YEAR, DAY_OF_WEEK},
    };
    private static final int BY_DAY_OF_MONTH = 0;
    private static final int BY_WEEK_OF_MONTH = 1;
    private static final int BY_DAY_OF_WEEK_IN_MONTH = 2;
    private static final int BY_DAY_OF_YEAR = 3;
    private static final int BY_WEEK_OF_YEAR = 4;

    private long gregorianChange = DEFAULT_CHANGE;

    /** The first Gregorian day, or Long.MIN_VALUE or Long.MAX_VALUE. */
    private long cutover = LegacyCalendar.CUTOVER;

    public GregorianCalendar() {
        this(TimeZone.getDefault(), Locale.getDefault(Locale.Category.FORMAT));
    }

    public GregorianCalendar(TimeZone zone) {
        this(zone, Locale.getDefault(Locale.Category.FORMAT));
    }

    public GregorianCalendar(Locale aLocale) {
        this(TimeZone.getDefault(), aLocale);
    }

    @SuppressWarnings("this-escape")
    public GregorianCalendar(TimeZone zone, Locale aLocale) {
        super(zone, aLocale);
        setTimeInMillis(System.currentTimeMillis());
    }

    public GregorianCalendar(int year, int month, int dayOfMonth) {
        this(year, month, dayOfMonth, 0, 0, 0);
    }

    public GregorianCalendar(int year, int month, int dayOfMonth, int hourOfDay, int minute) {
        this(year, month, dayOfMonth, hourOfDay, minute, 0);
    }

    /**
     * Sets the date, the hour of the day, the minute and the second, and marks AM_PM and the hour as
     * computed. Only an hour from 12 to 23 is split into PM and the hour past noon; any other is AM
     * with the hour as given, as on the JDK by probe (tests/fixtures/CalendarPendingCompare.java).
     */
    @SuppressWarnings("this-escape")
    public GregorianCalendar(int year, int month, int dayOfMonth, int hourOfDay, int minute, int second) {
        super(TimeZone.getDefault(), Locale.getDefault(Locale.Category.FORMAT));
        set(year, month, dayOfMonth);
        set(HOUR_OF_DAY, hourOfDay);
        boolean afternoon = hourOfDay >= 12 && hourOfDay < 24;
        setComputed(AM_PM, afternoon ? PM : AM);
        setComputed(HOUR, afternoon ? hourOfDay - 12 : hourOfDay);
        set(MINUTE, minute);
        set(SECOND, second);
    }

    /**
     * Takes the default cutover, Long.MIN_VALUE or Long.MAX_VALUE; any other date throws. Pending
     * fields are resolved under the old cutover. When the time is before the new one, reading a field
     * then computes it again while a set keeps the values from before; otherwise the fields stay. As
     * on the JDK by probe (tests/fixtures/CalendarCutover.java).
     */
    public void setGregorianChange(Date date) {
        long change = date.getTime();
        if (change != DEFAULT_CHANGE && change != Long.MIN_VALUE && change != Long.MAX_VALUE) {
            throw new UnsupportedOperationException("A Gregorian change other than 1582-10-15, Long.MIN_VALUE or "
                    + "Long.MAX_VALUE is not in this build");
        }
        complete();
        gregorianChange = change;
        cutover = change == DEFAULT_CHANGE ? LegacyCalendar.CUTOVER : change;
        if (time < change) {
            keepStaleFields();
        }
    }

    public final Date getGregorianChange() {
        return new Date(gregorianChange);
    }

    /**
     * A proleptic Gregorian calendar in the zone, with weeks that start on Monday and need four
     * days in the first, at the instant to the millisecond.
     */
    public static GregorianCalendar from(ZonedDateTime zdt) {
        long millis;
        try {
            Instant instant = zdt.toInstant();
            if (instant.getEpochSecond() < Long.MIN_VALUE / 1000L) {
                throw new ArithmeticException("long overflow");
            }
            millis = instant.toEpochMilli();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(e);
        }
        return (GregorianCalendar) new Calendar.Builder()
                .setCalendarType("iso8601")
                .setTimeZone(TimeZone.getTimeZone(zdt.getZone()))
                .setInstant(millis)
                .build();
    }

    public ZonedDateTime toZonedDateTime() {
        return ZonedDateTime.ofInstant(Instant.ofEpochMilli(getTimeInMillis()), getTimeZone().toZoneId());
    }

    /** Gregorian after the cutover year and Julian up to it, with astronomical years. */
    public boolean isLeapYear(int year) {
        boolean gregorian = cutover == Long.MIN_VALUE || cutover != Long.MAX_VALUE && year > 1582;
        return gregorian ? LegacyCalendar.gregorianMonthLength(year, FEBRUARY) == 29 : Math.floorMod(year, 4) == 0;
    }

    @Override
    public String getCalendarType() {
        return "gregory";
    }

    @Override
    public boolean equals(Object obj) {
        return super.equals(obj) && gregorianChange == ((GregorianCalendar) obj).gregorianChange;
    }

    /**
     * The calendar's hash mixed with the cutover's day, counted with 1 January of year 1 as day 1
     * and a part day rounded away from zero, which gives the JDK's numbers by probe.
     */
    @Override
    public int hashCode() {
        long change = gregorianChange;
        long days = change < 0 ? Math.floorDiv(change, DAY) : -Math.floorDiv(-change, DAY);
        return super.hashCode() ^ (int) (days + DAY_OF_1970);
    }

    @Override
    public int getMinimum(int field) {
        return MINIMUM[field];
    }

    @Override
    public int getMaximum(int field) {
        return MAXIMUM[field];
    }

    @Override
    public int getGreatestMinimum(int field) {
        if (field == DAY_OF_MONTH && gregorianChange != DEFAULT_CHANGE) {
            return gregorianChange == Long.MIN_VALUE ? 16 : 18;
        }
        return MINIMUM[field];
    }

    @Override
    public int getLeastMaximum(int field) {
        int[] table = gregorianChange == DEFAULT_CHANGE ? LEAST_MAXIMUM
                : gregorianChange == Long.MIN_VALUE ? LEAST_MAXIMUM_GREGORIAN : LEAST_MAXIMUM_JULIAN;
        return table[field];
    }

    @Override
    public int getActualMinimum(int field) {
        // Only the day of the month's minimum resolves the date, so only it refuses an era that does
        // not exist (tests/fixtures/CalendarWeekDates.java).
        if (field == DAY_OF_MONTH) {
            resolved();
        }
        return MINIMUM[field];
    }

    /**
     * In BC with a Julian calendar the week maxima read the era year as a Julian year AD, as on the
     * JDK by probe: the month's weeks are that year's, and the year's weeks start on its weekday but
     * run for the BC year's length. A pure Gregorian calendar uses the BC year's own weeks.
     *
     * <p>Pending fields are resolved in a copy, so they stay pending here, as on the JDK by probe. A
     * field whose maximum no date changes does not resolve them.
     */
    @Override
    public int getActualMaximum(int field) {
        switch (field) {
            case ERA, DAY_OF_WEEK, AM_PM, HOUR, HOUR_OF_DAY, MINUTE, SECOND, MILLISECOND, ZONE_OFFSET, DST_OFFSET -> {
                return MAXIMUM[field];
            }
            default -> {
            }
        }
        if (!isTimeSet || !areFieldsSet) {
            return resolved().getActualMaximum(field);
        }
        long day = fieldDay();
        long year = astronomicalYear();
        boolean julianBc = julianBc();
        long weekYear = julianBc ? internalGet(YEAR) : year;
        long weekCutover = julianBc ? Long.MAX_VALUE : cutover;
        long weekYearStart = LegacyCalendar.day(weekYear, JANUARY, 1, weekCutover);
        long monthStart = LegacyCalendar.day(weekYear, internalGet(MONTH), 1, weekCutover);
        return switch (field) {
            case DAY_OF_MONTH -> (int) LegacyCalendar.fields(monthEnd(year, internalGet(MONTH)), cutover)[2];
            case DAY_OF_YEAR -> (int) (yearStart(year + 1) - yearStart(year));
            case WEEK_OF_YEAR -> weeksBetween(weekYearStart, weekYearStart + yearStart(year + 1) - yearStart(year));
            case WEEK_OF_MONTH -> {
                long last = LegacyCalendar.day(weekYear, internalGet(MONTH) + 1L, 1, weekCutover) - 1;
                // By probe, in the cutover's year the month ends on its last day of the current weekday.
                if (isCutoverYear(year)) {
                    last -= Math.floorMod(last - day, 7L);
                }
                yield LegacyCalendar.week(monthStart, last, getFirstDayOfWeek(), getMinimalDaysInFirstWeek());
            }
            case DAY_OF_WEEK_IN_MONTH -> {
                long start = monthStart(year, internalGet(MONTH));
                yield (int) ((monthEnd(year, internalGet(MONTH)) - start - Math.floorMod(day - start, 7L)) / 7) + 1;
            }
            case YEAR -> lastYear();
            default -> MAXIMUM[field];
        };
    }

    /**
     * The last era year of the current era: the year of the end of the long millisecond range at
     * the current offset, or the year before when the current day of the year and time of day fall
     * past that end, as on the JDK by probe. In BC the JDK applies the offset twice.
     */
    private int lastYear() {
        boolean ad = internalGet(ERA) == AD;
        long limit = ad ? Long.MAX_VALUE : Long.MIN_VALUE;
        long offset = (internalGet(ZONE_OFFSET) + internalGet(DST_OFFSET)) * (ad ? 1L : 2L);
        long limitTime = Math.floorMod(limit, DAY) + offset;
        long limitDay = Math.floorDiv(limit, DAY) + Math.floorDiv(limitTime, DAY);
        limitTime = Math.floorMod(limitTime, DAY);
        long year = LegacyCalendar.fields(limitDay, cutover)[0];
        long day = yearStart(year) + internalGet(DAY_OF_YEAR) - 1;
        int order = day != limitDay ? Long.compare(day, limitDay) : Long.compare(localTimeOfDay(), limitTime);
        int eraYear = (int) (ad ? year : 1 - year);
        return (ad ? order <= 0 : order >= 0) ? eraYear : eraYear - 1;
    }

    /**
     * The Gregorian year of the end of the long millisecond range, where a roll of the year wraps in
     * either era, with either calendar and on any day of the year, as on the JDK by probe.
     */
    private static int lastRolledYear() {
        return (int) LegacyCalendar.fields(Long.MAX_VALUE / DAY, Long.MIN_VALUE)[0];
    }

    @Override
    public Object clone() {
        return super.clone();
    }

    /** A lenient copy with its pending fields resolved; this calendar keeps them pending. */
    private GregorianCalendar resolved() {
        GregorianCalendar copy = (GregorianCalendar) clone();
        copy.setLenient(true);
        copy.complete();
        return copy;
    }

    @Override
    public TimeZone getTimeZone() {
        return super.getTimeZone();
    }

    @Override
    public void setTimeZone(TimeZone zone) {
        super.setTimeZone(zone);
    }

    @Override
    public final boolean isWeekDateSupported() {
        return true;
    }

    /**
     * The astronomical year of the week that holds the current day.
     */
    @Override
    public int getWeekYear() {
        complete();
        return (int) shownWeekYear(astronomicalYear(), localDay());
    }

    /**
     * What {@link #getWeekYear} gives for a day of an astronomical year. In BC with a Julian calendar
     * the next year's first week is placed as if that year began on the weekday of the next era year's
     * January 1 read as a year AD, as on the JDK by probe.
     */
    private long shownWeekYear(long year, long day) {
        if (year >= 1 || cutover == Long.MIN_VALUE) {
            return weekYear(year, day, cutover);
        }
        long adNext = LegacyCalendar.day(-year, JANUARY, 1, cutover);
        long nextWeekOne = yearStart(year + 1) + LegacyCalendar.weekStart(adNext, 1, getFirstDayOfWeek(), getMinimalDaysInFirstWeek()) - adNext;
        if (day >= nextWeekOne) {
            return year + 1;
        }
        return day < LegacyCalendar.weekStart(yearStart(year), 1, getFirstDayOfWeek(), getMinimalDaysInFirstWeek()) ? year - 1 : year;
    }

    private boolean julianBc() {
        return internalGet(ERA) == BC && cutover != Long.MIN_VALUE;
    }

    private static void checkDayOfWeek(int dayOfWeek) {
        if (dayOfWeek < SUNDAY || dayOfWeek > SATURDAY) {
            throw new IllegalArgumentException("invalid dayOfWeek: " + dayOfWeek);
        }
    }

    /**
     * The week date becomes the calendar's date, and every field and the time are then computed as
     * after {@link #set}. The week year counts in the era that get(ERA) would show, and the new date
     * takes the place of a pending year, month, day of the month and week of the year. Any other field
     * set before the call still applies, so a time of day or an offset moves with the date, and a
     * strict calendar refuses a field that the new date contradicts.
     * The probes are in tests/probes/CalendarWeekDatePending.java.
     */
    @Override
    public void setWeekDate(int weekYear, int weekOfYear, int dayOfWeek) {
        checkDayOfWeek(dayOfWeek);
        placeWeekDate(weekYear, weekOfYear, dayOfWeek, !isLenient());
    }

    /**
     * {@link #setWeekDate} with a day of the week that exists. Everything it refuses itself, it refuses
     * before the calendar changes; {@code strict} asks for the week year and week to be in range.
     */
    private void placeWeekDate(int weekYear, int weekOfYear, int dayOfWeek, boolean strict) {
        // The week year counts in the era that get(ERA) would show, whether pending fields lead there
        // or a time already known does: by probe BC 1 showing, week year 1 lands in BC, and after
        // set(YEAR, 0) so does week year 2020 (yearZero in tests/fixtures/CalendarWeekDates.java).
        // Finding it refuses an era that does not exist, before anything here has changed.
        int era = resolved().internalGet(ERA);
        long year = era == BC ? 1L - weekYear : weekYear;
        int firstDay = getFirstDayOfWeek();
        long day = LegacyCalendar.weekStart(yearStart(year), weekOfYear, firstDay, getMinimalDaysInFirstWeek())
                + Math.floorMod(dayOfWeek - firstDay, 7);
        long[] date = LegacyCalendar.fields(day, cutover);
        // In range means that getWeekYear and WEEK_OF_YEAR would give the two numbers back for the
        // day. getWeekYear counts BC as 0 and below, so by probe a strict calendar showing BC refuses
        // every positive week year. Around week year 0 the two can disagree (CalendarWeekDateCompare).
        if (strict) {
            long shownStart = yearStart(weekYear(date[0], day, cutover));
            int shownWeek = LegacyCalendar.week(shownStart, day, firstDay, getMinimalDaysInFirstWeek());
            if (shownWeekYear(date[0], day) != weekYear || shownWeek != weekOfYear) {
                throw new IllegalArgumentException();
            }
        }
        // By probe (CalendarWeekDatePending) a strict calendar that then refuses another field shows
        // these four as set, and lenient results follow the calendar's own reading of them: an hour
        // of -1 on the first Gregorian day, or 02:30 on a day that skips it.
        set(ERA, date[0] >= 1 ? AD : BC);
        set(YEAR, (int) (date[0] >= 1 ? date[0] : 1 - date[0]));
        setMonthAndDay(day);
        // A pending week of the year, the one asked for or not, is answered by the argument: by probe
        // a strict calendar accepts a pending 30 for week 10, unlike a pending day of the year.
        if (setSinceComputed(WEEK_OF_YEAR)) {
            setComputed(WEEK_OF_YEAR, weekOfYear);
        }
        complete();
    }

    /**
     * The maximum of WEEK_OF_YEAR on the current date when its week year is YEAR. Otherwise on week 2
     * of that week year, which lies inside its year, placed as {@link #setWeekDate} places it: the day
     * of the week is the one this calendar stores and must exist, and a strict calendar with nothing
     * pending refuses a week date that does not read back. In BC that is a week of a year AD. All as
     * on the JDK by probe (tests/fixtures/CalendarWeekDates.java).
     */
    @Override
    public int getWeeksInWeekYear() {
        GregorianCalendar copy = resolved();
        long weekYear = copy.shownWeekYear(copy.astronomicalYear(), copy.localDay());
        if (weekYear != copy.internalGet(YEAR)) {
            int dayOfWeek = internalGet(DAY_OF_WEEK);
            checkDayOfWeek(dayOfWeek);
            copy.placeWeekDate((int) weekYear, 2, dayOfWeek, !isLenient() && areFieldsSet);
        }
        return copy.getActualMaximum(WEEK_OF_YEAR);
    }

    @Override
    protected void computeFields() {
        fieldsAt(time, fields);
        recordComputed();
    }

    /** Writes every field of an instant into {@code out}, keeping offsets set through the offset fields. */
    private void fieldsAt(long time, int[] out) {
        TimeZone zone = getTimeZone();
        int standard = setSinceComputed(ZONE_OFFSET) ? fields[ZONE_OFFSET] : zone.standardOffset(time);
        int saving = setSinceComputed(DST_OFFSET) ? fields[DST_OFFSET] : zone.getOffset(time) - zone.standardOffset(time);
        int offset = standard + saving;
        long localPart = Math.floorMod(time, DAY) + offset;
        long day = Math.floorDiv(time, DAY) + Math.floorDiv(localPart, DAY);
        int timeOfDay = (int) Math.floorMod(localPart, DAY);
        long[] date = LegacyCalendar.fields(day, cutover);
        long year = date[0];
        int month = (int) date[1];
        long yearStart = yearStart(year);
        long monthStart = monthStart(year, month);
        int firstDay = getFirstDayOfWeek();
        int minimalDays = getMinimalDaysInFirstWeek();
        out[ERA] = year >= 1 ? AD : BC;
        out[YEAR] = (int) (year >= 1 ? year : 1 - year);
        out[MONTH] = month;
        out[DAY_OF_MONTH] = (int) date[2];
        out[DAY_OF_WEEK] = LegacyCalendar.dayOfWeek(day);
        out[DAY_OF_YEAR] = (int) (day - yearStart) + 1;
        out[DAY_OF_WEEK_IN_MONTH] = (int) (day - monthStart) / 7 + 1;
        out[WEEK_OF_MONTH] = LegacyCalendar.week(monthStart, day, firstDay, minimalDays);
        long weekYear = weekYear(year, day, cutover);
        out[WEEK_OF_YEAR] = LegacyCalendar.week(yearStart(weekYear), day, firstDay, minimalDays);
        out[AM_PM] = timeOfDay / 43_200_000;
        out[HOUR] = timeOfDay / 3_600_000 % 12;
        out[HOUR_OF_DAY] = timeOfDay / 3_600_000;
        out[MINUTE] = timeOfDay / 60_000 % 60;
        out[SECOND] = timeOfDay / 1000 % 60;
        out[MILLISECOND] = timeOfDay % 1000;
        out[ZONE_OFFSET] = standard;
        out[DST_OFFSET] = saving;
    }

    /**
     * Resolves the fields as the Javadoc's table says. Unset fields take the values of 1970-01-01T00:00 and the first day
     * of the week. Fields set outside the lenient ranges, or that the time does not reproduce, throw
     * when the calendar is not lenient. A ZONE_OFFSET or DST_OFFSET set since the last computation
     * replaces the zone's, for the time and for the fields computed from it. An era other than BC or AD
     * throws, naming ERA when strict.
     */
    @Override
    protected void computeTime() {
        if (!isLenient()) {
            for (int field = 0; field < FIELD_COUNT; field++) {
                if (setSinceComputed(field) && (fields[field] < MINIMUM[field] || fields[field] > MAXIMUM[field])) {
                    throw new IllegalArgumentException(FIELD_NAMES[field]);
                }
            }
        }
        if (value(ERA, AD) != BC && value(ERA, AD) != AD) {
            throw new IllegalArgumentException("Invalid era");
        }
        int combination = dateCombination();
        boolean byHourOfDay = hourOfDayDecides();
        long hour = byHourOfDay ? internalGet(HOUR_OF_DAY) : value(AM_PM, AM) * 12L + internalGet(HOUR);
        long timeOfDay = hour * 3_600_000L + internalGet(MINUTE) * 60_000L + internalGet(SECOND) * 1000L + internalGet(MILLISECOND);
        // A BC year counts in int, wrapping, by probe.
        long year = value(ERA, AD) == BC ? 1 - value(YEAR, 1970) : value(YEAR, 1970);
        long local;
        if (combination == BY_DAY_OF_MONTH) {
            // By probe (tests/fixtures/CalendarCutover.java), a year before the cutover's is read as
            // Julian however far the other fields carry it, unlike Date's fields.
            boolean julian = isBeforeCutoverYear(year);
            if (!isLenient() && !julian) {
                checkExists(year, internalGet(MONTH), value(DAY_OF_MONTH, 1));
            }
            local = LegacyCalendar.localMillis(year, internalGet(MONTH), value(DAY_OF_MONTH, 1), timeOfDay,
                    julian ? Long.MAX_VALUE : cutover);
        } else {
            long carry = Math.floorDiv(timeOfDay, DAY);
            local = (resolveDay(combination, year, carry) + carry) * DAY + Math.floorMod(timeOfDay, DAY);
        }
        long utc = toUtc(local);
        int[] computed = new int[FIELD_COUNT];
        fieldsAt(utc, computed);
        if (!isLenient()) {
            checkFields(computed);
        }
        keepComputed(computed, combination);
        time = utc;
    }

    /**
     * Writes what {@link #getTimeInMillis} leaves in the fields, which a later computation reads
     * where a field is unset. The computed values stay for the era, the year and the time of day;
     * for the month, day of the month and day of the week if the date was read through the month or
     * one of them is set; and for the other day and week counts, or the offsets, if one of their
     * group is set. The rest, all unset, hold 0. By probe (tests/fixtures/CalendarPendingCompare.java).
     */
    private void keepComputed(int[] computed, int combination) {
        boolean month = combination == BY_DAY_OF_MONTH || combination == BY_WEEK_OF_MONTH
                || combination == BY_DAY_OF_WEEK_IN_MONTH || isSet(MONTH) || isSet(DAY_OF_MONTH) || isSet(DAY_OF_WEEK);
        boolean counts = isSet(WEEK_OF_YEAR) || isSet(WEEK_OF_MONTH) || isSet(DAY_OF_YEAR) || isSet(DAY_OF_WEEK_IN_MONTH);
        boolean offsets = isSet(ZONE_OFFSET) || isSet(DST_OFFSET);
        for (int field = 0; field < FIELD_COUNT; field++) {
            boolean kept = switch (field) {
                case MONTH, DAY_OF_MONTH, DAY_OF_WEEK -> month;
                case WEEK_OF_YEAR, WEEK_OF_MONTH, DAY_OF_YEAR, DAY_OF_WEEK_IN_MONTH -> counts;
                case ZONE_OFFSET, DST_OFFSET -> offsets;
                default -> true;
            };
            fields[field] = kept ? computed[field] : 0;
        }
    }

    /**
     * The row of {@link #DATE_COMBINATIONS} that gives the date. By the Javadoc the most recently set
     * single field decides. The rest is by probe of every unset, computed and set state of the six
     * fields (tests/probes/CalendarSetRecord.java):
     *
     * <ul>
     * <li>A field takes part when it holds a value, and a computed one counts as older than any set.
     * <li>A combination with all its fields goes before any that lacks the day of the week.
     * <li>Between combinations last touched by the same field, such as the day of the week, the one
     * whose own field was set later wins, and then the earlier row.
     * <li>With no own field at all, a day of the week is read as its first in the month, and without
     * one the day of the month is taken.
     * </ul>
     */
    private int dateCombination() {
        int chosen = isSet(DAY_OF_WEEK) ? BY_DAY_OF_WEEK_IN_MONTH : BY_DAY_OF_MONTH;
        int chosenWeight = -1;
        // Above any place in the order of sets.
        int base = FIELD_COUNT + 1;
        for (int row = 0; row < DATE_COMBINATIONS.length; row++) {
            int[] combination = DATE_COMBINATIONS[row];
            int own = combination[0];
            if (!isSet(own)) {
                continue;
            }
            boolean whole = true;
            int latest = 0;
            for (int field : combination) {
                whole &= isSet(field);
                latest = Math.max(latest, setPlace(field));
            }
            // Three keys in one number: whole, then the latest set, then the own field's.
            int weight = ((whole ? base : 0) + latest) * base + setPlace(own);
            if (weight > chosenWeight) {
                chosen = row;
                chosenWeight = weight;
            }
        }
        return chosen;
    }

    /**
     * Whether HOUR_OF_DAY gives the hour. AM_PM with HOUR takes its place when one of the two was set
     * after it, as the Javadoc's rule of the latest field says. By probe
     * (tests/probes/CalendarSetRecord.java) the pair only competes when both hold a value, computed or
     * set, and it gives the hour whenever HOUR_OF_DAY holds none.
     */
    private boolean hourOfDayDecides() {
        if (!isSet(HOUR_OF_DAY)) {
            return false;
        }
        boolean pair = isSet(AM_PM) && isSet(HOUR);
        return !pair || Math.max(setPlace(AM_PM), setPlace(HOUR)) <= setPlace(HOUR_OF_DAY);
    }

    /**
     * The day a week or day-of-year combination names. It is read in the Gregorian calendar, and in
     * the Julian one when that reading, moved by the whole days {@code carry} that the time of day
     * adds, falls before the cutover. A year before the cutover's is read
     * as Julian alone. So are a year's days when its January 1 is before the cutover, which in the
     * cutover's year count on from the Julian days; a month's days are read as Gregorian first even in
     * the cutover's month. By probe (tests/fixtures/CalendarCutover.java).
     */
    private long resolveDay(int combination, long year, long carry) {
        int month = internalGet(MONTH);
        if (combination == BY_DAY_OF_YEAR || combination == BY_WEEK_OF_YEAR) {
            long start = LegacyCalendar.gregorianDay(year, JANUARY + 1);
            if (start >= cutover && !isBeforeCutoverYear(year)) {
                long day = dayOfYearly(combination, start);
                return day + carry >= cutover ? day : julianReading(dayOfYearly(combination, LegacyCalendar.julianDay(year, JANUARY + 1)));
            }
            return dayOfYearly(combination, LegacyCalendar.julianDay(year, JANUARY + 1));
        }
        long y = year + Math.floorDiv(month, 12);
        int m = Math.floorMod(month, 12) + 1;
        long nextY = m == 12 ? y + 1 : y;
        int nextM = m == 12 ? 1 : m + 1;
        long julianStart = LegacyCalendar.julianDay(y, m);
        long julianEnd = LegacyCalendar.julianDay(nextY, nextM) - 1;
        if (isBeforeCutoverYear(year)) {
            return dayOfMonthly(combination, julianStart, julianEnd);
        }
        long day = dayOfMonthly(combination, LegacyCalendar.gregorianDay(y, m), LegacyCalendar.gregorianDay(nextY, nextM) - 1);
        return day + carry >= cutover ? day : julianReading(dayOfMonthly(combination, julianStart, julianEnd));
    }

    /** A day read as Julian after its Gregorian reading fell before the cutover. */
    private long julianReading(long day) {
        if (!isLenient() && day >= cutover) {
            throw new IllegalArgumentException("the specified date doesn't exist");
        }
        return day;
    }

    /** The day of a week of the year or of a day of the year, in a year starting on {@code start}. */
    private long dayOfYearly(int combination, long start) {
        if (combination == BY_DAY_OF_YEAR) {
            return start + value(DAY_OF_YEAR, 1) - 1;
        }
        int firstDay = getFirstDayOfWeek();
        return LegacyCalendar.weekStart(start, value(WEEK_OF_YEAR, 1), firstDay, getMinimalDaysInFirstWeek())
                + Math.floorMod(askedDayOfWeek(value(DAY_OF_WEEK, firstDay)) - firstDay, 7);
    }

    /** The day of a week of the month or of a day of the week in the month, between two days. */
    private long dayOfMonthly(int combination, long start, long end) {
        int firstDay = getFirstDayOfWeek();
        int dayOfWeek = askedDayOfWeek(value(DAY_OF_WEEK, firstDay));
        // The weeks counted here are days in int, wrapping, before the weekday is found, by probe.
        if (combination == BY_WEEK_OF_MONTH) {
            return LegacyCalendar.weekStart(start, 1, firstDay, getMinimalDaysInFirstWeek())
                    + 7 * (value(WEEK_OF_MONTH, 1) - 1) + Math.floorMod(dayOfWeek - firstDay, 7);
        }
        int n = value(DAY_OF_WEEK_IN_MONTH, 1);
        // The weekday asked for is the last one up to this day.
        long last = n >= 0 ? start + (7 * n - 1) : end + 7 * (n + 1);
        return last - Math.floorMod(LegacyCalendar.dayOfWeek(last) - dayOfWeek, 7);
    }

    /**
     * The day of the week, SUNDAY to SATURDAY, that a DAY_OF_WEEK value out of range stands for. It
     * counts from Sunday in int, wrapping, by probe (tests/fixtures/CalendarCutover.java).
     */
    private static int askedDayOfWeek(int value) {
        return SUNDAY + Math.floorMod(value - SUNDAY, 7);
    }

    /** IllegalArgumentException for a day of the month that a cutover skips. */
    private void checkExists(long year, int month, int dayOfMonth) {
        long gregorian = LegacyCalendar.gregorianDay(year, month + 1) + dayOfMonth - 1;
        long julian = LegacyCalendar.julianDay(year, month + 1) + dayOfMonth - 1;
        if (gregorian < cutover) {
            julianReading(julian);
        }
    }

    /** IllegalArgumentException naming the first set field that the time does not reproduce. */
    private void checkFields(int[] computed) {
        for (int field = 0; field < FIELD_COUNT; field++) {
            if (setSinceComputed(field) && fields[field] != computed[field]) {
                throw new IllegalArgumentException(FIELD_NAMES[field] + ": " + fields[field] + " -> " + computed[field]);
            }
        }
    }

    /**
     * The instant of a local time: through the zone, unless ZONE_OFFSET or DST_OFFSET was set, in
     * which case the set ones replace the zone's.
     */
    private long toUtc(long local) {
        TimeZone zone = getTimeZone();
        boolean zoneSet = setSinceComputed(ZONE_OFFSET);
        boolean dstSet = setSinceComputed(DST_OFFSET);
        long utc = zone.localToUtc(local);
        if (!zoneSet && !dstSet) {
            return utc;
        }
        int standard = zone.standardOffset(utc);
        int zoneOffset = zoneSet ? fields[ZONE_OFFSET] : standard;
        int dstOffset = dstSet ? fields[DST_OFFSET] : zone.getOffset(utc) - standard;
        return local - zoneOffset - dstOffset;
    }

    /**
     * A field's value, or a default when unset. The month and the time fields but AM_PM need no
     * default: they are read as stored, zero after clear() and as {@link #keepComputed} leaves them after
     * getTimeInMillis().
     */
    private int value(int field, int otherwise) {
        return isSet(field) ? fields[field] : otherwise;
    }

    /** The astronomical year of the computed fields. */
    private long astronomicalYear() {
        return internalGet(ERA) == AD ? internalGet(YEAR) : 1L - internalGet(YEAR);
    }

    /** The offset the computed fields show: the zone's, or one set through the offset fields. */
    private int fieldOffset() {
        return internalGet(ZONE_OFFSET) + internalGet(DST_OFFSET);
    }

    /** The local day the computed fields show. */
    private long localDay() {
        long localPart = Math.floorMod(time, DAY) + fieldOffset();
        return Math.floorDiv(time, DAY) + Math.floorDiv(localPart, DAY);
    }

    /**
     * The day the date fields show. Rolling the hour over set offsets can leave them apart from the
     * time, and add, roll and the maxima then work from the fields, as on the JDK by probe.
     */
    private long fieldDay() {
        return yearStart(astronomicalYear()) + internalGet(DAY_OF_YEAR) - 1;
    }

    /** The time the date, time and offset fields show. */
    private long fieldTime() {
        return fieldDay() * DAY + internalGet(HOUR_OF_DAY) * 3_600_000L + internalGet(MINUTE) * 60_000L
                + internalGet(SECOND) * 1000L + internalGet(MILLISECOND) - fieldOffset();
    }

    private long localTimeOfDay() {
        return Math.floorMod(Math.floorMod(time, DAY) + fieldOffset(), DAY);
    }

    /**
     * Rolls HOUR or HOUR_OF_DAY and computes the time at once. The day and what is below the hour
     * are those of the time at the zone's own offset. A time in a gap moves forward past the gap; a
     * backward roll whose hour that leaves goes before the gap instead, with the offset after it.
     * The date, minute, second and millisecond fields keep what they held, even where a gap or set
     * offsets make them contradict the time. All as on the JDK by probe
     * (tests/fixtures/CalendarAddRoll.java); backwards into a gap at midnight the JDK differs.
     */
    private void rollHour(int field, int amount) {
        long hour = field == HOUR
                ? internalGet(AM_PM) * 12L + Math.floorMod(internalGet(HOUR) + amount % 12, 12)
                : Math.floorMod(internalGet(HOUR_OF_DAY) + amount % 24, 24);
        TimeZone zone = getTimeZone();
        int offset = zone.getOffset(time);
        long localPart = Math.floorMod(time, DAY) + offset;
        long day = Math.floorDiv(time, DAY) + Math.floorDiv(localPart, DAY);
        long local = day * DAY + hour * 3_600_000L + Math.floorMod(localPart, 3_600_000L);
        long utc = zone.localToUtc(local);
        if (amount < 0 && Math.floorMod(utc + zone.getOffset(utc), DAY) / 3_600_000L != hour) {
            utc = local - zone.getOffset(utc);
        }
        int[] kept = fields.clone();
        // Set offsets are dropped, and the fields computed, even where the time does not move.
        if (fieldOffset() != offset) {
            areFieldsSet = false;
        }
        setTimeInMillis(utc);
        for (int f = 0; f < FIELD_COUNT; f++) {
            if (f != AM_PM && f != HOUR && f != HOUR_OF_DAY && f != ZONE_OFFSET && f != DST_OFFSET) {
                fields[f] = kept[f];
            }
        }
    }

    private long yearStart(long year) {
        return LegacyCalendar.day(year, JANUARY, 1, cutover);
    }

    private long monthStart(long year, int month) {
        return LegacyCalendar.day(year, month, 1, cutover);
    }

    private long monthEnd(long year, int month) {
        return LegacyCalendar.day(year, month + 1L, 1, cutover) - 1;
    }

    /** The year whose weeks hold a day of {@code year}: the next one in week 1 of the next year. */
    private long weekYear(long year, long day, long cutover) {
        int firstDay = getFirstDayOfWeek();
        int minimalDays = getMinimalDaysInFirstWeek();
        if (day >= LegacyCalendar.weekStart(LegacyCalendar.day(year + 1, JANUARY, 1, cutover), 1, firstDay, minimalDays)) {
            return year + 1;
        }
        if (day < LegacyCalendar.weekStart(LegacyCalendar.day(year, JANUARY, 1, cutover), 1, firstDay, minimalDays)) {
            return year - 1;
        }
        return year;
    }

    /** The weeks from the first week of a year starting on one day to that of the next year starting on another. */
    private int weeksBetween(long start, long nextStart) {
        int firstDay = getFirstDayOfWeek();
        int minimalDays = getMinimalDaysInFirstWeek();
        long first = LegacyCalendar.weekStart(start, 1, firstDay, minimalDays);
        return (int) ((LegacyCalendar.weekStart(nextStart, 1, firstDay, minimalDays) - first) / 7);
    }

    /**
     * Adds by the Javadoc's add rules: the field changes by the amount and larger fields carry.
     * Years and months keep the day of the month where the new month has it, and the last day
     * otherwise; days, weeks and half days move the instant and then correct for a change of offset;
     * hours and smaller move the instant. The era changes with the other fields kept.
     *
     * <p>A change of the era, the year or the month is left pending, as if {@link #set} had made it;
     * the other fields compute the time at once. A later set or clear can tell the two apart
     * (tests/fixtures/CalendarAddRoll.java).
     */
    @Override
    public void add(int field, int amount) {
        // Adding nothing takes any field, by probe.
        if (amount == 0) {
            return;
        }
        if (field < 0 || field >= ZONE_OFFSET) {
            throw new IllegalArgumentException();
        }
        complete();
        switch (field) {
            case ERA -> set(ERA, Math.max(BC, Math.min(AD, internalGet(ERA) + amount)));
            // The year and the month count in int, wrapping, by probe.
            case YEAR -> setYearMonth(YEAR,
                    astronomicalYear() > 0 ? internalGet(YEAR) + amount : 1 - (internalGet(YEAR) - amount), internalGet(MONTH));
            case MONTH -> {
                int month = internalGet(MONTH) + amount;
                setYearMonth(MONTH, astronomicalYear() + Math.floorDiv(month, 12), Math.floorMod(month, 12));
            }
            case WEEK_OF_YEAR, WEEK_OF_MONTH, DAY_OF_WEEK_IN_MONTH -> moveKeepingOffset(7L * amount * DAY);
            case DAY_OF_MONTH, DAY_OF_YEAR, DAY_OF_WEEK -> moveKeepingOffset(amount * DAY);
            case AM_PM -> moveKeepingOffset(43_200_000L * amount);
            case HOUR, HOUR_OF_DAY -> setTimeInMillis(time + 3_600_000L * amount);
            case MINUTE -> setTimeInMillis(time + 60_000L * amount);
            case SECOND -> setTimeInMillis(time + 1000L * amount);
            default -> setTimeInMillis(time + amount);
        }
    }

    /**
     * Moves the instant, then by the difference between the offsets before and after, which keeps the
     * time of day. That second step stands only if it stays on the date asked for, so a skipped day
     * or a gap at midnight leaves it out. As on the JDK by probe (tests/fixtures/CalendarAddRoll.java).
     */
    private void moveKeepingOffset(long delta) {
        TimeZone zone = getTimeZone();
        long moved = fieldTime() + delta;
        // The local milliseconds asked for: those the move reaches if the offset stays.
        long wanted = moved + fieldOffset();
        long corrected = wanted - zone.getOffset(moved);
        if (Math.floorDiv(corrected + zone.getOffset(corrected), DAY) == Math.floorDiv(wanted, DAY)) {
            moved = corrected;
        }
        setTimeInMillis(moved);
    }

    /**
     * Sets an astronomical year and a month for {@code changed}, which is YEAR or MONTH. That field
     * is set even when its value stays; the era only when it moves, the year then too, and the day of the
     * month only when the month lacks it and takes its last day instead. In the cutover's year the
     * day is kept and may overflow. All by probe.
     */
    private void setYearMonth(int changed, long year, int month) {
        int era = year >= 1 ? AD : BC;
        int eraYear = (int) (year >= 1 ? year : 1 - year);
        int dayOfMonth = internalGet(DAY_OF_MONTH);
        int kept = isCutoverYear(year) ? dayOfMonth
                : (int) Math.min(dayOfMonth, LegacyCalendar.fields(monthEnd(year, month), cutover)[2]);
        // Crossing into the other era sets the year even where its number stays.
        boolean newYear = changed == YEAR || eraYear != internalGet(YEAR) || era != internalGet(ERA);
        if (era != internalGet(ERA)) {
            set(ERA, era);
        }
        if (newYear) {
            set(YEAR, eraYear);
        }
        if (changed == MONTH) {
            set(MONTH, month);
        }
        if (kept != dayOfMonth) {
            set(DAY_OF_MONTH, kept);
        }
    }

    private boolean isCutoverYear(long year) {
        return cutover == LegacyCalendar.CUTOVER && year == 1582;
    }

    /**
     * Whether a year is before the year of the change, which for a pure Gregorian calendar is the
     * first year the millisecond count reaches.
     */
    private boolean isBeforeCutoverYear(long year) {
        if (cutover == LegacyCalendar.CUTOVER) {
            return year < 1582;
        }
        return cutover == Long.MIN_VALUE && year < LegacyCalendar.fields(Long.MIN_VALUE / DAY, cutover)[0];
    }

    /**
     * Sets the year, month and day of the month of a day, and the era when it moves. A pure Gregorian
     * calendar writes the astronomical year as YEAR, which in BC names another year, as on the JDK by
     * probe.
     */
    private void setDate(long day) {
        long[] date = LegacyCalendar.fields(day, cutover);
        int era = date[0] >= 1 ? AD : BC;
        if (era != internalGet(ERA)) {
            set(ERA, era);
        }
        set(YEAR, (int) (date[0] >= 1 || cutover == Long.MIN_VALUE ? date[0] : 1 - date[0]));
        setMonthAndDay(day);
    }

    private void setMonthAndDay(long day) {
        long[] date = LegacyCalendar.fields(day, cutover);
        set(MONTH, (int) date[1]);
        set(DAY_OF_MONTH, (int) date[2]);
    }

    /** Sets the day of the month of a day in the current month. */
    private void setDayOfMonth(long day) {
        set(DAY_OF_MONTH, (int) LegacyCalendar.fields(day, cutover)[2]);
    }

    @Override
    public void roll(int field, boolean up) {
        roll(field, up ? 1 : -1);
    }

    /**
     * Changes one field within its range for the larger fields, which stay as they are. Hours compute
     * the time at once. The other fields are left pending, as if {@link #set} had made the change
     * (tests/fixtures/CalendarAddRoll.java):
     *
     * <ul>
     * <li>The week of the month sets the day of the month.
     * <li>The day of the week sets the week of the year beside it, and the day of the week in the
     * month sets the day of the week, so that the next computation reads that pair.
     * <li>Where that pair or a day of the year could name another day, the date is set instead: for
     * any of these in the cutover's year, and for the day of the week also in week 1 and from week 52.
     * </ul>
     */
    @Override
    public void roll(int field, int amount) {
        if (amount == 0) {
            return;
        }
        if (field < 0 || field >= ZONE_OFFSET) {
            throw new IllegalArgumentException();
        }
        complete();
        long day = fieldDay();
        long year = astronomicalYear();
        int month = internalGet(MONTH);
        boolean byDate = isCutoverYear(year);
        switch (field) {
            case ERA -> set(ERA, Math.floorMod(internalGet(ERA) + amount, 2));
            case YEAR -> set(YEAR, Math.floorMod(internalGet(YEAR) - 1L + amount, lastRolledYear()) + 1);
            case MONTH -> setYearMonth(MONTH, year, Math.floorMod(month + amount, 12));
            case DAY_OF_MONTH -> setDayOfMonth(rollWithin(day, monthStart(year, month), monthEnd(year, month) + 1, amount));
            case DAY_OF_YEAR -> {
                long rolled = rollWithin(day, yearStart(year), yearStart(year + 1), amount);
                if (byDate) {
                    setMonthAndDay(rolled);
                } else {
                    set(DAY_OF_YEAR, (int) (rolled - yearStart(year)) + 1);
                }
            }
            case DAY_OF_WEEK -> {
                int rel = Math.floorMod(internalGet(DAY_OF_WEEK) - getFirstDayOfWeek(), 7);
                long rolled = day - rel + Math.floorMod(rel + amount % 7, 7);
                int week = internalGet(WEEK_OF_YEAR);
                if (!byDate && week > 1 && week < 52) {
                    set(WEEK_OF_YEAR, week);
                    set(DAY_OF_WEEK, LegacyCalendar.dayOfWeek(rolled));
                } else if (rolled != day) {
                    // Whole weeks set nothing here, by probe.
                    setDate(rolled);
                }
            }
            case WEEK_OF_MONTH -> {
                long rolled = rollWeek(day, internalGet(WEEK_OF_MONTH), 1, getActualMaximum(WEEK_OF_MONTH), amount);
                setDayOfMonth(Math.max(monthStart(year, month), Math.min(monthEnd(year, month), rolled)));
            }
            case WEEK_OF_YEAR -> {
                long rolled = rollWeekOfYear(day, year, amount);
                if (byDate) {
                    set(DAY_OF_WEEK, internalGet(DAY_OF_WEEK));
                    setMonthAndDay(rolled);
                } else {
                    set(WEEK_OF_YEAR, LegacyCalendar.week(yearStart(year), rolled, getFirstDayOfWeek(), getMinimalDaysInFirstWeek()));
                }
            }
            case DAY_OF_WEEK_IN_MONTH -> {
                long start = monthStart(year, month);
                long first = start + Math.floorMod(day - start, 7L);
                long count = (monthEnd(year, month) - first) / 7 + 1;
                int nth = (int) Math.floorMod((day - first) / 7 + amount, count);
                if (byDate) {
                    setDayOfMonth(first + nth * 7);
                } else {
                    set(DAY_OF_WEEK, internalGet(DAY_OF_WEEK));
                    set(DAY_OF_WEEK_IN_MONTH, (int) (first - start) / 7 + nth + 1);
                }
            }
            case AM_PM -> set(AM_PM, Math.floorMod(internalGet(AM_PM) + amount, 2));
            case HOUR, HOUR_OF_DAY -> rollHour(field, amount);
            case MINUTE -> set(MINUTE, Math.floorMod(internalGet(MINUTE) + amount % 60, 60));
            case SECOND -> set(SECOND, Math.floorMod(internalGet(SECOND) + amount % 60, 60));
            default -> set(MILLISECOND, Math.floorMod(internalGet(MILLISECOND) + amount % 1000, 1000));
        }
    }

    /** A day moved by an amount, wrapping within the days from start up to end, exclusive. */
    private static long rollWithin(long day, long start, long end, int amount) {
        return start + Math.floorMod(day - start + amount, end - start);
    }

    /**
     * A day moved by whole weeks through the year's week rows in which its weekday falls inside the
     * year and inside the year's own weeks. A day in a week of the year before or after counts from
     * outside those rows: forwards from its week number, or from 1 for the year after, and backwards
     * from 1, wrapping in the year's number of weeks; going forwards a row before the first takes
     * the first. By
     * probe (tests/fixtures/CalendarAddRoll.java); in BC the JDK differs.
     */
    private long rollWeekOfYear(long day, long year, int amount) {
        int firstDay = getFirstDayOfWeek();
        int minimalDays = getMinimalDaysInFirstWeek();
        long start = yearStart(year);
        long nextStart = yearStart(year + 1);
        long weekOne = LegacyCalendar.weekStart(start, 1, firstDay, minimalDays);
        long base = weekOne + Math.floorMod(day - weekOne, 7);
        long first = Math.max(0, -Math.floorDiv(base - start, 7));
        long weekYear = shownWeekYear(year, day);
        if (weekYear != year) {
            int week = weekYear < year ? internalGet(WEEK_OF_YEAR) : 1;
            long row = Math.floorMod(amount > 0 ? (long) amount - week : amount, getActualMaximum(WEEK_OF_YEAR));
            // Backwards, a whole number of years stays on row 0 even where the weekday has none there.
            return base + 7 * (amount > 0 ? Math.max(first, row) : row);
        }
        long end = Math.min(nextStart, LegacyCalendar.weekStart(nextStart, 1, firstDay, minimalDays));
        long last = Math.floorDiv(end - 1 - base, 7);
        long row = Math.max(first, Math.min(last, Math.floorDiv(day - base, 7)));
        return base + 7 * (first + Math.floorMod(row - first + amount, last - first + 1));
    }

    /** A day moved by whole weeks, its week wrapping within the weeks from first to last. */
    private static long rollWeek(long day, int week, int first, int last, int amount) {
        int target = first + Math.floorMod(week - first + amount % (last - first + 1), last - first + 1);
        return day + 7L * (target - week);
    }
}
