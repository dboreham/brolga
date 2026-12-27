package java.util;

import java.io.Serializable;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import brolga.internal.LocaleSupport;
import brolga.internal.LogZone;
import brolga.internal.ZoneTable;
import brolga.internal.ZoneTextNames;

/**
 * A time zone offset and its daylight saving time. {@link #getTimeZone(String)} gives a
 * {@link RegionTimeZone} for a region or three-letter ID and a {@link CustomTimeZone} for a custom
 * ID such as {@code GMT+05:30}. The methods that are not abstract follow the Javadoc's default
 * behaviour, so subclasses written against the JDK work.
 *
 * <p>The default zone is stored once, here. {@code ZoneId.systemDefault()} reads it, so
 * {@link #setDefault} changes both.
 */
public abstract class TimeZone implements Serializable, Cloneable {
    public static final int SHORT = 0;
    public static final int LONG = 1;

    private static final long DAY = 86_400_000L;

    /** The default zone, never handed out. Null until it is first asked for, and after setDefault(null). */
    private static TimeZone defaultZone;

    private String ID;

    /** The ID {@link #zoneId} was made from, kept because ZoneId.systemDefault() asks on every call. */
    private transient String zoneIdOf;
    private transient ZoneId zoneId;

    public TimeZone() {
    }

    public abstract int getOffset(int era, int year, int month, int day, int dayOfWeek, int milliseconds);

    public int getOffset(long date) {
        if (inDaylightTime(new Date(date))) {
            return getRawOffset() + getDSTSavings();
        }
        return getRawOffset();
    }

    public abstract void setRawOffset(int offsetMillis);

    public abstract int getRawOffset();

    public String getID() {
        return ID;
    }

    public void setID(String ID) {
        if (ID == null) {
            throw new NullPointerException();
        }
        this.ID = ID;
    }

    public final String getDisplayName() {
        return getDisplayName(false, LONG, Locale.getDefault(Locale.Category.DISPLAY));
    }

    public final String getDisplayName(Locale locale) {
        return getDisplayName(false, LONG, locale);
    }

    public final String getDisplayName(boolean daylight, int style) {
        return getDisplayName(daylight, style, Locale.getDefault(Locale.Category.DISPLAY));
    }

    /** The available name or computed GMT offset for the requested locale and style. */
    public String getDisplayName(boolean daylight, int style, Locale locale) {
        if (style != SHORT && style != LONG) {
            throw new IllegalArgumentException("Illegal style: " + style);
        }
        if (LocaleSupport.hasUnmatchedDateScript(locale)) {
            throw LocaleSupport.missing("Time zone names for locale " + locale
                    + " need locale data, which is not in this build yet", locale);
        }
        boolean english = locale.getLanguage().equals("en")
                && (locale.getCountry().isEmpty() || locale.getCountry().equals("US"));
        if (!english) {
            throw LocaleSupport.missing("Time zone names for locale " + locale
                    + " need locale data, which is not in this build yet", locale);
        }
        String id = getID();
        String name = TimeZoneNames.get(id, daylight, style);
        return name != null ? name : unlistedName(id, daylight);
    }

    /**
     * The short US English name Date prints for date, where offset is this zone's at that time. A
     * subclass outside the library answers for itself, and is in daylight time when the offset is
     * not its raw offset, whatever its inDaylightTime says (fixture DateZoneDaylight).
     */
    String __jrtShortName(Date date, int offset) {
        return getDisplayName(offset != getRawOffset(), SHORT, Locale.US);
    }

    /** The same name for the library's own zones, from the short table alone. */
    final String __jrtListedShortName(boolean daylight) {
        String id = getID();
        String name = TimeZoneShortNames.get(id, daylight);
        return name != null ? name : unlistedName(id, daylight);
    }

    private String unlistedName(String id, boolean daylight) {
        if (DefaultZone.customId(id) != null) {
            return id;
        }
        return gmtName(getRawOffset() + (daylight ? getDSTSavings() : 0));
    }

    /** {@code GMT}, a sign, hours and minutes, and seconds when there are any. */
    private static String gmtName(int offsetMillis) {
        int seconds = Math.abs(offsetMillis / 1000);
        // Under a second west of Greenwich is "+" (ZoneSignLimits).
        StringBuilder name = new StringBuilder("GMT").append(offsetMillis / 1000 < 0 ? '-' : '+');
        twoDigits(name, seconds / 3600).append(':');
        twoDigits(name, seconds / 60 % 60);
        if (seconds % 60 != 0) {
            twoDigits(name.append(':'), seconds % 60);
        }
        return name.toString();
    }

    private static StringBuilder twoDigits(StringBuilder to, int value) {
        return to.append((char) ('0' + value / 10)).append((char) ('0' + value % 10));
    }

    public int getDSTSavings() {
        return useDaylightTime() ? 3_600_000 : 0;
    }

    public abstract boolean useDaylightTime();

    public boolean observesDaylightTime() {
        return useDaylightTime() || inDaylightTime(new Date());
    }

    public abstract boolean inDaylightTime(Date date);

    public static TimeZone getTimeZone(String ID) {
        return of(ID, true);
    }

    /**
     * The zone for a zone ID. A {@code ZoneOffset} becomes a custom ID, {@code Z} becomes
     * {@code UTC}, and a {@code UTC} or {@code UT} prefix before an offset becomes {@code GMT}.
     */
    public static TimeZone getTimeZone(ZoneId zoneId) {
        String id = zoneId.getId();
        if (id.equals("Z")) {
            id = "UTC";
        } else if (zoneId instanceof ZoneOffset) {
            id = "GMT" + id;
        } else if (id.startsWith("UTC+") || id.startsWith("UTC-")) {
            id = "GMT" + id.substring(3);
        } else if (id.startsWith("UT+") || id.startsWith("UT-")) {
            id = "GMT" + id.substring(2);
        }
        return of(id, true);
    }

    /**
     * The zone an ID names: a three-letter ID keeps its ID and takes the rules of the region
     * {@code ZoneId.SHORT_IDS} gives, printing the JDK's deprecation warning when {@code warn} is
     * set; an unknown ID gives GMT. Only the built-in zones count, as on the JDK by probe, so a
     * zone from the class path's providers gives GMT and the providers do not load here.
     */
    private static TimeZone of(String id, boolean warn) {
        Objects.requireNonNull(id);
        String region = ZoneId.SHORT_IDS.get(id);
        if (region != null) {
            if (warn) {
                System.err.println("WARNING: Use of the three-letter time zone ID \"" + id
                        + "\" is deprecated and it will be removed in a future release");
            }
        } else if (ZoneTable.rules(id) != null) {
            region = id;
        } else {
            String custom = DefaultZone.customId(id);
            if (custom != null) {
                return new CustomTimeZone(custom);
            }
            id = region = "GMT";
        }
        return new RegionTimeZone(id, ZoneTable.rules(region));
    }

    public ZoneId toZoneId() {
        String id = getID();
        if (zoneId == null || !id.equals(zoneIdOf)) {
            zoneId = ZoneId.of(id, ZoneId.SHORT_IDS);
            zoneIdOf = id;
        }
        return zoneId;
    }

    /**
     * The IDs whose zones have this raw offset. Each zone's offset comes straight from the zone
     * table, the standard offset now that {@link RegionTimeZone} takes as its raw offset, so the
     * query builds no zone's rules.
     */
    public static String[] getAvailableIDs(int rawOffset) {
        long now = Math.floorDiv(System.currentTimeMillis(), 1000);
        List<String> ids = new ArrayList<>();
        for (String id : TimeZoneNames.IDS) {
            String region = ZoneId.SHORT_IDS.getOrDefault(id, id);
            if (ZoneTable.standardOffsetSeconds(region, now) * 1000 == rawOffset) {
                ids.add(id);
            }
        }
        return ids.toArray(new String[0]);
    }

    public static String[] getAvailableIDs() {
        return TimeZoneNames.IDS.clone();
    }

    public static Stream<String> availableIDs(int rawOffset) {
        return Arrays.stream(getAvailableIDs(rawOffset));
    }

    public static Stream<String> availableIDs() {
        return Arrays.stream(getAvailableIDs());
    }

    public static TimeZone getDefault() {
        return (TimeZone) defaultRef().clone();
    }

    /** The stored default zone itself, for Date, which reads it on every field access. */
    static TimeZone defaultRef() {
        if (defaultZone == null) {
            defaultZone = getTimeZone(DefaultZone.id());
        }
        return defaultZone;
    }

    /** Also makes logging print times in the new default zone, as it does on the JDK. */
    public static void setDefault(TimeZone zone) {
        defaultZone = zone == null ? null : (TimeZone) zone.clone();
        LogZone.useJavaTime();
    }

    /**
     * Two zones of this package compare their offsets from 1900 on, which is all the JDK compares
     * by probe. A zone of this package is the same as any other subclass only when it has no
     * transitions at all, and then they compare their raw offsets and whether they use daylight
     * saving time. A subclass outside the package compares those two against any zone.
     */
    public boolean hasSameRules(TimeZone other) {
        if (other == null) {
            return false;
        }
        Object mine = offsetsFrom1900();
        Object theirs = other.offsetsFrom1900();
        if (mine != null && theirs != null) {
            return mine.equals(theirs);
        }
        if (mine != null && !hasNoTransitions(mine)) {
            return false;
        }
        return getRawOffset() == other.getRawOffset() && useDaylightTime() == other.useDaylightTime();
    }

    /** Whether an {@link #offsetsFrom1900} value lists neither transitions nor transition rules. */
    private static boolean hasNoTransitions(Object offsets) {
        List<?> parts = (List<?>) offsets;
        return ((List<?>) parts.get(1)).isEmpty() && ((List<?>) parts.get(2)).isEmpty();
    }

    /**
     * A value equal for two zones exactly when their offsets agree at every instant from
     * 1900-01-01T00:00Z on and their raw offsets are the same; null for a subclass outside this
     * package.
     */
    Object offsetsFrom1900() {
        return null;
    }

    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    /**
     * The standard offset at an instant, Calendar's {@code ZONE_OFFSET}: the raw offset unless the
     * zone has historic rules.
     */
    int standardOffset(long date) {
        return getRawOffset();
    }

    /**
     * The instant whose local time in this zone is {@code local}. In an overlap it takes the later
     * offset and in a gap the earlier one, as the JDK's Date does by probe. Transitions are taken
     * to be more than two days apart.
     */
    long localToUtc(long local) {
        int after = getOffset(local + DAY);
        if (getOffset(local - after) == after) {
            return local - after;
        }
        return local - getOffset(local - DAY);
    }

    /**
     * The milliseconds since 1970-01-01T00:00Z of {@code getOffset(int...)}'s arguments read in
     * the proleptic Gregorian calendar, before any offset; IllegalArgumentException when one is out
     * of range, as on the JDK.
     */
    static long fieldsToMillis(int era, int year, int month, int day, int dayOfWeek, int milliseconds) {
        if (era < 0 || era > 1 || month < 0 || month > 11 || dayOfWeek < 1 || dayOfWeek > 7
                || milliseconds < 0 || milliseconds >= DAY) {
            throw new IllegalArgumentException();
        }
        long astronomical = era == 1 ? year : 1L - year;
        if (day < 1 || day > LegacyCalendar.gregorianMonthLength(astronomical, month)) {
            throw new IllegalArgumentException();
        }
        return (LegacyCalendar.gregorianDay(astronomical, month + 1) + day - 1) * DAY + milliseconds;
    }
}
